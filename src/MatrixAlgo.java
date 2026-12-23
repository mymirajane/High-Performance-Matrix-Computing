import java.util.Arrays;

/**
 * Dense rectangular matrix multiplication C = A * B under a declared scratch budget.
 *
 * <p>Storage convention: A (m x k), B (k x n) and C (m x n) are row-major
 * {@code double[]} owned by the caller and are never counted as scratch.
 * All temporary memory comes from one {@link ScratchArena} whose size is derived
 * from the declared budget S, so the budget cannot be exceeded.
 *
 * <p>Strategies:
 * <ul>
 *   <li><b>Standard Reference</b>: i-j-t triple loop, zero scratch, stride-n walk over B.</li>
 *   <li><b>Column Packing</b>: copies panels of B's columns into contiguous scratch.
 *       Panel width w = min(n, floor(S / 8k)); if S &lt; 8k, falls back to k-chunks.</li>
 *   <li><b>Strassen</b>: recursion without padding; the depth is the deepest one whose
 *       temporaries fit in S (depth 0 = plain i-k-j kernel).</li>
 * </ul>
 */
public class MatrixAlgo {

    public static final String ALGO_STANDARD = "Standard Reference";
    public static final String ALGO_PACKING = "Column Packing (Exact)";
    public static final String ALGO_STRASSEN = "Strassen";
    public static final int DEFAULT_STRASSEN_CUTOFF = 64;

    /**
     * Hook used only by {@link TrafficSimulator}: when non-null, the inner loops
     * report their memory accesses. Always null in normal and timed runs.
     * Not thread-safe by design (the simulator is single-threaded).
     */
    static AccessSink sink = null;

    // ------------------------------------------------------------------ types

    public static final class DenseMatrix {
        public final int rows;
        public final int cols;
        public final double[] data; // Row-major 1D array

        public DenseMatrix(int rows, int cols) {
            if (rows <= 0 || cols <= 0) {
                throw new IllegalArgumentException("Dimensions must be positive.");
            }
            this.rows = rows;
            this.cols = cols;
            this.data = new double[rows * cols];
        }

        public double get(int r, int c) { return data[r * cols + c]; }
        public void set(int r, int c, double v) { data[r * cols + c] = v; }
    }

    public interface ProgressListener {
        // Highlight region C[rStart..rEnd)[cStart..cEnd) and the corresponding step
        void onStep(int rStart, int rEnd, int cStart, int cEnd, String note);
    }

    public enum Kind { STANDARD, PACKING_FULL, PACKING_CHUNK, STRASSEN }

    /**
     * Correctness criterion (documented in the report):
     * <ul>
     *   <li>EXACT: identical to the reference, element for element (always the case for the
     *       bounded-integer data, where every partial sum is far below 2^53).</li>
     *   <li>WITHIN_TOLERANCE: only for non-integer data, where floating-point summation order
     *       legitimately changes the last bits: max |C - C_ref| &lt;= RELATIVE_TOLERANCE * max(1, max |C_ref|).</li>
     *   <li>MISMATCH: anything else.</li>
     * </ul>
     */
    public enum Verdict { EXACT, WITHIN_TOLERANCE, MISMATCH }

    public static final double RELATIVE_TOLERANCE = 1e-9;

    /** Everything that is derived from (algorithm, shape, budget, cutoff) before running. */
    public static final class Plan {
        public final Kind kind;
        public final int m, k, n;
        public final long budgetBytes;
        /** Scratch this plan needs (always &lt;= budget). Becomes the arena capacity. */
        public final long scratchBytes;
        /** Packing: panel width in columns (full-column mode). */
        public final int panelCols;
        /** Packing: k-chunk length in elements (fallback mode). */
        public final int kChunk;
        /** Strassen: number of recursion levels (0 = plain kernel). */
        public final int levels;
        public final int cutoff;
        public final String description;

        Plan(Kind kind, int m, int k, int n, long budgetBytes, long scratchBytes,
             int panelCols, int kChunk, int levels, int cutoff, String description) {
            this.kind = kind;
            this.m = m; this.k = k; this.n = n;
            this.budgetBytes = budgetBytes;
            this.scratchBytes = scratchBytes;
            this.panelCols = panelCols;
            this.kChunk = kChunk;
            this.levels = levels;
            this.cutoff = cutoff;
            this.description = description;
        }
    }

    /** Tuning and measurement settings. */
    public static final class Settings {
        public int strassenCutoff = DEFAULT_STRASSEN_CUTOFF;
        /** Untimed runs before measuring (JIT warm-up). */
        public int warmups = 0;
        /** Timed runs; the reported runtime is their median. */
        public int trials = 1;
        /** Cache capacity assumed by the analytic traffic model. */
        public long modelCacheBytes = TrafficModel.DEFAULT_CACHE_BYTES;
    }

    public static final class RunResult {
        public final String algoName;
        public final DenseMatrix C;
        /** Median runtime over the timed trials. */
        public final long runtimeNanos;
        public final long runtimeMinNanos;
        public final long runtimeMaxNanos;
        public final int trials;
        /** Measured scratch peak (from the arena), in bytes. */
        public final long scratchBytes;
        public final long budgetBytes;
        public final double numericalError;
        public final String trace;
        public final String plan;
        /** Analytic memory-traffic estimate (bytes between memory and a cache of modelCacheBytes). */
        public final long trafficModelBytes;
        public final long modelCacheBytes;
        /** True when A and B only contain integer values (then the exact criterion applies). */
        public final boolean integerData;
        /** max |C_ref|, the scale used by the tolerance criterion. */
        public final double referenceMaxAbs;
        /**
         * Strassen only: bytes one recursion level would need when S is too small for it, so Strassen did not run
         * and the plain kernel did (0 = not applicable). The measured scratch peak is then 0, but the requirement
         * exceeded S; reports must say so instead of showing a bare "0 B".
         */
        public final long overBudgetNeedBytes;

        public RunResult(String algoName, DenseMatrix C,
                         long runtimeNanos, long runtimeMinNanos, long runtimeMaxNanos, int trials,
                         long scratchBytes, long budgetBytes, double numericalError,
                         String trace, String plan, long trafficModelBytes, long modelCacheBytes,
                         boolean integerData, double referenceMaxAbs) {
            this(algoName, C, runtimeNanos, runtimeMinNanos, runtimeMaxNanos, trials, scratchBytes, budgetBytes,
                 numericalError, trace, plan, trafficModelBytes, modelCacheBytes, integerData, referenceMaxAbs, 0L);
        }

        public RunResult(String algoName, DenseMatrix C,
                         long runtimeNanos, long runtimeMinNanos, long runtimeMaxNanos, int trials,
                         long scratchBytes, long budgetBytes, double numericalError,
                         String trace, String plan, long trafficModelBytes, long modelCacheBytes,
                         boolean integerData, double referenceMaxAbs, long overBudgetNeedBytes) {
            this.algoName = algoName;
            this.C = C;
            this.runtimeNanos = runtimeNanos;
            this.runtimeMinNanos = runtimeMinNanos;
            this.runtimeMaxNanos = runtimeMaxNanos;
            this.trials = trials;
            this.scratchBytes = scratchBytes;
            this.budgetBytes = budgetBytes;
            this.numericalError = numericalError;
            this.trace = trace;
            this.plan = plan;
            this.trafficModelBytes = trafficModelBytes;
            this.modelCacheBytes = modelCacheBytes;
            this.integerData = integerData;
            this.referenceMaxAbs = referenceMaxAbs;
            this.overBudgetNeedBytes = overBudgetNeedBytes;
        }

        public Verdict verdict() {
            return verdictOf(numericalError, integerData, referenceMaxAbs);
        }
    }

    /** The correctness criterion described at {@link Verdict}. */
    public static Verdict verdictOf(double maxError, boolean integerData, double referenceMaxAbs) {
        if (maxError == 0.0) return Verdict.EXACT;
        if (integerData) return Verdict.MISMATCH;
        return maxError <= RELATIVE_TOLERANCE * Math.max(1.0, referenceMaxAbs)
                ? Verdict.WITHIN_TOLERANCE : Verdict.MISMATCH;
    }

    public static boolean isIntegerValued(DenseMatrix M) {
        for (double v : M.data) {
            if (v != Math.rint(v)) return false;
        }
        return true;
    }

    /** Largest recursion depth the planner can choose (sides are halved down to the smallest cutoff, 16). */
    private static final int MAX_STRASSEN_DEPTH = 6;

    /**
     * True when double arithmetic is exact for this input in any summation order, so that a result may be
     * compared with {@code ==}: both matrices are integer-valued and every partial sum stays below 2^53.
     * Strassen adds up to 2^depth entries before multiplying, hence the factor 4^depth. Generated data
     * (integers in [-9, 9], sides up to 1024) satisfies it by a wide margin: 81 * 1024 * 4^6 is about 3.4e8.
     */
    public static boolean exactRegime(DenseMatrix A, DenseMatrix B) {
        if (!isIntegerValued(A) || !isIntegerValued(B)) return false;
        double maxA = 0, maxB = 0;
        for (double v : A.data) maxA = Math.max(maxA, Math.abs(v));
        for (double v : B.data) maxB = Math.max(maxB, Math.abs(v));
        return maxA * maxB * A.cols * Math.pow(4, MAX_STRASSEN_DEPTH) < 9.007199254740992e15;
    }

    // ------------------------------------------------------------ test data

    /** Value range of generated data: bounded integers in [-VALUE_BOUND, VALUE_BOUND]. */
    public static final int VALUE_BOUND = 9;

    /**
     * Fills a matrix with bounded integers in [-9, 9] from the given generator. Integer data keeps every
     * partial sum below 9*9*k (41,472 for k = 512), far under 2^53, so double arithmetic is exact
     * regardless of summation order and results can be compared with ==.
     */
    public static DenseMatrix fillRandomInts(DenseMatrix M, java.util.Random rnd) {
        for (int i = 0; i < M.data.length; i++) {
            M.data[i] = rnd.nextInt(2 * VALUE_BOUND + 1) - VALUE_BOUND;
        }
        return M;
    }

    // ------------------------------------------------------- shape validation

    /** Rejects incompatible shapes: the inner dimensions must match. */
    public static void validateShapes(int aRows, int aCols, int bRows, int bCols) {
        if (aRows <= 0 || aCols <= 0 || bRows <= 0 || bCols <= 0) {
            throw new IllegalArgumentException("Dimensions must be positive.");
        }
        if (aCols != bRows) {
            throw new IllegalArgumentException(
                "Incompatible shapes: A is " + aRows + "x" + aCols +
                " but B is " + bRows + "x" + bCols +
                " (columns of A = " + aCols + " must equal rows of B = " + bRows + ").");
        }
    }

    public static void validateShapes(DenseMatrix A, DenseMatrix B) {
        validateShapes(A.rows, A.cols, B.rows, B.cols);
    }

    // ---------------------------------------------------------------- planning

    /** Deepest Strassen depth that fits the budget; 0 means "do not recurse". */
    public static Plan plan(String algoType, int m, int k, int n, long budget, int cutoff) {
        if (budget < 0) {
            throw new IllegalArgumentException("Scratch budget must not be negative.");
        }
        cutoff = Math.max(1, cutoff);
        switch (algoType) {
            case ALGO_PACKING: {
                if (budget < Double.BYTES) {
                    throw new IllegalArgumentException(
                        "Column Packing needs at least " + Double.BYTES + " B of scratch (one double); budget is " + budget + " B.");
                }
                long elems = budget / Double.BYTES;
                if (elems >= k) {
                    int w = (int) Math.min(n, elems / k);
                    long bytes = (long) w * k * Double.BYTES;
                    int panels = (n + w - 1) / w;
                    return new Plan(Kind.PACKING_FULL, m, k, n, budget, bytes, w, k, 0, cutoff,
                            String.format("full-column panels: w=%d of n=%d columns (%d panel%s), packed panel = %d B",
                                    w, n, panels, panels == 1 ? "" : "s", bytes));
                }
                int kc = (int) elems;
                int chunks = (k + kc - 1) / kc;
                return new Plan(Kind.PACKING_CHUNK, m, k, n, budget, (long) kc * Double.BYTES, 1, kc, 0, cutoff,
                        String.format("k-chunk fallback (budget < one column of B = %d B): kc=%d of k=%d (%d chunks per column), C accumulated",
                                (long) k * Double.BYTES, kc, k, chunks));
            }
            case "Strassen":
            case "Strassen (Exact)": {
                int levels = levelsFor(m, k, n, budget, cutoff);
                long bytes = scratchElems(m, k, n, levels) * Double.BYTES;
                String d;
                if (levels == 0) {
                    int maxL = maxLevels(m, k, n, cutoff);
                    d = maxL == 0
                        ? String.format("L=0: shape %dx%dx%d cannot be split (dimensions must stay even and >= cutoff %d); i-k-j kernel, no scratch",
                                m, k, n, cutoff)
                        : String.format("L=0: S = %s is too small for even one Strassen level (needs %s; the deepest useful depth %d needs %s), "
                                        + "so the plain i-k-j kernel runs and uses 0 B of scratch",
                                sizeText(budget), sizeText(scratchElems(m, k, n, 1) * Double.BYTES),
                                maxL, sizeText(scratchElems(m, k, n, maxL) * Double.BYTES));
                } else {
                    d = String.format("L=%d levels (cutoff %d), leaf %dx%dx%d, scratch %d B (max useful depth %d)",
                            levels, cutoff, m >> levels, k >> levels, n >> levels, bytes, maxLevels(m, k, n, cutoff));
                }
                return new Plan(Kind.STRASSEN, m, k, n, budget, bytes, 0, 0, levels, cutoff, d);
            }
            default:
                return new Plan(Kind.STANDARD, m, k, n, budget, 0L, 0, 0, 0, cutoff,
                        "triple loop i-j-t, stride-n walk over B, no scratch");
        }
    }

    /**
     * Strassen planned at depth 0 only because S is too small (the shape could be split): the bytes one level
     * would need, which exceed S. Zero for every other plan.
     */
    public static long overBudgetNeed(Plan p) {
        if (p.kind != Kind.STRASSEN || p.levels != 0) return 0L;
        if (maxLevels(p.m, p.k, p.n, p.cutoff) == 0) return 0L;           // the shape, not S, is the limit
        return scratchElems(p.m, p.k, p.n, 1) * Double.BYTES;
    }

    // ------------------------------------------------------------- experiment

    /**
     * Runs one algorithm and collects the measured evidence. Both inputs must already
     * have compatible shapes; the same A and B objects are used for every algorithm.
     * The scratch arena is allocated before timing starts.
     */
    public static RunResult runExperiment(
            String algoType, DenseMatrix A, DenseMatrix B,
            long scratchBudgetBytes, Settings st,
            boolean recordTrace, ProgressListener listener) {

        validateShapes(A, B);
        final int m = A.rows, k = A.cols, n = B.cols;
        Plan plan = plan(algoType, m, k, n, scratchBudgetBytes, st.strassenCutoff);
        ScratchArena arena = new ScratchArena(scratchBudgetBytes, plan.scratchBytes);

        for (int w = 0; w < st.warmups; w++) {
            arena.reset(0);
            execute(plan, A, B, arena, null, null);
        }

        long[] times = new long[Math.max(1, st.trials)];
        DenseMatrix C = null;
        for (int t = 0; t < times.length; t++) {
            arena.reset(0);
            long t0 = System.nanoTime();
            C = execute(plan, A, B, arena, null, null);
            times[t] = System.nanoTime() - t0;
        }

        // Optional recorded run (trace text / animation steps): not part of the timing.
        StringBuilder trace = new StringBuilder();
        if (recordTrace || listener != null) {
            arena.reset(0);
            execute(plan, A, B, arena, recordTrace ? trace : null, listener);
        }

        // Numerical error against the reference result.
        DenseMatrix ref = referenceMultiply(A, B, null, null);
        double maxErr = 0.0, refMax = 0.0;
        for (int i = 0; i < C.data.length; i++) {
            double diff = Math.abs(C.data[i] - ref.data[i]);
            if (diff > maxErr) maxErr = diff;
            double ra = Math.abs(ref.data[i]);
            if (ra > refMax) refMax = ra;
        }

        long[] sorted = times.clone();
        Arrays.sort(sorted);
        long median = sorted.length % 2 == 1
                ? sorted[sorted.length / 2]
                : (sorted[sorted.length / 2 - 1] + sorted[sorted.length / 2]) / 2;

        long traffic = TrafficModel.estimateBytes(plan, st.modelCacheBytes);
        return new RunResult(algoType, C, median, sorted[0], sorted[sorted.length - 1], sorted.length,
                arena.peakBytes(), scratchBudgetBytes, maxErr, trace.toString(),
                plan.description, traffic, st.modelCacheBytes,
                exactRegime(A, B), refMax, overBudgetNeed(plan));
    }

    /** Executes a plan. {@code arena} must have capacity for {@code plan.scratchBytes}. */
    public static DenseMatrix execute(Plan plan, DenseMatrix A, DenseMatrix B, ScratchArena arena,
                                      StringBuilder trace, ProgressListener listener) {
        validateShapes(A, B);
        switch (plan.kind) {
            case PACKING_FULL:
            case PACKING_CHUNK:
                return columnPackMultiply(A, B, arena, plan, trace, listener);
            case STRASSEN:
                return strassenMultiply(A, B, arena, plan, trace, listener);
            default:
                return referenceMultiply(A, B, trace, listener);
        }
    }

    // --------------------------------------------------------------- reference

    public static DenseMatrix referenceMultiply(
            DenseMatrix A, DenseMatrix B, StringBuilder trace, ProgressListener listener) {
        validateShapes(A, B);
        final AccessSink s = sink;
        int m = A.rows, k = A.cols, n = B.cols;
        DenseMatrix C = new DenseMatrix(m, n);
        for (int i = 0; i < m; i++) {
            int aRow = i * k;
            int cRow = i * n;
            for (int j = 0; j < n; j++) {
                if (s != null) {
                    s.dot(A.data, aRow, B.data, j, n, k);
                    s.write(C.data, cRow + j, 1, 1);
                }
                double sum = dotStrided(A.data, aRow, B.data, j, n, k); // stride n on B
                C.data[cRow + j] = sum;
                if (trace != null) {
                    trace.append(String.format("C[%d][%d] = %.4f (stride-n access on B col %d)\n", i, j, sum, j));
                }
                if (listener != null) {
                    listener.onStep(i, i + 1, j, j + 1, String.format("Standard: C[%d][%d] = %.2f", i, j, sum));
                }
            }
        }
        return C;
    }

    // ------------------------------------------------------------ inner kernels
    //
    // The hot loops live in these tiny methods on purpose. The drivers around them carry the
    // optional trace / listener / access-sink branches used by the GUI and by the cache
    // simulator; if the loops were inlined into those large methods, the code the JIT produces
    // would depend on which branches its profile happened to see, and identical work was
    // measured to run up to 1.6x faster or slower from one JVM start to the next. Kept small
    // and instrumentation-free, every algorithm's kernel is compiled the same way in every run.
    // The summation order is t = 0, 1, 2, ... exactly as in the textbook loop, so results are
    // bit-for-bit the same as before.

    /** sum over t of a[ao + t] * b[bo + t * bs] (the reference loop walks B with stride n). */
    private static double dotStrided(double[] a, int ao, double[] b, int bo, int bs, int len) {
        double sum = 0.0;
        for (int t = 0; t < len; t++) {
            sum += a[ao + t] * b[bo + t * bs];
        }
        return sum;
    }

    /** sum over t of a[ao + t] * w[wo + t]: both operands contiguous. */
    private static double dotContiguous(double[] a, int ao, double[] w, int wo, int len) {
        double sum = 0.0;
        for (int t = 0; t < len; t++) {
            sum += a[ao + t] * w[wo + t];
        }
        return sum;
    }

    /** dst[dstOff + t] = src[srcOff + t * stride] for t in [0, len): gathers one column of B. */
    private static void copyStrided(double[] src, int srcOff, int stride, double[] dst, int dstOff, int len) {
        for (int t = 0; t < len; t++) {
            dst[dstOff + t] = src[srcOff + t * stride];
        }
    }

    // ----------------------------------------------------------- column packing

    public static DenseMatrix columnPackMultiply(
            DenseMatrix A, DenseMatrix B, ScratchArena arena, Plan plan,
            StringBuilder trace, ProgressListener listener) {
        validateShapes(A, B);
        final AccessSink s = sink;
        final int m = A.rows, k = A.cols, n = B.cols;
        final DenseMatrix C = new DenseMatrix(m, n);
        final double[] W = arena.array();
        final int mark = arena.mark();

        if (plan.kind == Kind.PACKING_FULL) {
            final int w = plan.panelCols;
            final int base = arena.alloc(w * k); // single reusable panel buffer
            if (trace != null) {
                trace.append(String.format("[Full-Column Mode] budget=%d B >= one column (%d B) -> panel width w=%d cols (%d bytes)\n",
                        plan.budgetBytes, (long) k * Double.BYTES, w, (long) w * k * Double.BYTES));
            }
            for (int j0 = 0; j0 < n; j0 += w) {
                int panelCols = Math.min(w, n - j0);
                for (int c = 0; c < panelCols; c++) {
                    int dstBase = base + c * k;
                    int srcCol = j0 + c;
                    if (s != null) {
                        s.read(B.data, srcCol, n, k);
                        s.write(W, dstBase, 1, k);
                    }
                    copyStrided(B.data, srcCol, n, W, dstBase, k);
                }
                if (trace != null) {
                    trace.append(String.format("  Packed B cols [%d..%d) into contiguous buffer\n", j0, j0 + panelCols));
                }
                for (int i = 0; i < m; i++) {
                    int aRow = i * k;
                    int cRow = i * n;
                    for (int c = 0; c < panelCols; c++) {
                        int bCol = base + c * k;
                        if (s != null) {
                            s.dot(A.data, aRow, W, bCol, 1, k);
                            s.write(C.data, cRow + j0 + c, 1, 1);
                        }
                        C.data[cRow + j0 + c] = dotContiguous(A.data, aRow, W, bCol, k); // stride 1
                    }
                }
                if (listener != null) {
                    listener.onStep(0, m, j0, j0 + panelCols,
                            String.format("Packed Panel B cols [%d..%d) -> C[0..%d)[%d..%d)", j0, j0 + panelCols, m, j0, j0 + panelCols));
                }
            }
        } else {
            final int bk = plan.kChunk;
            final int base = arena.alloc(bk);
            if (trace != null) {
                trace.append(String.format("[Tight-Budget Fallback] budget=%d B < one column (%d B) -> chunk size bk=%d doubles (%d bytes)\n",
                        plan.budgetBytes, (long) k * Double.BYTES, bk, (long) bk * Double.BYTES));
            }
            for (int j = 0; j < n; j++) {
                for (int t0 = 0; t0 < k; t0 += bk) {
                    int len = Math.min(bk, k - t0);
                    if (s != null) {
                        s.read(B.data, t0 * n + j, n, len);
                        s.write(W, base, 1, len);
                    }
                    copyStrided(B.data, t0 * n + j, n, W, base, len);
                    for (int i = 0; i < m; i++) {
                        int aBase = i * k + t0;
                        if (s != null) {
                            s.dot(A.data, aBase, W, base, 1, len);
                            s.rmw(C.data, i * n + j, 1, 1);
                        }
                        C.data[i * n + j] += dotContiguous(A.data, aBase, W, base, len);
                    }
                    if (trace != null) {
                        trace.append(String.format("  Col %d, k-chunk [%d..%d) accumulated into C[0..%d][%d]\n",
                                j, t0, t0 + len, m, j));
                    }
                    if (listener != null) {
                        listener.onStep(0, m, j, j + 1,
                                String.format("Tight Chunk: B col %d rows [%d..%d)", j, t0, t0 + len));
                    }
                }
            }
        }
        arena.reset(mark);
        return C;
    }

    // ----------------------------------------------------------------- Strassen

    /** "1,500,000 B (1.43 MiB)" - exact bytes plus a human-readable unit (locale independent). */
    static String sizeText(long bytes) {
        if (bytes >= (1L << 20)) return String.format(java.util.Locale.ROOT, "%,d B (%.2f MiB)", bytes, bytes / 1048576.0);
        if (bytes >= (1L << 10)) return String.format(java.util.Locale.ROOT, "%,d B (%.1f KiB)", bytes, bytes / 1024.0);
        return bytes + " B";
    }

    /** Scratch (in elements) needed for L levels: per level ta (hm*hk) + tb (hk*hn) + p (hm*hn). */
    public static long scratchElems(int m, int k, int n, int levels) {
        long e = 0;
        while (levels-- > 0) {
            m /= 2; k /= 2; n /= 2;
            e += (long) m * k + (long) k * n + (long) m * n;
        }
        return e;
    }

    /** Largest depth for which every level can split evenly and the leaf stays >= minLeaf. */
    public static int maxLevels(int m, int k, int n, int minLeaf) {
        int levels = 0;
        while (m % 2 == 0 && k % 2 == 0 && n % 2 == 0 && Math.min(m, Math.min(k, n)) >= 2 * minLeaf) {
            m /= 2; k /= 2; n /= 2;
            levels++;
        }
        return levels;
    }

    /** Deepest recursion whose scratch fits in the budget; 0 = plain kernel (graceful degradation). */
    public static int levelsFor(int m, int k, int n, long budgetBytes, int minLeaf) {
        for (int l = maxLevels(m, k, n, minLeaf); l > 0; l--) {
            if (scratchElems(m, k, n, l) * Double.BYTES <= budgetBytes) return l;
        }
        return 0;
    }

    /** Reports the top level of the recursion to the GUI (steps) and to the trace text. */
    private static final class TopLevel {
        final ProgressListener listener;
        final StringBuilder trace;
        final int m, n;

        TopLevel(ProgressListener listener, StringBuilder trace, int m, int n) {
            this.listener = listener;
            this.trace = trace;
            this.m = m;
            this.n = n;
        }

        /** quadrant: 11, 12, 21 or 22 of C. */
        void product(String name, String formula, String targets, int quadrant) {
            int hm = m / 2, hn = n / 2;
            int r0 = quadrant / 10 == 1 ? 0 : hm, r1 = quadrant / 10 == 1 ? hm : m;
            int c0 = quadrant % 10 == 1 ? 0 : hn, c1 = quadrant % 10 == 1 ? hn : n;
            if (trace != null) trace.append(String.format("  %s = %s  ->  %s\n", name, formula, targets));
            if (listener != null) listener.onStep(r0, r1, c0, c1, String.format("Strassen %s = %s -> %s", name, formula, targets));
        }
    }

    public static DenseMatrix strassenMultiply(
            DenseMatrix A, DenseMatrix B, ScratchArena arena, Plan plan,
            StringBuilder trace, ProgressListener listener) {
        validateShapes(A, B);
        final int m = A.rows, k = A.cols, n = B.cols;
        final DenseMatrix C = new DenseMatrix(m, n); // output storage, not scratch
        final int mark = arena.mark();
        if (trace != null) {
            trace.append(String.format("[Strassen] A(%dx%d) * B(%dx%d), no padding; %s\n", m, k, k, n, plan.description));
        }
        TopLevel top = (trace != null || listener != null) ? new TopLevel(listener, trace, m, n) : null;
        strassenAcc(arena, A.data, 0, k, B.data, 0, n, C.data, 0, n, m, k, n, plan.levels, top);
        arena.reset(mark);
        return C;
    }

    // Leaf kernel: C += A * B on views (offset + leading dimension), i-k-j order.
    private static void gemmAcc(double[] A, int ao, int lda, double[] B, int bo, int ldb,
                                double[] C, int co, int ldc, int m, int k, int n) {
        final AccessSink s = sink;
        for (int i = 0; i < m; i++) {
            final int cr = co + i * ldc;
            for (int t = 0; t < k; t++) {
                final double a = A[ao + i * lda + t];
                final int br = bo + t * ldb;
                if (s != null) s.axpy(A, ao + i * lda + t, B, br, C, cr, n);
                for (int j = 0; j < n; j++) C[cr + j] += a * B[br + j];
            }
        }
    }

    // D = X + sg*Y (r x c views)
    private static void lin(double[] X, int xo, int ldx, double[] Y, int yo, int ldy, int sg,
                            double[] D, int dof, int ldd, int r, int c) {
        final AccessSink s = sink;
        for (int i = 0; i < r; i++) {
            if (s != null) {
                s.read(X, xo + i * ldx, 1, c);
                s.read(Y, yo + i * ldy, 1, c);
                s.write(D, dof + i * ldd, 1, c);
            }
            for (int j = 0; j < c; j++) D[dof + i * ldd + j] = X[xo + i * ldx + j] + sg * Y[yo + i * ldy + j];
        }
    }

    // C += sg * P (r x c views)
    private static void addTo(double[] C, int co, int ldc, int sg, double[] P, int po, int ldp, int r, int c) {
        final AccessSink s = sink;
        for (int i = 0; i < r; i++) {
            if (s != null) {
                s.read(P, po + i * ldp, 1, c);
                s.rmw(C, co + i * ldc, 1, c);
            }
            for (int j = 0; j < c; j++) C[co + i * ldc + j] += sg * P[po + i * ldp + j];
        }
    }

    // P = X * Y, with P stored in the arena at offset p (hm x hn, leading dimension hn).
    private static void prod(ScratchArena ar, double[] X, int xo, int ldx, double[] Y, int yo, int ldy,
                             int p, int hm, int hk, int hn, int levels) {
        double[] W = ar.array();
        Arrays.fill(W, p, p + hm * hn, 0.0);
        strassenAcc(ar, X, xo, ldx, Y, yo, ldy, W, p, hn, hm, hk, hn, levels, null);
    }

    /**
     * C += A * B on views. Each of the 7 products is accumulated directly into the
     * quadrants of C; only the temporaries ta, tb, p (per level) live in the arena.
     */
    private static void strassenAcc(ScratchArena ar, double[] A, int ao, int lda, double[] B, int bo, int ldb,
                                    double[] C, int co, int ldc, int m, int k, int n, int levels, TopLevel top) {
        if (levels == 0) {
            if (top != null) {
                // Per-row steps so the GUI can show the active row of C.
                for (int i = 0; i < m; i++) {
                    gemmAcc(A, ao + i * lda, lda, B, bo, ldb, C, co + i * ldc, ldc, 1, k, n);
                    if (top.listener != null) {
                        top.listener.onStep(i, i + 1, 0, n, "Strassen leaf (i-k-j): row " + i + " of C accumulates sum_t A[" + i + ",t] * B[t,:]");
                    }
                }
                if (top.trace != null) top.trace.append("  leaf kernel i-k-j over all rows\n");
            } else {
                gemmAcc(A, ao, lda, B, bo, ldb, C, co, ldc, m, k, n);
            }
            return;
        }
        final int hm = m / 2, hk = k / 2, hn = n / 2;
        final int mark = ar.mark();
        final int ta = ar.alloc(hm * hk), tb = ar.alloc(hk * hn), p = ar.alloc(hm * hn);
        final double[] W = ar.array();
        final int a11 = ao, a12 = ao + hk, a21 = ao + hm * lda, a22 = a21 + hk;
        final int b11 = bo, b12 = bo + hn, b21 = bo + hk * ldb, b22 = b21 + hn;
        final int c11 = co, c12 = co + hn, c21 = co + hm * ldc, c22 = c21 + hn;
        final int l1 = levels - 1;

        // M1 = (A11+A22)(B11+B22) -> C11 += , C22 +=
        lin(A, a11, lda, A, a22, lda, +1, W, ta, hk, hm, hk);
        lin(B, b11, ldb, B, b22, ldb, +1, W, tb, hn, hk, hn);
        prod(ar, W, ta, hk, W, tb, hn, p, hm, hk, hn, l1);
        addTo(C, c11, ldc, +1, W, p, hn, hm, hn);
        addTo(C, c22, ldc, +1, W, p, hn, hm, hn);
        if (top != null) top.product("M1", "(A11+A22)(B11+B22)", "C11 +=, C22 +=", 11);
        // M2 = (A21+A22) B11 -> C21 += , C22 -=
        lin(A, a21, lda, A, a22, lda, +1, W, ta, hk, hm, hk);
        prod(ar, W, ta, hk, B, b11, ldb, p, hm, hk, hn, l1);
        addTo(C, c21, ldc, +1, W, p, hn, hm, hn);
        addTo(C, c22, ldc, -1, W, p, hn, hm, hn);
        if (top != null) top.product("M2", "(A21+A22)B11", "C21 +=, C22 -=", 21);
        // M3 = A11 (B12-B22) -> C12 += , C22 +=
        lin(B, b12, ldb, B, b22, ldb, -1, W, tb, hn, hk, hn);
        prod(ar, A, a11, lda, W, tb, hn, p, hm, hk, hn, l1);
        addTo(C, c12, ldc, +1, W, p, hn, hm, hn);
        addTo(C, c22, ldc, +1, W, p, hn, hm, hn);
        if (top != null) top.product("M3", "A11(B12-B22)", "C12 +=, C22 +=", 12);
        // M4 = A22 (B21-B11) -> C11 += , C21 +=
        lin(B, b21, ldb, B, b11, ldb, -1, W, tb, hn, hk, hn);
        prod(ar, A, a22, lda, W, tb, hn, p, hm, hk, hn, l1);
        addTo(C, c11, ldc, +1, W, p, hn, hm, hn);
        addTo(C, c21, ldc, +1, W, p, hn, hm, hn);
        if (top != null) top.product("M4", "A22(B21-B11)", "C11 +=, C21 +=", 11);
        // M5 = (A11+A12) B22 -> C11 -= , C12 +=
        lin(A, a11, lda, A, a12, lda, +1, W, ta, hk, hm, hk);
        prod(ar, W, ta, hk, B, b22, ldb, p, hm, hk, hn, l1);
        addTo(C, c11, ldc, -1, W, p, hn, hm, hn);
        addTo(C, c12, ldc, +1, W, p, hn, hm, hn);
        if (top != null) top.product("M5", "(A11+A12)B22", "C11 -=, C12 +=", 12);
        // M6 = (A21-A11)(B11+B12) -> C22 +=
        lin(A, a21, lda, A, a11, lda, -1, W, ta, hk, hm, hk);
        lin(B, b11, ldb, B, b12, ldb, +1, W, tb, hn, hk, hn);
        prod(ar, W, ta, hk, W, tb, hn, p, hm, hk, hn, l1);
        addTo(C, c22, ldc, +1, W, p, hn, hm, hn);
        if (top != null) top.product("M6", "(A21-A11)(B11+B12)", "C22 +=", 22);
        // M7 = (A12-A22)(B21+B22) -> C11 +=
        lin(A, a12, lda, A, a22, lda, -1, W, ta, hk, hm, hk);
        lin(B, b21, ldb, B, b22, ldb, +1, W, tb, hn, hk, hn);
        prod(ar, W, ta, hk, W, tb, hn, p, hm, hk, hn, l1);
        addTo(C, c11, ldc, +1, W, p, hn, hm, hn);
        if (top != null) top.product("M7", "(A12-A22)(B21+B22)", "C11 +=", 11);

        ar.reset(mark);
    }
}

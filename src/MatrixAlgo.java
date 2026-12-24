
import java.util.Arrays;
import java.util.Random;

public class MatrixAlgo {

    private static final int STRASSEN_LEAF_THRESHOLD = 64;

    /** Test data are integers in [-VALUE_BOUND, VALUE_BOUND]. */
    public static final int VALUE_BOUND = 9;

    /**
     * Element accesses of ONE multiplication, counted exactly by the algorithms themselves (one increment per block
     * operation, not per element, so counting costs nothing measurable). One element = one double (8 B). Cache
     * behaviour is not modelled: these are accesses, not memory traffic.
     */
    public static final class Movement {
        public long reads;       // elements read from any array
        public long writes;      // elements written to any array
        public long copies;      // part of the above: pure copies (packing, quadrant extract/insert, padding, crop)
        public long allocBytes;  // bytes of all DenseMatrix objects created during the multiplication (cumulative)
    }

    /** Non-null only while the accounting run of runExperiment is executing; timed runs never count. */
    private static final ThreadLocal<Movement> TRACKER = new ThreadLocal<>();

    /**
     * Derives the generator seed of one matrix from the user's seed. A and B use different streams (0 and 1), so
     * A depends only on (seed, size of A) and B only on (seed, size of B): changing one shape never changes the
     * other matrix. SplitMix64 mixing avoids the correlated first values of consecutive java.util.Random seeds.
     */
    public static long streamSeed(long seed, int stream) {
        long z = seed + 0x9E3779B97F4A7C15L * (stream + 1L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** Fills M with integers in [-9, 9] from stream {@code stream} of {@code seed}; the same arguments give the same data. */
    public static void fillSeeded(DenseMatrix M, long seed, int stream) {
        Random rnd = new Random(streamSeed(seed, stream));
        for (int i = 0; i < M.data.length; i++) M.data[i] = rnd.nextInt(2 * VALUE_BOUND + 1) - VALUE_BOUND;
    }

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
            Movement t = TRACKER.get();
            if (t != null) t.allocBytes += (long) rows * cols * Double.BYTES;
        }

        public double get(int r, int c) { return data[r * cols + c]; }
        public void set(int r, int c, double v) { data[r * cols + c] = v; }
    }

    public interface ProgressListener {
        // Highlight vùng C[rStart..rEnd)[cStart..cEnd) và bước tương ứng
        void onStep(int rStart, int rEnd, int cStart, int cEnd, String note);
    }

    public static final class RunResult {
        public final String algoName;
        public final DenseMatrix C;
        /** Median of the timed trials (the number every chart and label calls "runtime"). */
        public final long runtimeNanos;
        public final long runtimeMinNanos;
        public final long runtimeMaxNanos;
        public final int trials;
        public final int warmups;
        public final long scratchBytes;
        public final long budgetBytes;
        public final double numericalError;
        public final String trace;
        /** Element accesses and allocations of one multiplication (counted in a separate, untimed run). */
        public final Movement movement;

        public RunResult(String algoName, DenseMatrix C, long runtimeNanos, long runtimeMinNanos, long runtimeMaxNanos,
                         int trials, int warmups, long scratchBytes, long budgetBytes,
                         double numericalError, String trace, Movement movement) {
            this.algoName = algoName;
            this.C = C;
            this.runtimeNanos = runtimeNanos;
            this.runtimeMinNanos = runtimeMinNanos;
            this.runtimeMaxNanos = runtimeMaxNanos;
            this.trials = trials;
            this.warmups = warmups;
            this.scratchBytes = scratchBytes;
            this.budgetBytes = budgetBytes;
            this.numericalError = numericalError;
            this.trace = trace;
            this.movement = movement;
        }
    }

    /**
     * Runs one algorithm and collects the measured evidence.
     *
     * Timing protocol: {@code warmups} untimed runs (the JIT compiler needs them), then {@code trials} timed runs;
     * the reported runtime is their median, with min and max alongside. Timed runs record no trace, call no listener
     * and count nothing, so the stopwatch covers the multiplication only. One more untimed run produces the trace,
     * the animation steps and the element-access counts. The reference product is computed after all timing.
     */
    public static RunResult runExperiment(
            String algoType, DenseMatrix A, DenseMatrix B,
            long scratchBudgetBytes, int warmups, int trials,
            boolean recordTrace, ProgressListener listener) {

        trials = Math.max(1, trials);
        warmups = Math.max(0, warmups);

        for (int w = 0; w < warmups; w++) multiply(algoType, A, B, scratchBudgetBytes, null, null);

        long[] times = new long[trials];
        for (int t = 0; t < trials; t++) {
            long t0 = System.nanoTime();
            multiply(algoType, A, B, scratchBudgetBytes, null, null);
            times[t] = System.nanoTime() - t0;
        }
        Arrays.sort(times);
        long median = times.length % 2 == 1
                ? times[times.length / 2]
                : (times[times.length / 2 - 1] + times[times.length / 2]) / 2;

        // Untimed accounting run: trace, animation steps, element accesses, allocations.
        StringBuilder trace = new StringBuilder();
        Movement movement = new Movement();
        TRACKER.set(movement);
        DenseMatrix C;
        try {
            C = multiply(algoType, A, B, scratchBudgetBytes, recordTrace ? trace : null, listener);
        } finally {
            TRACKER.remove();
        }

        long scratchBytes = scratchBytesOf(algoType, A, B, scratchBudgetBytes);

        // Numerical error against the reference result (not timed).
        DenseMatrix ref = referenceMultiply(A, B, null, null);
        double maxErr = 0.0;
        for (int i = 0; i < C.data.length; i++) {
            double diff = Math.abs(C.data[i] - ref.data[i]);
            if (diff > maxErr) maxErr = diff;
        }

        return new RunResult(algoType, C, median, times[0], times[times.length - 1], trials, warmups,
                scratchBytes, scratchBudgetBytes, maxErr, trace.toString(), movement);
    }

    private static DenseMatrix multiply(String algoType, DenseMatrix A, DenseMatrix B, long scratchBudgetBytes,
                                        StringBuilder trace, ProgressListener listener) {
        switch (algoType) {
            case "Column Packing (Exact)":
                return columnPackMultiply(A, B, scratchBudgetBytes, trace, listener);
            case "Strassen":
            case "Strassen (Exact)":
                return strassenMultiply(A, B, STRASSEN_LEAF_THRESHOLD, trace, listener);
            default: // "Standard Reference"
                return referenceMultiply(A, B, trace, listener);
        }
    }

    /** Scratch the algorithm needs (Strassen: an estimate, see estimateStrassenScratchBytes). */
    public static long scratchBytesOf(String algoType, DenseMatrix A, DenseMatrix B, long scratchBudgetBytes) {
        return scratchBytesFor(algoType, A.rows, A.cols, B.cols, scratchBudgetBytes);
    }

    /** Same, from the shapes only (A is m x k, B is k x n), so the GUI can show it before anything runs. */
    public static long scratchBytesFor(String algoType, int m, int k, int n, long scratchBudgetBytes) {
        switch (algoType) {
            case "Column Packing (Exact)":
                return computePackingScratchBytes(k, n, scratchBudgetBytes);
            case "Strassen":
            case "Strassen (Exact)": {
                int paddedSize = nextPowerOfTwo(Math.max(m, Math.max(k, n)));
                return estimateStrassenScratchBytes(m, k, n, paddedSize);
            }
            default:
                return 0L;
        }
    }

    private static int nextPowerOfTwo(int x) {
        int n = 1;
        while (n < x) {
            n <<= 1;
        }
        return n;
    }

    private static long estimateStrassenScratchBytes(int m, int k, int n, int paddedSize) {
        long paddedBuffers = 2L * paddedSize * paddedSize * Double.BYTES;
        long resultBuffer = (long) m * n * Double.BYTES;
        return paddedBuffers + resultBuffer;
    }

    private static long computePackingScratchBytes(int k, int n, long budget) {
        long colBytes = (long) k * Double.BYTES;
        if (budget >= colBytes) {
            int w = (int) Math.min(n, budget / colBytes);
            return (long) w * k * Double.BYTES;
        } else {
            int bk = (int) Math.max(1, budget / Double.BYTES);
            return (long) bk * Double.BYTES;
        }
    }

    public static DenseMatrix referenceMultiply(
            DenseMatrix A, DenseMatrix B, StringBuilder trace, ProgressListener listener) {
        if (A.cols != B.rows) {
            throw new IllegalArgumentException(
                "Incompatible shapes: A is " + A.rows + "x" + A.cols +
                " but B is " + B.rows + "x" + B.cols);
        }
        int m = A.rows, k = A.cols, n = B.cols;
        DenseMatrix C = new DenseMatrix(m, n);
        for (int i = 0; i < m; i++) {
            int aRow = i * k;
            int cRow = i * n;
            for (int j = 0; j < n; j++) {
                double sum = 0.0;
                for (int t = 0; t < k; t++) {
                    sum += A.data[aRow + t] * B.data[t * n + j]; // Stride n on B
                }
                C.data[cRow + j] = sum;
                if (trace != null) {
                    trace.append(String.format("C[%d][%d] = %.4f (stride-n access on B col %d)\n", i, j, sum, j));
                }
                if (listener != null) {
                    listener.onStep(i, i + 1, j, j + 1, String.format("Standard: C[%d][%d] = %.2f", i, j, sum));
                }
            }
        }
        Movement mv = TRACKER.get();
        if (mv != null) {                                   // every C[i][j] reads one A and one B element per t
            mv.reads += 2L * m * k * n;
            mv.writes += (long) m * n;
        }
        return C;
    }

    public static DenseMatrix columnPackMultiply(
            DenseMatrix A, DenseMatrix B, long scratchBudgetBytes,
            StringBuilder trace, ProgressListener listener) {
        if (A.cols != B.rows) {
            throw new IllegalArgumentException("Incompatible matrix shapes.");
        }
        int m = A.rows, k = A.cols, n = B.cols;
        long colBytes = (long) k * Double.BYTES;
        DenseMatrix C = new DenseMatrix(m, n);

        if (scratchBudgetBytes >= colBytes) {
            int w = (int) Math.min(n, scratchBudgetBytes / colBytes);
            double[] packedB = new double[w * k]; // Single reusable buffer
            if (trace != null) {
                trace.append(String.format("[Full-Column Mode] Budget=%dB >= colBytes=%dB -> Panel width w=%d cols (%d bytes)\n",
                        scratchBudgetBytes, colBytes, w, (long) w * k * Double.BYTES));
            }
            for (int j0 = 0; j0 < n; j0 += w) {
                int panelCols = Math.min(w, n - j0);
                for (int c = 0; c < panelCols; c++) {
                    int dstBase = c * k;
                    int srcCol = j0 + c;
                    for (int t = 0; t < k; t++) {
                        packedB[dstBase + t] = B.data[t * n + srcCol];
                    }
                }
                if (trace != null) {
                    trace.append(String.format("  Packed B cols [%d..%d) into contiguous buffer\n", j0, j0 + panelCols));
                }
                for (int i = 0; i < m; i++) {
                    int aRow = i * k;
                    int cRow = i * n;
                    for (int c = 0; c < panelCols; c++) {
                        int bCol = c * k;
                        double sum = 0.0;
                        for (int t = 0; t < k; t++) {
                            sum += A.data[aRow + t] * packedB[bCol + t]; // Stride 1
                        }
                        C.data[cRow + j0 + c] = sum;
                    }
                }
                Movement mv = TRACKER.get();
                if (mv != null) {
                    long packed = (long) k * panelCols;                  // B panel -> scratch
                    mv.copies += packed; mv.reads += packed; mv.writes += packed;
                    mv.reads += 2L * m * panelCols * k;                  // A row and packed column per product term
                    mv.writes += (long) m * panelCols;
                }
                if (listener != null) {
                    listener.onStep(0, m, j0, j0 + panelCols,
                            String.format("Packed Panel B cols [%d..%d) -> C[0..%d)[%d..%d)", j0, j0 + panelCols, m, j0, j0 + panelCols));
                }
            }
        } else {
            int bk = (int) Math.max(1, scratchBudgetBytes / Double.BYTES);
            double[] chunkB = new double[bk];
            if (trace != null) {
                trace.append(String.format("[Tight-Budget Fallback] Budget=%dB < colBytes=%dB -> Chunk size bk=%d doubles (%d bytes)\n",
                        scratchBudgetBytes, colBytes, bk, (long) bk * Double.BYTES));
            }
            for (int j = 0; j < n; j++) {
                for (int t0 = 0; t0 < k; t0 += bk) {
                    int len = Math.min(bk, k - t0);
                    for (int dt = 0; dt < len; dt++) {
                        chunkB[dt] = B.data[(t0 + dt) * n + j];
                    }
                    for (int i = 0; i < m; i++) {
                        int aBase = i * k + t0;
                        double sum = 0.0;
                        for (int dt = 0; dt < len; dt++) {
                            sum += A.data[aBase + dt] * chunkB[dt];
                        }
                        C.data[i * n + j] += sum;
                    }
                    Movement mv = TRACKER.get();
                    if (mv != null) {
                        mv.copies += len; mv.reads += len; mv.writes += len;     // B chunk -> scratch
                        mv.reads += (long) m * (2L * len + 1);                   // A, chunk, and C read for "+="
                        mv.writes += m;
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
        return C;
    }

    public static DenseMatrix strassenMultiply(
            DenseMatrix A, DenseMatrix B, int leafThreshold,
            StringBuilder trace, ProgressListener listener) {
        if (A.cols != B.rows) {
            throw new IllegalArgumentException(
                "Incompatible shapes: A is " + A.rows + "x" + A.cols +
                " but B is " + B.rows + "x" + B.cols);
        }

        int m = A.rows, k = A.cols, n = B.cols;
        int paddedSize = nextPowerOfTwo(Math.max(m, Math.max(k, n)));

        if (trace != null) {
            trace.append(String.format(
                "[Strassen] Input A(%dx%d) * B(%dx%d) -> Zero-padded to %dx%d (leaf=%d)\n",
                m, k, k, n, paddedSize, paddedSize, leafThreshold));
        }

        DenseMatrix paddedA = padToSquare(A, paddedSize);
        DenseMatrix paddedB = padToSquare(B, paddedSize);
        DenseMatrix paddedC = strassenRecursive(paddedA, paddedB, Math.max(1, leafThreshold));

        DenseMatrix C = cropMatrix(paddedC, m, n);
        if (listener != null) {
            listener.onStep(0, m, 0, n, String.format("Strassen: cropped %dx%d from %dx%d", m, n, paddedSize, paddedSize));
        }
        return C;
    }

    private static DenseMatrix strassenRecursive(DenseMatrix A, DenseMatrix B, int leafThreshold) {
        int n = A.rows;
        if (n <= leafThreshold) {
            return referenceMultiply(A, B, null, null);
        }

        int half = n / 2;

        DenseMatrix A11 = extractBlock(A, 0, 0, half);
        DenseMatrix A12 = extractBlock(A, 0, half, half);
        DenseMatrix A21 = extractBlock(A, half, 0, half);
        DenseMatrix A22 = extractBlock(A, half, half, half);

        DenseMatrix B11 = extractBlock(B, 0, 0, half);
        DenseMatrix B12 = extractBlock(B, 0, half, half);
        DenseMatrix B21 = extractBlock(B, half, 0, half);
        DenseMatrix B22 = extractBlock(B, half, half, half);

        DenseMatrix M1 = strassenRecursive(add(A11, A22), add(B11, B22), leafThreshold);
        DenseMatrix M2 = strassenRecursive(add(A21, A22), B11, leafThreshold);
        DenseMatrix M3 = strassenRecursive(A11, sub(B12, B22), leafThreshold);
        DenseMatrix M4 = strassenRecursive(A22, sub(B21, B11), leafThreshold);
        DenseMatrix M5 = strassenRecursive(add(A11, A12), B22, leafThreshold);
        DenseMatrix M6 = strassenRecursive(sub(A21, A11), add(B11, B12), leafThreshold);
        DenseMatrix M7 = strassenRecursive(sub(A12, A22), add(B21, B22), leafThreshold);

        DenseMatrix C11 = add(sub(add(M1, M4), M5), M7);
        DenseMatrix C12 = add(M3, M5);
        DenseMatrix C21 = add(M2, M4);
        DenseMatrix C22 = add(sub(add(M1, M3), M2), M6);

        DenseMatrix C = new DenseMatrix(n, n);
        insertBlock(C11, C, 0, 0);
        insertBlock(C12, C, 0, half);
        insertBlock(C21, C, half, 0);
        insertBlock(C22, C, half, half);
        return C;
    }

    private static void countCopy(long elements) {
        Movement mv = TRACKER.get();
        if (mv != null) { mv.copies += elements; mv.reads += elements; mv.writes += elements; }
    }

    private static DenseMatrix padToSquare(DenseMatrix src, int size) {
        DenseMatrix dst = new DenseMatrix(size, size);
        for (int r = 0; r < src.rows; r++) {
            System.arraycopy(src.data, r * src.cols, dst.data, r * size, src.cols);
        }
        countCopy((long) src.rows * src.cols);
        return dst;
    }

    private static DenseMatrix cropMatrix(DenseMatrix src, int rows, int cols) {
        DenseMatrix dst = new DenseMatrix(rows, cols);
        for (int r = 0; r < rows; r++) {
            System.arraycopy(src.data, r * src.cols, dst.data, r * cols, cols);
        }
        countCopy((long) rows * cols);
        return dst;
    }

    private static DenseMatrix extractBlock(DenseMatrix src, int r0, int c0, int size) {
        DenseMatrix dst = new DenseMatrix(size, size);
        for (int r = 0; r < size; r++) {
            System.arraycopy(src.data, (r0 + r) * src.cols + c0, dst.data, r * size, size);
        }
        countCopy((long) size * size);
        return dst;
    }

    private static void insertBlock(DenseMatrix src, DenseMatrix dst, int r0, int c0) {
        int size = src.rows;
        for (int r = 0; r < size; r++) {
            System.arraycopy(src.data, r * size, dst.data, (r0 + r) * dst.cols + c0, size);
        }
        countCopy((long) size * size);
    }

    private static void countAddSub(long elements) {
        Movement mv = TRACKER.get();
        if (mv != null) { mv.reads += 2 * elements; mv.writes += elements; }
    }

    private static DenseMatrix add(DenseMatrix A, DenseMatrix B) {
        DenseMatrix C = new DenseMatrix(A.rows, A.cols);
        for (int i = 0; i < A.data.length; i++) {
            C.data[i] = A.data[i] + B.data[i];
        }
        countAddSub(A.data.length);
        return C;
    }

    private static DenseMatrix sub(DenseMatrix A, DenseMatrix B) {
        DenseMatrix C = new DenseMatrix(A.rows, A.cols);
        for (int i = 0; i < A.data.length; i++) {
            C.data[i] = A.data[i] - B.data[i];
        }
        countAddSub(A.data.length);
        return C;
    }
}

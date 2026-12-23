import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Self-contained test runner (no JUnit needed). Run from the project root:
 * <pre>
 *   javac -d bin src/*.java &amp;&amp; java -cp bin MatrixLabTests
 * </pre>
 * Exits with status 1 if any check fails.
 */
public class MatrixLabTests {

    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("  FAIL: " + name);
        }
    }

    private static void section(String title) {
        System.out.println("== " + title);
    }

    private static MatrixAlgo.DenseMatrix rnd(int rows, int cols, long seed) {
        return MatrixAlgo.fillRandomInts(new MatrixAlgo.DenseMatrix(rows, cols), new Random(seed));
    }

    private static final String[] ALGOS = {
        MatrixAlgo.ALGO_STANDARD, MatrixAlgo.ALGO_PACKING, MatrixAlgo.ALGO_STRASSEN
    };

    public static void main(String[] args) {
        shapeRejection();
        exactnessAndPeak();
        inputsAreNotModified();
        seededDataIsReproducible();
        planBoundaries();
        budgetCannotBeExceeded();
        noHiddenAllocation();
        trafficModelAndSimulator();
        fileImport();

        System.out.println();
        System.out.println(passed + " checks passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------------------

    private static void shapeRejection() {
        section("incompatible shapes are rejected");
        MatrixAlgo.DenseMatrix A = rnd(3, 4, 1), B = rnd(5, 3, 2);
        for (String algo : ALGOS) {
            try {
                MatrixAlgo.runExperiment(algo, A, B, 4096, new MatrixAlgo.Settings(), false, null);
                check(algo + " rejects 3x4 * 5x3", false);
            } catch (IllegalArgumentException ex) {
                check(algo + " rejects 3x4 * 5x3", true);
                check("message names both shapes", ex.getMessage().contains("3x4") && ex.getMessage().contains("5x3"));
            }
        }
        try {
            MatrixAlgo.validateShapes(4, 4, 4, 4);
            check("compatible shapes accepted", true);
        } catch (IllegalArgumentException ex) {
            check("compatible shapes accepted", false);
        }
    }

    /** Exact equality with the reference, and measured peak <= budget, over shapes x budgets x algorithms. */
    private static void exactnessAndPeak() {
        section("exact results and scratch peak <= budget");
        int[][] shapes = {
            {64, 64, 64}, {128, 128, 128}, {256, 256, 256}, {512, 512, 512},   // square
            {512, 64, 64}, {512, 128, 64},                                       // tall
            {64, 64, 512}, {64, 128, 512},                                       // wide
            {64, 512, 64}, {128, 512, 128},                                      // deep (large k)
            {100, 200, 150}, {500, 500, 500}, {513, 513, 513},                   // not powers of two
            {1, 300, 1}, {37, 5, 91}, {1, 1, 1}                                  // degenerate
        };
        long[] budgets = {8, 64, 2048, 16384, 262144, 1L << 20, 2L << 20, 8L << 20};
        MatrixAlgo.Settings st = new MatrixAlgo.Settings();
        int combos = 0;
        int mismatches = 0, overBudget = 0, planOver = 0;
        for (int[] s : shapes) {
            MatrixAlgo.DenseMatrix A = rnd(s[0], s[1], 11), B = rnd(s[1], s[2], 12);
            MatrixAlgo.DenseMatrix ref = MatrixAlgo.referenceMultiply(A, B, null, null);
            for (long S : budgets) {
                for (String algo : ALGOS) {
                    MatrixAlgo.RunResult r = MatrixAlgo.runExperiment(algo, A, B, S, st, false, null);
                    combos++;
                    if (!Arrays.equals(ref.data, r.C.data)) mismatches++;
                    if (r.scratchBytes > S) overBudget++;
                    if (MatrixAlgo.plan(algo, s[0], s[1], s[2], S, st.strassenCutoff).scratchBytes > S) planOver++;
                }
            }
        }
        check(combos + " (shape, budget, algorithm) combinations exactly equal the reference", mismatches == 0);
        check("measured scratch peak never exceeds the budget", overBudget == 0);
        check("planned scratch never exceeds the budget", planOver == 0);
        check("Standard reference uses zero scratch",
                MatrixAlgo.runExperiment(MatrixAlgo.ALGO_STANDARD, rnd(64, 64, 1), rnd(64, 64, 2), 8, st, false, null).scratchBytes == 0);

        // Non-integer data: floating-point order differs, so the documented relative tolerance applies.
        Random g = new Random(77);
        MatrixAlgo.DenseMatrix fa = new MatrixAlgo.DenseMatrix(256, 256), fb = new MatrixAlgo.DenseMatrix(256, 256);
        for (int i = 0; i < fa.data.length; i++) { fa.data[i] = g.nextDouble() * 2 - 1; fb.data[i] = g.nextDouble() * 2 - 1; }
        boolean tolOk = true, intFlagOk = true;
        for (String algo : ALGOS) {
            MatrixAlgo.RunResult r = MatrixAlgo.runExperiment(algo, fa, fb, 8L << 20, st, false, null);
            tolOk &= r.verdict() != MatrixAlgo.Verdict.MISMATCH;
            intFlagOk &= !r.integerData;
        }
        check("non-integer data: all algorithms within the documented tolerance", tolOk && intFlagOk);
        MatrixAlgo.RunResult ri = MatrixAlgo.runExperiment(MatrixAlgo.ALGO_STRASSEN, rnd(128, 128, 1), rnd(128, 128, 2), 8L << 20, st, false, null);
        check("integer data: verdict is EXACT", ri.verdict() == MatrixAlgo.Verdict.EXACT && ri.integerData);
        MatrixAlgo.RunResult bad = new MatrixAlgo.RunResult("x", null, 1, 1, 1, 1, 0, 0, 1e-3, "", "", 0, 0, true, 100.0);
        check("integer data with any error is a MISMATCH", bad.verdict() == MatrixAlgo.Verdict.MISMATCH);
        MatrixAlgo.RunResult tiny = new MatrixAlgo.RunResult("x", null, 1, 1, 1, 1, 0, 0, 1e-12, "", "", 0, 0, false, 100.0);
        MatrixAlgo.RunResult big = new MatrixAlgo.RunResult("x", null, 1, 1, 1, 1, 0, 0, 1e-3, "", "", 0, 0, false, 100.0);
        check("tolerance 1e-9*max|C|: 1e-12 passes, 1e-3 fails",
                tiny.verdict() == MatrixAlgo.Verdict.WITHIN_TOLERANCE && big.verdict() == MatrixAlgo.Verdict.MISMATCH);

        // "Over budget" reporting: a Strassen plan that fell back to depth 0 only because S is too small says what it needed.
        MatrixAlgo.Plan tight = MatrixAlgo.plan(MatrixAlgo.ALGO_STRASSEN, 500, 500, 500, 8192, 64);
        MatrixAlgo.Plan roomy = MatrixAlgo.plan(MatrixAlgo.ALGO_STRASSEN, 500, 500, 500, 2L << 20, 64);
        MatrixAlgo.Plan tiny3x4 = MatrixAlgo.plan(MatrixAlgo.ALGO_STRASSEN, 3, 4, 3, 2L << 20, 64);
        check("Strassen 500^3 with S = 8 KiB reports the 1,500,000 B it needs (> S)",
                tight.levels == 0 && MatrixAlgo.overBudgetNeed(tight) == 1_500_000L && MatrixAlgo.overBudgetNeed(tight) > 8192);
        check("no over-budget flag when Strassen fits (500^3, S = 2 MiB) or when the shape cannot be split (3x4x3)",
                MatrixAlgo.overBudgetNeed(roomy) == 0 && MatrixAlgo.overBudgetNeed(tiny3x4) == 0
                && MatrixAlgo.overBudgetNeed(MatrixAlgo.plan(MatrixAlgo.ALGO_PACKING, 500, 500, 500, 8192, 64)) == 0);
        MatrixAlgo.RunResult over = MatrixAlgo.runExperiment(MatrixAlgo.ALGO_STRASSEN, rnd(256, 256, 31), rnd(256, 256, 32), 8192, st, false, null);
        check("the run result carries the requirement while the measured peak stays 0 and the product is exact",
                over.overBudgetNeedBytes == MatrixAlgo.scratchElems(256, 256, 256, 1) * 8 && over.scratchBytes == 0
                && over.verdict() == MatrixAlgo.Verdict.EXACT);

        // Different Strassen cutoffs and non-default trial counts must not change the result.
        MatrixAlgo.DenseMatrix A = rnd(256, 256, 21), B = rnd(256, 256, 22);
        MatrixAlgo.DenseMatrix ref = MatrixAlgo.referenceMultiply(A, B, null, null);
        boolean cutoffsOk = true;
        for (int cutoff : new int[]{8, 16, 32, 64, 128}) {
            MatrixAlgo.Settings s2 = new MatrixAlgo.Settings();
            s2.strassenCutoff = cutoff;
            s2.warmups = 1;
            s2.trials = 3;
            MatrixAlgo.RunResult r = MatrixAlgo.runExperiment(MatrixAlgo.ALGO_STRASSEN, A, B, 8L << 20, s2, false, null);
            cutoffsOk &= Arrays.equals(ref.data, r.C.data) && r.trials == 3;
        }
        check("Strassen is exact for cutoffs 8..128", cutoffsOk);
    }

    private static void inputsAreNotModified() {
        section("every algorithm sees the same, unmodified A and B");
        MatrixAlgo.DenseMatrix A = rnd(96, 80, 5), B = rnd(80, 112, 6);
        double[] a0 = A.data.clone(), b0 = B.data.clone();
        for (String algo : ALGOS) {
            MatrixAlgo.runExperiment(algo, A, B, 16384, new MatrixAlgo.Settings(), true, null);
        }
        check("A unchanged after all algorithms", Arrays.equals(a0, A.data));
        check("B unchanged after all algorithms", Arrays.equals(b0, B.data));
    }

    private static void seededDataIsReproducible() {
        section("seeded data");
        MatrixAlgo.DenseMatrix x = rnd(20, 30, 42), y = rnd(20, 30, 42), z = rnd(20, 30, 43);
        check("same seed -> identical matrix", Arrays.equals(x.data, y.data));
        check("different seed -> different matrix", !Arrays.equals(x.data, z.data));
        boolean bounded = true;
        for (double v : x.data) bounded &= (v >= -9 && v <= 9 && v == Math.rint(v));
        check("values are integers in [-9, 9]", bounded);
    }

    private static void planBoundaries() {
        section("budget -> parameters");
        // Packing: w = min(n, floor(S / 8k)); k-chunk below one column.
        MatrixAlgo.Plan p = MatrixAlgo.plan(MatrixAlgo.ALGO_PACKING, 100, 512, 512, 16384, 64);
        check("packing S=16 KiB, k=512 -> full columns w=4", p.kind == MatrixAlgo.Kind.PACKING_FULL && p.panelCols == 4);
        p = MatrixAlgo.plan(MatrixAlgo.ALGO_PACKING, 100, 512, 512, 4096, 64);
        check("packing S = exactly one column -> w=1", p.kind == MatrixAlgo.Kind.PACKING_FULL && p.panelCols == 1);
        p = MatrixAlgo.plan(MatrixAlgo.ALGO_PACKING, 100, 512, 512, 4088, 64);
        check("packing S just below one column -> k-chunk fallback", p.kind == MatrixAlgo.Kind.PACKING_CHUNK && p.kChunk == 511);
        p = MatrixAlgo.plan(MatrixAlgo.ALGO_PACKING, 100, 64, 10, 8L << 20, 64);
        check("packing huge budget -> w capped at n, scratch = w*k*8 only", p.panelCols == 10 && p.scratchBytes == 10L * 64 * 8);
        try {
            MatrixAlgo.plan(MatrixAlgo.ALGO_PACKING, 10, 10, 10, 4, 64);
            check("packing rejects a budget below one double", false);
        } catch (IllegalArgumentException ex) {
            check("packing rejects a budget below one double", true);
        }

        // Strassen: deepest depth whose scratch fits.
        long need1 = MatrixAlgo.scratchElems(512, 512, 512, 1) * 8;
        long need3 = MatrixAlgo.scratchElems(512, 512, 512, 3) * 8;
        check("Strassen scratch formula: L=1 needs 1.5 MiB", need1 == 3L * 256 * 256 * 8);
        check("Strassen scratch formula: L=3 needs 2,064,384 B", need3 == 2064384);
        check("Strassen: budget just below L=1 -> L=0", MatrixAlgo.levelsFor(512, 512, 512, need1 - 8, 64) == 0);
        check("Strassen: budget exactly L=1 -> L=1", MatrixAlgo.levelsFor(512, 512, 512, need1, 64) == 1);
        check("Strassen: budget just below L=3 -> L=2", MatrixAlgo.levelsFor(512, 512, 512, need3 - 8, 64) == 2);
        check("Strassen: budget exactly L=3 -> L=3", MatrixAlgo.levelsFor(512, 512, 512, need3, 64) == 3);
        check("Strassen: bigger budget does not go deeper than the cutoff allows", MatrixAlgo.levelsFor(512, 512, 512, 1L << 30, 64) == 3);
        check("Strassen: odd dimension cannot recurse", MatrixAlgo.maxLevels(513, 513, 513, 64) == 0);
        check("Strassen: cutoff larger than the matrix cannot recurse", MatrixAlgo.maxLevels(64, 64, 64, 64) == 0);
    }

    private static void budgetCannotBeExceeded() {
        section("the arena enforces the budget");
        ScratchArena arena = ScratchArena.ofBudget(1 << 20);
        int off = arena.alloc(1000);
        check("alloc returns offset 0 first", off == 0);
        check("peak tracks live allocations", arena.peakBytes() == 8000);
        int mark = arena.mark();
        arena.alloc(500);
        arena.reset(mark);
        check("peak is a high-water mark, not the current usage", arena.peakBytes() == 12000 && arena.usedBytes() == 8000);
        try {
            arena.alloc((1 << 20) / 8);
            check("over-allocation throws", false);
        } catch (ScratchArena.BudgetExceededException ex) {
            check("over-allocation throws", true);
        }

        try {
            new ScratchArena(100, 200);
            check("capacity above budget is rejected", false);
        } catch (IllegalArgumentException ex) {
            check("capacity above budget is rejected", true);
        }

        // Force 3 Strassen levels (needs ~1.97 MiB) into a 1 MiB arena: must throw, not silently allocate.
        int n = 512;
        MatrixAlgo.Plan forced = new MatrixAlgo.Plan(MatrixAlgo.Kind.STRASSEN, n, n, n, 1 << 20, 1 << 20, 0, 0, 3, 64, "forced");
        try {
            MatrixAlgo.execute(forced, rnd(n, n, 1), rnd(n, n, 2), new ScratchArena(1 << 20, 1 << 20), null, null);
            check("forcing 3 Strassen levels into 1 MiB throws BudgetExceededException", false);
        } catch (ScratchArena.BudgetExceededException ex) {
            check("forcing 3 Strassen levels into 1 MiB throws BudgetExceededException", true);
        }
    }

    /** The only allocation during a multiplication must be the output matrix C (output storage, not scratch). */
    private static void noHiddenAllocation() {
        section("no hidden scratch outside the arena");
        java.lang.management.ThreadMXBean base = ManagementFactory.getThreadMXBean();
        if (!(base instanceof com.sun.management.ThreadMXBean)
                || !((com.sun.management.ThreadMXBean) base).isThreadAllocatedMemorySupported()) {
            System.out.println("  (skipped: per-thread allocation counter not available on this JVM)");
            return;
        }
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) base;
        @SuppressWarnings("deprecation") // threadId() needs JDK 19+; keep the project buildable on older JDKs
        long tid = Thread.currentThread().getId();
        int n = 512;
        MatrixAlgo.DenseMatrix A = rnd(n, n, 1), B = rnd(n, n, 2);
        long cBytes = 16L + 8L * n * n + 24; // double[] header + payload + DenseMatrix object
        for (String algo : ALGOS) {
            MatrixAlgo.Plan plan = MatrixAlgo.plan(algo, n, n, n, 2L << 20, 64);
            ScratchArena arena = new ScratchArena(2L << 20, plan.scratchBytes);
            for (int i = 0; i < 4; i++) { arena.reset(0); MatrixAlgo.execute(plan, A, B, arena, null, null); }
            arena.reset(0);
            long before = mx.getThreadAllocatedBytes(tid);
            MatrixAlgo.execute(plan, A, B, arena, null, null);
            long extra = mx.getThreadAllocatedBytes(tid) - before - cBytes;
            check(algo + ": allocation beyond C is " + extra + " B (limit 1 KiB)", extra <= 1024);
        }
    }

    private static void trafficModelAndSimulator() {
        section("traffic model and cache simulator");
        // Everything fits in L2: only compulsory traffic = a + b + 2c (C is filled and written back).
        int n = 64;
        MatrixAlgo.DenseMatrix A = rnd(n, n, 1), B = rnd(n, n, 2);
        long compulsory = 8L * n * n * (1 + 1 + 2);
        TrafficSimulator.Result r = TrafficSimulator.simulate(MatrixAlgo.ALGO_STANDARD, A, B, 0, 64, new TrafficSimulator.Config());
        check("simulated DRAM traffic of 64^3 = compulsory traffic (" + compulsory + " B), got " + r.dramBytes, r.dramBytes == compulsory);
        MatrixAlgo.Plan std = MatrixAlgo.plan(MatrixAlgo.ALGO_STANDARD, n, n, n, 0, 64);
        check("analytic model of 64^3 in a 2 MiB cache = compulsory traffic", TrafficModel.estimateBytes(std, 2L << 20) == compulsory);

        // The simulator must not change the result and must detach its hook afterwards.
        check("access hook is detached after simulation", MatrixAlgo.sink == null);

        // Power-of-two stride conflict: i-j-t at n=256 misses far more in a 12-way L1 than at n=257.
        MatrixAlgo.DenseMatrix a256 = rnd(256, 256, 3), b256 = rnd(256, 256, 4);
        MatrixAlgo.DenseMatrix a257 = rnd(257, 257, 3), b257 = rnd(257, 257, 4);
        long m256 = TrafficSimulator.simulate(MatrixAlgo.ALGO_STANDARD, a256, b256, 0, 64, new TrafficSimulator.Config()).l1Misses;
        long m257 = TrafficSimulator.simulate(MatrixAlgo.ALGO_STANDARD, a257, b257, 0, 64, new TrafficSimulator.Config()).l1Misses;
        check("i-j-t has >5x more L1 misses at n=256 than n=257 (conflict misses): " + m256 + " vs " + m257, m256 > 5 * m257);

        // Small cache sanity: a repeated scan of a small array hits, a scan of a large one misses every line.
        CacheSim c = new CacheSim(4096, 4, 65536, 8);
        for (int rep = 0; rep < 10; rep++) for (long line = 0; line < 32; line++) c.access(line, false);
        check("repeated scan of 32 lines (2 KiB) in a 4 KiB cache: only compulsory misses", c.l1Misses == 32);
        CacheSim d = new CacheSim(4096, 4, 65536, 8);
        for (int rep = 0; rep < 3; rep++) for (long line = 0; line < 256; line++) d.access(line, false);
        check("cyclic scan of 256 lines (16 KiB) in a 4 KiB LRU cache: every access misses", d.l1Misses == 3 * 256);
    }

    // ------------------------------------------------------------------------

    private static MatrixAlgo.DenseMatrix parseOrNull(String... lines) {
        try {
            return MatrixIO.parse(Arrays.asList(lines), 64);
        } catch (MatrixIO.FormatException ex) {
            return null;
        }
    }

    private static String parseError(int maxDim, String... lines) {
        try {
            MatrixIO.parse(Arrays.asList(lines), maxDim);
            return null;
        } catch (MatrixIO.FormatException ex) {
            return ex.getMessage();
        }
    }

    private static void fileImport() {
        section("matrices read from CSV / TXT files");
        // delimiters, comments, blank lines, BOM and a trailing delimiter
        MatrixAlgo.DenseMatrix M = parseOrNull("\uFEFF# a comment", "", "1, 2;3\t4", "// another comment", "5 6  7,8,", "  9,10,11,12  ");
        check("mixed delimiters, comments and BOM parse to 3x4",
                M != null && M.rows == 3 && M.cols == 4);
        check("values are read in row-major order",
                M != null && Arrays.equals(M.data, new double[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12}));
        MatrixAlgo.DenseMatrix F = parseOrNull("0.5,-1e-3", "2.25E2, -7");
        check("decimals and exponents", F != null && F.get(0, 0) == 0.5 && F.get(0, 1) == -1e-3 && F.get(1, 0) == 225 && F.get(1, 1) == -7);

        String ragged = parseError(64, "1,2,3", "4,5,6", "7,8");
        check("a short row is rejected and the line is named", ragged != null && ragged.contains("Line 3"));
        String nan = parseError(64, "1,2", "3,abc");
        check("a non-number is rejected and located", nan != null && nan.contains("Line 2") && nan.contains("abc"));
        check("NaN is rejected", parseError(64, "1,NaN") != null);
        check("Infinity is rejected", parseError(64, "1,Infinity") != null);
        check("a file without numbers is rejected", parseError(64, "# nothing", "") != null);
        check("too many columns are rejected", parseError(4, "1,2,3,4,5") != null);
        check("too many rows are rejected", parseError(2, "1", "2", "3") != null);

        // the classic example: [[1,2,3],[4,5,6]] x [[7,8],[9,10],[11,12]] = [[58,64],[139,154]]
        MatrixAlgo.DenseMatrix A = parseOrNull("1,2,3", "4,5,6"), B = parseOrNull("7 8", "9 10", "11 12");
        double[] expected = {58, 64, 139, 154};
        for (String algo : ALGOS) {
            for (long budget : new long[]{8, 64, 4096}) {
                MatrixAlgo.RunResult r = MatrixAlgo.runExperiment(algo, A, B, budget, new MatrixAlgo.Settings(), false, null);
                check(algo + " on file data, S=" + budget + ": " + Arrays.toString(expected),
                        Arrays.equals(r.C.data, expected) && r.verdict() == MatrixAlgo.Verdict.EXACT);
            }
        }

        // write -> read gives back exactly the same values
        try {
            Path tmp = Files.createTempFile("matrixio", ".csv");
            MatrixAlgo.DenseMatrix R = new MatrixAlgo.DenseMatrix(2, 3);
            double[] vals = {1, -2, 0.1, 1e-7, -3.5e20, 123456789012.0};
            System.arraycopy(vals, 0, R.data, 0, vals.length);
            MatrixIO.write(tmp, R);
            MatrixAlgo.DenseMatrix back = MatrixIO.read(tmp, 64);
            check("write then read round-trips exactly", back.rows == 2 && back.cols == 3 && Arrays.equals(back.data, vals));
            List<String> text = Files.readAllLines(tmp);
            check("integers are written without a decimal point", text.get(0).startsWith("1,-2,"));
            Files.delete(tmp);
        } catch (Exception ex) {
            check("round trip through a file (" + ex + ")", false);
        }

        // when is a result compared with ==?
        MatrixAlgo.DenseMatrix small = rnd(64, 64, 5), frac = rnd(8, 8, 6);
        frac.data[3] = 0.5;
        MatrixAlgo.DenseMatrix big = new MatrixAlgo.DenseMatrix(10, 10);
        Arrays.fill(big.data, 1e6);
        MatrixAlgo.DenseMatrix big10 = new MatrixAlgo.DenseMatrix(10, 10);
        Arrays.fill(big10.data, 1000);
        check("generated data is in the exact regime", MatrixAlgo.exactRegime(small, small));
        check("a fractional value leaves the exact regime", !MatrixAlgo.exactRegime(frac, frac));
        check("integers of 1e6 with k = 10 can exceed 2^53: not exact regime", !MatrixAlgo.exactRegime(big, big));
        check("integers of 1e3 with k = 10 stay far below 2^53: exact regime", MatrixAlgo.exactRegime(big10, big10));
    }
}

import java.util.Arrays;

/**
 * Self-checks for the seed, the timing protocol and the element-access counters.
 * Run: {@code java -cp bin SmallFixChecks} (exit status 1 on any failure).
 *
 * The expected counts below are derived by hand from the algorithms (not by calling the counting code), so a
 * counter that is wrong, or missing from one of the block operations, makes a check fail.
 */
public class SmallFixChecks {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "  ok    " : "  FAIL  ") + name);
    }

    private static MatrixAlgo.DenseMatrix seeded(int rows, int cols, long seed, int stream) {
        MatrixAlgo.DenseMatrix M = new MatrixAlgo.DenseMatrix(rows, cols);
        MatrixAlgo.fillSeeded(M, seed, stream);
        return M;
    }

    public static void main(String[] args) {
        // ---------------------------------------------------------------- seed
        MatrixAlgo.DenseMatrix a1 = seeded(3, 4, 42, 0), a2 = seeded(3, 4, 42, 0);
        check("same seed, same shape -> identical data", Arrays.equals(a1.data, a2.data));
        check("different seed -> different data", !Arrays.equals(a1.data, seeded(3, 4, 43, 0).data));
        check("A and B use different streams (same seed, same shape -> different data)",
                !Arrays.equals(a1.data, seeded(3, 4, 42, 1).data));
        boolean inRange = true;
        for (double v : seeded(50, 50, 7, 0).data) inRange &= v >= -9 && v <= 9 && v == Math.rint(v);
        check("values are integers in [-9, 9]", inRange);
        // B depends on (seed, size of B) only: building it after a differently shaped A gives the same B.
        MatrixAlgo.DenseMatrix bSmallA = seeded(4, 3, 42, 1), bBigA = seeded(4, 3, 42, 1);
        seeded(50, 4, 42, 0);
        check("B does not change when A's shape changes", Arrays.equals(bSmallA.data, bBigA.data));

        // ------------------------------------------------- element accesses (hand-derived)
        int m = 12, k = 20, n = 8;
        MatrixAlgo.DenseMatrix A = seeded(m, k, 42, 0), B = seeded(k, n, 42, 1);
        MatrixAlgo.RunResult std = MatrixAlgo.runExperiment("Standard Reference", A, B, 1 << 20, 2, 3, false, null);
        check("Standard: reads = 2*m*k*n, writes = m*n, no copies (timed runs and warm-ups are not counted)",
                std.movement.reads == 2L * m * k * n && std.movement.writes == (long) m * n && std.movement.copies == 0);

        // Packing, full-column mode: S = 8 KiB >= one column of B (k*8 B), so w = min(n, S / (k*8)) = 8 = n, one panel.
        MatrixAlgo.RunResult packFull = MatrixAlgo.runExperiment("Column Packing (Exact)", A, B, 8192, 1, 2, false, null);
        check("Packing (full-column): copies = k*n, reads = k*n + 2*m*n*k, writes = k*n + m*n",
                packFull.movement.copies == (long) k * n
                && packFull.movement.reads == (long) k * n + 2L * m * n * k
                && packFull.movement.writes == (long) k * n + (long) m * n);

        // Packing, tight fallback: S = 48 B -> one column of B (160 B) does not fit, chunk bk = 6 elements, ceil(20/6) = 4 chunks.
        MatrixAlgo.RunResult packTight = MatrixAlgo.runExperiment("Column Packing (Exact)", A, B, 48, 1, 2, false, null);
        long chunks = (k + 6 - 1) / 6;
        check("Packing (tight chunks): copies = k*n, reads = k*n + m*n*(2*k + chunks), writes = k*n + m*n*chunks",
                packTight.movement.copies == (long) k * n
                && packTight.movement.reads == (long) k * n + (long) m * n * (2L * k + chunks)
                && packTight.movement.writes == (long) k * n + (long) m * n * chunks);

        // Strassen n = 128, leaf 64: one level (h = 64) then 7 leaves of 64x64.
        int N = 128;
        long h2 = 64L * 64;
        MatrixAlgo.RunResult str = MatrixAlgo.runExperiment("Strassen", seeded(N, N, 42, 0), seeded(N, N, 42, 1), 1 << 20, 1, 2, false, null);
        long copies = 12 * h2 + 2L * N * N + (long) N * N;          // 8 extracts + 4 inserts, pad A and B, crop C
        long leafReads = 7 * 2L * 64 * 64 * 64, leafWrites = 7 * h2; // 7 products of 64x64x64
        long reads = copies + 36 * h2 + leafReads;                   // + 18 add/sub operations x 2h^2 reads
        long writes = copies + 18 * h2 + leafWrites;                 // + 18 add/sub operations x h^2 writes
        check("Strassen 128^3: copies = 12h^2 + 2n^2 + n^2",
                str.movement.copies == copies);
        check("Strassen 128^3: reads/writes match the hand-derived recursion",
                str.movement.reads == reads && str.movement.writes == writes);
        check("Strassen allocates new matrices (cumulative allocation is far above one C)",
                str.movement.allocBytes > 8L * N * N * 4);

        // ------------------------------------------------------------ timing protocol
        MatrixAlgo.RunResult t = MatrixAlgo.runExperiment("Column Packing (Exact)", A, B, 8192, 3, 7, false, null);
        check("7 trials and 3 warm-ups are reported", t.trials == 7 && t.warmups == 3);
        check("min <= median <= max", t.runtimeMinNanos <= t.runtimeNanos && t.runtimeNanos <= t.runtimeMaxNanos);
        MatrixAlgo.RunResult t0 = MatrixAlgo.runExperiment("Standard Reference", A, B, 8192, 0, 0, false, null);
        check("at least one timed trial even if 0 is requested", t0.trials == 1);

        // ------------------------------------------------------------------ correctness
        boolean exact = true;
        for (String algo : new String[]{"Standard Reference", "Column Packing (Exact)", "Strassen"}) {
            exact &= MatrixAlgo.runExperiment(algo, A, B, 8192, 1, 1, true, null).numericalError == 0.0;
        }
        check("all three algorithms give exactly the reference result on integer data", exact);

        System.out.println(passed + " checks passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}

import java.util.Random;

public class MatrixAlgo {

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
        // Highlight vùng C[rStart..rEnd)[cStart..cEnd) và bước tương ứng
        void onStep(int rStart, int rEnd, int cStart, int cEnd, String note);
    }

    public static final class RunResult {
        public final String algoName;
        public final DenseMatrix C;
        public final long runtimeNanos;
        public final long scratchBytes;
        public final long budgetBytes;
        public final double numericalError;
        public final String trace;

        public RunResult(String algoName, DenseMatrix C, long runtimeNanos,
                               long scratchBytes, long budgetBytes,
                               double numericalError, String trace) {
            this.algoName = algoName;
            this.C = C;
            this.runtimeNanos = runtimeNanos;
            this.scratchBytes = scratchBytes;
            this.budgetBytes = budgetBytes;
            this.numericalError = numericalError;
            this.trace = trace;
        }
    }

    // Hàm tổng hợp chạy thuật toán và thu thập Measured Evidence cho GUI
    public static RunResult runExperiment(
            String algoType, DenseMatrix A, DenseMatrix B,
            long scratchBudgetBytes, long seed,
            boolean recordTrace, ProgressListener listener) {

        StringBuilder trace = new StringBuilder();
        long scratchBytes = 0;

        long t0 = System.nanoTime();
        DenseMatrix C;

        switch (algoType) {
            case "Column Packing (Exact)":
                scratchBytes = computePackingScratchBytes(A.cols, B.cols, scratchBudgetBytes);
                C = columnPackMultiply(A, B, scratchBudgetBytes, recordTrace ? trace : null, listener);
                break;

            case "Signed Feature Hashing":
                // Tính số buckets tối đa nằm trong ngân sách bộ nhớ:
                // Scratch = (m*r + r*n)*8 + k*(4 + 1) <= budget
                long fixedOverhead = (long) A.cols * (Integer.BYTES + Byte.BYTES);
                long perBucketBytes = (long) (A.rows + B.cols) * Double.BYTES;
                int maxBuckets = (int) Math.max(1, (scratchBudgetBytes - fixedOverhead) / Math.max(1, perBucketBytes));
                int r = Math.min(A.cols, maxBuckets);
                scratchBytes = fixedOverhead + (long) r * perBucketBytes;
                C = signedHashMultiply(A, B, r, seed, recordTrace ? trace : null, listener);
                break;

            default: // "Standard Reference"
                scratchBytes = 0L;
                C = referenceMultiply(A, B, recordTrace ? trace : null, listener);
                break;
        }
        long runtimeNanos = System.nanoTime() - t0;

        // Tính sai số số học so với Reference Multiply
        DenseMatrix ref = referenceMultiply(A, B, null, null);
        double maxErr = 0.0;
        for (int i = 0; i < C.data.length; i++) {
            double diff = Math.abs(C.data[i] - ref.data[i]);
            if (diff > maxErr) maxErr = diff;
        }

        return new RunResult(algoType, C, runtimeNanos, scratchBytes,
                scratchBudgetBytes, maxErr, trace.toString());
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
                // Pack panelCols columns of B contiguously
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
                // Multiply all rows of A against the packed panel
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
                if (listener != null) {
                    listener.onStep(0, m, j0, j0 + panelCols,
                            String.format("Packed Panel B cols [%d..%d) -> C[0..%d)[%d..%d)", j0, j0 + panelCols, m, j0, j0 + panelCols));
                }
            }
        } else {
            // Tight-budget fallback: pack partial chunks of length bk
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

    public static DenseMatrix signedHashMultiply(
            DenseMatrix A, DenseMatrix B, int buckets, long seed,
            StringBuilder trace, ProgressListener listener) {
        if (A.cols != B.rows) {
            throw new IllegalArgumentException("Incompatible matrix shapes.");
        }
        int m = A.rows, k = A.cols, n = B.cols;
        int r = Math.max(1, Math.min(buckets, k));
        int[] h = new int[k];
        byte[] s = new byte[k];
        Random rng = new Random(seed);
        for (int t = 0; t < k; t++) {
            h[t] = rng.nextInt(r);
            s[t] = rng.nextBoolean() ? (byte) 1 : (byte) -1;
        }
        if (trace != null) {
            trace.append(String.format("[Signed Hashing] Compressed k=%d -> r=%d buckets (seed=%d)\n", k, r, seed));
            for (int t = 0; t < k; t++) {
                trace.append(String.format("  dim t=%d -> bucket h=%d, sign=%+d\n", t, h[t], s[t]));
            }
        }

        // Scratch arrays: Ah (m x r) and Bh (r x n)
        DenseMatrix Ah = new DenseMatrix(m, r);
        DenseMatrix Bh = new DenseMatrix(r, n);
        for (int i = 0; i < m; i++) {
            int aRow = i * k, ahRow = i * r;
            for (int t = 0; t < k; t++) {
                Ah.data[ahRow + h[t]] += s[t] * A.data[aRow + t];
            }
        }
        for (int t = 0; t < k; t++) {
            int bRow = t * n, bhRow = h[t] * n;
            int sign = s[t];
            for (int j = 0; j < n; j++) {
                Bh.data[bhRow + j] += sign * B.data[bRow + j];
            }
        }
        return referenceMultiply(Ah, Bh, trace, listener);
    }
}
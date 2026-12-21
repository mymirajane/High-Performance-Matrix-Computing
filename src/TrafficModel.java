/**
 * Analytic memory-traffic estimate.
 *
 * <p>Model: one cache of capacity M bytes with 64-byte lines, treated as fully
 * associative with LRU replacement and write-back / write-allocate. The estimate
 * is the number of bytes moved between that cache and the next level
 * (line fills + dirty write-backs). Reuse is decided with simple "does it fit in
 * M?" tests; each rule is documented next to its formula.
 *
 * <p>What the model deliberately ignores: set conflicts (power-of-two strides),
 * prefetching, TLB effects, and the exact LRU order. {@link TrafficSimulator}
 * replays the real access pattern through a set-associative cache so the two can
 * be compared (the difference is mostly conflict misses).
 *
 * <p>Notation: a = 8mk, b = 8kn, c = 8mn bytes; every C element is written once
 * (fill + write-back = 2c) unless the strategy accumulates into C.
 */
public final class TrafficModel {

    /** Default modelled cache: 2 MiB, the per-core L2 of the machine used for the experiments. */
    public static final long DEFAULT_CACHE_BYTES = 2L << 20;
    private static final double LINE = 64.0;
    private static final double D = Double.BYTES;

    private TrafficModel() {}

    public static long estimateBytes(MatrixAlgo.Plan p, long cacheBytes) {
        final double M = cacheBytes;
        final double est;
        switch (p.kind) {
            case PACKING_FULL:
                est = packingFull(p.m, p.k, p.n, p.panelCols, M);
                break;
            case PACKING_CHUNK:
                est = packingChunk(p.m, p.k, p.n, p.kChunk, M);
                break;
            case STRASSEN:
                est = strassen(p.m, p.k, p.n, p.levels, M);
                break;
            default:
                est = standard(p.m, p.k, p.n, M);
        }
        return Math.round(est);
    }

    /** i-j-t loops. A row i is reused across j; B is walked by columns (stride n). */
    static double standard(double m, double k, double n, double M) {
        double a = D * m * k, b = D * k * n, c = D * m * n;
        // A: row i (8k bytes) must stay resident across the n columns of C, else it is re-read per (i,j).
        double tA = (D * k <= M) ? a : a * n;
        // B: resident if all of it fits next to one row of A; otherwise it is re-streamed for every row i.
        // A column walk touches k lines; the 8 columns that share those lines reuse them only if 64k <= M,
        // otherwise every element costs a full 64-byte line (8x inflation).
        double tB = (b + D * k <= M) ? b : m * ((LINE * k <= M) ? b : 8.0 * b);
        return tA + tB + 2.0 * c;
    }

    /** Full-column panels of width w copied into contiguous scratch. */
    static double packingFull(double m, double k, double n, double w, double M) {
        double a = D * m * k, b = D * k * n, c = D * m * n;
        double panels = Math.ceil(n / w);
        double panel = D * w * k;
        // B is read once, row segments of w*8 bytes; narrow panels (< one line) only avoid re-fetching
        // shared lines if k lines stay resident between consecutive panels.
        double tB = (w * D >= LINE || LINE * k <= M) ? b : panels * k * LINE;
        // Scratch panel: resident if it fits next to a row of A (written once), otherwise it is written back
        // and re-read from memory for every row i of A.
        double tScratch = (panel + D * k <= M) ? 2.0 * panel : panels * panel * (2.0 + m);
        // A is streamed once per panel unless it fits in the cache together with the panel.
        double tA = (a + panel <= M) ? a : panels * a;
        return tB + tScratch + tA + 2.0 * c;
    }

    /** Budget smaller than one column of B: k is cut into chunks of kc and C is accumulated. */
    static double packingChunk(double m, double k, double n, double kc, double M) {
        double a = D * m * k, b = D * k * n, c = D * m * n;
        double chunks = Math.ceil(k / kc);
        double tB = (LINE * k <= M) ? b : 8.0 * b;
        // For every column j all of A is read once (chunk by chunk).
        boolean aResident = (a + LINE * m <= M);
        double tA = aResident ? a : a * n;
        // C[i][j] is read-modified-written once per chunk: m scattered lines per (j, chunk).
        double tC = aResident ? 2.0 * c : 2.0 * LINE * m * n * chunks;
        return tB + tA + tC;
    }

    static double strassen(int m, int k, int n, int levels, double M) {
        return strassenRec(m, k, n, levels, M);
    }

    private static double strassenRec(int m, int k, int n, int levels, double M) {
        double footprint = D * ((double) m * k + (double) k * n + (double) m * n)
                + D * MatrixAlgo.scratchElems(m, k, n, levels);
        // Whole sub-problem (operands + its temporaries) fits: only compulsory traffic.
        if (footprint <= M) {
            return D * ((double) m * k + (double) k * n + 2.0 * m * n);
        }
        if (levels == 0) {
            return ikj(m, k, n, M);
        }
        double hm = m / 2, hk = k / 2, hn = n / 2;
        // Additions at this level, counted as streamed element touches (8 bytes each):
        // 5 lin on A-side and 5 on B-side (2 reads + 1 write), 7 zero-fills of p, 12 addTo (read P + read-modify-write C).
        double units = 15.0 * hm * hk + 15.0 * hk * hn + (7.0 + 36.0) * hm * hn;
        return D * units + 7.0 * strassenRec(m / 2, k / 2, n / 2, levels - 1, M);
    }

    /** i-k-j kernel: A scalar-streamed once, a row of C accumulated over t, B re-streamed per row i if it does not fit. */
    static double ikj(double m, double k, double n, double M) {
        double a = D * m * k, b = D * k * n, c = D * m * n;
        double tC = (D * n <= M) ? 2.0 * c : 2.0 * c * k;
        double tB = (b + D * n <= M) ? b : m * b;
        return a + tB + tC;
    }
}

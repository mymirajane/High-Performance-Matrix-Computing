import java.util.IdentityHashMap;

/**
 * Trace-driven memory-traffic measurement: runs the real algorithm once with
 * {@link MatrixAlgo#sink} attached, replaying every inner-loop access through a
 * {@link CacheSim}. Much slower than a normal run (use sizes up to ~512), so it is
 * meant for validating {@link TrafficModel} and for the experiments, not for timing.
 *
 * <p>Addresses: every array gets its own page-aligned region; elements are
 * 8 bytes; JVM object headers are ignored.
 */
public final class TrafficSimulator {

    /** Cache geometry. Defaults match the machine used for the experiments. */
    public static final class Config {
        public int l1Bytes = 48 << 10;
        public int l1Ways = 12;
        public int l2Bytes = 2 << 20;
        public int l2Ways = 16;
    }

    public static final class Result {
        public final long l1Misses, l1Writebacks, l2Misses, dramReads, dramWrites;
        public final long l1ToL2Bytes, dramBytes;

        Result(CacheSim c) {
            l1Misses = c.l1Misses;
            l1Writebacks = c.l1Writebacks;
            l2Misses = c.l2Misses;
            dramReads = c.dramReads;
            dramWrites = c.dramWrites;
            l1ToL2Bytes = c.l1ToL2Bytes();
            dramBytes = c.dramBytes();
        }
    }

    private TrafficSimulator() {}

    public static Result simulate(String algoType, MatrixAlgo.DenseMatrix A, MatrixAlgo.DenseMatrix B,
                                  long budget, int strassenCutoff, Config cfg) {
        MatrixAlgo.validateShapes(A, B);
        MatrixAlgo.Plan plan = MatrixAlgo.plan(algoType, A.rows, A.cols, B.cols, budget, strassenCutoff);
        ScratchArena arena = new ScratchArena(budget, plan.scratchBytes);
        CacheSim cache = new CacheSim(cfg.l1Bytes, cfg.l1Ways, cfg.l2Bytes, cfg.l2Ways);
        SimSink s = new SimSink(cache);
        MatrixAlgo.sink = s;
        try {
            MatrixAlgo.execute(plan, A, B, arena, null, null);
        } finally {
            MatrixAlgo.sink = null;
        }
        cache.flush();
        return new Result(cache);
    }

    /** Turns element-level access descriptions into cache-line accesses (consecutive repeats of a line are collapsed). */
    private static final class SimSink implements AccessSink {
        private final CacheSim cache;
        private final IdentityHashMap<double[], Long> bases = new IdentityHashMap<>();
        private long next = 1L << 20;

        SimSink(CacheSim cache) {
            this.cache = cache;
        }

        private long baseOf(double[] arr) {
            Long b = bases.get(arr);
            if (b == null) {
                b = next;
                bases.put(arr, b);
                long bytes = (long) arr.length * Double.BYTES;
                next += ((bytes + 4095L) & ~4095L) + 4096L; // page aligned, one guard page between arrays
            }
            return b;
        }

        private static long line(long base, long elem) {
            return (base + elem * Double.BYTES) >>> 6;
        }

        @Override
        public void dot(double[] a, int aOff, double[] b, int bOff, int bStride, int len) {
            long ba = baseOf(a), bb = baseOf(b);
            long prevA = -1, prevB = -1;
            for (int t = 0; t < len; t++) {
                long la = line(ba, (long) aOff + t);
                if (la != prevA) { cache.access(la, false); prevA = la; }
                long lb = line(bb, (long) bOff + (long) t * bStride);
                if (lb != prevB) { cache.access(lb, false); prevB = lb; }
            }
        }

        @Override
        public void axpy(double[] a, int aIdx, double[] b, int bOff, double[] c, int cOff, int len) {
            cache.access(line(baseOf(a), aIdx), false);
            long bb = baseOf(b), bc = baseOf(c);
            long prevB = -1, prevC = -1;
            for (int j = 0; j < len; j++) {
                long lb = line(bb, (long) bOff + j);
                if (lb != prevB) { cache.access(lb, false); prevB = lb; }
                long lc = line(bc, (long) cOff + j);
                if (lc != prevC) { cache.access(lc, true); prevC = lc; }
            }
        }

        private void touch(double[] arr, int off, int stride, int count, boolean write) {
            long base = baseOf(arr);
            long prev = -1;
            for (int i = 0; i < count; i++) {
                long l = line(base, (long) off + (long) i * stride);
                if (l != prev) { cache.access(l, write); prev = l; }
            }
        }

        @Override
        public void read(double[] arr, int off, int stride, int count) {
            touch(arr, off, stride, count, false);
        }

        @Override
        public void write(double[] arr, int off, int stride, int count) {
            touch(arr, off, stride, count, true);
        }

        @Override
        public void rmw(double[] arr, int off, int stride, int count) {
            touch(arr, off, stride, count, true); // read then write of the same line = one write access
        }
    }
}

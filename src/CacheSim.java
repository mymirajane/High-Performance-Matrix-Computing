/**
 * Two-level set-associative cache simulator (LRU, write-back, write-allocate, 64-byte lines).
 *
 * <p>L1 misses are served by L2; dirty L1 evictions are written into L2; L2 misses are
 * DRAM line fills and dirty L2 evictions are DRAM write-backs. The hierarchy is
 * non-inclusive and single-core, and there is no prefetcher. Used by
 * {@link TrafficSimulator} to count the traffic of the real algorithms.
 */
final class CacheSim {

    static final int LINE_BYTES = 64;

    /** One cache level. Tags hold the full line number (-1 = invalid). */
    private static final class Level {
        final int sets, ways;
        final long[] tag;
        final boolean[] dirty;
        final long[] stamp;
        long clock = 0;

        Level(int bytes, int ways) {
            if (bytes % (LINE_BYTES * ways) != 0) {
                throw new IllegalArgumentException("Cache size must be a multiple of line size * ways.");
            }
            this.ways = ways;
            this.sets = bytes / (LINE_BYTES * ways);
            this.tag = new long[sets * ways];
            this.dirty = new boolean[sets * ways];
            this.stamp = new long[sets * ways];
            java.util.Arrays.fill(tag, -1L);
        }

        int base(long line) {
            return (int) (line % sets) * ways;
        }

        /** Way slot holding the line, or -1. */
        int find(long line) {
            int b = base(line);
            for (int w = 0; w < ways; w++) {
                if (tag[b + w] == line) return b + w;
            }
            return -1;
        }

        /** Invalid slot if any, else the least recently used one. */
        int victim(long line) {
            int b = base(line);
            int best = b;
            long bestStamp = Long.MAX_VALUE;
            for (int w = 0; w < ways; w++) {
                int i = b + w;
                if (tag[i] == -1L) return i;
                if (stamp[i] < bestStamp) {
                    bestStamp = stamp[i];
                    best = i;
                }
            }
            return best;
        }
    }

    private final Level l1, l2;

    /** Counters, in cache lines. */
    long l1Misses, l1Writebacks, l2Misses, dramReads, dramWrites;

    CacheSim(int l1Bytes, int l1Ways, int l2Bytes, int l2Ways) {
        this.l1 = new Level(l1Bytes, l1Ways);
        this.l2 = new Level(l2Bytes, l2Ways);
    }

    /** One access to the line with the given line number. A write marks the line dirty. */
    void access(long line, boolean write) {
        int i = l1.find(line);
        if (i >= 0) {
            l1.stamp[i] = ++l1.clock;
            if (write) l1.dirty[i] = true;
            return;
        }
        l1Misses++;
        fillL2(line);
        int v = l1.victim(line);
        if (l1.tag[v] != -1L && l1.dirty[v]) {
            l1Writebacks++;
            writebackToL2(l1.tag[v]);
        }
        l1.tag[v] = line;
        l1.dirty[v] = write;
        l1.stamp[v] = ++l1.clock;
    }

    private void fillL2(long line) {
        int i = l2.find(line);
        if (i >= 0) {
            l2.stamp[i] = ++l2.clock;
            return;
        }
        l2Misses++;
        dramReads++;
        int v = l2.victim(line);
        if (l2.tag[v] != -1L && l2.dirty[v]) dramWrites++;
        l2.tag[v] = line;
        l2.dirty[v] = false;
        l2.stamp[v] = ++l2.clock;
    }

    /** A dirty line leaving L1 is written into L2 (allocating there without a DRAM read). */
    private void writebackToL2(long line) {
        int i = l2.find(line);
        if (i >= 0) {
            l2.dirty[i] = true;
            l2.stamp[i] = ++l2.clock;
            return;
        }
        int v = l2.victim(line);
        if (l2.tag[v] != -1L && l2.dirty[v]) dramWrites++;
        l2.tag[v] = line;
        l2.dirty[v] = true;
        l2.stamp[v] = ++l2.clock;
    }

    /** Writes every remaining dirty line back, so the output matrix C counts as written to memory. */
    void flush() {
        for (int i = 0; i < l1.tag.length; i++) {
            if (l1.tag[i] != -1L && l1.dirty[i]) {
                l1Writebacks++;
                writebackToL2(l1.tag[i]);
                l1.dirty[i] = false;
            }
        }
        for (int i = 0; i < l2.tag.length; i++) {
            if (l2.tag[i] != -1L && l2.dirty[i]) {
                dramWrites++;
                l2.dirty[i] = false;
            }
        }
    }

    /** Bytes moved between L1 and L2 (fills + write-backs). */
    long l1ToL2Bytes() {
        return (l1Misses + l1Writebacks) * LINE_BYTES;
    }

    /** Bytes moved between L2 and DRAM (fills + write-backs). */
    long dramBytes() {
        return (dramReads + dramWrites) * LINE_BYTES;
    }
}

/**
 * Preallocated scratch space with a hard byte budget.
 *
 * <p>Every temporary buffer used by an algorithm (packed panels of B, Strassen
 * temporaries, ...) must come from one arena. The matrices A, B and C are
 * <em>not</em> scratch: they are allocated by the caller and never counted here.
 *
 * <p>Accounting convention: scratch is the primitive payload, i.e.
 * {@code elements * 8} bytes for {@code double}. JVM object headers and the
 * arena object itself are not counted.
 *
 * <p>Because algorithms can only obtain memory through {@link #alloc(int)},
 * exceeding the budget is impossible: it throws
 * {@link BudgetExceededException} instead. {@link #peakBytes()} is the measured
 * high-water mark reported in the GUI and in the experiments.
 */
public final class ScratchArena {

    /** Thrown when an algorithm asks for more scratch than the budget allows. */
    public static final class BudgetExceededException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public BudgetExceededException(String message) {
            super(message);
        }
    }

    private final double[] buf;
    private final long budgetBytes;
    private int top = 0;
    private int peak = 0;

    /**
     * @param budgetBytes   the declared scratch budget S
     * @param capacityBytes physical size of the arena, must not exceed the budget.
     *                      Algorithms plan their scratch first and pass the planned
     *                      size here, so a 8 MiB budget does not allocate 8 MiB
     *                      when only 2 MiB is needed.
     */
    public ScratchArena(long budgetBytes, long capacityBytes) {
        if (budgetBytes < 0) {
            throw new IllegalArgumentException("Scratch budget must not be negative.");
        }
        if (capacityBytes < 0 || capacityBytes > budgetBytes) {
            throw new IllegalArgumentException(
                    "Arena capacity (" + capacityBytes + " B) must be within the budget (" + budgetBytes + " B).");
        }
        long elems = capacityBytes / Double.BYTES;
        if (elems > Integer.MAX_VALUE - 8) {
            throw new IllegalArgumentException("Scratch budget too large for a single array.");
        }
        this.budgetBytes = budgetBytes;
        this.buf = new double[(int) elems];
    }

    /** Arena that is physically as large as the whole budget. */
    public static ScratchArena ofBudget(long budgetBytes) {
        return new ScratchArena(budgetBytes, budgetBytes);
    }

    /** Backing array. Algorithms index into it with offsets returned by {@link #alloc(int)}. */
    public double[] array() {
        return buf;
    }

    /** Reserves {@code elems} doubles and returns the offset of the first one. */
    public int alloc(int elems) {
        if (elems < 0) {
            throw new IllegalArgumentException("Negative allocation.");
        }
        if ((long) top + elems > buf.length) {
            long need = ((long) top + elems) * Double.BYTES;
            throw new BudgetExceededException(
                    "Scratch budget exceeded: need " + need + " B but budget is " + budgetBytes + " B"
                            + (buf.length * (long) Double.BYTES < budgetBytes
                                ? " (arena planned for " + buf.length * (long) Double.BYTES + " B)" : "") + ".");
        }
        int off = top;
        top += elems;
        if (top > peak) {
            peak = top;
        }
        return off;
    }

    /** Remembers the current top so that a later {@link #reset(int)} releases everything above it (LIFO). */
    public int mark() {
        return top;
    }

    public void reset(int mark) {
        if (mark < 0 || mark > top) {
            throw new IllegalArgumentException("Invalid arena mark.");
        }
        top = mark;
    }

    public int freeElems() {
        return buf.length - top;
    }

    public long budgetBytes() {
        return budgetBytes;
    }

    public long capacityBytes() {
        return (long) buf.length * Double.BYTES;
    }

    public long usedBytes() {
        return (long) top * Double.BYTES;
    }

    /** Measured scratch peak in bytes (high-water mark of live allocations). */
    public long peakBytes() {
        return (long) peak * Double.BYTES;
    }
}

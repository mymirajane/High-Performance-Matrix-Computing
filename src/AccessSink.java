/**
 * Receives the memory-access pattern of the algorithms' inner loops.
 *
 * <p>Used only by {@link TrafficSimulator} to replay an algorithm through a
 * cache model. In normal runs {@code MatrixAlgo.sink} is {@code null}, so the
 * hooks cost one null check per inner loop (not per element).
 *
 * <p>All positions are element indices (a {@code double} is 8 bytes) into the
 * given array; an access reads/writes {@code count} elements starting at
 * {@code off} with the given element {@code stride}.
 */
interface AccessSink {

    /** Dot product: reads a[aOff + t] (stride 1) and b[bOff + t*bStride] for t in [0,len), interleaved. */
    void dot(double[] a, int aOff, double[] b, int bOff, int bStride, int len);

    /** C row update: reads a[aIdx], reads b[bOff..bOff+len), read-modify-writes c[cOff..cOff+len). */
    void axpy(double[] a, int aIdx, double[] b, int bOff, double[] c, int cOff, int len);

    void read(double[] arr, int off, int stride, int count);

    void write(double[] arr, int off, int stride, int count);

    /** Read followed by write of the same elements. */
    void rmw(double[] arr, int off, int stride, int count);
}

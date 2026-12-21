import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Headless experiment runner: produces the data of the report.
 *
 * <pre>
 *   javac -d bin src/*.java
 *   java -Xms1g -Xmx1g -XX:+UseSerialGC -cp bin BenchRunner out_dir          # full matrix
 *   java -cp bin BenchRunner out_dir --quick                                  # smoke test (seconds)
 * </pre>
 *
 * Protocol: every (shape, algorithm, budget) configuration is run in several interleaved blocks
 * (all configurations of a shape one after another, then again), each with warm-up runs and
 * several timed trials. All samples of a configuration are pooled, so slow drift of a shared
 * machine hits every configuration equally; the median and the inter-quartile range are reported.
 * A and B come from one fixed seed and are the same for every algorithm of a shape.
 * Correctness is checked against the reference on every configuration.
 */
public class BenchRunner {

    static final long SEED = 42;

    static final class Shape {
        final String group;
        final int m, k, n;

        Shape(String group, int m, int k, int n) {
            this.group = group;
            this.m = m;
            this.k = k;
            this.n = n;
        }
    }

    static final class Cfg {
        final Shape shape;
        final String algo;
        final long budget;
        final MatrixAlgo.Plan plan;
        final ScratchArena arena;
        final List<Long> samples = new ArrayList<>();
        MatrixAlgo.DenseMatrix lastC;

        Cfg(Shape shape, String algo, long budget, int cutoff) {
            this.shape = shape;
            this.algo = algo;
            this.budget = budget;
            this.plan = MatrixAlgo.plan(algo, shape.m, shape.k, shape.n, budget, cutoff);
            this.arena = new ScratchArena(budget, plan.scratchBytes);
        }
    }

    public static void main(String[] args) throws IOException {
        Path outDir = Paths.get(args.length > 0 && !args[0].startsWith("--") ? args[0] : "bench_out");
        boolean quick = Arrays.asList(args).contains("--quick");
        Files.createDirectories(outDir);

        List<Shape> shapes = new ArrayList<>();
        long[] budgets;
        int blocks, trials, warmups;
        if (quick) {
            shapes.add(new Shape("square", 64, 64, 64));
            shapes.add(new Shape("square", 128, 128, 128));
            shapes.add(new Shape("tall", 256, 64, 64));
            budgets = new long[]{2 << 10, 16 << 10, 2 << 20};
            blocks = 1; trials = 3; warmups = 1;
        } else {
            for (int n : new int[]{64, 128, 256, 512}) shapes.add(new Shape("square", n, n, n));
            shapes.add(new Shape("tall", 512, 64, 64));
            shapes.add(new Shape("tall", 512, 128, 64));
            shapes.add(new Shape("wide", 64, 64, 512));
            shapes.add(new Shape("wide", 64, 128, 512));
            shapes.add(new Shape("deep", 64, 512, 64));
            shapes.add(new Shape("deep", 128, 512, 128));
            shapes.add(new Shape("odd", 500, 500, 500));
            shapes.add(new Shape("odd", 513, 513, 513));
            budgets = new long[]{2 << 10, 16 << 10, 128 << 10, 1 << 20, 2 << 20, 4 << 20, 8 << 20};
            blocks = 3; trials = 5; warmups = 2;
        }

        writeEnvironment(outDir.resolve("environment.txt"), quick, blocks, trials, warmups);
        System.err.println("JIT warm-up...");
        globalWarmUp();

        Map<String, TrafficSimulator.Result> simCache = new HashMap<>();
        TrafficSimulator.Config simCfg = new TrafficSimulator.Config();

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(outDir.resolve("results.csv"), StandardCharsets.UTF_8))) {
            out.println("group,m,k,n,algorithm,budget_bytes,plan_kind,panel_cols,k_chunk,levels,cutoff,verdict,max_error,"
                    + "samples,median_ns,p25_ns,p75_ns,min_ns,max_ns,scratch_peak_bytes,"
                    + "model_traffic_48KiB,model_traffic_2MiB,sim_l1_l2_bytes,sim_l1_misses,sim_dram_bytes,gflops_median");

            for (Shape s : shapes) {
                System.err.printf("shape %s %dx%dx%d%n", s.group, s.m, s.k, s.n);
                Random rnd = new Random(SEED);
                MatrixAlgo.DenseMatrix A = MatrixAlgo.fillRandomInts(new MatrixAlgo.DenseMatrix(s.m, s.k), rnd);
                MatrixAlgo.DenseMatrix B = MatrixAlgo.fillRandomInts(new MatrixAlgo.DenseMatrix(s.k, s.n), rnd);
                MatrixAlgo.DenseMatrix ref = MatrixAlgo.referenceMultiply(A, B, null, null);

                List<Cfg> cfgs = new ArrayList<>();
                cfgs.add(new Cfg(s, MatrixAlgo.ALGO_STANDARD, 0, MatrixAlgo.DEFAULT_STRASSEN_CUTOFF));
                for (long S : budgets) {
                    cfgs.add(new Cfg(s, MatrixAlgo.ALGO_PACKING, S, MatrixAlgo.DEFAULT_STRASSEN_CUTOFF));
                    cfgs.add(new Cfg(s, MatrixAlgo.ALGO_STRASSEN, S, MatrixAlgo.DEFAULT_STRASSEN_CUTOFF));
                }
                measure(cfgs, A, B, blocks, trials, warmups);

                for (Cfg c : cfgs) {
                    writeRow(out, c, A, B, ref, simCache, simCfg);
                }
                out.flush();
            }

            // Tuning sweep: Strassen cutoff with an ample budget (8 MiB). Squares plus one tall, wide and
            // deep shape, so that the recursion is also active on rectangular products (with the default
            // cutoff of 64 a side of 64 cannot be halved, so Strassen would stay at depth 0 there).
            if (!quick) {
                int[][] sweepShapes = {{256, 256, 256}, {512, 512, 512}, {512, 128, 64}, {64, 128, 512}, {128, 512, 128}};
                for (int[] d : sweepShapes) {
                    Shape s = new Shape("cutoff", d[0], d[1], d[2]);
                    System.err.printf("cutoff sweep %dx%dx%d%n", s.m, s.k, s.n);
                    Random rnd = new Random(SEED);
                    MatrixAlgo.DenseMatrix A = MatrixAlgo.fillRandomInts(new MatrixAlgo.DenseMatrix(s.m, s.k), rnd);
                    MatrixAlgo.DenseMatrix B = MatrixAlgo.fillRandomInts(new MatrixAlgo.DenseMatrix(s.k, s.n), rnd);
                    MatrixAlgo.DenseMatrix ref = MatrixAlgo.referenceMultiply(A, B, null, null);
                    List<Cfg> cfgs = new ArrayList<>();
                    for (int cutoff : new int[]{16, 32, 64, 128, 256}) {
                        cfgs.add(new Cfg(s, MatrixAlgo.ALGO_STRASSEN, 8 << 20, cutoff));
                    }
                    measure(cfgs, A, B, blocks, trials, warmups);
                    for (Cfg c : cfgs) writeRow(out, c, A, B, ref, simCache, simCfg);
                    out.flush();
                }
            }
        }
        System.err.println("done: " + outDir.resolve("results.csv"));
    }

    /** Interleaved blocks: every configuration is visited once per block. */
    private static void measure(List<Cfg> cfgs, MatrixAlgo.DenseMatrix A, MatrixAlgo.DenseMatrix B,
                                int blocks, int trials, int warmups) {
        for (int block = 0; block < blocks; block++) {
            for (Cfg c : cfgs) {
                for (int w = 0; w < warmups; w++) {
                    c.arena.reset(0);
                    MatrixAlgo.execute(c.plan, A, B, c.arena, null, null);
                }
                for (int t = 0; t < trials; t++) {
                    c.arena.reset(0);
                    long t0 = System.nanoTime();
                    MatrixAlgo.DenseMatrix C = MatrixAlgo.execute(c.plan, A, B, c.arena, null, null);
                    c.samples.add(System.nanoTime() - t0);
                    c.lastC = C;
                }
            }
        }
    }

    private static void writeRow(PrintWriter out, Cfg c, MatrixAlgo.DenseMatrix A, MatrixAlgo.DenseMatrix B,
                                 MatrixAlgo.DenseMatrix ref, Map<String, TrafficSimulator.Result> simCache,
                                 TrafficSimulator.Config simCfg) {
        double maxErr = 0.0, refMax = 0.0;
        for (int i = 0; i < ref.data.length; i++) {
            maxErr = Math.max(maxErr, Math.abs(c.lastC.data[i] - ref.data[i]));
            refMax = Math.max(refMax, Math.abs(ref.data[i]));
        }
        MatrixAlgo.Verdict verdict = MatrixAlgo.verdictOf(maxErr, true, refMax);

        long[] t = c.samples.stream().mapToLong(Long::longValue).sorted().toArray();
        long median = q(t, 0.5), p25 = q(t, 0.25), p75 = q(t, 0.75);

        // Trace-driven traffic: identical plans give identical traffic, so simulate each distinct plan once.
        String key = c.shape.m + "x" + c.shape.k + "x" + c.shape.n + "|" + c.plan.kind + "|" + c.plan.panelCols + "|"
                + c.plan.kChunk + "|" + c.plan.levels + "|" + c.plan.cutoff;
        TrafficSimulator.Result sim = simCache.get(key);
        if (sim == null) {
            sim = TrafficSimulator.simulate(c.algo, A, B, c.budget, c.plan.cutoff, simCfg);
            simCache.put(key, sim);
        }

        double flops = 2.0 * c.shape.m * c.shape.k * c.shape.n;
        out.printf(Locale.ROOT, "%s,%d,%d,%d,\"%s\",%d,%s,%d,%d,%d,%d,%s,%.6e,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.3f%n",
                c.shape.group, c.shape.m, c.shape.k, c.shape.n, c.algo, c.budget, c.plan.kind, c.plan.panelCols,
                c.plan.kChunk, c.plan.levels, c.plan.cutoff, verdict, maxErr,
                t.length, median, p25, p75, t[0], t[t.length - 1], c.arena.peakBytes(),
                TrafficModel.estimateBytes(c.plan, 48L << 10), TrafficModel.estimateBytes(c.plan, 2L << 20),
                sim.l1ToL2Bytes, sim.l1Misses, sim.dramBytes, flops / median);
    }

    /** Nearest-rank quantile of a sorted array. */
    private static long q(long[] sorted, double p) {
        return sorted[(int) Math.round(p * (sorted.length - 1))];
    }

    private static void globalWarmUp() {
        Random rnd = new Random(1);
        MatrixAlgo.DenseMatrix A = MatrixAlgo.fillRandomInts(new MatrixAlgo.DenseMatrix(128, 128), rnd);
        MatrixAlgo.DenseMatrix B = MatrixAlgo.fillRandomInts(new MatrixAlgo.DenseMatrix(128, 128), rnd);
        for (String algo : new String[]{MatrixAlgo.ALGO_STANDARD, MatrixAlgo.ALGO_PACKING, MatrixAlgo.ALGO_STRASSEN}) {
            MatrixAlgo.Plan plan = MatrixAlgo.plan(algo, 128, 128, 128, 1 << 20, 16);
            ScratchArena arena = new ScratchArena(1 << 20, plan.scratchBytes);
            for (int i = 0; i < 20; i++) {
                arena.reset(0);
                MatrixAlgo.execute(plan, A, B, arena, null, null);
            }
        }
    }

    private static void writeEnvironment(Path file, boolean quick, int blocks, int trials, int warmups) throws IOException {
        Runtime rt = Runtime.getRuntime();
        StringBuilder sb = new StringBuilder();
        sb.append("mode: ").append(quick ? "quick (smoke test)" : "full").append('\n');
        sb.append("protocol: ").append(blocks).append(" interleaved blocks x ").append(trials).append(" trials (")
          .append(warmups).append(" warm-up runs per visit); samples pooled, median and IQR reported\n");
        sb.append("seed: ").append(SEED).append(" (A then B from one java.util.Random; integers in [-9, 9])\n");
        sb.append("java: ").append(System.getProperty("java.vendor")).append(' ').append(System.getProperty("java.version")).append('\n');
        sb.append("os: ").append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.version")).append(' ')
          .append(System.getProperty("os.arch")).append('\n');
        sb.append("logical cpus: ").append(rt.availableProcessors()).append(", max heap MiB: ").append(rt.maxMemory() >> 20).append('\n');
        List<String> jvmArgs = new ArrayList<>();
        for (String a : java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            if (a.startsWith("-Xm") || a.startsWith("-Xs") || a.matches("-XX:\\+Use\\w*GC")) jvmArgs.add(a); // heap and GC only
        }
        sb.append("jvm args (heap/GC): ").append(jvmArgs).append('\n');
        try {
            for (String line : Files.readAllLines(Paths.get("/proc/cpuinfo"))) {
                if (line.startsWith("model name")) { sb.append("cpu: ").append(line.substring(line.indexOf(':') + 1).trim()).append('\n'); break; }
            }
            for (int i = 0; i < 4; i++) {
                Path d = Paths.get("/sys/devices/system/cpu/cpu0/cache/index" + i);
                if (!Files.isDirectory(d)) continue;
                sb.append("cache L").append(read(d.resolve("level"))).append(' ').append(read(d.resolve("type")))
                  .append(": ").append(read(d.resolve("size"))).append(", ways ").append(read(d.resolve("ways_of_associativity")))
                  .append(", line ").append(read(d.resolve("coherency_line_size"))).append('\n');
            }
        } catch (IOException | RuntimeException ignored) {
            sb.append("(cpu details unavailable on this OS)\n");
        }
        sb.append("simulated hierarchy: L1 48 KiB 12-way, L2 2 MiB 16-way, 64-byte lines (see TrafficSimulator.Config)\n");
        Files.write(file, sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String read(Path p) {
        try {
            return Files.readAllLines(p).get(0).trim();
        } catch (IOException e) {
            return "?";
        }
    }
}

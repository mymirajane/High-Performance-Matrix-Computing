# High-Performance Matrix Computing under Memory Limits (project B20)

A Java Swing laboratory for dense rectangular matrix multiplication `C = A * B`
(`A` is m×k, `B` is k×n) under a **declared scratch budget S**. The budget covers
temporary working memory only; storage of `A`, `B` and `C` is not counted.

## Algorithms

| Algorithm | Idea | Scratch |
|---|---|---|
| Standard Reference | triple loop i-j-t, walks `B` by columns (stride n) | 0 |
| Column Packing | copies panels of `B`'s columns into contiguous scratch; panel width `w = min(n, floor(S / 8k))`, falls back to k-chunks when `S < 8k` | `w*k*8` bytes ≤ S |
| Strassen | no padding; 7 products accumulated straight into the quadrants of `C`; recursion depth is the deepest one whose temporaries fit in S (depth 0 = plain i-k-j kernel); cutoff is configurable | ≤ S |

All scratch comes from one preallocated `ScratchArena`. It throws
`BudgetExceededException` instead of exceeding the budget, and its high-water mark
is the reported *scratch peak*. Scratch is counted as primitive payload
(8 bytes per `double`); JVM object headers are not counted.

## Data and correctness

* `A` and `B` come either from the seed or from text files (see *Loading matrices from files*).
  Generated data are bounded integers in [-9, 9] drawn from a seed
  (`java.util.Random(seed)`, A then B); the same seed gives the same matrices and
  every algorithm gets the very same ones.
* With integer data every partial sum is below `81*k < 2^53`, so `double`
  arithmetic is exact in any summation order and results are compared with `==`
  (verdict **EXACT**). For any input this "exact regime" is decided by
  `MatrixAlgo.exactRegime`: both matrices integer-valued and
  `max|a| * max|b| * k * 4^6 < 2^53` (Strassen adds up to 2^depth entries before it multiplies).
* Otherwise (fractional values, or integers so large that products could exceed 2^53) the
  documented tolerance is `max|error| <= 1e-9 * max(1, max|C_ref|)` (**WITHIN TOLERANCE**).
* Incompatible shapes (columns of A ≠ rows of B) are rejected with a clear message.

## Loading matrices from files

**Load A…** and **Load B…** read a matrix from a CSV, TSV or TXT file (`MatrixIO`):

* one matrix row per line; values separated by commas, semicolons, tabs or blanks (any mix);
  a trailing delimiter is ignored;
* blank lines and lines starting with `#` or `//` are skipped; UTF-8, with or without BOM;
* the decimal separator is a point; every row must have the same number of values; values must be
  finite; at most 1024 rows and 1024 columns;
* a problem is reported with its line number, e.g. `Line 3 has 2 values but the rows before it have 3`.

The shape spinners follow the file, the other matrix is kept, and the *Data* column of the experiment
log records the origin (`seed 42`, `A: a.csv · B: seed 42`, `edited`). Example `A.csv`:

```
# 2x3
1,2,3
4,5,6
```

## Metrics

Runtime (median and min–max of timed trials after warm-up), scratch peak vs
budget, correctness verdict and maximum error, and a **memory-traffic estimate**:

* `TrafficModel`: analytic estimate of the bytes moved between memory and a cache of
  a chosen capacity (64-byte lines, LRU, write-back, no set conflicts).
* `TrafficSimulator` / `CacheSim`: replays the real access pattern of the
  algorithm through a two-level set-associative cache (default L1 48 KiB 12-way,
  L2 2 MiB 16-way) to validate the model; it reproduces conflict misses that the
  model ignores (e.g. the i-j-t loop at n=256 vs n=257).

## Build and run

Requires a JDK (tested with 21; no external dependencies).

```bash
javac -d bin src/*.java
java -cp bin Main                  # GUI
java -Dlab.uiFont=16 -cp bin Main    # optional: force the UI font size (default: system font, capped to fit the screen)
java -cp bin MatrixLabTests        # 75 checks, about 40 s, exit status 1 on failure
```

The GUI follows the structure of an experiment: **1 Problem** (shapes, seed) →
**2 Strategy & scratch budget** (algorithm, S from 8 B to 8 MiB, Strassen cutoff,
plan derived from S) → **3 Measurement protocol** (warm-up, trials, modelled cache)
→ **4 Run**. Results go to an experiment log (exportable as CSV), a "Method and
environment" tab states the protocol, and the charts compare algorithms within one
configuration.

## Experiments for the report

```bash
java -Xms1g -Xmx1g -XX:+UseSerialGC -cp bin BenchRunner bench_out   # full matrix, several minutes
java -cp bin BenchRunner bench_out --quick                          # smoke test, about a second
```

`BenchRunner` writes `results.csv` (one row per shape × algorithm × budget, with
verdict, runtime median and inter-quartile range, scratch peak, modelled and
simulated traffic) and `environment.txt` (JVM, OS, CPU, caches, protocol).
Configurations are measured in interleaved blocks and their samples pooled, so slow
drift of a shared machine affects all configurations equally.

## Source overview

| File | Role |
|---|---|
| `MatrixAlgo.java` | planning (budget → parameters), the three algorithms, experiment runner, correctness verdict |
| `ScratchArena.java` | preallocated scratch with a hard byte budget and peak tracking |
| `TrafficModel.java` | analytic traffic estimate |
| `CacheSim.java`, `TrafficSimulator.java`, `AccessSink.java` | trace-driven cache simulation |
| `MatrixLabFrame.java`, `LiveChartPanel.java`, `MatrixHeatmapPanel.java`, `Main.java` | GUI |
| `DataMovementPanel.java` | diagram of the byte budget and of how the chosen plan stores and fetches data |
| `MatrixIO.java` | reads and writes matrices as CSV / TXT |
| `UiScale.java`, `WrapLabel.java` | GUI helpers: at start-up the look-and-feel fonts are capped to about screen height / 77 px so the lab fits the screen (override `-Dlab.uiFont=<px>`), the hand-drawn panels are scaled by the same ratio; `WrapLabel` re-measures wrapped text so it is never clipped |
| `MatrixLabTests.java` | test suite |
| `BenchRunner.java` | headless experiment runner |

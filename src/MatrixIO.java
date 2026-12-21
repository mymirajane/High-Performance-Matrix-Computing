import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reads and writes a matrix as plain text (CSV, TSV or TXT).
 *
 * <p>Accepted input: one matrix row per line; values separated by commas, semicolons, tabs or blanks (any mix);
 * a delimiter at the end of a line is ignored; blank lines and lines starting with {@code #} or {@code //} are
 * skipped; UTF-8 with or without a byte-order mark. The decimal separator is a point (a comma is a delimiter).
 * Every row must have the same number of values, all values must be finite numbers, and the matrix may not
 * exceed {@code maxDim} rows or columns. A problem is reported with the line number.
 */
public final class MatrixIO {

    private MatrixIO() {
    }

    /** The file is readable but is not a valid matrix; the message says where and why. */
    public static final class FormatException extends Exception {
        private static final long serialVersionUID = 1L;

        public FormatException(String message) {
            super(message);
        }
    }

    public static MatrixAlgo.DenseMatrix read(Path file, int maxDim) throws IOException, FormatException {
        return parse(Files.readAllLines(file, StandardCharsets.UTF_8), maxDim);
    }

    public static MatrixAlgo.DenseMatrix parse(List<String> lines, int maxDim) throws FormatException {
        List<double[]> rows = new ArrayList<>();
        int cols = -1;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (i == 0 && line.startsWith("\uFEFF")) line = line.substring(1);
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue;
            String[] tokens = line.replaceAll("^[,;\\s]+|[,;\\s]+$", "").split("[,;\\s]+");
            int lineNo = i + 1;
            if (cols < 0) {
                cols = tokens.length;
                if (cols > maxDim) {
                    throw new FormatException("Line " + lineNo + ": " + cols + " columns, but at most " + maxDim + " are supported.");
                }
            } else if (tokens.length != cols) {
                throw new FormatException("Line " + lineNo + " has " + tokens.length + " values but the rows before it have "
                        + cols + ". Every row must have the same number of values.");
            }
            double[] row = new double[cols];
            for (int j = 0; j < cols; j++) {
                try {
                    row[j] = Double.parseDouble(tokens[j]);
                } catch (NumberFormatException ex) {
                    throw new FormatException("Line " + lineNo + ", value " + (j + 1) + ": '" + tokens[j] + "' is not a number.");
                }
                if (!Double.isFinite(row[j])) {
                    throw new FormatException("Line " + lineNo + ", value " + (j + 1) + ": '" + tokens[j] + "' is not a finite number.");
                }
            }
            rows.add(row);
            if (rows.size() > maxDim) {
                throw new FormatException("More than " + maxDim + " rows (line " + lineNo + "); at most " + maxDim + " are supported.");
            }
        }
        if (rows.isEmpty()) throw new FormatException("The file contains no numbers.");
        MatrixAlgo.DenseMatrix M = new MatrixAlgo.DenseMatrix(rows.size(), cols);
        for (int r = 0; r < rows.size(); r++) System.arraycopy(rows.get(r), 0, M.data, r * cols, cols);
        return M;
    }

    /** Comma-separated, one row per line; integral values without a decimal point; reads back exactly. */
    public static void write(Path file, MatrixAlgo.DenseMatrix M) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < M.rows; r++) {
            for (int c = 0; c < M.cols; c++) {
                if (c > 0) sb.append(',');
                double v = M.data[r * M.cols + c];
                if (v == Math.rint(v) && Math.abs(v) < 1e15) sb.append(String.format(Locale.ROOT, "%.0f", v));
                else sb.append(Double.toString(v));
            }
            sb.append('\n');
        }
        Files.write(file, sb.toString().getBytes(StandardCharsets.UTF_8));
    }
}

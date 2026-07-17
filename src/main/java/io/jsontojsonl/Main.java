package io.jsontojsonl;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;

/** CLI entry point: turns a huge JSON file into JSONL, streaming so it never fits the whole file in memory. */
public final class Main {

    private static final int BUFFER_SIZE = 1 << 16;

    public static void main(String[] args) {
        try {
            run(args);
        } catch (CliException e) {
            System.err.println("error: " + e.getMessage());
            System.err.println();
            printUsage(System.err);
            System.exit(2);
        } catch (SelectorException | JsonStreamException e) {
            System.err.println("error: " + e.getMessage());
            System.exit(1);
        } catch (IOException e) {
            System.err.println("error: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void run(String[] args) throws IOException {
        String selectorExpr = ".[]";
        boolean validate = true;
        boolean quiet = false;
        Charset charset = StandardCharsets.UTF_8;
        String outputArg = null;
        List<String> positional = new ArrayList<>();

        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "-h":
                case "--help":
                    printUsage(System.out);
                    return;
                case "-s":
                case "--selector":
                    selectorExpr = requireValue(args, ++i, a);
                    break;
                case "-o":
                case "--output":
                    outputArg = requireValue(args, ++i, a);
                    break;
                case "--charset":
                    charset = Charset.forName(requireValue(args, ++i, a));
                    break;
                case "--no-validate":
                    validate = false;
                    break;
                case "-q":
                case "--quiet":
                    quiet = true;
                    break;
                default:
                    if (a.startsWith("-") && !a.equals("-")) {
                        throw new CliException("Unknown option '" + a + "'");
                    }
                    positional.add(a);
            }
        }

        if (positional.isEmpty()) {
            throw new CliException("Missing required <input.json> argument");
        }
        String inputArg = positional.get(0);
        if (outputArg == null && positional.size() > 1) {
            outputArg = positional.get(1);
        }
        if (positional.size() > 2) {
            throw new CliException("Too many arguments");
        }

        List<Selector.Step> steps = Selector.parse(selectorExpr);

        LongConsumer progress = quiet ? null : Main::printProgress;

        try (Reader reader = openInput(inputArg, charset);
             Writer writer = openOutput(outputArg, charset)) {
            JsonToJsonlConverter converter = new JsonToJsonlConverter(reader, writer, validate, progress);
            long count = converter.convert(steps);
            writer.flush();
            if (progress != null) {
                System.err.println();
            }
            System.err.println("Wrote " + count + " JSONL record" + (count == 1 ? "" : "s")
                    + " to " + (outputArg == null ? "stdout" : outputArg));
        }
    }

    private static void printProgress(long count) {
        System.err.print("\r" + count + " records written...");
        System.err.flush();
    }

    private static String requireValue(String[] args, int index, String flag) {
        if (index >= args.length) {
            throw new CliException("Option '" + flag + "' requires a value");
        }
        return args[index];
    }

    private static Reader openInput(String inputArg, Charset charset) throws IOException {
        InputStream in = "-".equals(inputArg) ? System.in : new FileInputStream(inputArg);
        return new BufferedReader(new InputStreamReader(in, charset), BUFFER_SIZE);
    }

    private static Writer openOutput(String outputArg, Charset charset) throws IOException {
        OutputStream out = outputArg == null ? System.out : new FileOutputStream(outputArg);
        return new BufferedWriter(new OutputStreamWriter(out, charset), BUFFER_SIZE);
    }

    private static void printUsage(PrintStream ps) {
        ps.println("json-to-jsonl - stream a huge JSON file into JSON Lines (JSONL) output");
        ps.println();
        ps.println("Usage: json-to-jsonl [options] <input.json> [output.jsonl]");
        ps.println();
        ps.println("Options:");
        ps.println("  -s, --selector <expr>   jq-style path to the array to stream (default: \".[]\")");
        ps.println("                          examples: \".\"   \".data.items[]\"   \".items[].name\"");
        ps.println("  -o, --output <file>     output file (default: stdout, or the 2nd positional arg)");
        ps.println("  --charset <name>        character set for input and output (default: UTF-8)");
        ps.println("  --no-validate           skip per-record validation via LazyJSON (faster)");
        ps.println("  -q, --quiet             don't print a live \"N records written...\" status to stderr");
        ps.println("  -h, --help              show this help and exit");
        ps.println();
        ps.println("<input.json> may be \"-\" to read from stdin.");
        ps.println("The input is streamed forward-only and is never held in memory as a whole,");
        ps.println("so <input.json> may be arbitrarily larger than available RAM.");
    }

    private static final class CliException extends RuntimeException {
        CliException(String message) {
            super(message);
        }
    }

    private Main() {
    }
}

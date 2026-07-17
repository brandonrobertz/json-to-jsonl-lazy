package io.jsontojsonl;

import me.doubledutch.lazyjson.LazyElement;
import me.doubledutch.lazyjson.LazyException;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.util.List;
import java.util.function.LongConsumer;

/**
 * Streams a JSON document from a {@link Reader} and writes the sequence of values
 * located by a {@link Selector} path as one compact JSON value per line (JSONL).
 *
 * <p>The document is never held in memory as a whole. A hand-written forward-only
 * scanner (the same index-overlay approach LazyJSON itself uses internally) walks the
 * character stream to find field/array boundaries, skipping over non-matching branches
 * without buffering them and capturing only the value(s) selected by the path. Each
 * captured value - normally a single array element - is handed off to LazyJSON's real
 * parser to validate it and to produce the final line of output, since LazyJSON's own
 * parser needs its whole input up front and can't stream a multi-gigabyte document by
 * itself. This keeps peak memory bounded by the size of one record, not the whole file.
 */
public final class JsonToJsonlConverter {

    // Minimum time between progress callback invocations, so reporting overhead stays
    // negligible even when writing hundreds of millions of records.
    private static final long PROGRESS_INTERVAL_MS = 100;

    private final Reader in;
    private final Writer out;
    private final boolean validate;
    private final LongConsumer progressCallback;

    private int pushback = Integer.MIN_VALUE; // sentinel: nothing buffered
    private long position = -1;
    private long recordCount = 0;
    private long lastProgressReportTime = 0;

    public JsonToJsonlConverter(Reader in, Writer out, boolean validate) {
        this(in, out, validate, null);
    }

    /**
     * @param progressCallback invoked periodically (and once at the end) with the number
     *                         of records written so far, or null to disable progress reporting
     */
    public JsonToJsonlConverter(Reader in, Writer out, boolean validate, LongConsumer progressCallback) {
        this.in = in;
        this.out = out;
        this.validate = validate;
        this.progressCallback = progressCallback;
    }

    /** Runs the conversion and returns the number of JSONL records written. */
    public long convert(List<Selector.Step> steps) throws IOException {
        skipWhitespace();
        navigate(steps, 0);
        reportProgress(true);
        return recordCount;
    }

    // Walks down the selector path. Every recursive call is responsible for consuming
    // exactly one JSON value from the stream in full - either by descending further
    // (FIELD/ARRAY_WILDCARD), or, once the path is exhausted, by capturing it as a record.
    private void navigate(List<Selector.Step> steps, int index) throws IOException {
        if (index == steps.size()) {
            emitRecord();
            return;
        }
        Selector.Step step = steps.get(index);
        skipWhitespace();
        if (step.type() == Selector.StepType.ARRAY_WILDCARD) {
            int c = pop();
            if (c != '[') {
                throw new SelectorException("Selector expected an array here but found "
                        + describe(c) + " (character offset " + position + ")");
            }
            skipWhitespace();
            if (peek() == ']') {
                pop();
                return;
            }
            while (true) {
                navigate(steps, index + 1);
                skipWhitespace();
                int sep = pop();
                if (sep == ',') {
                    skipWhitespace();
                    continue;
                }
                if (sep == ']') {
                    break;
                }
                throw error("Expected ',' or ']' while iterating an array");
            }
        } else {
            int c = pop();
            if (c != '{') {
                throw new SelectorException("Selector expected an object here but found "
                        + describe(c) + " (character offset " + position + ")");
            }
            skipWhitespace();
            if (peek() == '}') {
                pop();
                throw new SelectorException("Field '" + step.fieldName() + "' not found: object is empty");
            }
            boolean found = false;
            while (true) {
                skipWhitespace();
                expect('"');
                String key = readDecodedString();
                skipWhitespace();
                expect(':');
                skipWhitespace();
                if (!found && key.equals(step.fieldName())) {
                    found = true;
                    navigate(steps, index + 1);
                } else {
                    processValue(null);
                }
                skipWhitespace();
                int sep = pop();
                if (sep == ',') {
                    continue;
                }
                if (sep == '}') {
                    break;
                }
                throw error("Expected ',' or '}' while scanning object fields");
            }
            if (!found) {
                throw new SelectorException("Field '" + step.fieldName() + "' not found in object");
            }
        }
    }

    private void emitRecord() throws IOException {
        StringBuilder buf = new StringBuilder();
        processValue(buf);
        String json = buf.toString();
        // LazyElement.parse() only accepts values that are themselves a JSON object or
        // array (that's all LazyObject/LazyArray support), so bare scalar records (e.g.
        // from a leaf field selector like ".items[].name") are skipped from validation -
        // our own scanner already enforced their grammar while capturing them above.
        if (validate && !json.isEmpty() && (json.charAt(0) == '{' || json.charAt(0) == '[')) {
            try {
                LazyElement.parse(json);
            } catch (LazyException e) {
                throw new JsonStreamException(
                        "LazyJSON rejected record #" + (recordCount + 1) + " as invalid JSON: " + e,
                        position);
            }
        }
        out.write(json);
        out.write('\n');
        recordCount++;
        reportProgress(false);
    }

    private void reportProgress(boolean force) {
        if (progressCallback == null) return;
        long now = System.currentTimeMillis();
        if (force || now - lastProgressReportTime >= PROGRESS_INTERVAL_MS) {
            lastProgressReportTime = now;
            progressCallback.accept(recordCount);
        }
    }

    // Consumes exactly one JSON value from the current position. If `buf` is non-null, a
    // compact copy (insignificant whitespace outside of strings stripped) is appended to
    // it; otherwise the value is discarded. Either way, position ends up right after it.
    private void processValue(StringBuilder buf) throws IOException {
        skipWhitespace();
        int c = pop();
        switch (c) {
            case '"':
                emit(buf, '"');
                copyRawString(buf);
                break;
            case '{':
                emit(buf, '{');
                skipWhitespace();
                if (peek() == '}') {
                    pop();
                    emit(buf, '}');
                    break;
                }
                while (true) {
                    skipWhitespace();
                    expect('"');
                    emit(buf, '"');
                    copyRawString(buf);
                    skipWhitespace();
                    expect(':');
                    emit(buf, ':');
                    skipWhitespace();
                    processValue(buf);
                    skipWhitespace();
                    int sep = pop();
                    if (sep == ',') {
                        emit(buf, ',');
                        continue;
                    }
                    if (sep == '}') {
                        emit(buf, '}');
                        break;
                    }
                    throw error("Expected ',' or '}' while copying an object");
                }
                break;
            case '[':
                emit(buf, '[');
                skipWhitespace();
                if (peek() == ']') {
                    pop();
                    emit(buf, ']');
                    break;
                }
                while (true) {
                    skipWhitespace();
                    processValue(buf);
                    skipWhitespace();
                    int sep = pop();
                    if (sep == ',') {
                        emit(buf, ',');
                        continue;
                    }
                    if (sep == ']') {
                        emit(buf, ']');
                        break;
                    }
                    throw error("Expected ',' or ']' while copying an array");
                }
                break;
            case 't':
                expectLiteral("rue");
                if (buf != null) buf.append("true");
                break;
            case 'f':
                expectLiteral("alse");
                if (buf != null) buf.append("false");
                break;
            case 'n':
                expectLiteral("ull");
                if (buf != null) buf.append("null");
                break;
            case '-':
                emit(buf, '-');
                copyNumberBody(buf);
                break;
            default:
                if (c >= '0' && c <= '9') {
                    emit(buf, (char) c);
                    copyNumberBody(buf);
                } else {
                    throw error("Unexpected character while reading a value: " + describe(c));
                }
        }
    }

    private void copyNumberBody(StringBuilder buf) throws IOException {
        while (isDigit(peek())) emit(buf, (char) pop());
        if (peek() == '.') {
            emit(buf, (char) pop());
            while (isDigit(peek())) emit(buf, (char) pop());
        }
        if (peek() == 'e' || peek() == 'E') {
            emit(buf, (char) pop());
            if (peek() == '+' || peek() == '-') emit(buf, (char) pop());
            while (isDigit(peek())) emit(buf, (char) pop());
        }
    }

    // Consumes a string body (the caller already consumed+emitted the opening quote)
    // through and including the closing quote, copying every character verbatim so
    // escape sequences remain valid without needing to be decoded and re-encoded.
    private void copyRawString(StringBuilder buf) throws IOException {
        while (true) {
            int c = pop();
            if (c == -1) throw error("Unexpected end of input inside a string");
            emit(buf, (char) c);
            if (c == '\\') {
                int e = pop();
                if (e == -1) throw error("Unexpected end of input inside a string escape");
                emit(buf, (char) e);
                if (e == 'u') {
                    for (int i = 0; i < 4; i++) {
                        int h = pop();
                        if (h == -1) throw error("Unexpected end of input inside a unicode escape");
                        emit(buf, (char) h);
                    }
                }
            } else if (c == '"') {
                break;
            }
        }
    }

    // Reads a string body (opening quote already consumed) through the closing quote,
    // decoding escape sequences, for use in field-name comparisons.
    private String readDecodedString() throws IOException {
        StringBuilder sb = new StringBuilder();
        while (true) {
            int c = pop();
            if (c == -1) throw error("Unexpected end of input inside a field name");
            if (c == '"') break;
            if (c == '\\') {
                int e = pop();
                switch (e) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        char[] hex = new char[4];
                        for (int i = 0; i < 4; i++) {
                            int h = pop();
                            if (h == -1) throw error("Unexpected end of input inside a unicode escape");
                            hex[i] = (char) h;
                        }
                        sb.append((char) Integer.parseInt(new String(hex), 16));
                        break;
                    default:
                        throw error("Invalid escape sequence '\\" + (char) e + "'");
                }
            } else {
                sb.append((char) c);
            }
        }
        return sb.toString();
    }

    private void expectLiteral(String rest) throws IOException {
        for (int i = 0; i < rest.length(); i++) {
            int c = pop();
            if (c != rest.charAt(i)) {
                throw error("Invalid literal");
            }
        }
    }

    private void skipWhitespace() throws IOException {
        while (true) {
            int c = peek();
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                pop();
            } else {
                break;
            }
        }
    }

    private void expect(char expected) throws IOException {
        int c = pop();
        if (c != expected) {
            throw error("Expected '" + expected + "' but found " + describe(c));
        }
    }

    private static void emit(StringBuilder buf, char c) {
        if (buf != null) buf.append(c);
    }

    private static boolean isDigit(int c) {
        return c >= '0' && c <= '9';
    }

    private String describe(int c) {
        return c == -1 ? "end of input" : "'" + (char) c + "'";
    }

    private JsonStreamException error(String message) {
        return new JsonStreamException(message, position);
    }

    private int peek() throws IOException {
        if (pushback == Integer.MIN_VALUE) {
            pushback = in.read();
        }
        return pushback;
    }

    private int pop() throws IOException {
        int c = peek();
        pushback = Integer.MIN_VALUE;
        if (c != -1) position++;
        return c;
    }
}

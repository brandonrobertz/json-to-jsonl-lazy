# json-to-jsonl

A CLI tool that converts a large JSON file into [JSON Lines](https://jsonlines.org/)
(JSONL) output — one compact JSON value per line.

It's built around [LazyJSON](https://github.com/doubledutch/LazyJSON) for parsing and
validating individual records, plus a small hand-written forward-only scanner for
walking the overall document. This combination means the input file is **never loaded
into memory as a whole** — memory use is bounded by the size of a single record, not by
the size of the file. A ~500MB / 4M-record input file has been verified to convert
correctly with a JVM heap as small as 32MB.

## Requirements

- JDK 17 or newer
- Maven 3.6+

## Building

```bash
mvn package
```

This produces a standalone/uber jar at `target/json-to-jsonl.jar` with the LazyJSON
dependency shaded in — no separate classpath setup is needed to run it.

Run the tests only, without producing a jar:

```bash
mvn test
```

## Usage

```
java -jar target/json-to-jsonl.jar [options] <input.json> [output.jsonl]
```

| Option | Description |
|---|---|
| `-s, --selector <expr>` | jq-style path to the array to stream (default: `.[]`) |
| `-o, --output <file>` | output file (default: stdout, or the 2nd positional argument) |
| `--charset <name>` | character set for input and output (default: `UTF-8`) |
| `--no-validate` | skip per-record validation via LazyJSON (faster) |
| `-q, --quiet` | don't print a live "N records written..." status to stderr |
| `-h, --help` | show usage and exit |

`<input.json>` may be `-` to read from stdin.

While running, the tool prints a live, single-line status to stderr (using `\r` so it
updates in place) showing how many records have been written so far. This is separate
from stdout, so it won't interfere with JSONL output written there. Pass `-q`/`--quiet`
to disable it.

### Selector syntax

By default (`.[]`, or no `--selector` at all), the tool assumes the input is a
top-level JSON array of objects and writes each element as one line — this is the
common case.

The `--selector` flag accepts a small jq-like dotted path so you can point at an array
nested inside an object, or pull out a single field from each matched element:

| Selector | Meaning |
|---|---|
| `.` or `.[]` | (default) the root value is the array to stream |
| `.data.items[]` | descend into `data`, then `items`, and stream that array |
| `.items[].name` | stream `items`, but output just the `name` field of each element |
| `.groups[].items[]` | stream `items` inside every element of `groups` (nested arrays) |

Only the array(s) reached by the selector are read in detail; sibling fields and
values along the way are skipped without being buffered in memory.

## Examples

Default: split a top-level array of objects into JSONL:

```bash
java -jar target/json-to-jsonl.jar users.json users.jsonl
```

Read from stdin, write to stdout:

```bash
cat users.json | java -jar target/json-to-jsonl.jar - > users.jsonl
```

The array to stream is nested inside an object:

```bash
java -jar target/json-to-jsonl.jar -s ".data.items[]" response.json items.jsonl
```

Extract just one field from each element:

```bash
java -jar target/json-to-jsonl.jar -s ".items[].name" response.json names.jsonl
```

## How it works

[LazyJSON](https://github.com/doubledutch/LazyJSON) parses very quickly, but its own
parser needs the *entire* source string in memory up front (it copies it into a
`char[]` and builds a full token tree) — it's "lazy" about deferring value conversion,
not about streaming from disk. That's fine for a single record, but not for a
multi-gigabyte file.

So this tool does the outer traversal itself: a small forward-only scanner reads the
file one character at a time, tracks JSON structure (strings, escapes, nesting depth)
well enough to skip over non-matching branches and find the array(s) named by the
`--selector` path, and captures each matched element as a minified (whitespace-
stripped) string. Only that one captured record — not the surrounding file — is then
handed to LazyJSON's real parser to validate it before it's written out as a line of
JSONL.

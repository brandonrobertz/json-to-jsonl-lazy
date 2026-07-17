package io.jsontojsonl;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JsonToJsonlConverterTest {

    private String convert(String json, String selector, boolean validate) throws IOException {
        StringWriter out = new StringWriter();
        JsonToJsonlConverter converter = new JsonToJsonlConverter(new StringReader(json), out, validate);
        converter.convert(Selector.parse(selector));
        return out.toString();
    }

    @Test
    void defaultSelectorSplitsTopLevelArrayOfObjects() throws IOException {
        String json = "[{\"a\":1},{\"a\":2},{\"a\":3}]";
        String result = convert(json, ".[]", true);
        assertEquals("{\"a\":1}\n{\"a\":2}\n{\"a\":3}\n", result);
    }

    @Test
    void emptySelectorDefaultsToRootArray() throws IOException {
        String json = "[{\"a\":1}]";
        String result = convert(json, null, true);
        assertEquals("{\"a\":1}\n", result);
    }

    @Test
    void prettyPrintedInputIsMinifiedToSingleLinesPerRecord() throws IOException {
        String json = """
                [
                  {
                    "name": "Ada",
                    "tags": ["x", "y"]
                  },
                  {
                    "name": "Grace"
                  }
                ]
                """;
        String result = convert(json, ".[]", true);
        assertEquals("{\"name\":\"Ada\",\"tags\":[\"x\",\"y\"]}\n{\"name\":\"Grace\"}\n", result);
    }

    @Test
    void nestedFieldSelectorLocatesArrayInsideAnObject() throws IOException {
        String json = "{\"meta\":{\"count\":2},\"data\":{\"items\":[{\"id\":1},{\"id\":2}]}}";
        String result = convert(json, ".data.items[]", true);
        assertEquals("{\"id\":1}\n{\"id\":2}\n", result);
    }

    @Test
    void leafFieldAfterWildcardExtractsScalarPerElement() throws IOException {
        String json = "[{\"id\":1,\"name\":\"Ada\"},{\"id\":2,\"name\":\"Grace\"}]";
        String result = convert(json, ".[].name", true);
        assertEquals("\"Ada\"\n\"Grace\"\n", result);
    }

    @Test
    void multipleWildcardsStreamNestedArrays() throws IOException {
        String json = "{\"groups\":[{\"items\":[1,2]},{\"items\":[3]}]}";
        String result = convert(json, ".groups[].items[]", true);
        assertEquals("1\n2\n3\n", result);
    }

    @Test
    void fieldOrderBeforeMatchDoesNotMatter() throws IOException {
        String json = "{\"data\":{\"other\":123,\"items\":[{\"id\":1}]}}";
        String result = convert(json, ".data.items[]", true);
        assertEquals("{\"id\":1}\n", result);
    }

    @Test
    void missingFieldThrowsSelectorException() {
        String json = "{\"data\":{\"items\":[]}}";
        assertThrows(SelectorException.class, () -> convert(json, ".data.nope[]", true));
    }

    @Test
    void wrongTypeAtRootThrowsSelectorException() {
        String json = "{\"a\":1}";
        assertThrows(SelectorException.class, () -> convert(json, ".[]", true));
    }

    @Test
    void emptyArrayProducesNoRecords() throws IOException {
        String result = convert("[]", ".[]", true);
        assertEquals("", result);
    }

    @Test
    void malformedJsonThrowsJsonStreamException() {
        String json = "[{\"a\":1},{\"a\":]";
        assertThrows(JsonStreamException.class, () -> convert(json, ".[]", true));
    }

    @Test
    void stringEscapesArePreservedVerbatim() throws IOException {
        String json = "[{\"s\":\"line1\\nline2 \\\"quoted\\\" \\u00e9\"}]";
        String result = convert(json, ".[]", true);
        assertEquals("{\"s\":\"line1\\nline2 \\\"quoted\\\" \\u00e9\"}\n", result);
    }

    @Test
    void noValidateSkipsLazyJsonButStillEmitsRecords() throws IOException {
        String json = "[{\"a\":1},{\"a\":2}]";
        String result = convert(json, ".[]", false);
        assertEquals("{\"a\":1}\n{\"a\":2}\n", result);
    }

    @Test
    void countReturnedMatchesLinesWritten() throws IOException {
        StringWriter out = new StringWriter();
        JsonToJsonlConverter converter = new JsonToJsonlConverter(
                new StringReader("[1,2,3,4,5]"), out, true);
        long count = converter.convert(Selector.parse(".[]"));
        assertEquals(5, count);
    }

    @Test
    void selectorParsingHandlesVariousForms() {
        assertEquals(1, Selector.parse(".").size());
        assertEquals(1, Selector.parse(".[]").size());
        assertEquals(3, Selector.parse(".data.items[]").size());
        assertEquals(3, Selector.parse(".items[].name").size());
    }
}

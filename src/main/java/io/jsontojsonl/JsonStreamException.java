package io.jsontojsonl;

/** Thrown when the input stream does not contain well-formed JSON at the current position. */
public class JsonStreamException extends RuntimeException {
    public JsonStreamException(String message, long position) {
        super(message + " (at character offset " + position + ")");
    }
}

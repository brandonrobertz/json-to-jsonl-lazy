package io.jsontojsonl;

/** Thrown when a selector path cannot be resolved against the actual document shape. */
public class SelectorException extends RuntimeException {
    public SelectorException(String message) {
        super(message);
    }
}

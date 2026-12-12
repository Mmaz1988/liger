package de.ukon.liger.webservice.rest.dtos;

/**
 * One lexical edge of an XLE chart: {@code label} as {@code get-label} prints it (text, edge id
 * and span, {@code tractor:58[28,35]}), {@code surface} the handle of the token a morpheme
 * belongs to ("" for none), {@code lexentryFound} and {@code unknown} XLE's flags for a matched
 * lexicon entry and for the {@code -unknown} one.
 */
public class LigerLexicalEdge {

    public String handle;
    public String label;
    public boolean isSurface;
    public String surface;
    public boolean lexentryFound;
    public boolean unknown;

    public LigerLexicalEdge() {
    }

    public LigerLexicalEdge(String handle, String label, boolean isSurface, String surface,
                            boolean lexentryFound, boolean unknown) {
        this.handle = handle;
        this.label = label;
        this.isSurface = isSurface;
        this.surface = surface;
        this.lexentryFound = lexentryFound;
        this.unknown = unknown;
    }
}

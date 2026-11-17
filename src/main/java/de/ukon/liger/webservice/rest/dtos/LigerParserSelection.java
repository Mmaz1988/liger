package de.ukon.liger.webservice.rest.dtos;

/**
 * Which parser a parse request uses (xleplusglue docs/plans/UD_PARSING_PLAN.md). Absent or
 * {@code kind: "xle"}: XLE with the loaded grammar, as before. {@code kind: "ud"}: the Stanza
 * service with {@code model} (a language id from {@code /list_ud_models}).
 * {@code maxAnalyses}: for XLE, how many analyses of a sentence are kept at most (absent: 100).
 */
public class LigerParserSelection {
    public String kind;
    public String model;
    public Integer maxAnalyses;

    public LigerParserSelection() {
    }

    public LigerParserSelection(String kind, String model) {
        this.kind = kind;
        this.model = model;
    }

    /** The analysis limit a request asks for; the default when absent. */
    public static int maxAnalyses(LigerParserSelection parser, int defaultLimit) {
        if (parser == null || parser.maxAnalyses == null) {
            return defaultLimit;
        }
        if (parser.maxAnalyses < 1) {
            throw new IllegalArgumentException("maxAnalyses must be at least 1, got " + parser.maxAnalyses);
        }
        return parser.maxAnalyses;
    }

    public static boolean isUd(LigerParserSelection parser) {
        return parser != null && "ud".equals(parser.kind);
    }
}

package de.ukon.liger.webservice.rest.dtos;

/**
 * A sentence whose XLE parse had more solutions than the request's analysis limit
 * ({@link LigerParserSelection#maxAnalyses}): only the first {@code kept} of {@code found} were
 * analysed. Reported so a cut parse does not look complete.
 */
public class LigerAnalysisLimit {
    /** The sentence's position in a sequence request; null elsewhere. */
    public Integer sentenceIndex;
    public String sentence;
    public int kept;
    public int found;
    public int limit;

    public LigerAnalysisLimit() {
    }

    public LigerAnalysisLimit(String sentence, int kept, int found, int limit) {
        this.sentence = sentence;
        this.kept = kept;
        this.found = found;
        this.limit = limit;
    }
}

package de.ukon.liger.webservice.rest.dtos;

import java.util.List;

/** /xle_lexical_edges' answer: the sentence's lexical edges as XLE gives them, and the store
 *  revision they were computed with. */
public class LigerLexicalEdges {

    public List<LigerLexicalEdge> edges;
    public String store;
    public long revision;
    public long currentRevision;

    public LigerLexicalEdges() {
    }

    public LigerLexicalEdges(List<LigerLexicalEdge> edges, String store, long revision, long currentRevision) {
        this.edges = edges;
        this.store = store;
        this.revision = revision;
        this.currentRevision = currentRevision;
    }
}

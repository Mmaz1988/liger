package de.ukon.liger.webservice.rest.dtos;

/**
 * The grammar /use_stored_grammar loaded: {@code grammar} is where the store's copy was written
 * on the server, usable wherever a grammar path is (/list_configs, /load_rules, ...);
 * {@code store}/{@code revision} say which content it is, and {@code currentRevision} where
 * the store is now (greater when an older revision was asked for).
 */
public class LigerStoredGrammar {

    public String grammar;
    public String store;
    public long revision;
    public long currentRevision;

    public LigerStoredGrammar() {
    }

    public LigerStoredGrammar(String grammar, String store, long revision, long currentRevision) {
        this.grammar = grammar;
        this.store = store;
        this.revision = revision;
        this.currentRevision = currentRevision;
    }
}

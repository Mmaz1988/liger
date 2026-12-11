package de.ukon.liger.webservice.rest.dtos;

/**
 * A grammar in a Redis grammar store: the store's name, the main file's path in it, and the
 * store revision to load (null: the current one; a restored session names the one it used).
 */
public class LigerStoredGrammarRequest {

    public String store;
    public String path;
    public Long revision;

    public LigerStoredGrammarRequest() {
    }

    public LigerStoredGrammarRequest(String store, String path) {
        this.store = store;
        this.path = path;
    }
}

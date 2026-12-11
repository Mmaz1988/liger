package de.ukon.liger.webservice.rest.dtos;

/** A grammar in a Redis grammar store: the store's name and the main file's path in it. */
public class LigerStoredGrammarRequest {

    public String store;
    public String path;

    public LigerStoredGrammarRequest() {
    }

    public LigerStoredGrammarRequest(String store, String path) {
        this.store = store;
        this.path = path;
    }
}

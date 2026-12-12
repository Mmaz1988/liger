package de.ukon.liger.webservice.rest.dtos;

/** A sentence to check against a grammar in a Redis grammar store ({@code revision} null: the
 *  current one). */
public class LigerLexicalEdgesRequest {

    public String store;
    public String path;
    public Long revision;
    public String sentence;

    public LigerLexicalEdgesRequest() {
    }
}

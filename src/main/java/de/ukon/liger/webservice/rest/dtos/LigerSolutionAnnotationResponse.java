package de.ukon.liger.webservice.rest.dtos;

import java.util.List;

public class LigerSolutionAnnotationResponse {

    public String sentence;
    public List<LigerSolutionAnnotation> solutions;
    public boolean success = true;
    public Integer failedSentenceIndex;
    public String failureMessage;
    /** Sentences whose XLE parse was cut at the request's analysis limit; empty otherwise. */
    public List<LigerAnalysisLimit> analysisLimits = new java.util.ArrayList<>();

    /** XLE's own Prolog output per syntactic analysis ({@code synId}): what XLE produced, before
     *  our rules. Beside the solutions, so that nothing that keeps a solution keeps it. Only for
     *  sentences XLE parsed in this call. */
    public java.util.Map<String, String> xleProlog = new java.util.LinkedHashMap<>();

    public java.util.LinkedHashMap<String, Object> structureJson;

    public LigerSolutionAnnotationResponse(String sentence, List<LigerSolutionAnnotation> solutions) {
        this.sentence = sentence;
        this.solutions = solutions;
    }

    public LigerSolutionAnnotationResponse(String sentence, List<LigerSolutionAnnotation> solutions, java.util.LinkedHashMap<String, Object> structureJson) {
        this.sentence = sentence;
        this.solutions = solutions;
        this.structureJson = structureJson;
    }

    public static LigerSolutionAnnotationResponse failure(String sentence,
                                                          int failedSentenceIndex,
                                                          String failureMessage) {
        LigerSolutionAnnotationResponse response =
                new LigerSolutionAnnotationResponse(sentence, new java.util.ArrayList<>());
        response.success = false;
        response.failedSentenceIndex = failedSentenceIndex;
        response.failureMessage = failureMessage;
        return response;
    }
}

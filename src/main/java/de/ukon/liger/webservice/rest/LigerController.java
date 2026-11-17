/*
 * "
 *     Copyright (C) 2021 Mark-Matthias Zymla
 *
 *     This file is part of the abstract syntax annotator  (https://github.com/Mmaz1988/abstract-syntax-annotator-web/blob/master/README.md).
 *
 *     This program is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 *
 *     This program is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU General Public License for more details.
 *
 *     You should have received a copy of the GNU General Public License
 *     along with this program.  If not, see <http://www.gnu.org/licenses/>.
 * "
 */

package de.ukon.liger.webservice.rest;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.ukon.liger.analysis.RuleParser.Rule;
import de.ukon.liger.analysis.config.ConfigTree;
import de.ukon.liger.analysis.config.LigerConfigException;
import de.ukon.liger.analysis.config.LigerConfigLoader;
import de.ukon.liger.analysis.config.ResolvedRuleSet;
import de.ukon.liger.analysis.lexicon.LexiconRegistry;
import de.ukon.liger.analysis.RuleParser.RuleParser;
import de.ukon.liger.analysis.QueryParser.QueryParser;
import de.ukon.liger.analysis.QueryParser.HierarchyParser;
import de.ukon.liger.analysis.QueryParser.HierarchyRegistry;
import de.ukon.liger.analysis.QueryParser.EmbeddedDefinitionExtractor;
import de.ukon.liger.analysis.QueryParser.QueryParserResult;
import de.ukon.liger.analysis.QueryParser.Solution;
import de.ukon.liger.analysis.QueryParser.SolutionKey;
import de.ukon.liger.analysis.QueryParser.TemplateParser;
import de.ukon.liger.analysis.QueryParser.TemplateRegistry;
import de.ukon.liger.reasoning.AxiomExtractor;
import de.ukon.liger.semantics.GlueSemantics;
import de.ukon.liger.semantics.SequenceGraphAssembler;
import de.ukon.liger.syntax.GraphConstraint;
import de.ukon.liger.syntax.LinguisticStructure;
import de.ukon.liger.syntax.NodeIdPolicy;
import de.ukon.liger.syntax.xle.XLEoperator;
import de.ukon.liger.utilities.PathVariables;
import de.ukon.liger.utilities.VariableHandler;
import de.ukon.liger.utilities.XLEStarter;
import de.ukon.liger.webservice.rest.dtos.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@CrossOrigin
@RestController
public class LigerController {

    private static final NodeIdPolicy NODE_ID_POLICY = NodeIdPolicy.legacyCompatibleDefaults();
    private static final int MAX_SEQUENCE_VARIANTS = 256;
    private static final Pattern SOURCE_INDEX = Pattern.compile("\\[(\\d+)]");
    private final static Logger LOGGER = Logger.getLogger(LigerController.class.getName());

    @Autowired
    private LigerService ligerService;
    @Autowired
    private SourceIndexResolverService sourceIndexResolverService;
    @Autowired
    private DrsProvenanceService drsProvenanceService;

    public LigerController(){

    };

    @CrossOrigin
    @PostMapping(value = "/resolve_source_spans", produces = "application/json", consumes = "application/json")
    public LigerSourceSpanResponse resolveSourceSpans(@RequestBody LigerSourceSpanRequest request) {
        if (request == null || request.structure == null || request.sourceIndexGroups == null) {
            throw new ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "structure and sourceIndexGroups are required");
        }

        LinguisticStructure structure = LinguisticStructure.parseFromJson(request.structure);
        SourceIndexResolverService resolver = sourceIndexResolverService == null
                ? new SourceIndexResolverService() : sourceIndexResolverService;
        return new LigerSourceSpanResponse(resolver.resolveGroups(structure, request.sourceIndexGroups));
    }

    /** Maps the referents and conditions of one semantic solution's DRS graph onto the input
     *  string: tokens and 0-based character spans per condition, and per referent the span of
     *  its whole description (see {@link DrsProvenanceService}). */
    @CrossOrigin
    @PostMapping(value = "/drs_provenance", produces = "application/json", consumes = "application/json")
    public LigerDrsProvenanceResponse drsProvenance(@RequestBody LigerDrsProvenanceRequest request) {
        if (request == null || request.syntax == null || request.drs == null) {
            throw new ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "syntax and drs are required");
        }
        DrsProvenanceService service = drsProvenanceService == null
                ? new DrsProvenanceService() : drsProvenanceService;
        return service.describe(parseStructureMap(request.syntax), parseStructureMap(request.drs));
    }


    /************************************************************************
     Methods for processing single sentences
     TODO: allow for switching between packed and unpacked f-structures
     ************************************************************************/


    /** This method is used for analyzying a multistage grammar. This only allows mcs from the grammar
     */
    @CrossOrigin
    //(origins = "http://localhost:63342")
    @PostMapping(value = "/parse_xle", produces = "application/json", consumes = "application/json")
    public LigerSolutionAnnotationResponse parseXLE(@RequestBody LigerRequest request) throws IOException {

        //    System.out.println(request.sentence);
        //   System.out.println(request.ruleString);
        XLEStarter starter = new XLEStarter();
        starter.generateXLEStarterFile();
        XLEoperator parser = new XLEoperator(new VariableHandler(), starter.operatingSystem);

        List<LinguisticStructure> fsList = parser.parseSingle(request.sentence, true);

       // System.out.println(fs.getSubstructures("GLUE"));

        GlueSemantics sem = new GlueSemantics();
        List<LigerSolutionAnnotation> solutions = new ArrayList<>();

        for (int i = 0; i < fsList.size(); i++) {
            LinguisticStructure fs = fsList.get(i);
            LOGGER.fine(fs.constraints.toString());
            sem.annotateSyntheticMcIndices(fs);
            String semString = sem.returnMultiStageMeaningConstructors(fs);
            String solutionKey = solutionKeyFor(fs, i);
            LigerSolutionAnnotation solution = new LigerSolutionAnnotation(
                    solutionKey,
                    new LigerWebGraph(fs.constraints, fs.annotation),
                    fs.toJson(),
                    new LinkedHashSet<>(),
                    semString,
                    countMeaningConstructorSets(semString),
                    new GrammarAxioms()
            );
            solution.sentenceAnalysis = sentenceSyntaxAnalysis(
                    solutionKey, solutionKey, request.sentence, fs, solution.graph, semString);
            solutions.add(solution);
        }

        LOGGER.info("Finished LiGER annotation. Returning results...");
        return new LigerSolutionAnnotationResponse(request.sentence, solutions);
    }


    /** The method for applying a hybrid semantic analysis with meaning constructors in the grammar and additiona mcs from Liger
     */
    @CrossOrigin
    //(origins = "http://localhost:63342")
    @PostMapping(value = "/apply_rules_xle", produces = "application/json", consumes = "application/json")
    public LigerSolutionAnnotationResponse applyRuleRequestXLE2(@RequestBody LigerRequest request) throws IOException {
        SentenceParser parser = new SentenceParser(request.parser);

        // No caller-supplied id on the single-sentence endpoint; the solution key stands
        // in, which is self-consistent because there is only one sentence in play.
        SentenceAnnotation annotated = annotateSentence(
                null, request.sentence, request.ruleString, parser);

        LOGGER.info("Finished LiGER annotation. Returning results...");
        LigerSolutionAnnotationResponse response = annotated.failure() != null
                ? LigerSolutionAnnotationResponse.failure(request.sentence, 0, annotated.failure())
                : new LigerSolutionAnnotationResponse(request.sentence, annotated.solutions());
        addLimit(response, parser.takeLimit(), null);
        return response;
    }

    private static void addLimit(LigerSolutionAnnotationResponse response, LigerAnalysisLimit limit,
                                 Integer sentenceIndex) {
        if (limit != null) {
            limit.sentenceIndex = sentenceIndex;
            response.analysisLimits.add(limit);
        }
    }

    /** One sentence's full annotation: one {@link LigerSolutionAnnotation} per syntactic
     *  analysis and rule branch (a {@code ?+=>}/{@code ?*=>} rule's branches are as many
     *  semantics of one parse), each carrying its own structure, graph, meaning constructors
     *  and sentence analysis. Branches with the same meaning constructors are one solution.
     *
     *  Extracted so {@code /apply_rules_to_batch} is literally N of these rather than a
     *  parallel implementation returning less. It used to return ONE annotation per
     *  sentence with every analysis's meaning constructors concatenated, no
     *  {@code structureJson} at all, no {@code structureVariants} and only the first
     *  analysis's graph -- which forced every consumer to compensate. See
     *  xleplusglue/docs/plans/SHARED_PIPELINE_PLAN.md, Stage 4 and invariant I6.
     */
    SentenceAnnotation annotateSentence(String sentenceId, String sentence, String ruleString,
                                        SentenceParser parser) throws IOException {
        List<LinguisticStructure> fsList;
        try {
            fsList = parser.parse(sentenceId, sentence);
        } catch (IllegalStateException e) {
            return new SentenceAnnotation(List.of(), new LinkedHashSet<>(), 0, e.getMessage());
        }
        if (fsList == null || fsList.isEmpty()) {
            return new SentenceAnnotation(List.of(), new LinkedHashSet<>(), 0,
                    "No parse was found for " + quoted(sentence) + ".");
        }

        // Constructed per sentence, WITH that sentence's structures -- the batch endpoint
        // used to share one RuleParser across every sentence, which made
        // getAppliedRules() cumulative and its per-sentence rule counts wrong.
        RuleParser rp = new RuleParser(fsList, ruleString);

        GlueSemantics sem = new GlueSemantics();
        List<LigerSolutionAnnotation> solutions = new ArrayList<>();
        LinkedHashSet<LigerRule> allAppliedRules = new LinkedHashSet<>();
        int addedAnnotations = 0;
        int branchCount = 0;

        for (int i = 0; i < fsList.size(); i++) {
            LinguisticStructure fs = fsList.get(i);
            LinkedHashSet<LigerRule> appliedLigerRules = new LinkedHashSet<>();

            Set<LinguisticStructure> branches = rp.addAnnotation2(new LinkedHashSet<>(Collections.singleton(fs)));
            for (Rule r : rp.getAppliedRules()) {
                appliedLigerRules.add(new LigerRule(r.toString(), r.getRuleIndex(), r.getLineNumber()));
            }
            allAppliedRules.addAll(appliedLigerRules);
            // A rule deleted every branch of this analysis: it has no solution.
            if (branches.isEmpty()) {
                continue;
            }
            List<BranchConstructors> distinct = distinctByConstructors(branches, sem, parser, sentence);
            for (int b = 0; b < distinct.size(); b++) {
                LinguisticStructure branch = distinct.get(b).structure();
                String currentSemString = distinct.get(b).meaningConstructors();
                LigerWebGraph lg = new LigerWebGraph(branch.constraints, branch.annotation);
                addedAnnotations += branch.annotation.size();
                GrammarAxioms axioms = new AxiomExtractor().extractGrammarAxioms(branch);

                String solutionKey = branchKey(solutionKeyFor(fs, i), b);
                LigerSolutionAnnotation solutionAnnotation = new LigerSolutionAnnotation(
                        solutionKey,
                        lg,
                        branch.toJson(),
                        appliedLigerRules,
                        currentSemString,
                        countMeaningConstructorSets(currentSemString),
                        axioms
                );
                solutionAnnotation.sentenceAnalysis = sentenceSyntaxAnalysis(
                        sentenceId != null ? sentenceId : solutionKey,
                        solutionKey, sentence, branch, lg, currentSemString);
                solutions.add(solutionAnnotation);
            }
            branchCount += branches.size();
        }
        logRuleSummary("Semantic rules", quoted(sentence) + " (" + fsList.size() + " analysis(es))",
                allAppliedRules.size(), rp.getRules().size(), branchCount, addedAnnotations);
        return new SentenceAnnotation(solutions, allAppliedRules, addedAnnotations,
                solutions.isEmpty() ? "No analysis of the sentence is left: " + rp.deletionReason() : null);
    }

    /** A rule branch with its meaning constructors. */
    private record BranchConstructors(LinguisticStructure structure, String meaningConstructors) {
    }

    /**
     * The branches of one analysis with their meaning constructors, one per distinct constructor
     * set: branches that differ only in facts that make no constructor give the same readings, so
     * they are one solution (the first branch's structure is kept). In branch order.
     */
    private List<BranchConstructors> distinctByConstructors(Set<LinguisticStructure> branches, GlueSemantics sem,
                                                           SentenceParser parser, String sentence) throws IOException {
        LinkedHashMap<String, BranchConstructors> distinct = new LinkedHashMap<>();
        for (LinguisticStructure branch : branches) {
            sem.annotateSyntheticMcIndices(branch);
            String meaningConstructors = sem.returnMeaningConstructors(branch, parser.prologMcs(), false, true);
            distinct.putIfAbsent(meaningConstructors, new BranchConstructors(branch, meaningConstructors));
        }
        if (distinct.size() < branches.size()) {
            LOGGER.info(quoted(sentence) + ": " + branches.size() + " rule branches, " + distinct.size()
                    + " with distinct meaning constructors; the others are merged into them.");
        }
        return new ArrayList<>(distinct.values());
    }

    /** Numbers a sentence's candidates S<n>, counting on from {@code next}; returns the next number. */
    private static int numberCandidates(List<SequenceCandidate> candidates, int next) {
        for (SequenceCandidate candidate : candidates) {
            candidate.structure().local_id = "S" + next++;
        }
        return next;
    }

    /** A branch's solution key: the first branch keeps its analysis's key, so rules without
     *  branching change nothing; later ones are {@code <key>-b<n>}. */
    private static String branchKey(String analysisKey, int branchIndex) {
        return branchIndex == 0 ? analysisKey : analysisKey + "-b" + (branchIndex + 1);
    }

    /** What {@link #annotateSentence} produces: the per-analysis solutions plus the two
     *  aggregates the batch report needs, and why there is no solution if rules deleted every
     *  analysis. */
    record SentenceAnnotation(List<LigerSolutionAnnotation> solutions,
                                      LinkedHashSet<LigerRule> appliedRules,
                                      int addedAnnotations,
                                      String failure) {
    }

    /** The parser a request asked for (UD_PARSING_PLAN.md): XLE with the loaded grammar --
     *  started only when used -- or the Stanza service with a UD model. A UD parse that fails
     *  throws {@code IllegalStateException} with the reason; it never falls back to XLE. */
    static final class SentenceParser {
        private final LigerParserSelection selection;
        /** Parses handed in instead of parsing (tests): UD structures, every sentence the same. */
        private final List<LinguisticStructure> supplied;
        private XLEStarter starter;
        private XLEoperator xle;
        /** The last parse's cut at the analysis limit, until taken (takeLimit). */
        private LigerAnalysisLimit lastLimit;

        SentenceParser(LigerParserSelection selection) {
            this(selection, null);
        }

        /** A parser that returns copies of {@code structures} for any sentence. */
        static SentenceParser supplying(List<LinguisticStructure> structures) {
            LigerParserSelection ud = new LigerParserSelection();
            ud.kind = "ud";
            ud.model = "supplied";
            return new SentenceParser(ud, structures);
        }

        private SentenceParser(LigerParserSelection selection, List<LinguisticStructure> supplied) {
            this.selection = selection;
            this.supplied = supplied;
            if (LigerParserSelection.isUd(selection) && (selection.model == null || selection.model.isBlank())) {
                throw new IllegalArgumentException("A UD parse needs a model (see /list_ud_models).");
            }
            try {
                LigerParserSelection.maxAnalyses(selection, XLEoperator.MAX_SOLUTIONS);
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
            }
        }

        List<LinguisticStructure> parse(String sentenceId, String sentence) throws IOException {
            if (supplied != null) {
                return supplied.stream().map(LinguisticStructure::copy).toList();
            }
            lastLimit = null;
            if (LigerParserSelection.isUd(selection)) {
                return List.of(StanzaClient.parse(sentenceId, sentence, selection.model));
            }
            int limit = LigerParserSelection.maxAnalyses(selection, XLEoperator.MAX_SOLUTIONS);
            XLEoperator.ParsedSentence parsed = xle().parseSingle(sentence, true, limit);
            if (parsed.found() != null && parsed.found() > limit) {
                lastLimit = new LigerAnalysisLimit(sentence, parsed.structures().size(), parsed.found(), limit);
            }
            return parsed.structures();
        }

        /** The last parse's cut at the analysis limit, or null; cleared by taking it. */
        LigerAnalysisLimit takeLimit() {
            LigerAnalysisLimit limit = lastLimit;
            lastLimit = null;
            return limit;
        }

        /** Whether the grammar's MCs are read from its Prolog output (XLE without glue). */
        boolean prologMcs() throws IOException {
            return !LigerParserSelection.isUd(selection) && !starter().isGlue;
        }

        private XLEStarter starter() throws IOException {
            if (starter == null) {
                starter = new XLEStarter();
                starter.generateXLEStarterFile();
            }
            return starter;
        }

        private XLEoperator xle() throws IOException {
            if (xle == null) {
                xle = new XLEoperator(new VariableHandler(), starter().operatingSystem);
            }
            return xle;
        }
    }

    /** The UD models the Stanza service has installed; {@code error} says why there are none
     *  when it cannot be reached. The client enables its UD toggle only on a non-empty list. */
    @CrossOrigin
    @GetMapping(value = "/list_ud_models", produces = "application/json")
    public Map<String, Object> listUdModels() {
        Map<String, Object> result = new LinkedHashMap<>();
        try {
            result.put("models", StanzaClient.models());
            result.put("error", null);
        } catch (RuntimeException e) {
            result.put("models", List.of());
            result.put("error", "The Stanza service at " + StanzaClient.url() + " is not reachable: " + e.getMessage());
        }
        return result;
    }

    /**
     * Parses a sentence sequence, assembles syntactic variants, and only then
     * extracts meaning constructors from each assembled graph.
     */
    @CrossOrigin
    @PostMapping(value = "/apply_rules_xle_sequence", produces = "application/json", consumes = "application/json")
    public LigerSolutionAnnotationResponse applyRuleRequestXLESequence(
            @RequestBody LigerSequenceRequest request) throws IOException {
        if (request == null || request.sentences == null || request.sentences.isEmpty()) {
            throw new IllegalArgumentException("At least one sentence is required");
        }
        return applyRuleRequestXLESequence(request, new SentenceParser(request.parser));
    }

    LigerSolutionAnnotationResponse applyRuleRequestXLESequence(LigerSequenceRequest request, SentenceParser parser)
            throws IOException {

        List<List<SequenceCandidate>> candidatesBySentence = new ArrayList<>();
        List<LigerAnalysisLimit> limits = new ArrayList<>();
        int analysisIndex = 0;
        for (int sentenceIndex = 0; sentenceIndex < request.sentences.size(); sentenceIndex++) {
            String sentence = request.sentences.get(sentenceIndex);
            List<LinguisticStructure> parsed;
            // Per-index, not all-or-nothing: a caller supplying already-parsed structures
            // for the prior sentences while deliberately leaving the newest sentence
            // unsupplied (so it gets parsed and rule-applied fresh, positionally numbered
            // into this sequence) sends a `parsedSentences` array ONE SHORTER than
            // `sentences` -- requiring exact length equality made that supply path
            // unreachable for every caller (both the analysis view's addSentence() and
            // chat's sequence rebase), silently forcing every sentence to be re-parsed via
            // XLE on every call instead of reusing already-parsed structures.
            boolean suppliedThisSentence = request.parsedSentences != null
                    && sentenceIndex < request.parsedSentences.size()
                    && request.parsedSentences.get(sentenceIndex) != null
                    && !request.parsedSentences.get(sentenceIndex).isEmpty();
            boolean suppliedLastSentence = !suppliedThisSentence
                    && sentenceIndex == request.sentences.size() - 1
                    && request.parsedLastSentence != null
                    && !request.parsedLastSentence.isEmpty();
            if (suppliedThisSentence) {
                parsed = request.parsedSentences.get(sentenceIndex).stream()
                        .map(LinguisticStructure::parseFromJson)
                        .toList();
            } else if (suppliedLastSentence) {
                parsed = request.parsedLastSentence.stream()
                        .map(LinguisticStructure::parseFromJson)
                        .toList();
            } else {
                try {
                    parsed = parser.parse(sentenceIdFor(request.sentenceIds, sentenceIndex), sentence);
                    LigerAnalysisLimit limit = parser.takeLimit();
                    if (limit != null) {
                        limit.sentenceIndex = sentenceIndex;
                        limits.add(limit);
                    }
                } catch (IllegalStateException e) {
                    return LigerSolutionAnnotationResponse.failure(
                            String.join("\n", request.sentences), sentenceIndex, e.getMessage());
                }
            }
            if (parsed == null || parsed.isEmpty()) {
                return LigerSolutionAnnotationResponse.failure(
                        String.join("\n", request.sentences),
                        sentenceIndex,
                        "No parse was found for sentence " + (sentenceIndex + 1));
            }
            // One numbering for the whole sequence, whichever way a sentence arrived: its
            // analyses are S<n>, counted in sentence order across the call -- what a parse of
            // every sentence in this call gives (A|B|C with 2|4|1 analyses: S0,S1|S2..S5|S6).
            // A supplied structure kept its own id instead (every standalone parse is S0), and
            // a sentence parsed in a call where the earlier ones were supplied restarted at S0
            // too, so parts, syntax ids and sequence keys collided (sequence-1-S0+S0).
            // Numbered once the candidates are known: a rule branch is a candidate of its own,
            // as /apply_rules_xle makes it a solution of its own, so a sentence parsed here and
            // the same sentence's solutions supplied are numbered alike.
            List<SequenceCandidate> candidates = new ArrayList<>();
            if (suppliedThisSentence || suppliedLastSentence) {
                // The client has already parsed and rewritten the current
                // sentence through /apply_rules_xle. Reuse those structures;
                // applying the base rule set again would duplicate work and
                // annotations.
                for (LinguisticStructure structure : parsed) {
                    candidates.add(new SequenceCandidate(structure, new LinkedHashSet<>()));
                }
                LOGGER.info("Supplied " + quoted(sentence) + " (" + parsed.size()
                        + " analysis(es)): already parsed and rule-applied, reused");
                analysisIndex = numberCandidates(candidates, analysisIndex);
                candidatesBySentence.add(candidates);
                continue;
            }
            Set<String> sentenceAppliedRules = new LinkedHashSet<>();
            String deletionReason = null;
            int sentenceBranches = 0;
            int sentenceFacts = 0;
            int ruleTotal = 0;
            for (LinguisticStructure structure : parsed) {
                if (request.ruleString == null || request.ruleString.isBlank()) {
                    candidates.add(new SequenceCandidate(structure, new LinkedHashSet<>()));
                    continue;
                }

                RuleParser ruleParser = new RuleParser(
                        new ArrayList<>(Collections.singletonList(structure)), request.ruleString);
                Set<LinguisticStructure> branches = ruleParser.addAnnotation2(
                        new LinkedHashSet<>(Collections.singleton(structure)));
                if (branches.isEmpty()) {
                    deletionReason = ruleParser.deletionReason();
                }
                LinkedHashSet<LigerRule> appliedRules = new LinkedHashSet<>();
                for (Rule rule : ruleParser.getAppliedRules()) {
                    appliedRules.add(new LigerRule(rule.toString(), rule.getRuleIndex(), rule.getLineNumber()));
                    sentenceAppliedRules.add(rule.getRuleIndex() + ":" + rule.getLineNumber());
                }
                ruleTotal = ruleParser.getRules().size();
                sentenceBranches += branches.size();
                sentenceFacts += branches.stream().findFirst()
                        .map(branch -> branch.annotation == null ? 0 : branch.annotation.size()).orElse(0);
                for (BranchConstructors branch : distinctByConstructors(branches, new GlueSemantics(), parser, sentence)) {
                    candidates.add(new SequenceCandidate(branch.structure(), appliedRules));
                }
            }
            if (request.ruleString != null && !request.ruleString.isBlank()) {
                logRuleSummary("Semantic rules", quoted(sentence) + " (" + parsed.size() + " analysis(es))",
                        sentenceAppliedRules.size(), ruleTotal, sentenceBranches, sentenceFacts);
            }
            if (candidates.isEmpty()) {
                return LigerSolutionAnnotationResponse.failure(
                        String.join("\n", request.sentences),
                        sentenceIndex,
                        "No rewritten solution was found for sentence " + (sentenceIndex + 1)
                                + (deletionReason == null ? "" : ": " + deletionReason));
            }
            analysisIndex = numberCandidates(candidates, analysisIndex);
            candidatesBySentence.add(candidates);
        }

        List<List<SequenceCandidate>> variants = new ArrayList<>();
        collectSequenceVariants(candidatesBySentence, 0, new ArrayList<>(), variants);
        GlueSemantics semantics = new GlueSemantics();
        List<LigerSolutionAnnotation> solutions = new ArrayList<>();
        int variantIndex = 1;

        for (List<SequenceCandidate> variant : variants) {
            List<LinguisticStructure> structures = variant.stream()
                    .map(SequenceCandidate::structure)
                    .collect(Collectors.toList());

            List<String> sentenceMeaningConstructors = new ArrayList<>();
            List<Integer> sentenceSourceOffsets = new ArrayList<>();
            int sourceIndexOffset = 0;
            for (LinguisticStructure structure : structures) {
                semantics.annotateSyntheticMcIndices(structure);
                sentenceSourceOffsets.add(sourceIndexOffset);
                String sentenceMeaningConstructorsText = semantics.returnMeaningConstructors(
                        structure, parser.prologMcs(), false, true, true);
                sentenceMeaningConstructors.add(
                        shiftSourceIndexes(sentenceMeaningConstructorsText, sourceIndexOffset));
                sourceIndexOffset += maxSyntheticMcIndex(structure);
            }

            LinguisticStructure sequence = SequenceGraphAssembler.assemble(structures);
            String meaningConstructors = String.join("\n", sentenceMeaningConstructors);
            LinkedHashSet<LigerRule> appliedRules = variant.stream()
                    .flatMap(candidate -> candidate.appliedRules().stream())
                    .collect(Collectors.toCollection(LinkedHashSet::new));

            GrammarAxioms axioms = new AxiomExtractor().extractGrammarAxioms(sequence);
            String sourceKey = variant.stream()
                    .map(candidate -> candidate.structure().local_id == null
                            ? "solution" : candidate.structure().local_id)
                    .collect(Collectors.joining("+"));
            String key = "sequence-" + variantIndex + "-" + sourceKey;

            LigerSolutionAnnotation solution = new LigerSolutionAnnotation(
                     key,
                     new LigerWebGraph(sequence.constraints, sequence.annotation),
                     sequence.toJson(),
                     appliedRules,
                     meaningConstructors,
                     countMeaningConstructorSets(meaningConstructors),
                     axioms);
             solution.sequenceAnalysis = sequenceSyntaxAnalysis(
                     key, request.sentences, request.sentenceIds, structures, sequence,
                     sentenceMeaningConstructors, meaningConstructors);
            for (int sentenceIndex = 0; sentenceIndex < structures.size(); sentenceIndex++) {
                LinguisticStructure structure = structures.get(sentenceIndex);
                solution.sequenceParts.add(new LigerSequencePartResult(
                        sentenceIndex,
                        sentenceIdFor(request.sentenceIds, sentenceIndex),
                        structure.local_id,
                        structure.local_id,
                        sentenceMeaningConstructors.get(sentenceIndex),
                        sentenceSourceOffsets.get(sentenceIndex),
                        structure.local_id));
            }
            solutions.add(solution);
            variantIndex++;
        }

        LigerSolutionAnnotationResponse response = new LigerSolutionAnnotationResponse(
                String.join("\n", request.sentences), solutions);
        response.analysisLimits.addAll(limits);
        return response;
    }

    /**
     * @param sentenceId identifies the SENTENCE (the caller's own id where there is one).
     *                   Distinct from {@code solutionKey}, which identifies one syntactic
     *                   ANALYSIS of it. Conflating them is not cosmetic: GSWB derives its
     *                   reading ids from {@code origin.sentenceId}, and solution keys are
     *                   numbered globally across a batch, so a sentence with two analyses
     *                   shifts every later sentence's key by one. Reading ids then carried
     *                   another sentence's number -- sentence S3's readings appearing as
     *                   {@code S4-s2} while sentence S4's appeared as {@code S5-s0}.
     */
    private SentenceAnalysis sentenceSyntaxAnalysis(String sentenceId, String solutionKey, String text,
                                                     LinguisticStructure structure,
                                                     LigerWebGraph graph,
                                                     String meaningConstructors) {
        SentenceAnalysis sentence = new SentenceAnalysis(sentenceId, text);
        sentence.syntax.add(new SyntacticAnalysis(solutionKey, structure.toJson(), graph,
                meaningConstructors, countMeaningConstructorSets(meaningConstructors)));
        return sentence;
    }

    private SequenceAnalysis sequenceSyntaxAnalysis(String id, List<String> texts,
                                                     List<String> sentenceIds,
                                                     List<LinguisticStructure> structures,
                                                     LinguisticStructure sequence,
                                                     List<String> sentenceMeaningConstructors,
                                                     String meaningConstructors) {
        SequenceAnalysis result = new SequenceAnalysis(id, String.join("\n", texts));
        result.syntax.add(new SyntacticAnalysis(id, sequence.toJson(),
                new LigerWebGraph(sequence.constraints, sequence.annotation),
                null, 0));
        for (int index = 0; index < structures.size(); index++) {
            LinguisticStructure structure = structures.get(index);
            String sentenceId = sentenceIdFor(sentenceIds, index);
            SentenceAnalysis sentence = new SentenceAnalysis(sentenceId,
                    index < texts.size() ? texts.get(index) : sentenceId);
            String syntaxId = structure.local_id == null ? sentenceId : structure.local_id;
            sentence.syntax.add(new SyntacticAnalysis(syntaxId, structure.toJson(),
                    new LigerWebGraph(structure.constraints, structure.annotation),
                    sentenceMeaningConstructors.get(index),
                    countMeaningConstructorSets(sentenceMeaningConstructors.get(index))));
            result.sentences.add(sentence);
        }
        return result;
    }

    private String sentenceIdFor(List<String> sentenceIds, int index) {
        if (sentenceIds != null && index < sentenceIds.size()
                && sentenceIds.get(index) != null && !sentenceIds.get(index).isBlank()) {
            return sentenceIds.get(index);
        }
        return "sentence-" + (index + 1);
    }

    private String shiftSourceIndexes(String meaningConstructors, int offset) {
        if (offset == 0 || meaningConstructors == null || meaningConstructors.isEmpty()) {
            return meaningConstructors;
        }
        Matcher matcher = SOURCE_INDEX.matcher(meaningConstructors);
        return matcher.replaceAll(match -> "[" + (Integer.parseInt(match.group(1)) + offset) + "]");
    }

    private int maxSyntheticMcIndex(LinguisticStructure structure) {
        int max = 0;
        if (structure == null || structure.constraints == null) {
            return max;
        }
        for (GraphConstraint constraint : structure.constraints) {
            if (!"SYN-ID".equals(constraint.getRelationLabel())) {
                continue;
            }
            Matcher matcher = Pattern.compile("i(\\d+)").matcher(String.valueOf(constraint.getFsValue()));
            if (matcher.matches()) {
                max = Math.max(max, Integer.parseInt(matcher.group(1)));
            }
        }
        return max;
    }

    private void collectSequenceVariants(List<List<SequenceCandidate>> candidatesBySentence,
                                         int sentenceIndex,
                                         List<SequenceCandidate> current,
                                         List<List<SequenceCandidate>> output) {
        if (output.size() >= MAX_SEQUENCE_VARIANTS) {
            throw new IllegalArgumentException("The syntactic sequence has too many variants");
        }
        if (sentenceIndex == candidatesBySentence.size()) {
            output.add(new ArrayList<>(current));
            return;
        }
        for (SequenceCandidate candidate : candidatesBySentence.get(sentenceIndex)) {
            current.add(candidate);
            collectSequenceVariants(candidatesBySentence, sentenceIndex + 1, current, output);
            current.remove(current.size() - 1);
        }
    }

    private record SequenceCandidate(LinguisticStructure structure,
                                     LinkedHashSet<LigerRule> appliedRules) {
    }


    /** Method that takes a linguistic structure sjon and a rule string and applies the rules to the linguistic structure.
     * This assumes the sentence field to be a json string serializable into a Linguistic structure.
     */

    @CrossOrigin
    //(origins = "http://localhost:63342")
    @PostMapping(value = "/apply_rules_base", produces = "application/json", consumes = "application/json")
    public LigerRuleAnnotation applyRulesToLingStructure(@RequestBody LigerRequest request) throws IOException {


        ObjectMapper mapper = new ObjectMapper();

        //Assume that sentence is a json String describing a linguistic structure

        //parse Json string to hashmap
        LinkedHashMap lsmap = mapper.readValue(request.sentence, LinkedHashMap.class);

        List<LinguisticStructure> fsList = new ArrayList<>();
        LinguisticStructure ls = LinguisticStructure.parseFromJson(lsmap);

        ls.cp.choiceNodes = new ArrayList<>();
        ls.cp.choices.add(ls.cp.rootChoice);

        fsList.add(ls);

        //Apply rewrite rules
        RuleParser rp = new RuleParser(fsList, request.ruleString);

        GlueSemantics sem = new GlueSemantics();
        List<String> semString = new ArrayList<>();
        LigerWebGraph lg = null;
        GrammarAxioms axioms = new GrammarAxioms();
        Set<LinguisticStructure> branches = new LinkedHashSet<>();
        LinguisticStructure primary = ls;

        LinkedHashMap<String,LinkedHashSet<LigerRule>> appliedRules = new LinkedHashMap<>();

        for (LinguisticStructure fs : fsList) {
            LinkedHashSet<LigerRule> appliedLigerRules = new LinkedHashSet<>();

            branches = rp.addAnnotation2(new LinkedHashSet<>(Collections.singleton(fs)));
            if (branches.isEmpty()) {
                LigerRuleAnnotation deleted = new LigerRuleAnnotation(null, new LinkedHashSet<>(), "", axioms);
                deleted.structureVariants = new ArrayList<>();
                deleted.failureMessage = rp.deletionReason();
                return deleted;
            }
            primary = branches.iterator().next();
            sem.annotateSyntheticMcIndices(primary);

            lg = new LigerWebGraph(primary.constraints, primary.annotation);


            for (Rule r : rp.getAppliedRules()) {
                appliedLigerRules.add(new LigerRule(r.toString(), r.getRuleIndex(), r.getLineNumber()));
            }
            appliedRules.put(primary.local_id, appliedLigerRules);
            semString.add(sem.returnMeaningConstructors(primary, false, false, true));


            axioms = new AxiomExtractor().extractGrammarAxioms(primary);

        }

        LOGGER.info("Finished LiGER annotation. Returning results...");
        LigerRuleAnnotation response = new LigerRuleAnnotation(lg,
                appliedRules.values().stream().findFirst().orElseGet(LinkedHashSet::new),
                String.join("\n", semString), axioms);
        LinkedHashMap<Integer, LinkedHashSet<GraphConstraint>> primaryAddedAnnotations =
                addedAnnotationsForBranch(rp, primary);
        response.addedAnnotationsByRule = primaryAddedAnnotations;
        response.highlightedNodeIdsByRule = collectHighlightedNodeIdsByRule(primaryAddedAnnotations);
        response.highlightedNodeIds = collectHighlightedNodeIdsFromGroups(primaryAddedAnnotations.values());
        response.structureJson = primary == null ? ls.toJson() : primary.toJson();
        response.structureVariants = toStructureVariants(branches);
        response.structureVariantGraphs = toStructureVariantGraphs(branches);
        return response;
    }

    private String solutionKeyFor(LinguisticStructure fs, int index) {
        if (fs != null && fs.local_id != null && !fs.local_id.isBlank()) {
            return fs.local_id;
        }

        return "solution-" + (index + 1);
    }

    private int countMeaningConstructorSets(String meaningConstructors) {
        if (meaningConstructors == null || meaningConstructors.isBlank()) {
            return 0;
        }

        int count = 0;
        int depth = 0;

        for (String line : meaningConstructors.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("//")) {
                continue;
            }

            if ("{".equals(trimmed)) {
                if (depth == 0) {
                    count++;
                }
                depth++;
            } else if ("}".equals(trimmed)) {
                depth = Math.max(0, depth - 1);
            }
        }

        return count;
    }

    private List<LinkedHashMap<String, Object>> toStructureVariants(Set<LinguisticStructure> branches) {
        List<LinkedHashMap<String, Object>> variants = new ArrayList<>();
        if (branches == null) {
            return variants;
        }

        for (LinguisticStructure structure : branches) {
            if (structure != null) {
                variants.add(structure.toJson());
            }
        }

        return variants;
    }

    private List<LigerWebGraph> toStructureVariantGraphs(Set<LinguisticStructure> branches) {
        List<LigerWebGraph> variants = new ArrayList<>();
        if (branches == null) {
            return variants;
        }

        for (LinguisticStructure structure : branches) {
            if (structure != null) {
                variants.add(new LigerWebGraph(structure.constraints, structure.annotation));
            }
        }

        return variants;
    }

    @CrossOrigin
    @PostMapping(value = "/parse_uploaded_structure", produces = "application/json", consumes = "application/json")
    public LigerRuleAnnotation parseUploadedStructure(@RequestBody LigerStructureUploadRequest request) {
        try {
            return renderUploadedStructure(request);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @CrossOrigin
    @PostMapping(value = "/render_graph", produces = "application/json", consumes = "application/json")
    public LigerRuleAnnotation renderGraph(@RequestBody LigerStructureUploadRequest request) {
        try {
            return renderUploadedStructure(request);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @CrossOrigin
    @PostMapping(value = "/apply_rules_uploaded_structure", produces = "application/json", consumes = "application/json")
    public LigerRuleAnnotationResponse applyRulesUploadedStructure(@RequestBody LigerStructureRuleRequest request) {
        try {
            return applyRulesToUploadedStructure(request);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @CrossOrigin
    @PostMapping(value = "/query_uploaded_structure", produces = "application/json", consumes = "application/json")
    public LigerStructureQueryResponse queryUploadedStructure(@RequestBody LigerStructureQueryRequest request) {
        LinguisticStructure fs;
        try {
            fs = parseUploadedLinguisticStructure(new LigerStructureUploadRequest(request.content, request.format, request.id));
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }

        QueryRequestBundle queryBundle = stripEmbeddedQueryDefinitions(request.query);
        LOGGER.fine("Graph inspector query request: templateCount="
                + queryBundle.templateRegistry().getTemplates().size()
                + ", hierarchyCount=" + queryBundle.hierarchyRegistry().getHierarchies().size()
                + ", sanitizedQuery='" + queryBundle.query() + "'");
        QueryParser qp = new QueryParser(
                queryBundle.query(),
                fs,
                queryBundle.templateRegistry(),
                queryBundle.hierarchyRegistry());

        List<QueryParserResult> results = qp.parseQueryWithTemplates(queryBundle.query());
        LOGGER.fine("Graph inspector query parse completed: resultCount=" + results.size());

        QueryMatchSummary matchSummary = summarizeQueryMatches(results);
        LOGGER.info("Query on " + quoted(fs.text) + ": " + matchSummary.matchCount() + " solution(s)");
        LigerWebGraph graph = new LigerWebGraph(fs.constraints, fs.annotation);
        highlightQueryMatches(graph, matchSummary.nodeIds());

        return new LigerStructureQueryResponse(Boolean.toString(matchSummary.matchCount() > 0), matchSummary.matchCount(), graph, matchSummary.solutions());
    }

    @CrossOrigin
    @PostMapping(value = "/merge_uploaded_structures", produces = "application/json", consumes = "application/json")
    public LigerMergeResponse mergeUploadedStructures(@RequestBody LigerStructureMergeRequest request) {
        LinguisticStructure syntax = parseStructureMap(request.syntax);
        LinguisticStructure drs = parseStructureMap(request.drs);
        LinguisticStructure merged = LinguisticStructureMerger.merge(syntax, drs);
        LOGGER.info("Merging syntax " + quoted(syntax == null ? null : syntax.text) + " with its DRS: "
                + factCount(syntax) + " + " + factCount(drs) + " -> " + factCount(merged) + " fact(s)");
        LigerWebGraph graph = wantsGraph(request.includeGraph)
                ? new LigerWebGraph(merged.constraints, merged.annotation)
                : null;
        return new LigerMergeResponse(graph, merged.toJson());
    }

    /** One INFO line per rule application -- what ran on what, and what came of it. The same
     *  shape for the semantic rules after parsing and for post-processing, so a run can be
     *  followed through both. */
    private static void logRuleSummary(String stage, String subject, int applied, int total,
                                       int branches, int factsAdded) {
        LOGGER.info(stage + " on " + subject + ": " + applied + " of " + total + " rule(s) applied, "
                + branches + " branch(es), " + factsAdded + " fact(s) added");
    }

    /** A sentence for a log line: quoted, and shortened if it is a whole discourse. */
    private static String quoted(String text) {
        if (text == null || text.isBlank()) {
            return "(no text)";
        }
        // A sequence's text is its sentences, each in single quotes: 'A.' 'B.' -> A. | B.
        String oneLine = text.replaceAll("\\s+", " ").trim()
                .replace("' '", " | ").replaceAll("^'|'$", "");
        return "\"" + (oneLine.length() > 120 ? oneLine.substring(0, 117) + "..." : oneLine) + "\"";
    }

    /** Graph rendering is opt-OUT: an absent flag means render, so callers that predate
     *  the flag keep the response they always got. Only a caller that says so explicitly
     *  gets the cheaper response. */
    private static boolean wantsGraph(Boolean includeGraph) {
        return !Boolean.FALSE.equals(includeGraph);
    }

    private static int factCount(LinguisticStructure structure) {
        if (structure == null) {
            return 0;
        }
        return (structure.constraints == null ? 0 : structure.constraints.size())
                + (structure.annotation == null ? 0 : structure.annotation.size());
    }

    private QueryMatchSummary summarizeQueryMatches(List<QueryParserResult> results) {
        LinkedHashMap<String, LigerQuerySolution> uniqueSolutions = new LinkedHashMap<>();
        Set<String> nodeIds = new LinkedHashSet<>();

        for (QueryParserResult result : results) {
            if (!Boolean.TRUE.equals(result.isSuccess)) {
                continue;
            }

            for (Map.Entry<Solution, HashMap<String, HashMap<String, HashMap<Integer, GraphConstraint>>>> entry : result.result.entrySet()) {
                String signature = solutionSignature(entry.getKey());
                if (uniqueSolutions.containsKey(signature)) {
                    continue;
                }

                uniqueSolutions.put(signature, buildSolutionView(signature, entry.getValue()));
                collectHighlightIds(entry.getKey(), nodeIds);
            }
        }

        return new QueryMatchSummary(uniqueSolutions.size(), nodeIds, new ArrayList<>(uniqueSolutions.values()));
    }

    private LigerQuerySolution buildSolutionView(String signature,
                                                 HashMap<String, HashMap<String, HashMap<Integer, GraphConstraint>>> binding) {
        LinkedHashMap<String, LinkedHashMap<String, List<String>>> variableMap = new LinkedHashMap<>();

        for (Map.Entry<String, HashMap<String, HashMap<Integer, GraphConstraint>>> variableEntry : binding.entrySet()) {
            LinkedHashMap<String, List<String>> nodeMap = new LinkedHashMap<>();

            for (Map.Entry<String, HashMap<Integer, GraphConstraint>> referenceEntry : variableEntry.getValue().entrySet()) {
                List<String> constraints = referenceEntry.getValue().values().stream()
                        .map(this::constraintSummary)
                        .sorted()
                        .collect(Collectors.toList());
                nodeMap.put(referenceEntry.getKey(), constraints);
            }

            variableMap.put(variableEntry.getKey(), nodeMap);
        }

        return new LigerQuerySolution(signature, variableMap);
    }

    private String constraintSummary(GraphConstraint constraint) {
        return constraint.getRelationLabel() + "=" + constraint.getFsValue();
    }

    private void collectHighlightIds(Set<SolutionKey> solutionKeys,
                                     Set<String> nodeIds) {
        for (SolutionKey solutionKey : solutionKeys) {
            nodeIds.add(solutionKey.reference);
        }
    }

    private void highlightQueryMatches(LigerWebGraph graph, Set<String> nodeIds) {
        for (LigerGraphComponent component : graph.graphElements) {
            if (component.data == null) {
                continue;
            }

            Object id = component.data.get("id");
            if (id != null && nodeIds.contains(String.valueOf(id))) {
                component.data.put("query_selector", "query-match");
            }
        }
    }

    private String solutionSignature(Set<SolutionKey> solutionKeys) {
        return solutionKeys.stream()
                .map(key -> key.variable + "=" + key.reference)
                .sorted()
                .collect(Collectors.joining("|"));
    }

    private record QueryMatchSummary(int matchCount, Set<String> nodeIds, List<LigerQuerySolution> solutions) {}

    private QueryRequestBundle stripEmbeddedQueryDefinitions(String query) {
        EmbeddedDefinitionExtractor.Result result = EmbeddedDefinitionExtractor.extract(query);
        // The caller logs the sanitized query with its request line; this would
        // repeat it.
        LOGGER.fine("Stripped embedded query definitions: sanitized='" + result.query() + "'");
        return new QueryRequestBundle(result.query(), result.templateRegistry(), result.hierarchyRegistry());
    }

    private record QueryRequestBundle(String query, TemplateRegistry templateRegistry, HierarchyRegistry hierarchyRegistry) {}

    private LinguisticStructure parseUploadedLinguisticStructure(LigerStructureUploadRequest request) throws IOException {
        String format = request.format == null ? "json" : request.format.trim().toLowerCase(Locale.ROOT);
        String id = (request.id == null || request.id.isBlank()) ? "uploaded" : request.id;

        if ("prolog".equals(format) || "pl".equals(format)) {
            XLEoperator parser = new XLEoperator(new VariableHandler());
            return parser.fsString2Java(request.content, id).values().stream().findFirst()
                    .orElseThrow(() -> new IOException("Could not parse uploaded prolog structure."));
        }

        ObjectMapper mapper = new ObjectMapper();
        try {
            LinkedHashMap lsmap = mapper.readValue(request.content, LinkedHashMap.class);
            if (lsmap.containsKey("graphElements")) {
                throw new IOException("Graph-only JSON is not supported. Upload a LinguisticStructure JSON instead.");
            }

            LinguisticStructure ls = LinguisticStructure.parseFromJson(lsmap);

            if (ls.local_id == null || ls.local_id.isBlank()) {
                ls.local_id = id;
            }

            if (ls.cp == null) {
                ls.cp = new de.ukon.liger.packing.ChoiceSpace();
            }

            return ls;
        } catch (Exception e) {
            if (e instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("Invalid LinguisticStructure JSON. Expected id, text, constraints, annotations, and choiceSpace.", e);
        }
    }

    private LigerRuleAnnotation renderUploadedStructure(LigerStructureUploadRequest request) throws IOException {
        LinguisticStructure fs = parseUploadedLinguisticStructure(request);
        LigerRuleAnnotation response = new LigerRuleAnnotation(
                fs.text,
                new LigerWebGraph(fs.constraints, fs.annotation),
                new LinkedHashSet<>(),
                "",
                fs.annotation.size(),
                new GrammarAxioms(),
                fs.toJson()
        );
        response.highlightedNodeIds = collectHighlightedNodeIds(fs.annotation);
        return response;
    }

    private LigerRuleAnnotationResponse applyRulesToUploadedStructure(LigerStructureRuleRequest request) throws IOException {
        List<LinguisticStructure> structures = parseUploadedLinguisticStructures(
                new LigerStructureUploadRequest(request.content, request.format, request.id)
        );

        List<LigerRuleAnnotation> annotations = new ArrayList<>();
        List<String> deletions = new ArrayList<>();
        StringBuilder sentenceBuilder = new StringBuilder();

        for (LinguisticStructure fs : structures) {
            if (fs == null) {
                continue;
            }

            if (fs.text != null && !fs.text.isBlank()) {
                if (sentenceBuilder.length() > 0) {
                    sentenceBuilder.append("\n");
                }
                sentenceBuilder.append(fs.text);
            }

            RuleParser rp = new RuleParser(new ArrayList<>(Collections.singletonList(fs)), request.ruleString == null ? "" : request.ruleString);
            Set<LinguisticStructure> branches = rp.addAnnotation2(new LinkedHashSet<>(Collections.singleton(fs)));
            // Each branch's added facts, worked out once for the summary and the branch's result.
            Map<LinguisticStructure, LinkedHashMap<Integer, LinkedHashSet<GraphConstraint>>> addedByBranch = new IdentityHashMap<>();
            for (LinguisticStructure branch : branches) {
                if (branch != null) {
                    addedByBranch.put(branch, addedAnnotationsForBranch(rp, branch));
                }
            }
            int factsAdded = addedByBranch.values().stream()
                    .mapToInt(added -> added.values().stream().mapToInt(Set::size).sum())
                    .sum();
            logRuleSummary("Post-processing", (fs.local_id == null ? "" : fs.local_id + " ") + quoted(fs.text),
                    rp.getAppliedRules().size(), rp.getRules().size(), branches.size(), factsAdded);
            if (branches.isEmpty()) {
                deletions.add(rp.deletionReason());
            }

            LinkedHashSet<LigerRule> appliedRules = new LinkedHashSet<>();
            for (Rule r : rp.getAppliedRules()) {
                appliedRules.add(new LigerRule(r.toString(), r.getRuleIndex(), r.getLineNumber()));
            }

            for (LinguisticStructure branch : branches) {
                if (branch == null) {
                    continue;
                }

                LigerRuleAnnotation annotation = new LigerRuleAnnotation(
                        wantsGraph(request.includeGraph)
                                ? new LigerWebGraph(branch.constraints, branch.annotation)
                                : null,
                        new LinkedHashSet<>(appliedRules),
                        branch.toJson()
                );
                annotation.sentence = branch.text;
                LinkedHashMap<Integer, LinkedHashSet<GraphConstraint>> branchAddedAnnotations = addedByBranch.get(branch);
                // Per branch, not per request: a three-turn discourse fans out to
                // ~72 of these, so they belong at DEBUG (JUL FINE) behind
                // LIGER_LOG_LEVEL, with the endpoint's own INFO line as the summary.
                LOGGER.fine("Rule branch " + branch.local_id + " added facts by rule: "
                        + branchAddedAnnotations.entrySet().stream()
                                .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().size(),
                                (left, right) -> left, LinkedHashMap::new)));
                LOGGER.fine("Rule branch " + branch.local_id + " added fact labels: "
                        + branchAddedAnnotations.values().stream()
                        .flatMap(Collection::stream)
                        .map(fact -> fact.getRelationLabel() + "(" + fact.getFsNode()
                                + "," + fact.getFsValue() + ")")
                        .toList());
                annotation.highlightedNodeIds = collectHighlightedNodeIdsFromGroups(branchAddedAnnotations.values());
                annotation.highlightedNodeIdsByRule = collectHighlightedNodeIdsByRule(branchAddedAnnotations);
                annotation.addedAnnotationsByRule = branchAddedAnnotations;
                annotations.add(annotation);
            }
        }

        LigerRuleAnnotationResponse response = new LigerRuleAnnotationResponse(sentenceBuilder.toString(), annotations);
        if (annotations.isEmpty() && !deletions.isEmpty()) {
            response.failureMessage = String.join("; ", deletions);
        }
        return response;
    }

    private LinkedHashMap<Integer, LinkedHashSet<GraphConstraint>> addedAnnotationsForBranch(
            RuleParser ruleParser, LinguisticStructure branch) {
        LinkedHashMap<Integer, LinkedHashSet<GraphConstraint>> branchFacts =
                ruleParser.getAddedAnnotationsByRule(branch);
        LinkedHashMap<Integer, LinkedHashSet<GraphConstraint>> result = new LinkedHashMap<>();
        branchFacts.forEach((ruleIndex, facts) ->
                result.put(ruleIndex, new LinkedHashSet<>(facts)));

        if (branch == null || branch.annotation == null) {
            return result;
        }

        // RuleParser normally keys this map by object identity. Uploaded and
        // assembled structures can lose that identity, especially when rule
        // application produced multiple branches. Recover only facts that are
        // actually present in the selected branch, so another branch's facts
        // are not shown in this result.
        Set<List<Object>> presentKeys = branch.annotation.stream()
                .map(this::factKey)
                .collect(Collectors.toCollection(HashSet::new));
        ruleParser.getAddedAnnotationsByRule().forEach((ruleIndex, facts) -> {
            LinkedHashSet<GraphConstraint> presentFacts = facts.stream()
                    .filter(fact -> presentKeys.contains(factKey(fact)))
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            if (!presentFacts.isEmpty()) {
                result.merge(ruleIndex, presentFacts, (existing, recovered) -> {
                    existing.addAll(recovered);
                    return existing;
                });
            }
        });

        return result;
    }

    /** What makes two facts the same fact here: node, label, value, projection and reading. */
    private List<Object> factKey(GraphConstraint fact) {
        if (fact == null) {
            return Collections.singletonList(null);
        }
        return Arrays.asList(fact.getFsNode(), fact.getRelationLabel(), fact.getFsValue(), fact.getProj(), fact.getReading());
    }

    private List<LinguisticStructure> parseUploadedLinguisticStructures(LigerStructureUploadRequest request) throws IOException {
        String format = request.format == null ? "json" : request.format.trim().toLowerCase(Locale.ROOT);

        if ("prolog".equals(format) || "pl".equals(format)) {
            LinguisticStructure fs = parseUploadedLinguisticStructure(request);
            return fs == null ? new ArrayList<>() : new ArrayList<>(Collections.singletonList(fs));
        }

        ObjectMapper mapper = new ObjectMapper();
        try {
            Object parsed = mapper.readValue(request.content, Object.class);
            if (parsed instanceof List<?> list) {
                List<LinguisticStructure> structures = new ArrayList<>();
                for (Object entry : list) {
                    if (entry instanceof LinkedHashMap<?, ?> map) {
                        structures.add(parseStructureMap((LinkedHashMap<String, Object>) map));
                    }
                }
                return structures;
            }

            if (parsed instanceof LinkedHashMap<?, ?> map) {
                LinkedHashMap<String, Object> json = (LinkedHashMap<String, Object>) map;
                if (json.containsKey("structures") && json.get("structures") instanceof List<?> structuresList) {
                    List<LinguisticStructure> structures = new ArrayList<>();
                    for (Object entry : structuresList) {
                        if (entry instanceof LinkedHashMap<?, ?> structureMap) {
                            structures.add(parseStructureMap((LinkedHashMap<String, Object>) structureMap));
                        }
                    }
                    return structures;
                }

                return new ArrayList<>(Collections.singletonList(parseStructureMap(json)));
            }

            throw new IOException("Invalid LinguisticStructure JSON. Expected object, array, or wrapper with structures.");
        } catch (Exception e) {
            if (e instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("Invalid LinguisticStructure JSON. Expected object, array, or wrapper with structures.", e);
        }
    }

    private LinkedHashSet<String> collectHighlightedNodeIds(LinguisticStructure fs) {
        return collectHighlightedNodeIds(fs == null ? null : fs.annotation);
    }

    private LinkedHashSet<String> collectHighlightedNodeIds(Collection<GraphConstraint> constraints) {
        LinkedHashSet<String> highlightedNodeIds = new LinkedHashSet<>();

        if (constraints == null) {
            return highlightedNodeIds;
        }

        for (GraphConstraint constraint : constraints) {
            if (constraint == null) {
                continue;
            }

            String sourceNode = constraint.getFsNode();
            if (sourceNode != null && !sourceNode.isBlank()) {
                highlightedNodeIds.add(sourceNode);
            }

            Object value = constraint.getFsValue();
            if (value != null) {
                String targetNode = String.valueOf(value);
                if (de.ukon.liger.utilities.HelperMethods.isNodeReference(targetNode)) {
                    highlightedNodeIds.add(targetNode);
                }
            }
        }

        return highlightedNodeIds;
    }

    private LinkedHashMap<Integer, LinkedHashSet<String>> collectHighlightedNodeIdsByRule(
            LinkedHashMap<Integer, LinkedHashSet<GraphConstraint>> annotationsByRule) {
        LinkedHashMap<Integer, LinkedHashSet<String>> highlightedByRule = new LinkedHashMap<>();

        if (annotationsByRule == null) {
            return highlightedByRule;
        }

        for (Map.Entry<Integer, LinkedHashSet<GraphConstraint>> entry : annotationsByRule.entrySet()) {
            highlightedByRule.put(entry.getKey(), collectHighlightedNodeIds(entry.getValue()));
        }

        return highlightedByRule;
    }

    @SafeVarargs
    private final LinkedHashSet<String> collectHighlightedNodeIdsFromGroups(Collection<? extends Collection<GraphConstraint>>... constraintGroups) {
        LinkedHashSet<String> highlightedNodeIds = new LinkedHashSet<>();

        if (constraintGroups == null) {
            return highlightedNodeIds;
        }

        for (Collection<? extends Collection<GraphConstraint>> group : constraintGroups) {
            if (group == null) {
                continue;
            }
            for (Collection<GraphConstraint> constraints : group) {
                highlightedNodeIds.addAll(collectHighlightedNodeIds(constraints));
            }
        }

        return highlightedNodeIds;
    }

    private LinguisticStructure parseStructureMap(LinkedHashMap<String, Object> json) {
        if (json == null) {
            return null;
        }

        LinguisticStructure structure = LinguisticStructure.parseFromJson(json);
        if (structure.local_id == null || structure.local_id.isBlank()) {
            structure.local_id = "uploaded";
        }
        if (structure.cp == null) {
            structure.cp = new de.ukon.liger.packing.ChoiceSpace();
        }
        return structure;
    }

    private List<LigerGraphComponent> buildUploadedGraphElements(LinguisticStructure fs) {
        LinkedHashMap<String, LigerGraphComponent> nodes = new LinkedHashMap<>();
        List<LigerGraphComponent> edges = new ArrayList<>();
        Map<String, String> projectionByNode = new LinkedHashMap<>();
        Map<String, String> nodeTypeByNode = new LinkedHashMap<>();
        Map<String, LinkedHashMap<String, String>> avpByNode = new LinkedHashMap<>();
        Set<String> allNodeIds = new LinkedHashSet<>();

        List<GraphConstraint> allConstraints = new ArrayList<>();
        allConstraints.addAll(fs.constraints);
        allConstraints.addAll(fs.annotation);

        for (GraphConstraint constraint : allConstraints) {
            String sourceNode = constraint.getFsNode();
            String sourceProjection = constraint.getProj();
            if (sourceNode != null && !sourceNode.isBlank()) {
                projectionByNode.putIfAbsent(sourceNode, sourceProjection);
                allNodeIds.add(sourceNode);
            }

            if ("NODE_TYPE".equals(constraint.getRelationLabel())) {
                nodeTypeByNode.put(sourceNode, String.valueOf(constraint.getFsValue()));
                continue;
            }

            String relationLabel = constraint.getRelationLabel();
            String relationValue = String.valueOf(constraint.getFsValue());

            if (NODE_ID_POLICY.isNodeReference(String.valueOf(constraint.getFsValue()))) {
                String targetRaw = relationValue;
                String targetProjection = projectionByNode.get(targetRaw);

                allNodeIds.add(targetRaw);
                nodes.putIfAbsent(sourceNode, createNode(sourceNode, sourceProjection, nodeTypeByNode.get(sourceNode), avpByNode.get(sourceNode)));
                nodes.putIfAbsent(targetRaw, createNode(targetRaw, targetProjection, nodeTypeByNode.get(targetRaw), avpByNode.get(targetRaw)));

                edges.add(new LigerWebEdge(
                        "edge-" + edges.size(),
                        sourceNode,
                        targetRaw,
                        relationLabel,
                        "edge"
                ));
            } else {
                avpByNode.computeIfAbsent(sourceNode, k -> new LinkedHashMap<>())
                        .put(relationLabel, relationValue);
                nodes.putIfAbsent(sourceNode, createNode(sourceNode, sourceProjection, nodeTypeByNode.get(sourceNode), avpByNode.get(sourceNode)));
            }
        }

        for (String nodeId : allNodeIds) {
            String projection = projectionByNode.get(nodeId);
            nodes.put(nodeId, createNode(nodeId, projection, nodeTypeByNode.get(nodeId), avpByNode.get(nodeId)));
        }

        List<LigerGraphComponent> graphElements = new ArrayList<>();
        graphElements.addAll(nodes.values());
        graphElements.addAll(edges);
        return graphElements;
    }

    private LigerWebNode createNode(String nodeId, String projection, String nodeType, Map<String, String> avp) {
        String resolvedNodeType = nodeType;
        String label = resolveNodeLabel(nodeId, nodeType, avp);
        if (avp != null && !avp.isEmpty()) {
            return new LigerWebNode(nodeId, resolvedNodeType, label, new HashMap<>(avp));
        }
        return new LigerWebNode(nodeId, resolvedNodeType, label);
    }

    private String resolveNodeLabel(String nodeId, String nodeType, Map<String, String> avp) {
        if (nodeType != null) {
            if (nodeType.equals("input") || nodeType.equals("cnode") || nodeType.equals("gnode") || nodeType.equals("annotation") || nodeType.equals("rule")) {
                if (avp != null) {
                    String name = avp.get("NAME");
                    if (name != null && !name.isBlank()) {
                        return name;
                    }
                }
            }
        }
        return nodeId;
    }


    /************************************************************************
     Methods for batch processing
     ************************************************************************/

//    //Method for applying hybrid semantic analysis to a testsuite
//    @CrossOrigin
//    //(origins = "http://localhost:63342")
//    @PostMapping(value = "/apply_rules_to_batch-deprecated", produces = "application/json", consumes = "application/json")
//    public LigerBatchParsingAnalysis applyRulesToTestsuite(@RequestBody LigerMultipleRequest request) throws IOException {
//
//        //    System.out.println(request.sentence);
//        //   System.out.println(request.ruleString);
//        XLEStarter starter = new XLEStarter();
//        starter.generateXLEStarterFile();
//        XLEoperator parser = new XLEoperator(new VariableHandler(), starter.operatingSystem);
//
//        List<LigerGraphComponent> appliedRulesGraph = new ArrayList<>();
//
//        boolean rules = false;
//
//        RuleParser rp = null;
//
//
//        rp = new RuleParser(request.ruleString);
//
//
//        HashMap<String,LigerRuleAnnotation> output = new HashMap<>();
//        List<List<LigerRule>> allAppliedRules = new ArrayList<>();
//
//        StringBuilder reportBuilder = new StringBuilder();
//
//        if (!appliedRulesGraph.isEmpty()){
//            rules = true;
//        }
//
//        if (!rules){
//            reportBuilder.append("No rewrite rules applied to testsuite!");
//        }
//
//        reportBuilder.append(System.lineSeparator());
//        reportBuilder.append("ID:     Applied rules:     Added facts:     No of meaning constructors:\n");
//
//        List<String> keys = new ArrayList<>(request.sentences.keySet());
//
//        //sort keys by string final number
//
//        keys.sort(new Comparator<String>() {
//            @Override
//            public int compare(String s1, String s2) {
//                // Extract the numbers from the end of the strings
//                int num1 = Integer.parseInt(s1.replaceAll("\\D", ""));
//                int num2 = Integer.parseInt(s2.replaceAll("\\D", ""));
//
//                // Compare the numbers
//                return Integer.compare(num1, num2);
//            }
//        });
//
//        GlueSemantics sem = new GlueSemantics();
//
//        //Parsing routine
//        for (int i = 0; i < keys.size(); i++) {
//
//            String id = keys.get(i);
//            String sentence = request.sentences.get(id);
//
//            LigerWebGraph lg = null;
//            List<String> semString = new ArrayList<>();
//
//            List<LinguisticStructure> fsList = parser.parseSingle(sentence);
//            List<LigerRule> appliedLigerRules = new ArrayList<>();
//
//            int addedAnnotations = 0;
//
//            for (Rule r : rp.getAppliedRules()) {
//                appliedLigerRules.add(new LigerRule(r.toString(), r.getRuleIndex(), r.getLineNumber()));
//            }
//
//            for (LinguisticStructure fs : fsList) {
//
//                if (!request.ruleString.equals("")) {
//                    rp.addAnnotation2(fs);
//                }
//                // rp.addAnnotation2(fs);
//
//                semString.add(sem.returnMeaningConstructors(fs, !starter.isGlue, false));
//                addedAnnotations = addedAnnotations + fs.annotation.size();
//            }
//                String currentSemString = String.join("\n", semString);
//
//
//                List<String> meaningConstructors = List.of(currentSemString.split("\n"));
//                //remove lines which equal }\n or {\n
//                meaningConstructors = meaningConstructors.stream().filter(s -> !s.equals("}") && !s.equals("{") && !s.startsWith("//")).collect(Collectors.toList());
//
//                lg = new LigerWebGraph(fsList.get(0).constraints, fsList.get(0).annotation);
//
//                reportBuilder.append(String.format("%s\t\t%s\t\t%s\t\t%s", id, appliedLigerRules.size(), addedAnnotations, meaningConstructors.size()));
//                reportBuilder.append(System.lineSeparator());
//
//                output.put(id, new LigerRuleAnnotation(lg, appliedLigerRules, currentSemString));
//                allAppliedRules.add(appliedLigerRules);
//
//
//
//        }
//
//        appliedRulesGraph = createLigerAnnotationGraph(request.sentences,rp, allAppliedRules);
//
//        return new LigerBatchParsingAnalysis(output,appliedRulesGraph,reportBuilder.toString());
//        }

    //Method for applying hybrid semantic analysis to a testsuite
    @CrossOrigin
    //(origins = "http://localhost:63342")
    @PostMapping(value = "/apply_rules_to_batch", produces = "application/json", consumes = "application/json")
    public LigerBatchParsingAnalysis applyRulesToTestsuiteNew(@RequestBody LigerMultipleRequest request) throws IOException {
        SentenceParser parser = new SentenceParser(request.parser);

        // Parsed once purely for createLigerAnnotationGraph's rule LIST -- it reads
        // getRules(), not any per-sentence application state. The per-sentence parsers
        // live inside annotateSentence().
        RuleParser rulesForGraph = new RuleParser(request.ruleString);

        HashMap<String, LigerSolutionAnnotationResponse> output = new HashMap<>();
        HashMap<String, LinkedHashSet<LigerRule>> allAppliedRules = new HashMap<>();

        StringBuilder reportBuilder = new StringBuilder();
        if (request.ruleString == null || request.ruleString.isEmpty()) {
            reportBuilder.append("No rewrite rules applied to testsuite!");
        }
        reportBuilder.append(System.lineSeparator());
        reportBuilder.append("ID:     Applied rules:     Added facts:     No of solutions:     No of meaning constructor sets:\n");

        List<String> keys = new ArrayList<>(request.sentences.keySet());
        keys.sort(Comparator.comparingInt(key -> Integer.parseInt(key.replaceAll("\\D", ""))));

        LOGGER.info("Batch of " + keys.size() + " sentence(s)");
        LinkedHashMap<String, Long> timingsMs = new LinkedHashMap<>();
        for (String id : keys) {
          try (var item = de.ukon.liger.webservice.RequestIdFilter.item(id)) {
            String sentence = request.sentences.get(id);
            long started = System.currentTimeMillis();

            // Exactly what /apply_rules_xle returns for this sentence -- one annotation
            // per syntactic analysis, each with its own structureJson, structureVariants,
            // sentenceAnalysis, graph and meaning constructors. A batch endpoint is N
            // single calls with shared setup (the XLE parser and the rule list); it may
            // not return less. See SHARED_PIPELINE_PLAN.md invariant I6.
            SentenceAnnotation annotated = annotateSentence(
                    id, sentence, request.ruleString, parser);

            timingsMs.put(id, System.currentTimeMillis() - started);
            LigerSolutionAnnotationResponse sentenceResponse = annotated.failure() != null
                    ? LigerSolutionAnnotationResponse.failure(sentence, 0, annotated.failure())
                    : new LigerSolutionAnnotationResponse(sentence, annotated.solutions());
            addLimit(sentenceResponse, parser.takeLimit(), null);
            output.put(id, sentenceResponse);
            allAppliedRules.put(id, annotated.appliedRules());

            int mcSets = annotated.solutions().stream()
                    .mapToInt(solution -> solution.numberOfMCsets)
                    .sum();
            reportBuilder.append(String.format("%s\t\t%s\t\t%s\t\t%s\t\t%s",
                    id, annotated.appliedRules().size(), annotated.addedAnnotations(),
                    annotated.solutions().size(), mcSets));
            reportBuilder.append(System.lineSeparator());
          }
        }

        List<LigerGraphComponent> appliedRulesGraph =
                createLigerAnnotationGraph(request.sentences, rulesForGraph, allAppliedRules);

        LOGGER.info("Finished LiGER annotation. Returning results...");
        LigerBatchParsingAnalysis analysis =
                new LigerBatchParsingAnalysis(output, appliedRulesGraph, reportBuilder.toString());
        analysis.timingsMs = timingsMs;
        return analysis;
    }

        //Method for applying a multistage grammar to a testsuite
    @CrossOrigin
    //(origins = "http://localhost:63342")
    @PostMapping(value = "/multistage_to_batch", produces = "application/json", consumes = "application/json")
    public LigerRuleAnnotationBatchAnalysis applyMultiStageToTestsuite(@RequestBody LigerMultipleRequest request) throws IOException {

        //    System.out.println(request.sentence);
        //   System.out.println(request.ruleString);
        XLEStarter starter = new XLEStarter();
        starter.generateXLEStarterFile();
        XLEoperator parser = new XLEoperator(new VariableHandler(), starter.operatingSystem);





        StringBuilder reportBuilder = new StringBuilder();

        HashMap<String,LigerRuleAnnotation> output = new HashMap<>();

        reportBuilder.append(System.lineSeparator());
        reportBuilder.append("ID:     No of meaning constructors:\n");

        List<String> keys = new ArrayList<>(request.sentences.keySet());

        //sort keys by string final number
        keys.sort(new Comparator<String>() {
            @Override
            public int compare(String s1, String s2) {
                // Extract the numbers from the end of the strings
                int num1 = Integer.parseInt(s1.replaceAll("\\D", ""));
                int num2 = Integer.parseInt(s2.replaceAll("\\D", ""));

                // Compare the numbers
                return Integer.compare(num1, num2);
            }
        });

        GlueSemantics sem = new GlueSemantics();

        for (int i = 0; i < keys.size(); i++) {

            String id = keys.get(i);
            String sentence = request.sentences.get(id);
            Integer numberOfMcs = 0;

            List<LinguisticStructure> fslist = parser.parseSingle(sentence);

            LigerWebGraph lg = null;
            List<String> semString = new ArrayList<>();

            for (LinguisticStructure fs : fslist) {

                lg = new LigerWebGraph(fs.constraints, fs.annotation);

               semString.add(sem.returnMultiStageMeaningConstructors(fs));
            }

            String mcs = String.join("\n", semString);

            if (mcs != null) {
                List<String> meaningConstructors = List.of(mcs.split("\n"));
                //remove lines which equal }\n or {\n
                numberOfMcs = meaningConstructors.stream().filter(s -> !s.equals("}") && !s.equals("{") && !s.startsWith("//")).collect(Collectors.toList()).size();
            } else {
                mcs = "";
            }
            reportBuilder.append(String.format("%s\t\t%s", id, numberOfMcs));
            reportBuilder.append(System.lineSeparator());

            //TODO fix treatment of axioms
            output.put(id,new LigerRuleAnnotation(null, null, mcs, new GrammarAxioms()));

        }
        LOGGER.info("Finished LiGER annotation. Returning results...");
        return new LigerRuleAnnotationBatchAnalysis(output,null,reportBuilder.toString());
    }

    @CrossOrigin
    //(origins = "http://localhost:63342")
    @PostMapping(value = "/apply_rules_to_dependency_batch", produces = "application/json", consumes = "application/json")
    public LigerRuleAnnotationBatchAnalysis applyRulesToStanzaTestsuite(@RequestBody LigerMultipleRequest request) throws IOException {

        //    System.out.println(request.sentence);
        //   System.out.println(request.ruleString);

        List<LigerGraphComponent> appliedRulesGraph = new ArrayList<>();

        boolean rules = false;

        RuleParser rp = null;

        rp = new RuleParser(request.ruleString);

        HashMap<String,LigerRuleAnnotation> output = new HashMap<>();
        HashMap<String,LinkedHashSet<LigerRule>> allAppliedRules = new HashMap();

        StringBuilder reportBuilder = new StringBuilder();

        if (!appliedRulesGraph.isEmpty()){
            rules = true;
        }

        if (!rules){
            reportBuilder.append("No rewrite rules applied to testsuite!");
        }

        reportBuilder.append(System.lineSeparator());
        reportBuilder.append("ID:     Applied rules:     Added facts:     No of meaning constructors:\n");

        List<String> keys = new ArrayList<>(request.sentences.keySet());

        //sort keys by string final number

        keys.sort(new Comparator<String>() {
            @Override
            public int compare(String s1, String s2) {
                // Extract the numbers from the end of the strings
                int num1 = Integer.parseInt(s1.replaceAll("\\D", ""));
                int num2 = Integer.parseInt(s2.replaceAll("\\D", ""));

                // Compare the numbers
                return Integer.compare(num1, num2);
            }
        });

        GlueSemantics sem = new GlueSemantics();

        ObjectMapper mapper = new ObjectMapper();

        //Parsing routine
        for (int i = 0; i < keys.size(); i++) {

            String id = keys.get(i);
            String sentence = request.sentences.get(id);

            LigerWebGraph lg = null;
            List<String> semString = new ArrayList<>();

            LinkedHashMap lsmap = mapper.readValue(sentence, LinkedHashMap.class);

            List<LinguisticStructure> fsList = new ArrayList<>();
            LinguisticStructure ls = LinguisticStructure.parseFromJson(lsmap);

            ls.cp.choiceNodes = new ArrayList<>();
            ls.cp.choices.add(ls.cp.rootChoice);

            fsList.add(ls);

            int addedAnnotations = 0;

            LinkedHashSet<LigerRule> appliedLigerRules = new LinkedHashSet<>();

            for (LinguisticStructure fs : fsList) {

                if (!request.ruleString.equals("")) {
                    rp.addAnnotation2(fs);
                }

                // rp.addAnnotation2(fs);

                for (Rule r : rp.getAppliedRules()) {
                    appliedLigerRules.add(new LigerRule(r.toString(), r.getRuleIndex(), r.getLineNumber()));
                }

                semString.add(sem.returnMeaningConstructors(fs, false, false, true));
                addedAnnotations = addedAnnotations + fs.annotation.size();
            }
            String currentSemString = String.join("\n", semString);


            List<String> meaningConstructors = List.of(currentSemString.split("\n"));
            //remove lines which equal }\n or {\n
            meaningConstructors = meaningConstructors.stream().filter(s -> !s.equals("}") && !s.equals("{") && !s.startsWith("//")).collect(Collectors.toList());

            lg = new LigerWebGraph(fsList.get(0).constraints, fsList.get(0).annotation);

            reportBuilder.append(String.format("%s\t\t%s\t\t%s\t\t%s", id, appliedLigerRules.size(), addedAnnotations, meaningConstructors.size()));
            reportBuilder.append(System.lineSeparator());

            //TODO Make Stanza inference compatible
            output.put(id, new LigerRuleAnnotation(sentence, lg, appliedLigerRules, currentSemString, fsList.size(), new GrammarAxioms()));
            allAppliedRules.put(id, appliedLigerRules);
        }

        appliedRulesGraph = createLigerAnnotationGraph(request.sentences,rp, allAppliedRules);

        LOGGER.info("Finished LiGER annotation. Returning results...");
        return new LigerRuleAnnotationBatchAnalysis(output,appliedRulesGraph,reportBuilder.toString());
    }

    /************************************************************************
    Methods for file handling
     ************************************************************************/

    @CrossOrigin
    //(origins = "http://localhost:63342")
    @PostMapping(value = "/list_grammars1", produces = "application/json", consumes = "application/json")
    public FileTree listGrammar1(@RequestBody GrammarString gs) throws Exception {

        String grammarPaths = Paths.get(gs.grammar).toString();
        FileTree ft = FileTree.buildFileTree(new File(grammarPaths));

        LOGGER.info("Listing files in " + gs.grammar + ".");

        return ft;
    }



    @CrossOrigin
    //(origins = "http://localhost:63342")
    @PostMapping(value = "/change_grammar", produces = "application/json", consumes = "application/json")
    public GrammarString changeGrammars(@RequestBody GrammarString gs) throws IOException {

        LOGGER.info("Changing grammar to " + gs.grammar + ".");

        XLEStarter starter = new XLEStarter();
        starter.updateGrammarPath(gs.grammar);
        starter.generateXLEStarterFile();

        LOGGER.info("Changed grammar to " + gs.grammar + ".");

        return new GrammarString("success");

    }


    @CrossOrigin
    //(origins = "http://localhost:63342")
    @PostMapping(value = "/load_rules", produces = "application/json", consumes = "application/json")
    public LigerRuleSet loadRules(@RequestBody GrammarString gs) {

        LOGGER.info("Loading rules from " + gs.grammar + ".");

        if (gs.grammar == null || gs.grammar.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No rule or config file given");
        }

        // A config (*.liger.yaml) or a single rule file. Either way its lexica become the
        // globally active ones (none, for a single rule file): one config is active per
        // parsing session.
        ResolvedRuleSet ruleSet = LigerConfigLoader.resolve(Paths.get(gs.grammar));
        LexiconRegistry.setActive(ruleSet.lexica());

        List<String> lexica = new ArrayList<>();
        for (Path lexicon : ruleSet.lexica()) {
            try {
                lexica.add(lexicon.toRealPath().toString());
            } catch (IOException e) {
                lexica.add(lexicon.toString());
            }
        }
        return new LigerRuleSet(ruleSet.kind(), gs.grammar, ruleSet.semantics(), ruleSet.pragmatics(), lexica,
                ruleSet.axioms());
    }

    /**
     * Returns a file's text and nothing else. For files that are not rules (testsuites,
     * axioms): /load_rules would treat them as a rule set and reset the active lexica.
     */
    @CrossOrigin
    @PostMapping(value = "/load_file", produces = "application/json", consumes = "application/json")
    public GrammarString loadFile(@RequestBody GrammarString gs) {
        if (gs.grammar == null || gs.grammar.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No file given");
        }
        try {
            return new GrammarString(java.nio.file.Files.readString(Paths.get(gs.grammar)));
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Failed to read " + gs.grammar + ": " + e, e);
        }
    }

    /**
     * The files of a config or single rule file, per field, without reading them and without
     * touching the active lexica (unlike /load_rules).
     */
    @CrossOrigin
    @PostMapping(value = "/config_tree", produces = "application/json", consumes = "application/json")
    public LigerConfigTree configTree(@RequestBody GrammarString gs) {
        if (gs.grammar == null || gs.grammar.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No rule or config file given");
        }
        ConfigTree tree = LigerConfigLoader.tree(Paths.get(gs.grammar));

        LigerConfigTree dto = new LigerConfigTree();
        dto.kind = tree.kind();
        dto.source = gs.grammar;
        // "scope: ." would otherwise come back as ".../liger/."; the folder exists (the loader
        // checks), so its real path is the one to show and browse.
        dto.scope = realPath(tree.scope()).toString();
        Path grammarsRoot = PathVariables.grammarsRoot();
        dto.projectRoot = grammarsRoot == null ? null : grammarsRoot.toString();
        for (ConfigTree.Section section : tree.sections()) {
            LigerConfigTree.Section s = new LigerConfigTree.Section();
            s.field = section.field();
            s.present = section.present();
            if (section.present()) {
                List<Integer> counts = counts(tree, section);
                for (int i = 0; i < section.files().size(); i++) {
                    Path file = section.files().get(i);
                    LigerConfigTree.File f = new LigerConfigTree.File(file.toString(),
                            file.getFileName().toString(), tree.inScope(file));
                    f.count = counts.get(i);
                    s.files.add(f);
                }
            }
            dto.sections.add(s);
        }
        return dto;
    }

    /** Per file: rules for a rule stage, labels for lexica, formulas for axioms. */
    private static List<Integer> counts(ConfigTree tree, ConfigTree.Section section) {
        List<Path> files = section.files();
        return switch (section.field()) {
            case LigerConfigLoader.SEMANTICS, LigerConfigLoader.PRAGMATICS ->
                    ResolvedRuleSet.RULES.equals(tree.kind())
                            ? Collections.singletonList(LigerConfigLoader.ruleCount(files.get(0)))
                            : LigerConfigLoader.ruleCounts(files);
            case LigerConfigLoader.LEXICA -> files.stream().map(LigerConfigLoader::lexiconLabelCount).toList();
            default -> files.stream().map(LigerConfigLoader::axiomCount).toList();
        };
    }

    private static Path realPath(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }

    /** A grammar's LiGER configs (*.liger.yaml, in its folder or its liger/ folder), given its main file or folder. */
    @CrossOrigin
    @PostMapping(value = "/list_configs", produces = "application/json", consumes = "application/json")
    public List<String> listConfigs(@RequestBody GrammarString gs) {
        if (gs.grammar == null || gs.grammar.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No grammar given");
        }
        return LigerConfigLoader.findConfigs(Paths.get(gs.grammar)).stream().map(Path::toString).toList();
    }

    @ExceptionHandler(LigerConfigException.class)
    public ResponseEntity<Map<String, String>> handleConfigError(LigerConfigException e) {
        LOGGER.warning(e.getMessage());
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }

    /************************************************************************
     Other stuff
     ************************************************************************/

    public List<LigerGraphComponent> createLigerAnnotationGraph(HashMap<String,String> sentences,  RuleParser rp, HashMap<String,LinkedHashSet<LigerRule>> allAppliedRules) {

        List<LigerGraphComponent> appliedRulesGraph = new ArrayList<>();

        for (int i = 0; i < rp.getRules().size(); i++) {
            Rule r = rp.getRules().get(i);
            HashMap<String, Object> node = new HashMap<>();
            node.put("rule", r.toString());
            node.put("id", i);
            node.put("line", r.getLineNumber());
            node.put("node_type", "rule");

            LigerGraphComponent lgc = new LigerGraphComponent(node);
            appliedRulesGraph.add(lgc);
        }

        HashMap<String, LigerGraphComponent> edges = new HashMap<>();

        for (String key  : allAppliedRules.keySet())
        {
            List<LigerRule> appliedRules =  allAppliedRules.get(key).stream().toList();

            for (int i = 0; i < appliedRules.size()-1; i = i + 1)
            {
                if (!edges.containsKey(appliedRules.get(i).index + "+" +
                        appliedRules.get(i+1).index))
                {

                    HashMap<String,Object> edge = new HashMap<>();
                    edge.put("source",appliedRules.get(i).index);

                    edge.put("target", appliedRules.get(i+1).index);
                    edge.put("timesUsed",1);
                    edge.put("edge_type","edge");


                    edge.put("id",appliedRules.get(i).index + "+" +
                            appliedRules.get(i+1).index);

                    LinkedHashSet<String> sentenceList = new LinkedHashSet<>();
                    sentenceList.add(sentences.get(key));

                    edge.put("sentences",sentenceList);

                    LigerGraphComponent lgc = new LigerGraphComponent(edge);

                    edges.put(appliedRules.get(i).index + "+" +
                            appliedRules.get(i+1).index, lgc);
                } else
                {
                    String edgeID = appliedRules.get(i).index + "+" +
                            appliedRules.get(i+1).index;

                    Object timesUsed = edges.get(edgeID).data.get("timesUsed");

                    edges.get(edgeID).data.put("timesUsed", (Integer) timesUsed + 1);
                    ((LinkedHashSet<String>) edges.get(edgeID).data.get("sentences")).add(sentences.get(key));
                }
            }
            // appliedRulesGraph.addAll(nodes.values());
        }
        appliedRulesGraph.addAll(edges.values());
        return appliedRulesGraph;
    }

}

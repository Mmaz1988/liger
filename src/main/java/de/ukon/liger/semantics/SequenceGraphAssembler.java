package de.ukon.liger.semantics;

import de.ukon.liger.packing.ChoiceSpace;
import de.ukon.liger.packing.ChoiceNode;
import de.ukon.liger.packing.ChoiceVar;
import de.ukon.liger.syntax.GraphConstraint;
import de.ukon.liger.syntax.LinguisticStructure;
import de.ukon.liger.syntax.NodeIdPolicy;
import de.ukon.liger.syntax.xle.Fstructure;
import de.ukon.liger.utilities.HelperMethods;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Builds a sequence graph without extracting semantics from its constituents first. */
public final class SequenceGraphAssembler {

    // A node id: a prefix that ends in a non-digit (f, w, s2_f, or none for a legacy numeric id) and
    // all the digits after it. Splitting lazily took "6082" for prefix "6" and number "082".
    private static final Pattern NUMERIC_ID = Pattern.compile("(.*\\D)?(\\d+)");
    private static final NodeIdPolicy TYPED_NODE_IDS = NodeIdPolicy.legacyCompatibleDefaults();
    private static final Pattern SYN_ID = Pattern.compile("i(\\d+)");
    private static final Pattern TOKEN_OFFSET = Pattern.compile("int\\((\\d+)\\)");

    private SequenceGraphAssembler() {
    }

    /**
     * Assembles structures into one sequence, numbering each part's provenance positionally.
     *
     * Provenance keys are assigned here rather than taken from {@code local_id}, because a
     * structure that was parsed on its own always arrives labelled {@code S0}: merging two
     * such structures used to produce two parts both keyed {@code S0}, and the
     * pronoun-binding rules use these keys to tell parts apart. Only structures LiGER
     * happened to parse itself within one request got distinct keys, so supplying
     * pre-parsed structures silently produced an ambiguous sequence.
     *
     * A part that already carries provenance is itself an assembled sequence. Its parts
     * keep the keys they were given and no wrapper key is added for the sequence as a
     * whole -- provenance identifies an original sentence, not a merge step. The counter
     * advances past them so a sentence appended to an N-part sequence becomes {@code SN}.
     * This makes sequence+sentence produce the same keys as merging all sentences at once.
     */
    public static Fstructure assemble(List<? extends LinguisticStructure> structures) {
        if (structures == null || structures.isEmpty()) {
            throw new IllegalArgumentException("At least one structure is required");
        }
        // Each part's key, or null for a part that is itself a sequence (its parts keep theirs).
        List<String> keys = new ArrayList<>();
        int nextPartIndex = 0;
        for (LinguisticStructure structure : structures) {
            int existingParts = countProvenanceParts(structure);
            if (existingParts > 0) {
                keys.add(null);
                nextPartIndex += existingParts;
            } else {
                keys.add("S" + nextPartIndex++);
            }
        }

        ChoiceSpace choiceSpace = new ChoiceSpace();
        choiceSpace.choiceNodes = new ArrayList<>();
        choiceSpace.rootChoice = new LinkedHashSet<>();
        choiceSpace.choices = new LinkedHashSet<>();
        choiceSpace.allVariables = new ArrayList<>();
        List<String> texts = new ArrayList<>();

        for (int i = 0; i < structures.size(); i++) {
            LinguisticStructure structure = structures.get(i);
            if (structure == null) {
                continue;
            }
            texts.add(structure.text == null ? "" : structure.text);
            ChoiceSpace sourceChoiceSpace = structure.cp == null ? new ChoiceSpace() : structure.cp;
            mergeChoiceSpace(choiceSpace, sourceChoiceSpace, i);
        }

        RebasedSequence sequence = rebaseSequence(structures);
        List<GraphConstraint> constraints = sequence.constraints();
        List<GraphConstraint> annotations = sequence.annotations();
        List<String> roots = sequence.roots();
        for (int i = 1; i < roots.size(); i++) {
            String previousRoot = roots.get(i - 1);
            String currentRoot = roots.get(i);
            if (previousRoot == null || currentRoot == null) {
                continue;
            }
            GraphConstraint next = new GraphConstraint(
                    new LinkedHashSet<>(choiceSpace.rootChoice),
                    previousRoot,
                    "NEXT",
                    currentRoot,
                    "c",
                    false);
            constraints.add(next);
        }

        String text = String.join(LinguisticStructure.SENTENCE_SEPARATOR, texts);
        Fstructure result = new Fstructure("sequence", text, constraints, choiceSpace);
        result.annotation = annotations;
        // A session parses with one parser (UD_PARSING_PLAN.md): a sequence of UD parts is UD.
        result.syntaxType = structures.stream().filter(Objects::nonNull)
                .map(structure -> structure.syntaxType).filter(Objects::nonNull).findFirst().orElse(null);
        int presentIndex = 0;
        for (int i = 0; i < structures.size(); i++) {
            if (structures.get(i) == null) {
                continue;
            }
            String root = roots.size() > presentIndex ? roots.get(presentIndex) : null;
            addProvenance(annotations, choiceSpace.rootChoice, root, keys.get(i));
            presentIndex++;
        }
        return result;
    }

    /** How many original sentences a structure already carries provenance for. Zero for a
     *  freshly parsed sentence, N for a sequence previously assembled from N of them. */
    private static int countProvenanceParts(LinguisticStructure structure) {
        if (structure == null || structure.annotation == null) {
            return 0;
        }
        return (int) structure.annotation.stream()
                .filter(constraint -> constraint != null
                        && "SOLUTION-KEY".equals(constraint.getRelationLabel()))
                .count();
    }

    private record RebasedSequence(List<GraphConstraint> constraints,
                                   List<GraphConstraint> annotations,
                                   List<String> roots) {
    }

    private static RebasedSequence rebaseSequence(
            List<? extends LinguisticStructure> structures) {
        List<GraphConstraint> constraints = new ArrayList<>();
        List<GraphConstraint> annotations = new ArrayList<>();
        List<String> roots = new ArrayList<>();
        int synNext = 0;
        // Token character offsets are rebased like SYN-IDs: each part's offsets are relative to
        // its own plain text, so they are shifted by the length of everything before it plus the
        // separators. A part that is itself a sequence already carries offsets relative to its
        // joined text, so appending to a sequence and assembling all sentences at once agree.
        int charBase = 0;
        Map<String, Integer> nodeOffsets = new HashMap<>();
        Set<String> usedNodeIds = new LinkedHashSet<>();
        for (int structureIndex = 0; structureIndex < structures.size(); structureIndex++) {
            LinguisticStructure structure = structures.get(structureIndex);
            if (structure == null) {
                continue;
            }
            List<GraphConstraint> originalConstraints = structure.constraints == null
                    ? Collections.emptyList()
                    : structure.constraints;
            List<GraphConstraint> originalAnnotations = structure.annotation == null
                    ? Collections.emptyList()
                    : structure.annotation;
            List<GraphConstraint> originalAll = new ArrayList<>(originalConstraints);
            originalAll.addAll(originalAnnotations);
            int constraintMin = minIndexedId(originalConstraints);
            int annotationMin = minIndexedId(originalAnnotations);
            int sentenceMin = constraintMin < 0
                    ? annotationMin
                    : annotationMin < 0 ? constraintMin : Math.min(constraintMin, annotationMin);
            int sentenceMax = Math.max(maxIndexedId(originalConstraints), maxIndexedId(originalAnnotations));
            List<GraphConstraint> copied = copyAndRebase(originalAll, nodeOffsets, usedNodeIds, structureIndex);
            for (GraphConstraint constraint : copied) {
                constraint.setReading(rebaseReading(constraint.getReading(), structureIndex));
            }
            int synShift = sentenceMax < 0 || synNext == 0 ? 0 : synNext - sentenceMin;
            for (int i = 0; i < copied.size(); i++) {
                GraphConstraint constraint = copied.get(i);
                if (isIndexedRelation(constraint.getRelationLabel())) {
                    Matcher matcher = SYN_ID.matcher(String.valueOf(constraint.getFsValue()));
                    if (matcher.matches()) {
                        int value = Integer.parseInt(matcher.group(1)) + synShift;
                        constraint.setFsValue("i" + value);
                    }
                } else if (charBase > 0 && isTokenOffsetRelation(constraint.getRelationLabel())) {
                    Matcher matcher = TOKEN_OFFSET.matcher(String.valueOf(constraint.getFsValue()));
                    if (matcher.matches()) {
                        constraint.setFsValue("int(" + (Integer.parseInt(matcher.group(1)) + charBase) + ")");
                    }
                }
            }
            charBase += LinguisticStructure.plainText(structure.text).length()
                    + LinguisticStructure.SENTENCE_SEPARATOR.length();

            int constraintCount = originalConstraints.size();
            List<GraphConstraint> copiedConstraints = copied.subList(0, constraintCount);
            String root = copiedConstraints.stream()
                    .filter(GraphConstraint::isRoot)
                    .map(GraphConstraint::getFsNode)
                    .findFirst()
                    .orElseGet(() -> copiedConstraints.stream()
                            .filter(c -> "c".equals(c.getProj()))
                            .map(GraphConstraint::getFsNode)
                            .findFirst()
                            .orElseGet(() -> copiedConstraints.stream()
                                    .map(GraphConstraint::getFsNode)
                                    .filter(Objects::nonNull)
                                    .findFirst().orElse(null)));
            roots.add(root);

            constraints.addAll(copiedConstraints);
            annotations.addAll(copied.subList(constraintCount, copied.size()));
            if (sentenceMax >= 0) {
                synNext = Math.max(synNext, synShift + sentenceMax + 1);
            }
        }
        return new RebasedSequence(constraints, annotations, roots);
    }

    private static List<GraphConstraint> copyAndRebase(List<GraphConstraint> source,
                                            Map<String, Integer> offsets,
                                            Set<String> usedNodeIds,
                                            int partIndex) {
        Set<String> localNodeIds = new LinkedHashSet<>();
        for (GraphConstraint constraint : source) {
            String node = constraint.getFsNode();
            if (node != null) {
                localNodeIds.add(node);
            }
        }
        // A value is a node when it is a typed node id (f3, w2) or a node of this structure. A plain
        // number that is no node here is data -- a word's TEXT "6082", a NUM "12" -- and stays as it is.
        Set<String> nodes = Set.copyOf(localNodeIds);
        for (GraphConstraint constraint : source) {
            Object value = constraint.getFsValue();
            if (value == null) {
                continue;
            }
            String text = String.valueOf(value);
            if (nodes.contains(text) || (HelperMethods.isNodeReference(text) && !TYPED_NODE_IDS.isLegacyNumericId(text))) {
                localNodeIds.add(text);
            }
        }
        Map<String, Integer> localMax = new HashMap<>();
        Map<String, Integer> localMin = new HashMap<>();
        for (String id : localNodeIds) {
            recordNumericId(id, localMin, localMax);
        }
        Map<String, Integer> applied = new HashMap<>();
        for (String namespace : localMax.keySet()) {
            int nextAvailable = offsets.getOrDefault(namespace, 0);
            int shift = nextAvailable == 0
                    ? 0
                    : nextAvailable - localMin.get(namespace);
            applied.put(namespace, shift);
            offsets.put(namespace, Math.max(nextAvailable,
                    shift + localMax.get(namespace) + 1));
        }

        List<GraphConstraint> result = new ArrayList<>();
        LinkedHashMap<String, String> idMap = new LinkedHashMap<>();
        for (String id : localNodeIds) {
            String rebased = rebaseReference(id, applied);
            if (usedNodeIds.contains(rebased)) {
                rebased = "s" + (partIndex + 1) + "_" + rebased;
            }
            usedNodeIds.add(rebased);
            idMap.put(id, rebased);
        }
        for (GraphConstraint original : source) {
            GraphConstraint copy = original.copy();
            copy.setFsNode(idMap.getOrDefault(copy.getFsNode(), copy.getFsNode()));
            if (!"SYN-ID".equals(copy.getRelationLabel())) {
                Object originalValue = copy.getFsValue();
                copy.setFsValue(originalValue == null
                        ? null
                        : idMap.getOrDefault(String.valueOf(originalValue), String.valueOf(originalValue)));
            }
            result.add(copy);
        }
        return result;
    }

    private static Set<ChoiceVar> rebaseReading(Set<ChoiceVar> reading, int partIndex) {
        if (reading == null) {
            return new LinkedHashSet<>();
        }
        return reading.stream().map(choice -> {
            ChoiceVar copy = choice.copy();
            if (!"1".equals(copy.choiceID)) {
                copy.choiceID = "s" + (partIndex + 1) + "_" + copy.choiceID;
            }
            return copy;
        }).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static void recordNumericId(String value,
                                        Map<String, Integer> minValues,
                                        Map<String, Integer> maxValues) {
        if (value == null) {
            return;
        }
        Matcher matcher = NUMERIC_ID.matcher(value);
        if (matcher.matches()) {
            int numericId = Integer.parseInt(matcher.group(2));
            minValues.merge(prefix(matcher), numericId, Math::min);
            maxValues.merge(prefix(matcher), numericId, Math::max);
        }
    }

    private static String rebaseReference(String value, Map<String, Integer> offsets) {
        if (value == null) {
            return null;
        }
        Matcher matcher = NUMERIC_ID.matcher(value);
        if (!matcher.matches()) {
            return value;
        }
        int offset = offsets.getOrDefault(prefix(matcher), 0);
        return prefix(matcher) + (Integer.parseInt(matcher.group(2)) + offset);
    }

    private static String prefix(Matcher matcher) {
        return matcher.group(1) == null ? "" : matcher.group(1);
    }

    private static int maxIndexedId(List<GraphConstraint> constraints) {
        int max = 0;
        for (GraphConstraint constraint : constraints) {
            if (!isIndexedRelation(constraint.getRelationLabel())) {
                continue;
            }
            Matcher matcher = SYN_ID.matcher(String.valueOf(constraint.getFsValue()));
            if (matcher.matches()) {
                max = Math.max(max, Integer.parseInt(matcher.group(1)));
            }
        }
        return max;
    }

    private static int minIndexedId(List<GraphConstraint> constraints) {
        int min = Integer.MAX_VALUE;
        for (GraphConstraint constraint : constraints) {
            if (!isIndexedRelation(constraint.getRelationLabel())) {
                continue;
            }
            Matcher matcher = SYN_ID.matcher(String.valueOf(constraint.getFsValue()));
            if (matcher.matches()) {
                min = Math.min(min, Integer.parseInt(matcher.group(1)));
            }
        }
        return min == Integer.MAX_VALUE ? -1 : min;
    }

    private static boolean isIndexedRelation(String relation) {
        return "SYN-ID".equals(relation) || "SRC".equals(relation);
    }

    /** Character offsets of a surface token (see FsProlog2Java's surfaceform handling). */
    private static boolean isTokenOffsetRelation(String relation) {
        return "start".equals(relation) || "end".equals(relation);
    }

    private static void mergeChoiceSpace(ChoiceSpace target, ChoiceSpace source, int partIndex) {
        if (source == null) {
            return;
        }
        java.util.function.Function<ChoiceVar, ChoiceVar> rebase = choice -> {
            ChoiceVar copy = choice.copy();
            if (!"1".equals(copy.choiceID)) {
                copy.choiceID = "s" + (partIndex + 1) + "_" + copy.choiceID;
            }
            return copy;
        };
        if (source.rootChoice != null) {
            source.rootChoice.stream().map(rebase).forEach(target.rootChoice::add);
        }
        if (source.choiceNodes != null) {
            source.choiceNodes.stream().map(node -> rebaseChoiceNode(node, rebase))
                    .forEach(target.choiceNodes::add);
        }
        if (source.choices != null) {
            source.choices.stream()
                    .map(set -> set.stream().map(rebase).collect(Collectors.toCollection(LinkedHashSet::new)))
                    .forEach(target.choices::add);
        }
        if (source.allVariables != null) {
            source.allVariables.stream().map(variable -> "s" + (partIndex + 1) + "_" + variable)
                    .filter(variable -> !target.allVariables.contains(variable))
                    .forEach(target.allVariables::add);
        }
    }

    private static ChoiceNode rebaseChoiceNode(ChoiceNode source,
                                                java.util.function.Function<ChoiceVar, ChoiceVar> rebase) {
        Set<Object> mothers = rebaseChoiceSet(source.choiceNode, rebase);
        Set<ChoiceVar> daughters = (source.daughterNodes == null
                ? java.util.stream.Stream.<ChoiceVar>empty() : source.daughterNodes.stream()).map(rebase)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return new ChoiceNode(mothers, daughters);
    }

    private static Set<Object> rebaseChoiceSet(java.util.Collection<?> source,
                                                java.util.function.Function<ChoiceVar, ChoiceVar> rebase) {
        Set<Object> result = new LinkedHashSet<>();
        if (source == null) {
            return result;
        }
        for (Object value : source) {
            if (value instanceof ChoiceVar choice) {
                result.add(rebase.apply(choice));
            } else if (value instanceof java.util.Collection<?> nested) {
                result.add(rebaseChoiceSet(nested, rebase));
            } else {
                result.add(value);
            }
        }
        return result;
    }

    /** A freshly parsed part's key on its root; a part that is a sequence (key null) keeps its parts'. */
    private static void addProvenance(List<GraphConstraint> annotations, Set<ChoiceVar> reading,
                                      String root, String key) {
        if (root == null) {
            return;
        }
        addMetadata(annotations, reading, root, "SYNTAX-VARIANT-ID", key);
        addMetadata(annotations, reading, root, "SOLUTION-KEY", key);
    }

    private static void addMetadata(List<GraphConstraint> annotations, Set<ChoiceVar> reading,
                                    String root, String label, String value) {
        if (value != null && !value.isBlank()) {
            annotations.add(new GraphConstraint(reading.stream().map(ChoiceVar::copy)
                    .collect(Collectors.toCollection(LinkedHashSet::new)), root, label, value, "c", false));
        }
    }
}

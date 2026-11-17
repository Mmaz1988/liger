package de.ukon.liger.test;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.ukon.liger.analysis.QueryParser.HierarchyParser;
import de.ukon.liger.analysis.QueryParser.HierarchyRegistry;
import de.ukon.liger.analysis.QueryParser.QueryParser;
import de.ukon.liger.analysis.QueryParser.QueryParserResult;
import de.ukon.liger.analysis.QueryParser.TemplateParser;
import de.ukon.liger.analysis.QueryParser.TemplateRegistry;
import de.ukon.liger.syntax.GraphConstraint;
import de.ukon.liger.syntax.LinguisticStructure;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

public class QueryParserNegationTest {

    @Test
    void testNegationBlocksCompatibleEmbedding() {
        LinkedHashMap<String, LinguisticStructure> fs = new QueryParserTest().loadFs("testdirS1.pl");

        for (String key : fs.keySet()) {
            QueryParser qp = new QueryParser("#g TNS-ASP #h & -(#h PERF '-_')", fs.get(key));
            QueryParserResult qpr = qp.parseQuery(qp.getQueryList());

            assertEquals(0, qpr.result.size());
        }
    }

    @Test
    void testLeadingNegationSucceedsWithoutMatches() {
        LinkedHashMap<String, LinguisticStructure> fs = new QueryParserTest().loadFs("testdirS1.pl");

        for (String key : fs.keySet()) {
            QueryParser qp = new QueryParser("-(#g MOOD 'subjunctive')", fs.get(key));
            QueryParserResult qpr = qp.parseQuery(qp.getQueryList());

            assertTrue(qpr.isSuccess);
            assertEquals(1, qpr.result.size());
            assertTrue(qpr.result.keySet().stream().findAny().get().isEmpty());
        }
    }

    @Test
    void testQueryParser6() {
        LinkedHashMap<String, LinguisticStructure> fs = new QueryParserTest().loadFs("testdirS2.pl");

        for (String key : fs.keySet()) {
            QueryParser qp = new QueryParser("#g !(SUBJ) #h CASE 'nom'", fs.get(key));
            QueryParserResult qpr = qp.parseQuery(qp.getQueryList());

            assertEquals(4, qpr.result.keySet().size());
        }
    }

    @Test
    void testQueryParser7() {
        LinkedHashMap<String, LinguisticStructure> fs = new QueryParserTest().loadFs("testdirS2.pl");

        for (String key : fs.keySet()) {
            QueryParser qp = new QueryParser("#g !(SUBJ>NTYPE) #h", fs.get(key));
            QueryParserResult qpr = qp.parseQuery(qp.getQueryList());

            assertEquals(4, qpr.result.keySet().size());
        }
    }


    private boolean containsSignature(QueryParserResult result, String... parts) {
        for (Set<?> solutionKey : result.result.keySet()) {
            java.util.Map<String, String> binding = new java.util.TreeMap<>();

            for (Object entry : solutionKey) {
                de.ukon.liger.analysis.QueryParser.SolutionKey sk = (de.ukon.liger.analysis.QueryParser.SolutionKey) entry;
                binding.put(sk.variable, sk.reference);
            }

            String signature = binding.entrySet().stream()
                    .map(entry -> entry.getKey() + "=" + entry.getValue())
                    .reduce((left, right) -> left + "|" + right)
                    .orElse("");

            boolean matches = true;
            for (String part : parts) {
                if (!signature.contains(part)) {
                    matches = false;
                    break;
                }
            }

            if (matches) {
                return true;
            }
        }

        return false;
    }
    // State 10 (the root) merges state 11; 10 introduces referent 20, 11 referent 21
    private static LinguisticStructure mergeChainGraph() {
        LinguisticStructure structure = new LinguisticStructure("chain", "chain", new ArrayList<>());
        for (String[] fact : new String[][]{
                {"10", "NODE_TYPE", "root"}, {"10", "MERGE", "11"}, {"10", "IN", "20"}, {"11", "IN", "21"},
                {"10", "CLAUSE-BOX", "10"}, {"20", "NODE_TYPE", "referent"}, {"21", "NODE_TYPE", "referent"}}) {
            structure.constraints.add(new GraphConstraint(new LinkedHashSet<>(), fact[0], fact[1], fact[2], "c", false));
        }
        return structure;
    }

    private static List<String> bindings(String query, String... variables) {
        return bindings(mergeChainGraph(), query, variables);
    }

    private static List<String> bindings(LinguisticStructure structure, String query, String... variables) {
        TemplateRegistry templateRegistry = new TemplateParser().parse("CHAIN := MERGE | UPDATE . " +
                "CHAIN-TOP-BOX(#d) := #s IN #d & #s ^(@CHAIN*) #b & -(#z MERGE #b) & #b CLAUSE-BOX #b .");
        QueryParser qp = new QueryParser(query, structure, templateRegistry, new HierarchyParser().parse(""));
        List<String> out = new ArrayList<>();
        for (QueryParserResult result : qp.parseQueryWithTemplates(query)) {
            for (de.ukon.liger.analysis.QueryParser.Solution solution : result.result.keySet()) {
                java.util.Map<String, String> binding = new java.util.TreeMap<>();
                for (de.ukon.liger.analysis.QueryParser.SolutionKey key : solution.getSolutionKeys()) {
                    binding.put(key.variable, key.reference);
                }
                StringBuilder signature = new StringBuilder();
                for (String variable : variables) {
                    signature.append(variable).append('=').append(binding.get(variable)).append(' ');
                }
                out.add(signature.toString().trim());
            }
        }
        out.sort(null);
        return out;
    }

    @Test
    void testConjunctAfterNegationKeepsEarlierBindings() {
        assertEquals(List.of("d=20 b=10", "d=21 b=10"),
                bindings("#s IN #d & #s ^(MERGE*) #b & -(#z MERGE #b) & #b CLAUSE-BOX #b", "d", "b"));
    }

    @Test
    void testNegationInsideTemplateBodyKeepsEarlierBindings() {
        assertEquals(List.of("d=20", "d=21"), bindings("#d NODE_TYPE referent & @CHAIN-TOP-BOX(#d)", "d"));
    }

    @Test
    void testNegationsBetweenConjunctsAllApply() {
        // -(#e MERGE #s) leaves the root's referent 20; 20 sits in a clause box
        assertEquals(List.of("d=20"),
                bindings("#s IN #d & -(#e MERGE #s) & #d NODE_TYPE referent & -(#d CLAUSE-BOX #x)", "d"));
        assertEquals(List.of(),
                bindings("#s IN #d & -(#e MERGE #s) & #d NODE_TYPE referent & -(#x CLAUSE-BOX #x & #x IN #d)", "d"));
    }

    @Test
    void testNegationIsAnsweredPerBindingOfItsOwnVariables() {
        // A negation is evaluated once per binding of the variables it names (#s, or #t), and that
        // answer holds for every outer solution with that binding, whatever #t (or #s) is: 10 merges
        // a box, 11 does not
        assertEquals(List.of("s=11 t=10", "s=11 t=11"),
                bindings("#s IN #d & #t IN #e & -(#s MERGE #x)", "s", "t"));
        assertEquals(List.of("s=10 t=11", "s=11 t=11"),
                bindings("#s IN #d & #t IN #e & -(#t MERGE #x)", "s", "t"));
    }

    @Test
    void testNegationMatchesANodeThatIsNoFactsValue() {
        // 1-3 are the sources of their edges only, never a value: a negation starting from them
        // used to match nothing, so it always held
        LinguisticStructure structure = new LinguisticStructure("sources", "sources", new ArrayList<>());
        for (String[] fact : new String[][]{{"1", "POTENTIAL-ANT", "11"}, {"1", "POTENTIAL-ANT", "12"},
                {"2", "POTENTIAL-ANT", "11"}, {"3", "POTENTIAL-ANT", "12"}, {"11", "NAME", "x"}, {"12", "NAME", "y"}}) {
            structure.constraints.add(new GraphConstraint(new LinkedHashSet<>(), fact[0], fact[1], fact[2], "c", false));
        }
        assertEquals(List.of(), bindings(structure, "#a POTENTIAL-ANT #c & -(#a POTENTIAL-ANT #b)", "a", "c"));
        assertEquals(List.of("a=2 c=11"),
                bindings(structure, "#a POTENTIAL-ANT #c & -(#a POTENTIAL-ANT #b & #b NAME 'y')", "a", "c"));
        assertEquals(List.of("a=1 c=11", "a=2 c=11"), bindings(structure, "#a POTENTIAL-ANT #c & -(#c NAME 'y')", "a", "c"));
    }

    @Test
    void testInvalidQueryMatchesNothing() {
        assertEquals(List.of(), bindings("#s IN #d & #d #s", "d"));
    }
}

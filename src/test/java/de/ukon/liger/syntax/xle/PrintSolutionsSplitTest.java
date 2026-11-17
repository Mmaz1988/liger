package de.ukon.liger.syntax.xle;

import de.ukon.liger.syntax.LinguisticStructure;
import de.ukon.liger.utilities.VariableHandler;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The solutions XLE prints in the parse session ({@code print-solutions -prolog}) are split into
 * one file per analysis, as {@code unpack-prolog-graph} used to write them, and every fact
 * stays. The fixture is "Tracy saw the interesting woman" with glue-basic-semparser.lfg plus a
 * second adjective entry ("intriguing"): two solutions of 19 RESOURCE facts each.
 * unpack-prolog-graph, which reads the packed file back, gave 18 per analysis -- it dropped the
 * adjective's own RESOURCE (xleplusglue docs/bug_reports/prolog_mcs_lost_in_xle_unpack.md).
 */
class PrintSolutionsSplitTest {

    @Test
    void everySolutionBecomesAnAnalysisWithAllItsFacts() throws IOException {
        Path dir = Files.createTempDirectory("xle-print-solutions");
        try {
            Path solutions = dir.resolve("solutions.txt");
            Files.copy(Path.of("src/test/resources/xle_print_solutions/solutions.txt"), solutions);

            assertEquals(2, XLEoperator.splitSolutions(solutions, dir, "sentence1", 100));
            Files.delete(solutions);

            for (int n = 1; n <= 2; n++) {
                String file = Files.readString(dir.resolve("sentence1-" + n + ".pl"));
                assertEquals(1, file.split("fstructure\\(", -1).length - 1, "one analysis per file");
                assertEquals(19, file.split("'RESOURCE'", -1).length - 1, "RESOURCE facts in analysis " + n);
            }

            List<LinguisticStructure> structures = new XLEoperator(new VariableHandler()).readStructures(dir.toFile());
            assertEquals(2, structures.size());
            for (LinguisticStructure structure : structures) {
                assertEquals("Tracy saw the interesting woman", structure.text.replace("'", ""));
                // The meaning constructors are read off the Prolog text: all 19 RESOURCE facts.
                String prolog = ((Fstructure) structure).prologString;
                assertEquals(19, prolog.split("'RESOURCE'", -1).length - 1);
                // The graph keeps the 9 whose value is an f-structure; the 10 semform-valued ones
                // (this grammar's noun and adjective-argument resources) are no graph edges.
                assertEquals(9, structure.constraints.stream()
                        .filter(c -> "RESOURCE".equals(c.getRelationLabel())).count());
            }
        } finally {
            for (File f : dir.toFile().listFiles()) f.delete();
            Files.delete(dir);
        }
    }

    @Test
    void onlyTheFirstSolutionsUpToTheLimitAreKept() throws IOException {
        Path dir = Files.createTempDirectory("xle-print-solutions-limit");
        try {
            Path solutions = dir.resolve("solutions.txt");
            Files.copy(Path.of("src/test/resources/xle_print_solutions/solutions.txt"), solutions);

            assertEquals(1, XLEoperator.splitSolutions(solutions, dir, "sentence1", 1));
            assertEquals(List.of("sentence1-1.pl", "solutions.txt"),
                    java.util.Arrays.stream(dir.toFile().list()).sorted().toList());
        } finally {
            for (File f : dir.toFile().listFiles()) f.delete();
            Files.delete(dir);
        }
    }
}

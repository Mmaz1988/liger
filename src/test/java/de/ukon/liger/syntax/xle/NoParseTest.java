package de.ukon.liger.syntax.xle;

import de.ukon.liger.syntax.LinguisticStructure;
import de.ukon.liger.utilities.VariableHandler;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** XLE writes an output file even when it finds no parse ("0 solutions"): an empty f-structure,
 *  which must not come back as an analysis of the sentence. */
class NoParseTest {

    @Test
    void anXleOutputWithNoSolutionsIsNoAnalysis() throws IOException {
        Path dir = Files.createTempDirectory("xle-no-parse");
        try {
            Files.copy(Path.of("src/test/resources/xle_no_parse/sentence1.pl"), dir.resolve("sentence1.pl"));
            List<LinguisticStructure> structures = new XLEoperator(new VariableHandler()).readStructures(dir.toFile());
            assertTrue(structures.isEmpty(), "no analysis expected, got " + structures.size());
        } finally {
            for (File f : dir.toFile().listFiles()) f.delete();
            Files.delete(dir);
        }
    }
}

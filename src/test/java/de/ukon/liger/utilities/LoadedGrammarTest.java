package de.ukon.liger.utilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** The loaded grammar changes only to one that can be read; without one, a parse says why. */
class LoadedGrammarTest {

    @TempDir
    Path dir;

    @BeforeEach
    @AfterEach
    void none() {
        LoadedGrammar.clear();
    }

    private String grammar(String name) throws IOException {
        return Files.writeString(dir.resolve(name), "DEMO   ENGLISH   CONFIG (1.0)\n----\n").toString();
    }

    /** A parse reports the grammar as it was loaded -- the .glue path a client selected and a
     *  session stores -- not the .lfg LiGER converts it to for XLE. */
    @Test
    void aGlueGrammarIsConvertedButKeepsItsName() throws IOException {
        String glue = grammar("g.lfg.glue");
        XLEStarter.load(glue);
        assertEquals(glue, LoadedGrammar.path());
        assertNull(LoadedGrammar.message());

        XLEStarter starter = new XLEStarter();
        starter.generateXLEStarterFile();
        assertEquals(glue, starter.loadedGrammarPath);
        assertEquals(dir.resolve("g.lfg").toString(), starter.grammarPath);
    }

    @Test
    void aGrammarThatIsNotThereLeavesTheLoadedOne() throws IOException {
        String loaded = grammar("g.lfg");
        XLEStarter.load(loaded);
        for (String bad : new String[]{null, " ", dir.resolve("gone.lfg.glue").toString(), dir.toString()}) {
            assertThrows(IllegalArgumentException.class, () -> XLEStarter.load(bad));
        }
        assertEquals(loaded, LoadedGrammar.path());
    }

    @Test
    void withoutAGrammarThereIsNoStarterAndTheReasonIsGiven() {
        LoadedGrammar.remark("Because.");
        assertTrue(assertThrows(LoadedGrammar.NoneLoaded.class, XLEStarter::new).getMessage().contains("Because."));
    }
}

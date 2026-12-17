package de.ukon.liger.webservice.rest;

import de.ukon.liger.utilities.LoadedGrammar;
import de.ukon.liger.webservice.rest.dtos.GrammarString;
import de.ukon.liger.webservice.rest.dtos.LigerHealth;
import de.ukon.liger.webservice.rest.dtos.LigerRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class HealthTest {

    private final LigerController liger = new LigerController();

    @BeforeEach
    @AfterEach
    void noGrammar() {
        LoadedGrammar.clear();
    }

    @Test
    void namesTheLoadedGrammarOrSaysWhyThereIsNone(@TempDir Path dir) throws IOException {
        LigerHealth health = liger.health();
        assertEquals("ok", health.status);
        assertNull(health.grammar);
        assertEquals(LoadedGrammar.NOT_YET, health.grammarMessage);

        String grammar = Files.writeString(dir.resolve("g.lfg"), "x").toString();
        liger.changeGrammars(new GrammarString(grammar));
        assertEquals(grammar, liger.health().grammar);
        assertNull(liger.health().grammarMessage);

        assertThrows(ResponseStatusException.class,
                () -> liger.changeGrammars(new GrammarString(dir.resolve("gone.lfg").toString())));
        assertEquals(grammar, liger.health().grammar);
    }

    @Test
    void aParseWithoutAGrammarIsRefusedWithTheReason() throws IOException {
        LigerRequest request = new LigerRequest("it rained", "", false);
        var parsed = liger.applyRuleRequestXLE2(request);
        assertFalse(parsed.success);
        assertTrue(parsed.failureMessage.contains(LoadedGrammar.NOT_YET), parsed.failureMessage);
        assertEquals(409, liger.handleNoGrammar(assertThrows(LoadedGrammar.NoneLoaded.class,
                () -> liger.parseXLE(request))).getStatusCode().value());
    }
}

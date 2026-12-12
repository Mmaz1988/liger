package de.ukon.liger.webservice.rest;

import de.ukon.liger.utilities.PathVariables;
import de.ukon.liger.webservice.rest.dtos.LigerHealth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class HealthTest {

    @Test
    void answersWithoutXlePathsToo(@TempDir Path empty) {
        String previous = PathVariables.workingDirectory;
        PathVariables.workingDirectory = empty + "/";
        try {
            LigerHealth health = new LigerController().health();
            assertEquals("ok", health.status);
            assertEquals(false, health.xle);
            assertTrue(health.message.contains("xle_paths.txt"));
        } finally {
            PathVariables.workingDirectory = previous;
        }
    }
}

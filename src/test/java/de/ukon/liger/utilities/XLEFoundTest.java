package de.ukon.liger.utilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class XLEFoundTest {

    @TempDir
    Path dir;

    private Path program(String folder) throws IOException {
        Path xle = Files.createDirectories(dir.resolve(folder)).resolve("xle");
        Files.writeString(xle, "#!/bin/bash\n");
        assertTrue(xle.toFile().setExecutable(true));
        return xle;
    }

    @Test
    void looksInTheXleFolderThenOnThePath() throws IOException {
        Path onPath = program("path");
        String path = dir.resolve("empty") + File.pathSeparator + File.pathSeparator + dir.resolve("path");
        assertEquals(onPath, XLEStarter.findXle(dir.resolve("xle").toString(), path));

        Path own = program("xle/bin");
        assertEquals(own, XLEStarter.findXle(dir.resolve("xle").toString(), path));
    }

    @Test
    void aFolderOrAFileThatCannotRunIsNoXle() throws IOException {
        Files.createDirectories(dir.resolve("a/xle"));
        Files.createDirectories(dir.resolve("b"));
        Files.writeString(dir.resolve("b/xle"), "");
        assertNull(XLEStarter.findXle(dir.toString(), dir.resolve("a") + File.pathSeparator + dir.resolve("b")));
        assertNull(XLEStarter.findXle(null, null));
    }
}

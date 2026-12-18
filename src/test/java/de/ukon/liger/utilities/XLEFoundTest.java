package de.ukon.liger.utilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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

    @Test
    void theFolderIsTheSettingThenAUsualOneThenTheOneOnThePath() throws IOException {
        program("usual/bin");
        Path bin = program("other/bin").getParent();
        List<String> usual = List.of(dir.resolve("none").toString(), dir.resolve("usual").toString());

        assertEquals("/set/by/hand", XLEStarter.findFolder("/set/by/hand", usual, bin.toString()));
        assertEquals(dir.resolve("usual").toString(), XLEStarter.findFolder(" ", usual, bin.toString()));
        assertEquals(dir.resolve("other").toRealPath().toString(),
                XLEStarter.findFolder(null, List.of(), bin.toString()));
        assertNull(XLEStarter.findFolder(null, List.of(), dir.toString()));
    }

    @Test
    void theMacBuildKeepsTheProgramBesideItsTclFiles() throws IOException {
        Path flat = program("mac");
        Files.writeString(dir.resolve("mac/xle.tcl"), "");
        assertEquals(flat, XLEStarter.findXle(dir.resolve("mac").toString(), null));
        assertEquals(dir.resolve("mac").toString(),
                XLEStarter.findFolder(null, List.of(dir.resolve("mac").toString()), null));
        assertEquals(dir.resolve("mac").toRealPath().toString(),
                XLEStarter.findFolder(null, List.of(), dir.resolve("mac").toString()));

        // Without xle.tcl a program named xle is not taken for XLE's folder.
        program("stray");
        assertNull(XLEStarter.findXle(dir.resolve("stray").toString(), null));
        assertNull(XLEStarter.findFolder(null, List.of(), dir.resolve("stray").toString()));
    }

    @Test
    void namesTheOperatingSystem() {
        assertEquals(XLEStarter.OS.MAC, XLEStarter.osOf("Mac OS X"));
        assertEquals(XLEStarter.OS.WINDOWS, XLEStarter.osOf("Windows 11"));
        assertEquals(XLEStarter.OS.LINUX, XLEStarter.osOf("Linux"));
    }
}

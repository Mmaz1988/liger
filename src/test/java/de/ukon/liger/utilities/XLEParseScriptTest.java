package de.ukon.liger.utilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The scripts in a folder with a space, as ".../Application Support/..." on a Mac. */
class XLEParseScriptTest {

    @TempDir
    Path temp;

    private Path workDir;
    private String xlePathBefore;
    private XLEStarter.OS systemBefore;

    @BeforeEach
    void folderWithASpace() throws IOException {
        xlePathBefore = XLEStarter.xlePath;
        systemBefore = XLEStarter.operatingSystem;
        workDir = Files.createDirectories(temp.resolve("data folder"));
        new XLEStarter("/Applications/my xle", workDir.resolve("grammar.lfg").toString(), XLEStarter.OS.MAC)
                .generateXLEStarterFile();
    }

    @AfterEach
    void restore() {
        XLEStarter.xlePath = xlePathBefore;
        XLEStarter.operatingSystem = systemBefore;
    }

    @Test
    void theOutputPrefixSurvivesBeingEvaluatedTwice() throws IOException {
        XLEStarter.writeParseScript(workDir);
        String tcl = Files.readString(workDir.resolve("parse.tcl"));
        assertTrue(tcl.contains("-outputPrefix {{" + workDir.resolve("parser_output").resolve("sentence") + "}}"), tcl);
    }

    @Test
    void anErrorEndsXleInsteadOfLeavingItAtItsPrompt() throws IOException {
        String script = Files.readString(XLEStarter.writeParseScript(workDir));
        assertTrue(script.contains("if {[catch {source {" + workDir.resolve("parse.tcl")
                + "}} message]} {puts \\$message; exit 1}; exit"), script);
        assertTrue(script.contains("export XLEPATH=\"/Applications/my xle\"\n"), script);
    }
}

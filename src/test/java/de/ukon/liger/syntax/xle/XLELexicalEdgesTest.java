package de.ukon.liger.syntax.xle;

import de.ukon.liger.webservice.rest.dtos.LigerLexicalEdge;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class XLELexicalEdgesTest {

    @Test
    void readsOneEdgePerLine() {
        List<LigerLexicalEdge> edges = XLELexicalEdges.parse(
                "(Edge)0x1\ttractor:52[28,38]\tT\t\t\tT\n"
                        + "(Edge)0x2\t+Noun:56[35,36]\t\t(Edge)0x1\tT\t\n"
                        + "not an edge\n");
        assertEquals(2, edges.size());
        LigerLexicalEdge token = edges.get(0);
        assertEquals("tractor:52[28,38]", token.label);
        assertTrue(token.isSurface && token.unknown && !token.lexentryFound);
        assertEquals("", token.surface);
        LigerLexicalEdge tag = edges.get(1);
        assertEquals("(Edge)0x1", tag.surface);
        assertTrue(tag.lexentryFound && !tag.isSurface && !tag.unknown);
        assertEquals(List.of(), XLELexicalEdges.parse(""));
    }

    @Test
    void aLoadFailureIsXlesMessageWithoutTheBannerAndTheCopysFolder() {
        Path main = Path.of("/cache/r3/dev/g/main.lfg").toAbsolutePath();
        String folder = main.getParent().toString();
        String message = XLELexicalEdges.loadMessage("XLE loaded from xle.\nType 'help' for more information.\n"
                + "loading " + main + "...\n\nCannot open file " + folder + "/nofile.lfg\n"
                + "No such file or directory\nCould not load " + main + ".\n", main);
        assertEquals("loading main.lfg...\nCannot open file nofile.lfg\nNo such file or directory\n"
                + "Could not load main.lfg.", message);
    }
}

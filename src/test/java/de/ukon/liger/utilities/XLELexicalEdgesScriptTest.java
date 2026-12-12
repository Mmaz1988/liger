package de.ukon.liger.utilities;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class XLELexicalEdgesScriptTest {

    @Test
    void aSentenceCannotBecomeATclCommand() {
        assertEquals("\"a dog\"", XLEStarter.tclQuote("a dog"));
        assertEquals("\"\\[exit\\]\"", XLEStarter.tclQuote("[exit]"));
        assertEquals("\"\\$x \\\"y\\\" \\\\\"", XLEStarter.tclQuote("$x \"y\" \\"));
        assertEquals("\"K\\u00f6ln\"", XLEStarter.tclQuote("K\u00f6ln"));
    }
}

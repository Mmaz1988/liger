package de.ukon.liger.syntax.xle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class XLECheckTest {

    @Test
    void worksOnlyWhenXlePrintedTheWordItself() {
        assertTrue(XLECheck.result("XLE release of 2012\nLIGER-XLE-CHECK\n", 5).works());
        assertNull(XLECheck.result("LIGER-XLE-CHECK", 5).output());

        XLECheck.Result missing = XLECheck.result("\nxle-check.sh: line 14: xle: command not found\n", 5);
        assertFalse(missing.works());
        assertTrue(missing.output().contains("command not found"));
        assertFalse(XLECheck.result("cannot run puts LIGER-XLE-CHECK; exit", 5).works());
        assertFalse(XLECheck.result(null, 5).output().isEmpty());
    }
}

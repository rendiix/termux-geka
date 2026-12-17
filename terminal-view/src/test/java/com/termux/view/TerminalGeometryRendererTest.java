package com.termux.view;

import junit.framework.TestCase;

public class TerminalGeometryRendererTest extends TestCase {

    public void testBrailleAndDashedBoxCharsRecognized() {
        assertTrue(TerminalGeometryRenderer.isGeometricChar(0x2800));
        assertTrue(TerminalGeometryRenderer.isGeometricChar(0x28FF));
        for (int cp = 0x2504; cp <= 0x250B; cp++) {
            assertTrue("Expected geometric char 0x" + Integer.toHexString(cp), TerminalGeometryRenderer.isGeometricChar(cp));
            assertTrue("Expected handled box char 0x" + Integer.toHexString(cp), TerminalGeometryRenderer.isHandledBoxDrawingChar(cp));
        }
        for (int cp = 0x254C; cp <= 0x254F; cp++) {
            assertTrue("Expected geometric char 0x" + Integer.toHexString(cp), TerminalGeometryRenderer.isGeometricChar(cp));
            assertTrue("Expected handled box char 0x" + Integer.toHexString(cp), TerminalGeometryRenderer.isHandledBoxDrawingChar(cp));
        }
    }
}

package com.termux.terminal;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class GraphicsProtocolTest extends TerminalTestCase {

    private void appendStr(String s) {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        mTerminal.append(bytes, bytes.length);
    }

    public void testDeviceAttributesAndCellSizeQueriesAdvertiseGraphics() {
        withTerminalSized(80, 24);
        appendStr("\u001b[c");
        assertEquals("\u001b[?62;4;22c", mOutput.getOutputAndClear());

        appendStr("\u001b[16t");
        assertEquals("\u001b[6;" + INITIAL_CELL_HEIGHT_PIXELS + ";" + INITIAL_CELL_WIDTH_PIXELS + "t",
            mOutput.getOutputAndClear());

        appendStr("\u001b[?1;1;0S");
        assertEquals("\u001b[?1;0;1024S", mOutput.getOutputAndClear());
    }

    public void testKittyGraphicsJniPlacementAndPixelCopy() {
        withTerminalSized(40, 10);
        byte[] rgba = new byte[]{
            (byte) 0xFF, 0x00, 0x00, (byte) 0xFF,
            0x00, (byte) 0xFF, 0x00, (byte) 0xFF,
            0x00, 0x00, (byte) 0xFF, (byte) 0xFF,
            (byte) 0xFF, (byte) 0xFF, 0x00, (byte) 0xFF
        };
        String b64 = Base64.getEncoder().encodeToString(rgba);
        appendStr("\u001b_Ga=T,f=32,s=2,v=2,c=4,r=2,i=99;" + b64 + "\u001b\\");
        assertEquals("\u001b_Gi=99;OK\u001b\\", mOutput.getOutputAndClear());

        ByteBuffer snap = mTerminal.fillSnapshot();
        assertNotNull(snap);
        int extraFlags = snap.order(ByteOrder.nativeOrder()).getInt(60);
        assertTrue((extraFlags & TerminalEmulator.EXTRA_FLAG_HAS_GRAPHICS) != 0);

        int[] placements = new int[TerminalEmulator.PLACEMENT_STRIDE_INTS * 4];
        int countInts = mTerminal.getVisiblePlacements(placements);
        assertEquals(TerminalEmulator.PLACEMENT_STRIDE_INTS, countInts);
        assertEquals(99, placements[0]);
        assertEquals(4, placements[5]);
        assertEquals(2, placements[6]);

        ByteBuffer pxBuf = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder());
        int[] meta = new int[4];
        int copied = mTerminal.copyImagePixels(99, pxBuf, meta);
        assertEquals(16, copied);
        assertEquals(TerminalEmulator.IMAGE_FORMAT_RGBA8888, meta[0]);
        assertEquals(2, meta[1]);
        assertEquals(2, meta[2]);
        assertEquals(16, meta[3]);

        byte[] readBack = new byte[16];
        pxBuf.position(0);
        pxBuf.get(readBack);
        for (int i = 0; i < rgba.length; i++) {
            assertEquals(rgba[i], readBack[i]);
        }
    }

    public void testSixelAndItermOscJniRoundtrip() {
        withTerminalSized(40, 10);
        appendStr("\u001bPq\"1;1;20;20#1;2;100;0;0#1!20~-\u001b\\");
        int[] placements = new int[TerminalEmulator.PLACEMENT_STRIDE_INTS * 4];
        assertEquals(TerminalEmulator.PLACEMENT_STRIDE_INTS, mTerminal.getVisiblePlacements(placements));
        int sixelId = placements[0];
        ByteBuffer pxBuf = ByteBuffer.allocateDirect(20 * 20 * 4).order(ByteOrder.nativeOrder());
        int[] meta = new int[4];
        int copied = mTerminal.copyImagePixels(sixelId, pxBuf, meta);
        assertEquals(20 * 20 * 4, copied);
        assertEquals(TerminalEmulator.IMAGE_FORMAT_RGBA8888, meta[0]);
        assertEquals(20, meta[1]);
        assertEquals(20, meta[2]);

        // Clear screen and send iTerm2 PNG
        appendStr("\u001b[2J\u001b[H");
        assertEquals(0, mTerminal.getVisiblePlacements(placements));

        byte[] fakePngHeader = new byte[]{
            (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n',
            0, 0, 0, 13, 'I', 'H', 'D', 'R',
            0, 0, 0, 30, 0, 0, 0, 40,
            8, 6, 0, 0, 0
        };
        String pngB64 = Base64.getEncoder().encodeToString(fakePngHeader);
        appendStr("\u001b]1337;File=inline=1;width=3;height=2:" + pngB64 + "\u0007");
        assertEquals(TerminalEmulator.PLACEMENT_STRIDE_INTS, mTerminal.getVisiblePlacements(placements));
        assertEquals(3, placements[5]);
        assertEquals(2, placements[6]);
        int itermId = placements[0];
        int pngCopied = mTerminal.copyImagePixels(itermId, pxBuf, meta);
        assertEquals(fakePngHeader.length, pngCopied);
        assertEquals(TerminalEmulator.IMAGE_FORMAT_ENCODED, meta[0]);
        assertEquals(30, meta[1]);
        assertEquals(40, meta[2]);
    }

    public void testKittyAnimationAndUnicodePlaceholdersJniRoundtrip() {
        withTerminalSized(20, 6);
        byte[] frame1 = new byte[]{(byte) 0xFF, 0x00, 0x00, (byte) 0xFF};
        byte[] frame2 = new byte[]{0x00, (byte) 0xFF, 0x00, (byte) 0xFF};
        appendStr("\u001b_Ga=T,f=32,s=1,v=1,c=2,r=1,i=55;" + Base64.getEncoder().encodeToString(frame1) + "\u001b\\");
        appendStr("\u001b_Ga=f,f=32,s=1,v=1,z=50,i=55,q=1;" + Base64.getEncoder().encodeToString(frame2) + "\u001b\\");
        appendStr("\u001b_Ga=a,i=55,c=2,q=1;\u001b\\");

        ByteBuffer pxBuf = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder());
        int[] meta = new int[4];
        assertEquals(4, mTerminal.copyImagePixels(55, pxBuf, meta));
        assertEquals((byte) 0x00, pxBuf.get(0));
        assertEquals((byte) 0xFF, pxBuf.get(1));

        // copyImagePixelsToBitmap on non-Bitmap object in host JVM must return error code cleanly without crash
        int bmpRc = mTerminal.copyImagePixelsToBitmap(55, new Object(), meta);
        assertTrue(bmpRc <= 0);

        // Unicode placeholder virtual placement (U=1) + U+10EEEE grid cells
        String ph = new String(Character.toChars(0x10EEEE));
        appendStr("\u001b_Ga=d,d=A,q=2\u001b\\");
        appendStr("\u001b_Ga=T,U=1,f=32,s=4,v=4,c=2,r=2,i=10,q=2;" + Base64.getEncoder().encodeToString(new byte[4 * 4 * 4]) + "\u001b\\");
        appendStr("\u001b[1;1H\u001b[38;5;10m" + ph + "\u0305\u0305" + ph + "\u001b[2;1H" + ph + "\u030D\u0305" + ph + "\u001b[0m");

        int[] placements = new int[TerminalEmulator.PLACEMENT_STRIDE_INTS * 4];
        int countInts = mTerminal.getVisiblePlacements(placements);
        assertEquals(TerminalEmulator.PLACEMENT_STRIDE_INTS, countInts);
        assertEquals(10, placements[0]);
        assertEquals(0, placements[3]); // relRow
        assertEquals(0, placements[4]); // col
        assertEquals(2, placements[5]); // cols
        assertEquals(2, placements[6]); // rows
    }
}

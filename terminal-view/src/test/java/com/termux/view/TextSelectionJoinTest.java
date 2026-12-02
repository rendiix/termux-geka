package com.termux.view;

import com.termux.view.textselection.TextSelectionCursorController;

import org.junit.Assert;
import org.junit.Test;

public class TextSelectionJoinTest {

    @Test
    public void testJoinSelectedLinesUrlAndProse() {
        Assert.assertEquals(
            "https://example.com/oauth/callback?code=123&state=abc",
            TextSelectionCursorController.joinSelectedLines(
                "https://example.com/oauth/\n  callback?code=123&\n  state=abc"
            )
        );
        Assert.assertEquals(
            "Open https://example.com/a/b and continue",
            TextSelectionCursorController.joinSelectedLines(
                "Open https://example.com/\n  a/b\n  and continue"
            )
        );
        Assert.assertEquals(
            "First sentence second part",
            TextSelectionCursorController.joinSelectedLines(
                "  First sentence  \n  second part  "
            )
        );
        Assert.assertEquals(
            "curl -X POST https://example.com/api -H \"Accept: application/json\"",
            TextSelectionCursorController.joinSelectedLines(
                "curl -X POST \\\n  https://example.com/api \\\n  -H \"Accept: application/json\""
            )
        );
    }
}

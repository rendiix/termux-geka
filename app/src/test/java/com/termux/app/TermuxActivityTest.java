package com.termux.app;

import com.termux.shared.termux.data.TermuxUrlUtils;

import org.junit.Assert;
import org.junit.Test;

import java.util.Collections;
import java.util.LinkedHashSet;

public class TermuxActivityTest {

    private void assertUrlsAre(String text, String... urls) {
        LinkedHashSet<String> expected = new LinkedHashSet<>();
        Collections.addAll(expected, urls);
        Assert.assertEquals(expected, TermuxUrlUtils.extractUrls(text));
    }

    @Test
    public void testExtractUrls() {
        assertUrlsAre("hello http://example.com world", "http://example.com");

        assertUrlsAre("http://example.com\nhttp://another.com", "http://example.com", "http://another.com");

        assertUrlsAre("hello http://example.com world and http://more.example.com with secure https://more.example.com",
            "http://example.com", "http://more.example.com", "https://more.example.com");

        assertUrlsAre("hello https://example.com/#bar https://example.com/foo#bar",
            "https://example.com/#bar", "https://example.com/foo#bar");

        assertUrlsAre("(https://example.com/foo.) https://en.wikipedia.org/wiki/Rust_(lang).",
            "https://example.com/foo", "https://en.wikipedia.org/wiki/Rust_(lang)");

        assertUrlsAre("ws://127.0.0.1:8080/ipc wss://stream.example.com/live, sftp://host/dir;",
            "ws://127.0.0.1:8080/ipc", "wss://stream.example.com/live", "sftp://host/dir");

        StringBuilder sb = new StringBuilder("http://");
        for (int i = 0; i < 2000; i++) sb.append("a-");
        sb.append('!');
        String redosInput = sb.toString();
        long startNs = System.nanoTime();
        Assert.assertEquals(1, TermuxUrlUtils.extractUrls(redosInput).size());
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        Assert.assertTrue("URL extraction should finish in linear time, took " + elapsedMs + "ms", elapsedMs < 500);
    }

}

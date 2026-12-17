package com.termux.terminal;

import java.util.LinkedHashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TerminalUrlUtils {

    private static final String URL_REGEX_STR =
        "((?:(?:dav|dict|dns|file|finger|ftps?|git|gemini|gopher|https?|imaps?|irc[6s]?|ip[fn]s|ldaps?|pop3s?|rediss?|rsync|rtsp[su]?|sftp|smbs?|smtps?|ssh|svn(?:\\+ssh)?|tcp|telnet|tftp|udp|vnc|wss?)://|mailto:|www\\.)[^\\s<>\"'`{}\\[\\]|\\\\^]+)";

    private static volatile Pattern URL_MATCH_REGEX;

    public static Pattern getUrlMatchRegex() {
        Pattern existing = URL_MATCH_REGEX;
        if (existing != null) return existing;
        URL_MATCH_REGEX = Pattern.compile(URL_REGEX_STR, Pattern.CASE_INSENSITIVE);
        return URL_MATCH_REGEX;
    }

    public static int trimTrailingUrlEnd(CharSequence text, int start, int end) {
        if (text == null || end <= start) return Math.max(0, start);
        int openParen = 0;
        int closeParen = 0;
        int openBracket = 0;
        int closeBracket = 0;
        for (int i = start; i < end; i++) {
            char ch = text.charAt(i);
            if (ch == '(') openParen++;
            else if (ch == ')') closeParen++;
            else if (ch == '[') openBracket++;
            else if (ch == ']') closeBracket++;
        }
        while (end > start) {
            char last = text.charAt(end - 1);
            if (last == '.' || last == ',' || last == ';' || last == ':' ||
                last == '!' || last == '?' || last == '\'' || last == '"' ||
                last == '`' || last == '>') {
                end--;
                continue;
            }
            if (last == ')' && closeParen > openParen) {
                closeParen--;
                end--;
                continue;
            }
            if (last == ']' && closeBracket > openBracket) {
                closeBracket--;
                end--;
                continue;
            }
            break;
        }
        return end;
    }

    public static LinkedHashSet<CharSequence> extractUrls(String text) {
        LinkedHashSet<CharSequence> urlSet = new LinkedHashSet<>();
        if (text == null || text.isEmpty()) return urlSet;
        Matcher matcher = getUrlMatchRegex().matcher(text);

        while (matcher.find()) {
            int matchStart = matcher.start(1);
            int matchEnd = trimTrailingUrlEnd(text, matchStart, matcher.end());
            if (matchEnd > matchStart) {
                urlSet.add(text.substring(matchStart, matchEnd));
            }
        }

        return urlSet;
    }

}

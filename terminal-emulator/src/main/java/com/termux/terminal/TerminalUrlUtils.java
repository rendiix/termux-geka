package com.termux.terminal;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TerminalUrlUtils {

    private static volatile Pattern URL_MATCH_REGEX;

    public static Pattern getUrlMatchRegex() {
        Pattern existing = URL_MATCH_REGEX;
        if (existing != null) return existing;

        StringBuilder regex_sb = new StringBuilder();

        regex_sb.append("(");                       // Begin first matching group.
        regex_sb.append("(?:");
        regex_sb.append("(?:");                     // Begin scheme group.
        regex_sb.append("dav|");                    // The DAV proto.
        regex_sb.append("dict|");                   // The DICT proto.
        regex_sb.append("dns|");                    // The DNS proto.
        regex_sb.append("file|");                   // File path.
        regex_sb.append("finger|");                 // The Finger proto.
        regex_sb.append("ftp(?:s?)|");              // The FTP proto.
        regex_sb.append("git|");                    // The Git proto.
        regex_sb.append("gemini|");                 // The Gemini proto.
        regex_sb.append("gopher|");                 // The Gopher proto.
        regex_sb.append("http(?:s?)|");             // The HTTP proto.
        regex_sb.append("imap(?:s?)|");             // The IMAP proto.
        regex_sb.append("irc(?:[6s]?)|");           // The IRC proto.
        regex_sb.append("ip[fn]s|");                // The IPFS proto.
        regex_sb.append("ldap(?:s?)|");             // The LDAP proto.
        regex_sb.append("pop3(?:s?)|");             // The POP3 proto.
        regex_sb.append("redis(?:s?)|");            // The Redis proto.
        regex_sb.append("rsync|");                  // The Rsync proto.
        regex_sb.append("rtsp(?:[su]?)|");          // The RTSP proto.
        regex_sb.append("sftp|");                   // The SFTP proto.
        regex_sb.append("smb(?:s?)|");              // The SAMBA proto.
        regex_sb.append("smtp(?:s?)|");             // The SMTP proto.
        regex_sb.append("svn(?:(?:\\+ssh)?)|");     // The Subversion proto.
        regex_sb.append("tcp|");                    // The TCP proto.
        regex_sb.append("telnet|");                 // The Telnet proto.
        regex_sb.append("tftp|");                   // The TFTP proto.
        regex_sb.append("udp|");                    // The UDP proto.
        regex_sb.append("vnc|");                    // The VNC proto.
        regex_sb.append("ws(?:s?)");                // The Websocket proto.
        regex_sb.append(")://");                    // End scheme group.
        regex_sb.append("|www\\.)");                // Or www.
        regex_sb.append(")");                       // End first matching group.

        // Begin second matching group.
        regex_sb.append("(");

        // User name and/or password in format 'user:pass@'.
        regex_sb.append("(?:[^\\s:@]+(?::[^\\s@]*)?@)?");

        // Begin host group.
        regex_sb.append("(?:");

        // IP address (from http://www.regular-expressions.info/examples.html).
        regex_sb.append("(?:(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\.){3}(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)|");

        // Host name or domain.
        regex_sb.append("(?:(?:[a-z\\u00a1-\\uffff0-9]-*)*[a-z\\u00a1-\\uffff0-9]+)(?:(?:\\.(?:[a-z\\u00a1-\\uffff0-9]-*)*[a-z\\u00a1-\\uffff0-9]+)*(?:\\.(?:[a-z\\u00a1-\\uffff0-9]-*){1,}[a-z\\u00a1-\\uffff0-9]{1,}))?|");

        // Just path. Used in case of 'file://' scheme.
        regex_sb.append("/(?:(?:[a-z\\u00a1-\\uffff0-9]-*)*[a-z\\u00a1-\\uffff0-9]+)");

        // End host group.
        regex_sb.append(")");

        // Port number.
        regex_sb.append("(?::\\d{1,5})?");

        // Resource path with optional query string.
        regex_sb.append("(?:/[a-zA-Z0-9:@%\\-._~!$&()*+,;=?/]*)?");

        // Fragment.
        regex_sb.append("(?:#[a-zA-Z0-9:@%\\-._~!$&()*+,;=?/]*)?");

        // End second matching group.
        regex_sb.append(")");

        URL_MATCH_REGEX = Pattern.compile(
            regex_sb.toString(),
            Pattern.CASE_INSENSITIVE | Pattern.MULTILINE | Pattern.DOTALL);

        return URL_MATCH_REGEX;
    }

    private static boolean isTrailingPunctuation(char c) {
        return c == '.' || c == ',' || c == ';' || c == '!' || c == '?' ||
               c == '>' || c == '"' || c == '\'' || c == '`';
    }

    private static boolean charSequenceContains(CharSequence cs, int start, int end, char target) {
        for (int i = start; i < end; i++) {
            if (cs.charAt(i) == target) return true;
        }
        return false;
    }

    public static int[] findUrlRanges(char[] chars, int length, int[] ranges, boolean startsWithContinuation) {
        if (chars == null || length <= 0) return ranges;
        return findUrlRanges(java.nio.CharBuffer.wrap(chars, 0, length), ranges, startsWithContinuation);
    }

    public static int[] findUrlRanges(CharSequence text, int[] ranges, boolean startsWithContinuation) {
        if (ranges == null || ranges.length < 16) {
            ranges = new int[32];
        }
        int count = 0;
        int textLen = text.length();

        if (startsWithContinuation && textLen > 0) {
            int end = 0;
            while (end < textLen) {
                char c = text.charAt(end);
                if (c <= ' ' || c == '"' || c == '\'' || c == '`' || c == '<' || c == '>') {
                    break;
                }
                end++;
            }
            while (end > 0 && (isTrailingPunctuation(text.charAt(end - 1)) || text.charAt(end - 1) == ')' || text.charAt(end - 1) == ']')) {
                end--;
            }
            if (end > 0) {
                ranges[count++] = 0;
                ranges[count++] = end;
            }
        }

        Matcher matcher = getUrlMatchRegex().matcher(text);
        while (matcher.find()) {
            int start = matcher.start(1);
            int end = matcher.end();
            while (end > start && isTrailingPunctuation(text.charAt(end - 1))) {
                end--;
            }
            if (end > start && text.charAt(end - 1) == ')' && !charSequenceContains(text, start, end, '(')) {
                end--;
            }
            if (end > start && text.charAt(end - 1) == ']' && !charSequenceContains(text, start, end, '[')) {
                end--;
            }
            if (end > start) {
                if (count > 0 && start <= ranges[count - 1]) {
                    ranges[count - 1] = Math.max(ranges[count - 1], end);
                } else {
                    if (count + 2 > ranges.length) {
                        ranges = Arrays.copyOf(ranges, ranges.length * 2);
                    }
                    ranges[count++] = start;
                    ranges[count++] = end;
                }
            }
        }

        if (count < ranges.length) {
            ranges[count] = -1;
        }
        return ranges;
    }

    public static LinkedHashSet<CharSequence> extractUrls(String text) {
        LinkedHashSet<CharSequence> urlSet = new LinkedHashSet<>();
        if (text == null || text.isEmpty()) return urlSet;
        Matcher matcher = getUrlMatchRegex().matcher(text);

        while (matcher.find()) {
            int matchStart = matcher.start(1);
            int matchEnd = matcher.end();
            while (matchEnd > matchStart) {
                char last = text.charAt(matchEnd - 1);
                if (last == '.' || last == ',' || last == ';' ||
                    last == '!' || last == '?' || last == '>') {
                    matchEnd--;
                } else {
                    break;
                }
            }
            if (matchEnd > matchStart && text.charAt(matchEnd - 1) == ')' && text.indexOf('(', matchStart) < 0) {
                // Only check '(' before matchEnd
                matchEnd--;
            } else if (matchEnd > matchStart && text.charAt(matchEnd - 1) == ')') {
                int openIdx = text.indexOf('(', matchStart);
                if (openIdx < 0 || openIdx >= matchEnd) {
                    matchEnd--;
                }
            }
            if (matchEnd > matchStart && text.charAt(matchEnd - 1) == ']') {
                int openIdx = text.indexOf('[', matchStart);
                if (openIdx < 0 || openIdx >= matchEnd) {
                    matchEnd--;
                }
            }
            if (matchEnd > matchStart) {
                char last = text.charAt(matchEnd - 1);
                if (last == '"' || last == '\'' || last == '`') {
                    matchEnd--;
                }
            }
            if (matchEnd > matchStart) {
                urlSet.add(text.substring(matchStart, matchEnd));
            }
        }

        return urlSet;
    }

}

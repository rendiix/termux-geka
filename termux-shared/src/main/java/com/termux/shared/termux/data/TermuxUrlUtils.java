package com.termux.shared.termux.data;

import com.termux.terminal.TerminalUrlUtils;

import java.util.LinkedHashSet;
import java.util.regex.Pattern;

public class TermuxUrlUtils {

    public static Pattern getUrlMatchRegex() {
        return TerminalUrlUtils.getUrlMatchRegex();
    }

    public static LinkedHashSet<CharSequence> extractUrls(String text) {
        return TerminalUrlUtils.extractUrls(text);
    }

}

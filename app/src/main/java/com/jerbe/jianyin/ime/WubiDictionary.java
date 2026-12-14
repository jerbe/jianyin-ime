package com.jerbe.jianyin.ime;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class WubiDictionary {
    static final int MAX_CODE_LENGTH = 4;
    private final String table;

    WubiDictionary(InputStream source) throws IOException {
        try (source) {
            table = new String(source.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    List<String> lookup(String input) {
        if (input == null || input.isEmpty() || input.length() > MAX_CODE_LENGTH) return List.of();
        String code = input.toLowerCase(Locale.ROOT);
        int low = 0, high = table.length();
        while (low < high) {
            int middle = (low + high) >>> 1;
            int start = table.lastIndexOf('\n', middle - 1) + 1;
            int tab = table.indexOf('\t', start);
            int end = table.indexOf('\n', middle);
            if (end < 0) end = table.length();
            if (tab < 0 || tab >= end) throw new IllegalStateException("Malformed Wubi table");
            int order = table.substring(start, tab).compareTo(code);
            if (order < 0) low = end + 1;
            else if (order > 0) high = start;
            else {
                List<String> words = new ArrayList<>();
                Collections.addAll(words, table.substring(tab + 1, end).split("\t"));
                return words;
            }
        }
        return List.of();
    }
}

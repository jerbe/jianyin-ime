package com.jerbe.jianyin.ime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class EnglishDictionary {
    private final Map<String, List<String>> prefixes = new HashMap<>();

    EnglishDictionary(BaseDictionary base) {
        for (String word : base.english()) {
            for (int i = 1; i < word.length(); i++) {
                List<String> options = prefixes.computeIfAbsent(word.substring(0, i), k -> new ArrayList<>(2));
                if (options.size() < 12 && !options.contains(word)) options.add(word);
            }
        }
    }

    List<String> lookup(String typed, boolean caps) {
        if (typed.isEmpty()) return List.of();
        List<String> result = new ArrayList<>();
        result.add(typed);
        String key = typed.toLowerCase(Locale.ROOT);
        boolean upper = caps || typed.length() > 1 && typed.equals(typed.toUpperCase(Locale.ROOT));
        for (String word : prefixes.getOrDefault(key, List.of())) {
            String tail = word.substring(typed.length());
            result.add(typed + (upper ? tail.toUpperCase(Locale.ROOT) : tail));
        }
        return result;
    }
}

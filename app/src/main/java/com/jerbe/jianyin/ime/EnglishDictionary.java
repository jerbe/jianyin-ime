package com.jerbe.jianyin.ime;

import com.jerbe.jianyin.AndroidCompat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class EnglishDictionary {
    private final Map<String, List<String>> prefixes = new HashMap<>();
    private final Map<String, Integer> rank = new HashMap<>();
    private final SpellingCorrection corrections;

    EnglishDictionary(BaseDictionary base) {
        for (String word : base.english()) {
            rank.putIfAbsent(word, rank.size());
            for (int i = 1; i < word.length(); i++) {
                List<String> options = prefixes.computeIfAbsent(word.substring(0, i), k -> new ArrayList<>(2));
                if (options.size() < 12 && !options.contains(word)) options.add(word);
            }
        }
        corrections = new SpellingCorrection(rank.keySet());
    }

    List<String> lookup(String typed, boolean caps) {
        return lookup(typed, caps, true);
    }

    List<String> lookup(String typed, boolean caps, boolean correct) {
        if (typed.isEmpty()) return AndroidCompat.list();
        List<String> result = new ArrayList<>();
        result.add(typed);
        String key = typed.toLowerCase(Locale.ROOT);
        boolean upper = caps || typed.length() > 1 && typed.equals(typed.toUpperCase(Locale.ROOT));
        for (String word : prefixes.getOrDefault(key, AndroidCompat.list())) {
            String tail = word.substring(typed.length());
            result.add(typed + (upper ? tail.toUpperCase(Locale.ROOT) : tail));
        }
        if (correct && !rank.containsKey(key) && SpellingCorrection.eligible(key, false)) {
            var matches = corrections.find(key);
            matches.sort(Comparator.comparingInt(SpellingCorrection.Match::cost)
                    .thenComparingInt(match -> rank.get(match.code())));
            int position = Math.min(result.size(), 2);
            int added = 0;
            for (var match : matches) {
                String word = match.code();
                if (word.startsWith(key) || prefixes.containsKey(key) && match.cost() > SpellingCorrection.REPEAT) continue;
                if (upper) word = word.toUpperCase(Locale.ROOT);
                else if (Character.isUpperCase(typed.charAt(0))) {
                    word = Character.toUpperCase(word.charAt(0)) + word.substring(1);
                }
                result.add(position++, word);
                if (++added == 3) break;
            }
        }
        return result;
    }
}

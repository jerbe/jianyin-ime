package com.jerbe.jianyin.ime;

import com.jerbe.jianyin.AndroidCompat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class WubiDictionary {
    static final int MAX_CODE_LENGTH = 4;
    private final Map<String, Set<String>> entries = new LinkedHashMap<>();
    private final Set<String> exact;
    private final Map<String, String> codes = new LinkedHashMap<>();

    WubiDictionary(BaseDictionary base) {
        for (BaseDictionary.Entry row : base.wubi()) {
            codes.putIfAbsent(row.word(), row.code());
            entries.computeIfAbsent(row.code(), k -> new LinkedHashSet<>()).add(row.word());
        }
        exact = AndroidCompat.copySet(entries.keySet());
        Map<String, Set<String>> prefixes = new LinkedHashMap<>();
        entries.forEach((code, words) -> {
            for (int i = 1; i < code.length(); i++) {
                prefixes.computeIfAbsent(code.substring(0, i), k -> new LinkedHashSet<>()).addAll(words);
            }
        });
        prefixes.forEach((code, words) -> entries.computeIfAbsent(code, k -> new LinkedHashSet<>()).addAll(words));
    }

    String codeFor(String word) {
        return codes.get(word);
    }

    List<String> lookup(String input) {
        if (input == null || input.isEmpty() || input.length() > MAX_CODE_LENGTH) return AndroidCompat.list();
        return new ArrayList<>(entries.getOrDefault(input.toLowerCase(Locale.ROOT), AndroidCompat.set()));
    }

    List<String> merge(String code, List<String> base, List<PinyinDictionary.Word> extra) {
        Set<String> result = new LinkedHashSet<>();
        if (!base.isEmpty() && exact.contains(code)) result.add(base.get(0));
        for (PinyinDictionary.Word word : extra) if (word.pinyin.equals(code)) result.add(word.text);
        result.addAll(base);
        for (PinyinDictionary.Word word : extra) {
            if (result.size() >= 48) break;
            result.add(word.text);
        }
        return new ArrayList<>(result);
    }
}

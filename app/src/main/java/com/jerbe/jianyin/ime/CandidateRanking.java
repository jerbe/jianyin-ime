package com.jerbe.jianyin.ime;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class CandidateRanking {
    private static final int MAX_WORDS = 16;
    private record Usage(String word, int count) {}

    private CandidateRanking() {}

    private static int count(String line, int split) {
        if (split <= 0 || split == line.length() - 1) return 0;
        try {
            return Integer.parseInt(line, 0, split, 10);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    static String leastFrequentCode(Map<String, ?> records) {
        String weakest = null;
        int minimum = Integer.MAX_VALUE;
        for (Map.Entry<String, ?> entry : records.entrySet()) {
            if (!(entry.getValue() instanceof String saved)) return entry.getKey();
            int highest = count(saved, saved.indexOf(':'));
            if (highest <= 1) return entry.getKey();
            if (highest <= minimum) {
                minimum = highest;
                weakest = entry.getKey();
            }
        }
        return weakest;
    }

    private static List<Usage> decode(String saved) {
        List<Usage> usage = new ArrayList<>();
        if (saved == null) return usage;
        for (String line : saved.split("\n")) {
            int split = line.indexOf(':');
            int count = count(line, split);
            if (count > 0) usage.add(new Usage(line.substring(split + 1), count));
            if (usage.size() == MAX_WORDS) break;
        }
        return usage;
    }

    static String increment(String saved, String word) {
        List<Usage> usage = decode(saved);
        int count = 1;
        for (int i = 0; i < usage.size(); i++) {
            if (usage.get(i).word.equals(word)) {
                count = Math.min(usage.remove(i).count, Integer.MAX_VALUE - 1) + 1;
                break;
            }
        }
        if (usage.size() == MAX_WORDS) usage.remove(MAX_WORDS - 1);
        int index = 0;
        while (index < usage.size() && usage.get(index).count > count) index++;
        usage.add(index, new Usage(word, count));
        StringBuilder result = new StringBuilder();
        for (Usage item : usage) {
            if (result.length() > 0) result.append('\n');
            result.append(item.count).append(':').append(item.word);
        }
        return result.toString();
    }

    static List<String> rank(List<String> choices, String recent, String frequencies) {
        if (choices.size() < 2 || (frequencies == null && recent == null)) return choices;
        List<String> ranked = new ArrayList<>(choices);
        if (recent != null && ranked.remove(recent)) ranked.add(0, recent);
        if (frequencies != null) {
            int index = 0;
            for (Usage item : decode(frequencies)) {
                if (ranked.remove(item.word)) ranked.add(index++, item.word);
            }
        }
        return ranked;
    }
}

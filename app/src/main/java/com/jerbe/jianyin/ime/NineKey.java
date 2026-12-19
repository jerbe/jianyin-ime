package com.jerbe.jianyin.ime;

import com.jerbe.jianyin.AndroidCompat;

import java.util.LinkedHashSet;
import java.util.List;

final class NineKey {
    static final String PUNCTUATION = ".,?!";
    private static final String[] GROUPS = {"", "", "abc", "def", "ghi", "jkl", "mno", "pqrs", "tuv", "wxyz"};

    private NineKey() {}

    static String letters(int digit) {
        return GROUPS[digit];
    }

    static final class MultiTap {
        private int previous = -1, index;
        private long lastTime;
        private boolean upper;

        void reset() {
            previous = -1;
        }

        private String options(int digit) {
            return digit == 1 ? PUNCTUATION : letters(digit);
        }

        private String selected() {
            char letter = options(previous).charAt(index);
            return String.valueOf(upper ? Character.toUpperCase(letter) : letter);
        }

        private boolean cycles(int digit, long now) {
            return previous == digit && now - lastTime < 800;
        }

        String replaceable(int digit, long now) {
            return cycles(digit, now) ? selected() : "";
        }

        String type(String draft, int digit, boolean shift, long now) {
            if (digit == 0) {
                reset();
                return draft + "0";
            }
            if (!draft.isEmpty() && cycles(digit, now)) {
                draft = draft.substring(0, draft.length() - 1);
                index = (index + 1) % options(digit).length();
            } else {
                index = 0;
                upper = shift;
            }
            previous = digit;
            lastTime = now;
            return draft + selected();
        }
    }

    static boolean numeric(String input) {
        return !input.isEmpty() && (input.charAt(0) == '0' || input.charAt(0) == '1');
    }

    static String append(String input, int digit) {
        if (input.isEmpty() || numeric(input)) return input + digit;
        char last = input.charAt(input.length() - 1);
        if (digit == 1) return last == '\'' ? input : input + "'";
        if (Character.isLetter(last)) return input + "'" + digit;
        return input + digit;
    }

    static String backspace(String input) {
        int end = input.length() - 1;
        if (Character.isLetter(input.charAt(end))) {
            int start = input.lastIndexOf('\'') + 1;
            return input.substring(0, start) + PinyinDictionary.encode(input.substring(start));
        }
        if (end >= 2 && input.charAt(end - 1) == '\'' && Character.isLetter(input.charAt(end - 2))) end--;
        return input.substring(0, end);
    }

    static int lockedLength(String input) {
        int end = 0;
        while (end < input.length() && (Character.isLetter(input.charAt(end)) || input.charAt(end) == '\'')) end++;
        return end > 0 && input.charAt(end - 1) == '\'' ? end - 1 : end;
    }

    record Rail(int offset, List<String> options) {
        String choose(String input, String option) {
            String rest = input.substring(offset + option.length());
            rest = PinyinDictionary.encode(rest);
            return input.substring(0, offset) + option + (rest.isEmpty() || rest.startsWith("'") ? "" : "'") + rest;
        }
    }

    static Rail rail(String input) {
        if (numeric(input)) return new Rail(0, AndroidCompat.list(input.substring(0, 1)));
        int locked = lockedLength(input);
        int start = 0;
        if (locked > 0) {
            start = locked + 1 < input.length() ? locked + 1 : input.lastIndexOf('\'', locked - 1) + 1;
        }
        int end = start;
        while (end < input.length() && input.charAt(end) != '\'' && input.charAt(end) != '0') end++;
        if (end == start) return new Rail(start, AndroidCompat.list("0"));
        String digits = PinyinDictionary.encode(input.substring(start, end));
        char first = digits.charAt(0);
        String group = letters(first - '0');
        List<String> options = PinyinDictionary.spellings(digits);
        for (int i = 0; i < group.length(); i++) {
            String letter = group.substring(i, i + 1);
            if (!options.contains(letter)) options.add(letter);
        }
        for (int i = 0; i < group.length(); i++) options.add(String.valueOf(Character.toUpperCase(group.charAt(i))));
        options.add(String.valueOf(first));
        return new Rail(start, options);
    }

    static PinyinDictionary.Result withZero(String input) {
        StringBuilder shown = new StringBuilder(), text = new StringBuilder();
        LinkedHashSet<String> alternatives = new LinkedHashSet<>();
        for (String part : input.split("0", -1)) {
            if (shown.length() > 0) {
                if (alternatives.isEmpty()) alternatives.add(text.toString());
                if (shown.charAt(shown.length() - 1) != '\'') shown.append('\'');
                shown.append('0');
                text.append('0');
            }
            if (part.isEmpty()) continue;
            PinyinDictionary.Result result = PinyinDictionary.lookup(part, true, new PinyinDictionary.Decoder(), false);
            if (shown.length() > 0) shown.append('\'');
            else alternatives.addAll(result.choices);
            shown.append(result.spelling);
            text.append(result.choices.isEmpty() ? part : result.choices.get(0));
        }
        LinkedHashSet<String> choices = new LinkedHashSet<>();
        choices.add(text.toString());
        choices.addAll(alternatives);
        return new PinyinDictionary.Result(shown.toString(), choices);
    }
}

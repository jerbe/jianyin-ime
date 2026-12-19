package com.jerbe.jianyin.ime;

import com.jerbe.jianyin.AndroidCompat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

final class SpellingCorrection {
    private static final String ROWS = "qwertyuiopasdfghjkl zxcvbnm";
    private static final int MAX_LENGTH = 20;
    static final int TRANSPOSE = 16;
    static final int REPEAT = 24;
    private final Map<Integer, List<String>> starts = new HashMap<>(), ends = new HashMap<>();

    record Match(String code, int cost) {}

    SpellingCorrection(Iterable<String> codes) {
        for (String code : codes) {
            int n = code.length();
            if (n < 2 || n > MAX_LENGTH + 1 || code.indexOf('\'') >= 0) continue;
            starts.computeIfAbsent(bucket(n, code.charAt(0)), k -> new ArrayList<>()).add(code);
            ends.computeIfAbsent(bucket(n, code.charAt(n - 1)), k -> new ArrayList<>()).add(code);
        }
    }

    private static int bucket(int length, char letter) {
        return length * 128 + letter;
    }

    static boolean eligible(String input, boolean digits) {
        if (input.length() < (digits ? 4 : 3) || input.length() > MAX_LENGTH) return false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (digits ? c < '2' || c > '9' : c < 'a' || c > 'z') return false;
        }
        return true;
    }

    static String[] lookupKeys(String input, boolean digits) {
        if (input.length() < 4 || !eligible(input, digits)) return new String[0];
        var keys = new LinkedHashSet<String>();
        for (int i = 0; i < input.length(); i++) {
            String left = input.substring(0, i), right = input.substring(i + 1);
            char typed = input.charAt(i);
            if (!right.isEmpty()) keys.add(left + right.charAt(0) + typed + right.substring(1));
            keys.add(left + right);
            for (char c = digits ? '2' : 'a'; c <= (digits ? '9' : 'z'); c++) {
                if (adjacent(typed, c)) keys.add(left + c + right);
                keys.add(left + c + typed + right);
            }
        }
        keys.remove(input);
        return keys.toArray(new String[0]);
    }

    List<Match> find(String input) {
        int n = input.length();
        if (n < 3 || n > MAX_LENGTH) return AndroidCompat.list();
        char first = input.charAt(0), last = input.charAt(n - 1);
        List<Match> matches = new ArrayList<>();
        for (int length = n - 1; length <= n + 1; length++) {
            for (String code : starts.getOrDefault(bucket(length, first), AndroidCompat.list())) {
                add(matches, input, code);
            }
            for (String code : ends.getOrDefault(bucket(length, last), AndroidCompat.list())) {
                if (code.charAt(0) != first) add(matches, input, code);
            }
        }
        return matches;
    }

    private static void add(List<Match> matches, String input, String code) {
        int cost = cost(input, code);
        if (cost > 0) matches.add(new Match(code, cost));
    }

    static int cost(String input, String code) {
        int n = input.length(), m = code.length();
        if (Math.abs(n - m) > 1) return 0;
        int i = 0;
        while (i < Math.min(n, m) && input.charAt(i) == code.charAt(i)) i++;
        if (n != m) {
            String longer = n > m ? input : code, shorter = n > m ? code : input;
            if (!longer.regionMatches(i + 1, shorter, i, shorter.length() - i)) return 0;
            if (i > 0 && longer.charAt(i - 1) == longer.charAt(i)) return REPEAT;
            if (i == n) return 0;
            return i == 0 ? 48 : 36;
        }
        if (i == n) return 0;
        char a = input.charAt(i), b = code.charAt(i);
        if (i + 1 < n && a == code.charAt(i + 1) && b == input.charAt(i + 1)
                && code.regionMatches(i + 2, input, i + 2, n - i - 2)) return TRANSPOSE;
        if (!code.regionMatches(i + 1, input, i + 1, n - i - 1)) return 0;
        if (adjacent(a, b)) return i == 0 ? 44 : 32;
        return n < 4 ? 0 : 60;
    }

    private static boolean adjacent(char a, char b) {
        if (Character.isDigit(a)) {
            int x = a - '1', y = b - '1';
            return Math.abs(x / 3 - y / 3) <= 1 && Math.abs(x % 3 - y % 3) <= 1;
        }
        int x = ROWS.indexOf(a), y = ROWS.indexOf(b);
        if (x < 0 || y < 0) return false;
        int r = x / 10, s = y / 10;
        return Math.abs(r - s) <= 1 && Math.abs(2 * (x % 10 - y % 10) + r - s) <= 2;
    }
}

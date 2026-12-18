package com.jerbe.jianyin.ime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class PinyinDictionary {
    static final int MAX_CODE_LENGTH = 64;
    private static final int LIMIT = 48;
    private static final int SINGLE_PREVIEW = 6;
    private static final int ALTERNATIVE_PREVIEW = 3;
    private static final int PREFIX_LENGTH = 4;
    private static final int BEAM_SIZE = 8;
    private static final String DIGITS = "22233344455566677778889999";
    private static volatile Index active = new Index();

    private PinyinDictionary() {}

    static String encode(String text) {
        StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            result.append(ch >= 'a' && ch <= 'z' ? DIGITS.charAt(ch - 'a') : ch);
        }
        return result.toString();
    }

    static String spellingCode(String spelling, boolean nineKey) {
        String letters = spelling.replace("'", "");
        return nineKey ? encode(letters) : letters;
    }

    static final class Word {
        final String pinyin, letters, text;
        final int score;

        Word(String pinyin, String text, int score) {
            this.pinyin = pinyin;
            this.letters = pinyin.replace("'", "");
            this.text = text;
            this.score = score;
        }
    }

    private static final class Index {
        final Map<String, List<Word>> words = new HashMap<>();
        final Map<String, List<Word>> initials = new HashMap<>();
        final Map<String, List<Word>> prefixes = new HashMap<>();
        final Map<String, List<String>> continuations = new HashMap<>();
        final Map<String, List<String>> syllables = new HashMap<>();
        SpellingCorrection corrections;
        int longestSyllable;
        int longest;

        final Map<String, List<String>> associations = new HashMap<>();

        void addSyllable(String syllable) {
            List<String> values = syllables.computeIfAbsent(encode(syllable), key -> new ArrayList<>());
            if (!values.contains(syllable)) values.add(syllable);
            longestSyllable = Math.max(longestSyllable, syllable.length());
        }

        void add(Word word) {
            String key = word.letters;
            longest = Math.max(longest, key.length());
            String digits = encode(key);
            put(words, key, word, Integer.MAX_VALUE);
            put(words, digits, word, 128);
            if (word.pinyin.contains("'")) {
                String abbreviation = initialsOf(word.pinyin, false);
                put(initials, abbreviation, word, LIMIT);
                put(initials, encode(abbreviation), word, LIMIT);
                String start = word.text.substring(0, 1);
                List<String> suffixes = continuations.computeIfAbsent(start, k -> new ArrayList<>(4));
                if (suffixes.size() < 16) suffixes.add(word.text.substring(1));
            }
            int end = Math.min(key.length() - 1, PREFIX_LENGTH);
            for (int i = 1; i <= end; i++) {
                int limit = i == PREFIX_LENGTH ? Integer.MAX_VALUE : LIMIT;
                put(prefixes, key.substring(0, i), word, limit);
                put(prefixes, digits.substring(0, i), word, limit);
            }
        }

        void put(Map<String, List<Word>> map, String key, Word word, int limit) {
            List<Word> bucket = map.computeIfAbsent(key, k -> new ArrayList<>(2));
            if (bucket.size() >= limit && bucket.get(limit - 1).score >= word.score) return;
            int i = bucket.size();
            while (i > 0 && bucket.get(i - 1).score < word.score) i--;
            bucket.add(i, word);
            if (bucket.size() > limit) bucket.remove(limit);
        }
    }

    static void load(BaseDictionary base) {
        Index next = new Index();
        for (BaseDictionary.Entry row : base.pinyin()) {
            String key = row.code();
            next.add(new Word(key, row.word(), row.weight()));
            if (row.word().length() == 1) next.addSyllable(key);
        }
        next.associations.putAll(base.associations());
        next.syllables.values().forEach(Collections::sort);
        next.corrections = new SpellingCorrection(next.words.keySet());
        active = next;
    }

    public static List<String> spellings(String digits) {
        List<String> result = new ArrayList<>();
        if (digits == null || digits.isEmpty()) return result;
        Index index = active;
        for (int i = Math.min(digits.length(), index.longestSyllable); i > 0; i--) {
            List<String> options = index.syllables.get(digits.substring(0, i));
            if (options != null) result.addAll(options);
        }
        return result;
    }

    static int firstSyllableLimit(String input) {
        int stop = input.indexOf('\'');
        return Math.min(stop < 0 ? input.length() : stop, 6);
    }

    static Map<String, String> singleCharacters(String input, boolean nineKey, List<Word> extra) {
        Map<String, String> result = new LinkedHashMap<>();
        Index index = active;
        int limit = firstSyllableLimit(input);
        if (limit == 0) return result;
        String first = input.substring(0, limit);
        boolean digits = nineKey && Character.isDigit(first.charAt(0));
        boolean locked = nineKey && !digits;
        for (int length = limit; length > 0; length--) {
            String key = first.substring(0, length);
            int next = length + (input.startsWith("'", length) ? 1 : 0);
            String rest = input.substring(next);
            for (Word word : index.words.getOrDefault(key, List.of())) {
                if (word.text.codePointCount(0, word.text.length()) == 1) result.putIfAbsent(word.text, rest);
            }
            for (Word word : extra) {
                if (word.letters.length() == length && word.text.codePointCount(0, word.text.length()) == 1
                        && key.equals(digits ? encode(word.letters) : word.letters)) result.putIfAbsent(word.text, rest);
            }
            if (locked) break;
        }
        if (result.isEmpty()) {
            String rest = input.substring(input.startsWith("'", 1) ? 2 : 1);
            for (Word word : index.prefixes.getOrDefault(input.substring(0, 1), List.of())) {
                if (word.text.codePointCount(0, word.text.length()) == 1) result.putIfAbsent(word.text, rest);
            }
        }
        return result;
    }

    public static List<String> associations(String committed) {
        if (committed == null || committed.isEmpty()) return Collections.emptyList();
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (int i = Math.max(0, committed.length() - 5); i < committed.length(); i++) {
            List<String> next = active.associations.get(committed.substring(i));
            if (next != null) result.addAll(next);
        }
        List<String> extra = active.continuations.get(committed.substring(committed.length() - 1));
        if (extra != null) result.addAll(extra);
        return new ArrayList<>(result);
    }

    /** Typed letters lock T9 choices. A separator must coincide with a real syllable boundary. */
    private static boolean matches(Word word, String raw, boolean[] split, int start, int end) {
        int offset = 0;
        for (int i = start; i < end; i++) {
            boolean boundary = word.pinyin.charAt(offset) == '\'';
            if (boundary) offset++;
            if (i != start && split[i] && !boundary) return false;
            char ch = raw.charAt(i);
            char letter = word.pinyin.charAt(offset);
            if (!matchesLetter(ch, letter)) return false;
            offset++;
        }
        return true;
    }

    private static boolean matchesLetter(char typed, char letter) {
        return typed == letter || (typed >= '2' && typed <= '9' && typed == DIGITS.charAt(letter - 'a'));
    }

    static boolean allowInitials(String input, boolean nineKey) {
        if (input.length() < 2 || input.endsWith("'")) return false;
        if (!nineKey) return input.indexOf('\'') < 0;
        for (int i = 1; i < input.length(); i++) {
            if (Character.isLetter(input.charAt(i - 1)) && Character.isLetter(input.charAt(i))) return false;
        }
        return true;
    }

    private static boolean matchesInitials(Word word, String raw) {
        int pos = 0;
        for (int i = 0; i < word.pinyin.length(); i++) {
            if (i > 0 && word.pinyin.charAt(i - 1) != '\'') continue;
            if (pos == raw.length() || !matchesLetter(raw.charAt(pos++), word.pinyin.charAt(i))) return false;
        }
        return pos == raw.length();
    }

    private static Map<String, String> interleave(Map<String, String> primary, Map<String, String> alternatives,
                                                  int leading) {
        if (alternatives.isEmpty()) return primary;
        if (primary.size() <= leading) {
            alternatives.forEach(primary::putIfAbsent);
            return primary;
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (var entry : primary.entrySet()) {
            result.put(entry.getKey(), entry.getValue());
            if (result.size() == leading) break;
        }
        for (var entry : alternatives.entrySet()) {
            result.putIfAbsent(entry.getKey(), entry.getValue());
            if (result.size() == leading + ALTERNATIVE_PREVIEW) break;
        }
        result.putAll(primary);
        alternatives.forEach(result::putIfAbsent);
        return result;
    }

    private static final class Code {
        final String raw, key, suffix;
        final boolean[] split;
        final boolean nineKey, digits, initials;
        int exactCount;

        Code(String typed, boolean nineKey) {
            this.nineKey = nineKey;
            raw = typed.replace("'", "");
            split = new boolean[raw.length() + 1];
            boolean numeric = false;
            for (int i = 0, position = 0; i < typed.length(); i++) {
                char ch = typed.charAt(i);
                if (ch == '\'') split[position] = true;
                else {
                    numeric |= ch >= '2' && ch <= '9';
                    position++;
                }
            }
            digits = nineKey && numeric;
            key = digits ? encode(raw) : raw;
            suffix = split[raw.length()] ? "'" : "";
            initials = allowInitials(typed, nineKey);
        }

        Map<String, String> candidates(Index index, List<Word> extra) {
            Map<String, String> full = new LinkedHashMap<>();
            Map<String, String> singles = new LinkedHashMap<>();
            int length = raw.length();
            for (Word word : index.words.getOrDefault(key, List.of())) {
                if (!matches(word, raw, split, 0, length)) continue;
                if (singleSyllable(word)) singles.putIfAbsent(word.text, word.pinyin + suffix);
                else if (extra.isEmpty() || full.isEmpty()) full.putIfAbsent(word.text, word.pinyin + suffix);
            }
            for (Word word : extra) {
                if (word.letters.length() != length || !matches(word, raw, split, 0, length)) continue;
                (singleSyllable(word) ? singles : full).putIfAbsent(word.text, word.pinyin + suffix);
            }
            exactCount = singles.size() + full.size();
            Map<String, String> abbreviated = abbreviations(index, extra);
            if (digits) return interleave(full, abbreviated, 1);
            abbreviated.forEach(full::putIfAbsent);
            return singles.isEmpty() ? full : interleave(singles, full, SINGLE_PREVIEW);
        }

        void addCompletions(Map<String, String> result, List<Word> extra, String input) {
            if (!suffix.isEmpty() || result.size() >= 8) return;
            List<Word> partial = new ArrayList<>();
            for (Word word : extra) {
                if (word.letters.length() > raw.length() && matches(word, raw, split, 0, raw.length())) partial.add(word);
            }
            partial.sort(Comparator.comparingInt((Word w) -> w.score).reversed());
            for (Word word : partial) {
                if (result.size() >= 8) break;
                result.putIfAbsent(word.text, input);
            }
        }

        List<Path> corrections(List<Word> extra) {
            List<Path> suggestions = new ArrayList<>();
            Path start = new Path("", "", 0);
            for (Word word : extra) {
                String letters = digits ? encode(word.letters) : word.letters;
                if (letters.startsWith(key)) continue;
                int cost = SpellingCorrection.cost(key, letters);
                if (cost > 0) start.extend(suggestions, word, 225 - word.score + cost, 0);
            }
            return suggestions;
        }

        private boolean singleSyllable(Word word) {
            return !digits && word.pinyin.indexOf('\'') < 0 && word.text.codePointCount(0, word.text.length()) == 1;
        }

        private Map<String, String> abbreviations(Index index, List<Word> extra) {
            if (!initials) return Map.of();
            Map<String, String> result = new LinkedHashMap<>();
            for (Word word : index.initials.getOrDefault(key, List.of())) addInitials(result, word);
            for (Word word : extra) addInitials(result, word);
            return result;
        }

        private void addInitials(Map<String, String> result, Word word) {
            if (matchesInitials(word, raw)) result.putIfAbsent(word.text, nineKey ? initialsOf(word.pinyin, true) : raw);
        }
    }

    private static final class Path {
        final String text, pinyin;
        final int score;
        Path(String text, String pinyin, int score) {
            this.text = text;
            this.pinyin = pinyin;
            this.score = score;
        }

        void extend(List<Path> dest, Word word, int cost, int missing) {
            int nextScore = score - cost;
            if (dest.size() == BEAM_SIZE && nextScore <= dest.get(BEAM_SIZE - 1).score) return;
            String nextText = text + word.text;
            int pos = 0;
            for (int i = 0; i < dest.size(); i++) {
                Path other = dest.get(i);
                if (other.text.equals(nextText)) {
                    if (other.score >= nextScore) return;
                    dest.remove(i);
                    break;
                }
                if (other.score >= nextScore) pos++;
            }
            String ending = word.pinyin.substring(0, word.pinyin.length() - missing);
            dest.add(pos, new Path(nextText, pinyin.isEmpty() ? ending : pinyin + "'" + ending, nextScore));
            if (dest.size() > BEAM_SIZE) dest.remove(BEAM_SIZE);
        }
    }

    public static final class Result {
        public final String spelling;
        public final List<String> choices;
        private final Map<String, String> spellings;

        Result(String spelling, Set<String> choices) {
            this.spelling = spelling;
            this.choices = new ArrayList<>(choices);
            this.spellings = Map.of();
        }

        private Result(String fallback, Map<String, String> spellings) {
            this.spellings = spellings;
            choices = new ArrayList<>(spellings.keySet());
            spelling = choices.isEmpty() ? fallback : spellings.get(choices.get(0));
        }

        String spellingFor(String word) {
            return spellings.getOrDefault(word, spelling);
        }

        private void addTo(Map<String, String> target, int limit) {
            for (int i = 0; i < Math.min(choices.size(), limit); i++) {
                String word = choices.get(i);
                target.putIfAbsent(word, spellingFor(word));
            }
        }
    }

    static final class Decoder {
        private final List<List<Path>> paths = new ArrayList<>();
        private Index dictionary;
        private String previous = "";
        private boolean digits;

        private void prepare(Index index, String typed, int length, boolean encoded) {
            if (dictionary != index || digits != encoded
                    || (!typed.startsWith(previous) && !previous.startsWith(typed))) {
                paths.clear();
                paths.add(List.of(new Path("", "", 0)));
            } else if (paths.size() > length + 1) {
                paths.subList(length + 1, paths.size()).clear();
            }
            dictionary = index;
            previous = typed;
            digits = encoded;
        }

        private void decode(String key, String raw, boolean[] split) {
            for (int end = paths.size(); end <= key.length(); end++) {
                List<Path> dest = new ArrayList<>(BEAM_SIZE + 1);
                for (int start = Math.max(0, end - dictionary.longest); start < end; start++) {
                    List<Path> heads = paths.get(start);
                    if (heads.isEmpty()) continue;
                    List<Word> options = dictionary.words.get(key.substring(start, end));
                    if (options == null) continue;
                    int rank = 0;
                    for (Word word : options) {
                        if (!matches(word, raw, split, start, end)) continue;
                        int cost = 225 - word.score + rank * 12;
                        for (Path head : heads) head.extend(dest, word, cost, 0);
                        if (++rank >= 6) break;
                    }
                }
                paths.add(dest);
            }
        }

        private void correct(String input, boolean nineKey, List<Path> complete, boolean prefixMatch) {
            if (dictionary.corrections == null || !SpellingCorrection.eligible(input, nineKey)) return;
            List<Path> target = prefixMatch ? new ArrayList<>() : complete;
            int lastStart = prefixMatch ? 0 : input.length() - (nineKey ? 4 : 3);
            for (int start = 0; start <= lastStart; start++) {
                if (paths.get(start).isEmpty()) continue;
                Path head = paths.get(start).get(0);
                String tail = input.substring(start);
                if (dictionary.words.containsKey(tail)) continue;
                for (var match : dictionary.corrections.find(tail)) {
                    if (prefixMatch && match.cost() > SpellingCorrection.REPEAT) continue;
                    List<Word> words = dictionary.words.get(match.code());
                    for (int i = 0; i < Math.min(3, words.size()); i++) {
                        Word word = words.get(i);
                        head.extend(target, word, 225 - word.score + match.cost() + 12 * i, 0);
                    }
                }
            }
            if (prefixMatch && !complete.isEmpty()) complete.addAll(1, target);
        }
    }

    public static Result lookup(String input, boolean nineKey) {
        return lookup(input, nineKey, new Decoder());
    }

    static Result merge(String input, boolean nineKey, Result base, List<Word> extra) {
        return merge(input, nineKey, base, extra, true);
    }

    static Result merge(String input, boolean nineKey, Result base, List<Word> extra, boolean correct) {
        Code code = new Code(input, nineKey);
        Index index = active;
        Map<String, String> result = code.candidates(index, extra);
        List<Path> suggestions = correct && result.isEmpty() && SpellingCorrection.eligible(input, nineKey)
                ? code.corrections(extra) : List.of();
        if (!suggestions.isEmpty()) {
            String previous = spellingCode(base.spelling, nineKey);
            String proposed = spellingCode(suggestions.get(0).pinyin, nineKey);
            if (!input.equals(previous) && !index.words.containsKey(previous)
                    && SpellingCorrection.cost(input, proposed) <= SpellingCorrection.REPEAT) {
                result.put(suggestions.get(0).text, suggestions.get(0).pinyin);
            }
        }
        base.addTo(result, 1);
        code.addCompletions(result, extra, input);
        for (Path path : suggestions) {
            if (result.size() > ALTERNATIVE_PREVIEW) break;
            result.putIfAbsent(path.text, path.pinyin);
        }
        base.addTo(result, base.choices.size());
        return new Result(base.spelling, result);
    }

    private static String initialsOf(String code, boolean separated) {
        StringBuilder initials = new StringBuilder();
        for (int i = 0; i < code.length(); i++) {
            if (i > 0 && code.charAt(i - 1) != '\'') continue;
            if (separated && i > 0) initials.append('\'');
            initials.append(code.charAt(i));
        }
        return initials.toString();
    }

    static Result lookup(String input, boolean nineKey, Decoder decoder) {
        return lookup(input, nineKey, decoder, true);
    }

    static boolean hasExactCode(String input) {
        Index index = active;
        return index.words.containsKey(input) || index.initials.containsKey(input);
    }

    static Result lookup(String input, boolean nineKey, Decoder decoder, boolean correct) {
        String typed = input == null ? "" : input.toLowerCase(Locale.ROOT).replace('ü', 'v')
                .replace('’', '\'').replace(' ', '\'');
        if (typed.isEmpty() || typed.length() > MAX_CODE_LENGTH) return new Result(typed, Set.of());
        Code code = new Code(typed, nineKey);
        String raw = code.raw, key = code.key, suffix = code.suffix;
        if (raw.isEmpty()) return new Result(typed, Set.of());
        boolean[] split = code.split;
        Index index = active;
        decoder.prepare(index, typed, key.length(), code.digits);
        Map<String, String> choices = code.candidates(index, List.of());
        if (choices.size() >= LIMIT) {
            Result result = new Result(typed, choices);
            int keep = Math.max(LIMIT, code.exactCount + ALTERNATIVE_PREVIEW);
            if (result.choices.size() > keep) result.choices.subList(keep, result.choices.size()).clear();
            return result;
        }
        decoder.decode(key, raw, split);
        List<List<Path>> paths = decoder.paths;
        List<Path> complete = new ArrayList<>(paths.get(key.length()));
        Map<String, String> fallback = new LinkedHashMap<>();
        boolean prefixMatch = false;
        for (int start = Math.max(0, key.length() - index.longest + 1);
                suffix.isEmpty() && start < key.length(); start++) {
            if (paths.get(start).isEmpty()) continue;
            Path head = paths.get(start).get(0);
            int length = key.length() - start;
            String prefix = key.substring(start, start + Math.min(PREFIX_LENGTH, length));
            int rank = 0;
            for (Word word : index.prefixes.getOrDefault(prefix, List.of())) {
                int missing = word.letters.length() - length;
                if (missing <= 0 || !matches(word, raw, split, start, key.length())) continue;
                if (start == 0) prefixMatch = true;
                int boundary = word.pinyin.lastIndexOf('\'');
                if (boundary >= 0 && word.pinyin.length() - missing > boundary + 1) {
                    head.extend(complete, word, 225 - word.score + missing * 16 + rank * 12, missing);
                    rank++;
                }
                if (fallback.size() < LIMIT) {
                    String partial = nineKey ? (start == 0 ? "" : head.pinyin + "'") + word.letters.substring(0, length) : typed;
                    fallback.putIfAbsent(head.text + word.text, partial);
                }
                if (fallback.size() == LIMIT && (length < 2 || rank >= BEAM_SIZE)) break;
            }
        }
        if (correct && choices.isEmpty()) decoder.correct(typed, nineKey, complete, prefixMatch);
        for (Path path : complete) {
            choices.putIfAbsent(path.text, path.pinyin + suffix);
            if (choices.size() == LIMIT) return new Result(typed, choices);
        }
        for (var option : fallback.entrySet()) {
            choices.putIfAbsent(option.getKey(), option.getValue());
            if (choices.size() == LIMIT) break;
        }
        return new Result(typed, choices);
    }
}

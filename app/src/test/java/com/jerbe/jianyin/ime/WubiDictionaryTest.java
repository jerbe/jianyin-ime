package com.jerbe.jianyin.ime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

public final class WubiDictionaryTest {
    public static void main(String[] args) throws IOException {
        Path asset = Path.of("app/src/main/assets/wubi86.tsv");
        WubiDictionary dictionary = new WubiDictionary(Files.newInputStream(asset));
        String shortcuts = "工了以在有地一上不是中国同民为这我的要和产发人经主";
        for (int index = 0; index < shortcuts.length(); index++) {
            first(dictionary, String.valueOf((char) ('a' + index)), shortcuts.substring(index, index + 1));
        }
        first(dictionary, "wq", "你");
        first(dictionary, "vbg", "好");
        first(dictionary, "WQIY", "你");
        first(dictionary, "gggg", "王");
        first(dictionary, "ggtt", "五笔");
        first(dictionary, "khlg", "中国");
        first(dictionary, "ltif", "输入法");
        first(dictionary, "tubq", "简隐");
        first(dictionary, "tbli", "简隐输入法");
        first(dictionary, "kwwl", "中华人民共和国");
        first(dictionary, "wqv", "你好");
        List<String> choices = dictionary.lookup("wqvb");
        if (!choices.subList(0, 2).equals(List.of("你好", "您好"))) throw new AssertionError(choices);
        choices.clear();
        first(dictionary, "wqvb", "你好");
        for (String invalid : new String[]{null, "", "wqvba", "12", "w'q", "zzzz", "wqvi"}) {
            if (!dictionary.lookup(invalid).isEmpty()) throw new AssertionError(invalid);
        }

        int rows = 0;
        String previous = "";
        try (var reader = Files.newBufferedReader(asset)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] columns = line.split("\t", -1);
                String code = columns[0];
                List<String> expected = Arrays.asList(columns).subList(1, columns.length);
                if (code.compareTo(previous) <= 0 || !code.matches("[a-y]{1,4}")
                        || expected.isEmpty() || expected.contains("")
                        || new HashSet<>(expected).size() != expected.size()
                        || !dictionary.lookup(code).equals(expected)) {
                    throw new AssertionError("Invalid Wubi entry at " + code);
                }
                previous = code;
                rows++;
            }
        }
        if (rows < 100_000) throw new AssertionError("Incomplete Wubi table");
        System.out.println("Wubi 86 checks passed for " + rows + " codes and prefixes");
    }

    private static void first(WubiDictionary dictionary, String code, String expected) {
        List<String> words = dictionary.lookup(code);
        if (words.isEmpty() || !expected.equals(words.get(0))) {
            throw new AssertionError(code + " expected " + expected + ", got " + words);
        }
    }
}

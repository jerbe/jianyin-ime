package com.jerbe.jianyin.ime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class WubiDictionaryTest {
    public static void main(String[] args) throws IOException {
        Path asset = Path.of("app/src/main/assets/base.yaml");
        WubiDictionary dictionary = new WubiDictionary(BaseDictionary.read(Files.newInputStream(asset)));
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
        first(dictionary, "ytyt", "谢谢");
        first(dictionary, "bqtc", "隐私");
        List<PinyinDictionary.Word> external = List.of(
                new PinyinDictionary.Word("wqvb", "您好", 100),
                new PinyinDictionary.Word("wqvb", "你好", 90));
        if (!dictionary.merge("wqvb", dictionary.lookup("wqvb"), external).equals(List.of("你好", "您好"))) {
            throw new AssertionError("Wubi merge changed the preferred candidate or retained duplicates");
        }
        if (!dictionary.merge("wqv", dictionary.lookup("wqv"),
                List.of(new PinyinDictionary.Word("wqv", "新词", 1))).get(0).equals("新词")) {
            throw new AssertionError("Exact external code must precede prefix suggestions");
        }
        for (String invalid : new String[]{null, "", "wqvba", "12", "w'q", "zzzz", "wqvi"}) {
            if (!dictionary.lookup(invalid).isEmpty()) throw new AssertionError(invalid);
        }

        int rows = 0;
        boolean active = false;
        try (var reader = Files.newBufferedReader(asset)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.equals("wubi: |")) { active = true; continue; }
                if (!active || line.isBlank() || line.startsWith("#")) continue;
                String[] columns = line.strip().split("\t", -1);
                String code = columns[1];
                if (!code.matches("[a-y]{1,4}") || columns.length != 3 || columns[0].isBlank()
                        || !dictionary.lookup(code).contains(columns[0])) {
                    throw new AssertionError("Invalid Wubi entry at " + code);
                }
                rows++;
            }
        }
        if (rows < 40) throw new AssertionError("Incomplete Wubi table");
        System.out.println("Wubi 86 checks passed for " + rows + " base rows");
    }

    private static void first(WubiDictionary dictionary, String code, String expected) {
        List<String> words = dictionary.lookup(code);
        if (words.isEmpty() || !expected.equals(words.get(0))) {
            throw new AssertionError(code + " expected " + expected + ", got " + words);
        }
    }
}

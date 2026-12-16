package com.jerbe.jianyin.ime;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

record BaseDictionary(List<Entry> pinyin, Map<String, List<String>> associations, List<Entry> wubi,
                      List<String> english) {
    interface Source {
        InputStream open(String filename) throws IOException;
    }

    record Entry(String word, String code, int weight) {}

    static BaseDictionary read(Source source) throws IOException {
        List<Entry> pinyin = entries(source, "base");
        List<Entry> wubi = entries(source, "wubi86");
        Map<String, List<String>> associations = new HashMap<>();
        for (Entry row : entries(source, "association")) {
            associations.computeIfAbsent(row.code(), key -> new ArrayList<>()).add(row.word());
        }
        List<String> english = new ArrayList<>();
        for (Entry row : entries(source, "english")) english.add(row.word());
        return new BaseDictionary(pinyin, associations, wubi, english);
    }

    private static List<Entry> entries(Source source, String name) throws IOException {
        List<Entry> rows = new ArrayList<>();
        RimeReader.read(source.open(name + RimeReader.SUFFIX), name, true,
                (word, code, letters, initials, weight) -> rows.add(new Entry(word, code, (int) weight)));
        if (!name.equals("base")) rows.sort(Comparator.comparingInt(Entry::weight).reversed());
        return rows;
    }
}

package com.jerbe.jianyin.ime;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

record BaseDictionary(List<Entry> pinyin, Map<String, List<String>> associations, List<Entry> wubi) {
    static final String FILE = "base.yaml";
    private static final Pattern PINYIN = Pattern.compile("[a-z]{1,6}( [a-z]{1,6})*");
    private static final Pattern WUBI = Pattern.compile("[a-y]{1,4}");
    record Entry(String word, String code, int weight) {}

    static BaseDictionary read(InputStream source) throws IOException {
        List<Entry> pinyin = new ArrayList<>(), wubi = new ArrayList<>();
        Map<String, List<String>> associations = new HashMap<>();
        List<String> sections = List.of("pinyin: |", "associations: |", "wubi: |");
        int section = 0, number = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(source, StandardCharsets.UTF_8.newDecoder()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                number++;
                if (line.isBlank() || line.startsWith("#")) continue;
                if (section == 0 && (line.startsWith("name: ") || line.startsWith("version: "))) continue;
                if (section < sections.size() && line.equals(sections.get(section))) {
                    section++;
                    continue;
                }
                if (section == 0 || !line.startsWith("  ")) throw invalid(number);
                String[] columns = line.substring(2).split("\t", -1);
                if (columns.length < 2) throw invalid(number);
                for (String column : columns) if (column.isBlank()) throw invalid(number);
                if (section == 2) {
                    if (associations.put(columns[0], List.of(columns).subList(1, columns.length)) != null) throw invalid(number);
                    continue;
                }
                Pattern pattern = section == 1 ? PINYIN : WUBI;
                if (columns.length != 3 || !pattern.matcher(columns[1]).matches()) throw invalid(number);
                int weight = Integer.parseInt(columns[2]);
                if (weight < 0) throw invalid(number);
                List<Entry> entries = section == 1 ? pinyin : wubi;
                entries.add(new Entry(columns[0], columns[1], weight));
            }
        } catch (NumberFormatException error) {
            throw invalid(number);
        }
        if (pinyin.isEmpty() || associations.isEmpty() || wubi.isEmpty()) throw new IOException("Incomplete " + FILE);
        return new BaseDictionary(pinyin, associations, wubi);
    }

    private static IOException invalid(int line) {
        return new IOException("Invalid " + FILE + " row at line " + line);
    }
}

package com.jerbe.jianyin.ime;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class RimeDictionaryTest {
    private static final List<PinyinDictionary.Word> words = new ArrayList<>();

    private static void read(String name, String data, String expected) throws IOException {
        words.clear();
        String yaml = "\uFEFF# Rime dictionary\r\n---\nname: " + name + "\nversion: \"LTS\"\nsort: by_weight\n...\n" + data;
        RimeReader.read(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)), expected,
                (word, code, letters, initials, weight) -> words.add(new PinyinDictionary.Word(code, word, (int) weight)));
    }

    private static void reject(String name, String entries) throws IOException {
        try {
            read(name, entries, "duoyin");
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("Invalid pack accepted");
    }

    private static void checkDownloadSizes() {
        for (DictionaryStore.Pack pack : DictionaryStore.Pack.values()) {
            if (pack == DictionaryStore.Pack.LOCAL) {
                if (!pack.sizeLabel.isEmpty()) throw new AssertionError("Local import has no download size");
                continue;
            }
            if (!pack.sizeLabel.matches("约 [1-9][0-9]*(\\.[0-9])? (B|KiB|MiB)")) throw new AssertionError(pack);
            if (!pack.downloadProgress(1024, -1).equals("1 KiB / " + pack.sizeLabel)) throw new AssertionError(pack);
            if (!pack.downloadProgress(512, 1024).equals("512 B / 1 KiB")) throw new AssertionError(pack);
            if (!pack.downloadProgress(1048576, 1572864).equals("1.0 MiB / 1.5 MiB")) throw new AssertionError(pack);
            if (pack.downloadProgress(96 * 1024 * 1024, -1).contains("/")) throw new AssertionError(pack);
        }
    }

    public static void main(String[] args) throws IOException {
        checkDownloadSizes();
        PinyinDictionary.load(BaseDictionary.read(Files.newInputStream(Path.of("app/src/main/assets/base.yaml"))));
        read("duoyin", "绿茶杯\tlǜ chá bēi\t80\n女儿\tnǚ ér\t110\n", "duoyin");
        if (!words.get(0).pinyin.equals("lv'cha'bei") || !words.get(1).pinyin.equals("nv'er")) throw new AssertionError();
        for (String raw : List.of("lvchabei", "lv'cha'bei", "lvchab", "lcb", "58242234", "lv'242234")) {
            List<String> merged = PinyinDictionary.merge(raw, raw.contains("2"), List.of(), words);
            if (!merged.contains("绿茶杯")) throw new AssertionError("Missing extension " + raw);
        }
        if (PinyinDictionary.merge("lvc'habei", false, List.of(), words).contains("绿茶杯")) throw new AssertionError();
        String longHeader = "# dictionary metadata\n".repeat(8000) + "---\nname: base\nversion: 1\n...\n词典\tci dian\t120\n";
        var imported = RimeReader.read(new ByteArrayInputStream(longHeader.getBytes(StandardCharsets.UTF_8)),
                "base", (word, code, letters, initials, weight) -> {
                    if (!letters.equals("cidian") || !initials.equals("cd") || weight != 120) throw new AssertionError();
                });
        if (imported.count() != 1 || !imported.version().equals("1")) throw new AssertionError();
        read("base", "词典\tci dian\t120\tannotation", "base");
        if (!words.get(0).pinyin.equals("ci'dian")) throw new AssertionError();
        read("custom", "测试\tce shi", null);
        read("wubi86", "测试\tiyaa\t10\n自定义\tabcd", "wubi86");
        if (!words.get(0).pinyin.equals("iyaa") || words.size() != 2) throw new AssertionError();
        reject("wrong", "拼音\tpin yin\t4");
        reject("duoyin", "坏词条");
        reject("duoyin", "正常\tzheng chang\t30\n坏词条");
        reject("duoyin", "错误\tcuo wu\t-5");
        reject("duoyin", "错误\tcuo wu\tNaN");
        reject("duoyin", "错误\t???\t50");
        reject("duoyin", "");
        if (args.length > 0) {
            var info = RimeReader.read(Files.newInputStream(Path.of(args[0])), args[1], (a,b,c,d,e) -> {});
            System.out.println("Imported rows " + info.count());
        }
        System.out.println("Rime import and matching checks passed");
    }
}

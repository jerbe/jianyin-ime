package com.jerbe.jianyin.ime;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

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

    private static PinyinDictionary.Result extensions(String input, boolean nineKey) {
        return PinyinDictionary.merge(input, nineKey, new PinyinDictionary.Result(input, Set.of()), words);
    }

    private static void checkDownloads() {
        for (DictionaryStore.Pack pack : DictionaryStore.Pack.values()) {
            if (!pack.filename().equals(pack.id + ".dict.yaml")) throw new AssertionError(pack);
            if (pack == DictionaryStore.Pack.LOCAL) {
                if (!pack.sizeLabel.isEmpty()) throw new AssertionError("Local import has no download size");
                continue;
            }
            String repo = pack.source.repo.substring("https://github.com/".length());
            String[] path = pack.source.path.split("/", 2);
            String api = "https://api.github.com/repos/" + repo + "/contents/" + path[1] + pack.filename() + "?ref=" + path[0];
            String raw = "https://raw.githubusercontent.com/" + repo + "/" + pack.source.path + pack.filename();
            if (!pack.contentsUrl().equals(api) || !pack.downloadUrl().equals(raw)) throw new AssertionError(pack);
            if (!pack.sizeLabel.matches("约 [1-9][0-9]*(\\.[0-9])? (B|KiB|MiB)")) throw new AssertionError(pack);
            if (!pack.downloadProgress(1024, -1).equals("1 KiB / " + pack.sizeLabel)) throw new AssertionError(pack);
            if (!pack.downloadProgress(512, 1024).equals("512 B / 1 KiB")) throw new AssertionError(pack);
            if (!pack.downloadProgress(1048576, 1572864).equals("1.0 MiB / 1.5 MiB")) throw new AssertionError(pack);
            if (pack.downloadProgress(96 * 1024 * 1024, -1).contains("/")) throw new AssertionError(pack);
        }
    }

    private static void checkFiles() throws IOException {
        RimeReader.checkFilename("custom.dict.yaml");
        for (String invalid : List.of("custom.yaml", "fake.dict.yaml.txt", ".dict.yaml")) {
            try {
                RimeReader.checkFilename(invalid);
                throw new AssertionError("Invalid dictionary suffix accepted");
            } catch (IOException expected) {
                if (!expected.getMessage().contains(".dict.yaml")) throw expected;
            }
        }
        for (String[] pair : List.of(
                new String[]{"base", "拼音\tpin yin"},
                new String[]{"base", "拼音\tpin yin\t5\textra"},
                new String[]{"base", "拼音\tpin yin\t2147483648"},
                new String[]{"wubi86", "错\tzz\t8"},
                new String[]{"english", "hello\tworld\t8"},
                new String[]{"association", "天气\t  \t1"})) {
            String data = "---\nname: " + pair[0] + "\nversion: 1\n...\n" + pair[1];
            try {
                RimeReader.read(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)),
                        pair[0], true, (word, code, letters, initials, weight) -> {});
                throw new AssertionError("Invalid bundled entry " + pair[1]);
            } catch (IOException expected) {
                if (!expected.getMessage().contains(pair[0])) throw expected;
            }
        }
        BaseDictionary sample = BaseDictionary.read(filename -> {
            String name = filename.substring(0, filename.length() - ".dict.yaml".length());
            String body = switch (filename) {
                case "base.dict.yaml" -> "你好\tni hao\t90";
                case "wubi86.dict.yaml" -> "您好\twqvb\t50\n你好\twqvb\t60";
                case "english.dict.yaml" -> "help\thelp\t1\nhello\thello\t2";
                case "association.dict.yaml" -> "晚上\t今天\t1\n天气\t今天\t2";
                default -> throw new AssertionError(filename);
            };
            String data = "---\nname: " + name + "\nversion: 1\nsort: by_weight\n...\n" + body;
            return new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8));
        });
        if (!sample.pinyin().get(0).code().equals("ni'hao")
                || !new WubiDictionary(sample).lookup("wqvb").equals(List.of("你好", "您好"))
                || !new EnglishDictionary(sample).lookup("hel", false).equals(List.of("hel", "hello", "help"))
                || !sample.associations().get("今天").equals(List.of("天气", "晚上"))) {
            throw new AssertionError("Dictionary type or weight not respected");
        }
    }

    public static void main(String[] args) throws IOException {
        checkDownloads();
        checkFiles();
        PinyinDictionary.load(DictionaryFixtures.load());
        read("duoyin", "绿茶杯\tlǜ chá bēi\t80\n女儿\tnǚ ér\t110\n", "duoyin");
        if (!words.get(0).pinyin.equals("lv'cha'bei") || !words.get(1).pinyin.equals("nv'er")) throw new AssertionError();
        for (String raw : List.of("lvchabei", "lv'cha'bei", "lvchab", "lcb", "58242234", "lv'242234", "522", "l'22")) {
            List<String> merged = extensions(raw, raw.contains("2")).choices;
            if (!merged.contains("绿茶杯")) throw new AssertionError("Missing extension " + raw);
        }
        if (extensions("lvc'habei", false).choices.contains("绿茶杯")) throw new AssertionError();
        if (extensions("j'22", true).choices.contains("绿茶杯")) throw new AssertionError();
        read("custom", "鸭梨山大\tya li shan da\t99\n", null);
        String transposed = "yalishadna";
        var correctedPhrase = PinyinDictionary.merge(transposed, false,
                PinyinDictionary.lookup(transposed, false), words);
        if (!correctedPhrase.choices.get(0).equals("鸭梨山大")) throw new AssertionError(correctedPhrase.choices);
        for (String typo : List.of("yalishadna", "yalishada", "yalishannda", "yalishanfa", "9254742633")) {
            boolean nine = Character.isDigit(typo.charAt(0));
            String key = nine ? "9254742632" : "yalishanda";
            var keys = List.of(SpellingCorrection.lookupKeys(typo, nine));
            if (keys.size() >= 999 || !keys.contains(key) || keys.contains(typo)) throw new AssertionError(typo);
            var empty = new PinyinDictionary.Result(typo, Set.of());
            if (!PinyinDictionary.merge(typo, nine, empty, words, true).choices.contains("鸭梨山大")
                    || !PinyinDictionary.merge(typo, nine, empty, words, false).choices.isEmpty()) {
                throw new AssertionError("Extension correction toggle " + typo);
            }
        }
        if (SpellingCorrection.lookupKeys("ni'462", true).length != 0
                || SpellingCorrection.lookupKeys("nihao".repeat(5), false).length != 0
                || SpellingCorrection.lookupKeys("qwertyuiopasdfghjklz", false).length >= 999) {
            throw new AssertionError("Extension correction query bounds");
        }
        for (String raw : List.of("9254742632", "ya'54742632", "yalishanda")) {
            boolean nineKey = raw.endsWith("2");
            var result = PinyinDictionary.merge(raw, nineKey, PinyinDictionary.lookup(raw, nineKey), words);
            if (!result.spelling.equals("ya'li'shan'da") || !result.choices.get(0).equals("鸭梨山大")) {
                throw new AssertionError(raw + " " + result.spelling + " " + result.choices);
            }
        }
        if (!extensions("9254742632'", true).spelling.equals("ya'li'shan'da'")) throw new AssertionError();
        if (!extensions("ylsd", false).spelling.equals("ylsd")) throw new AssertionError();
        if (!extensions("925474", true).spelling.equals("925474")) throw new AssertionError();
        read("custom", "明湖\tming hu\t100\n你好\tni hao\t120\n", null);
        PinyinDictionary.Result base = PinyinDictionary.lookup("64", true);
        var result = PinyinDictionary.merge("64", true, base, words);
        if (!result.spelling.equals(base.spelling)) throw new AssertionError(result.spelling);
        if (!result.spellingFor("明湖").equals("m'h") || !result.spellingFor("你好").equals("n'h")) {
            throw new AssertionError("T9 spelling lost after merging dictionaries");
        }
        List<String> combined = result.choices;
        if (!combined.get(0).equals("你") || !combined.contains("明湖")
                || combined.indexOf("你好") != 1 || combined.lastIndexOf("你好") != 1) throw new AssertionError(combined);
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

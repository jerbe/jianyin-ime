package com.jerbe.jianyin.ime;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Standalone checks. Run from the project root with javac and java. */
public final class PinyinDictionaryTest {
    private final List<String> failures = new ArrayList<>();
    private String stage;
    private int checks;

    public static void main(String[] args) throws IOException {
        new PinyinDictionaryTest().run();
    }

    private void run() throws IOException {
        stage = "base";
        String file = "app/src/main/assets/" + BaseDictionary.FILE;
        BaseDictionary base = BaseDictionary.read(new FileInputStream(file));
        PinyinDictionary.load(base);
        for (BaseDictionary.Entry row : base.pinyin()) {
            String[] syllables = row.code().split(" ");
            if (row.word().length() != syllables.length) throw new AssertionError(row);
            for (int i = 0; i < syllables.length; i++) {
                String character = row.word().substring(i, i + 1);
                contains(PinyinDictionary.lookup(syllables[i], false).choices, character, row.word() + " " + syllables[i]);
            }
        }
        checkBasics();
        first("qu'na'er", false, "去哪儿");
        first("jisuanji", false, "计算机");
        first("jisuanj", false, "计算机");
        first("changjiangdaq", false, "长江大桥");
        contains(PinyinDictionary.lookup("shenm", false).choices, "神秘", "other shenm matches");
        first("yinhang", false, "银行");
        first("chongqing", false, "重庆");
        first("chong'qing", false, "重庆");
        first("changjiangdaqiao", false, "长江大桥");
        first("chang'anjie", false, "长安街");
        first("yin'hang", false, "银行");
        first("yinyue", false, "音乐");
        first("nüer", false, "女儿");
        contains(PinyinDictionary.lookup("ji", false).choices, "寂", "low-frequency exact character");
        contains(PinyinDictionary.lookup("ji'", true).choices, "寂", "locked T9 full character list");
        contains(PinyinDictionary.lookup("ji", true).choices, "蓟", "T9 homophone");
        if (!failures.isEmpty()) {
            throw new AssertionError(failures.size() + " of " + checks + " checks failed\n"
                    + String.join("\n", failures));
        }
        System.out.println(checks + " PinyinDictionary checks passed (base.yaml)");
    }

    private void checkBasics() {
        checkContinuousTyping();
        first("nihao", false, "你好");
        first("shenm", false, "什么");
        first("SHENM", false, "什么");
        first("shen'm", false, "什么");
        first("shenme", false, "什么");
        first("weishenm", false, "为什么");
        first("wei'shen'm", false, "为什么");
        first("woxiangchishenm", false, "我想吃什么");
        first("shenmeshih", false, "什么时候");
        first("zenm", false, "怎么");
        first("niha", false, "你好");
        first("zhongg", false, "中国");
        first("zhongguor", false, "中国人");
        first("jintiantianq", false, "今天天气");
        first("shen'6", true, "什么");
        contains(PinyinDictionary.lookup("74366", true).choices, "什么", "partial T9");
        equals("shen'm", PinyinDictionary.lookup("shenm", false).spelling, "only typed letters in completion");
        for (String input : List.of("she'nm", "shenm'", "shenz", "shen'9", "74369")) {
            checks++;
            if (PinyinDictionary.lookup(input, true).choices.contains("什么")) {
                failures.add(stage + " unexpected completion for " + input);
            }
        }
        first("nh", false, "你好");
        first("64426", true, "你好");
        first("64", true, "你");
        first("ni426", true, "你好");
        first("ni'426", true, "你好");
        first("xi'26", true, "西安");
        first("xi'an", true, "西安");
        first("bei'jing", false, "北京");
        first("xie'xie", false, "谢谢");
        first("wan'an", false, "晚安");
        first("shu'ru'fa", false, "输入法");
        first("jianyin", false, "简隐");
        first("jianyinshurufa", false, "简隐输入法");
        first("54269467487832", true, "简隐输入法");
        first("wo'ai'bei'jing", false, "我爱北京");
        equals("xi'an", PinyinDictionary.lookup("xi'26", true).spelling, "T9 locked syllable boundary");
        equals("xi'", PinyinDictionary.lookup("xi'", true).spelling, "T9 separator at end");
        checks++;
        if (PinyinDictionary.lookup("xi'26", true).choices.contains("先")) {
            failures.add(stage + " T9 lock allowed xian to cross the xi separator");
        }
        first("jintiantianqi", false, "今天天气");
        first("xi'an", false, "西安");
        first("xian", false, "先");
        first("woaini", false, "我爱你");
        first("zhongguo", false, "中国");
        first("shurufa", false, "输入法");
        first("xiexie", false, "谢谢");
        // These sentences combine several words, rather than matching a single entry.
        first("woaizhongguo", false, "我爱中国");
        first("mingtiantianqihenhao", false, "明天天气很好");
        first("jintian tianqi henhao", false, "今天天气很好");
        contains(PinyinDictionary.lookup("ni'hao", false).choices, "你好", "apostrophe-separated pinyin");
        contains(PinyinDictionary.lookup("jintiantianqihenhao", false).choices,
                "今天天气很好", "phrase and syllable sentence decoding");
        contains(PinyinDictionary.lookup("5468426842674436426", true).choices,
                "今天天气很好", "continuous T9 sentence decoding");
        contains(PinyinDictionary.spellings("5468426"), "jin", "T9 spelling with remaining digits");
        contains(PinyinDictionary.spellings("64"), "ni", "T9 syllable spellings");
        contains(PinyinDictionary.associations("今天"), "天气", "phrase associations");
        equals("jin'tian'tian'qi", PinyinDictionary.lookup("jintiantianqi", false).spelling, "readable pinyin");
        equals("xi'an", PinyinDictionary.lookup("xi'an", false).spelling, "explicit syllable separator");
        contains(PinyinDictionary.lookup("chan", false).choices, "蝉", "corrected chan spelling");
    }

    private void checkContinuousTyping() {
        PinyinDictionary.Decoder decoder = new PinyinDictionary.Decoder();
        for (String phrase : List.of("zhongguo", "woxiangchishenme", "jin'tian'tian'qi'hen'hao",
                "woaibeijingzhongguoren", "5468426842674436426", "ni'426", "shen'6", "xi'an", "xian")) {
            boolean nine = phrase.matches(".*[2-9].*");
            for (int i = 1; i < 2 * phrase.length(); i++) {
                String input = phrase.substring(0, Math.min(i, 2 * phrase.length() - i));
                PinyinDictionary.Result expected = PinyinDictionary.lookup(input, nine);
                PinyinDictionary.Result actual = PinyinDictionary.lookup(input, nine, decoder);
                checks++;
                if (!actual.spelling.equals(expected.spelling) || !actual.choices.equals(expected.choices)) {
                    failures.add(stage + " incremental result changed for " + input);
                }
            }
        }
    }

    private void first(String input, boolean nineKey, String expected) {
        List<String> choices = PinyinDictionary.lookup(input, nineKey).choices;
        equals(expected, choices.isEmpty() ? "<empty>" : choices.get(0),
                (nineKey ? "T9 " : "pinyin ") + input + " first candidate");
    }

    private void contains(List<String> values, String expected, String label) {
        checks++;
        if (!values.contains(expected)) {
            failures.add(stage + " " + label + " missing " + expected + " from " + values);
        }
    }

    private void equals(String expected, String actual, String label) {
        checks++;
        if (!expected.equals(actual)) {
            failures.add(stage + " " + label + " expected " + expected + " but got " + actual);
        }
    }
}

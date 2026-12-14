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
        stage = "starter";
        checkBasics();
        PinyinDictionary.load(new FileInputStream("app/src/main/assets/pinyin.tsv"));
        stage = "expanded";
        checkBasics();
        // Verify additional vocabulary and context-specific readings from the TSV.
        first("jisuanji", false, "计算机");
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
        System.out.println(checks + " PinyinDictionary checks passed (starter and expanded)");
    }

    private void checkBasics() {
        first("nihao", false, "你好");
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

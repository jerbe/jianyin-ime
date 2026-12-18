package com.jerbe.jianyin.ime;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
        BaseDictionary base = DictionaryFixtures.load();
        PinyinDictionary.load(base);
        var entries = new HashSet<String>();
        var characters = new HashSet<String>();
        for (BaseDictionary.Entry row : base.pinyin()) {
            if (!entries.add(row.word() + "\t" + row.code())) throw new AssertionError("Duplicate entry " + row);
            String[] syllables = row.code().split("'");
            if (row.word().length() != syllables.length) throw new AssertionError(row);
            if (syllables.length > 1) {
                String letters = row.code().replace("'", "");
                contains(PinyinDictionary.lookup(letters, false).choices, row.word(), "full pinyin " + letters);
                String digits = PinyinDictionary.encode(letters);
                contains(PinyinDictionary.lookup(digits, true).choices, row.word(), "T9 " + digits);
            } else {
                characters.add(row.word());
                contains(PinyinDictionary.lookup(PinyinDictionary.encode(row.code()), true).choices,
                        row.word(), "T9 character " + row.code());
            }
            for (int i = 0; i < syllables.length; i++) {
                String character = row.word().substring(i, i + 1);
                contains(PinyinDictionary.lookup(syllables[i], false).choices, character, row.word() + " " + syllables[i]);
            }
        }
        Charset gb = Charset.forName("GB2312");
        for (int i = 0; i < 3755; i++) {
            String character = new String(new byte[]{(byte) (0xb0 + i / 94), (byte) (0xa1 + i % 94)}, gb);
            checks++;
            if (!characters.contains(character)) failures.add("Missing GB 2312 level 1 character " + character);
        }
        checkBasics();
        checkEverydayWords(entries);
        checkSinglePriority(base);
        checkCandidateRanking();
        checkEnglishMultiTap();
        checkSegments();
        EnglishDictionary english = new EnglishDictionary(base);
        checkSpellingCorrection(english);
        equals("hel", english.lookup("hel", false).get(0), "preserve typed English");
        contains(english.lookup("hel", false), "hello", "English completion");
        contains(english.lookup("Hel", false), "Hello", "capitalized English");
        contains(english.lookup("HEL", false), "HELLO", "English capitals");
        contains(english.lookup("H", true), "HELLO", "English caps lock");
        equals("xyZabc", String.join("", english.lookup("xyZabc", false)), "unknown prefix preserved");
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
        System.out.println(checks + " PinyinDictionary checks passed (base.dict.yaml)");
    }

    private void checkEverydayWords(Set<String> entries) {
        contains(PinyinDictionary.lookup("yang", false).choices, "杨", "surname");
        contains(PinyinDictionary.lookup("ji", false).choices, "忌", "long list of homophones");
        contains(PinyinDictionary.lookup("xiang", false).choices, "巷", "polyphonic character");
        contains(PinyinDictionary.lookup("youyong", false).choices, "游泳", "swimming");
        for (String[] test : new String[][]{
                {"youyong", "有用"}, {"cesuo", "厕所"}, {"kaihuhang", "开户行"},
                {"chuchaishenqing", "出差申请"}, {"kuaididanhao", "快递单号"},
                {"shoujizhifu", "手机支付"}, {"yilushangzhuyianquan", "一路上注意安全"},
                {"duoshaoqianyijin", "多少钱一斤"}, {"jintianjihao", "今天几号"},
                {"nizaiganshenme", "你在干什么"}, {"mingtianyoukongma", "明天有空吗"},
                {"xia ban le ma", "下班了吗"}, {"qingshaodeng", "请稍等"},
                {"kuaidigui", "快递柜"}, {"ditiezhan", "地铁站"}, {"mianshi", "面试"},
                {"yinhangka", "银行卡"}, {"xing le", "行了"}, {"chuchai", "出差"},
                {"shuibuzhao", "睡不着"}, {"jiazhanghui", "家长会"},
                {"luosifen", "螺蛳粉"}, {"yimuliaoran", "一目了然"},
                {"chuchaishijian", "出差时间"}, {"xingchenganpai", "行程安排"},
                {"kaihuzhihang", "开户支行"}, {"huankuanri", "还款日"},
                {"zi dong tiao pin", "自动调频"}, {"dayuyanmoxing", "大语言模型"},
                {"liaojie", "了解"}, {"bianli", "便利"}, {"pianyi", "便宜"},
                {"chongqi", "重启"}, {"chongdianqi", "充电器"}, {"jianpanbuju", "键盘布局"}}) {
            first(test[0], false, test[1]);
        }
        for (String[] test : new String[][]{
                {"da'dao'mu'di", "达到目的"}, {"di'que", "的确"}, {"jia'zai'bu'liao", "加载不了"},
                {"ka'shi", "喀什"}, {"ku'er'le", "库尔勒"}, {"liao'bu'qi", "了不起"},
                {"liao'jie'le", "了解了"}, {"wang'bu'liao", "忘不了"}}) {
            checks++;
            if (!entries.contains(test[1] + "\t" + test[0])) failures.add("Missing reading " + test[0]);
            first(test[0].replace("'", ""), false, test[1]);
        }
        first("nzgsm", false, "你在干什么");
        first("kddh", false, "快递单号");
        first("5334", true, "快递单号");
        first("xblm", false, "下班了吗");
        first("9256", true, "下班了吗");
        first("mffzmk", false, "麻烦放在门口");
        first("633965", true, "麻烦放在门口");
        first("wzmkdn", false, "我在门口等你");
        first("996536", true, "我在门口等你");
        first("shenqingtuik", false, "申请退款");
        first("mingtianyouk", false, "明天有空");
    }

    private void checkSinglePriority(BaseDictionary base) {
        var syllables = new HashMap<String, List<BaseDictionary.Entry>>();
        for (var entry : base.pinyin()) {
            if (entry.word().length() == 1) syllables.computeIfAbsent(entry.code(), key -> new ArrayList<>()).add(entry);
        }
        syllables.forEach((input, singles) -> {
            singles.sort((a, b) -> Integer.compare(b.weight(), a.weight()));
            var result = PinyinDictionary.lookup(input, false);
            for (int i = 0; i < Math.min(6, singles.size()); i++) {
                equals(singles.get(i).word(), result.choices.get(i), input + " default single " + i);
            }
            equals(singles.get(0).word(), PinyinDictionary.lookup(input, true).choices.get(0), input + " locked T9");
        });
        first("fa", false, "法");
        first("fa", true, "法");
        first("faan", false, "法案");
        first("fa'an", false, "法案");
        var extras = List.of(new PinyinDictionary.Word("fa'an", "法案", 900),
                new PinyinDictionary.Word("fa", "砝", 200), new PinyinDictionary.Word("fang'an", "方案", 300));
        var merged = PinyinDictionary.merge("fa", false, PinyinDictionary.lookup("fa", false), extras);
        equals("法", merged.choices.get(0), "default before personalization");
        contains(merged.choices, "法案", "initials remain selectable");
        if (merged.choices.indexOf("法案") >= 9) failures.add("abbreviations buried under rare characters");
        String counts = CandidateRanking.increment(null, "法");
        counts = CandidateRanking.increment(counts, "法案");
        counts = CandidateRanking.increment(counts, "法案");
        for (var choices : List.of(PinyinDictionary.lookup("fa", false).choices, merged.choices)) {
            var ranked = CandidateRanking.rank(choices, null, counts);
            equals("法案", ranked.get(0), "learned phrase may outrank exact character");
            equals("法", ranked.get(1), "default character can move down");
            equals("法", CandidateRanking.rank(choices, null, null).get(0), "frequency disabled");
        }
        counts = CandidateRanking.increment(counts, "法");
        equals("法", CandidateRanking.rank(merged.choices, null, counts).get(0), "character can move up again");
        equals("法", merged.choices.get(0), "personalization does not mutate defaults");
    }

    private void checkSpellingCorrection(EnglishDictionary english) {
        for (String typo : List.of("nihoa", "nihso", "nhao", "niho", "nihhao", "nihaoo")) {
            first(typo, false, "你好");
        }
        for (String typo : List.of("zhognguo", "zhonguo", "zhonggup", "zhoongguo")) {
            first(typo, false, "中国");
        }
        first("zhogn", false, "中");
        first("shurfa", false, "输入法");
        first("woaibeijign", false, "我爱北京");
        first("pinxiejiucou", false, "拼写纠错");
        first("xiecuo", false, "写错");
        first("shoujiyinhang", false, "手机银行");
        first("minglinghanggongju", false, "命令行工具");
        first("womeidaiyaoshi", false, "我没带钥匙");
        first("chongxinbianyi", false, "重新编译");
        contains(PinyinDictionary.associations("拼写"), "纠错", "local correction association");
        first("64462", true, "你好");
        first("94664468", true, "中国");
        equals("ni'hao", PinyinDictionary.lookup("nihoa", false).spelling, "show corrected pinyin");
        first("waimia", false, "外面");
        contains(PinyinDictionary.lookup("waimia", false).choices, "外卖", "swap beside a completion");
        var decoder = new PinyinDictionary.Decoder();
        for (String typed : List.of("nihoa", "niho", "nih", "niha", "nihao", "nihaoo", "nihao")) {
            var enabled = PinyinDictionary.lookup(typed, false, decoder, true);
            equals(PinyinDictionary.lookup(typed, false).choices.toString(), enabled.choices.toString(),
                    "undo after typo " + typed);
        }
        equals("[]", PinyinDictionary.lookup("nihoa", false, decoder, false).choices.toString(), "correction off");
        for (String locked : List.of("ni'462", "64'462", "mi'462", "ni'hoa", "64462'", "64206", "12a34")) {
            boolean nine = locked.chars().anyMatch(Character::isDigit);
            var plain = PinyinDictionary.lookup(locked, nine, decoder, false);
            var corrected = PinyinDictionary.lookup(locked, nine, decoder, true);
            equals(plain.choices.toString(), corrected.choices.toString(), "respect explicit input " + locked);
        }
        for (String[] example : new String[][]{
                {"teh", "the"}, {"hllo", "hello"}, {"worlld", "world"}, {"Wrold", "World"},
                {"HELLOO", "HELLO"}, {"worlf", "world"}, {"thier", "their"},
                {"recieve", "receive"}, {"definately", "definitely"}, {"enviroment", "environment"}}) {
            List<String> options = english.lookup(example[0], false);
            equals(example[0], options.get(0), "English raw text");
            equals(example[1], options.size() > 1 ? options.get(1) : "", "English correction " + example[0]);
        }
        for (String typed : List.of("hello", "hell0", "he!lo", "ar", "hel")) {
            equals(english.lookup(typed, false, false).toString(), english.lookup(typed, false).toString(),
                    "valid, short or non-letter input " + typed);
        }
        equals("[teh]", english.lookup("teh", false, false).toString(), "English correction off");
    }

    private void checkEnglishMultiTap() {
        NineKey.MultiTap taps = new NineKey.MultiTap();
        String draft = taps.type("", 2, true, 100);
        equals("A", draft, "initial capital");
        equals("A", taps.replaceable(2, 299), "same letter can cycle in the editor");
        equals("", taps.replaceable(3, 299), "different key must append");
        draft = taps.type(draft, 2, false, 300);
        equals("B", draft, "same key cycles in place");
        equals("", taps.replaceable(2, 1100), "never replace a letter after the timeout");
        draft = taps.type(draft, 2, false, 1100);
        equals("Ba", draft, "timeout keeps the draft");
        draft = taps.type(draft, 3, false, 1200);
        equals("Bad", draft, "different key appends");
        taps.reset();
        equals("", taps.replaceable(3, 1300), "cursor changes end the previous tap");
        equals("Badd", taps.type(draft, 3, false, 1300), "new tap after reset");
        draft = taps.type(draft, 0, false, 1400);
        equals("Bad00", taps.type(draft, 0, false, 1500), "zero always appends");
        draft = taps.type(draft, 1, false, 1600);
        equals("Bad0,", taps.type(draft, 1, false, 1700), "punctuation cycles");
    }

    private void checkCandidateRanking() {
        List<String> choices = List.of("是", "十", "时", "事");
        String counts = null;
        for (String word : List.of("时", "时", "时", "事", "事", "十")) {
            counts = CandidateRanking.increment(counts, word);
        }
        equals("时事十是", String.join("", CandidateRanking.rank(choices, "十", counts)), "frequency before recent");
        counts = CandidateRanking.increment(counts, "事");
        equals("事时十是", String.join("", CandidateRanking.rank(choices, null, counts)), "most recent wins tie");
        equals("十是时事", String.join("", CandidateRanking.rank(choices, "十", null)), "recent only");
        equals("是十时事", String.join("", CandidateRanking.rank(choices, null, null)), "default order unchanged");
        equals("是十时事", String.join("", CandidateRanking.rank(choices, "式", "9:式")), "removed dictionary word");
        equals("时是十事", String.join("", CandidateRanking.rank(choices, null, "invalid:事\n2:时")), "invalid record");
        for (int i = 0; i < 20; i++) counts = CandidateRanking.increment(counts, "词" + i);
        equals("16", Long.toString(counts.lines().count()), "bounded records per code");
        equals("事时是", String.join("", CandidateRanking.rank(List.of("是", "时", "事"), null, counts)),
                "frequent words retained");
        equals("ni", CandidateRanking.leastFrequentCode(Map.of("shi", counts, "ni", "2:你", "wubi86:wqvb", "10:您好")),
                "keep codes with frequent candidates");
        var nine = PinyinDictionary.lookup("744", true);
        equals("shi", nine.spelling, "unranked T9 spelling");
        var ranked = CandidateRanking.rank(nine.choices, null, "2:热乎乎\n1:拍黄瓜");
        equals("r'h'h", nine.spellingFor(ranked.get(0)), "promoted T9 initials");
        equals("p'h'g", nine.spellingFor(ranked.get(1)), "alternate T9 initials");
        var mixed = PinyinDictionary.lookup("64", true);
        equals("mi", mixed.spellingFor("米"), "T9 homophones");
        equals("n'h", mixed.spellingFor("你好"), "initials beside exact syllable");
        equals("ni", mixed.spelling, "default spelling remains unchanged");
    }

    private void checkSegments() {
        for (String[] test : new String[][]{
                {"nihao","你","hao"}, {"ni'hao","泥","hao"}, {"64426","你","426"},
                {"64'426","米","426"}, {"ni'426","你","426"}, {"426","好",""},
                {"zhongguo","中","guo"}, {"hao","号",""}, {"xi'an","西","an"}}) {
            boolean nine = test[0].chars().anyMatch(Character::isDigit);
            var singles = PinyinDictionary.singleCharacters(test[0], nine, List.of());
            equals(test[2], singles.get(test[1]), "single-character choice " + test[0]);
            if (singles.containsKey("你好")) failures.add("phrase in singles");
        }
        var extra = List.of(new PinyinDictionary.Word("ni", "倪", 100));
        equals("426", PinyinDictionary.singleCharacters("64426", true, extra).get("倪"), "external singles");
        if (PinyinDictionary.singleCharacters("mi'426", true, extra).containsKey("倪")) failures.add("ignored lock");
    }

    private void checkBasics() {
        checkContinuousTyping();
        checkRepeatedInitials();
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
        checkNineKeyInitials();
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
        equals("a,b,c,A,B,C,2", String.join(",", NineKey.rail("2").options()), "T9 letter choices");
        equals("mi,ni", String.join(",", NineKey.rail("64426").options().subList(0, 2)), "T9 first syllable");
        String locked = NineKey.rail("64426").choose("64426", "ni");
        equals("ni'426", locked, "T9 choose first syllable");
        equals("ni'426", NineKey.rail("64'426").choose("64'426", "ni"), "T9 explicit boundary");
        equals("ni'hao", NineKey.rail(locked).choose(locked, "hao"), "T9 choose second syllable");
        equals("ni'gao", NineKey.rail("ni'hao").choose("ni'hao", "gao"), "T9 replace last lock");
        equals("mi", NineKey.rail("ni").choose("ni", "mi"), "T9 change single lock");
        equals("n'4", NineKey.rail("ni").choose("ni", "n"), "T9 shorten lock");
        equals("ni", locked.substring(0, NineKey.lockedLength(locked)), "T9 underline only the locked prefix");
        equals(locked, NineKey.backspace("ni'hao"), "T9 clear last lock");
        equals("64", NineKey.backspace("ni"), "T9 unlock before deleting");
        equals("ni'4", NineKey.append("ni", 4), "T9 append after lock");
        equals("ni", NineKey.backspace("ni'4"), "T9 delete after lock");
        equals("64'", NineKey.append("64", 1), "T9 separator");
        first("64'426", true, "你好");
        equals("012", NineKey.append(NineKey.append("0", 1), 2), "T9 numeric sequence");
        equals("你0", NineKey.withZero("640").choices.get(0), "T9 embedded zero");
        contains(PinyinDictionary.associations("今天"), "天气", "phrase associations");
        equals("jin'tian'tian'qi", PinyinDictionary.lookup("jintiantianqi", false).spelling, "readable pinyin");
        equals("xi'an", PinyinDictionary.lookup("xi'an", false).spelling, "explicit syllable separator");
        contains(PinyinDictionary.lookup("chan", false).choices, "蝉", "corrected chan spelling");
    }

    private void checkRepeatedInitials() {
        first("gg", false, "哥哥");
        first("gege", false, "哥哥");
        first("ganggang", false, "刚刚");
        for (String word : List.of("哥哥", "刚刚", "广告", "各个", "公共")) {
            contains(PinyinDictionary.lookup("gg", false).choices, word, "repeated initial");
            contains(PinyinDictionary.lookup("44", true).choices, word, "T9 repeated initial");
        }
        for (String[] pair : new String[][]{
                {"bb", "爸爸"}, {"cc", "常常"}, {"dd", "弟弟"}, {"ff", "方法"},
                {"hh", "哈哈"}, {"jj", "姐姐"}, {"kk", "看看"}, {"ll", "聊聊"},
                {"mm", "妈妈"}, {"nn", "奶奶"}, {"pp", "偏偏"}, {"qq", "请求"},
                {"rr", "人人"}, {"ss", "试试"}, {"tt", "天天"}, {"ww", "问问"},
                {"xx", "谢谢"}, {"yy", "爷爷"}, {"zz", "找找"}}) {
            contains(PinyinDictionary.lookup(pair[0], false).choices, pair[1], pair[0]);
        }
    }

    private void checkNineKeyInitials() {
        for (String[] pair : new String[][]{
                {"64", "你好"}, {"94", "中国"}, {"76", "什么"}, {"96", "我们"},
                {"6'4", "你好"}, {"n'4", "你好"}, {"n'h", "你好"}, {"z'4", "中国"}}) {
            List<String> choices = PinyinDictionary.lookup(pair[0], true).choices;
            contains(choices.subList(0, Math.min(4, choices.size())), pair[1], "T9 initials preview " + pair[0]);
        }
        first("976", true, "为什么");
        first("773", true, "输入法");
        first("59773", true, "简隐输入法");
        equals("w's'm", PinyinDictionary.lookup("976", true).spelling, "T9 initials spelling");
        equals("ni", PinyinDictionary.lookup("64", true).spelling, "T9 exact spelling priority");
        for (String input : List.of("m'4", "n'g", "64'")) {
            checks++;
            if (PinyinDictionary.lookup(input, true).choices.contains("你好")) {
                failures.add("T9 initials ignored locked spelling or separator " + input);
            }
        }
        first("ni", true, "你");
        contains(PinyinDictionary.lookup("wan", false).choices, "我爱你", "QWERTY initials wan");
        checks++;
        if (PinyinDictionary.lookup("wan", true).choices.contains("我爱你")) {
            failures.add("T9 locked wan must not be split into w'a'n");
        }
    }

    private void checkContinuousTyping() {
        PinyinDictionary.Decoder decoder = new PinyinDictionary.Decoder();
        for (String phrase : List.of("zhongguo", "woxiangchishenme", "jin'tian'tian'qi'hen'hao",
                "woaibeijingzhongguoren", "5468426842674436426", "ni'426", "shen'6", "xi'an", "xian",
                "64426", "59773", "976", "n'4", "gg", "gege", "ganggang", "44")) {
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

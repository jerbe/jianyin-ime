package com.jerbe.jianyin.ime;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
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

/** Immutable after publication. Only the small starter index is needed on the first keystroke. */
public final class PinyinDictionary {
    private static final int LIMIT = 48;
    private static final String DIGITS = "22233344455566677778889999";
    private static final Map<String, List<String>> WORDS = loadWords();
    private static final Map<String, List<String>> ASSOCIATIONS = loadAssociations();
    private static volatile Index active = new Index();

    private PinyinDictionary() {}

    private static String encode(String text) {
        StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            result.append(ch >= 'a' && ch <= 'z' ? DIGITS.charAt(ch - 'a') : ch);
        }
        return result.toString();
    }

    private static final class Word {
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
        final List<String> syllables = new ArrayList<>();
        final List<String> encodedSyllables = new ArrayList<>();
        final Set<String> syllableSet = new LinkedHashSet<>();
        int longest;

        Index() {
            WORDS.forEach((key, values) -> {
                if (values.get(0).length() == 1) addSyllable(key);
            });
            sortSyllables();
            WORDS.forEach((key, values) -> {
                int weight = switch (key) {
                    case "ni", "wo", "shi", "de", "hao", "ta", "you", "zhong", "guo", "nihao", "women" -> 180;
                    default -> 140;
                };
                for (String value : values) {
                    String separated = split(key, value.length());
                    add(new Word(separated, value, weight));
                    weight -= 9;
                }
            });
        }

        void addSyllable(String syllable) {
            if (syllableSet.add(syllable)) syllables.add(syllable);
        }

        void sortSyllables() {
            syllables.sort(Comparator.comparingInt(String::length).reversed());
            encodedSyllables.clear();
            for (String syllable : syllables) encodedSyllables.add(encode(syllable));
        }

        // Preserve the requested syllable count: xi'an and xian resolve to different words.
        String split(String key, int count) {
            if (count <= 1 || key.contains("'")) return key;
            for (String part : syllables) {
                if (key.length() <= part.length() || !key.startsWith(part)) continue;
                String tail = key.substring(part.length());
                if (count == 2 && syllableSet.contains(tail)) return part + "'" + tail;
                if (count > 2) {
                    String rest = split(tail, count - 1);
                    if (rest.contains("'")) return part + "'" + rest;
                }
            }
            return key;
        }

        void add(Word word) {
            String key = word.letters;
            longest = Math.max(longest, key.length());
            String digits = encode(key);
            // A fully specified syllable such as ji has over 100 distinct characters.
            put(words, key, word, Integer.MAX_VALUE);
            put(words, digits, word, 128);
            if (word.pinyin.contains("'")) {
                StringBuilder abbr = new StringBuilder();
                for (int i = 0; i < word.pinyin.length(); i++) {
                    if (i == 0 || word.pinyin.charAt(i - 1) == '\'') abbr.append(word.pinyin.charAt(i));
                }
                put(initials, abbr.toString(), word, LIMIT);
                String start = word.text.substring(0, 1);
                List<String> suffixes = continuations.computeIfAbsent(start, k -> new ArrayList<>(4));
                if (suffixes.size() < 16) suffixes.add(word.text.substring(1));
            }
            // Index short completions only. This keeps lookup bounded even for a single digit.
            int end = Math.min(key.length() - 1, word.text.length() == 1 ? 6 : 3);
            for (int i = 1; i <= end; i++) {
                put(prefixes, key.substring(0, i), word, LIMIT);
                put(prefixes, digits.substring(0, i), word, LIMIT);
            }
        }

        void put(Map<String, List<Word>> map, String key, Word word, int limit) {
            List<Word> bucket = map.computeIfAbsent(key, k -> new ArrayList<>(2));
            if (bucket.size() >= limit) return;
            int i = bucket.size();
            while (i > 0 && bucket.get(i - 1).score < word.score) i--;
            bucket.add(i, word);
        }
    }

    /** Prepare the large lexicon off the input thread, then swap both layouts together. */
    public static void load(InputStream source) throws IOException {
        Index next = new Index();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(source, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int tab = line.indexOf('\t'), last = line.lastIndexOf('\t');
                if (tab <= 0 || last <= tab + 1) continue;
                String pinyin = line.substring(0, tab), value = line.substring(tab + 1, last);
                int frequency = Integer.parseInt(line.substring(last + 1));
                int score = (int) (Math.log1p(frequency) * 9);
                next.add(new Word(pinyin, value, Math.min(134, score)));
                if (value.length() == 1) next.addSyllable(pinyin);
            }
        }
        next.sortSyllables();
        active = next;
    }

    public static List<String> spellings(String digits) {
        List<String> result = new ArrayList<>();
        if (digits == null || digits.isEmpty()) return result;
        Index index = active;
        for (int i = 0; i < index.syllables.size(); i++) {
            String syllable = index.syllables.get(i);
            String key = index.encodedSyllables.get(i);
            if (digits.startsWith(key) || key.startsWith(digits)) result.add(syllable);
        }
        result.sort(Comparator.comparingInt(s -> (s.length() <= digits.length() ? -s.length() : s.length())));
        return result;
    }

    public static List<String> associations(String committed) {
        if (committed == null || committed.isEmpty()) return Collections.emptyList();
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (int i = Math.max(0, committed.length() - 5); i < committed.length(); i++) {
            List<String> next = ASSOCIATIONS.get(committed.substring(i));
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
            if (ch >= 'a' && ch <= 'z' && ch != word.pinyin.charAt(offset)) return false;
            offset++;
        }
        return true;
    }

    private static final class Path {
        final String text, pinyin;
        final int score;
        Path(String text, String pinyin, int score) {
            this.text = text;
            this.pinyin = pinyin;
            this.score = score;
        }
    }

    public static final class Result {
        public final String spelling;
        public final List<String> choices;
        Result(String spelling, Set<String> choices) {
            this.spelling = spelling;
            this.choices = new ArrayList<>(choices);
        }
    }

    public static Result lookup(String input, boolean nineKey) {
        String typed = input == null ? "" : input.toLowerCase(Locale.ROOT).replace('ü', 'v')
                .replace('’', '\'').replace(' ', '\'');
        if (typed.isEmpty() || typed.length() > 64) return new Result(typed, Set.of());
        String raw = typed.replace("'", "");
        if (raw.isEmpty()) return new Result(typed, Set.of());
        boolean[] split = new boolean[raw.length() + 1];
        int lastDigit = -1;
        for (int i = 0, position = 0; i < typed.length(); i++) {
            char ch = typed.charAt(i);
            if (ch == '\'') {
                split[position] = true;
            } else {
                if (ch >= '2' && ch <= '9') lastDigit = position;
                position++;
            }
        }
        Set<String> choices = new LinkedHashSet<>();
        Index index = active;
        // A fully locked T9 spelling can use the exhaustive letter bucket directly.
        boolean digits = nineKey && lastDigit >= 0;
        String key = digits ? encode(raw) : raw;
        String suffix = split[raw.length()] ? "'" : "";
        String shown = null;
        List<Word> exact = index.words.getOrDefault(key, List.of());
        for (Word word : exact) {
            if (!matches(word, raw, split, 0, raw.length())) continue;
            if (shown == null) shown = word.pinyin;
            choices.add(word.text);
            if (digits && choices.size() == LIMIT) break;
        }
        if (choices.size() >= LIMIT) return new Result(shown + suffix, choices);
        if (!nineKey && typed.equals(raw)) {
            for (Word word : index.initials.getOrDefault(key, List.of())) {
                choices.add(word.text);
                if (choices.size() == LIMIT) return new Result(shown == null ? raw : shown, choices);
            }
        }
        // Each extra word has a cost, so a chain of tiny syllables cannot outrank a known phrase.
        List<List<Path>> paths = new ArrayList<>();
        for (int i = 0; i <= key.length(); i++) paths.add(new ArrayList<>());
        paths.get(0).add(new Path("", "", 0));
        for (int i = 0; i < key.length(); i++) {
            List<Path> starts = paths.get(i);
            if (starts.isEmpty()) continue;
            for (int end = i + 1; end <= Math.min(key.length(), i + index.longest); end++) {
                List<Word> options = index.words.get(key.substring(i, end));
                if (options == null) continue;
                List<Path> dest = paths.get(end);
                int rank = 0;
                for (Word word : options) {
                    if (!matches(word, raw, split, i, end)) continue;
                    int cost = 225 - word.score + rank * 12;
                    for (Path head : starts) {
                        int score = head.score - cost;
                        if (dest.size() == 8 && score <= dest.get(7).score) continue;
                        String text = head.text + word.text;
                        boolean duplicate = false;
                        for (Path path : dest) if (path.text.equals(text)) { duplicate = true; break; }
                        if (duplicate) continue;
                        String pinyin = head.pinyin.isEmpty() ? word.pinyin : head.pinyin + "'" + word.pinyin;
                        int pos = 0;
                        while (pos < dest.size() && dest.get(pos).score >= score) pos++;
                        dest.add(pos, new Path(text, pinyin, score));
                        if (dest.size() > 8) dest.remove(8);
                    }
                    if (++rank >= 6) break;
                }
            }
        }
        for (Path path : paths.get(key.length())) {
            if (shown == null) shown = path.pinyin;
            choices.add(path.text);
            if (choices.size() == LIMIT) return new Result(shown + suffix, choices);
        }
        if (!suffix.isEmpty()) return new Result(shown == null ? typed : shown + suffix, choices);
        for (int start = 0; start < key.length(); start++) {
            if (paths.get(start).isEmpty()) continue;
            Path head = paths.get(start).get(0);
            String tail = key.substring(start);
            for (Word word : index.prefixes.getOrDefault(tail, List.of())) {
                if (!matches(word, raw, split, start, key.length())) continue;
                if (shown == null && nineKey) {
                    shown = (start == 0 ? "" : head.pinyin + "'") + word.letters.substring(0, tail.length());
                }
                choices.add(head.text + word.text);
                if (choices.size() == LIMIT) break;
            }
            if (choices.size() == LIMIT) break;
        }
        return new Result(shown == null ? typed : shown, choices);
    }

    private static Map<String, List<String>> loadAssociations() {
        Map<String, List<String>> values = new LinkedHashMap<>();
        String data = """
                今=天|天真|天冷|天热
                今天=天气|晚上|早上|下午|过得|可以
                天气=很好|不错|怎么样|预报
                天=气|空|下|亮
                我=是|有|在|想|要|觉得|喜欢|可以|知道|认为
                你=好|们|的|是|有|想|要|可以|觉得|喜欢
                您=好|们|的
                他=们|的|是|有|在
                她=们|的|是|有|在
                我们=一起|可以|觉得|知道|要|去|在
                你们=好|可以|一起|要|知道
                大家=好|都|一起|可以
                你好=吗|呀|啊|很高兴认识你
                好=的|了|吗|看|像|吃|喝|用|玩|朋友|天气|一点|不好意思
                不=错|是|要|想|知道|可以|好|太|用
                没=有|关系|事|问题|错
                谢=谢|谢你
                谢谢=你|大家|啦|了
                再=见|来|说|联系
                再见=啦|了|下次见
                早=上|安|点|饭
                早上=好|起来|吃饭|天气不错
                晚=上|安|饭|点
                晚上=好|见|再聊|吃什么
                工作=顺利|愉快|加油|时间|安排
                学习=加油|进步|计划|中文
                生活=愉快|开心|顺利|方式
                朋友=们|你好|一起|聚会
                中国=人|文化|话|地图
                中文=输入|学习|拼音|键盘
                键盘=输入|布局|按键|高度
                输入=法|框|内容|方式
                天气很好=适合出门|出去走走
                很好=谢谢|呀|啊|的|用
                可以=吗|的|用|试试|一起
                觉得=很好|不错|可以|还行
                需要=帮助|时间|什么|吗
                喜欢=你|它|这个|中文|输入
                祝=你|大家
                祝你=开心|快乐|顺利|好运
                开心=每一天|就好|快乐
                一起=去|吃饭|看看|努力|加油
                现在=开始|可以|正在|几点
                明天=见|再说|有空|天气
                请问=一下|你|怎么走|在哪里
                怎么=了|样|办|回事|走
                什么=时候|意思|事情|情况
                手机=输入法|键盘|号码|设置
                电脑=键盘|屏幕|软件
                你好呀=很高兴认识你
                """;
        for (String line : data.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int separator = trimmed.indexOf('=');
            List<String> candidates = new ArrayList<>();
            Collections.addAll(candidates, trimmed.substring(separator + 1).split("\\|"));
            values.put(trimmed.substring(0, separator), candidates);
        }
        return values;
    }

    private static Map<String, List<String>> loadWords() {
        Map<String, List<String>> words = new LinkedHashMap<>();
        String data = """
                a=啊|阿|唉
                ai=爱|哎|矮|艾|碍
                an=安|按|案|岸
                ang=昂
                ao=奥|熬
                ba=把|吧|八|爸|巴|拔
                bai=白|百|摆|败
                ban=办|半|班|般|板
                bang=帮|棒|邦
                bao=包|报|保|宝|抱
                bei=被|北|倍|备|杯
                ben=本|笨
                bi=比|必|笔|币|闭
                bian=边|变|便|遍|编
                biao=表|标
                bie=别|憋
                bing=并|病|冰|饼
                bo=波|播|博|薄
                bu=不|部|步|布|补
                cai=才|菜|采|财
                can=餐|参|残
                cang=藏|仓
                cao=草|操
                ce=测|册|侧
                ceng=曾|层
                cha=查|茶|差|插|察
                chai=拆|柴
                chan=产|缠|蝉|馋
                chang=常|长|场|唱|厂
                chao=超|朝|吵|炒
                che=车|彻
                chen=陈|沉|晨|趁
                cheng=成|城|程|乘|称
                chi=吃|迟|持|尺
                chong=冲|重|虫
                chou=抽|愁|臭
                chu=出|处|初|除|楚
                chuan=穿|船|传
                chuang=窗|床|创
                chui=吹|垂
                chun=春|纯|唇
                chuo=戳
                ci=次|此|词|辞
                cong=从|聪
                cu=粗|促
                cuan=窜
                cui=催|脆|翠
                cun=村|存
                cuo=错|措|搓
                da=大|打|答|达
                dai=带|代|待|戴
                dan=但|单|蛋|担
                dang=当|党|挡
                dao=到|道|倒|岛
                de=的|得|地|德
                deng=等|灯|登
                di=地|第|低|底|弟|滴
                dian=点|电|店|典
                diao=掉|调|雕
                die=跌|爹|叠
                ding=定|顶|订|丁
                diu=丢
                dong=东|动|懂|冬
                dou=都|斗|豆|抖
                du=都|度|读|独|肚
                duan=短|段|断
                dui=对|队|堆
                dun=顿|吨|蹲
                duo=多|躲|朵
                e=饿|额|恶
                en=恩
                er=二|而|儿|耳
                fa=发|法|罚
                fan=反|饭|凡|烦|翻
                fang=方|放|房|防
                fei=非|飞|费|肥
                fen=分|份|粉|奋
                feng=风|封|峰|丰
                fo=佛
                fou=否
                fu=服|父|付|复|福|富
                ga=嘎
                gai=该|改|盖
                gan=干|感|敢|赶
                gang=刚|港|钢
                gao=高|搞|告
                ge=个|各|歌|哥|格
                gei=给
                gen=跟|根
                geng=更|耕
                gong=工|公|共|功|供
                gou=够|狗|购|构
                gu=古|故|顾|鼓|股
                gua=挂|瓜|刮
                guai=怪|乖
                guan=关|管|官|馆|惯
                guang=光|广|逛
                gui=贵|归|规|鬼
                gun=滚
                guo=国|过|果|锅
                ha=哈
                hai=还|海|害|孩
                han=汉|含|寒|喊
                hang=行|航|巷
                hao=好|号|毫|浩
                he=和|喝|合|河|何|盒
                hei=黑
                hen=很|狠|恨
                heng=横|恒
                hong=红|洪|宏
                hou=后|候|厚|喉
                hu=湖|户|护|呼|互|虎
                hua=话|花|化|画|华
                huai=坏|怀|还
                huan=换|欢|环|还
                huang=黄|皇|慌
                hui=会|回|灰|汇|慧
                hun=婚|混|魂
                huo=或|活|火|伙|获
                ji=机|几|及|记|级|急|鸡
                jia=家|加|价|假|架
                jian=见|间|件|建|简|键|肩
                jiang=将|讲|江|奖|降
                jiao=叫|教|交|脚|角
                jie=接|节|街|结|解
                jin=今|进|金|近|仅|紧
                jing=经|精|京|静|景|竟
                jiong=窘
                jiu=就|九|久|酒|旧
                ju=句|局|举|具|居
                juan=卷|捐|倦
                jue=觉|决|绝|角
                jun=军|均|君
                ka=卡|咖
                kai=开|凯|慨
                kan=看|刊|砍
                kang=康|抗
                kao=考|靠|烤
                ke=可|客|课|科|颗
                ken=肯|啃
                keng=坑
                kong=空|恐|孔
                kou=口|扣|寇
                ku=苦|哭|库|裤
                kua=夸|跨
                kuai=快|块|会
                kuan=宽|款
                kuang=狂|况|矿
                kui=亏|愧
                kun=困|昆
                kuo=阔|扩
                la=啦|拉|辣
                lai=来|赖
                lan=蓝|兰|懒|览
                lang=浪|狼|郎
                lao=老|劳|牢|姥
                le=了|乐
                lei=累|类|泪|雷
                leng=冷
                li=里|理|力|李|利|立|离
                lia=俩
                lian=连|脸|联|练|恋
                liang=两|亮|量|凉
                liao=了|聊|料|廖
                lie=列|烈|裂
                lin=林|临|邻
                ling=零|领|另|灵
                liu=六|流|留|刘
                long=龙|隆
                lou=楼|漏|露
                lu=路|陆|录|露
                luan=乱
                lun=论|轮
                luo=落|罗|洛|锣
                ma=吗|妈|马|麻|嘛
                mai=买|卖|麦|埋
                man=慢|满|漫
                mang=忙|茫
                mao=毛|猫|帽|冒
                me=么|吗
                mei=没|每|美|妹|眉
                men=们|门|闷
                meng=梦|猛|蒙
                mi=米|迷|密|秘
                mian=面|免|棉|眠
                miao=秒|描|妙
                mie=灭
                min=民|敏|闽
                ming=明|名|命|鸣
                miu=谬
                mo=摸|默|莫|末|磨
                mou=某|谋
                mu=目|木|母|幕
                na=那|拿|哪|纳
                nai=奶|耐|乃
                nan=南|难|男
                nang=囊
                nao=脑|闹|恼
                ne=呢
                nei=内|那
                nen=嫩
                neng=能
                ni=你|呢|泥|拟|逆
                nian=年|念|粘
                niang=娘
                niao=鸟|尿
                nie=捏|涅
                nin=您
                ning=宁|拧
                niu=牛|扭
                nong=农|弄
                nou=耨
                nu=怒|奴
                nuan=暖
                nue=虐
                nuo=诺|挪
                o=哦|噢
                ou=欧|偶|藕
                pa=怕|爬|趴
                pai=排|拍|派
                pan=盘|判|盼
                pang=旁|胖
                pao=跑|泡|炮
                pei=陪|配|培
                pen=喷|盆
                peng=朋|碰|捧
                pi=批|皮|屁|披
                pian=片|篇|骗
                piao=票|漂
                pie=撇
                pin=品|拼|贫
                ping=平|凭|瓶|评
                po=破|坡|婆
                pou=剖
                pu=普|铺|谱|扑
                qi=起|其|气|期|七|器
                qia=恰
                qian=前|钱|千|签|欠
                qiang=强|抢|墙
                qiao=桥|乔|悄
                qie=切|且|窃
                qin=亲|琴|勤|寝
                qing=请|情|清|轻|青
                qiong=穷
                qiu=求|秋|球
                qu=去|取|区|曲|趣
                quan=全|权|圈|券
                que=却|确|缺
                qun=群|裙
                ran=然|燃
                rang=让|嚷
                rao=绕|扰
                re=热
                ren=人|任|认|忍
                reng=仍
                ri=日
                rong=容|荣|融
                rou=肉|柔
                ru=如|入|汝|乳
                ruan=软
                rui=瑞|锐
                run=润
                ruo=若|弱
                sa=撒|洒
                sai=赛|塞
                san=三|散|伞
                sang=桑|丧
                sao=扫|嫂
                se=色|涩
                sen=森
                seng=僧
                sha=啥|杀|沙|傻
                shai=晒|筛
                shan=山|闪|删|善
                shang=上|商|伤|尚
                shao=少|烧|稍
                she=社|设|舍
                shei=谁
                shen=身|什|深|神|申
                sheng=生|声|省|胜|圣
                shi=是|时|事|十|世|市|使|式|识
                shou=手|收|受|首|守
                shu=书|数|树|熟|输|叔
                shua=刷|耍
                shuai=帅|摔
                shuan=栓
                shuang=双|爽
                shui=水|谁|睡
                shun=顺|瞬
                shuo=说|硕
                si=四|思|死|私|似
                song=送|松|宋
                sou=搜|艘
                su=素|速|诉|苏
                suan=算|酸
                sui=岁|随|虽|碎
                sun=孙|损
                suo=所|锁|索
                ta=他|她|它|塔|踏
                tai=太|台|态|抬
                tan=谈|弹|叹
                tang=堂|糖|汤|躺
                tao=套|逃|桃|讨
                te=特
                teng=疼
                ti=体|题|提|踢
                tian=天|田|甜|填
                tiao=条|调|跳
                tie=铁|贴
                ting=听|停|挺|厅
                tong=同|通|痛|童
                tou=头|投|偷
                tu=图|土|突|吐
                tuan=团
                tui=退|推|腿
                tun=吞
                tuo=托|脱|拖|妥
                wa=哇|挖
                wai=外|歪
                wan=完|万|晚|玩|碗
                wang=王|望|网|忘|往
                wei=为|位|未|味|伟|喂
                wen=问|文|闻|温
                weng=翁
                wo=我|握|窝|卧
                wu=五|物|无|务|午|屋
                xi=西|系|喜|戏|习|细
                xia=下|夏|吓|虾
                xian=先|现|线|鲜|县|闲|咸
                xiang=想|向|象|香|像
                xiao=小|笑|校|消|晓
                xie=些|写|谢|鞋|血
                xin=新|心|信|辛
                xing=行|性|星|形|兴|醒
                xiong=兄|熊|胸
                xiu=修|休|秀
                xu=需|许|续|须|徐
                xuan=选|宣|悬
                xue=学|雪|血
                xun=寻|训|讯|迅
                ya=呀|压|牙|亚
                yan=眼|言|研|严|演|烟
                yang=样|阳|养|洋|羊
                yao=要|药|摇|咬|邀
                ye=也|业|夜|叶|页
                yi=一|以|已|意|衣|医|易|义
                yin=因|音|引|银|印
                ying=应|影|英|赢|硬
                yo=哟
                yong=用|永|勇|拥
                you=有|又|友|由|右|油
                yu=与|于|语|雨|鱼|余|遇
                yuan=元|远|原|院|愿|圆
                yue=月|越|约|阅|乐
                yun=云|运|允|晕
                za=杂|砸
                zai=在|再|载|灾
                zan=咱|暂|赞
                zang=脏
                zao=早|造|遭
                ze=则|责|择
                zei=贼
                zen=怎
                zeng=增|曾
                zha=扎|查|炸|渣
                zhai=摘|窄|债
                zhan=站|战|展|占
                zhang=张|长|章|掌|涨
                zhao=找|照|招|赵
                zhe=这|着|者|折
                zhei=这
                zhen=真|针|镇|阵
                zheng=正|整|证|争|郑
                zhi=只|知|之|直|指|纸|止
                zhong=中|种|重|众|终|钟
                zhou=周|州|洲|轴
                zhu=住|主|注|猪|竹
                zhua=抓
                zhuai=拽
                zhuan=转|专|赚
                zhuang=装|状|庄|撞
                zhui=追|坠
                zhun=准
                zhuo=桌|着|捉|卓
                zi=字|子|自|紫|资
                zong=总|宗|棕
                zou=走|奏
                zu=组|足|族|租
                zuan=钻
                zui=最|嘴|罪
                zun=尊
                zuo=做|作|坐|左|座
                nihao=你好
                nihaoshijie=你好世界
                nv=女
                lv=绿|旅|率|吕|律
                nve=虐
                lve=略
                xuexi=学习
                shuru=输入
                jian'yin=简隐
                jian'yin'shu'ru'fa=简隐输入法
                zhongguoren=中国人
                sougou=搜狗
                sougoushurufa=搜狗输入法
                xi'an=西安
                henhao=很好
                zenmeyang=怎么样
                dengdeng=等等
                zhong'hua'ren'min'gong'he'guo=中华人民共和国
                wohao=我好
                women=我们
                nimen=你们
                tamen=他们|她们|它们
                zhongguo=中国
                zhongwen=中文
                hanyu=汉语
                pinyin=拼音
                yingwen=英文
                jianpan=键盘
                shouji=手机
                diannao=电脑
                shijian=时间
                jintian=今天
                zuotian=昨天
                mingtian=明天
                xianzai=现在
                zaoshang=早上
                zaoshanghao=早上好
                wanshang=晚上
                wanan=晚安
                xiexie=谢谢
                buxie=不谢
                zaijian=再见
                zaoan=早安
                qingwen=请问
                qingchu=清楚
                keyi=可以
                bukeyi=不可以
                meiyou=没有
                haode=好的|好得
                haoma=好吗|号码
                shenme=什么
                zenme=怎么
                weishenme=为什么
                zheli=这里
                nali=那里
                zhege=这个
                nage=那个
                yige=一个
                liangge=两个
                duoshao=多少
                duojiu=多久
                duoda=多大
                woaini=我爱你
                woai=我爱
                aiwo=爱我
                xihuan=喜欢
                buyao=不要
                meishi=没事
                fangxin=放心
                kaixin=开心
                gaoxing=高兴
                nanpengyou=男朋友
                nvpengyou=女朋友
                pengyou=朋友
                jiating=家庭
                gongzuo=工作
                xuexiao=学校
                laoshi=老师
                xuesheng=学生
                shijie=世界
                shenghuo=生活
                mingzi=名字
                xingming=姓名
                shenfenzheng=身份证
                dizhi=地址
                dianhua=电话
                weixin=微信
                xiaoxi=消息
                fasong=发送
                shoudao=收到
                bangzhu=帮助
                wenti=问题
                daan=答案
                anquan=安全
                gongsi=公司
                kaifa=开发
                yingyong=应用
                ruanjian=软件
                wangluo=网络
                shuju=数据
                wenjian=文件
                tupian=图片
                yinle=音乐
                dianying=电影
                meishi=美食
                shuiguo=水果
                pingguo=苹果
                xiangjiao=香蕉
                chifan=吃饭
                shuijiao=睡觉
                qichuang=起床
                qunar=去哪儿
                chulai=出来
                jinlai=进来
                huijia=回家
                chufa=出发
                kaiche=开车
                zuoche=坐车
                chepiao=车票
                ditie=地铁
                gongjiao=公交
                feiji=飞机
                gaotie=高铁
                shanghai=上海
                beijing=北京
                guangzhou=广州
                shenzhen=深圳
                hangzhou=杭州
                nanchang=南昌
                zhangsan=张三
                lisi=李四
                wangwu=王五
                yuyin=语音
                shurufa=输入法
                jianjie=简洁
                qingliang=轻量
                biaodian=标点
                wenhao=问号
                ganxie=感谢
                zhuanye=专业
                wenzi=文字
                yuyan=语言
                shengyin=声音
                tianqi=天气
                xingqi=星期
                zhoumo=周末
                mifan=米饭
                kafei=咖啡
                niunai=牛奶
                jintiantianqi=今天天气
                jintiantianqihenhao=今天天气很好
                jintianhenhao=今天很好
                tianqihenhao=天气很好
                jintianzaoshang=今天早上
                jintianwanshang=今天晚上
                nizaiganma=你在干吗
                nihaoma=你好吗
                woxiang=我想|我像
                woxiangni=我想你
                woxiangyao=我想要
                woxiangqu=我想去
                woxihuan=我喜欢
                wojuede=我觉得
                wozhidao=我知道
                wozaizheli=我在这里
                woyaohuiqu=我要回去
                woyaoxuexi=我要学习
                womenjintian=我们今天
                womenyiqi=我们一起
                womenqu=我们去
                jintianqu=今天去
                keyiyiqi=可以一起
                keyima=可以吗
                keyibukeyi=可以不可以
                nengbuneng=能不能
                haobuhao=好不好
                meiwenti=没问题
                bucuo=不错


                buyao=不要
                buxiang=不想
                buzhidao=不知道
                xianzaihaoma=现在好吗
                xiangyao=想要
                xiangqu=想去
                xiangkan=想看
                xiazaizheli=下载这里
                zuotianwanshang=昨天晚上
                mingtianzaoshangjian=明天早上见
                gongzuokaixin=工作开心
                xuexijinbu=学习进步
                shenghuoyukuai=生活愉快
                xiexieni=谢谢你
                zaijianle=再见了
                zaijiang=再讲
                zhegehaochi=这个好吃
                jintianhenmang=今天很忙
                jintianhenlei=今天很累
                jintianhenkaixin=今天很开心
                jintianyoukong=今天有空
                tianqibuhao=天气不好
                tianqibuhaoma=天气不好吗
                dajiahao=大家好
                kaixinjiuhao=开心就好
                nihaoya=你好呀
                nihaoa=你好啊
                duobaobao=多抱抱
                baobao=宝宝|抱抱
                qingbangmang=请帮忙
                qingdengyixia=请等一下
                dengyixia=等一下
                mangwanle=忙完了
                wozaizheli=我在这里
                womenzaizheli=我们在这里
                naquba=拿去吧
                laiwenwo=来问我
                shuohua=说话
                kanjian=看见
                chifanlema=吃饭了吗
                chifanlemeiyou=吃饭了没有
                xianzaiqu=现在去
                xianzaihuijia=现在回家
                jintianxuexi=今天学习
                mingtianjian=明天见
                niyoukongma=你有空吗
                wozaimang=我在忙
                xiexienimen=谢谢你们
                shoudaole=收到了
                wozaizheli=我在这里
                """;

        for (String line : data.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int separator = trimmed.indexOf('=');
            String pinyin = trimmed.substring(0, separator);
            String[] candidates = trimmed.substring(separator + 1).split("\\|");
            List<String> values = words.computeIfAbsent(pinyin, unused -> new ArrayList<>());
            for (String candidate : candidates) {
                if (!candidate.isEmpty() && !values.contains(candidate)) {
                    values.add(candidate);
                }
            }
        }
        return words;
    }
}

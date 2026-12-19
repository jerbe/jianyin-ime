package com.jerbe.jianyin.ime;

import com.jerbe.jianyin.AndroidCompat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class RimeReader {
    static final String SUFFIX = ".dict.yaml";
    private static final Pattern ENGLISH = Pattern.compile("[a-z]+(?:'[a-z]+)?");

    interface Sink {
        void add(String word, String code, String letters, String initials, long weight);
    }

    record Info(String version, int count) {}

    static void checkFilename(String filename) throws IOException {
        if (filename.length() <= SUFFIX.length() || !filename.toLowerCase(Locale.ROOT).endsWith(SUFFIX)) {
            throw new IOException("请选择后缀为 " + SUFFIX + " 的词库文件");
        }
    }

    private static String normalize(String token) {
        String decomposed = Normalizer.normalize(token.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder result = new StringBuilder(6);
        for (int i = 0; i < decomposed.length(); i++) {
            char c = decomposed.charAt(i);
            if (c >= 'a' && c <= 'z') result.append(c);
            else if (c == '\u0308' && result.length() > 0 && result.charAt(result.length() - 1) == 'u') {
                result.setCharAt(result.length() - 1, 'v');
            } else if (c < '\u0300' || c > '\u036f') return "";
        }
        if (result.length() > 1 && result.charAt(1) == 'v' && "jqxy".indexOf(result.charAt(0)) >= 0) {
            result.setCharAt(1, 'u');
        }
        return result.length() > 6 ? "" : result.toString();
    }

    static Info read(InputStream source, String expected, Sink sink) throws IOException {
        return read(source, expected, false, sink);
    }

    static Info read(InputStream source, String expected, boolean bundled, Sink sink) throws IOException {
        Map<String, String> syllables = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(source, StandardCharsets.UTF_8.newDecoder()))) {
            String name = "", version = "", line;
            boolean header = false;
            int headerBytes = 0;
            while ((line = reader.readLine()) != null) {
                headerBytes += line.length() + 1;
                if (headerBytes > 2 * 1024 * 1024) throw new IOException("词库文件头过长");
                String field = AndroidCompat.trimUnicode(line.replace("\uFEFF", ""));
                if (field.isEmpty() || field.startsWith("#")) continue;
                if (field.equals("---")) { header = true; continue; }
                if (!header) throw new IOException("请选择 Rime " + SUFFIX + " 文件");
                if (field.equals("...")) break;
                int colon = field.indexOf(':');
                if (colon < 1) continue;
                String value = AndroidCompat.trimUnicode(field.substring(colon + 1)).replace("\"", "").replace("'", "");
                switch (field.substring(0, colon)) {
                    case "name" -> name = value;
                    case "version" -> version = value;
                }
            }
            if (line == null || AndroidCompat.isBlank(name) || name.length() > 96 || AndroidCompat.isBlank(version) || version.length() > 64) {
                throw new IOException("词库文件头缺失或无效");
            }
            if (expected != null && !name.equals(expected)) throw new IOException("文件不匹配，请选择 " + expected + SUFFIX);
            if (expected == null && name.startsWith("wubi")) throw new IOException("五笔码表请从五笔来源导入");
            if (expected == null && (name.equals("english") || name.equals("association"))) {
                throw new IOException("自定义拼音只支持拼音词库");
            }
            boolean pinyin = !name.equals("wubi86") && !name.equals("english") && !name.equals("association");
            int count = 0, skipped = 0;
            while ((line = reader.readLine()) != null) {
                if (AndroidCompat.isBlank(line) || line.startsWith("#")) continue;
                int first = line.indexOf('\t'), last = line.indexOf('\t', first + 1);
                if (last < 0) last = line.length();
                if (first < 1 || last <= first + 1) throw new IOException("词条格式错误");
                String word = line.substring(0, first);
                int space = line.indexOf('\t', last + 1);
                String weight = last == line.length() ? "" : AndroidCompat.trimUnicode(line.substring(last + 1, space < 0 ? line.length() : space));
                if (bundled && (space >= 0 || weight.isEmpty() || AndroidCompat.isBlank(word))) {
                    throw new IOException(name + SUFFIX + " 需要词条、编码和权重三列");
                }
                long frequency;
                try {
                    frequency = weight.isEmpty() ? 0 : Long.parseLong(weight);
                } catch (NumberFormatException invalid) {
                    skipped++;
                    continue;
                }
                if (frequency < 0 || bundled && frequency > Integer.MAX_VALUE || word.length() > 64 || word.indexOf('\0') != -1) {
                    skipped++;
                    continue;
                }
                if (!pinyin) {
                    String code = line.substring(first + 1, last);
                    boolean valid = switch (name) {
                        case "wubi86" -> code.length() <= 4 && code.chars().allMatch(c -> c >= 'a' && c <= 'y');
                        case "english" -> code.equals(word) && ENGLISH.matcher(code).matches();
                        case "association" -> !AndroidCompat.isBlank(code) && code.length() <= 64 && code.indexOf('\0') < 0;
                        default -> false;
                    };
                    if (!valid) {
                        skipped++;
                        continue;
                    }
                    sink.add(word, code, code, "", frequency);
                    count++;
                    continue;
                }
                StringBuilder code = new StringBuilder(), letters = new StringBuilder(), initials = new StringBuilder();
                int pos = first + 1;
                while (pos < last) {
                    int end = line.indexOf(' ', pos);
                    if (end < 0 || end > last) end = last;
                    if (end > pos) {
                        String token = line.substring(pos, end);
                        String syllable = syllables.computeIfAbsent(token, RimeReader::normalize);
                        if (syllables.size() > 8192) throw new IOException("拼音种类异常");
                        if (syllable.isEmpty()) { code.setLength(0); break; }
                        if (code.length() > 0) code.append('\'');
                        code.append(syllable);
                        letters.append(syllable);
                        initials.append(syllable.charAt(0));
                    }
                    pos = end + 1;
                }
                if (code.length() == 0 || letters.length() > 63) {
                    skipped++;
                    continue;
                }
                sink.add(word, code.toString(), letters.toString(), initials.length() > 1 ? initials.toString() : "", frequency);
                count++;
            }
            if (count == 0 || skipped > (bundled ? 0 : count / 10)) throw new IOException(name + SUFFIX + " 词条为空或包含无效词条");
            return new Info(version, count);
        }
    }
}

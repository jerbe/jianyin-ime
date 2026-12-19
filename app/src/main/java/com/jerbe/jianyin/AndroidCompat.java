package com.jerbe.jianyin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Small immutable collection and text helpers for older Android releases. */
public final class AndroidCompat {
    private AndroidCompat() {}

    public static <T> List<T> list() {
        return Collections.emptyList();
    }

    @SafeVarargs
    public static <T> List<T> list(T... values) {
        ArrayList<T> copy = new ArrayList<>(values.length);
        for (T value : values) copy.add(Objects.requireNonNull(value));
        return Collections.unmodifiableList(copy);
    }

    public static <T> List<T> copyList(Collection<? extends T> values) {
        ArrayList<T> copy = new ArrayList<>(values.size());
        for (T value : values) copy.add(Objects.requireNonNull(value));
        return Collections.unmodifiableList(copy);
    }

    public static <T> Set<T> set() {
        return Collections.emptySet();
    }

    public static <T> Set<T> copySet(Collection<? extends T> values) {
        HashSet<T> copy = new HashSet<>();
        for (T value : values) copy.add(Objects.requireNonNull(value));
        return Collections.unmodifiableSet(copy);
    }

    public static <K, V> Map<K, V> map() {
        return Collections.emptyMap();
    }

    public static boolean isBlank(String value) {
        for (int i = 0; i < value.length();) {
            int codePoint = value.codePointAt(i);
            if (!Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint)) return false;
            i += Character.charCount(codePoint);
        }
        return true;
    }

    public static String trimUnicode(String value) {
        int start = 0, end = value.length();
        while (start < end) {
            int codePoint = value.codePointAt(start);
            if (!Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint)) break;
            start += Character.charCount(codePoint);
        }
        while (start < end) {
            int codePoint = value.codePointBefore(end);
            if (!Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint)) break;
            end -= Character.charCount(codePoint);
        }
        return value.substring(start, end);
    }

    public static String repeat(String value, int count) {
        if (count < 0) throw new IllegalArgumentException("count is negative");
        StringBuilder result = new StringBuilder(value.length() * count);
        for (int i = 0; i < count; i++) result.append(value);
        return result.toString();
    }
}

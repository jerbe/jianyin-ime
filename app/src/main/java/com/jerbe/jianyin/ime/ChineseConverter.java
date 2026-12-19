package com.jerbe.jianyin.ime;

import java.lang.reflect.Method;

/** Converts simplified Chinese without linking newer ICU APIs at class load time. */
final class ChineseConverter {
    private static final Object LOCK = new Object();
    private static volatile Method transliterate;
    private static volatile Object converter;
    private static volatile boolean attempted;

    private ChineseConverter() {}

    static boolean available() {
        ensureConverter();
        return converter != null && transliterate != null;
    }

    static String toTraditional(String value) {
        if (value == null || value.isEmpty() || !available()) return value;
        try {
            return (String) transliterate.invoke(converter, value);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return value;
        }
    }

    private static void ensureConverter() {
        if (attempted) return;
        synchronized (LOCK) {
            if (attempted) return;
            try {
                Class<?> type = Class.forName("android.icu.text.Transliterator");
                Method factory = type.getMethod("getInstance", String.class);
                Object instance = factory.invoke(null, "Simplified-Traditional");
                transliterate = type.getMethod("transliterate", String.class);
                converter = instance;
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                transliterate = null;
                converter = null;
            }
            attempted = true;
        }
    }
}

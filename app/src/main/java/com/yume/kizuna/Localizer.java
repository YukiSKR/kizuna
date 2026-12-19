package com.yume.kizuna;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 离线界面翻译：读取 assets/i18n/native.json，把简体中文片段替换为当前语言。
 * 这样无需为每个原生控件单独编写 Res 资源，也能覆盖代码拼出来的界面。
 */
final class Localizer {

    private static final Map<String, Map<String, String>> MAPS = new HashMap<String, Map<String, String>>();
    private static final Map<String, Pattern> PATTERNS = new HashMap<String, Pattern>();
    private static boolean loaded = false;

    private Localizer() {
    }

    static String normalize(String raw) {
        if (raw == null) return "zh-CN";
        String v = raw.replace('_', '-');
        if (v.isEmpty() || v.equals("zh") || v.equals("zh-Hans") || v.equals("zh-Hans-CN")) {
            return "zh-CN";
        }
        if (v.equals("zh-Hant") || v.equals("zh-Hant-TW") || v.equals("zh-Hant-HK")
                || v.equals("zh-TW") || v.equals("zh-HK")) {
            return "zh-TW";
        }
        if (v.equals("en") || v.startsWith("en-")) return "en";
        if (v.equals("ja") || v.startsWith("ja-")) return "ja";
        return "zh-CN";
    }

    static String displayName(String code) {
        if ("zh-TW".equals(code)) return "繁體中文";
        if ("en".equals(code)) return "English";
        if ("ja".equals(code)) return "日本語";
        return "简体中文";
    }

    private static synchronized void ensure(Context ctx) {
        if (loaded) return;
        loaded = true;
        InputStream is = null;
        try {
            is = ctx.getAssets().open("i18n/native.json");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            JSONObject root = new JSONObject(new String(bos.toByteArray(), "UTF-8"));
            for (int i = 0; i < root.length(); i++) {
                String lang = root.names().optString(i);
                JSONObject obj = root.optJSONObject(lang);
                if (obj == null) continue;
                Map<String, String> map = new HashMap<String, String>();
                for (int j = 0; j < obj.length(); j++) {
                    String key = obj.names().optString(j);
                    String value = obj.optString(key, "");
                    if (!key.isEmpty() && !value.isEmpty() && !value.equals(key)) {
                        map.put(key, value);
                    }
                }
                if (map.isEmpty()) continue;
                MAPS.put(lang, map);
                List<String> keys = new ArrayList<String>(map.keySet());
                Collections.sort(keys, new Comparator<String>() {
                    @Override
                    public int compare(String a, String b) {
                        return b.length() - a.length();
                    }
                });
                StringBuilder regex = new StringBuilder();
                for (int j = 0; j < keys.size(); j++) {
                    if (j > 0) regex.append('|');
                    regex.append(Pattern.quote(keys.get(j)));
                }
                PATTERNS.put(lang, Pattern.compile(regex.toString()));
            }
        } catch (Exception ignored) {
        } finally {
            if (is != null) {
                try {
                    is.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    static String translate(Context ctx, String text, String lang) {
        if (text == null || text.isEmpty()) return text;
        String target = normalize(lang);
        if ("zh-CN".equals(target)) return text;
        ensure(ctx);
        Map<String, String> map = MAPS.get(target);
        Pattern pattern = PATTERNS.get(target);
        if (map == null || pattern == null) return text;
        // 日文目标若已含假名，视为已翻译，避免二次替换。
        if ("ja".equals(target) && text.matches(".*[\\u3040-\\u30ff].*")) return text;
        try {
            Matcher matcher = pattern.matcher(text);
            StringBuffer out = new StringBuffer();
            boolean changed = false;
            while (matcher.find()) {
                String key = matcher.group();
                String value = map.get(key);
                if (value == null || value.equals(key)) continue;
                matcher.appendReplacement(out, Matcher.quoteReplacement(value));
                changed = true;
            }
            if (!changed) return text;
            matcher.appendTail(out);
            return out.toString();
        } catch (Exception e) {
            return text;
        }
    }
}

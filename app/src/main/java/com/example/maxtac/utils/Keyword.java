package com.example.maxtac.utils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class Keyword {

    private static final Locale VI = new Locale("vi", "VN");
    private static final Pattern SYMBOL = Pattern.compile("[^\\p{L}\\p{Nd}\\s]+");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPACE = Pattern.compile("\\s+");

    private Keyword() {}

    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String nfc = Normalizer.normalize(raw, Normalizer.Form.NFC);
        String lower = nfc.toLowerCase(VI);
        String plain = SYMBOL.matcher(lower).replaceAll(" ");
        return SPACE.matcher(plain).replaceAll(" ").trim();
    }

    public static String flat(String raw) {
        String cleaned = clean(raw);
        if (cleaned.isEmpty()) {
            return "";
        }
        String nfd = Normalizer.normalize(cleaned, Normalizer.Form.NFD);
        String noMarks = MARKS.matcher(nfd).replaceAll("");
        return noMarks.replace('đ', 'd');
    }

    public static List<String> split(String raw) {
        List<String> list = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            list.add(Prefs.DEFAULT_KEYWORD);
            return list;
        }
        String[] parts = raw.split("[,;\\n]+");
        for (String part : parts) {
            String item = clean(part);
            if (!item.isEmpty() && !list.contains(item)) {
                list.add(item);
            }
        }
        if (list.isEmpty()) {
            list.add(Prefs.DEFAULT_KEYWORD);
        }
        return list;
    }

    public static String grammar(List<String> words) {
        JSONArray arr = new JSONArray();
        for (String word : words) {
            String item = clean(word);
            if (!item.isEmpty()) {
                arr.put(item);
            }
        }
        arr.put("[unk]");
        return arr.toString();
    }

    public static String extract(String json) {
        if (json == null || json.trim().isEmpty()) {
            return "";
        }
        try {
            JSONObject obj = new JSONObject(json);
            if (obj.has("text")) {
                return clean(obj.optString("text", ""));
            }
            if (obj.has("partial")) {
                return clean(obj.optString("partial", ""));
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    public static String match(String json, List<String> words) {
        String text = extract(json);
        if (text.isEmpty() || "[unk]".equals(text)) {
            return null;
        }
        String padded = " " + text + " ";
        String flatPadded = " " + flat(text) + " ";
        for (String word : words) {
            String item = clean(word);
            if (item.isEmpty()) {
                continue;
            }
            if (padded.contains(" " + item + " ")
                    || flatPadded.contains(" " + flat(item) + " ")) {
                return item;
            }
        }
        return null;
    }
}

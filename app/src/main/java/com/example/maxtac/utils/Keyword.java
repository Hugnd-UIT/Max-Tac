package com.example.maxtac.utils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class Keyword {

    private static final Locale VI = new Locale("vi", "VN");
    private static final Pattern SYMBOL = Pattern.compile("[^\\p{L}\\p{Nd}\\s]+");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private static final List<String> RESCUE = Arrays.asList(
            "cứu tôi",
            "cứu với",
            "cứu mạng",
            "biến thái",
            "buông ra",
            "thả ra"
    );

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
        String stripped = MARKS.matcher(nfd).replaceAll("");
        return stripped.replace('đ', 'd');
    }

    public static List<String> split(String raw) {
        List<String> list = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            list.add(Prefs.FALLBACK);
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
            list.add(Prefs.FALLBACK);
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

    public static String extract(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("{")) {
            try {
                JSONObject obj = new JSONObject(trimmed);
                if (obj.has("text")) {
                    return clean(obj.optString("text", ""));
                }
                if (obj.has("partial")) {
                    return clean(obj.optString("partial", ""));
                }
            } catch (Exception ignored) {
            }
        }
        return clean(trimmed);
    }

    public static String match(String raw, List<String> words) {
        String text = extract(raw);
        if (text.isEmpty() || "[unk]".equals(text)) {
            return null;
        }
        String flatText = flat(text);
        if (flatText.isEmpty()) {
            return null;
        }
        String[] heard = flatText.split(" ");
        for (String word : words) {
            String item = clean(word);
            if (item.isEmpty()) {
                continue;
            }
            if (has(heard, item)) {
                return item;
            }
        }
        return null;
    }

    public static String detect(String raw, List<String> words) {
        String hit = match(raw, words);
        if (hit != null) {
            return hit;
        }
        String text = extract(raw);
        if (text.isEmpty() || "[unk]".equals(text)) {
            return null;
        }
        String pad = " " + text + " ";
        String padFlat = " " + flat(text) + " ";
        for (String item : RESCUE) {
            if (pad.contains(" " + item + " ")
                    || padFlat.contains(" " + flat(item) + " ")) {
                return item;
            }
        }
        return null;
    }

    private static boolean has(String[] heard, String item) {
        String flatItem = flat(item);
        if (flatItem.isEmpty()) {
            return false;
        }
        String[] need = flatItem.split(" ");
        boolean[] used = new boolean[heard.length];
        for (String token : need) {
            boolean found = false;
            for (int i = 0; i < heard.length; i++) {
                if (!used[i] && token.equals(heard[i])) {
                    used[i] = true;
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }
}

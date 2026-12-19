package com.example.maxtac.utils;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {

    private static final String STORE = "maxtac_prefs";
    private static final String KEY_ARMED = "armed";
    private static final String KEY_KEYWORD = "keyword";
    private static final String KEY_THRESHOLD = "threshold";
    private static final String KEY_PHONE = "phone";
    private static final String KEY_SMS = "sms";

    public static final String DEFAULT_KEYWORD = "cứu tôi";
    public static final float DEFAULT_DB = -18.0f;
    public static final float MIN_DB = -40.0f;
    public static final float MAX_DB = -4.0f;
    public static final int GRACE = 4;

    private final SharedPreferences store;

    public Prefs(Context ctx) {
        this.store = ctx.getApplicationContext()
                .getSharedPreferences(STORE, Context.MODE_PRIVATE);
    }

    public boolean armed() {
        return store.getBoolean(KEY_ARMED, false);
    }

    public void armed(boolean on) {
        store.edit().putBoolean(KEY_ARMED, on).apply();
    }

    public String rawKeyword() {
        String val = store.getString(KEY_KEYWORD, "");
        return val == null ? "" : val.trim();
    }

    public String keyword() {
        String val = store.getString(KEY_KEYWORD, DEFAULT_KEYWORD);
        if (val == null || val.trim().isEmpty()) {
            return DEFAULT_KEYWORD;
        }
        return val.trim();
    }

    public void keyword(String text) {
        String val = text == null ? "" : text.trim();
        store.edit().putString(KEY_KEYWORD, val).apply();
    }

    public float threshold() {
        return DEFAULT_DB;
    }

    public void threshold(float db) {
        float val = Math.max(MIN_DB, Math.min(MAX_DB, db));
        store.edit().putFloat(KEY_THRESHOLD, val).apply();
    }

    public String phone() {
        String val = store.getString(KEY_PHONE, "");
        return val == null ? "" : val.trim();
    }

    public void phone(String num) {
        String val = num == null ? "" : num.trim();
        store.edit().putString(KEY_PHONE, val).apply();
    }

    public boolean sms() {
        return store.getBoolean(KEY_SMS, true);
    }

    public void sms(boolean on) {
        store.edit().putBoolean(KEY_SMS, on).apply();
    }
}

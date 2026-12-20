package com.example.maxtac.utils;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {

    private static final String STORE = "maxtac_prefs";
    private static final String ARMED = "armed";
    private static final String KEYWORD = "keyword";
    private static final String THRESHOLD = "threshold";
    private static final String PHONE = "phone";
    private static final String SMS = "sms";

    public static final String FALLBACK = "cứu tôi";
    public static final float FLOOR = -32.0f;
    public static final float MIN = -40.0f;
    public static final float MAX = -4.0f;

    private final SharedPreferences store;

    public Prefs(Context ctx) {
        this.store = ctx.getApplicationContext()
                .getSharedPreferences(STORE, Context.MODE_PRIVATE);
    }

    public boolean armed() {
        return store.getBoolean(ARMED, false);
    }

    public void armed(boolean on) {
        store.edit().putBoolean(ARMED, on).apply();
    }

    public String raw() {
        String val = store.getString(KEYWORD, "");
        return val == null ? "" : val.trim();
    }

    public String keyword() {
        String val = store.getString(KEYWORD, FALLBACK);
        if (val == null || val.trim().isEmpty()) {
            return FALLBACK;
        }
        return val.trim();
    }

    public void keyword(String text) {
        String val = text == null ? "" : text.trim();
        store.edit().putString(KEYWORD, val).apply();
    }

    public float threshold() {
        return FLOOR;
    }

    public void threshold(float db) {
        float val = Math.max(MIN, Math.min(MAX, db));
        store.edit().putFloat(THRESHOLD, val).apply();
    }

    public String phone() {
        String val = store.getString(PHONE, "");
        return val == null ? "" : val.trim();
    }

    public void phone(String num) {
        String val = num == null ? "" : num.trim();
        store.edit().putString(PHONE, val).apply();
    }

    public boolean sms() {
        return store.getBoolean(SMS, true);
    }

    public void sms(boolean on) {
        store.edit().putBoolean(SMS, on).apply();
    }
}

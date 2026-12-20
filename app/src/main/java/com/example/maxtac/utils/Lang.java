package com.example.maxtac.utils;

import android.content.Context;
import android.content.res.Configuration;

import java.util.Locale;

public final class Lang {

    private Lang() {
    }

    public static Context wrap(Context ctx) {
        String code = new Prefs(ctx).lang();
        Locale locale = Prefs.VI.equals(code) ? new Locale("vi", "VN") : Locale.ENGLISH;
        Locale.setDefault(locale);
        Configuration cfg = new Configuration(ctx.getResources().getConfiguration());
        cfg.setLocale(locale);
        return ctx.createConfigurationContext(cfg);
    }

    public static String text(Context ctx, int id, Object... args) {
        Context local = wrap(ctx);
        return args.length == 0 ? local.getString(id) : local.getString(id, args);
    }
}

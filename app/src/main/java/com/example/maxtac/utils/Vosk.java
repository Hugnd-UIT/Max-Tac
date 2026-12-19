package com.example.maxtac.utils;

import android.content.Context;

import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.StorageService;

import java.util.List;

public final class Vosk {

    public static final int RATE = 16000;
    private static final String ASSET = "vosk-vn";
    private static final String DIR = "model-vn";

    public interface Callback {
        void ready(Model model);
        void fail(Exception err);
    }

    private static volatile Model cached;
    private static final Object LOCK = new Object();

    private Vosk() {}

    public static Model model() {
        return cached;
    }

    public static void load(Context ctx, Callback cb) {
        Model current = cached;
        if (current != null) {
            cb.ready(current);
            return;
        }
        StorageService.unpack(
                ctx.getApplicationContext(),
                ASSET,
                DIR,
                loaded -> {
                    synchronized (LOCK) {
                        if (cached == null) {
                            cached = loaded;
                        } else {
                            loaded.close();
                        }
                    }
                    cb.ready(cached);
                },
                cb::fail
        );
    }

    public static void release() {
        synchronized (LOCK) {
            Model current = cached;
            cached = null;
            if (current != null) {
                try {
                    current.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public static Recognizer recognizer(Model model, List<String> words, boolean strict)
            throws Exception {
        if (strict && words != null && !words.isEmpty()) {
            try {
                String json = Keyword.grammar(words);
                return new Recognizer(model, (float) RATE, json);
            } catch (Exception ignored) {
                // Fall back to full vocabulary recognizer if grammar init fails
            }
        }
        return new Recognizer(model, (float) RATE);
    }
}

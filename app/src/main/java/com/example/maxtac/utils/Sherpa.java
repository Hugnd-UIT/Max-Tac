package com.example.maxtac.utils;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class Sherpa {

    public static final int RATE = 16000;
    private static final String DIR = "sherpa-vi";

    public interface Callback {
        void ready(OfflineRecognizer engine);
        void fail(Exception err);
    }

    private static volatile OfflineRecognizer cached;
    private static final Object LOCK = new Object();
    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Sherpa() {}

    public static void load(Context ctx, Callback cb) {
        OfflineRecognizer current = cached;
        if (current != null) {
            cb.ready(current);
            return;
        }
        Context app = ctx.getApplicationContext();
        LOADER.execute(() -> {
            try {
                OfflineRecognizer engine;
                synchronized (LOCK) {
                    if (cached == null) {
                        OfflineTransducerModelConfig transducer = new OfflineTransducerModelConfig();
                        transducer.setEncoder(DIR + "/encoder.int8.onnx");
                        transducer.setDecoder(DIR + "/decoder.onnx");
                        transducer.setJoiner(DIR + "/joiner.int8.onnx");

                        OfflineModelConfig model = new OfflineModelConfig();
                        model.setTransducer(transducer);
                        model.setTokens(DIR + "/tokens.txt");
                        model.setNumThreads(1);
                        model.setModelType("transducer");

                        FeatureConfig feat = new FeatureConfig();
                        feat.setSampleRate(RATE);
                        feat.setFeatureDim(80);

                        OfflineRecognizerConfig cfg = new OfflineRecognizerConfig();
                        cfg.setFeatConfig(feat);
                        cfg.setModelConfig(model);
                        cfg.setDecodingMethod("greedy_search");

                        cached = new OfflineRecognizer(app.getAssets(), cfg);
                    }
                    engine = cached;
                }
                MAIN.post(() -> cb.ready(engine));
            } catch (Exception err) {
                MAIN.post(() -> cb.fail(err));
            }
        });
    }

    public static String decode(OfflineRecognizer engine, float[] samples) {
        if (engine == null || samples == null || samples.length == 0) {
            return "";
        }
        synchronized (LOCK) {
            if (cached != engine) {
                return "";
            }
            OfflineStream stream = engine.createStream();
            try {
                stream.acceptWaveform(samples, RATE);
                engine.decode(stream);
                OfflineRecognizerResult result = engine.getResult(stream);
                return result != null && result.getText() != null ? result.getText() : "";
            } finally {
                stream.release();
            }
        }
    }

    public static void release() {
        LOADER.execute(() -> {
            synchronized (LOCK) {
                OfflineRecognizer current = cached;
                cached = null;
                if (current != null) {
                    try {
                        current.release();
                    } catch (Exception ignored) {
                    }
                }
            }
        });
    }
}

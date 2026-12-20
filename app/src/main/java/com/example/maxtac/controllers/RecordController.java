package com.example.maxtac.controllers;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import androidx.core.content.ContextCompat;

import com.example.maxtac.R;
import com.example.maxtac.utils.Keyword;
import com.example.maxtac.utils.Lang;
import com.example.maxtac.utils.Sherpa;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class RecordController {

    private static final int SAMPLES = 1600;
    private static final int PRE = 8;
    private static final int QUIET = 3;
    private static final int MAX = 20;
    private static final int MIN_VOICE = 3;
    private static final long COOLDOWN = 3000L;

    // Power thresholds in linear squared PCM units (32768^2 * 10^(dB/10))
    private static final double TEST_PWR = 17_017.8;
    private static final double MIN_PWR = 42_731.0;
    private static final double MAX_PWR = 17_017_800.0;
    private static final double BASE_NOISE = 1_073.7;
    private static final double MARGIN = 15.8489;
    private static final double SUSTAIN = 0.31623;
    private static final double GAIN_MAX = 12.0;

    public interface Listener {
        void hear(String text);
        void hit(String word);
        void error(String msg);
    }

    private final Context ctx;
    private final Listener listener;

    private volatile boolean active;
    private volatile List<String> targets = new ArrayList<>();
    private final AtomicInteger pending = new AtomicInteger(0);
    private final AtomicBoolean matched = new AtomicBoolean(false);
    private volatile long hitAt;
    private Thread worker;
    private ExecutorService decoder;

    public RecordController(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    public boolean running() {
        return active;
    }

    public void words(List<String> list) {
        this.targets = list == null ? new ArrayList<>() : new ArrayList<>(list);
    }

    public synchronized void start(OfflineRecognizer engine, List<String> list, boolean test) {
        if (active) {
            return;
        }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            if (listener != null) {
                listener.error(Lang.text(ctx, R.string.rec_need_mic));
            }
            return;
        }
        this.targets = list == null ? new ArrayList<>() : new ArrayList<>(list);
        this.active = true;
        this.pending.set(0);
        this.matched.set(false);
        this.hitAt = 0L;
        this.decoder = Executors.newSingleThreadExecutor();

        worker = new Thread(() -> loop(engine, test), "maxtac-record");
        worker.start();
    }

    public synchronized void stop() {
        active = false;
        Thread current = worker;
        worker = null;
        if (current != null) {
            current.interrupt();
            try {
                current.join(800);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        ExecutorService exec = decoder;
        decoder = null;
        if (exec != null) {
            exec.shutdownNow();
        }
    }

    private void loop(OfflineRecognizer engine, boolean test) {
        AudioRecord mic = mic();
        if (mic == null) {
            active = false;
            if (listener != null) {
                listener.error(Lang.text(ctx, R.string.rec_open_fail));
            }
            return;
        }

        try {
            mic.startRecording();

            short[][] ring = new short[PRE][SAMPLES];
            int head = 0;
            int size = 0;

            short[][] capture = new short[PRE + MAX][SAMPLES];
            int captured = 0;
            int voiced = 0;
            int loud = 0;
            int quiet = 0;
            boolean recording = false;
            double noise = BASE_NOISE;
            double sumPwr = 0.0;

            while (active && !Thread.currentThread().isInterrupted()) {
                double gate = Math.max(MIN_PWR, Math.min(MAX_PWR, noise * MARGIN));
                double threshold = test ? TEST_PWR : gate;
                double sustain = threshold * SUSTAIN;

                if (!recording) {
                    int read = mic.read(ring[head], 0, SAMPLES);
                    if (read <= 0) {
                        continue;
                    }
                    if (read < SAMPLES) {
                        Arrays.fill(ring[head], read, SAMPLES, (short) 0);
                    }

                    double pwr = power(ring[head], read);
                    head = (head + 1) % PRE;
                    if (size < PRE) {
                        size++;
                    }

                    long now = System.currentTimeMillis();
                    if (pwr >= threshold && (test || (now - hitAt) >= COOLDOWN)) {
                        recording = true;
                        captured = 0;
                        voiced = 0;
                        loud = 1;
                        quiet = 0;
                        sumPwr = pwr;

                        int start = (head - size + PRE) % PRE;
                        for (int i = 0; i < size; i++) {
                            int idx = (start + i) % PRE;
                            System.arraycopy(ring[idx], 0, capture[captured++], 0, SAMPLES);
                        }
                        size = 0;
                    } else if (!test && pwr < threshold) {
                        noise = (noise * 0.96) + (pwr * 0.04);
                    }
                } else {
                    int read = mic.read(capture[captured], 0, SAMPLES);
                    if (read <= 0) {
                        continue;
                    }
                    if (read < SAMPLES) {
                        Arrays.fill(capture[captured], read, SAMPLES, (short) 0);
                    }

                    double pwr = power(capture[captured], read);
                    captured++;
                    voiced++;
                    sumPwr += pwr;

                    if (pwr >= sustain) {
                        quiet = 0;
                        loud++;
                    } else {
                        quiet++;
                    }

                    if (quiet >= QUIET || voiced >= MAX) {
                        recording = false;
                        int count = captured;
                        int frames = voiced;
                        double avgPwr = sumPwr / Math.max(1, frames + 1);
                        captured = 0;

                        if (test || loud >= MIN_VOICE) {
                            ExecutorService exec = decoder;
                            if (exec != null && !exec.isShutdown() && pending.get() < 2) {
                                float[] samples = normalize(capture, count);
                                matched.set(false);
                                pending.incrementAndGet();
                                exec.execute(() -> decode(engine, samples, test));
                            }
                            // Escape continuous noisy environments (street/bus) so decode does not loop 24/7
                            if (!test && !matched.get() && (frames >= MAX || frames >= 12)) {
                                noise = Math.max(noise, Math.min(MAX_PWR, avgPwr * 0.65));
                            }
                        }
                    }
                }
            }
        } catch (Exception err) {
            if (active && listener != null) {
                listener.error(Lang.text(ctx, R.string.rec_error, err.getMessage()));
            }
        } finally {
            active = false;
            try {
                if (mic.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    mic.stop();
                }
            } catch (Exception ignored) {
            }
            mic.release();
        }
    }

    private void decode(OfflineRecognizer engine, float[] samples, boolean test) {
        try {
            if (!active) {
                return;
            }
            String raw = Sherpa.decode(engine, samples);
            String text = Keyword.clean(raw);
            if (!text.isEmpty() && listener != null) {
                listener.hear(text);
            }
            String hit = test
                    ? Keyword.match(text, targets)
                    : Keyword.detect(text, targets);
            if (hit != null) {
                matched.set(true);
                hitAt = System.currentTimeMillis();
                if (listener != null) {
                    listener.hit(hit);
                }
            }
        } finally {
            pending.decrementAndGet();
        }
    }

    @SuppressLint("MissingPermission")
    private AudioRecord mic() {
        int min = AudioRecord.getMinBufferSize(
                Sherpa.RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
        );
        if (min <= 0) {
            return null;
        }
        int bytes = Math.max(min * 2, SAMPLES * 2 * 6);
        int[] sources = new int[]{
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_RECOGNITION
        };
        for (int src : sources) {
            try {
                AudioRecord rec = new AudioRecord(
                        src,
                        Sherpa.RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bytes
                );
                if (rec.getState() == AudioRecord.STATE_INITIALIZED) {
                    return rec;
                }
                rec.release();
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static float[] normalize(short[][] frames, int count) {
        int total = count * SAMPLES;
        float[] out = new float[total];

        long sum = 0L;
        for (int f = 0; f < count; f++) {
            short[] buf = frames[f];
            for (int i = 0; i < SAMPLES; i++) {
                int s = buf[i];
                sum += (long) s * s;
            }
        }

        // RMS-based gain prevents a single pre-roll cloth pop from suppressing a muffled scream
        double rms = Math.sqrt((double) sum / Math.max(1, total));
        float gain = (rms >= 18.0 && rms < 3500.0) ? (float) Math.min(GAIN_MAX, 4200.0 / rms) : 1.0f;
        int pos = 0;
        for (int f = 0; f < count; f++) {
            short[] buf = frames[f];
            for (int i = 0; i < SAMPLES; i++) {
                float val = (buf[i] * gain) / 32768.0f;
                out[pos++] = Math.max(-1.0f, Math.min(1.0f, val));
            }
        }
        return out;
    }

    private static double power(short[] pcm, int count) {
        long sum = 0L;
        for (int i = 0; i < count; i++) {
            int s = pcm[i];
            sum += (long) s * s;
        }
        return (double) sum / Math.max(1, count);
    }
}

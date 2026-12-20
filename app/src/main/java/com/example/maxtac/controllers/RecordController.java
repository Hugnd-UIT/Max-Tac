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

public final class RecordController {

    private static final int SAMPLES = 1600;
    private static final int PRE = 8;
    private static final int QUIET = 3;
    private static final int MAX = 22;
    private static final int MIN_VOICE = 3;
    private static final long COOLDOWN = 3000L;
    private static final float TEST_DB = -48.0f;
    private static final float FLOOR_MIN = -44.0f;
    private static final float FLOOR_MAX = -24.0f;
    private static final float MARGIN = 12.0f;
    private static final float GAIN_MAX = 12.0f;

    public interface Listener {
        void level(float db);
        void hear(String text);
        void hit(String word);
        void error(String msg);
    }

    private final Context ctx;
    private final Listener listener;

    private volatile boolean active;
    private volatile float floor = -32.0f;
    private volatile List<String> targets = new ArrayList<>();
    private Thread worker;

    public RecordController(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    public boolean running() {
        return active;
    }

    public void gate(float db) {
        this.floor = db;
    }

    public void words(List<String> list) {
        this.targets = list == null ? new ArrayList<>() : new ArrayList<>(list);
    }

    public synchronized void start(OfflineRecognizer engine, List<String> list, float db, boolean test) {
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
        this.floor = db;
        this.active = true;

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

            short[] frame = new short[SAMPLES];
            short[][] ring = new short[PRE][SAMPLES];
            int head = 0;
            int size = 0;

            short[][] capture = new short[PRE + MAX][SAMPLES];
            int captured = 0;
            int voiced = 0;
            int loud = 0;
            int quiet = 0;
            boolean recording = false;
            float noise = -60.0f;
            long last = 0L;

            while (active && !Thread.currentThread().isInterrupted()) {
                int read = mic.read(frame, 0, SAMPLES);
                if (read <= 0) {
                    continue;
                }
                if (read < SAMPLES) {
                    Arrays.fill(frame, read, SAMPLES, (short) 0);
                }

                float db = dbfs(frame, read);
                if (listener != null) {
                    listener.level(db);
                }

                float gate = Math.max(FLOOR_MIN, Math.min(FLOOR_MAX, noise + MARGIN));
                float threshold = test ? TEST_DB : gate;
                float sustain = threshold - 5.0f;

                if (!recording) {
                    System.arraycopy(frame, 0, ring[head], 0, SAMPLES);
                    head = (head + 1) % PRE;
                    if (size < PRE) {
                        size++;
                    }

                    long now = System.currentTimeMillis();
                    if (db >= threshold && (test || (now - last) >= COOLDOWN)) {
                        recording = true;
                        captured = 0;
                        voiced = 0;
                        loud = 1;
                        quiet = 0;

                        int start = (head - size + PRE) % PRE;
                        for (int i = 0; i < size; i++) {
                            int idx = (start + i) % PRE;
                            System.arraycopy(ring[idx], 0, capture[captured++], 0, SAMPLES);
                        }
                        size = 0;
                    } else if (!test && db < threshold) {
                        noise = (noise * 0.96f) + (db * 0.04f);
                    }
                } else {
                    System.arraycopy(frame, 0, capture[captured++], 0, SAMPLES);
                    voiced++;

                    if (db >= sustain) {
                        quiet = 0;
                        loud++;
                    } else {
                        quiet++;
                    }

                    if (quiet >= QUIET || voiced >= MAX) {
                        recording = false;
                        int count = captured;
                        captured = 0;

                        if (test || loud >= MIN_VOICE) {
                            float[] samples = normalize(capture, count);
                            String raw = Sherpa.decode(engine, samples);
                            String text = Keyword.clean(raw);
                            if (!text.isEmpty() && listener != null) {
                                listener.hear(text);
                            }
                            String matched = test
                                    ? Keyword.match(text, targets)
                                    : Keyword.detect(text, targets);
                            if (matched != null) {
                                last = System.currentTimeMillis();
                                if (listener != null) {
                                    listener.hit(matched);
                                }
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

        int peak = 0;
        for (int f = 0; f < count; f++) {
            short[] buf = frames[f];
            for (int i = 0; i < SAMPLES; i++) {
                int abs = Math.abs((int) buf[i]);
                if (abs > peak) {
                    peak = abs;
                }
            }
        }

        // Smooth single gain over the entire utterance so attenuated audio stays crisp
        float gain = (peak >= 80 && peak < 14000) ? Math.min(GAIN_MAX, 20000.0f / peak) : 1.0f;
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

    private static float dbfs(short[] pcm, int count) {
        double sum = 0.0;
        for (int i = 0; i < count; i++) {
            double s = pcm[i];
            sum += s * s;
        }
        double rms = Math.sqrt(sum / Math.max(1, count));
        if (rms < 1.0) {
            return -90.0f;
        }
        return (float) (20.0 * Math.log10(rms / 32768.0f));
    }
}

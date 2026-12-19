package com.example.maxtac.controllers;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import androidx.core.content.ContextCompat;

import com.example.maxtac.utils.Keyword;
import com.example.maxtac.utils.Vosk;

import org.vosk.Model;
import org.vosk.Recognizer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class RecordController {

    private static final int FRAME_SAMPLES = 1600;
    private static final int RING_FRAMES = 10;
    private static final int WINDOW_FRAMES = 25;
    private static final int MAX_WINDOW_FRAMES = 40;
    private static final int LOUD_STREAK = 2;
    private static final long COOLDOWN_MS = 8000L;
    private static final float TEST_GATE_DB = -45.0f;

    public interface Listener {
        void level(float db);
        void hear(String text);
        void hit(String word);
        void error(String msg);
    }

    private final Context ctx;
    private final Listener listener;

    private volatile boolean active;
    private volatile float gateDb = -18.0f;
    private volatile List<String> targets = new ArrayList<>();
    private volatile boolean dirty;
    private Thread worker;

    public RecordController(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    public boolean running() {
        return active;
    }

    public void gate(float db) {
        this.gateDb = db;
    }

    public void words(List<String> list) {
        this.targets = list == null ? new ArrayList<>() : new ArrayList<>(list);
        this.dirty = true;
    }

    public synchronized void start(Model model, List<String> list, float db, boolean testMode) {
        if (active) {
            return;
        }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            if (listener != null) {
                listener.error("Thiếu quyền Micro (RECORD_AUDIO)");
            }
            return;
        }
        this.targets = list == null ? new ArrayList<>() : new ArrayList<>(list);
        this.gateDb = db;
        this.dirty = false;
        this.active = true;

        worker = new Thread(() -> loop(model, testMode), "maxtac-record");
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

    private void loop(Model model, boolean testMode) {
        AudioRecord mic = openMic();
        if (mic == null) {
            active = false;
            if (listener != null) {
                listener.error("Không mở được Micro");
            }
            return;
        }

        Recognizer rec = null;
        try {
            rec = Vosk.recognizer(model, targets, !testMode);
            mic.startRecording();

            short[] frame = new short[FRAME_SAMPLES];
            byte[] bytes = new byte[FRAME_SAMPLES * 2];
            short[][] ring = new short[RING_FRAMES][FRAME_SAMPLES];
            int ringHead = 0;
            int ringSize = 0;

            int streak = 0;
            int window = 0;
            int totalActive = 0;
            long lastHit = 0L;
            String lastPartial = "";

            while (active && !Thread.currentThread().isInterrupted()) {
                if (dirty) {
                    dirty = false;
                    rec.close();
                    rec = Vosk.recognizer(model, targets, !testMode);
                }

                int read = mic.read(frame, 0, FRAME_SAMPLES);
                if (read <= 0) {
                    continue;
                }

                float db = dbfs(frame, read);
                if (listener != null) {
                    listener.level(db);
                }

                float threshold = testMode ? TEST_GATE_DB : gateDb;
                int needStreak = testMode ? 1 : LOUD_STREAK;

                if (window == 0) {
                    System.arraycopy(frame, 0, ring[ringHead], 0, read);
                    if (read < FRAME_SAMPLES) {
                        Arrays.fill(ring[ringHead], read, FRAME_SAMPLES, (short) 0);
                    }
                    ringHead = (ringHead + 1) % RING_FRAMES;
                    if (ringSize < RING_FRAMES) {
                        ringSize++;
                    }

                    if (db >= threshold) {
                        streak++;
                    } else {
                        streak = 0;
                    }

                    long now = System.currentTimeMillis();
                    if (streak >= needStreak && (testMode || (now - lastHit) >= COOLDOWN_MS)) {
                        rec.reset();
                        lastPartial = "";
                        int startIdx = (ringHead - ringSize + RING_FRAMES) % RING_FRAMES;
                        for (int i = 0; i < ringSize; i++) {
                            int idx = (startIdx + i) % RING_FRAMES;
                            toBytes(ring[idx], FRAME_SAMPLES, bytes);
                            rec.acceptWaveForm(bytes, FRAME_SAMPLES * 2);
                        }
                        window = WINDOW_FRAMES;
                        totalActive = 0;
                        ringSize = 0;
                        streak = 0;
                    }
                } else {
                    toBytes(frame, read, bytes);
                    boolean done = rec.acceptWaveForm(bytes, read * 2);
                    totalActive++;

                    if (db >= threshold && totalActive < MAX_WINDOW_FRAMES) {
                        window = Math.max(window, 15);
                    } else {
                        window--;
                    }

                    String matched = null;
                    if (done) {
                        String json = rec.getResult();
                        emitHeard(json);
                        matched = Keyword.match(json, targets);
                    } else {
                        String partialJson = rec.getPartialResult();
                        String partialText = Keyword.extract(partialJson);
                        if (!partialText.isEmpty() && !partialText.equals(lastPartial)) {
                            lastPartial = partialText;
                            if (listener != null) {
                                listener.hear(partialText);
                            }
                        }
                        matched = Keyword.match(partialJson, targets);
                    }

                    if (matched != null) {
                        lastHit = System.currentTimeMillis();
                        window = 0;
                        totalActive = 0;
                        streak = 0;
                        rec.reset();
                        if (listener != null) {
                            listener.hit(matched);
                        }
                    } else if (window == 0 || totalActive >= MAX_WINDOW_FRAMES) {
                        String finalJson = rec.getFinalResult();
                        emitHeard(finalJson);
                        String finalHit = Keyword.match(finalJson, targets);
                        window = 0;
                        totalActive = 0;
                        streak = 0;
                        rec.reset();
                        if (finalHit != null) {
                            lastHit = System.currentTimeMillis();
                            if (listener != null) {
                                listener.hit(finalHit);
                            }
                        }
                    }
                }
            }
        } catch (Exception err) {
            if (active && listener != null) {
                listener.error("Lỗi nhận diện: " + err.getMessage());
            }
        } finally {
            active = false;
            if (rec != null) {
                try {
                    rec.close();
                } catch (Exception ignored) {
                }
            }
            try {
                if (mic.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    mic.stop();
                }
            } catch (Exception ignored) {
            }
            mic.release();
        }
    }

    private void emitHeard(String json) {
        if (listener == null) {
            return;
        }
        String text = Keyword.extract(json);
        if (!text.isEmpty() && !"[unk]".equals(text)) {
            listener.hear(text);
        }
    }

    @SuppressLint("MissingPermission")
    private AudioRecord openMic() {
        int minBytes = AudioRecord.getMinBufferSize(
                Vosk.RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
        );
        if (minBytes <= 0) {
            return null;
        }
        int bufBytes = Math.max(minBytes * 2, FRAME_SAMPLES * 2 * 4);
        int[] sources = new int[]{
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC
        };
        for (int src : sources) {
            try {
                AudioRecord rec = new AudioRecord(
                        src,
                        Vosk.RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufBytes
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
        return (float) (20.0 * Math.log10(rms / 32768.0));
    }

    private static void toBytes(short[] src, int count, byte[] dst) {
        for (int i = 0; i < count; i++) {
            short v = src[i];
            int j = i * 2;
            dst[j] = (byte) (v & 0xff);
            dst[j + 1] = (byte) ((v >> 8) & 0xff);
        }
    }
}

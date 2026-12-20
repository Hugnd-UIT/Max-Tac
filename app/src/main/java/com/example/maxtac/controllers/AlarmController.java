package com.example.maxtac.controllers;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

import com.example.maxtac.R;

public final class AlarmController {

    private static final int RATE = 16000;
    private static final int CYCLE = 1100;
    private static final long BLINK = 100L;
    private static final int GAIN_SIREN = 3000;
    private static final int GAIN_VOICE = 3500;
    public static final long LIMIT = 10 * 60 * 1000L;

    private final Context ctx;
    private final AudioManager audio;
    private final CameraManager camera;
    private final Vibrator vibe;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private static volatile AlarmController current;
    private volatile boolean running;
    private int volAlarm = -1;
    private int volMusic = -1;
    private String cam;
    private boolean lit;
    private Thread worker;
    private MediaPlayer player;
    private AudioTrack track;
    private Runnable done;

    private final Runnable stopper = () -> {
        Runnable cb = done;
        stop();
        if (cb != null) {
            cb.run();
        }
    };

    private final Runnable blinker = new Runnable() {
        @Override
        public void run() {
            if (!running || cam == null || camera == null) {
                return;
            }
            lit = !lit;
            torch(lit);
            handler.postDelayed(this, BLINK);
        }
    };

    public AlarmController(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.audio = (AudioManager) this.ctx.getSystemService(Context.AUDIO_SERVICE);
        this.camera = (CameraManager) this.ctx.getSystemService(Context.CAMERA_SERVICE);
        this.vibe = findVibe();
        this.cam = findCamera();
    }

    public static boolean ringing() {
        AlarmController inst = current;
        return inst != null && inst.active();
    }

    public static void halt() {
        AlarmController inst = current;
        if (inst != null) {
            inst.stop();
        }
    }

    public boolean active() {
        return running;
    }

    public synchronized void start() {
        start(null);
    }

    public synchronized void start(Runnable cb) {
        if (running) {
            return;
        }
        current = this;
        running = true;
        done = cb;
        boost();
        rumble(true);

        if (cam != null) {
            lit = false;
            handler.post(blinker);
        }
        handler.postDelayed(stopper, LIMIT);

        worker = new Thread(this::loop, "maxtac-alarm");
        worker.start();
    }

    public synchronized void stop() {
        running = false;
        if (current == this) {
            current = null;
        }
        done = null;
        handler.removeCallbacks(stopper);
        handler.removeCallbacks(blinker);
        lit = false;
        torch(false);
        rumble(false);

        quiet();

        Thread thread = worker;
        worker = null;
        if (thread != null) {
            thread.interrupt();
        }
        restore();
    }

    private void loop() {
        short[] pcm = tone();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();

        while (running && !Thread.currentThread().isInterrupted()) {
            peak();
            siren(pcm, attrs);
            if (!running) {
                break;
            }
            peak();
            voice();
            if (!running) {
                break;
            }
            voice();
        }
    }

    private void siren(short[] pcm, AudioAttributes attrs) {
        AudioTrack audioTrack = null;
        LoudnessEnhancer booster = null;
        Equalizer eq = null;
        try {
            int bytes = pcm.length * 2;
            audioTrack = new AudioTrack(
                    attrs,
                    new AudioFormat.Builder()
                            .setSampleRate(RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    bytes,
                    AudioTrack.MODE_STATIC,
                    AudioManager.AUDIO_SESSION_ID_GENERATE
            );
            track = audioTrack;
            int session = audioTrack.getAudioSessionId();
            booster = amplify(session, GAIN_SIREN);
            eq = eq(session);
            audioTrack.write(pcm, 0, pcm.length);
            audioTrack.play();

            long end = System.currentTimeMillis() + CYCLE;
            while (running && System.currentTimeMillis() < end) {
                Thread.sleep(40);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        } finally {
            track = null;
            drop(booster, eq);
            if (audioTrack != null) {
                try {
                    audioTrack.stop();
                } catch (Exception ignored) {
                }
                audioTrack.release();
            }
        }
    }

    private void voice() {
        MediaPlayer mp = null;
        LoudnessEnhancer booster = null;
        Equalizer eq = null;
        final Object lock = new Object();
        final boolean[] finished = new boolean[]{false};

        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            int session = audio != null
                    ? audio.generateAudioSessionId()
                    : AudioManager.AUDIO_SESSION_ID_GENERATE;
            mp = MediaPlayer.create(ctx, R.raw.raw_voice, attrs, session);
            if (mp == null) {
                return;
            }
            player = mp;
            mp.setVolume(1.0f, 1.0f);
            int id = mp.getAudioSessionId();
            booster = amplify(id, GAIN_VOICE);
            eq = eq(id);
            mp.setOnCompletionListener(src -> {
                synchronized (lock) {
                    finished[0] = true;
                    lock.notifyAll();
                }
            });
            mp.setOnErrorListener((src, what, extra) -> {
                synchronized (lock) {
                    finished[0] = true;
                    lock.notifyAll();
                }
                return true;
            });
            mp.start();

            synchronized (lock) {
                while (running && !finished[0]) {
                    lock.wait(120);
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        } finally {
            player = null;
            drop(booster, eq);
            if (mp != null) {
                try {
                    if (mp.isPlaying()) {
                        mp.stop();
                    }
                } catch (Exception ignored) {
                }
                mp.release();
            }
        }
    }

    private void quiet() {
        AudioTrack audioTrack = track;
        if (audioTrack != null) {
            try {
                audioTrack.pause();
                audioTrack.flush();
            } catch (Exception ignored) {
            }
        }
        MediaPlayer mp = player;
        if (mp != null) {
            try {
                if (mp.isPlaying()) {
                    mp.stop();
                }
            } catch (Exception ignored) {
            }
        }
    }

    private short[] tone() {
        int total = (RATE * CYCLE) / 1000;
        short[] pcm = new short[total];
        int sweep = (RATE * 220) / 1000;
        double phase = 0.0;
        double sub = 0.0;
        for (int i = 0; i < total; i++) {
            // Fast aggressive yelp sweep (1800 Hz <-> 4100 Hz) + sub-harmonic body
            int pos = i % sweep;
            double half = sweep * 0.5;
            double tri = 1.0 - Math.abs((pos - half) / half);
            double freq = 1800.0 + (2300.0 * tri);
            phase += (2.0 * Math.PI * freq) / RATE;
            sub += (2.0 * Math.PI * (freq * 0.5)) / RATE;
            double wave = (Math.tanh(6.0 * Math.sin(phase)) * 0.72)
                    + (Math.tanh(4.0 * Math.sin(sub)) * 0.28);
            pcm[i] = (short) Math.max(-32767.0, Math.min(32767.0, wave * 32700.0));
        }
        return pcm;
    }

    private void boost() {
        if (audio == null) {
            return;
        }
        try {
            volAlarm = audio.getStreamVolume(AudioManager.STREAM_ALARM);
        } catch (SecurityException ignored) {
            volAlarm = -1;
        }
        try {
            volMusic = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        } catch (SecurityException ignored) {
            volMusic = -1;
        }
        peak();
    }

    private void peak() {
        if (audio == null) {
            return;
        }
        int[] streams = new int[]{
                AudioManager.STREAM_ALARM,
                AudioManager.STREAM_MUSIC,
                AudioManager.STREAM_RING
        };
        for (int stream : streams) {
            try {
                audio.setStreamVolume(stream, audio.getStreamMaxVolume(stream), 0);
            } catch (SecurityException ignored) {
            }
        }
    }

    private static LoudnessEnhancer amplify(int session, int gain) {
        try {
            LoudnessEnhancer booster = new LoudnessEnhancer(session);
            booster.setTargetGain(gain);
            booster.setEnabled(true);
            return booster;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Equalizer eq(int session) {
        try {
            Equalizer eq = new Equalizer(100, session);
            short max = eq.getBandLevelRange()[1];
            short bands = eq.getNumberOfBands();
            for (short b = 0; b < bands; b++) {
                eq.setBandLevel(b, max);
            }
            eq.setEnabled(true);
            return eq;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void drop(LoudnessEnhancer booster, Equalizer eq) {
        if (booster != null) {
            try {
                booster.release();
            } catch (Exception ignored) {
            }
        }
        if (eq != null) {
            try {
                eq.release();
            } catch (Exception ignored) {
            }
        }
    }

    @SuppressWarnings("deprecation")
    private Vibrator findVibe() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            return vm != null ? vm.getDefaultVibrator() : null;
        }
        return (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
    }

    @SuppressWarnings("deprecation")
    private void rumble(boolean on) {
        if (vibe == null || !vibe.hasVibrator()) {
            return;
        }
        try {
            if (!on) {
                vibe.cancel();
                return;
            }
            long[] pattern = new long[]{0, 480, 50};
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                VibrationEffect effect = VibrationEffect.createWaveform(pattern, 0);
                VibrationAttributes attrs = new VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_ALARM)
                        .build();
                vibe.vibrate(effect, attrs);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                VibrationEffect effect = VibrationEffect.createWaveform(pattern, 0);
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .build();
                vibe.vibrate(effect, attrs);
            } else {
                vibe.vibrate(pattern, 0);
            }
        } catch (Exception ignored) {
        }
    }

    private void restore() {
        if (audio == null) {
            return;
        }
        if (volAlarm >= 0) {
            try {
                audio.setStreamVolume(AudioManager.STREAM_ALARM, volAlarm, 0);
            } catch (SecurityException ignored) {
            }
            volAlarm = -1;
        }
        if (volMusic >= 0) {
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, volMusic, 0);
            } catch (SecurityException ignored) {
            }
            volMusic = -1;
        }
    }

    private String findCamera() {
        if (camera == null) {
            return null;
        }
        try {
            for (String id : camera.getCameraIdList()) {
                CameraCharacteristics info = camera.getCameraCharacteristics(id);
                Boolean flash = info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = info.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash)
                        && (facing == null || facing == CameraCharacteristics.LENS_FACING_BACK)) {
                    return id;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void torch(boolean on) {
        if (camera == null || cam == null) {
            return;
        }
        try {
            camera.setTorchMode(cam, on);
        } catch (Exception ignored) {
        }
    }
}

package com.example.maxtac.controllers;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Handler;
import android.os.Looper;

import com.example.maxtac.R;

public final class AlarmController {

    private static final int RATE = 16000;
    private static final int CYCLE = 900;
    private static final long BLINK = 240L;
    public static final long LIMIT = 10 * 60 * 1000L;

    private final Context ctx;
    private final AudioManager audio;
    private final CameraManager camera;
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
            siren(pcm, attrs);
            if (!running) {
                break;
            }
            voice();
            if (!running) {
                break;
            }
            voice();
        }
    }

    private void siren(short[] pcm, AudioAttributes attrs) {
        AudioTrack audioTrack = null;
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
            audioTrack.write(pcm, 0, pcm.length);
            audioTrack.play();

            long end = System.currentTimeMillis() + CYCLE;
            while (running && System.currentTimeMillis() < end) {
                Thread.sleep(60);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        } finally {
            track = null;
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
            try {
                booster = new LoudnessEnhancer(mp.getAudioSessionId());
                booster.setTargetGain(1200);
                booster.setEnabled(true);
            } catch (Exception ignored) {
            }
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
                    lock.wait(200);
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        } finally {
            player = null;
            if (booster != null) {
                try {
                    booster.release();
                } catch (Exception ignored) {
                }
            }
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
        int step = (RATE * 160) / 1000;
        double phase = 0.0;
        for (int i = 0; i < total; i++) {
            double freq = ((i / step) % 2 == 0) ? 2750.0 : 3400.0;
            phase += (2.0 * Math.PI * freq) / RATE;
            pcm[i] = (short) (Math.sin(phase) * 32000.0);
        }
        return pcm;
    }

    private void boost() {
        if (audio == null) {
            return;
        }
        try {
            volAlarm = audio.getStreamVolume(AudioManager.STREAM_ALARM);
            audio.setStreamVolume(
                    AudioManager.STREAM_ALARM,
                    audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                    0
            );
        } catch (SecurityException ignored) {
            volAlarm = -1;
        }
        try {
            volMusic = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            audio.setStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                    0
            );
        } catch (SecurityException ignored) {
            volMusic = -1;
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

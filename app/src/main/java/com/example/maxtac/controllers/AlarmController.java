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

    private static final int SIREN_RATE = 16000;
    private static final int SIREN_MS = 900;
    private static final long FLASH_MS = 240L;
    public static final long DURATION_MS = 10 * 60 * 1000L;

    private final Context ctx;
    private final AudioManager audio;
    private final CameraManager camera;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private static volatile AlarmController current;
    private volatile boolean running;
    private int savedAlarmVol = -1;
    private int savedMusicVol = -1;
    private String flashCam;
    private boolean torchOn;
    private Thread soundThread;
    private MediaPlayer activePlayer;
    private AudioTrack activeTrack;
    private Runnable onDone;

    private final Runnable autoStopTask = () -> {
        Runnable cb = onDone;
        stop();
        if (cb != null) {
            cb.run();
        }
    };

    private final Runnable flashTask = new Runnable() {
        @Override
        public void run() {
            if (!running || flashCam == null || camera == null) {
                return;
            }
            torchOn = !torchOn;
            setTorch(torchOn);
            handler.postDelayed(this, FLASH_MS);
        }
    };

    public AlarmController(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.audio = (AudioManager) this.ctx.getSystemService(Context.AUDIO_SERVICE);
        this.camera = (CameraManager) this.ctx.getSystemService(Context.CAMERA_SERVICE);
        this.flashCam = findFlashCamera();
    }

    public static boolean isRinging() {
        AlarmController inst = current;
        return inst != null && inst.active();
    }

    public static void stopAll() {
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

    public synchronized void start(Runnable doneCallback) {
        if (running) {
            return;
        }
        current = this;
        running = true;
        onDone = doneCallback;
        boostVolume();

        if (flashCam != null) {
            torchOn = false;
            handler.post(flashTask);
        }
        handler.postDelayed(autoStopTask, DURATION_MS);

        soundThread = new Thread(this::soundLoop, "maxtac-alarm");
        soundThread.start();
    }

    public synchronized void stop() {
        running = false;
        if (current == this) {
            current = null;
        }
        onDone = null;
        handler.removeCallbacks(autoStopTask);
        handler.removeCallbacks(flashTask);
        torchOn = false;
        setTorch(false);

        stopAudioObjects();

        Thread thread = soundThread;
        soundThread = null;
        if (thread != null) {
            thread.interrupt();
        }
        restoreVolume();
    }

    private void soundLoop() {
        short[] sirenPcm = buildSiren();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();

        while (running && !Thread.currentThread().isInterrupted()) {
            playSiren(sirenPcm, attrs);
            if (!running) {
                break;
            }
            playVoice();
            if (!running) {
                break;
            }
            playVoice();
        }
    }

    private void playSiren(short[] pcm, AudioAttributes attrs) {
        AudioTrack track = null;
        try {
            int bytes = pcm.length * 2;
            track = new AudioTrack(
                    attrs,
                    new AudioFormat.Builder()
                            .setSampleRate(SIREN_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    bytes,
                    AudioTrack.MODE_STATIC,
                    AudioManager.AUDIO_SESSION_ID_GENERATE
            );
            activeTrack = track;
            track.write(pcm, 0, pcm.length);
            track.play();

            long end = System.currentTimeMillis() + SIREN_MS;
            while (running && System.currentTimeMillis() < end) {
                Thread.sleep(60);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        } finally {
            activeTrack = null;
            if (track != null) {
                try {
                    track.stop();
                } catch (Exception ignored) {
                }
                track.release();
            }
        }
    }

    private void playVoice() {
        MediaPlayer player = null;
        LoudnessEnhancer booster = null;
        final Object done = new Object();
        final boolean[] finished = new boolean[]{false};

        try {
            AudioAttributes voiceAttrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            int sessionId = audio != null
                    ? audio.generateAudioSessionId()
                    : AudioManager.AUDIO_SESSION_ID_GENERATE;
            player = MediaPlayer.create(ctx, R.raw.raw_voice, voiceAttrs, sessionId);
            if (player == null) {
                return;
            }
            activePlayer = player;
            player.setVolume(1.0f, 1.0f);
            try {
                booster = new LoudnessEnhancer(player.getAudioSessionId());
                booster.setTargetGain(1200);
                booster.setEnabled(true);
            } catch (Exception ignored) {
            }
            player.setOnCompletionListener(mp -> {
                synchronized (done) {
                    finished[0] = true;
                    done.notifyAll();
                }
            });
            player.setOnErrorListener((mp, what, extra) -> {
                synchronized (done) {
                    finished[0] = true;
                    done.notifyAll();
                }
                return true;
            });
            player.start();

            synchronized (done) {
                while (running && !finished[0]) {
                    done.wait(200);
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        } finally {
            activePlayer = null;
            if (booster != null) {
                try {
                    booster.release();
                } catch (Exception ignored) {
                }
            }
            if (player != null) {
                try {
                    if (player.isPlaying()) {
                        player.stop();
                    }
                } catch (Exception ignored) {
                }
                player.release();
            }
        }
    }

    private void stopAudioObjects() {
        AudioTrack track = activeTrack;
        if (track != null) {
            try {
                track.pause();
                track.flush();
            } catch (Exception ignored) {
            }
        }
        MediaPlayer player = activePlayer;
        if (player != null) {
            try {
                if (player.isPlaying()) {
                    player.stop();
                }
            } catch (Exception ignored) {
            }
        }
    }

    private short[] buildSiren() {
        int total = (SIREN_RATE * SIREN_MS) / 1000;
        short[] pcm = new short[total];
        int switchSamples = (SIREN_RATE * 160) / 1000;
        double phase = 0.0;
        for (int i = 0; i < total; i++) {
            double freq = ((i / switchSamples) % 2 == 0) ? 2750.0 : 3400.0;
            phase += (2.0 * Math.PI * freq) / SIREN_RATE;
            pcm[i] = (short) (Math.sin(phase) * 32000.0);
        }
        return pcm;
    }

    private void boostVolume() {
        if (audio == null) {
            return;
        }
        try {
            savedAlarmVol = audio.getStreamVolume(AudioManager.STREAM_ALARM);
            audio.setStreamVolume(
                    AudioManager.STREAM_ALARM,
                    audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                    0
            );
        } catch (SecurityException ignored) {
            savedAlarmVol = -1;
        }
        try {
            savedMusicVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            audio.setStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                    0
            );
        } catch (SecurityException ignored) {
            savedMusicVol = -1;
        }
    }

    private void restoreVolume() {
        if (audio == null) {
            return;
        }
        if (savedAlarmVol >= 0) {
            try {
                audio.setStreamVolume(AudioManager.STREAM_ALARM, savedAlarmVol, 0);
            } catch (SecurityException ignored) {
            }
            savedAlarmVol = -1;
        }
        if (savedMusicVol >= 0) {
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, savedMusicVol, 0);
            } catch (SecurityException ignored) {
            }
            savedMusicVol = -1;
        }
    }

    private String findFlashCamera() {
        if (camera == null) {
            return null;
        }
        try {
            for (String id : camera.getCameraIdList()) {
                CameraCharacteristics info = camera.getCameraCharacteristics(id);
                Boolean hasFlash = info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = info.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(hasFlash)
                        && (facing == null || facing == CameraCharacteristics.LENS_FACING_BACK)) {
                    return id;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void setTorch(boolean on) {
        if (camera == null || flashCam == null) {
            return;
        }
        try {
            camera.setTorchMode(flashCam, on);
        } catch (Exception ignored) {
        }
    }
}

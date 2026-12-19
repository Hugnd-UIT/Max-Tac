package com.example.maxtac;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

public final class SplashActivity extends AppCompatActivity {

    private static final long DELAY_MS = 1000L;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable goTask;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        EdgeToEdge.enable(this);
        WindowInsetsControllerCompat bars =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(true);
        bars.setAppearanceLightNavigationBars(true);
        setContentView(R.layout.activity_splash);

        View box = findViewById(R.id.splashCenter);
        box.setAlpha(0f);
        box.setScaleX(0.92f);
        box.setScaleY(0.92f);
        box.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(400L)
                .start();

        goTask = () -> {
            startActivity(new Intent(this, MainActivity.class));
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            finish();
        };
        handler.postDelayed(goTask, DELAY_MS);
    }

    @Override
    protected void onDestroy() {
        if (goTask != null) {
            handler.removeCallbacks(goTask);
        }
        super.onDestroy();
    }
}

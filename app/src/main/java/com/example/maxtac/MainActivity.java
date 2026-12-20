package com.example.maxtac;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import com.example.maxtac.controllers.RecordController;
import com.example.maxtac.services.GuardianService;
import com.example.maxtac.services.WidgetService;
import com.example.maxtac.utils.Keyword;
import com.example.maxtac.utils.Lang;
import com.example.maxtac.utils.Prefs;
import com.example.maxtac.utils.Sherpa;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

public final class MainActivity extends AppCompatActivity {

    public static final String ASK = "ask_mic";

    private Prefs prefs;
    private RecordController tester;

    private RelativeLayout pill;
    private ImageView dot;
    private TextView badge;

    private RelativeLayout toggle;
    private View glow;
    private ObjectAnimator pulse;
    private TextView label;
    private TextView hero;
    private TextView sub;

    private EditText inputKey;
    private MaterialButton test;
    private View row;
    private ImageView icon;
    private TextView result;

    private SwitchMaterial sms;
    private EditText inputPhone;
    private ScrollView scroll;

    private DrawerLayout drawer;
    private TextView langValue;
    private TextView langBadge;
    private TextView powerValue;
    private TextView powerBadge;

    private boolean testing;
    private boolean pending;
    private long asked;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Lang.wrap(base));
    }

    private final ActivityResultLauncher<String[]> launcher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), res -> {
                if (allowed()) {
                    if (pending) {
                        pending = false;
                        GuardianService.start(this);
                        prompt();
                    }
                } else {
                    long elapsed = System.currentTimeMillis() - asked;
                    boolean rationale = ActivityCompat.shouldShowRequestPermissionRationale(
                            this, Manifest.permission.RECORD_AUDIO);
                    if (elapsed <= 350L && !rationale) {
                        dialog();
                    } else {
                        pending = false;
                        Toast.makeText(this, R.string.toast_need_mic, Toast.LENGTH_SHORT).show();
                    }
                }
            });

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (intent == null) {
                return;
            }
            String action = intent.getAction();
            if (GuardianService.STATE.equals(action)) {
                boolean armed = intent.getBooleanExtra(GuardianService.ARMED, false);
                String status = intent.getStringExtra(GuardianService.STATUS);
                render(armed, status);
            }
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        EdgeToEdge.enable(this);
        WindowInsetsControllerCompat ctrl =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        ctrl.setAppearanceLightStatusBars(true);
        ctrl.setAppearanceLightNavigationBars(true);
        setContentView(R.layout.activity_main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime()
            );
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.drawerPanel), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            int pad = Math.round(20 * getResources().getDisplayMetrics().density);
            v.setPadding(pad, bars.top + pad, bars.right + pad, bars.bottom + pad);
            return insets;
        });

        prefs = new Prefs(this);
        views();
        events();
        load();
        setup();
        ask(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        ask(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pending && allowed()) {
            pending = false;
            GuardianService.start(this);
            prompt();
        }
        render(GuardianService.running(), null);
        greet();
        power();
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter();
        filter.addAction(GuardianService.STATE);
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        render(GuardianService.running(), null);
    }

    @Override
    protected void onStop() {
        unregisterReceiver(receiver);
        if (pulse != null) {
            pulse.cancel();
            pulse = null;
        }
        halt();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (pulse != null) {
            pulse.cancel();
            pulse = null;
        }
        super.onDestroy();
    }

    private void views() {
        drawer = findViewById(R.id.drawer);
        langValue = findViewById(R.id.langValue);
        langBadge = findViewById(R.id.langBadge);
        powerValue = findViewById(R.id.powerValue);
        powerBadge = findViewById(R.id.powerBadge);

        scroll = findViewById(R.id.main);
        pill = findViewById(R.id.statusPill);
        dot = findViewById(R.id.statusDot);
        badge = findViewById(R.id.statusBadgeText);

        toggle = findViewById(R.id.toggleBtn);
        glow = findViewById(R.id.heroGlow);
        label = findViewById(R.id.toggleLabel);
        hero = findViewById(R.id.heroStatus);
        sub = findViewById(R.id.greetingSub);

        inputKey = findViewById(R.id.keyInput);
        test = findViewById(R.id.testBtn);
        row = findViewById(R.id.testResultRow);
        icon = findViewById(R.id.testResultIcon);
        result = findViewById(R.id.testResultText);

        sms = findViewById(R.id.smsSwitch);
        inputPhone = findViewById(R.id.phoneInput);
    }

    private void events() {
        findViewById(R.id.menuBtn).setOnClickListener(v -> drawer.openDrawer(GravityCompat.END));
        findViewById(R.id.closeMenuBtn).setOnClickListener(v -> drawer.closeDrawer(GravityCompat.END));
        findViewById(R.id.langBtn).setOnClickListener(v -> choose());
        findViewById(R.id.powerBtn).setOnClickListener(v -> {
            if (exempt()) {
                Toast.makeText(this, R.string.power_toast, Toast.LENGTH_SHORT).show();
            } else {
                battery();
            }
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (drawer != null && drawer.isDrawerOpen(GravityCompat.END)) {
                    drawer.closeDrawer(GravityCompat.END);
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        toggle.setOnClickListener(v -> arm());

        findViewById(R.id.saveKeyBtn).setOnClickListener(v -> save());
        test.setOnClickListener(v -> probe());

        sms.setOnCheckedChangeListener((btn, checked) -> {
            prefs.sms(checked);
            WidgetService.refresh(this);
        });

        findViewById(R.id.savePhoneBtn).setOnClickListener(v -> {
            String phone = inputPhone.getText().toString().trim();
            prefs.phone(phone);
            WidgetService.refresh(this);
            if (!phone.isEmpty()) {
                request();
            }
            Toast.makeText(
                    this,
                    phone.isEmpty()
                            ? getString(R.string.toast_phone_cleared)
                            : getString(R.string.toast_phone_saved, phone),
                    Toast.LENGTH_SHORT
            ).show();
        });

        inputPhone.setOnFocusChangeListener((v, focused) -> {
            if (focused && scroll != null && scroll.getChildCount() > 0) {
                scroll.postDelayed(() ->
                        scroll.smoothScrollTo(0, scroll.getChildAt(0).getHeight()), 240L);
            }
        });
    }

    private void load() {
        boolean vi = Prefs.VI.equals(prefs.lang());
        langValue.setText(vi ? R.string.lang_vi : R.string.lang_en);
        langBadge.setText(vi ? "VI" : "EN");
        inputKey.setText(prefs.raw());
        inputPhone.setText(prefs.phone());
        sms.setChecked(prefs.sms());
        render(GuardianService.running(), null);
        greet();
        power();
    }

    private void greet() {
        if (sub == null) {
            return;
        }
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int id;
        if (hour >= 5 && hour < 11) {
            id = R.string.greet_morning;
        } else if (hour >= 11 && hour < 14) {
            id = R.string.greet_noon;
        } else if (hour >= 14 && hour < 18) {
            id = R.string.greet_afternoon;
        } else {
            id = R.string.greet_evening;
        }
        sub.setText(id);
    }

    private void setup() {
        tester = new RecordController(this, new RecordController.Listener() {
            @Override
            public void hear(String text) {
                runOnUiThread(() -> {
                    icon.setImageResource(R.drawable.ic_mic);
                    icon.setImageTintList(
                            ColorStateList.valueOf(ContextCompat.getColor(MainActivity.this, R.color.accent_blue))
                    );
                    result.setText(getString(R.string.test_heard, text));
                    result.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.text_primary));
                });
            }

            @Override
            public void hit(String word) {
                runOnUiThread(() -> {
                    icon.setImageResource(R.drawable.ic_check);
                    icon.setImageTintList(
                            ColorStateList.valueOf(ContextCompat.getColor(MainActivity.this, R.color.armed_green_dark))
                    );
                    result.setText(getString(R.string.test_matched, word));
                    result.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.armed_green_dark));
                });
            }

            @Override
            public void error(String msg) {
                runOnUiThread(() -> {
                    halt();
                    result.setText(msg);
                });
            }
        });
    }

    private void arm() {
        halt();
        if (GuardianService.running()) {
            GuardianService.stop(this);
            return;
        }
        if (!allowed()) {
            pending = true;
            request();
            return;
        }
        GuardianService.start(this);
        prompt();
    }

    private void save() {
        String raw = inputKey.getText().toString().trim();
        prefs.keyword(raw);
        GuardianService.reload(this);
        WidgetService.refresh(this);
        if (raw.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_default_key, prefs.keyword()), Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, getString(R.string.toast_saved_key, raw), Toast.LENGTH_SHORT).show();
        }
    }

    private void probe() {
        if (testing) {
            halt();
            return;
        }
        if (GuardianService.running()) {
            GuardianService.stop(this);
        }
        if (!allowed()) {
            request();
            return;
        }
        save();
        testing = true;
        test.setText(R.string.btn_stop_test);
        row.setVisibility(View.VISIBLE);
        icon.setImageResource(R.drawable.ic_mic);
        icon.setImageTintList(
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent_blue))
        );
        result.setText(R.string.test_loading);
        result.setTextColor(ContextCompat.getColor(this, R.color.accent_blue));

        Sherpa.load(this, new Sherpa.Callback() {
            @Override
            public void ready(OfflineRecognizer engine) {
                runOnUiThread(() -> {
                    if (!testing) {
                        if (!GuardianService.running()) {
                            Sherpa.release();
                        }
                        return;
                    }
                    result.setText(getString(R.string.test_speak, prefs.keyword()));
                    tester.start(engine, Keyword.split(prefs.keyword()), true);
                });
            }

            @Override
            public void fail(Exception err) {
                runOnUiThread(() -> {
                    halt();
                    result.setText(getString(R.string.test_load_error, err.getMessage()));
                });
            }
        });
    }

    private void halt() {
        testing = false;
        if (tester != null) {
            tester.stop();
        }
        if (!GuardianService.running()) {
            Sherpa.release();
        }
        if (test != null) {
            test.setText(R.string.btn_test_key);
        }
    }

    private void render(boolean armed, String status) {
        if (armed) {
            pill.setBackgroundResource(R.drawable.bg_pill_status_armed);
            dot.setImageResource(R.drawable.dot_armed);
            badge.setText(R.string.status_armed);
            badge.setTextColor(ContextCompat.getColor(this, R.color.armed_green_dark));

            toggle.setBackgroundResource(R.drawable.bg_hero_armed);
            toggle.setElevation(10f * getResources().getDisplayMetrics().density);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                int green = ContextCompat.getColor(this, R.color.armed_green);
                toggle.setOutlineAmbientShadowColor(green);
                toggle.setOutlineSpotShadowColor(green);
            }
            glow.setVisibility(View.VISIBLE);
            if (pulse == null) {
                pulse = ObjectAnimator.ofPropertyValuesHolder(
                        glow,
                        PropertyValuesHolder.ofFloat(View.SCALE_X, 0.94f, 1.08f),
                        PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1.08f),
                        PropertyValuesHolder.ofFloat(View.ALPHA, 0.65f, 1.0f)
                );
                pulse.setDuration(1300L);
                pulse.setRepeatMode(ValueAnimator.REVERSE);
                pulse.setRepeatCount(ValueAnimator.INFINITE);
                pulse.start();
            }
            label.setText(R.string.btn_disarm);
            hero.setText(status != null ? status : getString(R.string.hero_armed, prefs.keyword()));
            hero.setTextColor(ContextCompat.getColor(this, R.color.armed_green_dark));
        } else {
            if (pulse != null) {
                pulse.cancel();
                pulse = null;
            }
            glow.setVisibility(View.GONE);
            toggle.setElevation(0f);
            pill.setBackgroundResource(R.drawable.bg_pill_status_idle);
            dot.setImageResource(R.drawable.dot_idle);
            badge.setText(R.string.status_idle);
            badge.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));

            toggle.setBackgroundResource(R.drawable.bg_hero_idle);
            label.setText(R.string.btn_arm);
            hero.setText(status != null ? status : getString(R.string.hero_idle));
            hero.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        }
    }

    private void choose() {
        View view = getLayoutInflater().inflate(R.layout.dialog_lang, null);
        View optEn = view.findViewById(R.id.optEn);
        View optVi = view.findViewById(R.id.optVi);
        View checkEn = view.findViewById(R.id.checkEn);
        View checkVi = view.findViewById(R.id.checkVi);

        boolean vi = Prefs.VI.equals(prefs.lang());
        optEn.setBackgroundResource(vi ? R.drawable.bg_input : R.drawable.bg_lang_selected);
        optVi.setBackgroundResource(vi ? R.drawable.bg_lang_selected : R.drawable.bg_input);
        checkEn.setVisibility(vi ? View.GONE : View.VISIBLE);
        checkVi.setVisibility(vi ? View.VISIBLE : View.GONE);

        AlertDialog box = new AlertDialog.Builder(this)
                .setView(view)
                .create();
        if (box.getWindow() != null) {
            box.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        optEn.setOnClickListener(v -> pick(box, Prefs.EN));
        optVi.setOnClickListener(v -> pick(box, Prefs.VI));
        view.findViewById(R.id.langCloseBtn).setOnClickListener(v -> box.dismiss());
        box.show();
    }

    private void pick(AlertDialog box, String code) {
        box.dismiss();
        if (!code.equals(prefs.lang())) {
            prefs.lang(code);
            if (drawer != null) {
                drawer.closeDrawer(GravityCompat.END, false);
            }
            GuardianService.reload(this);
            WidgetService.refresh(this);
            recreate();
        }
    }

    private boolean exempt() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        return pm == null || pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void power() {
        if (powerValue == null || powerBadge == null) {
            return;
        }
        if (exempt()) {
            powerValue.setText(R.string.power_ready);
            powerBadge.setText(R.string.power_ok);
            powerBadge.setBackgroundResource(R.drawable.bg_pill_status_armed);
            powerBadge.setTextColor(ContextCompat.getColor(this, R.color.armed_green_dark));
        } else {
            powerValue.setText(R.string.power_off);
            powerBadge.setText(R.string.power_ask);
            powerBadge.setBackgroundResource(R.drawable.bg_pill_status_idle);
            powerBadge.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        }
    }

    private void prompt() {
        if (!exempt() && !prefs.asked()) {
            prefs.asked(true);
            battery();
        }
    }

    private void battery() {
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception err) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception fallback) {
                Intent details = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                details.setData(Uri.fromParts("package", getPackageName(), null));
                startActivity(details);
            }
        }
    }

    private boolean allowed() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void ask(Intent intent) {
        if (intent != null && intent.getBooleanExtra(ASK, false) && !allowed()) {
            pending = true;
            request();
        }
    }

    private void request() {
        List<String> need = new ArrayList<>();
        String[] perms = new String[]{
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.SEND_SMS,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        };
        for (String p : perms) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                need.add(p);
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }

        if (!need.isEmpty()) {
            asked = System.currentTimeMillis();
            launcher.launch(need.toArray(new String[0]));
        }
    }

    private void dialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.mic_dialog_title)
                .setMessage(R.string.mic_dialog_msg)
                .setPositiveButton(R.string.btn_open_settings, (d, w) -> {
                    Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    intent.setData(Uri.fromParts("package", getPackageName(), null));
                    startActivity(intent);
                })
                .setNegativeButton(R.string.btn_close, (d, w) -> pending = false)
                .show();
    }
}

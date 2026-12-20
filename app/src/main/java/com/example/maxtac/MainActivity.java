package com.example.maxtac;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.example.maxtac.controllers.RecordController;
import com.example.maxtac.services.GuardianService;
import com.example.maxtac.services.WidgetService;
import com.example.maxtac.utils.Keyword;
import com.example.maxtac.utils.Prefs;
import com.example.maxtac.utils.Sherpa;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;

import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends AppCompatActivity {

    public static final String ASK = "ask_mic";

    private Prefs prefs;
    private RecordController tester;

    private RelativeLayout pill;
    private ImageView dot;
    private TextView badge;

    private RelativeLayout toggle;
    private TextView label;
    private TextView hero;

    private EditText inputKey;
    private MaterialButton test;
    private View row;
    private ImageView icon;
    private TextView result;

    private SwitchMaterial sms;
    private EditText inputPhone;
    private ScrollView scroll;

    private boolean testing;
    private boolean pending;
    private long asked;

    private final ActivityResultLauncher<String[]> launcher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), res -> {
                if (allowed()) {
                    if (pending) {
                        pending = false;
                        GuardianService.start(this);
                    }
                } else {
                    long elapsed = System.currentTimeMillis() - asked;
                    boolean rationale = ActivityCompat.shouldShowRequestPermissionRationale(
                            this, Manifest.permission.RECORD_AUDIO);
                    if (elapsed <= 350L && !rationale) {
                        dialog();
                    } else {
                        pending = false;
                        Toast.makeText(this, "Cần quyền Micro để bật Max Tac", Toast.LENGTH_SHORT).show();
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
        }
        render(GuardianService.running(), null);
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
        halt();
        super.onStop();
    }

    private void views() {
        scroll = findViewById(R.id.main);
        pill = findViewById(R.id.statusPill);
        dot = findViewById(R.id.statusDot);
        badge = findViewById(R.id.statusBadgeText);

        toggle = findViewById(R.id.toggleBtn);
        label = findViewById(R.id.toggleLabel);
        hero = findViewById(R.id.heroStatus);

        inputKey = findViewById(R.id.keyInput);
        test = findViewById(R.id.testBtn);
        row = findViewById(R.id.testResultRow);
        icon = findViewById(R.id.testResultIcon);
        result = findViewById(R.id.testResultText);

        sms = findViewById(R.id.smsSwitch);
        inputPhone = findViewById(R.id.phoneInput);
    }

    private void events() {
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
                    phone.isEmpty() ? "Đã xóa SĐT SOS" : "Đã lưu SĐT SOS: " + phone,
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
        inputKey.setText(prefs.raw());
        inputPhone.setText(prefs.phone());
        sms.setChecked(prefs.sms());
        render(GuardianService.running(), null);
    }

    private void setup() {
        tester = new RecordController(this, new RecordController.Listener() {
            @Override
            public void level(float db) {
            }

            @Override
            public void hear(String text) {
                runOnUiThread(() -> {
                    icon.setImageResource(R.drawable.ic_mic);
                    icon.setImageTintList(
                            ColorStateList.valueOf(ContextCompat.getColor(MainActivity.this, R.color.accent_blue))
                    );
                    result.setText("Nghe được: " + text);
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
                    result.setText("Nhận đúng từ khóa: " + word);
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
    }

    private void save() {
        String raw = inputKey.getText().toString().trim();
        prefs.keyword(raw);
        GuardianService.reload(this);
        WidgetService.refresh(this);
        if (raw.isEmpty()) {
            Toast.makeText(this, "Đang dùng mặc định: " + prefs.keyword(), Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "Đã lưu từ khóa: " + raw, Toast.LENGTH_SHORT).show();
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
        test.setText("Dừng test");
        row.setVisibility(View.VISIBLE);
        icon.setImageResource(R.drawable.ic_mic);
        icon.setImageTintList(
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent_blue))
        );
        result.setText("Đang tải AI để nghe thử...");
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
                    result.setText("Hãy nói to: " + prefs.keyword());
                    tester.start(engine, Keyword.split(prefs.keyword()), prefs.threshold(), true);
                });
            }

            @Override
            public void fail(Exception err) {
                runOnUiThread(() -> {
                    halt();
                    result.setText("Lỗi tải AI: " + err.getMessage());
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
            test.setText("Test từ khóa");
        }
    }

    private void render(boolean armed, String status) {
        if (armed) {
            pill.setBackgroundResource(R.drawable.bg_pill_status_armed);
            dot.setImageResource(R.drawable.dot_armed);
            badge.setText("ĐANG HOẠT ĐỘNG");
            badge.setTextColor(ContextCompat.getColor(this, R.color.armed_green_dark));

            toggle.setBackgroundResource(R.drawable.bg_hero_armed);
            label.setText("TẮT MAX TAC");
            hero.setText(status != null ? status : "Đang canh mật mã: " + prefs.keyword());
            hero.setTextColor(ContextCompat.getColor(this, R.color.armed_green_dark));
        } else {
            pill.setBackgroundResource(R.drawable.bg_pill_status_idle);
            dot.setImageResource(R.drawable.dot_idle);
            badge.setText("KHÔNG HOẠT ĐỘNG");
            badge.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));

            toggle.setBackgroundResource(R.drawable.bg_hero_idle);
            label.setText("BẬT MAX TAC");
            hero.setText(status != null ? status : "Chạm nút để kích hoạt Max Tac");
            hero.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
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
                .setTitle("Cần quyền Micro")
                .setMessage("Bạn đã tắt quyền Micro trước đó. Hãy vào Cài đặt -> Quyền -> Micro để bật lại rồi mới kích hoạt được Max Tac.")
                .setPositiveButton("Mở Cài đặt", (d, w) -> {
                    Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    intent.setData(Uri.fromParts("package", getPackageName(), null));
                    startActivity(intent);
                })
                .setNegativeButton("Đóng", (d, w) -> pending = false)
                .show();
    }
}

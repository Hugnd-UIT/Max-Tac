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
import com.example.maxtac.utils.Vosk;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;

import org.vosk.Model;

import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends AppCompatActivity {

    public static final String EXTRA_ASK_MIC = "ask_mic";

    private Prefs prefs;
    private RecordController tester;

    private RelativeLayout statusPill;
    private ImageView statusDot;
    private TextView statusBadgeText;

    private RelativeLayout toggleBtn;
    private TextView toggleLabel;
    private TextView heroStatus;

    private EditText keyInput;
    private MaterialButton testBtn;
    private View testResultRow;
    private ImageView testResultIcon;
    private TextView testResultText;

    private SwitchMaterial smsSwitch;
    private EditText phoneInput;
    private ScrollView mainScroll;

    private boolean testing;
    private boolean pendingArm;
    private long permAskedAt;

    private final ActivityResultLauncher<String[]> permLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), res -> {
                if (hasMicPermission()) {
                    if (pendingArm) {
                        pendingArm = false;
                        GuardianService.start(this);
                    }
                } else {
                    long elapsed = System.currentTimeMillis() - permAskedAt;
                    boolean canAskAgain = ActivityCompat.shouldShowRequestPermissionRationale(
                            this, Manifest.permission.RECORD_AUDIO);
                    if (elapsed <= 350L && !canAskAgain) {
                        showMicSettingsDialog();
                    } else {
                        pendingArm = false;
                        Toast.makeText(this, "Cần quyền Micro để bật Max Tac", Toast.LENGTH_SHORT).show();
                    }
                }
            });

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (intent == null) {
                return;
            }
            String action = intent.getAction();
            if (GuardianService.ACTION_STATE.equals(action)) {
                boolean armed = intent.getBooleanExtra(GuardianService.EXTRA_ARMED, false);
                String status = intent.getStringExtra(GuardianService.EXTRA_STATUS);
                renderArmed(armed, status);
            }
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        EdgeToEdge.enable(this);
        WindowInsetsControllerCompat barsController =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        barsController.setAppearanceLightStatusBars(true);
        barsController.setAppearanceLightNavigationBars(true);
        setContentView(R.layout.activity_main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime()
            );
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        prefs = new Prefs(this);
        bindViews();
        bindEvents();
        loadValues();
        initTester();
        handleAskMic(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAskMic(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingArm && hasMicPermission()) {
            pendingArm = false;
            GuardianService.start(this);
        }
        renderArmed(GuardianService.running(), null);
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter();
        filter.addAction(GuardianService.ACTION_STATE);
        ContextCompat.registerReceiver(this, stateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        renderArmed(GuardianService.running(), null);
    }

    @Override
    protected void onStop() {
        unregisterReceiver(stateReceiver);
        stopTest();
        super.onStop();
    }

    private void bindViews() {
        mainScroll = findViewById(R.id.main);
        statusPill = findViewById(R.id.statusPill);
        statusDot = findViewById(R.id.statusDot);
        statusBadgeText = findViewById(R.id.statusBadgeText);

        toggleBtn = findViewById(R.id.toggleBtn);
        toggleLabel = findViewById(R.id.toggleLabel);
        heroStatus = findViewById(R.id.heroStatus);

        keyInput = findViewById(R.id.keyInput);
        testBtn = findViewById(R.id.testBtn);
        testResultRow = findViewById(R.id.testResultRow);
        testResultIcon = findViewById(R.id.testResultIcon);
        testResultText = findViewById(R.id.testResultText);

        smsSwitch = findViewById(R.id.smsSwitch);
        phoneInput = findViewById(R.id.phoneInput);
    }

    private void bindEvents() {
        toggleBtn.setOnClickListener(v -> toggleGuardian());

        findViewById(R.id.saveKeyBtn).setOnClickListener(v -> saveKeyword());
        testBtn.setOnClickListener(v -> toggleTest());

        smsSwitch.setOnCheckedChangeListener((btn, checked) -> {
            prefs.sms(checked);
            WidgetService.refresh(this);
        });

        findViewById(R.id.savePhoneBtn).setOnClickListener(v -> {
            String phone = phoneInput.getText().toString().trim();
            prefs.phone(phone);
            WidgetService.refresh(this);
            if (!phone.isEmpty()) {
                requestAllPermissions(true);
            }
            Toast.makeText(
                    this,
                    phone.isEmpty() ? "Đã xóa SĐT SOS" : "Đã lưu SĐT SOS: " + phone,
                    Toast.LENGTH_SHORT
            ).show();
        });

        phoneInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && mainScroll != null && mainScroll.getChildCount() > 0) {
                mainScroll.postDelayed(() ->
                        mainScroll.smoothScrollTo(0, mainScroll.getChildAt(0).getHeight()), 240L);
            }
        });
    }

    private void loadValues() {
        keyInput.setText(prefs.rawKeyword());
        phoneInput.setText(prefs.phone());
        smsSwitch.setChecked(prefs.sms());
        renderArmed(GuardianService.running(), null);
    }

    private void initTester() {
        tester = new RecordController(this, new RecordController.Listener() {
            @Override
            public void level(float db) {
            }

            @Override
            public void hear(String text) {
                runOnUiThread(() -> {
                    testResultIcon.setImageResource(R.drawable.ic_mic);
                    testResultIcon.setImageTintList(
                            ColorStateList.valueOf(ContextCompat.getColor(MainActivity.this, R.color.accent_blue))
                    );
                    testResultText.setText("Nghe được: " + text);
                    testResultText.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.text_primary));
                });
            }

            @Override
            public void hit(String word) {
                runOnUiThread(() -> {
                    testResultIcon.setImageResource(R.drawable.ic_check);
                    testResultIcon.setImageTintList(
                            ColorStateList.valueOf(ContextCompat.getColor(MainActivity.this, R.color.armed_green_dark))
                    );
                    testResultText.setText("Nhận chuẩn mật mã: " + word);
                    testResultText.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.armed_green_dark));
                });
            }

            @Override
            public void error(String msg) {
                runOnUiThread(() -> {
                    stopTest();
                    testResultText.setText(msg);
                });
            }
        });
    }

    private void toggleGuardian() {
        stopTest();
        if (GuardianService.running()) {
            GuardianService.stop(this);
            return;
        }
        if (!hasMicPermission()) {
            pendingArm = true;
            requestAllPermissions(true);
            return;
        }
        GuardianService.start(this);
    }

    private void saveKeyword() {
        String raw = keyInput.getText().toString().trim();
        prefs.keyword(raw);
        GuardianService.reload(this);
        WidgetService.refresh(this);
        if (raw.isEmpty()) {
            Toast.makeText(this, "Đang dùng mặc định: " + prefs.keyword(), Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "Đã lưu từ khóa: " + raw, Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleTest() {
        if (testing) {
            stopTest();
            return;
        }
        if (GuardianService.running()) {
            GuardianService.stop(this);
        }
        if (!hasMicPermission()) {
            requestAllPermissions(false);
            return;
        }
        saveKeyword();
        testing = true;
        testBtn.setText("Dừng test");
        testResultRow.setVisibility(View.VISIBLE);
        testResultIcon.setImageResource(R.drawable.ic_mic);
        testResultIcon.setImageTintList(
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent_blue))
        );
        testResultText.setText("Đang tải AI để nghe thử...");
        testResultText.setTextColor(ContextCompat.getColor(this, R.color.accent_blue));

        Vosk.load(this, new Vosk.Callback() {
            @Override
            public void ready(Model model) {
                runOnUiThread(() -> {
                    if (!testing) {
                        if (!GuardianService.running()) {
                            Vosk.release();
                        }
                        return;
                    }
                    testResultText.setText("Hãy nói to: " + prefs.keyword());
                    tester.start(model, Keyword.split(prefs.keyword()), prefs.threshold(), true);
                });
            }

            @Override
            public void fail(Exception err) {
                runOnUiThread(() -> {
                    stopTest();
                    testResultText.setText("Lỗi tải AI: " + err.getMessage());
                });
            }
        });
    }

    private void stopTest() {
        testing = false;
        if (tester != null) {
            tester.stop();
        }
        if (!GuardianService.running()) {
            Vosk.release();
        }
        if (testBtn != null) {
            testBtn.setText("Test từ khóa");
        }
    }

    private void renderArmed(boolean armed, String customStatus) {
        if (armed) {
            statusPill.setBackgroundResource(R.drawable.bg_pill_status_armed);
            statusDot.setImageResource(R.drawable.dot_armed);
            statusBadgeText.setText("ĐANG HOẠT ĐỘNG");
            statusBadgeText.setTextColor(ContextCompat.getColor(this, R.color.armed_green_dark));

            toggleBtn.setBackgroundResource(R.drawable.bg_hero_armed);
            toggleLabel.setText("TẮT MAX TAC");
            heroStatus.setText(customStatus != null ? customStatus : "Đang canh mật mã: " + prefs.keyword());
            heroStatus.setTextColor(ContextCompat.getColor(this, R.color.armed_green_dark));
        } else {
            statusPill.setBackgroundResource(R.drawable.bg_pill_status_idle);
            statusDot.setImageResource(R.drawable.dot_idle);
            statusBadgeText.setText("KHÔNG HOẠT ĐỘNG");
            statusBadgeText.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));

            toggleBtn.setBackgroundResource(R.drawable.bg_hero_idle);
            toggleLabel.setText("BẬT MAX TAC");
            heroStatus.setText(customStatus != null ? customStatus : "Chạm nút để kích hoạt Max Tac");
            heroStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        }
    }

    private boolean hasMicPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void handleAskMic(Intent intent) {
        if (intent != null && intent.getBooleanExtra(EXTRA_ASK_MIC, false) && !hasMicPermission()) {
            pendingArm = true;
            requestAllPermissions(true);
        }
    }

    private void requestAllPermissions(boolean forArm) {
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
            permAskedAt = System.currentTimeMillis();
            permLauncher.launch(need.toArray(new String[0]));
        }
    }

    private void showMicSettingsDialog() {
        new AlertDialog.Builder(this)
                .setTitle("Cần quyền Micro")
                .setMessage("Bạn đã tắt quyền Micro trước đó. Hãy vào Cài đặt -> Quyền -> Micro để bật lại rồi mới kích hoạt được Max Tac.")
                .setPositiveButton("Mở Cài đặt", (d, w) -> {
                    Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    intent.setData(Uri.fromParts("package", getPackageName(), null));
                    startActivity(intent);
                })
                .setNegativeButton("Đóng", (d, w) -> pendingArm = false)
                .show();
    }
}

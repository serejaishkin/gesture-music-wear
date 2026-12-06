package com.example.gesturemusicwear;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements SensorEventListener {
    private static final String TAG = "GestureMusicWear";
    private static final String PREFS_NAME = "GestureWearPrefs";

    // Sensors
    private SensorManager mSensorManager;
    private Sensor mGyroscope;
    private Sensor mAccelerometer;
    private boolean mSensorsActive = true;

    // Settings
    private boolean mIsLeftHand = true;
    private float mWristAngleThreshold = 35f;      // degrees
    private float mPinchThreshold = 2.2f;          // g-force
    private boolean mHapticsEnabled = true;
    private boolean mDebugMode = false;

    // Sensor processing state
    private float mLastGx = 0f, mLastGy = 0f, mLastGz = 0f;
    private float mLastAx = 0f, mLastAy = 0f, mLastAz = 0f;
    private long mLastGestureTimestamp = 0L;
    private long mSensorEventCount = 0L;
    private boolean mSensorRegistrationOk = false;
    private static final long GESTURE_COOLDOWN_MS = 650L;
    private static final long CROSS_GESTURE_DEBOUNCE_MS = 300L;

    // Gesture detectors
    private WristRotationDetector mWristDetector;
    private PinchDetector mPinchDetector;

    // Audio manager for media control
    private AudioManager mAudioManager;
    private MediaSessionManager mMediaSessionManager;
    private boolean mIsPlaying = false;

    // UI state: 4 screens
    // 0: Tile, 1: Player, 2: Settings, 3: Diagnostics
    private int mCurrentScreen = 0;
    private static final int NUM_SCREENS = 4;

    // Root views
    private FrameLayout mRootLayout;
    private FrameLayout mScreenContainer;
    private final View[] mScreens = new View[NUM_SCREENS];
    private final View[] mDotViews = new View[NUM_SCREENS];
    private TextView mTimeHeaderView;

    // Screen 0: Tile views
    private Button mTilePowerButton;
    private TextView mTileStatusSubtext;
    private Button mTileHandButton;
    private TextView mTileLastGestureText;

    // Screen 1: Player views
    private TextView mPlayerTrackTitle;
    private TextView mPlayerTrackArtist;
    private Button mPlayerPlayPauseBtn;
    private ProgressBar mPlayerVolumeBar;

    // Screen 2: Settings views
    private Button mSettingsHandBtn;
    private TextView mSettingsWristAngleText;
    private TextView mSettingsPinchText;
    private Button mSettingsHapticBtn;
    private ScrollView mSettingsScrollView;
    private ScrollView mTileScrollView;

    // Screen 3: Diagnostics views
    private ScrollView mDiagnosticsScrollView;
    private TextView mDiagnosticsLogText;
    private Button mDiagnosticsClearBtn;
    private Button mDiagnosticsExportBtn;
    private TextView mDiagnosticsStatsText;
    private TextView mDiagnosticsLiveSensorsText;
    private StringBuilder mDiagnosticsLog = new StringBuilder();
    private int mGestureStatsNext = 0;
    private int mGestureStatsPrevious = 0;
    private int mGestureStatsPlayPause = 0;

    // Rotary Bezel accumulation
    private float mRotaryAccumulator = 0f;

    // Handlers, timer and gestures
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat mTimeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private GestureDetector mGestureDetector;

    // Permission request
    private static final int PERMISSION_REQUEST_CODE = 42;
    private static final String[] REQUIRED_PERMISSIONS = new String[]{
            android.Manifest.permission.HIGH_SAMPLING_RATE_SENSORS,
            android.Manifest.permission.POST_NOTIFICATIONS,
            android.Manifest.permission.BLUETOOTH_CONNECT
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

            requestRuntimePermissions();

            loadPreferences();

            initDetectors();

            mAudioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            mMediaSessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            mSensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
            if (mSensorManager != null) {
                mGyroscope = mSensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
                mAccelerometer = mSensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                logSensorAvailability();
            }

            buildNativeWearUI();

            setupGestureDetector();

            startClockUpdater();

            if (mSensorsActive) {
                registerSensors();
            }

        } catch (Throwable t) {
            Log.e(TAG, "Fatal error in onCreate", t);
            showErrorDiagnostics(t);
        }
    }

    private void requestRuntimePermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return;
        }
        ArrayList<String> toRequest = new ArrayList<>();
        for (String perm : REQUIRED_PERMISSIONS) {
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                toRequest.add(perm);
            }
        }
        if (!toRequest.isEmpty()) {
            requestPermissions(toRequest.toArray(new String[0]), PERMISSION_REQUEST_CODE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_CODE) {
            for (int i = 0; i < permissions.length; i++) {
                Log.i(TAG, "Permission " + permissions[i] + ": " +
                        (grantResults[i] == PackageManager.PERMISSION_GRANTED ? "GRANTED" : "DENIED"));
                addDiagnosticLog("Permission " + permissions[i] + ": " +
                        (grantResults[i] == PackageManager.PERMISSION_GRANTED ? "GRANTED" : "DENIED"));
            }
            if (mSensorsActive) {
                registerSensors();
            }
        }
    }

    private void loadPreferences() {
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            mSensorsActive = prefs.getBoolean("active", true);
            mIsLeftHand = prefs.getBoolean("left_hand", true);
            mWristAngleThreshold = prefs.getFloat("wrist_angle_thresh", 35f);
            mPinchThreshold = prefs.getFloat("pinch_thresh", 2.2f);
            mHapticsEnabled = prefs.getBoolean("haptics", true);
            mDebugMode = prefs.getBoolean("debug_mode", false);

            String savedLog = prefs.getString("diagnostics_log", "");
            if (!savedLog.isEmpty()) {
                mDiagnosticsLog = new StringBuilder(savedLog);
            }

            mGestureStatsNext = prefs.getInt("stats_next", 0);
            mGestureStatsPrevious = prefs.getInt("stats_previous", 0);
            mGestureStatsPlayPause = prefs.getInt("stats_playpause", 0);
        } catch (Throwable ignored) {}
    }

    private void savePreferences() {
        try {
            SharedPreferences.Editor editor = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit();
            editor.putBoolean("active", mSensorsActive);
            editor.putBoolean("left_hand", mIsLeftHand);
            editor.putFloat("wrist_angle_thresh", mWristAngleThreshold);
            editor.putFloat("pinch_thresh", mPinchThreshold);
            editor.putBoolean("haptics", mHapticsEnabled);
            editor.putBoolean("debug_mode", mDebugMode);

            editor.putInt("stats_next", mGestureStatsNext);
            editor.putInt("stats_previous", mGestureStatsPrevious);
            editor.putInt("stats_playpause", mGestureStatsPlayPause);

            editor.apply();
        } catch (Throwable ignored) {}
    }

    private void initDetectors() {
        mWristDetector = new WristRotationDetector(
            mWristAngleThreshold, 0.8f, 100, 1000, GESTURE_COOLDOWN_MS,
            800, 0.25f, 200, 35.0f, mIsLeftHand
        );
        mPinchDetector = new PinchDetector(
            mPinchThreshold, GESTURE_COOLDOWN_MS
        );
    }

    private void updateDetectors() {
        if (mWristDetector != null)
            mWristDetector.updateSettings(mWristAngleThreshold, GESTURE_COOLDOWN_MS, mIsLeftHand, 100, 1000);
        if (mPinchDetector != null)
            mPinchDetector.updateSettings(mPinchThreshold, GESTURE_COOLDOWN_MS);
    }

    private void logSensorAvailability() {
        if (mGyroscope != null) {
            Log.i(TAG, "Gyroscope: " + mGyroscope.getName() + ", vendor: " + mGyroscope.getVendor());
            addDiagnosticLog("Gyro OK: " + mGyroscope.getName());
        } else {
            Log.e(TAG, "Gyroscope NOT AVAILABLE");
            addDiagnosticLog("Gyro: NOT AVAILABLE");
        }
        if (mAccelerometer != null) {
            Log.i(TAG, "Accelerometer: " + mAccelerometer.getName() + ", vendor: " + mAccelerometer.getVendor());
            addDiagnosticLog("Accel OK: " + mAccelerometer.getName());
        } else {
            Log.e(TAG, "Accelerometer NOT AVAILABLE");
            addDiagnosticLog("Accel: NOT AVAILABLE");
        }
    }

    // ==========================================
    // PURE NATIVE WEAR OS CIRCULAR UI
    // ==========================================
    private void buildNativeWearUI() {
        mRootLayout = new FrameLayout(this);
        mRootLayout.setBackgroundColor(0xFF000000);
        mRootLayout.setFocusable(true);
        mRootLayout.setFocusableInTouchMode(true);

        mScreenContainer = new FrameLayout(this);
        mRootLayout.addView(mScreenContainer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mScreens[0] = createTileScreen();
        mScreens[1] = createPlayerScreen();
        mScreens[2] = createSettingsScreen();
        mScreens[3] = createDiagnosticsScreen();

        for (int i = 0; i < NUM_SCREENS; i++) {
            mScreenContainer.addView(mScreens[i], new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            mScreens[i].setVisibility(i == mCurrentScreen ? View.VISIBLE : View.GONE);
        }

        // Top Header: Digital Clock + 4 VISUAL ROUND DOTS
        LinearLayout topHeader = new LinearLayout(this);
        topHeader.setOrientation(LinearLayout.VERTICAL);
        topHeader.setGravity(Gravity.CENTER_HORIZONTAL);
        topHeader.setPadding(0, dp(12), 0, 0);

        mTimeHeaderView = new TextView(this);
        mTimeHeaderView.setTextColor(0xFF94A3B8);
        mTimeHeaderView.setTextSize(11);
        mTimeHeaderView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mTimeHeaderView.setText(mTimeFormat.format(new Date()));
        topHeader.addView(mTimeHeaderView);

        LinearLayout dotsRow = new LinearLayout(this);
        dotsRow.setOrientation(LinearLayout.HORIZONTAL);
        dotsRow.setGravity(Gravity.CENTER);
        dotsRow.setPadding(0, dp(3), 0, 0);

        for (int i = 0; i < NUM_SCREENS; i++) {
            final int screenIdx = i;
            mDotViews[i] = new View(this);
            LinearLayout.LayoutParams dotP = new LinearLayout.LayoutParams(dp(6), dp(6));
            dotP.setMargins(dp(3), 0, dp(3), 0);
            mDotViews[i].setLayoutParams(dotP);
            mDotViews[i].setOnClickListener(v -> {
                switchToScreen(screenIdx);
                vibrateFeedback(20);
            });
            dotsRow.addView(mDotViews[i]);
        }
        topHeader.addView(dotsRow);

        FrameLayout.LayoutParams headerParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        mRootLayout.addView(topHeader, headerParams);

        updateDotsAppearance();

        setContentView(mRootLayout);
    }

    private void updateDotsAppearance() {
        for (int i = 0; i < NUM_SCREENS; i++) {
            if (mDotViews[i] == null) continue;
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) mDotViews[i].getLayoutParams();
            if (i == mCurrentScreen) {
                p.width = dp(14);
                p.height = dp(6);
                mDotViews[i].setLayoutParams(p);
                mDotViews[i].setBackground(createPillDrawable(0xFF06B6D4, 0xFF22D3EE, dp(3)));
            } else {
                p.width = dp(6);
                p.height = dp(6);
                mDotViews[i].setLayoutParams(p);
                mDotViews[i].setBackground(createCircleDrawable(0xFF334155, 0xFF475569));
            }
        }
    }

    // --------------------------------------------------
    // SCREEN 0: QUICK TILE
    // --------------------------------------------------
    private View createTileScreen() {
        mTileScrollView = new ScrollView(this);
        mTileScrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        mTileScrollView.setVerticalScrollBarEnabled(false);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setPadding(dp(20), dp(44), dp(20), dp(36));

        mTilePowerButton = new Button(this);
        mTilePowerButton.setTextSize(13);
        mTilePowerButton.setTypeface(Typeface.DEFAULT_BOLD);
        updateTileButtonAppearance();

        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(dp(126), dp(44));
        btnParams.setMargins(0, dp(4), 0, dp(4));
        mTilePowerButton.setOnClickListener(v -> {
            mSensorsActive = !mSensorsActive;
            savePreferences();
            updateTileButtonAppearance();
            vibrateFeedback(45);
            if (mSensorsActive) {
                registerSensors();
                mTileLastGestureText.setText("Жесты включены");
            } else {
                unregisterSensors();
                mTileLastGestureText.setText("Жесты отключены");
            }
        });
        layout.addView(mTilePowerButton, btnParams);

        mTileStatusSubtext = new TextView(this);
        mTileStatusSubtext.setTextColor(0xFF94A3B8);
        mTileStatusSubtext.setTextSize(10);
        mTileStatusSubtext.setText("Нажмите для вкл/выкл");
        mTileStatusSubtext.setGravity(Gravity.CENTER);
        layout.addView(mTileStatusSubtext);

        mTileHandButton = new Button(this);
        updateHandButtonText(mTileHandButton);
        mTileHandButton.setTextSize(11);
        mTileHandButton.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(15)));
        mTileHandButton.setTextColor(0xFFE2E8F0);
        LinearLayout.LayoutParams handParams = new LinearLayout.LayoutParams(dp(126), dp(30));
        handParams.setMargins(0, dp(6), 0, dp(4));
        mTileHandButton.setOnClickListener(v -> {
            mIsLeftHand = !mIsLeftHand;
            savePreferences();
            updateDetectors();
            updateHandButtonText(mTileHandButton);
            if (mSettingsHandBtn != null) updateHandButtonText(mSettingsHandBtn);
            vibrateFeedback(30);
        });
        layout.addView(mTileHandButton, handParams);

        mTileLastGestureText = new TextView(this);
        mTileLastGestureText.setTextColor(0xFF22D3EE);
        mTileLastGestureText.setTextSize(10);
        mTileLastGestureText.setGravity(Gravity.CENTER);
        mTileLastGestureText.setText(mSensorsActive ? "Ожидание жеста..." : "Жесты отключены");
        layout.addView(mTileLastGestureText);

        // Navigation bar
        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER);
        navBar.setPadding(0, dp(4), 0, 0);

        navBar.addView(createCircleNavButton("🎵", v -> switchToScreen(1)));
        navBar.addView(createCircleNavButton("⚙️", v -> switchToScreen(2)));
        navBar.addView(createCircleNavButton("📊", v -> switchToScreen(3)));

        layout.addView(navBar);

        mTileScrollView.addView(layout);
        return mTileScrollView;
    }

    private void updateTileButtonAppearance() {
        if (mTilePowerButton == null) return;
        if (mSensorsActive) {
            mTilePowerButton.setText("⚡ ЖЕСТЫ: ВКЛ");
            mTilePowerButton.setTextColor(0xFF083344);
            mTilePowerButton.setBackground(createPillDrawable(0xFF06B6D4, 0xFF22D3EE, dp(22)));
        } else {
            mTilePowerButton.setText("⏸ ЖЕСТЫ: ВЫКЛ");
            mTilePowerButton.setTextColor(0xFF94A3B8);
            mTilePowerButton.setBackground(createPillDrawable(0xFF1E293B, 0xFF475569, dp(22)));
        }
    }

    private void updateHandButtonText(Button btn) {
        if (btn == null) return;
        btn.setText(mIsLeftHand ? "✋ Левая рука" : "🤚 Правая рука");
    }

    private Button createCircleNavButton(String text, View.OnClickListener listener) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setTextSize(13);
        btn.setTextColor(0xFFE2E8F0);
        btn.setBackground(createCircleDrawable(0xFF1E293B, 0xFF334155));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(32), dp(32));
        p.setMargins(dp(5), 0, dp(5), 0);
        btn.setLayoutParams(p);
        btn.setOnClickListener(listener);
        return btn;
    }

    // --------------------------------------------------
    // SCREEN 1: MUSIC PLAYER
    // --------------------------------------------------
    private View createPlayerScreen() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setPadding(dp(20), dp(44), dp(20), dp(16));

        mPlayerTrackTitle = new TextView(this);
        mPlayerTrackTitle.setText("Neon Groove");
        mPlayerTrackTitle.setTextColor(0xFFFFFFFF);
        mPlayerTrackTitle.setTextSize(13);
        mPlayerTrackTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mPlayerTrackTitle.setGravity(Gravity.CENTER);
        layout.addView(mPlayerTrackTitle);

        mPlayerTrackArtist = new TextView(this);
        mPlayerTrackArtist.setText("Wear OS Controller");
        mPlayerTrackArtist.setTextColor(0xFF94A3B8);
        mPlayerTrackArtist.setTextSize(10);
        mPlayerTrackArtist.setGravity(Gravity.CENTER);
        layout.addView(mPlayerTrackArtist);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(8), 0, dp(6));

        Button prevBtn = new Button(this);
        prevBtn.setText("⏮");
        prevBtn.setTextSize(14);
        prevBtn.setTextColor(0xFFFFFFFF);
        prevBtn.setBackground(createCircleDrawable(0xFF1E293B, 0xFF334155));
        LinearLayout.LayoutParams pPrev = new LinearLayout.LayoutParams(dp(40), dp(40));
        pPrev.setMargins(0, 0, dp(6), 0);
        prevBtn.setOnClickListener(v -> dispatchMediaAction(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Предыдущий"));
        controls.addView(prevBtn, pPrev);

        mPlayerPlayPauseBtn = new Button(this);
        mPlayerPlayPauseBtn.setText(mIsPlaying ? "⏸" : "▶");
        mPlayerPlayPauseBtn.setTextSize(17);
        mPlayerPlayPauseBtn.setTextColor(0xFF000000);
        mPlayerPlayPauseBtn.setBackground(createCircleDrawable(0xFF06B6D4, 0xFF22D3EE));
        LinearLayout.LayoutParams pPlay = new LinearLayout.LayoutParams(dp(48), dp(48));
        mPlayerPlayPauseBtn.setOnClickListener(v -> {
            mIsPlaying = !mIsPlaying;
            mPlayerPlayPauseBtn.setText(mIsPlaying ? "⏸" : "▶");
            dispatchMediaAction(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, mIsPlaying ? "Воспроизведение" : "Пауза");
        });
        controls.addView(mPlayerPlayPauseBtn, pPlay);

        Button nextBtn = new Button(this);
        nextBtn.setText("⏭");
        nextBtn.setTextSize(14);
        nextBtn.setTextColor(0xFFFFFFFF);
        nextBtn.setBackground(createCircleDrawable(0xFF1E293B, 0xFF334155));
        LinearLayout.LayoutParams pNext = new LinearLayout.LayoutParams(dp(40), dp(40));
        pNext.setMargins(dp(6), 0, 0, 0);
        nextBtn.setOnClickListener(v -> dispatchMediaAction(KeyEvent.KEYCODE_MEDIA_NEXT, "Следующий"));
        controls.addView(nextBtn, pNext);

        layout.addView(controls);

        // Volume Controls
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        volRow.setGravity(Gravity.CENTER);

        Button volDownBtn = new Button(this);
        volDownBtn.setText("🔉 -");
        volDownBtn.setTextSize(10);
        volDownBtn.setTextColor(0xFFE2E8F0);
        volDownBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(12)));
        volDownBtn.setOnClickListener(v -> adjustVolume(-1));
        volRow.addView(volDownBtn, new LinearLayout.LayoutParams(dp(46), dp(26)));

        mPlayerVolumeBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        mPlayerVolumeBar.setMax(100);
        updateVolumeIndicator();
        LinearLayout.LayoutParams pVolBar = new LinearLayout.LayoutParams(dp(56), dp(8));
        pVolBar.setMargins(dp(5), 0, dp(5), 0);
        volRow.addView(mPlayerVolumeBar, pVolBar);

        Button volUpBtn = new Button(this);
        volUpBtn.setText("🔊 +");
        volUpBtn.setTextSize(10);
        volUpBtn.setTextColor(0xFFE2E8F0);
        volUpBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(12)));
        volUpBtn.setOnClickListener(v -> adjustVolume(1));
        volRow.addView(volUpBtn, new LinearLayout.LayoutParams(dp(46), dp(26)));

        layout.addView(volRow);

        TextView hint = new TextView(this);
        hint.setTextColor(0xFF64748B);
        hint.setTextSize(9);
        hint.setText("Вращение: след/пред | Щипок 2 пальцами: пауза");
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(4), 0, 0);
        layout.addView(hint);

        return layout;
    }

    private void updateVolumeIndicator() {
        if (mPlayerVolumeBar != null && mAudioManager != null) {
            int current = mAudioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            int max = mAudioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int percent = (max > 0) ? (current * 100 / max) : 50;
            mPlayerVolumeBar.setProgress(percent);
        }
    }

    private void adjustVolume(int direction) {
        if (mAudioManager != null) {
            int adjust = direction > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
            mAudioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, adjust, AudioManager.FLAG_SHOW_UI);
            updateVolumeIndicator();
            vibrateFeedback(25);
        }
    }

    private void dispatchMediaAction(int keycode, String actionName) {
        vibrateFeedback(45);
        if (mAudioManager != null) {
            try {
                mAudioManager.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keycode));
                mAudioManager.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keycode));
            } catch (Throwable t) {
                Log.w(TAG, "Media dispatch error: ", t);
            }
        }
        if (mTileLastGestureText != null) {
            mTileLastGestureText.setText("Жест: " + actionName);
        }
    }

    // --------------------------------------------------
    // SCREEN 2: SETTINGS
    // --------------------------------------------------
    private View createSettingsScreen() {
        mSettingsScrollView = new ScrollView(this);
        mSettingsScrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        mSettingsScrollView.setVerticalScrollBarEnabled(false);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setPadding(dp(22), dp(44), dp(22), dp(36));

        TextView title = new TextView(this);
        title.setText("Настройки жестов");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, dp(8));
        layout.addView(title);

        mSettingsHandBtn = new Button(this);
        updateHandButtonText(mSettingsHandBtn);
        mSettingsHandBtn.setTextSize(11);
        mSettingsHandBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(15)));
        mSettingsHandBtn.setTextColor(0xFFE2E8F0);
        mSettingsHandBtn.setOnClickListener(v -> {
            mIsLeftHand = !mIsLeftHand;
            savePreferences();
            updateDetectors();
            updateHandButtonText(mSettingsHandBtn);
            if (mTileHandButton != null) updateHandButtonText(mTileHandButton);
            vibrateFeedback(30);
        });
        layout.addView(mSettingsHandBtn, new LinearLayout.LayoutParams(dp(140), dp(32)));

        layout.addView(createSettingRow("Порог вращения:", mWristAngleThreshold + "°",
            v -> { mWristAngleThreshold = Math.max(15f, mWristAngleThreshold - 5f); savePreferences(); updateDetectors(); mSettingsWristAngleText.setText(((int)mWristAngleThreshold) + "°"); vibrateFeedback(20); },
            v -> { mWristAngleThreshold = Math.min(70f, mWristAngleThreshold + 5f); savePreferences(); updateDetectors(); mSettingsWristAngleText.setText(((int)mWristAngleThreshold) + "°"); vibrateFeedback(20); },
            tv -> mSettingsWristAngleText = tv
        ));

        layout.addView(createSettingRow("Порог щипка:", String.format(Locale.US, "%.1f g", mPinchThreshold),
            v -> { mPinchThreshold = Math.max(1.2f, mPinchThreshold - 0.2f); savePreferences(); updateDetectors(); mSettingsPinchText.setText(String.format(Locale.US, "%.1f g", mPinchThreshold)); vibrateFeedback(20); },
            v -> { mPinchThreshold = Math.min(4.0f, mPinchThreshold + 0.2f); savePreferences(); updateDetectors(); mSettingsPinchText.setText(String.format(Locale.US, "%.1f g", mPinchThreshold)); vibrateFeedback(20); },
            tv -> mSettingsPinchText = tv
        ));

        mSettingsHapticBtn = new Button(this);
        updateHapticButtonText();
        mSettingsHapticBtn.setTextSize(11);
        mSettingsHapticBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(15)));
        mSettingsHapticBtn.setTextColor(0xFFE2E8F0);
        mSettingsHapticBtn.setOnClickListener(v -> {
            mHapticsEnabled = !mHapticsEnabled;
            savePreferences();
            updateHapticButtonText();
            vibrateFeedback(50);
        });
        LinearLayout.LayoutParams hapticP = new LinearLayout.LayoutParams(dp(140), dp(32));
        hapticP.setMargins(0, dp(4), 0, dp(6));
        layout.addView(mSettingsHapticBtn, hapticP);

        Button debugModeBtn = new Button(this);
        debugModeBtn.setText(mDebugMode ? "🔧 Отладка: ВКЛ" : "🔧 Отладка: ВЫКЛ");
        debugModeBtn.setTextSize(10);
        debugModeBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(15)));
        debugModeBtn.setTextColor(0xFFE2E8F0);
        debugModeBtn.setOnClickListener(v -> {
            mDebugMode = !mDebugMode;
            savePreferences();
            debugModeBtn.setText(mDebugMode ? "🔧 Отладка: ВКЛ" : "🔧 Отладка: ВЫКЛ");
            if (mDebugMode) addDiagnosticLog("🔧 Debug mode enabled");
            else addDiagnosticLog("🔧 Debug mode disabled");
            vibrateFeedback(40);
        });
        LinearLayout.LayoutParams debugP = new LinearLayout.LayoutParams(dp(140), dp(32));
        debugP.setMargins(0, dp(4), 0, dp(6));
        layout.addView(debugModeBtn, debugP);

        Button testVibBtn = new Button(this);
        testVibBtn.setText("📳 Проверить вибро");
        testVibBtn.setTextSize(10);
        testVibBtn.setTextColor(0xFF22D3EE);
        testVibBtn.setBackground(createPillDrawable(0xFF083344, 0xFF0E7490, dp(14)));
        testVibBtn.setOnClickListener(v -> vibrateFeedback(80));
        layout.addView(testVibBtn, new LinearLayout.LayoutParams(dp(140), dp(30)));

        mSettingsScrollView.addView(layout);
        return mSettingsScrollView;
    }

    private interface TextViewBinder { void bind(TextView tv); }

    private View createSettingRow(String label, String initialVal,
                                   View.OnClickListener onMinus,
                                   View.OnClickListener onPlus,
                                   TextViewBinder binder) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(0xFF94A3B8);
        lbl.setTextSize(10);
        row.addView(lbl);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);

        Button minusBtn = new Button(this);
        minusBtn.setText("-");
        minusBtn.setTextSize(12);
        minusBtn.setTextColor(0xFFFFFFFF);
        minusBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(10)));
        minusBtn.setOnClickListener(onMinus);
        controls.addView(minusBtn, new LinearLayout.LayoutParams(dp(34), dp(26)));

        TextView valTv = new TextView(this);
        valTv.setText(initialVal);
        valTv.setTextColor(0xFFFFFFFF);
        valTv.setTextSize(11);
        valTv.setGravity(Gravity.CENTER);
        binder.bind(valTv);
        LinearLayout.LayoutParams valP = new LinearLayout.LayoutParams(dp(65), dp(26));
        controls.addView(valTv, valP);

        Button plusBtn = new Button(this);
        plusBtn.setText("+");
        plusBtn.setTextSize(12);
        plusBtn.setTextColor(0xFFFFFFFF);
        plusBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(10)));
        plusBtn.setOnClickListener(onPlus);
        controls.addView(plusBtn, new LinearLayout.LayoutParams(dp(34), dp(26)));

        row.addView(controls);
        return row;
    }

    private void updateHapticButtonText() {
        if (mSettingsHapticBtn == null) return;
        mSettingsHapticBtn.setText(mHapticsEnabled ? "Виброотклик: ВКЛ" : "Виброотклик: ВЫКЛ");
    }

    // --------------------------------------------------
    // SCREEN 3: DIAGNOSTICS
    // --------------------------------------------------
    private View createDiagnosticsScreen() {
        mDiagnosticsScrollView = new ScrollView(this);
        mDiagnosticsScrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        mDiagnosticsScrollView.setVerticalScrollBarEnabled(false);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setPadding(dp(20), dp(44), dp(20), dp(36));

        TextView title = new TextView(this);
        title.setText("📊 Диагностика");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, dp(8));
        layout.addView(title);

        TextView statsTitle = new TextView(this);
        statsTitle.setText("📈 Статистика жестов");
        statsTitle.setTextColor(0xFF22D3EE);
        statsTitle.setTextSize(11);
        statsTitle.setTypeface(Typeface.DEFAULT_BOLD);
        statsTitle.setGravity(Gravity.CENTER);
        statsTitle.setPadding(0, dp(4), 0, dp(4));
        layout.addView(statsTitle);

        mDiagnosticsStatsText = new TextView(this);
        mDiagnosticsStatsText.setTextColor(0xFF94A3B8);
        mDiagnosticsStatsText.setTextSize(9);
        mDiagnosticsStatsText.setGravity(Gravity.CENTER);
        mDiagnosticsStatsText.setText("Следующий: 0\nПредыдущий: 0\nPlay/Pause: 0");
        layout.addView(mDiagnosticsStatsText);

        TextView sensorsTitle = new TextView(this);
        sensorsTitle.setText("📡 Датчики в реальном времени");
        sensorsTitle.setTextColor(0xFF22D3EE);
        sensorsTitle.setTextSize(11);
        sensorsTitle.setTypeface(Typeface.DEFAULT_BOLD);
        sensorsTitle.setGravity(Gravity.CENTER);
        sensorsTitle.setPadding(0, dp(8), 0, dp(4));
        layout.addView(sensorsTitle);

        mDiagnosticsLiveSensorsText = new TextView(this);
        mDiagnosticsLiveSensorsText.setTextColor(0xFF94A3B8);
        mDiagnosticsLiveSensorsText.setTextSize(8);
        mDiagnosticsLiveSensorsText.setGravity(Gravity.CENTER);
        mDiagnosticsLiveSensorsText.setText("Гиро: X:0.00 Y:0.00 Z:0.00\nАксель: X:0.00 Y:0.00 Z:0.00");
        layout.addView(mDiagnosticsLiveSensorsText);

        TextView logTitle = new TextView(this);
        logTitle.setText("📝 Лог событий");
        logTitle.setTextColor(0xFF22D3EE);
        logTitle.setTextSize(11);
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        logTitle.setGravity(Gravity.CENTER);
        logTitle.setPadding(0, dp(8), 0, dp(4));
        layout.addView(logTitle);

        mDiagnosticsLogText = new TextView(this);
        mDiagnosticsLogText.setTextColor(0xFF64748B);
        mDiagnosticsLogText.setTextSize(8);
        mDiagnosticsLogText.setGravity(Gravity.LEFT);
        mDiagnosticsLogText.setPadding(dp(4), dp(2), dp(4), dp(2));
        mDiagnosticsLogText.setText("Лог событий пуст...");
        LinearLayout.LayoutParams logP = new LinearLayout.LayoutParams(dp(180), dp(80));
        mDiagnosticsLogText.setLayoutParams(logP);
        mDiagnosticsLogText.setBackground(createPillDrawable(0xFF0F172A, 0xFF1E293B, dp(8)));
        layout.addView(mDiagnosticsLogText);

        LinearLayout actionButtons = new LinearLayout(this);
        actionButtons.setOrientation(LinearLayout.HORIZONTAL);
        actionButtons.setGravity(Gravity.CENTER);
        actionButtons.setPadding(0, dp(4), 0, 0);

        mDiagnosticsClearBtn = new Button(this);
        mDiagnosticsClearBtn.setText("🗑️ Очистить");
        mDiagnosticsClearBtn.setTextSize(9);
        mDiagnosticsClearBtn.setTextColor(0xFFE2E8F0);
        mDiagnosticsClearBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(10)));
        mDiagnosticsClearBtn.setOnClickListener(v -> {
            mDiagnosticsLog.setLength(0);
            mDiagnosticsLogText.setText("Лог очищен");
            vibrateFeedback(30);
        });
        LinearLayout.LayoutParams clearP = new LinearLayout.LayoutParams(dp(80), dp(28));
        clearP.setMargins(0, 0, dp(4), 0);
        actionButtons.addView(mDiagnosticsClearBtn, clearP);

        mDiagnosticsExportBtn = new Button(this);
        mDiagnosticsExportBtn.setText("📤 Сохранить");
        mDiagnosticsExportBtn.setTextSize(9);
        mDiagnosticsExportBtn.setTextColor(0xFF22D3EE);
        mDiagnosticsExportBtn.setBackground(createPillDrawable(0xFF083344, 0xFF0E7490, dp(10)));
        mDiagnosticsExportBtn.setOnClickListener(v -> {
            saveDiagnosticsLog();
            vibrateFeedback(30);
        });
        LinearLayout.LayoutParams exportP = new LinearLayout.LayoutParams(dp(80), dp(28));
        actionButtons.addView(mDiagnosticsExportBtn, exportP);

        layout.addView(actionButtons);

        mDiagnosticsScrollView.addView(layout);
        return mDiagnosticsScrollView;
    }

    private void updateDiagnosticsUI() {
        if (mCurrentScreen != 3) return;

        if (mDiagnosticsStatsText != null) {
            mDiagnosticsStatsText.setText(String.format(
                "Следующий: %d\nПредыдущий: %d\nPlay/Pause: %d",
                mGestureStatsNext, mGestureStatsPrevious, mGestureStatsPlayPause
            ));
        }

        if (mDiagnosticsLiveSensorsText != null) {
            String sensorState = mSensorRegistrationOk
                    ? "Сенсоры: OK • событий " + mSensorEventCount
                    : "Сенсоры: ОШИБКА регистрации";
            String gyroAvail = (mGyroscope != null) ? mGyroscope.getName() : "НЕТ";
            String accelAvail = (mAccelerometer != null) ? mAccelerometer.getName() : "НЕТ";
            mDiagnosticsLiveSensorsText.setText(String.format(Locale.US,
                "%s\nГиро: %s\nАксель: %s\n\nГиро: X:%.2f Y:%.2f Z:%.2f\nАксель: X:%.2f Y:%.2f Z:%.2f",
                sensorState, gyroAvail, accelAvail,
                mLastGx, mLastGy, mLastGz, mLastAx, mLastAy, mLastAz
            ));
        }
    }

    private void addDiagnosticLog(String message) {
        long timestamp = System.currentTimeMillis();
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(timestamp));
        mDiagnosticsLog.append("[").append(time).append("] ").append(message).append("\n");

        if (mDiagnosticsLog.length() > 2000) {
            int start = mDiagnosticsLog.indexOf("\n", 500);
            if (start > 0) {
                mDiagnosticsLog.delete(0, start + 1);
            }
        }

        if (mDiagnosticsLogText != null && mCurrentScreen == 3) {
            mDiagnosticsLogText.setText(mDiagnosticsLog.toString());
        }
    }

    private void saveDiagnosticsLog() {
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            prefs.edit().putString("diagnostics_log", mDiagnosticsLog.toString()).apply();
            addDiagnosticLog("✅ Лог сохранён в настройках");
        } catch (Throwable ignored) {
            addDiagnosticLog("❌ Ошибка сохранения лога");
        }
    }

    // ==========================================
    // TOUCH GESTURES (SWIPE NAVIGATION)
    // ==========================================
    private void setupGestureDetector() {
        mGestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            private static final int SWIPE_MIN_DISTANCE = 40;
            private static final int SWIPE_THRESHOLD_VELOCITY = 80;

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || e2 == null) return false;
                float diffX = e2.getX() - e1.getX();
                float diffY = e2.getY() - e1.getY();

                if (Math.abs(diffX) > Math.abs(diffY)) {
                    if (Math.abs(diffX) > SWIPE_MIN_DISTANCE && Math.abs(velocityX) > SWIPE_THRESHOLD_VELOCITY) {
                        if (diffX > 0) {
                            if (mCurrentScreen > 0) {
                                switchToScreen(mCurrentScreen - 1);
                                vibrateFeedback(25);
                                return true;
                            }
                        } else {
                            if (mCurrentScreen < NUM_SCREENS - 1) {
                                switchToScreen(mCurrentScreen + 1);
                                vibrateFeedback(25);
                                return true;
                            }
                        }
                    }
                }
                return false;
            }
        });
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (mGestureDetector != null) {
            mGestureDetector.onTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    // ==========================================
    // ROTARY BEZEL
    // ==========================================
    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        try {
            if (event.getAction() == MotionEvent.ACTION_SCROLL &&
                (event.getSource() & InputDevice.SOURCE_ROTARY_ENCODER) != 0) {
                float delta = -event.getAxisValue(MotionEvent.AXIS_SCROLL);
                handleRotaryScroll(delta);
                return true;
            }
        } catch (Throwable ignored) {}
        return super.onGenericMotionEvent(event);
    }

    private void handleRotaryScroll(float delta) {
        vibrateFeedback(18);

        if (mCurrentScreen == 1) {
            adjustVolume(delta > 0 ? 1 : -1);
        } else if (mCurrentScreen == 0 && mTileScrollView != null) {
            mTileScrollView.smoothScrollBy(0, (int) (delta * 80));
        } else if (mCurrentScreen == 2 && mSettingsScrollView != null) {
            mSettingsScrollView.smoothScrollBy(0, (int) (delta * 80));
        } else if (mCurrentScreen == 3 && mDiagnosticsScrollView != null) {
            mDiagnosticsScrollView.smoothScrollBy(0, (int) (delta * 80));
        } else {
            mRotaryAccumulator += delta;
            if (mRotaryAccumulator > 0.7f) {
                switchToScreen(Math.min(NUM_SCREENS - 1, mCurrentScreen + 1));
                mRotaryAccumulator = 0f;
            } else if (mRotaryAccumulator < -0.7f) {
                switchToScreen(Math.max(0, mCurrentScreen - 1));
                mRotaryAccumulator = 0f;
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (mCurrentScreen > 0) {
            switchToScreen(mCurrentScreen - 1);
            vibrateFeedback(20);
        } else {
            super.onBackPressed();
        }
    }

    private void switchToScreen(int screenIndex) {
        if (screenIndex < 0 || screenIndex >= NUM_SCREENS) return;
        mCurrentScreen = screenIndex;
        mRotaryAccumulator = 0f;

        for (int i = 0; i < NUM_SCREENS; i++) {
            if (mScreens[i] != null) {
                mScreens[i].setVisibility(i == mCurrentScreen ? View.VISIBLE : View.GONE);
            }
        }
        updateDotsAppearance();
        updateVolumeIndicator();
    }

    // ==========================================
    // SENSOR PROCESSING & GESTURE ENGINE
    // ==========================================
    private synchronized void registerSensors() {
        if (mSensorManager == null) return;
        try {
            if (mGyroscope == null || mAccelerometer == null) {
                mSensorRegistrationOk = false;
                writeDiag("Сенсоры недоступны: gyro=" + (mGyroscope != null) + ", accel=" + (mAccelerometer != null));
                Log.e(TAG, "Required motion sensors are unavailable");
                return;
            }
            boolean gyroOk = mSensorManager.registerListener(
                    this, mGyroscope, SensorManager.SENSOR_DELAY_GAME);
            boolean accelOk = mSensorManager.registerListener(
                    this, mAccelerometer, SensorManager.SENSOR_DELAY_GAME);
            mSensorRegistrationOk = gyroOk && accelOk;
            Log.i(TAG, "Sensor registration result: gyro=" + gyroOk + ", accel=" + accelOk);
            Log.i(TAG, "Sensors registered: gyro=" + mGyroscope.getName()
                    + ", accel=" + mAccelerometer.getName());
        } catch (Throwable t) {
            mSensorRegistrationOk = false;
            Log.w(TAG, "Sensor registration failed: ", t);
        }
    }

    private synchronized void unregisterSensors() {
        if (mSensorManager == null) return;
        try {
            mSensorManager.unregisterListener(this);
        } catch (Throwable ignored) {}
        if (mWristDetector != null) mWristDetector.reset();
        if (mPinchDetector != null) mPinchDetector.reset();
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!mSensorsActive) return;
        mSensorEventCount++;

        if (event.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            mLastGx = event.values[0];
            mLastGy = event.values[1];
            mLastGz = event.values[2];
        } else if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            mLastAx = event.values[0];
            mLastAy = event.values[1];
            mLastAz = event.values[2];
        }

        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            long eventMs = event.timestamp / 1_000_000L;
            processSensors(eventMs, mLastGx, mLastGy, mLastGz, mLastAx, mLastAy, mLastAz);
        }
        updateLiveSensorsUI();
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private synchronized void processSensors(long now, float gx, float gy, float gz,
                                              float ax, float ay, float az) {
        if (now - mLastGestureTimestamp < CROSS_GESTURE_DEBOUNCE_MS) return;

        int wrist = mWristDetector.process(now, gx, gy, gz, ax, ay, az);
        if (wrist == WristRotationDetector.RESULT_NEXT) {
            mLastGestureTimestamp = now;
            triggerGestureAction("Вращение наружу", "Следующий трек", KeyEvent.KEYCODE_MEDIA_NEXT);
            return;
        } else if (wrist == WristRotationDetector.RESULT_PREVIOUS) {
            mLastGestureTimestamp = now;
            triggerGestureAction("Вращение внутрь", "Предыдущий трек", KeyEvent.KEYCODE_MEDIA_PREVIOUS);
            return;
        }

        int pinch = mPinchDetector.process(now, gx, gy, gz, ax, ay, az);
        if (pinch == PinchDetector.RESULT_PLAY_PAUSE) {
            mLastGestureTimestamp = now;
            mIsPlaying = !mIsPlaying;
            if (mPlayerPlayPauseBtn != null) mPlayerPlayPauseBtn.setText(mIsPlaying ? "⏸" : "▶");
            triggerGestureAction("Щипок 2 пальцами", mIsPlaying ? "Воспроизведение" : "Пауза", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            return;
        }

        updateDiagnosticsUI();
    }

    private void triggerGestureAction(final String gestureName, final String actionName, final int keycode) {
        vibrateFeedback(60);

        if (keycode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            mGestureStatsNext++;
        } else if (keycode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            mGestureStatsPrevious++;
        } else if (keycode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            mGestureStatsPlayPause++;
        }

        addDiagnosticLog("✅ " + gestureName + " -> " + actionName);

        sendMediaKey(keycode);

        mMainHandler.post(() -> {
            if (mTileLastGestureText != null) {
                mTileLastGestureText.setText("⚡ " + gestureName + " -> " + actionName);
            }
            updateDiagnosticsUI();
        });
    }

    private void sendMediaKey(final int keycode) {
        if (mAudioManager != null) {
            try {
                long t = SystemClock.uptimeMillis();
                mAudioManager.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keycode, 0));
                mAudioManager.dispatchMediaKeyEvent(new KeyEvent(t, t + 60, KeyEvent.ACTION_UP, keycode, 0));
                Log.i(TAG, "AudioManager.dispatchMediaKeyEvent() key=" + keycode);
                writeDiag("key=" + keycode + " dispatched, musicActive=" + mAudioManager.isMusicActive());
            } catch (Throwable t) {
                writeDiag("dispatch failed: " + t);
                Log.e(TAG, "AudioManager dispatch failed", t);
            }
        }
    }

    private void writeDiag(String diag) {
        try {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().putString("diag", diag).apply();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to write diagnostic state", t);
        }
    }

    private void updateLiveSensorsUI() {
        if (mCurrentScreen != 3) return;

        if (mDiagnosticsLiveSensorsText != null) {
            String sensorState = mSensorRegistrationOk
                    ? "Сенсоры: OK • событий " + mSensorEventCount
                    : "Сенсоры: ОШИБКА регистрации";
            String gyroAvail = (mGyroscope != null) ? mGyroscope.getName() : "НЕТ";
            String accelAvail = (mAccelerometer != null) ? mAccelerometer.getName() : "НЕТ";
            mDiagnosticsLiveSensorsText.setText(String.format(Locale.US,
                "%s\nГиро: %s\nАксель: %s\n\nГиро: X:%.2f Y:%.2f Z:%.2f\nАксель: X:%.2f Y:%.2f Z:%.2f",
                sensorState, gyroAvail, accelAvail,
                mLastGx, mLastGy, mLastGz, mLastAx, mLastAy, mLastAz
            ));
        }
    }

    // ==========================================
    // HAPTIC FEEDBACK & CLOCK
    // ==========================================
    private void vibrateFeedback(long milliseconds) {
        if (!mHapticsEnabled) {
            Log.w(TAG, "Haptics disabled in settings");
            return;
        }
        try {
            Vibrator v = getVibrator();
            if (v == null || !v.hasVibrator()) {
                Log.e(TAG, "No vibrator reported by device");
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (milliseconds <= 30) {
                    v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK));
                } else {
                    v.vibrate(VibrationEffect.createOneShot(
                            milliseconds, VibrationEffect.EFFECT_CLICK));
                }
            } else {
                v.vibrate(milliseconds);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Vibration failed", t);
        }
    }

    @SuppressWarnings("deprecation")
    private Vibrator getVibrator() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) return vm.getDefaultVibrator();
            }
        } catch (Throwable ignored) {}
        return (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
    }

    private void startClockUpdater() {
        mMainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mTimeHeaderView != null) {
                    mTimeHeaderView.setText(mTimeFormat.format(new Date()));
                }
                mMainHandler.postDelayed(this, 10000);
            }
        }, 10000);
    }

    // ==========================================
    // GRAPHIC HELPERS
    // ==========================================
    private GradientDrawable createPillDrawable(int fillColor, int strokeColor, int cornerRadius) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fillColor);
        gd.setStroke(dp(1), strokeColor);
        gd.setCornerRadius(cornerRadius);
        return gd;
    }

    private GradientDrawable createCircleDrawable(int fillColor, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(fillColor);
        gd.setStroke(dp(2), strokeColor);
        return gd;
    }

    private int dp(int value) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return (int) (value * dm.density + 0.5f);
    }

    private void showErrorDiagnostics(Throwable t) {
        TextView errorView = new TextView(this);
        errorView.setTextColor(Color.WHITE);
        errorView.setBackgroundColor(Color.BLACK);
        errorView.setPadding(dp(20), dp(20), dp(20), dp(20));
        errorView.setText("Gesture Wear:\n" + t.getClass().getSimpleName() + ": " + t.getMessage());
        setContentView(errorView);
    }

    private void startGestureForegroundService() {
        if (!mSensorsActive) return;
        try {
            Intent intent = new Intent(this, GestureForegroundService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
            Log.i(TAG, "GestureForegroundService started");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to start GestureForegroundService", t);
            writeDiag("Ошибка запуска FGS: " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void stopGestureForegroundService() {
        try {
            stopService(new Intent(this, GestureForegroundService.class));
        } catch (Throwable t) {
            Log.w(TAG, "Failed to stop GestureForegroundService", t);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        stopGestureForegroundService();
        if (mRootLayout != null) {
            mRootLayout.requestFocus();
        }
        if (mSensorsActive) registerSensors();
    }

    @Override
    protected void onPause() {
        super.onPause();
        unregisterSensors();
        startGestureForegroundService();
    }
}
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
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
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

    // Gesture detection thresholds
    private boolean mIsLeftHand = true;
    private float mAngleThreshold = 35f;      // degrees (reduced from 45f for better sensitivity)
    private float mPinchThreshold = 2.2f;     // g
    private float mClenchThreshold = 2.2f;    // g (reduced from 3.0f for better detection)
    private boolean mHapticsEnabled = true;
    private boolean mAdvancedMode = false;    // Advanced mode with more sensitive detection
    private boolean mDebugMode = false;       // Debug mode for detailed logging

    // False trigger protection via Fist Activation (Взведение / Активация жестом кулака)
    private boolean mIsArmed = false;
    private long mArmedUntilTime = 0L;
    private static final long ARM_GUARD_WINDOW_MS = 12000L; // 12 seconds active window
    private boolean mFistGuardEnabled = false; // Protects from false positives
    private Button mSettingsFistGuardBtn;

    // Sensor processing state
    private float mLastGx = 0f, mLastGy = 0f, mLastGz = 0f;
    private float mLastAx = 0f, mLastAy = 0f, mLastAz = 0f;
    private long mLastGestureTimestamp = 0L;
    private long mSensorEventCount = 0L;
    private boolean mSensorRegistrationOk = false;
    private static final long GESTURE_COOLDOWN_MS = 650L;
    private static final long CROSS_GESTURE_DEBOUNCE_MS = 300L;
    private long mLastGuardNotifyTime = 0L;

    // Permission request
    private static final int PERMISSION_REQUEST_CODE = 42;
    private static final String[] REQUIRED_PERMISSIONS = new String[]{
            android.Manifest.permission.HIGH_SAMPLING_RATE_SENSORS,
            android.Manifest.permission.POST_NOTIFICATIONS,
            android.Manifest.permission.BLUETOOTH_CONNECT
    };

    // Gesture detectors
    private WristRotationDetector mWristDetector;
    private DoublePinchDetector mPinchDetector;
    private FistClenchDetector mFistDetector;

    // Audio manager for real media control
    private AudioManager mAudioManager;
    private MediaSessionManager mMediaSessionManager;
    private boolean mIsPlaying = false;

    // UI state: 5 screens
    // 0: Tile, 1: Player, 2: Settings, 3: Training, 4: Diagnostics
    private int mCurrentScreen = 0;
    private static final int NUM_SCREENS = 5;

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
    private TextView mSettingsAngleText;
    private TextView mSettingsPinchText;
    private TextView mSettingsClenchText;
    private Button mSettingsHapticBtn;
    private ScrollView mSettingsScrollView;
    private ScrollView mTileScrollView;

    // Screen 3: Gesture Training & Calibration views
    private static final int TRAINING_NONE = 0;
    private static final int TRAINING_OUTWARD = 1;
    private static final int TRAINING_INWARD = 2;
    private static final int TRAINING_PINCH = 3;
    private static final int TRAINING_FIST = 4;

    private int mActiveTrainingGesture = TRAINING_NONE;
    private int mTrainingRepsCompleted = 0;
    private static final int TRAINING_TARGET_REPS = 5;
    private float mTrainingAccumulatedSum = 0f;
    private boolean mTrainingFinished = false;
    private long mLastAutoConfirmTime = 0;
    private static final long AUTO_CONFIRM_COOLDOWN_MS = 800; // Time between auto-confirmations

    // Training confirm buffer (manual confirmation, avoids noise)
    private static final int TRAINING_BUFFER_SIZE = 24;
    private float[] mTrainingBufferValue = new float[TRAINING_BUFFER_SIZE];
    private long[] mTrainingBufferTime = new long[TRAINING_BUFFER_SIZE];
    private boolean[] mTrainingBufferValidDir = new boolean[TRAINING_BUFFER_SIZE];
    private int mTrainingBufferCount = 0;
    private int mTrainingBufferHead = 0;
    private Button mTrainingConfirmBtn;

    private ScrollView mTrainingScrollView;
    private LinearLayout mTrainingMenuLayout;
    private LinearLayout mTrainingActiveLayout;
    private TextView mTrainingGestureTitle;
    private TextView mTrainingInstructionText;
    private TextView mTrainingRepsCounter;
    private ProgressBar mTrainingProgressBar;
    private TextView mTrainingLiveFeedbackText;
    private TextView mTrainingSuccessBanner;
    private Button mTrainingRestartBtn;
    private Button mTrainingBackBtn;

    private TextView mSensorsGyroText;
    private TextView mSensorsAccelText;
    private ProgressBar mSensorsIntensityBar;
    private TextView mSensorsTriggerAlert;

    // Screen 4: Diagnostics & Logging views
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
    private int mGestureStatsFist = 0;
    private int mGestureStatsFailed = 0;

    // Rotary Bezel accumulation
    private float mRotaryAccumulator = 0f;

    // Handlers, timer and gestures
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat mTimeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private GestureDetector mGestureDetector;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        try {
            // Keep AMOLED screen awake while app is open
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
            return; // Permissions are granted at install time on older versions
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
            // Re-register sensors if HIGH_SAMPLING_RATE_SENSORS was granted
            if (mSensorsActive) {
                registerSensors();
            }
        }
    }

    private void logSensorAvailability() {
        if (mGyroscope != null) {
            Log.i(TAG, "Gyroscope: " + mGyroscope.getName() + ", vendor: " + mGyroscope.getVendor() +
                    ", maxRange: " + mGyroscope.getMaximumRange() + ", resolution: " + mGyroscope.getResolution() +
                    ", minDelay: " + mGyroscope.getMinDelay());
            addDiagnosticLog("Gyro OK: " + mGyroscope.getName());
        } else {
            Log.e(TAG, "Gyroscope NOT AVAILABLE");
            addDiagnosticLog("Gyro: NOT AVAILABLE");
        }
        if (mAccelerometer != null) {
            Log.i(TAG, "Accelerometer: " + mAccelerometer.getName() + ", vendor: " + mAccelerometer.getVendor() +
                    ", maxRange: " + mAccelerometer.getMaximumRange() + ", resolution: " + mAccelerometer.getResolution() +
                    ", minDelay: " + mAccelerometer.getMinDelay());
            addDiagnosticLog("Accel OK: " + mAccelerometer.getName());
        } else {
            Log.e(TAG, "Accelerometer NOT AVAILABLE");
            addDiagnosticLog("Accel: NOT AVAILABLE");
        }
    }

    private void loadPreferences() {
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            mSensorsActive = prefs.getBoolean("active", true);
            mIsLeftHand = prefs.getBoolean("left_hand", true);
            mAngleThreshold = prefs.getFloat("angle_thresh", 35f); // Reduced default from 45f to 35f for better sensitivity
            mPinchThreshold = prefs.getFloat("pinch_thresh", 2.2f);
            mClenchThreshold = prefs.getFloat("clench_thresh", 2.2f); // reduced from 3.0f
            mHapticsEnabled = prefs.getBoolean("haptics", true);
            mFistGuardEnabled = prefs.getBoolean("fist_guard", false);
            if (!prefs.getBoolean("guard_migrated_v2", false)) {
                // Media gestures must work out of the box; fist arming is opt-in now.
                mFistGuardEnabled = false;
                prefs.edit().putBoolean("fist_guard", false)
                        .putBoolean("guard_migrated_v2", true).apply();
            }
            mAdvancedMode = prefs.getBoolean("advanced_mode", false);
            mDebugMode = prefs.getBoolean("debug_mode", false);

            // Load diagnostics log
            String savedLog = prefs.getString("diagnostics_log", "");
            if (!savedLog.isEmpty()) {
                mDiagnosticsLog = new StringBuilder(savedLog);
            }

            // Load statistics
            mGestureStatsNext = prefs.getInt("stats_next", 0);
            mGestureStatsPrevious = prefs.getInt("stats_previous", 0);
            mGestureStatsPlayPause = prefs.getInt("stats_playpause", 0);
            mGestureStatsFist = prefs.getInt("stats_fist", 0);
            mGestureStatsFailed = prefs.getInt("stats_failed", 0);
        } catch (Throwable ignored) {}
    }

    private void savePreferences() {
        try {
            SharedPreferences.Editor editor = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit();
            editor.putBoolean("active", mSensorsActive);
            editor.putBoolean("left_hand", mIsLeftHand);
            editor.putFloat("angle_thresh", mAngleThreshold);
            editor.putFloat("pinch_thresh", mPinchThreshold);
            editor.putFloat("clench_thresh", mClenchThreshold);
            editor.putBoolean("haptics", mHapticsEnabled);
            editor.putBoolean("fist_guard", mFistGuardEnabled);
            editor.putBoolean("advanced_mode", mAdvancedMode);
            editor.putBoolean("debug_mode", mDebugMode);

            // Save statistics
            editor.putInt("stats_next", mGestureStatsNext);
            editor.putInt("stats_previous", mGestureStatsPrevious);
            editor.putInt("stats_playpause", mGestureStatsPlayPause);
            editor.putInt("stats_fist", mGestureStatsFist);
            editor.putInt("stats_failed", mGestureStatsFailed);

            editor.apply();
        } catch (Throwable ignored) {}
    }

    private void initDetectors() {
        mWristDetector = new WristRotationDetector(
            mAngleThreshold, 0.8f, 100, 1000, GESTURE_COOLDOWN_MS, // Reduced minAngularSpeed from 1.2f to 0.8f, adjusted duration
            800, 0.25f, 200, 35.0f, mIsLeftHand // Reduced idleThreshold from 0.35f to 0.25f, increased idleTimeout
        );
        mPinchDetector = new DoublePinchDetector(
            mPinchThreshold, -(mPinchThreshold * 0.6f),
            4.0f, 900, GESTURE_COOLDOWN_MS, 2.5f
        );
        mFistDetector = new FistClenchDetector(
            mClenchThreshold, 1200, 2.2f // increased maxGyroMagnitude from 1.8f to 2.2f
        );
    }

    private void updateDetectors() {
        if (mWristDetector != null)
            mWristDetector.updateSettings(mAngleThreshold, GESTURE_COOLDOWN_MS, mIsLeftHand, 100, 1000); // Updated duration parameters
        if (mPinchDetector != null)
            mPinchDetector.updateSettings(mPinchThreshold, GESTURE_COOLDOWN_MS);
        if (mFistDetector != null)
            mFistDetector.updateSettings(mClenchThreshold, 1200); // Keep improved cooldown
    }

    // ==========================================
    // PURE NATIVE WEAR OS CIRCULAR UI
    // ==========================================
    private void buildNativeWearUI() {
        mRootLayout = new FrameLayout(this);
        mRootLayout.setBackgroundColor(0xFF000000); // Pure AMOLED Black
        mRootLayout.setFocusable(true);
        mRootLayout.setFocusableInTouchMode(true);

        // Screen container (fills 100% of round screen)
        mScreenContainer = new FrameLayout(this);
        mRootLayout.addView(mScreenContainer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Create 5 distinct native screens
        mScreens[0] = createTileScreen();
        mScreens[1] = createPlayerScreen();
        mScreens[2] = createSettingsScreen();
        mScreens[3] = createTrainingScreen();
        mScreens[4] = createDiagnosticsScreen();

        for (int i = 0; i < NUM_SCREENS; i++) {
            mScreenContainer.addView(mScreens[i], new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            mScreens[i].setVisibility(i == mCurrentScreen ? View.VISIBLE : View.GONE);
        }

        // Top Header: Digital Clock + EXACTLY 4 VISUAL ROUND DOTS
        LinearLayout topHeader = new LinearLayout(this);
        topHeader.setOrientation(LinearLayout.VERTICAL);
        topHeader.setGravity(Gravity.CENTER_HORIZONTAL);
        topHeader.setPadding(0, dp(12), 0, 0);

        mTimeHeaderView = new TextView(this);
        mTimeHeaderView.setTextColor(0xFF94A3B8); // Slate 400
        mTimeHeaderView.setTextSize(11);
        mTimeHeaderView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mTimeHeaderView.setText(mTimeFormat.format(new Date()));
        topHeader.addView(mTimeHeaderView);

        // 4 Physical circular Dot Views (not Unicode characters)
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
            mDotViews[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchToScreen(screenIdx);
                    vibrateFeedback(20);
                }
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
                // Active dot: elongated cyan pill
                p.width = dp(14);
                p.height = dp(6);
                mDotViews[i].setLayoutParams(p);
                mDotViews[i].setBackground(createPillDrawable(0xFF06B6D4, 0xFF22D3EE, dp(3)));
            } else {
                // Inactive dot: small muted circular dot
                p.width = dp(6);
                p.height = dp(6);
                mDotViews[i].setLayoutParams(p);
                mDotViews[i].setBackground(createCircleDrawable(0xFF334155, 0xFF475569));
            }
        }
    }

    // --------------------------------------------------
    // SCREEN 0: QUICK TILE (Главный экран / Плитка)
    // --------------------------------------------------
    private View createTileScreen() {
        mTileScrollView = new ScrollView(this);
        mTileScrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        mTileScrollView.setVerticalScrollBarEnabled(false);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setPadding(dp(20), dp(44), dp(20), dp(36));

        // Big Toggle Button: compact 124dp x 44dp to fit perfectly in circle
        mTilePowerButton = new Button(this);
        mTilePowerButton.setTextSize(13);
        mTilePowerButton.setTypeface(Typeface.DEFAULT_BOLD);
        updateTileButtonAppearance();

        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(dp(126), dp(44));
        btnParams.setMargins(0, dp(4), 0, dp(4));
        mTilePowerButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mSensorsActive = !mSensorsActive;
                savePreferences();
                updateTileButtonAppearance();
                vibrateFeedback(45);
                if (mSensorsActive) {
                    registerSensors();
                    mTileLastGestureText.setText(mFistGuardEnabled ? "✊ Активация: сожмите кулак" : "👂 Постоянное слушание");
                } else {
                    unregisterSensors();
                    mTileLastGestureText.setText("Жесты отключены");
                }
            }
        });
        layout.addView(mTilePowerButton, btnParams);

        mTileStatusSubtext = new TextView(this);
        mTileStatusSubtext.setTextColor(0xFF94A3B8);
        mTileStatusSubtext.setTextSize(10);
        mTileStatusSubtext.setText("Нажмите для вкл/выкл");
        mTileStatusSubtext.setGravity(Gravity.CENTER);
        layout.addView(mTileStatusSubtext);

        // Hand Switch Button: compact 124dp x 30dp
        mTileHandButton = new Button(this);
        updateHandButtonText(mTileHandButton);
        mTileHandButton.setTextSize(11);
        mTileHandButton.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(15)));
        mTileHandButton.setTextColor(0xFFE2E8F0);
        LinearLayout.LayoutParams handParams = new LinearLayout.LayoutParams(dp(126), dp(30));
        handParams.setMargins(0, dp(6), 0, dp(4));
        mTileHandButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mIsLeftHand = !mIsLeftHand;
                savePreferences();
                updateDetectors();
                updateHandButtonText(mTileHandButton);
                if (mSettingsHandBtn != null) updateHandButtonText(mSettingsHandBtn);
                vibrateFeedback(30);
            }
        });
        layout.addView(mTileHandButton, handParams);

        // Last Detected Gesture status badge
        mTileLastGestureText = new TextView(this);
        mTileLastGestureText.setTextColor(0xFF22D3EE); // Cyan 400
        mTileLastGestureText.setTextSize(10);
        mTileLastGestureText.setGravity(Gravity.CENTER);
        mTileLastGestureText.setText(mSensorsActive ? "Ожидание жеста..." : "Жесты отключены");
        layout.addView(mTileLastGestureText);

        // Direct Quick Button to Training & Calibration
        Button tileTrainingBtn = new Button(this);
        tileTrainingBtn.setText("🎓 Обучение жестов");
        tileTrainingBtn.setTextSize(10);
        tileTrainingBtn.setBackground(createPillDrawable(0xFF083344, 0xFF0E7490, dp(12)));
        tileTrainingBtn.setTextColor(0xFF22D3EE);
        LinearLayout.LayoutParams trainParams = new LinearLayout.LayoutParams(dp(130), dp(28));
        trainParams.setMargins(0, dp(3), 0, dp(3));
        tileTrainingBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchToScreen(3);
                vibrateFeedback(30);
            }
        });
        layout.addView(tileTrainingBtn, trainParams);

        // Bottom quick navigation bar: 4 compact circular icon buttons (32dp x 32dp)
        // Perfectly fits within the 180dp bottom width arc of circular screen!
        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER);
        navBar.setPadding(0, dp(4), 0, 0);

        Button toPlayerBtn = createCircleNavButton("🎵", new View.OnClickListener() {
            @Override
            public void onClick(View v) { switchToScreen(1); }
        });
        Button toTrainingBtn = createCircleNavButton("🎓", new View.OnClickListener() {
            @Override
            public void onClick(View v) { switchToScreen(3); }
        });
        Button toSettingsBtn = createCircleNavButton("⚙️", new View.OnClickListener() {
            @Override
            public void onClick(View v) { switchToScreen(2); }
        });
        Button toDiagnosticsBtn = createCircleNavButton("📊", new View.OnClickListener() {
            @Override
            public void onClick(View v) { switchToScreen(4); }
        });

        navBar.addView(toPlayerBtn);
        navBar.addView(toTrainingBtn);
        navBar.addView(toSettingsBtn);
        navBar.addView(toDiagnosticsBtn);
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
    // SCREEN 1: MUSIC PLAYER (Управление плеером)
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

        // Playback Buttons: Prev | Play/Pause | Next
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
        prevBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dispatchMediaAction(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Предыдущий трек");
            }
        });
        controls.addView(prevBtn, pPrev);

        mPlayerPlayPauseBtn = new Button(this);
        mPlayerPlayPauseBtn.setText(mIsPlaying ? "⏸" : "▶");
        mPlayerPlayPauseBtn.setTextSize(17);
        mPlayerPlayPauseBtn.setTextColor(0xFF000000);
        mPlayerPlayPauseBtn.setBackground(createCircleDrawable(0xFF06B6D4, 0xFF22D3EE));
        LinearLayout.LayoutParams pPlay = new LinearLayout.LayoutParams(dp(48), dp(48));
        mPlayerPlayPauseBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mIsPlaying = !mIsPlaying;
                mPlayerPlayPauseBtn.setText(mIsPlaying ? "⏸" : "▶");
                dispatchMediaAction(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, mIsPlaying ? "Воспроизведение" : "Пауза");
            }
        });
        controls.addView(mPlayerPlayPauseBtn, pPlay);

        Button nextBtn = new Button(this);
        nextBtn.setText("⏭");
        nextBtn.setTextSize(14);
        nextBtn.setTextColor(0xFFFFFFFF);
        nextBtn.setBackground(createCircleDrawable(0xFF1E293B, 0xFF334155));
        LinearLayout.LayoutParams pNext = new LinearLayout.LayoutParams(dp(40), dp(40));
        pNext.setMargins(dp(6), 0, 0, 0);
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dispatchMediaAction(KeyEvent.KEYCODE_MEDIA_NEXT, "Следующий трек");
            }
        });
        controls.addView(nextBtn, pNext);

        layout.addView(controls);

        // Volume Controls Row
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        volRow.setGravity(Gravity.CENTER);

        Button volDownBtn = new Button(this);
        volDownBtn.setText("🔉 -");
        volDownBtn.setTextSize(10);
        volDownBtn.setTextColor(0xFFE2E8F0);
        volDownBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(12)));
        volDownBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { adjustVolume(-1); }
        });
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
        volUpBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { adjustVolume(1); }
        });
        volRow.addView(volUpBtn, new LinearLayout.LayoutParams(dp(46), dp(26)));

        layout.addView(volRow);

        // Hint
        TextView hint = new TextView(this);
        hint.setTextColor(0xFF64748B);
        hint.setTextSize(9);
        hint.setText("Вращение: след/пред | Щипок: пауза");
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
    // SCREEN 2: SETTINGS (Настройки чувствительности)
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

        // Hand switch
        mSettingsHandBtn = new Button(this);
        updateHandButtonText(mSettingsHandBtn);
        mSettingsHandBtn.setTextSize(11);
        mSettingsHandBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(15)));
        mSettingsHandBtn.setTextColor(0xFFE2E8F0);
        mSettingsHandBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mIsLeftHand = !mIsLeftHand;
                savePreferences();
                updateDetectors();
                updateHandButtonText(mSettingsHandBtn);
                if (mTileHandButton != null) updateHandButtonText(mTileHandButton);
                vibrateFeedback(30);
            }
        });
        layout.addView(mSettingsHandBtn, new LinearLayout.LayoutParams(dp(140), dp(32)));

        // Angle Threshold Row
        layout.addView(createSettingRow("Порог вращения:", mAngleThreshold + "°",
            new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mAngleThreshold = Math.max(15f, mAngleThreshold - 5f); // Reduced min from 20f to 15f
                    savePreferences();
                    updateDetectors();
                    mSettingsAngleText.setText(((int)mAngleThreshold) + "°");
                    vibrateFeedback(20);
                }
            },
            new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mAngleThreshold = Math.min(70f, mAngleThreshold + 5f); // Reduced max from 80f to 70f
                    savePreferences();
                    updateDetectors();
                    mSettingsAngleText.setText(((int)mAngleThreshold) + "°");
                    vibrateFeedback(20);
                }
            },
            view -> mSettingsAngleText = view
        ));

        // Pinch Threshold Row
        layout.addView(createSettingRow("Порог щипка:", String.format(Locale.US, "%.1f g", mPinchThreshold),
            new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mPinchThreshold = Math.max(1.2f, mPinchThreshold - 0.2f);
                    savePreferences();
                    updateDetectors();
                    mSettingsPinchText.setText(String.format(Locale.US, "%.1f g", mPinchThreshold));
                    vibrateFeedback(20);
                }
            },
            new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mPinchThreshold = Math.min(4.0f, mPinchThreshold + 0.2f);
                    savePreferences();
                    updateDetectors();
                    mSettingsPinchText.setText(String.format(Locale.US, "%.1f g", mPinchThreshold));
                    vibrateFeedback(20);
                }
            },
            view -> mSettingsPinchText = view
        ));

        // Clench Activation Threshold Row
        layout.addView(createSettingRow("Активация (кулак):", String.format(Locale.US, "%.1f g", mClenchThreshold),
            new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mClenchThreshold = Math.max(1.5f, mClenchThreshold - 0.2f); // reduced min from 1.8f to 1.5f
                    savePreferences();
                    updateDetectors();
                    mSettingsClenchText.setText(String.format(Locale.US, "%.1f g", mClenchThreshold));
                    vibrateFeedback(20);
                }
            },
            new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mClenchThreshold = Math.min(4.0f, mClenchThreshold + 0.2f); // reduced max from 5.0f to 4.0f
                    savePreferences();
                    updateDetectors();
                    mSettingsClenchText.setText(String.format(Locale.US, "%.1f g", mClenchThreshold));
                    vibrateFeedback(20);
                }
            },
            view -> mSettingsClenchText = view
        ));

        // Gesture Listening Mode Toggle (Режим прослушивания жестов)
        // "Постоянное слушание" — медиа-жесты работают всегда без активации
        // "Через жест кулака" — сначала сжать кулак, затем 12с медиа-жесты
        mSettingsFistGuardBtn = new Button(this);
        updateFistGuardButtonText();
        mSettingsFistGuardBtn.setTextSize(10);
        mSettingsFistGuardBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(15)));
        mSettingsFistGuardBtn.setTextColor(0xFFE2E8F0);
        mSettingsFistGuardBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mFistGuardEnabled = !mFistGuardEnabled;
                savePreferences();
                updateFistGuardButtonText();
                vibrateFeedback(40);
                if (mTileLastGestureText != null) {
                    mTileLastGestureText.setText(mFistGuardEnabled ? "✊ Активация: сожмите кулак" : "👂 Постоянное слушание");
                }
            }
        });
        LinearLayout.LayoutParams guardP = new LinearLayout.LayoutParams(dp(180), dp(32));
        guardP.setMargins(0, dp(4), 0, dp(2));
        layout.addView(mSettingsFistGuardBtn, guardP);

        TextView guardHint = new TextView(this);
        guardHint.setTextColor(0xFF64748B);
        guardHint.setTextSize(9);
        guardHint.setGravity(Gravity.CENTER);
        guardHint.setText("Постоянное слушание — жесты всегда активны.\nЧерез кулак — сначала сжать кулак (12с).");
        guardHint.setPadding(0, 0, 0, dp(6));
        layout.addView(guardHint);

        // Haptic feedback toggle
        mSettingsHapticBtn = new Button(this);
        updateHapticButtonText();
        mSettingsHapticBtn.setTextSize(11);
        mSettingsHapticBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(15)));
        mSettingsHapticBtn.setTextColor(0xFFE2E8F0);
        mSettingsHapticBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mHapticsEnabled = !mHapticsEnabled;
                savePreferences();
                updateHapticButtonText();
                vibrateFeedback(50);
            }
        });
        LinearLayout.LayoutParams hapticP = new LinearLayout.LayoutParams(dp(140), dp(32));
        hapticP.setMargins(0, dp(4), 0, dp(6));
        layout.addView(mSettingsHapticBtn, hapticP);

        // Open Gesture Training & Calibration Button
        Button openTrainingSettingsBtn = new Button(this);
        openTrainingSettingsBtn.setText("🎓 Обучение и калибровка");
        openTrainingSettingsBtn.setTextSize(10);
        openTrainingSettingsBtn.setTextColor(0xFF22D3EE);
        openTrainingSettingsBtn.setBackground(createPillDrawable(0xFF083344, 0xFF0E7490, dp(14)));
        openTrainingSettingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchToScreen(3);
                vibrateFeedback(30);
            }
        });
        LinearLayout.LayoutParams trainSetP = new LinearLayout.LayoutParams(dp(156), dp(30));
        trainSetP.setMargins(0, dp(4), 0, dp(6));
        layout.addView(openTrainingSettingsBtn, trainSetP);

        // Test Vibration Button
        Button testVibBtn = new Button(this);
        testVibBtn.setText("📳 Проверить вибро");
        testVibBtn.setTextSize(10);
        testVibBtn.setTextColor(0xFF22D3EE);
        testVibBtn.setBackground(createPillDrawable(0xFF083344, 0xFF0E7490, dp(14)));
        testVibBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                vibrateFeedback(80);
            }
        });
        layout.addView(testVibBtn, new LinearLayout.LayoutParams(dp(140), dp(30)));

        // Advanced Mode Toggle
        Button advancedModeBtn = new Button(this);
        advancedModeBtn.setText(mAdvancedMode ? "🚀 Продвинутый: ВКЛ" : "🚀 Продвинутый: ВЫКЛ");
        advancedModeBtn.setTextSize(10);
        advancedModeBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(15)));
        advancedModeBtn.setTextColor(0xFFE2E8F0);
        advancedModeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mAdvancedMode = !mAdvancedMode;
                savePreferences();
                advancedModeBtn.setText(mAdvancedMode ? "🚀 Продвинутый: ВКЛ" : "🚀 Продвинутый: ВЫКЛ");
                updateDetectorsForAdvancedMode();
                vibrateFeedback(40);
            }
        });
        LinearLayout.LayoutParams advancedP = new LinearLayout.LayoutParams(dp(140), dp(32));
        advancedP.setMargins(0, dp(4), 0, dp(2));
        layout.addView(advancedModeBtn, advancedP);

        TextView advancedHint = new TextView(this);
        advancedHint.setTextColor(0xFF64748B);
        advancedHint.setTextSize(9);
        advancedHint.setGravity(Gravity.CENTER);
        advancedHint.setText("Продвинутый режим — повышенная чувствительность");
        advancedHint.setPadding(0, 0, 0, dp(6));
        layout.addView(advancedHint);

        // Debug Mode Toggle
        Button debugModeBtn = new Button(this);
        debugModeBtn.setText(mDebugMode ? "🔧 Отладка: ВКЛ" : "🔧 Отладка: ВЫКЛ");
        debugModeBtn.setTextSize(10);
        debugModeBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(15)));
        debugModeBtn.setTextColor(0xFFE2E8F0);
        debugModeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mDebugMode = !mDebugMode;
                savePreferences();
                debugModeBtn.setText(mDebugMode ? "🔧 Отладка: ВКЛ" : "🔧 Отладка: ВЫКЛ");
                if (mDebugMode) {
                    addDiagnosticLog("🔧 Режим отладки включён");
                } else {
                    addDiagnosticLog("🔧 Режим отладки выключен");
                }
                vibrateFeedback(40);
            }
        });
        LinearLayout.LayoutParams debugP = new LinearLayout.LayoutParams(dp(140), dp(32));
        debugP.setMargins(0, dp(4), 0, dp(6));
        layout.addView(debugModeBtn, debugP);

        mSettingsScrollView.addView(layout);
        return mSettingsScrollView;
    }

    private void updateDetectorsForAdvancedMode() {
        if (mAdvancedMode) {
            // More sensitive settings for advanced mode
            if (mWristDetector != null) {
                mWristDetector.updateSettings(mAngleThreshold * 0.7f, (long)(GESTURE_COOLDOWN_MS * 0.8f), mIsLeftHand, 80, 1200);
            }
            if (mPinchDetector != null) {
                mPinchDetector.updateSettings(mPinchThreshold * 0.8f, (long)(GESTURE_COOLDOWN_MS * 0.8f));
            }
            if (mFistDetector != null) {
                mFistDetector.updateSettings(mClenchThreshold * 0.8f, 900);
            }
        } else {
            // Normal settings
            updateDetectors();
        }
    }

    private interface TextViewBinder {
        void bind(TextView tv);
    }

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

    private void updateFistGuardButtonText() {
        if (mSettingsFistGuardBtn == null) return;
        mSettingsFistGuardBtn.setText(mFistGuardEnabled ? "✊ Режим: через кулак" : "👂 Режим: постоянное слушание");
    }

    // --------------------------------------------------
    // SCREEN 3: GESTURE TRAINING & CALIBRATION (Обучение)
    // --------------------------------------------------
    private View createTrainingScreen() {
        mTrainingScrollView = new ScrollView(this);
        mTrainingScrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        mTrainingScrollView.setVerticalScrollBarEnabled(false);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setPadding(dp(20), dp(44), dp(20), dp(36));

        TextView title = new TextView(this);
        title.setText("🎓 Обучение жестов");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, dp(4));
        layout.addView(title);

        // --- SECTION A: SELECTION MENU ---
        mTrainingMenuLayout = new LinearLayout(this);
        mTrainingMenuLayout.setOrientation(LinearLayout.VERTICAL);
        mTrainingMenuLayout.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView menuSub = new TextView(this);
        menuSub.setText("Выберите жест для калибровки:");
        menuSub.setTextColor(0xFF94A3B8);
        menuSub.setTextSize(10);
        menuSub.setGravity(Gravity.CENTER);
        menuSub.setPadding(0, 0, 0, dp(6));
        mTrainingMenuLayout.addView(menuSub);

        mTrainingMenuLayout.addView(createTrainingChoiceButton("🔄 След. трек (Вращение наружу)", new Runnable() {
            @Override
            public void run() { startGestureTraining(TRAINING_OUTWARD); }
        }));
        mTrainingMenuLayout.addView(createTrainingChoiceButton("🔄 Пред. трек (Вращение внутрь)", new Runnable() {
            @Override
            public void run() { startGestureTraining(TRAINING_INWARD); }
        }));
        mTrainingMenuLayout.addView(createTrainingChoiceButton("✌️ Play/Pause (Щипок)", new Runnable() {
            @Override
            public void run() { startGestureTraining(TRAINING_PINCH); }
        }));
        mTrainingMenuLayout.addView(createTrainingChoiceButton("✊ Активация (Кулак)", new Runnable() {
            @Override
            public void run() { startGestureTraining(TRAINING_FIST); }
        }));

        layout.addView(mTrainingMenuLayout);

        // --- SECTION B: ACTIVE TRAINING MODE ---
        mTrainingActiveLayout = new LinearLayout(this);
        mTrainingActiveLayout.setOrientation(LinearLayout.VERTICAL);
        mTrainingActiveLayout.setGravity(Gravity.CENTER_HORIZONTAL);
        mTrainingActiveLayout.setVisibility(View.GONE);

        mTrainingGestureTitle = new TextView(this);
        mTrainingGestureTitle.setTextColor(0xFF22D3EE);
        mTrainingGestureTitle.setTextSize(12);
        mTrainingGestureTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mTrainingGestureTitle.setGravity(Gravity.CENTER);
        mTrainingActiveLayout.addView(mTrainingGestureTitle);

        mTrainingInstructionText = new TextView(this);
        mTrainingInstructionText.setTextColor(0xFFCBD5E1);
        mTrainingInstructionText.setTextSize(10);
        mTrainingInstructionText.setGravity(Gravity.CENTER);
        mTrainingInstructionText.setPadding(0, dp(2), 0, dp(4));
        mTrainingActiveLayout.addView(mTrainingInstructionText);

        mTrainingRepsCounter = new TextView(this);
        mTrainingRepsCounter.setTextColor(0xFFFFFFFF);
        mTrainingRepsCounter.setTextSize(16);
        mTrainingRepsCounter.setTypeface(Typeface.DEFAULT_BOLD);
        mTrainingRepsCounter.setGravity(Gravity.CENTER);
        mTrainingRepsCounter.setText("0 / 5");
        mTrainingActiveLayout.addView(mTrainingRepsCounter);

        mTrainingProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        mTrainingProgressBar.setMax(5);
        mTrainingProgressBar.setProgress(0);
        LinearLayout.LayoutParams progP = new LinearLayout.LayoutParams(dp(140), dp(8));
        progP.setMargins(0, dp(3), 0, dp(5));
        mTrainingActiveLayout.addView(mTrainingProgressBar, progP);

        mTrainingLiveFeedbackText = new TextView(this);
        mTrainingLiveFeedbackText.setTextColor(0xFF94A3B8);
        mTrainingLiveFeedbackText.setTextSize(10);
        mTrainingLiveFeedbackText.setGravity(Gravity.CENTER);
        mTrainingLiveFeedbackText.setText("Делайте жест - авто-подтверждение");
        mTrainingActiveLayout.addView(mTrainingLiveFeedbackText);

        // Manual confirm button is no longer needed with auto-confirm, keeping for future use
        mTrainingConfirmBtn = new Button(this);
        mTrainingConfirmBtn.setText("✓ Подтвердить");
        mTrainingConfirmBtn.setTextSize(12);
        mTrainingConfirmBtn.setTypeface(Typeface.DEFAULT_BOLD);
        mTrainingConfirmBtn.setTextColor(0xFF000000);
        mTrainingConfirmBtn.setBackground(createPillDrawable(0xFF22C55E, 0xFF16A34A, dp(16)));
        mTrainingConfirmBtn.setVisibility(View.GONE); // Hidden by default with auto-confirm
        mTrainingConfirmBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { confirmTrainingRepetition(); }
        });
        LinearLayout.LayoutParams confirmP = new LinearLayout.LayoutParams(dp(160), dp(36));
        confirmP.setMargins(0, dp(6), 0, dp(6));
        mTrainingActiveLayout.addView(mTrainingConfirmBtn, confirmP);

        mTrainingSuccessBanner = new TextView(this);
        mTrainingSuccessBanner.setTextColor(0xFF22C55E);
        mTrainingSuccessBanner.setTextSize(11);
        mTrainingSuccessBanner.setTypeface(Typeface.DEFAULT_BOLD);
        mTrainingSuccessBanner.setGravity(Gravity.CENTER);
        mTrainingSuccessBanner.setPadding(0, dp(4), 0, dp(4));
        mTrainingSuccessBanner.setVisibility(View.GONE);
        mTrainingActiveLayout.addView(mTrainingSuccessBanner);

        mTrainingRestartBtn = new Button(this);
        mTrainingRestartBtn.setText("↺ Повторить");
        mTrainingRestartBtn.setTextSize(10);
        mTrainingRestartBtn.setTextColor(0xFF22D3EE);
        mTrainingRestartBtn.setBackground(createPillDrawable(0xFF083344, 0xFF0E7490, dp(12)));
        mTrainingRestartBtn.setVisibility(View.GONE);
        mTrainingRestartBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startGestureTraining(mActiveTrainingGesture);
            }
        });
        LinearLayout.LayoutParams restartP = new LinearLayout.LayoutParams(dp(150), dp(28));
        restartP.setMargins(0, dp(3), 0, dp(3));
        mTrainingActiveLayout.addView(mTrainingRestartBtn, restartP);

        mTrainingBackBtn = new Button(this);
        mTrainingBackBtn.setText("⬅ Другой жест");
        mTrainingBackBtn.setTextSize(10);
        mTrainingBackBtn.setTextColor(0xFFE2E8F0);
        mTrainingBackBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(12)));
        mTrainingBackBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopGestureTraining();
            }
        });
        LinearLayout.LayoutParams backP = new LinearLayout.LayoutParams(dp(150), dp(28));
        backP.setMargins(0, dp(2), 0, dp(4));
        mTrainingActiveLayout.addView(mTrainingBackBtn, backP);

        layout.addView(mTrainingActiveLayout);

        // --- SECTION C: LIVE SENSORS PREVIEW ---
        LinearLayout sensorsBox = new LinearLayout(this);
        sensorsBox.setOrientation(LinearLayout.VERTICAL);
        sensorsBox.setGravity(Gravity.CENTER_HORIZONTAL);
        sensorsBox.setPadding(0, dp(8), 0, 0);

        mSensorsGyroText = new TextView(this);
        mSensorsGyroText.setText("Гиро: Gx:0 Gy:0 Gz:0");
        mSensorsGyroText.setTextColor(0xFF38BDF8);
        mSensorsGyroText.setTextSize(9);
        sensorsBox.addView(mSensorsGyroText);

        mSensorsAccelText = new TextView(this);
        mSensorsAccelText.setText("Аксель: Ax:0 Ay:0 Az:9.8");
        mSensorsAccelText.setTextColor(0xFFA78BFA);
        mSensorsAccelText.setTextSize(9);
        sensorsBox.addView(mSensorsAccelText);

        mSensorsIntensityBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        mSensorsIntensityBar.setMax(100);
        mSensorsIntensityBar.setProgress(0);
        LinearLayout.LayoutParams barP = new LinearLayout.LayoutParams(dp(130), dp(6));
        barP.setMargins(0, dp(2), 0, dp(4));
        sensorsBox.addView(mSensorsIntensityBar, barP);

        mSensorsTriggerAlert = new TextView(this);
        mSensorsTriggerAlert.setText("Датчики активны");
        mSensorsTriggerAlert.setTextColor(0xFF22C55E);
        mSensorsTriggerAlert.setTextSize(9);
        mSensorsTriggerAlert.setTypeface(Typeface.DEFAULT_BOLD);
        mSensorsTriggerAlert.setGravity(Gravity.CENTER);
        sensorsBox.addView(mSensorsTriggerAlert);

        layout.addView(sensorsBox);

        mTrainingScrollView.addView(layout);
        return mTrainingScrollView;
    }

    // --------------------------------------------------
    // SCREEN 4: DIAGNOSTICS & LOGGING (Диагностика)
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

        // Statistics section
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
        mDiagnosticsStatsText.setText("Следующий: 0\nПредыдущий: 0\nPlay/Pause: 0\nКулак: 0\nОшибки: 0");
        layout.addView(mDiagnosticsStatsText);

        // Live sensors section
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

        // Log section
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

        // Action buttons
        LinearLayout actionButtons = new LinearLayout(this);
        actionButtons.setOrientation(LinearLayout.HORIZONTAL);
        actionButtons.setGravity(Gravity.CENTER);
        actionButtons.setPadding(0, dp(4), 0, 0);

        mDiagnosticsClearBtn = new Button(this);
        mDiagnosticsClearBtn.setText("🗑️ Очистить");
        mDiagnosticsClearBtn.setTextSize(9);
        mDiagnosticsClearBtn.setTextColor(0xFFE2E8F0);
        mDiagnosticsClearBtn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(10)));
        mDiagnosticsClearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mDiagnosticsLog.setLength(0);
                mDiagnosticsLogText.setText("Лог очищен");
                vibrateFeedback(30);
            }
        });
        LinearLayout.LayoutParams clearP = new LinearLayout.LayoutParams(dp(80), dp(28));
        clearP.setMargins(0, 0, dp(4), 0);
        actionButtons.addView(mDiagnosticsClearBtn, clearP);

        mDiagnosticsExportBtn = new Button(this);
        mDiagnosticsExportBtn.setText("📤 Сохранить");
        mDiagnosticsExportBtn.setTextSize(9);
        mDiagnosticsExportBtn.setTextColor(0xFF22D3EE);
        mDiagnosticsExportBtn.setBackground(createPillDrawable(0xFF083344, 0xFF0E7490, dp(10)));
        mDiagnosticsExportBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveDiagnosticsLog();
                vibrateFeedback(30);
            }
        });
        LinearLayout.LayoutParams exportP = new LinearLayout.LayoutParams(dp(80), dp(28));
        actionButtons.addView(mDiagnosticsExportBtn, exportP);

        layout.addView(actionButtons);

        mDiagnosticsScrollView.addView(layout);
        return mDiagnosticsScrollView;
    }

    private void updateDiagnosticsUI() {
        if (mCurrentScreen != 4) return;

        // Update statistics
        if (mDiagnosticsStatsText != null) {
            mDiagnosticsStatsText.setText(String.format(
                "Следующий: %d\nПредыдущий: %d\nPlay/Pause: %d\nКулак: %d\nОшибки: %d",
                mGestureStatsNext, mGestureStatsPrevious, mGestureStatsPlayPause,
                mGestureStatsFist, mGestureStatsFailed
            ));
        }

        // Update live sensors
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

        // Keep log size manageable
        if (mDiagnosticsLog.length() > 2000) {
            int start = mDiagnosticsLog.indexOf("\n", 500);
            if (start > 0) {
                mDiagnosticsLog.delete(0, start + 1);
            }
        }

        if (mDiagnosticsLogText != null && mCurrentScreen == 4) {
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

    private Button createTrainingChoiceButton(String text, final Runnable action) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setTextSize(10);
        btn.setTextColor(0xFFE2E8F0);
        btn.setBackground(createPillDrawable(0xFF1E293B, 0xFF334155, dp(14)));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(160), dp(32));
        p.setMargins(0, dp(3), 0, dp(3));
        btn.setLayoutParams(p);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                vibrateFeedback(30);
                action.run();
            }
        });
        return btn;
    }

    private void startGestureTraining(int gesture) {
        mActiveTrainingGesture = gesture;
        mTrainingRepsCompleted = 0;
        mTrainingAccumulatedSum = 0f;
        mTrainingFinished = false;
        mTrainingBufferCount = 0;
        mTrainingBufferHead = 0;

        mTrainingMenuLayout.setVisibility(View.GONE);
        mTrainingActiveLayout.setVisibility(View.VISIBLE);
        mTrainingSuccessBanner.setVisibility(View.GONE);
        mTrainingRestartBtn.setVisibility(View.GONE);
        mTrainingConfirmBtn.setVisibility(View.GONE); // Hide manual confirm button

        mTrainingProgressBar.setProgress(0);
        mTrainingRepsCounter.setText("0 / " + TRAINING_TARGET_REPS);
        mTrainingLiveFeedbackText.setText("Делайте жест - авто-подтверждение");
        mLastAutoConfirmTime = 0;

        switch (gesture) {
            case TRAINING_OUTWARD:
                mTrainingGestureTitle.setText("🔄 Вращение наружу");
                mTrainingInstructionText.setText(mIsLeftHand
                    ? "Поверните кисть влево от себя (авто-подтверждение)"
                    : "Поверните кисть вправо от себя (авто-подтверждение)");
                break;
            case TRAINING_INWARD:
                mTrainingGestureTitle.setText("🔄 Вращение внутрь");
                mTrainingInstructionText.setText(mIsLeftHand
                    ? "Поверните кисть вправо к телу (авто-подтверждение)"
                    : "Поверните кисть влево к телу (авто-подтверждение)");
                break;
            case TRAINING_PINCH:
                mTrainingGestureTitle.setText("✌️ Щипок пальцами");
                mTrainingInstructionText.setText("Сделайте четкий щипок пальцами (авто-подтверждение)");
                break;
            case TRAINING_FIST:
                mTrainingGestureTitle.setText("✊ Активация (Кулак)");
                mTrainingInstructionText.setText("Энергично сожмите кисть в кулак (авто-подтверждение)");
                break;
        }
        vibrateFeedback(40);
    }

    private void resetTrainingState() {
        mActiveTrainingGesture = TRAINING_NONE;
        mTrainingFinished = false;
        mTrainingBufferCount = 0;
        mTrainingBufferHead = 0;
        if (mTrainingMenuLayout != null) mTrainingMenuLayout.setVisibility(View.VISIBLE);
        if (mTrainingActiveLayout != null) mTrainingActiveLayout.setVisibility(View.GONE);
        if (mTrainingConfirmBtn != null) mTrainingConfirmBtn.setVisibility(View.GONE);
        if (mWristDetector != null) mWristDetector.reset();
        if (mPinchDetector != null) mPinchDetector.reset();
        if (mFistDetector != null) mFistDetector.reset();
    }

    private void stopGestureTraining() {
        mActiveTrainingGesture = TRAINING_NONE;
        mTrainingFinished = false;
        mTrainingMenuLayout.setVisibility(View.VISIBLE);
        mTrainingActiveLayout.setVisibility(View.GONE);
        if (mTrainingConfirmBtn != null) mTrainingConfirmBtn.setVisibility(View.GONE);
        vibrateFeedback(25);
    }

    private void recordTrainingRepetition(float val, final String name) {
        mLastGestureTimestamp = SystemClock.elapsedRealtime();
        mTrainingRepsCompleted++;
        mTrainingAccumulatedSum += val;
        vibrateFeedback(60);

        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mTrainingRepsCounter != null) {
                    mTrainingRepsCounter.setText(mTrainingRepsCompleted + " / " + TRAINING_TARGET_REPS);
                }
                if (mTrainingProgressBar != null) {
                    mTrainingProgressBar.setProgress(mTrainingRepsCompleted);
                }
                if (mTrainingLiveFeedbackText != null) {
                    mTrainingLiveFeedbackText.setText("Отлично! Движение #" + mTrainingRepsCompleted + " записано");
                }

                if (mTrainingRepsCompleted >= TRAINING_TARGET_REPS) {
                    if (mTrainingConfirmBtn != null) mTrainingConfirmBtn.setVisibility(View.GONE);
                    completeTraining();
                }
            }
        });
    }

    private void completeTraining() {
        mTrainingFinished = true;
        vibrateFeedback(140);

        float avg = mTrainingAccumulatedSum / (float) TRAINING_TARGET_REPS;
        String resultMsg = "";

        // Improved calibration formulas with better sensitivity ranges
        if (mActiveTrainingGesture == TRAINING_OUTWARD || mActiveTrainingGesture == TRAINING_INWARD) {
            // For wrist rotation: use a more adaptive formula based on average gyro speed
            mAngleThreshold = Math.max(20f, Math.min(70f, (avg / 3.5f) * 0.9f)); // avg = deg/s
            resultMsg = "Порог вращения: " + ((int) mAngleThreshold) + "°";
            if (mSettingsAngleText != null) mSettingsAngleText.setText(((int) mAngleThreshold) + "°");
        } else if (mActiveTrainingGesture == TRAINING_PINCH) {
            // For pinch: more sensitive threshold calculation
            mPinchThreshold = Math.max(1.2f, Math.min(3.2f, 1.0f + 2.0f * Math.max(0f, avg - 1.0f)));
            resultMsg = String.format(Locale.US, "Порог щипка: %.1f g", mPinchThreshold);
            if (mSettingsPinchText != null) mSettingsPinchText.setText(String.format(Locale.US, "%.1f g", mPinchThreshold));
        } else if (mActiveTrainingGesture == TRAINING_FIST) {
            // For fist: improved threshold with better range
            mClenchThreshold = Math.max(1.4f, Math.min(4.0f, 1.0f + 2.0f * Math.max(0f, avg - 1.0f)));
            resultMsg = String.format(Locale.US, "Порог активации (кулак): %.1f g", mClenchThreshold);
            if (mSettingsClenchText != null) mSettingsClenchText.setText(String.format(Locale.US, "%.1f g", mClenchThreshold));
        }

        savePreferences();
        updateDetectors();

        final String bannerText = "✅ Жест откалиброван!\n" + resultMsg;
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mTrainingSuccessBanner != null) {
                    mTrainingSuccessBanner.setText(bannerText);
                    mTrainingSuccessBanner.setVisibility(View.VISIBLE);
                }
                if (mTrainingRestartBtn != null) {
                    mTrainingRestartBtn.setVisibility(View.VISIBLE);
                }
                if (mTrainingLiveFeedbackText != null) {
                    mTrainingLiveFeedbackText.setText("Калибровка сохранена в памяти часов!");
                }
            }
        });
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
                            // User swiped Left-to-Right -> Go to PREVIOUS screen
                            if (mCurrentScreen > 0) {
                                switchToScreen(mCurrentScreen - 1);
                                vibrateFeedback(25);
                                return true;
                            }
                        } else {
                            // User swiped Right-to-Left -> Go to NEXT screen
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

    // Intercept touch events without blocking button clicks
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (mGestureDetector != null) {
            mGestureDetector.onTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    // ==========================================
    // ROTARY BEZEL (TOUCH BEZEL ON SM-R860)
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
            // Screen 1: Player -> Adjust volume up/down
            adjustVolume(delta > 0 ? 1 : -1);
        } else if (mCurrentScreen == 0 && mTileScrollView != null) {
            // Screen 0: Tile -> Scroll content
            mTileScrollView.smoothScrollBy(0, (int) (delta * 80));
        } else if (mCurrentScreen == 2 && mSettingsScrollView != null) {
            // Screen 2: Settings -> Scroll content
            mSettingsScrollView.smoothScrollBy(0, (int) (delta * 80));
        } else if (mCurrentScreen == 3 && mTrainingScrollView != null) {
            // Screen 3: Gesture Training -> Scroll content
            mTrainingScrollView.smoothScrollBy(0, (int) (delta * 80));
        } else {
            // Screen 0: Tile -> Bezel rotates between screens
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

    // Hardware back button navigation
    @Override
    @SuppressWarnings("deprecation")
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
        if (screenIndex != mCurrentScreen && mActiveTrainingGesture != TRAINING_NONE) {
            // Otherwise processSensors keeps routing every sample to training and
            // real gestures are never detected.
            resetTrainingState();
        }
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
    // HARDWARE SENSOR PROCESSING & GESTURE ENGINE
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
        if (mFistDetector != null) mFistDetector.reset();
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

        // Detectors are fed once per accelerometer sample (gyro just refreshes the
        // latest values). Feeding on every event duplicated acc samples with tiny dt,
        // which inflated jerk in FistClenchDetector and caused phantom arming.
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            long eventMs = event.timestamp / 1_000_000L; // nanoseconds since boot -> milliseconds
            processSensors(eventMs, mLastGx, mLastGy, mLastGz, mLastAx, mLastAy, mLastAz);
        }
        updateLiveSensorsUI();
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    // ==========================================
    // HARDWARE SENSOR PROCESSING & GESTURE ENGINE
    // ==========================================
    private synchronized void processSensors(long now, float gx, float gy, float gz,
                                             float ax, float ay, float az) {
        if (mActiveTrainingGesture != TRAINING_NONE && !mTrainingFinished) {
            processTraining(now, gx, gy, gz, ax, ay, az);
            // Keep wrist detector window warm so live angle is visible on screen 3
            if (mWristDetector != null
                    && (mActiveTrainingGesture == TRAINING_OUTWARD
                        || mActiveTrainingGesture == TRAINING_INWARD)) {
                mWristDetector.process(now, gx, gy, gz, ax, ay, az);
            }
            return;
        }

        if (now - mLastGestureTimestamp < CROSS_GESTURE_DEBOUNCE_MS) return;

        if (mFistGuardEnabled) {
            int fist = mFistDetector.process(now, gx, gy, gz, ax, ay, az);
            if (fist == FistClenchDetector.RESULT_ACTIVATE) {
                mLastGestureTimestamp = now;
                mIsArmed = true;
                mArmedUntilTime = now + ARM_GUARD_WINDOW_MS;
                vibrateDoublePulse();
                triggerGestureAction("Сжатие кулака", "🔓 Взведено (12с)", -1);
                return;
            }
        }

        boolean canExecuteMedia = !mFistGuardEnabled || (mIsArmed && now <= mArmedUntilTime);
        if (canExecuteMedia) {
            int wrist = mWristDetector.process(now, gx, gy, gz, ax, ay, az);
            if (wrist == WristRotationDetector.RESULT_NEXT) {
                mLastGestureTimestamp = now;
                mIsArmed = true;
                mArmedUntilTime = now + ARM_GUARD_WINDOW_MS;
                triggerGestureAction("Вращение наружу", "Следующий трек", KeyEvent.KEYCODE_MEDIA_NEXT);
                return;
            } else if (wrist == WristRotationDetector.RESULT_PREVIOUS) {
                mLastGestureTimestamp = now;
                mIsArmed = true;
                mArmedUntilTime = now + ARM_GUARD_WINDOW_MS;
                triggerGestureAction("Вращение внутрь", "Предыдущий трек", KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                return;
            }

            int pinch = mPinchDetector.process(now, gx, gy, gz, ax, ay, az);
            if (pinch == DoublePinchDetector.RESULT_PLAY_PAUSE) {
                mLastGestureTimestamp = now;
                mIsArmed = true;
                mArmedUntilTime = now + ARM_GUARD_WINDOW_MS;
                mIsPlaying = !mIsPlaying;
                if (mPlayerPlayPauseBtn != null) mPlayerPlayPauseBtn.setText(mIsPlaying ? "⏸" : "▶");
                triggerGestureAction("Двойной щипок", mIsPlaying ? "Воспроизведение" : "Пауза", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                return;
            }
        } else if (mFistGuardEnabled && (!mIsArmed || now > mArmedUntilTime)) {
            if (now - mLastGuardNotifyTime > 2000) {
                mLastGuardNotifyTime = now;
                notifyActivationNeeded();
            }
        }

        // Update diagnostics UI with sensor data
        updateDiagnosticsUI();
    }

    private void processTraining(long now, float gx, float gy, float gz,
                                 float ax, float ay, float az) {
        float value = 0f;
        boolean validDir = true;

        if (mActiveTrainingGesture == TRAINING_OUTWARD || mActiveTrainingGesture == TRAINING_INWARD) {
            // Improved wrist rotation detection using gyroscope magnitude
            float gyroMag = (float) Math.sqrt(gx * gx + gy * gy + gz * gz);
            value = (float) Math.toDegrees(gyroMag);
            boolean isOutward = mIsLeftHand ? (gy < 0) : (gy > 0);
            validDir = (mActiveTrainingGesture == TRAINING_OUTWARD && isOutward)
                    || (mActiveTrainingGesture == TRAINING_INWARD && !isOutward);
        } else {
            value = (float) Math.sqrt(ax * ax + ay * ay + az * az) / 9.80665f;
        }

        // Store in ring buffer
        mTrainingBufferValue[mTrainingBufferHead] = value;
        mTrainingBufferTime[mTrainingBufferHead] = now;
        mTrainingBufferValidDir[mTrainingBufferHead] = validDir;
        mTrainingBufferHead = (mTrainingBufferHead + 1) % TRAINING_BUFFER_SIZE;
        if (mTrainingBufferCount < TRAINING_BUFFER_SIZE) mTrainingBufferCount++;

        // Training records even tiny motions: wrist >25 deg/s, pinch/fist >0.05 g deviation from gravity.
        final boolean isWristTraining = mActiveTrainingGesture == TRAINING_OUTWARD
                || mActiveTrainingGesture == TRAINING_INWARD;
        final float signal = isWristTraining ? value : Math.abs(value - 1.0f);
        final float minThreshold = isWristTraining ? 25f
                : (mActiveTrainingGesture == TRAINING_PINCH ? 0.05f : 0.06f);
        final boolean motionDetected = validDir && signal >= minThreshold;

        boolean prevAbove = false;
        if (isWristTraining && mTrainingBufferCount >= 2) {
            int prevIdx = (mTrainingBufferHead - 2 + TRAINING_BUFFER_SIZE) % TRAINING_BUFFER_SIZE;
            prevAbove = mTrainingBufferValidDir[prevIdx]
                    && mTrainingBufferValue[prevIdx] >= minThreshold;
        }
        boolean confirm = motionDetected && (!isWristTraining || prevAbove);
        if (confirm && now - mLastAutoConfirmTime > AUTO_CONFIRM_COOLDOWN_MS) {
            mLastAutoConfirmTime = now;
            recordTrainingRepetition(value, "Авто-подтверждение");
            return;
        }

        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mTrainingLiveFeedbackText != null) {
                    mTrainingLiveFeedbackText.setText(motionDetected
                        ? "✔ Жест зафиксирован..."
                        : "Делайте жест...");
                }
            }
        });
    }

    // Manual confirmation method is no longer needed with auto-confirm
    // Kept for potential future use or manual override
    private void confirmTrainingRepetition() {
        if (mTrainingFinished || mActiveTrainingGesture == TRAINING_NONE) return;

        long now = SystemClock.elapsedRealtime();
        float bestValue = 0f;
        boolean bestValidDir = true;

        // Improved time window analysis - use data from 50–600ms before the tap
        for (int i = 0; i < mTrainingBufferCount; i++) {
            int idx = (mTrainingBufferHead - 1 - i + TRAINING_BUFFER_SIZE * 2) % TRAINING_BUFFER_SIZE;
            long ts = mTrainingBufferTime[idx];
            long age = now - ts;
            if (age < 50) continue; // Skip very recent data (tap-induced shake)
            if (age > 600) break;   // Skip too old data
            if (mTrainingBufferValue[idx] > bestValue) {
                bestValue = mTrainingBufferValue[idx];
                bestValidDir = mTrainingBufferValidDir[idx];
            }
        }

        // Improved minimum thresholds with more realistic values
        float minThreshold;
        String errorText;
        if (mActiveTrainingGesture == TRAINING_OUTWARD || mActiveTrainingGesture == TRAINING_INWARD) {
            minThreshold = 60f; // reduced from 80f
            errorText = bestValidDir ? "Сделайте вращение активнее" : "Неверное направление, повторите";
        } else if (mActiveTrainingGesture == TRAINING_PINCH) {
            minThreshold = 1.2f; // reduced from 1.3f
            errorText = "Сделайте щипок активнее";
        } else {
            minThreshold = 1.5f; // reduced from 1.8f
            errorText = "Сожмите кисть сильнее";
        }

        if (bestValue < minThreshold || (!bestValidDir && (mActiveTrainingGesture == TRAINING_OUTWARD || mActiveTrainingGesture == TRAINING_INWARD))) {
            vibrateFeedback(25);
            final String msg = errorText;
            mMainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (mTrainingLiveFeedbackText != null) {
                        mTrainingLiveFeedbackText.setText("⚠ " + msg);
                    }
                }
            });
            return;
        }

        recordTrainingRepetition(bestValue, "Записано");
    }

    private void notifyActivationNeeded() {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mTileLastGestureText != null) {
                    mTileLastGestureText.setText("✊ Активация: сожмите кулак");
                }
                if (mSensorsTriggerAlert != null) {
                    mSensorsTriggerAlert.setText("✊ Сожмите кулак для активации");
                }
            }
        });
    }

    private void writeDiag(String diag) {
        try {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().putString("diag", diag).apply();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to write diagnostic state", t);
        }
    }

    private void vibrateDoublePulse() {
        if (!mHapticsEnabled) {
            Log.w(TAG, "Haptics disabled in settings");
            return;
        }
        try {
            Vibrator v = getVibrator();
            if (v == null || !v.hasVibrator()) {
                Log.e(TAG, "Device reports no vibrator");
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                // Double pulse: short-strong-short pattern
                v.vibrate(VibrationEffect.createWaveform(new long[]{0, 40, 50, 60}, new int[]{0, 200, 0, 255}, -1));
                return;
            }
        } catch (Throwable ignored) {}
        vibrateFeedback(90);
    }

    private void triggerGestureAction(final String gestureName, final String actionName, final int keycode) {
        vibrateFeedback(70);

        // Update statistics
        if (keycode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            mGestureStatsNext++;
        } else if (keycode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            mGestureStatsPrevious++;
        } else if (keycode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            mGestureStatsPlayPause++;
        } else if (keycode == -1) {
            mGestureStatsFist++;
        }

        // Add to diagnostics log
        addDiagnosticLog("✅ " + gestureName + " -> " + actionName);

        if (keycode > 0) {
            sendMediaKey(keycode);
        }

        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mTileLastGestureText != null) {
                    mTileLastGestureText.setText("⚡ " + gestureName + " -> " + actionName);
                }
                if (mSensorsTriggerAlert != null) {
                    mSensorsTriggerAlert.setText("⚡ СРАБОТАЛ: " + gestureName.toUpperCase());
                    mMainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (mSensorsTriggerAlert != null) {
                                mSensorsTriggerAlert.setText("Ожидание жеста...");
                            }
                        }
                    }, 1200);
                }
                updateDiagnosticsUI();
            }
        });
    }

    /**
     * Sends a media key to the currently active media session.
     * - NEXT/PREVIOUS: prefer MediaController.skipToNext/Previous (reliable on Wear OS).
     * - PLAY/PAUSE: prefer AudioManager.dispatchMediaKeyEvent (system toggle, knows real state).
     */
    private void sendMediaKey(final int keycode) {
        boolean isToggle = keycode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                        || keycode == KeyEvent.KEYCODE_MEDIA_PLAY
                        || keycode == KeyEvent.KEYCODE_MEDIA_PAUSE;

        if (!isToggle && mMediaSessionManager != null) {
            try {
                List<MediaController> controllers = mMediaSessionManager.getActiveSessions(null);
                if (controllers != null && !controllers.isEmpty()) {
                    MediaController controller = controllers.get(0);
                    if (controller != null) {
                        MediaController.TransportControls tc = controller.getTransportControls();
                        if (tc != null) {
                            // Check if the action is supported by the media session
                            android.media.session.PlaybackState state = controller.getPlaybackState();
                            if (state != null) {
                                long actions = state.getActions();
                                if (keycode == KeyEvent.KEYCODE_MEDIA_NEXT) {
                                    if ((actions & android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT) != 0) {
                                        tc.skipToNext();
                                        Log.i(TAG, "MediaController.skipToNext() called");
                                        return;
                                    } else {
                                        Log.w(TAG, "SKIP_TO_NEXT not supported by media session");
                                    }
                                } else if (keycode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                                    if ((actions & android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0) {
                                        tc.skipToPrevious();
                                        Log.i(TAG, "MediaController.skipToPrevious() called");
                                        return;
                                    } else {
                                        Log.w(TAG, "SKIP_TO_PREVIOUS not supported by media session");
                                    }
                                }
                            } else {
                                // Fallback if state is null
                                if (keycode == KeyEvent.KEYCODE_MEDIA_NEXT) {
                                    tc.skipToNext();
                                    Log.i(TAG, "MediaController.skipToNext() called (no state check)");
                                    return;
                                } else if (keycode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                                    tc.skipToPrevious();
                                    Log.i(TAG, "MediaController.skipToPrevious() called (no state check)");
                                    return;
                                }
                            }
                        }
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "MediaController error, falling back to AudioManager", t);
            }
        }

        // Fallback to AudioManager dispatch
        if (mAudioManager != null) {
            try {
                dispatchKey(mAudioManager, keycode);
                Log.i(TAG, "AudioManager.dispatchMediaKeyEvent() called for keycode: " + keycode);
                writeDiag("key=" + keycode + " dispatched, musicActive=" + mAudioManager.isMusicActive());
            } catch (Throwable t) {
                writeDiag("dispatch failed: " + t);
            }
        }
    }

    /** Media key with real timestamps: events with eventTime=0 are dropped by many players (Yandex Music etc). */
    private static void dispatchKey(android.media.AudioManager am, int keycode) {
        long t = android.os.SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keycode, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, t + 60, KeyEvent.ACTION_UP, keycode, 0));
    }


    private void updateLiveSensorsUI() {
        if (mCurrentScreen != 3) return;

        if (mSensorsGyroText != null) {
            String sensorState = mSensorRegistrationOk
                    ? "Сенсоры: OK • событий " + mSensorEventCount
                    : "Сенсоры: ОШИБКА регистрации";
            String gyroAvail = (mGyroscope != null) ? mGyroscope.getName() : "НЕТ";
            String accelAvail = (mAccelerometer != null) ? mAccelerometer.getName() : "НЕТ";
            String gyroLine = sensorState + "\n" + String.format(Locale.US,
                "Гиро: %s\nАксель: %s\n\nГиро: X:%+.1f Y:%+.1f Z:%+.1f rad/s", gyroAvail, accelAvail, mLastGx, mLastGy, mLastGz);
            if (mWristDetector != null
                    && (mActiveTrainingGesture == TRAINING_OUTWARD
                        || mActiveTrainingGesture == TRAINING_INWARD)) {
                gyroLine += String.format(Locale.US, "\nУгол: %+.0f° / порог %+.0f°",
                    mWristDetector.getLiveAngleDegrees(), mWristDetector.getEffectiveThreshold());
            }
            mSensorsGyroText.setText(gyroLine);
        }
        if (mSensorsAccelText != null) {
            mSensorsAccelText.setText(String.format(Locale.US,
                "Аксель: X:%+.1f Y:%+.1f Z:%+.1f m/s²", mLastAx, mLastAy, mLastAz));
        }
        if (mSensorsIntensityBar != null) {
            float speed = (float) Math.sqrt(mLastGx * mLastGx + mLastGy * mLastGy + mLastGz * mLastGz);
            int percent = Math.min(100, (int) (speed * 20));
            mSensorsIntensityBar.setProgress(percent);
        }
        if (mSensorsTriggerAlert != null) {
            if (!mSensorRegistrationOk) {
                mSensorsTriggerAlert.setText("❌ Сенсоры не зарегистрированы");
                mSensorsTriggerAlert.setTextColor(0xFFEF4444);
            } else if (mSensorEventCount == 0) {
                mSensorsTriggerAlert.setText("⏳ Ожидание данных сенсоров...");
                mSensorsTriggerAlert.setTextColor(0xFFFBBF24);
            } else {
                mSensorsTriggerAlert.setText("✅ Датчики активны");
                mSensorsTriggerAlert.setTextColor(0xFF22C55E);
            }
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
                // Use predefined click effect for short durations, otherwise one-shot with strong amplitude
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
    // GRAPHIC HELPERS (ROUND WEAR DRAWABLES)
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
        if (mActiveTrainingGesture != TRAINING_NONE) resetTrainingState();
        unregisterSensors();
        startGestureForegroundService();
    }
}

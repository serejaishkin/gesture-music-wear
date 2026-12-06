package com.example.gesturemusicwear;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import android.content.pm.ServiceInfo;
import android.util.Log;
import android.view.KeyEvent;

import java.util.List;

public class GestureForegroundService extends Service implements SensorEventListener {
    private static final String TAG = "GestureWearSrv";
    private static final String CHANNEL_ID = "gesture_wear_channel";
    private static final String PREFS_NAME = "GestureWearPrefs";

    private static final long GESTURE_COOLDOWN_MS = 650L;
    private static final long CROSS_GESTURE_DEBOUNCE_MS = 300L;

    private SensorManager mSensorManager;
    private Sensor mGyroscope;
    private Sensor mAccelerometer;

    private WristRotationDetector mWristDetector;
    private PinchDetector mPinchDetector;

    private float mLastGx = 0f, mLastGy = 0f, mLastGz = 0f;
    private float mLastAx = 0f, mLastAy = 0f, mLastAz = 0f;
    private long mLastGestureTimestamp = 0L;

    private boolean mSensorsActive = true;
    private boolean mHapticsEnabled = true;
    private boolean mIsLeftHand = true;
    private float mWristAngleThreshold = 35f;
    private float mPinchThreshold = 2.2f;

    private AudioManager mAudioManager;
    private MediaSessionManager mMediaSessionManager;

    @Override
    public void onCreate() {
        super.onCreate();
        loadSettings();
        initDetectors();
        mSensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (mSensorManager != null) {
            mGyroscope = mSensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
            mAccelerometer = mSensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            logSensorAvailability();
        }
        mAudioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        mMediaSessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);

        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH);
            } else {
                startForeground(1, n);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Unable to promote sensor service to foreground", t);
            writeDiag("Ошибка FGS: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }
        if (mSensorsActive) registerSensors();
        return START_STICKY;
    }

    private synchronized void registerSensors() {
        if (mSensorManager == null) return;
        try {
            if (mGyroscope == null || mAccelerometer == null) {
                writeDiag("Сенсоры недоступны: gyro=" + (mGyroscope != null) + ", accel=" + (mAccelerometer != null));
                Log.e(TAG, "Required motion sensors are unavailable");
                return;
            }
            boolean gyroOk = mSensorManager.registerListener(this, mGyroscope, SensorManager.SENSOR_DELAY_GAME);
            boolean accelOk = mSensorManager.registerListener(this, mAccelerometer, SensorManager.SENSOR_DELAY_GAME);
            Log.i(TAG, "Sensor registration result (FGS): gyro=" + gyroOk + ", accel=" + accelOk);
            writeDiag("FGS reg: gyro=" + gyroOk + " accel=" + accelOk);
        } catch (Throwable t) {
            Log.w(TAG, "Sensor registration failed", t);
            writeDiag("FGS reg failed: " + t.getClass().getSimpleName());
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
        if (event.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            mLastGx = event.values[0];
            mLastGy = event.values[1];
            mLastGz = event.values[2];
        } else if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            mLastAx = event.values[0];
            mLastAy = event.values[1];
            mLastAz = event.values[2];
        }
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        long eventMs = event.timestamp / 1_000_000L;
        processSensors(eventMs, mLastGx, mLastGy, mLastGz,
                mLastAx, mLastAy, mLastAz);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void loadSettings() {
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            mSensorsActive = prefs.getBoolean("active", true);
            mIsLeftHand = prefs.getBoolean("left_hand", true);
            mWristAngleThreshold = prefs.getFloat("wrist_angle_thresh", 35f);
            mPinchThreshold = prefs.getFloat("pinch_thresh", 2.2f);
            mHapticsEnabled = prefs.getBoolean("haptics", true);
        } catch (Throwable ignored) {}
    }

    private void initDetectors() {
        mWristDetector = new WristRotationDetector(
            mWristAngleThreshold, 0.8f, 100, 1000, GESTURE_COOLDOWN_MS,
            800, 0.25f, 200, 35.0f, mIsLeftHand
        );
        mPinchDetector = new PinchDetector(mPinchThreshold, GESTURE_COOLDOWN_MS);
    }

    private void logSensorAvailability() {
        if (mGyroscope != null) {
            Log.i(TAG, "FGS Gyroscope: " + mGyroscope.getName() + ", vendor: " + mGyroscope.getVendor());
            writeDiag("FGS Gyro OK: " + mGyroscope.getName());
        } else {
            Log.e(TAG, "FGS Gyroscope NOT AVAILABLE");
            writeDiag("FGS Gyro: NOT AVAILABLE");
        }
        if (mAccelerometer != null) {
            Log.i(TAG, "FGS Accelerometer: " + mAccelerometer.getName() + ", vendor: " + mAccelerometer.getVendor());
            writeDiag("FGS Accel OK: " + mAccelerometer.getName());
        } else {
            Log.e(TAG, "FGS Accelerometer NOT AVAILABLE");
            writeDiag("FGS Accel: NOT AVAILABLE");
        }
    }

    private synchronized void processSensors(long now, float gx, float gy, float gz,
                                              float ax, float ay, float az) {
        if (now - mLastGestureTimestamp < CROSS_GESTURE_DEBOUNCE_MS) return;

        int wrist = mWristDetector.process(now, gx, gy, gz, ax, ay, az);
        if (wrist == WristRotationDetector.RESULT_NEXT) {
            mLastGestureTimestamp = now;
            triggerGestureAction("Вращение наружу", "Следующий трек",
                    KeyEvent.KEYCODE_MEDIA_NEXT);
            return;
        } else if (wrist == WristRotationDetector.RESULT_PREVIOUS) {
            mLastGestureTimestamp = now;
            triggerGestureAction("Вращение внутрь", "Предыдущий трек",
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS);
            return;
        }

        int pinch = mPinchDetector.process(now, gx, gy, gz, ax, ay, az);
        if (pinch == PinchDetector.RESULT_PLAY_PAUSE) {
            mLastGestureTimestamp = now;
            triggerGestureAction("Щипок 2 пальцами", "Пауза/Воспроизведение",
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            return;
        }
    }

    private void triggerGestureAction(String gestureName, String actionName, int keycode) {
        vibrateDoublePulse();
        sendMediaKey(keycode);
        writeDiag("Жест: " + gestureName + " -> " + actionName);
        Log.i(TAG, actionName);
    }

    private void sendMediaKey(int keycode) {
        if (mAudioManager != null) {
            try {
                long t = SystemClock.uptimeMillis();
                mAudioManager.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keycode, 0));
                mAudioManager.dispatchMediaKeyEvent(new KeyEvent(t, t + 60, KeyEvent.ACTION_UP, keycode, 0));
                writeDiag("key=" + keycode + " dispatched, musicActive=" + mAudioManager.isMusicActive());
                Log.i(TAG, "AudioManager.dispatchMediaKeyEvent() key=" + keycode);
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
        } catch (Throwable ignored) {}
    }

    private void vibrateDoublePulse() {
        if (!mHapticsEnabled) return;
        try {
            Vibrator v = getVibrator();
            if (v != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(new long[]{0, 40, 50, 60}, new int[]{0, 200, 0, 255}, -1));
            }
        } catch (Throwable ignored) {}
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

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Gesture Wear фон", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        } catch (Throwable ignored) {}
    }

    private Notification buildNotification() {
        try {
            Intent intent = new Intent(this, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(this, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                return new Notification.Builder(this, CHANNEL_ID)
                        .setContentTitle("Gesture Wear активен")
                        .setContentText("Жесты работают в фоне")
                        .setSmallIcon(android.R.drawable.ic_media_play)
                        .setContentIntent(pi)
                        .setOngoing(true)
                        .build();
            } else {
                return new NotificationCompat.Builder(this, CHANNEL_ID)
                        .setContentTitle("Gesture Wear активен")
                        .setContentText("Жесты работают в фоне")
                        .setSmallIcon(android.R.drawable.ic_media_play)
                        .setContentIntent(pi)
                        .setOngoing(true)
                        .build();
            }
        } catch (Throwable ignored) {}
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Gesture Wear")
                .setContentText("")
                .build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        unregisterSensors();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Throwable ignored) {}
        super.onDestroy();
    }
}
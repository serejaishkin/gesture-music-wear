package com.example.gesturemusicwear;

import java.util.ArrayList;
import java.util.Iterator;

/**
 * Universal wrist rotation detector for track switching.
 *
 * Auto-detects the dominant rotation axis (Gyro X, Y, or Z) using variance analysis,
 * applies low-pass filtering and trapezoidal angle integration over a sliding window.
 * Requires peak angular velocity AND cumulative angle threshold.
 * Acceleration magnitude is used only as an impact/noise gate.
 */
public class WristRotationDetector {
    public static final int RESULT_NONE = 0;
    public static final int RESULT_NEXT = 1;
    public static final int RESULT_PREVIOUS = -1;

    private static class Sample {
        long timestamp;
        float gx, gy, gz, accMag;
        Sample(long ts, float gx, float gy, float gz, float am) {
            this.timestamp = ts;
            this.gx = gx;
            this.gy = gy;
            this.gz = gz;
            this.accMag = am;
        }
    }

    private float angleThresholdDegrees;
    private float minAngularSpeed;
    private int minDurationMs;
    private int maxDurationMs;
    private long cooldownMs;
    private int windowMs;
    private float idleThreshold;
    private int idleTimeoutMs;
    private float antiNoiseAccMag;
    private boolean leftHand;

    private static final float ALPHA = 0.8f; // Low-pass filter coefficient
    private final ArrayList<Sample> samples = new ArrayList<>();
    private long lastGestureTime = 0;
    private long idleStartTime = 0;
    private float lastAngleDegrees = 0;
    private float liveGx = 0;
    private float liveGy = 0;
    private float liveGz = 0;

    public WristRotationDetector(float angleThresholdDegrees, float minAngularSpeed,
                                 int minDurationMs, int maxDurationMs, long cooldownMs,
                                 int windowMs, float idleThreshold, int idleTimeoutMs,
                                 float antiNoiseAccMag, boolean leftHand) {
        this.angleThresholdDegrees = angleThresholdDegrees;
        this.minAngularSpeed = minAngularSpeed;
        this.minDurationMs = minDurationMs;
        this.maxDurationMs = maxDurationMs;
        this.cooldownMs = cooldownMs;
        this.windowMs = windowMs;
        this.idleThreshold = idleThreshold;
        this.idleTimeoutMs = idleTimeoutMs;
        this.antiNoiseAccMag = antiNoiseAccMag;
        this.leftHand = leftHand;
    }

    public void updateSettings(float angleThresholdDegrees, long cooldownMs,
                               boolean leftHand, int minDurationMs, int maxDurationMs) {
        this.angleThresholdDegrees = angleThresholdDegrees;
        this.cooldownMs = cooldownMs;
        this.leftHand = leftHand;
        this.minDurationMs = minDurationMs;
        this.maxDurationMs = maxDurationMs;
    }

    public int process(long timestamp, float gx, float gy, float gz,
                       float accX, float accY, float accZ) {
        if (timestamp - lastGestureTime < cooldownMs) return RESULT_NONE;

        float accMag = (float) Math.sqrt(accX * accX + accY * accY + accZ * accZ);
        if (accMag > antiNoiseAccMag) {
            resetWindow();
            return RESULT_NONE;
        }

        liveGx = ALPHA * liveGx + (1 - ALPHA) * gx;
        liveGy = ALPHA * liveGy + (1 - ALPHA) * gy;
        liveGz = ALPHA * liveGz + (1 - ALPHA) * gz;

        float maxAbsLive = Math.max(Math.abs(liveGx),
                Math.max(Math.abs(liveGy), Math.abs(liveGz)));

        if (maxAbsLive < idleThreshold) {
            if (!samples.isEmpty()) {
                if (idleStartTime == 0) idleStartTime = timestamp;
                if (timestamp - idleStartTime > idleTimeoutMs) {
                    resetWindow();
                }
            }
            return RESULT_NONE;
        }
        idleStartTime = 0;

        Iterator<Sample> it = samples.iterator();
        while (it.hasNext()) {
            if (timestamp - it.next().timestamp > windowMs) it.remove();
        }
        samples.add(new Sample(timestamp, gx, gy, gz, accMag));

        if (samples.size() < 2) return RESULT_NONE;

        // Variance-based dominant axis selection (more robust than sum of absolute values)
        float meanX = 0, meanY = 0, meanZ = 0;
        for (Sample s : samples) {
            meanX += s.gx;
            meanY += s.gy;
            meanZ += s.gz;
        }
        int n = samples.size();
        meanX /= n; meanY /= n; meanZ /= n;

        float varX = 0, varY = 0, varZ = 0;
        for (Sample s : samples) {
            float dx = s.gx - meanX;
            float dy = s.gy - meanY;
            float dz = s.gz - meanZ;
            varX += dx * dx;
            varY += dy * dy;
            varZ += dz * dz;
        }
        varX /= n; varY /= n; varZ /= n;

        int dominantAxis = 0;
        float maxVar = varX;
        if (varY > maxVar) { dominantAxis = 1; maxVar = varY; }
        if (varZ > maxVar) { dominantAxis = 2; maxVar = varZ; }

        // Peak angular speed check on dominant axis
        float peakSpeed = 0f;
        for (Sample s : samples) {
            float v = dominantAxis == 0 ? Math.abs(s.gx)
                    : (dominantAxis == 1 ? Math.abs(s.gy) : Math.abs(s.gz));
            if (v > peakSpeed) peakSpeed = v;
        }
        if (peakSpeed < minAngularSpeed) return RESULT_NONE;

        // Trapezoidal integration on dominant axis
        float integratedAngleRad = 0;
        for (int i = 1; i < samples.size(); i++) {
            float vCur = dominantAxis == 0 ? samples.get(i).gx
                    : (dominantAxis == 1 ? samples.get(i).gy : samples.get(i).gz);
            float vPrev = dominantAxis == 0 ? samples.get(i - 1).gx
                    : (dominantAxis == 1 ? samples.get(i - 1).gy : samples.get(i - 1).gz);
            float dt = (samples.get(i).timestamp - samples.get(i - 1).timestamp) / 1000f;
            integratedAngleRad += ((vCur + vPrev) / 2f) * dt;
        }
        float angleDegrees = (float) Math.toDegrees(integratedAngleRad);

        long duration = samples.get(samples.size() - 1).timestamp - samples.get(0).timestamp;
        if (duration < minDurationMs) return RESULT_NONE;
        if (duration > maxDurationMs) {
            resetWindow();
            return RESULT_NONE;
        }

        float effectiveThreshold = angleThresholdDegrees; // Use user-set threshold directly

        if (leftHand) angleDegrees = -angleDegrees;
        lastAngleDegrees = angleDegrees;

        if (angleDegrees > effectiveThreshold) {
            lastGestureTime = timestamp;
            resetWindow();
            return RESULT_NEXT;
        }
        if (angleDegrees < -effectiveThreshold) {
            lastGestureTime = timestamp;
            resetWindow();
            return RESULT_PREVIOUS;
        }

        return RESULT_NONE;
    }

    public float getLastAngleDegrees() { return lastAngleDegrees; }

    /** Current accumulated angle of the live window (for on-device diagnostics). */
    public float getLiveAngleDegrees() {
        if (samples.size() < 2) return 0;

        // Variance-based dominant axis selection matching the main process logic
        float meanX = 0, meanY = 0, meanZ = 0;
        for (Sample s : samples) {
            meanX += s.gx;
            meanY += s.gy;
            meanZ += s.gz;
        }
        int n = samples.size();
        meanX /= n; meanY /= n; meanZ /= n;

        float varX = 0, varY = 0, varZ = 0;
        for (Sample s : samples) {
            float dx = s.gx - meanX;
            float dy = s.gy - meanY;
            float dz = s.gz - meanZ;
            varX += dx * dx;
            varY += dy * dy;
            varZ += dz * dz;
        }
        varX /= n; varY /= n; varZ /= n;

        int dominantAxis = 0;
        float maxVar = varX;
        if (varY > maxVar) { dominantAxis = 1; maxVar = varY; }
        if (varZ > maxVar) { dominantAxis = 2; maxVar = varZ; }

        float integ = 0;
        for (int i = 1; i < samples.size(); i++) {
            float vCur = dominantAxis == 0 ? samples.get(i).gx
                    : (dominantAxis == 1 ? samples.get(i).gy : samples.get(i).gz);
            float vPrev = dominantAxis == 0 ? samples.get(i - 1).gx
                    : (dominantAxis == 1 ? samples.get(i - 1).gy : samples.get(i - 1).gz);
            float dt = (samples.get(i).timestamp - samples.get(i - 1).timestamp) / 1000f;
            integ += ((vCur + vPrev) / 2f) * dt;
        }
        float deg = (float) Math.toDegrees(integ);
        if (leftHand) deg = -deg;
        return deg;
    }

    public void reset() {
        resetWindow();
        liveGx = 0;
        liveGy = 0;
        liveGz = 0;
        lastGestureTime = 0;
        lastAngleDegrees = 0;
    }

    private void resetWindow() {
        samples.clear();
        idleStartTime = 0;
    }
}
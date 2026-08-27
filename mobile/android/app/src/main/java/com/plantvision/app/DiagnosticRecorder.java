package com.plantvision.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Internal field-test recorder. It never uploads data and is disabled by default. */
final class DiagnosticRecorder implements SensorEventListener {
    static final String PREFS = "sowmetry_diagnostics";
    static final String ENABLED = "enabled";
    static final String LATEST_PACKAGE = "latest_package";
    private static final long FRAME_INTERVAL_MS = 500;

    private final Context context;
    private final String sessionId;
    private final File sessionDir;
    private final File framesDir;
    private final File eventsFile;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final SensorManager sensorManager;
    private final float[] orientation = new float[3];
    private volatile boolean closed;
    private long lastFrameAt;
    private int frameNumber;

    static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS, 0).getBoolean(ENABLED, false);
    }

    static File latestPackage(Context context) {
        String path = context.getSharedPreferences(PREFS, 0).getString(LATEST_PACKAGE, "");
        if (path.isEmpty()) return null;
        File file = new File(path);
        return file.isFile() ? file : null;
    }

    DiagnosticRecorder(Context context, String sessionId, String lot) throws Exception {
        this.context = context.getApplicationContext();
        this.sessionId = sessionId;
        sessionDir = new File(context.getFilesDir(), "diagnostics/active_" + sessionId);
        framesDir = new File(sessionDir, "frames");
        if (!framesDir.exists() && !framesDir.mkdirs()) throw new java.io.IOException("diagnostic directory");
        eventsFile = new File(sessionDir, "events.jsonl");
        JSONObject manifest = new JSONObject();
        manifest.put("schema", "sowmetry.diagnostic.v1");
        manifest.put("sessionId", sessionId);
        manifest.put("lot", lot == null ? "" : lot);
        manifest.put("createdAt", System.currentTimeMillis());
        manifest.put("frameFormat", "JPEG 384x384 clean camera frame");
        writeText(new File(sessionDir, "manifest.json"), manifest.toString(2));
        sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        Sensor rotation = sensorManager == null ? null : sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (rotation != null) sensorManager.registerListener(this, rotation, SensorManager.SENSOR_DELAY_GAME);
        event("diagnostic_started", null);
    }

    void capture(Bitmap frame, MainActivity.AnalysisResult result, Location location) {
        if (closed || frame == null || result == null) return;
        long now = System.currentTimeMillis();
        String frameName = null;
        Bitmap frameCopy = null;
        if (now - lastFrameAt >= FRAME_INTERVAL_MS) {
            lastFrameAt = now;
            frameName = String.format(Locale.US, "frame_%06d.jpg", ++frameNumber);
            frameCopy = frame.copy(Bitmap.Config.ARGB_8888, false);
        }
        JSONObject item = baseEvent("analysis", location);
        try {
            item.put("qualityOk", result.qualityOk);
            item.put("quality", result.qualityMessage);
            item.put("coverage", result.coverageText);
            item.put("visible", result.trackedPlants.size());
            if (frameName != null) item.put("frame", "frames/" + frameName);
            JSONArray detections = new JSONArray();
            for (RectF box : result.detections) detections.put(box(box));
            item.put("detections", detections);
            JSONArray scores = new JSONArray();
            for (Float score : result.detectionScores) scores.put(score);
            item.put("detectionScores", scores);
            JSONArray tracks = new JSONArray();
            for (MainActivity.TrackedPlant plant : result.trackedPlants) {
                JSONObject track = new JSONObject();
                track.put("id", plant.id);
                track.put("box", box(plant.box));
                tracks.put(track);
            }
            item.put("tracks", tracks);
        } catch (Exception ignored) { }
        Bitmap savedFrame = frameCopy;
        String savedName = frameName;
        writer.execute(() -> {
            if (savedFrame != null && savedName != null) {
                try (FileOutputStream output = new FileOutputStream(new File(framesDir, savedName))) {
                    savedFrame.compress(Bitmap.CompressFormat.JPEG, 88, output);
                } catch (Exception ignored) { }
                savedFrame.recycle();
            }
            append(item);
        });
    }

    void event(String type, Location location) {
        if (closed) return;
        JSONObject item = baseEvent(type, location);
        writer.execute(() -> append(item));
    }

    void closeAndPackage(String outcome, Location location) {
        if (closed) return;
        event(outcome, location);
        closed = true;
        if (sensorManager != null) sensorManager.unregisterListener(this);
        writer.execute(() -> {
            File output = new File(context.getFilesDir(), "diagnostics/Sowmetry_diagnostic_" + sessionId + ".zip");
            try {
                zipDirectory(sessionDir, output);
                context.getSharedPreferences(PREFS, 0).edit().putString(LATEST_PACKAGE, output.getAbsolutePath()).apply();
            } catch (Exception ignored) { }
        });
        writer.shutdown();
    }

    private JSONObject baseEvent(String type, Location location) {
        JSONObject item = new JSONObject();
        try {
            item.put("type", type);
            item.put("timestamp", System.currentTimeMillis());
            synchronized (orientation) {
                JSONArray values = new JSONArray();
                values.put(orientation[0]); values.put(orientation[1]); values.put(orientation[2]);
                item.put("orientationRadians", values);
            }
            if (location != null) {
                JSONObject gps = new JSONObject();
                gps.put("latitude", location.getLatitude()); gps.put("longitude", location.getLongitude());
                gps.put("accuracyMeters", location.getAccuracy()); gps.put("locationTimestamp", location.getTime());
                item.put("gps", gps);
            }
        } catch (Exception ignored) { }
        return item;
    }

    private static JSONArray box(RectF box) throws Exception {
        JSONArray value = new JSONArray();
        value.put(box.left); value.put(box.top); value.put(box.right); value.put(box.bottom);
        return value;
    }

    private void append(JSONObject item) {
        try (BufferedWriter output = new BufferedWriter(new FileWriter(eventsFile, true))) {
            output.write(item.toString()); output.newLine();
        } catch (Exception ignored) { }
    }

    private static void writeText(File file, String value) throws Exception {
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void zipDirectory(File directory, File output) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(output))) {
            addToZip(directory, directory, zip);
        }
    }

    private static void addToZip(File root, File file, ZipOutputStream zip) throws Exception {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) {
            if (child.isDirectory()) addToZip(root, child, zip);
            else {
                String name = root.toURI().relativize(child.toURI()).getPath();
                zip.putNextEntry(new ZipEntry(name));
                try (FileInputStream input = new FileInputStream(child)) {
                    byte[] buffer = new byte[8192]; int count;
                    while ((count = input.read(buffer)) >= 0) zip.write(buffer, 0, count);
                }
                zip.closeEntry();
            }
        }
    }

    @Override public void onSensorChanged(SensorEvent event) {
        float[] rotation = new float[9]; float[] angles = new float[3];
        SensorManager.getRotationMatrixFromVector(rotation, event.values);
        SensorManager.getOrientation(rotation, angles);
        synchronized (orientation) { System.arraycopy(angles, 0, orientation, 0, 3); }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
}

package com.plantvision.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.Toast;
import android.text.InputType;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.FloatBuffer;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.Arrays;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

public class MainActivity extends Activity {
    private static final int REQUEST_PERMISSIONS = 100;
    private static final float COUNTING_CORRIDOR_LEFT = .14f;
    private static final float COUNTING_CORRIDOR_RIGHT = .86f;
    private TextureView cameraView;
    private PlantOverlay overlay;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private String cameraId;
    private Location lastLocation;
    private boolean openingCamera;
    private boolean analyzing;
    private boolean walkStarted;
    private final Handler analysisHandler = new Handler(Looper.getMainLooper());
    private FrameAnalyzer frameAnalyzer;
    private final PlantTracker plantTracker = new PlantTracker();
    private DiagnosticRecorder diagnosticRecorder;
    private AnalysisResult latestResult = AnalysisResult.pending();
    private boolean walkMode;
    private boolean lastSaveSucceeded;
    private String activeLot = "";
    private String sessionId = java.util.UUID.randomUUID().toString();
    private long walkStartedAt;
    private long activeWalkMillis;
    private long activeSegmentStartedAt;
    private final List<Location> routePoints = new ArrayList<>();
    private double distanceMeters;
    private final org.json.JSONArray geoSamples = new org.json.JSONArray();
    private long lastSampleAt;
    private long lastEvidenceAt;
    private long lastDraftSaveAt;
    private boolean evidenceSaving;
    private final org.json.JSONArray evidenceItems = new org.json.JSONArray();
    private LocationManager locationManager;
    private final LocationListener routeListener = location -> {
        lastLocation = location;
        overlay.setGpsStatus(2);
        if (!walkMode || !analyzing || location.getAccuracy() > 40) return;
        if (!routePoints.isEmpty()) {
            Location previous = routePoints.get(routePoints.size()-1);
            float step = previous.distanceTo(location);
            if (step < 2) return;
            if (step < 100) distanceMeters += step;
        }
        routePoints.add(location);
    };
    private final Runnable walkClock = new Runnable() {
        @Override public void run() {
            if (!walkMode) return;
            overlay.setWalkInfo(activeLot, activeDurationSeconds(), distanceMeters, routePoints.size());
            long now = System.currentTimeMillis();
            if (now - lastDraftSaveAt >= 3000) persistDraft();
            analysisHandler.postDelayed(this, 1000);
        }
    };
    private final ExecutorService analysisExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService evidenceExecutor = Executors.newSingleThreadExecutor();
    private final Runnable analysisLoop = new Runnable() {
        @Override public void run() {
            if (!analyzing) return;
            int viewWidth=Math.max(1,cameraView.getWidth()),viewHeight=Math.max(1,cameraView.getHeight());
            float captureScale=Math.min(1f,960f/Math.max(viewWidth,viewHeight));
            Bitmap frame = cameraView.getBitmap(Math.max(1,Math.round(viewWidth*captureScale)),Math.max(1,Math.round(viewHeight*captureScale)));
            if (frame == null || frameAnalyzer == null) {
                analysisHandler.postDelayed(this, 500);
                return;
            }
            analysisExecutor.execute(() -> {
                long analysisStartedAt = SystemClock.elapsedRealtime();
                AnalysisResult result = filterToCountingCorridor(frameAnalyzer.analyze(frame));
                runOnUiThread(() -> {
                    AnalysisResult trackedResult = plantTracker.update(result, lastLocation);
                    latestResult = trackedResult;
                    if (diagnosticRecorder != null) diagnosticRecorder.capture(frame, trackedResult, lastLocation);
                    overlay.setAnalysis(trackedResult);
                    captureGeoSample(trackedResult);
                    captureEvidence(frame, trackedResult);
                    long elapsed = SystemClock.elapsedRealtime() - analysisStartedAt;
                    long cooldown=Math.max(120,Math.min(650,elapsed/2));
                    if (analyzing) analysisHandler.postDelayed(analysisLoop, cooldown);
                });
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setStatusBarColor(Color.rgb(16, 24, 32));
        getWindow().setNavigationBarColor(Color.rgb(8, 12, 15));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        cameraView = new TextureView(this);
        root.addView(cameraView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        overlay = new PlantOverlay(this);
        root.addView(overlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        walkMode = getIntent().getBooleanExtra("walk_mode", false);
        activeLot = getIntent().getStringExtra("lot");
        if (activeLot == null) activeLot = "";
        walkStartedAt = System.currentTimeMillis();
        activeSegmentStartedAt = walkStartedAt;
        if (getIntent().getBooleanExtra("resume_draft", false)) {
            restoreDraft();
            walkStarted = activeWalkMillis > 0 || plantTracker.uniqueCount() > 0;
        }

        if (walkMode && DiagnosticRecorder.isEnabled(this)) {
            try {
                diagnosticRecorder = new DiagnosticRecorder(this, sessionId, activeLot);
                Toast.makeText(this, "Diagnóstico activo", Toast.LENGTH_SHORT).show();
            } catch (Exception error) {
                Toast.makeText(this, "No se pudo iniciar el diagnóstico", Toast.LENGTH_LONG).show();
            }
        }

        try {
            frameAnalyzer = new OnnxFrameAnalyzer(this);
            overlay.setModelReady(true);
        } catch (Exception error) {
            overlay.setModelReady(false);
            Toast.makeText(this, "No se pudo cargar el modelo experimental", Toast.LENGTH_LONG).show();
        }

        cameraView.setSurfaceTextureListener(textureListener);
        overlay.setListener(new PlantOverlay.Listener() {
            @Override public void onAnalysisToggle() { toggleAnalysis(); }
            @Override public void onPhoto() { if (walkMode) requestFinish(); else saveCurrentAnalysis(); }
            @Override public void onGallery() { openToolsMenu(); }
            @Override public void onMap() { openMap(); }
            @Override public void onHome() { requestFinish(); }
            @Override public void onMeasure() { requestMeasurementCalibration(); }
        });
        requestNeededPermissions();
        if (walkMode) {
            overlay.setWalkInfo(activeLot, 0, 0, 0);
            overlay.setWalkStarted(walkStarted);
            analysisHandler.post(walkClock);
        }
    }

    private void requestNeededPermissions() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_PERMISSIONS);
        } else {
            updateLocation();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_PERMISSIONS) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    && cameraView.isAvailable()) openCamera();
            updateLocation();
        }
    }

    private void updateLocation() {
        boolean granted = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (!granted) { overlay.setGpsStatus(0); return; }
        LocationManager manager = (LocationManager) getSystemService(LOCATION_SERVICE);
        locationManager = manager;
        try {
            boolean gpsEnabled = manager.isProviderEnabled(LocationManager.GPS_PROVIDER);
            boolean networkEnabled = manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
            if (!gpsEnabled && !networkEnabled) { overlay.setGpsStatus(0); return; }
            lastLocation = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (lastLocation == null) lastLocation = manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            boolean recent = lastLocation != null && System.currentTimeMillis() - lastLocation.getTime() < 120000;
            overlay.setGpsStatus(recent ? 2 : 1);
            if (walkMode) {
                if (gpsEnabled) manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1500, 2, routeListener);
                else manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000, 3, routeListener);
            }
        } catch (Exception ignored) { overlay.setGpsStatus(0); }
    }

    private final TextureView.SurfaceTextureListener textureListener = new TextureView.SurfaceTextureListener() {
        @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) { openCamera(); }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) { }
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) { return true; }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) { }
    };

    private void startCameraThread() {
        if (cameraThread != null) return;
        cameraThread = new HandlerThread("SowmetryCamera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
    }

    private void openCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                || camera != null || openingCamera) return;
        startCameraThread();
        CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
        try {
            for (String id : manager.getCameraIdList()) {
                Integer facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cameraId = id;
                    break;
                }
            }
            if (cameraId == null && manager.getCameraIdList().length > 0) cameraId = manager.getCameraIdList()[0];
            if (cameraId != null) {
                openingCamera = true;
                manager.openCamera(cameraId, cameraCallback, cameraHandler);
            }
        } catch (Exception error) {
            openingCamera = false;
            Toast.makeText(this, "No se pudo abrir la cámara", Toast.LENGTH_LONG).show();
        }
    }

    private final CameraDevice.StateCallback cameraCallback = new CameraDevice.StateCallback() {
        @Override public void onOpened(CameraDevice device) { openingCamera = false; camera = device; createPreview(); }
        @Override public void onDisconnected(CameraDevice device) { openingCamera = false; device.close(); camera = null; }
        @Override public void onError(CameraDevice device, int error) { openingCamera = false; device.close(); camera = null; }
    };

    private void createPreview() {
        if (camera == null || !cameraView.isAvailable()) return;
        try {
            SurfaceTexture texture = cameraView.getSurfaceTexture();
            if (texture == null) return;
            texture.setDefaultBufferSize(1280, 720);
            Surface surface = new Surface(texture);
            CaptureRequest.Builder request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(surface);
            request.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            camera.createCaptureSession(Collections.singletonList(surface), new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession configured) {
                    session = configured;
                    try { session.setRepeatingRequest(request.build(), null, cameraHandler); }
                    catch (Exception ignored) { }
                }
                @Override public void onConfigureFailed(CameraCaptureSession failed) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this,
                            "No se pudo iniciar la vista de cámara", Toast.LENGTH_LONG).show());
                }
            }, cameraHandler);
        } catch (Exception error) {
            Toast.makeText(this, "Error al preparar la cámara", Toast.LENGTH_LONG).show();
        }
    }

    private void toggleAnalysis() {
        if (walkMode && analyzing) activeWalkMillis += System.currentTimeMillis() - activeSegmentStartedAt;
        analyzing = !analyzing;
        boolean firstStart = walkMode && analyzing && !walkStarted;
        if (walkMode && analyzing) {
            walkStarted = true;
            activeSegmentStartedAt = System.currentTimeMillis();
            overlay.setWalkStarted(true);
        }
        overlay.setAnalyzing(analyzing);
        analysisHandler.removeCallbacks(analysisLoop);
        if (analyzing) analysisHandler.post(analysisLoop);
        else overlay.clearVisualAnalysis();
        if (diagnosticRecorder != null) diagnosticRecorder.event(
                firstStart ? "analysis_started" : (analyzing ? "analysis_resumed" : "analysis_paused"), lastLocation);
    }

    private AnalysisResult filterToCountingCorridor(AnalysisResult source) {
        List<RectF> detections = new ArrayList<>();
        List<float[]> descriptors = new ArrayList<>();
        List<Float> scores = new ArrayList<>();
        for (int i = 0; i < source.detections.size(); i++) {
            RectF box = source.detections.get(i);
            if (!overlay.isInsideCountingArea(box.centerX(), box.centerY())) continue;
            detections.add(box);
            descriptors.add(i < source.descriptors.size() ? source.descriptors.get(i) : null);
            scores.add(i < source.detectionScores.size() ? source.detectionScores.get(i) : 0f);
        }
        return new AnalysisResult(String.valueOf(detections.size()), source.weedText,
                source.coverageText, source.mask, source.qualityOk, source.qualityMessage,
                detections, new ArrayList<>(), descriptors, scores);
    }

    private void requestMeasurementCalibration() {
        if (overlay.isMeasurementActive()) {
            new AlertDialog.Builder(this)
                    .setTitle("Medición activa")
                    .setMessage("Podés conservar la calibración, realizarla nuevamente o desactivar las mediciones.")
                    .setPositiveButton("RECALIBRAR", (dialog, which) -> showMeasurementCalibration())
                    .setNeutralButton("DESACTIVAR", (dialog, which) -> overlay.disableMeasurement())
                    .setNegativeButton("CONSERVAR", null)
                    .show();
            return;
        }
        showMeasurementCalibration();
    }

    private void showMeasurementCalibration() {
        EditText input = new EditText(this);
        input.setHint("Ejemplo: 20");
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        new AlertDialog.Builder(this)
                .setTitle("Calibrar medición")
                .setMessage("Colocá una referencia sobre el mismo plano que las plantas. Indicá su longitud y después tocá sus dos extremos en la cámara.")
                .setView(input)
                .setPositiveButton("MARCAR PUNTOS", (dialog, which) -> {
                    try {
                        float centimeters = Float.parseFloat(input.getText().toString().replace(',', '.'));
                        if (centimeters <= 0) throw new NumberFormatException();
                        overlay.beginCalibration(centimeters);
                        Toast.makeText(this, "Tocá los dos extremos de la referencia", Toast.LENGTH_LONG).show();
                    } catch (NumberFormatException error) {
                        Toast.makeText(this, "Ingresá una distancia válida", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void saveCurrentAnalysis() {
        lastSaveSucceeded = false;
        AnalysisResult current = latestResult;
        if (current == null || "—".equals(current.maizeText)) {
            Toast.makeText(this, "Iniciá el análisis antes de guardar", Toast.LENGTH_SHORT).show();
            return;
        }
        Bitmap frame = cameraView.getBitmap();
        if (frame == null) {
            Toast.makeText(this, "La cámara todavía no está lista", Toast.LENGTH_SHORT).show();
            return;
        }
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, "Sowmetry_" + stamp + ".jpg");
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Sowmetry");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) return;
        try (OutputStream output = getContentResolver().openOutputStream(uri)) {
            frame.compress(Bitmap.CompressFormat.JPEG, 94, output);
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            getContentResolver().update(uri, values, null, null);
            AnalysisStore.Record record = new AnalysisStore.Record();
            record.timestamp = System.currentTimeMillis();
            record.id = sessionId;
            record.plants = current.maizeText;
            record.coverage = current.coverageText;
            record.imageUri = uri.toString();
            record.lot = activeLot;
            record.durationSeconds = walkMode ? activeDurationSeconds() : 0;
            record.distanceMeters = distanceMeters;
            record.route = serializeRoute();
            record.samples = geoSamples.toString();
            record.plantTracks = plantTracker.toJson();
            record.uniquePlants = plantTracker.uniqueCount();
            record.evidence = evidenceItems.toString();
            record.reviews = "{}";
            record.correctedPlants = record.uniquePlants;
            record.modelVersion = "maize_center_heatmap_v10_tiled";
            record.syncStatus = "local";
            if (lastLocation != null) {
                record.latitude = lastLocation.getLatitude();
                record.longitude = lastLocation.getLongitude();
            }
            AnalysisStore.add(this, record);
            lastSaveSucceeded = true;
            Toast.makeText(this, "Análisis guardado", Toast.LENGTH_SHORT).show();
        } catch (Exception error) {
            getContentResolver().delete(uri, null, null);
            Toast.makeText(this, "No se pudo guardar la foto", Toast.LENGTH_LONG).show();
        }
    }

    private String serializeRoute() {
        org.json.JSONArray route = new org.json.JSONArray();
        try { for (Location point : routePoints) { org.json.JSONArray pair = new org.json.JSONArray(); pair.put(point.getLatitude()); pair.put(point.getLongitude()); route.put(pair); } } catch (Exception ignored) { }
        return route.toString();
    }

    private void restoreDraft() {
        try {
            org.json.JSONObject draft = DraftStore.load(this); if (draft == null) return;
            sessionId = draft.optString("id", sessionId); activeLot = draft.optString("lot", activeLot);
            activeWalkMillis = draft.optLong("duration", 0) * 1000; distanceMeters = draft.optDouble("distance", 0);
            org.json.JSONArray route = new org.json.JSONArray(draft.optString("route", "[]"));
            for(int i=0;i<route.length();i++){org.json.JSONArray p=route.getJSONArray(i);Location l=new Location("draft");l.setLatitude(p.getDouble(0));l.setLongitude(p.getDouble(1));l.setAccuracy(10);routePoints.add(l);}
            org.json.JSONArray samples = new org.json.JSONArray(draft.optString("samples", "[]"));
            for(int i=0;i<samples.length();i++)geoSamples.put(samples.getJSONObject(i));
            plantTracker.restore(draft.optString("plantTracks", "[]"));
            org.json.JSONArray evidence=new org.json.JSONArray(draft.optString("evidence","[]"));for(int i=0;i<evidence.length();i++)evidenceItems.put(evidence.getJSONObject(i));
        } catch(Exception ignored) { }
    }

    private long activeDurationSeconds() {
        long millis = activeWalkMillis;
        if (walkMode && analyzing) millis += System.currentTimeMillis() - activeSegmentStartedAt;
        return millis / 1000;
    }

    private void captureGeoSample(AnalysisResult result) {
        if (!walkMode || !result.qualityOk || lastLocation == null || "—".equals(result.maizeText)) return;
        long now = System.currentTimeMillis();
        if (now - lastSampleAt < 3000 || lastLocation.getAccuracy() > 40) return;
        try {
            org.json.JSONObject sample = new org.json.JSONObject();
            sample.put("timestamp", now);
            sample.put("latitude", lastLocation.getLatitude());
            sample.put("longitude", lastLocation.getLongitude());
            sample.put("plants", Integer.parseInt(result.maizeText));
            sample.put("coverage", Integer.parseInt(result.coverageText.replace("%", "")));
            sample.put("accuracy", Math.round(lastLocation.getAccuracy()));
            org.json.JSONArray ids=new org.json.JSONArray();for(TrackedPlant plant:result.trackedPlants)ids.put(plant.id);sample.put("plantIds",ids);
            geoSamples.put(sample);
            lastSampleAt = now;
            overlay.setSampleCount(geoSamples.length());
        } catch (Exception ignored) { }
    }

    private void persistDraft() {
        if (!walkMode) return;
        DraftStore.save(this, sessionId, activeLot, activeDurationSeconds(), distanceMeters, serializeRoute(), geoSamples.toString(), plantTracker.toJson(), evidenceItems.toString());
        lastDraftSaveAt = System.currentTimeMillis();
    }

    private void captureEvidence(Bitmap frame, AnalysisResult result) {
        if (!walkMode || evidenceSaving || !result.qualityOk || result.trackedPlants.isEmpty() || evidenceItems.length() >= 20) return;
        long now = System.currentTimeMillis();
        if (now - lastEvidenceAt < 5000) return;
        evidenceSaving = true;
        lastEvidenceAt = now;
        String evidenceId = "E-" + (evidenceItems.length() + 1);
        List<TrackedPlant> plants = new ArrayList<>(result.trackedPlants);
        evidenceExecutor.execute(() -> {
            File file = null;
            org.json.JSONObject item = null;
            try {
                File dir = new File(getFilesDir(), "evidence/" + sessionId);
                if (!dir.exists() && !dir.mkdirs()) throw new java.io.IOException("No se pudo crear la carpeta de evidencias");
                file = new File(dir, "evidence_" + now + ".jpg");
                try (FileOutputStream out = new FileOutputStream(file)) { frame.compress(Bitmap.CompressFormat.JPEG, 88, out); }
                item = new org.json.JSONObject();
                item.put("id", evidenceId); item.put("timestamp", now); item.put("path", file.getAbsolutePath());
                org.json.JSONArray ids = new org.json.JSONArray(); org.json.JSONObject boxes = new org.json.JSONObject();
                for (TrackedPlant plant : plants) {
                    ids.put(plant.id); org.json.JSONArray box = new org.json.JSONArray();
                    box.put(plant.box.left); box.put(plant.box.top); box.put(plant.box.right); box.put(plant.box.bottom);
                    boxes.put(String.valueOf(plant.id), box);
                }
                item.put("plantIds", ids); item.put("boxes", boxes);
            } catch (Exception ignored) { }
            File savedFile = file; org.json.JSONObject savedItem = item;
            runOnUiThread(() -> {
                if (walkMode && savedItem != null && evidenceItems.length() < 20) evidenceItems.put(savedItem);
                else if (savedFile != null && savedFile.isFile()) savedFile.delete();
                evidenceSaving = false;
            });
        });
    }

    private void requestFinish() {
        if (!walkMode) { finish(); return; }
        new AlertDialog.Builder(this)
                .setTitle("Finalizar recorrido")
                .setMessage("Se guardará el resultado actual del lote " + activeLot + ".")
                .setPositiveButton("FINALIZAR Y GUARDAR", (dialog, which) -> {
                    saveCurrentAnalysis();
                    if (lastSaveSucceeded) {
                        if (diagnosticRecorder != null) {
                            diagnosticRecorder.closeAndPackage("walk_finished", lastLocation);
                            diagnosticRecorder = null;
                        }
                        Intent summary = new Intent(this, WalkSummaryActivity.class);
                        summary.putExtra("lot", activeLot);
                        summary.putExtra("duration", activeDurationSeconds());
                        summary.putExtra("distance", distanceMeters);
                        summary.putExtra("plants", latestResult.maizeText);
                        summary.putExtra("coverage", latestResult.coverageText);
                        summary.putExtra("route", serializeRoute());
                        summary.putExtra("samples", geoSamples.toString());
                        summary.putExtra("uniquePlants", plantTracker.uniqueCount());
                        summary.putExtra("recordId", sessionId);
                        summary.putExtra("plantTracks", plantTracker.toJson());
                        summary.putExtra("evidence", evidenceItems.toString());
                        DraftStore.clear(this);
                        walkMode = false;
                        startActivity(summary);
                        finish();
                    }
                })
                .setNeutralButton("DESCARTAR", (dialog, which) -> confirmDiscard())
                .setNegativeButton("SEGUIR RECORRIENDO", null)
                .show();
    }

    private void confirmDiscard(){new AlertDialog.Builder(this).setTitle("Descartar recorrido").setMessage("Se eliminarán el borrador, las muestras y las evidencias de este recorrido. Esta acción no se puede deshacer.").setPositiveButton("DESCARTAR DEFINITIVAMENTE",(d,w)->{if(diagnosticRecorder!=null){diagnosticRecorder.closeAndPackage("walk_discarded",lastLocation);diagnosticRecorder=null;}DraftStore.clear(this);deleteCurrentEvidence();walkMode=false;finish();}).setNegativeButton("CANCELAR",null).show();}
    private void deleteCurrentEvidence(){try{for(int i=0;i<evidenceItems.length();i++){String path=evidenceItems.getJSONObject(i).optString("path","");if(!path.isEmpty()){File file=new File(path);if(file.isFile())file.delete();}}File dir=new File(getFilesDir(),"evidence/"+sessionId);if(dir.isDirectory())dir.delete();}catch(Exception ignored){}}

    @Override public void onBackPressed() { requestFinish(); }

    private void openGallery() {
        Intent intent = new Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        try { startActivity(intent); }
        catch (Exception error) { Toast.makeText(this, "No hay una galería disponible", Toast.LENGTH_SHORT).show(); }
    }

    private void openToolsMenu() {
        new AlertDialog.Builder(this)
                .setTitle("Herramientas")
                .setItems(new String[]{"Medición", "Galería"}, (dialog, which) -> {
                    if (which == 0) requestMeasurementCalibration();
                    else openGallery();
                })
                .setNegativeButton("CANCELAR", null)
                .show();
    }

    private void openMap() {
        Uri uri = lastLocation == null ? Uri.parse("geo:0,0?q=")
                : Uri.parse("geo:" + lastLocation.getLatitude() + "," + lastLocation.getLongitude() + "?q="
                + lastLocation.getLatitude() + "," + lastLocation.getLongitude() + "(Sowmetry)");
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        try { startActivity(intent); }
        catch (Exception error) { Toast.makeText(this, "No hay una aplicación de mapas", Toast.LENGTH_SHORT).show(); }
    }

    @Override protected void onResume() {
        super.onResume();
        startCameraThread();
        if (cameraView != null && cameraView.isAvailable()) openCamera();
        if (walkMode) {
            analysisHandler.removeCallbacks(walkClock);
            analysisHandler.post(walkClock);
            overlay.setWalkStarted(walkStarted);
            overlay.setAnalyzing(false);
            overlay.clearVisualAnalysis();
            updateLocation();
        }
    }

    @Override protected void onPause() {
        if (walkMode && analyzing) activeWalkMillis += System.currentTimeMillis() - activeSegmentStartedAt;
        analyzing = false;
        persistDraft();
        analysisHandler.removeCallbacks(analysisLoop);
        analysisHandler.removeCallbacks(walkClock);
        if (locationManager != null) try { locationManager.removeUpdates(routeListener); } catch (SecurityException ignored) { }
        if (overlay != null) overlay.setAnalyzing(false);
        if (overlay != null) overlay.clearVisualAnalysis();
        if (session != null) { session.close(); session = null; }
        if (camera != null) { camera.close(); camera = null; }
        openingCamera = false;
        if (cameraThread != null) { cameraThread.quitSafely(); cameraThread = null; cameraHandler = null; }
        super.onPause();
    }

    static final class PlantOverlay extends View {
        interface Listener { void onAnalysisToggle(); void onPhoto(); void onGallery(); void onMap(); void onHome(); void onMeasure(); }
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Listener listener;
        private int gpsStatus;
        private boolean analyzing;
        private boolean walkStarted;
        private boolean modelReady;
        private String walkLot = "";
        private long walkSeconds;
        private double walkDistance;
        private int walkPoints;
        private int sampleCount;
        private AnalysisResult result = AnalysisResult.pending();
        private int insetTop, insetBottom;
        private RectF analysis = new RectF(), photo = new RectF(), gallery = new RectF(), map = new RectF(), home = new RectF(), measure = new RectF();
        private boolean calibrationMode;
        private float calibrationCentimeters;
        private PointF calibrationStart, calibrationEnd;
        private float pixelsPerCentimeter;
        private float measurementAxisX, measurementAxisY = 1;
        private long calibrationAt;
        private long calibrationGuideUntil;
        private volatile float countingAreaTop = .16f;
        private volatile float countingAreaBottom = .78f;
        private final Map<String,Float> smoothedMeasurements = new java.util.HashMap<>();

        PlantOverlay(Context context) { super(context); paint.setTypeface(android.graphics.Typeface.create("sans", 0)); }
        void setListener(Listener value) { listener = value; }
        void setGpsStatus(int value) { gpsStatus = value; invalidate(); }
        void setAnalyzing(boolean value) { analyzing = value; invalidate(); }
        void setWalkStarted(boolean value) { walkStarted = value; invalidate(); }
        void setAnalysis(AnalysisResult value) { result = value; invalidate(); }
        AnalysisResult getAnalysis() { return result; }
        void clearVisualAnalysis() { result = new AnalysisResult(result.maizeText, result.weedText, result.coverageText, null); invalidate(); }
        void setModelReady(boolean value) { modelReady = value; invalidate(); }
        void setWalkInfo(String lot, long seconds, double distance, int points) { walkLot = lot == null ? "" : lot; walkSeconds = seconds; walkDistance = distance; walkPoints = points; invalidate(); }
        void setSampleCount(int count) { sampleCount = count; invalidate(); }
        boolean isInsideCountingArea(float normalizedX, float normalizedY) {
            return normalizedX >= COUNTING_CORRIDOR_LEFT
                    && normalizedX <= COUNTING_CORRIDOR_RIGHT
                    && normalizedY >= countingAreaTop
                    && normalizedY <= countingAreaBottom;
        }
        void beginCalibration(float centimeters) { calibrationCentimeters = centimeters; calibrationStart = null; calibrationEnd = null; calibrationGuideUntil = 0; pixelsPerCentimeter = 0; calibrationMode = true; invalidate(); }
        boolean isMeasurementActive() { return pixelsPerCentimeter > 0; }
        void disableMeasurement() { pixelsPerCentimeter = 0; calibrationMode = false; calibrationStart = null; calibrationEnd = null; smoothedMeasurements.clear(); invalidate(); }

        @Override public WindowInsets onApplyWindowInsets(WindowInsets insets) {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                insetTop = bars.top;
                insetBottom = bars.bottom;
            } else {
                insetTop = insets.getSystemWindowInsetTop();
                insetBottom = insets.getSystemWindowInsetBottom();
            }
            invalidate();
            return insets;
        }

        private void text(Canvas canvas, String value, float x, float y, float size, int color, Paint.Align align, boolean bold) {
            paint.setStyle(Paint.Style.FILL); paint.setColor(color); paint.setTextSize(size); paint.setTextAlign(align);
            paint.setTypeface(android.graphics.Typeface.create("sans", bold ? 1 : 0)); canvas.drawText(value, x, y, paint);
        }

        private void rounded(Canvas canvas, RectF rect, float radius, int color) {
            paint.setColor(color); paint.setStyle(Paint.Style.FILL); canvas.drawRoundRect(rect, radius, radius, paint);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
            float panelBottom = h - insetBottom - 8*d;
            float panelTop = panelBottom - 145*d;
            if (result.mask != null) {
                paint.setAlpha(112);
                canvas.drawBitmap(result.mask, null, new RectF(0, 0, w, h), paint);
                paint.setAlpha(255);
            }
            for(TrackedPlant plant:result.trackedPlants){RectF box=new RectF(plant.box.left*w,plant.box.top*h,plant.box.right*w,plant.box.bottom*h);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(3*d);paint.setColor(Color.rgb(120,235,72));canvas.drawRoundRect(box,7*d,7*d,paint);paint.setStyle(Paint.Style.FILL);RectF tag=new RectF(box.left,Math.max(insetTop,box.top-24*d),box.left+58*d,box.top);rounded(canvas,tag,6*d,Color.argb(220,20,40,25));text(canvas,String.format(Locale.US,"P-%03d",plant.id),tag.left+6*d,tag.bottom-6*d,12*d,Color.WHITE,Paint.Align.LEFT,true);}
            if (!walkLot.isEmpty()) {
                float corridorLeft = w * COUNTING_CORRIDOR_LEFT;
                float corridorRight = w * COUNTING_CORRIDOR_RIGHT;
                float corridorTop = insetTop + 70*d;
                float corridorBottom = panelTop - 6*d;
                countingAreaTop = corridorTop / Math.max(1f, h);
                countingAreaBottom = corridorBottom / Math.max(1f, h);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.argb(88, 6, 12, 16));
                canvas.drawRect(0, corridorTop, corridorLeft, corridorBottom, paint);
                canvas.drawRect(corridorRight, corridorTop, w, corridorBottom, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2*d);
                paint.setColor(analyzing ? Color.rgb(112, 224, 68) : Color.rgb(255, 196, 72));
                canvas.drawRoundRect(new RectF(corridorLeft, corridorTop, corridorRight, corridorBottom),
                        8*d, 8*d, paint);
                text(canvas, analyzing ? "CORREDOR ACTIVO" : "ALINEÁ EL SURCO", w/2,
                        corridorTop+18*d, 11*d,
                        analyzing ? Color.rgb(135,235,88) : Color.rgb(255,210,90),
                        Paint.Align.CENTER, true);
            }
            float top = insetTop;
            paint.setColor(Color.argb(232, 16, 24, 32)); canvas.drawRect(0, top, w, top+66*d, paint);
            home.set(0,top,58*d,top+66*d);
            text(canvas, "‹", 28*d, top+44*d, 38*d, Color.WHITE, Paint.Align.CENTER, false);
            text(canvas, "Sowmetry", w/2, top+36*d, 23*d, Color.WHITE, Paint.Align.CENTER, true);
            paint.setColor(gpsStatus == 2 ? Color.rgb(92,190,42) : (gpsStatus == 1 ? Color.rgb(255,183,36) : Color.rgb(180,180,180)));
            canvas.drawCircle(w-86*d, top+32*d, 5*d, paint);
            text(canvas, gpsStatus == 2 ? "GPS activo" : (gpsStatus == 1 ? "Buscando" : "Sin GPS"), w-75*d, top+37*d, 13*d, Color.WHITE, Paint.Align.LEFT, false);
            String headerState = calibrationMode
                    ? (calibrationStart == null ? "TOCÁ EL PRIMER EXTREMO" : "TOCÁ EL SEGUNDO EXTREMO")
                    : (!modelReady ? "ERROR AL CARGAR EL MODELO"
                    : (analyzing && !result.qualityOk ? result.qualityMessage
                    : (!walkLot.isEmpty() && !walkStarted ? walkLot + " • preparación"
                    : (!walkLot.isEmpty() && !analyzing ? walkLot + " • pausa"
                    : (!walkLot.isEmpty() ? walkLot + " • " + String.format(Locale.getDefault(), "%02d:%02d", walkSeconds/60, walkSeconds%60)
                    : (analyzing ? "Maíz V10 • analizando" : "Maíz V10 • experimental"))))));
            int headerStateColor = calibrationMode ? Color.rgb(255,210,90)
                    : (analyzing && !result.qualityOk ? Color.rgb(255,190,70)
                    : (analyzing ? Color.rgb(135,235,88) : Color.LTGRAY));
            text(canvas, headerState, w/2, top+56*d, 9*d, headerStateColor, Paint.Align.CENTER, true);
            drawMeasurements(canvas, w, h, d);

            RectF panel = new RectF(14*d, panelTop, w-14*d, panelBottom);
            rounded(canvas, panel, 24*d, Color.argb(238, 8, 12, 15));
            text(canvas, "VISIBLES", w*.22f, panelTop+18*d, 10*d, Color.LTGRAY, Paint.Align.CENTER, true);
            text(canvas, result.maizeText, w*.22f, panelTop+42*d, 21*d, Color.rgb(92,190,42), Paint.Align.CENTER, true);
            text(canvas, "ÚNICAS", w*.50f, panelTop+18*d, 10*d, Color.LTGRAY, Paint.Align.CENTER, true);
            text(canvas, result.weedText, w*.50f, panelTop+42*d, 21*d, Color.WHITE, Paint.Align.CENTER, true);
            text(canvas, "COBERTURA", w*.78f, panelTop+18*d, 10*d, Color.LTGRAY, Paint.Align.CENTER, true);
            text(canvas, result.coverageText, w*.78f, panelTop+42*d, 21*d, Color.rgb(92,190,42), Paint.Align.CENTER, true);
            if(!walkLot.isEmpty()) text(canvas, String.format(Locale.getDefault(), "GPS %d pts  •  %d muestras  •  %.2f km", walkPoints, sampleCount, walkDistance/1000), w/2, panelTop+59*d, 9*d, Color.rgb(137,213,105), Paint.Align.CENTER, true);

            gallery.set(20*d, panelTop+67*d, 62*d, panelTop+109*d);
            analysis.set(w/2-112*d, panelTop+65*d, w/2+112*d, panelTop+111*d);
            map.set(w-62*d, panelTop+67*d, w-20*d, panelTop+109*d);
            photo.set(w/2-62*d, panelTop+116*d, w/2+62*d, panelTop+139*d);
            rounded(canvas, gallery, 21*d, Color.rgb(37,44,48));
            rounded(canvas, map, 21*d, Color.rgb(37,44,48));
            rounded(canvas, analysis, 23*d, analyzing ? Color.rgb(151,48,38) : Color.rgb(79,164,39));
            rounded(canvas, photo, 12*d, Color.rgb(37,44,48));
            text(canvas, "•••", gallery.centerX(), gallery.centerY()+5*d, 17*d, Color.WHITE, Paint.Align.CENTER, true);
            text(canvas, "⌖", map.centerX(), map.centerY()+8*d, 26*d, Color.WHITE, Paint.Align.CENTER, false);
            String analysisLabel = analyzing
                    ? (walkLot.isEmpty() ? "PAUSAR ANÁLISIS" : "PAUSAR RECORRIDO")
                    : (walkLot.isEmpty() ? "INICIAR ANÁLISIS" : (!walkStarted ? "INICIAR RECORRIDO" : "CONTINUAR RECORRIDO"));
            text(canvas, analysisLabel, analysis.centerX(), analysis.centerY()+5*d, 14*d, Color.WHITE, Paint.Align.CENTER, true);
            text(canvas, walkLot.isEmpty() ? "✓  GUARDAR" : "■  FINALIZAR", photo.centerX(), photo.centerY()+4*d, 11*d, walkLot.isEmpty()?Color.WHITE:Color.rgb(255,195,90), Paint.Align.CENTER, true);
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent event) {
            if (event.getAction() != android.view.MotionEvent.ACTION_UP) return true;
            float x = event.getX(), y = event.getY();
            if (calibrationMode) {
                if (calibrationStart == null) { calibrationStart = new PointF(x, y); Toast.makeText(getContext(), "Primer punto marcado. Tocá el segundo extremo.", Toast.LENGTH_SHORT).show(); }
                else {
                    calibrationEnd = new PointF(x, y);
                    float distance = (float)Math.hypot(calibrationEnd.x-calibrationStart.x, calibrationEnd.y-calibrationStart.y);
                    if (distance < 20 || calibrationCentimeters <= 0) {
                        calibrationEnd = null;
                        Toast.makeText(getContext(), "El segundo punto está demasiado cerca. Volvé a marcarlo.", Toast.LENGTH_LONG).show();
                        invalidate(); return true;
                    }
                    pixelsPerCentimeter = distance / calibrationCentimeters;
                    measurementAxisX = (calibrationEnd.x-calibrationStart.x) / distance;
                    measurementAxisY = (calibrationEnd.y-calibrationStart.y) / distance;
                    calibrationAt = System.currentTimeMillis(); calibrationGuideUntil = calibrationAt + 1100; smoothedMeasurements.clear();
                    calibrationMode = false;
                    Toast.makeText(getContext(), "Calibración activa", Toast.LENGTH_SHORT).show();
                    postDelayed(() -> { if (!calibrationMode && System.currentTimeMillis() >= calibrationGuideUntil) { calibrationStart = null; calibrationEnd = null; invalidate(); } }, 1150);
                }
                invalidate(); return true;
            }
            if (analysis.contains(x,y) && listener != null && modelReady) listener.onAnalysisToggle();
            else if (home.contains(x,y) && listener != null) listener.onHome();
            else if (measure.contains(x,y) && listener != null) listener.onMeasure();
            else if (gallery.contains(x,y) && listener != null) listener.onGallery();
            else if (map.contains(x,y) && listener != null) listener.onMap();
            else if (photo.contains(x,y) && listener != null) listener.onPhoto();
            return true;
        }

        private void drawMeasurements(Canvas canvas, float width, float height, float density) {
            if (pixelsPerCentimeter > 0 && System.currentTimeMillis() - calibrationAt > 120000) {
                disableMeasurement();
            }
            if (calibrationStart != null) {
                paint.setColor(Color.rgb(255,210,70)); paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(calibrationStart.x, calibrationStart.y, 6*density, paint);
                if (calibrationEnd != null) {
                    canvas.drawCircle(calibrationEnd.x, calibrationEnd.y, 6*density, paint);
                    paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(3*density);
                    canvas.drawLine(calibrationStart.x, calibrationStart.y, calibrationEnd.x, calibrationEnd.y, paint);
                    text(canvas, String.format(Locale.getDefault(), "%.1f cm", calibrationCentimeters), (calibrationStart.x+calibrationEnd.x)/2, (calibrationStart.y+calibrationEnd.y)/2-8*density, 13*density, Color.WHITE, Paint.Align.CENTER, true);
                }
            }
            if (pixelsPerCentimeter <= 0 || result.trackedPlants.size() < 2) return;
            float vx=measurementAxisX, vy=measurementAxisY;
            float safeTop=insetTop+165*density, safeBottom=height-insetBottom-240*density;
            List<TrackedPlant> candidates=new ArrayList<>();float averageWidth=0;
            for(TrackedPlant plant:result.trackedPlants){float y=plant.box.bottom*height;if(y>=safeTop&&y<=safeBottom){candidates.add(plant);averageWidth+=plant.box.width()*width;}}
            if(candidates.size()<2)return;
            averageWidth/=candidates.size();float corridor=Math.max(18*density,averageWidth*.85f);
            // Find the densest row parallel to the calibrated reference.
            List<TrackedPlant> ordered=new ArrayList<>();float bestCenterDistance=Float.MAX_VALUE;
            for(TrackedPlant anchor:candidates){float ax=anchor.box.centerX()*width,ay=anchor.box.bottom*height;float anchorPerpendicular=ax*(-vy)+ay*vx;List<TrackedPlant> row=new ArrayList<>();for(TrackedPlant plant:candidates){float px=plant.box.centerX()*width,py=plant.box.bottom*height;float perpendicular=px*(-vy)+py*vx;if(Math.abs(perpendicular-anchorPerpendicular)<=corridor)row.add(plant);}float centerDistance=Math.abs(anchorPerpendicular-(width*.5f*(-vy)+height*.5f*vx));if(row.size()>ordered.size()||(row.size()==ordered.size()&&centerDistance<bestCenterDistance)){ordered=row;bestCenterDistance=centerDistance;}}
            if(ordered.size()<2)return;
            final float axisX=vx, axisY=vy;
            ordered.sort((a,b)->Float.compare((a.box.centerX()*width)*axisX+(a.box.bottom*height)*axisY,(b.box.centerX()*width)*axisX+(b.box.bottom*height)*axisY));
            float total=0; int measured=0;
            for(int i=1;i<ordered.size();i++){
                TrackedPlant a=ordered.get(i-1), b=ordered.get(i);
                float ax=a.box.centerX()*width, ay=a.box.bottom*height, bx=b.box.centerX()*width, by=b.box.bottom*height;
                float centimeters=(float)Math.hypot(bx-ax,by-ay)/pixelsPerCentimeter;
                if(centimeters>300)continue;
                String key=Math.min(a.id,b.id)+":"+Math.max(a.id,b.id);Float previous=smoothedMeasurements.get(key);if(previous!=null)centimeters=previous*.78f+centimeters*.22f;smoothedMeasurements.put(key,centimeters);
                paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2*density);paint.setColor(Color.rgb(90,205,255));canvas.drawLine(ax,ay,bx,by,paint);
                text(canvas,String.format(Locale.getDefault(),"%.1f cm",centimeters),(ax+bx)/2,(ay+by)/2-5*density,11*density,Color.WHITE,Paint.Align.CENTER,true);
                total+=centimeters;measured++;
            }
            if(measured>0){RectF summary=new RectF(18*density,insetTop+122*density,188*density,insetTop+158*density);rounded(canvas,summary,18*density,Color.argb(225,15,45,58));text(canvas,String.format(Locale.getDefault(),"Promedio %.1f cm",total/measured),summary.centerX(),summary.centerY()+5*density,11*density,Color.WHITE,Paint.Align.CENTER,true);}
        }
    }

    interface FrameAnalyzer { AnalysisResult analyze(Bitmap frame); }

    static final class OnnxFrameAnalyzer implements FrameAnalyzer {
        private static final int SIZE = 384;
        private static final float CONFIDENCE = 0.20f;
        private static final float TILE_OVERLAP = 0.35f;
        private static final float MERGE_RADIUS = 0.025f;
        private static final int PEAK_RADIUS = 9;
        private static final int MAX_SCENE_SIDE = 960;
        private final OrtEnvironment environment;
        private final OrtSession session;
        private final String inputName;
        private final int[] pixels = new int[SIZE * SIZE];
        private final float[] inputBuffer = new float[3 * SIZE * SIZE];
        private final List<Double> sharpnessHistory = new ArrayList<>();

        OnnxFrameAnalyzer(Context context) throws Exception {
            environment = OrtEnvironment.getEnvironment();
            byte[] model;
            try (InputStream input = context.getAssets().open("maize_center_heatmap_v10.onnx");
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = input.read(buffer)) >= 0) output.write(buffer, 0, count);
                model = output.toByteArray();
            }
            session = environment.createSession(model, new OrtSession.SessionOptions());
            inputName = session.getInputNames().iterator().next();
        }

        @Override public AnalysisResult analyze(Bitmap source) {
            try {
                int sourceWidth=source.getWidth(),sourceHeight=source.getHeight();
                float scale=Math.min(1f,MAX_SCENE_SIDE/(float)Math.max(sourceWidth,sourceHeight));
                int width=Math.max(1,Math.round(sourceWidth*scale)),height=Math.max(1,Math.round(sourceHeight*scale));
                Bitmap working=scale<1f?Bitmap.createScaledBitmap(source,width,height,true):source;
                Bitmap qualityFrame=Bitmap.createScaledBitmap(working,SIZE,SIZE,true);
                qualityFrame.getPixels(pixels,0,SIZE,0,0,SIZE,SIZE);
                if(qualityFrame!=working)qualityFrame.recycle();
                double luminance=0,edge=0;int edgeCount=0;
                for(int y=0;y<SIZE;y+=2)for(int x=0;x<SIZE;x+=2){int i=y*SIZE+x,p=pixels[i];double gray=.2126*Color.red(p)+.7152*Color.green(p)+.0722*Color.blue(p);luminance+=gray;if(x>=2){int q=pixels[i-2];double previous=.2126*Color.red(q)+.7152*Color.green(q)+.0722*Color.blue(q);edge+=Math.abs(gray-previous);edgeCount++;}}
                luminance/=((SIZE/2)*(SIZE/2));double sharpness=edge/Math.max(1,edgeCount);
                double baseline=median(sharpnessHistory);boolean relativeBlur=sharpnessHistory.size()>=5&&sharpness<baseline*.45;
                sharpnessHistory.add(sharpness);if(sharpnessHistory.size()>15)sharpnessHistory.remove(0);
                String quality=luminance<45?"POCA LUZ • ACERCATE O ILUMINÁ":(luminance>225?"EXCESO DE LUZ • EVITÁ EL REFLEJO":(relativeBlur?"IMAGEN BORROSA • ESPERANDO OTRO CUADRO":"CAPTURA CORRECTA"));
                boolean qualityOk=luminance>=45&&luminance<=225&&!relativeBlur;
                if(!qualityOk){if(working!=source)working.recycle();return new AnalysisResult("—","ACTIVO","—",null,false,quality,new ArrayList<>(),new ArrayList<>());}

                List<DetectionPoint> points=new ArrayList<>();
                int side=Math.min(width,height),stride=Math.max(1,Math.round(side*(1f-TILE_OVERLAP)));
                List<Integer> positions=new ArrayList<>();
                int span=Math.max(width,height)-side;
                for(int position=0;position<=span;position+=stride)positions.add(position);
                if(positions.isEmpty()||positions.get(positions.size()-1)!=span)positions.add(span);
                // All strips must belong to the same camera frame. Mixing
                // strips captured at different times creates ghost boxes and
                // makes a moving plant receive a new identity every cycle.
                for(int position:positions){
                    int left=width>=height?position:0,top=height>width?position:0;
                    Bitmap crop=Bitmap.createBitmap(working,left,top,side,side);
                    Bitmap frame=Bitmap.createScaledBitmap(crop,SIZE,SIZE,true);
                    frame.getPixels(pixels,0,SIZE,0,0,SIZE,SIZE);
                    if(frame!=crop&&frame!=working)frame.recycle();
                    if(crop!=working)crop.recycle();
                    points.addAll(inferTile(left,top,side,width,height));
                }
                points.sort((a,b)->Float.compare(b.score,a.score));
                List<DetectionPoint> merged=new ArrayList<>();
                float mergePixels=MERGE_RADIUS*Math.min(width,height);
                for(DetectionPoint candidate:points){boolean duplicate=false;for(DetectionPoint accepted:merged){if(Math.hypot(candidate.x-accepted.x,candidate.y-accepted.y)<=mergePixels){duplicate=true;break;}}if(!duplicate)merged.add(candidate);}
                int[] scenePixels=new int[width*height];working.getPixels(scenePixels,0,width,0,0,width,height);
                if(working!=source)working.recycle();
                List<RectF> detections=new ArrayList<>();List<Float>detectionScores=new ArrayList<>();List<float[]>descriptors=new ArrayList<>();
                for(DetectionPoint point:merged){float cx=point.x/Math.max(1,width-1),cy=point.y/Math.max(1,height-1);RectF box=new RectF(clamp(cx-.018f),clamp(cy-.026f),clamp(cx+.018f),clamp(cy+.026f));detections.add(box);detectionScores.add(point.score);descriptors.add(describe(scenePixels,width,height,box));}
                return new AnalysisResult(String.valueOf(detections.size()),"ACTIVO","—",null,true,quality,detections,new ArrayList<>(),descriptors,detectionScores);
            } catch (Exception error) {
                return AnalysisResult.pending();
            }
        }

        private List<DetectionPoint> inferTile(int left,int top,int side,int sceneWidth,int sceneHeight)throws Exception{
                for (int i = 0; i < pixels.length; i++) {
                    int pixel = pixels[i];
                    inputBuffer[i] = Color.red(pixel) / 255f;
                    inputBuffer[SIZE * SIZE + i] = Color.green(pixel) / 255f;
                    inputBuffer[2 * SIZE * SIZE + i] = Color.blue(pixel) / 255f;
                }
                long[] shape = {1, 3, SIZE, SIZE};
                try (OnnxTensor tensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(inputBuffer), shape);
                     OrtSession.Result output = session.run(Collections.singletonMap(inputName, tensor))) {
                    float[][][][] logits=(float[][][][])output.get(0).getValue();float[][] map=logits[0][0];
                    float minimumLogit=(float)Math.log(CONFIDENCE/(1f-CONFIDENCE));List<Peak>candidates=new ArrayList<>();
                    for(int y=1;y<SIZE-1;y++)for(int x=1;x<SIZE-1;x++){float value=map[y][x];if(value<minimumLogit)continue;if(value<map[y-1][x-1]||value<map[y-1][x]||value<map[y-1][x+1]||value<map[y][x-1]||value<map[y][x+1]||value<map[y+1][x-1]||value<map[y+1][x]||value<map[y+1][x+1])continue;candidates.add(new Peak(x,y,1f/(1f+(float)Math.exp(-value))));}
                    candidates.sort((a,b)->Float.compare(b.score,a.score));List<Peak>kept=new ArrayList<>();
                    for(Peak candidate:candidates){boolean close=false;for(Peak accepted:kept){if(Math.hypot(candidate.x-accepted.x,candidate.y-accepted.y)<=PEAK_RADIUS){close=true;break;}}if(!close){kept.add(candidate);if(kept.size()>=200)break;}}
                    List<DetectionPoint>result=new ArrayList<>();for(Peak peak:kept)result.add(new DetectionPoint(left+peak.x*(side-1f)/(SIZE-1f),top+peak.y*(side-1f)/(SIZE-1f),peak.score));return result;
                }
        }

        private static float clamp(float value) { return Math.max(0, Math.min(1, value)); }

        private float[] describe(int[] scenePixels,int sceneWidth,int sceneHeight,RectF box) {
            float[] descriptor=new float[36];int offset=0;
            for(int gy=0;gy<3;gy++)for(int gx=0;gx<3;gx++){
                int left=Math.max(0,Math.min(sceneWidth-1,Math.round((box.left+box.width()*gx/3f)*sceneWidth)));
                int right=Math.max(left+1,Math.min(sceneWidth,Math.round((box.left+box.width()*(gx+1)/3f)*sceneWidth)));
                int top=Math.max(0,Math.min(sceneHeight-1,Math.round((box.top+box.height()*gy/3f)*sceneHeight)));
                int bottom=Math.max(top+1,Math.min(sceneHeight,Math.round((box.top+box.height()*(gy+1)/3f)*sceneHeight)));
                float red=0,green=0,blue=0;int count=0;
                for(int y=top;y<bottom;y+=2)for(int x=left;x<right;x+=2){int pixel=scenePixels[y*sceneWidth+x];red+=Color.red(pixel);green+=Color.green(pixel);blue+=Color.blue(pixel);count++;}
                red/=Math.max(1,count);green/=Math.max(1,count);blue/=Math.max(1,count);float sum=Math.max(1,red+green+blue);
                descriptor[offset++]=red/sum;descriptor[offset++]=green/sum;descriptor[offset++]=blue/sum;descriptor[offset++]=(red+green+blue)/(3f*255f);
            }
            return descriptor;
        }

        private static double median(List<Double>values){if(values.isEmpty())return 0;List<Double>copy=new ArrayList<>(values);copy.sort(Double::compare);int middle=copy.size()/2;return copy.size()%2==1?copy.get(middle):(copy.get(middle-1)+copy.get(middle))/2;}
        static final class Peak{final int x,y;final float score;Peak(int x,int y,float score){this.x=x;this.y=y;this.score=score;}}
        static final class DetectionPoint{final float x,y,score;DetectionPoint(float x,float y,float score){this.x=x;this.y=y;this.score=score;}}
    }

    static final class AnalysisResult {
        final String maizeText, weedText, coverageText;
        final Bitmap mask;
        final boolean qualityOk;
        final String qualityMessage;
        final List<RectF> detections;
        final List<TrackedPlant> trackedPlants;
        final List<float[]> descriptors;
        final List<Float> detectionScores;
        AnalysisResult(String maize, String weed, String coverage, Bitmap overlay) { this(maize,weed,coverage,overlay,true,"CAPTURA CORRECTA"); }
        AnalysisResult(String maize, String weed, String coverage, Bitmap overlay, boolean qualityOk, String qualityMessage) {
            this(maize,weed,coverage,overlay,qualityOk,qualityMessage,new ArrayList<>(),new ArrayList<>(),new ArrayList<>(),new ArrayList<>());
        }
        AnalysisResult(String maize,String weed,String coverage,Bitmap overlay,boolean qualityOk,String qualityMessage,List<RectF> detections,List<TrackedPlant> trackedPlants){
            this(maize,weed,coverage,overlay,qualityOk,qualityMessage,detections,trackedPlants,new ArrayList<>(),new ArrayList<>());
        }
        AnalysisResult(String maize,String weed,String coverage,Bitmap overlay,boolean qualityOk,String qualityMessage,List<RectF> detections,List<TrackedPlant> trackedPlants,List<float[]> descriptors){
            this(maize,weed,coverage,overlay,qualityOk,qualityMessage,detections,trackedPlants,descriptors,new ArrayList<>());
        }
        AnalysisResult(String maize,String weed,String coverage,Bitmap overlay,boolean qualityOk,String qualityMessage,List<RectF> detections,List<TrackedPlant> trackedPlants,List<float[]> descriptors,List<Float> detectionScores){
            maizeText=maize;weedText=weed;coverageText=coverage;mask=overlay;this.qualityOk=qualityOk;this.qualityMessage=qualityMessage;this.detections=detections;this.trackedPlants=trackedPlants;this.descriptors=descriptors;this.detectionScores=detectionScores;
        }
        static AnalysisResult pending() { return new AnalysisResult("—", "—", "—", null); }
    }

    static final class TrackedPlant { final int id; final RectF box; final long seenAt; TrackedPlant(int id,RectF box,long seenAt){this.id=id;this.box=box;this.seenAt=seenAt;} }
    static final class PlantHistory {
        final int id; long firstSeen,lastSeen;int observations;double latitude,longitude,maxAreaPercent;RectF lastBox;
        PlantHistory(int id,long now){this.id=id;firstSeen=lastSeen=now;}
        void observe(RectF box,long now,Location location){lastSeen=now;observations++;lastBox=new RectF(box);maxAreaPercent=Math.max(maxAreaPercent,box.width()*box.height()*100);if(location!=null&&location.getAccuracy()<=40){latitude=location.getLatitude();longitude=location.getLongitude();}}
    }
    static final class PlantTracker {
        // A field walk frequently pans away from a plant for several seconds.
        // Keep dormant tracks and re-identify them instead of issuing a new ID.
        private static final long TRACK_TTL_MS=7000;
        private static final long RECENT_TRACK_MS=2000;
        // Rendering and identity memory have different lifetimes. The detector
        // rotates through image tiles, so keep a box just long enough to cover
        // one tile cycle, but never paint the full re-identification window.
        private static final long DISPLAY_TRACK_MS=1200;
        private static final int CONFIRMATION_HITS=2;
        private static final float RECENT_MATCH_LIMIT=.10f;
        private static final class ActiveTrack {int id,hits;long firstSeen,seenAt;RectF box;float[] descriptor;ActiveTrack(RectF box,float[] descriptor,long now){this.box=new RectF(box);this.descriptor=descriptor==null?null:descriptor.clone();firstSeen=seenAt=now;hits=1;}void updateDescriptor(float[] current){if(current==null)return;if(descriptor==null){descriptor=current.clone();return;}for(int i=0;i<descriptor.length&&i<current.length;i++)descriptor[i]=descriptor[i]*.82f+current[i]*.18f;}}
        private static final class MatchCandidate {final int track,detection;final float score;MatchCandidate(int track,int detection,float score){this.track=track;this.detection=detection;this.score=score;}}
        private static final class SceneTransform {final float ax,ay,bx,by,scale,cos,sin,error;final int matches;SceneTransform(float ax,float ay,float bx,float by,float scale,float cos,float sin,int matches,float error){this.ax=ax;this.ay=ay;this.bx=bx;this.by=by;this.scale=scale;this.cos=cos;this.sin=sin;this.matches=matches;this.error=error;}PointF map(float x,float y){float dx=x-ax,dy=y-ay;return new PointF(bx+scale*(cos*dx-sin*dy),by+scale*(sin*dx+cos*dy));}}
        private final List<ActiveTrack> tracks=new ArrayList<>();private final Map<Integer,PlantHistory> histories=new java.util.LinkedHashMap<>();private int nextId=1;
        int uniqueCount(){return histories.size();}
        AnalysisResult update(AnalysisResult source,Location location){
            long now=System.currentTimeMillis();
            tracks.removeIf(track->now-track.seenAt>TRACK_TTL_MS);
            boolean establishedScene=histories.size()>=2;
            // Maize plants are visually similar and the field/video advances
            // continuously. Global scene alignment and dormant appearance
            // re-identification reused old IDs for genuinely new plants.
            boolean sceneAligned=alignRecentTranslation(source.detections,now);
            int existingCount=tracks.size();boolean[] usedTracks=new boolean[existingCount];boolean[] usedDetections=new boolean[source.detections.size()];
            List<MatchCandidate> possibilities=new ArrayList<>();
            for(int i=0;i<existingCount;i++)for(int j=0;j<source.detections.size();j++){
                    ActiveTrack track=tracks.get(i);RectF detection=source.detections.get(j);long age=now-track.seenAt;
                    float area=Math.max(1e-5f,detection.width()*detection.height());
                    float trackArea=Math.max(1e-5f,track.box.width()*track.box.height());
                    float areaRatio=area/trackArea;
                    float aspect=detection.width()/Math.max(1e-5f,detection.height());
                    float trackAspect=track.box.width()/Math.max(1e-5f,track.box.height());
                    boolean dormant=age>RECENT_TRACK_MS;
                    if(dormant)continue;
                    if(dormant&&(areaRatio<.35f||areaRatio>2.85f||Math.abs(aspect-trackAspect)>1.15f))continue;
                    float dx=detection.centerX()-track.box.centerX(),dy=detection.centerY()-track.box.centerY();
                    float distance=(float)Math.hypot(dx,dy);
                    float sizePenalty=Math.abs(detection.width()-track.box.width())+Math.abs(detection.height()-track.box.height());
                    float overlap=intersectionOverUnion(detection,track.box);
                    float geometryScore=distance+sizePenalty*.22f-overlap*.28f;
                    float appearance=descriptorDistance(track.descriptor,j<source.descriptors.size()?source.descriptors.get(j):null);
                    float score=dormant&&track.id>0?appearance*.72f+Math.min(distance,.7f)*.20f+sizePenalty*.08f:geometryScore+appearance*.08f;
                    float limit=sceneAligned?.25f:(dormant&&track.id>0?.36f:(dormant?.92f:RECENT_MATCH_LIMIT));
                    if(score<limit)possibilities.add(new MatchCandidate(i,j,score));
            }
            possibilities.sort((a,b)->Float.compare(a.score,b.score));List<ActiveTrack> observed=new ArrayList<>();
            for(MatchCandidate candidate:possibilities){
                if(usedTracks[candidate.track]||usedDetections[candidate.detection])continue;
                ActiveTrack track=tracks.get(candidate.track);RectF detection=source.detections.get(candidate.detection);long previousSeen=track.seenAt;
                usedTracks[candidate.track]=true;usedDetections[candidate.detection]=true;
                    // Avoid dragging a recovered box slowly across the screen.
                    track.box=now-previousSeen>RECENT_TRACK_MS?new RectF(detection):smooth(track.box,detection);
                    track.updateDescriptor(candidate.detection<source.descriptors.size()?source.descriptors.get(candidate.detection):null);track.seenAt=now;track.hits=Math.min(1000,track.hits+1);
                observed.add(track);
                int requiredHits=CONFIRMATION_HITS;long requiredAge=180;
                if(track.id==0&&track.hits>=requiredHits&&now-track.firstSeen>=requiredAge){track.id=nextId++;histories.put(track.id,new PlantHistory(track.id,track.firstSeen));}
            }
            for(int j=0;j<source.detections.size();j++)if(!usedDetections[j]){float[] descriptor=j<source.descriptors.size()?source.descriptors.get(j):null;ActiveTrack track=new ActiveTrack(source.detections.get(j),descriptor,now);tracks.add(track);observed.add(track);}
            for(ActiveTrack track:observed)if(track.id>0){PlantHistory history=histories.get(track.id);if(history!=null)history.observe(track.box,now,location);}
            List<TrackedPlant> visible=new ArrayList<>();
            for(ActiveTrack track:observed)if(track.id>0)visible.add(new TrackedPlant(track.id,new RectF(track.box),track.seenAt));
            return new AnalysisResult(String.valueOf(visible.size()),String.valueOf(uniqueCount()),source.coverageText,source.mask,source.qualityOk,source.qualityMessage,source.detections,visible,source.descriptors,source.detectionScores);
        }
        private boolean alignRecentTranslation(List<RectF> detections,long now){
            List<ActiveTrack> anchors=new ArrayList<>();
            for(ActiveTrack track:tracks)if(track.id>0&&now-track.seenAt<=RECENT_TRACK_MS)anchors.add(track);
            if(anchors.size()<2||detections.size()<2)return false;
            float bestDx=0,bestDy=0,bestError=Float.MAX_VALUE,bestMagnitude=Float.MAX_VALUE;int bestMatches=0;
            for(ActiveTrack anchor:anchors)for(RectF seed:detections){
                float dx=seed.centerX()-anchor.box.centerX(),dy=seed.centerY()-anchor.box.centerY();
                float magnitude=(float)Math.hypot(dx,dy);if(magnitude>.28f)continue;
                boolean[] used=new boolean[detections.size()];int matches=0;float error=0;
                for(ActiveTrack track:anchors){
                    float tx=track.box.centerX()+dx,ty=track.box.centerY()+dy,best=.055f;int chosen=-1;
                    for(int i=0;i<detections.size();i++)if(!used[i]){RectF detection=detections.get(i);float distance=(float)Math.hypot(tx-detection.centerX(),ty-detection.centerY());if(distance<best){best=distance;chosen=i;}}
                    if(chosen>=0){used[chosen]=true;matches++;error+=best;}
                }
                float mean=matches==0?Float.MAX_VALUE:error/matches;
                if(matches>bestMatches||(matches==bestMatches&&(mean<bestError-.002f||(Math.abs(mean-bestError)<=.002f&&magnitude<bestMagnitude)))){bestMatches=matches;bestError=mean;bestMagnitude=magnitude;bestDx=dx;bestDy=dy;}
            }
            int required=Math.max(2,(int)Math.ceil(Math.min(anchors.size(),detections.size())*.40));
            if(bestMatches<required||bestError>.035f)return false;
            for(ActiveTrack track:anchors)track.box.offset(bestDx,bestDy);
            return true;
        }
        private boolean alignStaticScene(List<RectF> detections){
            List<ActiveTrack> anchors=new ArrayList<>();for(ActiveTrack track:tracks)if(track.id>0)anchors.add(track);
            if(anchors.size()<2||detections.size()<2)return false;SceneTransform best=null;
            for(int i=0;i<anchors.size();i++)for(int j=i+1;j<anchors.size();j++){
                ActiveTrack a=anchors.get(i),b=anchors.get(j);float avx=b.box.centerX()-a.box.centerX(),avy=b.box.centerY()-a.box.centerY();float al=(float)Math.hypot(avx,avy);if(al<.04f)continue;
                for(int p=0;p<detections.size();p++)for(int q=0;q<detections.size();q++){if(p==q)continue;RectF x=detections.get(p),y=detections.get(q);float bvx=y.centerX()-x.centerX(),bvy=y.centerY()-x.centerY();float bl=(float)Math.hypot(bvx,bvy),scale=bl/al;if(scale<.45f||scale>2.2f)continue;float cos=(avx*bvx+avy*bvy)/(al*bl),sin=(avx*bvy-avy*bvx)/(al*bl);SceneTransform proposal=scoreTransform(a.box.centerX(),a.box.centerY(),x.centerX(),x.centerY(),scale,cos,sin,anchors,detections);if(proposal.matches>=2&&(best==null||proposal.matches>best.matches||(proposal.matches==best.matches&&proposal.error<best.error)))best=proposal;}
            }
            if(best==null||(best.matches<3&&anchors.size()>2))return false;
            for(ActiveTrack track:tracks){PointF center=best.map(track.box.centerX(),track.box.centerY());float halfWidth=track.box.width()*best.scale/2,halfHeight=track.box.height()*best.scale/2;track.box=new RectF(center.x-halfWidth,center.y-halfHeight,center.x+halfWidth,center.y+halfHeight);}
            return true;
        }
        private static SceneTransform scoreTransform(float ax,float ay,float bx,float by,float scale,float cos,float sin,List<ActiveTrack> anchors,List<RectF> detections){
            SceneTransform base=new SceneTransform(ax,ay,bx,by,scale,cos,sin,0,0);boolean[] used=new boolean[detections.size()];int matches=0;float error=0;
            for(ActiveTrack track:anchors){PointF point=base.map(track.box.centerX(),track.box.centerY());float best=.16f;int match=-1;for(int i=0;i<detections.size();i++){if(used[i])continue;RectF detection=detections.get(i);float distance=(float)Math.hypot(point.x-detection.centerX(),point.y-detection.centerY());if(distance<best){best=distance;match=i;}}if(match>=0){used[match]=true;matches++;error+=best;}}
            return new SceneTransform(ax,ay,bx,by,scale,cos,sin,matches,error/Math.max(1,matches));
        }
        private static RectF smooth(RectF previous,RectF current){float old=.45f,fresh=.55f;return new RectF(previous.left*old+current.left*fresh,previous.top*old+current.top*fresh,previous.right*old+current.right*fresh,previous.bottom*old+current.bottom*fresh);}
        private static float descriptorDistance(float[] a,float[] b){if(a==null||b==null||a.length==0||b.length==0)return .35f;float total=0;int count=Math.min(a.length,b.length);for(int i=0;i<count;i++){float difference=a[i]-b[i];total+=difference*difference;}return (float)Math.sqrt(total/count);}
        private static float intersectionOverUnion(RectF a,RectF b){float left=Math.max(a.left,b.left),top=Math.max(a.top,b.top),right=Math.min(a.right,b.right),bottom=Math.min(a.bottom,b.bottom);float intersection=Math.max(0,right-left)*Math.max(0,bottom-top);return intersection/Math.max(1e-6f,a.width()*a.height()+b.width()*b.height()-intersection);}
        String toJson(){org.json.JSONArray data=new org.json.JSONArray();try{for(PlantHistory h:histories.values()){org.json.JSONObject item=new org.json.JSONObject();item.put("id",h.id);item.put("firstSeen",h.firstSeen);item.put("lastSeen",h.lastSeen);item.put("observations",h.observations);item.put("latitude",h.latitude);item.put("longitude",h.longitude);item.put("maxAreaPercent",h.maxAreaPercent);if(h.lastBox!=null){org.json.JSONArray box=new org.json.JSONArray();box.put(h.lastBox.left);box.put(h.lastBox.top);box.put(h.lastBox.right);box.put(h.lastBox.bottom);item.put("lastBox",box);}data.put(item);}}catch(Exception ignored){}return data.toString();}
        void restore(String raw){try{org.json.JSONArray data=new org.json.JSONArray(raw==null?"[]":raw);for(int i=0;i<data.length();i++){org.json.JSONObject item=data.getJSONObject(i);int id=item.getInt("id");PlantHistory h=new PlantHistory(id,item.optLong("firstSeen"));h.lastSeen=item.optLong("lastSeen");h.observations=item.optInt("observations");h.latitude=item.optDouble("latitude");h.longitude=item.optDouble("longitude");h.maxAreaPercent=item.optDouble("maxAreaPercent");org.json.JSONArray box=item.optJSONArray("lastBox");if(box!=null)h.lastBox=new RectF((float)box.getDouble(0),(float)box.getDouble(1),(float)box.getDouble(2),(float)box.getDouble(3));histories.put(id,h);nextId=Math.max(nextId,id+1);}}catch(Exception ignored){}}
    }
}

package com.sowmetry.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class AnalysisStore {
    static final class Record {
        long timestamp;
        String id, plants, coverage, imageUri, lot, route, samples, plantTracks, evidence, reviews, modelVersion, syncStatus;
        int uniquePlants, correctedPlants;
        long durationSeconds;
        double distanceMeters;
        double latitude, longitude;

        String dateText() {
            return new java.text.SimpleDateFormat("dd/MM/yyyy • HH:mm", java.util.Locale.getDefault())
                    .format(new java.util.Date(timestamp));
        }
    }

    private static final String PREFS = "sowmetry_data";
    private static final String KEY = "analyses";

    static String exportJson(Context context) {
        try { JSONObject root=new JSONObject();root.put("schema","plantvision.export.v1");root.put("exportedAt",System.currentTimeMillis());root.put("analyses",new JSONArray(context.getSharedPreferences(PREFS,0).getString(KEY,"[]")));return root.toString(2); }
        catch(Exception ignored){return "{\"schema\":\"plantvision.export.v1\",\"analyses\":[]}";}
    }

    static void add(Context context, Record record) {
        try {
            JSONArray old = new JSONArray(context.getSharedPreferences(PREFS, 0).getString(KEY, "[]"));
            JSONArray updated = new JSONArray();
            updated.put(toJson(record));
            for (int i = 0; i < old.length() && i < 99; i++) updated.put(old.getJSONObject(i));
            context.getSharedPreferences(PREFS, 0).edit().putString(KEY, updated.toString()).apply();
        } catch (Exception ignored) { }
    }

    static List<Record> load(Context context) {
        List<Record> records = new ArrayList<>();
        try {
            JSONArray data = new JSONArray(context.getSharedPreferences(PREFS, 0).getString(KEY, "[]"));
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.getJSONObject(i); Record record = new Record();
                record.timestamp = item.optLong("timestamp");
                record.id = item.optString("id", "");
                record.plants = item.optString("plants", "—");
                record.coverage = item.optString("coverage", "—");
                record.imageUri = item.optString("imageUri", "");
                record.lot = item.optString("lot", "");
                record.durationSeconds = item.optLong("durationSeconds", 0);
                record.distanceMeters = item.optDouble("distanceMeters", 0);
                record.route = item.optString("route", "");
                record.samples = item.optString("samples", "");
                record.plantTracks = item.optString("plantTracks", "");
                record.uniquePlants = item.optInt("uniquePlants", 0);
                record.evidence = item.optString("evidence", "");
                record.reviews = item.optString("reviews", "");
                record.correctedPlants = item.optInt("correctedPlants", record.uniquePlants);
                record.modelVersion = item.optString("modelVersion", "seedling_segmenter_v1");
                record.syncStatus = item.optString("syncStatus", "local");
                record.latitude = item.optDouble("latitude", 0);
                record.longitude = item.optDouble("longitude", 0);
                records.add(record);
            }
        } catch (Exception ignored) { }
        return records;
    }

    private static JSONObject toJson(Record record) throws Exception {
        JSONObject item = new JSONObject();
        item.put("timestamp", record.timestamp);
        item.put("id", record.id == null ? "" : record.id);
        item.put("plants", record.plants);
        item.put("coverage", record.coverage);
        item.put("imageUri", record.imageUri);
        item.put("lot", record.lot == null ? "" : record.lot);
        item.put("durationSeconds", record.durationSeconds);
        item.put("distanceMeters", record.distanceMeters);
        item.put("route", record.route == null ? "" : record.route);
        item.put("samples", record.samples == null ? "" : record.samples);
        item.put("plantTracks", record.plantTracks == null ? "" : record.plantTracks);
        item.put("uniquePlants", record.uniquePlants);
        item.put("evidence", record.evidence == null ? "" : record.evidence);
        item.put("reviews", record.reviews == null ? "" : record.reviews);
        item.put("correctedPlants", record.correctedPlants);
        item.put("modelVersion", record.modelVersion == null ? "seedling_segmenter_v1" : record.modelVersion);
        item.put("syncStatus", record.syncStatus == null ? "local" : record.syncStatus);
        item.put("latitude", record.latitude);
        item.put("longitude", record.longitude);
        return item;
    }

    static void saveReviews(Context context,String recordId,String reviews,int correctedPlants){try{JSONArray data=new JSONArray(context.getSharedPreferences(PREFS,0).getString(KEY,"[]"));for(int i=0;i<data.length();i++){JSONObject item=data.getJSONObject(i);if(recordId.equals(item.optString("id"))){item.put("reviews",reviews);item.put("correctedPlants",correctedPlants);item.put("syncStatus","local");break;}}context.getSharedPreferences(PREFS,0).edit().putString(KEY,data.toString()).apply();}catch(Exception ignored){}}

    static void markExportSynced(Context context,String exported){try{JSONArray sent=new JSONObject(exported).getJSONArray("analyses");java.util.HashSet<String> ids=new java.util.HashSet<>();for(int i=0;i<sent.length();i++)ids.add(sent.getJSONObject(i).optString("id"));JSONArray data=new JSONArray(context.getSharedPreferences(PREFS,0).getString(KEY,"[]"));for(int i=0;i<data.length();i++){JSONObject item=data.getJSONObject(i);if(ids.contains(item.optString("id")))item.put("syncStatus","synced");}context.getSharedPreferences(PREFS,0).edit().putString(KEY,data.toString()).apply();}catch(Exception ignored){}}

    static boolean delete(Context context,String recordId,long timestamp){try{JSONArray data=new JSONArray(context.getSharedPreferences(PREFS,0).getString(KEY,"[]"));JSONArray kept=new JSONArray();boolean removed=false;for(int i=0;i<data.length();i++){JSONObject item=data.getJSONObject(i);boolean matches=recordId!=null&&!recordId.isEmpty()?recordId.equals(item.optString("id")):timestamp==item.optLong("timestamp");if(!removed&&matches){removed=true;deleteEvidence(item.optString("evidence",""));String uri=item.optString("imageUri","");if(!uri.isEmpty())try{context.getContentResolver().delete(android.net.Uri.parse(uri),null,null);}catch(Exception ignored){}continue;}kept.put(item);}if(removed)context.getSharedPreferences(PREFS,0).edit().putString(KEY,kept.toString()).apply();return removed;}catch(Exception ignored){return false;}}
    static void clearAll(Context context){for(Record record:load(context)){deleteEvidence(record.evidence);if(record.imageUri!=null&&!record.imageUri.isEmpty())try{context.getContentResolver().delete(android.net.Uri.parse(record.imageUri),null,null);}catch(Exception ignored){}}context.getSharedPreferences(PREFS,0).edit().clear().apply();}
    private static void deleteEvidence(String raw){try{JSONArray data=new JSONArray(raw==null?"[]":raw);for(int i=0;i<data.length();i++){String path=data.getJSONObject(i).optString("path","");if(!path.isEmpty()){java.io.File file=new java.io.File(path);if(file.isFile())file.delete();}}}catch(Exception ignored){}}
}

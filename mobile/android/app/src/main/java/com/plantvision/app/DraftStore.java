package com.plantvision.app;

import android.content.Context;
import org.json.JSONObject;

final class DraftStore {
    private static final String PREFS="plantvision_draft", KEY="active";
    static void save(Context c,String id,String lot,long duration,double distance,String route,String samples,String plantTracks,String evidence){try{JSONObject d=new JSONObject();d.put("id",id);d.put("lot",lot);d.put("duration",duration);d.put("distance",distance);d.put("route",route);d.put("samples",samples);d.put("plantTracks",plantTracks);d.put("evidence",evidence);d.put("updatedAt",System.currentTimeMillis());c.getSharedPreferences(PREFS,0).edit().putString(KEY,d.toString()).apply();}catch(Exception ignored){}}
    static JSONObject load(Context c){try{String raw=c.getSharedPreferences(PREFS,0).getString(KEY,"");return raw.isEmpty()?null:new JSONObject(raw);}catch(Exception ignored){return null;}}
    static boolean exists(Context c){return load(c)!=null;}
    static void clear(Context c){c.getSharedPreferences(PREFS,0).edit().remove(KEY).apply();}
}

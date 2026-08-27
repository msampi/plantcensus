package com.plantvision.app;

import android.content.Context;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class SyncClient {
    interface Callback { void complete(boolean success,String message); }
    private static final String PREFS="sowmetry_sync", TOKEN="device_token";
    private static final String ENDPOINT="https://sowmetry.ironmesh.com.ar/api/v1/sync/walks";
    private static final ExecutorService EXECUTOR=Executors.newSingleThreadExecutor();

    static boolean isLinked(Context context){return !token(context).isEmpty();}
    static String token(Context context){return context.getSharedPreferences(PREFS,0).getString(TOKEN,"");}
    static void saveToken(Context context,String value){context.getSharedPreferences(PREFS,0).edit().putString(TOKEN,value.trim()).apply();}
    static void unlink(Context context){context.getSharedPreferences(PREFS,0).edit().remove(TOKEN).apply();}

    static void sync(Context context,Callback callback){
        String saved=token(context);if(saved.isEmpty()){callback.complete(false,"Primero vinculá este dispositivo");return;}
        String payload=AnalysisStore.exportJson(context);
        EXECUTOR.execute(()->{HttpURLConnection connection=null;try{
            connection=(HttpURLConnection)new URL(ENDPOINT).openConnection();connection.setRequestMethod("POST");connection.setConnectTimeout(15000);connection.setReadTimeout(30000);connection.setDoOutput(true);connection.setRequestProperty("Authorization","Bearer "+saved);connection.setRequestProperty("Content-Type","application/json; charset=utf-8");
            try(OutputStream output=connection.getOutputStream()){output.write(payload.getBytes(StandardCharsets.UTF_8));}
            int status=connection.getResponseCode();InputStream stream=status>=200&&status<300?connection.getInputStream():connection.getErrorStream();String body=read(stream);if(status>=200&&status<300){JSONObject result=new JSONObject(body);AnalysisStore.markExportSynced(context,payload);callback.complete(true,"Sincronizados: "+result.optInt("received",0)+" recorridos");}else callback.complete(false,status==401?"El código de vinculación no es válido":"No se pudo sincronizar ("+status+")");
        }catch(Exception error){callback.complete(false,"Sin conexión. Los datos siguen guardados en el teléfono.");}finally{if(connection!=null)connection.disconnect();}});
    }
    private static String read(InputStream stream)throws Exception{if(stream==null)return "";StringBuilder value=new StringBuilder();try(BufferedReader reader=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))){String line;while((line=reader.readLine())!=null)value.append(line);}return value.toString();}
}

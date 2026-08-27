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
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class SyncClient {
    interface Callback { void complete(boolean success,String message); }
    private static final String PREFS="sowmetry_sync", TOKEN="device_token", EXPIRES="access_expires", PLAN="access_plan", PENDING="pending_activation", AUTH_MODE="auth_mode";
    private static final String ENDPOINT="https://sowmetry.ironmesh.com.ar/api/v1/sync/walks";
    private static final String ACCESS_ENDPOINT="https://sowmetry.ironmesh.com.ar/api/v1/device/access";
    private static final String START_ENDPOINT="https://sowmetry.ironmesh.com.ar/api/v1/activation/start";
    private static final String STATUS_ENDPOINT="https://sowmetry.ironmesh.com.ar/api/v1/activation/status";
    private static final ExecutorService EXECUTOR=Executors.newSingleThreadExecutor();

    static boolean isLinked(Context context){return !token(context).isEmpty();}
    static boolean isGoogleLinked(Context context){return "google".equals(context.getSharedPreferences(PREFS,0).getString(AUTH_MODE,""));}
    static boolean hasValidAccess(Context context){return isGoogleLinked(context)&&isLinked(context)&&context.getSharedPreferences(PREFS,0).getLong(EXPIRES,0)>System.currentTimeMillis();}
    static long expiresAt(Context context){return context.getSharedPreferences(PREFS,0).getLong(EXPIRES,0);}
    static String plan(Context context){return context.getSharedPreferences(PREFS,0).getString(PLAN,"");}
    static boolean hasPendingActivation(Context context){return !context.getSharedPreferences(PREFS,0).getString(PENDING,"").isEmpty();}
    static String token(Context context){return context.getSharedPreferences(PREFS,0).getString(TOKEN,"");}
    static void saveToken(Context context,String value){context.getSharedPreferences(PREFS,0).edit().putString(TOKEN,value.trim()).apply();}
    static void unlink(Context context){context.getSharedPreferences(PREFS,0).edit().clear().apply();}

    static void beginGoogleActivation(Context context,Callback callback){EXECUTOR.execute(()->{HttpURLConnection connection=null;try{String secret="swm_"+UUID.randomUUID().toString().replace("-","")+UUID.randomUUID().toString().replace("-","");String requestId=UUID.randomUUID().toString();JSONObject input=new JSONObject();input.put("requestId",requestId);input.put("tokenHash",sha256(secret));input.put("deviceName",android.os.Build.MANUFACTURER+" "+android.os.Build.MODEL);connection=(HttpURLConnection)new URL(START_ENDPOINT).openConnection();connection.setRequestMethod("POST");connection.setConnectTimeout(15000);connection.setReadTimeout(20000);connection.setDoOutput(true);connection.setRequestProperty("Content-Type","application/json; charset=utf-8");try(OutputStream output=connection.getOutputStream()){output.write(input.toString().getBytes(StandardCharsets.UTF_8));}int status=connection.getResponseCode();String body=read(status>=200&&status<300?connection.getInputStream():connection.getErrorStream());if(status>=200&&status<300){context.getSharedPreferences(PREFS,0).edit().putString(PENDING,secret).apply();callback.complete(true,new JSONObject(body).getString("activationUrl"));}else callback.complete(false,"No se pudo iniciar el acceso con Google");}catch(Exception error){callback.complete(false,"Necesitás conexión para activar Sowmetry");}finally{if(connection!=null)connection.disconnect();}});}

    static void completeGoogleActivation(Context context,Callback callback){String secret=context.getSharedPreferences(PREFS,0).getString(PENDING,"");if(secret.isEmpty()){callback.complete(false,"No hay una activación pendiente");return;}EXECUTOR.execute(()->{HttpURLConnection connection=null;try{connection=(HttpURLConnection)new URL(STATUS_ENDPOINT).openConnection();connection.setRequestMethod("GET");connection.setConnectTimeout(12000);connection.setReadTimeout(15000);connection.setRequestProperty("Authorization","Bearer "+secret);int status=connection.getResponseCode();String body=read(status>=200&&status<300?connection.getInputStream():connection.getErrorStream());if(status==200){JSONObject result=new JSONObject(body);if("pending".equals(result.optString("state"))){callback.complete(false,"Terminá la confirmación en Google");return;}JSONObject access=result.getJSONObject("access");context.getSharedPreferences(PREFS,0).edit().putString(TOKEN,secret).putString(AUTH_MODE,"google").remove(PENDING).putLong(EXPIRES,access.getLong("expiresAt")).putString(PLAN,access.optString("planName","Explorador")).apply();callback.complete(access.optBoolean("enabled"),access.optBoolean("enabled")?"Cuenta vinculada automáticamente":"La cuenta necesita habilitación del administrador");}else callback.complete(false,status==410?"La solicitud venció. Intentá nuevamente":"No se pudo completar la activación");}catch(Exception error){callback.complete(false,"No se pudo verificar la activación");}finally{if(connection!=null)connection.disconnect();}});}

    static void activate(Context context,String candidate,Callback callback){
        if(!candidate.startsWith("swm_")){callback.complete(false,"El código no tiene un formato válido");return;}
        EXECUTOR.execute(()->{HttpURLConnection connection=null;try{connection=(HttpURLConnection)new URL(ACCESS_ENDPOINT).openConnection();connection.setRequestMethod("GET");connection.setConnectTimeout(15000);connection.setReadTimeout(20000);connection.setRequestProperty("Authorization","Bearer "+candidate);int status=connection.getResponseCode();InputStream stream=status>=200&&status<300?connection.getInputStream():connection.getErrorStream();String body=read(stream);if(status>=200&&status<300){JSONObject access=new JSONObject(body).getJSONObject("access");context.getSharedPreferences(PREFS,0).edit().putString(TOKEN,candidate).putLong(EXPIRES,access.getLong("expiresAt")).putString(PLAN,access.optString("planName","Explorador")).apply();callback.complete(true,"Aplicación habilitada");}else callback.complete(false,status==403?"La cuenta está vencida o suspendida":"No se pudo validar la cuenta");}catch(Exception error){callback.complete(false,"La primera activación necesita conexión a internet");}finally{if(connection!=null)connection.disconnect();}});
    }

    static void sync(Context context,Callback callback){
        String saved=token(context);if(saved.isEmpty()){callback.complete(false,"Primero vinculá este dispositivo");return;}
        String payload=AnalysisStore.exportJson(context);
        EXECUTOR.execute(()->{HttpURLConnection connection=null;try{
            connection=(HttpURLConnection)new URL(ENDPOINT).openConnection();connection.setRequestMethod("POST");connection.setConnectTimeout(15000);connection.setReadTimeout(30000);connection.setDoOutput(true);connection.setRequestProperty("Authorization","Bearer "+saved);connection.setRequestProperty("Content-Type","application/json; charset=utf-8");
            try(OutputStream output=connection.getOutputStream()){output.write(payload.getBytes(StandardCharsets.UTF_8));}
            int status=connection.getResponseCode();InputStream stream=status>=200&&status<300?connection.getInputStream():connection.getErrorStream();String body=read(stream);if(status>=200&&status<300){JSONObject result=new JSONObject(body);JSONObject access=result.getJSONObject("access");context.getSharedPreferences(PREFS,0).edit().putLong(EXPIRES,access.getLong("expiresAt")).putString(PLAN,access.optString("planName",plan(context))).apply();AnalysisStore.markExportSynced(context,payload);callback.complete(true,"Sincronizados: "+result.optInt("received",0)+" recorridos");}else callback.complete(false,status==403?"La habilitación venció. Conectate para renovarla":(status==401?"El código de vinculación no es válido":"No se pudo sincronizar ("+status+")"));
        }catch(Exception error){callback.complete(false,"Sin conexión. Los datos siguen guardados en el teléfono.");}finally{if(connection!=null)connection.disconnect();}});
    }
    private static String read(InputStream stream)throws Exception{if(stream==null)return "";StringBuilder value=new StringBuilder();try(BufferedReader reader=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))){String line;while((line=reader.readLine())!=null)value.append(line);}return value.toString();}
    private static String sha256(String value)throws Exception{byte[] digest=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));StringBuilder hex=new StringBuilder();for(byte item:digest)hex.append(String.format(java.util.Locale.US,"%02x",item));return hex.toString();}
}

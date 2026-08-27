package com.plantvision.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.Manifest;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.io.OutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.URL;

public class HomeActivity extends Activity {
    private static final int HOME=0, LOTS=1, HISTORY=2, SETTINGS=3;
    private static final int GREEN=Color.rgb(62,145,35), TEXT=Color.rgb(24,34,39), MUTED=Color.rgb(102,116,123);
    private LinearLayout root, page, bottom;
    private TextView gpsLabel;
    private ImageView profileImage;
    private TextView profileInitial;
    private boolean profileLoading;
    private int selected=HOME;
    private static final int CREATE_EXPORT=701, CREATE_DIAGNOSTIC_EXPORT=702;
    private final List<ImageView> navIcons=new ArrayList<>();
    private final List<TextView> navLabels=new ArrayList<>();
    private int dp(float value){return Math.round(value*getResources().getDisplayMetrics().density);}

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.WHITE); getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Color.rgb(246,248,246));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            int top,bottomInset;
            if(android.os.Build.VERSION.SDK_INT>=30){android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars());top=bars.top;bottomInset=bars.bottom;}
            else{top=insets.getSystemWindowInsetTop();bottomInset=insets.getSystemWindowInsetBottom();}
            root.setPadding(0,top,0,bottomInset);return insets;
        });
        root.addView(buildTopBar(),new LinearLayout.LayoutParams(-1,dp(64)));
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);page.setPadding(dp(20),dp(18),dp(20),dp(28));scroll.addView(page);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        bottom=buildBottomBar();root.addView(bottom,new LinearLayout.LayoutParams(-1,dp(78)));
        setContentView(root);render();
    }

    @Override protected void onResume(){super.onResume();updateGpsLabel();if(SyncClient.hasPendingActivation(this)&&!SyncClient.hasValidAccess(this))SyncClient.completeGoogleActivation(this,(success,message)->runOnUiThread(()->{if(success)Toast.makeText(this,message,Toast.LENGTH_SHORT).show();render();}));render();}

    private View buildTopBar(){
        LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);bar.setPadding(dp(10),0,dp(14),0);bar.setBackgroundColor(Color.WHITE);
        ImageButton menu=iconButton(com.plantvision.app.R.drawable.ic_menu,Color.TRANSPARENT);menu.setOnClickListener(v->showMenu());bar.addView(menu,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout brand=new LinearLayout(this);brand.setOrientation(LinearLayout.VERTICAL);TextView title=text("Sowmetry",22,TEXT,true);brand.addView(title);brand.addView(text("AGRICULTURA INTELIGENTE",9,GREEN,true));bar.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        gpsLabel=text("GPS —",11,MUTED,true);bar.addView(gpsLabel,new LinearLayout.LayoutParams(dp(68),-2));
        View user=profileButton();LinearLayout.LayoutParams up=new LinearLayout.LayoutParams(dp(42),dp(42));up.setMargins(dp(8),0,0,0);bar.addView(user,up);
        return bar;
    }

    private void updateGpsLabel(){if(gpsLabel==null)return;int state=0;try{if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED||checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED){LocationManager manager=(LocationManager)getSystemService(LOCATION_SERVICE);boolean enabled=manager.isProviderEnabled(LocationManager.GPS_PROVIDER)||manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER);if(enabled){Location location=manager.getLastKnownLocation(LocationManager.GPS_PROVIDER);if(location==null)location=manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);state=location!=null&&System.currentTimeMillis()-location.getTime()<120000?2:1;}}}catch(Exception ignored){}gpsLabel.setText(state==2?"● GPS":(state==1?"● BUSCA":"○ SIN GPS"));gpsLabel.setTextColor(state==2?GREEN:(state==1?Color.rgb(220,145,20):MUTED));}

    private LinearLayout buildBottomBar(){
        LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER);bar.setPadding(dp(5),dp(5),dp(5),dp(4));bar.setBackgroundColor(Color.WHITE);navIcons.clear();navLabels.clear();
        bar.addView(navItem("Inicio",R.drawable.ic_home,HOME),new LinearLayout.LayoutParams(0,-1,1));
        bar.addView(navItem("Lotes",R.drawable.ic_field,LOTS),new LinearLayout.LayoutParams(0,-1,1));
        bar.addView(scanItem(),new LinearLayout.LayoutParams(0,-1,1.16f));
        bar.addView(navItem("Historial",R.drawable.ic_history,HISTORY),new LinearLayout.LayoutParams(0,-1,1));
        bar.addView(navItem("Ajustes",R.drawable.ic_settings,SETTINGS),new LinearLayout.LayoutParams(0,-1,1));
        return bar;
    }

    private View navItem(String label,int icon,int tab){
        LinearLayout item=new LinearLayout(this);item.setOrientation(LinearLayout.VERTICAL);item.setGravity(Gravity.CENTER);item.setOnClickListener(v->select(tab));
        ImageView image=new ImageView(this);image.setImageResource(icon);image.setColorFilter(MUTED);item.addView(image,new LinearLayout.LayoutParams(dp(26),dp(26)));
        TextView text=text(label,11,MUTED,false);text.setGravity(Gravity.CENTER);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(22));lp.setMargins(0,dp(2),0,0);item.addView(text,lp);
        while(navIcons.size()<=tab){navIcons.add(null);navLabels.add(null);}navIcons.set(tab,image);navLabels.set(tab,text);return item;
    }

    private View scanItem(){
        LinearLayout item=new LinearLayout(this);item.setOrientation(LinearLayout.VERTICAL);item.setGravity(Gravity.CENTER);item.setOnClickListener(v->startWalk());
        ImageView circle=new ImageView(this);circle.setImageResource(R.drawable.ic_camera);circle.setPadding(dp(14),dp(14),dp(14),dp(14));circle.setBackground(round(GREEN,dp(29)));item.addView(circle,new LinearLayout.LayoutParams(dp(58),dp(58)));
        TextView label=text("Analizar",11,GREEN,true);label.setGravity(Gravity.CENTER);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(18));lp.setMargins(0,-dp(2),0,0);item.addView(label,lp);return item;
    }

    private void select(int tab){selected=tab;render();}

    private void updateNavigation(){
        for(int i=0;i<navIcons.size();i++)if(navIcons.get(i)!=null){int color=i==selected?GREEN:MUTED;navIcons.get(i).setColorFilter(color);navLabels.get(i).setTextColor(color);navLabels.get(i).setTypeface(Typeface.DEFAULT,i==selected?Typeface.BOLD:Typeface.NORMAL);}
    }

    private void render(){
        if(page==null)return;updateProfileAvatar();page.removeAllViews();if(!SyncClient.hasValidAccess(this)){bottom.setVisibility(View.GONE);renderActivation();return;}page.setGravity(Gravity.NO_GRAVITY);bottom.setVisibility(View.VISIBLE);updateNavigation();
        if(selected==HOME)renderHome();else if(selected==LOTS)renderLots();else if(selected==HISTORY)renderHistory();else renderSettings();
    }

    private void renderActivation(){page.setGravity(Gravity.CENTER_HORIZONTAL);page.addView(text("Ingresá a Sowmetry",29,TEXT,true),bottomMargin(dp(10)));TextView explanation=text("Elegí tu cuenta de Google. Si es tu primera vez, Sowmetry creará automáticamente tu cuenta y vinculará este teléfono.",15,MUTED,false);explanation.setGravity(Gravity.CENTER);page.addView(explanation,bottomMargin(dp(22)));Button google=button(SyncClient.hasPendingActivation(this)?"CONTINUAR ACTIVACIÓN":"CONTINUAR CON GOOGLE",Color.rgb(37,118,76));google.setOnClickListener(v->{google.setEnabled(false);google.setText("CONECTANDO…");if(SyncClient.hasPendingActivation(this))SyncClient.completeGoogleActivation(this,(success,message)->runOnUiThread(()->{if(success){Toast.makeText(this,message,Toast.LENGTH_SHORT).show();render();}else{google.setEnabled(true);google.setText("CONTINUAR ACTIVACIÓN");Toast.makeText(this,message,Toast.LENGTH_LONG).show();}}));else SyncClient.beginGoogleActivation(this,(success,message)->runOnUiThread(()->{google.setEnabled(true);google.setText("CONTINUAR CON GOOGLE");if(success)startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(message)));else Toast.makeText(this,message,Toast.LENGTH_LONG).show();}));});page.addView(google,new LinearLayout.LayoutParams(-1,dp(54)));if(SyncClient.isGoogleLinked(this)){Button refresh=button("REVISAR HABILITACIÓN",GREEN);refresh.setOnClickListener(v->SyncClient.activate(this,SyncClient.token(this),(success,message)->runOnUiThread(()->{Toast.makeText(this,message,Toast.LENGTH_LONG).show();render();})));LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,dp(50));rp.setMargins(0,dp(10),0,0);page.addView(refresh,rp);}page.addView(text("La primera activación requiere internet. Después podrás trabajar sin conexión hasta el vencimiento de tu plan.",12,MUTED,false),bottomMargin(dp(10)));page.addView(text("Sowmetry, desarrollado por IronMesh",12,GREEN,true));}

    private void renderHome(){
        page.addView(text("Buen día",14,MUTED,false));page.addView(text("¿Qué vamos a revisar?",27,TEXT,true),bottomMargin(dp(22)));
        String active=getPreferences(0).getString("active_lot","");
        LinearLayout lot=card(Color.WHITE);LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView location=new ImageView(this);location.setImageResource(R.drawable.ic_location);row.addView(location,new LinearLayout.LayoutParams(dp(26),dp(26)));
        LinearLayout info=new LinearLayout(this);info.setOrientation(LinearLayout.VERTICAL);LinearLayout.LayoutParams infoLp=new LinearLayout.LayoutParams(0,-2,1);infoLp.setMargins(dp(12),0,0,0);row.addView(info,infoLp);
        info.addView(text("LOTE ACTIVO",10,MUTED,true));info.addView(text(active.isEmpty()?"Sin lote seleccionado":active,18,TEXT,true));
        TextView arrow=text("›",30,GREEN,false);row.addView(arrow);lot.addView(row);lot.setOnClickListener(v->select(LOTS));page.addView(lot,bottomMargin(dp(18)));
        org.json.JSONObject draft=DraftStore.load(this);if(draft!=null){LinearLayout pending=card(Color.rgb(255,247,222));pending.addView(text("RECORRIDO PENDIENTE",10,Color.rgb(155,104,12),true));pending.addView(text(draft.optString("lot","Lote")+" • "+formatDuration(draft.optLong("duration",0)),18,TEXT,true));LinearLayout actions=new LinearLayout(this);Button resume=button("CONTINUAR",GREEN);resume.setOnClickListener(v->{Intent intent=new Intent(this,MainActivity.class);intent.putExtra("walk_mode",true);intent.putExtra("resume_draft",true);intent.putExtra("lot",draft.optString("lot",""));startActivity(intent);});actions.addView(resume,new LinearLayout.LayoutParams(0,dp(48),1));Button discard=button("DESCARTAR",Color.rgb(115,123,126));discard.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("Descartar recorrido").setMessage("Se eliminará solamente el borrador pendiente.").setPositiveButton("DESCARTAR",(d,w)->{DraftStore.clear(this);render();}).setNegativeButton("CANCELAR",null).show());LinearLayout.LayoutParams dl=new LinearLayout.LayoutParams(0,dp(48),1);dl.setMargins(dp(8),0,0,0);actions.addView(discard,dl);LinearLayout.LayoutParams al=new LinearLayout.LayoutParams(-1,-2);al.setMargins(0,dp(12),0,0);pending.addView(actions,al);page.addView(pending,bottomMargin(dp(18)));}

        List<AnalysisStore.Record> records=AnalysisStore.load(this);AnalysisStore.Record last=records.isEmpty()?null:records.get(0);
        TextView summary=text("Resumen reciente",20,TEXT,true);page.addView(summary,bottomMargin(dp(10)));
        LinearLayout metrics=new LinearLayout(this);metrics.setOrientation(LinearLayout.HORIZONTAL);
        metrics.addView(metric("Plantines",last==null?"—":last.plants,GREEN),new LinearLayout.LayoutParams(0,dp(104),1));
        LinearLayout.LayoutParams second=new LinearLayout.LayoutParams(0,dp(104),1);second.setMargins(dp(10),0,0,0);metrics.addView(metric("Cobertura",last==null?"—":last.coverage,Color.rgb(37,118,76)),second);page.addView(metrics,bottomMargin(dp(22)));

        LinearLayout action=card(Color.rgb(28,52,37));action.addView(text("RECORRIDO DE CAMPO",10,Color.rgb(137,213,105),true));action.addView(text("Medí mientras caminás el lote",21,Color.WHITE,true));action.addView(text("Registra tiempo, GPS y resultados sin conexión.",14,Color.rgb(203,218,207),false));
        Button begin=button("INICIAR RECORRIDO",GREEN);begin.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_camera,0,0,0);begin.setCompoundDrawablePadding(dp(9));begin.setOnClickListener(v->startWalk());LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(-1,dp(54));bp.setMargins(0,dp(18),0,0);action.addView(begin,bp);page.addView(action,bottomMargin(dp(22)));

        LinearLayout heading=new LinearLayout(this);heading.setGravity(Gravity.CENTER_VERTICAL);heading.addView(text("Último análisis",20,TEXT,true),new LinearLayout.LayoutParams(0,-2,1));TextView viewAll=text("Ver historial",13,GREEN,true);viewAll.setOnClickListener(v->select(HISTORY));heading.addView(viewAll);page.addView(heading,bottomMargin(dp(10)));
        if(last==null)page.addView(emptyCard("Todavía no hay resultados","Guardá un análisis y aparecerá en esta sección."));else page.addView(recordCard(last));
    }

    private void renderLots(){
        page.addView(text("Lotes",29,TEXT,true));page.addView(text("Organizá los análisis por campo o parcela.",15,MUTED,false),bottomMargin(dp(20)));
        Set<String> lots=new HashSet<>(getPreferences(0).getStringSet("lots",new HashSet<>()));String active=getPreferences(0).getString("active_lot","");
        if(lots.isEmpty())page.addView(emptyCard("Creá tu primer lote","Después podrás agrupar recorridas, ubicaciones y resultados."),bottomMargin(dp(16)));
        for(String name:lots){LinearLayout card=card(Color.WHITE);card.addView(text(name,18,TEXT,true));String meta=getPreferences(0).getString("lot_meta_"+name.hashCode(),"");if(!meta.isEmpty())card.addView(text(meta,13,MUTED,false));card.addView(text(name.equals(active)?"● Lote activo • Mantener pulsado para editar":"Tocar para seleccionar • Mantener pulsado para editar",12,name.equals(active)?GREEN:MUTED,false));card.setOnClickListener(v->{getPreferences(0).edit().putString("active_lot",name).apply();render();});card.setOnLongClickListener(v->{editLot(name);return true;});page.addView(card,bottomMargin(dp(10)));}
        Button add=button("+  CREAR LOTE",GREEN);add.setOnClickListener(v->createLot());page.addView(add,new LinearLayout.LayoutParams(-1,dp(54)));
    }

    private void renderHistory(){
        page.addView(text("Historial",29,TEXT,true));List<AnalysisStore.Record> records=AnalysisStore.load(this);page.addView(text(records.size()+" análisis guardados en este dispositivo",15,MUTED,false),bottomMargin(dp(20)));
        if(records.isEmpty()){page.addView(emptyCard("Sin análisis guardados","Iniciá un análisis y usá Guardar para conservarlo."));return;}
        for(AnalysisStore.Record record:records)page.addView(recordCard(record),bottomMargin(dp(10)));
    }

    private void renderSettings(){
        page.addView(text("Ajustes",29,TEXT,true));page.addView(text("Modelo, funcionamiento y aplicación.",15,MUTED,false),bottomMargin(dp(20)));
        LinearLayout model=card(Color.WHITE);model.addView(text("MODELO ACTIVO",10,MUTED,true));model.addView(text("Plantines de acelga",19,TEXT,true));model.addView(text("Experimental • ONNX • 320 × 320",14,GREEN,true));model.addView(text("Detecta vegetación similar al almácigo usado para entrenamiento. No identifica especies botánicamente.",14,MUTED,false));page.addView(model,bottomMargin(dp(12)));
        LinearLayout processing=card(Color.WHITE);processing.addView(text("PROCESAMIENTO",10,MUTED,true));processing.addView(text("Local y sin conexión",18,TEXT,true));processing.addView(text("Las imágenes no salen del dispositivo.",14,MUTED,false));page.addView(processing,bottomMargin(dp(12)));
        boolean linked=SyncClient.isLinked(this);LinearLayout cloud=card(Color.WHITE);cloud.addView(text("CUENTA Y SINCRONIZACIÓN",10,MUTED,true));cloud.addView(text(linked?"Plan "+SyncClient.plan(this):"Sin vincular",18,TEXT,true));String expiry=linked?new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm",java.util.Locale.getDefault()).format(new java.util.Date(SyncClient.expiresAt(this))):"";cloud.addView(text(linked?"Habilitado hasta "+expiry:"Ingresá con Google para vincular este teléfono.",14,linked?GREEN:MUTED,false));Button link=button("CAMBIAR CUENTA DE GOOGLE",Color.rgb(37,118,76));link.setOnClickListener(v->confirmChangeAccount());LinearLayout.LayoutParams linkParams=new LinearLayout.LayoutParams(-1,dp(48));linkParams.setMargins(0,dp(12),0,0);cloud.addView(link,linkParams);if(linked){Button sync=button("SINCRONIZAR Y RENOVAR",GREEN);sync.setOnClickListener(v->syncNow(sync));LinearLayout.LayoutParams syncParams=new LinearLayout.LayoutParams(-1,dp(48));syncParams.setMargins(0,dp(8),0,0);cloud.addView(sync,syncParams);}page.addView(cloud,bottomMargin(dp(12)));
        boolean diagnosticEnabled=DiagnosticRecorder.isEnabled(this);File diagnostic=DiagnosticRecorder.latestPackage(this);
        LinearLayout diagnostics=card(Color.WHITE);diagnostics.addView(text("PRUEBAS DE CAMPO",10,MUTED,true));diagnostics.addView(text("Modo diagnóstico",18,TEXT,true));diagnostics.addView(text(diagnosticEnabled?"Activo • guarda fotogramas y datos durante el próximo recorrido":"Desactivado • no guarda datos adicionales",14,diagnosticEnabled?Color.rgb(202,126,20):MUTED,false));
        Button toggle=button(diagnosticEnabled?"DESACTIVAR":"ACTIVAR PARA PRUEBAS",diagnosticEnabled?Color.rgb(115,123,126):GREEN);toggle.setOnClickListener(v->{getSharedPreferences(DiagnosticRecorder.PREFS,0).edit().putBoolean(DiagnosticRecorder.ENABLED,!diagnosticEnabled).apply();render();});LinearLayout.LayoutParams toggleParams=new LinearLayout.LayoutParams(-1,dp(48));toggleParams.setMargins(0,dp(12),0,0);diagnostics.addView(toggle,toggleParams);
        if(diagnostic!=null){Button export=button("EXPORTAR ÚLTIMO DIAGNÓSTICO",Color.rgb(37,118,76));export.setOnClickListener(v->exportDiagnostic());LinearLayout.LayoutParams exportParams=new LinearLayout.LayoutParams(-1,dp(48));exportParams.setMargins(0,dp(8),0,0);diagnostics.addView(export,exportParams);}page.addView(diagnostics,bottomMargin(dp(12)));
        LinearLayout version=card(Color.WHITE);version.addView(text("APLICACIÓN",10,MUTED,true));version.addView(text("Sowmetry 1.16.0",18,TEXT,true));version.addView(text("Ingreso con Google • Trabajo local sin conexión",14,MUTED,false));TextView maker=text("Sowmetry, desarrollado por IronMesh",12,GREEN,true);LinearLayout.LayoutParams makerParams=new LinearLayout.LayoutParams(-1,-2);makerParams.setMargins(0,dp(12),0,0);version.addView(maker,makerParams);page.addView(version);
    }

    private LinearLayout metric(String label,String value,int color){LinearLayout card=card(Color.WHITE);card.setGravity(Gravity.CENTER_VERTICAL);card.addView(text(label,13,MUTED,false));card.addView(text(value,30,color,true));return card;}
    private LinearLayout emptyCard(String title,String message){LinearLayout card=card(Color.WHITE);card.setGravity(Gravity.CENTER);TextView t=text(title,17,TEXT,true);t.setGravity(Gravity.CENTER);card.addView(t);TextView m=text(message,14,MUTED,false);m.setGravity(Gravity.CENTER);card.addView(m);return card;}
    private LinearLayout recordCard(AnalysisStore.Record record){LinearLayout card=card(Color.WHITE);card.setOnClickListener(v->showRecord(record));card.setOnLongClickListener(v->{confirmDeleteRecord(record);return true;});LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);LinearLayout info=new LinearLayout(this);info.setOrientation(LinearLayout.VERTICAL);info.addView(text(record.dateText()+(record.lot==null||record.lot.isEmpty()?"":"  •  "+record.lot),13,MUTED,false));String count=record.uniquePlants>0?record.uniquePlants+" únicas":record.plants+" visibles";if(record.reviews!=null&&!record.reviews.isEmpty()&&!record.reviews.equals("{}"))count=record.correctedPlants+" corregidas • "+record.uniquePlants+" brutas";info.addView(text(count+"  •  "+record.coverage+" cobertura",17,TEXT,true));String status=record.durationSeconds>0?"Recorrido "+formatDuration(record.durationSeconds)+"  •  "+String.format(java.util.Locale.getDefault(),"%.2f km",record.distanceMeters/1000):(record.latitude==0?"Sin ubicación":"● GPS guardado");info.addView(text(status,12,record.latitude==0?MUTED:GREEN,false));info.addView(text("synced".equals(record.syncStatus)?"✓ Sincronizado":"Guardado en el teléfono",11,"synced".equals(record.syncStatus)?GREEN:MUTED,true));info.addView(text("Mantener pulsado para eliminar",10,MUTED,false));row.addView(info,new LinearLayout.LayoutParams(0,-2,1));row.addView(text("›",30,GREEN,false));card.addView(row);return card;}

    private void showLinkDialog(){EditText input=new EditText(this);input.setHint("Código swm_…");input.setSingleLine(true);input.setText(SyncClient.token(this));int padding=dp(20);FrameLayout frame=new FrameLayout(this);frame.setPadding(padding,0,padding,0);frame.addView(input,new FrameLayout.LayoutParams(-1,-2));AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle("Vincular dispositivo").setMessage("La validación necesita conexión a internet.").setView(frame).setPositiveButton("VALIDAR",(d,w)->SyncClient.activate(this,input.getText().toString().trim(),(success,message)->runOnUiThread(()->{Toast.makeText(this,message,success?Toast.LENGTH_SHORT:Toast.LENGTH_LONG).show();render();}))).setNegativeButton("CANCELAR",null);if(SyncClient.isLinked(this))builder.setNeutralButton("DESVINCULAR",(d,w)->{SyncClient.unlink(this);render();});builder.show();}
    private void syncNow(Button button){button.setEnabled(false);button.setText("SINCRONIZANDO…");SyncClient.sync(this,(success,message)->runOnUiThread(()->{Toast.makeText(this,message,success?Toast.LENGTH_SHORT:Toast.LENGTH_LONG).show();render();}));}

    private void confirmDeleteRecord(AnalysisStore.Record record){new AlertDialog.Builder(this).setTitle("Eliminar recorrido").setMessage("Se eliminarán el registro, la fotografía y sus evidencias. Esta acción no se puede deshacer.").setPositiveButton("ELIMINAR DEFINITIVAMENTE",(d,w)->{if(AnalysisStore.delete(this,record.id,record.timestamp)){Toast.makeText(this,"Recorrido eliminado",Toast.LENGTH_SHORT).show();render();}else Toast.makeText(this,"No se pudo eliminar",Toast.LENGTH_LONG).show();}).setNegativeButton("CANCELAR",null).show();}

    private void startWalk(){if(!SyncClient.hasValidAccess(this)){render();Toast.makeText(this,"La cuenta debe estar habilitada para iniciar recorridos",Toast.LENGTH_LONG).show();return;}String active=getPreferences(0).getString("active_lot","");if(active.isEmpty()){new AlertDialog.Builder(this).setTitle("Seleccioná un lote").setMessage("Todo recorrido debe quedar asociado a un lote para poder comparar resultados.").setPositiveButton("IR A LOTES",(d,w)->select(LOTS)).setNegativeButton("CANCELAR",null).show();return;}new AlertDialog.Builder(this).setTitle("Iniciar recorrido").setMessage(active+"\n\n• GPS y tiempo activos\n• Análisis local sin conexión\n• Podés finalizar cuando quieras").setPositiveButton("INICIAR",(d,w)->{Intent intent=new Intent(this,MainActivity.class);intent.putExtra("walk_mode",true);intent.putExtra("lot",active);startActivity(intent);}).setNegativeButton("CANCELAR",null).show();}
    private String formatDuration(long seconds){return String.format(java.util.Locale.getDefault(),"%02d:%02d",seconds/60,seconds%60);}

    private void createLot(){editLot(null);}
    private void editLot(String existing){ScrollView scroll=new ScrollView(this);LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(22),0,dp(22),dp(10));scroll.addView(form);String[] hints={"Nombre del lote","Establecimiento","Cultivo y variedad","Campaña","Superficie (ha)","Distancia entre surcos (cm)","Estado fenológico","Objetivo del monitoreo"};EditText[] fields=new EditText[hints.length];for(int i=0;i<hints.length;i++){fields[i]=new EditText(this);fields[i].setHint(hints[i]);fields[i].setSingleLine(true);form.addView(fields[i]);}if(existing!=null){fields[0].setText(existing);fields[0].setEnabled(false);String[] parts=getPreferences(0).getString("lot_meta_"+existing.hashCode(),"").split(" • ",-1);for(int i=1;i<fields.length&&i-1<parts.length;i++)fields[i].setText(parts[i-1]);}new AlertDialog.Builder(this).setTitle(existing==null?"Ficha agronómica":"Editar ficha agronómica").setView(scroll).setPositiveButton("GUARDAR",(d,w)->{String name=fields[0].getText().toString().trim();if(name.isEmpty())return;StringBuilder meta=new StringBuilder();for(int i=1;i<fields.length;i++){if(i>1)meta.append(" • ");meta.append(fields[i].getText().toString().trim());}Set<String> values=new HashSet<>(getPreferences(0).getStringSet("lots",new HashSet<>()));values.add(name);getPreferences(0).edit().putStringSet("lots",values).putString("active_lot",name).putString("lot_meta_"+name.hashCode(),meta.toString()).apply();render();}).setNegativeButton("CANCELAR",null).show();}
    private void showRecord(AnalysisStore.Record record){String location=record.latitude==0?"Sin ubicación":String.format(java.util.Locale.US,"%.5f, %.5f",record.latitude,record.longitude);String lot=record.lot==null||record.lot.isEmpty()?"Sin lote":record.lot;int sampleCount=0;try{sampleCount=new org.json.JSONArray(record.samples==null?"[]":record.samples).length();}catch(Exception ignored){}AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Resultado del análisis").setMessage(record.dateText()+"\nLote: "+lot+(record.durationSeconds>0?"\nDuración: "+formatDuration(record.durationSeconds)+"\nDistancia: "+String.format(java.util.Locale.getDefault(),"%.2f km",record.distanceMeters/1000)+"\nMuestras: "+sampleCount:"")+"\n\nPlantas únicas: "+record.uniquePlants+"\nConteo corregido: "+record.correctedPlants+"\nVisibles al finalizar: "+record.plants+"\nCobertura: "+record.coverage+"\nUbicación: "+location).setNegativeButton("CERRAR",null);if(record.uniquePlants>0)dialog.setNeutralButton("REVISAR IDs",(d,w)->{Intent review=new Intent(this,PlantReviewActivity.class);review.putExtra("recordId",record.id);review.putExtra("plantTracks",record.plantTracks);review.putExtra("evidence",record.evidence);review.putExtra("reviews",record.reviews);startActivity(review);});if(record.route!=null&&!record.route.equals("")&&!record.route.equals("[]"))dialog.setPositiveButton("VER MAPA",(d,w)->{Intent map=new Intent(this,TrackMapActivity.class);map.putExtra("route",record.route);map.putExtra("samples",record.samples);map.putExtra("lot",lot);map.putExtra("distance",record.distanceMeters);startActivity(map);});else dialog.setPositiveButton("VER FOTO",(d,w)->{if(record.imageUri==null||record.imageUri.isEmpty())return;try{startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(record.imageUri)));}catch(Exception ignored){}});dialog.show();}
    private void showMenu(){String[] items={"Modelos instalados","Exportar información","Exportar último diagnóstico","Ayuda","Acerca de Sowmetry"};new AlertDialog.Builder(this).setTitle("Sowmetry").setItems(items,(d,i)->{if(i==0)select(SETTINGS);else if(i==1)exportData();else if(i==2)exportDiagnostic();else if(i==3)new AlertDialog.Builder(this).setTitle("Ayuda").setMessage("Elegí un lote, iniciá el recorrido y finalizá para guardar.").setPositiveButton("OK",null).show();else showAbout();}).setNegativeButton("CERRAR",null).show();}
    private View profileButton(){FrameLayout holder=new FrameLayout(this);holder.setBackground(oval(Color.rgb(236,241,236)));profileInitial=text("U",18,GREEN,true);profileInitial.setGravity(Gravity.CENTER);holder.addView(profileInitial,new FrameLayout.LayoutParams(-1,-1));profileImage=new ImageView(this);profileImage.setScaleType(ImageView.ScaleType.CENTER_CROP);profileImage.setClipToOutline(true);profileImage.setBackground(oval(Color.TRANSPARENT));profileImage.setVisibility(View.GONE);holder.addView(profileImage,new FrameLayout.LayoutParams(-1,-1));holder.setOnClickListener(v->showUserMenu());return holder;}
    private void updateProfileAvatar(){if(profileInitial==null)return;String name=SyncClient.userName(this),email=SyncClient.userEmail(this);String source=!name.isEmpty()&&!"Usuario".equals(name)?name:email;profileInitial.setText(source.isEmpty()?"U":source.substring(0,1).toUpperCase(java.util.Locale.getDefault()));File cache=new File(getFilesDir(),"profile_avatar.jpg");if(cache.exists()){profileImage.setImageBitmap(BitmapFactory.decodeFile(cache.getAbsolutePath()));profileImage.setVisibility(View.VISIBLE);return;}String imageUrl=SyncClient.userImage(this);if(imageUrl.isEmpty()||profileLoading)return;profileLoading=true;new Thread(()->{try{java.net.URLConnection connection=new URL(imageUrl).openConnection();connection.setConnectTimeout(10000);connection.setReadTimeout(10000);try(java.io.InputStream input=connection.getInputStream();FileOutputStream output=new FileOutputStream(cache)){byte[] buffer=new byte[8192];int count;while((count=input.read(buffer))>0)output.write(buffer,0,count);}runOnUiThread(()->{profileLoading=false;updateProfileAvatar();});}catch(Exception ignored){profileLoading=false;}}).start();}
    private void showUserMenu(){String name=SyncClient.userName(this),email=SyncClient.userEmail(this);String expiry=SyncClient.isLinked(this)?new java.text.SimpleDateFormat("dd/MM/yyyy",java.util.Locale.getDefault()).format(new java.util.Date(SyncClient.expiresAt(this))):"Sin habilitación";String[] items={"Sincronizar ahora","Cambiar cuenta de Google","Acerca de Sowmetry"};new AlertDialog.Builder(this).setTitle(name).setMessage(email+"\nPlan "+SyncClient.plan(this)+" · hasta "+expiry).setItems(items,(d,i)->{if(i==0)SyncClient.sync(this,(success,message)->runOnUiThread(()->{Toast.makeText(this,message,Toast.LENGTH_LONG).show();render();}));else if(i==1)confirmChangeAccount();else showAbout();}).setNegativeButton("CERRAR",null).show();}
    private void confirmChangeAccount(){new AlertDialog.Builder(this).setTitle("Cambiar cuenta").setMessage("Los recorridos guardados permanecerán en este teléfono. Tendrás que ingresar nuevamente con Google.").setPositiveButton("CAMBIAR",(d,w)->{new File(getFilesDir(),"profile_avatar.jpg").delete();SyncClient.unlink(this);if(profileImage!=null)profileImage.setVisibility(View.GONE);render();}).setNegativeButton("CANCELAR",null).show();}
    private void exportData(){Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);intent.setType("application/json");intent.putExtra(Intent.EXTRA_TITLE,"Sowmetry_export.json");startActivityForResult(intent,CREATE_EXPORT);}
    private void exportDiagnostic(){File file=DiagnosticRecorder.latestPackage(this);if(file==null){Toast.makeText(this,"Todavía no hay un diagnóstico terminado",Toast.LENGTH_LONG).show();return;}Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);intent.setType("application/zip");intent.putExtra(Intent.EXTRA_TITLE,file.getName());startActivityForResult(intent,CREATE_DIAGNOSTIC_EXPORT);}
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){super.onActivityResult(requestCode,resultCode,data);if(resultCode!=RESULT_OK||data==null||data.getData()==null)return;if(requestCode==CREATE_EXPORT){try(OutputStream output=getContentResolver().openOutputStream(data.getData())){output.write(AnalysisStore.exportJson(this).getBytes(java.nio.charset.StandardCharsets.UTF_8));Toast.makeText(this,"Exportación guardada",Toast.LENGTH_SHORT).show();}catch(Exception error){Toast.makeText(this,"No se pudo exportar",Toast.LENGTH_LONG).show();}}else if(requestCode==CREATE_DIAGNOSTIC_EXPORT){File file=DiagnosticRecorder.latestPackage(this);if(file==null){Toast.makeText(this,"El diagnóstico ya no está disponible",Toast.LENGTH_LONG).show();return;}try(FileInputStream input=new FileInputStream(file);OutputStream output=getContentResolver().openOutputStream(data.getData())){byte[] buffer=new byte[8192];int count;while((count=input.read(buffer))>=0)output.write(buffer,0,count);Toast.makeText(this,"Diagnóstico exportado",Toast.LENGTH_SHORT).show();}catch(Exception error){Toast.makeText(this,"No se pudo exportar el diagnóstico",Toast.LENGTH_LONG).show();}}}
    private void showAbout(){new AlertDialog.Builder(this).setTitle("Sowmetry 1.17.0").setMessage("Sowmetry, desarrollado por IronMesh.\n\nLa cuenta se crea o recupera mediante Google y este teléfono se vincula automáticamente.\n\nDespués de la activación puede funcionar sin conexión hasta el vencimiento asignado.\n\nModelo y mediciones experimentales; no utilizar todavía para decisiones agronómicas.").setPositiveButton("OK",null).show();}

    private LinearLayout card(int color){LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.VERTICAL);view.setPadding(dp(18),dp(17),dp(18),dp(17));view.setBackground(round(color,dp(18)));return view;}
    private TextView text(String value,int size,int color,boolean bold){TextView view=new TextView(this);view.setText(value);view.setTextSize(size);view.setTextColor(color);view.setLineSpacing(0,1.08f);if(bold)view.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return view;}
    private Button button(String label,int color){Button view=new Button(this);view.setText(label);view.setTextColor(Color.WHITE);view.setTextSize(15);view.setTypeface(Typeface.DEFAULT,Typeface.BOLD);view.setGravity(Gravity.CENTER);view.setBackground(round(color,dp(27)));return view;}
    private ImageButton iconButton(int icon,int background){ImageButton view=new ImageButton(this);view.setImageResource(icon);view.setPadding(dp(11),dp(11),dp(11),dp(11));view.setBackground(round(background,dp(22)));return view;}
    private GradientDrawable round(int color,int radius){GradientDrawable draw=new GradientDrawable();draw.setColor(color);draw.setCornerRadius(radius);return draw;}
    private GradientDrawable oval(int color){GradientDrawable draw=new GradientDrawable();draw.setShape(GradientDrawable.OVAL);draw.setColor(color);return draw;}
    private LinearLayout.LayoutParams bottomMargin(int value){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,0,0,value);return lp;}
}

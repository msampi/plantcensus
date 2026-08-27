package com.sowmetry.app;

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
import android.widget.PopupWindow;

import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.tasks.Task;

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
    private View topBar,menuAnchor,profileAnchor;
    private TextView gpsLabel;
    private ImageView profileImage;
    private TextView profileInitial;
    private boolean profileLoading;
    private int selected=HOME;
    private static final int CREATE_EXPORT=701, CREATE_DIAGNOSTIC_EXPORT=702, GOOGLE_SIGN_IN=703;
    private static final String GOOGLE_WEB_CLIENT_ID="519551858173-25mmrd49dqp6vi5k5lup6q31vvso5uom.apps.googleusercontent.com";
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
        topBar=buildTopBar();root.addView(topBar,new LinearLayout.LayoutParams(-1,dp(64)));
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);page.setPadding(dp(20),dp(18),dp(20),dp(28));scroll.addView(page);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        bottom=buildBottomBar();root.addView(bottom,new LinearLayout.LayoutParams(-1,dp(78)));
        setContentView(root);render();
    }

    @Override protected void onResume(){super.onResume();updateGpsLabel();if(SyncClient.hasPendingActivation(this)&&!SyncClient.hasValidAccess(this))SyncClient.completeGoogleActivation(this,(success,message)->runOnUiThread(()->{if(success)Toast.makeText(this,message,Toast.LENGTH_SHORT).show();render();}));else if(SyncClient.isGoogleLinked(this))SyncClient.activate(this,SyncClient.token(this),(success,message)->runOnUiThread(this::render));render();}

    private View buildTopBar(){
        LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);bar.setPadding(dp(10),0,dp(14),0);bar.setBackgroundColor(Color.WHITE);
        ImageButton menu=iconButton(com.sowmetry.app.R.drawable.ic_menu,Color.TRANSPARENT);menuAnchor=menu;menu.setOnClickListener(v->showMenu());bar.addView(menu,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout brand=new LinearLayout(this);brand.setOrientation(LinearLayout.VERTICAL);TextView title=text("Sowmetry",22,TEXT,true);brand.addView(title);brand.addView(text("AGRICULTURA INTELIGENTE",9,GREEN,true));bar.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        gpsLabel=text("GPS —",11,MUTED,true);bar.addView(gpsLabel,new LinearLayout.LayoutParams(dp(68),-2));
        View user=profileButton();profileAnchor=user;LinearLayout.LayoutParams up=new LinearLayout.LayoutParams(dp(42),dp(42));up.setMargins(dp(8),0,0,0);bar.addView(user,up);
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
        if(page==null)return;updateProfileAvatar();page.removeAllViews();if(!SyncClient.hasValidAccess(this)){topBar.setVisibility(View.GONE);bottom.setVisibility(View.GONE);renderActivation();return;}topBar.setVisibility(View.VISIBLE);page.setGravity(Gravity.NO_GRAVITY);bottom.setVisibility(View.VISIBLE);updateNavigation();
        if(selected==HOME)renderHome();else if(selected==LOTS)renderLots();else if(selected==HISTORY)renderHistory();else renderSettings();
    }

    private void renderActivation(){page.setPadding(dp(22),dp(28),dp(22),dp(28));page.setGravity(Gravity.CENTER_HORIZONTAL);LinearLayout hero=card(Color.rgb(21,72,41));hero.setGravity(Gravity.CENTER);TextView mark=text("S",28,Color.WHITE,true);mark.setGravity(Gravity.CENTER);mark.setBackground(oval(GREEN));hero.addView(mark,new LinearLayout.LayoutParams(dp(58),dp(58)));TextView brand=text("Sowmetry",29,Color.WHITE,true);brand.setGravity(Gravity.CENTER);LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(-1,-2);bp.setMargins(0,dp(12),0,0);hero.addView(brand,bp);TextView claim=text("Agricultura inteligente en cada recorrido",14,Color.rgb(210,228,214),false);claim.setGravity(Gravity.CENTER);hero.addView(claim);page.addView(hero,bottomMargin(dp(18)));LinearLayout login=card(Color.WHITE);login.addView(text("Bienvenido",27,TEXT,true));login.addView(text("Ingresá para acceder a tus lotes, recorridos y plan desde cualquier dispositivo.",15,MUTED,false),bottomMargin(dp(20)));Button google=button("CONTINUAR CON GOOGLE",Color.rgb(37,118,76));google.setOnClickListener(v->startNativeGoogleSignIn());login.addView(google,new LinearLayout.LayoutParams(-1,dp(54)));login.addView(text("Elegís tu cuenta sin salir de Sowmetry. Si es la primera vez, tu usuario se crea automáticamente.",12,MUTED,false),bottomMargin(dp(2)));page.addView(login,bottomMargin(dp(18)));TextView terms=text("Al continuar aceptás los Términos y la Política de Privacidad.\nLa primera activación requiere internet.",11,MUTED,false);terms.setGravity(Gravity.CENTER);page.addView(terms,bottomMargin(dp(18)));TextView maker=text("Sowmetry · desarrollado por IronMesh",11,GREEN,true);maker.setGravity(Gravity.CENTER);page.addView(maker);}

    private void startNativeGoogleSignIn(){
        GoogleSignInOptions options=new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN).requestIdToken(GOOGLE_WEB_CLIENT_ID).requestEmail().requestProfile().build();
        GoogleSignInClient client=GoogleSignIn.getClient(this,options);
        client.signOut().addOnCompleteListener(this,task->startActivityForResult(client.getSignInIntent(),GOOGLE_SIGN_IN));
    }

    private void completeNativeGoogleSignIn(Intent data){
        try{Task<GoogleSignInAccount> task=GoogleSignIn.getSignedInAccountFromIntent(data);GoogleSignInAccount account=task.getResult(ApiException.class);String idToken=account.getIdToken();if(idToken==null||idToken.isEmpty())throw new IllegalStateException("Token ausente");Toast.makeText(this,"Validando cuenta…",Toast.LENGTH_SHORT).show();SyncClient.activateWithGoogle(this,idToken,(success,message)->runOnUiThread(()->{Toast.makeText(this,message,success?Toast.LENGTH_SHORT:Toast.LENGTH_LONG).show();render();}));}
        catch(ApiException error){Toast.makeText(this,error.getStatusCode()==12501?"Ingreso cancelado":"No se pudo ingresar con Google ("+error.getStatusCode()+")",Toast.LENGTH_LONG).show();}
        catch(Exception error){Toast.makeText(this,"No se pudo validar la cuenta de Google",Toast.LENGTH_LONG).show();}
    }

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
        page.addView(text("Ajustes",29,TEXT,true));page.addView(text("Análisis, datos y funcionamiento.",15,MUTED,false),bottomMargin(dp(20)));
        LinearLayout model=card(Color.WHITE);model.addView(text("ANÁLISIS",10,MUTED,true));model.addView(text("Detección de plantas de maíz",19,TEXT,true));model.addView(text("Modelo experimental v10 • ONNX",14,GREEN,true));model.addView(text("Localiza el centro de cada planta para conteo y seguimiento. Validación agronómica todavía en curso.",14,MUTED,false));page.addView(model,bottomMargin(dp(12)));
        LinearLayout operation=card(Color.WHITE);operation.addView(text("FUNCIONAMIENTO",10,MUTED,true));operation.addView(settingRow("Procesamiento en el teléfono","Funciona sin conexión y las imágenes no se suben",null));operation.addView(settingRow("GPS del recorrido","Se registra cuando el sistema obtiene ubicación",null));operation.addView(settingRow("Sincronización","Enviar recorridos y actualizar habilitación",v->SyncClient.sync(this,(success,message)->runOnUiThread(()->Toast.makeText(this,message,Toast.LENGTH_LONG).show()))));page.addView(operation,bottomMargin(dp(12)));
        LinearLayout data=card(Color.WHITE);data.addView(text("DATOS Y DIAGNÓSTICO",10,MUTED,true));data.addView(settingRow("Exportar información","Guardar una copia JSON de los recorridos",v->exportData()));File diagnostic=DiagnosticRecorder.latestPackage(this);data.addView(settingRow("Exportar diagnóstico",diagnostic==null?"No hay un diagnóstico disponible":"Guardar el último paquete de pruebas",diagnostic==null?null:v->exportDiagnostic()));boolean diagnosticEnabled=DiagnosticRecorder.isEnabled(this);data.addView(settingRow(diagnosticEnabled?"Desactivar modo de prueba":"Activar modo de prueba",diagnosticEnabled?"Actualmente guarda evidencia adicional":"Sólo para validaciones controladas",v->{getSharedPreferences(DiagnosticRecorder.PREFS,0).edit().putBoolean(DiagnosticRecorder.ENABLED,!diagnosticEnabled).apply();render();}));page.addView(data,bottomMargin(dp(12)));
        LinearLayout account=card(Color.WHITE);account.addView(text("CUENTA",10,MUTED,true));account.addView(settingRow(SyncClient.userName(this),SyncClient.userEmail(this),null));account.addView(settingRow("Eliminar cuenta","Elimina definitivamente la cuenta y los datos asociados",v->confirmDeleteAccount()));page.addView(account,bottomMargin(dp(12)));
        LinearLayout version=card(Color.WHITE);version.addView(text("APLICACIÓN",10,MUTED,true));version.addView(settingRow("Sowmetry 1.22.0","Desarrollado por IronMesh",v->showAbout()));version.addView(settingRow("Privacidad y términos","sowmetry.ironmesh.com.ar/privacidad",v->startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://sowmetry.ironmesh.com.ar/privacidad")))));page.addView(version);
    }

    private View settingRow(String title,String subtitle,View.OnClickListener action){LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(0,dp(13),0,dp(13));LinearLayout copy=new LinearLayout(this);copy.setOrientation(LinearLayout.VERTICAL);copy.addView(text(title,16,TEXT,true));copy.addView(text(subtitle,12,MUTED,false));row.addView(copy,new LinearLayout.LayoutParams(0,-2,1));if(action!=null){row.addView(text("›",27,GREEN,false));row.setOnClickListener(action);row.setBackground(round(Color.rgb(250,251,250),dp(12)));row.setPadding(dp(10),dp(13),dp(10),dp(13));}return row;}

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
    private void showMenu(){LinearLayout content=popupContent();content.addView(text("Sowmetry",19,TEXT,true));content.addView(text("Navegación",11,MUTED,false),bottomMargin(dp(10)));PopupWindow popup=popup(content,dp(286));addPopupAction(content,"Inicio","Resumen general",false,()->select(HOME),popup);addPopupAction(content,"Lotes","Lotes y campañas",false,()->select(LOTS),popup);addPopupAction(content,"Historial","Recorridos guardados",false,()->select(HISTORY),popup);addPopupAction(content,"Ajustes","Modelo, datos y aplicación",false,()->select(SETTINGS),popup);addPopupAction(content,"Ayuda y soporte","Guía rápida de uso",false,this::showHelp,popup);popup.showAsDropDown(menuAnchor,0,dp(4));}
    private View profileButton(){FrameLayout holder=new FrameLayout(this);holder.setBackground(oval(Color.rgb(236,241,236)));profileInitial=text("U",18,GREEN,true);profileInitial.setGravity(Gravity.CENTER);holder.addView(profileInitial,new FrameLayout.LayoutParams(-1,-1));profileImage=new ImageView(this);profileImage.setScaleType(ImageView.ScaleType.CENTER_CROP);profileImage.setClipToOutline(true);profileImage.setBackground(oval(Color.TRANSPARENT));profileImage.setVisibility(View.GONE);holder.addView(profileImage,new FrameLayout.LayoutParams(-1,-1));holder.setOnClickListener(v->showUserMenu());return holder;}
    private void updateProfileAvatar(){if(profileInitial==null)return;String name=SyncClient.userName(this),email=SyncClient.userEmail(this);String source=!name.isEmpty()&&!"Usuario".equals(name)?name:email;profileInitial.setText(source.isEmpty()?"U":source.substring(0,1).toUpperCase(java.util.Locale.getDefault()));File cache=new File(getFilesDir(),"profile_avatar.jpg");if(cache.exists()){profileImage.setImageBitmap(BitmapFactory.decodeFile(cache.getAbsolutePath()));profileImage.setVisibility(View.VISIBLE);return;}String imageUrl=SyncClient.userImage(this);if(imageUrl.isEmpty()||profileLoading)return;profileLoading=true;new Thread(()->{try{java.net.URLConnection connection=new URL(imageUrl).openConnection();connection.setConnectTimeout(10000);connection.setReadTimeout(10000);try(java.io.InputStream input=connection.getInputStream();FileOutputStream output=new FileOutputStream(cache)){byte[] buffer=new byte[8192];int count;while((count=input.read(buffer))>0)output.write(buffer,0,count);}runOnUiThread(()->{profileLoading=false;updateProfileAvatar();});}catch(Exception ignored){profileLoading=false;}}).start();}
    private void showUserMenu(){String name=SyncClient.userName(this),email=SyncClient.userEmail(this);if(name.isEmpty()||"Usuario".equals(name))name=email.isEmpty()?"Cuenta Sowmetry":email.substring(0,email.indexOf("@")>0?email.indexOf("@"):email.length());String expiry=SyncClient.isLinked(this)?new java.text.SimpleDateFormat("dd/MM/yyyy",java.util.Locale.getDefault()).format(new java.util.Date(SyncClient.expiresAt(this))):"Sin habilitación";LinearLayout content=popupContent();LinearLayout identity=new LinearLayout(this);identity.setGravity(Gravity.CENTER_VERTICAL);TextView initial=text((name.isEmpty()?"U":name.substring(0,1)).toUpperCase(java.util.Locale.getDefault()),18,Color.WHITE,true);initial.setGravity(Gravity.CENTER);initial.setBackground(oval(GREEN));identity.addView(initial,new LinearLayout.LayoutParams(dp(44),dp(44)));LinearLayout labels=new LinearLayout(this);labels.setOrientation(LinearLayout.VERTICAL);labels.setPadding(dp(11),0,0,0);labels.addView(text(name,16,TEXT,true));if(!email.isEmpty())labels.addView(text(email,11,MUTED,false));identity.addView(labels,new LinearLayout.LayoutParams(0,-2,1));content.addView(identity,bottomMargin(dp(11)));LinearLayout plan=card(Color.rgb(239,247,236));plan.setPadding(dp(12),dp(11),dp(12),dp(11));plan.addView(text("Plan "+SyncClient.plan(this)+" · hasta "+expiry,12,GREEN,true));content.addView(plan,bottomMargin(dp(9)));PopupWindow popup=popup(content,dp(310));addPopupAction(content,"Mi cuenta","Plan y datos de acceso",false,()->select(SETTINGS),popup);addPopupAction(content,"Sincronizar ahora","Actualizar recorridos y habilitación",false,()->SyncClient.sync(this,(success,message)->runOnUiThread(()->{Toast.makeText(this,message,Toast.LENGTH_LONG).show();render();})),popup);addPopupAction(content,"Salir de Sowmetry","Los recorridos locales se conservan",true,this::confirmLogout,popup);popup.showAsDropDown(profileAnchor,-dp(310)+profileAnchor.getWidth(),dp(4));}
    private void confirmChangeAccount(){confirmLogout();}
    private void confirmLogout(){new AlertDialog.Builder(this).setTitle("Cerrar sesión").setMessage("La cuenta se desvinculará de este teléfono. Los recorridos locales no se eliminarán.").setPositiveButton("CERRAR SESIÓN",(d,w)->{new File(getFilesDir(),"profile_avatar.jpg").delete();SyncClient.unlink(this);if(profileImage!=null)profileImage.setVisibility(View.GONE);render();}).setNegativeButton("CANCELAR",null).show();}
    private void confirmDeleteAccount(){new AlertDialog.Builder(this).setTitle("Eliminar cuenta y datos").setMessage("Se eliminarán definitivamente tu cuenta, dispositivos, recorridos sincronizados y datos locales de este teléfono.\n\nEsta acción no se puede deshacer.").setPositiveButton("CONTINUAR",(d,w)->new AlertDialog.Builder(this).setTitle("¿Confirmás la eliminación?").setMessage("Necesitás conexión. Al finalizar volverás a la pantalla de ingreso.").setPositiveButton("ELIMINAR DEFINITIVAMENTE",(d2,w2)->{Toast.makeText(this,"Eliminando cuenta…",Toast.LENGTH_SHORT).show();SyncClient.deleteAccount(this,(success,message)->runOnUiThread(()->{Toast.makeText(this,message,success?Toast.LENGTH_SHORT:Toast.LENGTH_LONG).show();if(success){AnalysisStore.clearAll(this);DraftStore.clear(this);getPreferences(0).edit().clear().apply();new File(getFilesDir(),"profile_avatar.jpg").delete();SyncClient.unlink(this);if(profileImage!=null)profileImage.setVisibility(View.GONE);render();}}));}).setNegativeButton("CANCELAR",null).show()).setNegativeButton("CANCELAR",null).show();}
    private void showHelp(){new AlertDialog.Builder(this).setTitle("Cómo usar Sowmetry").setMessage("1. Seleccioná un lote.\n2. Abrí Analizar y alineá el surco.\n3. Iniciá el recorrido cuando estés listo.\n4. Finalizá para guardar el resultado.").setPositiveButton("ENTENDIDO",null).show();}
    private LinearLayout popupContent(){LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);content.setPadding(dp(16),dp(16),dp(16),dp(11));content.setBackground(round(Color.WHITE,dp(18)));return content;}
    private PopupWindow popup(View content,int width){PopupWindow popup=new PopupWindow(content,width,-2,true);popup.setBackgroundDrawable(round(Color.WHITE,dp(18)));popup.setOutsideTouchable(true);popup.setElevation(dp(10));return popup;}
    private void addPopupAction(LinearLayout content,String title,String subtitle,boolean danger,Runnable action,PopupWindow popup){LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.VERTICAL);row.setPadding(dp(11),dp(10),dp(11),dp(10));row.addView(text(title,14,danger?Color.rgb(176,48,39):TEXT,true));row.addView(text(subtitle,10,MUTED,false));row.setOnClickListener(v->{popup.dismiss();action.run();});LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,0,0,dp(3));content.addView(row,lp);}
    private LinearLayout sheetContent(){LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);content.setPadding(dp(24),dp(24),dp(24),dp(22));content.setBackground(round(Color.WHITE,dp(24)));return content;}
    private void addSheetAction(LinearLayout content,String title,String subtitle,boolean danger,Runnable action,AlertDialog dialog){LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.VERTICAL);row.setPadding(dp(14),dp(13),dp(14),dp(13));row.setBackground(round(danger?Color.rgb(255,243,241):Color.rgb(246,248,246),dp(13)));row.addView(text(title,16,danger?Color.rgb(176,48,39):TEXT,true));row.addView(text(subtitle,12,MUTED,false));row.setOnClickListener(v->{dialog.dismiss();action.run();});LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,0,0,dp(8));content.addView(row,lp);}
    private void showSheet(AlertDialog dialog){dialog.setOnShowListener(x->{android.view.Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawableResource(android.R.color.transparent);window.setLayout(-1,-2);window.setGravity(Gravity.BOTTOM);android.view.WindowManager.LayoutParams p=window.getAttributes();p.width=-1;p.horizontalMargin=.03f;window.setAttributes(p);}});dialog.show();}
    private void exportData(){Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);intent.setType("application/json");intent.putExtra(Intent.EXTRA_TITLE,"Sowmetry_export.json");startActivityForResult(intent,CREATE_EXPORT);}
    private void exportDiagnostic(){File file=DiagnosticRecorder.latestPackage(this);if(file==null){Toast.makeText(this,"Todavía no hay un diagnóstico terminado",Toast.LENGTH_LONG).show();return;}Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);intent.setType("application/zip");intent.putExtra(Intent.EXTRA_TITLE,file.getName());startActivityForResult(intent,CREATE_DIAGNOSTIC_EXPORT);}
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){super.onActivityResult(requestCode,resultCode,data);if(requestCode==GOOGLE_SIGN_IN){if(data!=null)completeNativeGoogleSignIn(data);return;}if(resultCode!=RESULT_OK||data==null||data.getData()==null)return;if(requestCode==CREATE_EXPORT){try(OutputStream output=getContentResolver().openOutputStream(data.getData())){output.write(AnalysisStore.exportJson(this).getBytes(java.nio.charset.StandardCharsets.UTF_8));Toast.makeText(this,"Exportación guardada",Toast.LENGTH_SHORT).show();}catch(Exception error){Toast.makeText(this,"No se pudo exportar",Toast.LENGTH_LONG).show();}}else if(requestCode==CREATE_DIAGNOSTIC_EXPORT){File file=DiagnosticRecorder.latestPackage(this);if(file==null){Toast.makeText(this,"El diagnóstico ya no está disponible",Toast.LENGTH_LONG).show();return;}try(FileInputStream input=new FileInputStream(file);OutputStream output=getContentResolver().openOutputStream(data.getData())){byte[] buffer=new byte[8192];int count;while((count=input.read(buffer))>=0)output.write(buffer,0,count);Toast.makeText(this,"Diagnóstico exportado",Toast.LENGTH_SHORT).show();}catch(Exception error){Toast.makeText(this,"No se pudo exportar el diagnóstico",Toast.LENGTH_LONG).show();}}}
    private void showAbout(){new AlertDialog.Builder(this).setTitle("Sowmetry 1.22.0").setMessage("Sowmetry, desarrollado por IronMesh.\n\nLa cuenta se crea o recupera mediante Google y este teléfono se vincula automáticamente.\n\nDespués de la activación puede funcionar sin conexión hasta el vencimiento asignado.\n\nModelo y mediciones experimentales; no utilizar todavía para decisiones agronómicas.").setPositiveButton("OK",null).show();}

    private LinearLayout card(int color){LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.VERTICAL);view.setPadding(dp(18),dp(17),dp(18),dp(17));view.setBackground(round(color,dp(18)));return view;}
    private TextView text(String value,int size,int color,boolean bold){TextView view=new TextView(this);view.setText(value);view.setTextSize(size);view.setTextColor(color);view.setLineSpacing(0,1.08f);if(bold)view.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return view;}
    private Button button(String label,int color){Button view=new Button(this);view.setText(label);view.setTextColor(Color.WHITE);view.setTextSize(15);view.setTypeface(Typeface.DEFAULT,Typeface.BOLD);view.setGravity(Gravity.CENTER);view.setBackground(round(color,dp(27)));return view;}
    private ImageButton iconButton(int icon,int background){ImageButton view=new ImageButton(this);view.setImageResource(icon);view.setPadding(dp(11),dp(11),dp(11),dp(11));view.setBackground(round(background,dp(22)));return view;}
    private GradientDrawable round(int color,int radius){GradientDrawable draw=new GradientDrawable();draw.setColor(color);draw.setCornerRadius(radius);return draw;}
    private GradientDrawable oval(int color){GradientDrawable draw=new GradientDrawable();draw.setShape(GradientDrawable.OVAL);draw.setColor(color);return draw;}
    private LinearLayout.LayoutParams bottomMargin(int value){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,0,0,value);return lp;}
}

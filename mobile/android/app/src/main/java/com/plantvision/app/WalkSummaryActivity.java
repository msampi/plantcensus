package com.plantvision.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;

import java.util.Locale;

public class WalkSummaryActivity extends Activity {
    private static final int GREEN=Color.rgb(62,145,35), TEXT=Color.rgb(24,34,39), MUTED=Color.rgb(102,116,123);
    private int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    @Override protected void onCreate(Bundle state){super.onCreate(state);getWindow().setStatusBarColor(Color.WHITE);getWindow().setNavigationBarColor(Color.WHITE);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(Color.rgb(246,248,246));root.setPadding(dp(20),0,dp(20),0);root.setOnApplyWindowInsetsListener((v,i)->{int top=0,bottom=0;if(android.os.Build.VERSION.SDK_INT>=30){android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars());top=b.top;bottom=b.bottom;}root.setPadding(dp(20),top,dp(20),bottom);return i;});
        ScrollView scroll=new ScrollView(this);LinearLayout page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);page.setPadding(0,dp(28),0,dp(28));scroll.addView(page);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
        String lot=getIntent().getStringExtra("lot"),plants=getIntent().getStringExtra("plants"),coverage=getIntent().getStringExtra("coverage"),route=getIntent().getStringExtra("route"),samples=getIntent().getStringExtra("samples"),recordId=getIntent().getStringExtra("recordId"),plantTracks=getIntent().getStringExtra("plantTracks"),evidence=getIntent().getStringExtra("evidence");long duration=getIntent().getLongExtra("duration",0);double distance=getIntent().getDoubleExtra("distance",0);int uniquePlants=getIntent().getIntExtra("uniquePlants",0),count=0;try{count=new JSONArray(samples==null?"[]":samples).length();}catch(Exception ignored){}
        TextView done=text("✓",32,Color.WHITE,true);done.setGravity(Gravity.CENTER);done.setBackground(round(GREEN,dp(32)));page.addView(done,new LinearLayout.LayoutParams(dp(64),dp(64)));page.addView(text("Recorrido finalizado",29,TEXT,true),margin(dp(18)));page.addView(text(lot==null?"Lote":lot,17,GREEN,true),margin(dp(24)));
        LinearLayout metrics=new LinearLayout(this);metrics.setOrientation(LinearLayout.VERTICAL);metrics.setPadding(dp(18),dp(18),dp(18),dp(18));metrics.setBackground(round(Color.WHITE,dp(20)));metrics.addView(row("Tiempo efectivo",format(duration)));metrics.addView(row("Distancia recorrida",String.format(Locale.getDefault(),"%.2f km",distance/1000)));metrics.addView(row("Muestras georreferenciadas",String.valueOf(count)));metrics.addView(row("Plantas únicas registradas",String.valueOf(uniquePlants)));metrics.addView(row("Visibles en última muestra",plants==null?"—":plants));metrics.addView(row("Cobertura en última muestra",coverage==null?"—":coverage));page.addView(metrics,margin(dp(20)));
        TextView note=text(count>0?"El mapa de calor está listo para revisar.":"No hubo muestras GPS suficientes para crear el mapa de calor.",14,count>0?GREEN:MUTED,true);page.addView(note,margin(dp(18)));
        Button map=button("VER MAPA DE CALOR",GREEN);map.setEnabled(route!=null&&!route.equals("[]"));map.setAlpha(map.isEnabled()?1f:.45f);String finalLot=lot;map.setOnClickListener(v->{Intent intent=new Intent(this,TrackMapActivity.class);intent.putExtra("route",route);intent.putExtra("samples",samples);intent.putExtra("lot",finalLot);intent.putExtra("distance",distance);startActivity(intent);});page.addView(map,new LinearLayout.LayoutParams(-1,dp(56)));
        Button review=button("REVISAR DETECCIONES",Color.rgb(44,105,65));LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,dp(54));rp.setMargins(0,dp(12),0,0);review.setEnabled(uniquePlants>0);review.setAlpha(review.isEnabled()?1f:.45f);review.setOnClickListener(v->{Intent intent=new Intent(this,PlantReviewActivity.class);intent.putExtra("recordId",recordId);intent.putExtra("plantTracks",plantTracks);intent.putExtra("evidence",evidence);startActivity(intent);});page.addView(review,rp);
        Button home=button("VOLVER AL INICIO",Color.rgb(50,62,66));LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,dp(54));hp.setMargins(0,dp(12),0,0);home.setOnClickListener(v->{Intent intent=new Intent(this,HomeActivity.class);intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);startActivity(intent);finish();});page.addView(home,hp);
    }
    private LinearLayout row(String label,String value){LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);r.setPadding(0,dp(9),0,dp(9));r.addView(text(label,14,MUTED,false),new LinearLayout.LayoutParams(0,-2,1));r.addView(text(value,17,TEXT,true));return r;}
    private TextView text(String v,int s,int c,boolean b){TextView t=new TextView(this);t.setText(v);t.setTextSize(s);t.setTextColor(c);if(b)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;}
    private Button button(String v,int color){Button b=new Button(this);b.setText(v);b.setTextColor(Color.WHITE);b.setTextSize(15);b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);b.setBackground(round(color,dp(28)));return b;}
    private String format(long seconds){return String.format(Locale.getDefault(),"%02d:%02d",seconds/60,seconds%60);}
    private GradientDrawable round(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(radius);return d;}
    private LinearLayout.LayoutParams margin(int bottom){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.setMargins(0,0,0,bottom);return p;}
}

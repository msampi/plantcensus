package com.plantvision.app;

import android.app.Activity;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

public class PlantReviewActivity extends Activity {
    private static final int GREEN=Color.rgb(62,145,35),TEXT=Color.rgb(24,34,39),MUTED=Color.rgb(102,116,123);
    private JSONArray tracks=new JSONArray(),evidence=new JSONArray();private JSONObject reviews=new JSONObject();private int index;private String recordId="";
    private TextView progress,title,details,status;private ImageView image;private LinearLayout root;
    private int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    @Override protected void onCreate(Bundle state){super.onCreate(state);getWindow().setStatusBarColor(Color.WHITE);getWindow().setNavigationBarColor(Color.WHITE);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);recordId=getIntent().getStringExtra("recordId");try{tracks=new JSONArray(getIntent().getStringExtra("plantTracks"));evidence=new JSONArray(getIntent().getStringExtra("evidence"));String saved=getIntent().getStringExtra("reviews");if(saved!=null&&!saved.isEmpty())reviews=new JSONObject(saved);}catch(Exception ignored){}
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(20),0,dp(20),dp(16));root.setBackgroundColor(Color.rgb(246,248,246));root.setOnApplyWindowInsetsListener((v,i)->{int top=0,bottom=0;if(android.os.Build.VERSION.SDK_INT>=30){android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars());top=b.top;bottom=b.bottom;}root.setPadding(dp(20),top+dp(18),dp(20),bottom+dp(16));return i;});setContentView(root);
        progress=text("",12,MUTED,true);root.addView(progress);title=text("",28,TEXT,true);root.addView(title,margin(dp(10)));details=text("",14,MUTED,false);root.addView(details,margin(dp(14)));image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);image.setBackgroundColor(Color.rgb(224,230,224));root.addView(image,new LinearLayout.LayoutParams(-1,0,1));status=text("",14,GREEN,true);status.setGravity(Gravity.CENTER);root.addView(status,margin(dp(10)));
        LinearLayout row1=new LinearLayout(this);row1.addView(action("CORRECTA",GREEN,"correct"),new LinearLayout.LayoutParams(0,dp(48),1));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(48),1);p.setMargins(dp(8),0,0,0);row1.addView(action("FALSO POSITIVO",Color.rgb(201,66,51),"false_positive"),p);root.addView(row1,margin(dp(8)));
        LinearLayout row2=new LinearLayout(this);row2.addView(action("DUPLICADA",Color.rgb(218,145,30),"duplicate"),new LinearLayout.LayoutParams(0,dp(48),1));LinearLayout.LayoutParams q=new LinearLayout.LayoutParams(0,dp(48),1);q.setMargins(dp(8),0,0,0);row2.addView(action("INCIERTA",Color.rgb(91,108,117),"uncertain"),q);root.addView(row2,margin(dp(8)));
        Button finish=button("TERMINAR REVISIÓN",Color.rgb(39,55,47));finish.setOnClickListener(v->{save();finish();});root.addView(finish,new LinearLayout.LayoutParams(-1,dp(50)));render();}
    private Button action(String label,int color,String value){Button b=button(label,color);b.setTextSize(11);b.setOnClickListener(v->mark(value));return b;}
    private void mark(String value){try{int id=tracks.getJSONObject(index).getInt("id");reviews.put(String.valueOf(id),value);save();if(index+1<tracks.length())index++;render();}catch(Exception ignored){}}
    private void save(){int corrected=tracks.length();try{java.util.Iterator<String> keys=reviews.keys();while(keys.hasNext()){String value=reviews.optString(keys.next());if(value.equals("false_positive")||value.equals("duplicate"))corrected--;}}catch(Exception ignored){}AnalysisStore.saveReviews(this,recordId,reviews.toString(),Math.max(0,corrected));}
    private void render(){if(tracks.length()==0){progress.setText("Sin IDs disponibles");title.setText("No hay plantas para revisar");details.setText("Realizá un recorrido con detecciones para generar evidencias.");return;}try{JSONObject track=tracks.getJSONObject(index);int id=track.getInt("id");progress.setText("PLANTA "+(index+1)+" DE "+tracks.length());title.setText(String.format(Locale.US,"P-%03d",id));details.setText(track.optInt("observations")+" observaciones • área máxima "+String.format(Locale.getDefault(),"%.1f%%",track.optDouble("maxAreaPercent")));String current=reviews.optString(String.valueOf(id),"Sin revisar");status.setText(label(current));android.graphics.Bitmap bitmap=findEvidence(id);if(bitmap==null)image.setImageDrawable(null);else image.setImageBitmap(bitmap);}catch(Exception ignored){}}
    private android.graphics.Bitmap findEvidence(int id){try{for(int i=0;i<evidence.length();i++){JSONObject item=evidence.getJSONObject(i);JSONObject boxes=item.optJSONObject("boxes");JSONArray box=boxes==null?null:boxes.optJSONArray(String.valueOf(id));if(box==null)continue;android.graphics.Bitmap source=BitmapFactory.decodeFile(item.optString("path"));if(source==null)return null;int pad=Math.max(12,Math.round(Math.min(source.getWidth(),source.getHeight())*.05f));int left=Math.max(0,Math.round((float)box.getDouble(0)*source.getWidth())-pad),top=Math.max(0,Math.round((float)box.getDouble(1)*source.getHeight())-pad),right=Math.min(source.getWidth(),Math.round((float)box.getDouble(2)*source.getWidth())+pad),bottom=Math.min(source.getHeight(),Math.round((float)box.getDouble(3)*source.getHeight())+pad);if(right>left&&bottom>top)return android.graphics.Bitmap.createBitmap(source,left,top,right-left,bottom-top);return source;}}catch(Exception ignored){}return null;}
    private String label(String value){if(value.equals("correct"))return "✓ Detección correcta";if(value.equals("false_positive"))return "✕ Falso positivo";if(value.equals("duplicate"))return "≈ Posible duplicado";if(value.equals("uncertain"))return "? No se puede determinar";return "Sin revisar";}
    private TextView text(String value,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;}
    private Button button(String value,int color){Button b=new Button(this);b.setText(value);b.setTextColor(Color.WHITE);b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);b.setBackground(round(color,dp(25)));return b;}
    private GradientDrawable round(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(radius);return d;}
    private LinearLayout.LayoutParams margin(int bottom){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.setMargins(0,0,0,bottom);return p;}
    @Override public void onBackPressed(){save();super.onBackPressed();}
}

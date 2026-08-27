package com.plantvision.app;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class TrackMapActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.rgb(246,248,246));
        getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        FrameLayout root = new FrameLayout(this);
        root.addView(new RouteView(getIntent().getStringExtra("route"), getIntent().getStringExtra("samples"), getIntent().getStringExtra("lot"), getIntent().getDoubleExtra("distance",0)));
        setContentView(root);
    }

    final class RouteView extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final List<double[]> points = new ArrayList<>();
        final List<double[]> samples = new ArrayList<>();
        final String lot;
        final double distance;
        int topInset, bottomInset;

        RouteView(String route, String sampleData, String lot, double distance) {
            super(TrackMapActivity.this); this.lot = lot == null ? "Lote" : lot; this.distance = distance;
            setBackgroundColor(Color.rgb(246,248,246));
            try { JSONArray data = new JSONArray(route == null ? "[]" : route); for(int i=0;i<data.length();i++){JSONArray p=data.getJSONArray(i);points.add(new double[]{p.getDouble(0),p.getDouble(1)});} } catch(Exception ignored) { }
            try { JSONArray data = new JSONArray(sampleData == null ? "[]" : sampleData); for(int i=0;i<data.length();i++){org.json.JSONObject p=data.getJSONObject(i);samples.add(new double[]{p.getDouble("latitude"),p.getDouble("longitude"),p.optDouble("coverage",0),p.optDouble("plants",0)});} } catch(Exception ignored) { }
        }
        @Override public WindowInsets onApplyWindowInsets(WindowInsets insets){if(android.os.Build.VERSION.SDK_INT>=30){android.graphics.Insets b=insets.getInsets(WindowInsets.Type.systemBars());topInset=b.top;bottomInset=b.bottom;}invalidate();return insets;}
        void text(Canvas c,String value,float x,float y,float size,int color,boolean bold){paint.setColor(color);paint.setTextSize(size);paint.setTypeface(android.graphics.Typeface.create("sans",bold?1:0));paint.setTextAlign(Paint.Align.LEFT);c.drawText(value,x,y,paint);}
        @Override protected void onDraw(Canvas c){super.onDraw(c);float d=getResources().getDisplayMetrics().density,w=getWidth(),h=getHeight();
            paint.setColor(Color.WHITE);c.drawRect(0,topInset,w,topInset+68*d,paint);text(c,"‹",20*d,topInset+45*d,40*d,Color.rgb(24,34,39),false);text(c,"Mapa del recorrido",62*d,topInset+42*d,22*d,Color.rgb(24,34,39),true);
            float left=20*d,top=topInset+90*d,right=w-20*d,bottom=h-bottomInset-150*d;paint.setColor(Color.rgb(226,235,225));c.drawRoundRect(left,top,right,bottom,22*d,22*d,paint);
            paint.setColor(Color.rgb(211,224,209));paint.setStrokeWidth(d);for(int i=1;i<6;i++){float x=left+(right-left)*i/6;c.drawLine(x,top,x,bottom,paint);float y=top+(bottom-top)*i/6;c.drawLine(left,y,right,y,paint);}
            if(points.size()>1){double minLat=points.get(0)[0],maxLat=minLat,minLon=points.get(0)[1],maxLon=minLon;for(double[] p:points){minLat=Math.min(minLat,p[0]);maxLat=Math.max(maxLat,p[0]);minLon=Math.min(minLon,p[1]);maxLon=Math.max(maxLon,p[1]);}for(double[] p:samples){minLat=Math.min(minLat,p[0]);maxLat=Math.max(maxLat,p[0]);minLon=Math.min(minLon,p[1]);maxLon=Math.max(maxLon,p[1]);}double latSpan=Math.max(maxLat-minLat,.00001),lonSpan=Math.max(maxLon-minLon,.00001);float pad=30*d;
                for(double[] p:samples){float x=(float)(left+pad+(p[1]-minLon)/lonSpan*(right-left-2*pad));float y=(float)(bottom-pad-(p[0]-minLat)/latSpan*(bottom-top-2*pad));int color=p[2]<8?Color.rgb(76,175,80):(p[2]<20?Color.rgb(255,183,36):Color.rgb(225,68,52));paint.setColor(Color.argb(120,Color.red(color),Color.green(color),Color.blue(color)));c.drawCircle(x,y,18*d,paint);paint.setColor(color);c.drawCircle(x,y,7*d,paint);}
                Path path=new Path();for(int i=0;i<points.size();i++){double[] p=points.get(i);float x=(float)(left+pad+(p[1]-minLon)/lonSpan*(right-left-2*pad));float y=(float)(bottom-pad-(p[0]-minLat)/latSpan*(bottom-top-2*pad));if(i==0)path.moveTo(x,y);else path.lineTo(x,y);}paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(4*d);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);paint.setColor(Color.rgb(31,91,47));c.drawPath(path,paint);paint.setStyle(Paint.Style.FILL);double[] first=points.get(0),last=points.get(points.size()-1);float sx=(float)(left+pad+(first[1]-minLon)/lonSpan*(right-left-2*pad)),sy=(float)(bottom-pad-(first[0]-minLat)/latSpan*(bottom-top-2*pad));float ex=(float)(left+pad+(last[1]-minLon)/lonSpan*(right-left-2*pad)),ey=(float)(bottom-pad-(last[0]-minLat)/latSpan*(bottom-top-2*pad));paint.setColor(Color.WHITE);c.drawCircle(sx,sy,9*d,paint);paint.setColor(Color.rgb(62,145,35));c.drawCircle(sx,sy,6*d,paint);paint.setColor(Color.rgb(220,72,52));c.drawCircle(ex,ey,8*d,paint);}else{text(c,"Sin suficientes puntos GPS",left+28*d,(top+bottom)/2,17*d,Color.rgb(102,116,123),true);}
            text(c,lot,left,h-bottomInset-105*d,22*d,Color.rgb(24,34,39),true);text(c,String.format(Locale.getDefault(),"%.2f km  •  %d puntos GPS  •  %d muestras",distance/1000,points.size(),samples.size()),left,h-bottomInset-72*d,15*d,Color.rgb(102,116,123),false);text(c,"Verde: baja  •  Amarillo: media  •  Rojo: alta",left,h-bottomInset-40*d,13*d,Color.rgb(62,145,35),true);
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent e){if(e.getAction()==android.view.MotionEvent.ACTION_UP&&e.getY()<topInset+70*getResources().getDisplayMetrics().density){finish();}return true;}
    }
}

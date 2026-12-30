package com.bytbeat.upgrade;

import android.app.*;
import android.content.Intent;
import android.os.Bundle;
import android.view.*;
import android.webkit.WebView;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

// Instrumentation is installed only on a fresh CI emulator, never in the app.
public class UpgradeProbe extends Instrumentation {
    String phase;
    public void onCreate(Bundle args){super.onCreate(args);phase=args.getString("phase");start();}
    WebView find(View v){
        if(v instanceof WebView)return (WebView)v;
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++){
                WebView web=find(group.getChildAt(i));if(web!=null)return web;
            }
        }
        return null;
    }
    String js(Activity a,String expression)throws Exception{
        CountDownLatch latch=new CountDownLatch(1);
        AtomicReference<String> result=new AtomicReference<>();
        runOnMainSync(()->{
            WebView web=find(a.getWindow().getDecorView());
            if(web==null){latch.countDown();return;}
            web.evaluateJavascript(expression,value->{result.set(value);latch.countDown();});
        });
        if(!latch.await(20,TimeUnit.SECONDS))throw new Exception("webview timeout");
        return result.get();
    }
    public void onStart(){
        Bundle result=new Bundle();
        try{
            Intent i=getTargetContext().getPackageManager().getLaunchIntentForPackage("com.bytbeat.dayplan");
            Activity activity=startActivitySync(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            if("glass".equals(phase)){
                AtomicReference<Boolean> visible=new AtomicReference<>(false);
                for(int t=0;t<500&&!visible.get();t++){
                    runOnMainSync(()->{WebView w=find(activity.getWindow().getDecorView());visible.set(w!=null&&w.isShown()&&w.getHeight()>0);});
                    if(!visible.get())Thread.sleep(20);
                }
                int[] pos=new int[2];
                runOnMainSync(()->{
                    Window win=activity.getWindow();
                    find(win.getDecorView()).getLocationOnScreen(pos);
                    if((win.getDecorView().getSystemUiVisibility() & View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR)==0)pos[1]=-1;
                });
                if(pos[1]<=0)throw new Exception("Glass needs dark icons at launch");
                for(int delay:new int[]{0,650}){
                    Thread.sleep(delay);
                    android.graphics.Bitmap frame=getUiAutomation().takeScreenshot();
                    // WebView visibility can precede SurfaceFlinger presenting the first planner frame.
                    for(int n=0;delay==0&&n<30;n++){
                        int row=pos[1]+6;
                        if(android.graphics.Color.green(frame.getPixel(frame.getWidth()/4,row))-android.graphics.Color.green(frame.getPixel(frame.getWidth()*3/4,row))>8)break;
                        frame.recycle();Thread.sleep(16);frame=getUiAutomation().takeScreenshot();
                    }
                    int y=pos[1]-2;
                    int left=frame.getPixel(frame.getWidth()/4,y),right=frame.getPixel(frame.getWidth()*3/4,y);
                    try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(activity.getExternalFilesDir(null),"glass"+delay+".png"))){
                        frame.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
                    }finally{frame.recycle();}
                    if(android.graphics.Color.green(right)<180||android.graphics.Color.green(left)-android.graphics.Color.green(right)<8)
                        throw new Exception("Glass launch bar "+delay+" "+Integer.toHexString(left)+" "+Integer.toHexString(right));
                }
                result.putString("upgrade","\"PASS\"");finish(Activity.RESULT_OK,result);return;
            }
            for(int t=0;t<100;t++){
                if("true".equals(js(activity,"document.documentElement.dataset.appReady==='true'")))break;
                Thread.sleep(250);
            }
            String script=new String(getContext().getAssets().open(phase+".js").readAllBytes(),"UTF-8");
            String clip=android.util.Base64.encodeToString(getContext().getAssets().open("probe.webm").readAllBytes(),android.util.Base64.NO_WRAP);
            String version=activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionName;
            js(activity,"window.probeVersion="+version.substring(version.lastIndexOf('.')+1)+";window.testClip='"+clip+"';true");
            js(activity,"window.probeResult='pending';(async()=>{"+script+"})().then(()=>window.probeResult='PASS').catch(e=>window.probeResult=String(e));true");
            String status="";
            for(int t=0;t<160;t++){
                Thread.sleep(250);status=js(activity,"window.probeResult");
                if(!"\"pending\"".equals(status))break;
            }
            if("2.3.224".equals(version)&&"\"PASS\"".equals(status)){
                js(activity,"renderThemePicker();document.querySelector('[data-theme-variant=silver]').click();true");
                Thread.sleep(1500);
                js(activity,"navigate(iso(),'notes');$('note-add')?.click();$('note-calc-toggle').click();for(const k of ['C','1','2','3','+','4','5'])document.querySelector('[data-calc-key='+CSS.escape(k)+']').click();true");
                for(String theme:new String[]{"input","result","dates"}){
                    if(theme.equals("result"))js(activity,"document.querySelector('.calc-equals').click();true");
                    if(theme.equals("dates"))js(activity,"$('note-calendar-toggle').click();true");
                    Thread.sleep(1500);
                    android.graphics.Bitmap screen=getUiAutomation().takeScreenshot();
                    try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(activity.getExternalFilesDir(null),theme+".png"))){
                        screen.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
                    }finally{screen.recycle();}
                }
                js(activity,"$('note-calendar-close').click();navigate(iso(),'day');true");
                for(String palette:new String[]{"mint","plum"}){
                js(activity,"renderThemePicker();document.querySelector('[data-theme-variant="+palette+"]').click();true");
                for(String section:new String[]{"day","calendar","notes","day"}){
                    js(activity,"navigate(iso(),'"+section+"');true");
                    Thread.sleep(450);
                    int[] pos=new int[2];
                    runOnMainSync(()->{
                        Window win=activity.getWindow();
                        find(win.getDecorView()).getLocationOnScreen(pos);
                        if((win.getDecorView().getSystemUiVisibility() & View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR)!=0)pos[1]=-1;
                    });
                    if(pos[1]<=0)throw new Exception(palette+" status icons or inset "+pos[1]);
                    android.graphics.Bitmap shot=getUiAutomation().takeScreenshot();
                    int y=pos[1]-2;
                    int left=shot.getPixel(shot.getWidth()/4,y);
                    int right=shot.getPixel(shot.getWidth()*3/4,y);
                    shot.recycle();
                    if(android.graphics.Color.green(right)-android.graphics.Color.green(left)<10 ||
                        android.graphics.Color.green(right)>90)
                        throw new Exception(palette+" status gradient "+section+" "+Integer.toHexString(left)+" "+Integer.toHexString(right));
                }
                }
                for(String name:new String[]{"silver","rhythm","violet"}){
                    String rgb=js(activity,"renderThemePicker();document.querySelector('[data-theme-variant="+name+"]').click();getComputedStyle($('agenda-bar')).backgroundColor");
                    String[] parts=rgb.substring(rgb.indexOf('(')+1,rgb.indexOf(')')).split(",");
                    int expected=android.graphics.Color.rgb(Integer.parseInt(parts[0].trim()),Integer.parseInt(parts[1].trim()),Integer.parseInt(parts[2].trim()));
                    boolean matched=false;
                    for(int t=0;t<40&&!matched;t++){
                        Thread.sleep(100);
                        AtomicReference<Boolean> ok=new AtomicReference<>();
                        runOnMainSync(()->{
                            Window win=activity.getWindow();
                            boolean darkIcons=(win.getDecorView().getSystemUiVisibility() & View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR)!=0;
                            ok.set(win.getStatusBarColor()==expected&&darkIcons=="rhythm".equals(name));
                        });
                        matched=ok.get();
                    }
                    if(!matched)throw new Exception("Android status bar mismatch: "+name+" "+rgb);
                }
            }
            if("2.3.224".equals(version)){
                js(activity,"renderThemePicker();document.querySelector('[data-theme-variant=glass]').click();navigate(iso(),'day');true");
                Thread.sleep(1500);
            }
            result.putString("upgrade",status);
        }catch(Throwable e){result.putString("upgrade",e.toString());}
        finish(Activity.RESULT_OK,result);
    }
}

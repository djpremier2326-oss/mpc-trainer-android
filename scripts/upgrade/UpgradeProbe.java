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
            for(int t=0;t<100;t++){
                if("true".equals(js(activity,"document.documentElement.dataset.appReady==='true'")))break;
                Thread.sleep(250);
            }
            String script=new String(getContext().getAssets().open(phase+".js").readAllBytes(),"UTF-8");
            String clip=android.util.Base64.encodeToString(getContext().getAssets().open("probe.webm").readAllBytes(),android.util.Base64.NO_WRAP);
            js(activity,"window.testClip='"+clip+"';true");
            js(activity,"window.probeResult='pending';(async()=>{"+script+"})().then(()=>window.probeResult='PASS').catch(e=>window.probeResult=String(e));true");
            String status="";
            for(int t=0;t<160;t++){
                Thread.sleep(250);status=js(activity,"window.probeResult");
                if(!"\"pending\"".equals(status))break;
            }
            result.putString("upgrade",status);
        }catch(Throwable e){result.putString("upgrade",e.toString());}
        finish(Activity.RESULT_OK,result);
    }
}

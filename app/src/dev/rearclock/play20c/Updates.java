package dev.rearclock.play20c;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.HashSet;

/** User-initiated, local APK metadata comparison. No download or installation path. */
final class Updates extends ScrollView {
    private static final int REQUEST=3886, LIMIT=40_000_000;
    private static final String TAG="dev.rearclock.play20c.updates.page";
    private static final int TEXT=0xfffcfaf4, SUB=0xffc5c9d2, ACCENT=0xffc0dfed;
    private final Activity host;
    private final Button pick;
    private final TextView message;
    private boolean choosing;

    Updates(Activity host, Crystal glass, Runnable done) {
        super(host);
        this.host=host;
        setTag(TAG);
        setVerticalScrollBarEnabled(false);
        setFillViewport(true);
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xff18232f,0xff10131a}));
        LinearLayout body=column();
        body.setPadding(dp(18),dp(12),dp(18),dp(25));
        addView(body,new LayoutParams(-1,-2));
        LinearLayout top=new LinearLayout(host);
        top.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(top,new LinearLayout.LayoutParams(-1,-2));
        TextView title=label("Updates",28,TEXT,true);
        title.setLetterSpacing(-.035f);
        top.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button finish=button("Done",false,done);
        top.addView(finish,new LinearLayout.LayoutParams(-2,-2));

        LinearLayout app=card(body,glass);
        add(app,label("KOGG-OS",23,TEXT,true),0);
        add(app,label(installedLabel(host),15,ACCENT,true),4);
        add(app,label("Choose a local APK to compare its app ID, signing certificate and build number with this launcher.",15,SUB,false),13);
        add(app,label("Single APK up to 40 MB. No downloads or automatic installation.",13,SUB,false),7);
        pick=button("Check local APK",true,this::choose);
        add(app,pick,15);
        message=label("",15,TEXT,false);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        message.setVisibility(GONE);
        add(app,message,13);

        LinearLayout system=card(body,glass);
        add(system,label("Android "+Build.VERSION.RELEASE,21,TEXT,true),0);
        add(system,label("API level "+Build.VERSION.SDK_INT,14,SUB,false),6);
        String patch=Build.VERSION.SECURITY_PATCH;
        add(system,label("Security patch  ·  "+(patch==null||patch.isEmpty()?"Unavailable":patch),14,SUB,false),4);
        add(system,button("Check Android updates",false,
                ()->settings("android.settings.SYSTEM_UPDATE_SETTINGS","Search Settings for system updates.")),14);
        add(system,button("Choose default Home app",false,
                ()->settings(Settings.ACTION_HOME_SETTINGS,"Search Settings for default apps.")),8);
        add(body,label("Installing a launcher update leaves the Android operating system in place.",14,SUB,false),16);
    }

    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){
        LinearLayout v=new LinearLayout(host);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }
    private void add(LinearLayout parent,View child,int gap){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.topMargin=dp(gap);
        parent.addView(child,p);
    }
    private LinearLayout card(LinearLayout parent,Crystal glass){
        LinearLayout v=column();
        v.setBackground(glass.pane(24,true));
        v.setPadding(dp(18),dp(18),dp(18),dp(18));
        add(parent,v,16);
        return v;
    }
    private TextView label(String text,int size,int colour,boolean strong){
        TextView v=new TextView(host);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(colour);
        v.setLineSpacing(0,1.12f);
        v.setIncludeFontPadding(false);
        v.setTypeface(KoggType.ui(strong));
        return v;
    }
    private Button button(String title,boolean primary,Runnable run){
        Button v=new Button(host);
        v.setTypeface(KoggType.ui(true));
        v.setText(title);v.setAllCaps(false);v.setTextSize(15);
        v.setTextColor(primary?0xff102230:TEXT);
        v.setMinHeight(dp(49));v.setMinWidth(dp(72));
        v.setPadding(dp(12),dp(10),dp(12),dp(10));
        v.setStateListAnimator(null);
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(primary?ACCENT:0x20ffffff);bg.setCornerRadius(dp(14));
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4275b7ea),bg,null));
        v.setOnClickListener(ignored->run.run());
        return v;
    }
    private void settings(String action,String fallback){
        try{host.startActivity(new Intent(action));}
        catch(RuntimeException unavailable){Toast.makeText(host,fallback,Toast.LENGTH_SHORT).show();}
    }
    private void status(String text,boolean busy){
        message.setText(text);message.setVisibility(text.isEmpty()?GONE:VISIBLE);
        pick.setEnabled(!busy);pick.setAlpha(busy?.58f:1f);
    }
    private void choose(){
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/vnd.android.package-archive")
                .putExtra(Intent.EXTRA_LOCAL_ONLY,true);
        choosing=true;
        status("",true);
        try{host.startActivityForResult(picker,REQUEST);}
        catch(RuntimeException unavailable){
            choosing=false;status("No document picker is available.",false);
        }
    }
    static void onResult(Activity host,int request,int result,Intent data){
        if(request!=REQUEST || host.isFinishing() || host.isDestroyed())return;
        View page=host.getWindow().getDecorView().findViewWithTag(TAG);
        if(!(page instanceof Updates))return;
        Updates current=(Updates)page;
        if(!current.choosing)return;
        current.choosing=false;
        if(result!=Activity.RESULT_OK){current.status("",false);return;}
        Uri selected=data==null?null:data.getData();
        if(selected==null || !ContentResolver.SCHEME_CONTENT.equals(selected.getScheme())
                || selected.getAuthority()==null || data.getClipData()!=null){
            current.status("Choose one local APK from Files.",false);
            return;
        }
        current.status("Checking the selected file…",true);
        inspectAsync(host.getApplicationContext(),selected,new WeakReference<>(current));
    }
    private static void inspectAsync(Context context,Uri selected,WeakReference<Updates> owner){
        new Thread(()->{
            String text=inspect(context,selected);
            new Handler(Looper.getMainLooper()).post(()->{
                Updates page=owner.get();
                if(page!=null && page.isAttachedToWindow() && !page.host.isDestroyed())
                    page.status(text,false);
            });
        },"KOGG local APK check").start();
    }
    @SuppressWarnings("deprecation")
    private static String installedLabel(Context context){
        try{
            PackageInfo p=context.getPackageManager().getPackageInfo(context.getPackageName(),0);
            return "Version "+p.versionName+"  ·  Build "+version(p);
        }catch(PackageManager.NameNotFoundException | RuntimeException ignored){
            return "Installed version unavailable";
        }
    }
    @SuppressWarnings("deprecation")
    private static long version(PackageInfo p){
        return Build.VERSION.SDK_INT>=28?p.getLongVersionCode():p.versionCode;
    }
    @SuppressWarnings("deprecation")
    private static Signature[] currentSigners(PackageInfo info){
        if(Build.VERSION.SDK_INT<28)return info.signatures;
        return info.signingInfo==null?null:info.signingInfo.getApkContentsSigners();
    }
    private static boolean sameSigners(PackageInfo installed,PackageInfo candidate){
        Signature[] a=currentSigners(installed),b=currentSigners(candidate);
        if(a==null || b==null || a.length==0 || a.length!=b.length)return false;
        HashSet<Signature> expected=new HashSet<>(Arrays.asList(a));
        return !expected.contains(null) && expected.size()==a.length
                && expected.equals(new HashSet<>(Arrays.asList(b)));
    }
    @SuppressWarnings("deprecation")
    private static String inspect(Context context,Uri selected){
        File temp=null;
        try{
            temp=File.createTempFile("kogg-check-",".apk",context.getCacheDir());
            try(InputStream in=context.getContentResolver().openInputStream(selected);
                FileOutputStream out=new FileOutputStream(temp)){
                if(in==null)return "The selected file could not be read.";
                byte[] buffer=new byte[32768];
                int bytes=0,n;
                while((n=in.read(buffer))!=-1){
                    if(n<=0)throw new IOException();
                    if(n>LIMIT-bytes)return "The APK exceeds the 40 MB limit.";
                    out.write(buffer,0,n);bytes+=n;
                }
                if(bytes==0)return "This file is empty.";
            }
            PackageManager pm=context.getPackageManager();
            int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:
                    PackageManager.GET_SIGNATURES;
            PackageInfo installed=pm.getPackageInfo(context.getPackageName(),flags);
            PackageInfo next=pm.getPackageArchiveInfo(temp.getAbsolutePath(),flags);
            if(next==null)return "Android could not read the APK or its signing information.";
            if(!context.getPackageName().equals(next.packageName))return "This APK belongs to another app.";
            if(!sameSigners(installed,next))return "The signing certificate does not match. Do not install this file.";
            if(version(next)<=version(installed))return "This build is already installed or older. Choose a newer build.";
            if(next.applicationInfo==null || next.applicationInfo.minSdkVersion>Build.VERSION.SDK_INT)
                return "This APK requires a newer Android version.";
            return "Build "+version(next)+" is newer. Its app ID and signing certificate match. "
                    +"To continue, open the same file in Android Files and review the update prompt. "
                    +"Only the Android installer performs the final integrity check.";
        }catch(IOException | PackageManager.NameNotFoundException | RuntimeException ignored){
            return "The APK could not be checked. Choose a local file from a trusted source.";
        }finally{
            if(temp!=null && !temp.delete()){
                try(FileOutputStream ignored=new FileOutputStream(temp,false)){ /* Clear residual bytes. */ }
                catch(IOException | RuntimeException ignored){}
            }
        }
    }
}

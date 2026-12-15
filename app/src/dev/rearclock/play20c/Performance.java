package dev.rearclock.play20c;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Size;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.TreeSet;

/** Front launcher preferences and shortcuts. Never opens a camera device. */
final class Performance extends ScrollView {
    private static final int INK=0xfff7faff, SUB=0xffc5d2e6, DARK=0xff0b1524;
    private final Activity host;
    private final Crystal glass;
    private final Runnable onChanged;
    private final SharedPreferences prefs;
    private final int tint;
    private final LinearLayout body;
    private final Modes modes;
    private Button smooth,adaptive;
    private TextView description;

    private static final class Modes {
        int w,h;
        float preferred;
        final TreeSet<Integer> available=new TreeSet<>();
        Modes(Activity host) {
            try {
                Display d=host.getWindowManager().getDefaultDisplay();
                if (d==null || !d.isValid() || d.getDisplayId()!=Display.DEFAULT_DISPLAY) return;
                Display.Mode base=d.getMode();
                w=base.getPhysicalWidth(); h=base.getPhysicalHeight();
                for (Display.Mode m:d.getSupportedModes()) {
                    if (m.getPhysicalWidth()!=w || m.getPhysicalHeight()!=h) continue;
                    float rate=m.getRefreshRate();
                    if (!(rate>0) || !Float.isFinite(rate)) continue;
                    available.add(Math.round(rate));
                    if (rate<=90f && rate>preferred) preferred=rate;
                }
            } catch (RuntimeException unavailable) { preferred=0; }
        }
        String label() {
            StringBuilder s=new StringBuilder();
            for (int hz:available) {
                if (s.length()>0) s.append(" / ");
                s.append(hz);
            }
            return s.length()>0?s.append(" Hz").toString():"System default";
        }
    }
    /** A window preference only. Android decides the resulting display timing. */
    static void apply(Activity host) {
        if (host==null || host.isFinishing() || host.isDestroyed()) return;
        boolean smooth=host.getSharedPreferences("appearance",Context.MODE_PRIVATE).getBoolean("smooth",true);
        float rate=smooth?new Modes(host).preferred:0f;
        Window window=host.getWindow();
        WindowManager.LayoutParams params=window.getAttributes();
        if (params.preferredRefreshRate!=rate) {
            params.preferredRefreshRate=rate;
            window.setAttributes(params);
        }
    }
    Performance(Activity host,Crystal glass,Runnable onChanged,Runnable done) {
        super(host);
        this.host=host;
        this.glass=glass;
        this.onChanged=onChanged;
        prefs=host.getSharedPreferences("appearance",Context.MODE_PRIVATE);
        int chosen=prefs.getInt("colour",0);
        tint=ClockFace.ACCENTS[chosen>=0 && chosen<ClockFace.ACCENTS.length?chosen:0];
        modes=new Modes(host);
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{0xff192b47,0xff0a1322,0xff080e18}));
        body=new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16),dp(14),dp(16),dp(28));
        addView(body,new FrameLayout.LayoutParams(-1,-2));
        LinearLayout head=group(body,true,0);
        TextView title=text(head,"Display & camera",24,INK,true,0);
        title.setLetterSpacing(-.04f);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        Button close=button("Done",v->done.run());
        style(close,false);
        close.setTextColor(tint);
        head.addView(close,new LinearLayout.LayoutParams(dp(74),-2));

        LinearLayout screen=card(15);
        text(screen,"Home screen refresh rate",17,INK,true,0);
        TextView hz=text(screen,modes.label(),modes.available.size()<=2?31:23,tint,true,7);
        hz.setLetterSpacing(-.035f);
        if (modes.w>0 && modes.h>0)
            text(screen,modes.w+" × "+modes.h+" pixels  ·  Front display",13,SUB,false,1);
        if (modes.preferred>0) {
            LinearLayout options=group(screen,true,16);
            smooth=button("Smooth",v->choose(true));
            adaptive=button("Adaptive",v->choose(false));
            options.addView(smooth,weight(0));
            options.addView(adaptive,weight(8));
            description=text(screen,"",14,SUB,false,12);
            description.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
            state();
        }

        LinearLayout camera=card(13);
        text(camera,"Camera",18,INK,true,0);
        TextView facts=text(camera,"",14,SUB,false,5);
        facts.setVisibility(GONE);
        readCameras(host.getApplicationContext(),new WeakReference<>(facts));
        LinearLayout shots=group(camera,true,14);
        String[] names={"Photo","Video","Selfie"};
        for (int i=0;i<names.length;i++) {
            final int which=i;
            LinearLayout key=new LinearLayout(host);
            key.setOrientation(LinearLayout.VERTICAL);
            key.setGravity(Gravity.CENTER);
            key.setPadding(dp(2),dp(12),dp(2),dp(11));
            key.setBackground(surface(false,19));
            key.setContentDescription("Open "+names[i]+" camera");
            key.setFocusable(true);
            key.setOnClickListener(v->openCamera(which));
            key.addView(new CameraMark(host,i,tint),new LinearLayout.LayoutParams(dp(28),dp(28)));
            TextView caption=text(key,names[i],14,INK,true,5);
            caption.setGravity(Gravity.CENTER);
            caption.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            shots.addView(key,weight(i==0?0:7));
        }
        text(camera,"Your camera app controls the lens and shooting mode.",13,SUB,false,12);

        LinearLayout system=card(13);
        settingsRow(system,"sun","Display settings",Settings.ACTION_DISPLAY_SETTINGS);
        View rule=new View(host); rule.setBackgroundColor(0x30e5eeff);
        system.addView(rule,new LinearLayout.LayoutParams(-1,1));
        settingsRow(system,"battery","Battery settings",Intent.ACTION_POWER_USAGE_SUMMARY,
            Settings.ACTION_BATTERY_SAVER_SETTINGS);
    }
    private int dp(int d) { return Math.round(getResources().getDisplayMetrics().density*d); }
    private LinearLayout.LayoutParams weight(int left) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
        p.leftMargin=dp(left);
        return p;
    }
    private LinearLayout group(LinearLayout parent,boolean row,int gap) {
        LinearLayout g=new LinearLayout(host);
        g.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        g.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(gap);
        parent.addView(g,lp);
        return g;
    }
    private LinearLayout card(int gap) {
        LinearLayout v=group(body,false,gap);
        v.setPadding(dp(18),dp(17),dp(18),dp(17));
        v.setBackground(glass.pane(26,true));
        return v;
    }
    private TextView text(LinearLayout parent,String s,int sp,int colour,boolean emphasis,int gap) {
        TextView v=new TextView(host);
        v.setText(s); v.setTextColor(colour); v.setTextSize(sp);
        v.setLineSpacing(0,1.08f);
        v.setTypeface(KoggType.ui(emphasis));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(gap);
        parent.addView(v,lp);
        return v;
    }
    private RippleDrawable surface(boolean chosen,int radius) {
        int[] colours=chosen?new int[]{0xfff0ffff,tint}:new int[]{0x2ef7fdff,0x12aecaff};
        GradientDrawable paint=new GradientDrawable(GradientDrawable.Orientation.TL_BR,colours);
        paint.setCornerRadius(dp(radius));
        paint.setStroke(1,chosen?0x90ffffff:0x46ebf4ff);
        return new RippleDrawable(ColorStateList.valueOf(chosen?0x30071632:0x32ffffff),paint,null);
    }
    private Button button(String label,OnClickListener action) {
        Button v=new Button(host);
        v.setText(label); v.setTextSize(15); v.setTypeface(KoggType.ui(true));
        v.setAllCaps(false); v.setMinWidth(0); v.setMinimumWidth(0);
        v.setMinHeight(dp(48)); v.setPadding(dp(5),dp(7),dp(5),dp(7));
        v.setStateListAnimator(null); v.setOnClickListener(action);
        return v;
    }
    private void style(Button key,boolean selected) {
        key.setBackground(surface(selected,26));
        key.setSelected(selected);
        key.setTextColor(selected?DARK:INK);
    }
    private void choose(boolean fast) {
        prefs.edit().putBoolean("smooth",fast).apply();
        apply(host);
        state();
        if (onChanged!=null) onChanged.run();
    }
    private void state() {
        boolean fast=prefs.getBoolean("smooth",true);
        style(smooth,fast); style(adaptive,!fast);
        description.setText(fast?"KOGG-OS requests "+Math.round(modes.preferred)+
            " Hz on Home. Android may lower the rate to save battery.":
            "Android chooses the refresh rate on Home. Other apps keep their own settings.");
    }
    private void settingsRow(LinearLayout parent,String icon,String label,String... actions) {
        LinearLayout row=group(parent,true,0);
        row.setMinimumHeight(dp(52));
        row.setContentDescription(label);
        row.setFocusable(true);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x27ffffff),null,null));
        row.addView(new Glyph(host,icon,23,tint),new LinearLayout.LayoutParams(dp(25),dp(25)));
        text(row,label,16,INK,true,0).setLayoutParams(weight(12));
        row.addView(new Glyph(host,"right",19,SUB),new LinearLayout.LayoutParams(dp(23),dp(23)));
        row.setOnClickListener(v->{
            for (String action:actions) if (launch(new Intent(action))) return;
            if (!launch(new Intent(Settings.ACTION_SETTINGS))) unavailable("Settings");
        });
    }
    private boolean launch(Intent i) {
        if (i==null) return false;
        try { host.startActivity(i); return true; }
        catch (android.content.ActivityNotFoundException | SecurityException ignored) { return false; }
    }
    private void unavailable(String name) {
        Toast.makeText(host,name+" is unavailable on this phone.",Toast.LENGTH_SHORT).show();
    }
    private void openCamera(int which) {
        Intent intent=new Intent(which==1?MediaStore.INTENT_ACTION_VIDEO_CAMERA:MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
        // These optional hints are supported by some camera apps. No capture
        // action, output URI, shutter command or camera permission is involved.
        if (which==2) intent.putExtra("android.intent.extras.CAMERA_FACING",1)
                .putExtra("android.intent.extra.USE_FRONT_CAMERA",true);
        if (launch(intent)) return;
        if (which!=0 && launch(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))) return;
        for (String pkg:new String[]{"com.hihonor.camera","com.android.camera2","com.android.camera",
                "com.google.android.GoogleCamera"}) {
            if (launch(host.getPackageManager().getLaunchIntentForPackage(pkg))) return;
        }
        unavailable("Camera");
    }
    private static void readCameras(Context app,WeakReference<TextView> output) {
        new Thread(()->{
            CameraManager cameras=app.getSystemService(CameraManager.class);
            if (cameras==null) return;
            long back=0,front=0;
            try {
                for (String id:cameras.getCameraIdList()) {
                    try {
                        CameraCharacteristics c=cameras.getCameraCharacteristics(id);
                        Integer facing=c.get(CameraCharacteristics.LENS_FACING);
                        StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                        if (map==null || facing==null) continue;
                        long max=largest(map.getOutputSizes(ImageFormat.JPEG));
                        max=Math.max(max,largest(map.getHighResolutionOutputSizes(ImageFormat.JPEG)));
                        if (facing==CameraCharacteristics.LENS_FACING_BACK) back=Math.max(back,max);
                        if (facing==CameraCharacteristics.LENS_FACING_FRONT) front=Math.max(front,max);
                    } catch (CameraAccessException | RuntimeException unavailable) { /* Optional metadata. */ }
                }
            } catch (CameraAccessException | RuntimeException unavailable) { return; }
            if (back==0 && front==0) return;
            String result="Max JPEG  ·  "+(back>0?mp(back)+" rear":"")+
                (back>0 && front>0?"  /  ":"")+(front>0?mp(front)+" front":"");
            new Handler(Looper.getMainLooper()).post(()->{
                TextView v=output.get();
                if (v!=null) { v.setText(result); v.setVisibility(VISIBLE); }
            });
        },"KOGG-OS camera formats").start();
    }
    private static long largest(Size[] sizes) {
        long n=0;
        if (sizes!=null) for (Size s:sizes) n=Math.max(n,(long)s.getWidth()*s.getHeight());
        return n;
    }
    private static String mp(long pixels) {
        return String.format(Locale.getDefault(),"%.1f MP",pixels/1e6);
    }
    private static final class CameraMark extends View {
        final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int mode;
        CameraMark(Context context,int mode,int colour) {
            super(context); this.mode=mode; pen.setColor(colour);
            pen.setStrokeWidth(1.7f); pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeCap(Paint.Cap.ROUND); pen.setStrokeJoin(Paint.Join.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas c) {
            c.save(); c.scale(getWidth()/26f,getHeight()/26f);
            if (mode==1) {
                c.drawRoundRect(2,6,17,20,3,3,pen);
                Path lens=new Path(); lens.moveTo(17,11); lens.lineTo(24,7);
                lens.lineTo(24,19); lens.lineTo(17,15); c.drawPath(lens,pen);
            } else if (mode==2) {
                c.drawCircle(13,13,10.5f,pen); c.drawCircle(13,10,3.1f,pen);
                c.drawArc(6,15,20,26,191,158,false,pen);
            } else {
                Path body=new Path(); body.moveTo(6,7); body.lineTo(8,7); body.lineTo(10,4);
                body.lineTo(16,4); body.lineTo(18,7); body.lineTo(21,7);
                body.quadTo(24,7,24,10); body.lineTo(24,19); body.quadTo(24,22,21,22);
                body.lineTo(5,22); body.quadTo(2,22,2,19); body.lineTo(2,10);
                body.quadTo(2,7,6,7); c.drawPath(body,pen); c.drawCircle(13,14,4.3f,pen);
            }
            c.restore();
        }
    }
}

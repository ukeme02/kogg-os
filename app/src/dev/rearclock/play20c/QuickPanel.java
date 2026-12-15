package dev.rearclock.play20c;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/** Home's quick controls. Only explicit user actions can change device state. */
final class QuickPanel extends ScrollView {
    private static final int WHITE=0xfffbfcff, SOFT=0xffdae4f4, DARK=0xff102031;
    private static final int MUSIC=AudioManager.STREAM_MUSIC;
    private final Activity host;
    private final Crystal glass;
    private final Runnable camera;
    private final AudioManager audio;
    private final int accent;
    private final TextView battery, badge, volumeLabel, lightLabel;
    private final LinearLayout alerts;
    private final SeekBar volume, light;
    private final CameraManager cameras;
    private CameraManager.TorchCallback pending;
    private final Runnable timeout=()->{
        stopListening();
        note("Torch unavailable. Try Android Quick Settings.");
    };

    QuickPanel(Activity host, Crystal glass, Runnable close, Runnable inbox,
               Runnable personalisation, Runnable mini, Runnable camera, Runnable settings) {
        super(host);
        this.host=host;
        this.glass=glass;
        this.camera=camera;
        audio=host.getSystemService(AudioManager.class);
        cameras=host.getSystemService(CameraManager.class);
        int choice=host.getSharedPreferences("appearance",0).getInt("colour",0);
        accent=ClockFace.ACCENTS[Math.floorMod(choice,ClockFace.ACCENTS.length)];
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        LinearLayout body=box(false);
        body.setPadding(dp(17),dp(15),dp(17),dp(24));
        addView(body,new ScrollView.LayoutParams(-1,-2));

        LinearLayout header=row(body,0);
        LinearLayout heading=box(false);
        weight(header,heading,0);
        TextView title=label("Controls",29,WHITE,true);
        title.setLetterSpacing(-.04f);
        if (Build.VERSION.SDK_INT>=28) title.setAccessibilityHeading(true);
        heading.addView(title);
        LinearLayout power=row(heading,3);
        power.addView(icon("battery",18,accent),size(20,20));
        battery=label("",13,SOFT,false);
        battery.setPadding(dp(7),0,0,0);
        power.addView(battery);
        header.addView(orb("settings","Settings",settings),size(48,48));
        LinearLayout.LayoutParams end=size(48,48);
        end.setMarginStart(dp(8));
        header.addView(orb("close","Close controls",close),end);

        LinearLayout radios=row(body,18);
        weight(radios,radio("wifi","Internet",accent,()->open(
                Build.VERSION.SDK_INT>=29 ? Settings.Panel.ACTION_INTERNET_CONNECTIVITY : null,
                Settings.ACTION_WIFI_SETTINGS)),0);
        weight(radios,radio("bt","Bluetooth",0xffb9d6ff,
                ()->open(Settings.ACTION_BLUETOOTH_SETTINGS)),9);

        LinearLayout levels=box(false);
        levels.setBackground(glass.pane(25,false));
        levels.setPadding(dp(13),dp(12),dp(13),dp(3));
        body.addView(levels,gap(10));
        volumeLabel=levelHeader(levels,"sound","Media volume");
        volume=slider(levels,"Media volume",accent);
        View line=new View(host);
        line.setBackgroundColor(0x27ffffff);
        levels.addView(line,new LinearLayout.LayoutParams(-1,1));
        lightLabel=levelHeader(levels,"sun","Home brightness");
        lightLabel.setTextColor(0xffffdfae);
        lightLabel.setMinimumHeight(dp(48));
        lightLabel.setPadding(dp(6),0,dp(5),0);
        tap(lightLabel,null,14,()->{
            if (host.getWindow().getAttributes().screenBrightness<0) displaySettings();
            else {
                setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
                readBrightness();
            }
        });
        light=slider(levels,"Brightness for KOGG-OS Home only",0xffffdb9b);
        light.setMax(100);
        light.setMin(5);

        LinearLayout device=row(body,10);
        weight(device,tile("sound","Sound",()->open(
                Build.VERSION.SDK_INT>=29 ? Settings.Panel.ACTION_VOLUME : null,
                Settings.ACTION_SOUND_SETTINGS)),0);
        weight(device,tile("sun","Display",this::displaySettings),8);
        if (cameras!=null && host.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH))
            weight(device,tile("torch","Torch",this::toggleTorch),8);
        else weight(device,tile("battery","Battery",()->open(Intent.ACTION_POWER_USAGE_SUMMARY)),8);

        LinearLayout shortcuts=row(body,8);
        weight(shortcuts,tile("mini","Mini screen",mini),0);
        weight(shortcuts,tile("camera","Camera",camera),8);
        weight(shortcuts,tile("brush","Personalise",personalisation),8);

        alerts=row(body,10);
        alerts.setBackground(glass.pane(23,false));
        alerts.setMinimumHeight(dp(62));
        alerts.setPadding(dp(14),dp(8),dp(12),dp(8));
        alerts.addView(icon("bell",23,accent),size(28,28));
        weight(alerts,label("Notifications",15,WHITE,true),10);
        badge=label("",13,DARK,true);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(9),dp(4),dp(9),dp(4));
        badge.setMinWidth(dp(32));
        alerts.addView(badge);
        alerts.addView(icon("right",17,SOFT),size(24,24));
        tap(alerts,null,23,inbox);
        refresh();
    }

    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout.LayoutParams size(int w,int h){
        return new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h));
    }
    private LinearLayout.LayoutParams gap(int top){
        LinearLayout.LayoutParams p=size(-1,-2);
        p.topMargin=dp(top);
        return p;
    }
    private void weight(LinearLayout group,View v,int margin){
        LinearLayout.LayoutParams p=size(0,-2);
        p.weight=1;
        p.setMarginStart(dp(margin));
        group.addView(v,p);
    }
    private LinearLayout box(boolean horizontal){
        LinearLayout b=new LinearLayout(host);
        b.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        b.setGravity(horizontal?Gravity.CENTER_VERTICAL|Gravity.START:Gravity.START);
        return b;
    }
    private LinearLayout row(LinearLayout parent,int top){
        LinearLayout r=box(true);
        parent.addView(r,gap(top));
        return r;
    }
    private TextView label(String text,float sp,int color,boolean strong){
        TextView t=new TextView(host);
        t.setText(text);
        t.setTextSize(sp);
        t.setTypeface(KoggType.ui(strong));
        t.setIncludeFontPadding(false);
        t.setTextColor(color);
        t.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        return t;
    }
    private GradientDrawable rounded(int color,int radius){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }
    private void tap(View v,String description,int radius,Runnable action){
        if(description!=null)v.setContentDescription(description);
        v.setFocusable(true);
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(0x35ffffff),null,rounded(WHITE,radius)));
        v.setOnClickListener(x->action.run());
    }
    private View icon(String key,int side,int color){
        if ("camera".equals(key)||"torch".equals(key)) return new ToolIcon(key,side,color);
        return new Glyph(host,key,side,color);
    }
    private View orb(String key,String description,Runnable action){
        FrameLayout orb=new FrameLayout(host);
        orb.setBackground(glass.orb());
        orb.addView(icon(key,21,WHITE),new FrameLayout.LayoutParams(-1,-1));
        tap(orb,description,24,action);
        return orb;
    }
    private View radio(String key,String title,int color,Runnable action){
        LinearLayout card=box(true);
        card.setBackground(glass.pane(23,false));
        card.setMinimumHeight(dp(72));
        card.setPadding(dp(10),dp(8),dp(8),dp(8));
        View emblem=icon(key,22,color);
        emblem.setBackground(rounded((color&0xffffff)|0x24000000,22));
        card.addView(emblem,size(38,38));
        TextView name=label(title,15,WHITE,true);
        name.setMaxLines(1);
        name.setAutoSizeTextTypeUniformWithConfiguration(10,15,1,TypedValue.COMPLEX_UNIT_SP);
        name.setMinHeight(dp(30));
        weight(card,name,8);
        tap(card,title+" settings",23,action);
        return card;
    }
    private View tile(String key,String title,Runnable action){
        LinearLayout item=box(false);
        item.setGravity(Gravity.CENTER);
        item.setBackground(glass.pane(22,false));
        item.setMinimumHeight(dp(79));
        item.setPadding(dp(4),dp(9),dp(4),dp(8));
        item.addView(icon(key,24,WHITE),size(30,31));
        TextView name=label(title,13,WHITE,true);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(1);
        name.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,TypedValue.COMPLEX_UNIT_SP);
        item.addView(name,size(-1,25));
        tap(item,title,22,action);
        return item;
    }
    private TextView levelHeader(LinearLayout card,String key,String title){
        LinearLayout r=row(card,0);
        r.setMinimumHeight(dp(33));
        r.addView(icon(key,20,WHITE),size(26,26));
        weight(r,label(title,14,WHITE,true),7);
        TextView value=label("",13,accent,true);
        value.setPadding(0,0,dp(5),0);
        r.addView(value);
        return value;
    }
    private SeekBar slider(LinearLayout card,String description,int tint){
        SeekBar bar=new SeekBar(host);
        bar.setContentDescription(description);
        bar.setProgressTintList(ColorStateList.valueOf(tint));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(0x39ffffff));
        bar.setThumbTintList(ColorStateList.valueOf(tint));
        bar.setSplitTrack(false);
        bar.setPadding(dp(12),0,dp(12),0);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onStartTrackingTouch(SeekBar b){}
            @Override public void onProgressChanged(SeekBar b,int value,boolean user){
                if (!user) return;
                if (b==volume) {
                    try {
                        audio.setStreamVolume(MUSIC,value,0);
                        volumeLabel.setText(percent(value,b));
                    } catch (RuntimeException blocked) {
                        readVolume();
                        note("Use Android Sound controls for this device.");
                    }
                } else {
                    setBrightness(value/100f);
                    showBrightness(value);
                }
            }
            @Override public void onStopTrackingTouch(SeekBar b){
                if (b==volume) readVolume();
            }
        });
        card.addView(bar,size(-1,48));
        return bar;
    }

    /** Safe to call on resume and on changes to the launcher's alert count. */
    void refresh(){
        boolean enabled=Alerts.enabled(host);
        boolean connected=enabled && Alerts.connected();
        int count=connected?Alerts.count(host):0;
        String status=connected?Integer.toString(count):enabled?"Waiting":"Off";
        badge.setText(status);
        badge.setTextColor(count>0?DARK:SOFT);
        badge.setBackground(rounded(count>0?accent:0x20ffffff,16));
        alerts.setContentDescription("Notifications, "+status);
        BatteryManager bm=host.getSystemService(BatteryManager.class);
        try {
            int pct=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            battery.setText(pct>=0&&pct<=100 ? pct+"%"+(bm.isCharging()?" · Charging":" battery") : "Battery");
        } catch (RuntimeException unavailable) {battery.setText("Battery");}
        if (!volume.isPressed()) readVolume();
        if (!light.isPressed()) readBrightness();
    }
    private String percent(int value,SeekBar b){
        return Math.round((value-b.getMin())*100f/Math.max(1,b.getMax()-b.getMin()))+"%";
    }
    private void readVolume(){
        try {
            int max=audio.getStreamMaxVolume(MUSIC);
            int min=Build.VERSION.SDK_INT>=28 ? audio.getStreamMinVolume(MUSIC) : 0;
            volume.setMax(max);
            volume.setMin(min);
            volume.setProgress(audio.getStreamVolume(MUSIC));
            volume.setEnabled(max>min&&!audio.isVolumeFixed());
            volumeLabel.setText(volume.isEnabled()?percent(volume.getProgress(),volume):"Fixed");
        } catch (RuntimeException unavailable) {
            volume.setEnabled(false);
            volumeLabel.setText("Unavailable");
        }
    }
    private void readBrightness(){
        float value=host.getWindow().getAttributes().screenBrightness;
        if (value<0){
            int raw=128;
            try {raw=Settings.System.getInt(host.getContentResolver(),Settings.System.SCREEN_BRIGHTNESS,128);}
            catch(RuntimeException ignored){}
            light.setProgress(Math.round(100f*raw/255));
            lightLabel.setText("System");
            lightLabel.setContentDescription("Open system brightness settings");
        } else {
            light.setProgress(Math.round(value*100));
            showBrightness(light.getProgress());
        }
    }
    private void showBrightness(int value){
        lightLabel.setText(value+"% · Reset");
        lightLabel.setContentDescription(value+" percent. Follow system brightness");
    }
    private void setBrightness(float value){
        WindowManager.LayoutParams p=host.getWindow().getAttributes();
        p.screenBrightness=value;
        host.getWindow().setAttributes(p);
    }
    private void displaySettings(){open(Settings.ACTION_DISPLAY_SETTINGS);}
    private void open(String... actions){
        for (String action:actions) {
            if (action==null) continue;
            try {host.startActivity(new Intent(action));return;}
            catch(RuntimeException unavailable){/* Try the next supported settings page. */}
        }
        note("This setting is unavailable on this phone.");
    }
    private void note(String message){Toast.makeText(host,message,Toast.LENGTH_SHORT).show();}

    // Sample the actual torch state only on a tap. Never assume we own the flash.
    private void toggleTorch(){
        if (pending!=null) return;
        if (host.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
            new AlertDialog.Builder(host).setTitle("Torch")
                .setMessage("To use the torch here, allow camera access in KOGG-OS Camera. You can also use the torch in Android Quick Settings.")
                .setNegativeButton("Close",null)
                .setPositiveButton("Open camera",(d,which)->camera.run()).show();
            return;
        }
        try {
            for (String id:cameras.getCameraIdList()){
                CameraCharacteristics c=cameras.getCameraCharacteristics(id);
                if (Boolean.TRUE.equals(c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)) &&
                        Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK).equals(c.get(CameraCharacteristics.LENS_FACING))){
                    requestTorch(id);
                    return;
                }
            }
        } catch (CameraAccessException | RuntimeException unavailable){stopListening();}
        note("Torch unavailable. Try Android Quick Settings.");
    }
    private void requestTorch(String id){
        pending=new CameraManager.TorchCallback(){
            @Override public void onTorchModeChanged(String key,boolean on){
                if (pending!=this || !id.equals(key)) return;
                stopListening();
                if (!isAttachedToWindow() || !hasWindowFocus()) return;
                try {
                    cameras.setTorchMode(id,!on);
                    note(on?"Torch off":"Torch on");
                } catch(CameraAccessException | RuntimeException unavailable){note("Torch unavailable.");}
            }
            @Override public void onTorchModeUnavailable(String key){
                if (pending!=this || !id.equals(key)) return;
                stopListening();
                note("Torch unavailable. Close any app using the camera.");
            }
        };
        cameras.registerTorchCallback(pending,new Handler(Looper.getMainLooper()));
        postDelayed(timeout,1500);
    }
    private void stopListening(){
        removeCallbacks(timeout);
        CameraManager.TorchCallback current=pending;
        pending=null;
        if (current!=null) {
            try {cameras.unregisterTorchCallback(current);}
            catch(RuntimeException ignored){}
        }
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if (!focused) stopListening();
    }
    @Override protected void onDetachedFromWindow(){
        stopListening();
        super.onDetachedFromWindow();
    }

    /** Match the launcher's 24-unit line icons for the two hardware shortcuts. */
    private final class ToolIcon extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path outline=new Path();
        private final boolean photo;
        private final int side;
        ToolIcon(String key,int size,int color){
            super(QuickPanel.this.host);
            side=dp(size);
            photo="camera".equals(key);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            if (photo){
                outline.moveTo(4,6);outline.lineTo(7,6);outline.lineTo(9,3);outline.lineTo(15,3);
                outline.lineTo(17,6);outline.lineTo(20,6);outline.quadTo(22,6,22,8);
                outline.lineTo(22,18);outline.quadTo(22,20,20,20);outline.lineTo(4,20);
                outline.quadTo(2,20,2,18);outline.lineTo(2,8);outline.quadTo(2,6,4,6);
            } else {
                outline.moveTo(5,3);outline.lineTo(19,3);outline.lineTo(19,7);outline.lineTo(15.5f,11);
                outline.lineTo(15.5f,21);outline.lineTo(8.5f,21);outline.lineTo(8.5f,11);outline.lineTo(5,7);
            }
            outline.close();
        }
        @Override protected void onDraw(Canvas c){
            c.save();
            c.translate(getWidth()/2f,getHeight()/2f);
            c.scale(side/24f,side/24f);
            c.translate(-12,-12);
            c.drawPath(outline,paint);
            if (photo)c.drawCircle(12,13,4,paint);
            else {c.drawLine(5,7,19,7,paint);c.drawLine(12,13,12,15,paint);}
            c.restore();
        }
    }
}

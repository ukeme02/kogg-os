package dev.rearclock.play20c;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

/** The unlocked, visible front activity owns every camera and photo session.
 * Leaving the activity or switching rear pages stops the lens immediately. */
public final class RearCameraActivity extends Activity implements TextureView.SurfaceTextureListener,
        ShotEngine.Listener, CameraRoll.Listener {
    private static final int PERMISSION=703, PICK=704, WHITE=0xfff6f8ff, MUTED=0xffbcc9db;
    private enum Phase { READY, WAITING, OPENING, LIVE, SAVING, READING, REVIEW }
    private Phase phase=Phase.READY;
    private RearPanel panel;
    private TextureView texture;
    private ShotEngine engine;
    private CameraRoll roll;
    private Bitmap review;
    private TextView heading,status,tip,indicator;
    private Button start,photos,choose,rotate,flip,fitButton;
    private LinearLayout viewOptions;
    private boolean mirror,fillFrame,adjusting,reviewMirror;
    private android.content.SharedPreferences framing;
    private int accent,count,index,bufferWidth,bufferHeight,extraTurn;
    private boolean resumed,first,requesting,attached,full,blocked,waitingForSurface;
    private boolean cameraReady,frameReady;
    private final Runnable frameTimeout=()->idle("The back display has no image. Wake it and tap Start preview to retry.");
    private Uri picked;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final Runnable expire=()->idle("Camera paused. Tap Start preview when you are ready.");
    private final Runnable waiting=()->idle("Wake the mini screen and tap Start preview again.");

    static boolean unlocked(Context context){
        KeyguardManager k=context.getSystemService(KeyguardManager.class);
        PowerManager p=context.getSystemService(PowerManager.class);
        return k!=null && p!=null && p.isInteractive() && !k.isKeyguardLocked() && !k.isDeviceLocked();
    }
    static void open(Context context,boolean gallery){
        if(!unlocked(context))return;
        Intent intent=new Intent(context,RearCameraActivity.class).putExtra("gallery",gallery);
        if(!(context instanceof Activity))intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try{context.startActivity(intent);}
        catch(RuntimeException e){Toast.makeText(context,"Open Rear camera on KOGG-OS Home.",Toast.LENGTH_LONG).show();}
    }
    private boolean granted(){return checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED;}
    private int dp(float n){return Math.round(getResources().getDisplayMetrics().density*n);}
    private LinearLayout.LayoutParams row(int gap){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(gap);return lp;
    }
    private GradientDrawable surface(int colour,int r){
        GradientDrawable bg=new GradientDrawable();bg.setColor(colour);bg.setCornerRadius(dp(r));return bg;
    }
    private TextView text(LinearLayout parent,String s,int sp,int colour,int gap,boolean bold){
        TextView v=new TextView(this);v.setTypeface(KoggType.ui(bold));v.setTextColor(colour);
        v.setTextSize(sp);v.setText(s);v.setLineSpacing(dp(1),1.03f);parent.addView(v,row(gap));return v;
    }
    private Button action(LinearLayout parent,String name,boolean primary,Runnable listener){
        Button b=new Button(this);b.setText(name);b.setAllCaps(false);b.setTypeface(KoggType.ui(true));
        b.setTextSize(15);b.setTextColor(primary?0xff091122:WHITE);b.setMinHeight(dp(52));
        b.setStateListAnimator(null);b.setPadding(dp(12),dp(11),dp(12),dp(11));
        b.setBackground(surface(primary?accent:0x1bffffff,25));b.setOnClickListener(v->listener.run());
        parent.addView(b,row(10));return b;
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        first=state==null;
        engine=new ShotEngine(this,this);roll=new CameraRoll(this,this);
        framing=getSharedPreferences("viewfinder",MODE_PRIVATE);
        mirror=framing.getBoolean("flip",true);
        fillFrame=framing.getBoolean("fill",true);
        extraTurn=framing.getInt("rotation",0)&3;
        int tone=getSharedPreferences("appearance",MODE_PRIVATE).getInt("colour",0);
        accent=ClockFace.ACCENTS[Math.floorMod(tone,ClockFace.ACCENTS.length)];
        ScrollView root=new ScrollView(this);root.setFillViewport(true);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xff1c2b42,0xff0b0f18,0xff090d15}));
        root.setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
                    i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());return i;
        });
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22),dp(16),dp(22),dp(28));root.addView(body,new ScrollView.LayoutParams(-1,-2));
        LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);body.addView(top,row(0));
        TextView title=text(top,"Rear camera",24,WHITE,0,true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        Button done=action(top,"Done",false,this::finish);
        done.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        indicator=text(body,"",14,accent,14,true);
        LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20),dp(20),dp(20),dp(20));card.setBackground(surface(0x18ffffff,27));body.addView(card,row(18));
        card.addView(new Glyph(this,"camera",42,accent),new LinearLayout.LayoutParams(dp(52),dp(52)));
        heading=text(card,"Mini screen",23,WHITE,14,true);
        status=text(card,"",15,MUTED,9,false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        start=action(body,"Start preview",true,this::primary);
        viewOptions=new LinearLayout(this);
        body.addView(viewOptions,row(10));
        rotate=action(viewOptions,"Rotate",false,()->changeView(1));
        flip=action(viewOptions,"Flip",false,()->changeView(0));
        fitButton=action(viewOptions,"Fit",false,()->changeView(2));
        for(Button option:new Button[]{rotate,flip,fitButton}){
            option.setTextSize(14);option.setMinWidth(0);option.setMinimumWidth(0);
            option.setPadding(dp(2),dp(7),dp(2),dp(7));
            LinearLayout.LayoutParams box=new LinearLayout.LayoutParams(0,-2,1f);
            if(option!=rotate)box.leftMargin=dp(6);
            option.setLayoutParams(box);
        }
        photos=action(body,"Recent KOGG photos",false,this::recent);
        choose=action(body,"Choose a photo",false,this::pick);
        tip=text(body,"",14,MUTED,16,false);
        text(body,"Photos you take are saved in DCIM/KOGG-OS. Choosing a photo shares only that picture with the panel. Close this page to stop the camera.",13,MUTED,15,false);
        setContentView(root);Performance.apply(this);
        idle("Wake the mini screen and tap Start preview. Use the white shutter on the back to take a photo.");
    }

    private boolean bindPanel(){
        if(!resumed || isFinishing() || !unlocked(this))return false;
        if(attached)return panel==RearLink.cameraPanel();
        RearLink.page(this,RearPanel.CAMERA);
        panel=RearLink.cameraPanel();
        if(panel!=null){
            texture=new TextureView(panel.getContext());
            texture.setOpaque(false);texture.setAlpha(0);texture.setSurfaceTextureListener(this);
            texture.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            panel.attachCamera(this,texture);attached=true;
        }
        onRearChange();
        if(!attached)idle("Wake the mini screen, then try again.");
        return attached;
    }
    @Override protected void onResume(){
        super.onResume();resumed=true;
        RearLink.attach(this,this::onRearChange);
        bindPanel();
        if(picked!=null){
            Uri u=picked;picked=null;
            if(attached && unlocked(this)) {reading();roll.picked(u);}
        }else if(first){
            first=false;
            if(getIntent().getBooleanExtra("gallery",false))recent();
            else if(!granted())requestCamera();
            else if(attached)arm();
        }else if(granted() && phase==Phase.READY){
            blocked=false;idle("Tap Start preview and wake the mini screen. The shutter is on the back.");
        }
    }
    @Override protected void onPause(){
        resumed=false;attached=false;reset();
        if(panel!=null)panel.detachCamera(this,texture);
        if(texture!=null)texture.setSurfaceTextureListener(null);
        texture=null;panel=null;RearLink.detach(this);
        super.onPause();
    }
    @Override protected void onDestroy(){
        main.removeCallbacksAndMessages(null);reset();RearLink.detach(this);super.onDestroy();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused && resumed)onRearChange();
        else if(!focused && resumed){
            if(phase==Phase.LIVE || phase==Phase.OPENING || phase==Phase.WAITING)
                idle("Preview stopped while another window was open.");
            // Retain an unfinished save, but cover the image until focus returns.
            if(texture!=null)texture.setAlpha(0);
            redraw();
        }
    }
    void shutdown(){reset();if(!isFinishing())finish();}
    private void onRearChange(){
        if(!resumed || isFinishing())return;
        if(attached && panel!=RearLink.cameraPanel()){shutdown();return;}
        boolean awake=RearLink.awake(this);
        String label=panel==null?"Mini screen unavailable":awake?"Mini screen awake":"Mini screen asleep";
        if(!label.contentEquals(indicator.getText()))indicator.setText(label);
        if(!unlocked(this)){shutdown();return;}
        if(!awake && (phase==Phase.LIVE || phase==Phase.OPENING)){
            idle("Preview stopped when the mini screen went to sleep. Tap Start preview to resume.");
        }
        if(phase==Phase.WAITING && awake)startIfReady();
        redraw();
    }
    private void reset(){
        main.removeCallbacks(expire);main.removeCallbacks(waiting);
        main.removeCallbacks(frameTimeout);cameraReady=false;frameReady=false;
        phase=Phase.READY;waitingForSurface=false;full=false;review=null;count=0;
        adjusting=false;
        if(engine!=null)engine.close();if(roll!=null)roll.clear();
        if(texture!=null)texture.setAlpha(0);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void idle(String message){reset();show(Phase.READY,message);}
    private void show(Phase target,String message){
        phase=target;
        boolean live=target==Phase.LIVE,reviewing=target==Phase.REVIEW;
        boolean busy=target==Phase.SAVING || target==Phase.READING;
        heading.setText(live?"Viewfinder on back":target==Phase.WAITING?"Wake the mini screen":
                target==Phase.OPENING?"Opening camera":reviewing?"On the mini screen":
                target==Phase.SAVING?"Saving photo":target==Phase.READING?"Opening photo":"Ready when you are");
        status.setText(message);
        String label=target==Phase.READY?(!granted()?(blocked?"Camera permission settings":"Allow camera"):"Start preview"):
                reviewing?"Back to camera":busy?"Please wait":"Stop preview";
        start.setText(label);start.setEnabled(!busy);photos.setEnabled(!busy);choose.setEnabled(!busy);
        viewOptions.setVisibility(busy?View.GONE:View.VISIBLE);
        updateViewButtons();
        tip.setText(reviewing?"Tap the photo for a full view. Swipe up or down to browse recent photos.":
                "Tap the live image for Flip, Rotate and Fit. Fill crops the edges to cover the display. These controls do not change the saved file.");
        redraw();
    }
    private void redraw(){if(panel!=null)panel.invalidate();}
    private void updateViewButtons(){
        rotate.setContentDescription("Rotate view 90 degrees. Current correction "+(extraTurn*90)+" degrees");
        boolean flipped=phase==Phase.REVIEW?reviewMirror:mirror;
        flip.setContentDescription(flipped?"Remove horizontal flip":"Flip horizontally");
        flip.setSelected(flipped);
        flip.setTextColor(flipped?accent:WHITE);
        fitButton.setText(fillFrame?"Fit":"Fill");
        fitButton.setContentDescription(fillFrame?"Fit whole image on screen":"Fill screen and crop edges");
    }
    private void changeView(int control){
        if(control==0 && phase==Phase.REVIEW)reviewMirror=!reviewMirror;
        else if(control==0)mirror=!mirror;
        else if(control==1)extraTurn=(extraTurn+1)&3;
        else fillFrame=!fillFrame;
        framing.edit().putInt("rotation",extraTurn).putBoolean("flip",mirror).putBoolean("fill",fillFrame).apply();
        updateViewButtons();transform();redraw();
    }
    private void requestCamera(){
        if(requesting || !resumed || !unlocked(this))return;
        if(blocked){
            try{startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}
            catch(RuntimeException ignored){idle("Open Android Settings and allow camera access for KOGG-OS.");}
            return;
        }
        requesting=true;
        try{requestPermissions(new String[]{Manifest.permission.CAMERA},PERMISSION);}
        catch(RuntimeException e){requesting=false;idle("Open Camera permission in Android Settings.");}
    }
    @Override public void onRequestPermissionsResult(int code,String[] perms,int[] results){
        super.onRequestPermissionsResult(code,perms,results);
        if(code!=PERMISSION)return;
        requesting=false;
        blocked=!granted() && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
        idle(granted()?"Camera access allowed. Tap Start preview, then use the white shutter on the back.":
                "Camera access is off. You can still choose a photo for the rear screen.");
    }
    private void primary(){
        if(!resumed || !unlocked(this))return;
        if(phase==Phase.LIVE || phase==Phase.OPENING || phase==Phase.WAITING){idle("Camera stopped.");return;}
        if(phase==Phase.READING || phase==Phase.SAVING)return;
        if(!granted())requestCamera();else arm();
    }
    private boolean usable(){
        return resumed && attached && panel!=null && RearLink.cameraPanel()==panel && !isFinishing() && unlocked(this);
    }
    private void arm(){
        if(!bindPanel() || !usable())return;
        reset();
        show(Phase.WAITING,"Keep this page open. Wake the mini screen within 30 seconds to see the viewfinder.");
        main.postDelayed(waiting,30000);startIfReady();
    }
    private void startIfReady(){
        if(!usable() || !granted() || phase!=Phase.WAITING || !RearLink.awake(this) || !hasWindowFocus())return;
        if(texture.isAttachedToWindow() && !texture.isHardwareAccelerated()){
            idle("This display does not support the camera viewfinder.");return;
        }
        if(!texture.isAvailable() || texture.getSurfaceTexture()==null){
            // A zero-alpha TextureView can be skipped by the compositor until it is first visible.
            waitingForSurface=true;texture.setAlpha(.01f);texture.invalidate();return;
        }
        waitingForSurface=false;
        main.removeCallbacks(waiting);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        show(Phase.OPENING,"Starting the rear camera. The shutter becomes available when a frame arrives.");
        texture.setAlpha(1);
        engine.open(texture.getSurfaceTexture(),0);
    }
    @Override public void prepared(int w,int h,int rotation){
        bufferWidth=rotation%180==0?w:h;
        bufferHeight=rotation%180==0?h:w;
        transform();
    }
    private void transform(){
        if(texture==null || texture.getWidth()==0 || texture.getHeight()==0 || bufferWidth<=0 || bufferHeight<=0)return;
        // Camera2's TextureView transform already accounts for the sensor orientation.
        // Rotate the image first, mirror in upright UI coordinates, then apply panel mounting.
        float w=texture.getWidth(),h=texture.getHeight();
        boolean sideways=(panel.rotationTurns()&1)!=0;
        float fit=PreviewGeometry.scale(bufferWidth,bufferHeight,sideways?h:w,sideways?w:h,extraTurn,fillFrame);
        Matrix m=new Matrix();m.setTranslate(-w/2,-h/2);
        m.postScale(fit*bufferWidth/w,fit*bufferHeight/h);m.postRotate(90*extraTurn);
        if(mirror)m.postScale(-1f,1f);
        m.postRotate(90*panel.rotationTurns());
        m.postTranslate(w/2,h/2);texture.setTransform(m);
    }
    @Override public void live(){
        cameraReady=true;
        main.postDelayed(frameTimeout,4500);
        reveal();
    }
    private void reveal(){
        if(phase!=Phase.OPENING || !cameraReady || !frameReady)return;
        main.removeCallbacks(frameTimeout);
        if(!usable() || !RearLink.awake(this) || !granted() || !hasWindowFocus()){idle("Preview stopped.");return;}
        transform();texture.setAlpha(1);
        show(Phase.LIVE,"Tap the white shutter on the mini screen. Tap the live image to adjust the view.");
        main.postDelayed(expire,120000);
    }
    @Override public void photo(Uri uri){
        reset();if(!usable())return;
        show(Phase.READING,"Saved in DCIM/KOGG-OS. Loading your photo.");roll.review(uri);
    }
    @Override public void error(String message){if(!isFinishing())idle(message);}
    @Override public void onSurfaceTextureAvailable(SurfaceTexture st,int w,int h){if(waitingForSurface)startIfReady();}
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st,int w,int h){transform();}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st){
        if(resumed && !isFinishing() && (phase==Phase.OPENING || phase==Phase.LIVE))idle("Wake the mini screen to resume.");
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture st){
        if(phase==Phase.OPENING && !frameReady){frameReady=true;reveal();}
    }
    private void pick(){
        if(phase==Phase.SAVING || !bindPanel() || !usable())return;
        idle("Choose a photo on the front screen.");
        Intent intent=Build.VERSION.SDK_INT>=33 ? new Intent("android.provider.action.PICK_IMAGES").setType("image/*"):
                new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try{startActivityForResult(intent,PICK);}
        catch(RuntimeException noPicker){
            try{startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE),PICK);}
            catch(RuntimeException unavailable){idle("No photo picker is available.");}
        }
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==PICK && result==RESULT_OK && data!=null && data.getData()!=null &&
                "content".equals(data.getData().getScheme()))picked=data.getData();
    }
    private void reading(){
        reset();show(Phase.READING,"Loading the photo for the back display.");
    }
    private void recent(){
        if(phase==Phase.SAVING || !bindPanel() || !usable())return;
        reading();roll.recent();
    }
    void browse(int delta){
        if(phase!=Phase.REVIEW || !usable() || count<2)return;
        review=null;full=false;show(Phase.READING,"Loading photo…");roll.step(delta);
    }
    @Override public void loaded(Bitmap bitmap,int position,int total){
        if(!usable() || phase!=Phase.READING)return;
        review=bitmap;index=position;count=total;reviewMirror=false;
        show(Phase.REVIEW,"Photo "+(index+1)+" of "+total+". Wake the back display to view it.");
    }
    @Override public void unavailable(String reason){idle(reason);}
    private void label(Canvas c,String value,float x,float y,float size,float max,int colour){
        ink.setStyle(Paint.Style.FILL);ink.setTextAlign(Paint.Align.CENTER);
        ink.setTypeface(KoggType.ui(true));ink.setColor(colour);ink.setTextSize(size);
        float length=ink.measureText(value);if(length>max)ink.setTextSize(size*max/length);
        c.drawText(value,x,y-(ink.ascent()+ink.descent())*.5f,ink);
    }
    private void button(Canvas c,String value,float x,float y,float half,int bg,int text){
        ink.setStyle(Paint.Style.FILL);ink.setColor(bg);
        c.drawRoundRect(x-half,y-21,x+half,y+21,21,21,ink);
        label(c,value,x,y,15,half*2-12,text);
    }
    void drawRear(Canvas c,float w,float h,int colour){
        if(!usable() || !hasWindowFocus()){c.drawColor(Color.BLACK);return;}
        float mid=w/2,bottom=h-33;
        if(phase==Phase.LIVE || phase==Phase.SAVING){
            boolean active=phase==Phase.LIVE;
            if(active && adjusting){
                String[] commands={"Flip","Rotate",fillFrame?"Fit":"Fill"};
                for(int i=0;i<3;i++)button(c,commands[i],w*(i+.5f)/3f,32,w/6f-4,
                        i==0&&mirror?colour:0xd00b1728,i==0&&mirror?0xff07121d:WHITE);
            }else if(!active){
                label(c,"Saving…",mid,h/2,18,w-30,WHITE);
            }
            if(!active)return;
            button(c,"Exit",43,bottom,35,0xc80b1728,WHITE);
            button(c,"Photos",w-43,bottom,36,0xc80b1728,WHITE);
            ink.setColor(0x94000000);c.drawCircle(mid,bottom,31,ink);
            ink.setStrokeWidth(2.5f);ink.setStyle(Paint.Style.STROKE);ink.setColor(WHITE);
            c.drawCircle(mid,bottom,27,ink);ink.setStyle(Paint.Style.FILL);c.drawCircle(mid,bottom,21,ink);
            return;
        }
        c.drawColor(0xff07101d);
        if(phase==Phase.REVIEW && review!=null){
            int degrees=extraTurn*90;
            float x=review.getWidth(),y=review.getHeight();
            float fit=PreviewGeometry.scale(x,y,w,h,extraTurn,fillFrame);
            c.save();c.translate(mid,h/2);if(reviewMirror)c.scale(-1,1);c.rotate(degrees);c.scale(fit,fit);
            ink.setStyle(Paint.Style.FILL);ink.setColor(WHITE);c.drawBitmap(review,-x/2,-y/2,ink);c.restore();
            if(full)return;
            ink.setColor(0x97000000);c.drawRoundRect(mid-40,6,mid+40,32,13,13,ink);
            label(c,(index+1)+" / "+count,mid,19,14,68,WHITE);
            if(count>1){
                button(c,"‹",29,h/2,20,0xbe07101d,WHITE);button(c,"›",w-29,h/2,20,0xbe07101d,WHITE);
            }
            button(c,"Exit",mid-55,bottom,48,0xd01c2535,WHITE);
            button(c,"Camera",mid+55,bottom,48,colour,0xff0d1421);
            return;
        }
        boolean ready=phase==Phase.READY;
        String title=ready?"Rear camera":phase==Phase.READING?"Opening photo":"Starting…";
        label(c,title,mid,h/2-36,22,w-24,WHITE);
        label(c,ready?(granted()?"Tap Start for preview":"Allow on front"):"Keep phone unlocked",mid,h/2-2,14,w-24,colour);
        if(ready){
            button(c,"Photos",mid-55,h/2+49,49,0xff23324d,WHITE);
            button(c,granted()?"Start":"Allow",mid+55,h/2+49,49,colour,0xff07121d);
        }
    }
    private Phase touchPhase;
    void rearDown(){touchPhase=phase;}
    void rearTap(float x,float y,float w,float h){
        if(!usable() || !hasWindowFocus() || touchPhase!=phase || !RearLink.awake(this))return;
        float mid=w/2,bottom=h-33;
        if(phase==Phase.LIVE){
            if(Math.hypot(x-mid,y-bottom)<31 && granted()){
                main.removeCallbacks(expire);texture.setAlpha(0);
                show(Phase.SAVING,"Saving the photo…");engine.snap();
            }else if(Math.abs(y-bottom)<24){
                if(Math.abs(x-43)<36)shutdown();else if(Math.abs(x-w+43)<36)recent();
            }else if(adjusting && y>=8 && y<=56)changeView(Math.min(2,(int)(x*3f/w)));
            else{adjusting=!adjusting;redraw();}
        }else if(phase==Phase.REVIEW){
            if(full){full=false;redraw();return;}
            if(Math.abs(y-bottom)<24 && Math.abs(x-mid)<108){
                if(x<mid)shutdown();else primary();
            }else if(count>1 && Math.abs(y-h/2)<27 && (x<53 || x>w-53))browse(x<mid?-1:1);
            else{full=true;redraw();}
        }else if(phase==Phase.READY && Math.abs(y-h/2-49)<25 && Math.abs(x-mid)<108){
            if(x<mid)recent();else primary();
        }
    }
}

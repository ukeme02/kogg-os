package dev.rearclock.play20c;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Display;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;
import android.widget.FrameLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Calendar;
import java.util.Locale;
import java.text.SimpleDateFormat;
import java.util.function.Consumer;

/** Five touch pages. Camera frames only exist while the camera host is in front. */
final class RearPanel extends FrameLayout {
    private static final int BLACK=0xff071626, WHITE=0xfffbfcff, SOFT=0xffdfebff, DIM=0x65c4d9ff;
    private static final String[][] EXAMPLES={
        {"Messages","Ada","Meet at the café at 4?"},
        {"Calendar","Studio session","Starts in 15 minutes"},
        {"Phone","Missed call","Just now"}
    };
    private final ClockFace clock;
    private final PocketTools tools=new PocketTools();
    static final int CAMERA=4, PAGE_COUNT=5;
    private RearCameraActivity camera;
    private int downPage;
    void attachCamera(RearCameraActivity host,android.view.TextureView view) {
        if(preview || current!=CAMERA)return;
        camera=host;
        clearPopup();
        addView(view,new LayoutParams(-1,-1));
        invalidate();
    }
    void detachCamera(RearCameraActivity host,android.view.TextureView view) {
        if(view!=null && view.getParent()==this)removeView(view);
        if(camera==host)camera=null;
        invalidate();
    }
    int rotationTurns(){return turns;}
    private final boolean preview;
    private final AudioManager audio;
    private final KeyguardManager keyguard;
    private final Matrix pose=new Matrix(), inverse=new Matrix();
    private final TextPaint pen=new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private Typeface regular=KoggType.ui(false);
    private Typeface bold=KoggType.ui(true);
    private final float[] point=new float[2];
    private int current,index,turns,accent=ClockFace.ACCENTS[0];
    private int listPage,groupIndex=-1;
    private long selection;
    // The action must match the exact preview frame. Never look it up by row.
    private volatile Alerts.Item renderedTarget;
    private Consumer<Alerts.Item> replyListener;
    private final Path screenMask=new Path();
    private Shader floor,aurora,rimLight;
    private float width=296,height=240,downX,downY;
    private boolean watching,blank,dragged,closedByHold;
    private Runnable callback,closeListener;
    private final Runnable closeHold=()->{
        if (!dragged && closeListener!=null && isAttachedToWindow()) {
            closedByHold=true;
            closeListener.run();
        }
    };
    private String feedback="";
    private long until;
    // An opaque ID only. Never store a popup's text, sender or pending intents.
    private static long lastPopup;
    private long popupId,popupUntil;
    private int popupGeneration,downGeneration;
    private boolean sampleQueued,sampleVisible,downOnPopup;
    private float popupHeight;
    private final Runnable expirePopup=()->{ clearPopup(); invalidate(); };
    private final BroadcastReceiver privacy=new BroadcastReceiver() {
        @Override public void onReceive(Context ctx,Intent event) {
            blank=Intent.ACTION_SCREEN_OFF.equals(event.getAction());
            if(blank && camera!=null)camera.shutdown();
            clearSelection();
            invalidate();
        }
    };
    RearPanel(Context context,boolean preview) {
        super(context);
        this.preview=preview;
        keyguard=getContext().getSystemService(KeyguardManager.class);
        audio=preview?null:getContext().getSystemService(AudioManager.class);
        clock=new ClockFace(context,preview);
        addView(clock,new LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT));
        clock.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClickable(true);
        setFocusable(true);
        describePage();
    }
    void configure(int face,int tint,int turns,boolean format24) {
        regular=KoggType.ui(false);
        bold=KoggType.ui(true);
        this.turns=turns & 3;
        accent=ClockFace.ACCENTS[tint];
        clock.setQuarterTurns(this.turns);
        clock.configure(face,tint,format24,false);
        orient();
        invalidate();
    }
    void refreshAlerts() { renderedTarget=null; postInvalidate(); }
    void samplePopup() {
        if (preview) return;
        clearPopup();
        sampleQueued=true;
        postInvalidate();
    }
    private boolean hasPopup() { return sampleVisible || popupId!=0; }
    private boolean popupsEnabled() {
        return getContext().getSharedPreferences("appearance",Context.MODE_PRIVATE).getBoolean("popups",true);
    }
    private void clearPopup() {
        if (hasPopup()) popupGeneration++;
        removeCallbacks(expirePopup);
        popupId=0; sampleVisible=false; popupUntil=0;
    }
    private void startPopup(long id,boolean sample) {
        removeCallbacks(expirePopup);
        popupGeneration++;
        popupId=id; sampleVisible=sample;
        if (!sample) lastPopup=id;
        popupUntil=SystemClock.elapsedRealtime()+6000;
        postDelayed(expirePopup,6000);
    }
    // RearLink calls refreshAlerts on both notification and display-state changes.
    // Start the six visible seconds on the first active frame, never while asleep.
    private Alerts.Item updatePopup() {
        if (preview) return null;
        if (hasPopup() && SystemClock.elapsedRealtime()>=popupUntil) clearPopup();
        Display panel=getDisplay();
        if (panel==null || panel.getState()!=Display.STATE_ON || !isShown() || getWindowVisibility()!=VISIBLE) {
            if (hasPopup()) clearPopup();
            return null;
        }
        if (sampleQueued) {
            sampleQueued=false;
            startPopup(0,true);
        }
        if (sampleVisible) return null;
        if (popupId==0 && !Alerts.hasUnseenPopup(lastPopup)) return null;
        long id=popupsEnabled()?Alerts.popupId(getContext()):0;
        if (id!=popupId && popupId!=0) clearPopup();
        if (id==0 || (id==lastPopup && popupId==0)) return null;
        for (Alerts.Item item:Alerts.items(getContext())) {
            if (item.id()==id) {
                if (popupId!=id) startPopup(id,false);
                return item;
            }
        }
        if (popupId!=0) clearPopup();
        return null;
    }
    void setReplyListener(Consumer<Alerts.Item> handler) { replyListener=handler; invalidate(); }
    private void clearSelection() { renderedTarget=null; groupIndex=-1; selection=0; until=0; index=0; }
    void setCallback(Runnable onPageChanged) { callback=onPageChanged; }
    void setCloseListener(Runnable onClose) { closeListener=onClose; }
    int page() { return current; }
    // Keep private notification data out of accessibility events and view metadata.
    private void describePage() {
        String summary=current==0?"Clock. Tap for alerts.":current==1?
            "Alerts. Tap an app to preview. Scroll up or down to browse.":current==2?
            "Media. Previous, play or pause, and next across the middle. Volume below.":current==CAMERA?
            "Rear camera. Tap Open for the camera or Photos to review. Swipe sideways to exit.":tools.description();
        setContentDescription((preview?"Preview. ":"")+"Page "+(current+1)+" of "+PAGE_COUNT+". "+summary);
    }
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setScrollable(true);
        info.addAction(new AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,"Previous page"));
        info.addAction(new AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,"Next page"));
        info.addAction(new AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK,"Next page"));
        if (current==1 || current==3) {
            String section=current==1?"alerts":"tool";
            info.addAction(new AccessibilityAction(AccessibilityAction.ACTION_SCROLL_UP.getId(),"Previous "+section));
            info.addAction(new AccessibilityAction(AccessibilityAction.ACTION_SCROLL_DOWN.getId(),"Next "+section));
        }
    }
    @Override public boolean performAccessibilityAction(int action,Bundle arguments) {
        if (isEnabled()) {
            if (action==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD ||
                    action==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action==AccessibilityNodeInfo.ACTION_CLICK) {
                clearPopup();
                setPage(current+(action==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD?-1:1));
                return true;
            }
            boolean up=action==AccessibilityAction.ACTION_SCROLL_UP.getId();
            if ((current==1 || current==3) && (up || action==AccessibilityAction.ACTION_SCROLL_DOWN.getId())) {
                clearPopup();
                if (current==1) browse(up?-1:1);
                else tools.swipe(up?-1:1);
                return true;
            }
        }
        return super.performAccessibilityAction(action,arguments);
    }
    void setPage(int page) {
        int dest=Math.floorMod(page,PAGE_COUNT);
        if (dest==current) return;
        if(current==CAMERA && camera!=null)camera.shutdown();
        if(dest==CAMERA)clearPopup();
        tools.unschedule();
        current=dest;
        clearSelection();
        listPage=0;
        clock.setVisibility(current==0?VISIBLE:INVISIBLE);
        describePage();
        invalidate();
        if (callback!=null) callback.run();
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!preview && !watching) {
            IntentFilter f=new IntentFilter(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_USER_PRESENT);
            f.addAction(Intent.ACTION_SCREEN_ON);
            if (android.os.Build.VERSION.SDK_INT>=33)
                getContext().registerReceiver(privacy,f,Context.RECEIVER_NOT_EXPORTED);
            else getContext().registerReceiver(privacy,f);
            watching=true;
        }
    }
    @Override protected void onDetachedFromWindow() {
        if(camera!=null)camera.shutdown();
        removeCallbacks(closeHold);
        tools.unschedule();
        clearPopup();
        clearSelection();
        if (watching) {
            getContext().unregisterReceiver(privacy);
            watching=false;
        }
        super.onDetachedFromWindow();
    }
    private boolean locked() {
        PowerManager power=getContext().getSystemService(PowerManager.class);
        return blank || power==null || !power.isInteractive() || keyguard==null
            || keyguard.isDeviceLocked() || keyguard.isKeyguardLocked();
    }
    private boolean detailsAllowed() {
        return !preview && !locked() && getContext().getSharedPreferences("appearance",Context.MODE_PRIVATE)
            .getBoolean("details",true);
    }
    private void orient() {
        if (getWidth()==0 || getHeight()==0) return;
        boolean swap=(turns&1)!=0;
        float w=swap?getHeight():getWidth(), h=swap?getWidth():getHeight();
        width=w>h?296:240; height=w>h?240:296;
        float scale=Math.min(w/width,h/height);
        pose.setTranslate(-width/2,-height/2);
        pose.postScale(scale,scale);
        pose.postRotate(90*turns);
        pose.postTranslate(getWidth()*.5f,getHeight()*.5f);
        pose.invert(inverse);
        screenMask.reset();
        screenMask.addRoundRect(0,0,width,height,preview?34:0,preview?34:0,Path.Direction.CW);
        floor=new LinearGradient(0,0,width*.9f,height,
            new int[]{0xff0c2351,0xff091530,0xff060e20},null,Shader.TileMode.CLAMP);
        aurora=new RadialGradient(width*.15f,height*.22f,width*.82f,
            new int[]{0xad318df7,0x463769fb,0x00205efb},null,Shader.TileMode.CLAMP);
        rimLight=new RadialGradient(width*.99f,height*.78f,width*.65f,
            new int[]{(accent & 0xffffff)|0x56000000,0x303470cf,0x00248fde},null,Shader.TileMode.CLAMP);
    }
    private void background(Canvas c) {
        if (floor==null) orient();
        c.clipPath(screenMask);
        fill(WHITE);
        pen.setShader(floor); c.drawRect(0,0,width,height,pen);
        pen.setShader(aurora); c.drawRect(0,0,width,height,pen);
        pen.setShader(rimLight); c.drawRect(0,0,width,height,pen);
        pen.setShader(null);
    }
    private void glass(Canvas c,float x,float y,float w,float h,float r) {
        box(c,x+.5f,y+3,w-1,h,r,0x38041124);
        fill(WHITE);
        pen.setShader(new LinearGradient(x,y,x+w*.18f,y+h,0x3df4fbff,0x140e2762,Shader.TileMode.CLAMP));
        c.drawRoundRect(x,y,x+w,y+h,r,r,pen);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(1.15f);
        pen.setShader(new LinearGradient(x,y,x+w*.3f,y+h,
            new int[]{0xafffffff,0x23deedff,0x46abd0ff},null,Shader.TileMode.CLAMP));
        c.drawRoundRect(x,y,x+w,y+h,r,r,pen);
        pen.setShader(null);
    }
    private void jewel(Canvas c,float x,float y,float w,float h) {
        float r=h/2;
        box(c,x-2,y+2,w+4,h+2,r+2,0x40051324);
        fill(WHITE);
        pen.setShader(new LinearGradient(x,y,x+w*.18f,y+h,
            new int[]{0xfff7ffff,accent,accent},new float[]{0,.58f,1},Shader.TileMode.CLAMP));
        c.drawRoundRect(x,y,x+w,y+h,r,r,pen);
        pen.setShader(null);
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
        super.onSizeChanged(w,h,oldW,oldH);
        orient();
    }
    private void fill(int colour) {
        pen.setColor(colour);
        pen.setStyle(Paint.Style.FILL);
    }
    private void box(Canvas c,float x,float y,float w,float h,float radius,int colour) {
        fill(colour);
        c.drawRoundRect(x,y,x+w,y+h,radius,radius,pen);
    }
    private void stroke(Canvas c,float x,float y,float xx,float yy,float size,int colour) {
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeWidth(size);
        pen.setColor(colour);
        c.drawLine(x,y,xx,yy,pen);
    }
    private void text(Canvas c,String str,float x,float y,float max,float size,int colour,boolean strong,boolean left) {
        if (TextUtils.isEmpty(str)) return;
        fill(colour);
        pen.setTextAlign(left?Paint.Align.LEFT:Paint.Align.CENTER);
        pen.setTextSize(size);
        pen.setTypeface(strong?bold:regular);
        if (!left) {
            float measured=pen.measureText(str);
            if(measured>max)pen.setTextSize(Math.max(size*.78f, size*(max-1)/measured));
        }
        String line=TextUtils.ellipsize(str.replace('\n',' ').replace('\r',' '),pen,max,TextUtils.TruncateAt.END).toString();
        c.drawText(line,x,y-(pen.ascent()+pen.descent())/2,pen);
    }
    private void centre(Canvas c,String str,float x,float y,float max,float size,int colour) {
        text(c,str,x,y,max,size,colour,true,false);
    }
    private void showFeedback(String message) {
        feedback=message; until=SystemClock.uptimeMillis()+1400;
        invalidate(); postInvalidateDelayed(1410);
    }
    @Override protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        c.save();
        c.concat(pose);
        if(current==CAMERA){
            if(camera!=null && !locked()){
                camera.drawRear(c,width,height,accent);
                c.restore();
                return;
            }
            background(c);
            float cx=width/2, cy=height/2;
            glass(c,cx-34,cy-86,68,50,14);
            fill(WHITE);c.drawCircle(cx,cy-61,16,pen);
            fill(BLACK);c.drawCircle(cx,cy-61,12,pen);
            fill(accent);c.drawCircle(cx+4,cy-65,4,pen);
            centre(c,"Rear camera",cx,cy-12,width-22,21,WHITE);
            String instruction=preview?"Use setup below":locked()?"Unlock on front":"Tap to begin";
            centre(c,SystemClock.uptimeMillis()<until?feedback:instruction,cx,cy+16,width-16,14,SOFT);
            glass(c,12,cy+37,cx-17,46,22);
            jewel(c,cx+5,cy+37,cx-17,46);
            centre(c,"Photos",cx/2+4,cy+60,cx-26,16,WHITE);
            centre(c,"Open",cx+cx/2-4,cy+60,cx-26,16,BLACK);
            drawDots(c);c.restore();return;
        }
        Alerts.Item incoming=updatePopup();
        if (sampleVisible) {
            if (current!=0) background(c);
            drawPopup(c,null);
            c.restore();
            return;
        }
        float mid=width/2;
        if (current!=0) background(c);
        if (current==0) {
            int count=preview?EXAMPLES.length:Alerts.count(getContext());
            if (count>0) {
                String num=preview?"Demo":count>99?"99+":Integer.toString(count);
                float bw=preview?50:35;
                float y=height-(width<height?14:17);
                box(c,width-bw-21,y-9,bw,18,9,accent);
                centre(c,num,width-bw/2-21,y,bw-5,preview?11:12,BLACK);
            }
        } else if (current==1) {
            drawAlerts(c);
        } else if (current==2) {
            drawMedia(c);
            if (isShown() && !preview) postInvalidateDelayed(1200);
        } else tools.draw(c);
        drawDots(c);
        if (incoming!=null) drawPopup(c,incoming);
        c.restore();
    }
    private void drawDots(Canvas c){
        for(int i=0;i<PAGE_COUNT;i++){
            boolean selected=i==current;
            float x=width*.5f+18*(i-(PAGE_COUNT-1)*.5f);
            box(c,x-(selected?6:3),height-13,selected?12:6,6,3,selected?accent:DIM);
        }
    }
    private void drawPopup(Canvas c,Alerts.Item item) {
        boolean sample=item==null;
        boolean reveal=sample?!locked():detailsAllowed();
        String app=sample?"Sample · Messages":item.app;
        String title=!reveal?"New message":sample?"Ada":item.title;
        String body=!reveal?"":sample?"Meet at the café at 4?":item.body;
        boolean excerpt=!TextUtils.isEmpty(body);
        popupHeight=excerpt?125:86;
        float top=14;
        box(c,0,0,width,height,0,0x57000613);
        box(c,11,top+4,width-22,popupHeight,24,0x86020c20);
        box(c,11,top,width-22,popupHeight,24,0xff102447);
        glass(c,11,top,width-22,popupHeight,24);
        messageIcon(c,38,top+26,0);
        text(c,app,62,top+26,width-106,15,accent,true,true);
        if (!sample) chevron(c,width-30,top+26,1,SOFT);
        text(c,TextUtils.isEmpty(title)?"New message":title,26,top+61,width-52,20,WHITE,true,true);
        if (excerpt) drawExcerpt(c,body,26,top+87,width-52,2);
    }
    private void popupTap(float x,float y) {
        long id=popupId;
        boolean detail=!sampleVisible && id!=0 && SystemClock.elapsedRealtime()<popupUntil &&
            x>=11 && x<=width-11 && y>=14 && y<=14+popupHeight;
        clearPopup();
        invalidate();
        if (!detail || !popupsEnabled() || Alerts.popupId(getContext())!=id) return;
        Inbox list=new Inbox();
        for (int g=0;g<list.groups.size();g++) {
            ArrayList<Integer> group=list.groups.get(g);
            for (int i=0;i<group.size();i++) {
                if (list.id(group.get(i))==id) {
                    setPage(1);
                    list.select(g,i);
                    return;
                }
            }
        }
    }
    // Build a fresh grouping for each draw or gesture. Only a non-content ID
    // survives a frame, so a removed alert can never launch its replacement.
    private final class Inbox {
        final List<Alerts.Item> items=preview?null:Alerts.items(getContext());
        final ArrayList<ArrayList<Integer>> groups=new ArrayList<>();
        Inbox() {
            LinkedHashMap<String,ArrayList<Integer>> buckets=new LinkedHashMap<>();
            for (int i=0;i<(preview?EXAMPLES.length:items.size());i++) {
                String name=preview?name(i):items.get(i).publisher;
                ArrayList<Integer> bucket=buckets.get(name);
                if (bucket==null) {
                    bucket=new ArrayList<>();
                    buckets.put(name,bucket);
                    groups.add(bucket);
                }
                bucket.add(i);
            }
        }
        String name(int at) { return preview?EXAMPLES[at][0]:items.get(at).app; }
        long id(int at) { return preview?at+1:items.get(at).id(); }
        int pages() { return Math.max(1,(groups.size()+rows()-1)/rows()); }
        void select(int group,int offset) {
            renderedTarget=null;
            groupIndex=group;
            index=offset;
            selection=id(groups.get(group).get(offset));
            listPage=group/rows();
            until=0;
        }
        int resolve() {
            if (groupIndex<0) return -1;
            for (int g=0;g<groups.size();g++) {
                ArrayList<Integer> group=groups.get(g);
                for (int i=0;i<group.size();i++) {
                    if (id(group.get(i))==selection) {
                        groupIndex=g; index=i; listPage=g/rows();
                        return group.get(i);
                    }
                }
            }
            clearSelection();
            return -1;
        }
    }
    private int rows() { return height>240?4:3; }
    private float rowPitch() { return (height-68)/rows(); }
    private void chevron(Canvas c,float x,float y,int dir,int colour) {
        stroke(c,x-dir*3,y-6,x+dir*3,y,2.6f,colour);
        stroke(c,x+dir*3,y,x-dir*3,y+6,2.6f,colour);
    }
    private void messageIcon(Canvas c,float x,float y,int row) {
        int[] colours={accent,0xffafc9ff,0xffc5bbff,0xffa6e4ff};
        int colour=colours[row%4];
        box(c,x-15,y-15,30,30,10,colour);
        box(c,x-9,y-7,18,12,5,BLACK);
        Path tail=new Path(); tail.moveTo(x-5,y+3); tail.lineTo(x-6,y+9);
        tail.lineTo(x+2,y+4); tail.close(); c.drawPath(tail,pen);
        fill(colour);
        for (int i=-1;i<=1;i++) c.drawCircle(x+i*4,y-1,1.15f,pen);
    }
    private void drawAlerts(Canvas c) {
        Inbox list=new Inbox();
        int at=list.resolve();
        if (at>=0) { drawDetail(c,list,at); return; }
        listPage=Math.min(listPage,list.pages()-1);
        float mid=width/2;
        text(c,preview?"Sample alerts":"Alerts",21,23,width-108,preview && width<height?18:21,WHITE,true,true);
        if (list.groups.isEmpty()) {
            boolean allowed=Alerts.enabled(getContext());
            glass(c,13,56,width-26,height-89,25);
            messageIcon(c,mid,height/2-25,0);
            centre(c,allowed?"All caught up":"Alerts are off",mid,height/2+10,width-38,21,WHITE);
            centre(c,allowed?"No active notifications":"Enable access on your phone",mid,height/2+39,width-36,14,SOFT);
            return;
        }
        if (list.pages()>1) {
            centre(c,(listPage+1)+" / "+list.pages(),width-49,23,73,15,SOFT);
        } else {
            int count=preview?EXAMPLES.length:list.items.size();
            centre(c,count+" new",width-47,23,72,15,SOFT);
        }
        float pitch=rowPitch();
        for (int row=0;row<rows();row++) {
            int pos=listPage*rows()+row;
            if (pos>=list.groups.size()) break;
            ArrayList<Integer> group=list.groups.get(pos);
            float top=46+pitch*row, y=top+(pitch-6)/2;
            glass(c,12,top,width-24,pitch-6,19);
            messageIcon(c,39,y,pos);
            text(c,list.name(group.get(0)),64,y,width-151,18,WHITE,true,true);
            String num=group.size()>99?"99+":String.valueOf(group.size());
            box(c,width-78,y-12,34,24,12,0x53233457);
            centre(c,num,width-61,y,32,14,WHITE);
            chevron(c,width-29,y,1,SOFT);
        }
    }
    private void mic(Canvas c,float x,float y) {
        box(c,x-4,y-11,8,15,4,BLACK);
        stroke(c,x-8,y-3,x-8,y,2,BLACK);
        stroke(c,x+8,y-3,x+8,y,2,BLACK);
        c.drawArc(x-8,y-8,x+8,y+8,0,180,false,pen);
        stroke(c,x,y+8,x,y+12,2,BLACK);
    }
    private void drawDetail(Canvas c,Inbox inbox,int at) {
        boolean allowed=detailsAllowed();
        Alerts.Item a=preview?null:inbox.items.get(at);
        int total=inbox.groups.get(groupIndex).size();
        String title=preview?EXAMPLES[at][1]:allowed?a.title:"New notification";
        String body=preview?EXAMPLES[at][2]:allowed?a.body:locked()?"Unlock to view details":"Details are hidden";
        boolean open=allowed && a.canOpen();
        boolean reply=allowed && replyListener!=null && a.canReply();
        renderedTarget=(open || reply)?a:null;
        glass(c,12,7,40,40,20);
        chevron(c,31,27,-1,WHITE);
        text(c,inbox.name(at),61,27,width-(preview||total>1?143:81),18,WHITE,true,true);
        if (preview) centre(c,"Sample",width-46,27,68,14,accent);
        else if (total>1) centre(c,(index+1)+" / "+total,width-45,27,72,14,SOFT);
        glass(c,12,55,width-24,height-130,21);
        text(c,TextUtils.isEmpty(title)?"Notification":title,27,79,width-54,20,WHITE,true,true);
        drawExcerpt(c,body,27,108,width-54,height>240?5:3);
        float y=height-47;
        if (SystemClock.uptimeMillis()<until) {
            centre(c,feedback,width/2,y,width-35,15,WHITE);
        } else if (open || reply) {
            float w=open&&reply?(width-34)/2:Math.min(width-34,168);
            float left=open&&reply?13:(width-w)/2;
            if (open) {
                glass(c,left,y-21,w,42,21);
                centre(c,"Open",left+w/2,y,w-18,17,WHITE);
            }
            if (reply) {
                float start=width-left-w;
                jewel(c,start,y-21,w,42);
                mic(c,start+w/2-28,y);
                centre(c,"Reply",start+w/2+12,y,w-37,17,BLACK);
            }
        } else {
            centre(c,preview?"Sample only":total>1?"Swipe up for next":locked()?"Phone locked":
                allowed?"No quick actions":"Private mode",width/2,y,width-32,15,SOFT);
        }
    }
    private void drawExcerpt(Canvas c,String body,float x,float y,float max,int lines) {
        if (TextUtils.isEmpty(body)) return;
        String remaining=body.replace('\n',' ').trim();
        pen.setTypeface(regular); pen.setTextSize(16);
        for (int i=0;i<lines && !remaining.isEmpty();i++) {
            int split=remaining.length();
            if (i<lines-1) {
                split=pen.breakText(remaining,true,max,null);
                if (split<remaining.length()) {
                    int space=remaining.lastIndexOf(' ',split);
                    if (space>split/2) split=space;
                }
            }
            if (split<=0) break;
            text(c,remaining.substring(0,split),x,y+i*20,max,16,SOFT,false,true);
            remaining=remaining.substring(split).trim();
        }
    }
    private void skip(Canvas c,float x,float y,int dir) {
        glass(c,x-27,y-27,54,54,27);
        c.save(); c.translate(x,y); c.scale(dir,1);
        fill(WHITE);
        Path p=new Path(); p.moveTo(-9,-10); p.lineTo(5,0); p.lineTo(-9,10); p.close();
        c.drawPath(p,pen); stroke(c,8,-9,8,9,3,WHITE);
        c.restore();
    }
    private void drawMedia(Canvas c) {
        float mid=width/2,y=height*.43f,vy=height-55;
        boolean playing=preview || (audio!=null && audio.isMusicActive());
        String label=preview?"Sample media":playing?"Playing":"Media";
        if (SystemClock.uptimeMillis()<until) centre(c,feedback,mid,31,width-28,16,accent);
        else {
            float mark=mid-(preview?74:48);
            for (int i=0;i<5;i++) {
                int size=i%2==0?4:8;
                stroke(c,mark+i*4,30-size,mark+i*4,30+size,2.6f,accent);
            }
            centre(c,label,mid+15,30,width-64,18,WHITE);
        }
        skip(c,mid-width*.31f,y,-1); skip(c,mid+width*.31f,y,1);
        jewel(c,mid-38,y-38,76,76);
        if (playing) {
            box(c,mid-11,y-13,8,26,3,BLACK);
            box(c,mid+3,y-13,8,26,3,BLACK);
        } else {
            fill(BLACK);
            Path p=new Path(); p.moveTo(mid-8,y-14); p.lineTo(mid+15,y); p.lineTo(mid-8,y+14); p.close();
            c.drawPath(p,pen);
        }
        float volume=.60f;
        if (audio!=null) volume=audio.getStreamVolume(AudioManager.STREAM_MUSIC)/
                (float)Math.max(1,audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        glass(c,14,vy-25,width-28,50,25);
        float span=width-140;
        box(c,70,vy-3,span,6,3,DIM);
        if (volume>0) box(c,70,vy-3,span*volume,6,3,accent);
        fill(WHITE); c.drawCircle(70+span*volume,vy,6,pen);
        for (int i=0;i<2;i++) {
            float x=i==0?40:width-40;
            stroke(c,x-7,vy,x+7,vy,3,WHITE);
            if (i==1) stroke(c,x,vy-7,x,vy+7,3,WHITE);
        }
    }
    private void mediaAction(float x,float y) {
        if (preview) {showFeedback("Preview only"); return;}
        if (audio==null) {showFeedback("Audio unavailable"); return;}
        try {
            if (Math.abs(y-(height-55))<31 && (x<68 || x>width-68)) {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    x<68?AudioManager.ADJUST_LOWER:AudioManager.ADJUST_RAISE,0);
            } else if (Math.abs(y-height*.43f)<43) {
                int code=x<width*.34f?KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                    x>width*.66f?KeyEvent.KEYCODE_MEDIA_NEXT:KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
                audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,code));
                audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,code));
            }
            invalidate(); postInvalidateDelayed(250);
        } catch (SecurityException denied) {showFeedback("Control unavailable");}
    }
    /** Session-local tools. Calculate elapsed time from the monotonic clock, even
     * when the display sleeps. Only request frames on a visible, awake panel. */
    private final class PocketTools {
        private final String[] tabs={"Timer","Watch","Month"};
        private final String[] weekdays={"M","T","W","T","F","S","S"};
        private final int[] presets={1,5,15};
        private final long[] accumulated={0,0},started={-1,-1};
        private final Runnable tick=()->{if(current==3) invalidate();};
        private final SimpleDateFormat monthLabel=new SimpleDateFormat("MMMM yyyy",Locale.US);
        private int tab,preset=1,monthOffset;
        void unschedule(){removeCallbacks(tick);}
        String description(){
            if(preview) return (tab==0?"Timer":tab==1?"Stopwatch":"Calendar")+". Scroll up or down to switch tools.";
            if(tab==2) return "Month calendar. Tap the arrows to change month. Tap the month to return to today.";
            return (tab==0?"Countdown timer. Choose one, five or fifteen minutes. ":"Stopwatch. ")+
                "Start or pause on the right. Reset on the left. Swipe up for more tools.";
        }
        private long duration(){return presets[preset]*60000L;}
        private long elapsed(long now){
            long total=accumulated[tab]+(started[tab]<0?0:now-started[tab]);
            if(tab==0 && total>=duration()){
                started[0]=-1;
                accumulated[0]=duration();
                return duration();
            }
            return total;
        }
        private String pair(long n){return n<10?"0"+n:Long.toString(n);}
        private String readout(long millis){
            long seconds=(millis+(tab==0?999:0))/1000;
            if(seconds>=3600) return (seconds/3600)+":"+pair(seconds/60%60)+":"+pair(seconds%60);
            return pair(seconds/60)+":"+pair(seconds%60);
        }
        private void select(int value){
            tab=Math.floorMod(value,3);until=0;
            describePage();
            invalidate();
        }
        void swipe(int direction){select(tab+direction);}
        private void reset(){accumulated[tab]=0;started[tab]=-1;}
        void tap(float x,float y){
            float mid=width*.5f;
            if(y<55){
                int i=(int)((x-11)/((width-22)/3));
                if(i>=0 && i<3) select(i);
                return;
            }
            if(preview){showFeedback("Preview only");return;}
            if(tab==2){
                if(y<99){
                    if(x<64) monthOffset=Math.max(-120,monthOffset-1);
                    else if(x>width-64) monthOffset=Math.min(120,monthOffset+1);
                    else monthOffset=0;
                    invalidate();
                }
                return;
            }
            long now=SystemClock.elapsedRealtime(),time=elapsed(now);
            if(tab==0 && time<duration() && Math.abs(y-(height-104))<23){
                if(started[0]>=0){showFeedback("Pause to change");return;}
                int i=(int)((x-12)/((width-24)/3));
                if(i>=0 && i<3){preset=i;reset();}
            }else if(Math.abs(y-(height-52))<25){
                if(x<mid-2) reset();
                else if(x>mid+2){
                    if(started[tab]>=0){accumulated[tab]=time;started[tab]=-1;}
                    else {
                        if(tab==0 && time>=duration()) reset();
                        started[tab]=now;
                    }
                }
            }else return;
            until=0;
            invalidate();
        }
        void draw(Canvas c){
            unschedule();
            float segment=(width-22)/3f;
            box(c,11,9,width-22,41,21,0x62071627);
            for(int i=0;i<3;i++){
                float left=11+segment*i;
                if(i==tab) box(c,left+1,10,segment-2,39,20,0x47ecf5ff);
                centre(c,tabs[i],left+segment/2,29,segment-5,15,i==tab?WHITE:SOFT);
            }
            if(tab==2){month(c);return;}
            long now=SystemClock.elapsedRealtime();
            long passed=preview?0:elapsed(now);
            long shown=tab==0?duration()-passed:passed;
            boolean running=started[tab]>=0;
            boolean finished=tab==0 && shown==0;
            float mid=width*.5f, row=height-52;
            String time=readout(shown)+(tab==1?"."+(shown%1000)/100:"");
            float timeSize=height>240?60:49;
            if(time.length()>5) timeSize=width>240?50:44;
            if(time.length()>7) timeSize=width>240?40:34;
            if(time.length()>9) timeSize=width>240?35:31;
            text(c,time,mid,tab==0?(height-64)*.5f:(height-51)*.5f,width-20,timeSize,
                finished?accent:WHITE,false,false);
            boolean hasFeedback=SystemClock.uptimeMillis()<until;
            if(tab==0){
                float y=height-104,piece=(width-24)/3;
                if(hasFeedback || finished)
                    centre(c,hasFeedback?feedback:"Time’s up",mid,y,width-32,17,accent);
                else for(int i=0;i<3;i++){
                    float left=12+piece*i;
                    box(c,left+3,y-17,piece-6,34,17,i==preset?0x48e2efff:0x220d213d);
                    centre(c,presets[i]+" min",left+piece*.5f,y,piece-9,15,i==preset?WHITE:SOFT);
                }
                float ratio=1f-passed/(float)duration();
                box(c,19,row-29,width-38,3,1.5f,0x42dbebff);
                if(ratio>0)box(c,19,row-29,(width-38)*ratio,3,1.5f,accent);
            }else{
                String detail=hasFeedback?feedback:preview?"Preview":running?"Running":passed>0?"Paused":"Stopwatch";
                centre(c,detail,mid,row-43,width-26,16,accent);
            }
            float w=mid-18;
            box(c,14,row-22,w,44,22,0x2ce9f3ff);
            box(c,mid+4,row-22,w,44,22,accent);
            centre(c,"Reset",14+w*.5f,row,w-10,17,WHITE);
            String label=preview?"Sample":running?"Pause":finished?"Again":passed>0?"Resume":"Start";
            centre(c,label,mid+4+w*.5f,row,w-10,17,BLACK);
            Display panel=getDisplay();
            if(running && panel!=null && panel.getState()==Display.STATE_ON && isShown() &&
                getWindowVisibility()==VISIBLE) {
                long next=tab==0?1000-(passed%1000):100-(passed%100);
                postDelayed(tick,Math.max(16,next));
            }
        }
        private void month(Canvas c){
            Calendar date=Calendar.getInstance();
            int today=monthOffset==0?date.get(Calendar.DAY_OF_MONTH):-1;
            date.set(Calendar.DAY_OF_MONTH,1);
            date.add(Calendar.MONTH,monthOffset);
            int first=(date.get(Calendar.DAY_OF_WEEK)+5)%7;
            int days=date.getActualMaximum(Calendar.DAY_OF_MONTH);
            float mid=width*.5f,col=(width-24)/7f,pitch=(height-132)/6f;
            if(preview){
                centre(c,SystemClock.uptimeMillis()<until?feedback:"Sample · "+monthLabel.format(date.getTime()),mid,76,width-28,17,WHITE);
            }else{
                chevron(c,34,76,-1,accent);
                chevron(c,width-34,76,1,accent);
                centre(c,monthLabel.format(date.getTime()),mid,76,width-96,width<height?16:17,WHITE);
            }
            for(int i=0;i<7;i++) centre(c,weekdays[i],12+col*(i+.5f),103,col,12,SOFT);
            for(int day=1;day<=days;day++){
                int i=first+day-1;
                float x=12+col*(i%7+.5f),y=112+pitch*(i/7+.5f);
                if(day==today){fill(accent);c.drawCircle(x,y,Math.min(12,pitch*.51f),pen);}
                centre(c,Integer.toString(day),x,y,col-2,height>240?15:13,day==today?BLACK:WHITE);
            }
        }
    }
    private void browse(int by) {
        Inbox list=new Inbox();
        if (list.resolve()>=0) {
            int n=list.groups.get(groupIndex).size();
            if (n>1) list.select(groupIndex,(index+by+n)%n);
            else if (list.groups.size()>1) list.select((groupIndex+by+list.groups.size())%list.groups.size(),0);
        } else listPage=(listPage+by+list.pages())%list.pages();
        until=0; invalidate();
    }
    private void alertTap(float x,float y) {
        if (groupIndex>=0 && x<60 && y<54) {
            clearSelection(); invalidate(); return;
        }
        Inbox list=new Inbox();
        if (groupIndex<0) {
            int pos=listPage*rows()+(int)((y-46)/rowPitch());
            if (x>=10 && x<=width-10 && y>=46 && y<height-22 && pos<list.groups.size()) {
                list.select(pos,0); invalidate();
            }
            return;
        }
        int at=list.resolve();
        if (at<0) { invalidate(); return; }
        if (y>55 && y<height-75 && list.groups.get(groupIndex).size()>1) { browse(1); return; }
        if (preview || !detailsAllowed() || Math.abs(y-height+47)>22 || SystemClock.uptimeMillis()<until) return;
        Alerts.Item target=renderedTarget;
        if (target==null || target.id()!=selection) { invalidate(); return; }
        boolean open=target.canOpen(), reply=replyListener!=null && target.canReply();
        float w=open&&reply?(width-34)/2:Math.min(width-34,168);
        float left=open&&reply?13:(width-w)/2;
        if (groupIndex<0 || target.id()!=selection || !target.stillCurrent(getContext()) || !detailsAllowed()) {
            clearSelection(); invalidate(); return;
        }
        if (reply && x>=width-left-w && x<=width-left) replyListener.accept(target);
        else if (open && x>=left && x<=left+w && !target.open(getContext())) showFeedback("Cannot open on phone");
    }
    private void tap(float x,float y) {
        if(current==CAMERA && camera!=null){
            if(!locked())camera.rearTap(x,y,width,height);
        } else if (y>height-24 && Math.abs(x-width/2)<9*PAGE_COUNT) {
            setPage((int)((x-width/2+9*PAGE_COUNT)/18));
        } else if(current==CAMERA){
            if(preview || locked() || y<height/2+34 || y>height/2+88)return;
            showFeedback("Check front screen");
            RearLink.launchRearCamera(x<width/2);
        } else if (current==0) {
            setPage(1);
        } else if (current==2) {
            mediaAction(x,y);
        } else if (current==3) {
            tools.tap(x,y);
        } else {
            alertTap(x,y);
        }
    }
    @Override public boolean onTouchEvent(MotionEvent event) {
        point[0]=event.getX(); point[1]=event.getY();
        inverse.mapPoints(point);
        float x=point[0],y=point[1],dx=x-downX,dy=y-downY;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (x<0 || y<0 || x>width || y>height) return false;
                downX=x; downY=y; dragged=false; closedByHold=false;
                downPage=current;
                if(current==CAMERA && camera!=null)camera.rearDown();
                downOnPopup=hasPopup(); downGeneration=popupGeneration;
                getParent().requestDisallowInterceptTouchEvent(true);
                if (!preview && closeListener!=null) postDelayed(closeHold,800);
                break;
            case MotionEvent.ACTION_MOVE:
                dragged|=Math.max(Math.abs(dx),Math.abs(dy))>19;
                if (dragged) removeCallbacks(closeHold);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                removeCallbacks(closeHold);
                dragged=true;
                break;
            case MotionEvent.ACTION_UP:
                removeCallbacks(closeHold);
                getParent().requestDisallowInterceptTouchEvent(false);
                if (closedByHold || current!=downPage) break;
                // Never pass a tap through a disappearing or replaced card to
                // the media, reply or launch actions underneath.
                if (downGeneration!=popupGeneration) break;
                if (downOnPopup || hasPopup()) {
                    if (dragged || Math.max(Math.abs(dx),Math.abs(dy))>19) {
                        clearPopup(); invalidate();
                    } else popupTap(x,y);
                    break;
                }
                if (Math.abs(dx)>30 && Math.abs(dx)>Math.abs(dy)) setPage(current+(dx<0?1:-1));
                else if (Math.abs(dy)>30 && current==1) browse(dy<0?1:-1);
                else if (Math.abs(dy)>30 && current==3) tools.swipe(dy<0?1:-1);
                else if (Math.abs(dy)>30 && current==CAMERA && camera!=null && !locked())camera.browse(dy<0?1:-1);
                else if (!dragged && Math.max(Math.abs(dx),Math.abs(dy))<=19) {
                    tap(x,y);
                    super.performClick();
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(closeHold);
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
        }
        return true;
    }
}

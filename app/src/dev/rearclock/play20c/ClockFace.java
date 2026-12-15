package dev.rearclock.play20c;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RadialGradient;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** A single adaptive canvas, shared by the preview and Android Presentation. */
final class ClockFace extends View {
    static final int[] ACCENTS = { 0xffacf6d0, 0xffffbf74, 0xffb5caff, 0xffffacc7, 0xfff3f4fa,
        0xffd2b4ff, 0xffff9989, 0xffffeb86 };
    static final String[] COLOURS = { "Mint", "Amber", "Sky", "Rose", "Ice", "Violet", "Coral", "Lemon" };
    static final String[] FACES = { "Stacked", "Analog", "Digital" };
    private static final Typeface[] FONTS = {
        Typeface.create("sans-serif-rounded", Typeface.BOLD),
        Typeface.create("sans-serif-light", Typeface.NORMAL),
        Typeface.create("serif", Typeface.NORMAL),
        Typeface.MONOSPACE,
        Typeface.create("sans-serif-condensed", Typeface.BOLD)
    };
    static final int FOLLOW_UI=5;
    static Typeface font(int index) { return index>=0 && index<FONTS.length ? FONTS[index] : KoggType.ui(true); }
    private static final int WHITE = 0xfff4f6fa, MUTED = 0xffc3c9d1;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Typeface normal=KoggType.ui(false), heavy=KoggType.ui(true);
    private final BatteryManager battery;
    private final boolean preview;
    private int face, accent, quarterTurns, backdrop;
    private Typeface numerals=font(0);
    private final Rect glyphs=new Rect();
    private final Path curve=new Path();
    private boolean samples, format24;
    private final Runnable tick = new Runnable() {
        public void run() {
            invalidate();
            postDelayed(this, 60050 - System.currentTimeMillis() % 60000);
        }
    };

    ClockFace(Context context, boolean preview) {
        super(context);
        this.preview = preview;
        battery = context.getSystemService(BatteryManager.class);
        setContentDescription("Clock preview");
    }
    void configure(int face, int colour, boolean format24, boolean showSamples) {
        SharedPreferences prefs=getContext().getSharedPreferences("appearance",Context.MODE_PRIVATE);
        normal=KoggType.ui(false);heavy=KoggType.ui(true);
        numerals=font(prefs.getInt("font",FOLLOW_UI));
        backdrop=prefs.getInt("backdrop",0);
        if (backdrop<0 || backdrop>4) backdrop=0;
        this.face=face;
        this.accent=ACCENTS[colour];
        this.samples=preview && showSamples;
        this.format24=format24;
        invalidate();
    }
    /** Rotate clockwise in the display's logical coordinate space. */
    void setQuarterTurns(int turns) {
        quarterTurns=turns & 3;
        invalidate();
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(tick);
        tick.run();
    }
    @Override protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }
    private void label(Canvas c,String text,float cx,float cy,float size,int colour,boolean bold) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(colour);
        paint.setTypeface(bold?heavy:normal);
        paint.setTextSize(size);
        float limit;
        if (cy==29 && cx<100) limit=cx-8;
        else if (cy==29 && cx==169) limit=21;
        else if (cy==29 && cx>200) limit=24;
        else if (cx==120 || cx==148) limit=cx-10;
        else limit=37;
        float length=paint.measureText(text);
        if(length>limit*2)paint.setTextSize(size*limit*2/length);
        c.drawText(text,cx,cy-(paint.ascent()+paint.descent())*.5f,paint);
    }
    private void digits(Canvas c,String text,float cx,float cy,float size,float maxW,float maxH,int colour) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(numerals);
        paint.setTextSize(size);
        paint.setColor(colour);
        // Fit using actual ink and advance widths. Both times in a stacked face
        // use the same scale even when their narrowest glyphs differ.
        String measure=text.length()==5?"88:88":"88";
        paint.getTextBounds(measure,0,measure.length(),glyphs);
        float w=Math.max(glyphs.width(),paint.measureText(measure));
        float h=glyphs.height();
        paint.getTextBounds(text,0,text.length(),glyphs);
        w=Math.max(w,Math.max(glyphs.width(),paint.measureText(text)));
        h=Math.max(h,glyphs.height());
        float fit=Math.min(1f,Math.min(maxW/w,maxH/h));
        paint.setTextSize(fit*size);
        paint.getTextBounds(text,0,text.length(),glyphs);
        c.drawText(text,cx,cy-glyphs.exactCenterY(),paint);
    }
    private void line(Canvas c,float x,float y,float xx,float yy,float stroke,int colour) {
        paint.setStrokeWidth(stroke);
        paint.setColor(colour);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        c.drawLine(x,y,xx,yy,paint);
    }
    private void dial(Canvas c,int h,int m,float cx,float cy,float size) {
        c.save();
        c.translate(cx,cy);
        c.scale(size,size);
        for (int i=0;i<60;i++) {
            boolean hour=i%5==0;
            line(c,0,-86,0,hour?-74:-82,hour?4:1.5f,hour?accent:0xff646e79);
            c.rotate(6);
        }
        c.save(); c.rotate((h%12)*30+m*.5f);
        line(c,0,5,0,-42,9,accent); c.restore();
        c.save(); c.rotate(m*6);
        line(c,0,5,0,-65,6,WHITE); c.restore();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(accent); c.drawCircle(0,0,7,paint);
        paint.setColor(Color.BLACK); c.drawCircle(0,0,3,paint);
        c.restore();
    }
    private void drawBattery(Canvas c,int pct,float cx,float cy) {
        c.save();
        c.translate(cx-189,cy-29);
        label(c,pct+"%",169,29,14,MUTED,false);
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1.5f);
        c.drawRoundRect(new RectF(191,24,211,34),3,3,paint);
        line(c,214,28,214,30,1.6f,MUTED);
        paint.setStyle(Paint.Style.FILL); paint.setColor(accent);
        c.drawRoundRect(new RectF(193,26,193+16*pct/100f,32),1,1,paint);
        c.restore();
    }
    private void sampleRow(Canvas c,float cx,float cy) {
        paint.setStyle(Paint.Style.FILL); paint.setColor(0xff24282c);
        c.drawRoundRect(new RectF(cx-102,cy-20,cx+102,cy+20),17,17,paint);
        label(c,"3 chats    /    1 missed call",cx,cy,15,WHITE,false);
    }
    private void landscape(Canvas c,Date now,String date,String hr,String min,int h,int m,int pct,String suffix) {
        boolean hasBattery=pct>=0 && pct<=100;
        if (face==2) {
            label(c,date,hasBattery?83:148,29,16,WHITE,true);
            if (hasBattery) drawBattery(c,pct,236,29);
            digits(c,hr+":"+min,148,backdrop==4?116:99,97,256,78,WHITE);
            float start=format24?38:25;
            float step=format24?9.55f:8.65f;
            for (int i=0;backdrop!=4 && i<24;i++) {
                float x=start+i*step;
                line(c,x,165,x,i%6==0?151:158,3,i<=h?accent:0xff474e52);
            }
            if (!format24) label(c,suffix,backdrop==4?148:255,backdrop==4?170:158,16,accent,true);
            if (!samples) label(c,new SimpleDateFormat("EEEE",Locale.US).format(now),148,205,19,accent,false);
        } else {
            float cy=samples?96:120;
            if (face==0) {
                float size=samples?98:118;
                digits(c,hr,94,cy-.415f*size,size,155,.75f*size,WHITE);
                digits(c,min,94,cy+.415f*size,size,155,.75f*size,accent);
            } else {
                dial(c,h,m,98,cy,samples?.9f:.97f);
            }
            float x=232;
            float centre=cy-(hasBattery?17:0)-(format24?0:12);
            label(c,new SimpleDateFormat("EEE",Locale.US).format(now).toUpperCase(Locale.US),x,centre-35,17,accent,true);
            digits(c,new SimpleDateFormat("d",Locale.US).format(now),x,centre,49,78,42,WHITE);
            label(c,new SimpleDateFormat("MMM",Locale.US).format(now).toUpperCase(Locale.US),x,centre+35,16,MUTED,true);
            if (!format24) label(c,suffix,x,centre+58,15,accent,true);
            if (hasBattery) drawBattery(c,pct,x+5,centre+(format24?70:93));
        }
        if (samples) sampleRow(c,148,208);
    }
    private void glow(Canvas c,float x,float y,float radius,int colour) {
        paint.setShader(new RadialGradient(x,y,radius,colour,colour&0xffffff,Shader.TileMode.CLAMP));
        c.drawCircle(x,y,radius,paint);
        paint.setShader(null);
    }
    private void scenery(Canvas c,float w,float h) {
        boolean sea=backdrop==1,sunset=backdrop==2;
        int[] tones=sea?new int[]{0xff04285d,0xff07182e,0xff092266}:
            sunset?new int[]{0xff2e163f,0xff591841,0xff281533}:new int[]{0xff042726,0xff02201e,0xff031314};
        paint.setShader(new LinearGradient(0,0,.5f*w,h,tones,null,Shader.TileMode.CLAMP));
        c.drawRect(0,0,w,h,paint);
        glow(c,.08f*w,.02f*h,.75f*w,sea?0x940060ff:sunset?0xb8914393:0x8a06986c);
        glow(c,w,.65f*h,.7f*w,sea?0x8a008cde:sunset?0xbcff904c:0x97098c75);
        if (sunset) {
            glow(c,.68f*w,.48f*h,.62f*w,0x99fd573e);
            paint.setShader(new LinearGradient(0,.3f*h,0,.74f*h,0xd0ffd09c,0x00fa5b45,Shader.TileMode.CLAMP));
            c.drawCircle(.69f*w,.54f*h,.165f*w,paint);
        }
        // Folded ribbons, distant hills, or dark overlapping leaf silhouettes.
        for (int layer=0;layer<3;layer++) {
            float k=layer*.125f;
            curve.reset();
            curve.moveTo(-2,h*((sea?.55f:sunset?.59f:.32f)+k));
            if (sea) curve.cubicTo(.36f*w,h*(.05f+k),.50f*w,h*(1.36f-k),w+2,h*(.34f+k));
            else if (sunset) curve.cubicTo(.34f*w,h*(.39f+2*k),.63f*w,h*(.83f-k),w+2,h*(.55f+k));
            else curve.cubicTo(.25f*w,h*(1.06f-k),.56f*w,h*(.74f+k),w+2,h*(.01f+2*k));
            curve.lineTo(w+2,h+2); curve.lineTo(-2,h+2); curve.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(.5f*w,h*(.32f+k),.73f*w,h,
                sea?0xaa049eec:sunset?0xc25a2449:0xca0f795b,
                sea?0xf3051541:sunset?0xf21b0f2c:0xf0021215,Shader.TileMode.CLAMP));
            c.drawPath(curve,paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(layer==0?1.8f:.8f);
            paint.setShader(new LinearGradient(0,0,w,0,0x00ffffff,
                sea?0x947af8ff:sunset?0x55ffa578:0x5fa3ffb2,Shader.TileMode.MIRROR));
            c.drawPath(curve,paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(0x45020b15);
        c.drawRect(0,0,w,h,paint);
    }
    private void panel(Canvas c,float w,float h) {
        boolean wide=w>h;
        if (face==1) c.drawCircle(wide?98:120,wide?(samples?96:120):143,samples&&wide?83:92,paint);
        else if (wide && face==0) c.drawRoundRect(180,samples?6:15,284,samples?183:214,34,34,paint);
        else c.drawRoundRect(11,49,w-11,h-54,31,31,paint);
    }
    private void background(Canvas c,float w,float h) {
        c.save();
        if (preview) {
            curve.reset(); curve.addRoundRect(0,0,w,h,31,31,Path.Direction.CW);
            c.clipPath(curve);
        }
        paint.setStyle(Paint.Style.FILL); paint.setShader(null);
        paint.setDither(true); paint.setColor(backdrop==4?Color.BLACK:0xff080d1c);
        c.drawRect(0,0,w,h,paint);
        if (backdrop==0) {
            paint.setShader(new RadialGradient(0,4,w*.97f,
                new int[]{(accent&0xffffff)|0x61000000,0x45265597,0x001a3150},null,Shader.TileMode.CLAMP));
            c.drawRect(0,0,w,h,paint);
            paint.setShader(new RadialGradient(w,h,w*.90f,
                new int[]{0xb043428c,0x402b4677,0x00142950},null,Shader.TileMode.CLAMP));
            c.drawRect(0,0,w,h,paint);
        } else if (backdrop!=4) scenery(c,w,h);
        if (backdrop!=4) {
            paint.setColor(Color.WHITE);
            paint.setShader(new LinearGradient(10,0,w,h,
                backdrop==0?0x22ffffff:0x1bffffff,backdrop==0?0x03498bdd:0x70021427,Shader.TileMode.CLAMP));
            panel(c,w,h);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1);
            paint.setShader(new LinearGradient(0,0,w,h,0x7affffff,0x28cadcf0,Shader.TileMode.CLAMP));
            panel(c,w,h);
            paint.setShader(null);
        }
        c.restore();
    }
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        c.save();
        if (!preview) c.drawColor(Color.BLACK);
        boolean swap=(quarterTurns & 1)!=0;
        int width=swap?getHeight():getWidth(), height=swap?getWidth():getHeight();
        boolean wide=width>height;
        float designWidth=wide?296:240, designHeight=wide?240:296;
        float scale=Math.min(width/designWidth,height/designHeight);
        c.translate(getWidth()/2f,getHeight()/2f);
        c.rotate(90*quarterTurns);
        c.scale(scale,scale);
        c.translate(-designWidth/2f,-designHeight/2f);
        background(c,designWidth,designHeight);
        Calendar cal=Calendar.getInstance();
        Date now=cal.getTime();
        int h=cal.get(Calendar.HOUR_OF_DAY),m=cal.get(Calendar.MINUTE);
        String hr=new SimpleDateFormat(format24?"HH":"hh", Locale.US).format(now);
        String min=String.format(Locale.US,"%02d",m);
        String date=new SimpleDateFormat("EEE  d MMM",Locale.US).format(now).toUpperCase(Locale.US);
        int pct=battery==null?-1:battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        String suffix=format24?"":(h<12?"AM":"PM");
        if (wide) {
            landscape(c,now,date,hr,min,h,m,pct,suffix);
            c.restore();
            return;
        }
        boolean hasBattery=pct>=0 && pct<=100;
        label(c,date,hasBattery?73:120,29,14,WHITE,true);
        if (hasBattery) drawBattery(c,pct,189,29);
        if (face==0) {
            digits(c,hr,120,98,108,178,80,WHITE);
            digits(c,min,120,185,108,178,80,accent);
        } else if (face==1) {
            dial(c,h,m,120,143,1);
        } else {
            digits(c,hr+":"+min,120,backdrop==4?146:134,79,204,68,WHITE);
            float start=41;
            for (int i=0;backdrop!=4 && i<24;i++) {
                float x=start+i*6.9f;
                line(c,x,193,x,i%6==0?181:187,3,i<=h?accent:0xff474e52);
            }
        }
        if (samples) {
            sampleRow(c,120,262);
            if (!format24 && face!=1) label(c,suffix,208,205,12,accent,true);
        } else {
            String day=new SimpleDateFormat("EEEE",Locale.US).format(now);
            label(c,day+(format24?"":"   /   "+suffix),120,261,17,accent,false);
        }
        c.restore();
    }
}

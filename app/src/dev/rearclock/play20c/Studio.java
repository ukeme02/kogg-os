package dev.rearclock.play20c;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;

/** A live clock editor. Opening, switching sections and closing never write preferences. */
final class Studio extends ScrollView {
    private static final int WHITE=0xfff7faff, SOFT=0xffbdcde4, INK=0xff08152a;
    private static final int MATCH=LayoutParams.MATCH_PARENT, WRAP=LayoutParams.WRAP_CONTENT;
    private static final String[] LOOKS={"Glacier","Orchid","Eclipse","Citrus","Lagoon"};
    // Face, numerals, accent, background. A look never changes orientation or time format.
    private static final int[][] STYLES={{0,1,2,1},{1,2,5,0},{2,3,4,4},{0,4,7,2},{2,0,0,3}};
    private static final String[] TYPES={"Rounded","Light","Serif","Mono","Condensed","KOGG-OS"};
    private static final String[] SCENES={"Frost","Ocean","Sunset","Jade","Black"};
    private static final int[][] SKY={
        {0xff6b7ea5,0xff182745,0xff413f7c},{0xff3ca7db,0xff104d8e,0xff061537},
        {0xff643f7e,0xffb95c74,0xfff0a466},{0xff087863,0xff0b4743,0xff06262d},
        {0xff08090c,0xff010203,0xff000000}
    };
    private static final String[] SECTIONS={"Presets","Clock","Colour"};
    private static final int PRESET=0, FACE=1, FONT=2, FORMAT=3, TINT=4, SCENE=5;
    private static final String SLOT="studio.saved.";
    private final Activity host;
    private final Crystal glass;
    private final SharedPreferences prefs;
    private final Runnable changed, done;
    private final ArrayList<Choice> choices=new ArrayList<>();
    private final Button[] tabs=new Button[3];
    private final LinearLayout content, editor;
    private final ClockFace preview;
    private final FrameLayout frame;
    private final TextView name, summary;
    private final Button finish, rotate;
    private int face, font, tint, scene, turns, section;
    private boolean h24;

    Studio(Activity host, Crystal glass, Runnable onChanged, Runnable done) {
        super(host);
        this.host=host;
        this.glass=glass;
        this.changed=onChanged;
        this.done=done;
        prefs=host.getSharedPreferences("appearance",Context.MODE_PRIVATE);
        read("");
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        content=new LinearLayout(host);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16),dp(8),dp(16),dp(25));
        addView(content,new ScrollView.LayoutParams(MATCH,WRAP));
        LinearLayout top=group(content,true,0);
        TextView title=label("Clock Studio",26,WHITE);
        title.setLetterSpacing(-.036f);
        top.addView(title,new LinearLayout.LayoutParams(0,WRAP,1));
        finish=key("Done",()->this.done.run());
        finish.setPadding(dp(19),dp(10),dp(19),dp(10));
        top.addView(finish,new LinearLayout.LayoutParams(WRAP,WRAP));

        LinearLayout hero=group(content,true,14);
        hero.setBackground(glass.pane(31,true));
        hero.setPadding(dp(16),dp(16),dp(14),dp(16));
        frame=new FrameLayout(host);
        frame.setBackground(gradient(28,0x77ffffff,new int[]{0xff98acd0,0xff142033,0xff475c7b}));
        frame.setPadding(dp(4),dp(4),dp(4),dp(4));
        frame.setElevation(dp(7));
        preview=new ClockFace(host,true);
        frame.addView(preview,new FrameLayout.LayoutParams(MATCH,MATCH));
        int front=Math.min(dp(145),Math.round(.37f*getResources().getDisplayMetrics().widthPixels));
        hero.addView(frame,new LinearLayout.LayoutParams(front+dp(8),Math.round(front*296f/240f)+dp(8)));
        LinearLayout info=new LinearLayout(host);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoSize=new LinearLayout.LayoutParams(0,WRAP,1);
        infoSize.leftMargin=dp(15);
        hero.addView(info,infoSize);
        TextView live=label("LIVE PREVIEW",11,SOFT);
        live.setLetterSpacing(.09f);
        info.addView(live);
        name=label("",23,WHITE);
        name.setLetterSpacing(-.025f);
        add(info,name,5);
        summary=label("",13,SOFT);
        summary.setTypeface(KoggType.ui(false));
        summary.setLineSpacing(dp(2),1f);
        add(info,summary,4);
        rotate=key("",()->{turns=(turns+1)&3; commit();});
        rotate.setBackground(ripple(glass.pane(22,false)));
        add(info,rotate,12);

        LinearLayout nav=group(content,true,16);
        nav.setBackground(glass.pane(28,true));
        nav.setPadding(dp(5),dp(5),dp(5),dp(5));
        for(int i=0;i<tabs.length;i++){
            int which=i;
            tabs[i]=key(SECTIONS[i],()->{ if(section!=which){section=which;buildEditor();} });
            nav.addView(tabs[i],new LinearLayout.LayoutParams(0,WRAP,1));
        }
        editor=group(content,false,0);
        buildEditor();
    }

    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private int accent(){return ClockFace.ACCENTS[tint];}
    private int bound(int value,int max){return value>=0 && value<max?value:0;}
    private void read(String prefix){
        face=bound(prefs.getInt(prefix+"face",0),ClockFace.FACES.length);
        font=bound(prefs.getInt(prefix+"font",ClockFace.FOLLOW_UI),TYPES.length);
        tint=bound(prefs.getInt(prefix+"colour",0),ClockFace.ACCENTS.length);
        scene=bound(prefs.getInt(prefix+"backdrop",0),SCENES.length);
        turns=prefs.getInt(prefix+"turns",1)&3;
        h24=prefs.getBoolean(prefix+"format",DateFormat.is24HourFormat(host));
    }
    private SharedPreferences.Editor write(String prefix){
        return prefs.edit().putInt(prefix+"face",face).putInt(prefix+"font",font)
            .putInt(prefix+"colour",tint).putInt(prefix+"backdrop",scene)
            .putInt(prefix+"turns",turns).putBoolean(prefix+"format",h24);
    }
    private void commit(){
        write("").apply();
        redraw();
        RearLink.apply();
        changed.run();
    }
    private boolean saved(){return prefs.contains(SLOT+"face");}
    private boolean matchesSaved(){
        return saved() && face==prefs.getInt(SLOT+"face",-1) && font==prefs.getInt(SLOT+"font",-1)
            && tint==prefs.getInt(SLOT+"colour",-1) && scene==prefs.getInt(SLOT+"backdrop",-1)
            && turns==prefs.getInt(SLOT+"turns",-1) && h24==prefs.getBoolean(SLOT+"format",!h24);
    }
    private void save(){
        write(SLOT).apply();
        buildEditor();
        Toast.makeText(host,"Saved to My style",Toast.LENGTH_SHORT).show();
    }
    private void saveTapped(){
        if(!saved() || matchesSaved()){save();return;}
        new AlertDialog.Builder(host).setTitle("Replace My style?")
            .setMessage("The current clock, colours and rotation will replace your saved style.")
            .setPositiveButton("Replace",(d,w)->save()).setNegativeButton("Cancel",null).show();
    }
    private int preset(){
        for(int i=0;i<STYLES.length;i++){
            int[] look=STYLES[i];
            if(face==look[0] && font==look[1] && tint==look[2] && scene==look[3])return i;
        }
        return matchesSaved()?LOOKS.length:-1;
    }

    private void add(LinearLayout parent,View child,int gap){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(MATCH,WRAP);
        lp.topMargin=dp(gap);parent.addView(child,lp);
    }
    private LinearLayout group(LinearLayout parent,boolean row,int gap){
        LinearLayout l=new LinearLayout(host);
        l.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        l.setGravity(row?Gravity.CENTER_VERTICAL:Gravity.START);
        add(parent,l,gap);return l;
    }
    private TextView label(String value,int size,int color){
        TextView t=new TextView(host);
        t.setTypeface(KoggType.ui(true));t.setTextSize(size);t.setTextColor(color);
        t.setText(value);t.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        return t;
    }
    private void heading(String title){
        TextView h=label(title,16,WHITE);
        h.setPadding(dp(3),0,dp(3),0);
        if(android.os.Build.VERSION.SDK_INT>=28)h.setAccessibilityHeading(true);
        add(editor,h,15);
    }
    private GradientDrawable gradient(int radius,int edge,int[] colours){
        GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,colours);
        d.setCornerRadius(dp(radius));
        if(edge!=0)d.setStroke(Math.max(1,dp(1)),edge);
        return d;
    }
    private RippleDrawable ripple(Drawable content){
        return new RippleDrawable(ColorStateList.valueOf(0x50dcf5ff),content,null);
    }
    private Button key(String caption,Runnable press){
        Button k=new Button(host);
        k.setAllCaps(false);k.setText(caption);k.setTextSize(14);k.setTypeface(KoggType.ui(true));
        k.setTextColor(WHITE);k.setGravity(Gravity.CENTER);
        k.setMinWidth(0);k.setMinimumWidth(0);k.setMinHeight(dp(48));
        k.setPadding(dp(4),dp(8),dp(4),dp(8));
        k.setStateListAnimator(null);
        k.setBackground(null);
        k.setOnClickListener(v->{v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);press.run();});
        return k;
    }

    private void buildEditor(){
        editor.removeAllViews();choices.clear();
        if(section==0){
            heading("Choose a look");
            String[] names=new String[LOOKS.length+1];
            System.arraycopy(LOOKS,0,names,0,LOOKS.length);
            names[LOOKS.length]="My style";
            grid(PRESET,names,3);
            Button save=key(saved()?"Update My style":"Save as My style",this::saveTapped);
            save.setBackground(ripple(glass.pane(24,false)));
            add(editor,save,13);
        }else if(section==1){
            heading("Layout");
            grid(FACE,ClockFace.FACES,3);
            heading("Numerals");
            grid(FONT,TYPES,3);
            heading("Time format");
            grid(FORMAT,new String[]{"12-hour","24-hour"},2);
        }else{
            heading("Accent");
            grid(TINT,ClockFace.COLOURS,4);
            heading("Background");
            grid(SCENE,SCENES,3);
        }
        redraw();
    }
    private void grid(int kind,String[] labels,int columns){
        float fontScale=getResources().getConfiguration().fontScale;
        int usable=getResources().getDisplayMetrics().widthPixels-dp(32);
        int min=kind==TINT?68:kind==FONT?95:83;
        columns=Math.max(1,Math.min(columns,(int)(usable/(dp(min)*Math.max(1f,fontScale)))));
        LinearLayout row=null;
        for(int i=0;i<labels.length;i++){
            if(i%columns==0)row=group(editor,true,8);
            int index=i;
            Button button=key(labels[i],()->choose(kind,index));
            button.setTextSize(kind==TINT || kind==FONT?13:14);
            boolean empty=kind==PRESET && i==LOOKS.length && !saved();
            button.setEnabled(!empty);
            button.setAlpha(empty?.49f:1f);
            button.setContentDescription(empty?"My style, no saved preset":labels[i]);
            if(kind==PRESET || kind==FONT || kind==TINT || kind==SCENE){
                button.setCompoundDrawables(null,new Sample(kind,index),null,null);
                button.setCompoundDrawablePadding(dp(4));
                button.setPadding(dp(3),dp(9),dp(3),dp(8));
            }
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,MATCH,1f);
            if(i%columns!=0)lp.leftMargin=dp(7);
            row.addView(button,lp);
            choices.add(new Choice(button,kind,i));
        }
    }
    private void choose(int kind,int i){
        switch(kind){
            case PRESET:
                if(i==LOOKS.length){if(!saved())return;read(SLOT);}
                else {
                    int[] look=STYLES[i];
                    face=look[0];font=look[1];tint=look[2];scene=look[3];
                }
                break;
            case FONT:font=i;break;
            case FACE:face=i;break;
            case FORMAT:h24=i==1;break;
            case SCENE:scene=i;break;
            case TINT:tint=i;break;
            default:return;
        }
        commit();
    }
    private void redraw(){
        int look=preset();
        name.setText(look<0?"Custom":look==LOOKS.length?"My style":LOOKS[look]);
        name.setTextColor(accent());
        summary.setText(ClockFace.FACES[face]+"  ·  "+TYPES[font]+"\n"+ClockFace.COLOURS[tint]+"  ·  "+SCENES[scene]);
        rotate.setText("Rotate  "+(turns*90)+"°");
        rotate.setContentDescription("Rotate clock by 90 degrees. Current setting "+(turns*90)+" degrees");
        // Mirror the usable proportions while keeping the editor easy to read.
        android.view.ViewGroup.LayoutParams previewSize=frame.getLayoutParams();
        int inside=previewSize.width-dp(8);
        int desired=dp(8)+Math.round(inside*((turns&1)==0?240f/296f:296f/240f));
        if(previewSize.height!=desired){previewSize.height=desired;frame.setLayoutParams(previewSize);}
        preview.setQuarterTurns(0);
        preview.configure(face,tint,h24,false);
        preview.setContentDescription("Live clock preview, "+name.getText()+", "+summary.getText());
        finish.setTextColor(INK);
        finish.setBackground(ripple(gradient(26,0x99ffffff,new int[]{WHITE,accent()})));
        for(int i=0;i<tabs.length;i++){
            boolean selected=section==i;
            tabs[i].setSelected(selected);
            tabs[i].setTextColor(selected?INK:WHITE);
            tabs[i].setBackground(ripple(gradient(23,selected?0x99ffffff:0,new int[]{
                selected?WHITE:0x01ffffff,selected?accent():0x01ffffff})));
        }
        int[] current={look,face,font,h24?1:0,tint,scene};
        for(Choice c:choices){
            boolean picked=current[c.kind]==c.index;
            Button b=c.button;
            b.setSelected(picked);
            b.setTextColor(picked?accent():WHITE);
            GradientDrawable bg=gradient(19,picked?accent():0x35e6f2ff,new int[]{
                picked?(accent()&0xffffff)|0x3c000000:0x25bfd7ff,picked?0xff172541:0x152d4c7a});
            if(picked)bg.setStroke(dp(2),accent());
            b.setBackground(ripple(bg));
            b.invalidate();
        }
    }
    private static final class Choice {
        final Button button;final int kind,index;
        Choice(Button b,int k,int i){button=b;kind=k;index=i;}
    }

    /** Draw the layout, typeface or colour directly on each editor control. */
    private final class Sample extends Drawable {
        private final int kind,index;
        private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        Sample(int kind,int index){
            this.kind=kind;this.index=index;
            setBounds(0,0,dp(kind==TINT?36:62),dp(kind==PRESET?43:29));
        }
        private void digits(Canvas c,String value,float y,int size,int type,int colour){
            ink.setColor(colour);ink.setTypeface(ClockFace.font(type));
            ink.setTextSize(size);ink.setTextAlign(Paint.Align.CENTER);
            c.drawText(value,31,y-(ink.ascent()+ink.descent())*.5f,ink);
        }
        @Override public void draw(Canvas c){
            c.save();
            c.translate(getBounds().left,getBounds().top);
            float scale=getResources().getDisplayMetrics().density;
            c.scale(scale,scale);
            ink.setStyle(Paint.Style.FILL);ink.setShader(null);
            if(kind==TINT){
                ink.setColor(ClockFace.ACCENTS[index]);c.drawCircle(18,14.5f,13,ink);
                if(index==tint){
                    ink.setColor(INK);ink.setStrokeWidth(2.3f);ink.setStrokeCap(Paint.Cap.ROUND);
                    c.drawLine(12,14,16,18,ink);c.drawLine(16,18,24,10,ink);
                }
            }else if(kind==FONT){
                digits(c,"08",14,25,index,font==index?accent():WHITE);
            }else if(kind==PRESET && index==LOOKS.length && !saved()){
                ink.setStyle(Paint.Style.STROKE);ink.setColor(SOFT);ink.setStrokeWidth(1.8f);
                c.drawRoundRect(20,8,42,34,5,5,ink);c.drawLine(26,19,36,19,ink);
                c.drawLine(31,14,31,24,ink);
            }else{
                int[] look=kind==SCENE?new int[]{0,0,0,index}:index<LOOKS.length?STYLES[index]:
                    new int[]{prefs.getInt(SLOT+"face",0),prefs.getInt(SLOT+"font",0),
                        bound(prefs.getInt(SLOT+"colour",0),ClockFace.ACCENTS.length),
                        bound(prefs.getInt(SLOT+"backdrop",0),SKY.length)};
                int h=kind==SCENE?29:43;
                ink.setColor(Color.WHITE);
                ink.setShader(new android.graphics.LinearGradient(0,0,60,h,SKY[look[3]],null,
                    android.graphics.Shader.TileMode.CLAMP));
                c.drawRoundRect(1,1,61,h-1,10,10,ink);
                ink.setShader(null);ink.setStyle(Paint.Style.STROKE);ink.setStrokeWidth(.8f);
                ink.setColor(0x55ffffff);c.drawRoundRect(1,1,61,h-1,10,10,ink);
                ink.setStyle(Paint.Style.FILL);
                if(kind==PRESET){
                    int glow=ClockFace.ACCENTS[look[2]];
                    if(look[0]==0){
                        digits(c,"10",13,17,look[1],WHITE);digits(c,"08",29,17,look[1],glow);
                    }else if(look[0]==1){
                        ink.setColor(glow);ink.setStrokeWidth(1.7f);ink.setStyle(Paint.Style.STROKE);
                        c.drawCircle(31,21.5f,14,ink);ink.setStrokeCap(Paint.Cap.ROUND);
                        c.drawLine(31,21,25,17,ink);ink.setColor(WHITE);c.drawLine(31,21,39,14,ink);
                    }else digits(c,"10:08",21,16,look[1],glow);
                }
            }
            c.restore();
        }
        @Override public void setAlpha(int a){ink.setAlpha(a);}
        @Override public void setColorFilter(android.graphics.ColorFilter f){ink.setColorFilter(f);}
        @Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
    }
}

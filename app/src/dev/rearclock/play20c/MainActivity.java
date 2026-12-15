package dev.rearclock.play20c;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Controls for the entire rear display. The front preview never contains real messages. */
public final class MainActivity extends Activity {
    private static final String[] PAGES={"Clock","Alerts","Music","Tools","Camera"};
    private static final String[] HINTS={
        "Tap the clock for alerts. Swipe sideways to switch pages.",
        "Sample alerts. Tap a card to read it or swipe up to browse.",
        "Use the back screen for playback and volume.",
        "Use the timer, stopwatch and calendar on the back screen.",
        "Tap Rear camera below. Unlock your phone to use the shutter."
    };
    private static final int BG=0xff0c1017, WHITE=0xfff5f7fb, DIM=0xffb3bece;
    private static final int FILL=-1, WRAP=-2;
    private final Button[] tabs=new Button[PAGES.length];
    private SharedPreferences prefs;
    private LinearLayout root,body;
    private ScrollView scroll;
    private TextView notificationHeading;
    private FrameLayout stage;
    private RearPanel preview;
    private TextView status,tip,startPage,rotation,access,clockStyle,privacy;
    private Switch power,popups,details;
    private boolean pendingToggle,pendingNotifications;
    private int accent,initialFamily;

    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private int read(String key,int limit,int fallback){
        int value=prefs.getInt(key,fallback);
        return value>=0 && value<limit?value:fallback;
    }
    private int first(){return read("startPage",PAGES.length,0);}
    private LinearLayout.LayoutParams layout(int width,int height,int top){
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(width,height);
        params.topMargin=dp(top);return params;
    }
    private LinearLayout line(boolean horizontal){
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        l.setGravity(horizontal?Gravity.CENTER_VERTICAL:Gravity.CENTER_HORIZONTAL);
        return l;
    }
    private TextView text(String value,int size,int colour){
        TextView t=new TextView(this);
        t.setText(value);t.setTextSize(size);t.setTextColor(colour);
        t.setLineSpacing(0,1.12f);
        t.setTypeface(KoggType.ui(size>=16));
        return t;
    }
    private GradientDrawable surface(int colour,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(colour);g.setCornerRadius(dp(radius));return g;
    }
    private RippleDrawable tap(int fill,int radius){
        return new RippleDrawable(ColorStateList.valueOf(0x30f1f6ff),surface(fill,radius),surface(WHITE,radius));
    }
    private Switch indicator(){
        Switch s=new Switch(this);
        s.setTypeface(KoggType.ui(false));
        s.setClickable(false);s.setFocusable(false);
        return s;
    }
    private void mark(Switch s,boolean selected){
        boolean changed=s.isChecked()!=selected;
        s.setChecked(selected);
        s.setThumbTintList(ColorStateList.valueOf(selected?accent:0xffafbac7));
        s.setTrackTintList(ColorStateList.valueOf(selected?((accent&0xffffff)|0x66000000):0xff454d59));
        if(changed)((View)s.getParent()).sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }
    private LinearLayout section(String name){
        return section(text(name,17,WHITE));
    }
    private LinearLayout section(TextView heading){
        heading.setPadding(dp(4),0,0,0);
        if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
        body.addView(heading,layout(FILL,WRAP,22));
        LinearLayout group=line(false);group.setBackground(surface(0x14e2eaff,23));
        body.addView(group,layout(FILL,WRAP,9));
        return group;
    }
    private TextView row(LinearLayout group,String label,String sub,Switch toggle,Runnable action){
        if(group.getChildCount()>0){
            View divider=new View(this);divider.setBackgroundColor(0x1affffff);
            LinearLayout.LayoutParams lp=layout(FILL,1,0);lp.setMarginStart(dp(17));lp.setMarginEnd(dp(17));
            group.addView(divider,lp);
        }
        LinearLayout row=line(true);row.setMinimumHeight(dp(55));
        row.setPadding(dp(17),dp(13),dp(13),dp(13));
        row.setBackground(tap(0,18));row.setFocusable(true);row.setOnClickListener(v->action.run());
        group.addView(row,layout(FILL,WRAP,0));
        LinearLayout captions=line(false);
        LinearLayout.LayoutParams weight=layout(0,WRAP,0);weight.weight=1;weight.setMarginEnd(dp(12));
        row.addView(captions,weight);
        TextView title=text(label,16,WHITE);captions.addView(title,layout(FILL,WRAP,0));
        TextView detail=text(sub,13,DIM);detail.setVisibility(sub==null?View.GONE:View.VISIBLE);
        captions.addView(detail,layout(FILL,WRAP,4));
        View accessory=toggle!=null?toggle:new Glyph(this,"right",17,DIM);
        accessory.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(accessory,layout(toggle!=null?WRAP:dp(20),toggle!=null?WRAP:dp(22),0));
        // One focus target per row, with the current setting and its action announced together.
        captions.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        row.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);
                info.setClassName(toggle==null?Button.class.getName():Switch.class.getName());
                info.setContentDescription(detail.getVisibility()==View.VISIBLE?label+". "+detail.getText():label);
                if(toggle!=null){
                    info.setCheckable(true);
                    info.setChecked(toggle.isChecked());
                }
            }
        });
        return detail;
    }

    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        initialFamily=KoggType.choice();
        prefs=getSharedPreferences("appearance",MODE_PRIVATE);
        root=line(false);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xff1c293b,0xff111923,BG}));
        root.setOnApplyWindowInsetsListener((v,i)->{
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets pad=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(pad.left,pad.top,pad.right,pad.bottom);
            }else v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
                    i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i;
        });
        LinearLayout header=line(true);header.setPadding(dp(7),dp(8),dp(15),dp(7));
        root.addView(header,layout(FILL,WRAP,0));
        Glyph done=new Glyph(this,"back",24,WHITE);
        done.setContentDescription("Done");done.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        done.setFocusable(true);done.setBackground(tap(0,24));done.setOnClickListener(v->finish());
        header.addView(done,layout(dp(48),dp(48),0));
        LinearLayout title=line(false);
        TextView name=text("Mini screen",25,WHITE);name.setLetterSpacing(-.032f);
        if(Build.VERSION.SDK_INT>=28)name.setAccessibilityHeading(true);
        title.addView(name,layout(FILL,WRAP,0));
        status=text("",13,DIM);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        title.addView(status,layout(FILL,WRAP,2));
        header.addView(title,new LinearLayout.LayoutParams(0,WRAP,1));
        power=new Switch(this);power.setContentDescription("Use KOGG-OS on the mini screen");
        power.setTypeface(KoggType.ui(false));power.setMinWidth(dp(48));
        power.setMinHeight(dp(48));power.setOnClickListener(v->toggle());
        header.addView(power,layout(WRAP,WRAP,0));
        scroll=new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll,new LinearLayout.LayoutParams(FILL,0,1));
        body=line(false);body.setPadding(dp(17),dp(5),dp(17),dp(30));
        scroll.addView(body,new FrameLayout.LayoutParams(FILL,WRAP));
        buildPreview();
        buildSettings();
        setContentView(root);
        preview.setPage(RearLink.active()?RearLink.page():first());
        preview.setCallback(()->{
            updateTabs();
            if(RearLink.active() && RearLink.page()!=preview.page())RearLink.page(this,preview.page());
        });
        if(saved==null)route(getIntent());
    }

    private void buildPreview(){
        stage=new FrameLayout(this);
        stage.setBackground(surface(0xff04070c,31));stage.setPadding(dp(5),dp(5),dp(5),dp(5));stage.setElevation(dp(6));
        body.addView(stage,layout(WRAP,WRAP,13));
        preview=new RearPanel(this,true);
        preview.setBackground(surface(BG,26));preview.setClipToOutline(true);
        stage.addView(preview,new FrameLayout.LayoutParams(FILL,FILL));
        LinearLayout bar=line(false);bar.setBackground(surface(0x18c2d6ff,19));
        bar.setPadding(dp(4),dp(4),dp(4),dp(4));
        body.addView(bar,layout(FILL,WRAP,18));
        int widest=dp(48);
        for(int i=0;i<tabs.length;i++){
            int dest=i;Button tab=new Button(this);tabs[i]=tab;
            tab.setAllCaps(false);tab.setText(PAGES[i]);tab.setTextSize(14);tab.setTypeface(KoggType.ui(true));
            widest=Math.max(widest,dp(16)+(int)Math.ceil(tab.getPaint().measureText(PAGES[i])));
            tab.setMinWidth(0);tab.setMinimumWidth(0);tab.setMinHeight(dp(48));
            tab.setStateListAnimator(null);tab.setPadding(0,dp(7),0,dp(7));
            tab.setOnClickListener(v->preview.setPage(dest));
        }
        int space=getResources().getDisplayMetrics().widthPixels-dp(42);
        int columns=space>=widest*tabs.length?tabs.length:space>=widest*3?3:space>=widest*2?2:1;
        for(int i=0;i<tabs.length;i+=columns){
            LinearLayout strip=line(true);
            bar.addView(strip,layout(FILL,WRAP,0));
            for(int j=i;j<Math.min(tabs.length,i+columns);j++)strip.addView(tabs[j],new LinearLayout.LayoutParams(0,WRAP,1));
        }
        tip=text("",13,DIM);tip.setGravity(Gravity.CENTER);
        tip.setPadding(dp(8),0,dp(8),0);body.addView(tip,layout(FILL,WRAP,10));
    }
    private void buildSettings(){
        LinearLayout captures=section("Camera & photos");
        row(captures,"Rear camera","Preview and take a photo on the back",null,()->RearCameraActivity.open(this,false));
        row(captures,"View photos","Recent shots or a photo you choose",null,()->RearCameraActivity.open(this,true));
        LinearLayout panel=section("Display");
        startPage=row(panel,"Start page","",null,this::pickStartPage);
        clockStyle=row(panel,"Clock Studio","",null,()->HomeActivity.studio(this));
        rotation=row(panel,"Rotate mini screen","",null,()->{
            prefs.edit().putInt("turns",(prefs.getInt("turns",1)+1)&3).apply();render();RearLink.apply();
        });
        notificationHeading=text("Notifications",17,WHITE);
        LinearLayout alerts=section(notificationHeading);
        access=row(alerts,"Notification access","",null,this::notificationSettings);
        popups=indicator();
        row(alerts,"Message pop-ups","Show new messages for six seconds",popups,()->set("popups",!popups.isChecked()));
        details=indicator();
        privacy=row(alerts,"Previews & voice replies","",details,this::toggleDetails);
        row(alerts,"Test message pop-up","Shows a sample on the back",null,()->{
            RearLink.sample(this);
            note(RearLink.active()?"Wake the mini screen to see the sample.":"Wake the mini screen and try again.");
        });
        TextView speech=text("On supported messages, tap Reply to dictate. Your speech provider may process the audio. Review the draft on the front before sending.",13,DIM);
        speech.setPadding(dp(5),0,dp(5),0);body.addView(speech,layout(FILL,WRAP,10));
        LinearLayout actions=section("Quick access");
        row(actions,"Add Mini screen tile","Start or stop the rear panel",null,()->RearTile.request(this));
        row(actions,"Add KOGG controls tile","Open the quick panel from other apps",null,()->PanelTile.request(this));
        row(actions,"Add KOGG inbox tile","Read notifications after unlocking",null,()->InboxTile.request(this));
        row(actions,"HONOR Mini screen settings","Wake gestures and screen timeout",null,()->HomeActivity.honorSettings(this));
        TextView stock=text("Hold the rear screen for a second to return to HONOR’s controls.",13,DIM);
        stock.setPadding(dp(5),0,dp(5),0);body.addView(stock,layout(FILL,WRAP,10));
        row(section("Accessibility"),"Android accessibility settings","Screen reader, text size and display options",null,()->{
            try{startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));}
            catch(RuntimeException unavailable){note("Search Settings for accessibility.");}
        });
    }
    private void pickStartPage(){
        new AlertDialog.Builder(this).setTitle("When the panel starts")
            .setSingleChoiceItems(PAGES,first(),(d,index)->{
                d.dismiss();
                prefs.edit().putInt("startPage",index).apply();
                preview.setPage(index);updateLabels();
            }).setNegativeButton("Cancel",null).show();
    }
    private void set(String key,boolean value){
        prefs.edit().putBoolean(key,value).apply();
        updateLabels();RearLink.apply();
    }
    private void toggleDetails(){
        if(details.isChecked()){set("details",false);return;}
        new AlertDialog.Builder(this).setTitle("Show messages while unlocked?")
            .setMessage("People looking at the back screen could see your messages. Tap Reply to use your phone’s speech recognizer. It may process audio online. Review drafts on the front before sending.")
            .setPositiveButton("Enable previews",(d,w)->set("details",true))
            .setNegativeButton("Cancel",null).show();
    }
    private void notificationSettings(){
        try{
            if(Build.VERSION.SDK_INT<30)throw new ActivityNotFoundException();
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,new ComponentName(this,Alerts.class).flattenToString()));
        }catch(RuntimeException e){
            try{startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));}
            catch(RuntimeException unavailable){note("Search Settings for notification access.");}
        }
    }
    private void note(String message){Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}
    private void updateTabs(){
        int page=preview.page();
        for(int i=0;i<tabs.length;i++){
            boolean chosen=i==page;
            tabs[i].setBackground(tap(chosen?accent:0,16));
            tabs[i].setTextColor(chosen?BG:WHITE);tabs[i].setSelected(chosen);
        }
        tip.setText(HINTS[page]);
    }
    private void updateLabels(){
        startPage.setText(PAGES[first()]);
        rotation.setText((prefs.getInt("turns",1)&3)*90+"°  ·  Tap to turn 90°");
        boolean enabled=Alerts.enabled(this),full=prefs.getBoolean("details",true);
        access.setText(!enabled?"Off · Tap to allow Android notifications":Alerts.connected()?"Connected":"Waiting for Android");
        mark(details,full);mark(popups,prefs.getBoolean("popups",true));
        privacy.setText(full?"Message text is hidden while locked":"Only app names and counts are shown");
    }
    private void render(){
        int face=read("face",ClockFace.FACES.length,0),colour=read("colour",ClockFace.ACCENTS.length,0);
        accent=ClockFace.ACCENTS[colour];
        clockStyle.setText(ClockFace.FACES[face]+"  ·  "+ClockFace.COLOURS[colour]+"  ·  Customise");
        // Keep the front preview upright. The usable panel dimensions swap with each quarter turn.
        boolean landscape=(prefs.getInt("turns",1)&1)==0;
        int bezel=stage.getPaddingLeft()+stage.getPaddingRight();
        int panelWidth=Math.min(dp(landscape?227:184),getResources().getDisplayMetrics().widthPixels-dp(56)-bezel);
        int panelHeight=Math.round(panelWidth*(landscape?240f/296f:296f/240f));
        stage.setLayoutParams(layout(panelWidth+bezel,panelHeight+bezel,13));
        preview.configure(face,colour,0,prefs.getBoolean("format",DateFormat.is24HourFormat(this)));
        power.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{accent,0xffc4cedb}));
        power.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{(accent&0xffffff)|0x66000000,0xff505a6b}));
        updateTabs();rearChanged();
    }
    private void rearChanged(){
        boolean active=RearLink.active();
        if(active && preview.page()!=RearLink.page())preview.setPage(RearLink.page());
        power.setChecked(active);
        String message=!RearLink.available(this)?"Wake the screen to reconnect":active?
                RearLink.awake(this)?"Active":"Active · Screen asleep":"Off · Preview only";
        if(!message.contentEquals(status.getText()))status.setText(message);
        updateLabels();
    }
    private void toggle(){
        if(RearLink.active())RearLink.toggle(this);
        else RearLink.page(this,preview.page());
        rearChanged();
    }
    private void route(Intent i){
        String action=i.getAction();
        pendingToggle=RearTile.ACTION_TOGGLE.equals(action);
        pendingNotifications="android.service.notification.action.SETTINGS_HOME".equals(action)
                || "dev.rearclock.play20c.NOTIFICATION_SETTINGS".equals(action);
    }
    @Override protected void onNewIntent(Intent i){
        super.onNewIntent(i);route(i);
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        RearLink.onResult(this,code,result,data);
    }
    @Override protected void onResume(){
        super.onResume();
        int family=KoggType.choice();
        if(initialFamily!=family){
            initialFamily=family;
            recreate();
            return;
        }
        Performance.apply(this);
        render();RearLink.attach(this,this::rearChanged);
        if(pendingToggle){
            pendingToggle=false;
            root.post(()->{if(!isFinishing()&&!isDestroyed())toggle();});
        } else RearLink.restore(this);
        if(pendingNotifications){
            pendingNotifications=false;
            scroll.post(()->{
                if(!isFinishing()&&!isDestroyed())scroll.scrollTo(0,notificationHeading.getTop()-dp(12));
            });
        }
    }
    @Override protected void onDestroy(){
        RearLink.detach(this);
        super.onDestroy();
    }
}

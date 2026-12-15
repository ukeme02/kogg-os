package dev.rearclock.play20c;

import android.app.*;
import android.app.role.RoleManager;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.text.format.DateFormat;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.List;

public final class HomeActivity extends Activity {
    static final int WHITE=0xfffbfcff, SOFT=0xffd7e2fa, DARK=0xff0b1529;
    private static final String STUDIO="dev.rearclock.play20c.STUDIO";
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable tick=new Runnable(){public void run(){time();ui.postDelayed(this,60025-System.currentTimeMillis()%60000);}};
    private SharedPreferences prefs;
    private HomeApps catalog;
    private Crystal glass;
    private FrameLayout root,area,overlay;
    private InboxView inbox;
    private boolean pendingInbox;
    private QuickPanel quickPanel;
    private LinearLayout desktop,pinsA,pinsB,dock;
    private final String[] slots=new String[12];
    private TextView date,clock,linkState,miniCount,energy;
    private Gauge gauge;
    private final Glyph[] pages=new Glyph[4];
    private GridView grid;
    private SearchList adapter;
    private EditText search;
    private TextView results;
    private String sheet="";
    private int replace=-1;
    private boolean compact;
    private float downX,downY;
    private long downTime;
    private int previousColour=-1,previousMode=-1;
    private final BroadcastReceiver power=new BroadcastReceiver() {
        @Override public void onReceive(Context c,Intent intent){battery();}
    };
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private int accent(){return ClockFace.ACCENTS[Math.floorMod(prefs.getInt("colour",0),ClockFace.ACCENTS.length)];}
    private void note(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    private LinearLayout box(boolean row){
        LinearLayout v=new LinearLayout(this);v.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);return v;
    }
    private LinearLayout.LayoutParams lp(int w,int h,int gap){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h));
        p.topMargin=dp(gap);return p;
    }
    private void weighted(LinearLayout host,View v,float weight,int height,int left){
        LinearLayout.LayoutParams p=lp(0,height,0);p.weight=weight;p.leftMargin=dp(left);host.addView(v,p);
    }
    private void space(LinearLayout host,float weight){
        LinearLayout.LayoutParams p=lp(-1,0,0);p.weight=weight;host.addView(new Space(this),p);
    }
    private TextView txt(String s,float sp,int color,boolean strong){
        TextView v=new TextView(this);v.setText(s);v.setTextColor(color);v.setTextSize(sp);
        v.setTypeface(KoggType.ui(strong));
        v.setGravity(Gravity.CENTER);v.setIncludeFontPadding(false);
        return v;
    }
    private void hit(View v,String label,Runnable f){
        if(label!=null)v.setContentDescription(label);
        v.setFocusable(true);v.setClickable(true);
        v.setForeground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x42d8eeff),null,
            round(0xffffffff,22)));
        v.setOnClickListener(x->{x.animate().cancel();x.setScaleX(.95f);x.setScaleY(.95f);
            x.animate().scaleX(1).scaleY(1).setDuration(170).start();f.run();});
    }
    private GradientDrawable round(int ink,int r){
        GradientDrawable g=new GradientDrawable();g.setColor(ink);g.setCornerRadius(dp(r));return g;
    }
    private View symbol(String glyph,String name,Runnable action){
        FrameLayout f=new FrameLayout(this);f.setBackground(glass.orb());
        f.addView(new Glyph(this,glyph,21,WHITE),new FrameLayout.LayoutParams(-1,-1));
        hit(f,name,action);return f;
    }
    private void intent(Intent i){
        try{startActivity(i);}catch(RuntimeException e){note("This option is unavailable on this phone.");}
    }
    private void open(String s){intent(new Intent(s));}
    static void honorSettings(Activity a){
        try{a.startActivity(new Intent(Intent.ACTION_MAIN).setClassName("com.wtwd.miniscreen","com.wtwd.miniscreen.MainActivity"));}
        catch(RuntimeException e){Toast.makeText(a,"Search Android Settings for Mini screen.",Toast.LENGTH_LONG).show();
            try{a.startActivity(new Intent(Settings.ACTION_SETTINGS));}catch(Exception ignored){}}
    }
    static void studio(Activity host){
        host.startActivity(new Intent(host,HomeActivity.class).setAction(STUDIO)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        prefs=getSharedPreferences("appearance",MODE_PRIVATE);
        compact=getResources().getConfiguration().screenHeightDp<770;
        root=new FrameLayout(this);glass=new Crystal(this,root);
        area=new FrameLayout(this);root.addView(area,new FrameLayout.LayoutParams(-1,-1));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            int l=insets.getSystemWindowInsetLeft(),r=insets.getSystemWindowInsetRight(),
                t=insets.getSystemWindowInsetTop(),bottom=insets.getSystemWindowInsetBottom();
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets cut=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                l=cut.left;r=cut.right;t=cut.top;bottom=cut.bottom;
            }
            v.setPadding(l,t,r,bottom);return insets;
        });
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if(Build.VERSION.SDK_INT>=29)getWindow().setNavigationBarContrastEnforced(false);
        catalog=new HomeApps(this,this::onCatalog);
        buildHome();setContentView(root);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
        if(STUDIO.equals(getIntent().getAction()))root.post(this::studioPage);
        if(PanelTile.ACTION.equals(getIntent().getAction()))root.post(this::quickPage);
        pendingInbox=b==null && InboxTile.ACTION.equals(getIntent().getAction())
                && (getIntent().getFlags()&Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)==0;
    }
    @Override public void onNewIntent(Intent i){
        super.onNewIntent(i);setIntent(i);
        pendingInbox=InboxTile.ACTION.equals(i.getAction());
        if(STUDIO.equals(i.getAction()))studioPage();
        else if(PanelTile.ACTION.equals(i.getAction()))quickPage();
        else close();
    }
    @Override protected void onResume(){
        super.onResume();
        Performance.apply(this);appearance();
        RearLink.attach(this,this::sync);RearLink.restore(this);
        if(quickPanel!=null)quickPanel.refresh();
        catalog.start();ui.removeCallbacks(tick);tick.run();
        IntentFilter f=new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(power,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(power,f);
        sync();
        if(pendingInbox){
            pendingInbox=false;
            inboxPage();
        }
    }
    @Override protected void onPause(){
        if(inbox!=null)close();
        ui.removeCallbacks(tick);
        try{unregisterReceiver(power);}catch(Exception ignored){}
        catalog.stop();super.onPause();
    }
    @Override protected void onDestroy(){
        RearLink.detach(this);catalog.dispose();glass.dispose();ui.removeCallbacksAndMessages(null);super.onDestroy();
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);Updates.onResult(this,code,result,data);RearLink.onResult(this,code,result,data);
    }
    @Override public void onBackPressed(){back();}
    private void back(){
        if(search!=null && search.length()!=0){search.setText("");return;}
        if(!sheet.isEmpty()){close();return;}
        if(!isHome())moveTaskToBack(true);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        if(sheet.isEmpty()){
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN){
                downX=event.getX();downY=event.getY();downTime=event.getEventTime();
            }else if(event.getActionMasked()==MotionEvent.ACTION_UP && event.getEventTime()-downTime<650){
                float dy=event.getY()-downY,dx=event.getX()-downX;
                if(Math.abs(dy)>dp(55)&&Math.abs(dy)>Math.abs(dx)*1.35){
                    MotionEvent stop=MotionEvent.obtain(event);stop.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(stop);stop.recycle();
                    if(dy<0)drawer(false,-1);
                    else if(downX<root.getWidth()*.5f)inboxPage();
                    else quickPage();
                    return true;
                }
            }
        }
        return super.dispatchTouchEvent(event);
    }
    private boolean isHome(){
        if(Build.VERSION.SDK_INT>=29){
            RoleManager m=getSystemService(RoleManager.class);
            return m!=null&&m.isRoleAvailable(RoleManager.ROLE_HOME)&&m.isRoleHeld(RoleManager.ROLE_HOME);
        }
        android.content.pm.ResolveInfo ri=getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),0);
        return ri!=null&&ri.activityInfo!=null&&getPackageName().equals(ri.activityInfo.packageName);
    }
    private void chooseHome(){
        if(!isHome()&&Build.VERSION.SDK_INT>=29){
            RoleManager r=getSystemService(RoleManager.class);
            if(r!=null && r.isRoleAvailable(RoleManager.ROLE_HOME)){intent(r.createRequestRoleIntent(RoleManager.ROLE_HOME));return;}
        }
        open(Settings.ACTION_HOME_SETTINGS);
    }
    private void appearance(){
        int ink=accent(),mode=prefs.getInt("wall",3);
        if(previousColour!=ink||previousMode!=mode){glass.tint(ink,mode);previousColour=ink;previousMode=mode;}
        int font=prefs.getInt("font",ClockFace.FOLLOW_UI);
        clock.setTypeface(font==ClockFace.FOLLOW_UI?KoggType.display():ClockFace.font(font));
        clock.setLetterSpacing(font==3?-.06f:-.045f);
        clock.setTextColor(blend(WHITE,ink,.20f));
        clock.setShadowLayer(dp(7),0,dp(2),0x38000024);
        if(gauge!=null)gauge.invalidate();time();sync();
    }
    private int blend(int a,int b,float t){
        return Color.rgb((int)(Color.red(a)*(1-t)+Color.red(b)*t),(int)(Color.green(a)*(1-t)+Color.green(b)*t),(int)(Color.blue(a)*(1-t)+Color.blue(b)*t));
    }
    private void time(){
        Date n=new Date();
        boolean full=prefs.getBoolean("format",DateFormat.is24HourFormat(this));
        clock.setText(new SimpleDateFormat(full?"HH:mm":"h:mm",Locale.getDefault()).format(n));
        date.setText(new SimpleDateFormat(full?"EEEE, d MMMM":"EEEE, d MMMM   ·   a",Locale.getDefault()).format(n));
    }
    private void battery(){
        if(gauge==null)return;
        BatteryManager b=getSystemService(BatteryManager.class);if(b==null)return;
        int level=b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        gauge.power=level;gauge.charging=b.isCharging();gauge.invalidate();

        gauge.setContentDescription(level+"% battery");
    }
    private int lastActive=-2,lastInk,lastBadge=-1;
    private void sync(){
        if(isDestroyed())return;
        boolean active=RearLink.active();
        int page=Math.floorMod(RearLink.page(),RearPanel.PAGE_COUNT);
        String name=new String[]{"Clock","Alerts","Music","Tools","Camera"}[page];
        String label=active?name+(RearLink.awake(this)?"  ·  Live":"  ·  Idle"):"Off";
        if(!label.contentEquals(linkState.getText()))linkState.setText(label);
        int next=active?page:-1, ink=accent();
        if(lastActive!=next || lastInk!=ink)for(int i=0;i<pages.length;i++){
            pages[i].ink(active && i==page?DARK:WHITE);
            FrameLayout holder=(FrameLayout)pages[i].getParent();
            if(active&&i==page){
                int inset=dp(4);
                holder.setBackground(new InsetDrawable(round(accent(),28),inset,dp(6),inset,dp(6)));
            }else holder.setBackground(null);
        }
        lastActive=next;lastInk=ink;
        int count=Alerts.count(this);
        if(inbox!=null)inbox.refresh();
        if(quickPanel!=null && count!=lastBadge)quickPanel.refresh();
        if(count==lastBadge)return;
        lastBadge=count;
        miniCount.setText(count==0?"":count>99?"99+":String.valueOf(count));
        miniCount.setVisibility(count==0?View.GONE:View.VISIBLE);
    }
    private final class Gauge extends View {
        int power=-1;boolean charging;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Gauge(){super(HomeActivity.this);}
        @Override protected void onDraw(Canvas c){
            float x=getWidth()/2f,y=getHeight()/2f,r=Math.min(x,y)*.82f;
            p.setStrokeWidth(r*.16f);p.setStyle(Paint.Style.STROKE);p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0x32ffffff);c.drawCircle(x,y,r,p);
            p.setColor(charging?0xff9afdd1:accent());
            if(power>=0)c.drawArc(x-r,y-r,x+r,y+r,-90,3.6f*power,false,p);
            p.setTextAlign(Paint.Align.CENTER);p.setTextSize(r*.56f);p.setColor(WHITE);
            p.setTypeface(KoggType.ui(true));p.setStyle(Paint.Style.FILL);
            if(p.measureText("100%")>r*1.7f)p.setTextSize(r*.46f);
            c.drawText(power<0?"–":power+"%",x,y-(p.ascent()+p.descent())*.5f,p);
        }
    }
    private void buildHome(){
        desktop=box(false);
        desktop.setPadding(dp(18),dp(6),dp(18),dp(9));
        area.addView(desktop,new FrameLayout.LayoutParams(-1,-1));
        desktop.setOnLongClickListener(v->{centre();return true;});
        LinearLayout hero=box(false);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        date=txt("",17,WHITE,true);date.setShadowLayer(6,0,2,0x65010716);
        date.setSingleLine();date.setAutoSizeTextTypeUniformWithConfiguration(11,16,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        hero.addView(date,lp(-1,29,0));
        clock=txt("12:00",90,WHITE,false);clock.setSingleLine();
        clock.setAutoSizeTextTypeUniformWithConfiguration(38,compact?89:105,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        hero.addView(clock,lp(-1,compact?99:119,0));desktop.addView(hero,lp(-1,-2,compact?24:49));
        hero.setOnClickListener(v->studioPage());hero.setOnLongClickListener(v->{open(android.provider.AlarmClock.ACTION_SHOW_ALARMS);return true;});
        space(desktop,2.3f);
        LinearLayout panel=box(true);
        panel.setBackground(glass.pane(29,false));panel.setPadding(dp(14),dp(5),dp(9),dp(5));
        desktop.addView(panel,lp(-1,compact?70:79,10));
        LinearLayout left=box(true);
        weighted(panel,left,1,-1,0);
        LinearLayout captions=box(false);
        TextView mini=txt("Mini screen",16,WHITE,true);mini.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        mini.setSingleLine(true);mini.setAutoSizeTextTypeUniformWithConfiguration(10,16,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        captions.addView(mini,lp(-1,24,0));
        linkState=txt("On standby",12.5f,0xeaffffff,false);
        linkState.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);linkState.setSingleLine();
        linkState.setEllipsize(TextUtils.TruncateAt.END);
        linkState.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        captions.addView(linkState,lp(-1,20,1));
        if(getResources().getConfiguration().screenWidthDp>=398){
            gauge=new Gauge();left.addView(gauge,lp(46,49,0));
        }
        weighted(left,captions,1,-2,9);
        hit(left,"Mini screen settings",this::miniScreen);
        String[] keys={"clock","bell","music","tools"};
        int small=getResources().getConfiguration().screenWidthDp<370?41:48;
        for(int i=0;i<4;i++){
            int page=i;FrameLayout cell=new FrameLayout(this);panel.addView(cell,lp(small,52,0));
            Glyph icon=new Glyph(this,keys[i],22,WHITE);
            cell.addView(icon,new FrameLayout.LayoutParams(-1,-1));
            hit(cell,new String[]{"Show clock","Show notifications","Show music","Show timers and calendar"}[i]+" on the mini screen",
                ()->{RearLink.page(this,page);sync();});
            pages[i]=icon;
            if(i==1){
                miniCount=txt("",9.5f,DARK,true);miniCount.setBackground(round(0xffffe1b7,12));
                miniCount.setMinimumWidth(dp(16));miniCount.setPadding(dp(3),0,dp(3),0);
                FrameLayout.LayoutParams m=new FrameLayout.LayoutParams(-2,dp(16),Gravity.CENTER_HORIZONTAL|Gravity.TOP);
                cell.addView(miniCount,m);miniCount.setTranslationX(dp(12));miniCount.setTranslationY(dp(2));
            }
        }
        space(desktop,.4f);
        pinsA=box(true);pinsB=box(true);
        desktop.addView(pinsA,lp(-1,compact?80:92,12));
        desktop.addView(pinsB,lp(-1,compact?80:92,15));
        space(desktop,.28f);
        LinearLayout find=box(true);find.setBackground(glass.pane(24,false));
        find.addView(new Glyph(this,"search",16,WHITE),lp(22,30,0));find.addView(txt("Search",14,WHITE,true),lp(56,30,0));
        hit(find,"Search apps",()->drawer(true,-1));
        LinearLayout shortcuts=box(true);shortcuts.addView(find,lp(109,42,0));
        LinearLayout.LayoutParams appsIcon=lp(43,43,0);appsIcon.leftMargin=dp(8);
        shortcuts.addView(symbol("control","Quick controls",this::quickPage),appsIcon);
        LinearLayout.LayoutParams bellIcon=lp(43,43,0);bellIcon.leftMargin=dp(8);
        shortcuts.addView(symbol("bell","Notifications",this::inboxPage),bellIcon);
        LinearLayout.LayoutParams cameraIcon=lp(43,43,0);cameraIcon.leftMargin=dp(8);
        shortcuts.addView(symbol("camera","Rear camera",this::cameraPage),cameraIcon);
        desktop.addView(shortcuts,lp(-1,46,compact?4:12));
        space(desktop,.29f);
        dock=box(true);dock.setBackground(glass.pane(32,false));dock.setPadding(dp(6),0,dp(6),0);
        desktop.addView(dock,lp(-1,compact?76:89,12));
        if(catalog.all().isEmpty()){
            TextView pending=txt("Loading apps…",14,SOFT,false);
            dock.addView(pending,lp(-1,-2,0));
        }
    }
    private void onCatalog(){
        List<HomeApps.Entry> initial=catalog.initial();
        for(int i=0;i<12;i++){
            String fallback=i<initial.size()?initial.get(i).id:"";
            slots[i]=prefs.getString("pin"+i,fallback);
            if(catalog.find(slots[i])==null)slots[i]="";
            for(int j=0;j<i;j++)if(slots[i].equals(slots[j]))slots[i]="";
        }
        bindPins();
        if(adapter!=null)adapter.filter(search.getText().toString());
    }
    private void storePins(){
        SharedPreferences.Editor e=prefs.edit();
        for(int i=0;i<12;i++)e.putString("pin"+i,slots[i]==null?"":slots[i]);
        e.apply();bindPins();
    }
    private void putPin(int slot,String id){
        for(int i=0;i<12;i++)if(id.equals(slots[i]))slots[i]=slots[slot];
        slots[slot]=id;storePins();close();
    }
    private void bindPins(){
        pinsA.removeAllViews();pinsB.removeAllViews();dock.removeAllViews();
        for(int i=0;i<12;i++){
            int pos=i;
            HomeApps.Entry app=catalog.find(slots[pos]);
            View cell=cell(app,pos>=8,false);
            if(app==null)hit(cell,"Choose app",()->drawer(false,pos));
            else{
                hit(cell,app.label,()->catalog.launch(app));
                cell.setOnLongClickListener(v->{edit(app,pos);return true;});
            }
            weighted(pos<4?pinsA:pos<8?pinsB:dock,cell,1,-1,0);
        }
    }
    private View cell(HomeApps.Entry e,boolean lower,boolean drawer){
        LinearLayout v=box(false);
        int preferred=drawer?49:compact?53:57;
        int size=Math.min((getResources().getConfiguration().screenWidthDp-60)/4,
            preferred+prefs.getInt("iconDelta",0));
        if(e==null){
            FrameLayout add=new FrameLayout(this);add.setBackground(glass.pane(18,false));
            add.addView(new Glyph(this,"plus",22,WHITE),new FrameLayout.LayoutParams(-1,-1));
            v.addView(add,lp(size,size,0));
        }else{
            FrameLayout shell=new FrameLayout(this);shell.setClipChildren(false);
            ImageView icon=new ImageView(this);icon.setScaleType(ImageView.ScaleType.FIT_CENTER);icon.setImageDrawable(catalog.icon(e));
            icon.setBackground(round(0x04000000,Math.max(9,(int)(size*.24f))));icon.setClipToOutline(true);
            int side=dp(size);
            shell.addView(icon,new FrameLayout.LayoutParams(side,side,Gravity.CENTER));
            v.addView(shell,lp(size,size,0));
        }
        if(!lower){
            TextView name=txt(e==null?"Add":e.label,drawer?12:12.6f,WHITE,true);
            name.setPadding(dp(2),0,dp(2),0);name.setSingleLine();name.setEllipsize(TextUtils.TruncateAt.END);
            name.setShadowLayer(7,0,2,0xfc000715);
            v.addView(name,lp(-1,20,4));
        }
        return v;
    }
    private void hideIme(){
        if(search!=null)getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(),0);
    }
    private void close(){
        boolean wasPrivate=inbox!=null;
        inbox=null;quickPanel=null;
        hideIme();sheet="";grid=null;adapter=null;search=null;results=null;replace=-1;
        if(overlay!=null){overlay.animate().cancel();area.removeView(overlay);overlay=null;}
        desktop.setVisibility(View.VISIBLE);
        if(wasPrivate)getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private FrameLayout overlay(String tag){
        close();sheet=tag;overlay=new FrameLayout(this);overlay.setClickable(true);
        overlay.setBackground(glass.pane(30,true));desktop.setVisibility(View.INVISIBLE);
        area.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        overlay.setAlpha(.2f);overlay.setTranslationY(dp(30));
        overlay.animate().alpha(1f).translationY(0).setDuration(205).start();
        return overlay;
    }
    private LinearLayout header(String title,Runnable done){
        LinearLayout line=box(true);TextView titleView=txt(title,26,WHITE,true);titleView.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        titleView.setSingleLine();titleView.setEllipsize(TextUtils.TruncateAt.END);
        weighted(line,titleView,1,56,0);line.addView(symbol("close","Close",done),lp(46,46,0));return line;
    }
    private LinearLayout page(String tag,String title){
        FrameLayout screen=overlay(tag);
        ScrollView view=new ScrollView(this);view.setVerticalScrollBarEnabled(false);
        LinearLayout group=box(false);group.setPadding(dp(19),dp(14),dp(19),dp(28));
        group.addView(header(title,this::close),lp(-1,58,0));view.addView(group,new ScrollView.LayoutParams(-1,-2));
        screen.addView(view,new FrameLayout.LayoutParams(-1,-1));return group;
    }
    private void drawer(boolean keyboard,int slot){
        FrameLayout parent=overlay("apps");replace=slot;
        LinearLayout content=box(false);content.setPadding(dp(14),dp(10),dp(14),dp(5));
        parent.addView(content,new FrameLayout.LayoutParams(-1,-1));
        content.addView(header(slot==-1?"All apps":"Choose app",this::close),lp(-1,58,0));
        LinearLayout bar=box(true);bar.setBackground(glass.pane(25,false));bar.setPadding(dp(12),0,dp(8),0);
        bar.addView(new Glyph(this,"search",20,SOFT),lp(24,40,0));
        search=new EditText(this);search.setTypeface(KoggType.ui(false));search.setBackground(null);search.setTextColor(WHITE);search.setHintTextColor(SOFT);
        search.setHint("Search installed apps");search.setTextSize(16);search.setSingleLine(true);
        search.setPadding(dp(8),0,0,0);search.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        weighted(bar,search,1,-1,0);
        content.addView(bar,lp(-1,52,10));
        results=txt("",13,SOFT,false);results.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        results.setPadding(dp(6),0,0,0);content.addView(results,lp(-1,39,3));
        grid=new GridView(this);grid.setNumColumns(getResources().getConfiguration().screenWidthDp<350?3:4);
        grid.setVerticalSpacing(dp(10));grid.setSelector(android.R.color.transparent);grid.setClipToPadding(false);
        grid.setPadding(0,0,0,dp(24));grid.setVerticalScrollBarEnabled(false);
        LinearLayout.LayoutParams layout=lp(-1,0,0);layout.weight=1;content.addView(grid,layout);
        adapter=new SearchList();grid.setAdapter(adapter);adapter.filter("");
        grid.setOnItemClickListener((p,v,pos,id)->choose(adapter.getItem(pos)));
        grid.setOnItemLongClickListener((p,v,pos,id)->{edit(adapter.getItem(pos),-1);return true;});
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable s){if(adapter!=null)adapter.filter(s.toString());}
        });
        search.setOnEditorActionListener((v,action,e)->{if(adapter!=null&&adapter.getCount()>0)choose(adapter.getItem(0));return true;});
        grid.setFocusableInTouchMode(true);grid.requestFocus();
        if(keyboard)search.postDelayed(()->{if(search!=null){search.requestFocus();getSystemService(InputMethodManager.class).showSoftInput(search,InputMethodManager.SHOW_IMPLICIT);}},175);
    }
    private void choose(HomeApps.Entry e){if(replace>=0)putPin(replace,e.id);else{close();catalog.launch(e);}}
    private final class SearchList extends BaseAdapter {
        private final List<HomeApps.Entry> visible=new ArrayList<>();
        void filter(String raw){
            String q=raw.trim().toLowerCase(Locale.getDefault());
            visible.clear();List<HomeApps.Entry> others=new ArrayList<>();
            for(HomeApps.Entry e:catalog.all()){
                String label=e.label.toLowerCase(Locale.getDefault());
                if(label.startsWith(q)||(e.pkg.equals(getPackageName())&&"rear clock".startsWith(q)))visible.add(e);else if(label.contains(q))others.add(e);
            }
            visible.addAll(others);
            results.setText(catalog.all().isEmpty()?"Loading apps…":visible.isEmpty()?"No matching apps":visible.size()+" apps"+(replace<0?"   ·   Hold an app to pin it":""));
            notifyDataSetChanged();grid.setSelection(0);
        }
        public int getCount(){return visible.size();}
        public HomeApps.Entry getItem(int n){return visible.get(n);}
        public long getItemId(int n){return n;}
        public View getView(int i,View ignored,ViewGroup parent){
            HomeApps.Entry e=getItem(i);View v=cell(e,false,true);v.setContentDescription(e.label);
            v.setLayoutParams(new AbsListView.LayoutParams(-1,dp(85)));return v;
        }
    }
    private void edit(HomeApps.Entry app,int pos){
        LinearLayout group=page("edit",app.label);
        if(pos>=0){
            row(group,"apps","Replace app","Choose another app for this position",()->drawer(false,pos));
            row(group,"close","Unpin","Keep this app in All apps",()->{slots[pos]="";storePins();close();});
        }
        row(group,"settings","App info","Android permissions and storage",()->catalog.info(app));
        heading(group,"Choose a position");
        for(int r=0;r<3;r++){
            if(r==2)heading(group,"Dock");
            LinearLayout line=box(true);group.addView(line,lp(-1,87,12));
            for(int j=0;j<4;j++){
                int k=r*4+j;HomeApps.Entry existing=catalog.find(slots[k]);
                View cell=cell(existing,false,true);weighted(line,cell,1,-1,0);
                hit(cell,"Pin to "+(existing==null?"empty position":existing.label),()->putPin(k,app.id));
            }
        }
    }
    private void heading(LinearLayout group,String text){
        TextView label=txt(text,16,WHITE,true);label.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        label.setPadding(dp(4),0,0,0);group.addView(label,lp(-1,28,17));
    }
    private void row(LinearLayout group,String key,String name,String subtitle,Runnable click){
        LinearLayout card=box(true);card.setBackground(glass.pane(24,false));card.setPadding(dp(15),dp(13),dp(13),dp(13));
        card.setMinimumHeight(dp(62));group.addView(card,lp(-1,-2,9));
        card.addView(new Glyph(this,key,23,accent()),lp(28,32,0));
        LinearLayout texts=box(false);weighted(card,texts,1,-2,12);
        TextView title=txt(name,16,WHITE,true);title.setGravity(Gravity.START);texts.addView(title,lp(-1,-2,0));
        if(!subtitle.isEmpty()){
            TextView sub=txt(subtitle,13,SOFT,false);sub.setGravity(Gravity.START);
            texts.addView(sub,lp(-1,-2,4));
        }
        card.addView(new Glyph(this,"right",17,SOFT),lp(22,27,0));hit(card,null,click);
    }
    private View control(String icon,String text,String action){
        LinearLayout b=box(false);b.setBackground(glass.pane(23,false));
        b.addView(new Glyph(this,icon,25,WHITE),lp(36,32,0));
        TextView caption=txt(text,13,WHITE,true);caption.setSingleLine();
        caption.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        b.addView(caption,lp(-1,22,3));
        hit(b,text,()->open(action));return b;
    }
    private void cameraPage(){
        close();
        RearCameraActivity.open(this,false);
    }
    private void inboxPage(){
        if(!Alerts.unlocked(this))return;
        FrameLayout host=overlay("inbox");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        inbox=new InboxView(this,glass,this::close,RearLink::replyFromHome);
        host.addView(inbox,new FrameLayout.LayoutParams(-1,-1));
        inbox.refresh();
    }
    private void quickPage(){
        FrameLayout host=overlay("quick");
        quickPanel=new QuickPanel(this,glass,this::close,this::inboxPage,this::centre,
                this::miniScreen,this::cameraPage,this::settingsPage);
        host.addView(quickPanel,new FrameLayout.LayoutParams(-1,-1));
        quickPanel.refresh();
    }
    private void centre(){
        LinearLayout group=page("centre","Control centre");
        LinearLayout quick=box(true);group.addView(quick,lp(-1,89,10));
        weighted(quick,control("wifi","Wi-Fi",Settings.ACTION_WIFI_SETTINGS),1,-1,0);
        weighted(quick,control("bt","Bluetooth",Settings.ACTION_BLUETOOTH_SETTINGS),1,-1,6);
        weighted(quick,control("sound","Sound",Settings.ACTION_SOUND_SETTINGS),1,-1,6);
        weighted(quick,control("sun","Display",Settings.ACTION_DISPLAY_SETTINGS),1,-1,6);
        heading(group,"Personalise");
        row(group,"clock","Clock Studio","Faces, fonts, colours and presets",this::studioPage);
        row(group,"mini","Mini screen","Panel controls, previews and message pop-ups",this::miniScreen);
        row(group,"camera","Rear camera","Take and review photos on the mini screen",this::cameraPage);
        row(group,"type","Interface font",KoggType.names[KoggType.choice()],this::typePage);
        row(group,"sun","Display & camera","Refresh rate, battery and camera shortcuts",this::performancePage);
        heading(group,"Wallpaper");
        LinearLayout modes=box(true);group.addView(modes,lp(-1,52,9));
        for(int i=0;i<4;i++){
            int k=i;TextView v=txt(new String[]{"Prism","Dusk","Jade","Fjord"}[k],14,WHITE,true);
            if(prefs.getInt("wall",3)==i){v.setTextColor(DARK);v.setBackground(round(accent(),24));}else v.setBackground(glass.pane(24,false));
            weighted(modes,v,1,-1,i==0?0:6);hit(v,null,()->{prefs.edit().putInt("wall",k).apply();appearance();centre();});
        }
        heading(group,"Icon size");
        LinearLayout sizes=box(true);group.addView(sizes,lp(-1,48,9));
        for(int i=0;i<3;i++){
            int delta=(i-1)*7;TextView v=txt(new String[]{"Compact","Standard","Large"}[i],14,WHITE,true);
            if(prefs.getInt("iconDelta",0)==delta){v.setTextColor(DARK);v.setBackground(round(accent(),24));}else v.setBackground(glass.pane(24,false));
            weighted(sizes,v,1,-1,i==0?0:6);hit(v,null,()->{prefs.edit().putInt("iconDelta",delta).apply();bindPins();close();});
        }
        heading(group,"System");
        row(group,"control","Add KOGG controls tile","Open the panel from Android Quick Settings",()->PanelTile.request(this));
        row(group,"bell","Add KOGG inbox tile","Open notifications from Android Quick Settings",()->InboxTile.request(this));
        row(group,"up","KOGG-OS updates","Version, signed updates and Android settings",this::updatesPage);
        row(group,"settings","Phone settings","Apps, accessibility, privacy and more",this::settingsPage);
        row(group,"home",isHome()?"Change default Home":"Use KOGG-OS as Home","Choose your home app",this::chooseHome);
        TextView tip=txt("Swipe up for apps. Swipe down on the left for notifications or the right for controls. Hold the wallpaper to personalise.",13,SOFT,false);
        group.addView(tip,lp(-1,-2,17));
    }
    private void settingsPage(){
        LinearLayout group=page("settings","Phone settings");
        row(group,"control","Add KOGG controls tile","Access the panel from Android Quick Settings",()->PanelTile.request(this));
        row(group,"bell","Add KOGG inbox tile","Open notifications from Android Quick Settings",()->InboxTile.request(this));
        row(group,"mini","Mini screen","Controls, notifications and rotation",this::miniScreen);
        row(group,"type","Interface font",KoggType.names[KoggType.choice()],this::typePage);
        row(group,"access","Accessibility","Screen reader, magnification and text size",()->open(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        row(group,"bell","Notifications","App alerts and notification preferences",()->open("android.settings.NOTIFICATION_SETTINGS"));
        row(group,"apps","Apps","Manage installed applications",()->open(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS));
        row(group,"battery","Battery","Power and usage",()->open(Intent.ACTION_POWER_USAGE_SUMMARY));
        row(group,"control","Security","Screen lock and device security",()->open(Settings.ACTION_SECURITY_SETTINGS));
        row(group,"clock","Date & time","Time zone and automatic time",()->open(Settings.ACTION_DATE_SETTINGS));
        row(group,"up","KOGG-OS updates","Local updates and Android updates",this::updatesPage);
        row(group,"settings","All Android settings","",()->open(Settings.ACTION_SETTINGS));
    }
    private void typePage(){
        LinearLayout group=page("fonts","Interface font");
        TextView intro=txt("Choose a font for Home and the mini screen. You can set clock numerals separately in Clock Studio.",14,SOFT,false);
        intro.setGravity(Gravity.START);group.addView(intro,lp(-1,-2,10));
        for(int i=0;i<KoggType.names.length;i++){
            int index=i;
            boolean active=KoggType.choice()==i;
            LinearLayout tile=box(false);tile.setBackground(active?round(accent(),24):glass.pane(24,false));
            tile.setPadding(dp(17),dp(14),dp(17),dp(14));group.addView(tile,lp(-1,-2,12));
            TextView label=txt(KoggType.names[i],19,active?DARK:WHITE,true);
            label.setTypeface(KoggType.sample(i));label.setGravity(Gravity.START);tile.addView(label,lp(-1,-2,0));
            TextView sample=txt("Aa   0123456789"+(active?"     ·     Selected":""),13,active?DARK:SOFT,false);
            sample.setGravity(Gravity.START);sample.setTypeface(KoggType.sample(i));tile.addView(sample,lp(-1,-2,4));
            tile.setSelected(active);
            hit(tile,KoggType.names[i]+(active?", selected":""),()->{
                if(index!=KoggType.choice()){
                    KoggType.choose(index);close();
                    area.removeView(desktop);lastActive=-2;lastBadge=-1;
                    buildHome();appearance();battery();if(!catalog.all().isEmpty())onCatalog();
                    RearLink.apply();
                }else close();
            });
        }
        row(group,"clock","Clock Studio","Choose KOGG-OS under Numerals to follow this font",this::studioPage);
    }
    private void miniScreen(){
        close(); intent(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
    private void updatesPage(){
        FrameLayout host=overlay("updates");
        host.addView(new Updates(this,glass,this::close),new FrameLayout.LayoutParams(-1,-1));
    }
    private void studioPage(){
        FrameLayout host=overlay("studio");
        host.addView(new Studio(this,glass,this::appearance,this::close),new FrameLayout.LayoutParams(-1,-1));
    }
    private void performancePage(){
        FrameLayout host=overlay("performance");
        host.addView(new Performance(this,glass,()->Performance.apply(this),this::close),new FrameLayout.LayoutParams(-1,-1));
    }
}

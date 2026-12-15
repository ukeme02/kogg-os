package dev.rearclock.play20c;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.function.Consumer;

/** A transient view of active alerts. Home owns the listener and secure window. */
final class InboxView extends ScrollView {
    private static final int FILL=-1, WRAP=-2, PAGE=12;
    private static final int WHITE=0xfff7faff, SOFT=0xffd2dfef, BLUE=0xffb6e2ff;
    private final Activity host;
    private final Crystal glass;
    private final Consumer<Alerts.Item> reply;
    private final LinearLayout cards;
    private final Button more;
    private int limit=PAGE;
    private String state="";
    private final Runnable update=this::refresh;

    InboxView(Activity host,Crystal glass,Runnable close,Consumer<Alerts.Item> reply){
        super(host);
        this.host=host;this.glass=glass;this.reply=reply;
        setSaveEnabled(false);setSaveFromParentEnabled(false);
        setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if(Build.VERSION.SDK_INT>=29)setImportantForContentCapture(IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        if(Build.VERSION.SDK_INT>=34)setAccessibilityDataSensitive(ACCESSIBILITY_DATA_SENSITIVE_YES);
        setVerticalScrollBarEnabled(false);
        LinearLayout content=box(false);
        content.setPadding(dp(16),dp(15),dp(16),dp(28));
        addView(content,new ScrollView.LayoutParams(FILL,WRAP));
        LinearLayout header=box(true);
        header.setPaddingRelative(dp(4),0,dp(2),dp(7));
        TextView title=text("Notifications",25,WHITE,true);
        if(Build.VERSION.SDK_INT>=28){
            title.setAccessibilityHeading(true);
            setAccessibilityPaneTitle("Notifications");
        }
        header.addView(title,weight());
        Glyph done=new Glyph(host,"close",21,WHITE);
        done.setBackground(glass.orb());done.setContentDescription("Close notifications");
        hit(done,close);
        header.addView(done,lp(48,48,0));
        content.addView(header,lp(FILL,WRAP,0));
        cards=box(false);
        content.addView(cards,lp(FILL,WRAP,0));
        more=button("Show more",BLUE,()->{limit+=PAGE;refresh();});
        more.setVisibility(GONE);
        content.addView(more,lp(FILL,WRAP,12));
    }

    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout.LayoutParams lp(int w,int h,int top){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h));
        p.topMargin=dp(top);return p;
    }
    private LinearLayout.LayoutParams weight(){return new LinearLayout.LayoutParams(0,WRAP,1);}
    private LinearLayout box(boolean row){
        LinearLayout v=new LinearLayout(host);
        v.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        v.setGravity(row?Gravity.CENTER_VERTICAL:Gravity.START);
        return v;
    }
    private TextView text(String value,int size,int ink,boolean strong){
        TextView t=new TextView(host);
        t.setText(value);t.setTextSize(size);t.setTextColor(ink);t.setTypeface(KoggType.ui(strong));
        return t;
    }
    private GradientDrawable round(int ink,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(ink);g.setCornerRadius(dp(radius));return g;
    }
    private void hit(View v,Runnable action){
        v.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        v.setFocusable(true);
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(0x35d3ebff),null,round(WHITE,20)));
        v.setOnClickListener(x->{if(foreground())action.run();});
    }
    private Button button(String label,int ink,Runnable action){
        Button b=new Button(host);
        b.setAllCaps(false);b.setText(label);b.setTextSize(14);b.setTextColor(ink);
        b.setTypeface(KoggType.ui(true));b.setStateListAnimator(null);
        b.setBackground(round(0x14ffffff,16));b.setMinWidth(0);b.setMinimumWidth(0);
        b.setMinHeight(dp(48));b.setPadding(dp(6),dp(9),dp(6),dp(9));
        hit(b,action);return b;
    }

    private boolean foreground(){
        return isAttachedToWindow() && isShown() && getWindowVisibility()==VISIBLE && hasWindowFocus()
            && !host.isFinishing() && !host.isDestroyed() && Alerts.unlocked(host);
    }
    private void clear(){
        removeCallbacks(update);
        cards.removeAllViews();more.setVisibility(GONE);state="";limit=PAGE;
        scrollTo(0,0);
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)refresh();else clear();
    }
    @Override public void onVisibilityAggregated(boolean visible){
        super.onVisibilityAggregated(visible);
        if(visible)post(update);else clear();
    }
    @Override protected void onDetachedFromWindow(){
        super.onDetachedFromWindow();
        clear();
    }

    /** Called from Home's existing listener. Never replace the rear display's callback. */
    void refresh(){
        removeCallbacks(update);
        if(!foreground()){clear();return;}
        if(!Alerts.enabled(host)){
            notice("Allow notification access","Choose KOGG-OS in Android settings to see new alerts here.",
                "Notification access",this::access);
            return;
        }
        if(!Alerts.connected()){
            notice("Connecting to Android","Your notifications will appear when the service connects.",
                "Check access",this::access);
            return;
        }
        if(!Alerts.detailsAllowed(host)){
            notice("Previews are off","To read and reply here, turn on Previews & voice replies in Mini screen settings.",
                "Mini screen settings",()->host.startActivity(new Intent(host,MainActivity.class)));
            return;
        }
        List<Alerts.Item> items=Alerts.items(host);
        if(!foreground() || !Alerts.detailsAllowed(host) || !Alerts.connected() || !Alerts.enabled(host)){
            clear();return;
        }
        if(items.isEmpty()){
            notice("All caught up","New alerts will appear here.",null,null);
            return;
        }
        if(!state.isEmpty()){cards.removeAllViews();state="";}
        int count=Math.min(items.size(),limit);
        for(int i=0;i<count;i++){
            Alerts.Item item=items.get(i);
            // Preserve expanded cards, especially when a new notification arrives at the top.
            int match=i;
            while(match<cards.getChildCount() && !((Card)cards.getChildAt(match)).item.sameCard(item))match++;
            if(match==cards.getChildCount())cards.addView(new Card(item),i,lp(FILL,WRAP,9));
            else if(match>i)cards.removeViews(i,match-i);
        }
        if(cards.getChildCount()>count)cards.removeViews(count,cards.getChildCount()-count);
        more.setVisibility(items.size()>count?VISIBLE:GONE);
        if(!foreground() || !Alerts.detailsAllowed(host))clear();
    }

    private void notice(String title,String body,String label,Runnable action){
        if(title.equals(state))return;
        clear();state=title;
        LinearLayout panel=box(false);panel.setBackground(glass.pane(24,true));
        panel.setPadding(dp(20),dp(27),dp(20),dp(24));panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.addView(new Glyph(host,"bell",32,BLUE),lp(44,44,0));
        TextView name=text(title,19,WHITE,true);name.setGravity(Gravity.CENTER);
        panel.addView(name,lp(FILL,WRAP,10));
        TextView hint=text(body,14,SOFT,false);hint.setGravity(Gravity.CENTER);
        panel.addView(hint,lp(FILL,WRAP,5));
        if(action!=null)panel.addView(button(label,BLUE,action),lp(FILL,WRAP,18));
        cards.addView(panel,lp(FILL,WRAP,18));
    }
    private void access(){
        if(Build.VERSION.SDK_INT>=30 && settings(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    new ComponentName(host,Alerts.class).flattenToString())))return;
        if(!settings(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
            Toast.makeText(host,"Search Android Settings for notification access.",Toast.LENGTH_LONG).show();
    }
    private boolean settings(Intent intent){
        try{
            ResolveInfo system=host.getPackageManager().resolveActivity(intent,
                PackageManager.MATCH_SYSTEM_ONLY|PackageManager.MATCH_DEFAULT_ONLY);
            if(system==null || system.activityInfo==null)return false;
            host.startActivity(intent.setClassName(system.activityInfo.packageName,system.activityInfo.name));
            return true;
        }catch(RuntimeException unavailable){return false;}
    }
    private View icon(String pkg){
        try{
            ImageView image=new ImageView(host);
            image.setImageDrawable(host.getPackageManager().getApplicationIcon(pkg));
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setBackground(round(0x0fffffff,10));image.setClipToOutline(true);
            return image;
        }catch(PackageManager.NameNotFoundException|RuntimeException ignored){
            return new Glyph(host,"bell",23,BLUE);
        }
    }

    private final class Card extends LinearLayout {
        final Alerts.Item item;
        final LinearLayout face;
        final Glyph arrow;
        final TextView title,body;
        LinearLayout actions;
        boolean expanded;

        Card(Alerts.Item item){
            super(host);
            this.item=item;
            setOrientation(VERTICAL);setBackground(glass.pane(23,true));
            face=box(false);face.setPadding(dp(16),dp(13),dp(16),dp(15));
            addView(face,lp(FILL,WRAP,0));
            LinearLayout row=box(true);
            row.addView(icon(item.publisher),lp(33,33,0));
            TextView app=text(item.app,14,SOFT,true);
            app.setPaddingRelative(dp(10),0,dp(6),0);app.setMaxLines(2);app.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(app,weight());
            int flags=DateUtils.isToday(item.postedAt())?DateUtils.FORMAT_SHOW_TIME:
                DateUtils.FORMAT_SHOW_DATE|DateUtils.FORMAT_ABBREV_MONTH|DateUtils.FORMAT_NO_YEAR;
            String time=DateUtils.formatDateTime(host,item.postedAt(),flags);
            boolean compact=getResources().getConfiguration().fontScale>1.35f
                || getResources().getConfiguration().screenWidthDp<320;
            TextView stamp=text(time,12,SOFT,false);
            if(!compact)row.addView(stamp,lp(WRAP,WRAP,0));
            arrow=new Glyph(host,"right",16,SOFT);
            LinearLayout.LayoutParams p=lp(18,24,0);p.setMarginStart(dp(6));
            row.addView(arrow,p);
            face.addView(row,lp(FILL,WRAP,0));
            if(compact)face.addView(stamp,lp(FILL,WRAP,5));
            boolean empty=item.title.isEmpty() && item.body.isEmpty();
            title=text(empty?"New notification":item.title,17,WHITE,true);
            if(title.length()>0)face.addView(title,lp(FILL,WRAP,8));
            body=text(item.body,15,SOFT,false);
            if(body.length()>0)face.addView(body,lp(FILL,WRAP,title.length()>0?2:7));
            for(int i=0;i<face.getChildCount();i++)
                face.getChildAt(i).setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            face.setContentDescription(item.app+". "+time+". "+title.getText()+" "+item.body);
            face.setAccessibilityDelegate(new View.AccessibilityDelegate(){
                @Override public void onInitializeAccessibilityNodeInfo(View host,AccessibilityNodeInfo info){
                    super.onInitializeAccessibilityNodeInfo(host,info);
                    info.setClassName(Button.class.getName());
                    info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                        AccessibilityNodeInfo.ACTION_CLICK,expanded?"Collapse notification":"Expand notification"));
                }
            });
            hit(face,()->{
                if(!Alerts.detailsAllowed(host)){refresh();return;}
                expand(!expanded);
            });
            expand(false);
        }
        private void expand(boolean show){
            expanded=show;
            title.setMaxLines(show?Integer.MAX_VALUE:1);body.setMaxLines(show?Integer.MAX_VALUE:2);
            title.setEllipsize(show?null:TextUtils.TruncateAt.END);body.setEllipsize(show?null:TextUtils.TruncateAt.END);
            arrow.setRotation(show?-90:90);
            if(show && actions==null)buildActions();
            if(actions!=null)actions.setVisibility(show?VISIBLE:GONE);
            if(Build.VERSION.SDK_INT>=30)face.setStateDescription(show?"Expanded":"Collapsed");
        }
        private void buildActions(){
            Button[] choices={
                item.canOpen()?button("Open",WHITE,()->{if(!item.open(host))stale();}):null,
                item.canReply()?button("Voice reply",BLUE,()->{
                    if(item.canReply() && item.stillCurrent(host))reply.accept(item);else stale();
                }):null,
                item.canDismiss()?button("Dismiss",0xffffc5bf,()->{
                    if(!item.dismiss(host))stale();
                    else{
                        for(int i=0;i<actions.getChildCount();i++)actions.getChildAt(i).setEnabled(false);
                        InboxView.this.postDelayed(update,400);
                    }
                }):null
            };
            int width=0,count=0;
            for(Button b:choices)if(b!=null){
                width=Math.max(width,(int)Math.ceil(b.getPaint().measureText(b.getText().toString()))+dp(22));
                count++;
            }
            boolean stack=width*count+dp(24)>getWidth();
            actions=box(!stack);actions.setPadding(dp(11),0,dp(11),dp(11));
            addView(actions,lp(FILL,WRAP,0));
            if(count==0){
                TextView info=text("No actions available",13,SOFT,false);info.setGravity(Gravity.CENTER);
                actions.addView(info,lp(FILL,WRAP,0));return;
            }
            for(Button b:choices)if(b!=null){
                LinearLayout.LayoutParams p=stack?lp(FILL,WRAP,4):weight();
                p.setMarginStart(dp(3));p.setMarginEnd(dp(3));actions.addView(b,p);
            }
        }
        private void stale(){
            Toast.makeText(host,"This action is no longer available.",Toast.LENGTH_SHORT).show();
            refresh();
        }
    }
}

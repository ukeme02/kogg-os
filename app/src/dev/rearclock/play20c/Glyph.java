package dev.rearclock.play20c;
import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Line artwork in a 24-unit square. */
final class Glyph extends View {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String key;
    private final int size;
    private int ink;
    Glyph(Context c,String key,int dp,int color) {
        super(c);this.key=key;size=dp;ink=color;
        p.setStrokeJoin(Paint.Join.ROUND);p.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void ink(int value){ink=value;invalidate();}
    private void dot(Canvas c,float x,float y,float radius) {
        p.setStyle(Paint.Style.FILL);c.drawCircle(x,y,radius,p);p.setStyle(Paint.Style.STROKE);
    }
    private void line(Canvas c,float... pts){c.drawLines(pts,p);}
    @Override protected void onDraw(Canvas c) {
        c.save();c.translate(getWidth()/2f,getHeight()/2f);
        float s=Math.min(Math.min(getWidth(),getHeight()),size*getResources().getDisplayMetrics().density)/24;
        c.scale(s,s);c.translate(-12,-12);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.8f);p.setColor(ink);
        switch(key) {
        case "clock":c.drawCircle(12,12,9,p);line(c,12,6,12,12,12,12,16,14);break;
        case "tools":c.drawCircle(12,14,8,p);line(c,10,2,14,2,12,2,12,5,12,14,16,11,18,7,20,5);break;
        case "bell":{
            Path t=new Path();t.moveTo(5,14);t.lineTo(5.8f,9);t.cubicTo(6,1,18,1,18.2f,9);
            t.lineTo(19,14);t.quadTo(22,18,18,18);t.lineTo(6,18);t.quadTo(2,18,5,14);
            c.drawPath(t,p); line(c,10,21,14,21,12,2,12,3);break;}
        case "music":line(c,9,17,9,6,9,6,20,3,20,3,20,14,9,9,20,6);
            c.drawOval(3,15,9,20,p);c.drawOval(14,12,20,17,p);break;
        case "search":c.drawCircle(10.5f,10.5f,7,p);line(c,16,16,21,21);break;
        case "close":line(c,6,6,18,18,18,6,6,18);break;
        case "control":line(c,3,6,7,6,13,6,21,6,3,17,12,17,18,17,21,17);
            c.drawCircle(10,6,3,p);c.drawCircle(15,17,3,p);break;
        case "mini":c.drawRoundRect(4,2,20,22,4,4,p);c.drawRoundRect(7,5,17,13,2,2,p);line(c,10,18,14,18);break;
        case "apps":for(int x=0;x<3;x++)for(int y=0;y<3;y++)dot(c,5+x*7,5+y*7,1.85f);break;
        case "wifi":for(int a:new int[]{7,12,17})c.drawArc(12-a,20-a,12+a,20+a,232,76,false,p);dot(c,12,19,1.6f);break;
        case "bt":line(c,5,6,18,17,18,17,11,22,11,22,11,2,11,2,18,7,18,7,5,18);break;
        case "sun":c.drawCircle(12,12,4.5f,p);for(int i=0;i<8;i++){line(c,12,2,12,4);c.rotate(45,12,12);}break;
        case "battery":c.drawRoundRect(2,6,20,18,3,3,p);line(c,22,10,22,14);p.setStyle(Paint.Style.FILL);c.drawRoundRect(5,9,14,15,1,1,p);break;
        case "up":line(c,12,20,12,4,5,11,12,4,12,4,19,11);break;
        case "right":line(c,9,6,15,12,15,12,9,18);break;
        case "plus":line(c,5,12,19,12,12,5,12,19);break;
        case "camera":c.drawRoundRect(2,6,22,20,4,4,p);line(c,8,6,10,3,10,3,14,3,14,3,16,6);c.drawCircle(12,13,4,p);break;
        case "type":line(c,2,19,8,5,8,5,14,19,4,15,12,15,18,11,18,19);c.drawCircle(18,15,4,p);break;
        case "access":c.drawCircle(12,4,2,p);line(c,3,8,12,9,12,9,21,8,12,9,12,14,12,14,7,22,12,14,17,22);break;
        case "back":line(c,14,5,7,12,7,12,14,19);break;
        case "home":line(c,2,12,12,3,12,3,22,12,5,10,5,21,5,21,19,21,19,21,19,10,12,21,12,15);break;
        case "settings":c.drawCircle(12,12,3,p);c.drawCircle(12,12,8,p);
            for(int i=0;i<8;i++){line(c,12,2,12,4);c.rotate(45,12,12);}break;
        case "sound":line(c,3,9,7,9,7,9,12,5,12,5,12,19,12,19,7,15,7,15,3,15,3,15,3,9);
            c.drawArc(10,7,18,17,-45,90,false,p);c.drawArc(6,3,22,21,-45,90,false,p);break;
        case "brush":c.drawCircle(12,12,9,p);dot(c,8,9,1.5f);dot(c,10,15,1.5f);dot(c,15,8,1.5f);dot(c,16,14,1.5f);break;
        default:for(int i=-1;i<=1;i++)dot(c,12+6*i,12,1.6f);
        }
        c.restore();
    }
}

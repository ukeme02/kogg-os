package dev.rearclock.play20c;

import android.app.Activity;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/** A single wallpaper, plus one small, prefiltered texture shared by the glass. */
final class Crystal {
    private final float dp;
    private final Wall wall=new Wall();
    private final WeakHashMap<Pane,Boolean> panes=new WeakHashMap<>();
    private final RectF crop=new RectF();
    private final int[] origin=new int[2];
    private final View.OnLayoutChangeListener resize=(v,l,t,r,b,ol,ot,or,ob)->{
        if (r-l!=or-ol || b-t!=ob-ot) layout();
    };
    private View root;
    private Bitmap photo,frost;
    private ColorFilter grade;
    private int accent=0xff9cdfff,mode;
    private int width,height, imageId;
    private final Resources res;

    Crystal(Activity host, View root) {
        this.root=root;
        dp=host.getResources().getDisplayMetrics().density;
        root.setBackground(wall);
        root.addOnLayoutChangeListener(resize);
        layout();
        // A cold HOME launch should never wait for a full PNG decode and blur.
        res=host.getApplicationContext().getResources();
    }
    private void request(int id) {
        if(imageId==id)return;
        imageId=id;
        WeakReference<Crystal> owner=new WeakReference<>(this);
        int screen=Math.max(res.getDisplayMetrics().widthPixels,res.getDisplayMetrics().heightPixels);
        Resources resources=res;
        new Thread(()->load(resources,owner,screen,id),"Wallpaper").start();
    }
    private static void load(Resources res,WeakReference<Crystal> owner,int screen,int id) {
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inScaled=false;
        opts.inJustDecodeBounds=true;
        BitmapFactory.decodeResource(res,id,opts);
        if (opts.outWidth<=0 || opts.outHeight<=0 || owner.get()==null) return;
        opts.inJustDecodeBounds=false;
        opts.inSampleSize=1;
        int longest=Math.max(opts.outWidth,opts.outHeight);
        int target=Math.max(1280,Math.min(2048,screen));
        // Keep texture memory bounded on Go devices, including oversize source art.
        while (longest/opts.inSampleSize>=2*target ||
               (long)opts.outWidth*opts.outHeight/opts.inSampleSize/opts.inSampleSize>2600000L)
            opts.inSampleSize*=2;
        Bitmap image=BitmapFactory.decodeResource(res,id,opts);
        if (image==null || owner.get()==null) return;
        Bitmap blur=soften(image);
        new Handler(Looper.getMainLooper()).post(()->{
            Crystal effect=owner.get();
            if (effect==null || effect.root==null || effect.imageId!=id) return;
            effect.photo=image;
            effect.frost=blur;
            effect.layout();
        });
    }
    private static Bitmap soften(Bitmap image) {
        // Downsample progressively before the separable blur to preserve fine
        // colour transitions. A 720 x 1576 display needs only ~20k samples.
        int w=image.getWidth(),h=image.getHeight();
        float q=Math.min(1f,214f/Math.max(w,h));
        int tw=Math.max(1,Math.round(w*q)),th=Math.max(1,Math.round(h*q));
        Bitmap small=image;
        while (w>tw || h>th) {
            w=Math.max(tw,w/2); h=Math.max(th,h/2);
            small=Bitmap.createScaledBitmap(small,w,h,true);
        }
        int[] a=new int[w*h], b=new int[w*h];
        small.getPixels(a,0,w,0,0,w,h);
        for (int pass=0;pass<3;pass++) {
            blurPass(a,b,h,w,w,1);
            blurPass(b,a,w,h,1,w);
        }
        return Bitmap.createBitmap(a,w,h,Bitmap.Config.ARGB_8888);
    }
    private static void blurPass(int[] input,int[] out,int rows,int length,int stride,int step) {
        for (int row=0;row<rows;row++) {
            int base=row*stride;
            for (int i=0;i<length;i++) {
                int r=0,g=0,b=0;
                for (int k=-2;k<=2;k++) {
                    int rgb=input[base+Math.max(0,Math.min(length-1,i+k))*step];
                    r+=Color.red(rgb); g+=Color.green(rgb); b+=Color.blue(rgb);
                }
                out[base+i*step]=Color.rgb(r/5,g/5,b/5);
            }
        }
    }
    void tint(int argb,int mode) {
        this.accent=argb|0xff000000;
        this.mode=mode;
        request(mode==0?R.drawable.prism:R.drawable.fjord);
        if (mode==2) {
            // Map the original light and dark folds into teal, with the
            // selected colour carried through the brighter highlights.
            float r=Color.red(accent)/255f,g=Color.green(accent)/255f,b=Color.blue(accent)/255f;
            grade=new ColorMatrixColorFilter(new float[]{
                .12f,.22f*r,.08f,0,2,
                .18f,.54f+.17f*g,.24f,0,10,
                .15f,.36f,.30f+.14f*b,0,15,
                0,0,0,1,0
            });
        } else if (mode==1) {
            grade=new ColorMatrixColorFilter(new float[]{
                .54f,.04f,0,0,3,
                0,.54f,.05f,0,3,
                .05f,0,.69f,0,8,
                0,0,0,1,0
            });
        } else grade=null;
        refresh();
    }
    Drawable pane(int cornerDp,boolean dense) { return new Pane(Math.max(0,cornerDp)*dp,dense,false); }
    Drawable orb() { return new Pane(0,false,true); }
    private void layout() {
        if (root==null) return;
        width=Math.max(1,root.getWidth());
        height=Math.max(1,root.getHeight());
        if (photo!=null) {
            float scale=Math.max(width/(float)photo.getWidth(),height/(float)photo.getHeight());
            float dx=(width-photo.getWidth()*scale)*.5f,dy=(height-photo.getHeight()*scale)*.5f;
            crop.set(dx,dy,width-dx,height-dy);
        }
        wall.vignette=new LinearGradient(0,0,0,height,
            new int[]{0x27040a1b,0x0e081229,0x08081229,0x42040a1b,0x50040a1b},
            new float[]{0,.17f,.44f,.78f,1},Shader.TileMode.CLAMP);
        refresh();
    }
    private void refresh() {
        wall.invalidateSelf();
        for (Pane pane:panes.keySet()) {
            if (pane!=null) { pane.resetTexture(); pane.invalidateSelf(); }
        }
    }
    void dispose() {
        if (root==null) return;
        root.removeOnLayoutChangeListener(resize);
        if (root.getBackground()==wall) root.setBackground(null);
        root=null;
        photo=null; frost=null;
        for (Pane p:panes.keySet()) if (p!=null) p.resetTexture();
        panes.clear();
        // Hardware display lists may still reference these bitmaps for a frame.
    }
    private int veil(int alpha) { return (accent&0x00ffffff)|(alpha<<24); }

    private abstract static class Layer extends Drawable {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG);
        int opacity=255;
        ColorFilter filter;
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getAlpha() { return opacity; }
        @Override public void setAlpha(int alpha) { opacity=alpha; invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter f) { filter=f; invalidateSelf(); }
        void solid(int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColorFilter(filter);
            paint.setShader(null);
            paint.setColor(color);
            paint.setAlpha(Color.alpha(color)*opacity/255);
        }
    }
    private final class Wall extends Layer {
        Shader vignette;
        @Override public void draw(Canvas c) {
            Rect b=getBounds();
            if (photo==null) {
                solid(0xff0d1c36); c.drawRect(b,paint);
            } else {
                solid(Color.WHITE); paint.setColorFilter(grade);
                c.drawBitmap(photo,null,crop,paint);
            }
            solid(veil(mode==2?19:8)); c.drawRect(b,paint);
            solid(Color.WHITE); paint.setShader(vignette);
            if (vignette!=null) c.drawRect(b,paint);
            paint.setShader(null);
        }
    }
    private final class Pane extends Layer {
        private final float requested;
        private final boolean dense,round;
        private final RectF rect=new RectF(),rim=new RectF(),shade=new RectF();
        private final Matrix sample=new Matrix();
        private final int[] location=new int[2];
        private float radius,edge;
        private BitmapShader texture;
        private Shader sheen,bevel,sparkle;
        private int lastX=Integer.MIN_VALUE,lastY=Integer.MIN_VALUE;
        Pane(float corner,boolean dense,boolean round) {
            requested=corner;
            this.dense=dense;
            this.round=round;
            panes.put(this,Boolean.TRUE);
            resetTexture();
        }
        void resetTexture() {
            paint.setShader(null);
            texture=frost==null?null:new BitmapShader(frost,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
            lastX=Integer.MIN_VALUE;
        }
        @Override protected void onBoundsChange(Rect bounds) {
            rect.set(bounds);
            if (bounds.isEmpty()) return;
            float side=Math.min(rect.width(),rect.height());
            if (round) {
                float cx=rect.centerX(),cy=rect.centerY();
                rect.set(cx-side*.5f,cy-side*.5f,cx+side*.5f,cy+side*.5f);
            }
            edge=Math.min(side*.06f,Math.max(1f,.55f*dp));
            float margin=Math.min(side*.07f,1.35f*dp);
            rect.inset(margin,margin);
            rect.offset(0,-margin*.4f);
            radius=Math.min(round?side:requested,Math.min(rect.width(),rect.height())*.5f);
            shade.set(rect); shade.offset(0,margin*1.3f);
            rim.set(rect); rim.inset(edge*.5f,edge*.5f);
            float h=rect.height(),w=rect.width();
            sheen=new LinearGradient(rect.left,rect.top,rect.left,rect.bottom,
                new int[]{dense?0x12f2f7ff:0x1ff6fbff,dense?0x06ddebff:0x0dddebff,
                    0x01bbe0ff,0x12061930,dense?0x02152641:0x1aadd3ff},
                new float[]{0,.15f,.52f,.85f,1},Shader.TileMode.CLAMP);
            bevel=new LinearGradient(rect.left,rect.top,rect.right,rect.bottom,
                new int[]{0x72ffffff,0x35f6fbff,0x19b4d7ff,0x18b5c5e5,0x30e5f7ff,0x26d4edff},
                new float[]{0,.2f,.45f,.63f,.91f,1},Shader.TileMode.CLAMP);
            sparkle=new RadialGradient(rect.left+w*.2f,rect.top-h*.09f,Math.max(1f,Math.min(w*.6f,h*.77f)),
                dense?0x04f9ffff:round?0x0cf9ffff:0x08ffffff,0x00ffffff,Shader.TileMode.CLAMP);
            lastX=Integer.MIN_VALUE;
        }
        @Override public void getOutline(Outline out) {
            if (rect.isEmpty()) { out.setEmpty(); return; }
            out.setRoundRect(Math.round(rect.left),Math.round(rect.top),Math.round(rect.right),
                Math.round(rect.bottom),radius);
        }
        private void align() {
            Drawable.Callback cb=getCallback();
            for (int i=0;i<8 && cb instanceof Drawable;i++) cb=((Drawable)cb).getCallback();
            int x=0,y=0;
            if (cb instanceof View && root!=null) {
                root.getLocationInWindow(origin);
                ((View)cb).getLocationInWindow(location);
                x=location[0]-origin[0]; y=location[1]-origin[1];
            }
            if (lastX==x && lastY==y) return;
            lastX=x; lastY=y;
            // Slight optical magnification about each pane's centre. The same
            // source transform is used for dock, controls, and moving drawer.
            float zoom=dense?1.008f:round?1.08f:1.026f;
            sample.setScale(crop.width()/frost.getWidth(),crop.height()/frost.getHeight());
            sample.postTranslate(crop.left-x,crop.top-y);
            sample.postScale(zoom,zoom,rect.centerX(),rect.centerY());
            texture.setLocalMatrix(sample);
        }
        private void coat(Canvas c,Shader shader) {
            solid(Color.WHITE); paint.setShader(shader);
            c.drawRoundRect(rect,radius,radius,paint);
        }
        @Override public void draw(Canvas c) {
            if (rect.isEmpty() || opacity==0) return;
            solid(0x43011322); c.drawRoundRect(shade,radius,radius,paint);
            if (texture!=null && frost!=null) {
                align();
                solid(Color.WHITE); paint.setShader(texture); paint.setColorFilter(grade);
                c.drawRoundRect(rect,radius,radius,paint);
            } else {
                solid(0xff233953); c.drawRoundRect(rect,radius,radius,paint);
            }
            solid(dense?0xbf0c121c:round?0x58081722:0x5b081827);
            c.drawRoundRect(rect,radius,radius,paint);
            solid(veil(dense?5:round?18:15)); c.drawRoundRect(rect,radius,radius,paint);
            coat(c,sheen); coat(c,sparkle);
            solid(Color.WHITE); paint.setShader(bevel); paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(edge);
            float r=Math.max(0,radius-edge*.5f);
            c.drawRoundRect(rim,r,r,paint);
            paint.setShader(null);
        }
    }
}

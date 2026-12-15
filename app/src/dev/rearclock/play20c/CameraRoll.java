package dev.rearclock.play20c;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore.Images.Media;
import android.util.Size;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Main-thread controls for a short, in-memory roll of this app's own captures. */
final class CameraRoll {
    interface Listener {
        // The recipient owns the bitmap. The roll only keeps content URIs.
        void loaded(Bitmap bitmap,int index,int count);
        void unavailable(String reason);
    }

    private static final int LIMIT=32,EDGE=640;
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final ContentResolver resolver;
    private final String packageName;
    private final ThreadPoolExecutor worker;
    private ArrayList<Uri> images=new ArrayList<>();
    private int index;
    private volatile int generation;

    CameraRoll(Context context,Listener listener) {
        Context app=context.getApplicationContext();
        this.listener=listener;
        resolver=app.getContentResolver();
        packageName=app.getPackageName();
        // One decoder, at most one replacement request, no permanent thread.
        worker=new ThreadPoolExecutor(1,1,4,TimeUnit.SECONDS,new ArrayBlockingQueue<>(1),
            task->new Thread(task,"KOGG photos"),new ThreadPoolExecutor.DiscardOldestPolicy());
        worker.allowCoreThreadTimeOut(true);
    }

    void recent() {
        clear();
        worker.execute(new Load(this,true,false,1));
    }
    void review(Uri justSaved) { load(justSaved,true); }
    void picked(Uri userSelection) { load(userSelection,false); }

    private void load(Uri first,boolean includeRoll) {
        clear();
        if (first==null || !ContentResolver.SCHEME_CONTENT.equals(first.getScheme())) {
            listener.unavailable("Choose a photo on your phone.");
            return;
        }
        images.add(first);
        worker.execute(new Load(this,includeRoll,true,1));
    }

    void step(int delta) {
        if (images.size()<2 || delta==0) return;
        generation++;
        index=Math.floorMod(index+delta%images.size(),images.size());
        worker.execute(new Load(this,false,false,delta<0?-1:1));
    }

    void clear() {
        generation++;
        worker.getQueue().clear();
        images=new ArrayList<>();
        index=0;
    }

    // Pending work must not keep a stopped Activity or its views alive.
    private static final class Load implements Runnable {
        private final WeakReference<CameraRoll> owner;
        private final int generation,direction;
        private final boolean query,explicit;
        private final ContentResolver resolver;
        private final String packageName;
        private final ArrayList<Uri> images;
        private int index;

        Load(CameraRoll roll,boolean query,boolean explicit,int direction) {
            owner=new WeakReference<>(roll);
            generation=roll.generation;
            resolver=roll.resolver;
            packageName=roll.packageName;
            images=new ArrayList<>(roll.images);
            index=roll.index;
            this.query=query;
            this.explicit=explicit;
            this.direction=direction;
        }

        private boolean current() {
            CameraRoll roll=owner.get();
            return roll!=null && roll.generation==generation;
        }

        private void listCaptures() throws IOException {
            String path=Environment.DIRECTORY_DCIM+"/KOGG-OS";
            String where=Media.OWNER_PACKAGE_NAME+"=? AND "+Media.RELATIVE_PATH+" IN (?,?) AND "+
                Media.IS_PENDING+"=0 AND "+Media.MIME_TYPE+"=? AND "+Media.DISPLAY_NAME+" LIKE ?";
            String[] args={packageName,path,path+"/","image/jpeg","KOGG_%.jpg"};
            String sort=Media.DATE_ADDED+" DESC, "+Media._ID+" DESC";
            String first=images.isEmpty()?null:images.get(0).getLastPathSegment();
            try (Cursor rows=resolver.query(Media.EXTERNAL_CONTENT_URI,new String[]{Media._ID},where,args,sort)) {
                if (rows==null) throw new IOException();
                while (images.size()<LIMIT && current() && rows.moveToNext()) {
                    long id=rows.getLong(0);
                    if (!Long.toString(id).equals(first))
                        images.add(ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI,id));
                }
            }
        }

        @Override public void run() {
            if (!current()) return;
            if (Build.VERSION.SDK_INT<28 || (query && Build.VERSION.SDK_INT<29)) {
                finish(null,"Photo review is unavailable on this Android version.");
                return;
            }
            if (query) {
                try { listCaptures(); }
                catch (IOException | RuntimeException denied) {
                    // The exact URI returned by the shutter can still work.
                    if (!explicit) { finish(null,"Could not open recent camera photos."); return; }
                }
            }
            if (images.isEmpty()) {
                finish(null,"Take a photo to start your camera roll.");
                return;
            }
            while (current() && !images.isEmpty()) {
                try {
                    Bitmap bitmap=decode(resolver,images.get(index));
                    finish(bitmap,null);
                    return;
                } catch (IOException | RuntimeException missing) {
                    // Never substitute a different image for an explicit user selection.
                    if (explicit) break;
                    images.remove(index);
                    if (!images.isEmpty()) index=Math.floorMod(index+(direction<0?-1:0),images.size());
                } catch (OutOfMemoryError tooLarge) {
                    finish(null,"This photo is too large to preview.");
                    return;
                }
            }
            if (current()) finish(null,"Photo unavailable. Open another photo on your phone.");
        }

        private static Bitmap decode(ContentResolver resolver,Uri uri) throws IOException {
            // ImageDecoder applies the embedded EXIF rotation before returning.
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver,uri),(decoder,info,source)->{
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                Size size=info.getSize();
                int w=size.getWidth(),h=size.getHeight(),longest=Math.max(w,h);
                if (longest>EDGE) {
                    float scale=(float)EDGE/longest;
                    decoder.setTargetSize(Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)));
                }
            });
        }

        private void finish(Bitmap bitmap,String reason) {
            MAIN.post(()->{
                CameraRoll roll=owner.get();
                if (roll==null || roll.generation!=generation) {
                    if (bitmap!=null) bitmap.recycle();
                    return;
                }
                if (bitmap==null) {
                    roll.images.clear();
                    roll.index=0;
                    roll.listener.unavailable(reason);
                    return;
                }
                roll.images=images;
                roll.index=index;
                roll.listener.loaded(bitmap,index,images.size());
            });
        }
    }
}

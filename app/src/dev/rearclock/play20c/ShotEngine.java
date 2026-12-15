package dev.rearclock.play20c;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Size;
import android.view.Surface;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/** One foreground rear-camera preview at a time. The caller owns the SurfaceTexture. */
final class ShotEngine {
    interface Listener {
        void prepared(int previewWidth,int previewHeight,int clockwiseDegrees);
        void live();
        void photo(Uri uri);
        void error(String userMessage);
    }

    private final Context app;
    private final Listener listener;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile Session current;

    ShotEngine(Context context,Listener listener) {
        this.app=context.getApplicationContext();
        this.listener=listener;
    }

    void open(SurfaceTexture surface,int displayRotationDegrees) {
        close();
        Session next=new Session();
        current=next;
        next.worker.post(()->next.start(surface,displayRotationDegrees));
    }

    void snap() {
        Session s=current;
        if (s==null || !s.ready || s.stopped) return;
        s.ready=false;
        s.worker.post(s::capture);
    }

    void close() {
        Session s=current;
        current=null;
        if (s!=null) s.worker.post(s::release);
    }

    private static long pixels(Size size) {
        return (long)size.getWidth()*size.getHeight();
    }

    private static Size photoSize(Size[] sizes) {
        Size best=null;
        if (sizes!=null) for (Size s:sizes) {
            if (pixels(s)<=16_500_000L && (best==null || pixels(s)>pixels(best))) best=s;
        }
        return best;
    }

    // Stay near 720p on this small display and match the photo's framing first.
    private static Size previewSize(Size[] sizes,Size jpeg) {
        Size best=null;
        double score=Double.MAX_VALUE;
        double ratio=(double)jpeg.getWidth()/jpeg.getHeight();
        if (sizes!=null) for (Size s:sizes) {
            double aspect=(double)s.getWidth()/s.getHeight();
            double cost=12*Math.abs(aspect-ratio)+Math.abs(Math.log(pixels(s)/(1280.0*720)));
            if (Math.max(s.getWidth(),s.getHeight())>1280 ||
                    Math.min(s.getWidth(),s.getHeight())>720) cost+=3;
            if (cost<score) { best=s; score=cost; }
        }
        return best;
    }

    private final class Session {
        final Handler worker;
        boolean ready; // main thread only
        volatile boolean stopped;
        private CameraDevice camera;
        private CameraCaptureSession stream;
        private ImageReader photos;
        private Surface preview;
        private CaptureRequest outstanding;
        private boolean continuousFocus,firstFrame;
        private int rotation;
        private final Runnable startTimeout=()->fail("Camera took too long to start. Try again.");
        private final Runnable shotTimeout=()->fail("No photo received. Reopen the camera and try again.");

        Session() {
            HandlerThread thread=new HandlerThread("KOGG camera");
            thread.start();
            worker=new Handler(thread.getLooper());
        }

        private boolean active() { return current==this && !stopped; }

        @SuppressLint("MissingPermission")
        void start(SurfaceTexture texture,int displayDegrees) {
            if (!active()) return;
            if (Build.VERSION.SDK_INT<29) {
                fail("Saving camera photos requires Android 10 or later.");
                return;
            }
            if (app.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) {
                fail("Allow camera access to use the rear preview.");
                return;
            }
            try {
                CameraManager manager=app.getSystemService(CameraManager.class);
                String id=null;
                Size jpeg=null,buffer=null;
                CameraCharacteristics selected=null;
                if (manager!=null) for (String candidate:manager.getCameraIdList()) {
                    CameraCharacteristics info=manager.getCameraCharacteristics(candidate);
                    Integer lens=info.get(CameraCharacteristics.LENS_FACING);
                    if (lens==null || lens!=CameraCharacteristics.LENS_FACING_BACK) continue;
                    StreamConfigurationMap map=info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                    if (map==null) continue;
                    Size image=photoSize(map.getOutputSizes(ImageFormat.JPEG));
                    if (image==null || (jpeg!=null && pixels(image)<=pixels(jpeg))) continue;
                    Size view=previewSize(map.getOutputSizes(SurfaceTexture.class),image);
                    if (view==null) continue;
                    id=candidate; jpeg=image; buffer=view; selected=info;
                }
                if (selected==null) { fail("No compatible rear camera found."); return; }
                if (!active()) return;
                if (texture==null || texture.isReleased()) { fail("Preview closed. Open the camera again."); return; }
                int[] modes=selected.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
                if (modes!=null) for (int mode:modes)
                    if (mode==CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) continuousFocus=true;
                Integer sensor=selected.get(CameraCharacteristics.SENSOR_ORIENTATION);
                rotation=Math.floorMod((sensor==null?0:sensor)-displayDegrees,360);
                int w=buffer.getWidth(),h=buffer.getHeight();
                texture.setDefaultBufferSize(w,h);
                preview=new Surface(texture);
                photos=ImageReader.newInstance(jpeg.getWidth(),jpeg.getHeight(),ImageFormat.JPEG,1);
                photos.setOnImageAvailableListener(this::receive,worker);
                main.post(()->{ if (active()) listener.prepared(w,h,rotation); });
                worker.postDelayed(startTimeout,12_000L);
                // The main looper survives close() while openCamera is still pending.
                // It can release a late device even after our worker has quit.
                if (active()) manager.openCamera(id,deviceCallback,main);
            } catch (SecurityException e) {
                fail("Camera permission is unavailable. Check Android settings.");
            } catch (CameraAccessException | RuntimeException e) {
                fail("Rear camera unavailable. Close other camera apps and try again.");
            }
        }

        private final CameraDevice.StateCallback deviceCallback=new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice d) {
                if (!active() || !worker.post(()->configure(d))) d.close();
            }
            @Override public void onDisconnected(CameraDevice d) {
                lost(d,"The rear camera disconnected. Open it again.");
            }
            @Override public void onError(CameraDevice d,int code) {
                lost(d,code==ERROR_CAMERA_IN_USE || code==ERROR_MAX_CAMERAS_IN_USE?
                    "The camera is busy. Close other camera apps and try again.":"Camera unavailable. Check camera access.");
            }
            private void lost(CameraDevice d,String message) {
                if (!active() || !worker.post(()->{
                    if (d!=camera) d.close();
                    fail(message);
                })) d.close();
            }
        };

        @SuppressWarnings("deprecation")
        private void configure(CameraDevice device) {
            if (!active()) { device.close(); return; }
            camera=device;
            try {
                device.createCaptureSession(Arrays.asList(preview,photos.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession session) {
                            if (!active()) { session.close(); return; }
                            stream=session;
                            try {
                                stream.setRepeatingRequest(request(CameraDevice.TEMPLATE_PREVIEW,preview),frames,worker);
                            } catch (CameraAccessException | RuntimeException e) {
                                fail("Unable to start the rear preview.");
                            }
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession session) {
                            fail("The camera could not set up the rear preview.");
                        }
                    },worker);
            } catch (CameraAccessException | RuntimeException e) {
                fail("Unable to connect the camera to the preview.");
            }
        }

        private CaptureRequest request(int template,Surface target) throws CameraAccessException {
            CaptureRequest.Builder builder=camera.createCaptureRequest(template);
            builder.addTarget(target);
            if (continuousFocus) builder.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            if (template==CameraDevice.TEMPLATE_STILL_CAPTURE) {
                builder.set(CaptureRequest.JPEG_ORIENTATION,rotation);
                builder.set(CaptureRequest.JPEG_QUALITY,(byte)95);
            }
            return builder.build();
        }

        private final CameraCaptureSession.CaptureCallback frames=new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureCompleted(CameraCaptureSession session,CaptureRequest request,TotalCaptureResult result) {
                if (firstFrame || !active()) return;
                firstFrame=true;
                worker.removeCallbacks(startTimeout);
                main.post(()->{ if (active()) { ready=true; listener.live(); } });
            }
            @Override public void onCaptureFailed(CameraCaptureSession session,CaptureRequest request,CaptureFailure failure) {
                if (request==outstanding && !failure.wasImageCaptured()) fail("Capture failed. Open the camera again.");
            }
        };

        private void capture() {
            if (!active() || outstanding!=null) return;
            try {
                outstanding=request(CameraDevice.TEMPLATE_STILL_CAPTURE,photos.getSurface());
                stream.capture(outstanding,frames,worker);
                worker.postDelayed(shotTimeout,15_000L);
            } catch (CameraAccessException | RuntimeException e) {
                fail("The camera could not take a photo.");
            }
        }

        private void receive(ImageReader reader) {
            if (!active()) return;
            Uri uri;
            try (Image image=reader.acquireNextImage()) {
                if (image==null || outstanding==null) return;
                outstanding=null;
                worker.removeCallbacks(shotTimeout);
                try { if (stream!=null) stream.stopRepeating(); }
                catch (CameraAccessException | RuntimeException ignored) { /* Preserve the JPEG already delivered. */ }
                uri=save(image.getPlanes()[0].getBuffer());
            } catch (IOException | RuntimeException e) {
                fail("Could not save the photo. Check available storage.");
                return;
            }
            main.post(()->{ if (active()) { ready=true; listener.photo(uri); } });
        }

        private void fail(String message) {
            if (stopped) return;
            release();
            main.post(()->{
                if (current==this) {
                    current=null;
                    listener.error(message);
                }
            });
        }

        private void release() {
            if (stopped) return;
            stopped=true;
            worker.removeCallbacks(startTimeout);
            worker.removeCallbacks(shotTimeout);
            outstanding=null;
            if (stream!=null) try { stream.close(); } catch (RuntimeException ignored) {}
            if (camera!=null) try { camera.close(); } catch (RuntimeException ignored) {}
            if (photos!=null) try { photos.close(); } catch (RuntimeException ignored) {}
            if (preview!=null) preview.release();
            worker.getLooper().quitSafely();
        }
    }

    // A received JPEG belongs to an explicit shutter tap. Finish its write even
    // if the activity exits. A partial file must never be published to Photos.
    private Uri save(ByteBuffer data) throws IOException {
        if (!data.hasRemaining()) throw new IOException();
        long now=System.currentTimeMillis();
        String stamp=new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date(now));
        ContentResolver resolver=app.getContentResolver();
        ContentValues values=new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME,"KOGG_"+stamp+".jpg");
        values.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
        values.put(MediaStore.Images.Media.DATE_TAKEN,now);
        values.put(MediaStore.Images.Media.RELATIVE_PATH,Environment.DIRECTORY_DCIM+"/KOGG-OS");
        values.put(MediaStore.Images.Media.IS_PENDING,1);
        Uri uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
        if (uri==null) throw new IOException();
        boolean published=false;
        try {
            try (OutputStream out=resolver.openOutputStream(uri,"w")) {
                if (out==null) throw new IOException();
                byte[] chunk=new byte[64*1024];
                while (data.hasRemaining()) {
                    int count=Math.min(chunk.length,data.remaining());
                    data.get(chunk,0,count);
                    out.write(chunk,0,count);
                }
            }
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING,0);
            if (resolver.update(uri,values,null,null)!=1) throw new IOException();
            published=true;
            return uri;
        } finally {
            if (!published) try { resolver.delete(uri,null,null); } catch (RuntimeException ignored) {}
        }
    }
}

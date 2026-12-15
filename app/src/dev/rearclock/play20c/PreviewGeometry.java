package dev.rearclock.play20c;

/** Uniform, centre-aligned scaling for the rear preview and photo review. */
final class PreviewGeometry {
    static float scale(float imageWidth,float imageHeight,float viewWidth,float viewHeight,int turns,boolean fill) {
        if (imageWidth<=0 || imageHeight<=0 || viewWidth<=0 || viewHeight<=0) return 1f;
        boolean sideways=(turns&1)!=0;
        float horizontal=viewWidth/(sideways?imageHeight:imageWidth);
        float vertical=viewHeight/(sideways?imageWidth:imageHeight);
        return fill?Math.max(horizontal,vertical):Math.min(horizontal,vertical);
    }
    private PreviewGeometry(){}
}

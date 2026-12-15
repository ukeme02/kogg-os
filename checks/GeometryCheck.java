package dev.rearclock.play20c;
public class GeometryCheck {
  public static void main(String[] a){
    int tests=0;
    for(int[] src:new int[][]{{1280,720},{720,1280},{960,720},{720,960},{640,640},{296,240}}){
      for(int[] view:new int[][]{{240,296},{296,240}}){
        for(int t=0;t<4;t++){
          for(boolean fill:new boolean[]{true,false}){
            float s=PreviewGeometry.scale(src[0],src[1],view[0],view[1],t,fill);
            float x=s*src[t&1]-view[0], y=s*src[1-(t&1)]-view[1];
            if(Math.min(Math.abs(x),Math.abs(y))>.001f || (fill?(x<-.001f||y<-.001f):(x>.001f||y>.001f)))throw new AssertionError();
            tests++;
          }
        }
      }
    }
    System.out.println("Passed "+tests+" full-screen/fit checks on both rear orientations.");
  }
}

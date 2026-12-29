package dev.minecome.terrain;

import net.minecraft.util.math.Vec3d;

/** An immutable destination crosses from the integrated server to the HUD.
 * Yaw follows the confirmed Minecraft view. North is -Z and east is +X.
 * Only format a new string when a visible bin changes. */
final class GameplayWaypointGuide {
    private static final String[] BEARINGS={"E","SE","S","SW","W","NW","N","NE"};
    private volatile GameplayWaypoints.Point tracking;
    private GameplayWaypoints.Point drawn;
    private int distance,bearing,turn,rise;
    private String cached;

    void select(GameplayWaypoints.Point point){tracking=point;}
    void removed(String name){
        var point=tracking;
        if(point!=null&&point.name().equals(name))tracking=null;
    }
    boolean active(){return tracking!=null;}

    String text(Vec3d feet,float yaw){
        var next=tracking;
        if(next==null||!Float.isFinite(yaw))return null;
        var to=next.pos();double dx=to.x-feet.x,dy=to.y-feet.y,dz=to.z-feet.z;
        if(!Double.isFinite(dx)||!Double.isFinite(dy)||!Double.isFinite(dz))return null;
        double horizontal=Math.sqrt(dx*dx+dz*dz);
        int metres=horizontal<.75?0:(int)Math.round(horizontal);
        int vertical=Math.abs(dy)<(metres==0?1:3)?0:(int)Math.round(dy);
        double azimuth=metres==0?0:Math.toDegrees(Math.atan2(dz,dx));
        int compass=metres==0?0:Math.floorMod((int)Math.round(azimuth/45),8);
        double relative=Math.IEEEremainder(azimuth-yaw-90,360);
        int degrees=metres==0?0:5*(int)Math.round(relative/5);
        if(Math.abs(degrees)>=175)degrees=180;
        if(next==drawn&&distance==metres&&bearing==compass&&turn==degrees&&rise==vertical)return cached;
        drawn=next;distance=metres;bearing=compass;turn=degrees;rise=vertical;
        String level=vertical==0?"":Math.abs(vertical)+(vertical>0?" m up":" m down");
        String direction=degrees==0?"Ahead":degrees==180?"Behind":
                Math.abs(degrees)+(degrees>0?"° right":"° left");
        String target=metres==0?(vertical==0?"Here":level):
                metres+" m "+BEARINGS[compass]+"   "+direction+(vertical==0?"":"   "+level);
        return cached=next.name()+"   "+target;
    }
}

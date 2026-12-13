package dev.minecome.terrain;

/** Vanilla braking-envelope admission over actual sampled coverage, without lab anchor limits. */
final class GameplayBoundary {
    /** Feet ceiling leaves one metre beneath the existing native +19m envelope. */
    static final double FLIGHT_MAX_Y=GroundPatch.ANCHOR_Y+18;
    record Motion(double x,double y,double z,double vx,double vy,double vz,boolean ground){}
    private final GroundSurface surface;
    GameplayBoundary(GroundSurface surface){this.surface=surface;}
    boolean allowsFlight(Motion m,int forward,int side,int vertical,double yaw,double flySpeed,boolean sprint){
        if(!Double.isFinite(flySpeed)||flySpeed<=0||flySpeed>.050001||vertical< -1||vertical>1)return false;
        // Inspected Minecraft1.21.1 ClientPlayerEntity.tickMovement: Y input is
        // flySpeed*3; PlayerEntity.travel damps Y by .6. Horizontal air friction
        // is .91 and PlayerEntity.getOffGroundSpeed doubles sprint acceleration.
        if(!allows(m,forward,side,false,yaw,flySpeed*(sprint?2:1)+.00001))return false;
        if(!Double.isFinite(m.y())||!Double.isFinite(m.vy())||
                m.y()<surface.groundForFeet(m.x(),m.z(),.3)-.2||m.y()>FLIGHT_MAX_Y)return false;
        // Hovering and descending at a valid ceiling checkpoint need no ascent reserve.
        double ascent=m.vy()+Math.max(0,vertical)*flySpeed*3;
        return ascent<=0||m.y()+ascent/(1-.600001)+.02<=FLIGHT_MAX_Y;
    }
    boolean allows(Motion m,int forward,int side,boolean jump,double yaw,double acceleration){
        if(!Double.isFinite(acceleration)||acceleration<=0||acceleration>.25)return false;
        double a=Math.toRadians(yaw),length=Math.max(1,Math.hypot(forward,side));
        double ax=(side*Math.cos(a)-forward*Math.sin(a))*acceleration/length;
        double az=(forward*Math.cos(a)+side*Math.sin(a))*acceleration/length;
        // The long air coast bounds downhill transitions and a possible sprint jump.
        double kx=jump?-.200001*Math.sin(a):0,kz=jump?.200001*Math.cos(a):0;
        double minX=m.x()-coast(-m.vx(),-ax,-kx),maxX=m.x()+coast(m.vx(),ax,kx);
        double minZ=m.z()-coast(-m.vz(),-az,-kz),maxZ=m.z()+coast(m.vz(),az,kz);
        if(surface instanceof GameplayTerrain terrain)return terrain.containsRectangle(minX-.31,minZ-.31,maxX+.31,maxZ+.31);
        return surface.containsFeet(minX,minZ,.31)&&surface.containsFeet(maxX,maxZ,.31);
    }
    // The full .31 m body margin above also applies to the starting pose. A
    // glide or save can legally stop there. Reserve extra braking distance only
    // on a side we can move towards, or even a retreat would fail forever.
    private static double coast(double velocity,double acceleration,double impulse){
        double outward=velocity+Math.max(0,acceleration)+Math.max(0,impulse);
        return outward<=0?0:outward/(1-.910001)+.02;
    }
}

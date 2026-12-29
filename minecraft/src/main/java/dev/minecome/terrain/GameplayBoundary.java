package dev.minecome.terrain;

/** Vanilla braking-envelope admission over actual sampled coverage, without lab anchor limits. */
final class GameplayBoundary {
    /** Feet ceiling leaves one metre beneath the existing native +19m envelope. */
    static final double FLIGHT_MAX_Y=GroundPatch.ANCHOR_Y+18;
    private static final int[] AXIS_SUBSETS={3,5,6,4,1,2};
    // The fixed test surfaces retain their short flight envelope. Explore has
    // the overworld build range, with room above the player's eyes.
    static double ceiling(GroundSurface surface){
        return surface instanceof GameplayTerrain ? 316 : FLIGHT_MAX_Y;
    }
    record Motion(double x,double y,double z,double vx,double vy,double vz,boolean ground){}
    // A blocked direction must not veto a safe strafe, descent or retreat.
    // Each candidate is checked independently, including its full braking path.
    record Controls(int forward,int side,boolean jump,boolean sneak){
        int vertical(){return (jump?1:0)-(sneak?1:0);}
    }
    private final GroundSurface surface;
    private final boolean swept;
    GameplayBoundary(GroundSurface surface){this(surface,false);}
    GameplayBoundary(GroundSurface surface,boolean stepGuard){
        this.surface=surface;
        swept=stepGuard&&(surface instanceof GameplayTerrain||surface instanceof GroundPatch);
    }
    // Yarn 1.21.1+build.3 LivingEntity.tickMovement (337..425) uses
    // swimUpward (2..16) here. Only jump() can add the forward sprint kick.
    static boolean swimStroke(boolean grounded,double depth,double threshold){
        return depth>0&&Double.isFinite(depth)&&threshold>=0&&Double.isFinite(threshold)&&
                (!grounded||depth>threshold);
    }
    // LivingEntity.travel (115..199) starts water input acceleration at
    // .02 and blends toward movement speed using water movement efficiency
    // (halved off ground). Keep the existing sprint margin and coast test.
    static double waterAcceleration(double speed,boolean grounded,double efficiency){
        if(!Double.isFinite(speed)||speed<=0||speed>.25||!Double.isFinite(efficiency)||
                efficiency<0||efficiency>1)return speed;
        double blend=grounded?efficiency:efficiency*.5;
        return Math.max(.02001,.02001+(speed-.02001)*blend);
    }
    private boolean permits(Motion m,Controls input,boolean flight,double yaw,double speed,boolean sprint,boolean stroke){
        if(flight)return allowsFlight(m,input.forward(),input.side(),input.vertical(),yaw,speed,sprint);
        // Yarn 1.21.1+build.3 LivingEntity.jump 34..80 adds the horizontal
        // kick only while sprinting. ClientPlayerEntity.canStartSprinting
        // 7..11 requires isWalking, which reads forward input. Reserve the
        // kick for held/active sprint or possible forward double-tap, but
        // allow a vertical climb near an edge. Existing velocity still counts.
        boolean impulse=input.jump()&&!stroke&&(sprint||input.forward()>0);
        return allows(m,input.forward(),input.side(),impulse,yaw,speed);
    }
    Controls filter(Motion m,Controls requested,boolean flight,double yaw,double speed,boolean sprint){
        return filter(m,requested,flight,yaw,speed,sprint,false);
    }
    Controls filter(Motion m,Controls requested,boolean flight,double yaw,double speed,boolean sprint,boolean stroke){
        if(permits(m,requested,flight,yaw,speed,sprint,stroke))return requested;
        // Try pairs before single axes. Preserve crouch on foot, where it
        // slows motion and never provides thrust. Never invent a direction.
        int axes=(requested.forward()!=0?1:0)|(requested.side()!=0?2:0)|
            (requested.jump()||flight&&requested.sneak()?4:0);
        for(int subset:AXIS_SUBSETS){
            if(subset==axes||(subset&axes)!=subset)continue;
            var candidate=new Controls((subset&1)!=0?requested.forward():0,(subset&2)!=0?requested.side():0,
                (subset&4)!=0&&requested.jump(),(!flight||(subset&4)!=0)&&requested.sneak());
            if(permits(m,candidate,flight,yaw,speed,sprint,stroke))return candidate;
        }
        return null;
    }
    boolean allowsFlight(Motion m,int forward,int side,int vertical,double yaw,double flySpeed,boolean sprint){
        if(!Double.isFinite(flySpeed)||flySpeed<=0||flySpeed>.050001||vertical< -1||vertical>1)return false;
        // Inspected Minecraft1.21.1 ClientPlayerEntity.tickMovement: Y input is
        // flySpeed*3; PlayerEntity.travel damps Y by .6. Horizontal air friction
        // is .91 and PlayerEntity.getOffGroundSpeed doubles sprint acceleration.
        if(!allows(m,forward,side,false,yaw,flySpeed*(sprint?2:1)+.00001))return false;
        if(!Double.isFinite(m.y())||!Double.isFinite(m.vy())||
                m.y()<surface.groundForFeet(m.x(),m.z(),.3)-.2||m.y()>ceiling(surface))return false;
        // Hovering and descending at a valid ceiling checkpoint need no ascent reserve.
        return ascentFits(m,vertical,flySpeed);
    }
    boolean ascentFits(Motion m,int vertical,double flySpeed){
        double ascent=m.vy()+Math.max(0,vertical)*flySpeed*3;
        return ascent<=0||m.y()+ascent/(1-.600001)+.02<=ceiling(surface);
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
    private double coast(double velocity,double acceleration,double impulse){
        if(!Double.isFinite(velocity)||!Double.isFinite(acceleration)||!Double.isFinite(impulse))return Double.NaN;
        // Momentum on release cannot veto a retreat or a slide along the
        // boundary. That drift is clipped independently by limitStep.
        // The tolerance only removes sin/cos roundoff on a cardinal axis.
        if(swept&&acceleration<=1e-12&&impulse<=1e-12)return 0;
        double outward=velocity+Math.max(0,acceleration)+Math.max(0,impulse);
        // The installed movement guard validates the final swept displacement
        // at Entity.move, including drift, knockback and key-up. Retain two
        // ticks of headroom there, avoiding a full stop 12 m before each seam.
        // Profiles without that guard still need the full air-braking path.
        return outward<=0?0:(swept?outward*2:outward/(1-.910001))+.02;
    }
}

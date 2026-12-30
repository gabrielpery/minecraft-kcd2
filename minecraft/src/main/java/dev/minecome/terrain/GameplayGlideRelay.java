package dev.minecome.terrain;

import dev.minecome.gameplay.GameplayCameraCollision;

/**
 * Integrated-server thread only. The end of one tick can precede the
 * client's move and the next tick can see two moves at once. Publish an
 * actual accepted glide between observations and omit its exact echo.
 * Never derive a position from velocity, input or the client's packet.
 */
final class GameplayGlideRelay {
    private record Sent(long at,Object player,GroundSurface surface,GameplayBoundary.Motion feet,
                        float eye,int mode,GameplayCameraCollision.Snapshot shape,boolean early) {}
    private Sent last;
    private volatile long forwarded,matched,leadNanos;

    boolean accepts(long at,Object player,GroundSurface surface,GameplayBoundary.Motion feet,float eye){
        var p=last;
        if(p==null||player!=p.player||p.surface!=surface||p.eye!=eye||feet.ground()||
                at-p.at<20_000_000L||at-p.at>125_000_000L)return false;
        double x=feet.x()-p.feet.x(),y=feet.y()-p.feet.y(),z=feet.z()-p.feet.z();
        double d2=x*x+y*y+z*z;
        // The native glide budget is 80 m/s plus the existing half metre.
        // An early publication may never need saved timing credit.
        double bound=Math.min(GameplayGlideSafety.MAX_STEP,.5+80*(at-p.at)*1e-9);
        return d2>.0004&&d2<=bound*bound&&surface.containsFeet(feet.x(),feet.z(),.31)&&
                feet.y()<=GameplayBoundary.ceiling(surface)&&feet.y()>=surface.groundForFeet(feet.x(),feet.z(),.3);
    }

    boolean matchesView(int mode,GameplayCameraCollision.Snapshot shape){
        return last!=null&&mode==last.mode&&last.shape.equals(shape);
    }

    boolean repeated(long at,Object player,GroundSurface surface,GameplayBoundary.Motion feet,float eye,int mode,
                     GameplayCameraCollision.Snapshot shape){
        var p=last;
        if(p==null||!p.early||at<p.at||at-p.at>=65_000_000L||player!=p.player||p.surface!=surface||
                eye!=p.eye||!matchesView(mode,shape)||feet.ground()||p.feet.x()!=feet.x()||
                p.feet.y()!=feet.y()||p.feet.z()!=feet.z())return false;
        // Keep the original timestamp. A second idle tick must renew the lease.
        last=new Sent(p.at,player,surface,feet,eye,mode,shape,false);
        matched++;leadNanos+=at-p.at;
        return true;
    }

    void published(boolean eligible,boolean early,long at,Object player,GroundSurface surface,
                   GameplayBoundary.Motion feet,float eye,int mode,GameplayCameraCollision.Snapshot shape){
        last=eligible&&!feet.ground()&&Math.abs(eye-.4)<.0001&&shape!=null&&shape.complete()?
                new Sent(at,player,surface,feet,eye,mode,shape,early):null;
        if(last!=null&&early)forwarded++;
    }

    void evidence(com.google.gson.JsonObject json){
        long count=matched;
        json.addProperty("server_glide_publications",forwarded);
        json.addProperty("server_glide_matches",count);
        json.addProperty("server_glide_mean_lead_ms",count==0?0:leadNanos/(1_000_000.0*count));
    }
}

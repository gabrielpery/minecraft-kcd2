package dev.minecome.terrain;

import dev.minecome.gameplay.GameplayCameraCollision;
import java.util.concurrent.atomic.AtomicReference;

/** A client tick can authorize one accepted level step. Only the integrated
 * server touches the last publication and its matching end-of-tick sample. */
final class GameplayWalkRelay {
    record Permit(long at,GroundSurface surface,GameplayBoundary.Motion from) {
        boolean admits(long now,GroundSurface current,GameplayBoundary.Motion last,GameplayBoundary.Motion accepted){
            return now-at>=0&&now-at<=75_000_000L&&surface==current&&accepted.ground()&&
                Math.abs(accepted.y()-from.y())<.0001&&GameplayMovement.startDisplacement(from,last,accepted);
        }
    }
    private final AtomicReference<Permit> permit=new AtomicReference<>();
    void open(long now,GroundSurface terrain,GameplayBoundary.Motion from){permit.set(new Permit(now,terrain,from));}
    void cancel(){if(permit.get()!=null)permit.set(null);}
    Permit pending(){return permit.get();}
    boolean claim(Permit expected){return expected!=null&&permit.compareAndSet(expected,null);}

    record Sent(long at,Object player,GroundSurface surface,GameplayBoundary.Motion motion,float eye,int perspective,
                GameplayCameraCollision.Snapshot collision,boolean first) {
        boolean matches(long now,Object current,GroundSurface terrain,GameplayBoundary.Motion end,float height,
                        int mode,GameplayCameraCollision.Snapshot shape){
            return now-at>=0&&now-at<60_000_000L&&current==player&&terrain==surface&&height==eye&&mode==perspective&&
                end.ground()&&motion.ground()&&motion.x()==end.x()&&motion.y()==end.y()&&motion.z()==end.z()&&
                collision!=null&&collision.complete()&&collision.equals(shape);
        }
    }
    private Sent sent;
    private long lastWalk;
    private boolean walked;
    private GameplayCameraCollision.Snapshot lastCollision;
    private volatile long forwarded,matched,leadNanos;
    boolean available(long now,GameplayCameraCollision.Snapshot shape){
        return sent==null&&(!walked||now-lastWalk>=25_000_000L)&&shape!=null&&shape.complete()&&shape.equals(lastCollision);
    }
    void published(GameplayCameraCollision.Snapshot shape){lastCollision=shape;}
    void forwarded(Sent step){
        sent=step;
        if(!step.first()){lastWalk=step.at();walked=true;forwarded++;}
    }
    // Consume the comparison even on a mismatch. In particular, a stationary
    // player must still renew the host lease at the next regular tick.
    boolean repeated(boolean eligible,long now,Object player,GroundSurface surface,GameplayBoundary.Motion end,
                     float eye,int perspective,GameplayCameraCollision.Snapshot shape){
        var last=sent;sent=null;
        if(!eligible||last==null||!last.matches(now,player,surface,end,eye,perspective,shape))return false;
        if(!last.first()){leadNanos+=now-last.at();matched++;}
        return true;
    }
    void evidence(com.google.gson.JsonObject json){
        long count=matched;
        json.addProperty("server_walk_publications",forwarded);
        json.addProperty("server_walk_matches",count);
        json.addProperty("server_walk_mean_lead_ms",count==0?0:leadNanos/(1_000_000.0*count));
    }
}

package dev.minecome.terrain;

import dev.minecome.gameplay.GameplayCameraCollision;
import java.util.concurrent.atomic.AtomicReference;

/** A client tick can authorize one accepted walking step. Only the integrated
 * server touches the last publication and its matching end-of-tick sample. */
final class GameplayWalkRelay {
    record Permit(long at,GroundSurface surface,GameplayBoundary.Motion from) {
        // Appending a remote tile cannot change old collision cells.
        // While the two owners switch generations, keep using this
        // permit's durable surface only for a fully covered sweep.
        boolean covered(GroundSurface installed,GroundSurface durable,GameplayBoundary.Motion last,
                        GameplayBoundary.Motion accepted){
            if(installed==surface)return durable==surface;
            if(!(surface instanceof GameplayTerrain before)||!(installed instanceof GameplayTerrain after)||
                    !after.isSuccessorOf(before)||(durable!=before&&durable!=after))return false;
            return before.containsRectangle(Math.min(last.x(),Math.min(from.x(),accepted.x()))-.31,
                                            Math.min(last.z(),Math.min(from.z(),accepted.z()))-.31,
                                            Math.max(last.x(),Math.max(from.x(),accepted.x()))+.31,
                                            Math.max(last.z(),Math.max(from.z(),accepted.z()))+.31);
        }
        // When a remote tile is appended between two published observations,
        // only their shared, already committed cells may certify the rise.
        boolean publishedRise(long now,GroundSurface installed,GroundSurface durable,
                              GameplayBoundary.Motion to,double stepHeight,GameplayBoundary.Motion approach){
            return now-at>0&&now-at<=120_000_000L&&covered(installed,durable,from,to)&&
                    supportedRise(surface,from,to,stepHeight,approach);
        }
        boolean heightChanged(GameplayBoundary.Motion m){return Math.abs(m.y()-from.y())>=.0001;}
        boolean admits(long now,GroundSurface current,GameplayBoundary.Motion last,GameplayBoundary.Motion accepted){
            if(now-at<0||now-at>75_000_000L||surface!=current||!accepted.ground()||
                    !GameplayMovement.startDisplacement(from,last,accepted))return false;
            if(!heightChanged(accepted))return true;
            // The only additional case is a shallow change of sampled ground.
            // Neither a block step, a jump nor the first airborne downhill
            // packet can authorize one. Both endpoints must already be owned.
            return Math.abs(accepted.y()-from.y())<=.08&&supported(from)&&supported(accepted);
        }
        // Vanilla can report one or two non-grounded positions as a player
        // walks off a shallow heightfield cell. Forward the actual accepted
        // feet, including their falling flag. Never snap them to a support.
        boolean terrainStep(long now,GroundSurface current,GameplayBoundary.Motion last,GameplayBoundary.Motion accepted,
                            double stepHeight){
            if(now-at<0||now-at>75_000_000L||surface!=current)return false;
            double dx=last.x()-from.x(),dy=last.y()-from.y(),dz=last.z()-from.z();
            if(!(dx*dx+dy*dy+dz*dz<=.001*.001))return false;
            dx=accepted.x()-from.x();dy=accepted.y()-from.y();dz=accepted.z()-from.z();
            double step=dx*dx+dz*dz;
            // A taller step needs two matching origins and full support under
            // both endpoints. Only a real accepted move can get here.
            if(dy>.30)return supportedRise(surface,from,accepted,stepHeight)&&
                    supportedRise(surface,last,accepted,stepHeight);
            if(!(step>.005*.005&&step<=.32*.32&&dy>=-.25&&dy<=.30))return false;
            // At a cell edge the integrated tick can flip onGround at
            // unchanged feet before the next client move arrives. Check
            // both old positions against the same sampled slope. A flag
            // disagreement alone must not delay a verified descent.
            if(!shallowOrigin(from)||!shallowOrigin(last))return false;
            if(accepted.ground())return supported(accepted);
            return dy<=.0001&&shallowOrigin(accepted);
        }
        private boolean shallowOrigin(GameplayBoundary.Motion m){
            if(!(m.vy()<=.001&&m.vy()>=-.25)||!surface.containsFeet(m.x(),m.z(),.31))return false;
            double gap=m.y()-surface.groundForFeet(m.x(),m.z(),.3);
            return gap>=-.0001&&(m.ground()?gap<.15:gap<=.30);
        }
        private boolean supported(GameplayBoundary.Motion m){return onSurface(surface,m);}
    }
    private static boolean onSurface(GroundSurface surface,GameplayBoundary.Motion m){
        return surface.containsFeet(m.x(),m.z(),.31)&&
                Math.abs(surface.groundForFeet(m.x(),m.z(),.3)-m.y())<.0001;
    }
    // For presentation only, after the server has accepted both positions.
    // Yarn 1.21.1 Entity.adjustMovementForCollisions uses getStepHeight()
    // for block steps. Never infer contact from a jump-sized delta alone.
    static boolean supportedRise(GroundSurface surface,GameplayBoundary.Motion from,GameplayBoundary.Motion to,double stepHeight){
        return supportedRise(surface,from,to,stepHeight,null);
    }
    private static boolean supportedRise(GroundSurface surface,GameplayBoundary.Motion from,GameplayBoundary.Motion to,
                                         double stepHeight,GameplayBoundary.Motion approach){
        double dy=to.y()-from.y(),dx=to.x()-from.x(),dz=to.z()-from.z(),step=dx*dx+dz*dz;
        return dy>.30&&Double.isFinite(stepHeight)&&dy<=Math.min(.60,stepHeight)+.0001&&
                step>.005*.005&&step<=.32*.32&&from.ground()&&to.ground()&&
                from.vy()>=-.25&&from.vy()<=.001&&to.vy()>=-.25&&to.vy()<=.001&&
                onSurface(surface,to)&&(onSurface(surface,from)||leftEdge(surface,approach,from,dx,dz));
    }
    // The final grounded tick can still carry the exact previous floor
    // height over a tiny downhill seam. For presentation only, require
    // that actual preceding contact and a continuous, aligned stride.
    // An elevated start, even by a millimetre, cannot prove this alone.
    private static boolean leftEdge(GroundSurface surface,GameplayBoundary.Motion approach,
                                    GameplayBoundary.Motion from,double dx,double dz){
        if(approach==null||!approach.ground()||!(approach.vy()>=-.25&&approach.vy()<=.001)||
                Math.abs(approach.y()-from.y())>=.0001||!surface.containsFeet(from.x(),from.z(),.31))return false;
        double x=from.x()-approach.x(),z=from.z()-approach.z(),before=x*x+z*z,after=dx*dx+dz*dz;
        if(!(before<=.32*.32&&before>=after*.75&&before<=after*1.33&&
                x*dx+z*dz>.92*Math.sqrt(before*after)))return false;
        double gap=from.y()-surface.groundForFeet(from.x(),from.z(),.3);
        return gap>0&&gap<=.005&&onSurface(surface,approach);
    }
    private final AtomicReference<Permit> permit=new AtomicReference<>();
    void open(long now,GroundSurface terrain,GameplayBoundary.Motion from){permit.set(new Permit(now,terrain,from));}
    void cancel(){if(permit.get()!=null)permit.set(null);}
    Permit pending(){return permit.get();}
    boolean claim(Permit expected){return expected!=null&&permit.compareAndSet(expected,null);}

    record Sent(long at,Object player,GroundSurface surface,GameplayBoundary.Motion motion,float eye,int perspective,
                GameplayCameraCollision.Snapshot collision,boolean first,boolean slope) {
        boolean matches(long now,Object current,GroundSurface terrain,GameplayBoundary.Motion end,float height,
                        int mode,GameplayCameraCollision.Snapshot shape){
            return now-at>=0&&now-at<60_000_000L&&current==player&&terrain==surface&&height==eye&&mode==perspective&&
                end.ground()==motion.ground()&&motion.x()==end.x()&&motion.y()==end.y()&&motion.z()==end.z()&&
                collision!=null&&collision.complete()&&collision.equals(shape);
        }
    }
    private Sent sent;
    private long lastWalk;
    private boolean walked;
    private GameplayCameraCollision.Snapshot lastCollision;
    private volatile long forwarded,matched,leadNanos,slopeSteps,slopeMatches,slopeNanos,edgeSteps,edgeMatches;
    boolean available(long now,GameplayCameraCollision.Snapshot shape){
        return sent==null&&(!walked||now-lastWalk>=25_000_000L)&&shape!=null&&shape.complete()&&shape.equals(lastCollision);
    }
    void published(GameplayCameraCollision.Snapshot shape){lastCollision=shape;}
    void forwarded(Sent step){
        sent=step;
        if(!step.first()){
            lastWalk=step.at();walked=true;forwarded++;
            if(step.slope())slopeSteps++;
            if(!step.motion().ground())edgeSteps++;
        }
    }
    // Consume the comparison even on a mismatch. In particular, a stationary
    // player must still renew the host lease at the next regular tick.
    boolean repeated(boolean eligible,long now,Object player,GroundSurface surface,GameplayBoundary.Motion end,
                     float eye,int perspective,GameplayCameraCollision.Snapshot shape){
        var last=sent;sent=null;
        if(!eligible||last==null||!last.matches(now,player,surface,end,eye,perspective,shape))return false;
        if(!last.first()){
            leadNanos+=now-last.at();matched++;
            if(last.slope()){slopeNanos+=now-last.at();slopeMatches++;}
            if(!last.motion().ground())edgeMatches++;
        }
        return true;
    }
    void evidence(com.google.gson.JsonObject json){
        long count=matched,sloped=slopeMatches;
        json.addProperty("server_edge_publications",edgeSteps);
        json.addProperty("server_edge_matches",edgeMatches);
        json.addProperty("server_slope_publications",slopeSteps);
        json.addProperty("server_slope_matches",sloped);
        json.addProperty("server_slope_mean_lead_ms",sloped==0?0:slopeNanos/(1_000_000.0*sloped));
        json.addProperty("server_walk_publications",forwarded);
        json.addProperty("server_walk_matches",count);
        json.addProperty("server_walk_mean_lead_ms",count==0?0:leadNanos/(1_000_000.0*count));
    }
}

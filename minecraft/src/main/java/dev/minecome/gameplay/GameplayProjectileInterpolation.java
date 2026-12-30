package dev.minecome.gameplay;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Presentation only: playback stays on consecutive confirmed segments. No velocity extrapolation.
 * The integrated server and renderer share System.nanoTime. Anchor a normal 20 Hz
 * interval to completion of the actual move, not to the frame that first noticed
 * it. Otherwise a late frame can keep delaying every later point in the flight. */
public final class GameplayProjectileInterpolation {
    private static final long TICK_NS=50_000_000L,MIN_SEGMENT_NS=16_000_000L,
            MAX_PLAYBACK_NS=100_000_000L,MAX_CONFIRMATION_GAP_NS=300_000_000L;
    public record Point(double x,double y,double z){
        public Point{if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z))throw new IllegalArgumentException("Nonfinite projectile presentation");}
        double distanceSquared(Point b){double dx=x-b.x,dy=y-b.y,dz=z-b.z;return dx*dx+dy*dy+dz*dz;}
        Point lerp(Point b,double t){return new Point(x+(b.x-x)*t,y+(b.y-y)*t,z+(b.z-z)*t);}
    }
    public record Sample(int segment,long at,Point point,boolean glide,boolean shortEmbed){
        public Sample(int segment,long at,Point point,boolean glide){this(segment,at,point,glide,false);}
        public Sample(int segment,long at,Point point){this(segment,at,point,false);}
        double maxSquared(){return glide?GameplayProjectileProtocol.GLIDE_STEP*GameplayProjectileProtocol.GLIDE_STEP:16;}
    }
    public record Frame(Point point,boolean intermediate,boolean newestSegment){}
    private record Segment(Point from,Point to,long start,long end,boolean bridged){}
    private final ArrayDeque<Segment> playback=new ArrayDeque<>();
    private Sample latest;private Point held;private long lastNow;

    // Only a confirmed arrow or trident path extends beyond the walking
    // coverage. The launch is sample zero. A settled projectile loses the
    // flight history and needs a separately verified native contact.
    static boolean checkedBeyondGround(List<Sample> points,boolean embedded,boolean nativeAnchor){
        if(embedded)return nativeAnchor;
        if(points.size()<2)return false;
        return adjacent(points.get(points.size()-2),points.getLast());
    }
    private static boolean adjacent(Sample from,Sample to){
        return from.segment()>=0&&to.segment()==from.segment()+1&&to.at()>from.at()&&
                from.glide()==to.glide()&&to.point().distanceSquared(from.point())<=from.maxSquared()+1e-8;
    }

    // Yarn 1.21.1+build.3 PersistentProjectileEntity.onBlockHit 20..126
    // (airborne-combat-20261230-1646/PersistentProjectileEntity.txt).
    // Vanilla backs the shaft off by .05f. A hit closer than that to
    // the start of this sweep can finish just behind the previous point.
    // Only an exact native scenery contact reaches this method.
    private static final double SHAFT_OFFSET=.05f;
    static List<Sample> attachment(List<Sample> flight,Point from,Point contact,Sample resting){
        if(flight.isEmpty())return List.of();
        var previous=flight.getLast();
        if(!adjacent(previous,resting)||resting.at()-previous.at()>MAX_CONFIRMATION_GAP_NS||
                previous.point().distanceSquared(from)>1e-12)return List.of();
        double reach=from.distanceSquared(contact),travel=from.distanceSquared(resting.point());
        if(!(travel>1e-16&&reach>1e-16&&reach<=previous.maxSquared()+1e-8))return List.of();
        if(travel>reach||from.lerp(contact,Math.sqrt(travel/reach)).distanceSquared(resting.point())>1e-10){
            double length=Math.sqrt(reach);
            if(length>=SHAFT_OFFSET||from.lerp(contact,1-SHAFT_OFFSET/length)
                    .distanceSquared(resting.point())>1e-12)return List.of();
            resting=new Sample(resting.segment(),resting.at(),resting.point(),resting.glide(),true);
        }
        var path=new ArrayList<>(flight);
        path.add(resting);
        return List.copyOf(path);
    }
    static boolean playingAttachment(List<Sample> path,long now){
        if(path.isEmpty())return false;
        long elapsed=now-path.getLast().at();
        return elapsed>=0&&elapsed<MAX_PLAYBACK_NS;
    }

    public Frame frame(List<Sample> confirmed,long now){
        return frame(confirmed,now,0);
    }
    Frame frame(List<Sample> confirmed,long now,long missedAt){
        if(confirmed.isEmpty())throw new IllegalArgumentException("Missing confirmed projectile position");
        var newest=confirmed.getLast();
        // The client can first see an arrow after its first server move.
        // Seek into the confirmed history rather than skipping the launch.
        if(latest==null)reset(confirmed.getFirst(),now);
        if(now<lastNow||newest.segment()<latest.segment()||newest.at()>now)return reset(newest,now);
        long previous=lastNow;lastNow=now;
        if(newest.segment()==latest.segment()){
            if(!newest.equals(latest))return reset(newest,now);
            bridgeWait(previous,now,missedAt);
            advance(now);
            return current(now);
        }
        for(var sample:confirmed){
            if(sample.segment()<=latest.segment())continue;
            if(!adjacent(latest,sample)||sample.at()-latest.at()>MAX_CONFIRMATION_GAP_NS)return reset(newest,now);
            if(sample.shortEmbed()&&sample==newest&&trimApproach(previous,sample)){
                latest=sample;
                break;
            }
            if(sample.point().distanceSquared(latest.point())>1e-16){
                // Anchor to completion instead of replaying time spent
                // waiting for the native reply. Catch-up
                // ticks still traverse the polyline in order, with a minimum
                // interval for a short burst and a hard upper bound on debt.
                long start=playback.isEmpty()?sample.at():Math.max(sample.at(),playback.getLast().end());
                long end=Math.max(start+MIN_SEGMENT_NS,sample.at()+TICK_NS);
                if(end-now>MAX_PLAYBACK_NS)return reset(newest,now);
                playback.addLast(new Segment(latest.point(),sample.point(),start,end,false));
            }
            latest=sample;
        }
        advance(now);
        return current(now);
    }
    // Finish an unplayed approach at the real resting point instead of
    // going past it and bouncing back. Preserve the last displayed point,
    // earlier corners and the playback deadline. If the approach has
    // already finished, smooth only the verified shaft adjustment itself.
    private boolean trimApproach(long shownAt,Sample resting){
        var tail=playback.peekLast();
        if(tail==null||tail.end()<=shownAt||!tail.to().equals(latest.point()))return false;
        long start=Math.max(shownAt,tail.start());
        var shown=tail.from().lerp(tail.to(),(double)(start-tail.start())/(tail.end()-tail.start()));
        long end=Math.max(tail.end(),resting.at()+MIN_SEGMENT_NS);
        playback.removeLast();
        playback.addLast(new Segment(shown,resting.point(),start,end,false));
        return true;
    }
    // Only the integrated server can report a missed tick. Spread whatever
    // remains of the last *completed* step over that one extra tick. Leave
    // displayed points, the launch, older corners and catch-up ticks alone.
    private void bridgeWait(long previous,long now,long missedAt){
        if(missedAt==0||missedAt>now||missedAt<=latest.at()||playback.size()!=1)return;
        var step=playback.getFirst();
        long end=Math.min(latest.at()+MAX_PLAYBACK_NS,missedAt+TICK_NS);
        if(step.end()!=latest.at()+TICK_NS||!step.to().equals(latest.point())||
                end<=step.end()||end<=now||previous<=step.start()||previous>=step.end()||
                now-previous>TICK_NS)return;
        double shown=(double)(previous-step.start())/(step.end()-step.start());
        playback.removeFirst();
        playback.addFirst(new Segment(step.from().lerp(step.to(),shown),step.to(),previous,end,true));
    }
    // Count only frames of movement past the ordinary deadline, never a
    // stationary endpoint or a queued corner.
    boolean playingThroughWait(){
        if(playback.size()!=1||latest==null)return false;
        var step=playback.getFirst();
        return step.bridged()&&lastNow>=latest.at()+TICK_NS&&lastNow<step.end();
    }
    public void clear(){latest=null;held=null;playback.clear();lastNow=0;}
    private Frame reset(Sample sample,long now){playback.clear();latest=sample;held=sample.point();lastNow=now;return new Frame(held,false,false);}
    private void advance(long now){while(!playback.isEmpty()&&now>=playback.getFirst().end())held=playback.removeFirst().to();}
    private Frame current(long now){
        if(playback.isEmpty())return new Frame(held,false,false);
        var s=playback.getFirst();double t=Math.max(0,Math.min(1,(double)(now-s.start())/(s.end()-s.start())));
        return new Frame(s.from().lerp(s.to(),t),t>0&&t<1,playback.size()==1);
    }
}

package dev.minecome.gameplay;

import java.util.ArrayList;
import java.util.List;
import static dev.minecome.gameplay.GameplayProjectileInterpolation.*;

/** Real timeline logic with a deterministic clock; no entities or renderer required. */
final class GameplayProjectileInterpolationTests {
    private static int checks;
    private static long ms(double value){return (long)(value*1_000_000);}
    private static Sample sample(int segment,double time,double x,double y){return new Sample(segment,ms(time),new Point(x,y,0));}
    private static void check(boolean valid,String reason){checks++;if(!valid)throw new AssertionError(reason);}
    private static void at(Frame frame,double x,double y,String reason){check(Math.abs(frame.point().x()-x)<1e-9&&Math.abs(frame.point().y()-y)<1e-9&&frame.point().z()==0,reason);}
    private static void sceneryAttachment(Sample a,Sample b){
        var p=new GameplayProjectileInterpolation();
        var flight=new ArrayList<>(List.of(a,b));
        var contact=new Point(2,2.05,0);var resting=sample(2,100,2,2);
        at(p.frame(flight,ms(99.9)),1.996,0,"A frame just before impact stays on the previous sweep");
        var landing=attachment(flight,b.point(),contact,resting);
        flight.clear();
        check(landing.equals(List.of(a,b,resting)),"Landing survives clearing the outbound track without altering the resting pose");
        check(!checkedBeyondGround(landing,true,false)&&!checkedBeyondGround(flight,false,false),"Neither a local embed nor release inherits wall coverage");
        at(p.frame(landing,ms(100)),2,0,"Attachment does not jump the final segment");
        var mid=p.frame(landing,ms(125));at(mid,2,1,"A scenery hit traverses the confirmed partial sweep");
        check(mid.intermediate()&&mid.newestSegment(),"A landing frame is counted as actual playback");
        at(p.frame(landing,ms(150)),2,2,"Playback stops at the vanilla shaft position before the contact");
        at(p.frame(landing,ms(185)),2,2,"A shake update cannot replay the landing");
        check(playingAttachment(landing,ms(100))&&playingAttachment(landing,ms(199.9))&&
                !playingAttachment(landing,ms(200))&&!playingAttachment(landing,ms(99.9))&&
                !playingAttachment(List.of(),ms(105)),"Only a fresh terminal path can outlive the flight");

        var early=attachment(List.of(a,b),b.point(),contact,sample(2,75,2,2));
        p.clear();p.frame(List.of(a,b),ms(60));
        var prior=p.frame(early,ms(75));
        at(prior,1,0,"Early attachment preserves unfinished playback");
        check(prior.intermediate()&&!prior.newestSegment(),"An in-flight sample is not a landing frame");
        at(p.frame(early,ms(100)),2,0,"An impact cannot cut a corner");
        at(p.frame(early,ms(112.5)),2,1,"Early impact finishes on its own checked segment");
        p.clear();at(p.frame(landing,ms(125)),2,1,"First render at impact seeks to the current phase");
        check(attachment(List.of(),b.point(),contact,resting).isEmpty(),"A loaded arrow has no playable flight");
        check(attachment(List.of(b),a.point(),contact,resting).isEmpty(),"The checked sweep must start at the prior endpoint");
        for(var invalid:List.of(sample(3,100,2,2),sample(2,50,2,2),sample(2,351,2,2),
                sample(2,100,2,2.06),sample(2,100,2.01,2),sample(2,100,2,-.04),sample(2,100,2,0))){
            check(attachment(List.of(b),b.point(),contact,invalid).isEmpty(),"Do not animate an invalid attachment "+invalid);
        }
    }
    static int run(){
        checks=0;var p=new GameplayProjectileInterpolation();var a=sample(0,0,0,0);var b=sample(1,50,2,0);
        sceneryAttachment(a,b);
        check(!checkedBeyondGround(List.of(),false,false),"A missing trace cannot bypass walking coverage");
        check(!checkedBeyondGround(List.of(a),false,false),"An offered launch is not a confirmed flight");
        check(checkedBeyondGround(List.of(a,b),false,false),"Consecutive ray-checked segments can leave walking coverage");
        check(!checkedBeyondGround(List.of(a,b),true,false),"A local impact cannot reuse the preceding clear segment");
        check(checkedBeyondGround(List.of(),true,true),"Verified scenery remains visible after the flight history clears");
        check(!checkedBeyondGround(List.of(),false,true),"A falling pickup cannot inherit the old contact");
        for(var invalid:List.of(sample(2,50,1,0),sample(1,50,4.01,0),sample(1,0,1,0)))
            check(!checkedBeyondGround(List.of(a,invalid),false,false),"Require consecutive bounded flight points");
        at(p.frame(List.of(a),0),0,0,"Launch pose does not predict its first unchecked segment");
        at(p.frame(List.of(a,b),ms(50)),0,0,"A confirmation starts at the previous confirmed endpoint");
        at(p.frame(List.of(a,b),ms(60)),.4,0,"Repeated publication does not restart interpolation");
        var middle=p.frame(List.of(a,b),ms(75));at(middle,1,0,"Intermediate render frames lie inside the confirmed segment");check(middle.intermediate(),"Intermediate frame is measurable");
        at(p.frame(List.of(a,b),ms(100)),2,0,"Playback reaches the authoritative endpoint");
        var hold=p.frame(List.of(a,b),ms(250));at(hold,2,0,"Transport stalls hold the latest endpoint without extrapolation");check(!hold.intermediate(),"A held endpoint is not counted as interpolation");

        p.clear();p.frame(List.of(a),0);p.frame(List.of(a,b),ms(50));var c=sample(2,75,2,2);
        at(p.frame(List.of(a,b,c),ms(75)),1,0,"Next confirmation preserves unfinished previous segment");
        at(p.frame(List.of(a,b,c),ms(90)),1.6,0,"A corner cannot become an unchecked diagonal shortcut");
        at(p.frame(List.of(a,b,c),ms(100)),2,0,"Playback passes through the exact confirmed corner");
        at(p.frame(List.of(a,b,c),ms(112.5)),2,1,"Second segment begins only after reaching the corner");
        at(p.frame(List.of(a,b,c),ms(125)),2,2,"Queued playback finishes at the newest endpoint");

        p.clear();p.frame(List.of(a),0);var slow=sample(1,200,2,0);
        at(p.frame(List.of(a,slow),ms(200)),0,0,"A slow confirmation does not jump on arrival");
        at(p.frame(List.of(a,slow),ms(225)),1,0,"A delayed native receipt does not stretch the next tick");
        at(p.frame(List.of(a,slow),ms(250)),2,0,"The projectile finishes one normal tick after confirmation");
        p.clear();p.frame(List.of(a),0);var tiny=sample(1,1,.1,0);p.frame(List.of(a,tiny),ms(1));
        at(p.frame(List.of(a,tiny),ms(26)),.05,0,"An early launch receipt uses the normal 20 Hz interval");
        var catchup=sample(2,2,.2,0);
        at(p.frame(List.of(a,tiny,catchup),ms(59)),.15,0,"Catch-up ticks retain at least one 16ms presentation interval");

        for(var invalid:List.of(sample(1,301,2,0),sample(1,50,4.01,0),sample(2,50,2,0),sample(1,0,2,0))){
            p.clear();p.frame(List.of(a),0);var reset=p.frame(List.of(a,invalid),ms(350));
            check(reset.point().equals(invalid.point())&&!reset.intermediate(),"Stale/oversized/missing/nonmonotonic segments snap without inventing a path");
        }
        p.clear();p.frame(List.of(a),0);var four=sample(1,50,4,0);p.frame(List.of(a,four),ms(50));
        at(p.frame(List.of(a,four),ms(75)),2,0,"Maximum supported 4m segment remains interpolated");
        p.clear();p.frame(List.of(a),0);var d=sample(2,100,2,2);var e=sample(3,150,3,2);
        at(p.frame(List.of(a,b,d,e),ms(150)),2,2,"Skipped frames seek to the current tick without jumping to the end");
        at(p.frame(List.of(a,b,d,e),ms(175)),2.5,2,"A late observation does not add another frame of lag");
        p.clear();at(p.frame(List.of(a,b),ms(62.5)),.5,0,"An already moving first visible frame uses the confirmed launch");
        at(p.frame(List.of(a,b,c),ms(112.5)),2,1,"A late catch-up frame still traverses the confirmed corner");
        p.clear();p.frame(List.of(a),0);
        var burst=List.of(a,tiny,catchup,sample(3,3,.3,0),sample(4,4,.4,0),sample(5,5,.5,0));
        var overflow=p.frame(burst,ms(5));check(overflow.point().equals(burst.getLast().point())&&!overflow.intermediate(),"A burst never exceeds the 100ms cap");
        // The old arrival-relative queue delayed every later point by the
        // initial observation offset, which varied with the render phase.
        p.clear();p.frame(List.of(a),0);
        for(int i=1;i<=16;i++){
            var from=sample(i-1,(i-1)*50,(i-1)*3,0);var to=sample(i,i*50,i*3,0);
            double delay=i%2==0?2:16;
            at(p.frame(List.of(from,to),ms(i*50+delay)),(i-1)*3+3*delay/50,0,"Frame phase at tick "+i);
            at(p.frame(List.of(from,to),ms(i*50+35)),(i-1)*3+2.1,0,"Normal-speed arrow at tick "+i);
        }
        p.clear();at(p.frame(List.of(d),ms(150)),2,2,"Embed/removal/respawn reset starts at the supplied authoritative point");
        at(p.frame(List.of(a),ms(160)),0,0,"Regressed source generation cannot inherit the old path");
        p.frame(List.of(a,b),ms(170));at(p.frame(List.of(a,b),ms(100)),2,0,"Backwards presentation clock resets without replay");
        var changed=sample(1,51,3,0);at(p.frame(List.of(a,changed),ms(120)),3,0,"Mutated source sample cannot retain an old interpolation");
        try{new Point(Double.NaN,0,0);throw new AssertionError("Nonfinite point accepted");}catch(IllegalArgumentException expected){checks++;}
        System.out.println("Projectile interpolation: "+checks+" checks; confirmed polyline only, <=100ms playback");return checks;
    }
}

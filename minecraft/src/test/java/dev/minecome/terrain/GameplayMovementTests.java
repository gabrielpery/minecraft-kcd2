package dev.minecome.terrain;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.gameplay.GameplayCameraCollision;
import net.minecraft.util.math.Vec3d;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;

/** Ongoing hold leases, frontier braking and persistent coordinate identity. */
public final class GameplayMovementTests {
    private static int checks;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static void reject(Action a,String why)throws Exception{try{a.run();throw new AssertionError(why);}catch(java.io.IOException expected){checks++;}}
    private static void invalid(Action a,String why)throws Exception{try{a.run();throw new AssertionError(why);}catch(IllegalArgumentException expected){checks++;}}
    private interface Action{void run()throws Exception;}
    private static void firstStepClock(){
        int[] posts={0};
        var wake=new GameplayStepClock.FrameWake(()->posts[0]++);
        wake.run();
        check(!wake.claim()&&posts[0]==0,"no event outside a wait");
        wake.begin();wake.run();wake.run();
        check(posts[0]==1&&wake.claim()&&!wake.claim(),"only once per wait");
        wake.run();wake.end();
        check(posts[0]==1&&!wake.claim(),"claim disarms the rest of this wait");
        wake.begin();wake.run();wake.end();wake.run();
        check(posts[0]==2&&!wake.claim(),"shutdown cancels outstanding hint");
        wake.begin();check(!wake.claim(),"previous hint can't wake new wait");
        wake.run();check(wake.claim()&&posts[0]==3,"later wait can still wake");
        var pace=new GameplayStepClock();
        check(pace.frameLimit(60,0)==60,"no walking edge");
        pace.walking(0);
        check(pace.frameLimit(60,0)==1000&&pace.frameLimit(60,1_000_000L)==360,"immediate edge and first slice");
        check(pace.frameLimit(60,3_777_778L)==360,"one last slice within the minimum tick");
        check(pace.frameLimit(60,7_999_999L)==120&&pace.frameLimit(60,63_999_999L)==120,"bounded start frames");
        check(pace.frameLimit(90,63_999_999L)==90&&pace.frameLimit(0,63_999_999L)==0,"respect other limits");
        pace.walking(63_999_999L);
        check(pace.frameLimit(60,64_000_000L)==60&&pace.quickFrames()==5,"repeat cannot renew");
        pace.walking(299_999_999L);
        check(pace.frameLimit(60,299_999_999L)==60,"no extra pacing in cooldown");
        pace.walking(300_000_000L);
        check(pace.frameLimit(60,300_000_000L)==1000,"later press eligible");
        check(pace.frameLimit(60,306_250_000L)==120,"late frame keeps the readback limit");
        pace.cancelFrames();
        check(pace.frameLimit(60,301_000_000L)==60,"suspension cancels pacing");
        pace.walking(600_000_000L);
        check(pace.frameLimit(60,599_999_999L)==60,"negative elapsed fails closed");
        pace.walking(900_000_000L);
        for(int i=0;i<8;i++)check(pace.frameLimit(60,900_000_000L+i*6_000_000L)>60,"frame in burst");
        check(pace.frameLimit(60,948_000_000L)==60,"no extra burst frame");
        var full=new GameplayStepClock();
        check(full.adjust(0,.125f,.1f,true)==1&&full.totalLeadMs()==43.75,"maximum 7/8 tick");
        for(int i=0;i<28;i++)check(full.adjust(0,.75f,.25f,true)==.71875,"bounded repayment");
        check(!full.paying()&&full.advances()==1,"paid back within 350 ms");
        var clock=new GameplayStepClock();
        float below=Math.nextDown(.125f);
        check(clock.adjust(0,below,.3f,true)==below&&!clock.paying(),"do not advance before 1/8 tick");
        check(clock.adjust(1,.8f,.3f,true)==1+(double).8f&&!clock.paying(),"never add a second tick");
        check(clock.adjust(0,.75f,.2f,false)==.75&&!clock.paying(),"no request");
        check(clock.adjust(0,.75f,0,true)==.75&&!clock.paying(),"paused");
        check(clock.adjust(0,.5f,.25f,true)==1&&clock.advances()==1&&clock.paying(),"half tick still advances once");
        check(clock.adjust(0,0,0,true)==0&&clock.paying(),"pause preserves clock lead");
        for(int i=0;i<16;i++){
            check(clock.adjust(0,.75f,.25f,true)==.71875,"repay even while held");
            check(clock.advances()==1,"no overlapping grant");
        }
        check(!clock.paying()&&clock.totalLeadMs()==25,"repayment complete");
        for(int hz:new int[]{15,21,30,45,60,90,120,144,240,360,1000}){
            var run=new GameplayStepClock();
            float partial=0;long delivered=0;double elapsed=0;
            for(int i=0;i<hz*20;i++){
                // Include stalls. The following frame still gets vanilla's
                // complete count minus only the exact outstanding advance.
                float frame=i%197==0?2.5f:20f/hz;
                double old=delivered+partial;
                elapsed+=frame;
                float budget=partial+frame;
                int count=(int)budget;
                double adjusted=run.adjust(count,budget-count,frame,i%hz<hz/2);
                check(adjusted>=0&&adjusted<count+2,"no fabricated burst or negative frame");
                int tick=(int)adjusted;delivered+=tick;partial=(float)(adjusted-tick);
                double current=delivered+(double)partial;
                check(current>=old-.001&&current>=elapsed-.001&&current<=elapsed+.876,"monotonic bounded phase");
                if(!run.paying())check(Math.abs(current-elapsed)<.001,"client fully returns to original timeline");
            }
            check(!run.paying()&&Math.abs(delivered+partial-elapsed)<.001,"no extra time after a quiet period");
        }
    }
    public static void main(String[] args)throws Exception{
        firstStepClock();
        checks+=GameplayWaypointTests.run();
        var atRest=new GameplayBoundary.Motion(0,64,0,0,0,0,true);
        var firstMove=new GameplayBoundary.Motion(.098,64,0,.05,0,0,true);
        var start=new GameplayMovement.StartRequest(1000,1_000_000_000L,atRest);
        check(start.live(1000,1_000_000_000L)&&start.live(1200,1_150_000_000L),"first-step deadlines inclusive");
        check(!start.live(999,1_000_000_000L)&&!start.live(1000,999_999_999L),"reject a future step");
        check(!start.live(1201,1_150_000_000L)&&!start.live(1200,1_150_000_001L),"both clocks bound a start");
        check(!start.live(1250,1_250_000_000L)&&start.stationary(atRest,atRest),"discard expired stationary fence attempt");
        check(!start.stationary(firstMove,atRest)&&!start.stationary(atRest,firstMove),"preserve movement in flight");
        check(!start.stationary(new GameplayBoundary.Motion(0,64,0,.01,0,0,true),atRest),"client velocity is movement");
        check(!start.stationary(new GameplayBoundary.Motion(0,64,0,0,0,0,false),atRest),"airborne step is not a stall");
        check(!start.stationary(atRest,new GameplayBoundary.Motion(0,64,.01,0,0,0,true)),"different server location");
        check(GameplayMovement.startDisplacement(atRest,atRest,firstMove),"accepted stride can publish at packet return");
        check(!GameplayMovement.startDisplacement(atRest,firstMove,firstMove),"tick already owns the new position");
        check(!GameplayMovement.startDisplacement(atRest,atRest,atRest),"stationary turn is not a stride");
        for(var invalidMove:new GameplayBoundary.Motion[]{
            new GameplayBoundary.Motion(.5,64,0,0,0,0,true),new GameplayBoundary.Motion(.1,64.42,0,0,0,0,false),
            new GameplayBoundary.Motion(.09,Double.NaN,0,0,0,0,false),new GameplayBoundary.Motion(0,64,Double.NaN,0,0,0,true)})
            check(!GameplayMovement.startDisplacement(atRest,atRest,invalidMove),"teleports, jumps and invalid positions require normal observation");
        // Replay the final 49 ms of a real 77 m descent. The server's
        // ground bit led the verified 54.06 m collision surface by one tick.
        var descent=new GameplayBoundary.Motion(3,59.06,0,0,-2.5,0,false);
        var earlyContact=new GameplayBoundary.Motion(3,56.55,0,0,-2.5,0,true);
        var contact=new GameplayBoundary.Motion(3,54.06,0,0,0,0,true);
        check(GameplayMovement.descendingAboveSupport(descent,earlyContact,54.06,48_190_000L),"fall flag covers early ground bit");
        check(!GameplayMovement.descendingAboveSupport(earlyContact,contact,50,49_440_000L),"early contact cannot renew itself");
        check(!GameplayMovement.descendingAboveSupport(descent,contact,54.06,98_000_000L),"actual landing clears fall flag");
        check(!GameplayMovement.descendingAboveSupport(descent,earlyContact,56.5,48_190_000L),"nearby block already supports feet");
        check(!GameplayMovement.descendingAboveSupport(descent,earlyContact,Double.NaN,48_190_000L),"unknown support cannot extend fall");
        check(!GameplayMovement.descendingAboveSupport(descent,descent,54.06,48_190_000L),"raw airborne sample needs no correction");
        check(!GameplayMovement.descendingAboveSupport(descent,atRest,54.06,48_190_000L),"no upward continuation");
        for(long dt:new long[]{-1,0,150_000_001L})
            check(!GameplayMovement.descendingAboveSupport(descent,earlyContact,54.06,dt),"only consecutive fresh fall observations");
        var timing=new GameplayInputTiming();
        check(timing.json().get("p50_ms").getAsLong()==0,"Empty time statistics");
        timing.elapsed(-1_000_000,2_000_000);timing.elapsed(100,101);timing.elapsed(500,499);
        timing.add(0,1);timing.add(1,501);timing.add(50,49);timing.add(1,502);
        var stats=timing.json();
        check(stats.get("count").getAsInt()==3&&stats.get("out_of_range").getAsInt()==4&&
              stats.get("p50_ms").getAsInt()==3&&stats.get("p95_ms").getAsInt()==500&&stats.get("max_ms").getAsInt()==500,
              "Bounded distributions work for small monotonic samples and wall timestamps");
        // Deterministic interleaving: the server publishes after the caller's
        // earlier tick clock, but before the atomic observation is read.
        long tickClock=1_000_000_000L;var order=new StringBuilder();
        var concurrent=GameplayObservationLease.read(()->{order.append('S');return tickClock+1;},Long::longValue,()->{order.append('C');return tickClock+2;});
        check(order.toString().equals("SC")&&concurrent.fresh(),"concurrent server publication is checked against a later clock");
        check(!GameplayObservationLease.read(()->tickClock,Long::longValue,()->tickClock+GameplayObservationLease.MAX_AGE_NS+1).fresh(),"server age limit stays strict");
        check(GameplayObservationLease.read(()->tickClock,Long::longValue,()->tickClock+GameplayObservationLease.MAX_AGE_NS).fresh(),"server observation accepted at exact age boundary");
        check(!GameplayObservationLease.read(()->tickClock+1,Long::longValue,()->tickClock).fresh(),"genuinely future server timestamp rejected");
        check(!GameplayObservationLease.<Long>read(()->null,Long::longValue,()->tickClock).fresh(),"missing server observation rejected");
        var keys=new GameplayMovementKeys();long now=1_000_000_000L;keys.authority(now,true);check(keys.event(1,'W',now,true),"initial press");
        for(int i=1;i<=1000;i++){now+=50_000_000L;keys.authority(now,true);}
        check(keys.down('W',now),"ongoing50second hold must not reach demo expiry");
        keys.authority(now,false);keys.authority(now+1,true);check(!keys.down('W',now+1),"inventory suspends held input");check(!keys.event(1,'A',now+1,true),"held raw input cannot silently resume");
        keys.event(2,'W',now+2,true);keys.event(2,'A',now+2,true);check(keys.event(1,'D',now+3,true),"balanced release permits new press");
        check(!keys.down('D',now+GameplayMovementKeys.LEASE_NS+2),"authority expires promptly");
        var taps=new GameplayMovementKeys(true);taps.authority(now,true);
        for(int k:new int[]{'W','S','A','D',0x10,0x11}){
            check(taps.event(1,k,now,true),"short press admitted");taps.event(2,k,now,true);
            taps.tick(now);check(taps.down(k,now)&&!taps.neutral(now),"same-frame tap survives through one movement sample");
            taps.tick(now);check(!taps.down(k,now)&&taps.neutral(now),"same-frame tap released on next sample");
        }
        taps.event(1,'W',now,true);taps.event(2,'W',now,true);taps.event(1,'S',now,true);taps.tick(now);
        check(taps.down('S',now)&&!taps.down('W',now),"new held direction supersedes a released tap");
        taps.event(2,'S',now,true);taps.event(1,'D',now,true);taps.event(2,'D',now,true);
        taps.authority(now,false);taps.authority(now,true);taps.tick(now);
        check(taps.neutral(now),"UI ownership clears queued movement");
        taps.event(1,'D',now,true);taps.event(2,'D',now,true);taps.tick(now+GameplayMovementKeys.LEASE_NS);
        check(taps.neutral(now+GameplayMovementKeys.LEASE_NS),"stale movement taps expire");
        for(int key:new int[]{'W','S','A','D'}){
            var twice=new GameplayMovementKeys(true);twice.authority(now,true);
            for(int i=0;i<2;i++){twice.event(1,key,now,true);twice.event(2,key,now,true);}
            for(boolean expected:new boolean[]{true,false,true,false}){
                twice.authority(now,true);twice.tick(now);
                check(twice.down(key,now)==expected,"two confirmed taps retain a neutral tick");
            }
            twice.event(1,key,now,true);twice.tick(now);twice.event(2,key,now,true);
            twice.event(1,key,now,true);twice.tick(now);
            check(!twice.down(key,now),"press again within one tick releases once");
            twice.tick(now);check(twice.down(key,now),"second hold begins");
            twice.suspend();twice.authority(now,true);
            check(!twice.event(1,key,now,true)&&!twice.down(key,now),"held direction cannot replay across UI");
            check(twice.event(1,0x11,now,true),"independent modifier after recovery");
            twice.authority(now+GameplayMovementKeys.LEASE_NS+1,true);
            twice.event(2,key,now+GameplayMovementKeys.LEASE_NS+2,true);
            check(twice.event(1,key,now+GameplayMovementKeys.LEASE_NS+3,true),"stale Ctrl cannot disarm a new direction");
            check(!twice.down(0x11,now+GameplayMovementKeys.LEASE_NS+3),"no held Ctrl after lease loss");
            twice.close();
        }
        pairedDirections(now);
        for(int code:new int[]{'W','A','S','D',0x10,0x11,0x20}){
            var held=new GameplayMovementKeys(true);held.authority(now,true);
            check(held.event(1,code,now,true),"start before focus change");
            held.forgetPhysicalState();held.authority(now+1,true);held.tick(now+1);
            check(!held.down(code,now+1),"no held input on focus return");
            check(held.event(1,code,now+2,true),"first fresh press after lost key-up");
            held.close();held.forgetPhysicalState();held.authority(now+3,true);
            check(!held.event(1,code,now+3,true),"focus change cannot reopen closed controls");
        }
        cameraGap(now);
        var flyingKeys=new GameplayMovementKeys(true);flyingKeys.authority(now,true);
        flyingKeys.event(1,0x20,now,true);flyingKeys.event(2,0x20,now,true);flyingKeys.event(1,0x20,now,true);flyingKeys.event(2,0x20,now,true);
        for(boolean expected:new boolean[]{true,false,true,false}){flyingKeys.authority(now,true);flyingKeys.tick(now);check(flyingKeys.down(0x20,now)==expected,"batched double tap reaches four distinct vanilla ticks");now+=50_000_000;}
        flyingKeys.event(1,0x20,now,true);flyingKeys.event(2,0x20,now,true);flyingKeys.suspend();flyingKeys.authority(now+1,true);flyingKeys.tick(now+1);check(!flyingKeys.down(0x20,now+1),"UI handoff discards queued jump taps");
        flyingKeys.event(1,0x20,now+1,true);flyingKeys.event(2,0x20,now+1,true);flyingKeys.tick(now+GameplayMovementKeys.LEASE_NS+2);check(!flyingKeys.down(0x20,now+GameplayMovementKeys.LEASE_NS+2),"queued released taps cannot survive lease expiry");
        flyingKeys.authority(now+GameplayMovementKeys.LEASE_NS+3,true);check(flyingKeys.event(1,0x10,now+GameplayMovementKeys.LEASE_NS+3,true),"flight descent lease");check(flyingKeys.event(1,0x11,now+GameplayMovementKeys.LEASE_NS+3,true),"flight sprint lease");flyingKeys.close();check(!flyingKeys.down(0x10,now+GameplayMovementKeys.LEASE_NS+4)&&!flyingKeys.down(0x11,now+GameplayMovementKeys.LEASE_NS+4),"flight controls released on close");
        Path root=Files.createTempDirectory("minecome-gameplay-movement-");Path saves=root.resolve("runtime/instance/saves");
        var world=GameplayWorld.prepare(saves,root);Files.write(world.directory().resolve("level.dat"),new byte[]{1});
        Path patchFile=root.resolve("ground.json");Files.writeString(patchFile,patch().toString(),StandardCharsets.UTF_8);
        var binding=GameplayTerrainBinding.open(world,patchFile,true);check(binding.resume()==null,"first attach has no old location");
        motionFiles(root,binding);
        var surface=binding.surface();var gate=new GameplayBoundary(surface);
        var sweptFixed=new GameplayBoundary(surface,true);
        var walking=new GameplayBoundary.Motion(1.17,64,0,.119,0,0,true);
        check(!gate.allows(walking,1,0,false,-90,.13001)&&sweptFixed.allows(walking,1,0,false,-90,.13001),
                "Only a guarded player can walk at speed past the old full-coast cutoff");
        var momentum=new GameplayBoundary.Motion(3.62,64,0,.11,0,0,true);
        check(!sweptFixed.allows(momentum,1,0,false,-90,.13),"no thrust through fixed edge");
        check(sweptFixed.allows(momentum,-1,0,false,-90,.13)&&sweptFixed.allows(momentum,0,1,false,-90,.13),
                "retreat and strafe despite outward momentum");
        check(!gate.allows(momentum,-1,0,false,-90,.13),"unattached profile keeps coast envelope");
        check(!sweptFixed.allows(momentum,-1,0,true,-90,.13),"jump kick still needs room");
        for(double sign:new double[]{-1,1}){
            var at=new Vec3d(3.62*sign,64,0);
            var clip=GameplayGlideSafety.clipFixed(surface,at,new Vec3d(.11*sign,-.08,.2));
            check(clip.z==.2&&clip.y==-.08&&clip.x*sign>.0699&&surface.containsFeet(at.x+clip.x,clip.z,.31),
                    "release momentum clips one axis and preserves gravity");
            var change=new Vec3d(-sign*.15,-.05,0);
            check(GameplayGlideSafety.clipFixed(surface,at,change)==change,"inward step passes unchanged");
            var corner=GameplayGlideSafety.clipFixed(surface,new Vec3d(3.6,81.99,sign*3.6),new Vec3d(2,1,sign*1.5));
            check(surface.containsFeet(3.6+corner.x,sign*3.6+corner.z,.31)&&corner.x<=.09&&Math.abs(corner.z)<=.09&&
                    81.99+corner.y<=82,"simultaneous wall, corner and ceiling contact");
        }
        check(GameplayGlideSafety.clipFixed(surface,Vec3d.ZERO,new Vec3d(Double.NaN,0,0))==Vec3d.ZERO,
                "no invalid displacement");
        var explore=GameplayTerrain.initial(surface);
        for(GroundSurface ground:new GroundSurface[]{surface,explore}){
            check(GameplayNavigation.supports(ground,0,63,0)&&GameplayNavigation.supports(ground,-4,63,3),
                  "admitted land supplies a path floor at either edge");
            check(!GameplayNavigation.supports(ground,0,64,0)&&!GameplayNavigation.supports(ground,0,62,0),
                  "only the support node is classified as solid");
            check(!GameplayNavigation.supports(ground,-5,63,0)&&!GameplayNavigation.supports(ground,4,63,0)
                  &&GameplayNavigation.feet(ground,0,64,4,63)==63,"unknown columns retain vanilla navigation");
            check(GameplayNavigation.feet(ground,0,64,0,63)==64&&GameplayNavigation.feet(ground,0,64,0,64.5)==64.5,
                  "fractional ground cannot lower a real floor");
        }
        check(!GameplayNavigation.supports(null,0,63,0)&&GameplayNavigation.feet(null,0,64,0,63)==63,
              "no Play installation leaves navigation alone");
        for(double height:new double[]{64.499,64.5,64.875,-8.25,-8.5,-8.501}){
            int node=(int)Math.floor(height+.5);
            check(GameplayNavigation.feet(height,node,node-1)==height&&
                  GameplayNavigation.feet(height,node+1,node)==node,"step search respects fractional floor "+height);
        }
        check(GameplayNavigation.feet(Double.NaN,0,-1)==-1,"unknown height supplies no floor");
        walkRelay(surface,explore,atRest,firstMove);
        slopeRelay();
        glideRelay(surface,explore);
        var coast=new Vec3d(.32,-.28,-.11);
        var skim=GameplayGlideSafety.clip(explore,new Vec3d(3.65,95,1),coast);
        check(skim.x>.03999&&skim.x<=.04&&skim.y==-.28&&skim.z==-.11,
            "falling after Creative flight cannot coast beyond a missing tile, and keeps its strafe");
        check(GameplayGlideSafety.clip(explore,new Vec3d(0,95,1),coast)==coast,
            "the normal travel path leaves vanilla displacement untouched");
        var retreat=new Vec3d(-.2,0,0);
        check(GameplayGlideSafety.clip(explore,new Vec3d(3.69,90,0),retreat)==retreat,"safe retreat preserves vanilla displacement");
        var stop=GameplayGlideSafety.clip(explore,new Vec3d(3.65,90,-3.65),coast);
        check(stop.x>.03999&&stop.x<=.04&&stop.z<-.03999&&stop.z>=-.04&&stop.y==-.28,
            "inside corner cannot lose the vertical step");
        check(GameplayGlideSafety.clip(explore,new Vec3d(0,316,0),new Vec3d(.2,.3,.1)).equals(new Vec3d(.2,0,.1)),
            "extended ceiling still permits horizontal movement");
        check(new GameplayBoundary(explore).allowsFlight(new GameplayBoundary.Motion(0,85,0,0,0,0,false),0,0,1,0,.05,false),
            "Explore can climb past the legacy flight ceiling");
        check(gate.allows(new GameplayBoundary.Motion(0,64,0,0,0,0,true),1,0,false,-90,.13),"center permits vanilla walking");
        var edge=new GameplayBoundary.Motion(3.53,64,0,0,0,0,true);
        var outward=new GameplayBoundary.Controls(1,0,false,false);
        check(gate.filter(edge,outward,false,-90,.13,false)==null,"outward control blocked");
        check(gate.filter(edge,outward,false,90,.13,false)==outward,"turning back allows the same held key");
        var climb=new GameplayBoundary.Controls(0,0,true,false);
        var scaffold=new GameplayBoundary.Motion(2.238759,64,.442508,0,0,0,true);
        check(gate.filter(scaffold,climb,false,-78.69,.13001,false)==climb,"Climb at the observed first column without a phantom sprint kick");
        check(gate.filter(edge,climb,false,-90,.13,false)==climb,"A stationary jump stays vertical");
        check(gate.filter(edge,climb,false,-90,.13,true)==null,"A live sprint reserves its kick on release");
        check(gate.filter(new GameplayBoundary.Motion(3.53,64,0,.03,0,0,true),climb,false,-90,.13,false)==null,
                "Residual drift still prevents an unsafe climb");
        var doubleTap=new GameplayBoundary.Controls(1,0,true,false);
        var limited=gate.filter(scaffold,doubleTap,false,-78.69,.13,false);
        check(limited==null||!limited.jump()||limited.forward()==0,"A possible forward double-tap keeps the impulse bound");
        var immersed=new GameplayBoundary.Motion(1.7,64,.06,0,0,0,true);
        var stroke=new GameplayBoundary.Controls(1,0,true,false);
        check(!GameplayBoundary.swimStroke(true,.4,.4)&&GameplayBoundary.swimStroke(true,.401,.4)&&
                GameplayBoundary.swimStroke(false,.01,.4)&&!GameplayBoundary.swimStroke(false,0,.4)&&
                !GameplayBoundary.swimStroke(true,Double.NaN,.4),"Shallow footing still jumps, only positive immersion strokes");
        check(gate.filter(immersed,stroke,false,-90,.13,true,true)==stroke,"Space swims upward beside a wall");
        check(!gate.filter(immersed,stroke,false,-90,.13,true,false).jump(),"A ground jump still reserves the sprint impulse");
        var surfacing=gate.filter(edge,stroke,false,-90,.13,true,true);
        check(surfacing!=null&&surfacing.forward()==0&&surfacing.jump(),"Safe surfacing survives a blocked forward stroke");
        check(gate.filter(edge,outward,false,-90,.13,true,true)==null,"No extra horizontal range at a wet edge");
        double water=GameplayBoundary.waterAcceleration(.169,true,0);
        check(water>.02&&water<.0201&&GameplayBoundary.waterAcceleration(.169,true,1)==.169&&
                Math.abs(GameplayBoundary.waterAcceleration(.169,false,1)-GameplayBoundary.waterAcceleration(.169,true,.5))<1e-8,
                "Water acceleration respects movement efficiency and grounding");
        check(GameplayBoundary.waterAcceleration(.26,false,0)==.26&&
                GameplayBoundary.waterAcceleration(.169,false,Double.NaN)==.169,"Preserve conservative checks on unknown water speeds");
        var stream=new GameplayBoundary.Motion(1.4,64,0,.12,0,0,true);
        check(gate.filter(stream,outward,false,-90,.169,true)==null&&
                gate.filter(stream,outward,false,-90,water,true)==outward,"Swimming input fits without land-speed reserve");
        check(gate.filter(edge,outward,false,-90,water,true)==null,"Even a gentle stroke must stop inside the captured edge");
        var slide=gate.filter(edge,new GameplayBoundary.Controls(1,-1,false,true),false,-90,.13,false);
        check(slide!=null&&slide.side()==-1&&slide.forward()==0&&slide.sneak(),"blocked step can still crouch-strafe");
        var descend=gate.filter(new GameplayBoundary.Motion(3.53,70,0,0,0,0,false),new GameplayBoundary.Controls(1,0,false,true),true,-90,.05,false);
        check(descend!=null&&descend.sneak()&&descend.forward()==0,"blocked flight can still descend");
        var level=gate.filter(new GameplayBoundary.Motion(0,82,0,0,0,0,false),new GameplayBoundary.Controls(1,0,true,false),true,-90,.05,false);
        check(level!=null&&level.forward()==1&&!level.jump(),"at ceiling a blocked climb still permits forward flight");
        check(gate.filter(edge,outward,true,-90,.1,false)==null,"partial admission keeps the speed limit");
        var hint=new GameplayTravelHint();
        var reason=GameplayTravelHint.refusal(outward,null,false,.13,false,false);
        check(reason==GameplayTravelHint.Reason.GROUND,"outward refusal identifies an unknown edge");
        for(int i=0;i<8;i++)hint.update(reason);
        check(hint.text()==null&&hint.shown()==0,"a brief tile wait does not flash a warning");
        hint.update(null);
        for(int i=0;i<8;i++)hint.update(reason);
        check(hint.text()==null&&hint.shown()==0,"separate short waits do not add up");
        hint.update(reason);
        check("Waiting for terrain...".equals(hint.text())&&hint.shown()==1,"a sustained wait begins with a neutral cue");
        hint.update(GameplayTravelHint.refusal(outward,outward,false,.13,false,false));
        check("Waiting for terrain...".equals(hint.text()),"one admitted step does not flash the cue off");
        for(int i=0;i<31;i++)hint.update(reason);
        check("Waiting for terrain...".equals(hint.text())&&hint.shown()==1,"an intermittent seam keeps one quiet cue");
        hint.update(reason);
        check("Terrain unavailable. Back up if stuck.".equals(hint.text())&&hint.shown()==1,"only a prolonged wait adds advice");
        hint.update(null);hint.update(null);
        check(hint.text()==null,"a cleared hold cannot leave stale advice");
        for(int i=0;i<99;i++)hint.update(reason);
        check(hint.text()==null&&hint.shown()==1,"adjacent tiles cannot repeatedly nag while travelling");
        for(int i=0;i<9;i++)hint.update(reason);
        check(hint.text()!=null&&hint.shown()==2,"a later sustained wait can request attention again");
        for(int i=0;i<240;i++)hint.update(reason);
        check(hint.text()==null&&hint.shown()==2,"a long blocked hold times out without looping");
        hint.update(null);hint.update(null);
        for(var hard:java.util.List.of(GameplayTravelHint.Reason.HEIGHT,GameplayTravelHint.Reason.SPEED,GameplayTravelHint.Reason.FULL)){
            for(int i=0;i<8;i++)hint.update(hard);
            check(hint.text()==null,"a changed limit waits for a sustained refusal");
            hint.update(hard);
            check(hard.text.equals(hint.text()),"terrain cooldown cannot mask a real limit");
            for(int i=0;i<100;i++)hint.update(hard);
            check(hard.text.equals(hint.text()),"hard limits remain visible while held");
            hint.update(null);
            check(hint.text()==null,"a cleared limit leaves no stale warning");
        }
        check(GameplayTravelHint.refusal(new GameplayBoundary.Controls(1,-1,false,true),slide,false,.13,false,true)==
                GameplayTravelHint.Reason.FULL,"a partial strafe can explain a full map");
        check(GameplayTravelHint.refusal(new GameplayBoundary.Controls(1,0,true,false),level,true,.05,true,false)==
                GameplayTravelHint.Reason.HEIGHT,"a blocked climb preserves level flight");
        check(GameplayTravelHint.refusal(outward,null,true,.1,false,false)==GameplayTravelHint.Reason.SPEED,
                "nonstandard flight reports speed instead of an unknown edge");
        check(GameplayTravelHint.refusal(new GameplayBoundary.Controls(0,0,false,false),null,true,.05,false,false)==null,
                "no hint on a drift hold without input");
        check(GameplayTravelHint.glide("unknown_terrain",false)==reason&&
                GameplayTravelHint.glide("ceiling",false)==GameplayTravelHint.Reason.HEIGHT&&
                GameplayTravelHint.glide("speed_cap",false)==GameplayTravelHint.Reason.SPEED&&
                GameplayTravelHint.glide("held",false)==null,"glide refusals follow actual step checks");
        long notices=hint.shown();
        for(int i=0;i<9;i++)hint.update(reason);
        hint.update(GameplayTravelHint.Reason.HEIGHT);
        check(hint.text()==null,"a change of reason restarts the delay");
        for(int i=0;i<8;i++)hint.update(GameplayTravelHint.Reason.HEIGHT);
        check(hint.text()!=null,"a hard limit supersedes a terrain wait");
        hint.reset();hint.update(reason);
        check(hint.text()==null&&hint.shown()==notices+2,"focus or screen change releases the old hold");
        for(int i=0;i<8;i++)hint.update(reason);
        hint.update(null);hint.reset();
        check(hint.text()==null,"explicit suspension clears a recovering cue immediately");

        check(!gate.allows(new GameplayBoundary.Motion(3.5,64,0,.1,0,0,true),1,0,false,-90,.13),"unknown terrain frontier stops acceleration");
        check(gate.allowsFlight(new GameplayBoundary.Motion(0,67,0,0,0,0,false),1,0,1,-90,.05,true),"default sprint flight and climb admitted at centre");
        check(!gate.allowsFlight(new GameplayBoundary.Motion(3.2,67,0,.3,0,0,false),1,0,0,-90,.05,true),"sprint flight braking envelope cannot leave terrain");
        check(!gate.allowsFlight(new GameplayBoundary.Motion(0,81.8,0,0,.12,0,false),0,0,1,0,.05,false),"flight ceiling includes future vertical coast");
        check(gate.allowsFlight(new GameplayBoundary.Motion(0,81.8,0,0,0,0,false),0,0,-1,0,.05,false),"flight ceiling allows descent");
        check(gate.allowsFlight(new GameplayBoundary.Motion(0,82,0,0,0,0,false),0,0,-1,0,.05,false),"exact ceiling checkpoint can descend");
        check(gate.allowsFlight(new GameplayBoundary.Motion(0,82,0,0,0,0,false),0,0,0,0,.05,false),"exact ceiling checkpoint can hover");
        check(!gate.allowsFlight(new GameplayBoundary.Motion(0,82,0,0,0,0,false),0,0,1,0,.05,false),"exact ceiling checkpoint cannot climb");
        check(!gate.allowsFlight(new GameplayBoundary.Motion(0,82,0,0,.001,0,false),0,0,-1,0,.05,false),"descent input cannot bypass upward coast");
        check(!gate.allowsFlight(new GameplayBoundary.Motion(0,81.8,0,0,.12,0,false),0,0,0,0,.05,false),"neutral upward coast still requires a safe stopping envelope");
        check(gate.allowsFlight(new GameplayBoundary.Motion(0,64.1,0,0,-.2,0,false),0,0,-1,0,.05,false),"landing uses actual ground collision");
        check(!gate.allowsFlight(new GameplayBoundary.Motion(0,67,0,0,0,0,false),0,0,0,0,.1,false),"boosted nondefault flight speed stays outside native speed contract");
        binding.checkpoint(new GameplayTerrainBinding.Position(.5,64,-.25,40,2));
        var reopened=GameplayTerrainBinding.open(GameplayWorld.prepare(saves,root),binding.patchFile(),true);
        check(reopened.resume().x()==.5&&reopened.resume().z()==-.25,"resume retains last position rather than origin");
        check(reopened.surface().centerX()==100&&reopened.surface().centerY()==200&&reopened.surface().centerZ()==50,"host origin stable");
        reject(()->binding.checkpoint(new GameplayTerrainBinding.Position(4,64,0,0,0)),"checkpoint outside terrain refused");
        var aerial=GameplayTerrainBinding.open(world,patchFile,true,true,false,true);aerial.checkpoint(new GameplayTerrainBinding.Position(.5,68,-.25,40,2,true));
        var resumedFlight=GameplayTerrainBinding.open(world,patchFile,true,true,false,true);check(resumedFlight.resume().flying()&&resumedFlight.resume().y()==68,"aerial checkpoint retains position and explicit flight tag");
        reject(()->GameplayTerrainBinding.open(world,patchFile,true,true,false),"walking profile cannot load aerial checkpoint");
        reject(()->aerial.checkpoint(new GameplayTerrainBinding.Position(.5,82.1,-.25,40,2,true)),"aerial checkpoint cannot exceed native envelope");
        aerial.checkpoint(new GameplayTerrainBinding.Position(.5,67,-.25,40,2,false,true,1.25f));
        var resumedFall=GameplayTerrainBinding.open(world,patchFile,true,true,false,true);check(resumedFall.resume().falling()&&!resumedFall.resume().flying()&&resumedFall.resume().fallDistance()==1.25f,"midfall save replaces stale flying tag and retains existing fall distance");
        reject(()->GameplayTerrainBinding.open(world,patchFile,true,true,false),"walking profile cannot load a falling checkpoint");
        aerial.checkpoint(new GameplayTerrainBinding.Position(.5,68,-.25,40,2,false,false,0,true));
        var resumedGlide=GameplayTerrainBinding.open(world,patchFile,true,true,false,true);
        check(resumedGlide.resume().gliding()&&!resumedGlide.resume().flying()&&!resumedGlide.resume().falling(),"glide checkpoint has distinct vanilla state");
        reject(()->GameplayTerrainBinding.open(world,patchFile,true,true,false),"walking profile cannot load gliding checkpoint");
        invalid(()->new GameplayTerrainBinding.Position(.5,68,-.25,40,2,true,false,0,true),"gliding and Creative flight conflict");
        invalid(()->new GameplayTerrainBinding.Position(.5,68,-.25,40,2,false,true,1,true),"gliding and falling conflict");
        aerial.checkpoint(new GameplayTerrainBinding.Position(.5,64,-.25,40,2));check(!GameplayTerrainBinding.open(world,patchFile,true).resume().flying(),"landed checkpoint remains compatible with previous walking profile");
        var longFall=new GameplayTerrainBinding.Position(.5,67,-.25,40,2,false,true,188.5f);
        reject(()->aerial.checkpoint(longFall),"Local flight still limits fall distance");
        invalid(()->new GameplayTerrainBinding.Position(.5,67,-.25,40,2,false,true,384.01f),"Fall distance cannot exceed the entire overworld height");
        var expanded=GameplayTerrainBinding.open(world,patchFile,true,true,true,true);
        expanded.checkpoint(longFall);
        check(GameplayTerrainBinding.open(world,patchFile,true,true,true,true).resume().equals(longFall),"Explore roundtrips a long fall without clearing damage");
        expanded.checkpoint(new GameplayTerrainBinding.Position(.5,316,-.25,40,2,true));
        reject(()->expanded.checkpoint(new GameplayTerrainBinding.Position(.5,316.1,-.25,40,2,true)),"Explore flight ceiling leaves headroom");
        expanded.checkpoint(new GameplayTerrainBinding.Position(.5,64,-.25,40,2));
        var changed=patch();changed.getAsJsonObject("center").addProperty("z",51);for(var point:changed.getAsJsonArray("points"))point.getAsJsonObject().addProperty("z",51);
        Path other=root.resolve("changed.json");Files.writeString(other,changed.toString());reject(()->GameplayTerrainBinding.open(world,other,true),"new capture cannot silently move established origin");
        var marker=JsonParser.parseString(Files.readString(world.directory().resolve("minecome-terrain/binding.json"))).getAsJsonObject();marker.addProperty("world_id","foreign");Files.writeString(world.directory().resolve("minecome-terrain/binding.json"),marker.toString());
        reject(()->GameplayTerrainBinding.open(world,patchFile,true),"foreign saved binding refused");
        System.out.println("GameplayMovementTests: "+checks+" checks passed; no games");
    }
    /** Called by Test-GameplayExchange.ps1 with a second, empty live mapping. */
    public static void mappedWriter(Path evidence,String run,boolean walk)throws Exception{
        var directory=Files.createDirectory(evidence.resolve(walk?"walking":"handoff"));
        var worker=new GameplayMotionFiles(evidence.getParent().getParent().getParent(),directory,null,run);
        var row=new JsonObject();row.addProperty("run",run);
        worker.ready(row);
        // Deterministic burst before the writer starts. The single next
        // commit must contain the newer observation and the earlier wake.
        row.addProperty("seq",1);worker.pose(row,!walk);
        row.addProperty("seq",2);worker.pose(row,false,true);
        worker.start();
        long deadline=System.nanoTime()+3_000_000_000L;
        while(!worker.finished()&&!Files.exists(directory.resolve("gameplay-movement-ready.json"))&&System.nanoTime()<deadline)
            Thread.sleep(1);
        worker.close(null);
        while(!worker.finished()&&System.nanoTime()<deadline)Thread.sleep(1);
        check(worker.finished()&&worker.failure()==null&&worker.writes()==1,"coalesced pose: "+worker.failure());
        check(worker.strideWakes()==(walk?1:0),"only the non-first motion sends a walk hint");
        check(Files.readString(directory.resolve("gameplay-pose.json")).equals(row.toString()),"archive equals committed pending pose");
    }
    private static void cameraGap(long now){
        long tick=50_000_000L,lease=GameplayMovementKeys.LEASE_NS;
        for(int code:new int[]{'W','S','A','D',0x20,0x10}){
            boolean flying=code<65;
            for(String stop:new String[]{"current","up","focus","inventory","closed","expired","regressed","mount","flight"}){
                var keys=new GameplayMovementKeys(true);
                keys.authority(now,true);check(keys.event(1,code,now,true),"accepted held level");
                keys.tick(now);check(keys.down(code,now),"held before camera interruption");
                keys.pauseView(now+tick,flying);
                check(keys.neutral(now+tick)&&!keys.down(code,now+tick),"no output on stale view");
                long at=now+2*tick;
                keys.authority(at,true);keys.pauseView(at,flying);
                switch(stop){
                    case "up" -> keys.event(2,code,at,true);
                    case "focus" -> keys.forgetPhysicalState();
                    case "inventory" -> keys.authority(at,false);
                    case "closed" -> keys.close();
                    case "expired" -> at=now+lease;
                    case "regressed" -> at=now+tick-1;
                }
                keys.authority(at,true);
                int resumed=keys.resumeView(at,!stop.equals("mount"),flying!=stop.equals("flight"));
                keys.tick(at);
                boolean allowed=stop.equals("current");
                check(GameplayMovementKeys.resumed(resumed,code)==allowed&&keys.down(code,at)==allowed,
                        "view lease "+code+" "+stop);
                check(keys.resumeView(at,true,flying)==0,"camera hold consumed only once");
            }
        }
        for(boolean flying:new boolean[]{true,false}){
            var keys=new GameplayMovementKeys(true);keys.authority(now,true);
            keys.event(1,'W',now,true);keys.tick(now);
            keys.event(1,0x20,now,true);keys.event(2,0x20,now,true);
            keys.event(1,'A',now,true);keys.pauseView(now+1,flying);
            keys.event(2,'W',now+2,true);
            keys.tick(now+3);
            check(keys.resumeView(now+3,true,flying)==0&&keys.neutral(now+3),"unseen and released edges are never replayed");
        }
        var jump=new GameplayMovementKeys(true);jump.authority(now,true);
        jump.event(1,0x20,now,true);jump.tick(now);jump.pauseView(now+1,false);
        check(jump.resumeView(now+2,true,false)==0&&!jump.down(0x20,now+2),"no jump press from camera recovery on foot");
    }

    private static void tap(GameplayMovementKeys keys,int key,long now){
        check(keys.event(1,key,now,true),"tap admitted");
        keys.event(2,key,now,true);
    }
    private static void pairedDirections(long now){
        for(String pair:new String[]{"WS","SW","AD","DA"}){
            int a=pair.charAt(0),b=pair.charAt(1);
            var keys=new GameplayMovementKeys(true);keys.authority(now,true);
            tap(keys,a,now);tap(keys,b,now);keys.tick(now);
            check(keys.down(a,now)&&!keys.down(b,now),"first released direction "+pair);
            keys.tick(now);
            check(keys.down(b,now)&&!keys.down(a,now),"immediate reversal "+pair);
            keys.tick(now);check(keys.neutral(now),"no stale reversal "+pair);
            keys.event(1,a,now,true);keys.event(1,b,now,true);keys.tick(now);
            check(keys.down(a,now)&&keys.down(b,now),"held opposing directions still cancel");
            keys.event(2,a,now,true);keys.tick(now);
            check(!keys.down(a,now)&&keys.down(b,now),"one key still physically held");
            keys.event(2,b,now,true);keys.tick(now);
            tap(keys,a,now);tap(keys,b,now);tap(keys,a,now);
            keys.tick(now);check(keys.down(b,now)&&!keys.down(a,now),"newest pair, first");
            keys.tick(now);check(keys.down(a,now)&&!keys.down(b,now),"newest pair, last");
            keys.tick(now);check(keys.neutral(now),"rapid reversals stay bounded");
            tap(keys,a,now);tap(keys,b,now);keys.tick(now);
            keys.authority(now,false);keys.authority(now,true);keys.tick(now);
            check(keys.neutral(now),"inventory clears the second direction");
            tap(keys,a,now);tap(keys,b,now);keys.tick(now+GameplayMovementKeys.LEASE_NS);
            check(keys.neutral(now+GameplayMovementKeys.LEASE_NS),"lease clears both directions");
        }
        var diagonal=new GameplayMovementKeys(true);diagonal.authority(now,true);
        for(int k:new int[]{'W','D','S','A'})tap(diagonal,k,now);
        diagonal.tick(now);check(diagonal.down('W',now)&&diagonal.down('D',now)&&!diagonal.down('S',now)&&!diagonal.down('A',now),"two independent axes");
        diagonal.tick(now);check(diagonal.down('S',now)&&diagonal.down('A',now)&&!diagonal.down('W',now)&&!diagonal.down('D',now),"diagonal reversal");
    }
    private static void glideRelay(GroundSurface surface,GroundSurface other){
        var relay=new GameplayGlideRelay();
        var owner=new Object();
        var complete=new GameplayCameraCollision.Snapshot(4,true,"");
        var changed=new GameplayCameraCollision.Snapshot(5,true,"");
        long t=500_000_000L;
        var origin=new GameplayBoundary.Motion(0,69,0,0,0,0,false);
        var moved=new GameplayBoundary.Motion(.28,68.96,1.6,0,0,0,false);
        var landing=new GameplayBoundary.Motion(.28,68.96,1.6,0,0,0,true);
        check(!relay.accepts(t,owner,surface,origin,.4F),"no accepted glide without a live predecessor");
        relay.published(true,false,t,owner,surface,origin,.4F,0,complete);
        check(relay.accepts(t+42_000_000L,owner,surface,moved,.4F),"confirmed boosted step can lead the server endpoint");
        check(!relay.accepts(t+50_000_000L,owner,surface,origin,.4F),"stationary glide is not another step");
        check(!relay.accepts(t+50_000_000L,owner,surface,landing,.4F),"no early landing");
        check(!relay.accepts(t+50_000_000L,owner,surface,moved,1.62F),"no early standing eye");
        check(!relay.accepts(t+50_000_000L,new Object(),surface,moved,.4F)&&
                !relay.accepts(t+50_000_000L,owner,other,moved,.4F),"glide cannot cross player or terrain replacement");
        check(!relay.accepts(t+5_000_000L,owner,surface,moved,.4F)&&
                !relay.accepts(t+126_000_000L,owner,surface,moved,.4F),"no clustered or stale early packets");
        check(!relay.accepts(t+20_000_000L,owner,surface,new GameplayBoundary.Motion(0,69,3,0,0,0,false),.4F),
                "accepted packet cannot spend unearned movement time");
        check(!relay.accepts(t+80_000_000L,owner,surface,new GameplayBoundary.Motion(0,74,0,0,0,0,false),.4F),
                "no packet outside the flight speed limit");
        check(relay.matchesView(0,complete)&&!relay.matchesView(0,changed)&&!relay.matchesView(1,complete),
                "changed perspective or collision belongs to the regular tick");
        t+=50_000_000L;
        relay.published(true,true,t,owner,surface,moved,.4F,0,complete);
        check(!relay.repeated(t+1,owner,surface,moved,.4F,1,complete)&&
                !relay.repeated(t+1,owner,surface,moved,.4F,0,changed)&&
                !relay.repeated(t+1,owner,surface,origin,.4F,0,complete),"do not hide a changed camera or feet");
        check(relay.repeated(t+2,owner,surface,moved,.4F,0,complete)&&
                !relay.repeated(t+3,owner,surface,moved,.4F,0,complete),"one exact tick echo only");
        relay.published(true,true,t,owner,surface,moved,.4F,0,complete);
        check(!relay.repeated(t+65_000_000L,owner,surface,moved,.4F,0,complete),"ordinary tick renews a delayed position");
        relay.published(false,false,t,owner,surface,moved,.4F,0,complete);
        check(!relay.matchesView(0,complete),"leaving a glide retires the early position");
        relay.published(true,false,t,owner,surface,moved,.4F,0,new GameplayCameraCollision.Snapshot(4,false,""));
        check(!relay.matchesView(0,complete),"partial collision cannot authorize an early glide");
    }
    private static void slopeRelay()throws Exception{
        var json=patch();
        for(var point:json.getAsJsonArray("points")){
            var p=point.getAsJsonObject();
            p.addProperty("z",50+(p.get("x").getAsDouble()-100)*.0625);
        }
        var slope=GroundPatch.parse(json.toString().getBytes(StandardCharsets.UTF_8),true);
        var lower=new GameplayBoundary.Motion(.6,64.03125,0,0,0,0,true);
        var upper=new GameplayBoundary.Motion(.8,64.09375,0,0,0,0,true);
        var up=new GameplayWalkRelay.Permit(10,slope,lower);
        var down=new GameplayWalkRelay.Permit(10,slope,upper);
        check(up.admits(11,slope,lower,upper)&&down.admits(11,slope,upper,lower),"shallow captured contact in both directions");
        for(var invalid:new GameplayBoundary.Motion[]{
                new GameplayBoundary.Motion(.8,64.09375,0,0,0,0,false),
                new GameplayBoundary.Motion(.8,64.1,0,0,0,0,true),
                new GameplayBoundary.Motion(.65,64.09375,0,0,0,0,true),
                new GameplayBoundary.Motion(.8,64.15625,0,0,0,0,true)})
            check(!up.admits(11,slope,lower,invalid),"airborne or unsupported elevation refused");
        var off=new GameplayBoundary.Motion(.6,64.04,0,0,0,0,true);
        check(!new GameplayWalkRelay.Permit(10,slope,off).admits(11,slope,off,upper),"source must have the expected support");
        var owner=new Object();var shape=new GameplayCameraCollision.Snapshot(2,true,"");
        var relay=new GameplayWalkRelay();
        var sent=new GameplayWalkRelay.Sent(10,owner,slope,upper,1.62F,0,shape,false,true);
        relay.forwarded(sent);
        check(!relay.repeated(true,100,owner,slope,lower,1.62F,0,shape),"a changed hill endpoint still publishes");
        relay.forwarded(sent);
        check(relay.repeated(true,14_000_010,owner,slope,upper,1.62F,0,shape),"a matching hill endpoint can coalesce");
        var proof=new JsonObject();relay.evidence(proof);
        check(proof.get("server_slope_publications").getAsLong()==2&&proof.get("server_slope_matches").getAsLong()==1&&
                proof.get("server_slope_mean_lead_ms").getAsDouble()==14,"only matched early elevations contribute to timing");
        var edge=new GameplayBoundary.Motion(.6,64.09375,0,-.2,-.0784,0,false);
        var landing=new GameplayBoundary.Motion(.4,64.03125,0,-.2,0,0,true);
        check(!down.admits(11,slope,upper,edge)&&down.terrainStep(11,slope,upper,edge,.60),"carry an actual step over a low lip");
        var airborne=new GameplayWalkRelay.Permit(11,slope,edge);
        check(airborne.terrainStep(12,slope,edge,landing,.60),"short fall ends at actual contact");
        var flagged=new GameplayBoundary.Motion(.6,64.09375,0,-.2,-.0784,0,true);
        var delayed=new GameplayWalkRelay.Permit(11,slope,flagged);
        var drop=new GameplayBoundary.Motion(.4,64.046875,0,-.2,-.155,0,false);
        check(delayed.terrainStep(12,slope,edge,drop,.60)&&delayed.terrainStep(12,slope,flagged,landing,.60),
                "ground flag can trail the feet over the edge");
        check(airborne.terrainStep(12,slope,flagged,landing,.60),"end tick can relabel the same falling feet");
        check(!delayed.terrainStep(12,slope,lower,drop,.60),"different previous feet");
        for(double vy:new double[]{.42,-.5,Double.NaN}){
            var moving=new GameplayBoundary.Motion(.6,64.09375,0,-.2,vy,0,true);
            check(!delayed.terrainStep(12,slope,moving,drop,.60)&&
                  !new GameplayWalkRelay.Permit(11,slope,moving).terrainStep(12,slope,edge,drop,.60),
                    "a ground flag cannot authorize a jump or a deep fall");
        }
        var high=new GameplayBoundary.Motion(.6,64.2,0,0,0,0,true);
        check(!new GameplayWalkRelay.Permit(11,slope,high).terrainStep(12,slope,high,landing,.60),
                "a grounded origin beyond the server support tolerance cannot borrow the falling envelope");
        check(!airborne.terrainStep(11,slope,upper,landing,.60)&&!airborne.terrainStep(75_000_012L,slope,edge,landing,.60),
                "late or unmatched edge permit");
        for(var invalid:new GameplayBoundary.Motion[]{
            new GameplayBoundary.Motion(.6,64.12,0,0,0,0,false),
            new GameplayBoundary.Motion(.6,64.02,0,0,0,0,false),
            new GameplayBoundary.Motion(.6,64.06,0,0,0,0,true),
            new GameplayBoundary.Motion(.1,64.03125,0,0,0,0,true)})
            check(!down.terrainStep(12,slope,upper,invalid,.60),"ascent, penetration, unsupported landing or overspeed");
        for(double vy:new double[]{.42,-.5}){
            var jumping=new GameplayBoundary.Motion(.6,64.09375,0,0,vy,0,false);
            check(!new GameplayWalkRelay.Permit(11,slope,jumping).terrainStep(12,slope,jumping,landing,.60),"jump or extended fall");
        }
        for(var point:json.getAsJsonArray("points")){
            var p=point.getAsJsonObject();
            p.addProperty("z",50+(p.get("x").getAsDouble()-100)*.375);
        }
        var tall=GroundPatch.parse(json.toString().getBytes(StandardCharsets.UTF_8),true);
        var foot=new GameplayBoundary.Motion(.6,64.1875,0,.20,-.0784,0,true);
        var top=new GameplayBoundary.Motion(.8,64.5625,0,.20,0,0,true);
        check(GameplayWalkRelay.supportedRise(tall,foot,top,.60),"tall terrain step has two confirmed supports");
        var ascent=new GameplayWalkRelay.Permit(10,tall,foot);
        var wrongGround=new GameplayBoundary.Motion(.6,64.1875,0,.20,0,0,false);
        check(ascent.terrainStep(11,tall,foot,top,.60)&&!ascent.terrainStep(11,tall,foot,top,.35)&&
                !ascent.terrainStep(11,tall,wrongGround,top,.60)&&!ascent.terrainStep(11,slope,foot,top,.60)&&
                !ascent.terrainStep(75_000_011L,tall,foot,top,.60),"early tall step needs a fresh matching server origin");
        check(ascent.publishedRise(120_000_010L,tall,tall,top,.60,null)&&
                !ascent.publishedRise(120_000_011L,tall,tall,top,.60,null)&&!ascent.publishedRise(10,tall,tall,top,.60,null),
                "a published step must follow within the interpolation window");
        check(!GameplayWalkRelay.supportedRise(tall,foot,top,.35)&&!GameplayWalkRelay.supportedRise(tall,foot,top,Double.NaN)&&
                !GameplayWalkRelay.supportedRise(tall,off,top,.60)&&!GameplayWalkRelay.supportedRise(slope,lower,upper,.60)&&
                !GameplayWalkRelay.supportedRise(tall,top,foot,.60),"require appropriate height, direction and origin");
        for(var bad:new GameplayBoundary.Motion[]{
                new GameplayBoundary.Motion(.8,64.5625,0,.20,0,0,false),
                new GameplayBoundary.Motion(.8,64.5625,0,.20,.42,0,true),
                new GameplayBoundary.Motion(.8,64.5625,0,.20,-.4,0,true),
                new GameplayBoundary.Motion(.8,64.6075,0,.20,0,0,true),
                new GameplayBoundary.Motion(1,64.5625,0,.20,0,0,true)})
            check(!GameplayWalkRelay.supportedRise(tall,foot,bad,.60)&&!ascent.terrainStep(12,tall,foot,bad,.60),"airborne, jump, fall, unsupported, or two moves");
        // Ground contact can carry unchanged over the last 3.6 mm of a
        // descent before a 33.5 cm rise. Only the exact prior support may
        // carry cadence. The early publication gate still needs both ends.
        for(var point:json.getAsJsonArray("points")){
            var p=point.getAsJsonObject();
            p.addProperty("z",50-(p.get("x").getAsDouble()-100)*.0036+(200-p.get("y").getAsDouble())*.339);
        }
        var seam=GroundPatch.parse(json.toString().getBytes(StandardCharsets.UTF_8),true);
        double y=seam.groundForFeet(.17,.57,.3);
        var contact=new GameplayBoundary.Motion(.17,y,.57,.195,0,.092,true);
        var over=new GameplayBoundary.Motion(.365,y,.662,.195,0,.092,true);
        var landed=new GameplayBoundary.Motion(.56,seam.groundForFeet(.56,.754,.3),.754,.195,0,.092,true);
        var across=new GameplayWalkRelay.Permit(10,seam,over);
        check(!across.terrainStep(12,seam,over,landed,.60)&&!across.publishedRise(12,seam,seam,landed,.60,null)&&
                across.publishedRise(12,seam,seam,landed,.60,contact),"one measured approach can preserve a step over a tiny seam");
        for(var bad:new GameplayBoundary.Motion[]{
                new GameplayBoundary.Motion(.17,y,.57,.195,0,.092,false),
                new GameplayBoundary.Motion(.17,y,.57,.195,.32,.092,true),
                new GameplayBoundary.Motion(.17,y-.001,.57,.195,0,.092,true),
                new GameplayBoundary.Motion(.17,y,.69,.195,0,.092,true),over})
            check(!across.publishedRise(12,seam,seam,landed,.60,bad),"no missing, turned, raised or airborne contact");
        var lip=new GameplayWalkRelay.Sent(11,owner,slope,edge,1.62F,0,shape,false,true);
        relay.forwarded(lip);
        check(relay.repeated(true,15_000_011L,owner,slope,edge,1.62F,0,shape),"one repeated falling tick");
        relay.forwarded(lip);
        check(!relay.repeated(true,18_000_011L,owner,slope,landing,1.62F,0,shape),"never suppress landing");
    }
    private static void walkRelay(GroundSurface surface,GroundSurface other,GameplayBoundary.Motion origin,GameplayBoundary.Motion moved){
        var r=new GameplayWalkRelay();
        long t=900_000_000L;
        r.open(t,surface,origin);var first=r.pending();
        check(first.admits(t+10,surface,origin,moved),"authorized level step");
        check(!first.admits(t-1,surface,origin,moved)&&!first.admits(t+75_000_001,surface,origin,moved),"expired or reversed permit");
        check(!first.admits(t,other,origin,moved)&&!first.admits(t,surface,moved,moved),"stale surface or movement");
        for(var bad:new GameplayBoundary.Motion[]{
            new GameplayBoundary.Motion(.15,64.125,0,0,0,0,true),
            new GameplayBoundary.Motion(.15,64,0,0,0,0,false),
            new GameplayBoundary.Motion(.5,64,0,0,0,0,true),origin})
            check(!first.admits(t,surface,origin,bad),"height change, air, teleport or stationary");
        r.cancel();check(!r.claim(first)&&!r.claim(null),"canceled input cannot race a publication");
        r.open(t,surface,origin);var second=r.pending();r.open(t,surface,origin);var third=r.pending();
        check(!r.claim(second)&&r.claim(third)&&!r.claim(third),"one packet per client tick, even with identical values");
        var owner=new Object();var shape=new GameplayCameraCollision.Snapshot(1,true,"");
        var unavailable=new GameplayCameraCollision.Snapshot(2,false,"");
        var revised=new GameplayCameraCollision.Snapshot(3,true,"");
        var changed=new GameplayCameraCollision.Snapshot(1,true,"000000000000001000100010");
        check(!r.available(t,shape),"no early camera from an uninitialized world");
        r.published(unavailable);
        check(!r.available(t,unavailable),"incomplete geometry");
        r.published(shape);
        check(r.available(t,shape)&&!r.available(t,changed)&&!r.available(t,revised),"only previously complete camera shapes");
        var sent=new GameplayWalkRelay.Sent(t,owner,surface,moved,1.62F,0,shape,false,false);
        r.forwarded(sent);
        check(!r.available(t+40_000_000L,shape),"at most one follow-up per server interval");
        check(r.repeated(true,t+7_000_000L,owner,surface,moved,1.62F,0,shape),"identical same-tick sample");
        check(!r.repeated(true,t+57_000_000L,owner,surface,moved,1.62F,0,shape),"stationary heartbeat renewed");
        check(!r.available(t+12_000_000L,shape)&&r.available(t+25_000_000L,shape),"reject bunched packets");
        for(int i=0;i<11;i++){
            r.forwarded(sent);
            check(!r.repeated(i!=0,i==1?t-1:i==2?t+60_000_000L:t,i==3?new Object():owner,i==4?other:surface,
                i==5?origin:i==6?new GameplayBoundary.Motion(moved.x(),moved.y(),moved.z(),0,0,0,false):moved,
                i==7?1.28F:1.62F,i==8?1:0,i==9?changed:i==10?revised:shape),"changed end sample must publish "+i);
            check(!r.repeated(true,t,owner,surface,moved,1.62F,0,shape),"mismatch consumed the only comparison "+i);
        }
        var evidence=new JsonObject();r.evidence(evidence);
        check(evidence.get("server_walk_matches").getAsLong()==1&&evidence.get("server_walk_mean_lead_ms").getAsDouble()==7,
                "lead time measured only for matching accepted movement");
    }
    private static void motionFiles(Path root,GameplayTerrainBinding binding)throws Exception{
        Path out=Files.createDirectories(root.resolve("runtime/evidence/motion"));
        Path pose=out.resolve("gameplay-pose.json"),ready=out.resolve("gameplay-movement-ready.json");
        var first=new GameplayMotionFiles.Pending("stride",true);
        var ordinary=new GameplayMotionFiles.Pending("tick",false);
        var continuing=new GameplayMotionFiles.Pending("accepted",false,true);
        check(first.wake()&&!first.walking(),"first step uses the high-priority signal");
        check(!ordinary.wake()&&!ordinary.walking(),"no wake for a regular tick");
        check(continuing.walking()&&!continuing.wake(),"a continuing stride uses only its optional signal");
        check(new GameplayMotionFiles.Pending("both",true,true).wake()&&
                !new GameplayMotionFiles.Pending("both",true,true).walking(),"first-step signal takes priority");
        var combined=GameplayMotionFiles.Pending.combine(first,continuing);
        check(combined.wake()&&!combined.walking()&&combined.value().equals("accepted"),
                "a continuing stride cannot cancel an uncommitted first wake");
        check(!GameplayMotionFiles.Pending.combine(continuing,ordinary).walking(),
                "a later stationary pose does not inherit the optional stride wake");
        check(GameplayMotionFiles.Pending.combine(continuing,null)==continuing,"a retry retains its original hint");
        var overlap=GameplayMotionFiles.Pending.combine(first,ordinary);
        check(overlap.wake()&&overlap.value().equals("tick"),"coalescing keeps the wake and only the new position");
        check(GameplayMotionFiles.Pending.combine(ordinary,first)==first,"a first step replaces an idle update");
        check(GameplayMotionFiles.Pending.combine(overlap,null)==overlap,"failed commit retries identical data");
        check(GameplayMotionFiles.Pending.combine(null,ordinary)==ordinary,"a committed wake does not carry to a new tick");
        var worker=new GameplayMotionFiles(root,out,binding,"a".repeat(32));
        var sample=new JsonObject();sample.addProperty("ready",true);
        String signal=sample.toString();
        worker.start();
        try{
            worker.ready(sample);
            // Measure end-to-end file visibility. Timing is diagnostic only, independent of test success.
            long[] delays=new long[80];
            long start=System.nanoTime();
            for(int i=0;i<delays.length;i++){
                long wait=start+i*50_000_000L-System.nanoTime();
                if(wait>0)Thread.sleep(java.time.Duration.ofNanos(wait));
                sample.addProperty("seq",i);
                String expected=sample.toString();
                long before=System.nanoTime();
                worker.pose(sample,i==7);
                while(!Files.exists(pose)||!Files.readString(pose).equals(expected)){
                    if(worker.failure()!=null||System.nanoTime()-before>2_000_000_000L)
                        throw new AssertionError("Missing pose "+i+" "+worker.failure());
                    java.util.concurrent.locks.LockSupport.parkNanos(250_000L);
                }
                delays[i]=System.nanoTime()-before;
            }
            java.util.Arrays.sort(delays);
            System.out.printf("Pose visibility in microseconds (80 samples at 20 Hz) p50=%d p95=%d%n",delays[39]/1000,delays[75]/1000);
            for(int i=0;i<256;i++){
                sample.addProperty("seq",delays.length+i);
                worker.pose(sample,i==7);
            }
        }finally{
            worker.close(null);
            long stop=System.nanoTime();
            while(!worker.finished()&&System.nanoTime()-stop<2_000_000_000L)Thread.sleep(1);
        }
        check(worker.finished()&&worker.failure()==null,"motion worker terminates cleanly");
        check(worker.writes()>=81&&worker.writes()<=336,"bounded burst drained on close");
        check(Files.readString(ready).equals(signal),"ready bytes preserved independently of later samples");
        check(Files.readString(pose).equals(sample.toString()),"last accepted pose visible");
        check(!Files.exists(out.resolve("gameplay-pose.json.tmp")),"atomic replacement completed");
        reject(()->new GameplayMotionFiles(root,out,binding,"a".repeat(32)),"no motion file reuse");
    }
    private static JsonObject patch(){
        var p=new JsonObject();p.addProperty("schema",1);p.addProperty("run","0123456789abcdef0123456789abcdef");p.addProperty("grid_size",9);p.addProperty("spacing",1);p.addProperty("walking_area","wide");
        var c=new JsonObject();c.addProperty("x",100);c.addProperty("y",200);c.addProperty("z",50);p.add("center",c);var provenance=new JsonObject();provenance.addProperty("kind","standalone_fixture");p.add("provenance",provenance);var points=new JsonArray();
        for(int row=0;row<9;row++)for(int col=0;col<9;col++){var q=new JsonObject();q.addProperty("index",row*9+col+1);q.addProperty("x",100+col-4);q.addProperty("y",200+row-4);q.addProperty("z",50);q.addProperty("nx",0);q.addProperty("ny",0);q.addProperty("nz",1);points.add(q);}p.add("points",points);return p;
    }
}

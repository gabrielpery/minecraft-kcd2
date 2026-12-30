package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayCombatProtocol.Point;
import dev.minecome.gameplay.GameplayProjectileProtocol.Request;
import dev.minecome.gameplay.GameplayProjectileProtocol.Reply;
import java.util.List;

final class GameplayProjectileDispatchTests {
    private static int checks;
    private static final Point ORIGIN=new Point(123.5,97.5,70);
    private static final Point END=new Point(126.5,97.5,70);
    private static final String A="1".repeat(32),B="2".repeat(32),C="3".repeat(32);
    private static final String D="4".repeat(32),E="5".repeat(32);

    private static void check(boolean condition,String why){
        checks++;
        if(!condition)throw new AssertionError(why);
    }
    private static void reject(Runnable action){
        checks++;
        try{action.run();throw new AssertionError("Invalid projectile transaction accepted");}
        catch(IllegalStateException expected){}
    }
    private static Request trace(String id){return new Request(0,0,"trace",id,1,ORIGIN,END,0,0);}
    private static Request impact(String id,int token){return new Request(0,0,"impact",id,1,ORIGIN,END,token,5);}
    private static Reply receipt(Request q,String result,int token,Point at){
        return new Reply(q.seq(),q.utc()+1,q.utc(),q.operation(),q.projectile(),q.segment(),result,"",
                token,at,new Point(0,0,0),null,null,null);
    }
    private static void verifyWake(){
        String run=java.util.UUID.randomUUID().toString().replace("-","");
        try(var disabled=new dev.minecome.hud.GameplayHostWake(run,false);
            var sender=new dev.minecome.hud.GameplayHostWake(run,true)){
            check(!sender.signal()&&sender.sent()==0,"Absent host is optional and is never created by the guest");
            if(!com.sun.jna.Platform.isWindows())return;
            var api=com.sun.jna.platform.win32.Kernel32.INSTANCE;
            var event=api.CreateEvent(null,false,false,"Local\\MineComeFirstStride_"+run);
            check(event!=null,"Create fixture host hint");
            try{
                check(!disabled.signal()&&api.WaitForSingleObject(event,0)==258,"Standalone stays silent");
                check(sender.signal()&&sender.sent()==1&&api.WaitForSingleObject(event,0)==0,"Retry after host starts");
                check(api.WaitForSingleObject(event,0)==258,"Wake is auto-reset");
                sender.close();
                check(!sender.signal()&&sender.sent()==1&&api.WaitForSingleObject(event,0)==258,"Closed worker stays closed");
            }finally{api.CloseHandle(event);}
        }
    }
    private static void launchWakes(){
        var g=new GameplayProjectileDispatch();
        var far=new Point(128,97.5,70);
        g.offer(new Request(0,0,"trace",A,1,ORIGIN,far,0,0,"glide",new Point(1.5,0,0)),0);
        var powered=g.next(100,1);
        var contact=receipt(powered,"actor",7,far);
        g.deliver(powered,contact,101);
        check(g.poll(A,"trace",102)==contact&&g.permits(A,1,7),"Glide ray allows a matching direct hit");
        reject(()->g.offer(new Request(0,0,"impact",A,1,ORIGIN,far,7,5),2));
        g.offer(new Request(0,0,"impact",A,1,ORIGIN,far,7,5,"glide",null),2);
        check(g.next(102,3).direct()&&!g.permits(A,1,7),"Only the granted flight can consume a boosted impact");
        var d=new GameplayProjectileDispatch();
        d.offer(trace(A),0);
        check(d.poll(A,"trace",100)==null,"Launch can miss before the worker numbers it");
        var shot=d.next(100,1);
        check(!d.launchPending(shot),"A missed poll alone cannot resume a launch");
        var reply=receipt(shot,"actor",7,END);
        d.deliver(shot,reply,101);
        var copy=new Request(shot.seq(),shot.utc(),"trace",A,1,ORIGIN,END,0,0);
        check(copy.equals(shot)&&!d.launchPending(copy),"An equal request is not the issued request");
        check(d.launchPending(shot)&&d.launchPending(shot)&&!d.permits(A,1,7),
                "A wake and its recheck leave the actor decision for vanilla");
        check(d.poll(A,"trace",102)==reply&&!d.launchPending(shot)&&d.permits(A,1,7),
                "Regular consumption before the posted wake wins exactly once");
        d.offer(impact(A,7),2);
        var hit=d.next(103,3);
        d.poll(A,"impact",103);
        d.deliver(hit,receipt(hit,"damaged",7,END),104);
        check(!d.launchPending(hit)&&!d.launchPending(shot),"An impact cannot revive the launch");
        d.poll(A,"impact",105);

        d.offer(trace(A),4);
        var replacement=d.next(106,5);
        d.poll(A,"trace",106);
        d.deliver(replacement,receipt(replacement,"clear",0,END),107);
        check(d.launchPending(replacement)&&!d.launchPending(shot),"A reused UUID cannot satisfy a stale wake");
        d.reset(false);
        check(!d.launchPending(replacement),"Respawn clears an already scheduled wake");
        d.offer(trace(B),6);
        var rejected=d.next(108,7);
        d.poll(B,"trace",108);
        d.deliver(rejected,receipt(rejected,"rejected",0,END),109);
        check(!d.launchPending(rejected)&&d.poll(B,"trace",109).result().equals("rejected"),
                "A refused launch stays on the normal rejection path");
        d.offer(trace(C),8);
        var late=d.next(110,9);
        d.poll(C,"trace",110);
        d.deliver(late,receipt(late,"scenery",0,END),111);
        check(d.launchPending(late),"A verified scenery contact can wake a missed launch");
        reject(()->d.poll(C,"trace",412));
        d.removed(C);
        check(!d.launchPending(late),"Removal cancels a delayed wake without renewing freshness");
    }
    private static void piercingLaunch(){
        var d=new GameplayProjectileDispatch();
        d.offer(new Request(0,0,"trace",A,1,ORIGIN,END,0,0,"pierce1",null),0);
        var q=d.next(100,1);
        var one=new GameplayPiercingProtocol.Contact(
                new GameplayCombatProtocol.Actor(1,124,97.5,69,.6f,1.8f,20,20,true),new Point(124,97.5,70));
        var two=new GameplayPiercingProtocol.Contact(
                new GameplayCombatProtocol.Actor(2,125,97.5,69,.6f,1.8f,20,20,true),new Point(125,97.5,70));
        var reply=new Reply(q.seq(),101,100,"trace",A,1,"clear","",0,END,new Point(0,0,0),null,null,null,
                new GameplayPiercingProtocol.Batch(List.of(one,two),List.of()));
        check(d.poll(A,"trace",100)==null,"The first ordinary arrow tick missed its Piercing reply");
        reject(()->d.deliver(q,receipt(q,"clear",0,END),101));
        check(!d.launchPending(q),"An unverified Piercing reply cannot wake the server");
        d.deliver(q,reply,101);
        check(d.launchPending(q)&&!d.permitsPiercing(A,1,0,1),"An early wake cannot apply Piercing damage");
        check(d.poll(A,"trace",102)==reply&&!d.launchPending(q),"Exactly one tick consumes the Piercing trace");
        check(d.permitsPiercing(A,1,0,1)&&d.permitsPiercing(A,1,1,2)&&!d.permits(A,1,1)&&!d.permitsPiercing(A,1,0,2),
                "A resumed Piercing sweep retains its two distinct, ordered grants");
        var other=new GameplayProjectileDispatch();
        other.offer(new Request(0,0,"trace",B,1,ORIGIN,END,0,0,"throw",null),0);
        var item=other.next(100,1);other.poll(B,"trace",100);
        other.deliver(item,receipt(item,"clear",0,END),101);
        check(!other.launchPending(item),"A thrown item cannot use the arrow launch wake");
    }
    private static void traceTiming(){
        var clock=new java.util.concurrent.atomic.AtomicLong();
        var queue=new GameplayProjectileDispatch(clock::get);
        for(int i=1;i<=51;i++){
            var id=String.format(java.util.Locale.ROOT,"%032x",i);
            long start=1_000L*i;
            queue.offer(trace(id),start);
            clock.set(start+2);
            var plan=queue.next(200,start+2);
            if(i==50){
                clock.set(start+20);
                check(queue.poll(id,"trace",200)==null,"A pending shot cannot advance");
                clock.set(start+24);
                check(queue.poll(id,"trace",200)==null,"Keep the original poll across a second miss");
            }
            clock.set(start+27);
            queue.deliver(plan,receipt(plan,"clear",0,END),201);
            clock.set(start+40);
            check(queue.poll(id,"trace",202)!=null,"Deliver a timed trace");
        }
        queue.reset(true);
        var samples=queue.recentTraces();
        check(samples.size()==48&&samples.getFirst().seq()==4,"Keep only the last 48 verified traces after close");
        check(samples.get(46).equals(new GameplayProjectileDispatch.TraceTiming(50,String.format(java.util.Locale.ROOT,"%032x",50),1,2,2,20,27,40)),"Preserve earliest poll and wait ticks");
        check(samples.getLast().equals(new GameplayProjectileDispatch.TraceTiming(51,String.format(java.util.Locale.ROOT,"%032x",51),1,0,2,40,27,40)),"Measure a timely reply against the same offer");
    }
    private static List<Reply> clears(List<Request> batch){
        return batch.stream().map(q->receipt(q,"clear",0,q.to())).toList();
    }
    private static void wakeVolley(java.util.function.Consumer<GameplayProjectileDispatch> signal,String why){
        var d=new GameplayProjectileDispatch();
        d.offerVolley(trace(A),System.nanoTime());
        var ready=new java.util.concurrent.CountDownLatch(1);
        var task=new java.util.concurrent.FutureTask<Void>(()->{
            synchronized(d){
                ready.countDown();
                // Long budget in this test so a missed notification cannot
                // pass merely because a normal scheduling delay elapsed.
                d.awaitVolley(10_000_000_000L,0);
            }
            return null;
        });
        var worker=Thread.ofPlatform().daemon().name("volley-wake-test").start(task);
        try{
            check(ready.await(2,java.util.concurrent.TimeUnit.SECONDS),"Dispatch worker did not start");
            // Cannot acquire d until the worker enters wait and drops its lock.
            synchronized(d){
                check(!task.isDone()&&d.formingVolley(),"Incomplete volley did not wait");
                signal.accept(d);
            }
            task.get(2,java.util.concurrent.TimeUnit.SECONDS);
            check(!d.formingVolley(),why);
        }catch(Exception failure){throw new AssertionError(why,failure);}
        finally{worker.interrupt();}
    }
    private static void volleyWakes(){
        wakeVolley(d->{d.offerVolley(trace(B),System.nanoTime());d.offerVolley(trace(C),System.nanoTime());},"Full volley");
        wakeVolley(d->d.offer(trace(B),System.nanoTime()),"Single shot behind the group");
        wakeVolley(GameplayProjectileDispatch::wakeCombat,"Combat wake");
        wakeVolley(d->d.removed(A),"Removed projectile");
        wakeVolley(d->d.reset(false),"Respawn");
        wakeVolley(d->d.reset(true),"Shutdown");
        // No new timer after a late wake. Give the wrong segment a long
        // budget so using the launch deadline for flight is detectable.
        for(int segment=1;segment<=2;segment++){
            var d=new GameplayProjectileDispatch();
            d.offerVolley(new Request(0,0,"trace",A,segment,ORIGIN,END,0,0),System.nanoTime()-5_000_000L);
            boolean launch=segment==1;
            var task=new java.util.concurrent.FutureTask<Void>(()->{
                d.awaitVolley(launch?4_000_000L:10_000_000_000L,launch?10_000_000_000L:750_000L);
                return null;
            });
            var worker=Thread.ofPlatform().daemon().name("volley-deadline-test").start(task);
            try{task.get(2,java.util.concurrent.TimeUnit.SECONDS);}
            catch(Exception failure){throw new AssertionError("Wrong volley deadline",failure);}
            finally{worker.interrupt();}
            check(d.nextFlight(100,System.nanoTime()).size()==1,"A partial group must still issue");
        }
    }
    private static void volleyTiming(){
        var clock=new java.util.concurrent.atomic.AtomicLong();
        var d=new GameplayProjectileDispatch(clock::get);
        check(d.nextFlight(100,0).isEmpty()&&!d.formingVolley(),"No idle gather");
        d.offerVolley(trace(A),0);
        check(d.formingVolley(),"One eligible launch can still gather");
        d.offerVolley(trace(B),1);reject(()->d.offerVolley(trace(A),1));
        check(d.formingVolley(),"Two eligible launches can still gather");
        d.offerVolley(trace(C),2);
        check(!d.formingVolley(),"Three traces already fill a volley");
        clock.set(10);var batch=d.nextFlight(100,10);
        check(batch.size()==3&&batch.getFirst().seq()==1&&batch.getLast().seq()==3&&
                batch.stream().allMatch(q->q.utc()==100&&q.retired().isEmpty()),"Consecutive one-clock flight");
        check(batch==d.nextFlight(103,12)&&d.waitingFor(1)&&!d.waitingFor(2)&&!d.formingVolley(),"Immutable retry waits for the first sequence");
        var a=batch.get(0);var b=batch.get(1);var c=batch.get(2);
        var good=clears(batch);var actor=receipt(a,"actor",7,END);
        reject(()->d.next(101,11));
        reject(()->d.deliver(a,actor,101));
        reject(()->d.deliverFlight(batch,List.of(actor),101));
        reject(()->d.deliverFlight(List.of(a,c,b),good,101));
        reject(()->d.deliverFlight(batch,List.of(actor,good.get(2),good.get(1)),101));
        reject(()->d.deliverFlight(batch,List.of(actor,good.get(1),receipt(c,"actor",0,END)),101));
        reject(()->d.deliverFlight(batch,List.of(actor,good.get(1),receipt(c,"clear",0,new Point(135,97.5,70))),101));
        reject(()->d.deliverFlight(batch,good,402));
        clock.set(14);
        check(!d.retains(7)&&d.poll(B,"trace",101)==null&&d.waitingFor(1)&&d.pipelined()==0,
                "Bad final member cannot expose an earlier grant or ready sample");
        check(!d.launchPending(b),"An invalid volley cannot wake a waiting member");
        clock.set(26);d.deliverFlight(batch,good,101);
        check(!d.launchPending(a)&&d.launchPending(b)&&!d.launchPending(c),
                "Only the sibling polled before the atomic reply can resume");
        reject(()->d.deliverFlight(batch,good,101));
        clock.set(30);check(d.poll(B,"trace",102)==good.get(1)&&d.poll(B,"trace",102)==null,"Independent consumption");
        check(d.recentTraces().getFirst().equals(new GameplayProjectileDispatch.TraceTiming(2,B,1,1,9,13,25,29)),
                "Shared commit retains individual projectile ID, poll and offer clocks");
        check(d.poll(A,"trace",102)==good.getFirst()&&d.poll(C,"trace",102)==good.getLast()&&d.pipelined()==2,
                "Three verified clear traces pipeline before a game tick");
        for(var id:List.of(A,B))d.offerVolley(new Request(0,0,"trace",id,2,END,ORIGIN,0,0),32);
        d.wakeCombat();check(!d.formingVolley(),"A combat wake suppresses gathering");
        var pair=d.nextFlight(103,33);
        check(pair.size()==2&&pair.getFirst().seq()==4&&pair.getLast().seq()==5,"Two continuations share the next transaction");
        check(d.poll(A,"trace",103)==null,"Midflight trace is pending");
        d.deliverFlight(pair,clears(pair),104);
        check(!d.launchPending(pair.getFirst())&&!d.launchPending(b),"Neither a follow-up nor an old launch can wake");
    }
    private static void volleyBarriers(){
        var d=new GameplayProjectileDispatch();
        d.offerVolley(trace(A),0);d.offer(trace(B),0);
        d.offerVolley(trace(C),0);d.offerVolley(trace(D),0);
        d.offerVolley(new Request(0,0,"trace",E,1,ORIGIN,END,0,0,"pierce1",null),0);
        for(var ids:List.of(List.of(A),List.of(B),List.of(C,D),List.of(E))){
            check(!d.formingVolley(),"Do not wait across a queue barrier");
            var qs=d.nextFlight(100,1);
            check(qs.stream().map(Request::projectile).toList().equals(ids),"Only adjacent opted-in ordinary traces group");
            if(!ids.contains(E))d.deliverFlight(qs,clears(qs),101);
        }
        var files=new GameplayProjectileDispatch();
        for(var id:List.of(A,B,C))files.offerVolley(trace(id),0);
        int seq=0;
        for(var id:List.of(A,B,C)){
            var q=files.next(100,1);
            check(q.projectile().equals(id)&&q.seq()==++seq&&files.next(102,2)==q,"File fallback remains serial and stable");
            files.deliver(q,receipt(q,"clear",0,END),101);
        }
    }
    private static void volleyContacts(){
        var d=new GameplayProjectileDispatch();
        for(var id:List.of(A,B,C,D,E))d.offerVolley(trace(id),0);
        var batch=d.nextFlight(100,1);check(batch.size()==3,"Limit to three even with more pending");
        d.deliverFlight(batch,List.of(receipt(batch.get(0),"actor",7,END),receipt(batch.get(1),"actor",8,END),
                receipt(batch.get(2),"actor",9,END)),101);
        check(d.retains(7)&&d.retains(8)&&d.retains(9)&&!d.permits(A,1,7)&&d.nextFlight(101,2).isEmpty(),
                "All contacts block later traces until vanilla decides each one");
        d.poll(A,"trace",102);d.poll(B,"trace",102);
        check(d.permits(A,1,7)&&d.permits(B,1,8)&&!d.permits(B,1,7)&&!d.permits(A,2,7),"Independent target and segment binding");
        reject(()->d.offer(impact(B,7),3));reject(()->d.offer(impact(C,9),3));
        reject(()->d.offer(new Request(0,0,"impact",A,2,ORIGIN,END,7,5),3));
        reject(()->d.offer(new Request(0,0,"impact",A,1,END,ORIGIN,7,5),3));
        d.offer(impact(A,7),3);d.removed(A);d.finishActor(A);d.offer(impact(B,8),4);
        check(!d.permits(A,1,7)&&d.retains(7)&&!d.formingVolley(),"An accepted impact consumes its own grant once");
        for(var id:List.of(A,B)){
            var impact=d.nextFlight(105,5);
            check(impact.size()==1&&impact.getFirst().projectile().equals(id)&&impact.getFirst().operation().equals("impact"),
                    "FIFO impacts bypass an unrelated held contact without batching");
            var q=impact.getFirst();
            reject(()->d.deliverFlight(impact,List.of(receipt(q,"damaged",9,END)),106));
            d.deliverFlight(impact,List.of(receipt(q,"damaged",q.token(),END)),106);
            check(d.poll(id,"impact",106).token()==q.token()&&!d.retains(q.token())&&d.retains(9),"Impact completion is isolated");
        }
        check(d.nextFlight(107,6).isEmpty(),"One unconsumed contact still blocks pending traces");
        d.poll(C,"trace",107);d.finishActor(C);
        check(!d.formingVolley(),"A launch carrying retirements never gathers");
        var next=d.nextFlight(108,7);
        check(next.size()==1&&next.getFirst().projectile().equals(D)&&next.getFirst().retired().equals(List.of(C))&&
                next.getFirst().seq()==6,"A suppressed contact retires on one solitary launch");
        d.deliverFlight(next,clears(next),109);
        check(d.formingVolley()&&d.nextFlight(110,8).getFirst().retired().isEmpty(),"Retirements are sent once");
    }
    private static void volleyLifetime(){
        var d=new GameplayProjectileDispatch();
        for(var id:List.of(A,B,C))d.offerVolley(trace(id),0);
        var sent=d.nextFlight(100,1);d.removed(B);d.reset(false);
        d.offerVolley(trace(D),2);d.offerVolley(trace(E),2);
        check(d.nextFlight(102,3)==sent,"A numbered group drains across respawn");
        d.deliverFlight(sent,List.of(receipt(sent.get(0),"clear",0,END),receipt(sent.get(1),"actor",7,END),
                receipt(sent.get(2),"scenery",0,END)),102);
        check(!d.retains(7)&&d.poll(A,"trace",103)==null,"Old generations cannot rearm or grant");
        var fresh=d.nextFlight(104,4);
        check(fresh.size()==1&&fresh.getFirst().seq()==4&&fresh.getFirst().retired().equals(List.of(A,B)),
                "Drained grants retire together before another group");
        d.reset(true);d.deliverFlight(fresh,clears(fresh),105);
        check(!d.busy()&&d.nextFlight(106,6).isEmpty(),"Close cannot revive an in-flight group");

        var expired=new GameplayProjectileDispatch();
        expired.offerVolley(trace(A),50);expired.offerVolley(trace(B),1);
        reject(()->expired.nextFlight(100,1_500_000_002L));
        expired.removed(B);expired.offerVolley(trace(C),51);
        var pair=expired.nextFlight(101,1_500_000_003L);
        check(pair.size()==2&&pair.getFirst().seq()==1,"Expired tail cannot partially issue or consume sequence");
        expired.removed(A);
        check(expired.expired(1_500_000_051L),"Draining a removed member keeps its original deadline");
        expired.deliverFlight(pair,List.of(receipt(pair.get(0),"actor",7,END),receipt(pair.get(1),"clear",0,END)),102);
        check(!expired.retains(7)&&expired.poll(C,"trace",102)!=null,"One removed member does not discard its sibling");

        var full=new GameplayProjectileDispatch();
        full.offerVolley(trace(A),0);full.offerVolley(trace(B),1);
        for(int i=0;i<14;i++)full.offer(trace(String.format("%032x",i)),2);
        var hits=full.nextFlight(100,3);
        full.deliverFlight(hits,List.of(receipt(hits.get(0),"actor",7,END),receipt(hits.get(1),"actor",7,END)),101);
        full.poll(A,"trace",102);full.poll(B,"trace",102);
        check(!full.roomForLaunch()&&full.peak()==16&&full.expired(1_500_000_001L),"Polled contacts reserve impact slots and retain deadlines");
        reject(()->full.offerVolley(trace(C),4));
        full.offer(impact(A,7),5);full.finishActor(B);
        check(full.roomForLaunch()&&full.retains(7)&&full.peak()==16,"Suppressing one same-target shot cannot release another");
    }
    private static void launchProbe(){
        var probe=new GameplayLaunchProbe();
        var a=new java.util.UUID(1,1);var b=new java.util.UUID(2,2);var c=new java.util.UUID(3,3);
        var other=new java.util.UUID(4,4);
        probe.spawned(a,0);
        probe.release(3,10_000_000);probe.spawned(a,9_000_000);probe.spawned(a,11_000_000);
        probe.spawned(a,12_000_000);probe.spawned(b,12_000_000);probe.spawned(c,13_000_000);
        probe.spawned(other,14_000_000);
        probe.drawn(a,23_000_000);probe.checked(a,33_000_000);probe.checked(a,38_000_000);
        probe.drawn(a,31_000_000);probe.drawn(a,55_000_000);probe.drawn(a,65_000_000);
        probe.checked(b,32_000_000);
        var rows=probe.report();
        check(rows.size()==3,"each Multishot shaft can own only one release sample");
        var first=rows.get(0).getAsJsonObject();
        check(first.get("spawn_ms").getAsDouble()==1&&first.get("collision_consumed_ms").getAsDouble()==23&&
              first.get("first_draw_ms").getAsDouble()==45,"first launch clocks share one release origin");
        check(!rows.get(1).getAsJsonObject().has("first_draw_ms")&&
              !rows.get(2).getAsJsonObject().has("collision_consumed_ms"),"no inferred draws or collision timing");
        probe.release(1,70_000_000);probe.spawned(other,321_000_000);
        check(probe.report().size()==3,"stale releases cannot label later shots");
    }
    static int run(){
        checks=0;
        verifyWake();
        launchWakes();piercingLaunch();traceTiming();launchProbe();
        volleyWakes();volleyTiming();volleyBarriers();volleyContacts();volleyLifetime();
        var d=new GameplayProjectileDispatch();
        try{
            d.wakeCombat();d.wakeCombat();
            check(!d.awaitPoll(System.nanoTime()+200_000_000L,true),
                    "Melee wake interrupts a pending blast before the poll");
            check(d.awaitPoll(System.nanoTime()+200_000_000L,true),
                    "Multiple combat updates coalesce and pending blast still polls");
            check(!d.busy()&&d.next(100,0)==null,"Wake must never fabricate a segment");
            d.offer(trace(A),0);d.wakeCombat();
            check(!d.awaitPoll(System.nanoTime()+200_000_000L,false),"Resume outer pass before waiting");
            check(d.awaitPoll(System.nanoTime()+200_000_000L,false),"Wake did not lose pending projectile");
            d.reset(false);
        }catch(InterruptedException interrupted){throw new AssertionError(interrupted);}
        check(!d.busy()&&d.next(100,0)==null,"Empty transport");
        d.offer(trace(A),0);d.offer(trace(B),0);d.offer(trace(C),0);
        reject(()->d.offer(trace(A),0));
        var a=d.next(100,1);
        check(a.seq()==1&&a.utc()==100&&a.projectile().equals(A),"First dispatch gets sequence");
        check(a==d.next(105,2),"Busy file retry preserves identity and time");
        check(d.waitingFor(1)&&!d.waitingFor(0)&&!d.waitingFor(2),"Wait only for the published segment");
        var clear=receipt(a,"clear",0,END);
        reject(()->d.deliver(a,receipt(a,"clear",0,new Point(131,97.5,70)),101));
        reject(()->d.deliver(a,receipt(a,"clear",0,new Point(125,97.7,70)),101));
        reject(()->d.deliver(a,receipt(trace(B),"clear",0,END),101));
        reject(()->d.deliver(a,clear,402));
        check(d.next(110,3)==a,"Malformed reply cannot advance the wire");
        d.deliver(a,clear,102);
        check(!d.waitingFor(1),"Matched reply retires the event wait");
        var b=d.next(105,4);
        check(b.seq()==2&&b.projectile().equals(B)&&d.has(A),"B starts before Minecraft ticks A");
        reject(()->d.deliver(a,clear,106));
        d.deliver(b,receipt(b,"actor",7,END),106);
        check(d.next(107,5)==null&&d.retains(7)&&!d.permits(B,1,7),"Reserve contact for server thread");
        reject(()->d.offer(impact(B,7),6));
        check(d.poll(B,"trace",108).token()==7&&d.permits(B,1,7),"Vanilla can decide B independently");
        check(d.poll(A,"trace",109)==clear&&d.poll(A,"trace",109)==null,"Clear delivered once");
        reject(()->d.offer(trace(B),7));
        reject(()->d.offer(impact(A,7),7));
        reject(()->d.offer(impact(B,8),7));
        reject(()->d.offer(new Request(0,0,"impact",B,1,END,ORIGIN,7,5),7));
        d.offer(impact(B,7),8);
        d.finishActor(B);d.removed(B);
        var hit=d.next(110,9);
        check(hit.seq()==3&&hit.operation().equals("impact")&&d.retains(7),"Damage ahead of waiting traces after arrow discard");
        reject(()->d.deliver(hit,receipt(hit,"damaged",8,END),111));
        d.deliver(hit,receipt(hit,"damaged",7,END),111);
        var c=d.next(112,10);
        check(c.seq()==4&&c.projectile().equals(C),"FIFO preserved around impact");
        check(d.poll(B,"impact",113).token()==7&&!d.retains(7),"Contact token released");
        d.deliver(c,receipt(c,"actor",9,END),114);d.poll(C,"trace",114);
        d.finishActor(C);
        reject(()->d.offer(impact(C,9),11));
        check(!d.busy()&&d.peak()==3&&d.pipelined()==2,"Earlier vanilla block suppresses actor contact");

        d.offer(trace(A),12);d.offer(trace(B),12);d.removed(A);
        var old=d.next(120,13);
        check(old.seq()==5&&old.projectile().equals(B),"Unsent removal leaves no sequence gap");
        d.reset(false);d.offer(trace(C),14);
        check(d.next(122,15)==old,"Drain a published request across respawn");
        d.deliver(old,receipt(old,"actor",11,END),122);
        check(!d.retains(11)&&d.poll(B,"trace",122)==null,"Old generation cannot supply a contact");
        var live=d.next(123,16);
        check(live.seq()==6&&live.retired().equals(java.util.List.of(B)),"New life retires the old contact in sequence");
        d.deliver(live,receipt(live,"scenery",0,END),124);
        reject(()->d.poll(C,"trace",425));
        d.removed(C);
        d.offer(trace(A),20);var cancelled=d.next(130,21);
        d.removed(A);
        check(d.busy()&&!d.has(A),"In-flight removal drains the wire");
        d.deliver(cancelled,receipt(cancelled,"clear",0,END),131);
        check(!d.busy(),"Retired response cannot rearm projectile");
        for(int i=0;i<16;i++)d.offer(trace(String.format("%032x",i)),22);
        check(!d.roomForLaunch(),"Saturated dispatch defers new launches");
        reject(()->d.offer(trace(A),23));
        d.removed(String.format("%032x",0));
        check(d.roomForLaunch(),"Unsent cancellation releases one launch slot");
        d.offer(trace(A),22);
        check(!d.expired(1_500_000_022L)&&d.expired(1_500_000_023L),"Bounded delay includes time in queue");
        d.reset(true);
        check(!d.roomForLaunch()&&!d.busy()&&d.next(200,30)==null,"Empty on close");
        var range=new GameplayProjectileDispatch();
        var ids=new java.util.ArrayList<String>();
        for(int i=1;i<=16;i++){
            String id=String.format("%032x",i);ids.add(id);
            range.offer(trace(id),20);
            var issued=range.next(30,21);
            range.deliver(issued,receipt(issued,"clear",0,END),31);
            range.poll(id,"trace",32);
        }
        for(var id:ids){range.retire(id);range.removed(id);}
        range.offer(trace(A),33);
        var shot=range.next(34,35);
        check(shot.retired().equals(ids)&&range.next(35,36)==shot,"All retired IDs travel once on an immutable shot");
        range.deliver(shot,receipt(shot,"clear",0,END),36);range.poll(A,"trace",36);
        range.offer(new Request(0,0,"trace",A,2,END,ORIGIN,0,0),37);
        check(range.next(38,38).retired().isEmpty(),"Continuation never repeats retirement");
        var closing=new GameplayProjectileDispatch();
        closing.offer(trace(A),0);
        var inFlight=closing.next(100,1);
        closing.reset(true);
        closing.offer(trace(B),2);
        closing.deliver(inFlight,receipt(inFlight,"clear",0,END),101);
        closing.reset(false);closing.offer(trace(C),3);
        check(!closing.busy()&&closing.next(105,4)==null,"Late tick and response cannot rearm a closed queue");
        return checks;
    }
}

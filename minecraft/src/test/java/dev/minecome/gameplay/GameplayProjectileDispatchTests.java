package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayCombatProtocol.Point;
import dev.minecome.gameplay.GameplayProjectileProtocol.Request;
import dev.minecome.gameplay.GameplayProjectileProtocol.Reply;

final class GameplayProjectileDispatchTests {
    private static int checks;
    private static final Point ORIGIN=new Point(123.5,97.5,70);
    private static final Point END=new Point(126.5,97.5,70);
    private static final String A="1".repeat(32),B="2".repeat(32),C="3".repeat(32);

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
        check(samples.get(46).equals(new GameplayProjectileDispatch.TraceTiming(50,1,2,2,20,27,40)),"Preserve earliest poll and wait ticks");
        check(samples.getLast().equals(new GameplayProjectileDispatch.TraceTiming(51,1,0,2,40,27,40)),"Measure a timely reply against the same offer");
    }
    static int run(){
        checks=0;
        verifyWake();
        traceTiming();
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

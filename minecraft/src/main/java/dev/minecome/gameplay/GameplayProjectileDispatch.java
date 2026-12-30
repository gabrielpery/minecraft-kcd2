package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayProjectileProtocol.Request;
import dev.minecome.gameplay.GameplayProjectileProtocol.Reply;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** One immutable offered segment per projectile. Only one numbered request
 * may be on the wire, but another arrow needn't wait for a Minecraft tick
 * to consume an unrelated clear result. No entity or world crosses threads.
 * All I/O and game callbacks run outside this monitor. */
final class GameplayProjectileDispatch {
    private static final long TIMEOUT_NS=1_500_000_000L;
    // Keep the final timings independent of the wire UTC. All intervals
    // start at offer, including any time queued behind another projectile.
    record TraceTiming(long seq,int segment,int waits,long sent,long firstPoll,long ready,long consumed){}
    private final ArrayDeque<TraceTiming> recent=new ArrayDeque<>();
    private final java.util.function.LongSupplier clock;

    GameplayProjectileDispatch(){this(System::nanoTime);}
    GameplayProjectileDispatch(java.util.function.LongSupplier clock){this.clock=clock;}
    synchronized List<TraceTiming> recentTraces(){return List.copyOf(recent);}

    private static final class Slot {
        Request request;
        Reply reply;
        final long offered;
        long sent,firstPoll,ready;
        int waits;
        boolean advanceOnImpact;
        Slot(Request request,long offered){this.request=request;this.offered=offered;}
    }
    private static final int CAPACITY=16;
    private final Map<String,Slot> slots=new HashMap<>();
    private final ArrayDeque<Slot> waiting=new ArrayDeque<>();
    // A native clear ray may end on a nearer Minecraft block. The
    // next launch releases those IDs without an extra round trip.
    private final LinkedHashSet<String> open=new LinkedHashSet<>(),retired=new LinkedHashSet<>();
    private Slot sending,contact;
    private long sequence,pipelined;
    private int peak;
    private boolean stopped,combatPending;

    synchronized void offer(Request plan,long nano){
        // A game tick can cross the volatile close check just before
        // shutdown takes this lock. A closed owner never accepts work.
        if(stopped)return;
        String id=plan.projectile();
        if(slots.containsKey(id)||slots.size()>=CAPACITY||plan.seq()!=0||plan.utc()!=0||!plan.retired().isEmpty())
            throw new IllegalStateException("Duplicate, numbered or excess projectile request");
        var slot=new Slot(plan,nano);
        if(plan.operation().equals("impact")){
            if(contact==null||!plan.from().equals(contact.request.from())||!plan.to().equals(contact.request.to()))
                throw new IllegalStateException("Projectile impact has no active trace");
            if(!plan.targets().isEmpty()){
                if(!plan.profile().equals(contact.request.profile()))throw new IllegalStateException("Piercing level changed");
                for(int i=0;i<plan.targets().size();i++)
                    if(!permitsPiercing(id,plan.segment(),i,plan.targets().get(i).token()))
                        throw new IllegalStateException("Piercing impact changed contact order");
                slot.advanceOnImpact=contact.reply.result().equals("clear");
            }else if(!permits(id,plan.segment(),plan.token()))throw new IllegalStateException("Projectile contact differs");
            contact=null;
            waiting.addFirst(slot);
        }else{
            if(!plan.operation().equals("trace")||contact!=null&&contact.request.projectile().equals(id))
                throw new IllegalStateException("Projectile trace advanced before contact resolved");
            waiting.addLast(slot);
        }
        slots.put(id,slot);peak=Math.max(peak,slots.size());notifyAll();
    }

    /** Only issued requests consume a sequence. Stops, removal and respawn
     * can cancel an unsent trace without creating a gap for the host. */
    synchronized Request next(long utc,long nano){
        if(sending!=null)return sending.request;
        if(contact!=null||waiting.isEmpty())return null;
        var slot=waiting.removeFirst();
        if(nano-slot.offered>TIMEOUT_NS)throw new IllegalStateException("Projectile dispatch expired");
        var p=slot.request;
        boolean launch=p.segment()==1&&p.operation().equals("trace");
        slot.request=new Request(++sequence,utc,p.operation(),p.projectile(),p.segment(),
                p.from(),p.to(),p.token(),p.damage(),p.profile(),p.motion(),launch?List.copyOf(retired):List.of(),p.targets());
        if(launch)retired.clear();
        open.remove(p.projectile()); // this request consumes the previous grant
        slot.sent=clock.getAsLong();
        sending=slot;
        return slot.request;
    }

    synchronized void deliver(Request request,Reply reply,long utc){
        if(stopped)return;
        if(sending==null||sending.request!=request)throw new IllegalStateException("Unexpected projectile receipt");
        verify(request,reply,utc);
        var slot=sending;sending=null;
        var id=request.projectile();
        boolean contacts=reply.batch()!=null&&!reply.batch().contacts().isEmpty();
        if(reply.result().equals("clear")||reply.result().equals("actor")&&request.profile()==null||contacts||
                slot.advanceOnImpact&&reply.batch()!=null&&!reply.batch().failed())open.add(id);
        if(slots.get(id)!=slot){retire(id);return;} // drain a retired generation
        slot.ready=clock.getAsLong();
        slot.reply=reply;
        // Minecraft alone decides whether a nearer block intercepted this
        // actor or damage was accepted. Save the next slot for that decision.
        if(reply.result().equals("actor")||contacts)contact=slot;
        else if(!waiting.isEmpty())pipelined++;
    }

    synchronized Reply poll(String id,String operation,long utc){
        var slot=slots.get(id);
        if(slot==null||!slot.request.operation().equals(operation))return null;
        if(operation.equals("trace")){
            long now=clock.getAsLong();
            if(slot.waits==0)slot.firstPoll=now;
            if(slot.reply==null){slot.waits++;return null;}
            fresh(slot.reply,utc);
            if(recent.size()==48)recent.removeFirst();
            recent.addLast(new TraceTiming(slot.request.seq(),slot.request.segment(),slot.waits,
                    slot.sent-slot.offered,slot.firstPoll-slot.offered,slot.ready-slot.offered,now-slot.offered));
        }else{
            if(slot.reply==null)return null;
            fresh(slot.reply,utc);
        }
        slots.remove(id);
        return slot.reply;
    }
    synchronized boolean permits(String id,int segment,int token){
        return contact!=null&&contact.request.profile()==null&&contact.request.projectile().equals(id)&&contact.request.segment()==segment&&
                !slots.containsKey(id)&&contact.reply.token()==token&&token>0;
    }
    synchronized boolean permitsPiercing(String id,int segment,int index,int token){
        if(contact==null||!contact.request.projectile().equals(id)||contact.request.segment()!=segment||
                slots.containsKey(id)||contact.reply.batch()==null||index<0)return false;
        var hits=contact.reply.batch().contacts();
        return index<hits.size()&&hits.get(index).actor().token()==token;
    }
    synchronized void finishActor(String id){
        if(contact!=null&&contact.request.projectile().equals(id)){
            contact=null;retire(id);notifyAll();
        }
    }
    synchronized boolean retains(int token){
        if(contact!=null&&contact.reply.token()==token)return true;
        if(contact!=null&&contact.reply.batch()!=null)
            for(var hit:contact.reply.batch().contacts())if(hit.actor().token()==token)return true;
        for(var slot:slots.values()){
            if(slot.request.token()==token)return true;
            for(var target:slot.request.targets())if(target.token()==token)return true;
        }
        return false;
    }
    // The server tick is the only producer. A queued launch may wait at
    // its confirmed origin, without consuming a wire sequence or a grant.
    synchronized boolean roomForLaunch(){return !stopped&&slots.size()<CAPACITY;}
    synchronized boolean has(String id){return slots.containsKey(id);}
    // Only the transport thread waits on a native event. Leave the monitor
    // free for an incoming, blast, or melee wake during that short wait.
    synchronized boolean waitingFor(long seq){
        return !stopped&&!combatPending&&sending!=null&&sending.request.seq()==seq;
    }
    synchronized boolean busy(){return sending!=null||contact!=null||!slots.isEmpty();}
    synchronized int peak(){return peak;}
    synchronized long pipelined(){return pipelined;}
    synchronized boolean expired(long nano){
        if(sending!=null&&nano-sending.offered>TIMEOUT_NS)return true;
        if(contact!=null&&nano-contact.offered>TIMEOUT_NS)return true;
        for(var slot:slots.values())if(nano-slot.offered>TIMEOUT_NS)return true;
        return false;
    }
    synchronized void retire(String id){
        if(open.remove(id))retired.add(id);
    }
    synchronized void removed(String id){
        var slot=slots.get(id);
        // A vanilla hit often discards the arrow before impact confirmation.
        if(slot!=null&&slot.request.operation().equals("impact"))return;
        if(slot!=null){slots.remove(id);waiting.remove(slot);}
        finishActor(id);retire(id);
    }
    synchronized void reset(boolean stopped){
        slots.clear();waiting.clear();contact=null;combatPending=false;
        if(stopped){this.stopped=true;sending=null;retired.clear();}
        else retired.addAll(open);
        open.clear();
        notifyAll();
    }

    // The same file worker publishes melee, incoming ACKs and blast
    // requests. Retain one wake even if it arrives just before the wait.
    synchronized void wakeCombat(){
        if(stopped)return;
        combatPending=true;
        notifyAll();
    }
    /** A pending trace or blast gets a four ms poll. A new non-projectile
     * operation resumes the outer combat pass without a timer delay. */
    synchronized boolean awaitPoll(long deadline,boolean blast)throws InterruptedException{
        for(;;){
            if(stopped)return false;
            if(combatPending){combatPending=false;return false;}
            long left=deadline-System.nanoTime();
            if(left<=0)return false;
            if(sending==null&&contact==null&&!waiting.isEmpty())return true;
            if(sending!=null||blast)left=Math.min(left,4_000_000L);
            wait(left/1_000_000L,(int)(left%1_000_000L));
            if(!stopped&&!combatPending&&(sending!=null||blast))return System.nanoTime()<deadline;
        }
    }
    private static void fresh(Reply reply,long now){
        if(reply.utc()>now+50||now-reply.utc()>300)throw new IllegalStateException("Projectile receipt freshness differs");
    }
    private static void verify(Request request,Reply reply,long utc){
        fresh(reply,utc);
        if(reply.seq()!=request.seq()||reply.requestUtc()!=request.utc()||!reply.operation().equals(request.operation())||
                !reply.projectile().equals(request.projectile())||reply.segment()!=request.segment()||reply.utc()<request.utc()-50)
            throw new IllegalStateException("Projectile receipt identity differs");
        if(reply.result().equals("rejected"))return;
        GameplayPiercingProtocol.verify(request,reply);
        if(request.operation().equals("impact")){
            if(reply.token()!=request.token())throw new IllegalStateException("Projectile impact actor changed");
            return;
        }
        // The host transform is a translation and rotation. Test the exact
        // immutable request in host space before allowing the next dispatch.
        var a=request.from();var b=request.to();var c=reply.contact();
        double dx=b.x()-a.x(),dy=b.y()-a.y(),dz=b.z()-a.z();
        double x=c.x()-a.x(),y=c.y()-a.y(),z=c.z()-a.z();
        double t=(x*dx+y*dy+z*dz)/(dx*dx+dy*dy+dz*dz);
        double u=Math.clamp(t,0,1);
        x-=dx*u;y-=dy*u;z-=dz*u;
        if(!Double.isFinite(t)||t<-.001||t>1.001||x*x+y*y+z*z>.01)
            throw new IllegalStateException("Native projectile contact left its segment");
    }
}

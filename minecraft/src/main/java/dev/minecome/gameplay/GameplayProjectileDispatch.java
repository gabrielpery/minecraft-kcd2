package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayProjectileProtocol.Request;
import dev.minecome.gameplay.GameplayProjectileProtocol.Reply;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** One immutable offered segment per projectile. The shared lane can
 * carry up to three adjacent Multishot traces in a single transaction.
 * The file lane always issues one request. No entity or world crosses threads.
 * All I/O and game callbacks run outside this monitor. */
final class GameplayProjectileDispatch {
    private static final long TIMEOUT_NS=1_500_000_000L;
    // Keep the final timings independent of the wire UTC. All intervals
    // start at offer, including any time queued behind another projectile.
    record TraceTiming(long seq,String projectile,int segment,int waits,long sent,long firstPoll,long ready,long consumed){}
    private final ArrayDeque<TraceTiming> recent=new ArrayDeque<>();
    private final java.util.function.LongSupplier clock;

    static void prepareLaunch()throws IllegalAccessException{
        var lookup=java.lang.invoke.MethodHandles.lookup();
        lookup.ensureInitialized(Slot.class);
        lookup.ensureInitialized(TraceTiming.class);
    }
    GameplayProjectileDispatch(){this(System::nanoTime);}
    GameplayProjectileDispatch(java.util.function.LongSupplier clock){this.clock=clock;}
    synchronized List<TraceTiming> recentTraces(){return List.copyOf(recent);}

    private static final class Slot {
        Request request;
        Reply reply;
        final long offered;
        long sent,firstPoll,ready;
        int waits;
        boolean advanceOnImpact,volley;
        Slot(Request request,long offered){this.request=request;this.offered=offered;}
    }
    private static final int CAPACITY=16,MAX_VOLLEY=3;
    private final Map<String,Slot> slots=new HashMap<>(),contacts=new HashMap<>();
    private final ArrayDeque<Slot> waiting=new ArrayDeque<>(),impacts=new ArrayDeque<>();
    // A native clear ray may end on a nearer Minecraft block. The
    // next launch releases those IDs without an extra round trip.
    private final LinkedHashSet<String> open=new LinkedHashSet<>(),retired=new LinkedHashSet<>();
    private final List<Slot> sending=new ArrayList<>(MAX_VOLLEY);
    private List<Request> issued=List.of();
    private long sequence,pipelined;
    private int peak;
    private boolean stopped,combatPending;

    // A polled actor decision still needs one slot for its impact. Never
    // let an unrelated launch claim that slot while vanilla decides.
    private int occupied(){
        int n=slots.size();
        for(var id:contacts.keySet())if(!slots.containsKey(id))n++;
        return n;
    }
    synchronized void offer(Request plan,long nano){offer(plan,nano,false);}
    synchronized void offerVolley(Request plan,long nano){offer(plan,nano,true);}
    private void offer(Request plan,long nano,boolean volley){
        // A game tick can cross the volatile close check just before
        // shutdown takes this lock. A closed owner never accepts work.
        if(stopped)return;
        String id=plan.projectile();
        var contact=contacts.get(id);
        if(slots.containsKey(id)||contact==null&&occupied()>=CAPACITY||plan.seq()!=0||plan.utc()!=0||!plan.retired().isEmpty())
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
            }else if(!java.util.Objects.equals(plan.profile(),contact.request.profile())||plan.motion()!=null||!permits(id,plan.segment(),plan.token()))
                throw new IllegalStateException("Projectile contact differs");
            contacts.remove(id);
            impacts.addLast(slot);
        }else{
            if(!plan.operation().equals("trace")||contact!=null)
                throw new IllegalStateException("Projectile trace advanced before contact resolved");
            slot.volley=volley&&plan.profile()==null&&plan.motion()==null&&plan.targets().isEmpty()&&plan.token()==0&&plan.damage()==0;
            waiting.addLast(slot);
        }
        slots.put(id,slot);peak=Math.max(peak,occupied());notifyAll();
    }

    private boolean issuable(){return !impacts.isEmpty()||contacts.isEmpty()&&!waiting.isEmpty();}
    private int volleySize(){
        if(!impacts.isEmpty()||!contacts.isEmpty())return 0;
        int n=0;
        for(var slot:waiting){
            // Never skip a queued barrier or attach retirement data to a group.
            if(!slot.volley||slot.request.segment()==1&&!retired.isEmpty())break;
            if(++n==MAX_VOLLEY)break;
        }
        return n;
    }
    synchronized boolean formingVolley(){
        return !stopped&&!combatPending&&sending.isEmpty()&&!waiting.isEmpty()&&
                waiting.size()<MAX_VOLLEY&&volleySize()==waiting.size();
    }
    // Only the shared-memory I/O thread may wait. Start the budget at
    // the first offer, so scheduling delays consume it too. Arriving
    // siblings and barriers wake us via offer(). Never restart the clock.
    synchronized void awaitVolley(long launchNanos,long flightNanos)throws InterruptedException{
        if(!formingVolley())return;
        var head=waiting.getFirst();
        long deadline=head.offered+(head.request.segment()==1?launchNanos:flightNanos);
        do{
            long left=deadline-System.nanoTime();
            if(left<=0)return;
            wait(left/1_000_000L,(int)(left%1_000_000L));
        }while(waiting.peekFirst()==head&&formingVolley());
    }
    /** Only issued requests consume a sequence. Stops, removal and respawn
     * can cancel an unsent trace without creating a gap for the host. */
    synchronized Request next(long utc,long nano){
        var batch=issue(utc,nano,false);
        if(batch.size()>1)throw new IllegalStateException("Cannot split a pending projectile volley");
        return batch.isEmpty()?null:batch.getFirst();
    }
    synchronized List<Request> nextFlight(long utc,long nano){return issue(utc,nano,true);}
    private List<Request> issue(long utc,long nano,boolean group){
        if(!sending.isEmpty()||!issuable())return issued;
        var queue=impacts.isEmpty()?waiting:impacts;
        int count=group?Math.max(1,volleySize()):1;
        // Validate the whole prefix before dequeuing or numbering any member.
        var batch=new ArrayList<Request>(count);
        for(var slot:queue){
            if(nano-slot.offered>TIMEOUT_NS)throw new IllegalStateException("Projectile dispatch expired");
            var p=slot.request;
            boolean launch=p.segment()==1&&p.operation().equals("trace");
            batch.add(new Request(sequence+batch.size()+1,utc,p.operation(),p.projectile(),p.segment(),
                    p.from(),p.to(),p.token(),p.damage(),p.profile(),p.motion(),launch?List.copyOf(retired):List.of(),p.targets()));
            if(batch.size()==count)break;
        }
        long sent=clock.getAsLong();
        issued=List.copyOf(batch);
        for(var q:issued){
            var slot=queue.removeFirst();
            slot.request=q;slot.sent=sent;sending.add(slot);
            if(!q.retired().isEmpty())retired.clear();
            open.remove(q.projectile()); // this request consumes the previous grant
        }
        sequence+=count;
        return issued;
    }

    synchronized void deliver(Request request,Reply reply,long utc){
        if(stopped)return;
        if(sending.size()!=1||issued.getFirst()!=request)throw new IllegalStateException("Unexpected projectile receipt");
        verify(request,reply,utc);
        accept(sending.getFirst(),reply,clock.getAsLong(),false);
        sending.clear();issued=List.of();
    }
    synchronized void deliverFlight(List<Request> requests,List<Reply> replies,long utc){
        if(stopped)return;
        int count=sending.size();
        if(count==0||requests==null||replies==null||requests.size()!=count||replies.size()!=count)
            throw new IllegalStateException("Unexpected projectile receipt count");
        // Do not expose an early contact, retirement or ready timestamp
        // if any other member fails. Commit the very receipts we verified.
        var verified=new ArrayList<Reply>(count);
        for(int i=0;i<count;i++){
            var request=issued.get(i);var reply=replies.get(i);
            if(requests.get(i)!=request||reply==null)throw new IllegalStateException("Projectile volley identity changed");
            verify(request,reply,utc);
            verified.add(reply);
        }
        long ready=clock.getAsLong();
        for(int i=0;i<count;i++)accept(sending.get(i),verified.get(i),ready,i+1<count);
        sending.clear();issued=List.of();
    }
    private void accept(Slot slot,Reply reply,long ready,boolean more){
        var request=slot.request;
        var id=request.projectile();
        boolean piercing=reply.batch()!=null&&!reply.batch().contacts().isEmpty();
        if(reply.result().equals("clear")||reply.result().equals("actor")&&request.direct()||piercing||
                slot.advanceOnImpact&&reply.batch()!=null&&!reply.batch().failed())open.add(id);
        if(slots.get(id)!=slot){retire(id);return;} // drain a retired generation
        slot.ready=ready;
        slot.reply=reply;
        // Minecraft alone decides whether a nearer block intercepted this
        // actor or damage was accepted. Save the next slot for that decision.
        if(reply.result().equals("actor")||piercing)contacts.put(id,slot);
        else if(more||!waiting.isEmpty()||!impacts.isEmpty())pipelined++;
    }

    // A late reply can wake only a launch whose ordinary tick already
    // polled and missed. Recheck on the server before resuming. poll()
    // still owns freshness, contact grants and single consumption.
    synchronized boolean launchPending(Request request){
        if(stopped||request.segment()!=1||!request.operation().equals("trace"))return false;
        // Piercing is still a vanilla arrow. Only its impact authorization
        // differs. Thrown items and rockets cannot use this arrow callback.
        if(!request.direct()&&GameplayPiercingProtocol.level(request.profile())==0)return false;
        var slot=slots.get(request.projectile());
        return slot!=null&&slot.request==request&&slot.waits>0&&slot.reply!=null&&
                !slot.reply.result().equals("rejected");
    }
    // Request identity, not just its UUID, distinguishes this acknowledged
    // hit from later segments, respawns, and already consumed replies.
    synchronized boolean continuationPending(Request request){
        var slot=slots.get(request.projectile());
        return !stopped&&slot!=null&&slot.request==request&&slot.advanceOnImpact&&
                slot.reply!=null&&slot.reply.batch()!=null&&!slot.reply.batch().failed();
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
            recent.addLast(new TraceTiming(slot.request.seq(),slot.request.projectile(),slot.request.segment(),slot.waits,
                    slot.sent-slot.offered,slot.firstPoll-slot.offered,slot.ready-slot.offered,now-slot.offered));
        }else{
            if(slot.reply==null)return null;
            fresh(slot.reply,utc);
        }
        slots.remove(id);
        return slot.reply;
    }
    synchronized boolean permits(String id,int segment,int token){
        var contact=contacts.get(id);
        return contact!=null&&contact.request.direct()&&contact.request.projectile().equals(id)&&contact.request.segment()==segment&&
                !slots.containsKey(id)&&contact.reply.token()==token&&token>0;
    }
    synchronized boolean permitsPiercing(String id,int segment,int index,int token){
        var contact=contacts.get(id);
        if(contact==null||!contact.request.projectile().equals(id)||contact.request.segment()!=segment||
                slots.containsKey(id)||contact.reply.batch()==null||index<0)return false;
        var hits=contact.reply.batch().contacts();
        return index<hits.size()&&hits.get(index).actor().token()==token;
    }
    synchronized void finishActor(String id){
        if(contacts.remove(id)!=null){retire(id);notifyAll();}
    }
    synchronized boolean retains(int token){
        for(var contact:contacts.values()){
            if(contact.reply.token()==token)return true;
            if(contact.reply.batch()!=null)
                for(var hit:contact.reply.batch().contacts())if(hit.actor().token()==token)return true;
        }
        for(var slot:slots.values()){
            if(slot.request.token()==token)return true;
            for(var target:slot.request.targets())if(target.token()==token)return true;
        }
        return false;
    }
    // The server tick is the only producer. A queued launch may wait at
    // its confirmed origin, without consuming a wire sequence or a grant.
    synchronized boolean roomForLaunch(){return !stopped&&occupied()<CAPACITY;}
    synchronized boolean has(String id){return slots.containsKey(id);}
    // Only the transport thread waits on a native event. Leave the monitor
    // free for an incoming, blast, or melee wake during that short wait.
    synchronized boolean waitingFor(long seq){
        return !stopped&&!combatPending&&!issued.isEmpty()&&issued.getFirst().seq()==seq;
    }
    synchronized boolean busy(){return !sending.isEmpty()||!contacts.isEmpty()||!slots.isEmpty();}
    synchronized int peak(){return peak;}
    synchronized long pipelined(){return pipelined;}
    synchronized boolean expired(long nano){
        for(var slot:sending)if(nano-slot.offered>TIMEOUT_NS)return true;
        for(var slot:contacts.values())if(nano-slot.offered>TIMEOUT_NS)return true;
        for(var slot:slots.values())if(nano-slot.offered>TIMEOUT_NS)return true;
        return false;
    }
    synchronized void retire(String id){
        if(open.remove(id)){
            retired.add(id);
            if(!waiting.isEmpty())notifyAll();
        }
    }
    synchronized void removed(String id){
        var slot=slots.get(id);
        // A vanilla hit often discards the arrow before impact confirmation.
        if(slot!=null&&slot.request.operation().equals("impact"))return;
        if(slot!=null){slots.remove(id);if(waiting.remove(slot))notifyAll();}
        finishActor(id);retire(id);
    }
    synchronized void reset(boolean stopped){
        slots.clear();waiting.clear();impacts.clear();contacts.clear();combatPending=false;
        if(stopped){this.stopped=true;sending.clear();issued=List.of();retired.clear();}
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
            if(sending.isEmpty()&&issuable())return true;
            if(!sending.isEmpty()||blast)left=Math.min(left,4_000_000L);
            wait(left/1_000_000L,(int)(left%1_000_000L));
            if(!stopped&&!combatPending&&(!sending.isEmpty()||blast))return System.nanoTime()<deadline;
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
        if(reply.result().equals("rejected")){
            if(reply.batch()!=null)throw new IllegalStateException("Rejected projectile supplied contacts");
            return;
        }
        GameplayPiercingProtocol.verify(request,reply);
        if(request.operation().equals("impact")){
            if(reply.token()!=request.token()||reply.batch()==null&&
                    !reply.result().equals("damaged")&&!reply.result().equals("no_damage"))
                throw new IllegalStateException("Projectile impact actor or result changed");
            return;
        }
        if(reply.result().equals("actor")){
            if(reply.token()<=0||reply.actor()!=null&&(!reply.actor().alive()||reply.actor().token()!=reply.token()))
                throw new IllegalStateException("Invalid projectile actor grant");
        }else if(reply.token()!=0||reply.actor()!=null||!reply.result().equals("clear")&&!reply.result().equals("scenery"))
            throw new IllegalStateException("Invalid projectile trace result");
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

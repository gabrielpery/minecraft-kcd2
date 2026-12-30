package dev.minecome.hud;

import com.google.gson.JsonObject;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.*;
import java.nio.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Worker-only Win32 input mapping reader. Every acknowledgement originates on a client tick. */
public final class HudInputReader implements AutoCloseable {
    public record Acknowledgement(long sequence,long utcMs,int state,int screen,int selected) {
        public Acknowledgement {
            if(sequence<0 || utcMs<=0 || state<1 || state>2 || screen<0 || screen>2 || selected<0 || selected>8)throw new IllegalArgumentException("Invalid client acknowledgement");
        }
    }
    private final HudInputProtocol.Identity identity;
    private final ArrayBlockingQueue<HudInputProtocol.Event> queue=new ArrayBlockingQueue<>(64);
    private final AtomicReference<Acknowledgement> acknowledgement=new AtomicReference<>();
    private final AtomicReference<String> reason=new AtomicReference<>();
    private final AtomicBoolean stopping=new AtomicBoolean(),finished=new AtomicBoolean();
    private volatile int hostState;
    private volatile HudInputProtocol.Orientation orientation;
    private volatile long heartbeat,observedAt;
    private volatile boolean connected;
    private volatile boolean cleanupComplete,closedAcknowledgementPublished;
    private volatile long maxAckAgeMs,maxHostAgeMs,firstConnectedUtcMs,lastAckWrittenUtcMs,closedAckWrittenUtcMs;
    private volatile long prearmOldAckPolls,prearmOldHeartbeatPolls;
    private volatile boolean inputReadyOpened;
    private volatile long inputReadyWakes,inputReadyTimeouts;
    private volatile long closedAckWaitMs;
    private volatile String closedAckFailure="not_closed";
    private volatile Thread worker;
    void requestOrientationPoll(){
        if(orientation!=null&&!inputReadyOpened)java.util.concurrent.locks.LockSupport.unpark(worker);
    }
    private final boolean movement,gameplay,blocks,chat;
    private final Runnable wakeWalk;
    public HudInputReader(HudInputProtocol.Identity identity){this(identity,false);}
    public HudInputReader(HudInputProtocol.Identity identity,boolean movement){this(identity,movement,false);}
    public HudInputReader(HudInputProtocol.Identity identity,boolean movement,boolean gameplay){
        this(identity,movement,gameplay,false);
    }
    public HudInputReader(HudInputProtocol.Identity identity,boolean movement,boolean gameplay,boolean blocks){
        this(identity,movement,gameplay,blocks,false);
    }
    public HudInputReader(HudInputProtocol.Identity identity,boolean movement,boolean gameplay,boolean blocks,boolean chat){
        this(identity,movement,gameplay,blocks,chat,null);
    }
    HudInputReader(HudInputProtocol.Identity identity,boolean movement,boolean gameplay,boolean blocks,boolean chat,Runnable wakeWalk){
        this.wakeWalk=wakeWalk;
        if(chat&&(!movement||!gameplay||!blocks))throw new IllegalArgumentException("Chat requires gameplay block controls");
        this.identity=identity;this.movement=movement;this.gameplay=gameplay;this.blocks=blocks;this.chat=chat;
    }
    public synchronized void start(){if(worker!=null)throw new IllegalStateException("Input reader cannot restart");worker=new Thread(this::read,"MineComeHudInputReader");worker.start();}
    public boolean hasEvents(){return !queue.isEmpty();}
    /** Non-consuming hint only. The ordered consumer still validates and applies the event. */
    public long pendingWalkUtc(){
        var e=queue.peek();
        if(e==null||e.kind()!=1)return 0;
        return switch(e.code()){case 'W','A','S','D' -> e.capturedUtcMs();default -> 0;};
    }
    public HudInputProtocol.Event poll(){return queue.poll();}
    public HudInputProtocol.Orientation orientation(){
        var sample=orientation;
        if(sample==null || hostState!=1 || isClosed())return null;
        long now=System.currentTimeMillis();
        return now<identity.expires() && sample.fresh(now)?sample:null;
    }
    public void acknowledge(Acknowledgement value){if(value.screen()>(chat?2:1))throw new IllegalArgumentException("Acknowledgement screen exceeds input profile");acknowledgement.set(value);}
    public int hostState(){return hostState;}
    public boolean connected(){return connected;}
    public long heartbeat(){return heartbeat;}
    public long observedAt(){return observedAt;}
    public String reason(){return reason.get();}
    public boolean isClosed(){return reason.get()!=null || stopping.get();}
    public boolean isFinished(){return finished.get();}
    public boolean cleanupComplete(){return cleanupComplete;}
    public boolean closedAcknowledgementPublished(){return closedAcknowledgementPublished;}
    public JsonObject diagnostics(){
        var d=new JsonObject();d.addProperty("max_client_ack_age_ms",maxAckAgeMs);d.addProperty("max_host_heartbeat_age_ms",maxHostAgeMs);
        d.addProperty("first_connected_utc_ms",firstConnectedUtcMs);d.addProperty("last_ready_ack_written_utc_ms",lastAckWrittenUtcMs);d.addProperty("closed_ack_written_utc_ms",closedAckWrittenUtcMs);
        d.addProperty("prearm_old_ack_polls",prearmOldAckPolls);d.addProperty("prearm_old_heartbeat_polls",prearmOldHeartbeatPolls);
        d.addProperty("input_ready_opened",inputReadyOpened);d.addProperty("input_ready_wakes",inputReadyWakes);d.addProperty("input_ready_timeouts",inputReadyTimeouts);
        d.addProperty("closed_ack_wait_ms",closedAckWaitMs);d.addProperty("closed_ack_failure",closedAckFailure);return d;
    }
    @Override public void close(){stopping.set(true);}
    // The native gameplay writer creates this optional auto-reset event before
    // the input mapping. Only the worker opens, waits on and closes the handle.
    WinNT.HANDLE openInputReady(Kernel32 api){
        if(!gameplay||!chat)return null;
        var handle=api.OpenEvent(WinNT.SYNCHRONIZE,false,identity.inputReadyName());
        inputReadyOpened=handle!=null;
        return handle;
    }
    // A wake only schedules another ordinary read. Coalesced or missed signals
    // cannot suppress the lease, liveness, mutex, sequence or freshness checks.
    void awaitInput(Kernel32 api,WinNT.HANDLE ready,boolean oriented)throws InterruptedException{
        if(ready==null){
            if(oriented)java.util.concurrent.locks.LockSupport.parkNanos(this,1_000_000L);
            else Thread.sleep(5);
        }else{
            // An arm, key or close edge is useful even before the first
            // camera. Preserve the slower timeout while no axes are usable.
            int result=api.WaitForSingleObject(ready,oriented?3:5);
            if(result==WinBase.WAIT_OBJECT_0)inputReadyWakes++;
            else if(result==WinError.WAIT_TIMEOUT)inputReadyTimeouts++;
            else throw new IllegalStateException("Input ready wait failed: "+result);
        }
        if(Thread.interrupted())throw new InterruptedException("Input reader interrupted");
    }
    private void read(){
        Kernel32 api=Kernel32.INSTANCE;WinNT.HANDLE producer=null,target=null,mapping=null,mutex=null;Pointer view=null;long lastFetched=0;int state=0;
        WinNT.HANDLE inputReady=null;
        try {
            long remaining=identity.expires()-System.currentTimeMillis();if(remaining<=0 || remaining>(gameplay?dev.minecome.gameplay.GameplayMode.MAX_LEASE_MS:180_000))throw new IllegalStateException("Input initial lease out of bounds");
            long deadline=System.nanoTime()+remaining*1_000_000L;
            producer=api.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION|WinNT.SYNCHRONIZE,false,identity.producerPid());
            target=api.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION|WinNT.SYNCHRONIZE,false,identity.targetPid());
            if(producer==null || target==null || creation(api,producer)!=identity.producerStart() || creation(api,target)!=identity.targetStart())throw new IllegalStateException("Input peer process identity differs");
            long initial=System.nanoTime();
            var decoder=new HudInputProtocol.Decoder(identity,movement,gameplay,blocks,chat);
            byte[] bytes=decoder.bytes;
            Acknowledgement written=null;
            while(!stopping.get()) {
                long now=System.currentTimeMillis(),mono=System.nanoTime();
                if(now>=identity.expires() || mono>=deadline)throw new IllegalStateException("Input immutable lease expired");
                if(api.WaitForSingleObject(producer,0)!=WinError.WAIT_TIMEOUT || api.WaitForSingleObject(target,0)!=WinError.WAIT_TIMEOUT)throw new IllegalStateException("Input peer exited");
                if(mapping==null) {
                    mapping=api.OpenFileMapping(WinNT.FILE_MAP_ALL_ACCESS,false,identity.mapping());
                    if(mapping==null){if(mono-initial>60_000_000_000L)throw new IllegalStateException("Input mapping 60s readiness timeout");Thread.sleep(5);continue;}
                    mutex=api.OpenMutex(WinNT.SYNCHRONIZE|WinNT.MUTEX_MODIFY_STATE,false,identity.mutex());
                    if(mutex==null){
                        int error=api.GetLastError();
                        if(error!=WinError.ERROR_FILE_NOT_FOUND)throw new IllegalStateException("Input mutex unavailable: "+error);
                        if(!api.CloseHandle(mapping))throw new IllegalStateException("Input startup mapping handle close failed");mapping=null;
                        if(mono-initial>60_000_000_000L)throw new IllegalStateException("Input mutex 60s readiness timeout");
                        Thread.sleep(5);continue;
                    }
                    view=api.MapViewOfFile(mapping,WinNT.FILE_MAP_ALL_ACCESS,0,0,HudInputProtocol.MAPPING_BYTES);
                    if(view==null)throw new IllegalStateException("Input mapping view unavailable");
                    inputReady=openInputReady(api);
                }
                if(!lock(api,mutex)){Thread.sleep(2);continue;}
                try {view.read(0,bytes,0,bytes.length);}finally{unlock(api,mutex);}
                // Validate against receipt time, not the time before a bounded lock
                // or possible OS descheduling. Fresh host data must not look future.
                now=System.currentTimeMillis();mono=System.nanoTime();
                if(now>=identity.expires() || mono>=deadline)throw new IllegalStateException("Input immutable lease expired");
                var snapshot=decoder.poll(lastFetched,now,state);state=snapshot.hostState();
                if(snapshot.heartbeat()<heartbeat)throw new IllegalStateException("Host heartbeat regressed");
                maxHostAgeMs=Math.max(maxHostAgeMs,now-snapshot.heartbeat());
                if(state==0 && now-snapshot.heartbeat()>250)prearmOldHeartbeatPolls++;
                heartbeat=snapshot.heartbeat();observedAt=mono;hostState=state;orientation=snapshot.orientation();connected=true;
                if(firstConnectedUtcMs==0)firstConnectedUtcMs=now;
                if(state==2){reason.compareAndSet(null,"host_closed");break;}
                for(var event:snapshot.events())if(!queue.offer(event))throw new IllegalStateException("Input client mailbox overflow");
                if(wakeWalk!=null&&!snapshot.events().isEmpty()&&pendingWalkUtc()!=0)wakeWalk.run();
                lastFetched=snapshot.lastSequence();
                var ack=acknowledgement.get();
                if(ack!=null){
                    maxAckAgeMs=Math.max(maxAckAgeMs,now-ack.utcMs());
                    if(state==1 && now-ack.utcMs()>250)throw new IllegalStateException("Client tick acknowledgement stale");
                    if(state==0 && now-ack.utcMs()>250){prearmOldAckPolls++;Thread.sleep(5);continue;}
                    if(ack.sequence()>lastFetched)throw new IllegalStateException("Client acknowledgement exceeds host sequence");
                    // Immutable tick ACKs already in the mapping stay there.
                    // A failed lock still retries without advancing the marker.
                    if(ack!=written && lock(api,mutex))try{writeAck(view,ack);written=ack;lastAckWrittenUtcMs=ack.utcMs();}finally{unlock(api,mutex);}
                }
                awaitInput(api,inputReady,snapshot.orientation()!=null);
            }
        }catch(Exception e){reason.compareAndSet(null,e.toString());}
        finally {
            if(reason.get()==null)reason.set("guest_closed");queue.clear();
            // Give the client a bounded opportunity to release real controls and supply
            // its own closed acknowledgement. Never manufacture a client timestamp.
            long cleanupStarted=System.nanoTime(),waitUntil=cleanupStarted+1_000_000_000L;
            closedAckFailure=view==null || mutex==null?"mapping_unavailable":"waiting_for_client_tick";
            while(view!=null && mutex!=null && !closedAcknowledgementPublished && System.nanoTime()<waitUntil){
                var ack=acknowledgement.get();
                try{
                    if(ack!=null && ack.state()==2){
                        if(ack.sequence()>lastFetched){closedAckFailure="client_sequence_exceeds_fetch";break;}
                        if(lock(api,mutex)){
                            try{writeAck(view,ack);}finally{unlock(api,mutex);}
                            closedAcknowledgementPublished=true;closedAckWrittenUtcMs=ack.utcMs();closedAckFailure="none";
                        }else closedAckFailure="mutex_busy";
                    }
                    if(!closedAcknowledgementPublished)Thread.sleep(5);
                }catch(InterruptedException e){Thread.currentThread().interrupt();closedAckFailure="interrupted";break;}
                catch(Exception e){closedAckFailure=e.toString();break;}
            }
            closedAckWaitMs=(System.nanoTime()-cleanupStarted)/1_000_000;
            if(!closedAcknowledgementPublished && System.nanoTime()>=waitUntil)closedAckFailure+="_timeout";
            boolean unmap=view==null || api.UnmapViewOfFile(view),closeMutex=mutex==null || api.CloseHandle(mutex),closeMap=mapping==null || api.CloseHandle(mapping);
            boolean closeTarget=target==null || api.CloseHandle(target),closeProducer=producer==null || api.CloseHandle(producer);
            boolean closeReady=inputReady==null || api.CloseHandle(inputReady);
            cleanupComplete=unmap && closeMutex && closeMap && closeTarget && closeProducer && closeReady;
            finished.set(true);
        }
    }
    static long creation(Kernel32 api,WinNT.HANDLE process){
        var time=new WinBase.FILETIME();if(!api.GetProcessTimes(process,time,new WinBase.FILETIME(),new WinBase.FILETIME(),new WinBase.FILETIME()))throw new IllegalStateException("Input GetProcessTimes failed");
        return (Integer.toUnsignedLong(time.dwHighDateTime)<<32)|Integer.toUnsignedLong(time.dwLowDateTime);
    }
    private static boolean lock(Kernel32 api,WinNT.HANDLE mutex){int result=api.WaitForSingleObject(mutex,5);if(result==WinBase.WAIT_OBJECT_0)return true;if(result==WinError.WAIT_TIMEOUT)return false;if(result==WinBase.WAIT_ABANDONED)api.ReleaseMutex(mutex);throw new IllegalStateException("Input mutex failed/abandoned: "+result);}
    private static void unlock(Kernel32 api,WinNT.HANDLE mutex){if(!api.ReleaseMutex(mutex))throw new IllegalStateException("Input mutex release failed");}
    // Only the mapping worker writes this fixed-size guest region. Preserve
    // all zero reserved bytes while replacing all five fields on each ACK.
    private final ByteBuffer ackBytes=ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN);
    private void writeAck(Pointer view,Acknowledgement ack){
        ackBytes.putLong(0,ack.sequence()).putLong(8,ack.utcMs()).putInt(16,ack.state())
                .putInt(20,ack.screen()).putInt(24,ack.selected());
        view.write(128,ackBytes.array(),0,ackBytes.capacity());
    }
}

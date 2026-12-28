package dev.minecome.terrain;

import com.google.gson.JsonObject;
import dev.minecome.hud.GameplayExchange;
import com.sun.jna.Platform;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinNT;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/** Constant-space latest observations; no disk operations in ongoing game callbacks. */
final class GameplayMotionFiles {
    private final Path directory,pose;
    private final String runId;
    private final int poseLimit=Boolean.getBoolean("minecome.gameplayWorldBlocks")?20480:4096;
    // Carry an unsent first-stride wake across coalescing, but never carry
    // coordinates, sequence or capture time from the superseded observation.
    record Pending(String value,boolean wake,long strideViewUtc){
        Pending(String value,boolean first){this(value,first,0);}
        // Starts always interrupt a wait. A continuing stride may interrupt
        // only in the first half of the direct 20 ms camera interval. Test
        // after commit so a delayed writer cannot spend a later interval.
        boolean signal(boolean mapped,long utc){
            return wake||mapped&&strideViewUtc>0&&utc>=strideViewUtc&&utc-strideViewUtc<=10;
        }
        static Pending combine(Pending older,Pending newer){
            if(newer==null)return older;
            return older==null||!older.wake||newer.wake?newer:new Pending(newer.value,true);
        }
    }
    private final GameplayTerrainBinding binding;
    private final AtomicReference<Pending> latest=new AtomicReference<>();
    private final AtomicReference<String> ready=new AtomicReference<>();
    private volatile boolean closing,finished;
    private volatile String failure;
    private volatile GameplayTerrainBinding.Position checkpoint;
    private Thread worker;private long writes;
    private volatile long strideWakes;
    GameplayMotionFiles(Path root,Path directory,GameplayTerrainBinding binding,String run)throws IOException{
        if(!run.matches("[0-9a-f]{32}"))throw new IOException("Invalid gameplay run");
        runId=run;
        this.directory=directory.toRealPath();
        if(!this.directory.startsWith(root.toRealPath().resolve("runtime/evidence")))throw new IOException("Movement files must stay in owned evidence");
        pose=this.directory.resolve("gameplay-pose.json");this.binding=binding;
        if(Files.exists(pose)||Files.exists(this.directory.resolve("gameplay-movement-ready.json")))throw new IOException("Movement output already exists");
    }
    void start(){worker=new Thread(this::run,"MineComeGameplayMotionFiles");worker.setDaemon(true);worker.start();}
    void pose(JsonObject json,boolean first){pose(json,first,0);}
    void pose(JsonObject json,boolean first,long strideViewUtc){
        String text=json.toString();
        if(text.length()>poseLimit)throw new IllegalArgumentException("Pose bound");
        latest.accumulateAndGet(new Pending(text,first,strideViewUtc),Pending::combine);
        LockSupport.unpark(worker);
    }
    void ready(JsonObject json){if(ready.compareAndSet(null,json.toString()))LockSupport.unpark(worker);}
    void close(GameplayTerrainBinding.Position position){checkpoint=position;closing=true;LockSupport.unpark(worker);}
    boolean finished(){return finished;}
    String failure(){return failure;}
    long writes(){return writes;}
    long strideWakes(){return strideWakes;}
    private boolean write(Path destination,String text)throws IOException,InterruptedException{
        Path temp=directory.resolve(destination.getFileName()+".tmp");
        Files.writeString(temp,text,StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
        long started=System.nanoTime();
        while(true){
            try{Files.move(temp,destination,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);return true;}
            catch(AccessDeniedException denied){
                long elapsed=System.nanoTime()-started;
                if(elapsed<0||elapsed>=100_000_000L)return false;
                // Only this file worker waits. Never refresh captured UTC or
                // sequence while retrying the same already-serialized bytes.
                Thread.sleep(5);
            }
        }
    }
    // Open at readiness, after the host activity has already produced a
    // valid camera. A wake is only a hint to re-read the snapshot. The
    // worker never shares coordinates or creates a Windows object itself.
    private WinNT.HANDLE openFirstStride(){
        if(!Platform.isWindows())return null;
        try{return Kernel32.INSTANCE.OpenEvent(WinNT.EVENT_MODIFY_STATE,false,"Local\\MineComeFirstStride_"+runId);}
        catch(RuntimeException|LinkageError unavailable){return null;}
    }
    private void run(){
        WinNT.HANDLE wake=null;
        try(var channel=GameplayExchange.connect(runId,GameplayExchange.Lane.POSE)){
            String published=null;
            while(true){
                // Observe close before draining so a close during I/O gets one final pass.
                boolean last=closing,retry=false;
                String signal=ready.getAndSet(null);
                if(signal!=null){
                    if(wake==null)wake=openFirstStride();
                    if(!write(directory.resolve("gameplay-movement-ready.json"),signal))
                        retry=ready.compareAndSet(null,signal);
                }
                Pending pending=latest.getAndSet(null);
                if(pending!=null){
                    String value=pending.value();
                    if(channel!=null?channel.writePose(value):write(pose,value)){
                        if(channel!=null)published=value;
                        writes++;
                        boolean notifyStep=pending.signal(channel!=null,System.currentTimeMillis());
                        if(notifyStep&&wake==null)wake=openFirstStride();
                        if(notifyStep&&wake!=null){
                            try{if(Kernel32.INSTANCE.SetEvent(wake)&&!pending.wake())strideWakes++;}
                            catch(RuntimeException|LinkageError ignored){ /* Bounded polling remains active. */ }
                        }
                    }else{
                        // If a newer observation is already available, send
                        // it immediately. Only a retry of the same bytes waits.
                        retry|=latest.updateAndGet(newer->Pending.combine(pending,newer))==pending;
                    }
                }
                if(last){
                    if(retry)throw new IOException("Last gameplay pose could not be committed");
                    if(checkpoint!=null)binding.checkpoint(checkpoint);
                    if(published!=null&&!write(pose,published))throw new IOException("Last gameplay pose could not be archived");
                    break;
                }
                // A signal between the empty check and park leaves a permit. Bursts
                // coalesce without queuing wakes or making game threads wait for I/O.
                if(!closing&&(retry||(latest.get()==null&&ready.get()==null)))
                    LockSupport.parkNanos(this,retry?10_000_000L:100_000_000L);
                if(Thread.interrupted())throw new InterruptedException();
            }
        }catch(Exception e){failure=e.toString();}finally{
            try{if(wake!=null)Kernel32.INSTANCE.CloseHandle(wake);}
            finally{finished=true;}
        }
    }
}

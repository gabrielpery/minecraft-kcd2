package dev.minecome.terrain;

import com.google.gson.JsonObject;
import dev.minecome.hud.GameplayExchange;
import dev.minecome.hud.GameplayHostWake;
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
    record Pending(String value,boolean wake,boolean walking){
        Pending(String value,boolean first){this(value,first,false);}
        Pending{if(wake)walking=false;}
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
    private volatile long strideWakes,pressAt;
    // Only the I/O worker touches the optional kernel event. A lost or
    // late notification leaves all normal polling and commits unchanged.
    void startPending(long now){pressAt=now;LockSupport.unpark(worker);}
    private static final long PRESS_NS=12_000_000L;
    GameplayMotionFiles(Path root,Path directory,GameplayTerrainBinding binding,String run)throws IOException{
        if(!run.matches("[0-9a-f]{32}"))throw new IOException("Invalid gameplay run");
        runId=run;
        this.directory=directory.toRealPath();
        if(!this.directory.startsWith(root.toRealPath().resolve("runtime/evidence")))throw new IOException("Movement files must stay in owned evidence");
        pose=this.directory.resolve("gameplay-pose.json");this.binding=binding;
        if(Files.exists(pose)||Files.exists(this.directory.resolve("gameplay-movement-ready.json")))throw new IOException("Movement output already exists");
    }
    void start(){worker=new Thread(this::run,"MineComeGameplayMotionFiles");worker.setDaemon(true);worker.start();}
    void pose(JsonObject json,boolean first){pose(json,first,false);}
    void pose(JsonObject json,boolean first,boolean walking){
        String text=json.toString();
        if(text.length()>poseLimit)throw new IllegalArgumentException("Pose bound");
        latest.accumulateAndGet(new Pending(text,first,walking),Pending::combine);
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
    private void run(){
        try(var wake=new GameplayHostWake(runId,true);
            var channel=GameplayExchange.connect(runId,GameplayExchange.Lane.POSE)){
            String published=null;
            long seenPress=0;
            boolean pendingStart=false;
            while(true){
                // Observe close before draining so a close during I/O gets one final pass.
                boolean last=closing,retry=false;
                String signal=ready.getAndSet(null);
                if(signal!=null){
                    wake.connect();
                    if(!write(directory.resolve("gameplay-movement-ready.json"),signal))
                        retry=ready.compareAndSet(null,signal);
                }
                long edge=pressAt,age=System.nanoTime()-edge;
                if(edge!=seenPress){
                    seenPress=edge;
                    if(channel!=null&&age>=0&&age<PRESS_NS)pendingStart=channel.startPending(true);
                }
                Pending pending=latest.getAndSet(null);
                if(pending!=null){
                    String value=pending.value();
                    if(channel!=null?channel.writePose(value):write(pose,value)){
                        if(channel!=null)published=value;
                        writes++;
                        // The host knows when it dispatched the *current*
                        // camera. Its last completed reply may be a frame old.
                        try{
                            if(pending.wake()){
                                wake.signal();
                            }else if(pending.walking()&&channel!=null&&channel.signalWalk())strideWakes++;
                        }catch(RuntimeException|LinkageError ignored){ /* Bounded polling remains active. */ }
                    }else{
                        // If a newer observation is already available, send
                        // it immediately. Only a retry of the same bytes waits.
                        retry|=latest.updateAndGet(newer->Pending.combine(pending,newer))==pending;
                    }
                }
                if(pendingStart&&(last||pending!=null&&pending.wake()||System.nanoTime()-seenPress>=PRESS_NS)){
                    channel.startPending(false);
                    pendingStart=false;
                }
                if(last){
                    if(retry)throw new IOException("Last gameplay pose could not be committed");
                    if(checkpoint!=null)binding.checkpoint(checkpoint);
                    if(published!=null&&!write(pose,published))throw new IOException("Last gameplay pose could not be archived");
                    break;
                }
                // A signal between the empty check and park leaves a permit.
                if(!closing&&seenPress==pressAt&&(retry||(latest.get()==null&&ready.get()==null))){
                    long wait=retry?10_000_000L:100_000_000L;
                    if(pendingStart)wait=Math.min(wait,PRESS_NS-(System.nanoTime()-seenPress));
                    if(wait>0)LockSupport.parkNanos(this,wait);
                }
                if(Thread.interrupted())throw new InterruptedException();
            }
        }catch(Exception e){failure=e.toString();}finally{
            finished=true;
        }
    }
}

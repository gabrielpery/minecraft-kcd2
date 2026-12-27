package dev.minecome.terrain;

import com.google.gson.JsonObject;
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
    private volatile String firstStride;
    private final GameplayTerrainBinding binding;
    private final AtomicReference<String> latest=new AtomicReference<>(),ready=new AtomicReference<>();
    private volatile boolean closing,finished;
    private volatile String failure;
    private volatile GameplayTerrainBinding.Position checkpoint;
    private Thread worker;private long writes;
    GameplayMotionFiles(Path root,Path directory,GameplayTerrainBinding binding,String run)throws IOException{
        if(!run.matches("[0-9a-f]{32}"))throw new IOException("Invalid gameplay run");
        runId=run;
        this.directory=directory.toRealPath();
        if(!this.directory.startsWith(root.toRealPath().resolve("runtime/evidence")))throw new IOException("Movement files must stay in owned evidence");
        pose=this.directory.resolve("gameplay-pose.json");this.binding=binding;
        if(Files.exists(pose)||Files.exists(this.directory.resolve("gameplay-movement-ready.json")))throw new IOException("Movement output already exists");
    }
    void start(){worker=new Thread(this::run,"MineComeGameplayMotionFiles");worker.setDaemon(true);worker.start();}
    void pose(JsonObject json,boolean first){
        String text=json.toString();
        if(text.length()>poseLimit)throw new IllegalArgumentException("Pose bound");
        // The same immutable reference must reach disk. If coalesced away,
        // the ordinary 20 Hz sample still follows the existing polling path.
        if(first)firstStride=text;
        latest.set(text);
        LockSupport.unpark(worker);
    }
    void ready(JsonObject json){if(ready.compareAndSet(null,json.toString()))LockSupport.unpark(worker);}
    void close(GameplayTerrainBinding.Position position){checkpoint=position;closing=true;LockSupport.unpark(worker);}
    boolean finished(){return finished;}
    String failure(){return failure;}
    long writes(){return writes;}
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
    // valid camera. A wake is only a hint to re-read the atomic file. The
    // worker never shares coordinates or creates a Windows object itself.
    private WinNT.HANDLE openFirstStride(){
        if(!Platform.isWindows())return null;
        try{return Kernel32.INSTANCE.OpenEvent(WinNT.EVENT_MODIFY_STATE,false,"Local\\MineComeFirstStride_"+runId);}
        catch(RuntimeException|LinkageError unavailable){return null;}
    }
    private void run(){
        WinNT.HANDLE wake=null;
        try{
            while(true){
                // Observe close before draining so a close during I/O gets one final pass.
                boolean last=closing,retry=false;
                String signal=ready.getAndSet(null);
                if(signal!=null){
                    if(wake==null)wake=openFirstStride();
                    if(!write(directory.resolve("gameplay-movement-ready.json"),signal))
                        retry=ready.compareAndSet(null,signal);
                }
                String value=latest.getAndSet(null);
                if(value!=null){
                    if(write(pose,value)){
                        writes++;
                        if(wake!=null&&value==firstStride){
                            try{Kernel32.INSTANCE.SetEvent(wake);}
                            catch(RuntimeException|LinkageError ignored){ /* Bounded polling remains active. */ }
                        }
                    }else retry|=latest.compareAndSet(null,value);
                }
                if(last){if(checkpoint!=null)binding.checkpoint(checkpoint);break;}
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

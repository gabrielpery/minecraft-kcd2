package dev.minecome.gameplay;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.minecome.hud.HudInputProtocol;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/** Constant-space latest server snapshot; all ongoing disk work stays off game threads. */
final class GameplayBlocksFiles {
    private record Frame(long revision,Map<GameplayBlocksLedger.Cell,String> cells,long sequence,long utc){}
    private final HudInputProtocol.Identity identity;
    private final GameplayBlocksLedger ledger;private final Path output;
    private final AtomicReference<Frame> latest=new AtomicReference<>();
    private final Thread worker;
    private long offeredRevision=-1; // Single server producer, independent of disk completion.
    private volatile boolean closing,finished;private volatile String failure;private volatile long writes,persistedRevision;
    GameplayBlocksFiles(Path root,Path evidence,GameplayBlocksLedger ledger,HudInputProtocol.Identity identity)throws IOException {
        this.identity=identity;
        this.ledger=ledger;var directory=evidence.toRealPath();if(!directory.startsWith(root.toRealPath().resolve("runtime/evidence")))throw new IOException("Block output outside evidence");
        output=directory.resolve("gameplay-blocks.json");if(Files.exists(output))throw new IOException("Block output already exists");persistedRevision=ledger.initialRevision;
        worker=new Thread(this::run,"MineComeGameplayBlocksFiles");worker.setDaemon(true);worker.start();
    }
    boolean needsSnapshot(long revision,boolean last){
        // Only the legacy block relay reads the file as a live heartbeat.
        // WorldBlocks reads the authoritative in-memory snapshot every tick.
        return !ledger.worldBlocks||last||revision!=offeredRevision;
    }
    void publish(long revision,Map<GameplayBlocksLedger.Cell,String> cells,long sequence,long utc){
        if(cells.size()>ledger.capacity)throw new IllegalArgumentException("Block snapshot too large");
        // Supply the exact server time, even when the writer is busy. Only
        // immutable positions and canonical state names cross this boundary.
        latest.set(new Frame(revision,Map.copyOf(cells),sequence,utc));
        offeredRevision=revision;
        LockSupport.unpark(worker);
    }
    private String encode(Frame frame,JsonArray entries){
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_blocks_v1");
        j.addProperty("run",identity.run());j.addProperty("world_id",ledger.save.id().toString());
        j.addProperty("target_pid",identity.targetPid());j.addProperty("target_start_filetime",Long.toUnsignedString(identity.targetStart()));
        j.addProperty("patch_run",ledger.surface.run());j.addProperty("patch_sha256",ledger.surface.sha256());
        j.addProperty("seq",frame.sequence());j.addProperty("utc_ms",frame.utc());
        j.addProperty("revision",frame.revision());j.add("blocks",entries);
        return j.toString();
    }
    void close(){closing=true;LockSupport.unpark(worker);}
    boolean finished(){return finished;}String failure(){return failure;}long writes(){return writes;}long persistedRevision(){return persistedRevision;}
    static void atomic(Path path,String json,int maxBytes)throws IOException,InterruptedException {
        byte[] bytes=json.getBytes(StandardCharsets.UTF_8);
        if(bytes.length>maxBytes)throw new IOException("Block snapshot too large");
        var temp=path.resolveSibling(path.getFileName()+".tmp");
        Files.write(temp,bytes,LinkOption.NOFOLLOW_LINKS,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
        long start=System.nanoTime();while(true){try{Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);return;}
            catch(AccessDeniedException error){if(System.nanoTime()-start>=100_000_000L)throw error;Thread.sleep(5);}}
    }
    private void run(){
        try{
            while(true){
                var frame=latest.getAndSet(null);
                if(frame==null){
                    if(closing){
                        if(latest.get()==null)break;
                        continue;
                    }
                    // A notification just before park leaves a permit. Always
                    // check the slot again on wake, including during shutdown.
                    LockSupport.park(this);
                    if(Thread.interrupted())throw new InterruptedException("Block writer interrupted");
                    continue;
                }
                JsonArray entries;
                if(frame.revision()!=persistedRevision){
                    entries=ledger.persist(frame.revision(),frame.cells());
                    persistedRevision=frame.revision();
                }else entries=GameplayBlocksLedger.blocks(frame.cells());
                atomic(output,encode(frame,entries),ledger.maxBytes);
                writes++;
            }
        }catch(Exception error){failure=error.toString();}
        finally{finished=true;}
    }
}

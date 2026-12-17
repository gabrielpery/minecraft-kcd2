package dev.minecome.gameplay;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/** Constant-space latest server snapshot; all ongoing disk work stays off game threads. */
final class GameplayBlocksFiles {
    private record Frame(long revision,Map<GameplayBlocksLedger.Cell,String> cells,String json){}
    private final GameplayBlocksLedger ledger;private final Path output;
    private final AtomicReference<Frame> latest=new AtomicReference<>();
    private final Thread worker;
    private long offeredRevision=-1; // Single server producer, independent of disk completion.
    private volatile boolean closing,finished;private volatile String failure;private volatile long writes,persistedRevision;
    GameplayBlocksFiles(Path root,Path evidence,GameplayBlocksLedger ledger)throws IOException {
        this.ledger=ledger;var directory=evidence.toRealPath();if(!directory.startsWith(root.toRealPath().resolve("runtime/evidence")))throw new IOException("Block output outside evidence");
        output=directory.resolve("gameplay-blocks.json");if(Files.exists(output))throw new IOException("Block output already exists");persistedRevision=ledger.initialRevision;
        worker=new Thread(this::run,"MineComeGameplayBlocksFiles");worker.setDaemon(true);worker.start();
    }
    boolean needsSnapshot(long revision,boolean last){
        // Only the legacy block relay reads the file as a live heartbeat.
        // WorldBlocks reads the authoritative in-memory snapshot every tick.
        return !ledger.worldBlocks||last||revision!=offeredRevision;
    }
    void publish(long revision,Set<GameplayBlocksLedger.Cell> cells,String json){publish(revision,GameplayBlocksLedger.stones(cells),json);}
    void publish(long revision,Map<GameplayBlocksLedger.Cell,String> cells,String json){
        if(json.length()>GameplayBlocksLedger.MAX_BYTES)throw new IllegalArgumentException("Block snapshot too large");
        latest.set(new Frame(revision,Map.copyOf(cells),json));
        offeredRevision=revision;
        LockSupport.unpark(worker);
    }
    void close(){closing=true;LockSupport.unpark(worker);}
    boolean finished(){return finished;}String failure(){return failure;}long writes(){return writes;}long persistedRevision(){return persistedRevision;}
    static void atomic(Path path,String json)throws IOException,InterruptedException {
        var temp=path.resolveSibling(path.getFileName()+".tmp");Files.writeString(temp,json,StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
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
                if(frame.revision()!=persistedRevision){
                    ledger.persist(frame.revision(),frame.cells());
                    persistedRevision=frame.revision();
                }
                atomic(output,frame.json());
                writes++;
            }
        }catch(Exception error){failure=error.toString();}
        finally{finished=true;}
    }
}

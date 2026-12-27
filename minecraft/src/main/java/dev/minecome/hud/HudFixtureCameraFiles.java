package dev.minecome.hud;

import java.io.IOException;
import java.nio.file.*;

/** Fixture-only atomic replacement; a blocked publication never retimestamps a sample. */
final class HudFixtureCameraFiles {
    static final long RETRY_NS=100_000_000L;
    private HudFixtureCameraFiles(){}
    /** False drops this publication after the bounded wait; the caller still owns its temporary file. */
    static boolean replace(Path temporary,Path target)throws IOException,InterruptedException{
        long started=System.nanoTime();
        int conflicts=0;
        while(true){
            try{
                Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                return true;
            }catch(AccessDeniedException denied){
                long elapsed=System.nanoTime()-started;
                if(elapsed<0 || elapsed>=RETRY_NS)return false;
                // Keep the same sequence, source UTC and reader deadline.
                // Avoid synchronizing every retry with a 5 ms polling reader.
                long pause=(1+conflicts++%4)*1_000_000L;
                java.util.concurrent.TimeUnit.NANOSECONDS.sleep(Math.min(pause,RETRY_NS-elapsed));
            }
        }
    }
}

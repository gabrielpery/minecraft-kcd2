package dev.minecome.terrain;

import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.locks.LockSupport;

/** Reader for Test-GameplayScenerySharing.ps1. No Minecraft or native window. */
public final class GameplayScenerySharingReader {
    public static void main(String[] args)throws Exception{
        int target=Integer.parseInt(args[0]);
        Path file=Path.of("host-scenery.json"),done=Path.of("writer.done");
        var reader=new GameplayTerrainAdmission.TileReader(4096);
        String first=reader.changed(file);
        if(!first.contains("\"sample\":1,")||!first.contains("\"utc_ms\":100001,"))throw new AssertionError("Unexpected first sample");
        int changes=0,last=1,unavailable=0;
        long deadline=System.nanoTime()+90_000_000_000L;
        Files.createFile(Path.of("reader.ready"));
        while(System.nanoTime()<deadline){
            boolean finished=Files.exists(done);
            try{
                String value=reader.changed(file);
                if(value!=null){
                    String key="\"sample\":";
                    int start=value.indexOf(key)+key.length();
                    int sample=Integer.parseInt(value.substring(start,value.indexOf(',',start)));
                    String expected=first.replace("\"sample\":1,",key+sample+",")
                            .replace("\"utc_ms\":100001,","\"utc_ms\":"+(100000+sample)+",");
                    if(sample<=last||sample>target||!expected.equals(value))
                        throw new AssertionError("Torn, retimed or reordered sample "+sample);
                    last=sample;
                    changes++;
                }
            }catch(FileSystemException busy){unavailable++;}
            if(finished)break;
            // Increase contention well beyond normal gameplay without a busy loop.
            LockSupport.parkNanos(100_000);
        }
        System.out.println("SCENERY_READ changes="+changes+" last="+last+" temporarily_unavailable="+unavailable);
        if(changes<20||last!=target||!Files.exists(done))throw new AssertionError("Missing overlap, final publication or shutdown");
    }
}

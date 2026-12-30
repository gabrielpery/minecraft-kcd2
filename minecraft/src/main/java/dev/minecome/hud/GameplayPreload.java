package dev.minecome.hud;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinError;
import com.sun.jna.platform.win32.WinNT;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/** Load guest resources during KCD startup, without opening the save. Only
 * the current launcher may release the wait after its normal player probe. */
final class GameplayPreload {
    private final Path parent;
    private final int ownerPid,targetPid;
    private final long ownerStart,targetStart;
    private final byte[] expected;
    private final long started=System.nanoTime();
    private static final long CHECK_INTERVAL=500_000_000L;
    private long lastCheck=started-CHECK_INTERVAL;
    private boolean waiting;

    GameplayPreload(Path parent,String owner,String run,int targetPid,long targetStart){
        if(!owner.matches("[1-9][0-9]{0,9}-[1-9][0-9]{0,18}")||!run.matches("[a-f0-9]{32}")||
                targetPid<=0||targetStart<=0)throw new IllegalArgumentException("Invalid Play preload identity");
        this.parent=parent;
        int split=owner.indexOf('-');
        ownerPid=Integer.parseInt(owner.substring(0,split));
        ownerStart=Long.parseLong(owner.substring(split+1));
        this.targetPid=targetPid;
        this.targetStart=targetStart;
        expected=("MineComePlay1 "+run+" "+owner+" "+targetPid+"-"+targetStart).getBytes(StandardCharsets.US_ASCII);
    }

    static final class Closed extends IOException {
        Closed(String process){super(process+" closed");}
    }
    private static void requireAlive(String label,int pid,long start) throws IOException {
        var api=Kernel32.INSTANCE;
        var process=api.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION|WinNT.SYNCHRONIZE,false,pid);
        if(process==null){
            int error=api.GetLastError();
            if(error==WinError.ERROR_INVALID_PARAMETER)throw new Closed(label);
            throw new IOException(label+" identity unavailable, Windows error "+error);
        }
        try{
            int state=api.WaitForSingleObject(process,0);
            if(state==0||HudInputReader.creation(api,process)!=start)throw new Closed(label);
            if(state!=WinError.WAIT_TIMEOUT)throw new IOException(label+" lifetime check failed");
        }finally{api.CloseHandle(process);}
    }
    void checkOwners(long now,boolean force) throws IOException {
        if(!force&&now-lastCheck<CHECK_INTERVAL)return;
        requireAlive("Play launcher",ownerPid,ownerStart);
        requireAlive("KCD2",targetPid,targetStart);
        lastCheck=now;
    }

    // Native input already owns the game heartbeat after activation. Its
    // survival says nothing about the terminal that owns the movement host.
    void checkLauncher(long now) throws IOException {
        if(now-lastCheck<CHECK_INTERVAL)return;
        requireAlive("Play launcher",ownerPid,ownerStart);
        lastCheck=now;
    }

    boolean ready(boolean hidden,long now) throws IOException {
        if(!hidden)throw new IOException("Preloaded Minecraft window lost isolation");
        if(now-started>=250_000_000_000L)throw new IOException("KCD2 world did not finish loading");
        Path signal=parent.resolve("play-world.ready");
        boolean available=Files.exists(signal,LinkOption.NOFOLLOW_LINKS);
        checkOwners(now,!waiting||available);
        if(!waiting){
            Files.write(parent.resolve("play-resources.ready"),expected,StandardOpenOption.CREATE_NEW);
            waiting=true;
        }
        if(!available)return false;
        if(!Files.isRegularFile(signal,LinkOption.NOFOLLOW_LINKS))throw new IOException("Unexpected Play signal type");
        try(var in=Files.newInputStream(signal,LinkOption.NOFOLLOW_LINKS)){
            if(!Arrays.equals(expected,in.readNBytes(expected.length+1)))
                throw new IOException("Play world identity differs");
        }
        return true;
    }
}

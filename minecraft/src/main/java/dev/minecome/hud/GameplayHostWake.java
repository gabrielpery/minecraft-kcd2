package dev.minecome.hud;

import com.sun.jna.Platform;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinNT;

/** Optional notification to the one console owner. Only the immutable
 * file or shared slot, never the event, authorizes a pose or action.
 * Each publishing worker holds and closes its own handle. */
public final class GameplayHostWake implements AutoCloseable {
    private final String name;
    private WinNT.HANDLE handle;
    private boolean closed;
    private long sent;
    public GameplayHostWake(String run,boolean enabled){
        name=enabled&&Platform.isWindows()&&run!=null&&run.matches("[0-9a-f]{32}")
                ?"Local\\MineComeFirstStride_"+run:null;
    }
    // Same Windows auto-reset event as GameplayPoseSignal in
    // GameplayToolsConnection.cs. Never create it from the guest.
    public void connect(){
        if(name==null||closed||handle!=null)return;
        try{handle=Kernel32.INSTANCE.OpenEvent(WinNT.EVENT_MODIFY_STATE,false,name);}
        catch(RuntimeException|LinkageError ignored){ /* host still polls */ }
    }
    public boolean signal(){
        connect();
        try{
            if(handle!=null&&Kernel32.INSTANCE.SetEvent(handle)){sent++;return true;}
        }catch(RuntimeException|LinkageError ignored){ /* optional hint */ }
        return false;
    }
    public long sent(){return sent;}
    @Override public void close(){
        closed=true;
        var old=handle;handle=null;
        if(old!=null)try{Kernel32.INSTANCE.CloseHandle(old);}
        catch(RuntimeException|LinkageError ignored){ /* no second close */ }
    }
}

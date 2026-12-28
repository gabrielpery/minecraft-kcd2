// SPDX-License-Identifier: GPL-3.0-or-later
package dev.minecome.hud;

import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinError;
import com.sun.jna.platform.win32.WinNT;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * One worker owns each handle. scripts/GameplayExchange.cs owns the named
 * objects. The shared records contain the same bounded UTF-8 snapshots as
 * the file transport. Passing the transport checks confers no input or
 * movement authority. Each reader still validates its own complete payload.
 */
public final class GameplayExchange implements AutoCloseable {
    public enum Lane { POSE, AIM, VIEW }
    private static final int HEADER=16,POSE_BYTES=20480,CAMERA_BYTES=4096;
    private static final int POSE_MAGIC=0x3150434D,CAMERA_MAGIC=0x3143434D;
    private static final int MAX_GENERATION=10_000_000;
    private final Kernel32 api;
    private final Lane lane;
    private WinNT.HANDLE mapping,mutex,changed;
    private Pointer view;
    private int generation;

    public static GameplayExchange connect(String run,Lane lane)throws IOException {
        if(!Boolean.getBoolean("minecome.gameplayExchange"))return null;
        if(!Platform.isWindows()||run==null||!run.matches("[a-f0-9]{32}")||lane==null)
            throw new IOException("Invalid gameplay exchange request");
        return new GameplayExchange(run,lane);
    }

    private GameplayExchange(String run,Lane lane)throws IOException {
        this.lane=lane;
        boolean pose=lane==Lane.POSE;
        String name=(pose?"Local\\MineComeMotionV1_":"Local\\MineComeCameraV1_")+run;
        int access=pose?WinNT.FILE_MAP_READ|WinNT.FILE_MAP_WRITE:WinNT.FILE_MAP_READ;
        api=Kernel32.INSTANCE;
        boolean opened=false;
        try{
            mapping=api.OpenFileMapping(access,false,name);
            if(mapping==null)throw new IOException("Missing gameplay exchange "+lane);
            mutex=api.OpenMutex(WinNT.SYNCHRONIZE|WinNT.MUTEX_MODIFY_STATE,false,name+"_lock");
            if(mutex==null)throw new IOException("Missing gameplay exchange lock");
            if(pose){
                // Optional. An older host still polls the committed mapping.
                changed=api.OpenEvent(WinNT.EVENT_MODIFY_STATE,false,name+"_walk");
            }else{
                changed=api.OpenEvent(WinNT.SYNCHRONIZE,false,name+(lane==Lane.AIM?"_aim":"_view"));
                if(changed==null)throw new IOException("Missing gameplay camera event");
            }
            view=api.MapViewOfFile(mapping,access,0,0,HEADER+(pose?POSE_BYTES:2*CAMERA_BYTES));
            if(view==null)throw new IOException("Cannot map gameplay exchange");
            opened=true;
        }finally{if(!opened)close();}
    }

    private boolean acquire(int milliseconds)throws IOException {
        int result=api.WaitForSingleObject(mutex,milliseconds);
        if(result==WinBase.WAIT_OBJECT_0)return true;
        if(result==WinError.WAIT_TIMEOUT)return false;
        if(result==WinBase.WAIT_ABANDONED)api.ReleaseMutex(mutex);
        throw new IOException("Gameplay exchange lock lost");
    }

    private void release()throws IOException {
        if(!api.ReleaseMutex(mutex))throw new IOException("Gameplay exchange release failed");
    }

    public boolean writePose(String value)throws IOException {
        if(lane!=Lane.POSE||view==null)throw new IOException("No gameplay pose writer");
        byte[] bytes=value.getBytes(StandardCharsets.UTF_8);
        if(bytes.length<2||bytes.length>POSE_BYTES)throw new IOException("Pose byte limit");
        if(!acquire(5))return false;
        try{
            if(view.getInt(0)!=POSE_MAGIC||view.getInt(4)!=generation||generation>=MAX_GENERATION||view.getInt(12)!=0)
                throw new IOException("Unexpected gameplay pose writer state");
            view.write(HEADER,bytes,0,bytes.length);
            view.setInt(8,bytes.length);
            view.setInt(4,++generation);
            return true;
        }finally{release();}
    }
    /** Schedule a read only after the worker committed a continuing stride.
     * Startup and first-step signals use a separate event on both transports. */
    public boolean signalWalk(){
        return lane==Lane.POSE&&changed!=null&&generation>0&&api.SetEvent(changed);
    }
    public byte[] readCamera()throws IOException {
        if(lane==Lane.POSE||view==null)throw new IOException("No gameplay camera reader");
        if(!acquire(2))return null;
        try{
            int next=view.getInt(4),aim=view.getInt(8),camera=view.getInt(12);
            if(view.getInt(0)!=CAMERA_MAGIC||next<generation||next>MAX_GENERATION||
                    (next==0?aim!=0||camera!=0:aim<2||aim>CAMERA_BYTES||camera<2||camera>CAMERA_BYTES))
                throw new IOException("Invalid gameplay camera snapshot");
            if(next==generation)return null;
            byte[] value=lane==Lane.AIM?view.getByteArray(HEADER,aim):view.getByteArray(HEADER+CAMERA_BYTES,camera);
            generation=next;
            return value;
        }finally{release();}
    }

    /** A missed or coalesced wake must not suppress the periodic read. */
    public boolean awaitCamera(int milliseconds)throws IOException {
        if(lane==Lane.POSE||changed==null||milliseconds<1||milliseconds>100)throw new IOException("Invalid camera wait");
        int result=api.WaitForSingleObject(changed,milliseconds);
        if(result==WinBase.WAIT_OBJECT_0)return true;
        if(result==WinError.WAIT_TIMEOUT)return false;
        throw new IOException("Gameplay camera notification failed");
    }

    @Override public void close()throws IOException {
        boolean done=true;
        if(view!=null){done=api.UnmapViewOfFile(view);view=null;}
        if(changed!=null){done&=api.CloseHandle(changed);changed=null;}
        if(mutex!=null){done&=api.CloseHandle(mutex);mutex=null;}
        if(mapping!=null){done&=api.CloseHandle(mapping);mapping=null;}
        if(!done)throw new IOException("Gameplay exchange cleanup incomplete");
    }
}

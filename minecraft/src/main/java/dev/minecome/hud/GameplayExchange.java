// SPDX-License-Identifier: GPL-3.0-or-later
package dev.minecome.hud;

import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinError;
import com.sun.jna.platform.win32.WinNT;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * One worker owns each handle. scripts/GameplayExchange.cs owns the named
 * objects. The shared records contain the same bounded UTF-8 snapshots as
 * the file transport. Passing the transport checks confers no input or
 * movement authority. Each reader still validates its own complete payload.
 */
public final class GameplayExchange implements AutoCloseable {
    public enum Lane { POSE, AIM, VIEW, PROJECTILES }
    private static final int HEADER=16,POSE_BYTES=20480,CAMERA_BYTES=4096;
    private static final int POSE_MAGIC=0x3150434D,CAMERA_MAGIC=0x3143434D;
    // MCF1: magic, request seq/size, reply seq/size, consumed reply seq,
    // then the 16 run bytes in hexadecimal display order. Two fixed slots.
    private static final int FLIGHT_MAGIC=0x3146434D,FLIGHT_HEADER=40,REQUEST_BYTES=8192,REPLY_BYTES=131072;
    private static final int REPLY_OFFSET=FLIGHT_HEADER+REQUEST_BYTES;
    private static final int MAX_GENERATION=10_000_000;
    private final Kernel32 api;
    private final Lane lane;
    private WinNT.HANDLE mapping,mutex,changed,requestReady,startPending;
    private Pointer view;
    private int generation;
    private final byte[] flightRun,flightBuffer;
    private byte[] submitted,received;
    private int consumed;

    public static GameplayExchange connect(String run,Lane lane)throws IOException {
        if(!Boolean.getBoolean("minecome.gameplayExchange"))return null;
        if(!Platform.isWindows()||run==null||!run.matches("[a-f0-9]{32}")||lane==null)
            throw new IOException("Invalid gameplay exchange request");
        return new GameplayExchange(run,lane);
    }

    private GameplayExchange(String run,Lane lane)throws IOException {
        this.lane=lane;
        boolean pose=lane==Lane.POSE,flight=lane==Lane.PROJECTILES;
        flightRun=flight?HexFormat.of().parseHex(run):null;
        flightBuffer=flight?new byte[REPLY_BYTES]:null;
        if(flight)submitted=received=new byte[0];
        String name=(flight?"Local\\MineComeFlightV1_":pose?"Local\\MineComeMotionV1_":"Local\\MineComeCameraV1_")+run;
        int access=pose||flight?WinNT.FILE_MAP_READ|WinNT.FILE_MAP_WRITE:WinNT.FILE_MAP_READ;
        api=Kernel32.INSTANCE;
        boolean opened=false;
        try{
            mapping=api.OpenFileMapping(access,false,name);
            if(mapping==null)throw new IOException("Missing gameplay exchange "+lane);
            mutex=api.OpenMutex(WinNT.SYNCHRONIZE|WinNT.MUTEX_MODIFY_STATE,false,name+"_lock");
            if(mutex==null)throw new IOException("Missing gameplay exchange lock");
            if(flight){
                changed=api.OpenEvent(WinNT.SYNCHRONIZE,false,name+"_reply");
                requestReady=api.OpenEvent(WinNT.EVENT_MODIFY_STATE,false,name+"_request");
            }else if(pose){
                // Optional. An older host still polls the committed mapping.
                changed=api.OpenEvent(WinNT.EVENT_MODIFY_STATE,false,name+"_walk");
                startPending=api.OpenEvent(WinNT.EVENT_MODIFY_STATE,false,name+"_starting");
            }else{
                changed=api.OpenEvent(WinNT.SYNCHRONIZE,false,name+(lane==Lane.AIM?"_aim":"_view"));
                if(changed==null)throw new IOException("Missing gameplay camera event");
            }
            int size=flight?REPLY_OFFSET+REPLY_BYTES:HEADER+(pose?POSE_BYTES:2*CAMERA_BYTES);
            view=api.MapViewOfFile(mapping,access,0,0,size);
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
    /** Optional, worker-owned Win32 auto-reset event (JNA platform 5.14
     * Kernel32.OpenEvent/SetEvent/ResetEvent). Carries no pose or input. */
    public boolean startPending(boolean active){
        if(lane!=Lane.POSE||startPending==null||generation==0)return false;
        try{return active?api.SetEvent(startPending):api.ResetEvent(startPending);}
        catch(RuntimeException|LinkageError ignored){return false;}
    }
    public byte[] readCamera()throws IOException {
        if((lane!=Lane.AIM&&lane!=Lane.VIEW)||view==null)throw new IOException("No gameplay camera reader");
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
        if((lane!=Lane.AIM&&lane!=Lane.VIEW)||changed==null||milliseconds<1||milliseconds>100)throw new IOException("Invalid camera wait");
        int result=api.WaitForSingleObject(changed,milliseconds);
        if(result==WinBase.WAIT_OBJECT_0)return true;
        if(result==WinError.WAIT_TIMEOUT)return false;
        throw new IOException("Gameplay camera notification failed");
    }

    private boolean unchanged(int offset,byte[] expected){
        if(expected.length==0)return true;
        view.read(offset,flightBuffer,0,expected.length);
        return Arrays.equals(expected,0,expected.length,flightBuffer,0,expected.length);
    }
    // The worker, never the render or simulation thread, owns this lane.
    // Verify both slots while locked, including on a same-sequence retry.
    private int nextReplySize()throws IOException {
        int reply=view.getInt(12),size=view.getInt(16);
        if(view.getInt(0)!=FLIGHT_MAGIC||!unchanged(24,flightRun)||view.getInt(4)!=generation||
                view.getInt(8)!=submitted.length||!unchanged(FLIGHT_HEADER,submitted)||
                reply<consumed||reply>generation||view.getInt(20)!=consumed||
                (reply==0?size!=0:size<1||size>REPLY_BYTES)||
                (reply==consumed&&(size!=received.length||!unchanged(REPLY_OFFSET,received))))
            throw new IOException("Invalid or changed projectile exchange");
        return reply==consumed?0:size;
    }
    public synchronized boolean writeProjectile(long sequence,String request)throws IOException {
        if(lane!=Lane.PROJECTILES||view==null||sequence<1||sequence>MAX_GENERATION||
                sequence<generation||sequence>generation+1||request==null||request.isEmpty()||
                request.length()>REQUEST_BYTES)throw new IOException("Invalid projectile request");
        var encoded=StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(request));
        if(encoded.remaining()>REQUEST_BYTES)throw new IOException("Projectile request byte limit");
        byte[] bytes=new byte[encoded.remaining()];encoded.get(bytes);
        if(sequence==generation?!Arrays.equals(bytes,submitted):generation!=consumed)
            throw new IOException("Changed or unacknowledged projectile request");
        if(!acquire(2))return false;
        try{
            nextReplySize();
            if(sequence==generation)return true;
            view.write(FLIGHT_HEADER,bytes,0,bytes.length);
            view.setInt(8,bytes.length);
            view.setInt(4,(int)sequence);
            submitted=bytes;
            generation=(int)sequence;
        }finally{release();}
        // This optional hint belongs to a *new*, committed generation.
        // Signal after releasing the lock so a woken reader can take it.
        // The host still polls and validates every message on its own.
        if(requestReady!=null)api.SetEvent(requestReady);
        return true;
    }
    public synchronized String readProjectileReply()throws IOException {
        if(lane!=Lane.PROJECTILES||view==null)throw new IOException("No projectile reader");
        if(!acquire(0))return null;
        try{
            int size=nextReplySize();
            if(size==0)return null;
            byte[] data=view.getByteArray(REPLY_OFFSET,size);
            String reply=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            view.setInt(20,generation);
            received=data;
            consumed=generation;
            return reply;
        }finally{release();}
    }
    /** The auto-reset event is a hint. A timeout must still lead to a read. */
    public synchronized boolean awaitProjectileReply(int milliseconds)throws IOException {
        if(lane!=Lane.PROJECTILES||view==null||milliseconds<1||milliseconds>100)
            throw new IOException("Invalid projectile wait");
        if(changed==null){
            try{Thread.sleep(milliseconds);}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("Interrupted projectile wait",e);}
            return false;
        }
        int result=api.WaitForSingleObject(changed,milliseconds);
        if(result==WinBase.WAIT_OBJECT_0)return true;
        if(result==WinError.WAIT_TIMEOUT)return false;
        throw new IOException("Projectile notification failed");
    }

    @Override public synchronized void close()throws IOException {
        boolean done=true;
        if(view!=null){done=api.UnmapViewOfFile(view);view=null;}
        if(startPending!=null){done&=api.CloseHandle(startPending);startPending=null;}
        if(changed!=null){done&=api.CloseHandle(changed);changed=null;}
        if(requestReady!=null){done&=api.CloseHandle(requestReady);requestReady=null;}
        if(mutex!=null){done&=api.CloseHandle(mutex);mutex=null;}
        if(mapping!=null){done&=api.CloseHandle(mapping);mapping=null;}
        if(!done)throw new IOException("Gameplay exchange cleanup incomplete");
    }
}

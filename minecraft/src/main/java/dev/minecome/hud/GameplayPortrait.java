// SPDX-License-Identifier: GPL-3.0-or-later
package dev.minecome.hud;

import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinNT;
import net.minecraft.util.math.Vec3d;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HexFormat;

/** Optional portrait input. One render thread owns the read-only view and its lifetime. */
final class GameplayPortrait implements AutoCloseable {
    record Sample(int shot,long utc,Vec3d head,Vec3d forward,Vec3d up,double fov,Vec3d body,Vec3d gaze){}
    private static final int SIZE=128,MAGIC=0x31504344;
    private static final VarHandle INTS=MethodHandles.byteBufferViewVarHandle(int[].class,ByteOrder.LITTLE_ENDIAN);
    private final Kernel32 api=Kernel32.INSTANCE;
    private final byte[] run;
    private WinNT.HANDLE mapping;
    private Pointer view;
    private ByteBuffer frame;

    private GameplayPortrait(String run){this.run=HexFormat.of().parseHex(run);}

    static GameplayPortrait connect(String run){
        if(run==null||!run.matches("[0-9a-f]{32}"))return null;
        GameplayPortrait reader=null;
        boolean opened=false;
        try{
            if(!Platform.isWindows())return null;
            reader=new GameplayPortrait(run);
            reader.mapping=reader.api.OpenFileMapping(WinNT.FILE_MAP_READ,false,"Local\\MineComePortraitV1_"+run);
            if(reader.mapping==null)return null;
            reader.view=reader.api.MapViewOfFile(reader.mapping,WinNT.FILE_MAP_READ,0,0,SIZE);
            if(reader.view==null)return null;
            reader.frame=reader.view.getByteBuffer(0,SIZE).asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
            // The compositor may advertise capability after Minecraft attaches.
            opened=matches(reader.frame,reader.run);
            return opened?reader:null;
        }catch(RuntimeException|LinkageError unavailable){return null;}
        finally{if(!opened&&reader!=null)reader.close();}
    }

    Sample read(long nowUtc){
        if(frame==null)return null;
        int before=(int)INTS.getAcquire(frame,4);
        return sample(frame,run,before,nowUtc);
    }

    private static boolean matches(ByteBuffer frame,byte[] run){
        if(frame.limit()!=SIZE||frame.getInt(0)!=MAGIC||run.length!=16)return false;
        for(int i=0;i<16;++i)if(frame.get(112+i)!=run[i])return false;
        return true;
    }

    // One attempt, no wait or retry. The first acquire precedes all payload
    // loads. The second fence keeps them before the final sequence check.
    static Sample sample(ByteBuffer frame,byte[] run,int before,long nowUtc){
        if(before<=0||(before&1)!=0||!matches(frame,run)||frame.getInt(104)!=1)return null;
        int shot=frame.getInt(8);
        long utc=frame.getLong(16);
        if(shot<1||shot>10_000_000||nowUtc<=0||utc<=0||nowUtc-utc>200||nowUtc-utc< -20)return null;
        var head=vector(frame,24);
        var forward=vector(frame,36);
        var up=vector(frame,48);
        float fov=frame.getFloat(60);
        var body=vector(frame,64);
        var gaze=vector(frame,76);
        VarHandle.acquireFence();
        if((int)INTS.getAcquire(frame,4)!=before)return null;
        // Positive bounds also reject NaN and infinity in every component.
        double distance=head.length(),fn=forward.length(),un=up.length();
        if(!(distance>=.35f&&distance<=15&&fov>=.12f&&fov<=2.3f&&
                unit(fn)&&unit(un)&&unit(body.length())&&unit(gaze.length())&&
                Math.abs(forward.dotProduct(up))<=.025f*fn*un))return null;
        return new Sample(shot,utc,head,forward,up,fov,body,gaze);
    }

    private static boolean unit(double length){return Math.abs(length-1)<=.025f;}
    private static Vec3d vector(ByteBuffer frame,int offset){
        return new Vec3d(frame.getFloat(offset),frame.getFloat(offset+8),-frame.getFloat(offset+4));
    }

    @Override public void close(){
        frame=null;
        try{if(view!=null)api.UnmapViewOfFile(view);}
        finally{
            view=null;
            if(mapping!=null){api.CloseHandle(mapping);mapping=null;}
        }
    }
}

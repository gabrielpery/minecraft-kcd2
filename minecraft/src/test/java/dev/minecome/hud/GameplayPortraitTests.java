// SPDX-License-Identifier: GPL-3.0-or-later
package dev.minecome.hud;

import com.sun.jna.Platform;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinError;
import com.sun.jna.platform.win32.WinNT;
import net.minecraft.util.math.Vec3d;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HexFormat;
import java.util.UUID;

final class GameplayPortraitTests {
    private static final long NOW=1_810_000_000_000L;
    private static final byte[] RUN=HexFormat.of().parseHex("0123456789abcdef20406080a0c0e0ff");
    private static int checks;
    private static void check(boolean ok,String reason){checks++;if(!ok)throw new AssertionError(reason);}
    private static ByteBuffer frame(){
        var b=ByteBuffer.allocateDirect(128).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x31504344).putInt(2).putInt(17).putInt(-1).putLong(NOW);
        for(float f:new float[]{1,-2,3, 0,1,0, 0,0,1, 1.2f, -1,0,0, .6f,0,.8f})b.putFloat(f);
        b.putInt(104,1).put(112,RUN);
        return b;
    }
    private static GameplayPortrait.Sample read(ByteBuffer b){
        return GameplayPortrait.sample(b,RUN,b.getInt(4),NOW);
    }
    private static boolean vector(Vec3d v,double x,double y,double z){
        return Math.abs(v.x-x)<1e-6&&Math.abs(v.y-y)<1e-6&&Math.abs(v.z-z)<1e-6;
    }

    static int run(){
        checks=0;
        var front=new GameplayPortrait.Sample(1,NOW,new Vec3d(-1.076,.134,.324),
                new Vec3d(-.989,.107,.106),new Vec3d(.106,.994,-.009),.61,
                new Vec3d(.898,0,-.439),new Vec3d(.858,-.202,-.472));
        var model=GameplayPortraitRenderer.place(front);
        check(model!=null&&model.scale()>.35&&model.scale()<.5&&model.pitch()>10&&model.pitch()<14,
                "Tachov close-up fits the cinematic frame and looks down at the seated speaker");
        check(GameplayPortraitRenderer.place(new GameplayPortrait.Sample(2,NOW,front.head(),front.forward().negate(),
                front.up(),front.fov(),front.body(),front.gaze()))==null,"reverse shot stays native");
        check(GameplayPortraitRenderer.place(new GameplayPortrait.Sample(3,NOW,front.head(),front.forward(),
                front.up(),front.fov(),front.body().negate(),front.gaze()))==null,"no duplicate actor over the shoulder");
        var sample=read(frame());
        check(sample!=null&&sample.shot()==17&&sample.utc()==NOW&&sample.fov()==1.2f,"shot fields ignoring native ACK");
        check(vector(sample.head(),1,3,2)&&vector(sample.forward(),0,0,-1)&&vector(sample.up(),0,1,0)&&
                vector(sample.body(),-1,0,0)&&vector(sample.gaze(),.6,.8,0),"all native axes converted");
        check(read(frame().limit(127))==null&&read(frame().putInt(0,1))==null,"bad header");
        for(int i=0;i<RUN.length;i++)check(read(frame().put(112+i,(byte)~RUN[i]))==null,"foreign run byte "+i);
        for(int seq:new int[]{-2,0,1,3})check(read(frame().putInt(4,seq))==null,"unpublished or busy sequence");
        check(GameplayPortrait.sample(frame().putInt(4,4),RUN,2,NOW)==null,"changed sequence");
        check(read(frame().putInt(104,0))==null&&read(frame().putInt(104,2))==null,"present capability required");
        for(int shot:new int[]{0,-1,10_000_001})check(read(frame().putInt(8,shot))==null,"withdrawn or invalid shot");
        check(read(frame().putInt(8,1))!=null&&read(frame().putInt(8,10_000_000))!=null,"shot endpoints");
        for(long utc:new long[]{0,Long.MIN_VALUE,Long.MAX_VALUE,NOW-201,NOW+21})
            check(read(frame().putLong(16,utc))==null,"invalid sample clock");
        check(read(frame().putLong(16,NOW-200))!=null&&read(frame().putLong(16,NOW+20))!=null,"clock endpoints");
        for(int offset=24;offset<88;offset+=4)
            for(float bad:new float[]{Float.NaN,Float.NEGATIVE_INFINITY,Float.POSITIVE_INFINITY})
                check(read(frame().putFloat(offset,bad))==null,"nonfinite at "+offset);
        for(float distance:new float[]{.349f,.35f,15f,15.01f})
            check((read(frame().putFloat(24,distance).putFloat(28,0).putFloat(32,0))!=null)==
                    (distance==.35f||distance==15f),"head distance "+distance);
        for(float fov:new float[]{.119f,.12f,2.3f,2.301f})
            check((read(frame().putFloat(60,fov))!=null)==(fov==.12f||fov==2.3f),"vertical FOV "+fov);
        for(int offset:new int[]{36,48,64,76})
            check(read(frame().putFloat(offset,0).putFloat(offset+4,0).putFloat(offset+8,0))==null,"empty axis");
        for(float length:new float[]{.974f,.976f,1.024f,1.026f})
            check((read(frame().putFloat(40,length))!=null)==(length==.976f||length==1.024f),"unit tolerance");
        check(read(frame().putFloat(52,.026f))==null&&read(frame().putFloat(52,.024f))!=null,"orthogonal tolerance");
        check(GameplayPortrait.connect(null)==null&&GameplayPortrait.connect("A".repeat(32))==null&&
                GameplayPortrait.connect("0".repeat(31))==null,"invalid run");
        if(Platform.isWindows())mapping();
        return checks;
    }

    // Isolated producer fixture. No game, renderer, exchange flag or GL context.
    private static void mapping(){
        String run=UUID.randomUUID().toString().replace("-","");
        var api=Kernel32.INSTANCE;
        check(GameplayPortrait.connect(run)==null,"optional mapping missing");
        var handle=api.CreateFileMapping(WinBase.INVALID_HANDLE_VALUE,null,WinNT.PAGE_READWRITE,0,128,
                "Local\\MineComePortraitV1_"+run);
        int error=api.GetLastError();
        try{
            check(handle!=null&&error!=WinError.ERROR_ALREADY_EXISTS,"unique test mapping");
            var view=api.MapViewOfFile(handle,WinNT.FILE_MAP_WRITE,0,0,128);
            check(view!=null,"map test producer");
            try{
                byte[] bytes=new byte[128];frame().get(0,bytes);
                view.write(0,bytes,0,128);
                check(GameplayPortrait.connect(run)==null,"mapping run must match its name");
                view.write(112,HexFormat.of().parseHex(run),0,16);
                view.setInt(104,0);
                try(var reader=GameplayPortrait.connect(run)){
                    check(reader!=null&&reader.read(NOW)==null,"attachment before compositor readiness");
                    view.setInt(104,1);
                    check(reader.read(NOW)!=null&&reader.read(NOW+201)==null,"mapped read and expiry");
                    view.setInt(4,3);
                    check(reader.read(NOW)==null,"writer in progress");
                    view.setInt(8,0);view.setInt(4,4);
                    check(reader.read(NOW)==null,"withdrawal clears the prior shot");
                    reader.close();
                    check(reader.read(NOW)==null,"read after close");
                }
                view.setInt(8,18);view.setInt(4,6);
                try(var reader=GameplayPortrait.connect(run)){
                    check(reader!=null&&reader.read(NOW).shot()==18,"reconnect");
                }
            }finally{api.UnmapViewOfFile(view);}
        }finally{if(handle!=null)api.CloseHandle(handle);}
        check(GameplayPortrait.connect(run)==null,"all handles released");
    }
}

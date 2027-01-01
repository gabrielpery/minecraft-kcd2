// SPDX-License-Identifier: GPL-3.0-or-later
package dev.minecome.hud;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinNT;
import dev.minecome.gameplay.GameplayAimReader;
import dev.minecome.terrain.GroundSurface;
import dev.minecome.terrain.GroundPatch;
import java.io.IOException;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/** Real separate-process interoperability check. No game, focus or input. */
public final class GameplayExchangeTests {
    private static void require(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }

    private static void report(String path,long[] nanos){
        Arrays.sort(nanos);
        System.out.printf(java.util.Locale.ROOT,"EXCHANGE_%s count=%d median_us=%.1f p95_us=%.1f%n",
                path,nanos.length,nanos[nanos.length/2]*.001,nanos[(nanos.length*95-1)/100]*.001);
    }

    // Consumers run on their production threads. A terminal wrong identity
    // closes both and allows the low-level transport test to reuse the channel.
    private static void readers(String run,Path root,GameplayExchange pose,WinNT.HANDLE request,WinNT.HANDLE done)throws Exception{
        var id=new HudInputProtocol.Identity(run,1,11,2,22,System.currentTimeMillis()+60000);
        String world="11111111-1111-4111-8111-111111111111";
        var surface=new GroundSurface(){
            public String run(){return "b".repeat(32);}
            public String sha256(){return "c".repeat(64);}
            public String sourceKind(){return "fixture";}
            public double centerX(){return 100;}
            public double centerY(){return 200;}
            public double centerZ(){return 50;}
            public List<GroundPatch.Point> points(){return List.of();}
            public List<GroundPatch.Slab> slabs(){return List.of();}
            public List<GroundPatch.Cell> cells(){return List.of();}
            public double heightAt(double x,double z){return 64;}
            public double groundForFeet(double x,double z,double radius){return 64;}
            public boolean containsFeet(double x,double z,double margin){return Math.abs(x)+margin<=4&&Math.abs(z)+margin<=4;}
            public boolean wide(){return true;}
        };
        var api=Kernel32.INSTANCE;
        String eye="{\"x\":102.5,\"y\":199.5,\"z\":51.62}",forward="{\"x\":1,\"y\":0,\"z\":0}",up="{\"x\":0,\"y\":0,\"z\":1}";
        String eyeFields="\"origin\":"+eye+",\"direction\":"+forward+",\"range\":4.5,\"known\":true,\"distance\":-1,\"terrain_hit\":false,"+
                "\"camera_origin\":"+eye+",\"camera_direction\":"+forward+",\"camera_up\":"+up+",\"perspective\":0,\"vertical_fov\":1.2}";
        try(var aim=new GameplayAimReader(root,id,surface,world,true);
            var view=new HudMovementViewReader(root.resolve("host-view.json"),root,id,surface.run(),surface.sha256())){
            view.startGameplay();
            for(int seq=1;seq<=3;seq++){
                String common="\"run\":\""+run+"\",\"patch_run\":\""+surface.run()+"\",\"patch_sha256\":\""+surface.sha256()+
                        "\",\"target_pid\":"+(seq==3?3:2)+",\"target_start_filetime\":\"22\",\"seq\":"+seq+",\"utc_ms\":";
                long utc=System.currentTimeMillis();
                String a="{\"schema\":3,\"kind\":\"minecome_gameplay_aim_v3\",\"world_id\":\""+world+"\","+common+utc+","+eyeFields;
                String v="{\"schema\":1,\"source_kind\":\"live_kcd_hud_view_v1\","+common+utc+",\"forward\":"+forward+",\"up\":"+up+"}";
                require(pose.writePose(a+"\n"+v)&&api.SetEvent(request)&&api.WaitForSingleObject(done,3000)==WinBase.WAIT_OBJECT_0,"reader send "+seq);
                long deadline=System.nanoTime()+1_000_000_000L;
                boolean observed=false;
                do{
                    var target=aim.worldSample();
                    var heading=view.current(System.currentTimeMillis(),System.nanoTime());
                    if(seq==3)observed=aim.failure()!=null&&view.failure()!=null;
                    else observed=target!=null&&heading!=null&&target.aim().capturedUtcMs()==utc&&
                            heading.view().utcMs()==utc&&heading.view().sequence()==seq&&target.schema()==3;
                    if(observed)break;
                    Thread.sleep(1);
                }while(System.nanoTime()<deadline);
                require(observed,"reader pair "+seq+" "+aim.failure()+" / "+view.failure());
                if(seq==1){
                    Thread.sleep(HudMovementView.MAX_AGE_MS+60);
                    require(aim.worldSample()==null&&view.current(System.currentTimeMillis(),System.nanoTime())==null,"leases did not expire");
                }
            }
        }
        System.out.println("EXCHANGE_READERS_PASS paired=true expired=true resumed=true identity_rejected=true");
    }

    public static void main(String[] args)throws Exception{
        String run=args[0];
        require(run.matches("[0-9a-f]{32}"),"unique run");
        var root=Path.of(args[1]).toRealPath();
        require(root.getFileName().toString().equals("exchange-"+run),"isolated test directory");
        var api=Kernel32.INSTANCE;
        var request=api.OpenEvent(WinNT.EVENT_MODIFY_STATE,false,"Local\\MineComeExchangeRequest_"+run);
        var done=api.OpenEvent(WinNT.SYNCHRONIZE,false,"Local\\MineComeExchangeAck_"+run);
        var a=new HudCameraFile();
        var b=new HudCameraFile();
        long[] files=new long[256],maps=new long[256];
        int f=0,m=0;
        try(var pose=GameplayExchange.connect(run,GameplayExchange.Lane.POSE);
            var aim=GameplayExchange.connect(run,GameplayExchange.Lane.AIM);
            var view=GameplayExchange.connect(run,GameplayExchange.Lane.VIEW)){
            require(request!=null&&done!=null,"test handoff");
            require(aim.readCamera()==null&&view.readCamera()==null&&!aim.awaitCamera(1),"empty channel");
            boolean rejected=false;
            try{pose.writePose("ø".repeat(10241));}catch(IOException expected){rejected=true;}
            require(rejected,"pose size bound applies to encoded bytes");
            require(!pose.startPending(true)&&!aim.startPending(true),"no hint before a live pose or on another lane");
            readers(run,root,pose,request,done);
            require(pose.startPending(true),"announce one pending first step");
            require(pose.writePose("x".repeat(20480)),"maximum payload");
            require(api.SetEvent(request)&&api.WaitForSingleObject(done,3000)==WinBase.WAIT_OBJECT_0,"max size exchange");
            require(pose.startPending(true)&&pose.startPending(false),"withdraw uncommitted input");
            require(aim.awaitCamera(100)&&view.awaitCamera(100),"both consumers signalled");
            require(aim.readCamera().length==4096&&view.readCamera().length==4096,"max camera payload");
            require(aim.readCamera()==null&&view.readCamera()==null&&!view.awaitCamera(1),"no replays or phantom wake");

            var temp=root.resolve("pose.tmp");
            var dest=root.resolve("pose.json");
            var aimFile=root.resolve("aim.json");
            var viewFile=root.resolve("view.json");
            // Alternate both paths in pairs. Use identical cross-process
            // fences so this measures transfer, not a chosen polling rate.
            for(int i=0;i<576;i++){
                boolean memory=i%4==0||i%4==3;
                String value="{\"seq\":"+i+",\"data\":\""+"a".repeat(614)+"ø\"}";
                long start=System.nanoTime();
                if(memory)require(pose.writePose(value),"committed movement");
                else{
                    Files.writeString(temp,value);
                    Files.move(temp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                }
                require(api.SetEvent(request)&&api.WaitForSingleObject(done,3000)==WinBase.WAIT_OBJECT_0,"handoff "+i);
                byte[] first=memory?aim.readCamera():a.read(aimFile);
                byte[] second=memory?view.readCamera():b.read(viewFile);
                long elapsed=System.nanoTime()-start;
                require(value.equals(HudCameraFile.text(first))&&("view:"+value).equals(HudCameraFile.text(second)),"paired "+i);
                if(i>=64){if(memory)maps[m++]=elapsed;else files[f++]=elapsed;}
            }
            report("FILES",files);report("MEMORY",maps);
            // Ask the parent for two publications, then corrupt a header.
            require(api.SetEvent(request)&&api.WaitForSingleObject(done,3000)==WinBase.WAIT_OBJECT_0,"coalesced delivery");
            require("last".equals(new String(aim.readCamera(),StandardCharsets.UTF_8))&&
                    "lastView".equals(new String(view.readCamera(),StandardCharsets.UTF_8)),"latest paired sample");
            require(api.SetEvent(request)&&api.WaitForSingleObject(done,3000)==WinBase.WAIT_OBJECT_0,"malformed record");
            rejected=false;
            try{aim.readCamera();}catch(IOException expected){rejected=true;}
            require(rejected,"reject damaged camera header");
        }finally{
            if(request!=null)api.CloseHandle(request);
            if(done!=null)api.CloseHandle(done);
        }
        dev.minecome.terrain.GameplayMovementTests.mappedWriter(root,args[2],false);
        dev.minecome.terrain.GameplayMovementTests.mappedWriter(root,args[3],true);
        System.out.println("JAVA_EXCHANGE_PASS");
    }
}

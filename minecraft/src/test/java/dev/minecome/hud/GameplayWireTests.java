package dev.minecome.hud;

import dev.minecome.gameplay.GameplayMode;
import dev.minecome.terrain.GroundPatch;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

public final class GameplayWireTests {
    private static int checks;
    private static void check(boolean ok){checks++;if(!ok)throw new AssertionError("Gameplay wire check "+checks);}
    private static void rejects(Runnable call){boolean rejected=false;try{call.run();}catch(IllegalArgumentException e){rejected=true;}check(rejected);}
    private static void startupChecks() throws java.io.IOException {
        check(GameplaySession.startupMessage(false,749_999_999L)==null);
        check(GameplaySession.startupMessage(false,750_000_000L).contains("release"));
        check(GameplaySession.startupMessage(true,0).equals("MineCome ready"));
        check(GameplaySession.startupMessage(true,2_000_000_000L)==null);
        if(!com.sun.jna.Platform.isWindows())return;
        var api=com.sun.jna.platform.win32.Kernel32.INSTANCE;
        int process=api.GetCurrentProcessId();
        long start=HudInputReader.creation(api,api.GetCurrentProcess());
        String owner=process+"-"+start,run="1".repeat(32);
        var dir=java.nio.file.Files.createTempDirectory("minecome-preload-");
        var signal=dir.resolve("play-world.ready");
        var notice=dir.resolve("play-resources.ready");
        try{
            rejects(()->new GameplayPreload(dir,"1",run,process,start));
            rejects(()->new GameplayPreload(dir,owner,"bad",process,start));
            for(var wrong:new GameplayPreload[]{new GameplayPreload(dir,owner,run,process,start+1),
                    new GameplayPreload(dir,process+"-"+(start+1),run,process,start)}){
                try{wrong.ready(true,System.nanoTime());check(false);}catch(java.io.IOException expected){check(!java.nio.file.Files.exists(notice));}
                // After release there is no new signal to check. A reused PID
                // is still a closed owner, just as it is before opening a save.
                try{wrong.checkOwners(System.nanoTime(),false);check(false);}
                catch(GameplayPreload.Closed lost){check(lost.getMessage().contains("closed"));}
            }
            var staleLauncher=new GameplayPreload(dir,process+"-"+(start+1),run,process,start);
            try{staleLauncher.checkLauncher(System.nanoTime());check(false);}
            catch(GameplayPreload.Closed lost){check(lost.getMessage().contains("Play launcher"));}
            // During active play the native heartbeat independently owns the game.
            var active=new GameplayPreload(dir,owner,run,process,start+1);
            active.checkLauncher(System.nanoTime()+251_000_000_000L);
            var gate=new GameplayPreload(dir,owner,run,process,start);
            try{gate.ready(false,System.nanoTime());check(false);}catch(java.io.IOException expected){check(!java.nio.file.Files.exists(notice));}
            check(!gate.ready(true,System.nanoTime())&&java.nio.file.Files.exists(notice));
            check(!gate.ready(true,System.nanoTime()));
            String exact=java.nio.file.Files.readString(notice);
            for(String invalid:new String[]{"",exact+" ",exact.replace(run,"0".repeat(32)),exact.repeat(100)}){
                java.nio.file.Files.writeString(signal,invalid);
                try{gate.ready(true,System.nanoTime());check(false);}catch(java.io.IOException expected){check(expected.getMessage().contains("identity"));}
            }
            java.nio.file.Files.writeString(signal,exact);
            check(gate.ready(true,System.nanoTime()));
            // After release only lifetime applies. The 250s loading deadline
            // must not close a healthy pair of processes during attach.
            gate.checkOwners(System.nanoTime()+251_000_000_000L,false);
            try{gate.ready(true,System.nanoTime()+251_000_000_000L);check(false);}catch(java.io.IOException expected){check(expected.getMessage().contains("loading"));}
        }finally{
            java.nio.file.Files.deleteIfExists(signal);
            java.nio.file.Files.deleteIfExists(notice);
            java.nio.file.Files.deleteIfExists(dir);
        }
    }
    public static void main(String[] args){
        if(java.util.Arrays.equals(args,new String[]{"benchmark"})){GameplayViewBenchmark.run();return;}
        if(java.util.Arrays.equals(args,new String[]{"block-pass"})){GameplayBlockPassTests.benchmark();return;}
        GameplayBlockPassTests.verify();
        try{startupChecks();}catch(java.io.IOException e){throw new AssertionError(e);}
        String sessionId="a".repeat(32);
        check(GameplayWindowStartup.eligible(true,true,true,"world-blocks-full",sessionId,0,0));
        check(GameplayWindowStartup.eligible(true,true,false,"",sessionId,0,0));
        check(!GameplayWindowStartup.eligible(true,true,true,"",sessionId,0,0));
        check(!GameplayWindowStartup.eligible(false,true,false,"",sessionId,0,0));
        check(!GameplayWindowStartup.eligible(true,false,false,"",sessionId,0,0));
        check(!GameplayWindowStartup.eligible(true,true,false,"","invalid",0,0));
        check(!GameplayWindowStartup.eligible(true,true,false,"",sessionId,1,0));
        check(!GameplayWindowStartup.eligible(true,true,false,"",sessionId,0,1));
        check(!GameplayWindowStartup.startedHidden()&&GameplayWindowStartup.initialFocus(true)&&!GameplayWindowStartup.initialFocus(false));
        check(GameplayCaptureCadence.option(0)==260&&GameplayCaptureCadence.option(60)==60&&GameplayCaptureCadence.option(90)==90);
        rejects(()->GameplayCaptureCadence.option(-1));
        rejects(()->GameplayCaptureCadence.option(260));
        var rateWindow=new GameplayRateProbe.Window();
        for(int n=1;n<=100;n++){
            rateWindow.draw.add(n);
            rateWindow.published(1000,995,n==1?0:1000-n);
        }
        var summary=rateWindow.summary();
        check(summary.get("draw_p50_ms").getAsInt()==50&&summary.get("draw_p95_ms").getAsInt()==95);
        check(summary.get("publish_p95_ms").getAsInt()==5&&summary.get("orientation_samples").getAsInt()==99);
        check(summary.get("orientation_publish_p50_ms").getAsInt()==51);
        rateWindow.published(2000,1900,1800);
        check(summary.equals(rateWindow.summary()));
        var tick=new GameplayRateProbe.ServerTick(7,10,12,12);
        var startCpu=new GameplayRateProbe.CpuSample(tick,2,100,90);
        var later=new GameplayRateProbe.ServerTick(7,310,12,12);
        var endCpu=new GameplayRateProbe.CpuSample(later,2,150,160);
        var cpu=endCpu.delta(startCpu);
        check(cpu.get("server_ticks").getAsInt()==300&&cpu.get("server_cpu_ns").getAsLong()==50&&cpu.get("render_cpu_ns").getAsLong()==70);
        check(endCpu.delta(null)==null&&startCpu.delta(endCpu)==null);
        check(endCpu.delta(new GameplayRateProbe.CpuSample(tick,2,-1,80))==null);
        check(endCpu.delta(new GameplayRateProbe.CpuSample(tick,3,20,80))==null);
        check(endCpu.delta(new GameplayRateProbe.CpuSample(new GameplayRateProbe.ServerTick(7,10,5,12),2,20,80))==null);
        String run="0123456789abcdef0123456789abcdef";
        var stream=new HudStreamProducer.Identity(run,12,56,100_000);
        byte[] legacy=HudStreamProducer.header(stream,11,34,1,1000,320,240,0,0,1);
        byte[] gameplay=HudStreamProducer.header(stream,11,34,1,1000,320,240,0,0,1,3);
        check(new String(legacy,0,8,StandardCharsets.US_ASCII).equals("MCHUDS01"));
        check(new String(gameplay,0,8,StandardCharsets.US_ASCII).equals("MCHUDS03"));
        check(ByteBuffer.wrap(gameplay).order(ByteOrder.LITTLE_ENDIAN).getInt(8)==3);
        rejects(()->HudStreamProducer.header(stream,11,34,1,1000,320,240,0,0,1,2));
        var id=new HudInputProtocol.Identity(run,11,34,12,56,100_000);
        var b=ByteBuffer.allocate(HudInputProtocol.MAPPING_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        b.put("MCHUDI03".getBytes(StandardCharsets.US_ASCII)).putInt(3).putInt(HudInputProtocol.MAPPING_BYTES);
        b.put(run.getBytes(StandardCharsets.US_ASCII)).putInt(11).putInt(12).putLong(34).putLong(56).putLong(100_000);
        b.putLong(0).putLong(1000).putInt(1).putInt(0);
        check(HudInputProtocol.decode(b.array(),id,0,1000,0,false,true).hostState()==1);
        rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,false));
        rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,true));
        rejects(()->HudInputProtocol.decode(b.array(),id,0,1251,0,false,true));
        rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,true,true));
        b.put(7,(byte)'4');b.putInt(8,4);
        check(HudInputProtocol.decode(b.array(),id,0,1000,0,true,true).hostState()==1);
        rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,false,true));
        rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,true,false));
        b.putLong(80,1);b.putInt(100,1);
        b.position(HudInputProtocol.HEADER_BYTES);b.putLong(1).putLong(1000).putInt(1).putInt(0x57);
        check(HudInputProtocol.decode(b.array(),id,0,1000,0,true,true).events().getFirst().code()==0x57);
        rejects(()->HudInputProtocol.validateEvent(new HudInputProtocol.Event(1,1000,1,0x57,0,0,0),1000,true,false));
        b.putLong(80,0);b.putInt(100,0);
        b.put(7,(byte)'1');b.putInt(8,1);
        rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,false,true));
        check(HudInputProtocol.decode(b.array(),id,0,1000,0,false).hostState()==1);
        Properties p=new Properties();p.setProperty("minecome.gameplay","true");
        p.setProperty("minecome.gameplayStandalone","true");p.setProperty("minecome.gameplayFixture","create");
        GameplayMode.requireExclusive(p);check(true);
        p.setProperty("minecome.hudStreamLab","true");rejects(()->GameplayMode.requireExclusive(p));
        check(GameplayMode.MAX_LEASE_MS==86_400_000L);
        worldButtons(id);
        chat(id);
        nativeViewAdmission();
        walkReadback();
        sideFrusta();
        renderWork();
        terrainDepthFaces();
        cameraCaptureCadence();
        System.out.println("GameplayWireTests: "+checks+" checks passed; no games");
    }
    private static void renderWork(){
        var c=new GameplayRenderEntities.Counts();
        check(c.active(0)==GameplayRenderEntities.ALL);
        c.change(0,1); // player
        check(c.active(1)==0&&c.active(2)==GameplayRenderEntities.ALL);
        for(int bit=1;bit<=GameplayRenderEntities.VEHICLE;bit<<=1){
            c.change(bit,1);c.change(bit,1);
            check(c.active(3)==bit);
            c.change(bit,-1);check(c.active(2)==bit);
            c.change(bit,-1);check(c.active(1)==0);
        }
        c.change(2,1);c.change(8,1);check(c.active(3)==10);
        c.change(GameplayRenderEntities.VEHICLE,1);check(c.active(4)==(10|GameplayRenderEntities.VEHICLE));
        c.change(GameplayRenderEntities.VEHICLE,-1);check(c.active(3)==10);
        c.change(1,-1);check(c.active(2)==GameplayRenderEntities.ALL);
        var cart=new GameplayVehicleRenderer.Vehicle(java.util.UUID.fromString("01234567-89ab-cdef-0123-456789abcdef"),
                35,"minecraft:chest_minecart",1.25,64.0625,-2.5);
        var frame=new com.google.gson.JsonObject();
        check(GameplaySession.worldFrameDetails(frame,java.util.List.of(cart)).withinLimit());
        var detail=frame.getAsJsonArray("world_cart_details").get(0).getAsJsonObject();
        check(frame.get("world_carts").getAsInt()==1&&detail.get("entity_id").getAsInt()==35&&
                detail.get("id").getAsString().equals(cart.id().toString())&&detail.get("type").getAsString().equals(cart.type())&&
                detail.get("x").getAsDouble()==1.25&&detail.get("y").getAsDouble()==64.0625&&detail.get("z").getAsDouble()==-2.5);
        var boat=new GameplayVehicleRenderer.Vehicle(java.util.UUID.fromString("11234567-89ab-cdef-0123-456789abcdef"),
                42,"minecraft:chest_boat",1.0,64.5,-1);
        var mixed=new com.google.gson.JsonObject();
        check(GameplaySession.worldFrameDetails(mixed,java.util.List.of(boat,cart)).withinLimit());
        check(mixed.get("world_boats").getAsInt()==1&&mixed.get("world_carts").getAsInt()==1&&
                mixed.getAsJsonArray("world_boat_details").get(0).getAsJsonObject().get("entity_id").getAsInt()==42&&
                mixed.getAsJsonArray("world_cart_details").get(0).getAsJsonObject().get("entity_id").getAsInt()==35);
        var fleet=new com.google.gson.JsonObject();
        fleet.addProperty("other_details","x".repeat(HudFrameMetadata.LIMIT-1000));
        check(GameplaySession.worldFrameDetails(fleet,java.util.Collections.nCopies(32,boat)).withinLimit()&&
                fleet.get("world_boats").getAsInt()==32&&fleet.get("world_boat_details_truncated").getAsBoolean()&&
                fleet.getAsJsonArray("world_boat_details").size()>0);
        var emptyFrame=new com.google.gson.JsonObject();
        check(GameplaySession.worldFrameDetails(emptyFrame,java.util.List.of()).withinLimit()&&
                emptyFrame.get("world_boats").getAsInt()==0&&!emptyFrame.has("world_boat_details")&&
                emptyFrame.get("world_carts").getAsInt()==0&&emptyFrame.getAsJsonArray("world_cart_details").size()==0);
        var crowded=new com.google.gson.JsonObject();
        crowded.addProperty("other_details","x".repeat(HudFrameMetadata.LIMIT-1000));
        check(GameplaySession.worldFrameDetails(crowded,java.util.Collections.nCopies(32,cart)).withinLimit()&&
                crowded.get("world_carts").getAsInt()==32&&crowded.get("world_cart_details_truncated").getAsBoolean()&&
                crowded.getAsJsonArray("world_cart_details").size()>0);
        check(GameplayTerrainDepth.blockRadius(Vec3d.ZERO,java.util.List.of())==0);
        check(GameplayTerrainDepth.blockRadius(Vec3d.ZERO,java.util.List.of(new BlockPos(0,64,-4)))==6);
        check(GameplayTerrainDepth.blockRadius(Vec3d.ZERO,java.util.List.of(new BlockPos(-65,0,1)))==64);
        var rng=new java.util.Random(27482);
        var cells=new java.util.ArrayList<BlockPos>();
        for(int i=0;i<200;i++){
            var eye=new Vec3d(rng.nextDouble()*12000-6000,73,rng.nextDouble()*12000-6000);
            cells.clear();
            for(int j=0;j<12;j++)cells.add(BlockPos.ofFloored(eye.add(rng.nextDouble()*100-50,0,rng.nextDouble()*100-50)));
            int radius=GameplayTerrainDepth.blockRadius(eye,cells);
            for(var cell:cells){
                for(int u=-1;u<=2;u+=3)for(int v=-1;v<=2;v+=3){
                    var corner=Vec3d.of(cell).add(u,1,v);
                    check(Math.abs(corner.x-eye.x)<=radius&&Math.abs(corner.z-eye.z)<=radius);
                }
            }
        }
    }
    private static void terrainDepthFaces(){
        var identity=new Matrix4f();
        check(GameplayTerrainDepth.depthFaces(identity,-.5f,-.25f,-2,.5f,.25f,-1)==GameplayTerrainDepth.MAX_Z);
        check(GameplayTerrainDepth.depthFaces(identity,-.5f,-.25f,-1,.5f,.25f,-.04f)==GameplayTerrainDepth.ALL_FACES);
        check(GameplayTerrainDepth.depthFaces(identity,-.5f,-.25f,-1,.5f,.25f,.2f)==GameplayTerrainDepth.ALL_FACES);
        var tilted=new Matrix4f().setLookAt(0,0,0,1,0,-1,0,1,0);
        check(GameplayTerrainDepth.depthFaces(tilted,-1,-2,-2,0,-1,-1)==GameplayTerrainDepth.ALL_FACES);

        // Compare nearest depth along rays through a stepped 16 by 16 patch
        // in the six views, from above and below the surface.
        int original=0,submitted=0,rays=0;
        for(double height:new double[]{1.7,-1.3}){
            var eye=new Vec3d(.27,height,-.46);
            var forward=new Vec3d(.3,-.2,-1).normalize();
            var view=new GameplayWorldRenderer.View(eye,forward,forward.crossProduct(new Vec3d(1,0,0)).negate().normalize(),1.2);
            var views=new java.util.ArrayList<>(java.util.List.of(GameplayBlockViews.sides(view)));
            views.add(GameplayBlockViews.primary(view));
            for(var face:views){
                var f=face.forward();var u=face.up();
                var rotation=new Matrix4f().setLookAt(0,0,0,(float)f.x,(float)f.y,(float)f.z,(float)u.x,(float)u.y,(float)u.z);
                var planes=face.planes();
                for(int x=-8;x<8;x++)for(int z=-8;z<8;z++){
                    double top=((x+z)&3)*.25;
                    if(!GameplayBlockViews.visible(planes,new GroundPatch.Slab(x,top-.5,z,x+1,top,z+1),eye))continue;
                    float x0=(float)(x-eye.x),y0=(float)(top-.5-eye.y),z0=(float)(z-eye.z);
                    int mask=GameplayTerrainDepth.depthFaces(rotation,x0,y0,z0,x0+1,y0+.5f,z0+1);
                    original+=6;submitted+=Integer.bitCount(mask);
                    double[] bounds={x0,x0+1,y0,y0+.5f,z0,z0+1};
                    for(double t:new double[]{.01,.5,.99}){
                        var ray=new Vec3d(x0+t,y0+.5*t,z0+1-t);
                        if(ray.dotProduct(f)<=.05)continue;
                        ray=ray.multiply(1/ray.dotProduct(f));
                        double full=nearestFace(bounds,ray,GameplayTerrainDepth.ALL_FACES);
                        check(Double.isFinite(full)&&nearestFace(bounds,ray,mask)==full);
                        rays++;
                    }
                }
            }
        }
        check(submitted>0&&submitted<original*.6&&rays>1000);
        System.out.println("Terrain depth test compared "+rays+" rays with "+submitted+" of "+original+" quads");
    }
    private static double nearestFace(double[] bounds,Vec3d ray,int mask){
        double[] direction={ray.x,ray.y,ray.z};
        double nearest=Double.POSITIVE_INFINITY;
        for(int side=0;side<6;side++){
            int axis=side/2;
            if((mask&(1<<side))==0||direction[axis]==0)continue;
            double t=bounds[side]/direction[axis];
            if(t<.05||t>=nearest)continue;
            int a=(axis+1)%3,b=(axis+2)%3;
            if(t*direction[a]>=bounds[2*a]&&t*direction[a]<=bounds[2*a+1]&&
                    t*direction[b]>=bounds[2*b]&&t*direction[b]<=bounds[2*b+1])nearest=t;
        }
        return nearest;
    }
    private static void sideFrusta(){
        var eye=net.minecraft.util.math.Vec3d.ZERO;
        var view=new GameplayWorldRenderer.View(eye,new net.minecraft.util.math.Vec3d(0,0,-1),new net.minecraft.util.math.Vec3d(0,1,0),1.2);
        var main=GameplayBlockViews.primary(view);
        var mainPlanes=main.planes();
        check(Math.abs(main.tanX()/main.tanY()-1280.0/720)<1e-9);
        check(GameplayBlockViews.visible(mainPlanes,BlockPos.ORIGIN,eye));
        check(GameplayBlockViews.visible(mainPlanes,new BlockPos(0,0,-8),eye));
        check(!GameplayBlockViews.visible(mainPlanes,new BlockPos(0,0,5),eye));
        check(!GameplayBlockViews.visible(mainPlanes,new GroundPatch.Slab(-30,-3,2,30,1,4),eye));
        for(int sx:new int[]{-1,1})for(int sy:new int[]{-1,1}){
            var corner=main.forward().add(main.right().multiply(main.tanX()*sx)).add(main.up().multiply(main.tanY()*sy)).multiply(16);
            check(GameplayBlockViews.visible(mainPlanes,BlockPos.ofFloored(corner),eye));
        }
        check(GameplayBlockViews.pack(view,java.util.List.of(new net.minecraft.util.math.BlockPos(0,0,-8))).isEmpty());
        var behind=GameplayBlockViews.pack(view,java.util.List.of(new net.minecraft.util.math.BlockPos(0,0,5)));
        check(!behind.isEmpty()&&behind.size()<=5);
        for(var t:behind)check(t.face().column()==2&&t.right()-t.left()<160&&t.top()-t.bottom()<260);
        // The book reaches above its cell and a tilted open cover can
        // overhang the side. Both must survive rear-panel packing.
        var table=GameplayBlockViews.pack(view,java.util.List.of(new BlockPos(0,0,5)),p->false,p->true);
        check(table.getLast().right()>behind.getLast().right());
        for(var corner:java.util.List.of(new Vec3d(-.035,.95,5.5),new Vec3d(.5,1.25,5.5))){
            check(table.stream().anyMatch(t->java.util.Arrays.stream(t.planes()).allMatch(n->n.dotProduct(corner)>0)));
        }
        // The destination can be outside the visible part of a panel while
        // its incoming payload or head rod is inside. Check both ends of
        // each axis without a running game or a mutable client block entity.
        var sweep=new GameplayBlockViews.Planner();
        var target=new BlockPos(0,0,6);
        for(var direction:net.minecraft.util.math.Direction.values())for(boolean moving:new boolean[]{true,false}){
            var pad=GameplayBlockViews.Pad.piston(direction.getAxis(),moving);
            var axis=Vec3d.of(direction.getVector());
            double reach=moving?1:.25;
            var endpoint=Vec3d.ofCenter(target).add(axis.multiply(.499+reach));
            var clipped=Vec3d.ofCenter(target).add(axis.multiply(.5+reach*.5));
            var plane=new Vec3d[]{axis};
            check(!GameplayBlockViews.visible(plane,target,clipped,true));
            check(GameplayBlockViews.visible(plane,target,clipped,true,pad));
            sweep.prepareGeometry(java.util.List.of(target),p->false,p->pad);
            check(sweep.project(view).stream().anyMatch(t->t.face().column()==2&&
                java.util.Arrays.stream(t.planes()).allMatch(n->n.dotProduct(endpoint)>0)));
        }
        var near=GameplayBlockViews.pack(view,java.util.List.of(net.minecraft.util.math.BlockPos.ORIGIN));
        check(near.size()==5);
        for(var t:near)check(t.left()==0&&t.bottom()==0&&t.right()==1024&&t.top()==1024);
        var around=new java.util.ArrayList<net.minecraft.util.math.BlockPos>();
        for(var f:GameplayBlockViews.sides(view))around.add(net.minecraft.util.math.BlockPos.ofFloored(f.forward().multiply(6)));
        var full=GameplayBlockViews.pack(view,around);
        check(full.size()==5&&full.stream().map(t->t.face().column()).distinct().count()==5);
        var narrow=new GameplayWorldRenderer.View(eye,view.forward(),view.up(),.051);
        var side=GameplayBlockViews.sides(narrow)[0];
        var pieces=new java.util.ArrayList<GameplayBlockViews.Tile>();
        new GameplayBlockViews.Tile(side,500,500,501,503).split(pieces);
        check(pieces.size()==2&&pieces.stream().allMatch(t->t.left()<t.right()&&t.bottom()<t.top()));
        check(new GameplayBlockViews.Tile(side,500,500,501,501).demand()==0);
        for(var face:GameplayBlockViews.sides(view)){
            var planes=face.planes();
            var centre=face.forward().multiply(5);
            var far=net.minecraft.util.math.BlockPos.ofFloored(centre);
            check(GameplayBlockViews.visible(planes,far,eye)&&!GameplayBlockViews.visible(planes,BlockPos.ofFloored(centre.negate()),eye));
            check(GameplayBlockViews.visible(planes,new dev.minecome.terrain.GroundPatch.Slab(-20,-20,-20,20,20,20),eye));
            for(double d:new double[]{0,.5,1,1.5}){
                var p=centre.add(face.right().multiply(5*face.tanX()*d)).add(face.up().multiply(5*face.tanY()*d));
                var slab=new dev.minecome.terrain.GroundPatch.Slab(p.x-.02,p.y-.02,p.z-.02,p.x+.02,p.y+.02,p.z+.02);
                check(GameplayBlockViews.visible(planes,slab,eye)==(d<=1));
            }
        }
        croppedTiles(view);
        stableWall();
        rotatingCourtyard();
        boundedWorldReceipt();
        cubeSubmissionBounds();
    }
    private static void cubeSubmissionBounds(){
        int[] quad=new int[32];
        for(int i=0;i<4;i++){
            quad[8*i]=Float.floatToRawIntBits(i&1);
            quad[8*i+1]=Float.floatToRawIntBits(i>>1);
            quad[8*i+2]=Float.floatToRawIntBits(.5f);
            quad[8*i+3]=-1; // Packed color is not a coordinate.
        }
        check(GameplayBlockViews.insideCube(quad)&&!GameplayBlockViews.insideCube(new int[28]));
        for(int i=0;i<4;i++)for(int axis=0;axis<3;axis++)for(float value:new float[]{-.01f,1.01f,Float.NaN}){
            int[] outside=quad.clone();
            outside[8*i+axis]=Float.floatToRawIntBits(value);
            check(!GameplayBlockViews.insideCube(outside));
        }
        // Recorded eyes, rotations and crops from the 60-cell courtyard,
        // 14 December 18:58:48. Reuse the encoded asymmetric child frusta.
        verifyCourtyard(new Vec3d(0.05792999,65.5621109,-0.33190918),
                new Vec3d(0.1718473,0,-0.98512357),new Vec3d(0,1,0),
                new int[]{1,897,593,1024,1024,2,0,593,1024,1024,3,0,570,1024,1024,4,0,0,324,512,4,0,512,1024,1024},108,96);
        verifyCourtyard(new Vec3d(-0.30476379,65.6539917,-0.32055664),
                new Vec3d(-0.22488824,0.18121678,0.95738488),new Vec3d(0.04144113,0.9834432,-0.17641471),
                new int[]{1,0,426,1024,1024,2,814,414,1024,1024,3,0,721,41,1024,4,0,0,1024,512,4,0,512,1024,1024},69,58);
        verifyCourtyard(new Vec3d(-0.21253967,65.73239136,-0.23852539),
                new Vec3d(-0.90326399,-0.10611375,0.41575718),new Vec3d(-0.09639337,0.99435401,0.04436719),
                new int[]{1,0,580,428,1024,2,94,508,1024,1024,4,0,0,512,512,4,0,512,316,1024,4,512,0,1024,473},88,81);
        verifyCourtyard(new Vec3d(-0.16481781,65.57802963,-1.00195312),
                new Vec3d(-0.5194599,-0.03228885,0.85388458),new Vec3d(-0.01678268,0.99947858,0.02758463),
                new int[]{1,0,583,718,1024,2,643,580,1024,1024,4,0,0,512,422,4,512,0,1024,413,4,664,413,1024,827},79,70);
    }
    private static void verifyCourtyard(Vec3d eye,Vec3d forward,Vec3d up,int[] crops,int padded,int tight){
        var sides=GameplayBlockViews.sides(new GameplayWorldRenderer.View(eye,forward,up,1.26514757));
        int oldCount=0,newCount=0;
        for(int i=0;i<crops.length;i+=5){
            var face=sides[crops[i]-1];
            var tile=new GameplayBlockViews.Tile(face,crops[i+1],crops[i+2],crops[i+3],crops[i+4]);
            var planes=tile.planes();
            for(int x=-4;x<4;x++)for(int z=-4;z<4;z++)if(x==-4||z==3)for(int y=66;y<=69;y++){
                var pos=new BlockPos(x,y,z);
                boolean before=GameplayBlockViews.visible(planes,pos,eye);
                boolean after=GameplayBlockViews.visible(planes,pos,eye,true);
                if(before)oldCount++;
                if(after)newCount++;
                if(before==after)continue;
                // Independently check that all eight actual corners lie
                // strictly outside the same half-space of this tile.
                boolean separated=false;
                for(var plane:planes){
                    boolean outside=true;
                    for(int n=0;n<8;n++){
                        var corner=new Vec3d(x+(n&1),y+((n>>1)&1),z+(n>>2)).subtract(eye);
                        if(corner.dotProduct(plane)>=0)outside=false;
                    }
                    if(outside)separated=true;
                }
                check(before&&separated);
            }
        }
        check(oldCount==padded&&newCount==tight);
    }
    private static void boundedWorldReceipt(){
        var proof=new com.google.gson.JsonObject();
        proof.addProperty("world_id","test");proof.addProperty("run","b".repeat(32));
        proof.addProperty("world_blocks_enabled",false);
        check(GameplaySession.streamEvidence(proof)==proof);
        proof.addProperty("world_blocks_enabled",true);
        var blocks=new com.google.gson.JsonObject();
        blocks.addProperty("owned_count",256);blocks.addProperty("block_limit",256);blocks.addProperty("revision",777);
        blocks.addProperty("blocks","x".repeat(66000));
        proof.add("blocks",blocks);proof.add("fixture",blocks.deepCopy());
        var summary=GameplaySession.streamEvidence(proof);
        check(summary.get("summary_only").getAsBoolean()&&summary.getAsJsonObject("blocks").get("owned_count").getAsInt()==256);
        check(summary.get("world_id").equals(proof.get("world_id"))&&summary.get("run").equals(proof.get("run")));
        check(summary.toString().length()<512&&proof.toString().length()>132000);
    }

    private static void rotatingCourtyard(){
        var planner=new GameplayBlockViews.Planner();
        var wall=GameplayViewBenchmark.courtyard();
        planner.prepare(wall,p->true,p->false);
        var first=GameplayViewBenchmark.view(0);
        var cached=planner.project(first);
        check(!cached.isEmpty()&&cached==planner.project(GameplayViewBenchmark.view(0)));
        var initial=GameplayViewBenchmark.fingerprint(0,cached);
        for(int i=1;i<1200;i+=7){
            var next=GameplayViewBenchmark.view(i);
            check(planner.project(next).equals(GameplayBlockViews.pack(next,wall,p->true)));
        }
        check(initial==GameplayViewBenchmark.fingerprint(0,cached));
        // Even a tiny displacement must use a new lens and crop. Each
        // argument independently invalidates the previous projection.
        for(var view:new GameplayWorldRenderer.View[]{
                new GameplayWorldRenderer.View(first.origin().add(0,0,.001),first.forward(),first.up(),1.26),
                new GameplayWorldRenderer.View(first.origin(),first.forward(),first.up(),1.260001),
                new GameplayWorldRenderer.View(first.origin(),first.forward(),first.up().rotateX(.001f),1.26),
                new GameplayWorldRenderer.View(first.origin(),first.forward().rotateY(.001f),first.up(),1.26)}){
            var base=planner.project(first);
            var different=planner.project(view);
            check(base!=different&&different.equals(GameplayBlockViews.pack(view,wall,p->true)));
            check(planner.project(first).equals(cached));
        }
        // Model state changes at the same coordinates can alter padding.
        var v=new GameplayWorldRenderer.View(Vec3d.ZERO,new Vec3d(0,0,-1),new Vec3d(0,1,0),1.26);
        var pos=java.util.List.of(new BlockPos(0,0,10));
        planner.prepare(pos,p->true,p->false);
        var cube=planner.project(v);
        planner.prepare(pos,p->false,p->true);
        var book=planner.project(v);
        check(!book.equals(cube)&&book.equals(GameplayBlockViews.pack(v,pos,p->false,p->true)));
        planner.prepare(java.util.List.of(),p->true,p->false);
        check(planner.project(v).isEmpty());
        planner.prepare(pos,p->true,p->false);
        check(planner.project(v).equals(cube));
    }
    private static void stableWall(){
        check(GameplayBlockViews.unitCube("minecraft:magenta_concrete")&&GameplayBlockViews.unitCube("minecraft:stone"));
        check(GameplayBlockViews.unitCube("minecraft:bookshelf"));
        for(String id:new String[]{"minecraft:enchanting_table","minecraft:cobblestone_wall","minecraft:oak_fence","minecraft:oak_slab",
                "minecraft:oak_slab[type=top,waterlogged=false]","minecraft:oak_stairs","minecome:unknown"})
            check(!GameplayBlockViews.unitCube(id));

        // Saved 3x2 concrete wall and camera from the 14 Dec turn test.
        // Tiny yaw changes moved an edge by one grid unit, relocating the
        // fifth panel and halving the sampling density on part of the wall.
        var eye=new Vec3d(4.234711,67.002675,-3.7869);
        var cells=new java.util.ArrayList<BlockPos>();
        for(int x=0;x<3;x++)for(int y=66;y<=67;y++)cells.add(new BlockPos(x,y,-1));
        var up=new Vec3d(0,1,0);
        double yaw=Math.asin(.17181769),lens=1.2651476;
        var reference=new GameplayWorldRenderer.View(eye,new Vec3d(Math.sin(yaw),0,-Math.cos(yaw)),up,lens);
        var original=GameplayBlockViews.pack(reference,cells);
        var cubes=GameplayBlockViews.pack(reference,cells,p->true);
        check(original.size()==5&&cubes.size()==5);
        int padded=largestHeight(original),tight=largestHeight(cubes);
        check(padded==302&&tight==242&&padded>tight*1.2);
        var mixed=GameplayBlockViews.pack(reference,cells,p->p.getY()==66);
        check(mixed.equals(original));
        var distant=java.util.List.of(new BlockPos(0,66,32));
        var farTile=GameplayBlockViews.pack(reference,distant,p->true);
        check(farTile.size()==1&&largestHeight(farTile)<largestHeight(GameplayBlockViews.pack(reference,distant)));
        for(int step=-8;step<=8;step++){
            double angle=yaw+.00025*step;
            var view=new GameplayWorldRenderer.View(eye,new Vec3d(Math.sin(angle),0,-Math.cos(angle)),up,lens);
            var packed=GameplayBlockViews.pack(view,cells,p->true);
            check(packed.size()==5);
            for(int i=0;i<packed.size();i++){
                var a=cubes.get(i);var b=packed.get(i);
                check(b.face().column()==2&&Math.abs(a.left()-b.left())<=3&&Math.abs(a.right()-b.right())<=3&&
                        Math.abs(a.bottom()-b.bottom())<=3&&Math.abs(a.top()-b.top())<=3);
            }
            // Independently project all eight cube corners and the centre.
            for(var cell:cells)for(int i=0;i<9;i++){
                double x=cell.getX()+(i==8?.5:i&1)-eye.x;
                double y=cell.getY()+(i==8?.5:(i>>1)&1)-eye.y;
                double z=cell.getZ()+(i==8?.5:(i>>2)&1)-eye.z;
                double depth=z*Math.cos(angle)-x*Math.sin(angle);
                double u=512*(1-(x*Math.cos(angle)+z*Math.sin(angle))/(depth*Math.tan(lens/2)*16/9));
                double v=512*(1+y/(depth*Math.tan(lens/2)));
                check(packed.stream().anyMatch(t->u>=t.left()&&u<=t.right()&&v>=t.bottom()&&v<=t.top()&&
                        GameplayBlockViews.visible(t.planes(),cell,eye)));
            }
        }
        var face=GameplayBlockViews.sides(reference)[2];
        for(int dx=-1;dx<=1;dx++){
            var parts=new java.util.ArrayList<GameplayBlockViews.Tile>();
            new GameplayBlockViews.Tile(face,0,0,360+dx,400).split(parts);
            check(parts.size()==2&&parts.get(0).top()==400&&parts.get(1).left()==(360+dx)/2);
        }
    }
    private static int largestHeight(java.util.List<GameplayBlockViews.Tile> tiles){
        return tiles.stream().mapToInt(t->t.top()-t.bottom()).max().orElseThrow();
    }
    private static void croppedTiles(GameplayWorldRenderer.View view){
        var eye=view.origin();
        var separated=java.util.List.of(new BlockPos(-8,2,10),new BlockPos(7,-3,10));
        var pair=GameplayBlockViews.pack(view,separated);
        check(pair.size()==2);
        for(var t:pair){
            check(t.face().column()==2&&t.right()-t.left()<120&&t.top()-t.bottom()<160);
            var planes=t.planes();
            check(GameplayBlockViews.visible(planes,separated.get(0),eye)!=GameplayBlockViews.visible(planes,separated.get(1),eye));
            check(!GameplayBlockViews.visible(planes,new GroundPatch.Slab(-1,-3,9,1,4,12),eye));
            check(GameplayBlockViews.visible(planes,new GroundPatch.Slab(-12,-3,9,12,4,12),eye));
        }
        check(pair.get(0).right()<pair.get(1).left());

        // A vertical seam through a cell retains its model and overlapping
        // terrain on both sides. Test both halves of all five face bases.
        for(var f:GameplayBlockViews.sides(view)){
            var seam=f.forward().multiply(8);
            var shifted=Vec3d.ofCenter(BlockPos.ORIGIN).subtract(seam);
            for(int i=0;i<2;i++){
                var planes=new GameplayBlockViews.Tile(f,i*512,0,(i+1)*512,1024).planes();
                check(GameplayBlockViews.visible(planes,BlockPos.ORIGIN,shifted));
                check(GameplayBlockViews.visible(planes,new GroundPatch.Slab(0,0,0,1,1,1),shifted));
                var p=seam.add(f.right().multiply((i==0?-1:1)*4*f.tanX()));
                check(GameplayBlockViews.visible(planes,BlockPos.ofFloored(p),eye));
                check(!GameplayBlockViews.visible(planes,BlockPos.ofFloored(seam.multiply(2).subtract(p)),eye));
            }
        }
        var rear=GameplayBlockViews.sides(view)[2];
        var high=new GameplayBlockViews.Tile(rear,0,600,1024,1024).planes();
        check(GameplayBlockViews.visible(high,new BlockPos(0,0,10),eye));
        check(!GameplayBlockViews.visible(high,new BlockPos(0,0,10),eye,true));
        check(GameplayBlockViews.visible(high,new BlockPos(0,0,10),eye,false));
        check(!GameplayBlockViews.visible(high,new GroundPatch.Slab(0,0,10,1,1,11),eye));

        // All 32 blocks used to be submitted into every child. Independently
        // project actual model corners to prove the remaining draws cover them.
        var wall=new java.util.ArrayList<BlockPos>();
        for(int x=-4;x<4;x++)for(int y=-2;y<2;y++)wall.add(new BlockPos(x,y,5));
        var tiles=GameplayBlockViews.pack(view,wall);
        check(tiles.size()==5);
        int draws=0;
        for(int i=0;i<tiles.size();i++){
            var t=tiles.get(i);
            check(t.face().column()==2&&t.left()>=0&&t.bottom()>=0&&t.left()<t.right()&&t.bottom()<t.top()&&t.right()<=1024&&t.top()<=1024);
            for(int j=0;j<i;j++){
                var other=tiles.get(j);
                check(t.left()>=other.right()||t.right()<=other.left()||t.bottom()>=other.top()||t.top()<=other.bottom());
            }
            var planes=t.planes();
            for(var cell:wall)if(GameplayBlockViews.visible(planes,cell,eye))draws++;
        }
        check(draws>=wall.size()&&3*draws<2*wall.size()*tiles.size());
        for(var cell:wall)for(int corner=0;corner<8;corner++){
            double x=cell.getX()+(corner&1),y=cell.getY()+((corner&2)==0?0:1.5),z=cell.getZ()+((corner&4)==0?0:1);
            double u=512*(1-x/(z*rear.tanX())),v=512*(1+y/(z*rear.tanY()));
            check(tiles.stream().anyMatch(t->u>=t.left()&&u<=t.right()&&v>=t.bottom()&&v<=t.top()&&
                    GameplayBlockViews.visible(t.planes(),cell,eye)));
        }
    }
    private static void cameraCaptureCadence(){
        var cadence=new GameplayCaptureCadence();long start=1_000_000_000L;
        var play=new GameplayCaptureCadence(true);
        check(play.renderPaced()&&!cadence.renderPaced());
        check(play.firstWait(.012)==.012);
        var idle=new GameplayCaptureCadence(true);
        idle.captured(start,1000);
        check(Double.isNaN(idle.firstWait(Double.NaN))&&idle.firstWait(Double.POSITIVE_INFINITY)==Double.POSITIVE_INFINITY);
        check(idle.idlePolls()==0);
        check(idle.firstWait(.004999)==.004999&&idle.firstWait(.012)==.001&&idle.firstWait(.010)==.001);
        check(idle.firstWait(.009)==.001&&idle.firstWait(.008)==.008);
        check(idle.idlePolls()==3);
        idle.captured(start+16_666_667,1000);
        check(idle.idlePolls()==0);
        check(idle.firstWait(.005)==.001&&idle.firstWait(.004)==.004&&idle.firstWait(.005)==.001);
        check(idle.firstWait(.004)==.004&&idle.firstWait(.005)==.001);
        check(idle.firstWait(.006)==.006);
        idle.captured(start+33_333_333,1000);
        check(idle.firstWait(.002999,true)==.002999&&idle.firstWait(.003,false)==.003);
        check(idle.firstWait(.003,true)==.001&&idle.firstWait(.004,true)==.001&&idle.firstWait(.003,true)==.001);
        check(idle.firstWait(.008,true)==.008&&idle.idlePolls()==3);
        var fixture=new GameplayCaptureCadence();
        fixture.captured(start,1000);
        check(fixture.firstWait(.012)==.012);
        // At 60 FPS a near-16.67 ms secondary throttle would throw away
        // alternating frames, especially under ordinary render jitter.
        int delivered=0;
        for(int i=0;i<120;i++){
            long frame=start+i*1_000_000_000L/GameplayCaptureCadence.RENDER_FPS+(i%2==0?0:700_000L);
            long camera=i<4?0:1000+i/4*60;
            if(play.ready(frame,camera)){
                check(play.ready(frame,camera)); // Busy slots do not advance the gate.
                play.captured(frame,camera);delivered++;
                check(!play.ready(frame,camera+1)&&!play.ready(frame-1,camera+1));
            }
        }
        check(delivered==120);
        check(cadence.ready(start,0));cadence.captured(start,1000);
        check(!cadence.ready(start+24_999_999L,1020));
        check(cadence.ready(start+25_000_000L,1020)); // Fresh view wins before the next ordinary HUD capture.
        check(!cadence.ready(start+25_000_000L,1000));
        check(!cadence.ready(start+25_000_000L,999)); // Regressed camera cannot request the faster cadence.
        check(!cadence.ready(start+25_000_000L,0)); // UI-only/missing camera keeps the existing cadence.
        check(cadence.ready(start+50_000_000L,0));
        // Simulate a busy readback: checking readiness consumes neither the
        // camera identity nor the interval; the following frame can retry.
        check(cadence.ready(start+26_000_000L,1020));cadence.captured(start+26_000_000L,1020);
        check(!cadence.ready(start+50_000_000L,1030));
        check(cadence.ready(start+51_000_000L,1030));
        check(!cadence.ready(start+75_999_999L,1020));
        check(cadence.ready(start+76_000_000L,1020));cadence.captured(start+76_000_000L,0);
        check(!cadence.ready(start+101_000_000L,1020)); // Missing-camera capture cannot make the old view new again.
        check(cadence.ready(start+101_000_000L,1030));
        check(!cadence.ready(start+75_000_000L,1030)); // Monotonic clock regression never bypasses the gate.
    }
    private static void walkReadback(){
        int[] posts={0};
        var wake=new GameplayWalkReadback(()->posts[0]++);
        long at=1_000_000_000L;
        var step=new dev.minecome.terrain.GameplayMovement.AcceptedStep(at,1000,.12,0);
        var before=walkSample(990,0,0);
        var moved=walkSample(1025,.045,0);
        var still=walkSample(1015,.004,0);
        long after=at+30_000_000L;
        wake.signal(moved,after);
        check(!wake.waiting()&&posts[0]==0);
        wake.begin(step,moved,at,120); // future baseline cannot arm the receiver
        check(!wake.waiting());
        wake.begin(new dev.minecome.terrain.GameplayMovement.AcceptedStep(at,1000,Double.NaN,0),before,at,120);
        check(!wake.waiting());
        wake.begin(new dev.minecome.terrain.GameplayMovement.AcceptedStep(at,1000,0,0),before,at,120);
        check(!wake.waiting());
        wake.begin(step,before,at,120);
        for(var other:new dev.minecome.gameplay.GameplayAimReader.RenderSample[]{
                null,before,still,walkSample(999,.04,0),walkSample(1010,-.04,0),walkSample(1020,.04,1),
                walkSample(1031,.05,0),walkSample(1020,.005,0)}){
            wake.signal(other,after);
            check(!wake.claim(other,after)&&posts[0]==0);
        }
        wake.signal(moved,after);
        wake.signal(moved,after);
        check(posts[0]==1&&!wake.claim(still,after));
        check(wake.claim(moved,after)&&!wake.waiting()&&!wake.claim(moved,after));
        wake.begin(step,before,after,120);
        check(!wake.waiting());
        var second=new dev.minecome.terrain.GameplayMovement.AcceptedStep(at,1000,.12,0);
        wake.begin(second,before,at,120);
        wake.end();
        wake.signal(moved,after);
        check(posts[0]==1&&!wake.claim(moved,after));
        wake.begin(second,before,at,120);
        check(!wake.claim(moved,at+64_000_000L));
        wake.end();
        wake.begin(second,before,at+64_000_000L,120);
        check(!wake.waiting());
        wake.begin(second,before,after,120);
        check(wake.claim(moved,after)&&posts[0]==1); // camera already arrived during draw
        check(wake.advance()==1.0/120-.001);
        var late=new dev.minecome.terrain.GameplayMovement.AcceptedStep(at,1000,.12,0);
        var returned=walkSample(1080,.045,0);
        long slow=at+90_000_000L;
        wake.begin(late,before,slow,90);
        check(!wake.waiting());
        wake.begin(late,still,slow,60); // post-step baseline
        check(!wake.waiting());
        wake.begin(late,before,slow,60);
        wake.signal(returned,slow);
        check(wake.waiting()&&posts[0]==2&&!wake.claim(returned,at+120_000_000L));
        wake.end();
        wake.begin(late,before,at+120_000_000L,60);
        check(!wake.waiting());
        wake.begin(late,before,slow,60);
        check(wake.claim(returned,slow)&&wake.advance()==1.0/60-.001);
        wake.begin(late,before,slow,60);
        check(!wake.waiting()); // one camera per accepted step, across both rates
    }
    private static dev.minecome.gameplay.GameplayAimReader.RenderSample walkSample(long utc,double x,int perspective){
        var origin=new net.minecraft.util.math.Vec3d(x,0,0);
        var direction=new net.minecraft.util.math.Vec3d(1,0,0);
        var up=new net.minecraft.util.math.Vec3d(0,1,0);
        return new dev.minecome.gameplay.GameplayAimReader.RenderSample(
            new dev.minecome.gameplay.GameplayBlocks.Aim(utc,utc*1_000_000L,origin,direction,4.5,true,-1,false),
            new GameplayWorldRenderer.View(origin,direction,up,1.2),perspective,3);
    }
    private static void nativeViewAdmission(){
        var origin=net.minecraft.util.math.Vec3d.ZERO;
        var direction=new net.minecraft.util.math.Vec3d(1,0,0);
        var up=new net.minecraft.util.math.Vec3d(0,1,0);
        var tick=new dev.minecome.gameplay.GameplayAimReader.RenderSample(
            new dev.minecome.gameplay.GameplayBlocks.Aim(1000,1_000_000_000L,origin,direction,4.5,true,-1,false),
            new GameplayWorldRenderer.View(origin,direction,up,1.2),1,3);
        var newer=new dev.minecome.gameplay.GameplayAimReader.RenderSample(
            new dev.minecome.gameplay.GameplayBlocks.Aim(1020,1_020_000_000L,origin,direction,4.5,true,-1,false),
            new GameplayWorldRenderer.View(origin,direction,up,1.2),2,3);
        var admission=new GameplayNativeViewAdmission();
        var axes=new HudInputProtocol.Orientation(1080,0,1,0,0,0,1);
        var view=admission.drawingView(newer,axes,1090);
        check(view.origin()==origin&&view.forward().z==-1&&view.up().y==1&&view.verticalFovRadians()==1.2);
        check(newer.aim().capturedUtcMs()==1020&&newer.view().forward()==direction&&admission.current()==null);
        check(admission.drawTiming().get("original_p50_ms").getAsInt()==70&&admission.drawTiming().get("draw_p50_ms").getAsInt()==10);
        check(admission.drawingView(newer,axes,1181)==newer.view());
        check(admission.drawingView(newer,axes,1079)==newer.view());
        check(admission.drawingView(newer,new HudInputProtocol.Orientation(1019,0,1,0,0,0,1),1050)==newer.view());
        check(admission.drawingView(newer,null,1100)==newer.view());
        check(admission.drawTiming().get("presentation_axes").getAsLong()==1);
        var applied=new java.util.concurrent.atomic.AtomicReference<dev.minecome.gameplay.GameplayAimReader.RenderSample>();
        admission.admit(tick,1005,1_005_000_000L,applied::set);
        check(admission.current()==tick&&applied.get().perspective()==1);
        // Native publication arrives between ticks: the next render must use it
        // immediately, with matching perspective/aim and the original source age.
        admission.beginFrame(newer,1025,1_025_000_000L,applied::set);
        check(admission.current()==newer&&applied.get()==newer&&applied.get().perspective()==2);
        check(admission.frame(1049,1_049_000_000L)==newer&&admission.frame(1049,1_049_000_000L).aim().capturedUtcMs()==1020);
        boolean blocked=false;try{admission.admit(tick,1030,1_030_000_000L,applied::set);}catch(IllegalStateException e){blocked=true;}
        check(blocked&&applied.get()==newer&&admission.frame(1049,1_049_000_000L)==newer);
        check(admission.frame(1321,1_050_000_000L)==null); // Original UTC expires even inside a frame.
        check(admission.frame(1050,1_320_000_001L)==null); // Independent monotonic expiry remains.
        admission.endFrame();check(admission.frame(1050,1_050_000_000L)==null);
        admission.beginFrame(newer,1321,1_321_000_000L,applied::set);
        check(admission.current()==null&&applied.get()==null&&admission.frame(1321,1_321_000_000L)==null);
        admission.endFrame();admission.admit(tick,1005,1_005_000_000L,applied::set);
        admission.beginFrame(null,1010,1_010_000_000L,applied::set);
        check(admission.current()==null&&applied.get()==null&&admission.frame(1010,1_010_000_000L)==null);
        admission.endFrame();admission.admit(tick,1005,1_005_000_000L,applied::set);
        boolean rejected=false;try{admission.beginFrame(newer,1025,1_025_000_000L,s->{throw new IllegalStateException("client application failed");});}catch(IllegalStateException e){rejected=true;}
        check(rejected&&admission.current()==tick&&admission.frame(1025,1_025_000_000L)==null);
    }
    private static void worldButtons(HudInputProtocol.Identity id){
        var b=ByteBuffer.allocate(HudInputProtocol.MAPPING_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        b.put("MCHUDI05".getBytes(StandardCharsets.US_ASCII)).putInt(5).putInt(HudInputProtocol.MAPPING_BYTES);
        b.put(id.run().getBytes(StandardCharsets.US_ASCII)).putInt(id.producerPid()).putInt(id.targetPid()).putLong(id.producerStart()).putLong(id.targetStart()).putLong(id.expires());
        b.putLong(2).putLong(1000).putInt(1).putInt(2);
        b.position(HudInputProtocol.HEADER_BYTES);
        b.putLong(1).putLong(1000).putInt(7).putInt(1).putFloat(0).putFloat(0).putInt(0).putInt(0);
        b.putLong(2).putLong(1000).putInt(8).putInt(1).putFloat(0).putFloat(0).putInt(0).putInt(0);
        var snapshot=HudInputProtocol.decode(b.array(),id,0,1000,0,true,true,true);
        check(snapshot.events().size()==2&&snapshot.events().getFirst().kind()==7&&snapshot.events().getLast().kind()==8);
        for(boolean movement:new boolean[]{false,true})for(boolean gameplay:new boolean[]{false,true}){
            rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,movement,gameplay,false));
            if(!movement||!gameplay)rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,movement,gameplay,true));
        }
        rejects(()->HudInputProtocol.decode(b.array(),id,0,1251,0,true,true,true));
        for(int code=0;code<2;code++)for(int kind=7;kind<=8;kind++){
            var event=new HudInputProtocol.Event(1,1000,kind,code,0,0,0);
            HudInputProtocol.validateEvent(event,1250,true,true,true);check(true);
            rejects(()->HudInputProtocol.validateEvent(event,1251,true,true,true));
            rejects(()->HudInputProtocol.validateEvent(event,1000,true,true,false));
        }
        for(var event:new HudInputProtocol.Event[]{
            new HudInputProtocol.Event(1,1000,7,2,0,0,0),new HudInputProtocol.Event(1,1000,7,0,.1f,0,0),
            new HudInputProtocol.Event(1,1000,8,1,0,.1f,0),new HudInputProtocol.Event(1,1000,8,1,0,0,1),
            new HudInputProtocol.Event(1,1000,9,0,0,0,0),new HudInputProtocol.Event(1,1000,7,-1,0,0,0)})
            rejects(()->HudInputProtocol.validateEvent(event,1000,true,true,true));
        var gate=new HudInputGate(true,true);
        gate.apply(new HudInputProtocol.Event(1,1000,7,0,0,0,0),1000);
        gate.apply(new HudInputProtocol.Event(2,1000,4,0,.5f,.5f,0),1000);
        check(gate.heldButtonCount()==2); // Inventory and world channels cannot consume each other's release.
        gate.apply(new HudInputProtocol.Event(3,1000,8,0,0,0,0),1000);check(gate.heldButtonCount()==1);
        rejects(()->gate.apply(new HudInputProtocol.Event(4,1000,8,0,0,0,0),1000));
        gate.apply(new HudInputProtocol.Event(4,1000,5,0,.5f,.5f,0),1000);check(gate.heldButtonCount()==0);
        gate.apply(new HudInputProtocol.Event(5,1000,7,1,0,0,0),1000);
        rejects(()->gate.apply(new HudInputProtocol.Event(6,1000,7,1,0,0,0),1000));
        rejects(()->gate.apply(new HudInputProtocol.Event(7,1000,8,1,0,0,0),1000));
        gate.apply(new HudInputProtocol.Event(6,1000,1,'W',0,0,0),1000);
        gate.releaseAll();check(gate.heldButtonCount()==0&&gate.heldKeyCount()==0&&gate.sequence()==6);
        for(var old:new HudInputGate[]{new HudInputGate(),new HudInputGate(true)})rejects(()->old.apply(new HudInputProtocol.Event(1,1000,7,0,0,0,0),1000));
        b.putInt(96,2);
        check(HudInputProtocol.decode(b.array(),id,0,3000,1,true,true,true).events().isEmpty());
    }
    private static void renderOrientation(HudInputProtocol.Identity id,byte[] mapping){
        var b=ByteBuffer.wrap(mapping).order(ByteOrder.LITTLE_ENDIAN);
        var original=HudInputProtocol.decode(mapping,id,0,1000,0,true,true,true,true);
        check(original.orientation()==null);
        b.put(127,(byte)1);
        rejects(()->HudInputProtocol.decode(mapping,id,0,1000,0,true,true,true,true));
        b.position(104);
        b.put("MCV1".getBytes(StandardCharsets.US_ASCII)).putLong(900);
        b.putShort((short)-19660).putShort((short)26214).putShort((short)0);
        b.putShort((short)0).putShort((short)0).putShort(Short.MAX_VALUE);
        var live=HudInputProtocol.decode(mapping,id,0,1000,0,true,true,true,true);
        var orientation=live.orientation();
        check(orientation.equals(new HudInputProtocol.Orientation(900,-19660/32767.0,26214/32767.0,0,0,0,1)));
        check(live.events().equals(original.events()) && live.lastSequence()==original.lastSequence());
        check(!orientation.fresh(899) && orientation.fresh(900) && orientation.fresh(1000) && !orientation.fresh(1001));
        check(HudInputProtocol.decode(mapping,id,0,1001,0,true,true,true,true).equals(original));
        b.putLong(108,1000);
        check(HudInputProtocol.decode(mapping,id,0,999,0,true,true,true,true).equals(original));
        for(long invalid:new long[]{Long.MIN_VALUE,0,899,1001,Long.MAX_VALUE}){
            b.putLong(108,invalid);
            rejects(()->HudInputProtocol.decode(mapping,id,0,1000,0,true,true,true,true));
        }
        b.putLong(108,1000);
        b.put(107,(byte)'2');
        rejects(()->HudInputProtocol.decode(mapping,id,0,1000,0,true,true,true,true));
        b.put(107,(byte)'1');
        b.putShort(116,(short)0).putShort(118,Short.MIN_VALUE);
        rejects(()->HudInputProtocol.decode(mapping,id,0,1000,0,true,true,true,true));
        b.putShort(118,(short)0);
        rejects(()->HudInputProtocol.decode(mapping,id,0,1000,0,true,true,true,true));
        b.putShort(120,Short.MAX_VALUE);
        rejects(()->HudInputProtocol.decode(mapping,id,0,1000,0,true,true,true,true));
        b.putShort(120,(short)0).putShort(118,(short)-32767);
        check(HudInputProtocol.decode(mapping,id,0,1000,0,true,true,true,true).orientation().fy()==-1);
        b.putLong(80,0).putInt(100,0).putLong(128,0).putInt(148,0);
        for(int state:new int[]{0,2}){
            b.putInt(96,state);
            rejects(()->HudInputProtocol.decode(mapping,id,0,1000,0,true,true,true,true));
        }
        b.putInt(96,1).put(7,(byte)'5').putInt(8,5);
        rejects(()->HudInputProtocol.decode(mapping,id,0,1000,0,true,true,true));
    }
    private static void chat(HudInputProtocol.Identity id){
        var b=ByteBuffer.allocate(HudInputProtocol.MAPPING_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        b.put("MCHUDI06".getBytes(StandardCharsets.US_ASCII)).putInt(6).putInt(HudInputProtocol.MAPPING_BYTES);
        b.put(id.run().getBytes(StandardCharsets.US_ASCII)).putInt(id.producerPid()).putInt(id.targetPid()).putLong(id.producerStart()).putLong(id.targetStart()).putLong(id.expires());
        b.putLong(3).putLong(1000).putInt(1).putInt(3);
        b.putLong(128,3).putLong(136,1000).putInt(144,1).putInt(148,2);
        b.position(HudInputProtocol.HEADER_BYTES);
        b.putLong(1).putLong(1000).putInt(9).putInt(0x1f642).putFloat(0).putFloat(0).putInt(0).putInt(0);
        b.putLong(2).putLong(1000).putInt(10).putInt(13).putFloat(0).putFloat(0).putInt(0).putInt(0);
        b.putLong(3).putLong(1000).putInt(11).putInt(13).putFloat(0).putFloat(0).putInt(0).putInt(0);
        var snapshot=HudInputProtocol.decode(b.array(),id,0,1000,0,true,true,true,true);
        renderOrientation(id,b.array().clone());
        var middle=ByteBuffer.wrap(b.array().clone()).order(ByteOrder.LITTLE_ENDIAN);
        int k=HudInputProtocol.HEADER_BYTES+16;
        middle.putInt(k,7).putInt(k+4,2).putInt(k+40,8).putInt(k+44,2);
        middle.putInt(k+80,9).putInt(k+84,'T');
        var buttonEvents=HudInputProtocol.decode(middle.array(),id,0,1000,0,true,true,true,true).events();
        var mouseGate=new HudInputGate(true,true,true);
        mouseGate.apply(buttonEvents.getFirst(),1000);check(mouseGate.heldButtonCount()==1);
        rejects(()->mouseGate.apply(new HudInputProtocol.Event(2,1000,7,2,0,0,0),1000));
        mouseGate.apply(buttonEvents.get(1),1000);check(mouseGate.heldButtonCount()==0);
        rejects(()->HudInputProtocol.decode(middle.array(),id,0,1251,0,true,true,true,true));
        for(int kind:new int[]{4,5,7,8}){
            middle.putInt(k,kind).putInt(k+4,kind<7?2:3);
            rejects(()->HudInputProtocol.decode(middle.array(),id,0,1000,0,true,true,true,true));
        }
        middle.putInt(k,7).putInt(k+4,2).putFloat(k+8,.5f);
        rejects(()->HudInputProtocol.decode(middle.array(),id,0,1000,0,true,true,true,true));
        check(snapshot.events().size()==3&&snapshot.events().getFirst().code()==0x1f642&&snapshot.events().getLast().kind()==11);
        check(HudInputProtocol.decode(b.array(),id,3,1000,1,true,true,true,true).events().isEmpty());
        for(boolean movement:new boolean[]{false,true})for(boolean gameplay:new boolean[]{false,true})for(boolean blocks:new boolean[]{false,true}){
            rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,movement,gameplay,blocks,false));
            if(!movement||!gameplay||!blocks)rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,movement,gameplay,blocks,true));
        }
        rejects(()->HudInputProtocol.decode(b.array(),id,0,1251,0,true,true,true,true));
        b.putInt(148,3);rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,true,true,true,true));b.putInt(148,2);
        b.putInt(HudInputProtocol.HEADER_BYTES+36,1);rejects(()->HudInputProtocol.decode(b.array(),id,0,1000,0,true,true,true,true));b.putInt(HudInputProtocol.HEADER_BYTES+36,0);
        for(int code:new int[]{0x20,'/','T',0x7e,0xa0,0xd7ff,0xe000,0x1f642,0x10ffff}){
            var e=new HudInputProtocol.Event(1,1000,9,code,0,0,0);
            HudInputProtocol.validateEvent(e,1000,true,true,true,true);check(Character.codePointAt(GameplayChatInput.characters(code),0)==code);
            rejects(()->HudInputProtocol.validateEvent(e,1000,true,true,true));
        }
        for(int code:new int[]{-1,0,0x1f,0x7f,0x80,0x9f,0xd800,0xdbff,0xdc00,0xdfff,0x110000,Integer.MAX_VALUE}){
            rejects(()->GameplayChatInput.characters(code));
            rejects(()->HudInputProtocol.validateEvent(new HudInputProtocol.Event(1,1000,9,code,0,0,0),1000,true,true,true,true));
        }
        for(int code:new int[]{8,9,13,27,35,36,37,38,39,40,46})for(int kind:new int[]{10,11}){
            HudInputProtocol.validateEvent(new HudInputProtocol.Event(1,1000,kind,code,0,0,0),1000,true,true,true,true);check(GameplayChatInput.glfw(code)>=256);
        }
        for(int code:new int[]{0,16,17,18,32,45,47,65,0xbf}){
            rejects(()->GameplayChatInput.glfw(code));
            rejects(()->HudInputProtocol.validateEvent(new HudInputProtocol.Event(1,1000,10,code,0,0,0),1000,true,true,true,true));
        }
        for(int code:new int[]{0x54,0xbf,0x10,0x11,0x70,0x74})for(int kind:new int[]{1,2}){
            var event=new HudInputProtocol.Event(1,1000,kind,code,0,0,0);
            HudInputProtocol.validateEvent(event,1000,true,true,true,true);check(true);
            rejects(()->HudInputProtocol.validateEvent(event,1000,true,true,true));
        }
        for(var event:new HudInputProtocol.Event[]{new HudInputProtocol.Event(1,1000,9,'a',.1f,0,0),new HudInputProtocol.Event(1,1000,9,'a',0,0,1),
                new HudInputProtocol.Event(1,1000,10,8,0,.1f,0),new HudInputProtocol.Event(1,1000,11,8,0,0,1),new HudInputProtocol.Event(1,1000,12,8,0,0,0)})
            rejects(()->HudInputProtocol.validateEvent(event,1000,true,true,true,true));
        var gate=new HudInputGate(true,true,true);
        gate.apply(new HudInputProtocol.Event(1,1000,10,8,0,0,0),1000);
        gate.apply(new HudInputProtocol.Event(2,1000,10,8,0,0,0),1000);check(gate.heldKeyCount()==1); // Native bounded editor repeat.
        gate.apply(new HudInputProtocol.Event(3,1000,9,'W',0,0,0),1000);check(gate.heldKeyCount()==1&&gate.heldButtonCount()==0);
        gate.apply(new HudInputProtocol.Event(4,1000,11,8,0,0,0),1000);check(gate.heldKeyCount()==0);
        rejects(()->gate.apply(new HudInputProtocol.Event(5,1000,11,8,0,0,0),1000));
        gate.apply(new HudInputProtocol.Event(5,1000,1,27,0,0,0),1000);
        gate.apply(new HudInputProtocol.Event(6,1000,10,27,0,0,0),1000);check(gate.heldKeyCount()==2); // Distinct world/editor key channels.
        rejects(()->gate.apply(new HudInputProtocol.Event(7,1000,10,27,0,0,0),1000));
        gate.apply(new HudInputProtocol.Event(7,1000,2,27,0,0,0),1000);
        gate.apply(new HudInputProtocol.Event(8,1000,11,27,0,0,0),1000);check(gate.heldKeyCount()==0);
        gate.apply(new HudInputProtocol.Event(9,1000,10,13,0,0,0),1000);
        rejects(()->gate.apply(new HudInputProtocol.Event(10,1000,10,13,0,0,0),1000));
        rejects(()->gate.apply(new HudInputProtocol.Event(11,1000,9,'a',0,0,0),1000));
        gate.releaseAll();check(gate.sequence()==9&&gate.heldKeyCount()==0&&gate.heldButtonCount()==0);
        // F5 is a balanced world-key request, not a repeatable editor key.
        gate.apply(new HudInputProtocol.Event(10,1000,1,0x74,0,0,0),1000);
        check(gate.heldKeyCount()==1);
        rejects(()->gate.apply(new HudInputProtocol.Event(11,1000,1,0x74,0,0,0),1000));
        gate.apply(new HudInputProtocol.Event(11,1000,2,0x74,0,0,0),1000);
        check(gate.heldKeyCount()==0);
        rejects(()->gate.apply(new HudInputProtocol.Event(12,1000,2,0x74,0,0,0),1000));
        gate.apply(new HudInputProtocol.Event(12,1000,1,0x74,0,0,0),1000);
        gate.releaseAll();check(gate.heldKeyCount()==0&&gate.sequence()==12);
        for(int hand:new int[]{'F','Q'}){
            var hands=new HudInputGate(true,true,true);
            var down=new HudInputProtocol.Event(1,1000,1,hand,0,0,0);
            rejects(()->hands.apply(down,1251));
            rejects(()->hands.apply(new HudInputProtocol.Event(1,1000,1,hand,0,0,1),1000));
            for(var old:new HudInputGate[]{new HudInputGate(),new HudInputGate(true),new HudInputGate(true,true)})
                rejects(()->old.apply(down,1000));
            hands.apply(down,1000);check(hands.heldKeyCount()==1);
            rejects(()->hands.apply(new HudInputProtocol.Event(2,1000,1,hand,0,0,0),1000));
            hands.apply(new HudInputProtocol.Event(2,1000,2,hand,0,0,0),1000);
            rejects(()->hands.apply(new HudInputProtocol.Event(3,1000,2,hand,0,0,0),1000));
            check(hands.heldKeyCount()==0&&hands.sequence()==2);
        }
        for(var legacy:new HudInputGate[]{new HudInputGate(),new HudInputGate(true),new HudInputGate(true,true)})
            rejects(()->legacy.apply(new HudInputProtocol.Event(1,1000,1,0x74,0,0,0),1000));
        rejects(()->new HudInputReader(id,true,true,false,true));
        var ack=new HudInputReader.Acknowledgement(3,1000,1,2,0);
        new HudInputReader(id,true,true,true,true).acknowledge(ack);check(true);
        rejects(()->new HudInputReader(id,true,true,true).acknowledge(ack));
        b.putInt(96,2);check(HudInputProtocol.decode(b.array(),id,0,3000,1,true,true,true,true).events().isEmpty());
    }
}

package dev.minecome.gameplay;

import dev.minecome.terrain.SurfaceMotion;

import com.google.gson.*;
import dev.minecome.hud.HudInputProtocol;
import dev.minecome.terrain.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShapes;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Persistent ownership and bounded worker tests; actual vanilla actions run in GameplayBlocksFixture. */
public final class GameplayBlocksTests {
    private static int checks;
    private static final HudInputProtocol.Identity BLOCKS_ID=new HudInputProtocol.Identity("b".repeat(32),12,345,34,678,Long.MAX_VALUE);
    private static JsonObject readSnapshot(Path file)throws IOException{
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }
    private interface Action{void run()throws Exception;}
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void reject(Action action,String message)throws Exception{
        try{action.run();throw new AssertionError(message);}catch(IOException|IllegalArgumentException expected){checks++;}
    }
    private static final GroundSurface SURFACE=new GroundSurface(){
        public String run(){return "blocks-fixture";}public String sourceKind(){return "fixture";}public String sha256(){return "a".repeat(64);}
        public double centerX(){return 100;}public double centerY(){return 200;}public double centerZ(){return 50;}
        public List<GroundPatch.Point> points(){return List.of();}public List<GroundPatch.Slab> slabs(){return List.of();}public List<GroundPatch.Cell> cells(){return List.of();}
        public double heightAt(double x,double z){return 64;}public double groundForFeet(double x,double z,double r){return 64;}
        public boolean containsFeet(double x,double z,double margin){return x-margin>=-4&&x+margin<=4&&z-margin>=-4&&z+margin<=4;}
        public boolean wide(){return true;}
    };
    private static void write(Path path,JsonObject json)throws IOException{Files.writeString(path,json.toString());}
    /** Opt-in camera hot-path comparison. A mix of cube, slab, stair
     * and empty shapes must stay identical for this stationary build. */
    private static void cameraBenchmark(){
        var cells=new HashMap<BlockPos,net.minecraft.util.shape.VoxelShape>();
        var cube=VoxelShapes.fullCube();
        var slab=VoxelShapes.cuboid(0,0,0,1,.5,1);
        var stair=VoxelShapes.union(slab,VoxelShapes.cuboid(.5,.5,0,1,1,1));
        for(int i=0;i<64;i++)cells.put(new BlockPos(i%8,64,i/8),
                switch(i%4){case 0->cube;case 1->slab;case 2->stair;default->VoxelShapes.empty();});
        var camera=new GameplayCameraCollision();
        var first=camera.capture(cells,0,0);
        check(first.complete()&&!first.boxes().isEmpty(),"Camera performance fixture did not produce geometry");
        int repeats=12_000;
        for(int i=0;i<2_000;i++)if(camera.capture(cells,0,0)!=first)throw new AssertionError("Warm-up snapshot changed");
        var thread=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        long allocated=thread.getCurrentThreadAllocatedBytes(),start=System.nanoTime();
        for(int i=0;i<repeats;i++)if(camera.capture(cells,0,0)!=first)throw new AssertionError("Static camera snapshot changed");
        long elapsed=System.nanoTime()-start,bytes=thread.getCurrentThreadAllocatedBytes()-allocated;
        System.out.printf(Locale.ROOT,"Static mixed camera geometry, 64 cells, %d samples: %.2f us/capture, %d bytes/capture%n",
                repeats,elapsed/(1000.0*repeats),bytes/repeats);
    }
    public static void main(String[] args)throws Exception{
        if(Arrays.equals(args,new String[]{"benchmark"})){cameraBenchmark();return;}
        checks+=GameplayTreePartsTests.run();
        check(GameplayTreeRoom.small("minecraft:birch_sapling[stage=0]")==GameplayTreeRoom.BIRCH&&
                GameplayTreeRoom.small("minecraft:oak_sapling[stage=1]")==GameplayTreeRoom.OAK&&
                GameplayTreeRoom.small("minecraft:dirt")==null,"Only supported saplings select a crown");
        for(var tree:GameplayTreeRoom.values()){
            check(tree.fits(tree.reserve+4,3,2)&&!tree.fits(tree.reserve+3,3,2)&&
                    !tree.fits(4096,Integer.MAX_VALUE,1),"Tree reserve includes root credit and pending edits");
            check(tree.first(0,0)==0&&tree.first(1,0)==tree.lowest&&tree.first(-1,1)==tree.lowest,
                    "Crown and trunk columns are distinct");
        }
        for(var species:List.of("oak","birch")){
            String sapling="minecraft:"+species+"_sapling[stage=0]";
            String leaves="minecraft:"+species+"_leaves[distance=1,persistent=false,waterlogged=false]";
            check(GameplayBlocksPalette.supportsState(sapling)&&GameplayBlocksPalette.supportsState(leaves)&&
                    GameplayBlocksLedger.canReconcileChange(sapling,sapling.replace("=0","=1"),false)&&
                    !GameplayBlocksLedger.canReconcileChange(sapling,GameplayTreeParts.log(sapling),false),"Require growth receipt");
            check(GameplayBlocksLedger.canReconcileChange(leaves,leaves.replace("=1","=7"),false)&&
                    !GameplayBlocksLedger.canReconcileChange(leaves,leaves.replace("waterlogged=false","waterlogged=true"),false)&&
                    !GameplayBlocksLedger.canReconcileChange(leaves,leaves.replace("persistent=false","persistent=true"),true),
                    "Leaf distance never changes ownership, moisture or persistence");
        }
        Path root=Files.createTempDirectory("minecome-gameplay-blocks-").toRealPath();
        var save=GameplayWorld.prepare(root.resolve("instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE);
        check(ledger.initial.isEmpty()&&ledger.initialRevision==0,"Fresh ownership starts empty without seeding blocks");
        var low=new GameplayBlocksLedger.Cell(-4,56,-4);var high=new GameplayBlocksLedger.Cell(3,80,3);
        var cells=Set.of(low,high,new GameplayBlocksLedger.Cell(2,64,0));
        ledger.persist(1,cells);
        var reopened=new GameplayBlocksLedger(save,SURFACE);
        check(reopened.initial.equals(cells)&&reopened.initialRevision==1,"Ownership survives a new controller without resetting");
        check(GameplayBlocksLedger.blocks(cells).get(0).getAsJsonObject().get("x").getAsInt()==-4,"Canonical order is stable");
        check(GameplayBlocksLedger.allowed(SURFACE,low)&&GameplayBlocksLedger.allowed(SURFACE,high),"Whole boundary cells are supported");
        for(var outside:List.of(new GameplayBlocksLedger.Cell(-5,64,0),new GameplayBlocksLedger.Cell(4,64,0),new GameplayBlocksLedger.Cell(0,55,0),new GameplayBlocksLedger.Cell(0,81,0)))
            check(!GameplayBlocksLedger.allowed(SURFACE,outside),"Outside building coverage rejected");
        reject(()->reopened.persist(0,cells),"Revision cannot go backward");
        reject(()->reopened.persist(1,Set.of()),"Same revision cannot silently change the ledger");
        reopened.persist(2,Set.of(low));
        check(new GameplayBlocksLedger(save,SURFACE).initial.equals(Set.of(low)),"Breaking removes ownership from persistent ledger");
        var good=JsonParser.parseString(Files.readString(ledger.path)).getAsJsonObject();
        for(String field:List.of("world_id","patch_run","patch_sha256","kind")){
            var changed=good.deepCopy();changed.addProperty(field,"foreign");write(ledger.path,changed);
            reject(()->new GameplayBlocksLedger(save,SURFACE),"Foreign identity rejected: "+field);
        }
        for(String field:List.of("schema","revision")){
            var changed=good.deepCopy();changed.addProperty(field,1.5);write(ledger.path,changed);
            reject(()->new GameplayBlocksLedger(save,SURFACE),"Fractional numeric identity/revision rejected");
            changed.addProperty(field,"1");write(ledger.path,changed);
            reject(()->new GameplayBlocksLedger(save,SURFACE),"String numeric identity/revision rejected");
        }
        var changed=good.deepCopy();changed.getAsJsonArray("blocks").add(changed.getAsJsonArray("blocks").get(0).deepCopy());write(ledger.path,changed);
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Duplicate ownership rejected");
        changed=good.deepCopy();changed.getAsJsonArray("blocks").get(0).getAsJsonObject().addProperty("state","minecraft:dirt");write(ledger.path,changed);
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Unimplemented block types rejected");
        changed=good.deepCopy();changed.getAsJsonArray("blocks").get(0).getAsJsonObject().addProperty("x",4);write(ledger.path,changed);
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Stored cells must remain inside capture");
        changed=good.deepCopy();for(int i=0;i<64;i++)changed.getAsJsonArray("blocks").add(new JsonObject());write(ledger.path,changed);
        reject(()->new GameplayBlocksLedger(save,SURFACE),"More than64 cells rejected before parsing entries");
        Files.writeString(ledger.path," ".repeat(GameplayBlocksLedger.MAX_BYTES+1));
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Oversized ledger rejected");
        write(ledger.path,good);var retained=new GameplayBlocksLedger(save,SURFACE);
        Files.writeString(ledger.path,good+" ");
        reject(()->retained.persist(3,Set.of()),"Concurrent external edits preserved instead of overwritten");
        write(ledger.path,good);

        Path evidence=Files.createDirectories(root.resolve("runtime/evidence/block-writer"));
        var workerLedger=new GameplayBlocksLedger(save,SURFACE);
        var worker=new GameplayBlocksFiles(root,evidence,workerLedger,BLOCKS_ID);
        // Thousands of faster-than-consumer publications replace one latest slot.
        for(int i=3;i<=1002;i++)worker.publish(i,Map.of(high,"minecraft:stone"),i,1000+i);
        check(worker.needsSnapshot(1002,false),"Legacy relay still receives a heartbeat for an unchanged build");
        worker.close();long deadline=System.nanoTime()+3_000_000_000L;
        while(!worker.finished()&&System.nanoTime()<deadline)Thread.sleep(5);
        check(worker.finished()&&worker.failure()==null,"Writer drains and finishes cleanly");
        check(worker.persistedRevision()==1002,"Last confirmed revision reaches persistent ownership");
        var sent=readSnapshot(evidence.resolve("gameplay-blocks.json"));
        check(sent.get("revision").getAsInt()==1002&&sent.get("seq").getAsInt()==1002&&sent.get("utc_ms").getAsLong()==2002&&
                sent.get("run").getAsString().equals(BLOCKS_ID.run())&&sent.get("target_pid").getAsInt()==BLOCKS_ID.targetPid()&&
                sent.get("target_start_filetime").getAsString().equals("678")&&sent.getAsJsonArray("blocks").equals(GameplayBlocksLedger.blocks(Set.of(high))),
                "Last server frame survives overwrite pressure with its own time, sequence and identity");
        var finalLedger=new GameplayBlocksLedger(save,SURFACE);
        check(finalLedger.initialRevision==1002&&finalLedger.initial.equals(Set.of(high)),"Final file and saved ledger agree");
        check(worker.writes()<1000,"Latest-value worker coalesces excess publication");
        reject(()->new GameplayBlocksFiles(root,evidence,finalLedger,BLOCKS_ID),"Existing session output never adopted");
        Path outside=Files.createDirectories(root.resolve("outside-evidence"));
        reject(()->new GameplayBlocksFiles(root,outside,finalLedger,BLOCKS_ID),"Session output stays in evidence directory");
        worldSnapshotTests(root);
        aimTests(root,save);
        terrainLedgerTests(root);
        exploreBuildTests(root);
        worldBlockStateTests(root);
        enchantingOwnershipTests(root);
        anvilOwnershipTests(root);
        grindstoneOwnershipTests(root);
        stonecutterTests(root);
        smithingOwnershipTests(root);
        fletchingOwnershipTests(root);
        redstoneOwnershipTests(root);
        ladderOwnershipTests(root);
        scaffoldTests(root);
        signTests(root);
        lightOwnershipTests(root);
        brewingOwnershipTests(root);
        hopperOwnershipTests(root);
        observerAndDropperTests(root);
        materialTests(root);
        floorCoverTests(root);
        railTests(root);
        cropTests(root);
        blockToolTests();
        waterTests(root);
        chestOwnershipTests(root);
        portableStorageTests(root);
        wireOwnershipTests(root);
        slotSyncTests();
        miningTimingTests();
        resumeAdmissionTests();
        airSwingTests();
        for(String reason:List.of("wire_requires_owned_solid_support","unsupported_block_item","block_capacity",
                "occupied_target","unowned_switch_support","vanilla_placement_collision","terrain_hit_outside_capture"))
            check(GameplayBlocks.placementHint(reason)!=null,"Actionable placement feedback for "+reason);
        for(String reason:List.of("aim_stale","no_owned_block_hit","aim_expired_before_dispatch","cancelled_before_dispatch","untrusted text"))
            check(GameplayBlocks.placementHint(reason)==null,"Do not show transient misses or raw diagnostics");
        cameraVisibilityTests();
        cameraCollisionTests();
        renderStateTests();
        renderChunkTests();
        repeaterTests();
        comparatorTests();
        hingeTests();
        doorTests(root);
        checks+=GameplayBedsTests.run();
        checks+=GameplayGrazingTests.run();
        bedTests(root);
        pistonTests(root);
        tntOwnershipTests();tntMotionTests();
        nearestSurfaceTests();
        int layoutChecks=GameplayMineralLayoutTests.run();
        System.out.println("GameplayMineralLayoutTests: "+layoutChecks+" checks passed");
        checks+=layoutChecks;
        System.out.println("GameplayBlocksTests: "+checks+" checks passed; no game calls");
    }
    private static void pistonTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("piston-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var base=new GameplayBlocksLedger.Cell(0,65,0);
        reject(()->ledger.persist(1,Map.of(new GameplayBlocksLedger.Cell(0,63,0),
            "minecraft:piston[extended=false,facing=up]")),"No piston below the sampled floor");
        int rev=0;
        check(!GameplayBlocksPalette.supportsBlock("minecraft:piston_head")&&
            !GameplayBlocksPalette.supportsBlock("minecraft:moving_piston"),"Only the base has a placeable item");
        for(String name:List.of("piston","sticky_piston")){
            var id="minecraft:"+name;
            check(GameplayBlocksPalette.supportsBlock(id),"Piston base missing");
            for(var dir:net.minecraft.util.math.Direction.values()){
                var cell=new GameplayBlocksLedger.Cell(base.pos().offset(dir));
                String kind=name.equals("piston")?"normal":"sticky";
                String folded=id+"[extended=false,facing="+dir.asString()+"]";
                String active=folded.replace("false","true");
                String head="minecraft:piston_head[facing="+dir.asString()+",short=false,type="+kind+"]";
                check(GameplayBlocksPalette.supportsState(folded)&&GameplayPistonParts.link(folded)==null&&
                    GameplayBlocksPalette.supportsState(active)&&GameplayBlocksPalette.supportsState(head)&&
                    !GameplayBlocksPalette.supportsState(head.replace("short=false","short=true"))&&
                    !GameplayBlocksPalette.supportsState(head.replace("piston_head","moving_piston"))&&
                    !GameplayBlocksPalette.supportsState("minecraft:moving_piston[facing="+dir.asString()+",type="+kind+"]"),
                    "Only permanent piston states can be saved");
                check(!GameplayBlocksLedger.canReconcileChange(folded,active,false)&&
                    !GameplayBlocksLedger.canReconcileChange(active,folded,true)&&
                    !GameplayBlocksPalette.placementMatches(folded,active),"Only an admitted movement can displace cells");
                int next=++rev;
                reject(()->ledger.persist(next,Map.of(base,active)),"Missing piston head");
                reject(()->ledger.persist(next,Map.of(cell,head)),"Missing piston base");
                reject(()->ledger.persist(next,Map.of(base,folded,cell,head)),"Head on retracted base");
                String other=head.replace(kind,kind.equals("normal")?"sticky":"normal");
                reject(()->ledger.persist(next,Map.of(base,active,cell,other)),"Wrong piston kind");
                var wrong=new GameplayBlocksLedger.Cell(base.pos().offset(dir.getOpposite()));
                reject(()->ledger.persist(next,Map.of(base,active,wrong,head)),"Head on wrong side");
                var pair=Map.of(base,active,cell,head);
                ledger.persist(next,pair);
                check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(pair),"Piston reload "+active);
            }
        }
    }

    private static void hingeTests(){
        String gate="minecraft:oak_fence_gate[facing=north,in_wall=false,open=false,powered=false]";
        String open=gate.replace("open=false","open=true");
        String reversed=open.replace("north","south");
        String trap="minecraft:copper_trapdoor[facing=east,half=top,open=false,powered=false,waterlogged=false]";
        String iron=trap.replace("copper","iron"),power=iron.replace("open=false,powered=false","open=true,powered=true");
        var palette=GameplayBlocksPalette.blockIds();
        check(GameplayHinges.IDS.size()==51&&palette.containsAll(GameplayHinges.IDS),"All woods, iron and copper registered");
        check(GameplayHinges.toggled(gate,open)&&GameplayHinges.toggled(open,gate)&&GameplayHinges.toggled(gate,reversed)&&
                !GameplayHinges.toggled(reversed,gate)&&!GameplayHinges.toggled(gate,open.replace("north","east")),
                "Opening a gate from behind flips facing on its axis, never on close");
        check(GameplayHinges.toggled(trap,trap.replace("open=false","open=true"))&&
                !GameplayHinges.toggled(iron,power)&&!GameplayHinges.manual(iron)&&!GameplayBlocksPalette.circuitUse(iron),
                "Copper can be clicked but iron requires power");
        check(GameplayBlocksPalette.placementMatches(iron,power)&&!GameplayBlocksPalette.placementMatches(trap,power)&&
                !GameplayBlocksPalette.placementMatches(iron,power.replace("top","bottom"))&&
                !GameplayBlocksPalette.placementMatches(gate,open),"Power edges can change initial opening, not mounting");
        String aged=trap.replace("copper","exposed_copper");
        for(boolean reopening:List.of(true,false)){
            check(GameplayBlocksLedger.canReconcileChange(gate,gate.replace("in_wall=false","in_wall=true"),reopening)&&
                    GameplayBlocksLedger.canReconcileChange(gate,reversed,reopening)&&
                    GameplayBlocksLedger.canReconcileChange(power,iron,reopening),"Shape, hinge and power survive replay");
            check(GameplayBlocksLedger.canReconcileChange(trap,aged,reopening)&&
                    !GameplayBlocksLedger.canReconcileChange(aged,trap,reopening)&&
                    !GameplayBlocksLedger.canReconcileChange(trap,trap.replace("copper","oxidized_copper"),reopening)&&
                    !GameplayBlocksLedger.canReconcileChange(trap.replace("copper","waxed_copper"),aged,reopening),
                    "Only unsealed copper ages, one step at a time");
            for(String invalid:List.of(iron.replace("open=false","open=true"),iron.replace("top","bottom"),
                    power.replace("east","west"),gate,trap,"minecraft:stone"))
                check(!GameplayBlocksLedger.canReconcileChange(iron,invalid,reopening),"Invalid iron transition "+invalid);
        }
        for(String bad:List.of(trap.replace("waterlogged=false","waterlogged=true"),trap.replace("top","left"),
                trap.replace("open=false","open=False"),gate.replace("north","up"),gate.replace("oak","iron"),
                gate.replace("in_wall=false,",""),gate.replace("powered=false","open=false,powered=false")))
            check(!GameplayBlocksPalette.supportsState(bad),"Noncanonical opening "+bad);
    }
    private static void bedTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("bed-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var foot=new GameplayBlocksLedger.Cell(2,64,0);var head=new GameplayBlocksLedger.Cell(3,64,0);
        String base="minecraft:red_bed[facing=east,occupied=false,part=foot]";
        String top=base.replace("part=foot","part=head");
        check(GameplayBlocksPalette.blockIds().containsAll(GameplayBeds.ids())&&
                GameplayBlocksPalette.requiresBlockEntity(base)&&GameplayBlocksPalette.requiresBlockEntity(top)&&
                !GameplayBlocksPalette.containerState(base),"Both bed cells have an entity but no inventory");
        check(GameplayBlocksLedger.canReconcileChange(base,base.replace("false","true"),false)&&
                !GameplayBlocksLedger.canReconcileChange(base,base.replace("false","true"),true)&&
                !GameplayBlocksLedger.canReconcileChange(base,base.replace("red","yellow"),false),
                "A saved bed cannot change color or occupancy on disk");
        reject(()->ledger.persist(1,Map.of(foot,base)),"An isolated bed foot cannot be saved");
        reject(()->ledger.persist(1,Map.of(head,top)),"An isolated bed head cannot be saved");
        for(String wrong:List.of(base,"minecraft:stone",top.replace("red","blue"),top.replace("false","true"),top.replace("east","west")))
            reject(()->ledger.persist(1,Map.of(foot,base,head,wrong)),"Mismatched bed halves rejected");
        var pair=Map.of(foot,base,head,top);
        ledger.persist(1,pair);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(pair),"Bed pair reopens together");
        Files.writeString(ledger.path,Files.readString(ledger.path).replace("part=head","part=foot"));
        reject(()->new GameplayBlocksLedger(save,SURFACE,true),"Corrupted head rejected on reopen");
    }
    private static void doorTests(Path root)throws Exception{
        String oak="minecraft:oak_door[facing=east,half=lower,hinge=left,open=false,powered=false]";
        String open=oak.replace("open=false","open=true");
        String upper=oak.replace("lower","upper");
        String copper=oak.replace("oak","copper");
        String iron=oak.replace("oak","iron");
        check(GameplayHinges.lower(oak)&&GameplayHinges.cells(oak)==2&&GameplayHinges.cells(upper)==2&&
                GameplayHinges.cells("minecraft:iron_trapdoor")==1&&GameplayHinges.cells("minecraft:stone")==1,
                "One placement reserves both door panels");
        check(GameplayHinges.mate(oak).equals(upper)&&GameplayHinges.mate(upper).equals(oak)&&
                GameplayHinges.mate("minecraft:iron_trapdoor")==null,"Exact counterpart preserves hinge and orientation");
        check(!GameplayBlocks.hasBuildingRoom(4096,4095,0,2)&&GameplayBlocks.hasBuildingRoom(4096,4094,0,2)&&
                !GameplayBlocks.hasBuildingRoom(4096,4094,1,2)&&!GameplayBlocks.hasBuildingRoom(4096,4094,0,3),
                "Door and falling anvil cannot claim each other's reserved slots");
        check(GameplayHinges.toggled(oak,open)&&!GameplayHinges.toggled(oak,open.replace("left","right"))&&
                !GameplayHinges.toggled(oak,open.replace("east","west"))&&!GameplayHinges.toggled(oak,open.replace("lower","upper"))&&
                !GameplayHinges.manual(iron)&&GameplayHinges.manual(copper),"Door clicks change only OPEN on hand-operated panels");
        check(GameplayHinges.reconcile(copper,copper.replace("copper","exposed_copper"))&&
                !GameplayHinges.reconcile(copper,copper.replace("copper","waxed_copper"))&&
                GameplayHinges.placement(iron,iron.replace("open=false,powered=false","open=true,powered=true")),
                "Door power and age transitions preserve block identity");
        var save=GameplayWorld.prepare(root.resolve("door-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var bottom=new GameplayBlocksLedger.Cell(2,64,0);var top=new GameplayBlocksLedger.Cell(2,65,0);
        reject(()->ledger.persist(1,Map.of(bottom,oak)),"A lower panel alone cannot be saved");
        reject(()->ledger.persist(1,Map.of(top,upper)),"An upper panel alone cannot be saved");
        for(var wrong:List.of(oak,"minecraft:stone",upper.replace("left","right"),upper.replace("open=false","open=true"),
                upper.replace("east","west"),upper.replace("oak","birch")))
            reject(()->ledger.persist(1,Map.of(bottom,oak,top,wrong)),"Mismatched door panels rejected");
        var pair=Map.of(bottom,oak,top,upper);
        ledger.persist(1,pair);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(pair),"Both panels reopen together");
        Files.writeString(ledger.path,Files.readString(ledger.path).replace("half=upper","half=lower"));
        reject(()->new GameplayBlocksLedger(save,SURFACE,true),"A corrupt second panel cannot be adopted on reopen");
    }
    private static void resumeAdmissionTests(){
        var gate=new dev.minecome.hud.HudInputGate(true,true,true);
        long utc=5_000;
        gate.apply(new HudInputProtocol.Event(1,utc,HudInputProtocol.FOCUS,0,0,0,0),utc);
        check(!GameplayBlocks.allowInput(true,!gate.suspended(),true,false,false,false),
                "Losing focus disables block and item actions");
        gate.apply(new HudInputProtocol.Event(2,utc,HudInputProtocol.FOCUS,1,0,0,0),utc);
        gate.apply(new HudInputProtocol.Event(3,utc,7,1,0,0,0),utc);
        check(GameplayBlocks.allowInput(true,!gate.suspended(),true,false,false,false)&&gate.heldButtonCount()==1,
                "The first fresh use after a resume is admitted before another simulation tick");
        gate.apply(new HudInputProtocol.Event(4,utc,8,1,0,0,0),utc);
        check(gate.heldButtonCount()==0&&gate.sequence()==4,"Resume does not synthesize another press");
        for(int blocked=1;blocked<64;blocked++)
            check(!GameplayBlocks.allowInput((blocked&1)==0,(blocked&2)==0,(blocked&4)==0,
                    (blocked&8)!=0,(blocked&16)!=0,(blocked&32)!=0),
                    "Reject stale authority, unavailable player, menu, overlay or pause after resume");
    }
    private static void airSwingTests(){
        long utc=5_000,now=1_000_000_000L;
        var direction=new Vec3d(0,-1,0);
        var air=new GameplayBlocks.Aim(utc,now,Vec3d.ZERO,direction,4.5,true,-1,false);
        var ground=new GameplayBlocks.Aim(utc,now,Vec3d.ZERO,direction,4.5,true,1.62,true);
        var scenery=new GameplayBlocks.Aim(utc,now,Vec3d.ZERO,direction,4.5,true,0,false);
        var wall=new GameplayBlocks.Aim(utc,now,Vec3d.ZERO,new Vec3d(1,0,0),4.5,true,3.49,false,
                Vec3d.ZERO,new Vec3d(-1,0,0));
        var press=new HudInputProtocol.Event(1,utc,7,0,0,0,0);
        for(boolean limited:new boolean[]{false,true}){
            for(var miss:List.of(air,ground,scenery,wall)){
                check(GameplayBlocks.missCooldown(press,miss,utc,now,0,limited)==(limited?10:0),
                        "Air, ground, scenery and native walls get the same vanilla miss cooldown");
                check(GameplayBlocks.missCooldown(press,miss,utc,now,1,limited)<0,"Outstanding attack cooldown blocks a new miss");
                check(GameplayBlocks.missCooldown(null,miss,utc,now,0,limited)<0,"A held repeat has no new press");
                for(var edge:List.of(new HudInputProtocol.Event(2,utc,8,0,0,0,0),
                        new HudInputProtocol.Event(3,utc,7,1,0,0,0),
                        new HudInputProtocol.Event(4,utc-251,7,0,0,0,0),
                        new HudInputProtocol.Event(5,utc+101,7,0,0,0,0)))
                    check(GameplayBlocks.missCooldown(edge,miss,utc,now,0,limited)<0,
                            "Release, use or stale primary edge cannot swing");
            }
            for(var ray:List.of(new GameplayBlocks.Aim(utc,now,Vec3d.ZERO,direction,4.5,false,-1,false),
                    new GameplayBlocks.Aim(utc-301,now,Vec3d.ZERO,direction,4.5,true,1,true),
                    new GameplayBlocks.Aim(utc,now-300_000_001L,Vec3d.ZERO,direction,4.5,true,1,false),
                    new GameplayBlocks.Aim(utc-301,now,Vec3d.ZERO,direction,4.5,true,-1,false),
                    new GameplayBlocks.Aim(utc,now-300_000_001L,Vec3d.ZERO,direction,4.5,true,-1,false)))
                check(GameplayBlocks.missCooldown(press,ray,utc,now,0,limited)<0,
                        "Unknown or stale ray cannot swing");
        }
    }
    private static void miningTimingTests(){
        long start=-2_100_000_000L;
        for(long duration:List.of(0L,50_000_000L,10_000_000_000L,29_999_999_999L)){
            long finalStrike=start+duration;
            check(!GameplayBlocks.actionExpired(true,start,false,0,finalStrike),"Valid held Survival attack");
            check(!GameplayBlocks.actionExpired(true,start,true,finalStrike,finalStrike+50_000_000L),
                    "A predicted break remains pending for the authoritative tick");
            check(!GameplayBlocks.actionExpired(true,start,true,finalStrike,finalStrike+2_000_000_000L)&&
                    GameplayBlocks.actionExpired(true,start,true,finalStrike,finalStrike+2_000_000_001L),
                    "Final strike has its own bounded confirmation deadline");
        }
        check(GameplayBlocks.actionExpired(true,start,false,0,start+30_000_000_001L),"Unfinished attack remains bounded");
        check(GameplayBlocks.actionExpired(false,start,false,0,start+2_000_000_001L),"Placement has no mining extension");
    }
    private static void slotSyncTests(){
        for(long elapsed:List.of(0L,50_000_000L,99_999_999L)){
            check(GameplayBlocks.awaitingSlotSync(8,0,true,elapsed),"A click may precede the selected-slot packet");
            check(!GameplayBlocks.awaitingSlotSync(0,0,true,elapsed),"An acknowledged selection is checked immediately");
            check(!GameplayBlocks.awaitingSlotSync(8,0,false,elapsed),"A different requested item or count cannot wait for approval");
        }
        for(long elapsed:List.of(-1L,100_000_000L,300_000_000L))
            check(!GameplayBlocks.awaitingSlotSync(8,0,true,elapsed),"Slot synchronization has a fixed deadline");
    }
    private static void renderStateTests(){
        // Equal canonical values can be different immutable state instances.
        record Sample(String name){}
        var a=new GameplayBlocksLedger.Cell(1,64,0);
        var b=new GameplayBlocksLedger.Cell(-8196,65,0);
        var c=new GameplayBlocksLedger.Cell(-17,66,0);
        var near=new BlockPos(1,64,0);var far=new BlockPos(-8196,65,0);var pending=new BlockPos(-17,66,0);
        var stone=new Sample("stone");var wood=new Sample("wood");
        var world=new HashMap<BlockPos,Sample>();
        world.put(near,stone);world.put(pending,wood);
        var owner=Map.of(a,"stone",b,"wood",c,"stone");
        Set<BlockPos> seen=Collections.newSetFromMap(new IdentityHashMap<>());
        int[] reads={0},names={0};
        var cache=new GameplayRenderStates<Map<BlockPos,Sample>,Map<BlockPos,Sample>,Sample>(
            (source,x,z)->source,
            (source,pos)->{reads[0]++;seen.add(pos);return source.get(pos);},
            state->{names[0]++;return state.name();});
        var first=cache.snapshot(owner,world);
        check(first.size()==1&&first.get(near)==stone,"Missing chunks and client predictions never render");
        for(int frame=0;frame<60;frame++)check(cache.snapshot(owner,world)==first,"Partial render snapshot reused");
        check(reads[0]==183&&seen.size()==3&&names[0]==2,"All three cells checked each frame without rebuilding positions or names");
        world.put(pending,new Sample("sand"));
        check(cache.snapshot(owner,world)==first,"Changing an excluded prediction leaves the visible snapshot intact");
        world.put(far,wood);world.put(pending,stone);
        var returned=cache.snapshot(owner,world);
        check(returned.size()==3&&returned.get(far)==wood&&returned.get(pending)==stone,"Chunk return and prediction correction appear on the next frame");
        var replacement=new Sample("stone");world.put(near,replacement);
        var current=cache.snapshot(owner,world);
        check(current!=returned&&current.get(near)==replacement&&returned.get(near)==stone,"Equal-valued replacement updates identity without mutating earlier frames");
        world.remove(far);world.put(pending,wood);
        var partial=cache.snapshot(owner,world);
        check(partial.size()==1&&partial.get(near)==replacement,"Unloading and a new prediction immediately hide previously drawn states");
        check(cache.snapshot(Map.of(c,"wood"),world).equals(Map.of(pending,wood)),"Ledger revision overrides unchanged observations and removes revoked cells");
        check(cache.snapshot(Map.of(),world).isEmpty(),"Empty ownership clears the render snapshot");

        var moving=new Sample("moving_piston");
        var payload=new HashMap<BlockPos,Sample>();
        int[] lookups={0};
        var animation=new GameplayRenderStates<Map<BlockPos,Sample>,Map<BlockPos,Sample>,Sample>(
            (source,x,z)->source,Map::get,Sample::name,state->state==moving,
            (chunk,pos,state)->{lookups[0]++;return payload.get(pos);});
        var owned=Map.of(a,"stone",c,"wood");
        world.put(near,moving);world.put(pending,wood);
        var initial=animation.snapshot(owned,world);
        check(initial.equals(Map.of(pending,wood)),"Moving piston waits for client payload");
        payload.put(near,wood);
        check(animation.snapshot(owned,world)==initial,"Wrong moving payload stays hidden");
        payload.put(near,stone);
        var sliding=animation.snapshot(owned,world);
        check(sliding.get(near)==moving&&animation.snapshot(owned,world)==sliding,
            "Late matching payload draws the actual moving block and reuses the snapshot");
        payload.remove(near);
        check(!animation.snapshot(owned,world).containsKey(near),"Removing the entity hides an identical moving state");
        payload.put(near,stone);
        check(animation.snapshot(owned,world).get(near)==moving,"Replaced entity can resume the animation");
        check(animation.snapshot(owned,null).isEmpty(),"Chunk unload drops moving slots without a block entity read");
        world.put(near,stone);
        check(animation.snapshot(owned,world).get(near)==stone&&lookups[0]==6,
            "Settled cells render normally without block entity reads");
    }
    private static void comparatorTests(){
        var states=new HashSet<String>();
        check(GameplayBlocksPalette.supportsBlock("minecraft:comparator"),"Comparator item");
        for(String facing:List.of("north","east","south","west"))for(String mode:List.of("compare","subtract"))
            for(boolean power:new boolean[]{false,true}){
                String state="minecraft:comparator[facing="+facing+",mode="+mode+",powered="+power+"]";
                check(states.add(state)&&GameplayBlocksPalette.supportsState(state)&&GameplayBlocksPalette.circuitUse(state)&&
                    GameplayBlocksPalette.requiresBlockEntity(state)&&!GameplayBlocksPalette.containerState(state),
                    "Comparator has a signal entity and no inventory");
            }
        for(String a:states)for(String b:states){
            boolean sameSetting=a.substring(0,a.indexOf(",powered")).equals(b.substring(0,b.indexOf(",powered")));
            boolean sameFacing=a.substring(0,a.indexOf(",mode")).equals(b.substring(0,b.indexOf(",mode")));
            check(GameplayBlocksPalette.samePlacementRequest(a,b)==a.equals(b)&&
                GameplayBlocksPalette.placementMatches(a,b)==sameSetting,"Power may change between admission and confirmation");
            check(GameplayBlocksPalette.comparatorCycle(a,b)==(sameFacing&&!sameSetting),"Comparator click must change mode only");
            check(GameplayBlocksLedger.canReconcileChange(a,b,true)==sameSetting&&
                GameplayBlocksLedger.canReconcileChange(a,b,false)==sameFacing,"Comparator direction must persist and mode must reopen");
        }
        for(String bad:List.of("minecraft:comparator","minecraft:comparator[facing=up,mode=compare,powered=false]",
            "minecraft:comparator[facing=east,mode=default,powered=true]","minecraft:comparator[facing=east,mode=subtract,powered=0]",
            "minecraft:comparator[mode=subtract,facing=west,powered=true]","minecraft:comparator[facing=west,mode=subtract,powered=true,signal=3]"))
            check(!GameplayBlocksPalette.supportsState(bad)&&!GameplayBlocksPalette.comparatorState(bad),"Invalid comparator state "+bad);
        for(String state:states)for(String other:List.of("minecraft:stone","minecraft:repeater[delay=1,facing=west,locked=false,powered=true]"))
            check(!GameplayBlocksLedger.canReconcileChange(state,other,false)&&!GameplayBlocksLedger.canReconcileChange(other,state,false)&&
                !GameplayBlocksPalette.comparatorCycle(state,other),"Foreign component replaced comparator");
    }

    private static void repeaterTests(){
        var gates=new HashSet<String>();
        check(GameplayBlocksPalette.blockIds().contains("minecraft:repeater")&&
            GameplayBlocksPalette.supportsBlock("minecraft:repeater"),"Repeater in build palette");
        for(var facing:List.of("north","south","east","west"))for(int delay=1;delay<=4;delay++)
            for(boolean locked:List.of(false,true))for(boolean powered:List.of(false,true)){
                String state="minecraft:repeater[delay="+delay+",facing="+facing+",locked="+locked+",powered="+powered+"]";
                check(gates.add(state)&&GameplayBlocksPalette.supportsState(state)&&GameplayBlocksPalette.circuitUse(state)&&
                    !GameplayBlocksPalette.requiresBlockEntity(state),"Supported repeater state "+state);
            }
        for(var before:gates){
            for(var after:gates){
                // Lock and power changes are independent of orientation and delay.
                String a=before.substring(0,before.indexOf(",locked="));
                String b=after.substring(0,after.indexOf(",locked="));
                boolean same=a.equals(b);
                int delay=Integer.parseInt(a.substring(a.indexOf('=')+1,a.indexOf(',')));
                boolean next=a.replace("delay="+delay,"delay="+(delay%4+1)).equals(b);
                boolean locksOnly=before.equals(after)||same&&!before.contains("powered=true")&&!after.contains("powered=true");
                check(GameplayBlocksPalette.samePlacementRequest(before,after)==locksOnly,"Only the side lock may race a placement request");
                check(GameplayBlocksPalette.placementMatches(before,after)==same,"Placement must preserve delay and direction");
                check(GameplayBlocksPalette.repeaterCycle(before,after)==next,"Only one delay change per use");
                for(boolean reload:List.of(false,true))check(GameplayBlocksLedger.canReconcileChange(before,after,reload)==(same||next),
                    "Allow only signal updates or one valid delay step");
            }
            for(var bad:List.of("minecraft:repeater",before.replaceFirst("delay=.","delay=0"),before.replaceFirst("delay=.","delay=5"),
                before.replaceFirst("facing=[a-z]+","facing=up"),before.replace("locked=",""),before.replace("powered=","POWERED=")))
                check(!GameplayBlocksPalette.supportsState(bad)&&!GameplayBlocksPalette.repeaterState(bad),"Malformed repeater state rejected");
            for(var other:List.of("minecraft:redstone_block","minecraft:redstone_lamp[lit=true]","minecraft:stone"))
                check(!GameplayBlocksLedger.canReconcileChange(before,other,false)&&
                    !GameplayBlocksLedger.canReconcileChange(other,before,true),"No substitutions for repeaters");
        }
        check(!GameplayBlocksPalette.repeaterCycle(null,null)&&!GameplayBlocksPalette.sameRepeater(null,null),"Absent state is not a repeater");
        check(GameplayBlocks.placementHint("repeater_requires_owned_support").contains("solid"),"Support feedback");
    }
    private static void renderChunkTests(){
        record Chunk(int x,int z){}
        var confirmed=new HashMap<GameplayBlocksLedger.Cell,String>();
        var loaded=new HashMap<Chunk,Map<BlockPos,String>>();
        for(int x=-24;x< -8;x++)for(int z=-8;z<8;z++){
            var pos=new BlockPos(x,64,z);
            confirmed.put(new GameplayBlocksLedger.Cell(pos),"stone");
            loaded.computeIfAbsent(new Chunk(x>>4,z>>4),k->new HashMap<>()).put(pos,"stone");
        }
        int[] probes={0},reads={0};
        var states=new GameplayRenderStates<Map<Chunk,Map<BlockPos,String>>,Map<BlockPos,String>,String>(
            (world,x,z)->{probes[0]++;return world.get(new Chunk(x,z));},
            (chunk,pos)->{reads[0]++;return chunk.get(pos);},s->s);
        var full=states.snapshot(confirmed,loaded);
        check(full.size()==256&&probes[0]==4&&reads[0]==256,"Probe once per loaded chunk at negative boundaries");
        var key=new Chunk(-2,-1);
        var hidden=loaded.remove(key);
        var partial=states.snapshot(confirmed,loaded);
        check(partial.size()==192&&full.size()==256&&Collections.disjoint(partial.keySet(),hidden.keySet()),"Unload one of four groups immediately");
        for(int frame=0;frame<32;frame++)check(states.snapshot(confirmed,loaded)==partial,"Distant chunk remains absent");
        check(probes[0]==34*4&&reads[0]==256+33*192,"No per-cell lookup while absent");
        var near=new BlockPos(-17,64,-1);
        hidden.put(near,"wood");
        loaded.put(key,hidden);
        var missing=states.snapshot(confirmed,loaded);
        check(missing.size()==255&&!missing.containsKey(near),"Reload identical shared states and hide one prediction");
        var replacement=new HashMap<>(hidden);
        replacement.put(near,"stone");
        loaded.put(key,replacement);
        check(states.snapshot(confirmed,loaded).equals(full),"Chunk identity can change without an intervening miss");
        loaded.clear();
        var empty=states.snapshot(confirmed,loaded);
        check(empty.isEmpty()&&states.snapshot(confirmed,loaded)==empty,"All chunks absent, no stale geometry");
        check(states.chunkProbes()==probes[0]&&states.stateReads()==reads[0]&&states.ownedSamples()==38L*256,
            "Count actual chunk probes and state reads independently");
        loaded.put(key,replacement);
        check(states.snapshot(Map.of(new GameplayBlocksLedger.Cell(near),"stone"),loaded).equals(Map.of(near,"stone")),
            "Ownership revisions while away discard all old groups");
    }
    private static void wallGridTests()throws Exception{
        var eye=new Vec3d(.5,65.62,.5);
        for(boolean x:new boolean[]{true,false})for(int step:new int[]{-1,1}){
            var d=x?new Vec3d(step,0,0):new Vec3d(0,0,step);
            for(int cm=70;cm<451;cm++){
                double distance=cm*.01;
                var ray=new GameplayBlocks.Aim(1,1,eye,d,4.5,true,distance,false,eye,d.negate());
                var hit=GameplayWall.hit(ray);var p=hit.getBlockPos();
                var side=hit.getSide();
                check((x?side.getOffsetX():side.getOffsetZ())==-step&&p.getY()==65,
                    "Place toward the eye on all four signed axes");
                var center=Vec3d.ofCenter(p);
                check(Math.abs(center.subtract(eye).dotProduct(d)+.5-distance)<=.50000001,
                    "Nearest wall grid plane");
                check(hit.getPos().squaredDistanceTo(center)<.5&&hit.getPos().subtract(center).dotProduct(d)==.5,
                    "Actual AIR cell contact is on the rear of the cube");
            }
        }
        var east=new Vec3d(1,0,0);var west=east.negate();
        reject(()->GameplayWall.hit(new GameplayBlocks.Aim(1,1,eye,east,4.5,true,2,false,new Vec3d(3,65.6,.5),west)),
                "Camera behind wall cannot place through it");
        reject(()->new GameplayBlocks.Aim(1,1,eye,east,4.5,true,2,true,eye,west),"Terrain never doubles as a wall");
        reject(()->new GameplayBlocks.Aim(1,1,eye,east,4.5,true,2,false,eye,east),"Back face");
        reject(()->new GameplayBlocks.Aim(1,1,eye,east,4.5,true,2,false,eye,new Vec3d(-1,Double.NaN,0)),"Nonfinite normal");
        var oblique=new Vec3d(1,0,.8).normalize();
        var origin=new Vec3d(.5,65.62,.64);
        var snap=GameplayWall.hit(new GameplayBlocks.Aim(1,1,origin,oblique,4.5,true,1.95/oblique.x,false,origin,west));
        check(snap.getBlockPos().equals(new BlockPos(1,65,1)),"Oblique ray snaps to the visible row, not the cell beyond its exit");
    }
    private static void nearestSurfaceTests()throws Exception{
        wallGridTests();
        var eye=new Vec3d(0,65.62,0);var direction=new Vec3d(1,-1,0).normalize();
        var ground=new GameplayBlocks.Aim(1,1,eye,direction,4.5,true,2,true);
        check(GameplayBlocks.terrainPrecedesBlock(5,ground,3)&&!GameplayBlocks.terrainPrecedesBlock(6,ground,3),
                "Pour at a nearer ground hit, never collect through it");
        check(GameplayBlocks.terrainPrecedesBlock(1,ground,3),"Nearer captured ground remains placeable when a farther owned block intersects the same ray");
        for(double blockDistance:List.of(1.5,2.0,2.049,2.05))check(!GameplayBlocks.terrainPrecedesBlock(1,ground,blockDistance),"Earlier/equal Minecraft block keeps priority within existing5cm tolerance");
        check(GameplayBlocks.terrainPrecedesBlock(1,ground,2.051),"Ground takes priority only beyond existing obstruction tolerance");
        for(int action:List.of(0,2,3))check(!GameplayBlocks.terrainPrecedesBlock(action,ground,3),"Mining/button/workstation/ignition cannot bypass nearer terrain occlusion");
        var wall=new GameplayBlocks.Aim(1,1,eye,direction,4.5,true,2,false);
        check(!GameplayBlocks.terrainPrecedesBlock(1,wall,3),"Native wall hit cannot become a ground placement");
        var unknown=new GameplayBlocks.Aim(1,1,eye,direction,4.5,false,-1,false);
        check(!GameplayBlocks.terrainPrecedesBlock(1,unknown,3),"Unknown native obstruction cannot become a ground placement");
        check(!GameplayBlocks.terrainPrecedesBlock(1,ground,Double.NaN),"Invalid Minecraft distance cannot prefer terrain");
    }
    private static void chestOwnershipTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("chest-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var a=new GameplayBlocksLedger.Cell(0,64,0);
        long revision=0;
        for(String id:List.of("minecraft:chest","minecraft:trapped_chest")){
            check(GameplayBlocksPalette.blockIds().contains(id)&&GameplayBlocksPalette.supportsBlock(id)&&
                    !GameplayBlocksPalette.supportsState(id),"Chest item has explicit saved state");
            for(String facing:List.of("north","south","east","west")){
                var single=id+"[facing="+facing+",type=single,waterlogged=false]";
                var left=single.replace("single","left");
                var right=single.replace("single","right");
                var b=switch(facing){
                    case "north"->new GameplayBlocksLedger.Cell(1,64,0);
                    case "east"->new GameplayBlocksLedger.Cell(0,64,1);
                    case "south"->new GameplayBlocksLedger.Cell(-1,64,0);
                    default->new GameplayBlocksLedger.Cell(0,64,-1);
                };
                for(var name:List.of(single,left,right)){
                    check(GameplayBlocksPalette.requiresBlockEntity(name)&&GameplayBlocksPalette.supportsState(name)&&
                            GameplayBlocksLedger.canReconcileChange(name,name,true),"Container identity: "+name);
                    check(!GameplayBlocksPalette.supportsState(name.replace("false","true"))&&
                            !GameplayBlocksLedger.canReconcileChange(name,"minecraft:barrel[facing=north,open=false]",false),
                            "No water or substitution");
                }
                check(GameplayChests.change(a.pos(),left,true).equals(new GameplayChests.Change(b.pos(),single,right))&&
                        GameplayChests.change(b.pos(),right,false).equals(new GameplayChests.Change(a.pos(),left,single))&&
                        GameplayChests.change(a.pos(),single,true)==null,"Join and split preserve the correct partner");
                var joining=GameplayChests.change(a.pos(),left,true);
                check(joining.matches(b.pos(),single,right)&&!joining.matches(a.pos(),single,right)&&
                        !joining.matches(b.pos(),left,right)&&!joining.matches(b.pos(),single,left),
                        "Only the exact pending partner can defer reconciliation while joining");
                check(!GameplayBlocksLedger.canReconcileChange(left,right,false)&&
                        !GameplayBlocksLedger.canReconcileChange(single,left,false)&&
                        !GameplayBlocksLedger.canReconcileChange(right,single,true)&&
                        GameplayBlocksLedger.canReconcileChange(right,single,false),"Only live splits may reconcile outside a confirmed join");
                final long next=++revision;
                reject(()->ledger.persist(next,Map.of(a,left)),"An orphan chest half cannot persist");
                reject(()->ledger.persist(next,Map.of(a,left,b,single)),"Both halves must agree");
                reject(()->ledger.persist(next,Map.of(a,left,b,right.replace(id,id.endsWith(":chest")?"minecraft:trapped_chest":"minecraft:chest"))),
                        "Regular and trapped cannot pair");
                ledger.persist(next,Map.of(a,left,b,right));
                check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(Map.of(a,left,b,right)),
                        "A double chest survives reload in either direction");
                ledger.persist(++revision,Map.of(b,single));
                check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(Map.of(b,single)),"Remaining half reopens alone");
            }
        }
    }
    private static void portableStorageTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("portable-storage-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var layout=new TreeMap<GameplayBlocksLedger.Cell,String>();
        var ids=new TreeSet<>(Set.of("minecraft:ender_chest","minecraft:shulker_box"));
        for(String color:List.of("black","blue","brown","cyan","gray","green","light_blue","light_gray",
                "lime","magenta","orange","pink","purple","red","white","yellow"))
            ids.add("minecraft:"+color+"_shulker_box");
        check(ids.equals(GameplayPortableStorage.ITEMS)&&GameplayBlocksPalette.blockIds().containsAll(ids),
                "Ender chest, plain box and sixteen dyed shulkers are selectable");
        for(String id:ids){
            boolean ender=id.equals("minecraft:ender_chest");
            check(GameplayBlocksPalette.supportsBlock(id)&&!GameplayBlocksPalette.materialIds().contains(id)&&
                    GameplayPortableStorage.shulkerItem(id)==!ender&&!GameplayBlocksPalette.supportsState(id),
                    "Inventory item requires a separate oriented state "+id);
            for(String side:List.of("up","down","north","east","south","west")){
                String state=id+"[facing="+side+(ender?",waterlogged=false]":"]");
                if(ender&&(side.equals("up")||side.equals("down"))){
                    check(!GameplayBlocksPalette.supportsState(state)&&!GameplayPortableStorage.enderChest(state),
                            "An Ender chest must face horizontally");
                    continue;
                }
                check(GameplayPortableStorage.supported(state)&&GameplayPortableStorage.enderChest(state)==ender&&
                        GameplayPortableStorage.shulker(state)==!ender&&!GameplayPortableStorage.shulkerItem(state)&&
                        !GameplayBlocksPalette.supportsBlock(state)&&!GameplayChests.supported(state)&&!GameplayWater.carrier(state),
                        "Classify single dry storage separately from item IDs and joining chests "+state);
                check(GameplayBlocksPalette.supportsState(state)&&GameplayBlocksPalette.containerState(state)&&
                        GameplayBlocksPalette.requiresBlockEntity(state)&&GameplayBlocksPalette.sameContainer(state,state)&&
                        GameplayBlocksLedger.canReconcileChange(state,state,true),"Persist exact storage state "+state);
                String rotated=state.replace("facing="+side,side.equals("north")?"facing=south":"facing=north");
                String other=ender?"minecraft:chest[facing="+side+",type=single,waterlogged=false]":
                        (id.equals("minecraft:shulker_box")?"minecraft:purple_shulker_box":"minecraft:shulker_box")+"[facing="+side+"]";
                for(String replacement:List.of(rotated,other,"minecraft:stone")){
                    check(!GameplayBlocksPalette.sameContainer(state,replacement)&&
                            !GameplayBlocksPalette.placementMatches(state,replacement)&&
                            !GameplayBlocksLedger.canReconcileChange(state,replacement,false)&&
                            !GameplayBlocksLedger.canReconcileChange(state,replacement,true),
                            "Rotation, colour and container substitutions must be explicit "+state);
                }
                int i=layout.size();
                layout.put(new GameplayBlocksLedger.Cell(i%8-4,64+i/64,i/8%8-4),state);
            }
        }
        check(layout.size()==106,"Four Ender chest orientations and six for each of seventeen shulkers");
        check(!GameplayPortableStorage.supported(null)&&!GameplayPortableStorage.enderChest(null)&&
                !GameplayPortableStorage.shulker(null)&&!GameplayPortableStorage.shulkerItem(null),
                "Missing storage state or item ID is never selectable");
        for(String invalid:List.of("minecraft:ender_chest[facing=north]","minecraft:ender_chest[facing=south,waterlogged=true]",
                "minecraft:ender_chest[facing=east,type=single,waterlogged=false]","minecraft:ender_chest[waterlogged=false,facing=west]",
                "minecraft:ender_chest[facing=north,waterlogged=False]","minecraft:shulker_box[facing=up,waterlogged=false]",
                "minecraft:shulker_box[facing=down,waterlogged=true]","minecraft:shulker_box[facing=north,facing=north]",
                "minecraft:shulker_box[facing=diagonal]","minecraft:shulker_box[facing=UP]","minecraft:shulker_box[facing=up ]",
                "minecraft:shulker_box[facing=up,open=true]","minecraft:shulker_box[]","minecraft:light_grey_shulker_box",
                "minecraft:light_grey_shulker_box[facing=up]","other:red_shulker_box","other:red_shulker_box[facing=west]")){
            check(!GameplayPortableStorage.supported(invalid)&&!GameplayPortableStorage.shulkerItem(invalid)&&
                    !GameplayBlocksPalette.supportsBlock(invalid)&&!GameplayBlocksPalette.supportsState(invalid)&&
                    !GameplayBlocksPalette.containerState(invalid)&&!GameplayBlocksPalette.requiresBlockEntity(invalid),
                    "Reject malformed storage "+invalid);
            reject(()->ledger.persist(1,Map.of(layout.firstKey(),invalid)),"Invalid storage cannot enter the save");
        }
        ledger.persist(1,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),
                "All portable storage states survive a single save and reopen");
    }
    private static void waterTests(Path root)throws Exception{
        check(!GameplayBlocksPalette.supportsBlock("minecraft:lava"),"Only a bucket can place lava");
        var pool=new TreeMap<GameplayBlocksLedger.Cell,String>();
        for(int i=0;i<16;i++){
            var lava="minecraft:lava[level="+i+"]";
            check(GameplayLava.state(lava)&&GameplayBlocksPalette.supportsState(lava)&&
                    !GameplayBlocksPalette.requiresBlockEntity(lava),"Valid vanilla lava level");
            check(!GameplayWater.state(lava)&&!GameplayWater.carrier(lava),"Lava cannot irrigate or waterlog");
            check(GameplayLava.solidifies(lava,"minecraft:obsidian")== (i==0)&&
                    GameplayLava.solidifies(lava,"minecraft:cobblestone")== (i!=0),"Exact horizontal lava conversion");
            check(GameplayLava.solidifies(lava,"minecraft:basalt[axis=y]")&&
                    !GameplayLava.solidifies(lava,"minecraft:basalt[axis=x]"),"Only vertical basalt is natural");
            check(!GameplayLava.solidifies(lava,"minecraft:stone")&&
                    GameplayLava.solidifies("minecraft:water[level="+i+"]","minecraft:stone"),"Stone replaces water below lava");
            for(boolean load:List.of(false,true)){
                for(int j=0;j<16;j++)
                    check(GameplayBlocksLedger.canReconcileChange(lava,"minecraft:lava[level="+j+"]",load),
                            "Lava flow retains ownership");
                for(var other:List.of(GameplayWater.SOURCE,"minecraft:stone","minecraft:obsidian","minecraft:cobblestone",
                        "minecraft:basalt[axis=y]","minecraft:dirt"))
                    check(!GameplayBlocksLedger.canReconcileChange(lava,other,load)&&
                            !GameplayBlocksLedger.canReconcileChange(other,lava,load),"Conversions require vanilla confirmation");
            }
            pool.put(new GameplayBlocksLedger.Cell(i/4-2,64,i%4-2),lava);
        }
        for(String bad:List.of("minecraft:lava","minecraft:lava[level=-1]","minecraft:lava[level=02]",
                "minecraft:flowing_lava[level=0]","minecraft:lava_bucket","minecraft:lava[level=1,falling=true]"))
            check(!GameplayBlocksPalette.supportsState(bad)&&!GameplayLava.solidifies(bad,"minecraft:cobblestone"),
                    "Malformed lava state rejected");
        var hotSave=GameplayWorld.prepare(root.resolve("lava-instance/saves"),root);
        var hotLedger=new GameplayBlocksLedger(hotSave,SURFACE,true);
        hotLedger.persist(1,pool);
        check(new GameplayBlocksLedger(hotSave,SURFACE,true).initialStates.equals(pool),"Lava levels round trip");
        reject(()->hotLedger.persist(2,Map.of(new GameplayBlocksLedger.Cell(0,63,0),GameplayLava.SOURCE)),
                "Lava cannot consume captured ground");
        check(!GameplayBlocksPalette.supportsBlock("minecraft:water"),"Only the bucket can pour water");
        var layout=new TreeMap<GameplayBlocksLedger.Cell,String>();
        for(int i=0;i<16;i++){
            String name="minecraft:water[level="+i+"]";
            check(GameplayWater.state(name)&&GameplayBlocksPalette.supportsState(name),"Recognize all vanilla water levels");
            check(!GameplayBlocksPalette.requiresBlockEntity(name),"Plain water has no block entity");
            var c=new GameplayBlocksLedger.Cell(i/4-2,64,i%4-2);
            check(GameplayBlocksLedger.aboveFloor(SURFACE,c),"On the sampled surface");
            check(!GameplayBlocksLedger.aboveFloor(SURFACE,new GameplayBlocksLedger.Cell(c.x(),63,c.z())),"No void spill");
            for(boolean reload:List.of(false,true)){
                check(!GameplayBlocksLedger.canReconcileChange(name,"minecraft:stone",reload)&&
                        !GameplayBlocksLedger.canReconcileChange("minecraft:stone",name,reload),"No spontaneous material swap");
                for(int next=0;next<16;next++)
                    check(GameplayBlocksLedger.canReconcileChange(name,"minecraft:water[level="+next+"]",reload),
                            "Owned water levels update without releasing the cell");
            }
            layout.put(c,name);
        }
        for(String state:List.of("minecraft:water","minecraft:water[level=16]","minecraft:water[level=-1]",
                "minecraft:flowing_water[level=1]","minecraft:water[level=01]","minecraft:water[level=0,falling=true]",
                "minecraft:lava[level=16]","minecraft:water_bucket","minecraft:oak_slab[type=bottom,waterlogged=True]"))
            check(!GameplayBlocksPalette.supportsState(state),"Reject malformed or unsupported water "+state);
        for(int x:List.of(-5,-4,3,4))for(int y:List.of(55,63,64,65,80,81))
            check(GameplayBlocksLedger.aboveFloor(SURFACE,new GameplayBlocksLedger.Cell(x,y,0))==
                    (x>=-4&&x<4&&y>=64&&y<=80),"Flow must respect all three capture axes");
        var save=GameplayWorld.prepare(root.resolve("water-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        ledger.persist(1,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Source and flow levels round trip");
        reject(()->ledger.persist(2,Map.of(new GameplayBlocksLedger.Cell(0,63,0),GameplayWater.SOURCE)),"Reject hidden source below surface");
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Legacy relay cannot load fluid");
        var logged=new LinkedHashMap<GameplayBlocksLedger.Cell,String>();
        var stair="minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=true]";
        var fence="minecraft:oak_fence[east=true,north=false,south=false,waterlogged=true,west=true]";
        for(String wet:List.of(stair,fence,fence.replace("oak_fence","iron_bars"),fence.replace("oak_fence","glass_pane"),
                "minecraft:cobblestone_wall[east=none,north=low,south=low,up=false,waterlogged=true,west=none]",
                "minecraft:stone_slab[type=bottom,waterlogged=true]","minecraft:oak_slab[type=top,waterlogged=true]")){
            String dry=wet.replace("waterlogged=true","waterlogged=false");
            check(GameplayWater.carrier(wet)&&!GameplayWater.state(wet)&&!GameplayWater.carrier(dry),"Two layers share one cell");
            check(GameplayBlocksLedger.canReconcileChange(wet,GameplayWater.SOURCE,false)&&
                    !GameplayBlocksLedger.canReconcileChange(wet,GameplayWater.SOURCE,true)&&
                    !GameplayBlocksLedger.canReconcileChange(wet,"minecraft:water[level=1]",false),"Only a source remains on removal");
            for(boolean reload:List.of(false,true)){
                check(!GameplayBlocksLedger.canReconcileChange(dry,wet,reload)&&
                        !GameplayBlocksLedger.canReconcileChange(wet,dry,reload)&&
                        !GameplayBlocksLedger.canReconcileChange(GameplayWater.SOURCE,wet,reload),"Require explicit bucket or placement");
                check(!GameplayBlocksLedger.canReconcileChange(wet,"minecraft:stone",reload),"Refuse foreign substitution");
            }
            logged.put(new GameplayBlocksLedger.Cell(logged.size()-3,64,0),wet);
            reject(()->ledger.persist(2,Map.of(new GameplayBlocksLedger.Cell(0,63,0),wet)),"Reject buried wet block");
        }
        check(GameplayBlocksLedger.canReconcileChange(stair,stair.replace("straight","outer_left"),false)&&
                !GameplayBlocksLedger.canReconcileChange(stair,stair.replace("east","west"),false)&&
                !GameplayBlocksLedger.canReconcileChange(stair,stair.replace("bottom","top"),false),"Only the stair corner may change");
        check(GameplayBlocksLedger.canReconcileChange(fence,fence.replace("north=false","north=true"),false)&&
                !GameplayBlocksLedger.canReconcileChange(fence,fence.replace("north=false","north=true"),true)&&
                !GameplayBlocksLedger.canReconcileChange(fence,fence.replace("oak_fence","iron_bars"),false),"Only live connection changes");
        ledger.persist(2,logged);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(logged),"Wet shapes round trip as one cell each");
    }

    private static void meadowTests(){
        var soil=GameplayCrops.GRASS;
        check(GameplayMeadow.fertilizable(soil)&&GameplayMeadow.mealResult(soil,soil)&&
                !GameplayMeadow.mealResult(soil,GameplayCrops.DIRT),"Grass spread does not modify its origin");
        var lowerCell=new GameplayBlocksLedger.Cell(1,65,1);
        var upperCell=new GameplayBlocksLedger.Cell(1,66,1);
        for(var id:GameplayMeadow.IDS){
            check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.blockIds().contains(id),"Plant item supported");
            if(GameplayMeadow.supported(id)){
                check(GameplayBlocksPalette.supportsState(id)&&GameplayMeadow.mate(id)==null&&
                        !GameplayBlocksPalette.supportsState(id+"[half=lower]"),"Single plant has no half");
                continue;
            }
            var low=id+"[half=lower]";var high=id+"[half=upper]";
            check(!GameplayBlocksPalette.supportsState(id)&&GameplayBlocksPalette.supportsState(low)&&
                    GameplayBlocksPalette.supportsState(high)&&GameplayMeadow.lower(low)&&!GameplayMeadow.lower(high)&&
                    GameplayMeadow.mate(low).equals(high)&&GameplayMeadow.mate(high).equals(low),"Vertical plant parts");
            check(GameplayBlocksLedger.validPairs(java.util.Map.of(lowerCell,low,upperCell,high))&&
                    !GameplayBlocksLedger.validPairs(java.util.Map.of(upperCell,high))&&
                    !GameplayBlocksLedger.validPairs(java.util.Map.of(lowerCell,high,upperCell,low))&&
                    !GameplayBlocksLedger.validPairs(java.util.Map.of(lowerCell,low,upperCell,"minecraft:fern")),"Plant partners required");
            boolean flower=java.util.Set.of("minecraft:sunflower","minecraft:lilac","minecraft:peony","minecraft:rose_bush").contains(id);
            check(GameplayMeadow.mealResult(low,low)==flower&&GameplayMeadow.mealResult(high,high)==flower,
                    "Only tall flowers can drop a copy");
        }
        var shortGrass="minecraft:short_grass";var tall="minecraft:tall_grass[half=lower]";
        check(GameplayMeadow.mealResult(shortGrass,tall)&&!GameplayMeadow.mealResult("minecraft:fern",tall)&&
                !GameplayMeadow.mealResult(shortGrass,shortGrass)&&!GameplayMeadow.mealResult(shortGrass,GameplayMeadow.mate(tall)),
                "An upgrade needs a matching result");
        for(boolean reopening:List.of(false,true))
            check(!GameplayBlocksLedger.canReconcileChange(shortGrass,tall,reopening)&&
                    !GameplayBlocksLedger.canReconcileChange("minecraft:stone","minecraft:poppy",reopening)&&
                    !GameplayBlocksLedger.canReconcileChange("minecraft:poppy","minecraft:dandelion",reopening),
                    "Only confirmed growth may add or raise a plant");
    }
    private static void campfireTests(){
        var shovel=GameplayBlockTools.Tool.SHOVEL;
        var spark=GameplayBlockTools.Tool.IGNITER;
        for(var id:List.of("minecraft:campfire","minecraft:soul_campfire")){
            check(GameplayBlocksPalette.supportsBlock(id)&&!GameplayBlocksPalette.supportsState(id),"Campfire must have a state");
            for(var facing:List.of("east","west","south","north"))for(var signal:List.of(false,true)){
                var lit=id+"[facing="+facing+",lit=true,signal_fire="+signal+",waterlogged=false]";
                var cold=lit.replace("lit=true","lit=false");
                var wet=cold.replace("waterlogged=false","waterlogged=true");
                for(var state:List.of(lit,cold,wet))
                    check(GameplayBlocksPalette.supportsState(state)&&GameplayBlocksPalette.requiresBlockEntity(state)&&
                            !GameplayBlocksPalette.containerState(state),"Campfire slot entity is not a chest");
                check(!GameplayBlocksPalette.supportsState(lit.replace("waterlogged=false","waterlogged=true")),
                        "A campfire cannot keep burning in water");
                check(GameplayBlockTools.use(shovel,lit).after().equals(cold)&&GameplayBlockTools.use(spark,cold).after().equals(lit)&&
                        GameplayBlockTools.use(shovel,cold)==null&&GameplayBlockTools.use(spark,wet)==null&&
                        GameplayBlockTools.use(spark,lit)==null,"Only toggle a dry fire once");
                var raised=lit.replace("signal_fire="+signal,"signal_fire="+!signal);
                check(GameplayBlocksLedger.canReconcileChange(lit,raised,false)&&
                        GameplayBlocksLedger.canReconcileChange(cold,lit,false)&&
                        !GameplayBlocksLedger.canReconcileChange(lit,cold,false)&&
                        !GameplayBlocksLedger.canReconcileChange(lit,wet,false)&&
                        !GameplayBlocksLedger.canReconcileChange(cold,lit,true)&&
                        !GameplayBlocksLedger.canReconcileChange(lit,raised,true),"Campfire transitions require a matching live cause");
                check(!GameplayBlocksLedger.canReconcileChange(cold,lit.replace(facing,facing.equals("east")?"north":"east"),false)&&
                        !GameplayBlocksLedger.canReconcileChange(cold,lit.replace(id,id.contains("soul")?"minecraft:campfire":"minecraft:soul_campfire"),false),
                        "Campfire identity and direction are fixed");
            }
        }
        check(GameplayBlockTools.use(spark,"minecraft:stone")==null,"No ignition against unrelated blocks");
    }
    private static void blockToolTests(){
        meadowTests();
        campfireTests();
        for(boolean shield:List.of(false,true))for(boolean sneaking:List.of(false,true))
            check(GameplayBlockTools.axeTakesPriority(shield,sneaking)==(sneaking||!shield),
                    "Offhand shield suppresses the axe unless sneaking");
        var axe=GameplayBlockTools.Tool.AXE;
        var wax=GameplayBlockTools.Tool.HONEYCOMB;
        var shovel=GameplayBlockTools.Tool.SHOVEL;
        int stripped=0;
        for(var id:GameplayBlocksPalette.blockIds()){
            for(String axis:List.of("x","y","z")){
                String before=id+"[axis="+axis+"]";
                var edit=GameplayBlockTools.use(axe,before);
                if(edit==null)continue;
                stripped++;
                check(edit.kind()==GameplayBlockTools.Kind.STRIP&&
                        edit.after().equals(before.replace("minecraft:","minecraft:stripped_"))&&
                        GameplayBlocksPalette.supportsState(edit.after())&&GameplayBlockTools.use(axe,edit.after())==null,
                        "Log treatment must preserve axis and be irreversible "+before);
            }
        }
        check(stripped==63,"21 vanilla bark, stem and bamboo forms on three axes");
        for(String original:List.of("minecraft:dirt","minecraft:coarse_dirt")){
            var edit=GameplayBlockTools.use(shovel,original);
            check(edit!=null&&edit.kind()==GameplayBlockTools.Kind.PATH&&GameplayCrops.PATH.equals(edit.after())&&
                    GameplayCrops.tillable(edit.after())&&GameplayCrops.tended(edit.after(),"minecraft:farmland[moisture=0]"),
                    "Shovel path can be tilled");
            check(!GameplayBlocksLedger.canReconcileChange(original,edit.after(),false)&&
                    !GameplayBlocksLedger.canReconcileChange(original,edit.after(),true)&&
                    GameplayBlocksLedger.canReconcileChange(edit.after(),GameplayCrops.DIRT,true),
                    "Shovel needs an admitted edit, but vanilla can cover a path");
        }
        for(String id:GameplayBlocksPalette.COPPER.keySet()){
            var f=GameplayBlocksPalette.COPPER.get(id);
            String properties=f.form().endsWith("_stairs")?"[facing=east,half=top,shape=inner_right,waterlogged=false]":
                    f.form().endsWith("_slab")?"[type=double,waterlogged=false]":"";
            String state=id+properties;
            var edit=GameplayBlockTools.use(f.waxed()?axe:wax,state);
            check(edit!=null&&edit.after().endsWith(properties)&&
                    !GameplayBlocksLedger.canReconcileChange(state,edit.after(),false)&&
                    !GameplayBlocksLedger.canReconcileChange(state,edit.after(),true)&&
                    state.equals(GameplayBlockTools.use(f.waxed()?wax:axe,edit.after()).after()),
                    "Round-trip wax must preserve copper shape and require tool use: "+state);
            if(f.waxed()){
                check(GameplayBlockTools.use(wax,state)==null,"Already waxed");
                continue;
            }
            var scraped=GameplayBlockTools.use(axe,state);
            if(f.weather()==0)check(scraped==null,"Fresh copper cannot be scraped");
            else{
                String next=scraped.after();
                var to=GameplayBlocksPalette.COPPER.get(next.substring(0,next.length()-properties.length()));
                check(next.endsWith(properties)&&f.form().equals(to.form())&&!to.waxed()&&f.weather()==to.weather()+1,
                        "Only one weathering stage can be removed at a time");
            }
        }
        for(var item:GameplayBlockTools.Tool.values())for(String state:List.of("minecraft:stone","minecraft:oak_log",
                "minecraft:oak_log[axis=q]","minecraft:dirt_path","minecraft:cut_copper_stairs[facing=up]",
                "minecraft:copper_trapdoor[facing=east,half=top,open=false,powered=false,waterlogged=false]"))
            check(GameplayBlockTools.use(item,state)==null,"Reject unrelated, malformed and interactive targets");
    }

    private static void cropTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("crop-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var base=new GameplayBlocksLedger.Cell(0,64,0);var top=new GameplayBlocksLedger.Cell(0,65,0);
        String soil="minecraft:farmland[moisture=0]",wet="minecraft:farmland[moisture=7]";
        check(GameplayCrops.tended("minecraft:dirt",soil)&&GameplayCrops.tended("minecraft:coarse_dirt","minecraft:dirt")&&
                !GameplayCrops.tended("minecraft:coarse_dirt",soil),"Each hoe click performs a single tilling step");
        int revision=0;
        for(int i=0;i<8;i++){
            String moist="minecraft:farmland[moisture="+i+"]";
            check(GameplayBlocksLedger.canReconcileChange(moist,wet,true)&&
                GameplayBlocksLedger.canReconcileChange(moist,soil,false)&&
                GameplayBlocksLedger.canReconcileChange(moist,"minecraft:dirt",true),
                "Water and drying update farmland, including rehydration");
        }
        String cane=GameplayCane.ID;
        check(GameplayBlocksPalette.supportsBlock(cane)&&!GameplayBlocksPalette.supportsState(cane),
                "Cane needs a vanilla age");
        for(int age=0;age<=15;age++){
            String state=cane+"[age="+age+"]";
            var crop=Map.of(base,GameplayCrops.DIRT,top,state);
            ledger.persist(++revision,crop);
            check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(crop),
                    "The save keeps the real cane counter");
            check(!GameplayCrops.canGrow(state)&&!GameplayCrops.tillable(state)&&
                    !GameplayCrops.useResult(state,state),"Bone meal and hoes do not grow cane");
            check(!GameplayCane.agrees(state,GameplayCrops.DIRT)&&!GameplayCane.agrees(null,state)&&
                    !GameplayBlocksLedger.canReconcileChange(state,"minecraft:wheat[age=1]",false),
                    "Client and ledger require the same plant");
            for(int next=0;next<=15;next++){
                String actual=cane+"[age="+next+"]";
                check(GameplayCane.agrees(state,actual)&&GameplayBlocksLedger.canReconcileChange(state,actual,false)&&
                        GameplayBlocksPalette.placementMatches(state,actual),"Server age may reset or lead the client");
            }
        }
        for(String invalid:List.of(cane,cane+"[age=-1]",cane+"[age=16]",cane+"[age=00]",cane+"[age=0,wet=true]"))
            check(!GameplayCane.isCane(invalid)&&!GameplayBlocksPalette.supportsState(invalid)&&
                    !GameplayCane.agrees(invalid,cane+"[age=0]"),"No malformed cane state");
        for(String name:List.of("wheat","beetroots","carrots","potatoes")){
            String id="minecraft:"+name;
            int max=name.equals("beetroots")?3:7;
            check(GameplayBlocksPalette.supportsBlock(id)&&!GameplayBlocksPalette.supportsState(id),"Crop requires an age");
            for(int age=0;age<=max;age++){
                String state=id+"[age="+age+"]";
                check(GameplayBlocksPalette.supportsState(state)&&GameplayCrops.canGrow(state)==(age<max),"Crop maturity "+state);
                check(GameplayCrops.useResult(state,state)==(age<max&&max==3),"Only beetroot may consume meal at unchanged age");
                check(!GameplayBlocksLedger.canReconcileChange(state,soil,false)&&
                    !GameplayBlocksLedger.canReconcileChange(state,"minecraft:dirt",true),"Mature plants cannot replace soil");
                var build=Map.of(base,soil,top,state);ledger.persist(++revision,build);
                check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(build),"Crop survives reload");
                for(int next=0;next<=max;next++){
                    String after=id+"[age="+next+"]";
                    check(GameplayBlocksLedger.canReconcileChange(state,after,true)==(next>=age)&&
                            GameplayCrops.tended(state,after)==(next>age),"Age may increase naturally without going backwards");
                }
            }
            check(!GameplayBlocksPalette.supportsState(id+"[age="+(max+1)+"]"),"Invalid harvest age "+name);
        }
        check(!GameplayBlocksLedger.canReconcileChange("minecraft:carrots[age=0]","minecraft:potatoes[age=5]",false)&&
            !GameplayBlocksLedger.canReconcileChange("minecraft:dirt","minecraft:wheat[age=0]",false),"No crop replacement");
        for(String invalid:List.of("farmland[moisture=8]","beetroots[age=04]","wheat[age=-1]","carrots[age=6,powered=true]"))
            check(!GameplayBlocksPalette.supportsState("minecraft:"+invalid),"Reject invalid garden state "+invalid);
    }
    private static void railTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("rail-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);var cell=new GameplayBlocksLedger.Cell(1,64,1);
        int revision=0;
        for(String id:List.of("rail","powered_rail","activator_rail","detector_rail")){
            var key="minecraft:"+id;
            check(GameplayBlocksPalette.supportsBlock(key)&&!GameplayBlocksPalette.supportsState(key),"Rails need exact properties");
            for(String shape:List.of("north_south","east_west","ascending_east","ascending_west","ascending_south","ascending_north",
                    "south_east","south_west","north_west","north_east"))for(boolean wet:new boolean[]{false,true}){
                boolean plain=id.equals("rail"),curve=shape.matches("(north|south)_(east|west)");
                for(String prefix:List.of("","powered=false,","powered=true,")){
                    String name=key+"["+prefix+"shape="+shape+",waterlogged="+wet+"]";
                    if(prefix.isEmpty()!=plain||curve&&!plain){
                        check(!GameplayBlocksPalette.supportsState(name),"No non-vanilla shape or power on "+name);continue;
                    }
                    check(GameplayBlocksPalette.supportsState(name)&&GameplayWater.wet(name)==wet&&!GameplayBlocksPalette.circuitUse(name),"Real rail "+name);
                    var start=key+"["+prefix+"shape=north_south,waterlogged="+wet+"]";
                    check(GameplayBlocksPalette.placementMatches(start,name)&&GameplayBlocksLedger.canReconcileChange(start,name,false),"Track can connect");
                    check(GameplayBlocksLedger.canReconcileChange(start,name,true)==name.equals(start),"Do not accept offline shape changes");
                    check(!GameplayBlocksLedger.canReconcileChange(name,name.replace("waterlogged="+wet,"waterlogged="+!wet),false),"Reject invented water");
                    if(!plain){
                        var toggled=name.replace("powered=false","powered=true");
                        check(GameplayBlocksLedger.canReconcileChange(name,toggled,true),"Detector and activator power can reset");
                        check(!GameplayBlocksLedger.canReconcileChange(name,name.replace(id,id.equals("powered_rail")?"detector_rail":"powered_rail"),false),"Cannot change rail material");
                    }
                    ledger.persist(++revision,Map.of(cell,name));
                }
            }
        }
        check(revision==92&&new GameplayBlocksLedger(save,SURFACE,true).initialRevision==revision,"Every rail state reopens");
    }
    private static void floorCoverTests(Path root)throws Exception{
        var ids=GameplayBlocksPalette.blockIds();
        var plates=ids.stream().filter(id->id.endsWith("_pressure_plate")).toList();
        var carpets=ids.stream().filter(id->id.endsWith("_carpet")).toList();
        check(plates.size()==15&&carpets.size()==16,"All fifteen plates and sixteen carpet colours");
        var save=GameplayWorld.prepare(root.resolve("floor-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var cell=new GameplayBlocksLedger.Cell(0,64,0);
        int revision=0;
        for(String id:plates){
            boolean weighted=id.contains("weighted");
            String rest=id+(weighted?"[power=0]":"[powered=false]");
            check(!GameplayBlocksPalette.supportsState(id)&&GameplayBlocksPalette.plateState(rest)&&
                !GameplayBlocksPalette.circuitUse(rest),"Plate requires a power state and responds to entities, never a click");
            for(int strength=0;strength<(weighted?16:2);strength++){
                String name=id+(weighted?"[power="+strength+"]":"[powered="+(strength==1)+"]");
                check(GameplayBlocksPalette.supportsState(name)&&GameplayBlocksPalette.placementMatches(rest,name)&&
                    GameplayBlocksPalette.samePlacementRequest(rest,name)==(strength==0),"Placement may trigger natural plate power");
                for(boolean reopening:List.of(false,true)){
                    check(GameplayBlocksLedger.canReconcileChange(rest,name,reopening)&&
                        GameplayBlocksLedger.canReconcileChange(name,rest,reopening),"Power update keeps plate identity");
                    check(!GameplayBlocksLedger.canReconcileChange(name,"minecraft:redstone_lamp[lit=true]",reopening)&&
                        !GameplayBlocksLedger.canReconcileChange("minecraft:blue_carpet",name,reopening),"Plate does not replace a neighbour");
                }
                ledger.persist(++revision,Map.of(cell,name));
                check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(Map.of(cell,name)),"All plate strengths persist");
            }
        }
        for(String invalid:List.of("light_weighted_pressure_plate[power=-1]","heavy_weighted_pressure_plate[power=16]",
                "oak_pressure_plate[power=0]","gold_pressure_plate[powered=false]","stone_pressure_plate[powered=1]",
                "light_weighted_pressure_plate[powered=true]","blue_carpet[powered=true]"))
            check(!GameplayBlocksPalette.supportsState("minecraft:"+invalid),"Malformed floor cover "+invalid);
        for(String carpet:carpets){
            check(GameplayBlocksPalette.supportsState(carpet)&&GameplayBlocksPalette.carpetState(carpet)&&
                !GameplayBlocksLedger.canReconcileChange(carpet,"minecraft:white_wool",false),"Carpet keeps its identity");
        }
        check(!GameplayBlocksLedger.canReconcileChange("minecraft:oak_pressure_plate[powered=true]",
            "minecraft:stone_pressure_plate[powered=false]",false),"Switching materials cannot look like a plate release");
        for(double ground:new double[]{-6.75,-1.981,0,1.03125,64,64.6,64.019,64.0201}){
            int y=GameplayBlocksLedger.plateBaseY(ground);
            check(y+1.0/32>ground&&y-ground<1,"Even the pressed plate stays exposed");
        }
        reject(()->GameplayBlocksLedger.plateBaseY(Double.NaN),"Unknown plate floor");
    }
    private static void materialTests(Path root)throws Exception{
        var ids=GameplayBlocksPalette.materialIds();
        check(ids.size()==479&&ids.containsAll(List.of("minecraft:sand","minecraft:red_sand","minecraft:gravel",
                "minecraft:fletching_table"))&&
                GameplayBlocksPalette.blockIds().containsAll(ids),"Dry material catalogue must be placeable");
        for(var family:Map.of("_wall",25,"_stairs",56,"_slab",60,"_glazed_terracotta",16,"_wood",16).entrySet())
            check(ids.stream().filter(k->k.endsWith(family.getKey())).count()==family.getValue(),"All dry "+family.getKey()+" items");
        for(var id:ids){
            check(GameplayBlocksPalette.supportsBlock(id),"Advertised material "+id);
            if(id.endsWith("_glazed_terracotta")){
                for(var face:List.of("north","south","east","west"))
                    check(GameplayBlocksPalette.supportsState(id+"[facing="+face+"]"),"Glaze rotates horizontally");
                check(!GameplayBlocksPalette.supportsState(id)&&!GameplayBlocksPalette.supportsState(id+"[facing=up]"),
                    "Glazed blocks require a full horizontal state");
            }
        }
        for(String state:List.of("bone_block[axis=x]","deepslate[axis=y]","stripped_crimson_hyphae[axis=z]",
                "deepslate_diamond_ore","calcite","raw_copper_block","chiseled_tuff_bricks","packed_ice","sea_lantern",
                "terracotta","pink_terracotta","purple_glazed_terracotta[facing=north]","smooth_stone_slab[type=top,waterlogged=false]"))
            check(GameplayBlocksPalette.supportsState("minecraft:"+state),"Canonical material "+state);
        for(String state:List.of("quartz_pillar","stripped_oak_wood[axis=Z]","diamond_ore[lit=false]",
                "terracotta[facing=west]","light_blue_glazed_terracotta[facing=north,waterlogged=false]",
                "deepslate_tile_slab[type=double,waterlogged=true]","unwaxed_cut_copper","exposed_copper_block"))
            check(!GameplayBlocksPalette.supportsState("minecraft:"+state),"Noncanonical material "+state);
        String fresh="minecraft:cut_copper_stairs[facing=north,half=top,shape=straight,waterlogged=false]";
        String aged=fresh.replace("cut_copper","weathered_cut_copper");
        String wax=aged.replace("weathered","waxed_weathered"),corner=aged.replace("straight","outer_left");
        for(boolean reopening:List.of(false,true)){
            check(GameplayBlocksLedger.canReconcileChange(fresh,aged,reopening)&&
                GameplayBlocksLedger.canReconcileChange("minecraft:copper_block","minecraft:oxidized_copper",reopening),
                "Weathering advances in the same block family");
            check(!GameplayBlocksLedger.canReconcileChange(aged,fresh,reopening)&&
                !GameplayBlocksLedger.canReconcileChange(fresh,wax,reopening)&&
                !GameplayBlocksLedger.canReconcileChange(wax,wax.replace("weathered","oxidized"),reopening)&&
                !GameplayBlocksLedger.canReconcileChange(fresh,aged.replace("north","east"),reopening)&&
                !GameplayBlocksLedger.canReconcileChange(fresh,aged.replace("top","bottom"),reopening)&&
                !GameplayBlocksLedger.canReconcileChange(fresh,"minecraft:stone",reopening),
                "Weathering cannot reorient, wax, reverse age or replace construction");
            check(GameplayBlocksLedger.canReconcileChange(aged,corner,reopening)!=reopening,
                "Corner changes require live neighbour updates");
        }
        var save=GameplayWorld.prepare(root.resolve("material-instance/saves"),root);
        var layout=Map.of(new GameplayBlocksLedger.Cell(0,64,0),wax,
                new GameplayBlocksLedger.Cell(1,64,0),"minecraft:purple_glazed_terracotta[facing=south]",
                new GameplayBlocksLedger.Cell(2,64,0),"minecraft:polished_basalt[axis=x]");
        new GameplayBlocksLedger(save,SURFACE,true).persist(1,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Dry material identity retained across reload");
    }
    private static void hopperOwnershipTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("hopper-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        final String id="minecraft:hopper";
        check(GameplayBlocksPalette.blockIds().contains(id)&&GameplayBlocksPalette.supportsBlock(id)&&
                !GameplayBlocksPalette.supportsState(id),"Hopper item and block states are distinct");
        var cell=new GameplayBlocksLedger.Cell(0,64,0);
        int revision=0;
        var directions=List.of("north","south","east","west","down");
        for(String direction:directions){
            String open=id+"[enabled=true,facing="+direction+"]";
            String locked=open.replace("true","false");
            for(String state:List.of(open,locked)){
                check(GameplayBlocksPalette.supportsState(state)&&GameplayBlocksPalette.hopperState(state)&&
                        GameplayBlocksPalette.requiresBlockEntity(state)&&GameplayBlocksPalette.containerState(state),
                      "Each orientation owns a five-slot inventory");
                ledger.persist(++revision,Map.of(cell,state));
                check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(Map.of(cell,state)),
                      "Hopper outlet and lock state persist");
            }
            check(GameplayBlocksPalette.placementMatches(open,locked)&&!GameplayBlocksPalette.samePlacementRequest(open,locked),
                  "The first power update may follow placement, never override a click");
            for(boolean reopening:List.of(false,true)){
                check(GameplayBlocksLedger.canReconcileChange(locked,open,reopening)&&
                        GameplayBlocksLedger.canReconcileChange(open,locked,reopening),"Redstone unlocks the same inventory");
                for(String other:directions)if(!other.equals(direction)){
                    String redirected=locked.replace(direction,other);
                    check(!GameplayBlocksPalette.placementMatches(open,redirected)&&
                            !GameplayBlocksLedger.canReconcileChange(open,redirected,reopening),
                          "Outlet rotation cannot be an activation change");
                }
                for(String other:List.of("minecraft:stone","minecraft:barrel[facing=up,open=true]","minecraft:redstone_block"))
                    check(!GameplayBlocksLedger.canReconcileChange(open,other,reopening)&&
                            !GameplayBlocksLedger.canReconcileChange(other,locked,reopening),"Transfers cannot replace a cell");
            }
        }
        for(String invalid:List.of("[enabled=false,facing=up]","[facing=down,enabled=true]","[enabled=0,facing=down]",
                "[enabled=true]","[facing=east]","[enabled=true,facing=south,waterlogged=false]"))
            check(!GameplayBlocksPalette.supportsState(id+invalid),"Unsupported hopper state "+invalid);
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Legacy branch cannot adopt hoppers");
    }
    private static void observerAndDropperTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("observer-dropper-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var layout=new TreeMap<GameplayBlocksLedger.Cell,String>();
        record Device(boolean dropper,String side,String state){}
        var devices=new ArrayList<Device>();
        for(boolean dropper:List.of(false,true)){
            String id=dropper?"minecraft:dropper":"minecraft:observer";
            String flag=dropper?"triggered":"powered";
            check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.blockIds().contains(id)&&
                    !GameplayBlocksPalette.materialIds().contains(id)&&!GameplayBlocksPalette.supportsState(id),
                    "Only the bare item ID selects "+id);
            for(String side:List.of("down","up","north","south","west","east"))for(boolean on:List.of(false,true)){
                String state=id+"[facing="+side+","+flag+"="+on+"]";
                check(GameplayBlocksPalette.supportsState(state)&&!GameplayBlocksPalette.supportsBlock(state)&&
                        GameplayBlocksPalette.observerState(state)==!dropper&&GameplayBlocksPalette.dropperState(state)==dropper&&
                        GameplayBlocksPalette.containerState(state)==dropper&&GameplayBlocksPalette.requiresBlockEntity(state)==dropper&&
                        !GameplayBlocksPalette.circuitUse(state),"Only droppers require a container entity "+state);
                int i=devices.size();
                layout.put(new GameplayBlocksLedger.Cell(i%6-3,64,i/6-2),state);
                devices.add(new Device(dropper,side,state));
            }
        }
        for(var a:devices)for(var b:devices){
            String before=a.state(),after=b.state();
            boolean same=a.dropper()==b.dropper()&&a.side().equals(b.side());
            check(GameplayBlocksPalette.sameObserver(before,after)==(same&&!a.dropper())&&
                    GameplayBlocksPalette.sameDropper(before,after)==(same&&a.dropper())&&
                    GameplayBlocksPalette.sameContainer(before,after)==(same&&a.dropper())&&
                    GameplayBlocksPalette.samePlacementRequest(before,after)==before.equals(after)&&
                    GameplayBlocksPalette.placementMatches(before,after)==same,
                    "Only an observed signal change may differ from the original placement request");
            check(GameplayBlocksLedger.canReconcileChange(before,after,false)==same&&
                    GameplayBlocksLedger.canReconcileChange(before,after,true)==same,
                    "Pulse and trigger changes preserve the same device and facing on both live updates and reopen");
        }
        for(var d:devices)for(String other:List.of("minecraft:stone","minecraft:redstone_lamp[lit=false]",
                "minecraft:hopper[enabled=true,facing=down]","minecraft:barrel[facing=up,open=false]")){
            for(boolean reopening:List.of(false,true))
                check(!GameplayBlocksLedger.canReconcileChange(d.state(),other,reopening)&&
                        !GameplayBlocksLedger.canReconcileChange(other,d.state(),reopening),
                        "A signal cannot replace unrelated storage or construction");
        }
        check(!GameplayBlocksPalette.observerState(null)&&!GameplayBlocksPalette.dropperState(null)&&
                !GameplayBlocksPalette.sameObserver(null,null)&&!GameplayBlocksPalette.sameDropper(null,null),
                "Missing device states cannot match");
        for(String invalid:List.of("minecraft:dispenser","minecraft:dispenser[facing=north,triggered=false]",
                "other:observer","other:dropper","other:observer[facing=north,powered=false]","other:dropper[facing=up,triggered=true]",
                "minecraft:observer[facing=up]","minecraft:observer[powered=true,facing=west]",
                "minecraft:observer[facing=up,triggered=false]","minecraft:observer[facing=north,powered=0]",
                "minecraft:observer[facing=diagonal,powered=false]","minecraft:observer[facing=up,powered=true,powered=false]",
                "minecraft:dropper[triggered=false]","minecraft:dropper[triggered=false,facing=east]",
                "minecraft:dropper[facing=down,powered=false]","minecraft:dropper[facing=west,triggered=True]",
                "minecraft:dropper[facing=UP,triggered=true]","minecraft:dropper[facing=up,triggered=true,waterlogged=false]")){
            check(!GameplayBlocksPalette.supportsBlock(invalid)&&!GameplayBlocksPalette.supportsState(invalid)&&
                    !GameplayBlocksPalette.observerState(invalid)&&!GameplayBlocksPalette.dropperState(invalid)&&
                    !GameplayBlocksPalette.containerState(invalid)&&!GameplayBlocksLedger.canReconcileChange(invalid,invalid,true),
                    "Reject malformed or unsupported device "+invalid);
            reject(()->ledger.persist(1,Map.of(layout.firstKey(),invalid)),"Malformed device cannot enter the ledger");
        }
        ledger.persist(1,layout);
        check(layout.size()==24&&new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),
                "All six directions and both signal levels survive reload for both devices");
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Stone-only saves reject redstone devices");
        var forged=readSnapshot(ledger.path);
        forged.getAsJsonArray("blocks").get(0).getAsJsonObject().addProperty("state","minecraft:dispenser[facing=up,triggered=true]");
        write(ledger.path,forged);
        reject(()->new GameplayBlocksLedger(save,SURFACE,true),"A dispenser cannot be imported as a dropper");
    }
    private static void brewingOwnershipTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("brewing-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        final String id="minecraft:brewing_stand";
        check(GameplayBlocksPalette.blockIds().contains(id)&&GameplayBlocksPalette.supportsBlock(id)&&
                !GameplayBlocksPalette.supportsState(id),"Brewing stand item is distinct from its bottle states");
        var a=new GameplayBlocksLedger.Cell(0,64,0);
        String previous=null;
        for(int mask=0;mask<8;mask++){
            String state=id+"[has_bottle_0="+((mask&1)!=0)+",has_bottle_1="+((mask&2)!=0)+",has_bottle_2="+((mask&4)!=0)+"]";
            check(GameplayBlocksPalette.brewingState(state)&&GameplayBlocksPalette.supportsState(state)&&
                    GameplayBlocksPalette.requiresBlockEntity(state)&&GameplayBlocksPalette.containerState(state),
                    "Stand keeps all three independent bottle flags");
            if(previous!=null)check(GameplayBlocksLedger.canReconcileChange(previous,state,true)&&
                    GameplayBlocksPalette.sameContainer(previous,state)&&!GameplayBlocksPalette.samePlacementRequest(previous,state),
                    "A live stand may gain or lose bottles, a new stand cannot claim them");
            check(!GameplayBlocksLedger.canReconcileChange(state,"minecraft:stone",false)&&
                    !GameplayBlocksLedger.canReconcileChange("minecraft:barrel[facing=north,open=false]",state,true),
                    "Stand never becomes a different block type");
            ledger.persist(mask+1,Map.of(a,state));
            check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.get(a).equals(state),"Bottle mask survives save");
            previous=state;
        }
        for(String invalid:List.of(id+"[has_bottle_0=true]",id+"[has_bottle_0=false,has_bottle_2=false,has_bottle_1=false]",
                id+"[has_bottle_0=false,has_bottle_1=false,has_bottle_2=false,brew_time=1]"))
            reject(()->ledger.persist(9,Map.of(a,invalid)),"Invalid bottle state must not enter the save");
    }
    private static void lightOwnershipTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("light-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var states=new HashSet<String>();
        for(String type:List.of("minecraft:","minecraft:soul_")){
            states.add(type+"torch");
            states.add(type+"lantern[hanging=true,waterlogged=false]");
            states.add(type+"lantern[hanging=false,waterlogged=false]");
            for(String dir:List.of("east","west","north","south"))states.add(type+"wall_torch[facing="+dir+"]");
        }
        for(String dir:List.of("","wall_torch[facing=east,","wall_torch[facing=west,","wall_torch[facing=south,","wall_torch[facing=north,")){
            String prefix="minecraft:redstone_"+(dir.isEmpty()?"torch[":dir);
            String off=prefix+"lit=false]",on=prefix+"lit=true]";
            states.add(off);states.add(on);
            check(GameplayBlocksPalette.placementMatches(on,off)&&GameplayBlocksLedger.canReconcileChange(off,on,true),
                    "Reopening may observe a redstone torch power transition");
        }
        check(states.size()==24&&GameplayBlocksPalette.blockIds().containsAll(GameplayLights.ITEMS),"All light variants are in the build palette");
        var layout=new TreeMap<GameplayBlocksLedger.Cell,String>();
        int i=0;
        for(String name:states){
            check(GameplayBlocksPalette.supportsState(name)&&GameplayBlocksLedger.canReconcileChange(name,name,true),
                    "Supported light: "+name);
            layout.put(new GameplayBlocksLedger.Cell(i%5-2,64,i/5-2),name);i++;
            for(String other:states){
                boolean same=name.equals(other)||name.replace("lit=false","lit=true").equals(other.replace("lit=false","lit=true"));
                check(GameplayBlocksLedger.canReconcileChange(name,other,false)==same&&GameplayBlocksPalette.placementMatches(name,other)==same,
                        "Only the power bit of a redstone torch may change");
            }
        }
        ledger.persist(1,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Standing, wall and hanging lights reload");
        for(String bad:List.of("minecraft:wall_torch","minecraft:wall_torch[facing=up]","minecraft:torch[lit=false]",
                "minecraft:soul_lantern[hanging=false,waterlogged=true]","minecraft:lantern[hanging=true]",
                "minecraft:redstone_wall_torch[facing=north]","minecraft:redstone_torch[lit=1]")){
            check(!GameplayBlocksPalette.supportsState(bad),"Reject invalid light: "+bad);
            reject(()->ledger.persist(2,Map.of(new GameplayBlocksLedger.Cell(1,64,0),bad)),"Reject invalid light in a save");
        }
    }
    private static void scaffoldTests(Path root)throws Exception{
        String base="minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
        String ledge="minecraft:scaffolding[bottom=true,distance=1,waterlogged=false]";
        String wet="minecraft:scaffolding[bottom=true,distance=1,waterlogged=true]";
        check(GameplayBlocksPalette.supportsBlock(GameplayScaffolding.ID),"Scaffolding item");
        for(int i=0;i<=7;i++)for(var bottom:List.of(false,true))for(var water:List.of(false,true)){
            String id="minecraft:scaffolding[bottom="+bottom+",distance="+i+",waterlogged="+water+"]";
            boolean valid=i<7&&(i>0||!bottom);
            check(valid==GameplayBlocksPalette.supportsState(id),"Only stable scaffold states "+id);
            check(valid==GameplayBlocksLedger.canReconcileChange(id,id,true),"Check saved scaffolding");
        }
        check(GameplayBlocksLedger.canReconcileChange(base,ledge,false)&&!GameplayBlocksLedger.canReconcileChange(base,ledge,true),
                "Distance and bottom follow changes to the live structure");
        check(GameplayBlocksPalette.placementMatches(base,ledge)&&!GameplayBlocksPalette.placementMatches(base,wet)&&
                !GameplayBlocksLedger.canReconcileChange(ledge,wet,false)&&!GameplayBlocksLedger.canReconcileChange(wet,ledge,false),
                "Distance alone cannot create or consume water");
        check(GameplayBlocksLedger.canReconcileChange(wet,GameplayWater.SOURCE,false)&&
                !GameplayBlocksLedger.canReconcileChange(wet,GameplayWater.SOURCE,true),"Breaking waterlogged support");
        for(String other:List.of("minecraft:scaffolding","minecraft:scaffolding[distance=2]",
                "minecraft:scaffolding[distance=0,bottom=false,waterlogged=false]","minecraft:stone")){
            check(!GameplayScaffolding.supported(other)&&!GameplayBlocksLedger.canReconcileChange(base,other,false)&&
                    !GameplayBlocksLedger.canReconcileChange(other,base,false),"No substitution "+other);
        }
        var origin=new BlockPos(1,64,0);
        var column=Set.of(origin,origin.up(),origin.up(2));
        check(GameplayScaffolding.route(origin,origin.up(3),column::contains)&&
                GameplayScaffolding.route(origin.up(2),origin.down(),column::contains),"Vertical searches on the same column");
        check(!GameplayScaffolding.route(origin,origin.up(4),column::contains)&&
                !GameplayScaffolding.route(origin,origin.up(2).east(),column::contains)&&
                !GameplayScaffolding.route(origin,origin.up(3),p->!p.equals(origin.up())),"Never cross a gap");
        check(GameplayScaffolding.route(origin,origin.west(7),p->true)&&
                !GameplayScaffolding.route(origin,origin.north(8),p->true)&&
                !GameplayScaffolding.route(origin,origin.east().south(),p->true)&&
                !GameplayScaffolding.route(origin,new BlockPos(1,Integer.MIN_VALUE,0),p->true),"Finite, single-axis extensions");
        var save=GameplayWorld.prepare(root.resolve("scaffold-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var layout=Map.of(new GameplayBlocksLedger.Cell(origin),base,new GameplayBlocksLedger.Cell(origin.up()),base,
                new GameplayBlocksLedger.Cell(origin.up().east()),wet);
        ledger.persist(1,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Scaffold ledger restart");
        reject(()->ledger.persist(2,Map.of(new GameplayBlocksLedger.Cell(origin.down()),base)),"Buried scaffold");
    }

    private static void ladderOwnershipTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("ladder-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        check(GameplayBlocksPalette.supportsBlock("minecraft:ladder")&&GameplayBlocksPalette.blockIds().contains("minecraft:ladder"),
                "Ladder item is admitted");
        var layout=new TreeMap<GameplayBlocksLedger.Cell,String>();
        layout.put(new GameplayBlocksLedger.Cell(0,64,0),"minecraft:stone");
        for(String face:List.of("north","east","south","west")){
            String state="minecraft:ladder[facing="+face+",waterlogged=false]";
            check(GameplayBlocksPalette.supportsState(state)&&GameplayBlocksLedger.canReconcileChange(state,state,true),
                    "Dry ladder supported: "+face);
            check(!GameplayBlocksLedger.canReconcileChange(state,"minecraft:stone",false)&&
                    !GameplayBlocksLedger.canReconcileChange("minecraft:stone",state,false),"A ladder cannot silently change type");
            layout.put(new GameplayBlocksLedger.Cell(face.equals("west")?-1:face.equals("east")?1:0,64,
                    face.equals("north")?-1:face.equals("south")?1:0),state);
        }
        ledger.persist(1,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Dry ladders survive reopening");
        for(String bad:List.of("minecraft:ladder","minecraft:ladder[facing=up,waterlogged=false]",
                "minecraft:ladder[facing=east]","minecraft:ladder[facing=west,waterlogged=true]",
                "minecraft:ladder[waterlogged=false,facing=west]","minecraft:ladder[facing=west,waterlogged=false,extra=0]")){
            check(!GameplayBlocksPalette.supportsState(bad),"Invalid ladder rejected: "+bad);
            reject(()->ledger.persist(2,Map.of(new GameplayBlocksLedger.Cell(1,64,0),bad)),"Cannot persist invalid ladder");
        }
    }
    private static void signTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("sign-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var layout=new TreeMap<GameplayBlocksLedger.Cell,String>();
        check(GameplaySigns.ITEMS.size()==11,"All regular sign item families");
        int i=0;
        for(String item:GameplaySigns.ITEMS){
            String wall=item.replace("_sign","_wall_sign");
            check(GameplayBlocksPalette.supportsBlock(item)&&!GameplayBlocksPalette.supportsBlock(wall),
                    "One real item for standing and wall signs");
            for(boolean wet:List.of(false,true)){
                String end=",waterlogged="+wet+"]";
                for(int rotation=0;rotation<=15;rotation++){
                    var name=item+"[rotation="+rotation+end;
                    check(GameplayBlocksPalette.supportsState(name)&&GameplayBlocksPalette.requiresBlockEntity(name),"Standing sign");
                    check(GameplayBlocksLedger.canReconcileChange(name,name,true)&&
                            !GameplayBlocksLedger.canReconcileChange(name,item+"[rotation="+((rotation+1)%16)+end,false),"Standing angle is stable");
                }
                for(var face:List.of("north","south","east","west")){
                    String name=wall+"[facing="+face+end;
                    check(GameplayBlocksPalette.supportsState(name)&&GameplayBlocksPalette.requiresBlockEntity(name),"Wall sign");
                    check(!GameplayBlocksLedger.canReconcileChange(name,item+"[rotation=0"+end,true),"Wall mount is stable");
                }
                layout.put(new GameplayBlocksLedger.Cell(i%6-3,65,i/6-2),wet?item+"[rotation=1"+end:wall+"[facing=east"+end);
                i++;
            }
            for(String bad:List.of(item,item+"[rotation=16,waterlogged=false]",item+"[waterlogged=true,rotation=0]",
                    wall+"[facing=up,waterlogged=false]",item+"[rotation=1]"))
                check(!GameplayBlocksPalette.supportsState(bad),"Invalid sign "+bad);
        }
        ledger.persist(1,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Signs retain their exact mount after reload");
    }
    private static void redstoneOwnershipTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("redstone-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var layout=new TreeMap<GameplayBlocksLedger.Cell,String>();
        var ids=GameplayBlocksPalette.blockIds();
        String power="minecraft:redstone_block",lamp="minecraft:redstone_lamp",lit=lamp+"[lit=true]",dark=lamp+"[lit=false]";
        String target="minecraft:target",idle=target+"[power=0]";
        check(ids.contains(target)&&GameplayBlocksPalette.supportsBlock(target),"Target block is available to builders");
        for(int strength=0;strength<16;strength++){
            String pulse=target+"[power="+strength+"]";
            check(GameplayBlocksPalette.supportsState(pulse)&&!GameplayBlocksPalette.requiresBlockEntity(pulse),"Canonical target model");
            check(GameplayBlocksPalette.placementMatches(idle,pulse)&&GameplayBlocksPalette.placementMatches(pulse,idle),
                    "Projectile impact before placement confirmation preserves ownership");
            check(GameplayBlocksPalette.samePlacementRequest(idle,pulse)==(strength==0),"No command-provided pulse");
            for(boolean reopen:List.of(false,true)){
                check(GameplayBlocksLedger.canReconcileChange(idle,pulse,reopen)&&GameplayBlocksLedger.canReconcileChange(pulse,idle,reopen),
                        "Target hit and scheduled reset");
                for(String other:List.of(lit,power,"minecraft:heavy_weighted_pressure_plate[power="+strength+"]",target,
                        target+"[power=-1]",target+"[power=16]",target+"[power=01]",target+"[power=0,lit=false]"))
                    check(!GameplayBlocksLedger.canReconcileChange(pulse,other,reopen)&&
                            !GameplayBlocksLedger.canReconcileChange(other,pulse,reopen)&&
                            !GameplayBlocksPalette.placementMatches(pulse,other),"Reject target substitution "+other);
            }
            layout.put(new GameplayBlocksLedger.Cell(strength%8-4,68,strength/8-1),pulse);
        }
        check(ids.contains(power)&&ids.contains(lamp)&&GameplayBlocksPalette.supportsBlock(power)&&GameplayBlocksPalette.supportsBlock(lamp),"Redstone source and receiver admitted");
        check(!GameplayBlocksPalette.samePlacementRequest(lit,dark)&&GameplayBlocksPalette.samePlacementRequest(lit,lit),
                "Lock races do not weaken other placement requests");
        check(GameplayBlocksPalette.placementMatches(lit,dark)&&GameplayBlocksPalette.placementMatches(dark,lit),
                "A power change between dispatch and placement preserves lamp ownership");
        for(String other:List.of(power,lamp,lamp+"[lit=True]","minecraft:air","minecraft:stone","minecraft:lever[face=floor,facing=east,powered=true]"))
            check(!GameplayBlocksPalette.placementMatches(lit,other)&&!GameplayBlocksPalette.placementMatches(other,dark),
                    "Only canonical lamp states can replace a predicted lamp");
        var cell=new GameplayBlocksLedger.Cell(1,64,0);
        var position=new BlockPos(1,64,0);
        var confirmed=Map.of(cell,dark);
        var view=new GameplayRenderStates<String,String,String>((state,x,z)->state,(state,pos)->state,state->state);
        check(view.snapshot(confirmed,lit).isEmpty(),"A client prediction cannot render a lit lamp after server power loss");
        check(view.snapshot(confirmed,dark).equals(Map.of(position,dark)),"The confirmed dark lamp appears after the client catches up");
        layout.put(new GameplayBlocksLedger.Cell(0,64,0),power);
        layout.put(new GameplayBlocksLedger.Cell(1,64,0),lit);
        layout.put(new GameplayBlocksLedger.Cell(2,64,0),dark);
        for(var wood:List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry",
                "bamboo","crimson","warped","stone","polished_blackstone")){
            var id="minecraft:"+wood+"_button";
            check(ids.contains(id)&&GameplayBlocksPalette.supportsBlock(id),"Button item admitted "+id);
            for(var face:List.of("floor","wall","ceiling"))for(var facing:List.of("east","west","north","south")){
                var prefix=id+"[face="+face+",facing="+facing+",powered=";
                var off=prefix+"false]";var on=prefix+"true]";
                check(GameplayBlocksPalette.buttonState(off)&&GameplayBlocksPalette.buttonState(on)&&
                        !GameplayBlocksPalette.requiresBlockEntity(off)&&!GameplayBlocksPalette.requiresBlockEntity(on),"Both button models validated");
                check(!GameplayBlocksPalette.placementMatches(off,on),"Lamp power tolerance does not apply to button placement");
                for(boolean reopen:List.of(false,true)){
                    check(GameplayBlocksLedger.canReconcileChange(off,on,reopen)&&GameplayBlocksLedger.canReconcileChange(on,off,reopen),"Only power may toggle in place");
                    for(String invalid:List.of(on.replace("face="+face,"face="+(face.equals("wall")?"floor":"wall")),
                            on.replace("facing="+facing,"facing="+(facing.equals("north")?"south":"north")),
                            on.replace(id,wood.equals("oak")?"minecraft:stone_button":"minecraft:oak_button"),power,"minecraft:stone",lit))
                        check(!GameplayBlocksLedger.canReconcileChange(off,invalid,reopen)&&!GameplayBlocksLedger.canReconcileChange(invalid,off,reopen),"Reject button replacement on attach and while live");
                }
                if(facing.equals("north")){
                    int i=layout.size();
                    layout.put(new GameplayBlocksLedger.Cell(i%8-4,65,i/8-4),i%2==0?off:on);
                }
            }
        }
        for(boolean reopen:List.of(false,true)){
            check(GameplayBlocksLedger.canReconcileChange(lit,dark,reopen)&&GameplayBlocksLedger.canReconcileChange(dark,lit,reopen),"Vanilla lamp tick admitted");
            check(!GameplayBlocksLedger.canReconcileChange(lit,power,reopen)&&!GameplayBlocksLedger.canReconcileChange(power,"minecraft:stone",reopen),"Power owner cannot be silently replaced");
        }
        ledger.persist(1,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Power and button mounts survive checkpoint");
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Legacy stone path rejects redstone");
        for(String malformed:List.of("minecraft:stone_button","minecraft:oak_button[face=wall,facing=east]",
                "minecraft:oak_button[face=wall,facing=up,powered=false]","minecraft:oak_button[face=wall,facing=east,powered=1]",
                "minecraft:oak_button[powered=false,face=floor,facing=east]","minecraft:air_button[face=wall,facing=east,powered=false]",
                "minecraft:oak_button[face=wall,facing=east,powered=true,waterlogged=false]",power+"[powered=false]",lamp,lamp+"[lit=True]",
                "minecraft:lever","minecraft:lever[face=wall,facing=east]","minecraft:lever[face=wall,facing=up,powered=false]",
                "minecraft:lever[face=side,facing=east,powered=true]","minecraft:lever[face=floor,facing=west,powered=1]",
                "minecraft:lever[powered=true,face=ceiling,facing=north]","minecraft:lever[face=ceiling,facing=north,powered=True]",
                "minecraft:lever[face=wall,facing=south,powered=true,waterlogged=false]","minecraft:lever[face=wall,facing=east,powered=false,powered=true]")){
            check(!GameplayBlocksPalette.supportsState(malformed),"Reject invalid redstone state");
            reject(()->ledger.persist(2,Map.of(layout.firstKey(),malformed)),"Cannot persist invalid redstone state");
        }
        var levers=new TreeMap<GameplayBlocksLedger.Cell,String>();
        check(ids.contains("minecraft:lever")&&GameplayBlocksPalette.supportsBlock("minecraft:lever"),"Vanilla lever placement enabled");
        for(var face:List.of("floor","wall","ceiling"))for(var facing:List.of("north","south","east","west"))for(boolean powered:List.of(false,true)){
            var lever="minecraft:lever[face="+face+",facing="+facing+",powered="+powered+"]";
            check(GameplayBlocksPalette.leverState(lever)&&GameplayBlocksPalette.supportsState(lever)&&
                    !GameplayBlocksPalette.buttonState(lever)&&!GameplayBlocksPalette.requiresBlockEntity(lever),"Lever is a distinct switch without an entity");
            int i=levers.size();
            levers.put(new GameplayBlocksLedger.Cell(i%8-4,65,i/8-4),lever);
        }
        for(var before:levers.values())for(boolean reopen:List.of(false,true)){
            String toggle=before.endsWith("true]")?before.replace("true]","false]"):before.replace("false]","true]");
            for(var after:levers.values()){
                check(GameplayBlocksPalette.switchToggle(before,after)==toggle.equals(after),"A confirmed lever use must flip power");
                check(GameplayBlocksLedger.canReconcileChange(before,after,reopen)==(before.equals(after)||toggle.equals(after)),"No lever remount or rotation");
            }
            for(var other:List.of(before.replace("minecraft:lever","minecraft:stone_button"),power,dark,"minecraft:stone"))
                check(!GameplayBlocksLedger.canReconcileChange(before,other,reopen)&&!GameplayBlocksLedger.canReconcileChange(other,before,reopen),"Reject lever substitution");
        }
        ledger.persist(2,levers);
        check(levers.size()==24&&new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(levers),"Every powered and unpowered lever mount survives checkpoint");
        for(double ground:List.of(63.99,64.0,64.05,64.08,64.5,64.93)){
            int y=GameplayBlocksLedger.buttonBaseY(ground);
            check(y+1.0/16>ground&&y-1+.05<ground,"Pressed terrain button stays visible at the first suitable grid level");
        }
        reject(()->GameplayBlocksLedger.buttonBaseY(Double.NaN),"No button floor on unknown terrain");
    }
    private static void wireOwnershipTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("wire-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        String id="minecraft:redstone_wire";
        check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.blockIds().contains(id)&&
                !GameplayBlocksPalette.supportsBlock("minecraft:redstone"),"Dust stack uses a distinct block id");
        var connections=List.of("none","side","up");
        var states=new HashSet<String>();
        String cross=id+"[east=side,north=side,power=0,south=side,west=side]",dot=cross.replace("side","none");
        for(int p=0;p<=15;p++)for(var e:connections)for(var n:connections)for(var s:connections)for(var w:connections){
            String value=id+"[east="+e+",north="+n+",power="+p+",south="+s+",west="+w+"]";
            check(states.add(value)&&GameplayBlocksPalette.supportsState(value)&&GameplayBlocksPalette.wireState(value)&&
                    !GameplayBlocksPalette.requiresBlockEntity(value),"Exact installed wire property space");
            check(GameplayBlocksPalette.placementMatches(cross,value)&&GameplayBlocksLedger.canReconcileChange(cross,value,false)&&
                    GameplayBlocksLedger.canReconcileChange(value,dot,true),"Neighbor and power updates survive initial placement and load");
            check(GameplayBlocksPalette.wireToggle(cross,value)==value.equals(dot)&&
                    GameplayBlocksPalette.wireToggle(dot,value)==value.equals(cross),"Power or connection changes alone cannot confirm a click");
        }
        check(states.size()==1296,"Complete wire state count");
        for(String other:List.of("minecraft:stone","minecraft:redstone_block","minecraft:redstone_lamp[lit=true]","minecraft:lever[face=floor,facing=east,powered=true]")){
            for(boolean reopening:List.of(true,false))
                check(!GameplayBlocksLedger.canReconcileChange(cross,other,reopening)&&!GameplayBlocksLedger.canReconcileChange(other,dot,reopening),"No wire substitutions");
            check(!GameplayBlocksPalette.placementMatches(cross,other)&&!GameplayBlocksPalette.placementMatches(other,dot),"No substitute placement");
        }
        var layout=new TreeMap<GameplayBlocksLedger.Cell,String>();
        for(int i=0;i<GameplayBlocks.WORLD_BLOCK_LIMIT;i++)layout.put(new GameplayBlocksLedger.Cell(i%8-4,65+i/64,(i/8)%8-4),cross.replace("power=0","power=15"));
        ledger.persist(1,layout);
        check(Files.size(ledger.path)<=GameplayBlocksLedger.MAX_BYTES&&new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Maximum wire serialization fits existing ledger");
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Legacy ownership excludes wire");
        layout.put(new GameplayBlocksLedger.Cell(0,69,0),dot);
        reject(()->ledger.persist(2,layout),"Wire counts toward the same 256 cell limit");
        var valid=Files.readString(ledger.path);
        for(String bad:List.of(id,"minecraft:redstone",cross.replace("power=0","power=16"),cross.replace("power=0","power=-1"),
                cross.replace("power=0","power=01"),cross.replace("power=0","power=0.0"),cross.replace("east=side","east=down"),
                cross.replace("east=side","east=Side"),cross.replace("east=side,",""),cross.replace("west=side","west=up,west=side"),
                cross.replace("]"," ,waterlogged=false]"),cross.replace("east=side,north=side","north=side,east=side"))){
            check(!GameplayBlocksPalette.supportsState(bad)&&!GameplayBlocksPalette.placementMatches(dot,bad),"Reject malformed wire");
            reject(()->ledger.persist(2,Map.of(layout.firstKey(),bad)),"Invalid wire cannot persist");
            Files.writeString(ledger.path,valid.replace(layout.firstEntry().getValue(),bad));
            reject(()->new GameplayBlocksLedger(save,SURFACE,true),"Malformed saved wire rejected");
            Files.writeString(ledger.path,valid);
        }
    }
    private static void tntMotionTests()throws Exception{
        var base=tile(0);var terrain=GameplayTerrain.initial(base);
        // A downhill KCD hit below 64 put the chain TNT in the expected
        // wool cell when the fixture floored its support independently.
        for(double h:new double[]{63.4999,63.50,63.89,64,64.5,-.51,-.5,-.12}){
            check(GameplayBlocks.fullCubeBaseY(terrain,h)==(int)Math.floor(h+.5),"TNT in Explore uses the closest cell");
            check(GameplayBlocks.fullCubeBaseY(base,h)==(int)Math.floor(h),"Fixed TNT retains the hit cell");
        }
        reject(()->GameplayBlocks.fullCubeBaseY(terrain,Double.NaN),"Unknown TNT column rejected");
        double r=.98f/2;
        for(GroundSurface ground:List.of(base,terrain)){
            for(double sx:new double[]{-1,1})for(double sz:new double[]{-1,1}){
                for(double radius:new double[]{.125,.25,.98f/2}){
                    double x=sx*(4-radius-.001),z=sz*(4-radius-.001);
                    var falling=new Vec3d(0,-.815,0);
                    check(SurfaceMotion.limit(ground,x,z,radius,falling)==falling,
                            "Vertical fall next to an edge is unchanged");
                    for(int k=0;k<32;k++){
                        var hit=new Vec3d(11*sx*Math.sin(k),-.32,13*sz*Math.cos(k));
                        var v=SurfaceMotion.limit(ground,x,z,radius,hit);
                        check(v.y==hit.y&&ground.containsFeet(x+v.x,z+v.z,radius)&&
                                ground.containsFeet(x+v.x,z,radius)&&ground.containsFeet(x,z+v.z,radius)&&
                                Math.abs(v.x)<=Math.abs(hit.x)&&Math.abs(v.z)<=Math.abs(hit.z),
                                "Knockback keeps drops, orbs and falling blocks over available ground");
                    }
                }
                var normal=new Vec3d(.2*sx,.11,.4*sz);
                check(SurfaceMotion.limit(ground,0,0,r,normal)==normal,"Unchanged interior TNT velocity");
                var edge=SurfaceMotion.limit(ground,3.5*sx,.5*sz,r,normal);
                check(edge.y==normal.y&&edge.z==normal.z&&edge.x*sx>0&&edge.x*sx<=.01&&
                        ground.containsFeet(3.5*sx+edge.x,.5*sz+edge.z,r),"A rolling charge retains tangential speed");
                for(int i=0;i<=40;i++){
                    var kick=new Vec3d((i+.35)*sx*.09,-.381,(40.5-i)*sz*.07);
                    var next=SurfaceMotion.limit(ground,sx*3.48,sz*3.41,r,kick);
                    check(next.y==kick.y&&next.x*sx>=0&&next.z*sz>=0&&Math.abs(next.x)<=Math.abs(kick.x)&&
                            Math.abs(next.z)<=Math.abs(kick.z)&&ground.containsFeet(sx*3.48+next.x,sz*3.41+next.z,r),
                            "No fuse can leave the corner on a blast impulse");
                }
                var recover=SurfaceMotion.inward(ground,sx*4.0775,64.6,sz*2.2148,r);
                check(!recover.isEmpty()&&recover.get(0).z==sz*2.2148&&recover.get(0).y==64.6&&
                        Math.abs(recover.get(0).x*sx-3.51)<.00001,"Partial legacy footprint moves only toward support");
            }
            check(SurfaceMotion.inward(ground,4.5,64,0,r).isEmpty()&&
                    SurfaceMotion.inward(ground,3.9,62,0,r).isEmpty()&&
                    SurfaceMotion.inward(ground,Double.NaN,64,0,r).isEmpty()&&
                    SurfaceMotion.inward(ground,2,64,0,r).isEmpty(),"No ungrounded, deeply buried, invalid or unnecessary correction");
        }
        var grown=terrain.admit(1,0,tile(1));
        var crossing=new Vec3d(4,.22,0);
        check(SurfaceMotion.limit(grown,3.5,0,r,crossing)==crossing,"No artificial wall between admitted tiles");
    }
    private static void tntOwnershipTests(){
        check(GameplayBlocksPalette.supportsBlock("minecraft:tnt")&&GameplayBlocksPalette.blockIds().contains("minecraft:tnt"),"Vanilla TNT item is available for placement");
        check(GameplayBlocksPalette.tntState("minecraft:tnt[unstable=false]")&&GameplayBlocksPalette.supportsState("minecraft:tnt[unstable=false]"),"Normal placed vanilla TNT state persists");
        for(String state:List.of("minecraft:tnt","minecraft:tnt[unstable=true]","minecraft:tnt[unstable=FALSE]","minecraft:tnt[unstable=1]","minecraft:tnt[unstable=false,lit=true]","minecraft:tnt[unstable=false ]"))check(!GameplayBlocksPalette.supportsState(state),"Malformed or unsupported unstable TNT state rejected");
        var target=new BlockPos(4,64,2);var normal="minecraft:tnt[unstable=false]";
        check(GameplayBlocks.poweredPlacement(1,normal,"minecraft:air"),"Only the exact immediate ignition can request an entity receipt");
        for(int action=-1;action<=15;action++)if(action!=1)
            check(!GameplayBlocks.poweredPlacement(action,normal,"minecraft:air"),"Power must be a placement");
        for(String other:List.of("minecraft:stone","minecraft:air","minecraft:tnt[unstable=true]","minecraft:tnt"))
            check(!GameplayBlocks.poweredPlacement(1,other,"minecraft:air"),"Power requires stable, complete TNT");
        check(!GameplayBlocks.poweredPlacement(1,normal,normal)&&
                !GameplayBlocks.poweredPlacement(1,normal,"minecraft:stone"),"A remaining block needs ordinary confirmation");
        check(!GameplayBlocks.pendingTntPlacement(false,0,1,normal,target,target),"A queued plan alone never claims TNT");
        check(GameplayBlocks.pendingTntPlacement(true,0,1,normal,target,target),"The send itself guards against powered TNT activation");
        check(GameplayBlocks.pendingTntPlacement(false,1,1,normal,target,target),"The guard remains until the server observes the placed TNT");
        check(!GameplayBlocks.pendingTntPlacement(true,0,1,normal,target,target.east()),"A neighboring cell has no pending TNT protection");
        for(int action:List.of(0,2,3))
            check(!GameplayBlocks.pendingTntPlacement(true,0,action,normal,target,target),"Only a placement can carry the TNT guard");
        for(String other:List.of("minecraft:stone","minecraft:tnt[unstable=true]","minecraft:redstone_block"))
            check(!GameplayBlocks.pendingTntPlacement(true,0,1,other,target,target),"No other block qualifies for the TNT guard");
        var world=UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");var player=UUID.fromString("fedcba98-7654-3210-fedc-ba9876543210");var tag=GameplayTntOwnership.tag(world,player);
        check(GameplayTntOwnership.matches(tag,world,player),"Durable TNT tag retains exact saved world and original player");
        check(!GameplayTntOwnership.matches(tag,player,world),"Foreign world/player cannot rebind saved TNT");
        check(GameplayTntOwnership.owner(List.of("ordinary-tag",tag)).equals(new GameplayTntOwnership.Owner(world,player)),"Unrelated entity tags do not grant or erase TNT ownership");
        for(String value:List.of(tag.toUpperCase(Locale.ROOT),tag+"x",tag.substring(0,tag.length()-1),"minecome.tnt.v1:invalid","minecome.tnt.v2:"+world+":"+player))check(GameplayTntOwnership.parse(value)==null,"Malformed or foreign-version TNT tag does not admit entity");
        check(GameplayTntOwnership.managed("minecome.tnt.v1:invalid")&&GameplayTntOwnership.owner(List.of("minecome.tnt.v1:invalid"))==null,"Malformed managed tag remains freeze-eligible without admission");
        check(GameplayTntOwnership.owner(List.of(tag,"minecome.tnt.v1:invalid"))==null,"Malformed second tag cannot bypass freeze with one valid tag");
        check(GameplayTntOwnership.owner(List.of(tag,GameplayTntOwnership.tag(player,world)))==null,"Contradictory durable owners cannot be rebound");
        check(GameplayTntOwnership.owner(List.of("ordinary-tag"))==null&&!GameplayTntOwnership.managed("ordinary-tag"),"Ordinary vanilla TNT is untouched by ownership policy");
        check(GameplayTntOwnership.MAX_ACTIVE==16,"Primed entity admission remains bounded");
        var saved=GameplayTntOwnership.owner(List.of(tag));
        check(GameplayTnt.savedFuse(saved,world,player,null,16)==GameplayTnt.SavedFuse.DEFER,
                "A saved fuse returning to a full neighborhood stays frozen");
        check(GameplayTnt.savedFuse(saved,world,player,null,15)==GameplayTnt.SavedFuse.RESUME,
                "The same ownerless fuse can resume when a slot opens");
        check(GameplayTnt.savedFuse(saved,world,player,player,15)==GameplayTnt.SavedFuse.RESUME,
                "A live matching cause can resume as well");
        for(int count:List.of(0,16)){
            check(GameplayTnt.savedFuse(null,world,player,null,count)==GameplayTnt.SavedFuse.MALFORMED,
                    "A full neighborhood never conceals malformed tags");
            check(GameplayTnt.savedFuse(saved,world,player,world,count)==GameplayTnt.SavedFuse.WRONG_CAUSE,
                    "Vanilla cause mismatch cannot be deferred or admitted");
            check(GameplayTnt.savedFuse(saved,player,player,null,count)==GameplayTnt.SavedFuse.FOREIGN&&
                    GameplayTnt.savedFuse(saved,world,world,null,count)==GameplayTnt.SavedFuse.FOREIGN,
                    "Foreign worlds and players remain frozen at all capacities");
        }
        var blast=List.of("owned_tnt_a","owned_wool","unowned_tnt","unowned_stone","owned_tnt_b");
        var owned=Set.of("owned_tnt_a","owned_wool","owned_tnt_b");var tnt=Set.of("owned_tnt_a","unowned_tnt","owned_tnt_b");
        var unadmitted=new ArrayList<>(blast);GameplayTntOwnership.filterAffected(unadmitted,false,16,owned::contains,tnt::contains);
        check(unadmitted.equals(List.of("owned_wool","unowned_tnt","unowned_stone")),"Untracked explosion preserves owned TNT before removal while retaining all its other vanilla effects");
        var chain=new ArrayList<>(blast);GameplayTntOwnership.filterAffected(chain,true,16,owned::contains,tnt::contains);
        check(chain.equals(List.of("owned_tnt_a","owned_wool","owned_tnt_b")),"Admitted explosion retains owned chain TNT and ordinary owned destruction only");
        var capacity=new ArrayList<>(blast);GameplayTntOwnership.filterAffected(capacity,true,1,owned::contains,tnt::contains);
        check(capacity.equals(List.of("owned_tnt_a","owned_wool")),"Excess chain TNT remains a block rather than being removed before a denied spawn");
        var full=new ArrayList<>(blast);GameplayTntOwnership.filterAffected(full,true,0,owned::contains,tnt::contains);
        check(full.equals(List.of("owned_wool")),"Full priming capacity still permits ordinary owned block destruction");
    }
    private static void markCameraVoxels(BitSet bits,int x0,int y0,int z0,int x1,int y1,int z1){
        if(x0<0||x1>256||z0<0||z1>256||y0<0||y1>16||x0>=x1||y0>=y1||z0>=z1)
            throw new AssertionError("Unexpected dense camera extent");
        for(int y=y0;y<y1;y++)for(int z=z0;z<z1;z++){
            int row=y*65536+z*256;
            bits.set(row+x0,row+x1);
        }
    }
    private static void verifyCameraCoverage(GameplayCameraCollision.Snapshot packed,
                                             Map<BlockPos,net.minecraft.util.shape.VoxelShape> source){
        check(packed.complete()&&packed.offsetX()==0&&packed.offsetZ()==0,"Test camera grid uses the local origin");
        var reference=new BitSet();var transmitted=new BitSet();
        source.forEach((pos,shape)->shape.forEachBox((a,b,c,d,e,f)->markCameraVoxels(reference,
                pos.getX()*16+(int)(a*16),(int)(b*16),pos.getZ()*16+(int)(c*16),
                pos.getX()*16+(int)(d*16),(int)(e*16),pos.getZ()*16+(int)(f*16))));
        int[] q=new int[6];String wire=packed.boxes();
        for(int start=0;start<wire.length();start+=24){
            for(int i=0;i<6;i++)q[i]=(short)Integer.parseInt(wire,start+4*i,start+4*i+4,16);
            check(q[3]-q[0]<=32&&q[4]-q[1]<=32&&q[5]-q[2]<=32,"Protocol width remains at most two metres");
            markCameraVoxels(transmitted,q[0],q[1]-1024,q[2],q[3],q[4]-1024,q[5]);
        }
        check(reference.equals(transmitted),"Exact agreement at all 1,048,576 positions including gaps");
    }
    private static void cameraCollisionTests()throws Exception{
        var producer=new GameplayCameraCollision();
        var empty=producer.capture(Map.of());
        check(empty.complete()&&empty.generation()==1&&empty.boxes().isEmpty(),"An observed empty owned set explicitly clears camera obstacles");
        check(producer.capture(Map.of())==empty,"Unchanged actual geometry reuses its immutable snapshot");
        var cube=producer.capture(Map.of(new BlockPos(-1,64,-2),VoxelShapes.fullCube()));
        check(cube.complete()&&cube.generation()==2&&cube.boxes().equals("fff00400ffe000000410fff0"),"Signed sixteenths retain exact negative x/z and Minecraft height");
        var origin=cube.json(SURFACE).getAsJsonObject("origin");
        check(origin.get("x").getAsDouble()==100&&origin.get("y").getAsDouble()==200&&origin.get("z").getAsDouble()==-14,"Fixed native origin preserves x / negative z / y coordinate mapping");
        check(cube.json(SURFACE).keySet().equals(Set.of("generation","complete","origin","boxes")),"Collision payload exposes only the agreed bounded wire fields");
        var slab=producer.capture(Map.of(new BlockPos(-1,64,-2),VoxelShapes.cuboid(0,0,0,1,.5,1)));
        check(slab.complete()&&slab.generation()==3&&slab.boxes().equals("fff00400ffe000000408fff0"),"Bottom slab keeps its empty upper half rather than becoming a cube");
        var stair=VoxelShapes.union(VoxelShapes.cuboid(0,0,0,1,.5,1),VoxelShapes.cuboid(.5,.5,0,1,1,1));
        var stairs=producer.capture(Map.of(BlockPos.ORIGIN,stair));
        check(stairs.complete()&&stairs.boxes().length()==48,"Two stair volumes retain their step geometry");
        var post=VoxelShapes.cuboid(.375,0,.375,.625,1,.625);
        var fence=producer.capture(Map.of(BlockPos.ORIGIN,post));
        check(fence.complete()&&fence.boxes().equals("000600000006000a0010000a"),"Fence camera post preserves narrow geometry and surrounding gaps");
        var ordered=new LinkedHashMap<BlockPos,net.minecraft.util.shape.VoxelShape>();ordered.put(new BlockPos(2,0,0),post);ordered.put(new BlockPos(-2,0,0),post);
        var firstOrder=producer.capture(ordered);var reversed=new LinkedHashMap<BlockPos,net.minecraft.util.shape.VoxelShape>();reversed.put(new BlockPos(-2,0,0),post);reversed.put(new BlockPos(2,0,0),post);
        check(producer.capture(reversed)==firstOrder,"Map enumeration order cannot change collision generation");
        var duplicated=new LinkedHashMap<BlockPos,net.minecraft.util.shape.VoxelShape>();duplicated.put(BlockPos.ORIGIN,VoxelShapes.fullCube());duplicated.put(new BlockPos(1,0,0),VoxelShapes.fullCube().offset(-1,0,0));
        check(producer.capture(duplicated).boxes().length()==24,"Equivalent world-space geometry is deduplicated before transport");
        var incomplete=producer.capture(Map.of(BlockPos.ORIGIN,VoxelShapes.cuboid(0,0,0,.1,1,1)));
        check(!incomplete.complete()&&incomplete.boxes().isEmpty(),"Off-grid camera shape fails closed instead of rounding into a different obstacle");
        check(producer.unavailable()==incomplete,"Repeated unavailable observations do not churn generations");
        check(!producer.capture(Map.of(new BlockPos(2047,0,0),VoxelShapes.fullCube())).complete(),"Signed-sixteenth upper overflow fails closed");
        check(!producer.capture(Map.of(new BlockPos(-2049,0,0),VoxelShapes.fullCube())).complete(),"Signed-sixteenth lower overflow fails closed");
        check(!producer.capture(Map.of(BlockPos.ORIGIN,VoxelShapes.cuboid(0,0,0,2.0625,1,1))).complete(),"Overlarge camera box fails closed consistently with native bounds");
        check(producer.capture(Map.of(new BlockPos(-2048,0,0),VoxelShapes.fullCube())).complete(),"Exact signed-sixteenth minimum is representable");
        var tooMany=new HashMap<BlockPos,net.minecraft.util.shape.VoxelShape>();
        for(int i=0;i<256;i++)tooMany.put(new BlockPos(i%16,64,i/16),VoxelShapes.fullCube());
        var dense=producer.capture(tooMany,7.5,7.5);
        check(dense.complete()&&dense.boxes().length()==64*24,"256 full cubes become sixty-four 2x1x2 boxes");
        verifyCameraCoverage(dense,tooMany);
        check(producer.capture(tooMany,7.5,7.5)==dense,"Merged geometry retains the same generation");
        var railShape=VoxelShapes.empty();
        for(int i=0;i<4;i++)railShape=VoxelShapes.union(railShape,VoxelShapes.cuboid(i*.25,0,0,i*.25+.0625,.75,1));
        for(var p:tooMany.keySet())tooMany.put(p,railShape);
        var rails=producer.capture(tooMany,7.5,7.5);
        check(rails.complete()&&rails.boxes().length()==512*24,"1,024 contiguous rails fit the existing transport");
        verifyCameraCoverage(rails,tooMany);
        var broken=VoxelShapes.union(railShape,VoxelShapes.cuboid(.125,0,0,.1875,.75,1));
        tooMany.put(new BlockPos(7,64,7),broken);
        check(!producer.capture(tooMany,7.5,7.5).complete(),"No partial camera set after merging leaves 513 boxes");
        for(var p:tooMany.keySet())tooMany.put(p,p.getX()%3==0?stair:p.getZ()%2==0?post:VoxelShapes.fullCube());
        var denseMix=producer.capture(tooMany,7.5,7.5);
        verifyCameraCoverage(denseMix,tooMany);
        check(GameplayBlocks.nearCamera(new BlockPos(-16,32,16),.5,64.5,.5)&&
                !GameplayBlocks.nearCamera(new BlockPos(-17,64,16),.5,64.5,.5)&&
                !GameplayBlocks.nearCamera(new BlockPos(0,97,0),.5,64.5,.5),"Camera neighbourhood retains boundary cells");
        var cursor=new BlockPos.Mutable(2,64,3);
        var fixed=new GameplayBlocksLedger.Cell(cursor);
        cursor.set(1,69,3);
        check(fixed.equals(new GameplayBlocksLedger.Cell(2,64,3))&&fixed.pos()==fixed.pos().toImmutable(),"Ledger pins immutable positions");
        tooMany.put(new BlockPos(0,65,0),VoxelShapes.fullCube());
        check(!producer.capture(tooMany).complete(),"Unbounded owned set cannot be partially serialized");
        // Use 64 legal cells and share the eight-part shape. Building a single
        // 513-part shape recursively simplifies every previous union.
        var parts=VoxelShapes.empty();
        for(int i=0;i<8;i++)parts=VoxelShapes.union(parts,VoxelShapes.cuboid(i*.125,0,0,i*.125+.0625,.0625,.0625));
        var atCapacity=new HashMap<BlockPos,net.minecraft.util.shape.VoxelShape>();
        for(int i=0;i<64;i++)atCapacity.put(new BlockPos(i,0,0),parts);
        var full=producer.capture(atCapacity);
        check(full.complete()&&full.boxes().length()==512*24,"All 512 actual boxes fit the transport");
        atCapacity.put(BlockPos.ORIGIN,VoxelShapes.union(parts,VoxelShapes.cuboid(0,.5,0,.0625,.5625,.0625)));
        var overflow=producer.capture(atCapacity);
        check(!overflow.complete()&&overflow.boxes().isEmpty(),"513 actual boxes invalidate the entire camera set");
        var recovered=producer.capture(Map.of(BlockPos.ORIGIN,VoxelShapes.fullCube()));
        check(recovered.complete()&&recovered.generation()>incomplete.generation(),"A complete fresh geometry set recovers with a new generation");
        var cleared=producer.capture(Map.of());check(cleared.complete()&&cleared.generation()==recovered.generation()+1&&cleared.boxes().isEmpty(),"Mining the final obstacle publishes a new complete empty generation");
        var cells=new LinkedHashMap<BlockPos,net.minecraft.util.shape.VoxelShape>();
        var moving=new BlockPos.Mutable(2,64,0);
        cells.put(moving,VoxelShapes.fullCube());cells.put(BlockPos.ORIGIN,VoxelShapes.fullCube());
        var pair=producer.capture(cells);
        cells.remove(moving);cells.put(moving,VoxelShapes.fullCube());
        check(producer.capture(cells)==pair,"Reordered full cubes preserve the snapshot");
        cells.remove(moving);moving.set(3,64,0);cells.put(moving,VoxelShapes.fullCube());
        var moved=producer.capture(cells);
        check(moved.generation()==pair.generation()+1&&!moved.boxes().equals(pair.boxes()),"A reused mutable block position cannot move the cached geometry");
        cells.put(moving,VoxelShapes.cuboid(0,0,0,1,.5,1));
        var mixed=producer.capture(cells);
        check(mixed.generation()==moved.generation()+1&&!mixed.boxes().equals(moved.boxes()),"The same positions with one changed shape invalidate full cubes");
        check(producer.capture(cells)==mixed,"Noncube geometry reuses a validated matching snapshot");
        cells.put(moving,stair);
        var split=producer.capture(cells);
        check(split.generation()==mixed.generation()+1&&split!=mixed,"An additional local box invalidates the cache");
        cells.put(moving,VoxelShapes.empty());
        var hollow=producer.capture(cells);
        check(hollow.complete()&&hollow!=split&&producer.capture(cells)==hollow,"A cleared obstacle leaves a stable empty shape");
        cells.put(moving,VoxelShapes.cuboid(0,0,0,1,.5,1));
        var back=producer.capture(cells);
        check(back!=hollow&&back.boxes().equals(mixed.boxes()),"Formerly empty shape cannot retain an obsolete cache entry");
        cells.put(moving,VoxelShapes.cuboid(.25,0,.25,.75,.5,.75));
        var thin=producer.capture(cells);
        check(thin!=back&&thin.boxes().length()==back.boxes().length()&&!thin.boxes().equals(back.boxes()),
                "Equal box counts still require all six coordinates");
        cells.put(moving,VoxelShapes.fullCube());
        var restored=producer.capture(cells);
        check(restored.generation()==thin.generation()+1&&restored.boxes().equals(moved.boxes()),"Restoring full cubes repacks the current positions");
        var unavailable=producer.unavailable();
        var resumed=producer.capture(cells);
        check(resumed.complete()&&resumed.generation()==unavailable.generation()+1&&resumed.boxes().equals(restored.boxes()),"Recovery cannot replay a pre-unavailable full-cube generation");
        reject(()->new GameplayCameraCollision.Snapshot(0,true,""),"Zero collision generation rejected");
        reject(()->new GameplayCameraCollision.Snapshot(1,true,"ffff"),"Partial packed box rejected");
        reject(()->new GameplayCameraCollision.Snapshot(1,false,cube.boxes()),"Incomplete collision cannot smuggle partial obstacles");
        exploreCameraCollisionTests();
    }
    private static void exploreCameraCollisionTests()throws Exception{
        var producer=new GameplayCameraCollision();
        var near=Map.of(new BlockPos(-2048,64,2046),VoxelShapes.fullCube());
        var original=producer.capture(near);
        check(producer.capture(near,-2047.5,2046.5)==original,"Explore keeps the original bytes and generation for representable endpoints");
        var far=Map.of(new BlockPos(2047,64,-2049),VoxelShapes.fullCube());
        var shifted=producer.capture(far,2047.5,-2048.5);
        check(shifted.complete()&&shifted.boxes().equals("fff00400fff0000004100000"),"Signed-sixteenth overflow rebases only horizontal axes");
        var origin=shifted.json(SURFACE).getAsJsonObject("origin");
        check(origin.get("x").getAsDouble()==2148&&origin.get("y").getAsDouble()==2248&&origin.get("z").getAsDouble()==-14,
                "Rebase preserves native Y sign inversion and unchanged vertical anchor");
        var next=producer.capture(Map.of(new BlockPos(3071,64,-3073),VoxelShapes.fullCube()),3071.5,-3072.5);
        check(next.boxes().equals(shifted.boxes())&&next.generation()==shifted.generation()+1,
                "Origin-only change advances the geometry generation");
        var edge=Map.of(new BlockPos(8195,314,-8196),VoxelShapes.fullCube());
        var boundary=producer.capture(edge,8195.4,-8195.5);
        check(boundary.complete()&&boundary.offsetX()==8192&&boundary.offsetZ()==-8192
                &&boundary.boxes().equals("003013a0ffc0004013b0ffd0"),"Opposite extreme endpoints remain exact");
        check(!producer.capture(edge).complete(),"Fixed diagnostics cannot inherit an Explore cube cache");
        var post=VoxelShapes.cuboid(.375,0,.375,.625,1.5,.625);
        var crossing=Map.of(new BlockPos(-2560,-56,5),post);
        var fence=producer.capture(crossing,-2561,5);
        check(fence.complete()&&fence.offsetX()==-2048&&fence.offsetZ()==0&&
                producer.capture(crossing,-2559,5)==fence,"Player crossing a snap boundary never churns stationary geometry");
        var ceiling=producer.capture(Map.of(new BlockPos(8195,314,0),post),8195,0);
        check(ceiling.complete(),"A tall partial shape remains inside the vertical limit");
        check(!producer.capture(edge,0,0).complete(),"Distant content is not admitted by rebasing");
        check(!producer.capture(edge,Double.NaN,0).complete(),"Missing player position cannot authorize an origin");
        check(!producer.capture(Map.of(new BlockPos(8196,64,0),VoxelShapes.fullCube()),8195,0).complete(),"Boxes cannot exceed the horizontal envelope");
        check(!producer.capture(Map.of(new BlockPos(8195,64,0),VoxelShapes.fullCube().offset(1,0,0)),8195,0).complete(),"Offset shapes cannot cross the envelope");
        check(!producer.capture(Map.of(new BlockPos(8195,-56,0),VoxelShapes.fullCube().offset(0,-.5,0)),8195,0).complete(),"Boxes cannot fall below the vertical envelope");
        var cleared=producer.capture(Map.of(),8195,0);
        check(cleared.complete()&&cleared.offsetX()==0&&cleared.offsetZ()==0&&cleared.boxes().isEmpty(),"Empty observations keep the original anchor");
        reject(()->new GameplayCameraCollision.Snapshot(1,true,shifted.boxes(),1,0),"Fractional-grid origin rejected");
        reject(()->new GameplayCameraCollision.Snapshot(1,false,"",1024,0),"Unavailable observations cannot shift origin");
    }
    private static void cameraVisibilityTests()throws Exception{
        var eye=new Vec3d(0,.75,.5);var camera=new Vec3d(-2,.75,.5);var target=new Vec3d(3,.75,.5);
        var ray=new GameplayBlocks.Aim(1,1,eye,new Vec3d(1,0,0),4.5,true,-1,false,camera);
        var near=new BlockPos(-1,0,0);var cube=VoxelShapes.fullCube();
        check(GameplayBlocks.cameraOccludes(ray,target,near,cube),"Back-view camera cannot target through an owned block behind the eye");
        check(!GameplayBlocks.cameraOccludes(ray,target,new BlockPos(3,0,0),cube),"The selected block's visible face at the endpoint is not its own occluder");
        check(!GameplayBlocks.cameraOccludes(ray,target,new BlockPos(4,0,0),cube),"Blocks beyond the selected surface do not reject a visible hit");
        check(!GameplayBlocks.cameraOccludes(ray,target,near,VoxelShapes.cuboid(0,0,0,1,.5,1)),"A bottom slab leaves the actual upper sightline clear");
        check(GameplayBlocks.cameraOccludes(ray,target,near,VoxelShapes.cuboid(0,.5,0,1,1,1)),"A top slab occludes that same sightline");
        check(!GameplayBlocks.cameraOccludes(ray,target,near,VoxelShapes.cuboid(.375,0,.65,.625,1.5,.85)),"A fence-sized post beside the ray does not act as a full block");
        check(GameplayBlocks.cameraOccludes(ray,target,near,VoxelShapes.cuboid(.375,0,.375,.625,1.5,.625)),"A fence post on the actual ray blocks the hidden target");
        var inside=new GameplayBlocks.Aim(1,1,eye,new Vec3d(1,0,0),4.5,true,-1,false,new Vec3d(-.5,.75,.5));
        check(GameplayBlocks.cameraOccludes(inside,target,near,cube),"A camera inside an owned shape cannot see through its outer face");
        var front=new GameplayBlocks.Aim(1,1,eye,new Vec3d(-1,0,0),4.5,true,-1,false,new Vec3d(2,.75,.5));
        check(GameplayBlocks.cameraOccludes(front,new Vec3d(-3,.75,.5),new BlockPos(1,0,0),cube),"Front-view camera cannot target behind a nearer owned block between camera and eye");
        var first=new GameplayBlocks.Aim(1,1,eye,new Vec3d(1,0,0),4.5,true,-1,false);
        check(first.cameraOrigin().equals(eye)&&!GameplayBlocks.cameraOccludes(first,target,new BlockPos(1,0,0),cube),"Legacy first-person aims preserve the existing eye-ray obstruction behavior");
        check(ray.range()==4.5&&target.distanceTo(camera)>ray.range()&&target.distanceTo(eye)<ray.range(),"Camera offset does not shorten or extend authoritative eye reach");
        reject(()->new GameplayBlocks.Aim(1,1,eye,new Vec3d(1,0,0),4.5001,true,-1,false,camera),"Displaced cameras cannot extend eye reach beyond4.5m");
    }
    private static void worldSnapshotTests(Path root)throws Exception{
        var save=GameplayWorld.prepare(root.resolve("snapshot-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var directory=Files.createDirectories(root.resolve("runtime/evidence/snapshots"));
        var worker=new GameplayBlocksFiles(root,directory,ledger,BLOCKS_ID);
        var output=directory.resolve("gameplay-blocks.json");
        try{
            check(worker.needsSnapshot(0,false),"An empty build still publishes its initial snapshot");
            worker.publish(0,Map.of(),1,1001);
            check(!worker.needsSnapshot(0,false),"No duplicate WorldBlocks snapshots");
            long limit=System.nanoTime()+3_000_000_000L;
            while(worker.writes()==0&&System.nanoTime()<limit)Thread.sleep(2);
            check(worker.writes()==1&&readSnapshot(output).get("seq").getAsLong()==1,"Initial snapshot delivered before close");
            check(worker.needsSnapshot(1,false),"A new revision wakes the block writer");
            worker.publish(1,Map.of(),2,1002);
            check(!worker.needsSnapshot(1,false)&&worker.needsSnapshot(1,true),"Final snapshot bypasses duplicate suppression");
            worker.publish(1,Map.of(),3,1003);
        }finally{worker.close();}
        long limit=System.nanoTime()+3_000_000_000L;
        while(!worker.finished()&&System.nanoTime()<limit)Thread.sleep(2);
        check(worker.finished()&&worker.failure()==null&&worker.persistedRevision()==1&&
                readSnapshot(output).get("seq").getAsLong()==3,"Shutdown drains the final revision and receipt");
    }
    private static void worldBlockStateTests(Path root)throws Exception{
        var granular=new java.util.ArrayList<>(List.of("minecraft:sand","minecraft:red_sand","minecraft:gravel"));
        for(String colour:List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
                "light_gray","cyan","purple","blue","brown","green","red","black")){
            String concrete="minecraft:"+colour+"_concrete",powder=concrete+"_powder";
            granular.add(powder);
            check(GameplayBlocksPalette.powder(powder)&&GameplayBlocksPalette.hardens(powder,concrete)&&
                    !GameplayBlocksPalette.hardens(concrete,powder)&&!GameplayBlocksPalette.granular(concrete),
                    "Only matching solid concrete may replace "+powder);
            check(!GameplayBlocksLedger.canReconcileChange(powder,concrete,true)&&
                    !GameplayBlocksLedger.canReconcileChange(powder,concrete,false)&&
                    !GameplayBlocksPalette.placementMatches(powder,concrete),
                    "A save or unrelated edit cannot stand in for a real water reaction");
        }
        for(String before:granular)for(String after:granular){
            String solid=after.replace("_powder","");
            check(GameplayBlocksPalette.hardens(before,solid)==(before.equals(after)&&after.endsWith("_powder")),
                    "Never recolour or replace a different falling material");
        }
        check(!GameplayBlocksPalette.hardens(null,null)&&!GameplayBlocksPalette.hardens("foreign:cyan_concrete_powder","minecraft:cyan_concrete")&&
                !GameplayBlocksPalette.hardens("minecraft:cyan_concrete_powder",null),"Invalid powder identity");

        for(String id:granular){
            check(GameplayBlocksPalette.supportsState(id)&&GameplayBlocksPalette.supportsBlock(id)&&
                    GameplayBlocksPalette.granular(id)&&GameplayBlocksPalette.fallingState(id)&&
                    !GameplayBlocksPalette.anvilState(id),"Owned ground and falling model for "+id);
            for(String next:granular)check(GameplayBlocksLedger.canReconcileChange(id,next,true)==id.equals(next),
                    "Landing cannot substitute a different material");
            check(!GameplayBlocksPalette.supportsState(id+"[waterlogged=true]"),"No unsupported grain data");
        }
        for(String id:List.of("minecraft:suspicious_sand","minecraft:suspicious_gravel","minecraft:stone",
                "minecraft:air","minecraft:sandstone","minecraft:blue_concrete_powder[wet=true]","minecraft:clear_concrete_powder","foreign:sand"))
            check(!GameplayBlocksPalette.fallingState(id),"Do not adopt other falling states");
        check(!GameplayBlocksPalette.fallingState(null),"Missing falling state");
        for(var state:List.of("minecraft:stone","minecraft:dirt","minecraft:oak_planks","minecraft:bricks","minecraft:crafting_table",
                "minecraft:red_concrete","minecraft:blue_wool","minecraft:oak_log[axis=x]","minecraft:oak_log[axis=y]","minecraft:oak_log[axis=z]"))
            check(GameplayBlocksPalette.supportsState(state),"Supported canonical world block state: "+state);
        for(var state:List.of("minecraft:air","minecraft:water","minecraft:suspicious_sand","minecraft:tinted_glass[waterlogged=true]","minecraft:grass_block",
                "minecraft:oak_stairs[facing=north]","minecraft:oak_log","minecraft:oak_log[axis=q]","minecraft:oak_log[axis=X]",
                "minecraft:oak_log[axis=x,axis=y]","minecraft:dirt[snowy=false]","minecraft:crafting_table[facing=north]",
                "minecraft:chest[facing=up,type=single,waterlogged=false]","minecraft:chest[facing=north,type=full,waterlogged=false]",
                "minecraft:chest[facing=north,type=single,waterlogged=true]","minecraft:stone ","stone","foreign:stone"))
            check(!GameplayBlocksPalette.supportsState(state),"Unsupported or noncanonical world state rejected: "+state);
        check(GameplayBlocksPalette.supportsBlock("minecraft:oak_log")&&!GameplayBlocksPalette.supportsBlock("minecraft:oak_log[axis=x]"),"Block item policy distinguishes registry ID from placed state");
        for(var type:List.of("bottom","top","double"))for(var material:List.of("oak","brick"))
            check(GameplayBlocksPalette.supportsState("minecraft:"+material+"_slab[type="+type+",waterlogged=false]"),"Dry slab state supported: "+material+" "+type);
        for(var facing:List.of("north","south","east","west"))for(var half:List.of("bottom","top"))
            for(var shape:List.of("straight","inner_left","inner_right","outer_left","outer_right"))
                check(GameplayBlocksPalette.supportsState("minecraft:oak_stairs[facing="+facing+",half="+half+",shape="+shape+",waterlogged=false]"),"Canonical dry stair orientation/corner supported");
        for(var invalid:List.of("minecraft:oak_slab","minecraft:oak_slab[type=bottom]","minecraft:oak_slab[type=bottom,waterlogged=true,waterlogged=false]",
                "minecraft:oak_slab[type=double,waterlogged=true]","minecraft:oak_slab[type=middle,waterlogged=false]",
                "minecraft:oak_slab[waterlogged=false,type=bottom]","minecraft:oak_slab[type=bottom,waterlogged=false,extra=false]",
                "minecraft:oak_stairs","minecraft:oak_stairs[facing=up,half=bottom,shape=straight,waterlogged=false]",
                "minecraft:oak_stairs[facing=north,half=double,shape=straight,waterlogged=false]",
                "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=1]",
                "minecraft:oak_stairs[facing=north,half=bottom,shape=curved,waterlogged=false]",
                "minecraft:oak_stairs[facing=north,half=bottom,shape=straight]",
                "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false,extra=false]",
                "minecraft:oak_stairs[half=bottom,facing=north,shape=straight,waterlogged=false]"))
            check(!GameplayBlocksPalette.supportsState(invalid),"Malformed, noncanonical or impossible shape rejected: "+invalid);
        check(GameplayBlocksPalette.supportsBlock("minecraft:oak_slab")&&GameplayBlocksPalette.supportsBlock("minecraft:brick_stairs")&&
            !GameplayBlocksPalette.supportsBlock("minecraft:oak_slab[type=bottom,waterlogged=false]"),"Shape item policy uses bare registry IDs");
        check(GameplayBlocksPalette.supportsBlock("minecraft:glass")&&GameplayBlocksPalette.supportsState("minecraft:glass")&&
                !GameplayBlocksPalette.supportsState("minecraft:glass[waterlogged=false]"),"Plain glass has no properties");
        var windows=new java.util.ArrayList<>(List.of("minecraft:glass_pane","minecraft:iron_bars"));
        for(var color:List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
                "light_gray","cyan","purple","blue","brown","green","red","black")){
            var id="minecraft:"+color+"_stained_glass";
            check(GameplayBlocksPalette.supportsState(id)&&GameplayBlocksPalette.supportsBlock(id)&&
                    !GameplayBlocksPalette.supportsState(id+"[waterlogged=false]")&&
                    !GameplayBlocksLedger.canReconcileChange(id,"minecraft:tinted_glass",false),
                    "Colored glazing must keep its material: "+id);
            windows.add(id+"_pane");
        }
        check(GameplayBlocksPalette.supportsBlock("minecraft:tinted_glass")&&
                GameplayBlocksPalette.supportsState("minecraft:tinted_glass")&&
                !GameplayBlocksPalette.supportsBlock("minecraft:tinted_glass_pane"),"Tinted glass has no pane");
        for(var id:windows){
            check(GameplayBlocksPalette.blockIds().contains(id)&&GameplayBlocksPalette.supportsBlock(id)&&
                    !GameplayBlocksPalette.supportsState(id),"Window items need state on the ledger");
            var disconnected=id+"[east=false,north=false,south=false,waterlogged=false,west=false]";
            for(int flag=0;flag<16;flag++){
                String part=id+"[east="+((flag&1)!=0)+",north="+((flag&2)!=0)+",south="+((flag&4)!=0)+
                        ",waterlogged=false,west="+((flag&8)!=0)+"]";
                check(GameplayBlocksPalette.supportsState(part)&&
                        GameplayBlocksPalette.supportsState(part.replace("waterlogged=false","waterlogged=true"))&&
                        !GameplayBlocksPalette.supportsState(part.replace("north=","west="))&&
                        GameplayBlocksLedger.canReconcileChange(disconnected,part,false)&&
                        !GameplayBlocksLedger.canReconcileChange(part,part.replace(id,id.startsWith("minecraft:red_")?
                                "minecraft:blue_stained_glass_pane":"minecraft:red_stained_glass_pane"),false)&&
                        (flag==0)==GameplayBlocksLedger.canReconcileChange(disconnected,part,true)&&
                        !GameplayBlocksLedger.canReconcileChange("minecraft:glass",part,false)&&
                        !GameplayBlocksLedger.canReconcileChange(part,"minecraft:stone",false)&&
                        !GameplayBlocksLedger.canReconcileChange(part,part.replace(id,id.endsWith("bars")?"minecraft:glass_pane":"minecraft:iron_bars"),false),
                        "Dry connection bits cannot adopt another block: "+part);
            }
        }
        var fence="minecraft:oak_fence[east=false,north=true,south=false,waterlogged=false,west=true]";
        var wall="minecraft:cobblestone_wall[east=none,north=low,south=tall,up=false,waterlogged=false,west=none]";
        for(var wood:List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry","bamboo","crimson","warped","nether_brick")){
            var id="minecraft:"+wood+"_fence";
            check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.blockIds().contains(id),"Fence item is in the supported palette: "+id);
            check(GameplayBlocksPalette.supportsState(id+fence.substring(fence.indexOf('['))),"Connected dry fence state supported: "+id);
        }
        for(var material:List.of("cobblestone","mossy_cobblestone","brick","granite","diorite","andesite","stone_brick","mossy_stone_brick","sandstone","red_sandstone")){
            var id="minecraft:"+material+"_wall";
            check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.blockIds().contains(id),"Wall item is in the supported palette: "+id);
            check(GameplayBlocksPalette.supportsState(id+wall.substring(wall.indexOf('['))),"Low/tall dry wall state supported: "+id);
        }
        for(var state:List.of(
                "minecraft:oak_fence[east=false,north=false,south=false,waterlogged=false,west=false]",
                "minecraft:oak_fence[east=true,north=true,south=true,waterlogged=false,west=true]",
                "minecraft:cobblestone_wall[east=none,north=none,south=none,up=true,waterlogged=false,west=none]",
                "minecraft:cobblestone_wall[east=low,north=none,south=none,up=false,waterlogged=false,west=low]",
                "minecraft:cobblestone_wall[east=tall,north=tall,south=tall,up=true,waterlogged=false,west=tall]"))
            check(GameplayBlocksPalette.supportsState(state),"Disconnected, straight and fully connected dry states remain serializable");
        for(var invalid:List.of("minecraft:oak_fence","minecraft:cobblestone_wall",fence.replace("waterlogged=false","waterlogged=True"),
                wall.replace("waterlogged=false","waterlogged="),fence.replace(",waterlogged=false",""),wall.replace(",up=false",""),
                fence.replace("north=true","north=low"),wall.replace("north=low","north=true"),wall.replace("south=tall","south=full"),
                fence.replace("east=false,north=true","north=true,east=false"),wall.replace("up=false,waterlogged=false","waterlogged=false,up=false"),
                fence.replace("north=true","north=true,north=false"),wall.replace("up=false","up=false,up=true"),
                fence.replace("west=true]","west=true,extra=false]"),wall.replace("up=false","up=False"),
                fence.replace("oak_fence","oak_fence_gate"),fence.replace("oak_fence","red_stained_glass")))
            check(!GameplayBlocksPalette.supportsState(invalid),"Incomplete, noncanonical or foreign connected shape rejected: "+invalid);
        check(!GameplayBlocksPalette.supportsBlock(fence)&&!GameplayBlocksPalette.supportsBlock(wall)&&
            !GameplayBlocksPalette.supportsBlock("minecraft:nether_brick_fence_gate"),"Connected items require real bare registry IDs");
        var save=GameplayWorld.prepare(root.resolve("world-blocks-instance/saves"),root);
        var a=new GameplayBlocksLedger.Cell(0,64,0);var b=new GameplayBlocksLedger.Cell(1,64,0);var c=new GameplayBlocksLedger.Cell(2,64,0);
        var legacy=new GameplayBlocksLedger(save,SURFACE);legacy.persist(1,Set.of(a));
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        check(ledger.initialStates.equals(Map.of(a,"minecraft:stone")),"World renderer adopts existing stone ledger without migration");
        var mixed=Map.of(a,"minecraft:dirt",b,"minecraft:oak_log[axis=x]",c,"minecraft:bricks");ledger.persist(2,mixed);
        var reopened=new GameplayBlocksLedger(save,SURFACE,true);
        check(reopened.initialStates.equals(mixed)&&reopened.initialRevision==2,"Material and log orientation survive ownership reopen");
        check(GameplayBlocksLedger.blocks(mixed).get(1).getAsJsonObject().get("state").getAsString().equals("minecraft:oak_log[axis=x]"),"Canonical snapshot retains actual state instead of replacing with stone");
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Legacy stone renderer cannot silently adopt nonstone world");
        var rotated=Map.of(a,"minecraft:dirt",b,"minecraft:oak_log[axis=z]",c,"minecraft:bricks");reopened.persist(3,rotated);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(rotated),"State-only ownership revision persists with unchanged positions");
        reject(()->reopened.persist(4,Map.of(a,"minecraft:water")),"Checkpoint rejects unsupported fluid state");
        reject(()->reopened.persist(4,Map.of(a,"minecraft:oak_log[axis=q]")),"Checkpoint rejects malformed state properties");
        var good=JsonParser.parseString(Files.readString(reopened.path)).getAsJsonObject();
        var changed=good.deepCopy();changed.getAsJsonArray("blocks").get(0).getAsJsonObject().addProperty("state","minecraft:oak_log[axis=q]");write(reopened.path,changed);
        reject(()->new GameplayBlocksLedger(save,SURFACE,true),"Malformed saved block properties rejected before world attachment");
        write(reopened.path,good);
        var workerLedger=new GameplayBlocksLedger(save,SURFACE,true);var evidence=Files.createDirectories(root.resolve("runtime/evidence/world-block-writer"));
        var worker=new GameplayBlocksFiles(root,evidence,workerLedger,BLOCKS_ID);worker.publish(4,Map.of(b,"minecraft:oak_log[axis=y]"),1,1001);worker.close();
        long deadline=System.nanoTime()+3_000_000_000L;while(!worker.finished()&&System.nanoTime()<deadline)Thread.sleep(5);
        check(worker.finished()&&worker.failure()==null&&worker.persistedRevision()==4,"Mixed-state worker drains without game-thread IO");
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(Map.of(b,"minecraft:oak_log[axis=y]")),"Worker persists removal and orientation atomically");
        var shapeLedger=new GameplayBlocksLedger(save,SURFACE,true);
        var shaped=Map.of(a,"minecraft:oak_slab[type=top,waterlogged=false]",b,"minecraft:brick_stairs[facing=west,half=bottom,shape=outer_left,waterlogged=false]");
        shapeLedger.persist(5,shaped);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(shaped),"Slab half and stair facing/corner survive saved ownership reopen");
        reject(()->shapeLedger.persist(6,Map.of(a,"minecraft:oak_slab[type=double,waterlogged=true]")),"Saved ownership cannot adopt wet double slabs");
        var connected=Map.of(a,fence,b,wall);shapeLedger.persist(6,connected);
        var connectedLedger=new GameplayBlocksLedger(save,SURFACE,true);
        check(connectedLedger.initialStates.equals(connected)&&connectedLedger.initialRevision==6,"Fence connections and wall post/heights survive saved ownership reopen");
        var neighborChanged=Map.of(a,fence.replace("north=true","north=false"),b,wall.replace("south=tall","south=none").replace("up=false","up=true"));
        connectedLedger.persist(7,neighborChanged);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(neighborChanged),"Neighbor-driven connection/post changes persist without changing cell ownership");
        reject(()->connectedLedger.persist(8,Map.of(a,fence.replace("waterlogged=false","waterlogged=01"))),"Reject noncanonical wet fence");
        reject(()->connectedLedger.persist(8,Map.of(b,wall.replace("waterlogged=false","waterlogged=True"))),"Reject noncanonical wet wall");
        connectedLedger.persist(8,Map.of(c,"minecraft:crafting_table"));
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(Map.of(c,"minecraft:crafting_table")),"Crafting table ownership persists for vanilla handler use after reload");
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Legacy stone renderer cannot adopt crafting table ownership");
        var furnaceIds=List.of("minecraft:furnace","minecraft:blast_furnace","minecraft:smoker");
        for(var id:furnaceIds){
            check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.blockIds().contains(id),"Vanilla placement allowed for "+id);
            for(var facing:List.of("north","south","east","west")){
                var unlit=id+"[facing="+facing+",lit=false]";
                var lit=id+"[facing="+facing+",lit=true]";
                check(GameplayBlocksPalette.supportsState(unlit)&&GameplayBlocksPalette.supportsState(lit)&&
                    GameplayBlocksPalette.sameContainer(unlit,lit)&&GameplayBlocksPalette.sameContainer(lit,unlit),"Fuel transition for "+id);
                for(var other:furnaceIds)if(!other.equals(id))
                    check(!GameplayBlocksPalette.sameContainer(unlit,lit.replace(id,other)),"Changing furnace type cannot preserve its inventory");
            }
        }
        var cold="minecraft:furnace[facing=north,lit=false]";var burning="minecraft:furnace[facing=north,lit=true]";
        check(GameplayBlocksPalette.sameFurnace(cold,burning)&&GameplayBlocksPalette.sameFurnace(burning,cold)&&GameplayBlocksPalette.sameFurnace(cold,cold),"Fuel ignition/extinction preserves exact furnace identity");
        for(var other:List.of("minecraft:furnace","minecraft:furnace[facing=up,lit=false]","minecraft:furnace[facing=north]",
                "minecraft:furnace[lit=false,facing=north]","minecraft:furnace[facing=north,lit=False]","minecraft:furnace[facing=north,lit=false,extra=1]",
                "minecraft:smoker[facing=up,lit=false]","minecraft:blast_furnace[facing=north,lit=1]")){
            check(!GameplayBlocksPalette.supportsState(other)&&!GameplayBlocksPalette.sameFurnace(cold,other),"Invalid furnace state cannot reconcile ownership");
        }
        check(!GameplayBlocksPalette.sameFurnace(cold,"minecraft:furnace[facing=south,lit=false]")&&!GameplayBlocksPalette.sameFurnace(cold,"minecraft:crafting_table"),"Rotation or a different workstation cannot masquerade as a fuel transition");
        connectedLedger.persist(9,Map.of(c,cold));
        var furnaceLedger=new GameplayBlocksLedger(save,SURFACE,true);
        check(furnaceLedger.initialStates.equals(Map.of(c,cold)),"Furnace ownership survives ledger reopen");
        furnaceLedger.persist(10,Map.of(c,burning));
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(Map.of(c,burning)),"Confirmed burning state persists without replacing the furnace cell");
        check(GameplayBlocksPalette.sameContainer(cold,burning)&&GameplayBlocksPalette.containerState(cold),"Container reconciliation preserves existing furnace burn transitions");
        for(var facing:List.of("north","south","east","west","up","down")){
            var closedBarrel="minecraft:barrel[facing="+facing+",open=false]";
            var openBarrel="minecraft:barrel[facing="+facing+",open=true]";
            check(GameplayBlocksPalette.supportsState(closedBarrel)&&GameplayBlocksPalette.supportsState(openBarrel)&&
                GameplayBlocksPalette.barrelState(closedBarrel)&&GameplayBlocksPalette.containerState(openBarrel),"All six barrel orientations retain both viewer states");
            check(GameplayBlocksPalette.sameBarrel(closedBarrel,openBarrel)&&GameplayBlocksPalette.sameBarrel(openBarrel,closedBarrel)&&
                GameplayBlocksPalette.sameContainer(closedBarrel,closedBarrel),"Opening/closing a barrel preserves its orientation and ownership");
        }
        check(GameplayBlocksPalette.supportsBlock("minecraft:barrel")&&GameplayBlocksPalette.blockIds().contains("minecraft:barrel"),"Barrel item is admitted for vanilla placement");
        var closedBarrel="minecraft:barrel[facing=up,open=false]";var openBarrel="minecraft:barrel[facing=up,open=true]";
        for(var invalid:List.of("minecraft:barrel","minecraft:barrel[facing=up]","minecraft:barrel[facing=north,open=False]",
                "minecraft:barrel[open=false,facing=north]","minecraft:barrel[facing=diagonal,open=false]","minecraft:barrel[facing=UP,open=false]",
                "minecraft:barrel[facing=up,open=false,lit=false]","minecraft:barrel[facing=up,open=false,open=true]","minecraft:barrel[facing=up,open=false ]"))
            check(!GameplayBlocksPalette.supportsState(invalid)&&!GameplayBlocksPalette.sameBarrel(closedBarrel,invalid),"Malformed barrel state cannot reconcile a saved container");
        for(var changedBarrel:List.of("minecraft:barrel[facing=down,open=false]",cold,"minecraft:crafting_table","minecraft:stone"))
            check(!GameplayBlocksPalette.sameContainer(closedBarrel,changedBarrel)&&!GameplayBlocksPalette.sameContainer(changedBarrel,closedBarrel),"Container reconciliation rejects rotation, type change and ownership substitution");
        check(!GameplayBlocksPalette.sameContainer(null,closedBarrel)&&!GameplayBlocksPalette.sameContainer(closedBarrel,null),"Missing container state cannot reconcile ownership");
        var barrelLedger=new GameplayBlocksLedger(save,SURFACE,true);barrelLedger.persist(11,Map.of(c,closedBarrel));
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(Map.of(c,closedBarrel)),"Saved barrel ownership retains vertical orientation");
        barrelLedger.persist(12,Map.of(c,openBarrel));
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(Map.of(c,openBarrel)),"Open barrel checkpoint remains readable for vanilla close-on-save reconciliation");
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Legacy stone renderer cannot silently adopt barrel storage");
    }
    private static void enchantingOwnershipTests(Path root)throws Exception{
        String table="minecraft:enchanting_table",shelf="minecraft:bookshelf";
        for(var id:List.of(table,shelf)){
            check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.blockIds().contains(id)&&
                    GameplayBlocksPalette.supportsState(id),"Enchanting setup accepts canonical item and state: "+id);
            check(!GameplayBlocksPalette.containerState(id),"Enchanting slots do not create persistent storage: "+id);
        }
        check(GameplayBlocksPalette.requiresBlockEntity(table)&&!GameplayBlocksPalette.requiresBlockEntity(shelf),
                "Only the enchanting table requires a retained block entity");
        for(var other:List.of(shelf,"minecraft:crafting_table","minecraft:furnace[facing=north,lit=false]","minecraft:barrel[facing=up,open=true]"))
            check(!GameplayBlocksPalette.sameContainer(table,other)&&!GameplayBlocksPalette.sameContainer(other,table),
                    "Container state changes cannot replace an enchanting table with "+other);
        for(var malformed:List.of(table+"[facing=north]",table+"[open=true]",shelf+"[]",shelf+"[lit=false]",
                "minecraft:chiseled_bookshelf","minecraft:enchantment_table","other:enchanting_table"))
            check(!GameplayBlocksPalette.supportsBlock(malformed)&&!GameplayBlocksPalette.supportsState(malformed),
                    "Unsupported enchanting item or state rejected: "+malformed);
        var save=GameplayWorld.prepare(root.resolve("enchanting-instance/saves"),root);
        var tableCell=new GameplayBlocksLedger.Cell(0,64,0);
        var layout=new HashMap<GameplayBlocksLedger.Cell,String>();layout.put(tableCell,table);
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)
            if(Math.max(Math.abs(x),Math.abs(z))==2&&!(x==0&&z==2))layout.put(new GameplayBlocksLedger.Cell(x,64,z),shelf);
        new GameplayBlocksLedger(save,SURFACE,true).persist(1,layout);
        var reopened=new GameplayBlocksLedger(save,SURFACE,true);
        check(layout.size()==16&&reopened.initialStates.equals(layout),"Table and fifteen surrounding bookshelves survive ledger reopen");
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Legacy stone renderer cannot adopt an enchanting setup");
        layout.remove(tableCell);reopened.persist(2,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Removing the table preserves every bookshelf");
    }
    private static void fletchingOwnershipTests(Path root)throws Exception{
        String id="minecraft:fletching_table";
        check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.supportsState(id)&&
                !GameplayBlocksPalette.requiresBlockEntity(id)&&!GameplayBlocksPalette.containerState(id),
                "Fletching table is a plain workstation");
        var save=GameplayWorld.prepare(root.resolve("fletcher/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var cell=new GameplayBlocksLedger.Cell(0,64,0);
        var table=Map.of(cell,id);
        ledger.persist(1,table);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(table),"Fletching table reopens");
        reject(()->ledger.persist(2,Map.of(cell,id+"[facing=east]")),"No invented workstation properties");
        for(boolean reopening:List.of(false,true)){
            check(GameplayBlocksLedger.canReconcileChange(id,id,reopening),"A fletcher can use the workstation repeatedly");
            check(!GameplayBlocksLedger.canReconcileChange(id,"minecraft:stone",reopening)&&
                    !GameplayBlocksLedger.canReconcileChange("minecraft:stone",id,reopening),"No implicit fletching table swaps");
        }
    }
    private static void smithingOwnershipTests(Path root)throws Exception{
        String id="minecraft:smithing_table";
        check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.blockIds().contains(id)&&
                GameplayBlocksPalette.supportsState(id)&&!GameplayBlocksPalette.requiresBlockEntity(id)&&
                !GameplayBlocksPalette.containerState(id),"The smithing table is a plain block with temporary inputs");
        var save=GameplayWorld.prepare(root.resolve("smithing-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        var pos=new GameplayBlocksLedger.Cell(0,64,0);
        var layout=Map.of(pos,id);
        ledger.persist(1,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Smithing table survives a checkpoint");
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Legacy stone renderer cannot load the smithing table");
        for(boolean reopen:List.of(false,true)){
            check(GameplayBlocksLedger.canReconcileChange(id,id,reopen),"A smithing table can be used repeatedly");
            for(var other:List.of("minecraft:anvil[facing=east]","minecraft:crafting_table","minecraft:stone"))
                check(!GameplayBlocksLedger.canReconcileChange(id,other,reopen)&&!GameplayBlocksLedger.canReconcileChange(other,id,reopen),
                        "No implicit workstation swaps");
        }
        for(var suffix:List.of("[]","[facing=west]","[waterlogged=false]","[has_book=true]")){
            String bad=id+suffix;
            check(!GameplayBlocksPalette.supportsState(bad),"Reject malformed smithing table");
            reject(()->ledger.persist(2,Map.of(pos,bad)),"No malformed state in the ownership ledger");
        }
    }
    private static void stonecutterTests(Path root)throws Exception{
        String id="minecraft:stonecutter";
        check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.blockIds().contains(id),"Can place a stonecutter");
        var states=new TreeMap<GameplayBlocksLedger.Cell,String>();
        for(String face:List.of("north","south","east","west")){
            String state=id+"[facing="+face+"]";
            check(GameplayBlocksPalette.supportsState(state)&&GameplayBlocksPalette.stonecutterState(state)&&
                    !GameplayBlocksPalette.requiresBlockEntity(state)&&!GameplayBlocksPalette.containerState(state),
                    "Stonecutter has no persistent inventory: "+state);
            states.put(new GameplayBlocksLedger.Cell(states.size()/2,64,states.size()%2),state);
        }
        for(var before:states.values())for(boolean reopen:List.of(false,true)){
            for(var after:states.values())check(GameplayBlocksLedger.canReconcileChange(before,after,reopen)==before.equals(after),
                    "Using a stonecutter cannot rotate it");
            check(!GameplayBlocksLedger.canReconcileChange(before,"minecraft:stone",reopen)&&
                    !GameplayBlocksLedger.canReconcileChange("minecraft:stone",before,reopen),"No silent saw replacement");
        }
        var save=GameplayWorld.prepare(root.resolve("saw-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        ledger.persist(1,states);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(states),"Stonecutter facings survive save");
        for(var suffix:List.of("","[facing=up]","[facing=West]","[axis=x]","[facing=south,powered=true]")){
            check(!GameplayBlocksPalette.supportsState(id+suffix),"Malformed cutter state");
            reject(()->ledger.persist(2,Map.of(states.firstKey(),id+suffix)),"Malformed cutter ledger");
        }
    }

    private static void grindstoneOwnershipTests(Path root)throws Exception{
        String id="minecraft:grindstone";
        check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.blockIds().contains(id),"Grindstone is placeable");
        var layout=new TreeMap<GameplayBlocksLedger.Cell,String>();
        for(String face:List.of("floor","wall","ceiling"))for(String facing:List.of("north","south","east","west")){
            String state=id+"[face="+face+",facing="+facing+"]";
            check(GameplayBlocksPalette.supportsState(state)&&GameplayBlocksPalette.grindstoneState(state)&&
                    !GameplayBlocksPalette.requiresBlockEntity(state)&&!GameplayBlocksPalette.containerState(state),
                    "Grindstone materializes no saved inventory: "+state);
            layout.put(new GameplayBlocksLedger.Cell(layout.size()/4,64,layout.size()%4),state);
        }
        for(var before:layout.values())for(boolean reopen:List.of(false,true)){
            for(var after:layout.values())check(GameplayBlocksLedger.canReconcileChange(before,after,reopen)==before.equals(after),
                    "Using a grindstone cannot change its mounting face or orientation");
            check(!GameplayBlocksLedger.canReconcileChange(before,"minecraft:stone",reopen)&&
                  !GameplayBlocksLedger.canReconcileChange("minecraft:stone",before,reopen),"No silent grindstone replacement");
        }
        var save=GameplayWorld.prepare(root.resolve("grindstone-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,SURFACE,true);
        ledger.persist(1,layout);
        check(layout.size()==12&&new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),
                "All grindstone placements survive a checkpoint");
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Legacy stone renderer cannot adopt a grindstone");
        for(var suffix:List.of("","[face=wall]","[face=floor,facing=up]","[facing=north,face=ceiling]",
                "[face=side,facing=west]","[face=floor,facing=east,powered=false]","[face=wall,facing=SOUTH]")){
            String malformed=id+suffix;
            check(!GameplayBlocksPalette.grindstoneState(malformed)&&!GameplayBlocksPalette.supportsState(malformed),"Reject malformed grindstone");
            reject(()->ledger.persist(2,Map.of(layout.firstKey(),malformed)),"Cannot persist malformed grindstone");
        }
    }
    private static void anvilOwnershipTests(Path root)throws Exception{
        for(int limit:new int[]{64,256,4096}){
            check(GameplayBlocks.hasBuildingRoom(limit,limit-1,0,false),"A free final slot admits an anvil");
            check(!GameplayBlocks.hasBuildingRoom(limit,limit-1,0,true),"A pending placement reserves the final slot");
            check(!GameplayBlocks.hasBuildingRoom(limit,limit-1,1,false),"A resumed anvil reserves a slot");
            check(GameplayBlocks.hasBuildingRoom(limit,limit-3,1,true)&&!GameplayBlocks.hasBuildingRoom(limit,limit-2,1,true),
                    "Only a spare slot can resume a second saved anvil");
        }
        for(double ground:new double[]{56,63.001,63.499,63.5,63.667,63.999999,64,64.001,64.5,79.99999}){
            int y=GameplayBlocksLedger.surfaceBaseY(ground);
            check(Math.abs(y-ground)<=.5,"Anvil uses the nearest grid cell even just below a full block");
        }
        check(GameplayBlocksLedger.surfaceBaseY(63.689)==64&&GameplayBlocksLedger.surfaceBaseY(63.499)==63
                &&GameplayBlocksLedger.surfaceBaseY(-.311)==0&&GameplayBlocksLedger.surfaceBaseY(-.501)==-1,
                "Full-height ground placement keeps the usable face above the sampled slope, including below zero");
        reject(()->GameplayBlocksLedger.surfaceBaseY(Double.NaN),"No placement on unknown terrain");
        var ids=List.of("minecraft:anvil","minecraft:chipped_anvil","minecraft:damaged_anvil");
        var layout=new HashMap<GameplayBlocksLedger.Cell,String>();
        for(var id:ids){
            check(GameplayBlocksPalette.supportsBlock(id)&&GameplayBlocksPalette.blockIds().contains(id)&&
                    !GameplayBlocksPalette.supportsState(id),"Anvil item requires an oriented world state");
            for(var facing:List.of("north","east","south","west")){
                String state=id+"[facing="+facing+"]";
                check(GameplayBlocksPalette.supportsState(state)&&GameplayBlocksPalette.anvilState(state)&&
                        !GameplayBlocksPalette.requiresBlockEntity(state)&&!GameplayBlocksPalette.containerState(state),
                        "Anvil keeps no persistent inventory: "+state);
                layout.put(new GameplayBlocksLedger.Cell(ids.indexOf(id),64,layout.size()%4),state);
            }
        }
        for(var before:layout.values()){
            String expected=before.startsWith("minecraft:anvil[")?before.replace(":anvil[",":chipped_anvil["):
                    before.startsWith("minecraft:chipped_anvil[")?before.replace(":chipped_anvil[",":damaged_anvil["):"minecraft:air";
            check(GameplayBlocksPalette.anvilWear(before,"minecraft:air")==expected.equals("minecraft:air"),
                    "Only a damaged anvil finally breaks from use");
            for(var after:layout.values()){
                check(GameplayBlocksPalette.anvilWear(before,after)==after.equals(expected),"Wear advances one stage without rotating");
                for(boolean reopening:List.of(false,true))
                    check(GameplayBlocksLedger.canReconcileChange(before,after,reopening)==(after.equals(before)||after.equals(expected)),
                            "No reversal, rotation or skipped wear on live observation or reopen");
            }
        }
        String intact="minecraft:anvil[facing=north]",barrel="minecraft:barrel[facing=north,open=false]";
        for(boolean reopening:List.of(false,true)){
            for(var other:List.of(barrel,"minecraft:enchanting_table","minecraft:stone","minecraft:furnace[facing=north,lit=true]"))
                check(!GameplayBlocksLedger.canReconcileChange(intact,other,reopening)&&!GameplayBlocksLedger.canReconcileChange(other,intact,reopening),
                        "Anvil wear never replaces unrelated ownership");
            check(GameplayBlocksLedger.canReconcileChange(barrel,barrel.replace("false","true"),reopening),"Viewer toggles still reconcile");
        }
        check(!GameplayBlocksPalette.anvilState(null)&&!GameplayBlocksPalette.anvilWear(null,intact)&&
                !GameplayBlocksPalette.anvilWear(intact,null),"Missing state never counts as wear");
        var save=GameplayWorld.prepare(root.resolve("anvil-instance/saves"),root);
        new GameplayBlocksLedger(save,SURFACE,true).persist(1,layout);
        var reopened=new GameplayBlocksLedger(save,SURFACE,true);
        check(layout.size()==12&&reopened.initialStates.equals(layout),"Every anvil damage stage and facing survives a checkpoint");
        reject(()->new GameplayBlocksLedger(save,SURFACE),"Legacy stone renderer cannot adopt an anvil");
        var cell=new GameplayBlocksLedger.Cell(0,64,0);
        for(var malformed:List.of("minecraft:anvil[facing=up]","minecraft:damaged_anvil[facing=down]","minecraft:anvil[facing=NORTH]",
                "minecraft:chipped_anvil[facing=west,lit=true]","minecraft:anvil[facing=west,facing=east]",
                "minecraft:broken_anvil[facing=south]","other:anvil[facing=north]","minecraft:anvil[]")){
            check(!GameplayBlocksPalette.anvilState(malformed)&&!GameplayBlocksPalette.supportsState(malformed),"Reject malformed anvil: "+malformed);
            reject(()->reopened.persist(2,Map.of(cell,malformed)),"Checkpoint rejects malformed anvil");
        }
        layout.put(cell,"minecraft:chipped_anvil[facing=north]");reopened.persist(2,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Wear updates exactly one cell");
        layout.put(cell,"minecraft:damaged_anvil[facing=north]");reopened.persist(3,layout);
        layout.remove(cell);reopened.persist(4,layout);
        check(new GameplayBlocksLedger(save,SURFACE,true).initialStates.equals(layout),"Broken anvil releases its cell and leaves neighbors untouched");
    }
    private static void terrainLedgerTests(Path root)throws Exception{
        var seed=GameplayTerrain.initial(tile(0));var grown=seed.admit(1,0,tile(1));
        var cell=new GameplayBlocksLedger.Cell(7,64,0);
        check(!GameplayBlocksLedger.allowed(seed,cell)&&GameplayBlocksLedger.allowed(grown,cell),"Block permission opens only on actually admitted terrain");
        check(!GameplayBlocksLedger.allowed(grown,new GameplayBlocksLedger.Cell(7,64,7)),"An unadmitted corner remains closed for blocks");
        check(!GameplayBlocksLedger.allowed(grown,new GameplayBlocksLedger.Cell(12,64,0)),"New outer terrain frontier remains closed for blocks");
        var save=GameplayWorld.prepare(root.resolve("expanded-instance/saves"),root);var ledger=new GameplayBlocksLedger(save,seed);
        reject(()->ledger.persist(1,Set.of(cell)),"Old ledger surface cannot claim expanded blocks");
        ledger.surface=grown;ledger.persist(1,Set.of(cell));
        check(new GameplayBlocksLedger(save,grown).initial.equals(Set.of(cell)),"Expanded block ownership reopens with admitted saved coverage");
        reject(()->new GameplayBlocksLedger(save,seed),"Missing saved tile cannot silently adopt expanded block ownership");
        var reopened=new GameplayBlocksLedger(save,grown);reopened.persist(2,Set.of());
        check(new GameplayBlocksLedger(save,grown).initial.isEmpty(),"Removing expanded-terrain block persists normally");
    }
    private static void exploreBuildTests(Path root)throws Exception{
        var seed=GameplayTerrain.initial(tile(0));
        var save=GameplayWorld.prepare(root.resolve("tower-instance/saves"),root);
        var ledger=new GameplayBlocksLedger(save,seed,true);
        check(ledger.capacity==4096&&ledger.maxBytes==1048576&&new GameplayBlocksLedger(save,seed).capacity==64,
            "Only Explore with real world blocks has the larger budget");
        var layout=new TreeMap<GameplayBlocksLedger.Cell,String>();
        var state="minecraft:redstone_wire[east=side,north=side,power=15,south=side,west=side]";
        for(int i=0;i<4096;i++)layout.put(new GameplayBlocksLedger.Cell(i%8-4,64+i/64,i/8%8-4),state);
        ledger.persist(1,layout);
        check(Files.size(ledger.path)<ledger.maxBytes&&new GameplayBlocksLedger(save,seed,true).initialStates.equals(layout),
                "All four thousand ninety-six long state names reopen");
        var index=new GameplayBuildIndex(layout);
        check(index.chunks.size()==4&&index.chunks.stream().allMatch(c->c.entries().size()==1024&&c.near(0,0,16)&&!c.near(34,0,16))&&
                index.column(-4,-4).size()==64&&index.column(0,3).size()==64&&index.column(0,4).isEmpty(),
                "Tower partitions by loaded chunk and footprint without losing negative cells");
        var edge=new GameplayBuildIndex.Chunk(-1,-1,List.of());
        check(edge.near(15.5,15.5,16)&&!edge.near(15.501,15.5,16)&&edge.near(-31.5,-31.5,16)&&!edge.near(-31.5,-31.501,16),
                "Chunk rejection preserves every boundary camera cell");
        layout.put(new GameplayBlocksLedger.Cell(0,128,0),state);
        reject(()->ledger.persist(2,layout),"Reject a 4097th placement and preserve the last checkpoint");
        layout.clear();
        check(index.states.size()==4096&&new GameplayBlocksLedger(save,seed,true).initialStates.equals(index.states),
                "Clearing mutable input cannot alter a published build or the saved tower");
        var camera=new GameplayCameraCollision();
        var cubes=new HashMap<BlockPos,net.minecraft.util.shape.VoxelShape>();
        for(var c:index.states.keySet())cubes.put(c.pos(),VoxelShapes.fullCube());
        var full=camera.capture(cubes,0,0);
        check(full.complete()&&full.boxes().length()==512*24,"4096 Explore cubes fit in the existing 512-box packet budget");
        check(!camera.capture(cubes).complete(),"Fixed camera diagnostic keeps the 256-block bound");
        var small=VoxelShapes.cuboid(.25,0,.25,.75,.5,.75);
        cubes.replaceAll((p,v)->small);
        var overflow=camera.capture(cubes,0,0);
        check(!overflow.complete()&&overflow.boxes().isEmpty()&&camera.capture(cubes,0,0)==overflow,
                "Unmergeable geometry never exposes a partial set or churns generations");
        cubes.keySet().removeIf(p->p.getY()>=72);
        check(camera.capture(cubes,0,0).complete(),"Leaving the dense region restores third-person collision");
        Files.writeString(ledger.path," ".repeat(ledger.maxBytes+1));
        reject(()->new GameplayBlocksLedger(save,seed,true),"Oversized Explore ledger rejected");
    }
    private static GroundPatch tile(int tx)throws IOException{
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("run",String.format("%032x",tx+1));j.addProperty("grid_size",9);j.addProperty("spacing",1);j.addProperty("walking_area","wide");
        var center=new JsonObject();center.addProperty("x",120+8*tx);center.addProperty("y",2040);center.addProperty("z",56);j.add("center",center);
        var provenance=new JsonObject();provenance.addProperty("kind","standalone_fixture");j.add("provenance",provenance);var points=new JsonArray();
        for(int row=0;row<9;row++)for(int col=0;col<9;col++){var p=new JsonObject();p.addProperty("index",row*9+col+1);p.addProperty("x",120+8*tx+col-4);p.addProperty("y",2040+row-4);p.addProperty("z",56);p.addProperty("nx",0);p.addProperty("ny",0);p.addProperty("nz",1);points.add(p);}j.add("points",points);
        return GroundPatch.parse(j.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),true);
    }
    private static JsonObject aimJson(HudInputProtocol.Identity id,GameplayWorld save,long utc){
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_aim_v1");j.addProperty("run",id.run());j.addProperty("world_id",save.id().toString());
        j.addProperty("patch_run",SURFACE.run());j.addProperty("patch_sha256",SURFACE.sha256());j.addProperty("target_pid",id.targetPid());j.addProperty("target_start_filetime",Long.toUnsignedString(id.targetStart()));
        j.addProperty("seq",1);j.addProperty("utc_ms",utc);j.add("origin",JsonParser.parseString("{\"x\":102.5,\"y\":199.5,\"z\":51.62}"));
        j.add("direction",JsonParser.parseString("{\"x\":1,\"y\":0,\"z\":0}"));j.addProperty("range",4.5);j.addProperty("known",true);j.addProperty("distance",-1);j.addProperty("terrain_hit",false);return j;
    }
    private static void aimTests(Path root,GameplayWorld save)throws Exception{
        long now=System.currentTimeMillis();var id=new HudInputProtocol.Identity("b".repeat(32),12,345,34,678,now+60_000);
        var valid=aimJson(id,save,now);String world=save.id().toString();
        GameplayAimReader.parse(valid.toString(),id,world,SURFACE,now);checks++;
        var view=valid.deepCopy();view.addProperty("schema",2);view.addProperty("kind","minecome_gameplay_aim_v2");
        view.add("up",JsonParser.parseString("{\"x\":0,\"y\":0,\"z\":1}"));view.addProperty("vertical_fov",1.2);
        check(GameplayAimReader.parse(view.toString(),id,world,SURFACE,now).get("schema").getAsInt()==2,"World-block aim v2 accepts exact orthogonal camera/FOV");
        for(double bad:List.of(0.0,.05,Math.PI,4.0)){
            var changed=view.deepCopy();changed.addProperty("vertical_fov",bad);reject(()->GameplayAimReader.parse(changed.toString(),id,world,SURFACE,now),"Invalid vertical FOV rejected");
        }
        var missingUp=view.deepCopy();missingUp.remove("up");reject(()->GameplayAimReader.parse(missingUp.toString(),id,world,SURFACE,now),"World camera cannot omit up basis");
        var nonunitUp=view.deepCopy();nonunitUp.getAsJsonObject("up").addProperty("z",2);reject(()->GameplayAimReader.parse(nonunitUp.toString(),id,world,SURFACE,now),"Nonunit up rejected");
        var parallelUp=view.deepCopy();parallelUp.add("up",view.get("direction").deepCopy());reject(()->GameplayAimReader.parse(parallelUp.toString(),id,world,SURFACE,now),"Parallel camera basis rejected");
        var textFov=view.deepCopy();textFov.addProperty("vertical_fov","1.2");reject(()->GameplayAimReader.parse(textFov.toString(),id,world,SURFACE,now),"String camera FOV rejected");
        for(String key:List.of("kind","run","world_id","patch_run","patch_sha256","target_start_filetime")){
            var j=valid.deepCopy();j.addProperty(key,"foreign");reject(()->GameplayAimReader.parse(j.toString(),id,world,SURFACE,now),"Foreign aim identity rejected: "+key);
        }
        var pid=valid.deepCopy();pid.addProperty("target_pid",35);reject(()->GameplayAimReader.parse(pid.toString(),id,world,SURFACE,now),"Foreign native process rejected");
        var fraction=valid.deepCopy();fraction.addProperty("seq",1.5);reject(()->GameplayAimReader.parse(fraction.toString(),id,world,SURFACE,now),"Fractional sequence rejected");
        var vector=valid.deepCopy();vector.getAsJsonObject("direction").addProperty("x",2);reject(()->GameplayAimReader.parse(vector.toString(),id,world,SURFACE,now),"Nonunit native direction rejected");
        String duplicate=valid.toString().replaceFirst("\\{","{\"seq\":1,");
        reject(()->GameplayAimReader.parse(duplicate,id,world,SURFACE,now),"Duplicate aim keys rejected");
        String duplicateVector=valid.toString().replace("\"direction\":{","\"direction\":{\"x\":1,");
        reject(()->GameplayAimReader.parse(duplicateVector,id,world,SURFACE,now),"Duplicate vector keys rejected");
        var unknown=valid.deepCopy();unknown.addProperty("known",false);unknown.addProperty("terrain_hit",true);unknown.addProperty("distance",2);
        reject(()->GameplayAimReader.parse(unknown.toString(),id,world,SURFACE,now),"Terrain hit requires known native ray");
        var unknownHit=valid.deepCopy();unknownHit.addProperty("known",false);unknownHit.addProperty("distance",2);
        reject(()->GameplayAimReader.parse(unknownHit.toString(),id,world,SURFACE,now),"Unknown native ray cannot claim a measured hit distance");
        var clearTerrain=valid.deepCopy();clearTerrain.addProperty("terrain_hit",true);
        reject(()->GameplayAimReader.parse(clearTerrain.toString(),id,world,SURFACE,now),"Clear ray cannot classify a terrain hit");
        var future=valid.deepCopy();future.addProperty("utc_ms",now+51);
        reject(()->GameplayAimReader.parse(future.toString(),id,world,SURFACE,now),"Future source timestamp rejected");
        var nonBoolean=valid.deepCopy();nonBoolean.addProperty("known","true");
        reject(()->GameplayAimReader.parse(nonBoolean.toString(),id,world,SURFACE,now),"Native result flag requires boolean");

        Path directory=Files.createDirectories(root.resolve("runtime/evidence/aim-reader"));Path file=directory.resolve("gameplay-aim.json");
        var fresh=aimJson(id,save,System.currentTimeMillis());write(file,fresh);
        try(var reader=new GameplayAimReader(directory,id,SURFACE,world)){
            long deadline=System.nanoTime()+2_000_000_000L;GameplayBlocks.Aim sample;
            while((sample=reader.current())==null&&reader.failure()==null&&System.nanoTime()<deadline)Thread.sleep(2);
            check(sample!=null&&reader.failure()==null,"Reader publishes exact native sample");
            check(sample.origin().squaredDistanceTo(new net.minecraft.util.math.Vec3d(2.5,65.62,.5))<1e-15,"Native origin maps into persistent Minecraft coordinates");
            check(sample.direction().squaredDistanceTo(new net.minecraft.util.math.Vec3d(1,0,0))<1e-15,"Native direction maps without an eye-height guess");
            check(sample.fresh(sample.capturedUtcMs()+300,sample.observedAtNanos()+300_000_000L),"Exact freshness boundary accepted");
            check(!sample.fresh(sample.capturedUtcMs()+301,sample.observedAtNanos()+10_000_000L),"Old source time expires even with a new read");
            check(!sample.fresh(sample.capturedUtcMs(),sample.observedAtNanos()+300_000_001L),"Old local observation expires independently");
            check(!sample.fresh(sample.capturedUtcMs()-51,sample.observedAtNanos()),"Future source sample not accepted");
            Thread.sleep(320);check(reader.current()==null&&reader.failure()==null,"Repeated unchanged file cannot refresh source freshness");
            var stale=aimJson(id,save,fresh.get("utc_ms").getAsLong());stale.addProperty("seq",2);GameplayBlocksFiles.atomic(file,stale.toString(),4096);
            Thread.sleep(30);check(reader.current()==null&&reader.failure()==null,"A new sequence cannot revive an old source observation");
            var next=aimJson(id,save,System.currentTimeMillis());next.addProperty("seq",3);GameplayBlocksFiles.atomic(file,next.toString(),4096);
            deadline=System.nanoTime()+1_000_000_000L;while(reader.current()==null&&reader.failure()==null&&System.nanoTime()<deadline)Thread.sleep(2);
            check(reader.current()!=null&&reader.failure()==null,"Fresh replacement restores availability");
            var repeated=aimJson(id,save,System.currentTimeMillis());repeated.addProperty("seq",3);repeated.addProperty("range",4);GameplayBlocksFiles.atomic(file,repeated.toString(),4096);
            deadline=System.nanoTime()+1_000_000_000L;while(reader.failure()==null&&System.nanoTime()<deadline)Thread.sleep(2);
            check(reader.failure()!=null&&reader.current()==null,"Mutated same-sequence snapshot fails closed without reusing its previous sample");
        }
        Path closingDirectory=Files.createDirectories(root.resolve("runtime/evidence/aim-closing"));
        write(closingDirectory.resolve("gameplay-aim.json"),aimJson(id,save,System.currentTimeMillis()));
        var closing=new GameplayAimReader(closingDirectory,id,SURFACE,world);closing.close();
        Thread.sleep(20);check(closing.current()==null,"Closing never exposes a concurrently finishing read");

        Path viewDirectory=Files.createDirectories(root.resolve("runtime/evidence/world-camera-reader"));
        view.addProperty("utc_ms",System.currentTimeMillis());write(viewDirectory.resolve("gameplay-aim.json"),view);
        try(var reader=new GameplayAimReader(viewDirectory,id,SURFACE,world,true)){
            long deadline=System.nanoTime()+1_000_000_000L;while(reader.worldSample()==null&&reader.failure()==null&&System.nanoTime()<deadline)Thread.sleep(2);
            var sample=reader.worldSample();check(sample!=null&&sample.aim().equals(reader.current())&&reader.failure()==null,"World-block reader publishes matching aim and camera");var camera=sample.view();
            check(sample.schema()==2&&sample.perspective()==0,"Legacy camera retains first person without claiming perspective acknowledgment");
            check(camera.origin().squaredDistanceTo(new net.minecraft.util.math.Vec3d(2.5,65.62,.5))<1e-15,"World camera origin uses native coordinate transform");
            check(camera.forward().squaredDistanceTo(new net.minecraft.util.math.Vec3d(1,0,0))<1e-15&&camera.up().squaredDistanceTo(new net.minecraft.util.math.Vec3d(0,1,0))<1e-15,"World camera basis uses same transform as aiming");
            check(Math.abs(camera.verticalFovRadians()-1.2)<1e-12,"World camera retains actual vertical FOV");
            Thread.sleep(320);check(reader.worldSample()==null&&reader.current()==null&&reader.failure()==null,"Expired camera cannot keep world blocks rendered at a stale view");
        }
        Path legacyView=Files.createDirectories(root.resolve("runtime/evidence/world-camera-legacy"));
        write(legacyView.resolve("gameplay-aim.json"),aimJson(id,save,System.currentTimeMillis()));
        try(var reader=new GameplayAimReader(legacyView,id,SURFACE,world,true)){
            long deadline=System.nanoTime()+1_000_000_000L;while(reader.failure()==null&&System.nanoTime()<deadline)Thread.sleep(2);
            check(reader.failure()!=null&&reader.worldSample()==null,"World renderer rejects legacy aim without camera/FOV instead of guessing");
        }
        perspectiveAimTests(root,save,id,view);
    }
    private static JsonObject perspectiveAim(JsonObject view,int mode){
        var j=view.deepCopy();j.addProperty("schema",3);j.addProperty("kind","minecome_gameplay_aim_v3");j.addProperty("perspective",mode);
        j.add("camera_origin",j.get("origin").deepCopy());j.add("camera_direction",j.get("direction").deepCopy());j.add("camera_up",j.remove("up"));
        if(mode!=0)j.getAsJsonObject("camera_origin").addProperty("x",mode==1?100:105);
        if(mode==2){j.getAsJsonObject("camera_direction").addProperty("x",-1);j.getAsJsonObject("direction").addProperty("x",-1);}
        return j;
    }
    private static void perspectiveAimTests(Path root,GameplayWorld save,HudInputProtocol.Identity id,JsonObject view)throws Exception{
        String world=save.id().toString();long now=System.currentTimeMillis();
        for(int mode=0;mode<3;mode++){
            var j=perspectiveAim(view,mode);j.addProperty("utc_ms",now);
            check(GameplayAimReader.parse(j.toString(),id,world,SURFACE,now).get("perspective").getAsInt()==mode,"First/back/front acknowledged camera accepted");
            var expected=new net.minecraft.client.option.Perspective[]{net.minecraft.client.option.Perspective.FIRST_PERSON,net.minecraft.client.option.Perspective.THIRD_PERSON_BACK,net.minecraft.client.option.Perspective.THIRD_PERSON_FRONT};
            check(dev.minecome.hud.GameplayPerspective.acknowledged(mode)==expected[mode],"Acknowledged wire mode selects the exact vanilla perspective");
            if(mode!=0){j.add("camera_origin",j.get("origin").deepCopy());GameplayAimReader.parse(j.toString(),id,world,SURFACE,now);checks++;}
        }
        var valid=perspectiveAim(view,1);valid.addProperty("utc_ms",now);
        // Crosshair target parallax may make the interaction ray differ from the
        // view direction. Neither direction may overwrite the other on import.
        valid.add("direction",JsonParser.parseString("{\"x\":0.8,\"y\":0.6,\"z\":0}"));
        GameplayAimReader.parse(valid.toString(),id,world,SURFACE,now);checks++;
        for(String field:List.of("camera_origin","camera_direction","camera_up","perspective")){
            var j=valid.deepCopy();j.remove(field);reject(()->GameplayAimReader.parse(j.toString(),id,world,SURFACE,now),"Schema3 requires separate camera field: "+field);
        }
        var legacyUp=valid.deepCopy();legacyUp.add("up",legacyUp.get("camera_up").deepCopy());reject(()->GameplayAimReader.parse(legacyUp.toString(),id,world,SURFACE,now),"Schema3 does not admit ambiguous legacy up field");
        for(double mode:List.of(-1.,3.,1.5)){
            var j=valid.deepCopy();j.addProperty("perspective",mode);reject(()->GameplayAimReader.parse(j.toString(),id,world,SURFACE,now),"Unknown/fractional acknowledged perspective rejected");
        }
        var textMode=valid.deepCopy();textMode.addProperty("perspective","1");reject(()->GameplayAimReader.parse(textMode.toString(),id,world,SURFACE,now),"Perspective requires integer wire type");
        var boundary=valid.deepCopy();boundary.getAsJsonObject("camera_origin").addProperty("x",98.5);GameplayAimReader.parse(boundary.toString(),id,world,SURFACE,now);checks++;
        boundary.getAsJsonObject("camera_origin").addProperty("x",98.4999);reject(()->GameplayAimReader.parse(boundary.toString(),id,world,SURFACE,now),"Camera outside four metre eye bound rejected");
        var first=perspectiveAim(view,0);first.addProperty("utc_ms",now);first.getAsJsonObject("camera_origin").addProperty("x",102.61);
        reject(()->GameplayAimReader.parse(first.toString(),id,world,SURFACE,now),"First person cannot hide a displaced third-person camera");
        var wrongFirst=perspectiveAim(view,0);wrongFirst.addProperty("utc_ms",now);wrongFirst.getAsJsonObject("camera_direction").addProperty("x",-1);
        reject(()->GameplayAimReader.parse(wrongFirst.toString(),id,world,SURFACE,now),"First person camera must agree with eye direction");
        for(String field:List.of("camera_direction","camera_up")){
            var j=valid.deepCopy();j.getAsJsonObject(field).addProperty(field.equals("camera_up")?"z":"x",2);reject(()->GameplayAimReader.parse(j.toString(),id,world,SURFACE,now),"Camera basis remains unit: "+field);
        }
        var parallel=valid.deepCopy();parallel.add("camera_up",parallel.get("camera_direction").deepCopy());reject(()->GameplayAimReader.parse(parallel.toString(),id,world,SURFACE,now),"Separate camera basis must remain orthogonal");
        var huge=valid.deepCopy();huge.getAsJsonObject("camera_origin").addProperty("z",new java.math.BigDecimal("1e999"));reject(()->GameplayAimReader.parse(huge.toString(),id,world,SURFACE,now),"Nonfinite camera values rejected");
        String duplicate=valid.toString().replace("\"camera_origin\":{","\"camera_origin\":{\"x\":100,");reject(()->GameplayAimReader.parse(duplicate,id,world,SURFACE,now),"Separate camera duplicate vector keys rejected");
        var wall=valid.deepCopy();wall.addProperty("distance",2);wall.addProperty("known",true);wall.addProperty("terrain_hit",false);
        wall.add("wall_normal",JsonParser.parseString("{\"x\":0,\"y\":-1,\"z\":0}"));
        GameplayAimReader.parse(wall.toString(),id,world,SURFACE,now);checks++;
        var old=view.deepCopy();old.add("wall_normal",wall.get("wall_normal"));
        reject(()->GameplayAimReader.parse(old.toString(),id,world,SURFACE,now),"Wall metadata requires the eye-aware camera");
        for(String bad:List.of("null","[]","{}","{\"x\":0,\"y\":1,\"z\":0}","{\"x\":0,\"y\":-2,\"z\":0}",
                "{\"x\":0,\"y\":-1,\"z\":0,\"actor\":1}","{\"x\":0,\"y\":-0.8,\"z\":0.6}")){
            var invalid=wall.deepCopy();invalid.add("wall_normal",JsonParser.parseString(bad));
            reject(()->GameplayAimReader.parse(invalid.toString(),id,world,SURFACE,now),"Invalid static contact "+bad);
        }
        var ground=wall.deepCopy();ground.addProperty("terrain_hit",true);
        reject(()->GameplayAimReader.parse(ground.toString(),id,world,SURFACE,now),"Ambiguous terrain and wall");
        Path directory=Files.createDirectories(root.resolve("runtime/evidence/perspective-camera-reader"));var file=directory.resolve("gameplay-aim.json");
        wall.addProperty("utc_ms",System.currentTimeMillis());write(file,wall);
        try(var reader=new GameplayAimReader(directory,id,SURFACE,world,true)){
            long deadline=System.nanoTime()+1_000_000_000L;while(reader.worldSample()==null&&reader.failure()==null&&System.nanoTime()<deadline)Thread.sleep(2);
            var sample=reader.worldSample();check(sample!=null&&reader.failure()==null&&sample.perspective()==1&&sample.schema()==3,"Reader imports acknowledged third-back perspective");
            check(sample.aim().equals(reader.current())&&sample.aim().origin().squaredDistanceTo(new net.minecraft.util.math.Vec3d(2.5,65.62,.5))<1e-15,"Interaction origin retains player eye rather than displaced camera");
            check(sample.view().origin().squaredDistanceTo(new net.minecraft.util.math.Vec3d(0,65.62,.5))<1e-15,"Render camera imports distinct displaced origin");
            check(sample.aim().wallNormal().equals(new Vec3d(0,0,1)),"KCD south normal maps to positive Minecraft Z");
            check(sample.aim().cameraOrigin().equals(sample.view().origin()),"Controller visibility and renderer retain the same admitted displaced camera");
            check(sample.aim().direction().squaredDistanceTo(new net.minecraft.util.math.Vec3d(.8,0,-.6))<1e-15&&sample.view().forward().squaredDistanceTo(new net.minecraft.util.math.Vec3d(1,0,0))<1e-15,"Eye ray and render ray retain their distinct mapped directions");
            var front=perspectiveAim(view,2);front.addProperty("seq",2);front.addProperty("utc_ms",System.currentTimeMillis());GameplayBlocksFiles.atomic(file,front.toString(),4096);
            deadline=System.nanoTime()+1_000_000_000L;while((sample=reader.worldSample())!=null&&sample.perspective()!=2&&reader.failure()==null&&System.nanoTime()<deadline)Thread.sleep(2);
            check(sample!=null&&sample.aim().wallNormal()==null&&sample.perspective()==2&&sample.view().origin().x==5&&sample.aim().origin().x==2.5&&sample.view().forward().x==-1,"Mode/camera/interaction publish atomically during front transition");
            Thread.sleep(320);check(reader.worldSample()==null&&reader.current()==null&&reader.failure()==null,"Perspective camera obeys unchanged dual freshness deadlines");
            front.addProperty("utc_ms",System.currentTimeMillis());GameplayBlocksFiles.atomic(file,front.toString(),4096);
            deadline=System.nanoTime()+1_000_000_000L;while(reader.failure()==null&&System.nanoTime()<deadline)Thread.sleep(2);
            check(reader.failure()!=null&&reader.current()==null&&reader.worldSample()==null,"Same-sequence perspective replay invalidates all published view/aim state");
        }
    }
}

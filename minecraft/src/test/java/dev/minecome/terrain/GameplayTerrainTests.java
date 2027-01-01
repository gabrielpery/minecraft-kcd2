package dev.minecome.terrain;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayWorld;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Additive geometry, hole/frontier coverage, and save/reopen invariants; no game process. */
public final class GameplayTerrainTests {
    private static int checks;
    private interface Action{void run()throws Exception;}
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void reject(Action action,String message)throws Exception{try{action.run();throw new AssertionError(message);}catch(IOException|IllegalArgumentException expected){checks++;}}
    public static void main(String[] args)throws Exception{
        String baseRaw=patch(0,0).toString();GroundPatch base=parse(baseRaw);var initial=GameplayTerrain.initial(base);
        check(initial.generation()==0&&initial.tileCount()==1&&initial.base()==base,"Initial capture identity retained");
        check(initial.cells().equals(base.cells())&&initial.slabs().equals(base.slabs()),"Base geometry retained byte-for-value");
        check(initial.run().equals(base.run())&&initial.sha256().equals(base.sha256()),"Protocol identity remains base");
        check(initial.containsFeet(3.5,0,.3)&&!initial.containsFeet(3.8,0,.3),"Uncaptured frontier remains closed");
        var cliff=patch(1,0);
        for(var value:cliff.getAsJsonArray("points")){
            var q=value.getAsJsonObject();
            int col=(q.get("index").getAsInt()-1)%9;
            q.addProperty("z",56+(col==0?0:col==1?2.81:10.81));
            q.addProperty("nx",Math.sqrt(.99));q.addProperty("ny",0);q.addProperty("nz",.1);
        }
        var steep=GroundPatch.explorationTile(cliff.toString().getBytes(StandardCharsets.UTF_8));
        check(steep.slabs().get(0).maxY()-steep.slabs().get(0).minY()==8,"Steep sampled terrain retains vertical cover");
        reject(()->parse(cliff.toString()),"Steep base capture remains invalid");
        var low=patch(1,0);
        for(var value:low.getAsJsonArray("points")){
            var point=value.getAsJsonObject();
            point.addProperty("z",point.get("index").getAsInt()==1?-56:-64);
        }
        var floor=GroundPatch.explorationTile(low.toString().getBytes(StandardCharsets.UTF_8));
        check(floor.slabs().get(1).maxY()==-56&&floor.cells().stream().allMatch(c->c.y()>=-60),
                "At the lowest legal top, a tall neighbor must not reach the underlying flat-world layers");
        cliff.getAsJsonArray("points").get(2).getAsJsonObject().addProperty("z",67);
        reject(()->GroundPatch.explorationTile(cliff.toString().getBytes(StandardCharsets.UTF_8)),"Over-limit cliff refused");
        var flying=new GameplayBoundary.Motion(0,80,0,.96,0,0,false);
        var swept=new GameplayBoundary(initial,true);
        check(swept.allowsFlight(flying,1,0,0,-90,.05,true)&&!new GameplayBoundary(initial).allowsFlight(flying,1,0,0,-90,.05,true),"Swept controls can keep moving while the next page streams");
        check(!swept.allowsFlight(new GameplayBoundary.Motion(2,80,0,.96,0,0,false),1,0,0,-90,.05,true),"Even swept controls reserve a margin near unresolved terrain");
        String eastRaw=patch(1,0).toString();var east=initial.admit(1,0,parse(eastRaw));
        var local=east.tiles().get(1).patch();var eastSource=parse(eastRaw);
        check(local.slabs().equals(eastSource.slabs())&&local.cells().equals(eastSource.cells())&&local.points().equals(eastSource.points())&&
            local.groundForFeet(.5,-1.5,.3)==eastSource.groundForFeet(.5,-1.5,.3),"Page-local patch geometry stays in source coordinates");
        check(east.generation()==1&&east.hasTile(1,0)&&east.isSuccessorOf(initial),"One adjacent tile admitted");
        check(east.cells().subList(0,initial.cells().size()).equals(initial.cells())&&east.slabs().subList(0,initial.slabs().size()).equals(initial.slabs()),"Admission never recomputes old collision");
        check(east.containsFeet(4,0,.3)&&east.containsFeet(11.69,0,.31)&&!east.containsFeet(11.71,0,.31),"Former seam opens and new boundary brakes");
        check(east.run().equals(initial.run())&&east.sha256().equals(initial.sha256())&&!east.digest().equals(initial.digest()),"Coverage digest changes without rebasing wire identity");
        check(Math.abs(east.heightAt(8,.5)-(64+.01*8.5-.02*.5))<1e-12,"East terrain height stays on original Minecraft anchor");
        // A real saved position after gliding along the refused north tile.
        // The east and northeast tiles were both admitted, leaving one missing corner.
        var northeast=east.admit(1,-1,parse(patch(1,-1).toString()));
        // A handoff appends cells. A permit may still use the immutable
        // predecessor while the new tile is being installed or saved.
        var origin=new GameplayBoundary.Motion(3.4,64,0,0,0,0,true);
        var interior=new GameplayBoundary.Motion(3.6,64,0,.1,0,0,true);
        var crossing=new GameplayBoundary.Motion(3.70,64,0,.1,0,0,true);
        var permit=new GameplayWalkRelay.Permit(4,initial,origin);
        check(permit.covered(east,initial,origin,interior)&&permit.covered(east,east,origin,interior),
              "a remote tile handoff cannot interrupt a covered stride");
        check(!permit.covered(east,initial,origin,crossing)&&!permit.covered(east,east,crossing,interior),
              "the old footprint must cover the whole step, including the previous observation");
        check(!permit.covered(northeast,east,origin,interior)&&!permit.covered(east,northeast,origin,interior)&&
              !permit.covered(initial,east,origin,interior),"expired, reversed or skipped handoffs");
        var other=GameplayTerrain.initial(initial.base());
        check(!permit.covered(east,other,origin,interior)&&!permit.covered(other,other,origin,interior),
              "equal terrain data is not a shared predecessor");
        var incline=patch(0,0);
        for(var point:incline.getAsJsonArray("points")){
            var q=point.getAsJsonObject();
            double rise=Math.max(0,2-Math.abs(q.get("x").getAsDouble()-122))*.31;
            q.addProperty("z",q.get("z").getAsDouble()+rise);
        }
        var hill=GameplayTerrain.initial(parse(incline.toString()));
        var expanded=hill.admit(1,0,parse(eastRaw));
        var baseFeet=new GameplayBoundary.Motion(.6,hill.groundForFeet(.6,0,.3),0,.2,0,0,true);
        var higherFeet=new GameplayBoundary.Motion(.8,hill.groundForFeet(.8,0,.3),0,.2,0,0,true);
        var stride=new GameplayWalkRelay.Permit(10,hill,baseFeet);
        check(stride.publishedRise(11,expanded,hill,higherFeet,.60,null)&&stride.publishedRise(11,expanded,expanded,higherFeet,.60,null),
                "an unrelated append can coincide with a verified 32 cm step");
        check(!stride.publishedRise(11,expanded,east,higherFeet,.60,null)&&!stride.publishedRise(11,east,hill,higherFeet,.60,null)&&
                !stride.publishedRise(11,expanded,hill,higherFeet,.30,null),"unrelated surfaces and excessive steps stay unmarked");
        var gate=new GameplayBoundary(northeast);
        double x0=4.226616521533016,z0=-3.689958525569512;
        var stopped=new GameplayBoundary.Motion(x0,65.39661121926842,z0,0,0,0,false);
        check(northeast.containsFeet(x0,z0,.31)&&!northeast.containsFeet(x0,z0,.33),"Saved footprint is covered up to the refused corner");
        check(gate.allowsFlight(stopped,0,0,0,0,.05,false),"Hovering after glide does not repeatedly lock movement");
        check(gate.allowsFlight(stopped,0,0,-1,0,.05,false),"Descent at the covered edge is possible");
        check(gate.allowsFlight(stopped,1,0,0,0,.05,true),"Sprinting away from the refused corner works");
        check(gate.allows(stopped,1,0,false,0,.13),"Walking away from the refused corner works");
        check(!gate.allowsFlight(stopped,-1,0,0,0,.05,false),"A northward flight still cannot clip the missing corner");
        check(!gate.allows(stopped,-1,0,false,0,.13),"A northward walk still cannot clip the missing corner");
        check(!gate.allowsFlight(new GameplayBoundary.Motion(x0,66,z0,0,0,-.001,false),1,0,0,0,.05,false),"Retreat input cannot bypass existing outward momentum");
        check(!gate.allowsFlight(new GameplayBoundary.Motion(x0,66,-3.691,0,0,0,false),1,0,0,0,.05,false),"Retreat still requires the complete initial footprint");
        check(!gate.allowsFlight(new GameplayBoundary.Motion(x0,66,-3.68,0,0,-.0001,false),0,0,0,0,.05,false),"Even small outward motion keeps the full additional two centimetres of braking reserve");
        var south=east.admit(0,1,parse(patch(0,1).toString()));
        check(south.containsFeet(0,8,.3)&&!south.containsFeet(8,8,.3),"Nonrectangular coverage keeps missing corner closed");
        check(!south.containsFeet(3.9,4.1,.3),"Footprint crossing an uncovered corner is rejected");
        check(south.containsFeet(0,4,.3),"South shared edge opens");
        check(Math.abs(south.heightAt(.5,8)-(64+.01*.5-.02*8.5))<1e-12,"Native negative Y becomes positive Minecraft Z");
        var corner=south.admit(1,1,parse(patch(1,1).toString()));
        check(corner.containsFeet(4,4,.3)&&corner.containsFeet(8,8,.3),"Filling the corner admits crossing footprint");
        var ring=initial;for(var c:List.of(new int[]{1,0},new int[]{2,0},new int[]{2,1},new int[]{2,2},new int[]{1,2},new int[]{0,2},new int[]{0,1}))ring=ring.admit(c[0],c[1],parse(patch(c[0],c[1]).toString()));
        check(ring.containsFeet(0,0,.31)&&ring.containsFeet(16,16,.31)&&!ring.containsRectangle(-.31,-.31,16.31,16.31),"Covered corners do not authorize a braking path across an interior hole");
        var filled=ring.admit(1,1,parse(patch(1,1).toString()));check(filled.containsRectangle(-.31,-.31,16.31,16.31),"Fully covered braking envelope accepted");
        var west=initial.admit(-1,0,parse(patch(-1,0).toString()));
        check(west.containsFeet(-8,0,.3)&&!west.containsFeet(-12,0,.3),"Negative tile coordinates preserve bounds");
        check(!east.isSuccessorOf(west),"Equal generation in another branch cannot become successor");
        reject(()->initial.admit(2,0,parse(patch(2,0).toString())),"Disconnected capture rejected");
        reject(()->east.admit(1,0,parse(eastRaw)),"Duplicate tile rejected");
        reject(()->initial.admit(1025,0,base),"Offset bound enforced");
        var changed=patch(1,0);changed.getAsJsonObject("center").addProperty("z",56.1);
        for(var p:changed.getAsJsonArray("points"))p.getAsJsonObject().addProperty("z",p.getAsJsonObject().get("z").getAsDouble()+.1);
        String shifted=changed.toString();reject(()->initial.admit(1,0,parse(shifted)),"Capture cannot move vertical anchor");
        changed=patch(1,0);changed.getAsJsonArray("points").get(0).getAsJsonObject().addProperty("z",56.2);String seam=changed.toString();
        reject(()->initial.admit(1,0,parse(seam)),"Changed edge geometry rejected");
        changed=patch(1,0);changed.getAsJsonObject("provenance").addProperty("kind","live_kcd_ground_patch");String source=changed.toString();
        reject(()->initial.admit(1,0,parse(source)),"Mixed live/fixture captures rejected");
        reject(()->south.groundForFeet(4,4,.3),"No partial footprint ground authority across hole");
        check(!south.containsFeet(Double.NaN,0,.3)&&!south.containsFeet(0,0,-1),"Invalid coverage query rejected");

        Path root=Files.createTempDirectory("minecome-gameplay-terrain-").toRealPath();var save=GameplayWorld.prepare(root.resolve("runtime/instance/saves"),root);
        Path terrain=Files.createDirectory(save.directory().resolve("minecome-terrain"));Path original=terrain.resolve("ground-patch.json");Files.writeString(original,baseRaw);
        var store=GameplayTerrainStore.open(save,base);var start=store.surface();var next=start.admit(1,0,parse(eastRaw));store.persist(start,next,eastRaw);
        check(store.surface()==next,"Persist publishes exact admitted immutable candidate");
        var reopened=GameplayTerrainStore.open(save,base);check(reopened.surface().generation()==1&&reopened.surface().digest().equals(next.digest())&&reopened.surface().cells().equals(next.cells()),"Coverage and exact collision restore after reopen");
        check(Files.readString(original).equals(baseRaw),"Original capture bytes remain untouched");
        reject(()->store.persist(start,next,eastRaw),"Stale predecessor cannot overwrite current coverage");
        var second=next.admit(0,1,parse(patch(0,1).toString()));reject(()->store.persist(next,second,eastRaw),"Candidate raw capture must match admitted digest");
        String good=Files.readString(store.path());Files.writeString(store.path(),good+" ");reject(()->store.persist(next,second,patch(0,1).toString()),"External coverage edits preserved");Files.writeString(store.path(),good);
        for(String field:List.of("world_id","patch_run","patch_sha256","digest","kind")){
            var j=JsonParser.parseString(good).getAsJsonObject();j.addProperty(field,"foreign");Files.writeString(store.path(),j.toString());reject(()->GameplayTerrainStore.open(save,base),"Stored identity rejected: "+field);
        }
        var j=JsonParser.parseString(good).getAsJsonObject();j.addProperty("generation",.5);Files.writeString(store.path(),j.toString());reject(()->GameplayTerrainStore.open(save,base),"Fractional generation rejected");
        Files.writeString(store.path(),good.replace("\"generation\":1","\"generation\":1,\"generation\":1"));reject(()->GameplayTerrainStore.open(save,base),"Duplicate metadata keys rejected");
        j=JsonParser.parseString(good).getAsJsonObject();j.getAsJsonArray("tiles").get(0).getAsJsonObject().addProperty("sha256","a".repeat(64));Files.writeString(store.path(),j.toString());reject(()->GameplayTerrainStore.open(save,base),"Saved tile digest mismatch rejected");
        Files.writeString(store.path(),good);
        checkWindowsAndSeams(initial,east);
        checkLongRoute(initial,Arrays.asList(args).contains("--capacity"));
        GameplayTerrainStoreTests.run();
        System.out.println("GameplayTerrainTests: "+checks+" checks passed; no games");
    }
    private static void checkWindowsAndSeams(GameplayTerrain initial,GameplayTerrain east)throws Exception{
        check(initial.addedCells().equals(initial.base().cells()),"Initial page reports all base cells");
        check(east.addedCells().equals(east.cells().subList(initial.cells().size(),east.cells().size())),"Only newly admitted cells reported");
        check(east.cellsNear(8,0,3).equals(east.addedCells()),"Local cell window contains one full tile");
        check(east.slabsNear(4,0,1).equals(east.slabs()),"Window across shared edge returns both pages in order");
        check(east.slabsNear(4,0,0).size()==64&&east.cellsNear(-4.01,0,0).isEmpty(),"Point windows respect exclusive edges");
        check(initial.containsFeet(Math.nextDown(4.0),0,0)&&!initial.containsFeet(4,0,0),"Last representable point inside frontier remains covered");
        check(initial.containsRectangle(-4,-4,4,4)&&!initial.containsRectangle(-4,-4,Math.nextUp(4.0),4),"Rectangle endpoint is exclusive");
        reject(()->east.slabsNear(Double.POSITIVE_INFINITY,0,2),"Infinite query center refused");
        reject(()->east.cellsNear(0,0,-1),"Negative window radius refused");
        check(east.points().size()==153&&east.points().getLast().index()==153,"Shared points deduplicated in diagnostic export");
        check(east.digest().equals(fullDigest(east))&&initial.digest().equals(fullDigest(initial)),"Forked digest preserves v1 bytes");
        var duplicate=GameplayTerrain.initial(initial.base());
        check(!east.isSuccessorOf(duplicate)&&east.isSuccessorOf(initial),"Byte-identical origin cannot impersonate an exact predecessor");
        var fork=initial.admit(1,0,east.tiles().getLast().patch());
        var beyond=east.admit(2,0,parse(patch(2,0).toString()));
        check(!beyond.isSuccessorOf(fork)&&!fork.hasTile(2,0)&&!east.hasTile(2,0),"Sibling and previous versions remain independent");
        // A disconnected neighbor touches only one corner of (0,1), away from its north edge.
        var around=beyond;
        for(var c:List.of(new int[]{2,1},new int[]{2,2},new int[]{1,2}))
            around=around.admit(c[0],c[1],parse(patch(c[0],c[1]).toString()));
        var route=around;
        var changed=patch(0,1);
        changed.getAsJsonArray("points").get(8).getAsJsonObject().addProperty("nx",.01);
        reject(()->route.admit(0,1,parse(changed.toString())),"Changed normal at an isolated diagonal corner rejected");
        check(route.admit(0,1,parse(patch(0,1).toString())).hasTile(0,1),"Matching isolated diagonal corner accepted");
        var raw=patch(0,0);var rounded=patch(1,0);
        double cy=2048.6510009765625;
        for(var grid:List.of(raw,rounded)){
            grid.getAsJsonObject("center").addProperty("y",cy);
            for(var item:grid.getAsJsonArray("points")){
                var point=item.getAsJsonObject();
                double y=cy+(point.get("index").getAsInt()-1)/9-4;
                point.addProperty("y",grid==raw?y:(double)(float)y);
            }
        }
        check(Math.abs((double)(float)cy-cy)>.0001,"Fixture crosses the native float precision transition");
        var lattice=GameplayTerrain.initial(parse(raw.toString())).admit(1,0,parse(rounded.toString()));
        check(lattice.containsFeet(4,0,.31),"Validated native float coordinates agree at the canonical lattice seam");
    }
    private static String fullDigest(GameplayTerrain surface)throws Exception{
        var proof=new StringBuilder("minecome_gameplay_coverage_v1\n").append(surface.sha256()).append('\n');
        for(var tile:surface.tiles())proof.append(tile.tx()).append(',').append(tile.tz()).append(':').append(tile.patch().sha256()).append('\n');
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(proof.toString().getBytes(StandardCharsets.UTF_8)));
    }
    private static void checkLongRoute(GameplayTerrain initial,boolean capacity)throws Exception{
        // Three connected strips reach both x limits on a continuous non-flat grade.
        // Include the real Explore parser and all immutable admission/digest operations.
        long started=System.nanoTime();
        var route=initial;
        for(int z=0;z<=2;z++){
            int step=z==1?-1:1;
            for(int x=z==0?1:-step*1024;Math.abs(x)<=1024;x+=step){
                var tile=GroundPatch.explorationTile(patch(x,z).toString().getBytes(StandardCharsets.UTF_8));
                route=route.admit(x,z,tile);
            }
        }
        check(route.tileCount()==5123&&route.generation()==5122&&route.tiles().get(1024).tx()==1024,"Long route and admission order preserved");
        check(route.digest().equals(fullDigest(route)),"Long-route digest matches full v1 replay");
        check(route.containsRectangle(-8196,4,8196,20)&&!route.containsRectangle(-8196,3.99,8196,20),"Long rectangle detects a narrow uncovered edge");
        check(route.containsFeet(-8196,8,0)&&!route.containsFeet(8196,8,0)&&route.containsFeet(Math.nextDown(8196.0),8,0),"Map edge inclusivity");
        check(!route.hasTile(Integer.MIN_VALUE,0)&&!route.hasTile(0,Integer.MAX_VALUE),"Out-of-range index cannot alias a tile");
        check(route.cellsNear(8192,16,3).equals(route.addedCells())&&route.slabsNear(8192,16,5).size()==256,"Far-end windows remain local");
        check(route.cellsNear(-8192,0,3).isEmpty()&&route.slabsNear(-100_000,0,1).isEmpty(),"Sparse and outside windows do not fabricate geometry");
        check(Math.abs(route.heightAt(-8195.5,8.5)-(64-.01*8195.5-.02*8.5))<1e-10,"Distant negative column uses the original vertical anchor");
        check(initial.tileCount()==1&&initial.slabs().size()==64&&initial.digest().equals(fullDigest(initial)),"Starting snapshot remains unchanged");
        var complete=route;
        reject(()->complete.admit(1025,2,GroundPatch.explorationTile(patch(1025,2).toString().getBytes(StandardCharsets.UTF_8))),"Adjacent tile beyond map extent refused");
        if(capacity){
            // Keep following the same serpentine grade, with a real parser,
            // both spatial indices, seam checks and hashes on every insertion.
            for(int z=3;route.tileCount()<GameplayTerrain.MAX_TILES;z++){
                int step=(z&1)==1?-1:1;
                for(int x=-step*1024;Math.abs(x)<=1024;x+=step){
                    var tile=GroundPatch.explorationTile(patch(x,z).toString().getBytes(StandardCharsets.UTF_8));
                    if(route.tileCount()==GameplayTerrain.MAX_TILES){
                        int column=x,row=z;var full=route;
                        reject(()->full.admit(column,row,tile),"Refuse the next connected tile at capacity");
                        break;
                    }
                    route=route.admit(x,z,tile);
                }
            }
            check(route.tileCount()==32_768&&route.digest().equals(fullDigest(route)),"Full capacity replay");
            System.gc();
            long used=Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory();
            System.out.println("GameplayTerrainTests capacity JVM used bytes="+used);
            java.lang.ref.Reference.reachabilityFence(route);
        }
        System.out.println("GameplayTerrainTests route tiles="+route.tileCount()+" elapsed_ms="+(System.nanoTime()-started)/1_000_000L);
    }
    private static GroundPatch parse(String raw)throws IOException{return GroundPatch.parse(raw.getBytes(StandardCharsets.UTF_8),true);}
    static JsonObject patch(int tx,int tz){
        var p=new JsonObject();p.addProperty("schema",1);p.addProperty("run",String.format("%032x",10000+(tx+8)*20+tz+8));p.addProperty("grid_size",9);p.addProperty("spacing",1);p.addProperty("walking_area","wide");
        var c=new JsonObject();c.addProperty("x",120+8*tx);c.addProperty("y",2040-8*tz);c.addProperty("z",56);p.add("center",c);var provenance=new JsonObject();provenance.addProperty("kind","standalone_fixture");p.add("provenance",provenance);
        var points=new JsonArray();double length=Math.sqrt(1+.01*.01+.02*.02);
        for(int row=0;row<9;row++)for(int col=0;col<9;col++){double x=8*tx+col-4,y=-8*tz+row-4;var q=new JsonObject();q.addProperty("index",row*9+col+1);q.addProperty("x",120+x);q.addProperty("y",2040+y);q.addProperty("z",56+.01*x+.02*y);q.addProperty("nx",-.01/length);q.addProperty("ny",-.02/length);q.addProperty("nz",1/length);points.add(q);}p.add("points",points);return p;
    }
}

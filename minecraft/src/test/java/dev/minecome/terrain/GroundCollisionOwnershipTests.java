package dev.minecome.terrain;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;

/** No world/game startup: immutable collision installations and exact scoped release. */
public final class GroundCollisionOwnershipTests {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static BlockView world(){
        return (BlockView)Proxy.newProxyInstance(BlockView.class.getClassLoader(),new Class<?>[]{BlockView.class},
                (proxy,method,args)->{throw new AssertionError("Unexpected game-world API call: "+method.getName());});
    }
    private static GroundPatch patch() throws Exception {return patch(0);}
    private static GroundPatch patch(double height) throws Exception {
        var p=new JsonObject();p.addProperty("schema",1);p.addProperty("run","owned-fixture");p.addProperty("grid_size",5);p.addProperty("spacing",1);
        var center=new JsonObject();center.addProperty("x",0);center.addProperty("y",0);center.addProperty("z",0);p.add("center",center);
        var provenance=new JsonObject();provenance.addProperty("kind","standalone_fixture");p.add("provenance",provenance);
        var points=new JsonArray();
        for(int row=0;row<5;row++)for(int col=0;col<5;col++){
            var point=new JsonObject();point.addProperty("index",row*5+col+1);point.addProperty("x",col-2);point.addProperty("y",row-2);
            point.addProperty("z",height);point.addProperty("nx",0);point.addProperty("ny",0);point.addProperty("nz",1);points.add(point);
        }
        p.add("points",points);return GroundPatch.parse(p.toString().getBytes(StandardCharsets.UTF_8));
    }
    public static void main(String[] args)throws Exception {
        GroundCollision.clear();
        var client=world();var server=world();var stranger=world();var patch=patch();var cell=patch.cells().getFirst();
        var position=new BlockPos(cell.x(),cell.y(),cell.z());var empty=VoxelShapes.empty();
        check(GroundCollision.available(false)&&GroundCollision.available(true),"Both sides initially unclaimed");
        GroundCollision.install(client,patch,false);GroundCollision.install(server,patch,true);
        check(!GroundCollision.available(false)&&!GroundCollision.available(true),"Installed sides cannot be claimed");
        check(!GroundCollision.merge(client,position,empty).isEmpty(),"Client proxy exists");
        check(!GroundCollision.merge(server,position,empty).isEmpty(),"Server proxy exists");
        check(GroundCollision.merge(stranger,position,empty)==empty,"Unrelated world gets original collision");
        check(!GroundCollision.clear(stranger,patch.run(),false),"Wrong client world cannot clear");
        check(!GroundCollision.clear(client,"another-run",false),"Wrong run cannot clear");
        check(!GroundCollision.clear(client,patch.run(),true),"Wrong side cannot clear");
        check(GroundCollision.installed(client,false)&&GroundCollision.installed(server,true),"Failed cleanup preserves both installations");
        check(GroundCollision.clear(client,patch.run(),false),"Exact client installation released");
        check(GroundCollision.available(false)&&!GroundCollision.available(true),"Client release does not clear server");
        check(GroundCollision.merge(client,position,empty)==empty,"Released client has no proxy shape");
        check(!GroundCollision.clear(client,patch.run(),false),"Released installation is not claimed again");
        check(GroundCollision.clear(server,patch.run(),true),"Exact server installation released");
        check(GroundCollision.available(false)&&GroundCollision.available(true),"Both sides released");
        GroundSurface corridor=GroundCorridor.parse(GroundCorridorTests.bytes(GroundCorridorTests.fixture("standalone_fixture",0)));
        GroundCollision.install(client,corridor,false);GroundCollision.install(server,corridor,true);
        check(GroundCollision.matches(client,corridor,false)&&GroundCollision.matches(server,corridor,true),"Both worlds publish the same composite owner");
        check(!GroundCollision.merge(client,new BlockPos(6,63,0),empty).isEmpty(),"Collision exists beyond the original patch boundary");
        check(GroundCollision.merge(client,new BlockPos(8,63,0),empty)==empty,"Composite collision remains bounded");
        try{GroundCollision.install(stranger,corridor,false);throw new AssertionError("Corridor replaced existing owner");}
        catch(IllegalStateException expected){checks++;}
        check(GroundCollision.matches(client,corridor,false),"Failed composite installation preserves original map");
        check(!GroundCollision.clear(client,corridor.run(),"0".repeat(64),false),"Wrong manifest digest cannot release composite");
        check(!GroundCollision.clear(stranger,corridor.run(),corridor.sha256(),false),"Wrong world cannot release composite");
        check(GroundCollision.clear(client,corridor.run(),corridor.sha256(),false),"Exact composite client owner released");
        check(GroundCollision.installed(server,true),"Client release preserves composite server");
        check(GroundCollision.clear(server,corridor.run(),corridor.sha256(),true),"Exact composite server owner released");
        var fractional=patch(.875);GroundCollision.install(server,fractional,true);
        var buried=new Box(.375,64.5,.375,.625,64.75,.625);
        check(Math.abs(GroundCollision.itemLift(server,buried,false)-.37501)<.000001,"Fractional slab overlap has bounded upward recovery");
        var below=new Box(.375,64.125,.375,.625,64.375,.625);
        check(Math.abs(GroundCollision.itemLift(server,below,true)-.75001)<.000001,"Fresh vanilla drop beneath thin slab recovers inside its placement cell");
        check(GroundCollision.itemLift(server,below,false)==0,"Old nonoverlapping below-ground item is not lifted");
        check(GroundCollision.itemLift(stranger,buried,true)==0,"Foreign world cannot recover an item");
        check(GroundCollision.itemLift(client,buried,true)==0,"Server recovery does not run in client world");
        check(GroundCollision.itemLift(server,buried.offset(0,.375,0),true)==0,"Item on the terrain top remains untouched");
        check(GroundCollision.itemLift(server,buried.offset(0,1,0),true)==0,"Airborne item remains untouched");
        check(GroundCollision.itemLift(server,buried.offset(1.5,0,0),true)==0,"Unknown footprint edge is refused");
        check(GroundCollision.itemLift(server,buried.offset(0,-2,0),true)==0,"Unbounded recovery is refused");
        check(GroundCollision.itemLift(server,new Box(0,64,0,1,65,1),true)==0,"Player-size body is outside item recovery");
        check(GroundCollision.clear(server,fractional.run(),true),"Fractional test owner releases");
        check(GroundCollision.itemLift(server,buried,true)==0,"Cleared world cannot recover an item");
        checkGameplayCollision(client,server,stranger);
        checkCliff(client,server,false);
        checkCliff(client,server,true);
        System.out.println("GROUND_COLLISION_OWNERSHIP_TESTS_PASS checks="+checks);
    }
    private static void checkGameplayCollision(BlockView client,BlockView server,BlockView stranger)throws Exception{
        var base=GroundPatch.parse(GroundCorridorTests.bytes(GameplayTerrainTests.patch(0,0)),true);
        var start=GameplayTerrain.initial(base);
        var raw=GameplayTerrainTests.patch(1,0);
        for(var sample:raw.getAsJsonArray("points")){
            var p=sample.getAsJsonObject();
            int col=(p.get("index").getAsInt()-1)%9;
            p.addProperty("z",p.get("z").getAsDouble()+col*.875);
        }
        var steep=GroundPatch.explorationTile(GroundCorridorTests.bytes(raw));
        var east=start.admit(1,0,steep);
        var otherBranch=start.admit(1,0,steep);
        var empty=VoxelShapes.empty();
        var old=base.cells().getFirst();
        var oldPos=new BlockPos(old.x(),old.y(),old.z());
        var added=east.addedCells().getFirst();
        var newPos=new BlockPos(added.x(),added.y(),added.z());
        GroundCollision.install(client,start,false);
        GroundCollision.install(server,start,true);
        try{
            var original=GroundCollision.merge(client,oldPos,empty);
            check(!original.isEmpty()&&GroundCollision.merge(client,newPos,empty)==empty,"Unadmitted neighbors have no collision");
            check(!GroundCollision.replace(stranger,start,east,false),"Unrelated world rejected");
            check(!GroundCollision.supports(client,east,false),"Support cannot look ahead to an uninstalled page");
            check(GroundCollision.replace(client,start,east,false),"Valid gameplay handoff accepted");
            check(GroundCollision.supports(client,start,false)&&GroundCollision.supports(client,east,false)&&
                    !GroundCollision.matches(client,start,false),"Committed cells retain support without conferring replacement authority");
            check(!GroundCollision.supports(client,otherBranch,false)&&!GroundCollision.supports(stranger,start,false)&&
                    !GroundCollision.supports(client,start,true),"Support requires exact lineage, world and side");
            check(GroundCollision.queries(false)==1&&GroundCollision.merge(client,oldPos,empty)==original,"Handoff preserves old cached shape and query count");
            check(!GroundCollision.replace(client,start,otherBranch,false),"Stale branch cannot replace an admitted owner");
            check(GroundCollision.merge(server,newPos,empty)==empty,"Client admission does not advance the authoritative world");
            check(GroundCollision.replace(server,start,east,true),"Server installs independent successor");
            check(!GroundCollision.matches(server,start,true)&&GroundCollision.supports(server,start,true)&&
                    GroundCollision.supports(server,east,true)&&!GroundCollision.supports(server,otherBranch,true),
                    "Live fuses retain their committed server cells during persistence, never a sibling page");
            check(start.containsFeet(.5,.5,.5)&&!start.containsFeet(8.5,.5,.5)&&east.containsFeet(8.5,.5,.5),
                    "The collision handoff does not admit a charge outside the committed boundary");
            check(east.addedCells().size()>128,"Steep capture spans multiple full and partial vertical cells");
            for(var c:east.addedCells()){
                var pos=new BlockPos(c.x(),c.y(),c.z());
                var shape=GroundCollision.merge(server,pos,empty);
                var box=shape.getBoundingBox();
                check(Math.abs(box.minY-c.minY())<1e-7&&Math.abs(box.maxY-c.maxY())<1e-7,"Lazy gameplay collision matches exact split cell");
            }
            check(GroundCollision.merge(server,newPos.down(),empty)==empty,"Unknown cell under the floor is empty");
            check(GroundCollision.merge(server,new BlockPos(12,64,0),empty)==empty,"Next frontier receives no collision");
            var combined=GroundCollision.merge(server,newPos,VoxelShapes.fullCube()).getBoundingBox();
            check(combined.minY==0&&combined.maxY==1,"A real block still contributes its complete collision");
        }finally{
            check(GroundCollision.clear(client,east.run(),east.sha256(),false),"Release exact gameplay client surface");
            check(GroundCollision.clear(server,east.run(),east.sha256(),true),"Release exact gameplay server surface");
        }
    }

    private static GroundPatch cliffTile(int tx,int tz,boolean lower)throws Exception{
        var raw=GameplayTerrainTests.patch(tx,tz);
        for(var sample:raw.getAsJsonArray("points")){
            var p=sample.getAsJsonObject();
            int index=p.get("index").getAsInt()-1;
            // The new tile shares its west edge, and optionally its north edge,
            // with the plateau. All other samples are eight metres lower.
            boolean low=lower&&index%9>0&&(tz==0||index/9<8);
            p.addProperty("z",low?48.25:56.25);
        }
        byte[] bytes=GroundCorridorTests.bytes(raw);
        return lower?GroundPatch.explorationTile(bytes):GroundPatch.parse(bytes,true);
    }

    private static void checkCliff(BlockView client,BlockView server,boolean diagonal)throws Exception{
        var before=GameplayTerrain.initial(cliffTile(0,0,false));
        if(diagonal)before=before.admit(1,0,cliffTile(1,0,false)).admit(0,1,cliffTile(0,1,false));
        int tz=diagonal?1:0,z=diagonal?3:0,lowY=diagonal?62:60;
        var next=before.admit(1,tz,cliffTile(1,tz,true));
        var empty=VoxelShapes.empty();
        var oldBottom=new BlockPos(3,63,z);
        var foot=new BlockPos(3,lowY,z);
        var item=new Box(3.25,63.375,z+.25,3.5,63.625,z+.5);
        check(next.heightAt(4.5,diagonal?4.5:.5)==lowY+.25,"Cliff fixture has the expected lower neighbor");
        GroundCollision.install(client,before,false);
        GroundCollision.install(server,before,true);
        try{
            var thin=GroundCollision.merge(client,oldBottom,empty);
            check(thin.getBoundingBox().minY==.75,"Plateau starts with the original thin bottom");
            check(GroundCollision.merge(client,foot,empty)==empty,"No side wall inferred before the lower tile is known");
            check(GroundCollision.itemLift(server,item,false)==0,"No recovery below a thin slab without an adjoining cliff");
            check(GroundCollision.replace(client,before,next,false),"Client admits the cliff");
            check(GroundCollision.merge(client,oldBottom,empty).getBoundingBox().minY==0,"Cached partial cell becomes solid to the newly confirmed side");
            for(int y=lowY;y<64;y++){
                var shape=GroundCollision.merge(client,new BlockPos(3,y,z),empty);
                var box=shape.getBoundingBox();
                check(box.minY==(y==lowY?.25:0)&&box.maxY==1,"Continuous cliff collision from the lower floor to the old slab");
            }
            check(GroundCollision.merge(client,foot.down(),empty)==empty,"Wall does not extend below the lowest measured neighboring top");
            check(GroundCollision.merge(client,oldBottom.up(),empty).getBoundingBox().maxY==.25,"Side extension never raises the plateau");
            check(GroundCollision.merge(client,new BlockPos(2,62,z),empty)==empty,"A cliff does not thicken distant columns");
            check(GroundCollision.merge(client,new BlockPos(3,65,z),empty)==empty,"Air above the upper terrain remains clear");
            check(GroundCollision.merge(server,foot,empty)==empty,"Client handoff does not change server collision");
            check(GroundCollision.replace(server,before,next,true),"Server admits the cliff");
            check(GroundCollision.merge(server,foot,empty).getBoundingBox().minY==.25,"Previously cached empty cell now closes the cliff");
            check(Math.abs(GroundCollision.itemLift(server,item,false)-.87501)<1e-7,"Recovery recognizes the extended collision");
        }finally{
            GroundCollision.clear(client,next.run(),next.sha256(),false);
            GroundCollision.clear(server,next.run(),next.sha256(),true);
        }
    }
}

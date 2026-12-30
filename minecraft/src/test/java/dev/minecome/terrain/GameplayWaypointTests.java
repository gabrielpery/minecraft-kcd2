package dev.minecome.terrain;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.Vec3d;

import java.util.Optional;
import java.util.UUID;

/** Storage is readable through normal Minecraft commands. Even malformed or
 * foreign data must never become a trip, crash the session or be overwritten. */
final class GameplayWaypointTests {
    private GameplayWaypointTests(){}
    private static int count;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);count++;}
    private interface Query {void run()throws CommandSyntaxException;}
    private static void deny(Query action,String why){
        try{action.run();throw new AssertionError(why);}
        catch(CommandSyntaxException expected){count++;}
    }
    private static void deathDirections(){
        String world="minecraft:overworld";
        var spot=Optional.of(new GameplayDeathDirections(world,-3,-1,-4));
        check(GameplayDeathDirections.describe(Optional.empty(),world,0,0,0).equals("No death recorded."),"No invented death");
        check(GameplayDeathDirections.describe(spot,"minecraft:the_nether",-2.5,-1,-3.5)
                .equals("Last death at -3 -1 -4 in minecraft:overworld."),"No cross-dimension directions");
        check(GameplayDeathDirections.describe(spot,world,-2.01,-.1,-3.99)
                .equals("Last death at -3 -1 -4. You are here."),"Negative feet floor to the saved block");
        check(GameplayDeathDirections.describe(spot,world,-2.5,2,-3.5).endsWith(". 3 m down."),"Directly below");
        check(GameplayDeathDirections.describe(spot,world,-2.5,-5,-3.5).endsWith(". 4 m up."),"Directly above");
        check(GameplayDeathDirections.describe(spot,world,-5.5,-1,-3.5).endsWith(". 3.0 m east."),"East is positive X");
        check(GameplayDeathDirections.describe(spot,world,-2.5,-1,.5).endsWith(". 4.0 m north."),"North is negative Z");
        check(GameplayDeathDirections.describe(spot,world,.5,1,.5).endsWith(". 5.0 m northwest, 2 m down."),
                "Horizontal distance to block centre and height difference");
        var target=spot.orElseThrow().guide();
        check(target.pos().equals(new Vec3d(-2.5,-1,-3.5)),"Aim for the centre of the saved block, at feet height");
        var guide=new GameplayWaypointGuide();guide.select(target);
        guide.removed("death");
        check(guide.text(new Vec3d(-7.5,-1,-3.5),-90).equals("Last death   5 m E   Ahead"),"Saved name cannot clear temporary guide");
        guide.removed(GameplayDeathDirections.LABEL);
        check(!guide.active(),"A new death retires the old route");
    }
    static int run()throws Exception{
        count=0;
        deathDirections();
        var world=UUID.randomUUID();var player=UUID.randomUUID();
        var origin=new Vec3d(0,64,0);var east=new Vec3d(20,64,0);
        var book=GameplayWaypoints.decode(new NbtCompound(),world,player);
        check(book.names().isEmpty()&&book.encode().isEmpty(),"No data written for an empty world");
        var post=book.mark("Gate_1",east);
        check(book.get("GATE_1")==post&&post.name().equals("gate_1"),"Canonical lookup");
        deny(()->book.mark("gate_1",origin),"Duplicate must not move a landmark");
        deny(()->book.remove("other"),"Missing name");
        for(String bad:new String[]{"","_a",".","a.b","../b","a b","+1","a:home","\u00a7a","a".repeat(25)})
            deny(()->book.mark(bad,origin),"Non-canonical name");
        var fractional=new Vec3d(-3.5734,61.443,0.0000001);
        book.mark("west-2",fractional);
        var tag=book.encode();
        var fresh=GameplayWaypoints.decode(tag,world,player);
        check(fresh.get("west-2").pos().equals(fractional)&&fresh.get("gate_1").pos().equals(east),"Exact feet survive reload");
        fresh.remove("WEST-2");
        check(tag.getCompound("places").getSize()==2,"Decoding does not alias the save");
        deny(()->GameplayWaypoints.decode(tag,player,world),"Foreign world");
        deny(()->GameplayWaypoints.decode(tag,world,world),"Foreign player");
        for(int i=0;i<7;i++){
            var wrong=tag.copy();var places=wrong.getCompound("places");var row=places.getCompound("gate_1");
            switch(i){
                case 0->wrong.putInt("schema",2);
                case 1->row.putString("x","0");
                case 2->row.putDouble("y",Double.NaN);
                case 3->row.putDouble("z",Double.POSITIVE_INFINITY);
                case 4->places.put("Upper",row);
                case 5->row.remove("z");
                case 6->row.putDouble("x",-30_000_000);
            }
            deny(()->GameplayWaypoints.decode(wrong,world,player),"Malformed storage");
        }
        for(int i=1;i<GameplayWaypoints.LIMIT;i++)fresh.mark("stop"+i,origin);
        deny(()->fresh.mark("overflow",origin),"Waypoints have an explicit bound");
        var full=fresh.encode();
        check(GameplayWaypoints.decode(full,world,player).names().size()==GameplayWaypoints.LIMIT,"All slots persist");
        var places=full.getCompound("places");places.put("extra",places.getCompound("gate_1").copy());
        deny(()->GameplayWaypoints.decode(full,world,player),"Reject oversized storage");
        var guide=new GameplayWaypointGuide();
        check(!guide.active()&&guide.text(origin,0)==null,"Navigation starts off");
        guide.select(post);
        String ahead=guide.text(origin,-90);
        check(ahead.equals("gate_1   20 m E   Ahead"),"East while facing east");
        check(ahead==guide.text(origin,270)&&ahead==guide.text(origin,-89.5f),"Wrap yaw and reuse unchanged guide");
        check(guide.text(origin,0).endsWith("90° left"),"East while facing south");
        check(guide.text(origin,180).endsWith("90° right"),"East while facing north");
        check(guide.text(origin,90).endsWith("Behind"),"East while facing west");
        check(guide.text(east,90).endsWith("Here"),"No unstable bearing at destination");
        check(guide.text(east.add(0,-4,0),0).endsWith("4 m up"),"Vertical guidance");
        check(guide.text(east.add(0,9,0),0).endsWith("9 m down"),"Descent");
        guide.removed("west-2");
        check(guide.active(),"Removing a different name preserves the current guide");
        guide.removed("gate_1");
        check(guide.text(origin,-90)==null,"Removing the active name clears the guide");
        return count;
    }
}

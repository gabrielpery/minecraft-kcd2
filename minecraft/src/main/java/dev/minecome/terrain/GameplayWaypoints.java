package dev.minecome.terrain;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.command.DataCommandStorage;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.util.Locale;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

/** The integrated server owns the waypoint book. Yarn 1.21.1+build.3
 * DataCommandStorage.get/set and its PersistentState.writeNbt keep the
 * names with this save. A read never mutates the NBT returned by get.
 * Treat saved coordinates as requests, never as permission to travel. */
final class GameplayWaypoints {
    static final int LIMIT=32;
    static final Identifier ID=Identifier.of("minecome","waypoints");
    private static final Pattern VALID=Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,23}");
    record Point(String name,Vec3d pos){}
    private final UUID world,player;
    private final TreeMap<String,Point> locations=new TreeMap<>();

    private GameplayWaypoints(UUID world,UUID player){this.world=world;this.player=player;}

    static CommandSyntaxException error(String text){
        return new SimpleCommandExceptionType(Text.literal(text)).create();
    }
    private static String key(String name)throws CommandSyntaxException{
        if(!VALID.matcher(name).matches())
            throw error("Use 1–24 letters or digits. You can also use - or _ after the first character.");
        return name.toLowerCase(Locale.ROOT);
    }
    private static boolean inside(Vec3d p){
        return Math.abs(p.x)<30_000_000&&Math.abs(p.z)<30_000_000&&p.y>=-64&&p.y<320;
    }
    Point get(String name)throws CommandSyntaxException{
        Point p=locations.get(key(name));
        if(p==null)throw error("Unknown waypoint. Use /minecome marks to list saved places.");
        return p;
    }
    Point mark(String name,Vec3d pos)throws CommandSyntaxException{
        String id=key(name);
        if(locations.containsKey(id))throw error("Already marked. Choose a new name or use /minecome unmark "+id+".");
        if(locations.size()>=LIMIT)throw error("All "+LIMIT+" waypoints are in use. Remove one with /minecome unmark.");
        if(!inside(pos))throw error("That position is outside the Overworld.");
        Point point=new Point(id,pos);locations.put(id,point);return point;
    }
    Point remove(String name)throws CommandSyntaxException{
        var point=get(name);locations.remove(point.name());return point;
    }
    java.util.Set<String> names(){return java.util.Collections.unmodifiableSet(locations.navigableKeySet());}

    NbtCompound encode(){
        var data=new NbtCompound();
        if(locations.isEmpty())return data;
        data.putInt("schema",1);data.putUuid("world",world);data.putUuid("player",player);
        var entries=new NbtCompound();
        locations.forEach((key,point)->{
            var row=new NbtCompound();var p=point.pos();
            row.putDouble("x",p.x);row.putDouble("y",p.y);row.putDouble("z",p.z);
            entries.put(key,row);
        });
        data.put("places",entries);return data;
    }
    static GameplayWaypoints decode(NbtCompound data,UUID world,UUID player)throws CommandSyntaxException{
        var result=new GameplayWaypoints(world,player);
        if(data.isEmpty())return result;
        if(data.getSize()!=4||!data.contains("schema",NbtElement.INT_TYPE)||data.getInt("schema")!=1||
                !data.containsUuid("world")||!world.equals(data.getUuid("world"))||
                !data.containsUuid("player")||!player.equals(data.getUuid("player"))||
                !data.contains("places",NbtElement.COMPOUND_TYPE))throw badSave();
        var places=data.getCompound("places");
        if(places.getSize()>LIMIT)throw badSave();
        for(String id:places.getKeys()){
            var row=places.getCompound(id);
            if(!VALID.matcher(id).matches()||!id.equals(id.toLowerCase(Locale.ROOT))||
                    row.getSize()!=3||!row.contains("x",NbtElement.DOUBLE_TYPE)||
                    !row.contains("y",NbtElement.DOUBLE_TYPE)||!row.contains("z",NbtElement.DOUBLE_TYPE))
                throw badSave();
            var pos=new Vec3d(row.getDouble("x"),row.getDouble("y"),row.getDouble("z"));
            if(!inside(pos))throw badSave();
            result.locations.put(id,new Point(id,pos));
        }
        return result;
    }
    void save(DataCommandStorage storage){storage.set(ID,encode());}
    private static CommandSyntaxException badSave(){
        return error("Cannot read the waypoints for this player and world. Saved data was left unchanged.");
    }
}

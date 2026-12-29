package dev.minecome.gameplay;

import com.google.gson.*;
import dev.minecome.terrain.GroundSurface;
import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.util.math.BlockPos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Saved ownership only; vanilla owns the block states themselves. */
final class GameplayBlocksLedger {
    static final int LEGACY_BLOCKS=64,LEGACY_BYTES=16384;
    static final int MAX_BLOCKS=256,MAX_BYTES=65536;
    static final int EXPLORE_BLOCKS=4096,EXPLORE_BYTES=1<<20;
    final int capacity,maxBytes;
    // Keep the immutable position for world reads. A mutable cursor must
    // never change a map key after a placement or cross the server handoff.
    record Cell(BlockPos pos) implements Comparable<Cell> {
        Cell { pos=pos.toImmutable(); }
        Cell(int x,int y,int z){this(new BlockPos(x,y,z));}
        int x(){return pos.getX();}
        int y(){return pos.getY();}
        int z(){return pos.getZ();}
        public int compareTo(Cell c){
            int n=Integer.compare(x(),c.x());if(n==0)n=Integer.compare(y(),c.y());
            return n==0?Integer.compare(z(),c.z()):n;
        }
    }
    final GameplayWorld save;volatile GroundSurface surface;final Path path;
    final Set<Cell> initial;final Map<Cell,String> initialStates;final long initialRevision;final boolean worldBlocks;
    private String previous;private long persistedRevision;
    GameplayBlocksLedger(GameplayWorld save,GroundSurface surface)throws IOException {
        this(save,surface,false);
    }
    GameplayBlocksLedger(GameplayWorld save,GroundSurface surface,boolean worldBlocks)throws IOException {
        // Only the expanding Play world has the larger budget. The fixed
        // arena and the legacy relay keep their original input limits.
        boolean explore=worldBlocks&&surface instanceof GameplayTerrain;
        capacity=explore?EXPLORE_BLOCKS:worldBlocks?MAX_BLOCKS:LEGACY_BLOCKS;
        maxBytes=explore?EXPLORE_BYTES:worldBlocks?MAX_BYTES:LEGACY_BYTES;
        this.save=save;this.surface=surface;this.worldBlocks=worldBlocks;save.verifyOwnership();path=save.directory().resolve("minecome-blocks.json");
        if(!Files.exists(path,LinkOption.NOFOLLOW_LINKS))Files.writeString(path,json(0,new JsonArray()).toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        if(Files.isSymbolicLink(path)||!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>maxBytes)throw new IOException("Invalid persistent block ledger");
        previous=Files.readString(path,StandardCharsets.UTF_8);
        try{
            var j=JsonParser.parseString(previous).getAsJsonObject();
            if(!j.keySet().equals(Set.of("schema","kind","world_id","patch_run","patch_sha256","revision","blocks"))||integer(j,"schema")!=1||!string(j,"kind").equals("minecome_gameplay_block_ledger_v1")||!string(j,"world_id").equals(save.id().toString())||
                !string(j,"patch_run").equals(surface.run())||!string(j,"patch_sha256").equals(surface.sha256()))throw new IOException("Persistent block ledger identity differs");
            initialRevision=number(j,"revision").longValueExact();if(initialRevision<0)throw new IOException("Negative block revision");
            var cells=new TreeMap<Cell,String>();var blocks=j.getAsJsonArray("blocks");if(blocks.size()>capacity)throw new IOException("Block ledger exceeds "+capacity+" blocks");
            for(var element:blocks){var b=element.getAsJsonObject();var c=new Cell(integer(b,"x"),integer(b,"y"),integer(b,"z"));
                var state=string(b,"state");
                if(!b.keySet().equals(Set.of("x","y","z","state"))||!supports(state)||!allowedState(surface,c,state)||cells.putIfAbsent(c,state)!=null)throw new IOException("Invalid, unsupported or duplicate owned block");}
            if(!validPairs(cells))throw new IOException("Unpaired door, bed, chest, tall plant or piston");
            initialStates=Map.copyOf(cells);initial=Set.copyOf(cells.keySet());persistedRevision=initialRevision;
        }catch(RuntimeException error){throw new IOException("Invalid persistent block ledger",error);}
    }
    static java.math.BigDecimal number(JsonObject j,String key){var v=j.get(key);if(v==null||!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isNumber())throw new IllegalArgumentException("Numeric "+key+" required");return v.getAsBigDecimal();}
    static int integer(JsonObject j,String key){return number(j,key).intValueExact();}
    static String string(JsonObject j,String key){var v=j.get(key);if(v==null||!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isString())throw new IllegalArgumentException("String "+key+" required");return v.getAsString();}
    private static boolean allowedState(GroundSurface surface,Cell c,String state){
        return GameplayWater.carrier(state)||GameplayLava.state(state)||GameplayScaffolding.supported(state)||GameplayPistonParts.supported(state)||GameplayBeds.supported(state)||GameplayCane.isCane(state)?aboveFloor(surface,c):allowed(surface,c);
    }
    /** A liquid or moving block can enter a new column only when
     * its destination is inside coverage and above the host floor. */
    static boolean aboveFloor(GroundSurface surface,Cell cell){
        if(!allowed(surface,cell))return false;
        double floor=surface.heightAt(cell.x()+.5,cell.z()+.5);
        return Double.isFinite(floor)&&cell.y()>=surfaceBaseY(floor);
    }
    static boolean allowed(GroundSurface surface,Cell c){
        boolean explore=surface instanceof GameplayTerrain;
        int extent=explore?GameplayTerrain.EXTENT:4;
        return c.x()>=-extent&&c.x()<extent&&c.z()>=-extent&&c.z()<extent&&
            c.y()>=(explore?-56:56)&&c.y()<=(explore?314:80)&&surface.containsFeet(c.x()+.5,c.z()+.5,.5);
    }
    /** Nearest grid bottom for exposed full blocks and supported workstations.
     * Always round relative to the sampled column, including below Y zero. */
    static int surfaceBaseY(double ground){
        if(!Double.isFinite(ground)||ground<Integer.MIN_VALUE||ground>Integer.MAX_VALUE)
            throw new IllegalArgumentException("Invalid placement terrain height");
        return (int)Math.floor(ground+.5);
    }
    /** Even a pressed button rises only 1/16 above its cell. Keep its top
     * exposed, using the same 5 cm terrain tolerance as placement rays. */
    static int buttonBaseY(double ground){
        if(!Double.isFinite(ground)||ground<Integer.MIN_VALUE||ground>Integer.MAX_VALUE)
            throw new IllegalArgumentException("Invalid button terrain height");
        return (int)Math.ceil(ground-.05);
    }
    // A pressed plate is only 1/32 block tall, thinner than a button.
    static int plateBaseY(double ground){
        if(!Double.isFinite(ground)||ground<Integer.MIN_VALUE||ground>Integer.MAX_VALUE)
            throw new IllegalArgumentException("Invalid pressure plate terrain height");
        return (int)Math.ceil(ground-.02);
    }
    /** Reconcile a changed, occupied cell. AIR always releases ownership in the caller.
     * Ordinary live block updates include neighbor shapes. Reopening a save admits
     * only a container or power toggle, or one vanilla wear step on the same anvil. */
    static boolean canReconcileChange(String before,String after,boolean reopening){
        if(!GameplayBlocksPalette.supportsState(before)||!GameplayBlocksPalette.supportsState(after))return false;
        if(before.equals(after))return true;
        // Granular blocks have no mutable state. Only a witnessed vanilla
        // powder reaction or a tracked landing may change their material.
        if(GameplayBlocksPalette.granular(before)||GameplayBlocksPalette.granular(after))return false;
        if(GameplayPistonParts.supported(before)||GameplayPistonParts.supported(after))return false;
        boolean wetBefore=GameplayWater.wet(before),wetAfter=GameplayWater.wet(after);
        if(GameplayRails.supported(before)||GameplayRails.supported(after)){
            if(wetBefore&&!reopening&&GameplayWater.SOURCE.equals(after))return true;
            return GameplayRails.update(before,after,reopening);
        }
        if(GameplayScaffolding.supported(before)||GameplayScaffolding.supported(after)){
            if(wetBefore&&!reopening&&GameplayWater.SOURCE.equals(after))return true;
            return !reopening&&GameplayScaffolding.neighbour(before,after);
        }
        if(GameplayTreeParts.supported(before)||GameplayTreeParts.supported(after)){
            if(wetBefore&&!reopening&&GameplayWater.SOURCE.equals(after))return true;
            return GameplayTreeParts.reconcile(before,after,reopening);
        }
        if(GameplayCampfires.supported(before)||GameplayCampfires.supported(after)){
            if(wetBefore&&!reopening&&GameplayWater.SOURCE.equals(after))return true;
            return GameplayCampfires.reconcile(before,after,reopening);
        }
        if(wetBefore||wetAfter){
            if(wetBefore&&!reopening&&GameplayWater.SOURCE.equals(after))return true;
            // Bucket fills, drains and ordinary placements are admitted
            // explicitly and publish the result before reconciliation.
            if(!wetBefore||!wetAfter)return false;
            if(before.contains("copper")||after.contains("copper"))
                return GameplayBlocksPalette.copperChange(before,after,reopening);
            return !reopening&&GameplayWater.neighbor(before,after);
        }
        if(GameplayLava.state(before)||GameplayLava.state(after))
            return GameplayLava.state(before)&&GameplayLava.state(after);
        if(GameplayWater.state(before)||GameplayWater.state(after))
            return GameplayWater.state(before)&&GameplayWater.state(after);
        // A sign can change its message and ink without changing its
        // block state. Only an admitted bucket may change waterlogging.
        if(GameplaySigns.supported(before)||GameplaySigns.supported(after))return false;
        if(GameplayMeadow.supported(before)||GameplayMeadow.supported(after))return false;
        if(GameplayCrops.supported(before)||GameplayCrops.supported(after))
            return GameplayCrops.reconcile(before,after,reopening);
        String window=GameplayBlocksPalette.windowKind(before);
        if(window!=null||GameplayBlocksPalette.windowKind(after)!=null)
            return !reopening&&window!=null&&window.equals(GameplayBlocksPalette.windowKind(after));
        if(GameplayBeds.supported(before)||GameplayBeds.supported(after))
            return !reopening&&GameplayBeds.samePart(before,after);
        if(GameplayChests.supported(before)||GameplayChests.supported(after))
            return !reopening&&GameplayChests.canSplit(before,after);
        if(GameplayLights.supported(before)||GameplayLights.supported(after))return GameplayLights.powerChange(before,after);
        if(GameplayBlocksPalette.plateState(before)||GameplayBlocksPalette.plateState(after))
            return GameplayBlocksPalette.samePlate(before,after);
        if(GameplayBlocksPalette.carpetState(before)||GameplayBlocksPalette.carpetState(after))return false;
        if(GameplayBlocksPalette.ladderState(before)||GameplayBlocksPalette.ladderState(after))return false;
        if(GameplayHinges.supported(before)||GameplayHinges.supported(after))return GameplayHinges.reconcile(before,after);
        // Hinges above own their separate copper door and trapdoor states.
        if(before.contains("copper")||after.contains("copper"))
            return GameplayBlocksPalette.copperChange(before,after,reopening);
        if(GameplayBlocksPalette.comparatorState(before)||GameplayBlocksPalette.comparatorState(after))
            return GameplayBlocksPalette.sameComparator(before,after)||!reopening&&GameplayBlocksPalette.comparatorCycle(before,after);
        if(GameplayBlocksPalette.repeaterState(before)||GameplayBlocksPalette.repeaterState(after))
            return GameplayBlocksPalette.sameRepeater(before,after)||GameplayBlocksPalette.repeaterCycle(before,after);
        // Observer pulses preserve direction. Dropper triggers take the
        // sameContainer path below because the inventory stays attached.
        if(GameplayBlocksPalette.observerState(before)||GameplayBlocksPalette.observerState(after))
            return GameplayBlocksPalette.sameObserver(before,after);
        if(GameplayBlocksPalette.wireState(before)||GameplayBlocksPalette.wireState(after))
            return GameplayBlocksPalette.wireState(before)&&GameplayBlocksPalette.wireState(after);
        if(GameplayBlocksPalette.switchState(before)||GameplayBlocksPalette.switchState(after))
            return GameplayBlocksPalette.switchToggle(before,after);
        if(GameplayBlocksPalette.REDSTONE_ORES.containsKey(before)||GameplayBlocksPalette.REDSTONE_ORES.containsKey(after))
            return GameplayBlocksPalette.sameRedstoneOre(before,after);
        if(GameplayBlocksPalette.targetState(before)||GameplayBlocksPalette.targetState(after))
            return GameplayBlocksPalette.targetState(before)&&GameplayBlocksPalette.targetState(after);
        if(GameplayBlocksPalette.lampState(before)||GameplayBlocksPalette.lampState(after))
            return GameplayBlocksPalette.lampState(before)&&GameplayBlocksPalette.lampState(after);
        if("minecraft:redstone_block".equals(before)||"minecraft:redstone_block".equals(after))return false;
        if("minecraft:fletching_table".equals(before)||"minecraft:fletching_table".equals(after))return false;
        if("minecraft:smithing_table".equals(before)||"minecraft:smithing_table".equals(after))return false;
        if(GameplayBlocksPalette.stonecutterState(before)||GameplayBlocksPalette.stonecutterState(after))return false;
        if(GameplayBlocksPalette.grindstoneState(before)||GameplayBlocksPalette.grindstoneState(after))return false;
        if(GameplayBlocksPalette.anvilState(before)||GameplayBlocksPalette.anvilState(after))
            return GameplayBlocksPalette.anvilWear(before,after);
        if(reopening||GameplayBlocksPalette.requiresBlockEntity(before)||GameplayBlocksPalette.requiresBlockEntity(after))
            return GameplayBlocksPalette.sameContainer(before,after);
        return true;
    }
    /** In Yarn 1.21.1 DoorBlock.onPlaced and getStateForNeighborUpdate,
     * both cells share all properties except the double-block half. */
    static boolean validPairs(Map<Cell,String> cells){
        for(var entry:cells.entrySet()){
            String name=entry.getValue(),mate=GameplayHinges.mate(name);
            var plant=GameplayMeadow.mate(name);
            if(plant!=null){
                var p=entry.getKey().pos();
                if(!plant.equals(cells.get(new Cell(GameplayMeadow.lower(name)?p.up():p.down()))))return false;
            }
            var piston=GameplayPistonParts.link(name);
            if(piston!=null&&!piston.other().equals(cells.get(new Cell(piston.at(entry.getKey().pos())))))return false;
            if(GameplayBeds.supported(name)){
                var other=GameplayBeds.other(entry.getKey().pos(),name);
                if(!GameplayBeds.mate(name).equals(cells.get(new Cell(other))))return false;
            }
            var chest=GameplayChests.part(name);
            if(chest!=null&&chest.joined()&&!chest.mate().equals(cells.get(new Cell(chest.neighbor(entry.getKey().pos())))))return false;
            if(mate==null)continue;
            var pos=entry.getKey().pos();
            if(!mate.equals(cells.get(new Cell(GameplayHinges.lower(name)?pos.up():pos.down()))))return false;
        }
        return true;
    }
    static JsonArray blocks(Set<Cell> cells){return blocks(stones(cells));}
    static Map<Cell,String> stones(Set<Cell> cells){
        var states=new HashMap<Cell,String>();
        for(var c:cells)states.put(c,"minecraft:stone");
        return Map.copyOf(states);
    }
    static JsonArray blocks(Map<Cell,String> cells){
        var array=new JsonArray(cells.size());
        for(var entry:new TreeMap<>(cells).entrySet()){
            var c=entry.getKey();var j=new JsonObject();
            j.addProperty("x",c.x());j.addProperty("y",c.y());j.addProperty("z",c.z());
            j.addProperty("state",entry.getValue());array.add(j);
        }
        return array;
    }
    private boolean supports(String state){return worldBlocks?GameplayBlocksPalette.supportsState(state):"minecraft:stone".equals(state);}
    private JsonObject json(long revision,JsonArray blocks){
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_block_ledger_v1");
        j.addProperty("world_id",save.id().toString());j.addProperty("patch_run",surface.run());
        j.addProperty("patch_sha256",surface.sha256());j.addProperty("revision",revision);j.add("blocks",blocks);return j;
    }
    void persist(long revision,Set<Cell> cells)throws IOException,InterruptedException {
        persist(revision,stones(cells));
    }
    JsonArray persist(long revision,Map<Cell,String> cells)throws IOException,InterruptedException {
        if(revision<=persistedRevision||cells.size()>capacity||!validPairs(cells)||cells.entrySet().stream().anyMatch(e->!allowedState(surface,e.getKey(),e.getValue())||!supports(e.getValue())))throw new IOException("Unbounded, unsupported or regressed block checkpoint");
        save.verifyOwnership();if(Files.isSymbolicLink(path)||!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>maxBytes||!Files.readString(path,StandardCharsets.UTF_8).equals(previous))throw new IOException("Block ledger changed outside session");
        JsonArray entries=blocks(cells);
        String next=json(revision,entries).toString();
        GameplayBlocksFiles.atomic(path,next,maxBytes);previous=next;persistedRevision=revision;
        return entries;
    }
}

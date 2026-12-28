package dev.minecome.gameplay;

import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.datafixer.DataFixTypes;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.PersistentState;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Vanilla overworld save data. Remember the site, never re-create a mined
 * cell. The construction ledger still owns each surviving block. */
final class GameplayMineralSites extends PersistentState {
    private static final String NAME="minecome_mineral_sites";
    private static final int SIDE=GameplayTerrain.MAX_TILE_OFFSET*2+1;
    private final UUID owner;
    private final Set<Integer> visited=new HashSet<>();

    private GameplayMineralSites(UUID owner){this.owner=owner;}
    // Yarn 1.21.1+build.3 PersistentStateManager.get caches by name,
    // readNbt 107..130 requires a non-null data-fixer category. Use
    // structure feature indices for our generated site indices.
    static GameplayMineralSites open(ServerWorld world,GameplayWorld save){
        var manager=world.getPersistentStateManager();
        var type=new Type<>(()->new GameplayMineralSites(save.id()),
                (NbtCompound tag,RegistryWrapper.WrapperLookup registries)->read(tag,save.id()),
                DataFixTypes.SAVED_DATA_STRUCTURE_FEATURE_INDICES);
        if(save.survivalStart()){
            if(!save.newlyCreated()||manager.get(type,NAME)!=null)
                throw new IllegalStateException("Fresh mineral site state already exists");
            var sites=new GameplayMineralSites(save.id());
            manager.set(NAME,sites);
            sites.markDirty();
            return sites;
        }
        // A normal Play save, a legacy save and a missing or unreadable
        // index never opt in just because the launcher selected Survival.
        return save.newlyCreated()?null:manager.get(type,NAME);
    }
    static GameplayMineralSites read(NbtCompound tag,UUID owner){
        if(!tag.contains("schema",NbtElement.INT_TYPE)||tag.getInt("schema")!=1||
                !tag.containsUuid("owner")||!owner.equals(tag.getUuid("owner"))||
                !tag.contains("sites",NbtElement.INT_ARRAY_TYPE))throw new IllegalArgumentException("Unrecognized mineral site data");
        int[] entries=tag.getIntArray("sites");
        if(entries.length>GameplayTerrain.MAX_TILES)throw new IllegalArgumentException("Excess mineral sites");
        var sites=new GameplayMineralSites(owner);
        for(int id:entries){
            if(!valid(id)||!sites.visited.add(id))
                throw new IllegalArgumentException("Invalid mineral site index");
        }
        return sites;
    }
    private static boolean valid(int id){
        return id>=0&&id<SIDE*SIDE&&
                (id/SIDE-GameplayTerrain.MAX_TILE_OFFSET)%3==0&&
                (id%SIDE-GameplayTerrain.MAX_TILE_OFFSET)%3==0;
    }
    static int index(int tx,int tz){
        int limit=GameplayTerrain.MAX_TILE_OFFSET;
        if(tx< -limit||tx>limit||tz< -limit||tz>limit||tx%3!=0||tz%3!=0)
            throw new IllegalArgumentException("Invalid mineral tile");
        return (tx+limit)*SIDE+(tz+limit);
    }
    boolean generated(int id){return visited.contains(id);}
    int size(){return visited.size();}
    void record(int id){
        if(!valid(id)||visited.size()>=GameplayTerrain.MAX_TILES||!visited.add(id))throw new IllegalStateException("Invalid mineral site repetition");
        markDirty();
    }
    @Override public NbtCompound writeNbt(NbtCompound nbt,RegistryWrapper.WrapperLookup registries){
        nbt.putInt("schema",1);
        nbt.putUuid("owner",owner);
        nbt.putIntArray("sites",visited.stream().mapToInt(Integer::intValue).sorted().toArray());
        return nbt;
    }
}

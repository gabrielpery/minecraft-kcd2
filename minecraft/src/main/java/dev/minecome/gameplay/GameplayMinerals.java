package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayBlocksLedger.Cell;
import dev.minecome.terrain.GameplayTerrain;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

/** At most one site in the nearest 24 m region. Never request a chunk or
 * terrain tile to generate resources. All world access is server-thread. */
final class GameplayMinerals {
    private final GameplayMineralSites sites;
    private final UUID owner;
    private int cached=-1,retry;
    private volatile long deferred;
    private volatile int generated,blocks,total;

    private GameplayMinerals(GameplayMineralSites sites,UUID owner){this.sites=sites;this.owner=owner;total=sites.size();}
    static GameplayMinerals open(ServerWorld world,GameplayWorld save){
        var data=GameplayMineralSites.open(world,save);
        return data==null?null:new GameplayMinerals(data,save.id());
    }
    int visited(){return total;}
    int generated(){return generated;}
    int blocks(){return blocks;}
    long deferred(){return deferred;}

    private static int nearest(double coordinate){
        return 3*(int)Math.floor(coordinate/(GameplayTerrain.TILE_SIZE*3)+.5);
    }
    Map<Cell,String> grow(ServerWorld world,ServerPlayerEntity player,GroundSurface surface,
                          Map<Cell,String> owned,int capacity,int falling){
        if(player.getWorld()!=world||!player.isAlive()||player.isSpectator())return Map.of();
        int tx=nearest(player.getX()),tz=nearest(player.getZ());
        if(Math.abs(tx)>GameplayTerrain.MAX_TILE_OFFSET||Math.abs(tz)>GameplayTerrain.MAX_TILE_OFFSET)return Map.of();
        int key=GameplayMineralSites.index(tx,tz);
        if(key==cached)return Map.of();
        if(retry>0){retry--;return Map.of();}
        if(sites.generated(key)){cached=key;return Map.of();}
        if(surface instanceof GameplayTerrain terrain?!terrain.hasTile(tx,tz):tx!=0||tz!=0)return Map.of();
        // Do not introduce obstacles on a flight path. Keep at least
        // three quarters of the ledger free for player building.
        if(!player.isOnGround()||player.isFallFlying()||player.getAbilities().flying||
                !(player.getMovement().horizontalLengthSquared()<=.16)||
                owned.size()+falling+9>capacity/4)return Map.of();
        var choices=GameplayMineralLayout.choices(surface,tx,tz,owner);
        if(choices.isEmpty()){cached=key;return Map.of();}
        for(var site:choices){
            if(site.isEmpty()||site.size()>9||
                    !GameplayBlocks.hasBuildingRoom(capacity,owned.size(),falling,site.size()))
                throw new IllegalStateException("Invalid mineral cluster capacity");
            if(!clear(world,player,site,surface,owned))continue;
            install(world,site);
            sites.record(key);
            generated++;blocks+=site.size();total=sites.size();cached=key;
            return site;
        }
        // A player, animal or unloaded chunk may move out of the way.
        retry=40;deferred++;return Map.of();
    }

    private static boolean clear(ServerWorld world,ServerPlayerEntity player,Map<Cell,String> site,
                                 GroundSurface surface,Map<Cell,String> owned){
        for(var cell:site.keySet()){
            var pos=cell.pos();
            if(!GameplayBlocksLedger.aboveFloor(surface,cell)||!world.isInBuildLimit(pos)||
                    !world.getWorldBorder().contains(pos))return false;
            double x=pos.getX()+.5-player.getX(),z=pos.getZ()+.5-player.getZ();
            if(x*x+z*z<4||new Box(pos).expand(1).intersects(player.getBoundingBox()))return false;
            // Keep a buffer from saved or vanilla blocks, fluids and
            // entities. No piston, support, wire or storage neighbours.
            for(var near:BlockPos.iterate(pos.add(-1,-1,-1),pos.add(1,1,1))){
                if(!GameplayChunks.loaded(world,near)||owned.containsKey(new Cell(near))||
                        !world.getBlockState(near).isOf(Blocks.AIR)||world.getBlockEntity(near)!=null)return false;
            }
            if(!world.getOtherEntities(null,new Box(pos).expand(.5)).isEmpty())return false;
        }
        return true;
    }
    private static BlockState state(String name){
        var state=Registries.BLOCK.get(Identifier.of(GameplayBlocksPalette.REDSTONE_ORES.getOrDefault(name,name))).getDefaultState();
        if(!GameplayBlocksPalette.supportsState(name)||!name.equals(GameplayBlocks.stateName(state))||
                state.hasBlockEntity()||!state.getFluidState().isEmpty()||state.isAir())
            throw new IllegalStateException("Invalid mineral state");
        return state;
    }
    private static void install(ServerWorld world,Map<Cell,String> site){
        // Yarn 1.21.1+build.3 World.setBlockState(BlockPos, BlockState,
        // int) delegates to the four-argument overload. Use ordinary
        // updates on preflighted air and confirm the full mutation.
        var changed=new ArrayList<BlockPos>(site.size());
        try{
            for(var entry:site.entrySet()){
                var p=entry.getKey().pos();
                var next=state(entry.getValue());
                if(!world.getBlockState(p).isOf(Blocks.AIR)||!world.setBlockState(p,next,Block.NOTIFY_ALL))
                    throw new IllegalStateException("Mineral site changed during generation");
                changed.add(p);
                if(world.getBlockState(p)!=next)throw new IllegalStateException("Mineral block changed during generation");
            }
        }catch(RuntimeException error){
            for(var p:changed){
                if(world.getBlockState(p)==state(site.get(new Cell(p))))world.setBlockState(p,Blocks.AIR.getDefaultState(),Block.NOTIFY_ALL);
            }
            throw error;
        }
    }
}

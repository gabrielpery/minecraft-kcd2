package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayChunks;
import net.minecraft.block.Blocks;
import net.minecraft.block.FluidBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;
import net.minecraft.world.World;
import java.util.List;

/** Open stone channel on flat captured ground. No movement input or artificial damage.
 * Yarn 1.21.1+build.3 LavaFluid.getTickRate (0..19), getLevelDecreasePerBlock
 * (0..17): an Overworld front advances every 30 ticks, losing two levels per cell.
 * Entity.setOnFireFromLava (8..26) applies fire and damage from DamageSources.lava. */
final class GameplayHeatFixture extends GameplayScenarioFixture<GameplayHeatFixture.State> {
    private static BlockPos cell(int x,int z){return new BlockPos(x,64,z);}
    // Leave the four cells sharing the spawn corner clear for the player.
    private static final List<BlockPos> WALLS=List.of(cell(3,0),cell(2,1),cell(2,-1),cell(1,1),
            cell(1,-1),cell(0,1),cell(-1,1),cell(-2,0),cell(-2,-1),cell(-1,-2),cell(0,-2));
    private static final List<BlockPos> PATH=List.of(cell(2,0),cell(1,0),cell(0,0),cell(-1,0),cell(0,-1));
    private static final Vec3d TARGET=new Vec3d(3,64.8,.5);
    private static final List<String> SETUP=List.of("gamemode survival","weather clear","gamerule naturalRegeneration false",
            "item replace entity @s hotbar.0 with minecraft:stone "+WALLS.size(),
            "item replace entity @s hotbar.1 with minecraft:lava_bucket");
    private int sent,built,protectedAt=-1,protectedDamage;
    private boolean clientBurned;

    // Scan both actual worlds independently. The virtual floor has no block
    // at y=63, and any escape from the channel must cross the outer ring.
    record Channel(int walls,int mask){
        static Channel read(World world){
            int walls=0,mask=0;
            for(int x=-5;x<=4;x++)for(int z=-5;z<=4;z++){
                var p=cell(x,z);
                if((x==-5||x==4)&&(z==-5||z==4)&&!GameplayChunks.loaded(world,p))
                    throw new IllegalStateException("Missing channel chunk "+p);
                if(!world.getBlockState(p.down()).isAir()||!world.getBlockState(p.up()).isAir())
                    throw new IllegalStateException("Leak above or below the captured channel "+p);
                var block=world.getBlockState(p);
                if(block.isAir())continue;
                if(block.isOf(Blocks.STONE)&&WALLS.contains(p)){walls++;continue;}
                int i=PATH.indexOf(p);
                if(i<0||!block.isOf(Blocks.LAVA)||block.get(FluidBlock.LEVEL)!=Math.min(i*2,6))
                    throw new IllegalStateException("Unexpected flow "+p+" "+block);
                mask|=1<<i;
            }
            return new Channel(walls,mask);
        }
    }
    record Scene(Channel channel,int slot,int stone,int full,int empty,float health,boolean contact,
                 boolean burning,boolean resistant,Vec3d feet){
        static Scene read(PlayerEntity player){
            var bag=player.getInventory();
            return new Scene(Channel.read(player.getWorld()),bag.selectedSlot,bag.count(Items.STONE),
                    bag.count(Items.LAVA_BUCKET),bag.count(Items.BUCKET),player.getHealth(),player.isInLava(),
                    player.isOnFire(),player.hasStatusEffect(StatusEffects.FIRE_RESISTANCE),player.getPos());
        }
        boolean matches(int walls,int mask,int selected){
            return channel.walls==walls&&channel.mask==mask&&slot==selected&&stone==WALLS.size()-walls&&
                    full==(mask==0?1:0)&&empty==(mask==0?0:1);
        }
        JsonObject json(){
            var j=new JsonObject();
            j.addProperty("walls",channel.walls);j.addProperty("lava_mask",channel.mask);
            j.addProperty("slot",slot);j.addProperty("stone",stone);j.addProperty("full",full);j.addProperty("empty",empty);
            j.addProperty("health",health);j.addProperty("in_lava",contact);j.addProperty("burning",burning);
            j.addProperty("resistant",resistant);j.addProperty("feet_y",feet.y);j.addProperty("offset",feet.horizontalLength());
            return j;
        }
    }
    record State(Scene scene,boolean ready,int pours,int damage,boolean lavaDamage){}
    GameplayHeatFixture(Setup setup){super(setup);}
    @Override void begin(MinecraftClient c){
        if(!blocks.ownedBlocks().isEmpty())throw new IllegalStateException("Heat test needs a fresh world");
        for(int x=-4;x<=3;x++)for(int z=-4;z<=3;z++)
            if(!movement.surface().containsFeet(x+.5,z+.5,.5)||movement.surface().heightAt(x+.5,z+.5)!=64)
                throw new IllegalStateException("Heat test needs a flat captured surface");
    }
    @Override State read(ServerPlayerEntity p){
        var w=p.getServerWorld();var damage=p.getRecentDamageSource();var stats=p.getStatHandler();
        boolean ready=p.interactionManager.getGameMode().getName().equals("survival")&&!w.isRaining()&&
                !w.getGameRules().getBoolean(GameRules.NATURAL_REGENERATION);
        return new State(Scene.read(p),ready,stats.getStat(Stats.USED,Items.LAVA_BUCKET),
                stats.getStat(Stats.CUSTOM,Stats.DAMAGE_TAKEN),damage!=null&&damage.isOf(DamageTypes.LAVA));
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        int orange=GameplayLavaPixels.measure(frame,image);
        if(name.equals("protected")&&orange<64)throw new IllegalStateException("Missing rendered lava in channel");
    }

    @Override Vec3d look(MinecraftClient c){return TARGET.subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return "client="+Scene.read(c.player)+" owned="+blocks.ownedBlocks();}
    private void record(State s,Scene local){
        var j=s.scene.json();j.add("client",local.json());j.addProperty("tick",tick);
        j.addProperty("owned",blocks.ownedCount());j.addProperty("pours",s.pours);
        j.addProperty("damage",s.damage);j.addProperty("lava_damage",s.lavaDamage);
        j.addProperty("protected_ticks",protectedAt<0?0:tick-protectedAt);
        j.addProperty("client_burn_seen",clientBurned);checks.add(stage,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(c.currentScreen!=null)return;
        if(sent<SETUP.size()){command(c,SETUP.get(sent++));return;}
        var remote=s.scene;var local=Scene.read(c.player);
        if(!s.ready||c.player.isCreative()||!blocks.itemKeyReady(c))return;
        if(Math.abs(local.feet.y-64)>.02||Math.abs(remote.feet.y-64)>.02)
            throw new IllegalStateException("Player left the captured floor");
        if(local.contact&&local.burning&&local.health<20)clientBurned=true;
        // Protect the player as soon as the server confirms the hit. A HUD
        // capture or delayed client effect packet must not hold up this command.
        if(stage.equals("contact")){
            if(!remote.contact||!remote.burning||!s.lavaDamage||s.damage<=0||remote.health>=20)return;
            if(!remote.matches(WALLS.size(),7,1)||remote.resistant||s.pours!=1)
                throw new IllegalStateException("Hit did not come from the advancing flow");
            record(s,local);
            command(c,"effect give @s minecraft:fire_resistance 60");next("protected");return;
        }
        if(stage.equals("protected")){
            if(!remote.resistant||!local.resistant)return;
            if(protectedAt<0){protectedAt=tick;protectedDamage=s.damage;}
            if(s.damage!=protectedDamage)throw new IllegalStateException("Continued damage through fire resistance");
            if(tick-protectedAt<65||!remote.matches(WALLS.size(),31,1)||!local.matches(WALLS.size(),31,1)||
                    !clientBurned||!remote.contact||!local.contact||remote.health<=0||remote.health>=20||
                    remote.health!=local.health||blocks.ownedCount()!=WALLS.size()+PATH.size()||!image(stage))return;
            record(s,local);pass(c);return;
        }
        if(remote.health!=20||local.health!=20||remote.contact||local.contact||remote.burning||local.burning||
                remote.resistant||local.resistant||s.damage!=0||remote.feet.horizontalLength()>.02||local.feet.horizontalLength()>.02)
            throw new IllegalStateException("Unexpected contact or movement before the lava arrived");
        int mask=stage.equals("flow")?3:0;
        int slot=stage.equals("pour")||mask!=0?1:0;
        if(!remote.matches(built,mask,slot)||!local.matches(built,mask,slot)||
                blocks.ownedCount()!=built+Integer.bitCount(mask)||s.pours!=(mask==0?0:1))return;
        switch(stage){
            case "start","build" -> {
                if(built<WALLS.size()){use(c,Vec3d.ofBottomCenter(WALLS.get(built++)),true);next("build");}
                else next("dry");
            }
            case "dry" -> {if(image(stage)){record(s,local);key(c,'2');next("pour");}}
            case "pour" -> {use(c,TARGET,false);next("flow");}
            case "flow" -> {record(s,local);next("contact");}
            default -> throw new IllegalStateException("Unknown heat stage");
        }
    }
}

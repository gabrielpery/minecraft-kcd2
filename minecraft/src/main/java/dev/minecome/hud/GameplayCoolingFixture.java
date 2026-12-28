package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** Exercises conversion of a previously saved cell, as opposed to an
 * instantaneous reaction at a new flow or bucket destination. */
final class GameplayCoolingFixture extends GameplayScenarioFixture<GameplayCoolingFixture.State> {
    private static final BlockPos POOL=new BlockPos(2,64,0),STEP=POOL.south();
    private static final List<BlockPos> BASE=List.of(POOL.east(),STEP.east(),POOL.north(),STEP.south());
    private static final List<BlockPos> WALLS=List.of(POOL.east(),STEP.east(),POOL.north(),STEP.south(),
            STEP.west(),POOL.west(),POOL.east().up());
    private static final List<String> SUPPLY=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:stone 7",
            "item replace entity @s hotbar.1 with minecraft:lava_bucket",
            "item replace entity @s hotbar.2 with minecraft:lava_bucket",
            "item replace entity @s hotbar.3 with minecraft:water_bucket",
            "item replace entity @s hotbar.4 with minecraft:stone_stairs",
            "item replace entity @s hotbar.5 with minecraft:diamond_pickaxe");
    private static final String LAVA="minecraft:lava[level=0]",WATER="minecraft:water[level=0]",AIR="minecraft:air",
            STONE="minecraft:stone",OBS="minecraft:obsidian",STAIR="minecraft:stone_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]",
            WET=STAIR.replace("false","true");
    private static final Vec3d BELOW=new Vec3d(3,64.8,.5),ABOVE=new Vec3d(3,65.5,.5),SIDE=new Vec3d(2.4,65,1.22),
            TOP=new Vec3d(2.5,65,.5);
    private int sent;
    record Scene(int slot,String pool,String upper,String side,int walls,int water,int lava,int buckets,int damage){
        static Scene read(PlayerEntity p){
            var world=p.getWorld();var inv=p.getInventory();
            int walls=0;
            for(var pos:WALLS)if(world.getBlockState(pos).isOf(Blocks.STONE))walls++;
            return new Scene(inv.selectedSlot,GameplayBlocks.stateName(world.getBlockState(POOL)),
                    GameplayBlocks.stateName(world.getBlockState(POOL.up())),GameplayBlocks.stateName(world.getBlockState(STEP)),
                    walls,inv.count(Items.WATER_BUCKET),inv.count(Items.LAVA_BUCKET),inv.count(Items.BUCKET),inv.getStack(5).getDamage());
        }
        boolean has(String bottom,String high,String step,int waterCount,int lavaCount){
            return pool.equals(bottom)&&upper.equals(high)&&side.equals(step)&&walls==WALLS.size()&&water==waterCount&&
                    lava==lavaCount&&buckets==3-lavaCount-waterCount;
        }
    }
    record State(Scene scene,int mined,float health,boolean survival){}
    GameplayCoolingFixture(Setup setup){super(setup);heading=new Vec3d(0,0,-1);}
    @Override void begin(MinecraftClient c){
        if(!blocks.ownedBlocks().isEmpty())throw new IllegalStateException("Cooling needs a clean save");
    }
    @Override State read(ServerPlayerEntity p){
        return new State(Scene.read(p),p.getStatHandler().getStat(Stats.MINED,Blocks.OBSIDIAN),
                p.getHealth(),p.interactionManager.getGameMode().getName().equals("survival"));
    }
    @Override Vec3d look(MinecraftClient c){return TOP.subtract(c.player.getEyePos());}
    @Override void inputTick(MinecraftClient c){if(stage.equals("mining"))aim(c,TOP,false);}
    @Override String detail(MinecraftClient c){return Scene.read(c.player)+" cells="+blocks.ownedBlocks();}
    private void record(State state){
        var s=state.scene;var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("pool",s.pool);
        j.addProperty("upper",s.upper);j.addProperty("side",s.side);j.addProperty("mined",state.mined);
        j.addProperty("water",s.water);j.addProperty("lava",s.lava);j.addProperty("empty",s.buckets);
        j.addProperty("wear",s.damage);j.addProperty("owned",blocks.ownedCount());j.addProperty("health",state.health);
        checks.add(stage,j);
    }
    @Override void advance(MinecraftClient c,State state){
        if(c.currentScreen!=null)return;
        if(sent<SUPPLY.size()){command(c,SUPPLY.get(sent++));return;}
        var s=state.scene;
        if(!state.survival||!s.equals(Scene.read(c.player)))return;
        if(state.health!=20||c.player.isOnFire())throw new IllegalStateException("Uncontained lava");
        if(stage.equals("mining")){
            if(!s.has(AIR,AIR,STAIR,1,1)||state.mined!=1||s.damage!=1)return;
            blocks.event(c,event(8,0));record(state);key(c,'4');next("replace");return;
        }
        if(!blocks.itemKeyReady(c)||elapsed()<3)return;
        switch(stage){
            case "start","outer" -> {
                if(s.slot!=0||s.lava!=2||s.water!=1||!c.player.getInventory().getStack(5).isOf(Items.DIAMOND_PICKAXE))return;
                if(s.walls<BASE.size()){use(c,Vec3d.ofBottomCenter(BASE.get(s.walls)),true);next("outer");}
                else{key(c,'5');next("step");}
            }
            case "step" -> {
                if(s.slot!=4)return;
                use(c,Vec3d.ofBottomCenter(STEP),true);next("fitted");
            }
            case "fitted" -> {
                if(!s.side.equals(STAIR))return;
                key(c,'1');next("near");
            }
            case "near" -> {
                if(s.slot!=0)return;
                use(c,Vec3d.ofBottomCenter(STEP.west()),true);next("rim");
            }
            case "rim" -> {
                if(s.walls!=5)return;
                use(c,Vec3d.ofBottomCenter(POOL.west()),true);next("back");
            }
            case "back" -> {
                if(s.walls!=6)return;
                use(c,new Vec3d(3.25,65,.5),false);next("built");
            }
            case "built" -> {
                if(!s.has(AIR,AIR,STAIR,1,2)||blocks.ownedCount()!=8)return;
                record(state);key(c,'2');next("pour");
            }
            case "pour" -> {
                if(s.slot!=1)return;
                use(c,BELOW,false);next("lava");
            }
            case "lava" -> {
                if(!s.has(LAVA,AIR,STAIR,1,1)||blocks.ownedCount()!=9||elapsed()<35)return;
                record(state);key(c,'4');next("wet");
            }
            case "wet" -> {
                if(s.slot!=3)return;
                use(c,SIDE,false);next("hardened");
            }
            case "hardened" -> {
                if(!s.has(OBS,AIR,WET,0,1)||!image(stage))return;
                record(state);use(c,SIDE,false);next("drained");
            }
            case "drained" -> {
                if(!s.has(OBS,AIR,STAIR,1,1))return;
                record(state);key(c,'6');next("pick");
            }
            case "pick" -> {
                if(s.slot!=5)return;
                aim(c,TOP,false);blocks.event(c,event(7,0));next("mining");
            }
            case "replace" -> {
                if(s.slot!=3)return;
                use(c,BELOW,false);next("water");
            }
            case "water" -> {
                if(!s.has(WATER,AIR,STAIR,0,1)||elapsed()<12)return;
                record(state);key(c,'3');next("overhang");
            }
            case "overhang" -> {
                if(s.slot!=2)return;
                use(c,ABOVE,false);next("suspended");
            }
            case "suspended" -> {
                if(!s.has(WATER,LAVA,STAIR,0,0)||blocks.ownedCount()!=10)return;
                record(state);next("stone");
            }
            case "stone" -> {
                if(!s.has(STONE,LAVA,STAIR,0,0))return;
                record(state);use(c,ABOVE,false);next("recovered");
            }
            case "recovered" -> {
                if(!s.has(STONE,AIR,STAIR,0,1)||elapsed()<35||blocks.ownedCount()!=9||!image(stage))return;
                record(state);pass(c);
            }
            default -> throw new IllegalStateException("Unknown cooling stage");
        }
    }
}

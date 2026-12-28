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

/** Real Survival generator with a wetted stair. Its full side keeps the
 * water from flowing into the output. FluidBlock.receiveNeighborFluids
 * (Yarn 1.21.1+build.3,73..125) sees its water when the lava arrives.
 * Run through mining, regeneration, scooping and an immediate source pour. */
final class GameplayGeneratorFixture extends GameplayScenarioFixture<GameplayGeneratorFixture.State> {
    private static final BlockPos OUT=pos(2,0),SOURCE=OUT.north(),STAIR=OUT.south();
    private static final List<BlockPos> RIM=List.of(pos(3,0),pos(3,-1),pos(3,1),pos(2,-2),pos(2,2),
            pos(1,-1),pos(1,1),pos(1,0));
    private static BlockPos pos(int x,int z){return new BlockPos(x,64,z);}
    private static final String AIR="minecraft:air",LAVA="minecraft:lava[level=0]",ROCK="minecraft:cobblestone",
            BLACK="minecraft:obsidian",DRY="minecraft:stone_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]",
            WET=DRY.replace("false","true");
    private static final List<String> COMMANDS=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:stone 8",
            "item replace entity @s hotbar.1 with minecraft:stone_stairs",
            "item replace entity @s hotbar.2 with minecraft:water_bucket",
            "item replace entity @s hotbar.3 with minecraft:lava_bucket",
            "item replace entity @s hotbar.4 with minecraft:iron_pickaxe");
    private static final Vec3d INLET=new Vec3d(3,64.8,-.5),OUTLET=new Vec3d(3,64.8,.5),
            STEP=new Vec3d(2.4,65,1.22),MINE=new Vec3d(2.5,65,.5);
    private int sent,stone;
    record Scene(String source,String outlet,String stair,int rim,int slot,int water,int lava,int empties,int wear){
        static Scene read(PlayerEntity p){
            var w=p.getWorld();var bag=p.getInventory();int rim=0;
            for(var cell:RIM)if(w.getBlockState(cell).isOf(Blocks.STONE))rim++;
            return new Scene(GameplayBlocks.stateName(w.getBlockState(SOURCE)),GameplayBlocks.stateName(w.getBlockState(OUT)),
                    GameplayBlocks.stateName(w.getBlockState(STAIR)),rim,bag.selectedSlot,bag.count(Items.WATER_BUCKET),
                    bag.count(Items.LAVA_BUCKET),bag.count(Items.BUCKET),bag.getStack(4).getDamage());
        }
        boolean layout(String a,String b,String c){return rim==8&&source.equals(a)&&outlet.equals(b)&&stair.equals(c);}
    }
    record State(Scene scene,boolean survival,int mined,float health){}
    GameplayGeneratorFixture(Setup setup){super(setup);heading=new Vec3d(0,0,-1);}
    @Override void begin(MinecraftClient c){
        if(!blocks.ownedBlocks().isEmpty())throw new IllegalStateException("Generator requires an empty build");
    }
    @Override State read(ServerPlayerEntity p){
        return new State(Scene.read(p),p.interactionManager.getGameMode().getName().equals("survival"),
                p.getStatHandler().getStat(Stats.MINED,Blocks.COBBLESTONE),p.getHealth());
    }
    @Override String detail(MinecraftClient c){return "client="+Scene.read(c.player)+" owned="+blocks.ownedBlocks();}
    @Override Vec3d look(MinecraftClient c){return MINE.subtract(c.player.getEyePos());}
    @Override void inputTick(MinecraftClient c){
        if(stage.equals("mine")||stage.equals("mine_again"))aim(c,MINE,false);
    }
    private void record(State state){
        var s=state.scene;var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("elapsed",elapsed());
        j.addProperty("source",s.source);j.addProperty("outlet",s.outlet);j.addProperty("stair",s.stair);
        j.addProperty("mined",state.mined);j.addProperty("tool_damage",s.wear);j.addProperty("health",state.health);
        j.addProperty("water",s.water);j.addProperty("lava",s.lava);j.addProperty("empty",s.empties);
        j.addProperty("rim",s.rim);j.addProperty("owned",blocks.ownedCount());checks.add(stage,j);
    }
    @Override void advance(MinecraftClient c,State state){
        if(c.currentScreen!=null)return;
        if(sent<COMMANDS.size()){command(c,COMMANDS.get(sent++));return;}
        var s=state.scene;
        if(!state.survival||!s.equals(Scene.read(c.player))||c.player.isCreative())return;
        if(state.health!=20||c.player.getHealth()!=20||c.player.isOnFire())
            throw new IllegalStateException("Generator did not contain the lava");
        if(stage.equals("mine")||stage.equals("mine_again")){
            int n=stage.equals("mine")?1:2;
            if(!s.outlet.equals(AIR)||state.mined!=n||s.wear!=n)return;
            blocks.event(c,event(8,0));next(n==1?"renewed":"empty");return;
        }
        if(!blocks.itemKeyReady(c)||elapsed()<3)return;
        switch(stage){
            case "start","rim" -> {
                if(s.slot!=0||s.rim!=stone||c.player.getInventory().count(Items.STONE)!=8-stone||
                        s.water!=1||s.lava!=1||!c.player.getInventory().getStack(4).isOf(Items.IRON_PICKAXE))return;
                if(stone==5&&s.stair.equals(AIR)){key(c,'2');next("fit");return;}
                if(stone<8){use(c,Vec3d.ofBottomCenter(RIM.get(stone++)),true);next("rim");return;}
                if(!s.layout(AIR,AIR,DRY))throw new IllegalStateException("Incomplete rim "+s);
                record(state);key(c,'3');next("fill");
            }
            case "fit" -> {
                if(s.slot!=1||!c.player.getMainHandStack().isOf(Items.STONE_STAIRS))return;
                use(c,Vec3d.ofBottomCenter(STAIR),true);next("fitted");
            }
            case "fitted" -> {
                if(s.stair.equals(AIR))return;
                if(!s.stair.equals(DRY))throw new IllegalStateException("Unexpected stair "+s.stair);
                key(c,'1');next("rim");
            }
            case "fill" -> {
                if(s.slot!=2)return;
                use(c,STEP,false);next("sealed");
            }
            case "sealed" -> {
                if(elapsed()<12||!s.layout(AIR,AIR,WET)||s.empties!=1||s.water!=0||s.lava!=1)return;
                record(state);key(c,'4');next("supply");
            }
            case "supply" -> {
                if(s.slot!=3)return;
                use(c,INLET,false);next("generated");
            }
            case "generated","renewed" -> {
                boolean first=stage.equals("generated");
                if(!s.layout(LAVA,ROCK,WET)||s.lava!=0||s.empties!=2||state.mined!=(first?0:1)||
                        blocks.ownedCount()!=11||!image(stage))return;
                record(state);
                if(first){key(c,'5');next("pick");}
                else{key(c,'4');next("scoop");}
            }
            case "pick","pick_again" -> {
                if(s.slot!=4||!c.player.getMainHandStack().isOf(Items.IRON_PICKAXE))return;
                aim(c,MINE,false);blocks.event(c,event(7,0));next(stage.equals("pick")?"mine":"mine_again");
            }
            case "scoop" -> {
                if(s.slot!=3||!c.player.getMainHandStack().isOf(Items.BUCKET))return;
                use(c,INLET,false);next("drained");
            }
            case "drained" -> {
                if(!s.layout(AIR,ROCK,WET)||s.lava!=1||s.empties!=1)return;
                record(state);key(c,'5');next("pick_again");
            }
            case "empty" -> {
                if(!s.layout(AIR,AIR,WET)||blocks.ownedCount()!=9)return;
                record(state);key(c,'4');next("contact");
            }
            case "contact" -> {
                if(s.slot!=3||!c.player.getMainHandStack().isOf(Items.LAVA_BUCKET))return;
                use(c,OUTLET,false);next("obsidian");
            }
            case "obsidian" -> {
                if(elapsed()<35||!s.layout(AIR,BLACK,WET)||s.empties!=2||s.lava!=0||state.mined!=2||
                        blocks.ownedCount()!=10||!image(stage))return;
                record(state);pass(c);
            }
            default -> throw new IllegalStateException("Unknown generator stage "+stage);
        }
    }
}

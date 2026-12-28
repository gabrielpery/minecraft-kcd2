package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.block.RedstoneOreBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import net.minecraft.world.GameRules;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** RedstoneOreBlock.onBlockBreakStart lights either variant. Keep the
 * interrupted pair east of the player and harvest a second pair to the south. */
final class GameplayOreFixture extends GameplayScenarioFixture<GameplayOreFixture.State> {
    private static final BlockPos DEEP=new BlockPos(1,64,0),ORE=new BlockPos(1,64,-1),
            SOUTH=new BlockPos(0,64,1),DARK=new BlockPos(-1,64,1);
    private static final List<BlockPos> CELLS=List.of(DEEP,ORE,SOUTH,DARK);
    private static final String AIR="minecraft:air",OFF="minecraft:redstone_ore[lit=false]",
            ON="minecraft:redstone_ore[lit=true]",DEEP_OFF="minecraft:deepslate_redstone_ore[lit=false]",
            DEEP_ON="minecraft:deepslate_redstone_ore[lit=true]",SURVEY="minecome survey redstone";
    // Disable the random extinguishing tick so both lit states can be
    // compared against the saved build independently of random timing.
    private static final List<String> SUPPLY=List.of("gamemode survival","gamerule randomTickSpeed 0",
            "item replace entity @s hotbar.0 with minecraft:redstone_ore 2",
            "item replace entity @s hotbar.1 with minecraft:deepslate_redstone_ore 2",
            "item replace entity @s hotbar.2 with minecraft:iron_pickaxe");
    private int sent,firstDust;
    private BlockPos target;
    private boolean interrupt;

    record Scene(List<String> cells,int slot,int ores,int deepOres,int damage,int dust){
        static Scene read(PlayerEntity p){
            var inv=p.getInventory();var pick=inv.getStack(2);
            return new Scene(CELLS.stream().map(pos->GameplayBlocks.stateName(p.getWorld().getBlockState(pos))).toList(),
                    inv.selectedSlot,inv.count(Items.REDSTONE_ORE),inv.count(Items.DEEPSLATE_REDSTONE_ORE),
                    pick.isOf(Items.IRON_PICKAXE)&&!pick.hasEnchantments()?pick.getDamage():-1,inv.count(Items.REDSTONE));
        }
    }
    record State(Scene scene,boolean survival,int randomTicks,int mined,int deepMined,int drops,int pickedUp){
        int dust(){return scene.dust+drops;}
    }
    GameplayOreFixture(Setup setup){super(setup);}
    @Override void begin(MinecraftClient c){
        if(!blocks.ownedBlocks().isEmpty())throw new IllegalStateException("Ore requires an empty build");
        for(var pos:CELLS)if(movement.surface().heightAt(pos.getX()+.5,pos.getZ()+.5)!=64)
            throw new IllegalStateException("Ore requires level ground");
    }
    @Override State read(ServerPlayerEntity p){
        var stats=p.getStatHandler();var world=p.getServerWorld();int drops=0;
        for(var e:world.getEntitiesByClass(ItemEntity.class,new Box(SOUTH).expand(8),
                item->!item.isRemoved()&&item.getStack().isOf(Items.REDSTONE)))drops+=e.getStack().getCount();
        return new State(Scene.read(p),p.interactionManager.getGameMode()==GameMode.SURVIVAL,
                world.getGameRules().getInt(GameRules.RANDOM_TICK_SPEED),stats.getStat(Stats.MINED,Blocks.REDSTONE_ORE),
                stats.getStat(Stats.MINED,Blocks.DEEPSLATE_REDSTONE_ORE),drops,stats.getStat(Stats.PICKED_UP,Items.REDSTONE));
    }
    @Override String detail(MinecraftClient c){return "client="+Scene.read(c.player)+" owned="+blocks.ownedBlocks();}
    @Override Vec3d look(MinecraftClient c){
        var focus=switch(stage){
            case "south","choose","dark","pair","pick","regular"->new Vec3d(0,64.5,1.5);
            default->new Vec3d(1.5,64.5,0);
        };
        return focus.subtract(c.player.getEyePos());
    }
    private void strike(MinecraftClient c,BlockPos pos,boolean stopWhenLit,String step){
        target=pos;interrupt=stopWhenLit;
        aim(c,Vec3d.ofCenter(pos),false);blocks.event(c,event(7,0));next(step);
    }
    @Override void inputTick(MinecraftClient c){
        if(target==null||!blocks.hasPendingAction())return;
        var state=c.world.getBlockState(target);
        if(state.isAir())return;
        aim(c,Vec3d.ofCenter(target),false);
        if(interrupt&&c.interactionManager.isBreakingBlock()&&state.get(RedstoneOreBlock.LIT)){
            blocks.event(c,event(8,0));target=null;
        }
    }
    // Check the renderer's confirmed ledger as well as the two world snapshots.
    private boolean matches(MinecraftClient c,Scene scene,String deep,String ore,String south,String dark){
        var expected=List.of(deep,ore,south,dark);
        if(!scene.cells.equals(expected))return false;
        var confirmed=blocks.ownedBlockStates(c);int count=0;
        for(int i=0;i<CELLS.size();i++){
            var name=expected.get(i);if(name.equals(AIR))continue;
            var value=confirmed.get(CELLS.get(i));
            if(value==null||!name.equals(GameplayBlocks.stateName(value)))return false;
            count++;
        }
        return count==confirmed.size()&&count==blocks.ownedCount();
    }
    private void mark(MinecraftClient c,State s){
        var v=s.scene;var j=new JsonObject();
        j.addProperty("tick",tick);j.addProperty("survival",s.survival);j.addProperty("random_ticks",s.randomTicks);
        j.addProperty("slot",v.slot);j.addProperty("owned",blocks.ownedCount());
        j.addProperty("deep",v.cells.get(0));j.addProperty("ore",v.cells.get(1));
        j.addProperty("south",v.cells.get(2));j.addProperty("dark",v.cells.get(3));
        j.addProperty("regular_left",v.ores);j.addProperty("deep_left",v.deepOres);
        j.addProperty("mined",s.mined);j.addProperty("deep_mined",s.deepMined);j.addProperty("damage",v.damage);
        j.addProperty("drops",s.drops);j.addProperty("inventory",v.dust);j.addProperty("picked_up",s.pickedUp);
        j.addProperty("dust",s.dust());j.addProperty("result",blocks.evidence(c).get("last_result").getAsString());
        checks.add(stage,j);
    }
    @Override void advance(MinecraftClient c,State s){
        // advance() waits for the pending action to finish. A short press
        // must have been released while the vanilla mining action was live.
        if(target!=null){
            blocks.event(c,event(8,0));target=null;
            if(interrupt)throw new IllegalStateException("Ore strike ended before the lighting check");
        }
        if(sent<SUPPLY.size()){command(c,SUPPLY.get(sent++));return;}
        var v=s.scene;
        if(c.currentScreen!=null||!s.survival||s.randomTicks!=0||v.damage<0||!v.equals(Scene.read(c.player))||
                c.interactionManager==null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                !blocks.itemKeyReady(c)||elapsed()<3)return;
        switch(stage){
            case "start"->{
                if(!matches(c,v,AIR,AIR,AIR,AIR)||v.ores!=2||v.deepOres!=2||v.damage!=0||s.dust()!=0)return;
                mark(c,s);key(c,'2');next("east");
            }
            case "east"->{
                if(v.slot!=1)return;
                use(c,Vec3d.ofBottomCenter(DEEP),true);next("unlit");
            }
            case "unlit"->{
                if(v.deepOres!=1||!matches(c,v,DEEP_OFF,AIR,AIR,AIR)||!image(stage))return;
                mark(c,s);key(c,'4');next("touch");
            }
            case "touch","touch_again"->{
                if(v.slot!=3||!c.player.getMainHandStack().isEmpty())return;
                if(stage.equals("touch"))strike(c,DEEP,true,"deep_lit");
                else strike(c,ORE,true,"lit");
            }
            case "deep_lit","lit"->{
                boolean both=stage.equals("lit");
                if(!matches(c,v,DEEP_ON,both?ON:AIR,AIR,AIR)||!image(stage))return;
                mark(c,s);command(c,SURVEY);next(both?"samples":"second");
            }
            case "second","samples"->{
                if(elapsed()<8)return;
                key(c,'1');next(stage.equals("samples")?"south":"east_again");
            }
            case "east_again"->{
                if(v.slot!=0)return;
                use(c,Vec3d.ofBottomCenter(ORE),true);next("regular_unlit");
            }
            case "regular_unlit"->{
                if(v.ores!=1||!matches(c,v,DEEP_ON,OFF,AIR,AIR))return;
                mark(c,s);key(c,'4');next("touch_again");
            }
            case "south"->{
                if(v.slot!=0)return;
                use(c,Vec3d.ofBottomCenter(SOUTH),true);next("choose");
            }
            case "choose"->{
                if(v.ores!=0||!matches(c,v,DEEP_ON,ON,OFF,AIR))return;
                key(c,'2');next("dark");
            }
            case "dark"->{
                if(v.slot!=1)return;
                use(c,Vec3d.ofBottomCenter(DARK),true);next("pair");
            }
            case "pair"->{
                if(v.deepOres!=0||!matches(c,v,DEEP_ON,ON,OFF,DEEP_OFF)||!image(stage))return;
                mark(c,s);key(c,'3');next("pick");
            }
            case "pick"->{
                if(v.slot!=2||v.damage!=0)return;
                strike(c,SOUTH,false,"regular");
            }
            case "regular"->{
                if(!matches(c,v,DEEP_ON,ON,AIR,DEEP_OFF)||s.mined!=1||s.deepMined!=0||v.damage!=1||
                        s.dust()<4||s.dust()>5||v.dust!=s.pickedUp)return;
                firstDust=s.dust();mark(c,s);strike(c,DARK,false,"harvested");
            }
            case "harvested"->{
                if(!matches(c,v,DEEP_ON,ON,AIR,AIR)||s.mined!=1||s.deepMined!=1||v.damage!=2||
                        s.dust()-firstDust<4||s.dust()-firstDust>5||v.dust!=s.pickedUp||!image(stage))return;
                mark(c,s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        var layers=frame.layersBottomUp();var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
        int plane=HudPixels.byteSize(frame.width(),frame.height()),visible=0;
        for(int i=0;i<plane;i+=4){
            float d=raw.getFloat(2*plane+i);
            if(!Float.isFinite(d)||d<0||d>1)throw new IllegalStateException("Invalid ore depth");
            if((layers[plane+i+3]&255)>8&&d>0&&d<1)visible++;
        }
        if(visible<100)throw new IllegalStateException("Missing ore geometry at "+name);
        image.addProperty("world_with_depth_pixels",visible);
    }
}

package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.terrain.GroundPatch;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.util.List;

/** Red sand rests directly on the captured floor. Either dirt support can be
 * mined from the front without a ray through the sand or gravel above it. */
final class GameplaySandFixture extends GameplayScenarioFixture<GameplaySandFixture.State> {
    private static final BlockPos RED=new BlockPos(2,64,0),SAND=RED.north(),GRAVEL=RED.south();
    private static final Box AREA=new Box(RED).expand(6);
    private static final List<BlockPos> CELLS=List.of(RED,SAND,GRAVEL,SAND.up(),GRAVEL.up());
    private static final List<Item> ITEMS=List.of(Items.RED_SAND,Items.DIRT,Items.SAND,Items.GRAVEL);
    private static final List<String> COMMANDS=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:red_sand",
            "item replace entity @s hotbar.1 with minecraft:dirt 2",
            "item replace entity @s hotbar.2 with minecraft:sand",
            "item replace entity @s hotbar.3 with minecraft:gravel");
    private static final String AIR="minecraft:air",DIRT="minecraft:dirt",RED_BLOCK="minecraft:red_sand",
            SAND_BLOCK="minecraft:sand",GRAVEL_BLOCK="minecraft:gravel";
    private static final List<String> SUPPORTED=List.of(RED_BLOCK,DIRT,DIRT,SAND_BLOCK,GRAVEL_BLOCK),
            FIRST=List.of(RED_BLOCK,SAND_BLOCK,DIRT,AIR,GRAVEL_BLOCK),
            SETTLED=List.of(RED_BLOCK,SAND_BLOCK,GRAVEL_BLOCK,AIR,AIR);
    private record Step(String name,int slot){}
    private static final List<Step> PLAN=List.of(new Step("direct",0),new Step("north",1),
            new Step("south",1),new Step("sand",2),new Step("supported",3));

    record Scene(List<String> cells,List<Integer> stock,int slot,boolean empty,int flying){
        static Scene read(PlayerEntity p){
            var w=p.getWorld();var inv=p.getInventory();
            for(var pos:List.of(RED,SAND,GRAVEL))if(!w.isAir(pos.down())||!w.isAir(pos.up(2)))
                throw new IllegalStateException("Unexpected block above or below sand plot");
            return new Scene(CELLS.stream().map(pos->GameplayBlocks.stateName(w.getBlockState(pos))).toList(),
                    ITEMS.stream().map(inv::count).toList(),inv.selectedSlot,p.getMainHandStack().isEmpty(),
                    w.getEntitiesByClass(FallingBlockEntity.class,AREA,e->!e.isRemoved()).size());
        }
    }
    record State(Scene scene,boolean survival,int mined){}
    private final boolean reopen;
    private int sent,step,stable=-1;
    private BlockPos mining;
    GameplaySandFixture(Setup setup){super(setup);reopen=setup.mode().equals("sand-reopen");}
    @Override void begin(MinecraftClient c){
        if(setup.save().newlyCreated()==reopen||blocks.ownedCount()!=(reopen?3:0)||
                !(movement.surface() instanceof GroundPatch patch)||!patch.wide()||!"standalone_fixture".equals(patch.sourceKind()))
            throw new IllegalStateException("Expected fixed standalone sand world");
        for(var pos:CELLS)if(patch.heightAt(pos.getX()+.5,pos.getZ()+.5)!=64)
            throw new IllegalStateException("Unexpected sand floor height");
    }
    @Override State read(ServerPlayerEntity p){
        return new State(Scene.read(p),p.interactionManager.getGameMode()==GameMode.SURVIVAL,
                p.getStatHandler().getStat(Stats.MINED,Blocks.DIRT));
    }
    @Override String detail(MinecraftClient c){return "placement="+step+" owned="+blocks.ownedBlocks();}
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofBottomCenter(RED.up()).subtract(c.player.getEyePos());}
    @Override void inputTick(MinecraftClient c){
        if(mining!=null&&blocks.hasPendingAction()&&c.world.getBlockState(mining).isOf(Blocks.DIRT))
            aim(c,Vec3d.ofCenter(mining),false);
    }
    private void dig(MinecraftClient c,BlockPos pos,String after){
        mining=pos;aim(c,Vec3d.ofCenter(pos),false);blocks.event(c,event(7,0));next(after);
    }
    private boolean matches(MinecraftClient c,Scene v,List<String> expected,int built){
        var ledger=blocks.ownedBlockStates(c);int occupied=0;
        for(int i=0;i<CELLS.size();i++){
            String name=i<built?expected.get(i):AIR;
            if(!v.cells.get(i).equals(name))return false;
            if(name.equals(AIR))continue;
            var block=ledger.get(CELLS.get(i));
            if(block==null||!name.equals(GameplayBlocks.stateName(block)))return false;
            occupied++;
        }
        return occupied==ledger.size()&&occupied==blocks.ownedCount();
    }
    private void record(String name,MinecraftClient c,State s){
        var v=s.scene;var j=new JsonObject();var metrics=blocks.evidence(c);
        j.addProperty("tick",tick);j.addProperty("survival",s.survival);j.addProperty("mined_dirt",s.mined);
        j.addProperty("slot",v.slot);j.addProperty("empty_hand",v.empty);j.addProperty("flying",v.flying);
        j.addProperty("owned",blocks.ownedCount());
        var cells=new JsonArray();v.cells.forEach(cells::add);j.add("cells",cells);
        var stock=new JsonArray();v.stock.forEach(stock::add);j.add("stock",stock);
        for(String key:List.of("granular_falls","granular_landings","granular_ground_checks","granular_rendered_frames","granular_resumed_falls"))
            j.add(key,metrics.get(key));
        checks.add(name,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(mining!=null){blocks.event(c,event(8,0));mining=null;}
        if(!reopen&&sent<COMMANDS.size()){command(c,COMMANDS.get(sent++));return;}
        var v=s.scene;
        if(!s.survival||c.currentScreen!=null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                !blocks.itemKeyReady(c)||elapsed()<3||v.flying!=0||!v.equals(Scene.read(c.player)))return;
        switch(stage){
            case "start"->{
                if(reopen){
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean()||!matches(c,v,SETTLED,5))return;
                    record("restored",c,s);next("reloaded");
                }else{
                    if(!matches(c,v,SUPPORTED,0)||s.mined!=0||!v.stock.equals(List.of(1,2,1,1)))return;
                    record("supplied",c,s);key(c,'1');next("place");
                }
            }
            case "place"->{
                int slot=PLAN.get(step).slot;
                if(v.slot!=slot||!c.player.getMainHandStack().isOf(ITEMS.get(slot)))return;
                use(c,Vec3d.ofBottomCenter(CELLS.get(step)),step<3);next("installed");
            }
            case "installed"->{
                if(elapsed()<8||!matches(c,v,SUPPORTED,step+1))return;
                String name=PLAN.get(step).name;
                if(step==4&&!image(name))return;
                record(name,c,s);step++;
                if(step<PLAN.size()){key(c,'1'+PLAN.get(step).slot);next("place");}
                else{key(c,'9');next("dig");}
            }
            case "dig"->{
                if(v.slot!=8||!v.empty||!matches(c,v,SUPPORTED,5))return;
                dig(c,SAND,"first");
            }
            case "first"->{
                if(s.mined!=1||v.slot!=8||!v.empty||!matches(c,v,FIRST,5))return;
                record(stage,c,s);dig(c,GRAVEL,"settled");
            }
            case "settled","reloaded"->{
                if(!matches(c,v,SETTLED,5)||!reopen&&s.mined!=2)return;
                if(stable<0)stable=tick;
                if(tick-stable<20||!image(stage))return;
                record(stage,c,s);pass(c);
            }
            default->throw new IllegalStateException("Unexpected sand stage "+stage);
        }
    }
}

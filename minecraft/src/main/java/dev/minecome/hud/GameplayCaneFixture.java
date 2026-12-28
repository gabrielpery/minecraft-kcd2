package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.terrain.GroundPatch;
import net.minecraft.block.Blocks;
import net.minecraft.block.SugarCaneBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.fluid.Fluids;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import net.minecraft.world.GameRules;

import java.util.List;

/** Isolated Survival crop. Chat supplies the initial items. The server schedules
 * only the planted cane's vanilla random ticks, never a block or age assignment. */
final class GameplayCaneFixture extends GameplayScenarioFixture<GameplayCaneFixture.State> {
    private static final BlockPos SLAB=new BlockPos(1,64,1),SOIL=SLAB.east(),ROOT=SOIL.up();
    private static final List<BlockPos> CELLS=List.of(SOIL,SLAB.south(),SLAB,SLAB.north(),SLAB.west(),ROOT,ROOT.up(),ROOT.up(2));
    private static final String AIR="minecraft:air",CANE="minecraft:sugar_cane[age=0]";
    private static final List<Item> ITEMS=List.of(Items.DIRT,Items.STONE,Items.STONE_SLAB,Items.WATER_BUCKET,Items.SUGAR_CANE,Items.BUCKET);
    private static final List<String> SETUP=List.of("gamemode survival","gamerule randomTickSpeed 0",
            "item replace entity @s hotbar.0 with minecraft:dirt",
            "item replace entity @s hotbar.1 with minecraft:stone 3",
            "item replace entity @s hotbar.2 with minecraft:stone_slab",
            "item replace entity @s hotbar.3 with minecraft:water_bucket",
            "item replace entity @s hotbar.4 with minecraft:sugar_cane");
    // Same enclosed bottom slab and diagonal pour ray as GameplayWaterFixture.
    // The far wall doubles as soil. The root is on its upper face.
    private record Step(String name,int slot,Vec3d target){}
    private static final List<Step> STEPS=List.of(
            new Step("soil",0,Vec3d.ofBottomCenter(SOIL)),new Step("south",1,Vec3d.ofBottomCenter(SLAB.south())),
            new Step("slab",2,Vec3d.ofBottomCenter(SLAB)),new Step("north",1,Vec3d.ofBottomCenter(SLAB.north())),
            new Step("rim",1,Vec3d.ofBottomCenter(SLAB.west())),new Step("wet",3,new Vec3d(1.94,64.5,1.90)),
            new Step("planted",4,Vec3d.ofBottomCenter(ROOT)));

    record Scene(List<String> cells,List<Integer> stock,int slot,boolean empty,boolean water){
        static Scene read(PlayerEntity p){
            var w=p.getWorld();var fluid=w.getFluidState(SLAB);var inv=p.getInventory();
            if(!w.isAir(ROOT.up(3))||!w.isAir(SLAB.up())||!w.isAir(SLAB.down()))
                throw new IllegalStateException("Unexpected block outside the cane bed");
            return new Scene(CELLS.stream().map(pos->GameplayBlocks.stateName(w.getBlockState(pos))).toList(),
                    ITEMS.stream().map(inv::count).toList(),inv.selectedSlot,p.getMainHandStack().isEmpty(),
                    fluid.getFluid()==Fluids.WATER&&fluid.isStill());
        }
    }
    record State(Scene scene,boolean survival,int speed,int calls,int mined,int drops,int pickedUp){}
    private final boolean reopen;
    private int sent,step;
    private BlockPos mining;
    private volatile int requested;
    private int calls; // Server thread only.

    GameplayCaneFixture(Setup setup){super(setup);reopen=setup.mode().equals("cane-reopen");}
    @Override void begin(MinecraftClient c){
        if(setup.save().newlyCreated()==reopen||blocks.ownedCount()!=(reopen?8:0)||
                !(movement.surface() instanceof GroundPatch patch)||!patch.wide()||!"standalone_fixture".equals(patch.sourceKind()))
            throw new IllegalStateException("Expected isolated fixed cane plot");
        for(var pos:CELLS)if(patch.heightAt(pos.getX()+.5,pos.getZ()+.5)!=64)
            throw new IllegalStateException("Cane test floor differs");
    }
    @Override State read(ServerPlayerEntity p){
        var w=p.getServerWorld();int speed=w.getGameRules().getInt(GameRules.RANDOM_TICK_SPEED);
        boolean survival=p.interactionManager.getGameMode()==GameMode.SURVIVAL;
        if(calls<requested){
            // read() runs at most once per server tick. Yarn 1.21.1 SugarCaneBlock.randomTick
            // grows at 15, resets the old tip to 0 and uses flag 4 for age-only updates.
            var pos=ROOT.up(calls/16);int age=calls%16;var tip=w.getBlockState(pos);
            if(reopen||!survival||speed!=0||calls>=32||!tip.isOf(Blocks.SUGAR_CANE)||
                    tip.get(SugarCaneBlock.AGE)!=age||!w.isAir(pos.up())||!tip.canPlaceAt(w,pos))
                throw new IllegalStateException("Unexpected cane before tick "+calls);
            tip.randomTick(w,pos,w.getRandom());
            var after=w.getBlockState(pos);
            if(!after.isOf(Blocks.SUGAR_CANE)||after.get(SugarCaneBlock.AGE)!=(age+1)%16||
                    !(age==15?w.getBlockState(pos.up()).isOf(Blocks.SUGAR_CANE):w.isAir(pos.up())))
                throw new IllegalStateException("Unexpected vanilla cane transition at "+calls);
            calls++;
        }
        int drops=0;
        for(var e:w.getEntitiesByClass(ItemEntity.class,new Box(ROOT).expand(8),
                item->!item.isRemoved()&&item.getStack().isOf(Items.SUGAR_CANE)))drops+=e.getStack().getCount();
        var stats=p.getStatHandler();
        return new State(Scene.read(p),survival,speed,calls,stats.getStat(Stats.MINED,Blocks.SUGAR_CANE),drops,
                stats.getStat(Stats.PICKED_UP,Items.SUGAR_CANE));
    }
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofCenter(ROOT).add(0,.35,0).subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return "step="+step+" calls requested="+requested+" owned="+blocks.ownedBlocks();}
    @Override void inputTick(MinecraftClient c){
        if(mining!=null&&blocks.hasPendingAction()&&!c.world.isAir(mining))aim(c,Vec3d.ofCenter(mining),false);
    }
    private void harvest(MinecraftClient c,BlockPos pos,String after){
        mining=pos;aim(c,Vec3d.ofCenter(pos),false);blocks.event(c,event(7,0));next(after);
    }
    // Check the real client, paired server sample and confirmed renderer ledger separately.
    private boolean matches(MinecraftClient c,State s,int built,int height,int harvested){
        var v=s.scene;int owned=Math.min(built,5)+height;
        if(v.water!=(built>=6)||s.mined!=harvested||s.drops+s.pickedUp!=harvested||
                !v.stock.equals(List.of(built<1?1:0,3-(built>=2?1:0)-(built>=4?1:0)-(built>=5?1:0),
                        built<3?1:0,built<6?1:0,built<7?1:s.pickedUp,built>=6?1:0)))return false;
        var confirmed=blocks.ownedBlockStates(c);
        if(confirmed.size()!=owned||blocks.ownedCount()!=owned)return false;
        for(int i=0;i<CELLS.size();i++){
            String expected=i>=owned?AIR:switch(i){
                case 0->"minecraft:dirt";
                case 2->"minecraft:stone_slab[type=bottom,waterlogged="+v.water+"]";
                case 1,3,4->"minecraft:stone";
                default->CANE;
            };
            var state=confirmed.get(CELLS.get(i));
            if(!v.cells.get(i).equals(expected)||i<owned&&(state==null||!GameplayBlocks.stateName(state).equals(expected)))return false;
        }
        return true;
    }
    private void record(String name,State s){
        var j=new JsonObject();var v=s.scene;
        j.addProperty("tick",tick);j.addProperty("survival",s.survival);j.addProperty("random_tick_speed",s.speed);
        j.addProperty("random_calls",s.calls);j.addProperty("owned",blocks.ownedCount());j.addProperty("wet",v.water);
        j.addProperty("slot",v.slot);j.addProperty("empty_hand",v.empty);j.addProperty("mined",s.mined);
        j.addProperty("drops",s.drops);j.addProperty("picked_up",s.pickedUp);
        var cells=new JsonArray();v.cells.forEach(cells::add);j.add("cells",cells);
        var stock=new JsonArray();v.stock.forEach(stock::add);j.add("stock",stock);
        checks.add(name,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(mining!=null){blocks.event(c,event(8,0));mining=null;}
        if(!reopen&&sent<SETUP.size()){command(c,SETUP.get(sent++));return;}
        var v=s.scene;
        if(s.calls!=requested||!s.survival||s.speed!=0||c.currentScreen!=null||
                c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||!v.equals(Scene.read(c.player))||
                !blocks.itemKeyReady(c)||elapsed()<3)return;
        switch(stage){
            case "start"->{
                if(reopen){
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean()||!matches(c,s,7,3,0))return;
                    record("reloaded",s);key(c,'9');next("rested");
                }else{
                    if(!matches(c,s,0,0,0))return;
                    record("supplied",s);key(c,'1');next("use");
                }
            }
            case "use"->{
                var action=STEPS.get(step);
                if(v.slot!=action.slot||!c.player.getMainHandStack().isOf(ITEMS.get(action.slot)))return;
                use(c,action.target,step<5);next("verify");
            }
            case "verify"->{
                var action=STEPS.get(step);boolean planted=step+1==STEPS.size();
                if(!matches(c,s,step+1,planted?1:0,0)||planted&&!image("planted"))return;
                record(action.name,s);step++;
                if(planted){requested=16;next("second");}
                else{key(c,'1'+STEPS.get(step).slot);next("use");}
            }
            case "second"->{
                if(!matches(c,s,7,2,0))return;
                record(stage,s);requested=32;next("grown");
            }
            case "grown"->{
                if(!matches(c,s,7,3,0)||!image(stage))return;
                record(stage,s);pass(c);
            }
            case "rested"->{
                if(elapsed()<25||v.slot!=8||!v.empty||!matches(c,s,7,3,0)||!image("reloaded"))return;
                record(stage,s);harvest(c,ROOT.up(2),"trimmed");
            }
            case "trimmed"->{
                if(elapsed()<7||v.slot!=8||!v.empty||!matches(c,s,7,2,1))return;
                record(stage,s);harvest(c,ROOT.up(),"harvested");
            }
            case "harvested"->{
                if(elapsed()<20||v.slot!=8||!v.empty||!matches(c,s,7,1,2)||!image(stage))return;
                record(stage,s);pass(c);
            }
            default->throw new IllegalStateException("Unexpected cane stage "+stage);
        }
    }
}

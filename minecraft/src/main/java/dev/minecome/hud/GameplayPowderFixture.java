package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.fluid.Fluids;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A fallen rim, a dry control, direct placement in water, then a fall
 * through air into a refilled pool. All terrain and inventory changes
 * go through the same gameplay control paths as the real session. */
final class GameplayPowderFixture extends GameplayScenarioFixture<GameplayPowderFixture.State> {
    private static final BlockPos POOL=new BlockPos(2,64,0),SOUTH=POOL.south(),NORTH=POOL.north();
    // GameplayWaterFixture's far wall ray clears the near rim.
    private static final Vec3d POUR=new Vec3d(3,64.8,.5);
    private static final List<String> SUPPLY=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:stone 3",
            "item replace entity @s hotbar.1 with minecraft:dirt",
            "item replace entity @s hotbar.2 with minecraft:cyan_concrete_powder",
            "item replace entity @s hotbar.3 with minecraft:red_concrete_powder",
            "item replace entity @s hotbar.4 with minecraft:water_bucket",
            "item replace entity @s hotbar.5 with minecraft:magenta_concrete_powder");
    private static final List<String> REFILL=List.of(
            "item replace entity @s hotbar.4 with minecraft:water_bucket",
            "item replace entity @s hotbar.6 with minecraft:iron_pickaxe",
            "item replace entity @s hotbar.7 with minecraft:stone",
            "item replace entity @s hotbar.8 with minecraft:lime_concrete_powder");
    private record Step(String name,int slot,Vec3d target,boolean ground){}
    private static final List<Step> PLAN=List.of(
            new Step("far",0,Vec3d.ofBottomCenter(POOL.east()),true),
            new Step("support",1,Vec3d.ofBottomCenter(SOUTH),true),
            new Step("raised",2,Vec3d.ofBottomCenter(SOUTH.up()),false),
            new Step("landed",8,Vec3d.ofCenter(SOUTH),false),
            new Step("north",0,Vec3d.ofBottomCenter(NORTH),true),
            new Step("dry",3,Vec3d.ofBottomCenter(NORTH.up()),false),
            new Step("rim",0,Vec3d.ofBottomCenter(POOL.west()),true),
            new Step("wet",4,POUR,false),
            new Step("filled",5,POUR,false),
            new Step("mined",6,Vec3d.ofBottomCenter(POOL.up()),false),
            new Step("ledge",7,Vec3d.ofBottomCenter(POOL.east().up()),false),
            new Step("refilled",4,POUR,false),
            new Step("plunged",8,new Vec3d(3,65.35,.5),false));
    private final boolean reopen;
    private int sent,step;
    private boolean mining;

    record Scene(Map<BlockPos,String> cells,int slot,int stone,int cyan,int red,int magenta,int bucket,int water,int lime,
                 boolean source,int falling){
        static Scene read(PlayerEntity p){
            var w=p.getWorld();var inv=p.getInventory();var cells=new HashMap<BlockPos,String>();
            for(var pos:BlockPos.iterate(new BlockPos(-4,63,-4),new BlockPos(3,66,3))){
                var block=w.getBlockState(pos);
                if(!block.isAir())cells.put(pos.toImmutable(),GameplayBlocks.stateName(block));
            }
            var fluid=w.getFluidState(POOL);
            return new Scene(Map.copyOf(cells),inv.selectedSlot,inv.count(Items.STONE),inv.count(Items.CYAN_CONCRETE_POWDER),
                    inv.count(Items.RED_CONCRETE_POWDER),inv.count(Items.MAGENTA_CONCRETE_POWDER),inv.count(Items.BUCKET),
                    inv.count(Items.WATER_BUCKET),inv.count(Items.LIME_CONCRETE_POWDER),fluid.isStill()&&fluid.getFluid()==Fluids.WATER,
                    w.getEntitiesByClass(FallingBlockEntity.class,new Box(POOL).expand(6),e->!e.isRemoved()).size());
        }
    }
    record State(Scene scene,boolean survival,int mined){}
    GameplayPowderFixture(Setup setup){super(setup);reopen=setup.mode().equals("powder-reopen");step=reopen?8:0;}
    @Override State read(ServerPlayerEntity p){
        return new State(Scene.read(p),p.interactionManager.getGameMode()==GameMode.SURVIVAL,
                p.getStatHandler().getStat(Stats.MINED,Blocks.DIRT));
    }
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofBottomCenter(POOL.up()).subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return "step="+step+" client="+Scene.read(c.player)+" owned="+blocks.ownedBlocks();}
    @Override void inputTick(MinecraftClient c){
        if(mining&&blocks.hasPendingAction()&&(step==3?c.world.getBlockState(SOUTH).isOf(Blocks.DIRT):
                c.world.getBlockState(POOL).isOf(Blocks.MAGENTA_CONCRETE)))
            aim(c,PLAN.get(step).target,false);
    }
    private boolean matches(MinecraftClient c,State s,int done){
        var v=s.scene;var expected=new HashMap<BlockPos,String>();
        if(done>=1)expected.put(POOL.east(),"minecraft:stone");
        if(done>=2)expected.put(SOUTH,done<4?"minecraft:dirt":done<8?"minecraft:cyan_concrete_powder":"minecraft:cyan_concrete");
        if(done==3)expected.put(SOUTH.up(),"minecraft:cyan_concrete_powder");
        if(done>=5)expected.put(NORTH,"minecraft:stone");
        if(done>=6)expected.put(NORTH.up(),"minecraft:red_concrete_powder");
        if(done>=7)expected.put(POOL.west(),"minecraft:stone");
        boolean full=done==8||done==12;
        if(full)expected.put(POOL,"minecraft:water[level=0]");
        if(done==9)expected.put(POOL,"minecraft:magenta_concrete");
        if(done>=11)expected.put(POOL.east().up(),"minecraft:stone");
        if(done==13)expected.put(POOL,"minecraft:lime_concrete");
        if(!expected.equals(v.cells)||!expected.keySet().equals(blocks.ownedBlocks()))return false;
        return v.source==full&&v.stone==(done==0?3:done<5?2:done<7||done==10?1:0)&&v.cyan==(done<3?1:0)&&
                v.red==(done<6?1:0)&&v.magenta==(done<9?1:0)&&v.bucket==(done<8||done==10||done==11?0:1)&&v.water==1-v.bucket&&
                v.lime==(done>=10&&done<13?1:0)&&
                (reopen||s.mined==(done<4?0:1));
    }
    private void mark(String name,State s){
        var v=s.scene;var j=new JsonObject();var cells=new JsonObject();
        v.cells.forEach((p,id)->cells.addProperty(p.toShortString(),id));
        j.addProperty("tick",tick);j.addProperty("owned",cells.size());j.add("cells",cells);
        j.addProperty("falling",v.falling);j.addProperty("mined",s.mined);j.addProperty("source",v.source);
        j.addProperty("magenta",v.magenta);j.addProperty("bucket",v.bucket);
        j.addProperty("lime",v.lime);
        checks.add(name,j);
    }
    private void select(MinecraftClient c){key(c,'1'+PLAN.get(step).slot);next("select");}
    @Override void advance(MinecraftClient c,State s){
        if(mining){blocks.event(c,event(8,0));mining=false;}
        if(!reopen&&sent<SUPPLY.size()){command(c,SUPPLY.get(sent++));return;}
        if(stage.equals("supply")&&sent<REFILL.size()){command(c,REFILL.get(sent++));return;}
        var v=s.scene;
        if(elapsed()<3||!s.survival||c.currentScreen!=null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                !blocks.itemKeyReady(c)||v.falling!=0||!v.equals(Scene.read(c.player)))return;
        var action=PLAN.get(step);
        switch(stage){
            case "start"->{
                if(!matches(c,s,step))return;
                if(reopen){
                    if(elapsed()<20||!movement.evidence(c).get("resume_position_restored").getAsBoolean()||!image("reloaded"))return;
                    mark("reloaded",s);
                }
                select(c);
            }
            case "supply"->{
                if(v.water!=1||v.bucket!=0||v.stone!=1||v.lime!=1||!c.player.getInventory().getStack(6).isOf(Items.IRON_PICKAXE))return;
                select(c);
            }
            case "select"->{
                if(v.slot!=action.slot)return;
                if(step==3||step==9){
                    if(step==3?!c.player.getMainHandStack().isEmpty():!c.player.getMainHandStack().isOf(Items.IRON_PICKAXE))return;
                    aim(c,action.target,false);mining=true;blocks.event(c,event(7,0));
                }else use(c,action.target,action.ground);
                next("verify");
            }
            case "verify"->{
                if(elapsed()<(step>=7?20:8)||!matches(c,s,step+1))return;
                if(step==2||step==3||step==7||step==8||step>=11){
                    if(!image(action.name))return;
                    mark(action.name,s);
                }
                if(++step==(reopen?PLAN.size():8)){pass(c);return;}
                if(step==9){next("supply");return;}
                select(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}

package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.passive.ArmadilloEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Command-free Survival trip across a staircase of admitted tiles. The
 * second session observes the depleted deposit and the saved sand item. */
final class GameplayBankFixture extends GameplayScenarioFixture<GameplayBankFixture.State> {
    private static final BlockPos TARGET=new BlockPos(14,64,14);
    private static final Vec3d AIM=Vec3d.ofCenter(TARGET);
    private static final String SAND="minecraft:sand",GRAVEL="minecraft:gravel";
    private final GameplayTrailAdmission admission;
    private int leg;
    private boolean pressing;

    record Scene(Vec3d feet,boolean grounded,Map<BlockPos,String> cells,boolean targetAir,int slot,boolean empty,int sand){}
    record State(Scene scene,boolean survival,Vec3d look,int mined,int drops,String animals){}
    private String animals(PlayerEntity p){
        var adults=p.getWorld().getEntitiesByClass(ArmadilloEntity.class,p.getBoundingBox().expand(32),
                a->a.isAlive()&&!a.isBaby()&&a.getY()>=63.99);
        return adults.stream().map(ArmadilloEntity::getUuidAsString).sorted().collect(java.util.stream.Collectors.joining(","));
    }
    GameplayBankFixture(Setup setup){
        super(setup);admission=setup.mode().equals("bank")?new GameplayTrailAdmission(setup):null;
    }
    @Override void publishServices(long sequence)throws IOException{if(admission!=null)admission.pump();}
    @Override void begin(MinecraftClient c){
        if(admission==null){heading=AIM.subtract(c.player.getEyePos()).normalize();next("reloaded");}
    }
    private Scene scene(PlayerEntity p){
        var w=p.getWorld();var cells=new HashMap<BlockPos,String>();
        for(var pos:blocks.ownedBlocks())cells.put(pos,GameplayBlocks.stateName(w.getBlockState(pos)));
        return new Scene(p.getPos(),p.isOnGround(),Map.copyOf(cells),w.isAir(TARGET),p.getInventory().selectedSlot,
                p.getMainHandStack().isEmpty(),p.getInventory().count(Items.SAND));
    }
    @Override State read(ServerPlayerEntity p){
        int drops=0;
        for(var e:p.getServerWorld().getEntitiesByClass(ItemEntity.class,new Box(TARGET).expand(6),
                item->!item.isRemoved()&&item.getStack().isOf(Items.SAND)))drops+=e.getStack().getCount();
        return new State(scene(p),p.interactionManager.getGameMode()==GameMode.SURVIVAL,p.getRotationVector(),
                p.getStatHandler().getStat(Stats.MINED,Blocks.SAND),drops,animals(p));
    }
    @Override String detail(MinecraftClient c){return "leg="+leg+" client="+scene(c.player)+" heading="+heading;}
    @Override void inputTick(MinecraftClient c){
        double x=c.player.getX(),z=c.player.getZ();
        if(x>=13.35||z>=13.35||x<-.1||z<-.1)throw new IllegalStateException("Left the bank route");
        if(stage.equals("walk")){
            // Stay facing east. Clear the starting rocks, then keep an eastward
            // lead so both feet cross (1,0) and (2,1) before turning south.
            if(leg==0&&x>=4.65){hold(c,'W','D');leg=1;}
            else if(leg==1&&x>=12.4){hold(c,'D');leg=2;}
            else if(leg==2&&z>=11.55){hold(c);leg=3;}
        }
        if(pressing&&blocks.hasPendingAction()&&c.world.getBlockState(TARGET).isOf(Blocks.SAND))aim(c,AIM,false);
    }
    private static boolean landscape(Scene s,int sand){
        var cells=s.cells;
        if(cells.size()!=(sand==0?9:11+sand)||s.targetAir!=(sand!=4))return false;
        for(int x=-2;x<=2;x++){
            String expected=Math.abs(x)==2?"minecraft:coal_ore":"minecraft:stone";
            if(!expected.equals(cells.get(new BlockPos(x,64,2))))return false;
            if(Math.abs(x)<2&&!"minecraft:iron_ore".equals(cells.get(new BlockPos(x,64,3))))return false;
        }
        if(!"minecraft:stone".equals(cells.get(new BlockPos(-1,65,3))))return false;
        if(sand==0)return true;
        int grains=0,gravel=0;
        for(var pos:BlockPos.iterate(TARGET,TARGET.add(2,0,1))){
            String name=cells.get(pos);
            if(pos.equals(TARGET)&&!(sand==4?SAND.equals(name):name==null))return false;
            if(SAND.equals(name))grains++;
            if(GRAVEL.equals(name))gravel++;
        }
        return grains==sand&&gravel==2;
    }
    private void record(String name,State state,GameplayTerrain terrain){
        var s=state.scene;var j=new JsonObject();var cells=new JsonObject();
        j.addProperty("armadillos",state.animals);
        j.addProperty("tick",tick);j.addProperty("survival",state.survival);
        j.addProperty("x",s.feet.x);j.addProperty("y",s.feet.y);j.addProperty("z",s.feet.z);
        j.addProperty("generation",terrain.generation());j.addProperty("tiles",terrain.tileCount());
        j.addProperty("digest",terrain.digest());j.addProperty("acknowledged",admission==null?0:admission.acknowledged());
        j.addProperty("slot",s.slot);j.addProperty("empty_hand",s.empty);j.addProperty("target_air",s.targetAir);
        j.addProperty("mined",state.mined);j.addProperty("drops",state.drops);j.addProperty("inventory",s.sand);
        j.addProperty("owned",s.cells.size());j.addProperty("sand",s.cells.values().stream().filter(SAND::equals).count());
        j.addProperty("gravel",s.cells.values().stream().filter(GRAVEL::equals).count());
        s.cells.forEach((pos,block)->cells.addProperty(pos.toShortString(),block));
        j.add("blocks",cells);checks.add(name,j);
    }
    @Override void advance(MinecraftClient c,State state){
        if(pressing){blocks.event(c,event(8,0));pressing=false;}
        if(!state.survival||c.currentScreen!=null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                movement.terrainTransition()||admission!=null&&!admission.complete()||
                !(movement.surface() instanceof GameplayTerrain terrain)||terrain.generation()!=5||terrain.tileCount()!=6)return;
        for(int i=0;i<=5;i++)if(!terrain.hasTile((i+1)/2,i/2))throw new IllegalStateException("Missing bank route tile");
        if(stage.equals("walk")){
            if(leg==3)next("stop");
            return;
        }
        var s=state.scene;var local=scene(c.player);
        if(!s.grounded||!local.grounded||!s.feet.isInRange(local.feet,.01)||!s.cells.equals(local.cells)||
                s.targetAir!=local.targetAir||s.slot!=local.slot||s.empty!=local.empty||s.sand!=local.sand||
                c.player.getVelocity().horizontalLengthSquared()>1e-6)return;
        if(stage.equals("start")){
            if(!s.feet.isInRange(new Vec3d(0,64,0),.01)||c.player.getRotationVector().x<.999||
                    !landscape(s,0)||s.sand+state.drops+state.mined!=0)return;
            record(stage,state,terrain);hold(c,'W');next("walk");return;
        }
        if(s.feet.x<12.39||s.feet.z<11.54||Math.abs(s.feet.y-64)>.01||
                c.player.getEyePos().distanceTo(AIM)>4.5||!blocks.itemKeyReady(c))return;
        if(stage.equals("stop")){
            if(elapsed()<10||!landscape(s,4))return;
            heading=AIM.subtract(c.player.getEyePos()).normalize();key(c,'9');next("bank");return;
        }
        if(elapsed()<4||state.look.dotProduct(heading)<.999||c.player.getRotationVector().dotProduct(heading)<.999)return;
        if(stage.equals("bank")){
            if(!s.empty||s.slot!=8||s.sand+state.drops+state.mined!=0||!landscape(s,4)||!image(stage))return;
            record(stage,state,terrain);aim(c,AIM,false);pressing=true;blocks.event(c,event(7,0));next("mined");return;
        }
        if(admission==null&&!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
        if(elapsed()<25||state.animals.split(",").length!=2||!state.animals.equals(animals(c.player))||
                !landscape(s,3)||s.sand+state.drops!=1||admission!=null&&state.mined!=1||!image(stage))return;
        record(stage,state,terrain);pass(c);
    }
}

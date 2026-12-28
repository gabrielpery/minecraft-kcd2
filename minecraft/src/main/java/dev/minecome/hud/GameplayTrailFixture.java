package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.SheepEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** A real Survival walk over four synthetic terrain admissions. The second
 * launch observes the saved player, build and animals without giving input. */
final class GameplayTrailFixture extends GameplayScenarioFixture<GameplayTrailFixture.State> {
    private static final double STOP=12.35;
    private static final Set<String> ORES=Set.of("minecraft:iron_ore","minecraft:coal_ore","minecraft:copper_ore",
            "minecraft:gold_ore","minecraft:lapis_ore","minecraft:redstone_ore[lit=false]");
    private final GameplayTrailAdmission admission;
    private boolean released;
    private Set<String> expectedSheep=Set.of();
    private Vec3d focus=new Vec3d(1,0,0);

    record Scene(Vec3d feet,boolean grounded,Map<BlockPos,String> cells,Map<String,Vec3d> sheep,int others){}
    record State(Scene scene,boolean survival){}
    GameplayTrailFixture(Setup setup){
        super(setup);
        admission=setup.mode().equals("trail")?new GameplayTrailAdmission(setup):null;
    }
    @Override void publishServices(long sequence)throws Exception{if(admission!=null)admission.pump();}
    @Override void begin(MinecraftClient c){if(admission==null)next("resumed");}
    private Scene scene(PlayerEntity p){
        var world=p.getWorld();var cells=new HashMap<BlockPos,String>();
        for(var pos:blocks.ownedBlocks())cells.put(pos,GameplayBlocks.stateName(world.getBlockState(pos)));
        var sheep=new HashMap<String,Vec3d>();int others=0;
        for(var animal:world.getEntitiesByClass(AnimalEntity.class,p.getBoundingBox().expand(48),e->e.isAlive()&&!e.isRemoved())){
            if(animal instanceof SheepEntity&&!animal.isBaby())sheep.put(animal.getUuid().toString(),animal.getPos());
            else others++;
        }
        return new Scene(p.getPos(),p.isOnGround(),Map.copyOf(cells),Map.copyOf(sheep),others);
    }
    @Override State read(ServerPlayerEntity p){
        return new State(scene(p),p.interactionManager.getGameMode()==GameMode.SURVIVAL);
    }
    @Override String detail(MinecraftClient c){
        return "client="+scene(c.player)+" released="+released+" acknowledgements="+acknowledgements();
    }
    private int acknowledgements(){return admission==null?0:admission.acknowledged();}
    @Override Vec3d look(MinecraftClient c){return focus;}
    @Override void inputTick(MinecraftClient c){
        double x=c.player.getX();
        if(x>=18)throw new IllegalStateException("Walk exceeded the sheep site");
        if(stage.equals("walk")&&!released&&x>=STOP){hold(c);released=true;}
    }
    private static boolean minerals(Map<BlockPos,String> cells,boolean remote){
        int stone=0,coal=0,iron=0,rock=0,ore=0;String kind=null;
        for(var entry:cells.entrySet()){
            var pos=entry.getKey();var name=entry.getValue();
            if(pos.getY()<64||pos.getY()>65||pos.getZ()< -4||pos.getZ()>=4)return false;
            if(pos.getX()>=-4&&pos.getX()<4){
                switch(name){
                    case "minecraft:stone"->stone++;
                    case "minecraft:coal_ore"->coal++;
                    case "minecraft:iron_ore"->iron++;
                    default->{return false;}
                }
            }else if(remote&&pos.getX()>=20&&pos.getX()<28){
                if(name.equals("minecraft:stone"))rock++;
                else if(ORES.contains(name)&&(kind==null||kind.equals(name))){ore++;kind=name;}
                else return false;
            }else return false;
        }
        return stone==4&&coal==2&&iron==3&&(!remote||rock>=2&&ore>=2&&rock+ore<=7);
    }
    private static JsonArray ids(Set<String> sheep){
        var result=new JsonArray();sheep.stream().sorted().forEach(result::add);return result;
    }
    private void record(Scene s,Scene local,GameplayTerrain terrain){
        var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("survival",true);
        j.addProperty("x",s.feet.x);j.addProperty("y",s.feet.y);j.addProperty("z",s.feet.z);
        j.addProperty("acknowledged",acknowledgements());j.addProperty("tiles",terrain.tileCount());
        j.addProperty("generation",terrain.generation());j.addProperty("digest",terrain.digest());
        j.addProperty("owned",s.cells.size());j.addProperty("remote",s.cells.size()-9);
        j.add("sheep",ids(s.sheep.keySet()));j.add("client_sheep",ids(local.sheep.keySet()));
        j.addProperty("other_animals",s.others);j.addProperty("client_other_animals",local.others);
        var build=new JsonObject();s.cells.forEach((pos,state)->build.addProperty(pos.toShortString(),state));
        j.add("blocks",build);checks.add(stage,j);
    }
    @Override void advance(MinecraftClient c,State state){
        if(!state.survival||c.interactionManager==null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                c.currentScreen!=null||movement.terrainTransition()||admission!=null&&!admission.complete()||
                !(movement.surface() instanceof GameplayTerrain terrain)||terrain.generation()!=4||terrain.tileCount()!=5)return;
        for(int i=0;i<=4;i++)if(!terrain.hasTile(i,0))throw new IllegalStateException("Missing east trail tile");
        var s=state.scene;
        if(s.feet.x>=18||s.others!=0||s.sheep.size()>2)throw new IllegalStateException("Unexpected trail or herd "+s);
        if(stage.equals("walk")){
            if(released)next("pasture");
            return;
        }
        var local=scene(c.player);
        if(!s.grounded||!local.grounded||!s.feet.isInRange(local.feet,.01)||!s.cells.equals(local.cells)||
                !s.sheep.keySet().equals(local.sheep.keySet())||local.others!=0)return;
        if(stage.equals("start")){
            if(!s.feet.isInRange(new Vec3d(0,64,0),.01)||!s.sheep.isEmpty()||!minerals(s.cells,false)||
                    c.player.getRotationVector().x<.999)return;
            record(s,local,terrain);hold(c,'W');next("walk");return;
        }
        if(admission==null&&!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
        if(elapsed()<12||s.feet.x<STOP||Math.abs(s.feet.y-64)>.01||Math.abs(s.feet.z)>.02||
                c.player.getVelocity().horizontalLengthSquared()>1e-6||!minerals(s.cells,true)||s.sheep.size()!=2)return;
        if(!expectedSheep.isEmpty()&&!expectedSheep.equals(s.sheep.keySet()))
            throw new IllegalStateException("Trail herd changed before capture");
        expectedSheep=s.sheep.keySet();
        // Frame the eastern outcrop and the wandering pair. Keep the movement
        // heading independent so the player walks straight along +X.
        var eye=c.player.getEyePos();var view=new Vec3d(24,64.5,0).subtract(eye).normalize().multiply(2);
        for(var feet:local.sheep.values()){
            var to=feet.add(0,.7,0).subtract(eye).normalize();
            if(to.x>0)view=view.add(to);
        }
        focus=view.normalize();
        if(!image(stage))return;
        record(s,local,terrain);pass(c);
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        var seen=new HashSet<String>();
        for(var entry:meta.getAsJsonArray("world_mob_details")){
            var mob=entry.getAsJsonObject();
            if(mob.get("type").getAsString().equals("minecraft:sheep")&&mob.get("health").getAsDouble()>0)
                seen.add(mob.get("id").getAsString());
        }
        return seen.size()==2&&seen.equals(expectedSheep);
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        var bytes=frame.layersBottomUp();var depth=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int plane=HudPixels.byteSize(frame.width(),frame.height()),visible=0;
        for(int i=0;i<plane;i+=4){
            float z=depth.getFloat(2*plane+i);
            if(!Float.isFinite(z)||z<0||z>1)throw new IllegalStateException("Invalid trail depth");
            if((bytes[plane+i+3]&255)>8&&z>0&&z<1)visible++;
        }
        if(visible<100)throw new IllegalStateException("Missing trail geometry");
        image.addProperty("world_with_depth_pixels",visible);
    }
}

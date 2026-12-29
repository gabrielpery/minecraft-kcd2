package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.entity.passive.WolfEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import java.io.IOException;
import java.util.List;

/** Reach a new pasture on foot in a fresh Survival world, without commands. */
final class GameplayPastureFixture extends GameplayScenarioFixture<GameplayPastureFixture.Body> {
    private final GameplayTrailAdmission admission;
    private int leg;
    private volatile List<String> expected=List.of(),pack=List.of();

    record Body(Vec3d feet,List<String> ids,List<String> wolves,boolean grounded){
        static Body read(PlayerEntity p){
            var horses=p.getWorld().getEntitiesByClass(HorseEntity.class,p.getBoundingBox().expand(32),HorseEntity::isAlive);
            for(var h:horses)if(h.isBaby()||h.isTame()||h.isSaddled()||h.hasPassengers()||h.getY()<63.99)
                throw new IllegalStateException("Unexpected wild horse");
            var wolves=p.getWorld().getEntitiesByClass(WolfEntity.class,p.getBoundingBox().expand(32),WolfEntity::isAlive);
            for(var w:wolves)if(w.isBaby()||w.isTamed()||w.isSitting()||w.getOwnerUuid()!=null||w.getY()<63.99)
                throw new IllegalStateException("Unexpected wild wolf");
            return new Body(p.getPos(),horses.stream().map(HorseEntity::getUuidAsString).sorted().toList(),
                    wolves.stream().map(WolfEntity::getUuidAsString).sorted().toList(),p.isOnGround());
        }
    }
    GameplayPastureFixture(Setup setup){
        super(setup);admission=setup.mode().equals("pasture")?new GameplayTrailAdmission(setup):null;
    }
    @Override void publishServices(long sequence)throws IOException{if(admission!=null)admission.pump();}
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){return "leg="+leg+" local="+Body.read(c.player);}
    @Override Vec3d look(MinecraftClient c){return captureStage()!=null&&captureStage().equals("pack")?new Vec3d(.95,-.12,1):new Vec3d(0,-.14,1);}
    @Override void inputTick(MinecraftClient c){
        if(!stage.equals("walk"))return;
        if(leg==0&&c.player.getX()>=7.25){hold(c,'D');leg=1;}
        if(leg==1&&c.player.getZ()>=16.20){hold(c);leg=2;}
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        boolean wolves=name.equals("pack");
        var drawn=new java.util.ArrayList<String>();
        for(var row:meta.getAsJsonArray("world_mob_details")){
            var mob=row.getAsJsonObject();
            if(mob.get("type").getAsString().equals(wolves?"minecraft:wolf":"minecraft:horse")&&mob.get("health").getAsDouble()>0)
                drawn.add(mob.get("id").getAsString());
        }
        return drawn.size()==2&&drawn.containsAll(wolves?pack:expected);
    }
    @Override void advance(MinecraftClient c,Body b){
        if(c.currentScreen!=null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                movement.terrainTransition()||admission!=null&&!admission.complete()||
                !(movement.surface() instanceof GameplayTerrain terrain)||terrain.generation()!=5)return;
        if(!terrain.hasTile(2,3))throw new IllegalStateException("Missing wolf territory");
        for(int i=0;i<4;i++)if(!terrain.hasTile(1,i))throw new IllegalStateException("Missing pasture route tile "+i);
        if(stage.equals("start")&&admission!=null){
            if(!b.feet.isInRange(new Vec3d(0,64,0),.02)||!b.grounded||c.player.getRotationVector().x<.999)return;
            if(!b.ids.isEmpty()||!b.wolves.isEmpty())throw new IllegalStateException("Animals spawned before travelling");
            hold(c,'W');next("walk");return;
        }
        if(stage.equals("walk")){
            if(leg==2)next("stop");
            return;
        }
        var local=Body.read(c.player);
        if(b.ids.size()!=2||!local.ids.equals(b.ids)||b.wolves.size()!=2||!local.wolves.equals(b.wolves)||!b.grounded||!local.grounded||
                b.feet.z<16.2||b.feet.z>17.75||Math.abs(b.feet.x-8)>1||!b.feet.isInRange(local.feet,.01)||
                c.player.getVelocity().horizontalLengthSquared()>1e-6||elapsed()<15)return;
        expected=b.ids;pack=b.wolves;
        if(!image("pasture")||!image("pack"))return;
        checks.addProperty("wolves",String.join(",",b.wolves));
        checks.addProperty("acknowledged",admission!=null?admission.acknowledged():0);
        checks.addProperty("digest",terrain.digest());checks.addProperty("ids",String.join(",",b.ids));
        checks.addProperty("x",b.feet.x);checks.addProperty("z",b.feet.z);pass(c);
    }
}

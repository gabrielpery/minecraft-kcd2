package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import net.minecraft.world.GameRules;

import java.io.IOException;
import java.util.Set;

/** Only the clock and the encounters option are controlled via player chat.
 * The production spawner chooses the living actor, position and identity. */
final class GameplayEncountersFixture extends GameplayScenarioFixture<GameplayEncountersFixture.State> {
    private static final Set<String> TYPES=Set.of("minecraft:creeper","minecraft:skeleton","minecraft:zombie","minecraft:zombie_villager","minecraft:spider");
    private final GameplayTrailAdmission admission;
    private int baseline;
    private Mob subject;
    record Mob(String id,String type,Vec3d feet){}
    record State(boolean survival,boolean cycle,long time,Mob mob){}
    GameplayEncountersFixture(Setup setup){
        super(setup);
        admission=setup.mode().equals("encounters")?new GameplayTrailAdmission(setup):null;
        if(admission==null)heading=new Vec3d(0,-.4,1).normalize();
    }
    @Override void publishServices(long sequence)throws IOException{if(admission!=null)admission.pump();}
    private static Mob hostile(PlayerEntity p){
        Mob found=null;
        for(var e:p.getWorld().getEntitiesByClass(HostileEntity.class,p.getBoundingBox().expand(48),
                v->v.isAlive()&&!v.isRemoved()&&v.getHealth()>0)){
            var type=Registries.ENTITY_TYPE.getId(e.getType()).toString();
            if(found!=null||!TYPES.contains(type)||e.isAiDisabled())throw new IllegalStateException("Unexpected hostile "+type);
            found=new Mob(e.getUuid().toString(),type,e.getPos());
        }
        return found;
    }
    @Override State read(ServerPlayerEntity p){
        var w=p.getServerWorld();
        return new State(p.interactionManager.getGameMode()==GameMode.SURVIVAL,
                w.getGameRules().getBoolean(GameRules.DO_DAYLIGHT_CYCLE),w.getTimeOfDay()%24000,hostile(p));
    }
    @Override boolean acceptsImage(String name,JsonObject metadata){
        if(!name.equals("night"))return true;
        for(var entry:metadata.getAsJsonArray("world_mob_details")){
            var e=entry.getAsJsonObject();
            if(e.get("id").getAsString().equals(subject.id)&&e.get("type").getAsString().equals(subject.type)&&
                    e.get("health").getAsDouble()>0)return true;
        }
        return false;
    }
    private void record(String name,State s,Mob local,JsonObject metrics){
        var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("survival",s.survival);
        j.addProperty("time",s.time);j.addProperty("cycle",s.cycle);
        j.addProperty("server_id",s.mob==null?"":s.mob.id);j.addProperty("client_id",local==null?"":local.id);
        j.addProperty("type",s.mob==null?"":s.mob.type);
        for(String key:Set.of("encounters_enabled","encounter_checks","hostiles_spawned"))j.add(key,metrics.get(key));
        checks.add(name,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(!s.survival||c.currentScreen!=null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                movement.terrainTransition()||admission!=null&&!admission.complete()||
                !(movement.surface() instanceof GameplayTerrain terrain)||terrain.generation()!=4||terrain.tileCount()!=5)return;
        for(int x=0;x<=4;x++)if(!terrain.hasTile(x,0))throw new IllegalStateException("Missing encounter tile");
        var metrics=blocks.evidence(c);var local=hostile(c.player);
        boolean enabled=metrics.get("encounters_enabled").getAsBoolean();
        int count=metrics.get("encounter_checks").getAsInt(),spawned=metrics.get("hostiles_spawned").getAsInt();
        if(admission==null){
            if(!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
            if(spawned!=0||s.cycle)throw new IllegalStateException("Unexpected encounter or clock change on resume");
            switch(stage){
                case "start"->{
                    if(!enabled||s.time!=6000)throw new IllegalStateException("Enabled daytime checkpoint lost");
                    record("reloaded",s,local,metrics);command(c,"minecome encounters off");next("off");
                }
                case "off"->{
                    if(enabled)return;
                    baseline=count;record(stage,s,local,metrics);command(c,"time set midnight");next("dark");
                }
                case "dark"->{if(s.time==18000)next("disabled");}
                case "disabled"->{
                    if(enabled||count!=baseline||s.time!=18000)throw new IllegalStateException("Disabled encounters still running");
                    if(elapsed()<45||!image(stage))return;
                    record(stage,s,local,metrics);pass(c);
                }
                default->throw new IllegalStateException("Unexpected resume stage");
            }
            return;
        }
        if(!stage.equals("night")&&!stage.equals("saved")&&(s.mob!=null||local!=null||spawned!=0))
            throw new IllegalStateException("Unexpected daytime hostile");
        switch(stage){
            case "start"->{
                if(enabled)throw new IllegalStateException("Encounters enabled by default");
                record(stage,s,local,metrics);command(c,"gamerule doDaylightCycle false");next("clock");
            }
            case "clock"->{if(!s.cycle){command(c,"time set noon");next("noon");}}
            case "noon"->{if(s.time==6000){command(c,"minecome encounters on");next("enable");}}
            case "enable"->{
                if(!enabled)return;
                baseline=count;record("enabled",s,local,metrics);next("quiet");
            }
            case "quiet"->{
                if(s.cycle||s.time!=6000||!enabled)throw new IllegalStateException("Daytime control changed");
                if(elapsed()<45||count-baseline<2)return;
                record(stage,s,local,metrics);command(c,"time set midnight");next("night");
            }
            case "night"->{
                if(s.time!=18000||s.mob==null||local==null||spawned==0)return;
                if(!enabled||s.cycle||spawned!=1||!s.mob.id.equals(local.id)||!s.mob.type.equals(local.type)||
                        !s.mob.id.equals(metrics.get("last_hostile_id").getAsString())||
                        !s.mob.type.equals(metrics.get("last_hostile_type").getAsString()))
                    throw new IllegalStateException("Hostile attribution changed");
                if(subject==null){subject=s.mob;heading=local.feet.add(0,.65,0).subtract(c.player.getEyePos()).normalize();return;}
                if(!subject.id.equals(s.mob.id))throw new IllegalStateException("Hostile replaced before capture");
                if(c.player.getRotationVector().dotProduct(heading)<.999||!image(stage))return;
                record(stage,s,local,metrics);command(c,"time set noon");next("saved");
            }
            case "saved"->{
                if(s.time!=6000)return;
                if(!enabled||s.cycle||spawned!=1)throw new IllegalStateException("Encounter checkpoint changed");
                record(stage,s,local,metrics);pass(c);
            }
            default->throw new IllegalStateException("Unexpected encounter stage");
        }
    }
}

package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.hud.GameplayChainFixture.Scene;
import dev.minecome.terrain.GroundPatch;
import net.minecraft.client.MinecraftClient;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Two real Survival ignitions. Cross the second preparation with the normal death-screen button. */
final class GameplayBlastLifeFixture extends GameplayScenarioFixture<GameplayBlastLifeFixture.Body> {
    private static final List<String> START=List.of("gamemode survival","clear @s",
            "item replace entity @s hotbar.0 with minecraft:tnt 2",
            "item replace entity @s hotbar.1 with minecraft:flint_and_steel");
    private static final List<BlockPos> CELLS=List.of(new BlockPos(2,64,0),new BlockPos(-3,64,0));
    record Body(Scene scene,float health,boolean survival){}
    private GameplayChainHost host;
    private int sent;
    private Set<UUID> ignited=Set.of();

    GameplayBlastLifeFixture(Setup setup){super(setup);}
    @Override void begin(MinecraftClient c)throws IOException{
        if(!setup.save().newlyCreated()||!c.player.isCreative()||!blocks.ownedBlocks().isEmpty()||
                !(movement.surface() instanceof GroundPatch patch)||!patch.wide())
            throw new IllegalStateException("Blast respawn needs a new standalone patch");
        host=new GameplayChainHost(setup.directory(),setup.identity(),setup.save().id().toString(),patch);
    }
    @Override Body read(ServerPlayerEntity p){
        return new Body(Scene.read(p,false,CELLS),p.getHealth(),!p.isCreative()&&!p.isSpectator());
    }
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofCenter(CELLS.getFirst()).subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return "host="+host.evidence()+" tnt="+blocks.evidence(c).get("tnt");}
    @Override boolean expectsRespawn(){return stage.equals("reborn");}
    @Override void inputTick(MinecraftClient c)throws IOException{
        // beforeTick validates the new local player before entering this method.
        if(expectsRespawn()&&host.awaitingRespawn()&&c.player.isAlive())host.replacedPlayer();
        try{host.tick();}
        catch(IOException e){
            var button=GameplayRespawnFixture.respawnButton(c);
            throw new IOException(e.getMessage()+" at "+stage+" screen="+c.currentScreen+" alive="+c.player.isAlive()+
                    " deathPending="+movement.deathPending()+" button="+(button!=null&&button.active)+
                    " client="+Scene.read(c.player,false,CELLS)+" host="+host.evidence(),e);
        }
    }
    private void record(String name,MinecraftClient c,Body state,Scene local){
        var j=new JsonObject();j.addProperty("health",state.health);j.addProperty("tick",tick);
        j.addProperty("server_active",state.scene.fuses().size());j.addProperty("client_active",local.fuses().size());
        j.add("host",host.evidence());j.add("tnt",blocks.evidence(c).get("tnt").deepCopy());checks.add(name,j);
    }
    @Override void advance(MinecraftClient c,Body state){
        if(sent<START.size()){command(c,START.get(sent++));next("build");return;}
        var remote=state.scene;var local=Scene.read(c.player,false,CELLS);
        if(!state.survival||c.player.isCreative()||remote.mask()!=local.mask())return;
        // The death screen can stop tracking nearby entities. Validate
        // the held server charge and ensure no other client charge exists.
        if(stage.equals("death")){
            if(!host.awaitingRespawn()||state.health>0||c.player.isAlive()||!movement.deathPending()||
                    remote.fuses().size()!=1||!ignited.containsAll(remote.fuses().keySet())||
                    !remote.fuses().keySet().containsAll(local.fuses().keySet()))return;
            if(!clickRespawn(c))return;
            record("death",c,state,local);next("reborn");return;
        }
        if(!remote.fuses().keySet().equals(local.fuses().keySet()))return;
        if(c.currentScreen!=null||!c.player.isAlive()||state.health<=0)return;
        switch(stage){
            case "build" -> {
                if(remote.slot()!=0||local.slot()!=0||!remote.equipped()||!local.equipped())return;
                use(c,Vec3d.ofBottomCenter(CELLS.getFirst()),true);next("other");
            }
            case "other" -> {
                if(remote.mask()!=1||blocks.ownedBlocks().size()!=1)return;
                use(c,Vec3d.ofBottomCenter(CELLS.getLast()),true);next("armed");
            }
            case "armed" -> {
                if(remote.mask()!=3||blocks.ownedBlocks().size()!=2||!image("armed"))return;
                key(c,'2');next("light");
            }
            case "light" -> {
                if(remote.slot()!=1||local.slot()!=1)return;
                use(c,Vec3d.ofCenter(CELLS.getFirst()),false);next("stagger");
            }
            case "stagger" -> {
                // Allow time for the vanilla death screen's respawn cooldown.
                if(elapsed()<56||remote.mask()!=2||remote.fuses().size()!=1)return;
                use(c,Vec3d.ofCenter(CELLS.getLast()),false);next("lit");
            }
            case "lit" -> {
                if(remote.mask()!=0||remote.fuses().size()!=2||!blocks.ownedBlocks().isEmpty())return;
                ignited=Set.copyOf(remote.fuses().keySet());record("lit",c,state,local);next("death");
            }
            case "reborn" -> {
                if(!host.finished(2)||!remote.fuses().isEmpty()||movement.deathPending()||movement.respawnPending())return;
                next("clear");
            }
            case "clear" -> {
                var t=blocks.evidence(c).getAsJsonObject("tnt");
                if(!remote.fuses().isEmpty()||remote.mask()!=0||!blocks.ownedBlocks().isEmpty()||
                        t.get("active").getAsInt()!=0||t.get("paused_fuses").getAsInt()!=0)
                    throw new IllegalStateException("Charge remained after respawn "+t);
                if(elapsed()<24||!image("returned"))return;
                var ids=new com.google.gson.JsonArray();
                ignited.stream().map(id->id.toString().replace("-","")).sorted().forEach(ids::add);
                checks.add("ignited",ids);record("returned",c,state,local);pass(c);
            }
            default -> throw new IllegalStateException("Unexpected blast stage");
        }
    }
}

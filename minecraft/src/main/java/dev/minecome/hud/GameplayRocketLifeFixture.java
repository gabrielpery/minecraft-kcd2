package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** Crossbow burst already at its hit point when the Survival player respawns.
 * The isolated peer withholds the first grant until the replacement is real. */
final class GameplayRocketLifeFixture extends GameplayScenarioFixture<GameplayRocketLifeFixture.State> {
    private static final List<String> LOAD=List.of("gamemode survival","clear @s",
            "item replace entity @s hotbar.1 with minecraft:crossbow[charged_projectiles=[{id:\"minecraft:firework_rocket\",count:1,components:{fireworks:{flight_duration:1,explosions:[{shape:\"small_ball\",colors:[I;16724016],has_trail:true}]}}}]]");
    private final GameplayRocketPeer peer;
    private int sent;
    record State(GameplayRocketFixture.Scene scene,int uses,float health,Vec3d look,boolean survival){}
    GameplayRocketLifeFixture(Setup setup){
        super(setup);peer=new GameplayRocketPeer(setup);
        heading=new Vec3d(1,0,.16).normalize();
    }
    @Override void publishServices(long seq)throws Exception{peer.step(seq);}
    @Override State read(ServerPlayerEntity p){
        return new State(GameplayRocketFixture.Scene.read(p),p.getStatHandler().getStat(Stats.USED,Items.CROSSBOW),
                p.getHealth(),p.getRotationVector(),!p.isCreative()&&!p.isSpectator());
    }
    @Override boolean expectsRespawn(){return stage.equals("reborn");}
    @Override void inputTick(MinecraftClient c){
        if(stage.equals("death")&&!c.player.isAlive())peer.seen=true;
        if(expectsRespawn()&&c.player.isAlive())peer.replaced=true;
    }
    @Override String detail(MinecraftClient c){
        return "holding="+peer.holdingBurst+" rebound="+peer.replaced+" peer="+peer.evidence()+
                " client="+GameplayRocketFixture.Scene.read(c.player)+" ranged="+blocks.evidence(c).get("ranged_use");
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        return meta.get("projectile_render_count").getAsInt()==(name.equals("flight")?1:0);
    }
    @Override void advance(MinecraftClient c,State s){
        if(sent<LOAD.size()){command(c,LOAD.get(sent++));next("aim");return;}
        var v=s.scene;var local=GameplayRocketFixture.Scene.read(c.player);
        if(!s.survival||c.player.isCreative())return;
        switch(stage){
            case "aim" -> {
                if(elapsed()<6||c.currentScreen!=null||v.slot()!=0||local.slot()!=0||v.loaded()!=2||local.loaded()!=2||
                        !GameplayProjectiles.readyForDraw(c)||!blocks.itemKeyReady(c)||s.look.dotProduct(heading)<.999)return;
                key(c,'2'); // Select and fire in the very same client tick.
                use(c,c.player.getEyePos().add(heading.multiply(3)),false);next("flight");
            }
            case "flight" -> {
                if(elapsed()>10&&s.uses==0)throw new IllegalStateException("Lost same-tick crossbow click "+detail(c));
                if(s.uses!=1||v.live()!=1||local.live()!=1||!image("flight"))return;
                if(peer.holdingBurst||peer.seen)throw new IllegalStateException("Rocket reached its target before death");
                checks.addProperty("died_in_flight",true);
                command(c,"kill @s");next("death");
            }
            case "death" -> {
                if(!peer.holdingBurst||s.health>0||c.player.isAlive()||v.live()!=1||
                        !movement.deathPending()||!clickRespawn(c))return;
                checks.addProperty("waiting_at_respawn",true);next("reborn");
            }
            case "reborn" -> {
                var proof=peer.evidence();
                if(!peer.replaced||!proof.has("commits")||proof.get("commits").getAsInt()!=1||
                        movement.deathPending()||movement.respawnPending()||c.currentScreen!=null||
                        !c.player.isAlive()||s.health<=0||v.live()!=0||local.live()!=0||elapsed()<12||!image("returned"))return;
                checks.addProperty("remaining",v.live());checks.addProperty("uses",s.uses);
                checks.addProperty("health",s.health);checks.add("peer",proof);pass(c);
            }
            default -> throw new IllegalStateException("Unexpected rocket stage "+stage);
        }
    }
}

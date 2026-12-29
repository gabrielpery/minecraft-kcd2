package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayCombatProtocol;
import dev.minecome.gameplay.GameplayCombatSnapshot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;

/** One stationary simulated KCD2 actor. The only accepted damage message is
 * the one produced by the integrated server's actual spin collision. */
final class GameplayRiptidePeer {
    private final GameplayScenarioFixture.Setup setup;
    private volatile JsonObject accepted;
    GameplayRiptidePeer(GameplayScenarioFixture.Setup setup){
        this.setup=setup;
        if(!"riptide-hit".equals(setup.mode())||!setup.mode().equals(System.getProperty("minecome.gameplayFixture"))||
                !Boolean.getBoolean("minecome.gameplayStandalone")||!setup.save().newlyCreated())
            throw new IllegalArgumentException("Riptide contact requires an isolated new world");
    }
    JsonObject hit(){return accepted;}
    void step(long sequence)throws Exception{
        var dir=setup.directory();var ground=setup.movement().surface();
        var position=GameplayCombatProtocol.toHost(new GameplayCombatProtocol.Point(4.7,64,-1),ground);
        var input=GameplayCombatSnapshot.read(dir.resolve("combat.json"));
        if(input!=null){
            var data=JsonParser.parseString(input).getAsJsonObject();
            var keys=GameplayCombatProtocol.identity(setup.identity(),setup.save().id().toString(),ground,"minecome_gameplay_combat_guest_v1");
            for(var field:keys.entrySet())if(!field.getValue().equals(data.get(field.getKey())))throw new IOException("Combat session changed");
            if(!data.get("hit").isJsonNull()){
                var hit=data.getAsJsonObject("hit");
                if(hit.get("seq").getAsLong()!=1||hit.get("token").getAsInt()!=72||
                        !hit.get("riptide").getAsBoolean()||!"minecraft:trident".equals(hit.get("weapon").getAsString())||
                        hit.get("source_seq").getAsLong()>=sequence||hit.get("damage_mc").getAsDouble()<=0||
                        accepted!=null&&!accepted.equals(hit))
                    throw new IOException("Unexpected, duplicated or changed spin payload");
                if(accepted==null){
                    Files.writeString(dir.resolve("riptide-hit.json"),input,StandardOpenOption.CREATE_NEW);
                    accepted=hit;
                }
            }
        }
        var payload=GameplayCombatProtocol.identity(setup.identity(),setup.save().id().toString(),ground,"minecome_gameplay_combat_host_v1");
        payload.addProperty("seq",sequence);payload.addProperty("utc_ms",System.currentTimeMillis());
        var actor=new JsonObject();actor.addProperty("token",72);
        actor.addProperty("x",position.x());actor.addProperty("y",position.y());actor.addProperty("z",position.z());
        actor.addProperty("width",.9);actor.addProperty("height",1.85);actor.addProperty("max_health",100);
        actor.addProperty("health",accepted==null?100:100-accepted.get("damage_fraction").getAsDouble()*100);
        actor.addProperty("alive",true);var actors=new JsonArray();actors.add(actor);
        payload.add("actors",actors);payload.add("hurts",new JsonArray());payload.addProperty("hit_ack",accepted==null?0:1);
        var tmp=dir.resolve("riptide-host.tmp");
        Files.writeString(tmp,payload.toString());
        HudFixtureCameraFiles.replace(tmp,dir.resolve("host-combat.json"));
    }
}

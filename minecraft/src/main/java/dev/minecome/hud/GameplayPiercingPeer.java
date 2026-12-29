package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayCombatProtocol;
import dev.minecome.gameplay.GameplayCombatSnapshot;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Standalone file peer. The real arrow tick decides which synthetic contacts
 * take damage, including the contact behind the fixture's Minecraft wall. */
final class GameplayPiercingPeer {
    private record Segment(String profile,int number,int firstToken,int hits,double end,double... fractions){}
    private static final List<Segment> SCRIPT=List.of(
            new Segment("pierce1",1,1,2,1,.24,.52,.85),
            new Segment("pierce4",1,4,2,1,.35,.8),
            new Segment("pierce4",2,6,1,.78,.27),
            new Segment("pierce2",1,7,1,1,.28,.89));

    private final GameplayScenarioFixture.Setup setup;
    private final Set<String> launches=new HashSet<>();
    private final JsonArray ids=new JsonArray(),segments=new JsonArray();
    private JsonObject lastTrace;
    private String lastMessage;
    private int impacts;

    GameplayPiercingPeer(GameplayScenarioFixture.Setup setup){
        if(!"piercing".equals(setup.mode())||!setup.mode().equals(System.getProperty("minecome.gameplayFixture"))||
                !Boolean.getBoolean("minecome.gameplay")||!Boolean.getBoolean("minecome.gameplayStandalone")||
                !Boolean.getBoolean("minecome.gameplayCombat")||!Boolean.getBoolean("minecome.gameplayWorldBlocks"))
            throw new IllegalArgumentException("Piercing peer requires the standalone combat scenario");
        this.setup=setup;
    }
    private JsonObject header(String kind,long sequence){
        var j=GameplayCombatProtocol.identity(setup.identity(),setup.save().id().toString(),setup.movement().surface(),kind);
        j.addProperty("seq",sequence);j.addProperty("utc_ms",System.currentTimeMillis());return j;
    }
    private boolean send(String file,JsonObject value)throws Exception{
        var path=setup.directory().resolve(file);var temp=path.resolveSibling(file+".fixture.tmp");
        Files.writeString(temp,value.toString());
        return HudFixtureCameraFiles.replace(temp,path);
    }
    void step(long sequence)throws Exception{
        var state=header("minecome_gameplay_combat_host_v1",sequence);
        state.add("actors",new JsonArray());state.add("hurts",new JsonArray());state.addProperty("hit_ack",0);
        send("host-combat.json",state);
        var text=GameplayCombatSnapshot.read(setup.directory().resolve("projectiles.json"));
        if(text==null||text.equals(lastMessage))return;
        var message=JsonParser.parseString(text).getAsJsonObject();
        var expected=GameplayCombatProtocol.identity(setup.identity(),setup.save().id().toString(),setup.movement().surface(),
                "minecome_gameplay_projectiles_guest_v1");
        for(var entry:expected.entrySet())if(!entry.getValue().equals(message.get(entry.getKey())))
            throw new IOException("Piercing identity changed: "+entry.getKey());
        long next=message.get("seq").getAsLong();
        if(next!=segments.size()+impacts+1||impacts>=SCRIPT.size())throw new IOException("Unexpected piercing sequence "+next);
        var plan=SCRIPT.get(impacts);
        boolean trace=segments.size()==impacts;
        var q=message.getAsJsonObject("request");
        String shot=q.get("projectile").getAsString();
        if(!shot.matches("[0-9a-f]{32}")||!q.get("operation").getAsString().equals(trace?"trace":"impact")||
                !plan.profile().equals(q.get("profile").getAsString())||q.get("segment").getAsDouble()!=plan.number()||
                q.has("motion")||q.get("actor_token").getAsDouble()!=0||q.get("damage_mc").getAsDouble()!=0||
                q.get("damage_fraction").getAsDouble()!=0)throw new IOException("Unexpected piercing request "+q);
        var reply=new JsonObject();
        for(String field:List.of("operation","projectile","segment","actor_token"))reply.add(field,q.get(field));
        for(String field:List.of("actor","before","after"))reply.add(field,JsonNull.INSTANCE);
        reply.addProperty("reason","");
        reply.add("contact",q.get("to"));
        boolean wall=trace&&plan.end()<1;
        var normal=new JsonObject();normal.addProperty("x",wall?-1:0);normal.addProperty("y",0);normal.addProperty("z",0);
        reply.add("normal",normal);
        if(trace)trace(plan,q,reply);else impact(plan,q,reply);
        var answer=header("minecome_gameplay_projectiles_host_v1",next);
        answer.add("request_utc_ms",message.get("utc_ms"));answer.add("reply",reply);
        if(send("host-projectiles.json",answer))recordReply(text,q,reply,trace);
    }

    private static JsonObject along(JsonObject from,JsonObject to,double fraction)throws IOException{
        var point=new JsonObject();
        for(String axis:List.of("x","y","z")){
            double a=from.get(axis).getAsDouble(),b=to.get(axis).getAsDouble();
            double coordinate=a+(b-a)*fraction;
            if(!Double.isFinite(coordinate))throw new IOException("Invalid piercing ray");
            point.addProperty(axis,coordinate);
        }
        return point;
    }
    private void trace(Segment plan,JsonObject q,JsonObject reply)throws IOException{
        String shot=q.get("projectile").getAsString();
        var from=q.getAsJsonObject("from");var to=q.getAsJsonObject("to");
        if(q.has("targets")||!(to.get("x").getAsDouble()>from.get("x").getAsDouble()))
            throw new IOException("Expected eastbound piercing trace");
        if(plan.number()==1){
            if(launches.contains(shot))throw new IOException("Repeated piercing launch");
        }else if(!q.get("projectile").equals(lastTrace.get("projectile"))||!from.equals(lastTrace.get("to")))
            throw new IOException("Piercing continuation changed projectile or starting point");
        // Only the first arrow ends locally after a clear ray before the next launch.
        if(q.has("retired")&&(impacts!=1||q.getAsJsonArray("retired").size()!=1||
                !q.getAsJsonArray("retired").get(0).equals(lastTrace.get("projectile"))))
            throw new IOException("Unexpected piercing retirement");
        reply.addProperty("result",plan.end()<1?"scenery":"clear");
        if(plan.end()<1)reply.add("contact",along(from,to,plan.end()));
        var contacts=new JsonArray();
        for(double fraction:plan.fractions()){
            var point=along(from,to,fraction);
            // Host Z is up. Place the near face on the ray and the feet below it.
            var actor=new JsonObject();actor.addProperty("token",plan.firstToken()+contacts.size());
            actor.addProperty("x",point.get("x").getAsDouble()+.3);actor.add("y",point.get("y"));
            actor.addProperty("z",from.get("z").getAsDouble()-1.5);
            actor.addProperty("width",.6);actor.addProperty("height",1.8);
            actor.addProperty("health",100);actor.addProperty("max_health",100);actor.addProperty("alive",true);
            var contact=new JsonObject();contact.add("actor",actor);contact.add("contact",point);contacts.add(contact);
        }
        reply.add("contacts",contacts);
    }
    private void impact(Segment plan,JsonObject q,JsonObject reply)throws IOException{
        if(q.has("retired")||!q.has("targets")||q.getAsJsonArray("targets").size()!=plan.hits())
            throw new IOException("Piercing impact count differs: "+q);
        for(String key:List.of("projectile","from","to"))if(!lastTrace.get(key).equals(q.get(key)))
            throw new IOException("Piercing impact changed "+key);
        var outcomes=new JsonArray();
        for(var entry:q.getAsJsonArray("targets")){
            var target=entry.getAsJsonObject();
            int token=plan.firstToken()+outcomes.size();
            double damage=target.get("damage_mc").getAsDouble(),fraction=target.get("damage_fraction").getAsDouble();
            if(target.get("actor_token").getAsDouble()!=token||!(damage>0&&damage<=1000&&Math.abs(damage/20-fraction)<=1e-6))
                throw new IOException("Unexpected piercing target or damage: "+target);
            var outcome=new JsonObject();outcome.addProperty("actor_token",token);
            outcome.addProperty("result","damaged");outcome.addProperty("reason","");
            outcome.addProperty("before",100);outcome.addProperty("after",Math.max(0,100-damage*5));
            outcomes.add(outcome);
        }
        reply.addProperty("result","applied");reply.add("outcomes",outcomes);
    }

    // One worker publishes replies. Only committed observations cross to the client.
    private synchronized void recordReply(String text,JsonObject q,JsonObject reply,boolean trace){
        lastMessage=text;
        if(trace){
            lastTrace=q;launches.add(q.get("projectile").getAsString());
            var segment=q.deepCopy();
            for(String field:List.of("result","contact","contacts"))segment.add(field,reply.get(field));
            segments.add(segment);
        }else{
            var segment=segments.get(impacts++).getAsJsonObject();
            segment.add("targets",q.get("targets"));segment.add("outcomes",reply.get("outcomes"));
            for(var entry:q.getAsJsonArray("targets"))ids.add(entry.getAsJsonObject().get("actor_token").getAsInt());
        }
    }
    synchronized JsonObject evidence(){
        var j=new JsonObject();j.addProperty("synthetic_host",true);j.addProperty("launches",launches.size());
        j.addProperty("traces",segments.size());j.addProperty("impacts",impacts);j.addProperty("hits",ids.size());
        j.add("ids",ids.deepCopy());j.add("segments",segments.deepCopy());return j;
    }
}

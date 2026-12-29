package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayCombatProtocol;
import dev.minecome.gameplay.GameplayCombatSnapshot;
import dev.minecome.gameplay.GameplayMode;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/** Isolated host for real thrown-item ticks. Operates only on the worker's
 * fixture directory. Emits clear traces and, on request, one wall in the
 * middle of the first projectile's second segment. Never reports damage. */
final class GameplayThrowPeer {
    private final GameplayScenarioFixture.Setup setup;
    private final boolean wall;
    private final Map<String,Integer> segments=new HashMap<>();
    private final Map<String,String> profiles=new HashMap<>();
    private final java.util.Set<String> active=new java.util.HashSet<>();
    private long trace;
    GameplayThrowPeer(GameplayScenarioFixture.Setup setup,boolean wall){
        if(!GameplayMode.throwingScenario(System.getProperties())||
                !setup.mode().equals(System.getProperty("minecome.gameplayFixture")))
            throw new IllegalArgumentException("Throw peer requires the standalone scenario");
        this.setup=setup;this.wall=wall;
    }
    private JsonObject header(String kind,long sequence){
        var j=GameplayCombatProtocol.identity(setup.identity(),setup.save().id().toString(),setup.movement().surface(),kind);
        j.addProperty("seq",sequence);j.addProperty("utc_ms",System.currentTimeMillis());return j;
    }
    private boolean send(String file,JsonObject j)throws Exception{
        var path=setup.directory().resolve(file);var temp=path.resolveSibling(file+".fixture.tmp");
        Files.writeString(temp,j.toString());
        return HudFixtureCameraFiles.replace(temp,path);
    }
    void step(long sequence)throws Exception{
        var state=header("minecome_gameplay_combat_host_v1",sequence);
        state.add("actors",new JsonArray());state.add("hurts",new JsonArray());state.addProperty("hit_ack",0);
        send("host-combat.json",state);
        var text=GameplayCombatSnapshot.read(setup.directory().resolve("projectiles.json"));
        if(text==null)return;
        var message=JsonParser.parseString(text).getAsJsonObject();
        long next=message.get("seq").getAsLong();
        if(next==trace)return;
        if(next!=trace+1)throw new IOException("Out-of-order projectile segment");
        var expected=GameplayCombatProtocol.identity(setup.identity(),setup.save().id().toString(),setup.movement().surface(),
                "minecome_gameplay_projectiles_guest_v1");
        for(var entry:expected.entrySet())if(!entry.getValue().equals(message.get(entry.getKey())))
            throw new IOException("Throw identity changed: "+entry.getKey());
        var q=message.getAsJsonObject("request");
        String shot=q.get("projectile").getAsString();int segment=q.get("segment").getAsInt();
        if(!q.get("operation").getAsString().equals("trace")||q.get("damage_mc").getAsDouble()!=0||
                q.get("actor_token").getAsInt()!=0||!shot.matches("[0-9a-f]{32}")||
                segment!=segments.getOrDefault(shot,0)+1)throw new IOException("Unexpected attack or repeated segment");
        if(setup.mode().equals("volley-reopen"))throw new IOException("Saved arrow reopened a native flight");
        boolean volley=setup.mode().equals("volley");
        if(volley&&(q.has("profile")||q.has("motion")||segment!=1||segments.size()>=GameplayVolleyFixture.COUNT+1))
            throw new IOException("Unexpected range arrow, repeated flight or motion");
        String profile=volley?"arrow":q.get("profile").getAsString();
        var retired=new java.util.HashSet<String>();
        if(q.has("retired")){
            if(segment!=1||!q.get("retired").isJsonArray())throw new IOException("Retired flights outside launch");
            for(var old:q.getAsJsonArray("retired"))
                if(!active.contains(old.getAsString())||!retired.add(old.getAsString()))
                    throw new IOException("Unknown or repeated flight retirement");
            if(retired.isEmpty())throw new IOException("Empty flight retirement");
        }
        if(segment>1&&!active.contains(shot))throw new IOException("Flight already ended");
        if(segment==1){
            if(active.size()-retired.size()>=16)throw new IOException("Native flight capacity exhausted");
            if(setup.mode().equals("range")&&segments.size()>=20)throw new IOException("Extra range shot");
            if(setup.mode().equals("target")&&segments.size()>=2)throw new IOException("Extra target shot");
            String launchType=setup.mode().equals("throwing")?switch(segments.size()){
                case 0,1 -> "throw";
                case 2 -> "potion";
                case 3 -> "experience";
                default -> throw new IOException("Unexpected extra projectile");
            }:setup.mode().equals("curing")?"potion":volley?"arrow":"throw";
            if(setup.mode().equals("curing")&&!segments.isEmpty())throw new IOException("Unexpected second splash");
            if(!launchType.equals(profile))throw new IOException("Incorrect projectile launch type");
            if(q.has("motion")){
                var m=q.getAsJsonObject("motion");
                double x=m.get("x").getAsDouble(),y=m.get("y").getAsDouble(),z=m.get("z").getAsDouble();
                if(!(x*x+y*y<=.160000001&&Math.abs(z)<=.65))throw new IOException("Incorrect launch motion");
            }
            profiles.put(shot,launchType);
        }else if(!profile.equals(profiles.get(shot))||q.has("motion"))
            throw new IOException("Projectile profile changed after launch");
        boolean hit=wall&&next==2&&segment==2;
        var from=q.getAsJsonObject("from");var at=q.getAsJsonObject("to").deepCopy();
        var normal=new JsonObject();
        for(String axis:new String[]{"x","y","z"}){
            normal.addProperty(axis,hit&&axis.equals("x")?1:0);
            if(hit)at.addProperty(axis,(at.get(axis).getAsDouble()+from.get(axis).getAsDouble())*.5);
        }
        var reply=new JsonObject();reply.addProperty("operation","trace");reply.addProperty("projectile",shot);
        reply.addProperty("segment",segment);reply.addProperty("result",hit?"scenery":"clear");
        reply.addProperty("reason","");reply.addProperty("actor_token",0);
        reply.add("contact",at);reply.add("normal",normal);
        for(String key:new String[]{"actor","before","after"})reply.add(key,JsonNull.INSTANCE);
        var answer=header("minecome_gameplay_projectiles_host_v1",next);
        answer.add("request_utc_ms",message.get("utc_ms"));answer.add("reply",reply);
        if(send("host-projectiles.json",answer)){
            active.removeAll(retired);
            if(hit)active.remove(shot);else active.add(shot);
            segments.put(shot,segment);trace=next;
        }
    }
}

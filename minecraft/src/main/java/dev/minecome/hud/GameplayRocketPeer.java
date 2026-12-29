package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayCombatProtocol;
import dev.minecome.gameplay.GameplayCombatSnapshot;
import dev.minecome.gameplay.GameplayMode;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

/** Only provides the other game's visibility and acknowledgements. Minecraft
 * owns each firework's lifetime, collision, explosion and damage calculation. */
final class GameplayRocketPeer {
    private static final int[] STARS={1,2,1,0,1,1,1,1};
    private final GameplayScenarioFixture.Setup setup;
    private final List<String> shots=new ArrayList<>();
    private final Map<String,JsonObject> previous=new HashMap<>();
    private final Map<String,JsonObject> prepared=new HashMap<>();
    private final Map<String,JsonObject> pinned=new HashMap<>();
    private final Set<String> retired=new HashSet<>();
    private final JsonArray hits=new JsonArray(),events=new JsonArray();
    private long traces,blasts,flightAt;
    private final boolean acrossLife;
    volatile boolean seen,holdingBurst,replaced;
    private int commits;
    private volatile String proof="{}";
    GameplayRocketPeer(GameplayScenarioFixture.Setup setup){
        acrossLife="rocket-life".equals(setup.mode());
        if((!acrossLife&&!"rocket".equals(setup.mode()))||!GameplayMode.rocketScenario(System.getProperties()))
            throw new IllegalArgumentException("Rocket peer requires the standalone range");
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
        read("projectiles",traces);
        read("blasts",blasts);
    }
    private void read(String channel,long last)throws Exception{
        var text=GameplayCombatSnapshot.read(setup.directory().resolve(channel+".json"));
        if(text==null)return;
        var j=JsonParser.parseString(text).getAsJsonObject();
        long seq=j.get("seq").getAsLong();
        if(seq==last)return;
        var id=GameplayCombatProtocol.identity(setup.identity(),setup.save().id().toString(),setup.movement().surface(),
                "minecome_gameplay_"+channel+"_guest_v1");
        for(var entry:id.entrySet())if(!entry.getValue().equals(j.get(entry.getKey())))
            throw new IOException("Rocket fixture identity changed");
        if(seq!=last+1)throw new IOException("Skipped "+channel+" sequence");
        var q=j.getAsJsonObject("request");
        var trace="projectiles".equals(channel);
        if(trace&&!seen&&seq==2){
            if(acrossLife)return; // Wait for the actual death before confirming contact.
            if(flightAt==0)flightAt=System.nanoTime();
            if(System.nanoTime()-flightAt<550_000_000L)return;
        }
        if(acrossLife&&!trace&&seq==1&&!replaced){
            // Hold only the prepare receipt. Keep publishing the host heartbeat.
            holdingBurst=true;return;
        }
        var reply=trace?trace(q):blast(q,seq);
        var answer=header("minecome_gameplay_"+channel+"_host_v1",seq);
        answer.add("request_utc_ms",j.get("utc_ms"));answer.add("reply",reply);
        if(!send("host-"+channel+".json",answer))return;
        var event=new JsonObject();event.add("q",q);event.add("r",reply);events.add(event);
        if(trace){
            var shot=q.get("projectile").getAsString();
            if(!previous.containsKey(shot))shots.add(shot);
            previous.put(shot,q);traces=seq;
            if(q.has("retired"))for(var v:q.getAsJsonArray("retired"))
                if(!previous.containsKey(v.getAsString())||!retired.add(v.getAsString()))throw new IOException("Invalid flight retirement");
        }else{
            var shot=q.get("explosion").getAsString();
            if(q.get("operation").getAsString().equals("prepare")){
                prepared.put(shot,q);pinned.put(shot,reply);
            }else{
                for(var v:q.getAsJsonArray("targets"))hits.add(v);commits++;
            }
            blasts=seq;
        }
        var result=new JsonObject();result.addProperty("synthetic_host",true);
        result.addProperty("traces",traces);result.addProperty("launches",shots.size());
        result.addProperty("prepares",prepared.size());result.addProperty("commits",commits);
        result.add("hits",hits);result.addProperty("retired",retired.size());
        if(shots.size()>4)result.addProperty("timer_steps",previous.get(shots.get(4)).get("segment").getAsInt());
        if(shots.size()==8&&prepared.size()==7)result.add("events",events);
        proof=result.toString();
    }
    JsonObject evidence(){return JsonParser.parseString(proof).getAsJsonObject();}
    private static JsonObject along(JsonObject from,JsonObject to,double fraction)throws IOException{
        var point=new JsonObject();
        for(String axis:List.of("x","y","z")){
            double a=from.get(axis).getAsDouble(),b=to.get(axis).getAsDouble();
            double coordinate=a+(b-a)*fraction;
            if(!Double.isFinite(coordinate))throw new IOException("Invalid rocket ray");
            point.addProperty(axis,coordinate);
        }
        return point;
    }
    private static JsonObject actor(int token,JsonObject at,double dx,double dy,String mask){
        var a=new JsonObject();a.addProperty("token",token);
        a.addProperty("x",at.get("x").getAsDouble()+dx);
        a.addProperty("y",at.get("y").getAsDouble()+dy);
        a.addProperty("z",at.get("z").getAsDouble()-1.42);
        a.addProperty("width",.6);a.addProperty("height",1.8);
        a.addProperty("health",100);a.addProperty("max_health",100);a.addProperty("alive",true);
        if(mask!=null)a.addProperty("exposure",mask);
        return a;
    }
    private JsonObject trace(JsonObject q)throws IOException{
        var shot=q.get("projectile").getAsString();
        int step=q.get("segment").getAsInt();
        int i=shots.indexOf(shot);if(i<0)i=shots.size();
        var from=q.getAsJsonObject("from");var to=q.getAsJsonObject("to");
        var old=previous.get(shot);
        if(!"rocket".equals(q.get("profile").getAsString())||!"trace".equals(q.get("operation").getAsString())||
            i>=STARS.length||retired.contains(shot)||prepared.containsKey(shot)||q.has("motion")||q.has("targets")||
            q.get("actor_token").getAsInt()!=0||q.get("damage_mc").getAsDouble()!=0||
            step!=(old==null?1:1+old.get("segment").getAsInt())||old!=null&&!from.equals(old.get("to"))||
            step>(i==4?52:2)||to.get("x").getAsDouble()<=from.get("x").getAsDouble())
            throw new IOException("Unexpected crossbow trace "+q);
        boolean actor=i==0&&step==2,scenery=(i==1||i>=5)&&step==2;
        var r=new JsonObject();
        for(String key:List.of("operation","projectile","segment"))r.add(key,q.get(key));
        r.addProperty("result",actor?"actor":scenery?"scenery":"clear");r.addProperty("reason","");
        r.addProperty("actor_token",actor?1:0);
        var at=actor||scenery?along(from,to,actor?.55:.8):to;
        r.add("contact",at);
        var normal=new JsonObject();normal.addProperty("x",actor||scenery?-1:0);
        normal.addProperty("y",0);normal.addProperty("z",0);
        r.add("normal",normal);r.add("actor",actor?actor(1,at,.600000011920929,0,null):JsonNull.INSTANCE);
        r.add("before",JsonNull.INSTANCE);r.add("after",JsonNull.INSTANCE);
        return r;
    }
    private static double distance(JsonObject a,JsonObject b){
        double v=0;
        for(String axis:List.of("x","y","z")){
            double d=a.get(axis).getAsDouble()-b.get(axis).getAsDouble();v+=d*d;
        }
        return Math.sqrt(v);
    }
    private JsonObject blast(JsonObject q,long seq)throws IOException{
        String shot=q.get("explosion").getAsString();
        int i=shots.indexOf(shot);
        int stars=q.get("firework_stars").getAsInt();
        boolean first=q.get("operation").getAsString().equals("prepare");
        var at=q.getAsJsonObject("center");
        if(i<0||stars!=STARS[i]||stars==0||q.get("power").getAsDouble()!=2.5||
                prepared.containsKey(shot)==first)throw new IOException("Mismatched rocket source "+q);
        var step=previous.get(shot);var from=step.getAsJsonObject("from");var to=step.getAsJsonObject("to");
        if(distance(from,at)+distance(to,at)-distance(from,to)>.0001||
                (i==4?step.get("segment").getAsInt()<41:step.get("segment").getAsInt()!=2))
            throw new IOException("Unexpected firework burst position "+q);
        if(i==0||i==1||i>=5){
            if(distance(at,along(from,to,i==0?.55:.8))>.01)throw new IOException("Native collision moved");
        }
        var r=new JsonObject();
        for(String field:List.of("operation","explosion","owner","center","power","firework_stars"))r.add(field,q.get(field));
        r.addProperty("reason","");r.addProperty("prepare_seq",first?seq:q.get("prepare_seq").getAsLong());
        var actors=new JsonArray();var outcomes=new JsonArray();
        if(first){
            if(q.getAsJsonArray("targets").size()!=0||q.get("prepare_seq").getAsLong()!=0)
                throw new IOException("Burst contained unconfirmed damage");
            if(i==0){
                // Host projectile tests expand a 0.6 m actor by another
                // 0.3f. The blast must see that same actor at the same feet.
                actors.add(actor(1,along(from,to,.55),.600000011920929,0,"11"));
                actors.add(actor(2,at,.5,-1.6,"01"));
            }else if(i==2){
                if(at.get("x").getAsDouble()>122.0001)throw new IOException("Burst went through the Minecraft target");
                // Both have native sight. Only 4 can see through the guest view.
                actors.add(actor(3,at,1.15,0,"11"));actors.add(actor(4,at,-.25,-1.3,"10"));
            }
            r.addProperty("result",actors.size()>0?"prepared":"empty");
        }else{
            var source=prepared.get(shot);var grant=pinned.get(shot);
            if(!source.get("owner").equals(q.get("owner"))||!source.get("center").equals(at)||
                    !grant.get("prepare_seq").equals(q.get("prepare_seq"))||
                    !"commit".equals(q.get("operation").getAsString()))throw new IOException("Burst changed before commit");
            var expected=i==0?new HashSet<>(Set.of(1,2)):i==2?new HashSet<>(Set.of(4)):new HashSet<Integer>();
            if(expected.isEmpty())throw new IOException("Extraneous rocket commit");
            if(acrossLife){
                if(i!=0||!holdingBurst||!replaced)throw new IOException("Unconfirmed life transition");
                expected.clear();
            }
            for(var value:q.getAsJsonArray("targets")){
                var target=value.getAsJsonObject();int token=target.get("actor_token").getAsInt();
                double damage=target.get("damage_mc").getAsDouble();
                if(!expected.remove(token))throw new IOException("Hit a covered, duplicate or unexpected target");
                var a=grant.getAsJsonArray("actors").get((token-1)%2).getAsJsonObject();
                double vanilla=(5+2*stars)*Math.sqrt((5-distance(at,a))/5);
                if(Math.abs(damage-vanilla)>.0001||Math.abs(damage/20-target.get("damage_fraction").getAsDouble())>.00001)
                    throw new IOException("Firework damage "+damage+" differs from "+vanilla);
                var outcome=new JsonObject();
                outcome.addProperty("actor_token",token);outcome.addProperty("result","damaged");outcome.addProperty("reason","");
                outcome.addProperty("before",100);outcome.addProperty("after",100-damage*5);outcomes.add(outcome);
            }
            if(!expected.isEmpty())throw new IOException("Missing firework victims "+expected+" in "+q);
            r.addProperty("result","applied");
        }
        r.add("actors",actors);r.add("outcomes",outcomes);
        return r;
    }
}

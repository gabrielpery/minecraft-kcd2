package dev.minecome.gameplay;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Disposable connected checks only. All three threads share System.nanoTime.
 * A release is the fixture's button event. A draw is a confirmed intermediate
 * sample submitted to the Minecraft world layer, before KCD2 presentation. */
final class GameplayLaunchProbe {
    private static final class Shot {
        final int group;
        final long input,spawn;
        long checked=-1,drawn=-1;
        Shot(int group,long input,long spawn){this.group=group;this.input=input;this.spawn=spawn;}
    }
    private final Map<UUID,Shot> shots=new LinkedHashMap<>();
    private int group,remaining;
    private long input;

    synchronized void release(int rounds,long at){
        remaining=(rounds==1||rounds==3)?rounds:0;
        input=at;group++;
    }
    synchronized void spawned(UUID id,long at){
        if(remaining==0||at-input<0||at-input>250_000_000L||shots.size()>=16||shots.containsKey(id))return;
        shots.put(id,new Shot(group,input,at));remaining--;
    }
    synchronized void checked(UUID id,long at){
        var shot=shots.get(id);
        if(shot!=null&&shot.checked<0&&at-shot.spawn>=0)shot.checked=at-shot.input;
    }
    synchronized void drawn(UUID id,long at){
        var shot=shots.get(id);
        if(shot!=null&&shot.checked>=0&&shot.drawn<0&&at-shot.input>=shot.checked)shot.drawn=at-shot.input;
    }
    synchronized JsonArray report(){
        var samples=new JsonArray();
        shots.forEach((id,s)->{
            var row=new JsonObject();
            row.addProperty("group",s.group);row.addProperty("projectile",id.toString().replace("-",""));
            row.addProperty("spawn_ms",(s.spawn-s.input)/1e6);
            if(s.checked>=0)row.addProperty("collision_consumed_ms",s.checked/1e6);
            // A nearby target can consume the arrow before even one draw.
            if(s.drawn>=0)row.addProperty("first_draw_ms",s.drawn/1e6);
            samples.add(row);
        });
        return samples;
    }
}

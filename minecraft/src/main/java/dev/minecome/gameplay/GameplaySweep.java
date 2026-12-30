package dev.minecome.gameplay;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** One approved primary snapshot. A failed damage call can never be retried
 * on a duplicate actor or converted into a hit by a newer host sample. */
final class GameplaySweep {
    record Result(boolean accepted,float applied) {
        static final Result MISSED=new Result(false,0);
        boolean damaged(){return accepted&&Float.isFinite(applied)&&applied>0&&applied<=1000;}
    }
    record Delta(int token,float damage){}
    private final GameplayCombatProtocol.Snapshot sample;
    private final Set<Integer> attempted=new HashSet<>();
    private final List<Delta> hits=new ArrayList<>();
    GameplaySweep(GameplayCombatProtocol.Snapshot sample,int primary){
        this.sample=sample;
        attempted.add(primary);
    }
    boolean secondary(int token,long now,Predicate<GameplayCombatProtocol.Actor> eligible,Supplier<Result> damage){
        if(hits.size()>=7||!sample.fresh(now)||token<1||token>GameplayCombatProtocol.MAX_ACTOR_TOKEN||!attempted.add(token))return false;
        for(var actor:sample.actors()){
            if(actor.token()!=token)continue;
            if(!actor.alive()||!eligible.test(actor))return false;
            var result=damage.get();
            if(result.damaged())hits.add(new Delta(token,result.applied()));
            return result.accepted();
        }
        return false;
    }
    List<Delta> hits(){return List.copyOf(hits);}
    static JsonArray json(List<Delta> hits){
        var result=new JsonArray();
        for(var hit:hits){
            var row=new JsonObject();
            row.addProperty("token",hit.token());
            row.addProperty("damage_mc",hit.damage());
            row.addProperty("damage_fraction",hit.damage()/20.0);
            result.add(row);
        }
        return result;
    }
}

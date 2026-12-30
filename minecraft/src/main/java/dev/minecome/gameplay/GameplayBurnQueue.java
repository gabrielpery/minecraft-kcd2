package dev.minecome.gameplay;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Server thread only, except for the immutable in-flight batch and diagnostic
 * snapshots. No timers simulate fire. Each row comes from one successful
 * LivingEntity damage callback on an already ignited, unsaved actor.
 */
final class GameplayBurnQueue {
    private static final int MAX_ROWS=8, HISTORY=24;
    private static final Pattern MELEE=Pattern.compile("s(?:[1-9][0-9]{0,6}|10000000)");
    private static final Pattern ARROW=Pattern.compile("a[0-9a-f]{32}");
    record Tick(int token,String source,int remaining,float damage,int serverTick){
        Tick{
            if(token<=0||token>GameplayCombatProtocol.MAX_ACTOR_TOKEN||source==null||
                !(MELEE.matcher(source).matches()||ARROW.matcher(source).matches())||
                remaining<20||remaining%20!=0||remaining>(source.charAt(0)=='s'?140:80)||
                !Float.isFinite(damage)||damage<=0||damage>1)
                throw new IllegalArgumentException("Invalid measured fire tick");
        }
        JsonObject json(boolean diagnostic){
            var row=new JsonObject();
            row.addProperty("token",token);row.addProperty("source",source);
            row.addProperty("remaining",remaining);row.addProperty("damage_mc",damage);
            row.addProperty("damage_fraction",damage/20.0);
            if(diagnostic)row.addProperty("server_tick",serverTick);
            return row;
        }
    }
    private record Entry(long sample,long utc,Tick tick){}
    record Batch(long seq,long sample,List<Tick> ticks){
        Batch{ticks=List.copyOf(ticks);}
        JsonObject json(boolean diagnostic){
            var obj=new JsonObject();obj.addProperty("seq",seq);obj.addProperty("source_seq",sample);
            var rows=new JsonArray();for(var tick:ticks)rows.add(tick.json(diagnostic));
            obj.add("rows",rows);return obj;
        }
    }
    private final ArrayDeque<Entry> waiting=new ArrayDeque<>();
    private volatile int staged;
    private volatile long acknowledged,published,delivered,dropped;
    private volatile double damage;
    private volatile Batch pending;
    private volatile List<Batch> recent=List.of();

    private static boolean includes(GameplayCombatProtocol.Snapshot sample,int token){
        for(var actor:sample.actors())if(actor.token()==token)return actor.alive();
        return false;
    }
    void record(GameplayCombatProtocol.Snapshot sample,long now,Tick tick){
        if(sample==null||!sample.fresh(now)||now-sample.utc()>300||!includes(sample,tick.token())||waiting.size()>=MAX_ROWS){
            dropped++;return;
        }
        waiting.addLast(new Entry(sample.seq(),sample.utc(),tick));
        staged=waiting.size();
    }
    // A published batch may already have been applied. Do not reuse its ID,
    // withdraw it or combine it with later damage while its ACK is in flight.
    void discardWaiting(){
        dropped+=waiting.size();waiting.clear();staged=0;
    }
    Batch pending(){return pending;}
    boolean busy(){return pending!=null||staged>0;}
    boolean flush(GameplayCombatProtocol.Snapshot sample,long now){
        long ack=sample.burnAck();
        if(ack<acknowledged||ack>published)throw new IllegalStateException("Fire acknowledgement replay or future");
        if(pending!=null&&pending.seq()==ack){acknowledged=ack;pending=null;}
        if(ack!=acknowledged)throw new IllegalStateException("Unexpected fire acknowledgement");
        if(pending!=null||waiting.isEmpty())return false;
        long seq=0;
        var ticks=new ArrayList<Tick>();
        while(!waiting.isEmpty()){
            var entry=waiting.getFirst();
            if(!ticks.isEmpty()&&seq!=entry.sample())break;
            waiting.removeFirst();
            var tick=entry.tick();
            if(now<entry.utc()-50||now-entry.utc()>300||!includes(sample,tick.token())||
                    ticks.stream().anyMatch(t->t.token()==tick.token())){
                dropped++;continue;
            }
            seq=entry.sample();ticks.add(tick);damage+=tick.damage();
        }
        staged=waiting.size();
        if(ticks.isEmpty())return false;
        if(published>=10_000_000L)throw new IllegalStateException("Fire sequence exhausted");
        var packet=new Batch(++published,seq,ticks);
        delivered+=ticks.size();
        var log=new ArrayList<>(recent);
        if(log.size()==HISTORY)log.removeFirst();
        log.add(packet);recent=List.copyOf(log);
        pending=packet;
        return true;
    }
    JsonObject evidence(){
        var result=new JsonObject();
        result.addProperty("packets",published);result.addProperty("ack",acknowledged);
        result.addProperty("ticks",delivered);result.addProperty("damage_mc",damage);
        result.addProperty("dropped",dropped);result.addProperty("pending",busy());
        var batches=new JsonArray();for(var batch:recent)batches.add(batch.json(true));
        result.add("batches",batches);return result;
    }
}

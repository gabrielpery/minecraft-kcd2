package dev.minecome.gameplay;

import com.google.gson.*;
import com.sun.nio.file.ExtendedOpenOption;
import dev.minecome.gameplay.GameplayBlastProtocol.Target;
import dev.minecome.gameplay.GameplayCombatProtocol.Point;
import dev.minecome.hud.HudInputProtocol;
import dev.minecome.terrain.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Combat transport identity, shape, coordinate and malformed input checks; no game. */
public final class GameplayCombatProtocolTests {
    private static int checks;
    private static final long NOW=1_800_000_000_000L;
    private static final HudInputProtocol.Identity ID=new HudInputProtocol.Identity("a".repeat(32),11,22,33,44,NOW+60000);
    private static final String WORLD="00000000-0000-0000-0000-000000000001";
    private static final GroundSurface SURFACE=new GroundSurface(){
        public String run(){return "b".repeat(32);}public String sourceKind(){return "fixture";}public String sha256(){return "c".repeat(64);}
        public double centerX(){return 120.5;}public double centerY(){return 2045.25;}public double centerZ(){return 56.75;}
        public List<GroundPatch.Point> points(){return List.of();}public List<GroundPatch.Slab> slabs(){return List.of();}public List<GroundPatch.Cell> cells(){return List.of();}
        public double heightAt(double x,double z){return 64;}public double groundForFeet(double x,double z,double r){return 64;}public boolean containsFeet(double x,double z,double r){return true;}public boolean wide(){return false;}
    };
    private static void check(boolean v,String reason){checks++;if(!v)throw new AssertionError(reason);}
    private static GameplayCombatProtocol.Snapshot parse(String text){return GameplayCombatProtocol.parse(text,ID,WORLD,SURFACE);}
    private static void reject(String text,String reason){try{parse(text);throw new AssertionError(reason);}catch(IllegalArgumentException expected){checks++;}}
    private static void reject(JsonObject value,String reason){reject(value.toString(),reason);}
    public static void main(String[] args)throws Exception{
        var valid=snapshot();var good=parse(valid.toString());
        check(good.seq()==1&&good.hitAck()==0&&good.actors().size()==1&&good.hurts().size()==1,"Current host snapshot accepted");
        check(good.actors().getFirst().maxHealth()==100&&good.hurts().getFirst().damage()==4,"Native health and Minecraft damage preserved");
        check(good.fresh(NOW-50)&&good.fresh(NOW+500)&&!good.fresh(NOW-51)&&!good.fresh(NOW+501),"Bounded timestamp freshness");
        var plain=valid.deepCopy();plain.add("hurts",new JsonArray());
        var base=parse(plain.toString());
        var extra=valid.deepCopy();extra.addProperty("hurt_append",true);
        var appended=parse(extra.toString());
        check(base.talkHint(NOW)==null,"Older actor snapshots have no talk prompt");
        var talk=plain.deepCopy();talk.addProperty("talk_token",1);reject(talk.toString(),"Missing name");
        talk.addProperty("talk_name","Kovář");var speaking=parse(talk.toString());
        check("Kovář".equals(speaking.talkHint(NOW+225))&&speaking.talkHint(NOW+226)==null&&
                speaking.talkHint(NOW-51)==null,"Only fresh talk prompts are shown");
        check(!appended.follows(speaking),"Hurt refresh cannot remove an actor prompt");
        var talkAppend=extra.deepCopy();talkAppend.addProperty("talk_token",1);talkAppend.addProperty("talk_name","Kovář");
        check(parse(talkAppend.toString()).follows(speaking),"Hurt refresh can preserve an actor prompt");
        for(String bad:List.of("name\nnext","\u00a7c","\u202Ename","<b>","z".repeat(65)," space")){
            talk.addProperty("talk_name",bad);reject(talk.toString(),"Unsafe prompt");
        }
        talk.addProperty("talk_name","");check("".equals(parse(talk.toString()).talkHint(NOW)),"Unnamed talk action");
        talk.addProperty("talk_token",2);reject(talk.toString(),"Absent actor");
        talk.addProperty("talk_token",1);talk.getAsJsonArray("actors").get(0).getAsJsonObject().addProperty("alive",false);
        reject(talk.toString(),"Dead actor");
        talk.remove("talk_token");reject(talk.toString(),"Name without token");
        check(appended.follows(base)&&appended.follows(null),"First hurt can reuse its recent unchanged actor sample even if the file reader missed the empty packet");
        check(!appended.follows(appended)&&!base.follows(appended)&&!good.follows(base)&&!appended.follows(good),"Replay, rollback and unmarked same-sequence update rejected");
        for(String field:List.of("utc_ms","hit_ack","width","x","health")){
            var mutation=extra.deepCopy();
            var row=mutation.has(field)?mutation:mutation.getAsJsonArray("actors").get(0).getAsJsonObject();
            if(field.equals("utc_ms")||field.equals("hit_ack"))row.addProperty(field,row.get(field).getAsLong()+1);
            else row.addProperty(field,row.get(field).getAsDouble()+(field.equals("health")?-1:.01));
            check(!parse(mutation.toString()).follows(base),"A hurt cannot refresh actor state or acknowledgements: "+field);
        }
        var missing=extra.deepCopy();missing.add("actors",new JsonArray());reject(missing,"A supplemental hit requires a sampled actor");
        missing=extra.deepCopy();missing.add("hurts",new JsonArray());reject(missing,"Empty append");
        for(String raw:List.of("false","1","null","\"true\""))reject(extra.toString().replace("\"hurt_append\":true","\"hurt_append\":"+raw),"Strict append flag "+raw);
        plain.addProperty("seq",2);var newer=parse(plain.toString());
        check(newer.follows(appended)&&!appended.follows(newer),"Next sample after early delivery still owns its original sequence");
        try{good.actors().clear();throw new AssertionError("Mutable snapshot actors");}catch(UnsupportedOperationException expected){checks++;}
        for(var point:List.of(new GameplayCombatProtocol.Point(120.5,2045.25,56.75),new GameplayCombatProtocol.Point(-500.25,2000.5,-4.25),new GameplayCombatProtocol.Point(1,2,3))){
            var mc=GameplayCombatProtocol.toMinecraft(point,SURFACE);var back=GameplayCombatProtocol.toHost(mc,SURFACE);
            check(Math.abs(back.x()-point.x())<1e-12&&Math.abs(back.y()-point.y())<1e-12&&Math.abs(back.z()-point.z())<1e-12,"Host/Minecraft axes round trip");
        }
        var origin=GameplayCombatProtocol.toMinecraft(new GameplayCombatProtocol.Point(SURFACE.centerX(),SURFACE.centerY(),SURFACE.centerZ()),SURFACE);
        check(origin.equals(new GameplayCombatProtocol.Point(0,64,0)),"Captured ground maps to Minecraft anchor");
        var axis=GameplayCombatProtocol.toMinecraft(new GameplayCombatProtocol.Point(SURFACE.centerX()+1,SURFACE.centerY()+2,SURFACE.centerZ()+3),SURFACE);
        check(axis.equals(new GameplayCombatProtocol.Point(1,67,-2)),"Native up and north map to correct Minecraft axes");
        for(String key:valid.keySet()){
            var altered=valid.deepCopy();altered.remove(key);reject(altered,"Missing root field "+key);
            altered=valid.deepCopy();altered.add(key,JsonNull.INSTANCE);reject(altered,"Null root field "+key);
            reject(valid.toString().replaceFirst("\\{","{\""+key+"\":"+valid.get(key)+","),"Duplicate root field "+key);
        }
        for(String key:List.of("kind","run","world_id","target_start_filetime","patch_run","patch_sha256")){
            var altered=valid.deepCopy();altered.addProperty(key,"foreign");reject(altered,"Foreign combat identity "+key);
            altered=valid.deepCopy();altered.addProperty(key,1);reject(altered,"Numeric combat identity "+key);
        }
        for(String key:List.of("schema","target_pid","seq","utc_ms","hit_ack"))for(String raw:List.of("\"1\"","1.0","1e0","-1","true","[]","9223372036854775808"))
            reject(valid.toString().replace("\""+key+"\":"+valid.get(key),"\""+key+"\":"+raw),"Exact integer syntax "+key+"="+raw);
        var actor=valid.getAsJsonArray("actors").get(0).getAsJsonObject();
        for(String key:actor.keySet()){
            var altered=valid.deepCopy();altered.getAsJsonArray("actors").get(0).getAsJsonObject().remove(key);reject(altered,"Missing actor field "+key);
            reject(valid.toString().replace("\"actors\":[{","\"actors\":[{\""+key+"\":"+actor.get(key)+","),"Duplicate actor field "+key);
        }
        for(String key:List.of("x","y","z","width","height","health","max_health"))for(String raw:List.of("1e999","true","\"1\"","null","[]"))
            reject(valid.toString().replace("\""+key+"\":"+actor.get(key),"\""+key+"\":"+raw),"Malformed actor number "+key);
        for(String key:List.of("token","width","height","max_health")){
            var altered=valid.deepCopy();altered.getAsJsonArray("actors").get(0).getAsJsonObject().addProperty(key,0);reject(altered,"Zero actor identity/shape "+key);
        }
        var altered=valid.deepCopy();altered.getAsJsonArray("actors").add(actor.deepCopy());reject(altered,"Duplicate generation token");
        for(int token:List.of(257,10_000_000)){
            altered=valid.deepCopy();altered.getAsJsonArray("actors").get(0).getAsJsonObject().addProperty("token",token);
            altered.getAsJsonArray("hurts").get(0).getAsJsonObject().addProperty("attacker_token",token);
            var large=parse(altered.toString());
            check(large.actors().getFirst().token()==token&&large.hurts().getFirst().attackerToken()==token,"Actor generation was truncated");
        }
        altered=valid.deepCopy();altered.getAsJsonArray("actors").get(0).getAsJsonObject().addProperty("token",10_000_001);reject(altered,"Token capacity bound");
        altered=valid.deepCopy();altered.getAsJsonArray("actors").get(0).getAsJsonObject().addProperty("health",0);reject(altered,"Live actor requires positive health");
        altered=valid.deepCopy();altered.getAsJsonArray("actors").get(0).getAsJsonObject().addProperty("alive",false);check(!parse(altered.toString()).actors().getFirst().alive(),"Native dead flag remains authoritative even with residual HP");
        altered=valid.deepCopy();altered.getAsJsonArray("actors").get(0).getAsJsonObject().addProperty("health",101);reject(altered,"Health above maximum");
        altered=valid.deepCopy();altered.getAsJsonArray("actors").get(0).getAsJsonObject().addProperty("extra",true);reject(altered,"Unknown actor property");
        altered=valid.deepCopy();for(int i=1;i<33;i++)altered.getAsJsonArray("actors").add(actor.deepCopy());reject(altered,"Actor capacity bound");
        altered=valid.deepCopy();altered.getAsJsonArray("hurts").add(altered.getAsJsonArray("hurts").get(0).deepCopy());reject(altered,"Repeated hurt sequence");
        altered=valid.deepCopy();altered.getAsJsonArray("hurts").get(0).getAsJsonObject().addProperty("kind","projectile");check(parse(altered.toString()).hurts().getFirst().kind().equals("projectile"),"Native projectile damage kind retained");
        check(parse(altered.toString()).hurts().getFirst().travelDirection()==null,"Legacy projectile without captured motion keeps its fallback");
        var shot=altered.getAsJsonArray("hurts").get(0).getAsJsonObject();
        shot.add("impact_velocity",JsonParser.parseString("{\"x\":3,\"y\":4,\"z\":0}"));
        var directional=parse(altered.toString()).hurts().getFirst();
        check(directional.impactVelocity().equals(new Point(3,4,0))&&directional.travelDirection().equals(new Point(.6,0,-.8)),"Retain raw motion and map northward component to negative Minecraft Z");
        shot.addProperty("kind","melee");reject(altered,"A melee event cannot supply arrow motion");
        shot.addProperty("kind","projectile");
        shot.add("impact_velocity",JsonParser.parseString("{\"x\":0,\"y\":0,\"z\":-1000000}"));
        check(parse(altered.toString()).hurts().getFirst().travelDirection().y()==-1,"Downward arrow preserves vertical sign at speed limit");
        for(String value:List.of("null","true","[1,2,3]","{}","{\"x\":1,\"y\":2}",
                "{\"x\":1,\"y\":2,\"z\":3,\"speed\":2}","{\"x\":0,\"y\":0,\"z\":0}",
                "{\"x\":0.000001,\"y\":0,\"z\":0}","{\"x\":0,\"y\":-1000001,\"z\":0}",
                "{\"x\":\"3\",\"y\":4,\"z\":0}","{\"x\":1,\"x\":2,\"y\":3,\"z\":4}","{\"x\":1e999,\"y\":2,\"z\":3}"))
            reject(altered.toString().replace("{\"x\":0,\"y\":0,\"z\":-1000000}",value),"Invalid incoming velocity "+value);
        altered=valid.deepCopy();altered.getAsJsonArray("hurts").get(0).getAsJsonObject().addProperty("kind","explosion");reject(altered,"Unimplemented damage kind rejected");
        altered=valid.deepCopy();altered.getAsJsonArray("hurts").get(0).getAsJsonObject().addProperty("damage",1001);reject(altered,"Damage bound");
        altered=valid.deepCopy();altered.getAsJsonArray("hurts").get(0).getAsJsonObject().remove("source_utc_ms");reject(altered,"Original native damage source time required");
        for(String raw:List.of("0","-1","1.0","\"1\"","true","null","9223372036854775808"))
            reject(valid.toString().replace("\"source_utc_ms\":"+NOW,"\"source_utc_ms\":"+raw),"Exact positive damage source time "+raw);
        altered=valid.deepCopy();altered.getAsJsonArray("hurts").get(0).getAsJsonObject().addProperty("source_utc_ms",NOW+51);reject(altered,"Future native damage source rejected");
        altered=valid.deepCopy();altered.getAsJsonArray("hurts").get(0).getAsJsonObject().addProperty("source_utc_ms",NOW-5000);check(parse(altered.toString()).hurts().getFirst().sourceUtc()==NOW-5000,"Parser retains pending source time; only first admission checks expiry");
        for(String text:List.of("","null","[]","{}",valid+"{}","/*comment*/"+valid," ".repeat(131073)))reject(text,"Malformed/bounded document");
        swordSweeps();burnQueue();projectileReplies();rocketBlasts();snapshotFiles();guestHeartbeat();
        checks+=GameplayIgnitionTests.run();
        checks+=GameplayOutfitTests.run();
        checks+=GameplayProjectileInterpolationTests.run();
        checks+=GameplayProjectileDispatchTests.run();
        checks+=new GameplayPiercingTests(ID,WORLD,SURFACE).run();
        checks+=GameplayBlastTests.run();
        checks+=GameplayIncomingDamageTests.run();
        System.out.println("GameplayCombatProtocolTests: "+checks+" checks passed; no games");
    }
    private static void burnQueue(){
        var host=snapshot();
        host.add("hurts",new JsonArray());
        var one=parse(host.toString());
        var sword=host.deepCopy();sword.addProperty("sword_mask",1);
        reject(sword,"Sword mask without a hit");
        sword.addProperty("hit_ack",1);
        for(int bits=1;bits<=255;bits++){
            sword.addProperty("sword_mask",bits);
            var parsed=parse(sword.toString());
            check(parsed.swordMask()==bits,"All primary and seven secondary burn masks survive transport");
        }
        var later=sword.deepCopy();later.addProperty("seq",2L);later.addProperty("sword_mask",3);
        check(!parse(later.toString()).follows(parse(sword.toString())),"A newer actor sample cannot rewrite a sword result");
        for(var bad:List.of("0","-1","true","1.0","null","\"1\"","256","1e0"))
            reject(sword.toString().replace("\"sword_mask\":255","\"sword_mask\":"+bad),"Bad sword mask "+bad);
        var impact=host.deepCopy();impact.addProperty("hit_mask",1);
        reject(impact,"Unbound damage result");
        impact.addProperty("hit_ack",1);
        var axe=parse(impact.toString());
        check(axe.hitMask()==1&&axe.swordMask()==0,"A confirmed hit need not ignite");
        impact.addProperty("hit_mask",3);impact.addProperty("seq",2L);
        check(!parse(impact.toString()).follows(axe),"Duplicate ACK cannot add damage particles");
        impact.addProperty("sword_mask",4);
        reject(impact,"Ignition mask must be a subset of the confirmed hits");
        impact.remove("sword_mask");
        for(var bad:List.of("0","-1","true","1.0","null","\"1\"","256","1e0"))
            reject(impact.toString().replace("\"hit_mask\":3","\"hit_mask\":"+bad),"Bad hit mask "+bad);
        check(one.burnAck()==0,"No fire acknowledgement in legacy frames");
        var twoPacket=host.deepCopy();twoPacket.addProperty("seq",2L);twoPacket.addProperty("burn_ack",1L);
        var two=parse(twoPacket.toString());
        check(two.follows(one)&&two.burnAck()==1,"Host retires one burn batch independently of melee");
        var drop=host.deepCopy();drop.addProperty("seq",3L);
        check(!parse(drop.toString()).follows(two),"Fire ACK cannot be lost after publication");
        var same=snapshot();same.addProperty("hurt_append",true);
        same.addProperty("burn_ack",1L);
        check(!parse(same.toString()).follows(one),"Hurt append cannot retire a fire batch");
        same.addProperty("seq",2L);
        check(parse(same.toString()).follows(two),"Unchanged fire acknowledgement permits appended hurt");
        for(var bad:List.of("0","-1","true","1.0","null","\"1\"","10000001","1e0"))
            reject(twoPacket.toString().replace("\"burn_ack\":1","\"burn_ack\":"+bad),"Bad fire ACK "+bad);

        String arrow="a"+"b".repeat(32);
        for(String source:List.of("s0","s01","s10000001","1","",arrow+"a","x"+arrow,arrow.toUpperCase(java.util.Locale.ROOT))){
            try{new GameplayBurnQueue.Tick(1,source,20,1f,99);throw new AssertionError("Forged fire source "+source);}
            catch(IllegalArgumentException expected){checks++;}
        }
        for(int left:new int[]{-20,0,19,21,100,160}){
            try{new GameplayBurnQueue.Tick(1,arrow,left,1f,99);throw new AssertionError("Bad Flame duration");}
            catch(IllegalArgumentException expected){checks++;}
        }
        for(float amount:new float[]{-1,0,1.001f,Float.NaN,Float.POSITIVE_INFINITY}){
            try{new GameplayBurnQueue.Tick(1,"s4",20,amount,99);throw new AssertionError("Boosted fire");}
            catch(IllegalArgumentException expected){checks++;}
        }

        var burns=new GameplayBurnQueue();
        var hit=new GameplayBurnQueue.Tick(1,"s4",140,1f,99);
        burns.record(one,NOW,hit);burns.record(one,NOW,hit);
        check(burns.busy()&&burns.pending()==null,"Held until end of tick");
        check(burns.flush(one,NOW)&&burns.pending().ticks().equals(List.of(hit)),"One receipt per actor in a batch");
        var original=burns.pending();
        check(!original.json(false).getAsJsonArray("rows").get(0).getAsJsonObject().has("server_tick"),
                "Local timing stays out of the wire payload");
        burns.record(one,NOW+20,new GameplayBurnQueue.Tick(1,arrow,80,.5f,100));
        check(!burns.flush(one,NOW+25)&&burns.pending()==original,"Later tick cannot replace an outstanding burn");
        check(burns.flush(two,NOW+40)&&burns.pending().seq()==2&&burns.pending().sample()==1,"Use the original host sample");
        burns.discardWaiting();
        check(burns.pending().seq()==2,"Respawn cannot undo a transmitted packet");
        var three=new GameplayCombatProtocol.Snapshot(3,NOW+41,two.actors(),List.of(),0,false,2,0);
        check(!burns.flush(three,NOW+41)&&!burns.busy(),"ACK clears all work");
        try{burns.flush(one,NOW+42);throw new AssertionError("Burn ACK rollback");}catch(IllegalStateException expected){checks++;}
        try{new GameplayBurnQueue().flush(two,NOW+42);throw new AssertionError("Future burn ACK");}catch(IllegalStateException expected){checks++;}
        burns.record(null,NOW,hit);burns.record(three,NOW+342,hit);
        burns.record(three,NOW+43,new GameplayBurnQueue.Tick(2,arrow,20,1f,121));
        burns.record(three,NOW+44,hit);burns.discardWaiting();
        burns.record(three,NOW+44,hit);
        check(!burns.flush(three,NOW+342)&&!burns.busy(),"An expired burn cannot move onto another host sample");
        var proof=burns.evidence();
        check(proof.get("ticks").getAsInt()==2&&proof.get("damage_mc").getAsDouble()==1.5&&
                proof.get("dropped").getAsInt()==6&&proof.get("ack").getAsInt()==2,"Only submitted ticks count as sent");
        var pair=host.deepCopy();
        var actors=pair.getAsJsonArray("actors");
        for(int token=2;token<=8;token++){
            var actor=actors.get(0).getAsJsonObject().deepCopy();actor.addProperty("token",token);actors.add(actor);
        }
        var group=parse(pair.toString());var multi=new GameplayBurnQueue();
        for(int token=1;token<=8;token++)multi.record(group,NOW,new GameplayBurnQueue.Tick(token,"s10000000",60,1f,150));
        check(multi.flush(group,NOW)&&multi.pending().ticks().size()==8&&multi.pending().ticks().getLast().token()==8,
                "Eight active burns travel in one ordered packet");
    }
    private static void swordSweeps(){
        var actors=new ArrayList<GameplayCombatProtocol.Actor>();
        for(int token=1;token<=17;token++)
            actors.add(new GameplayCombatProtocol.Actor(token,120,2047,56,.6f,1.8f,token==2?0:100,100,token!=2));
        var sample=new GameplayCombatProtocol.Snapshot(1,NOW,List.copyOf(actors),List.of(),0,false,0,0);
        var sweep=new GameplaySweep(sample,1);
        java.util.function.Supplier<GameplaySweep.Result> forbidden=()->{throw new AssertionError("Unexpected secondary damage call");};
        for(int token:new int[]{1,2,18,0,-1,GameplayCombatProtocol.MAX_ACTOR_TOKEN+1})
            check(!sweep.secondary(token,NOW,a->true,forbidden),"No primary, dead, absent or invalid token may receive a sweep");
        check(!sweep.secondary(3,NOW+501,a->true,forbidden),"Expired primary sample cannot authorize a secondary hit");
        check(!sweep.secondary(3,NOW,a->false,forbidden),"Obstructed or out-of-range bystander never enters vanilla damage");
        check(!sweep.secondary(4,NOW,a->true,()->new GameplaySweep.Result(false,5)),"Rejected vanilla damage is not a grant");
        check(!sweep.secondary(4,NOW,a->true,forbidden),"Rejected secondary cannot be retried in the same attack");
        int next=5;
        for(float delta:new float[]{0,-1,Float.NaN,Float.POSITIVE_INFINITY,1001})
            sweep.secondary(next++,NOW,a->true,()->new GameplaySweep.Result(true,delta));
        check(sweep.hits().isEmpty(),"Only finite, positive, bounded applied deltas reach the host");
        check(sweep.secondary(10,NOW,a->a.token()==10,()->new GameplaySweep.Result(true,.75f)),"Partial damage survives hurt cooldown");
        check(!sweep.secondary(10,NOW,a->true,forbidden),"Repeated bystander never takes a second hit");
        var first=sweep.hits();
        for(int token=11;token<=16;token++)check(sweep.secondary(token,NOW,a->true,()->new GameplaySweep.Result(true,1)),"Eligible sweep hit");
        check(!sweep.secondary(17,NOW,a->true,forbidden)&&sweep.hits().size()==7,"Seven secondary actors maximum before applying any excess damage");
        check(first.size()==1&&first.getFirst().damage()==.75f,"Earlier publication is independent of new observations");
        var row=GameplaySweep.json(first).get(0).getAsJsonObject();
        check(row.size()==3&&row.get("token").getAsInt()==10&&row.get("damage_mc").getAsFloat()==.75f&&
                row.get("damage_fraction").getAsDouble()==.75/20,"Wire damage is the actual bystander delta divided by 20");
    }
    private static void guestHeartbeat()throws Exception{
        Path dir=Files.createTempDirectory("minecome-combat-idle-"),temp=dir.resolve("combat.json.tmp"),file=dir.resolve("combat.json");
        try{
            var publisher=new GameplayCombat.GuestPublisher(temp,file);
            var idle=GameplayCombatProtocol.identity(ID,WORLD,SURFACE,"minecome_gameplay_combat_guest_v1");
            idle.addProperty("hurt_ack",0);idle.add("hit",JsonNull.INSTANCE);
            publisher.publish(idle,NOW,0);
            String first=Files.readString(file);
            for(int t=20;t<100;t+=20)publisher.publish(idle.deepCopy(),NOW+t,t*1_000_000L);
            check(Files.readString(file).equals(first)&&!Files.exists(temp),"Idle polls left original bytes and UTC intact");
            publisher.publish(idle.deepCopy(),NOW+100,100_000_000L);
            var pulse=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            check(pulse.get("seq").getAsLong()==2&&pulse.get("utc_ms").getAsLong()==NOW+100,"Idle heartbeat published at 100 ms");
            var ack=idle.deepCopy();ack.addProperty("hurt_ack",1);
            publisher.publish(ack,NOW+120,120_000_000L);
            check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("hurt_ack").getAsLong()==1,"New ACK sent on first poll");
            var active=ack.deepCopy();var hit=new JsonObject();hit.addProperty("seq",1);active.add("hit",hit);
            publisher.publish(active,NOW+140,140_000_000L);
            publisher.publish(active,NOW+160,160_000_000L);
            var attack=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            check(attack.get("seq").getAsLong()==5&&attack.get("hit").equals(hit),"Pending attacks retain the original cadence");
            publisher.publish(ack,NOW+180,180_000_000L);
            check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("hit").isJsonNull(),"First idle poll cleared attack");
            var other=ack.deepCopy();other.addProperty("patch_sha256","f".repeat(64));
            publisher.publish(other,NOW+200,200_000_000L);
            check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("seq").getAsLong()==7,"All payload fields participate");
            publisher.publish(other,NOW+201,300_000_000L);
            check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("seq").getAsLong()==8,"Monotonic heartbeat despite slow wall clock");
            other.addProperty("hurt_ack",2);
            publisher.publish(other,NOW+202,301_000_000L);
            check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("hurt_ack").getAsLong()==2,"Mutating a later ACK cannot change the last published payload");
            publisher.publish(other,NOW+302,302_000_000L);
            check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("seq").getAsLong()==10,"Wall clock jump triggers a fresh snapshot");
            if(System.getProperty("os.name").startsWith("Windows")){
                other.addProperty("hurt_ack",3);
                try(var held=FileChannel.open(file,StandardOpenOption.READ,ExtendedOpenOption.NOSHARE_DELETE)){
                    publisher.publish(other,NOW+322,322_000_000L);
                    check(Files.exists(temp),"Blocked rename retained the unpublished update");
                }
                publisher.publish(other,NOW+342,342_000_000L);
                check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("hurt_ack").getAsLong()==3,"A blocked ACK retries before the heartbeat");
            }
            var burn=other.deepCopy();burn.add("burn",hit);
            check(publisher.publish(burn,NOW+360,460_000_000L)&&publisher.publish(burn,NOW+380,480_000_000L),
                    "Pending burn remains at active cadence without melee");
            check(publisher.publish(other,NOW+400,500_000_000L)&&!publisher.publish(other,NOW+420,520_000_000L),
                    "Fire packet clears immediately, then returns to idle cadence");
            var creative=other.deepCopy();creative.addProperty("creative",true);
            check(publisher.publish(creative,NOW+421,521_000_000L)&&!publisher.publish(creative,NOW+422,522_000_000L),
                    "Creative becomes visible without waiting for the idle heartbeat");
            var changed=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            check(changed.get("creative").equals(new JsonPrimitive(true))&&changed.get("hit").isJsonNull(),
                    "Creative is a top-level boolean and does not require an attack");
            check(publisher.publish(other,NOW+423,523_000_000L)&&
                    !JsonParser.parseString(Files.readString(file)).getAsJsonObject().has("creative"),
                    "A quick return to Survival immediately removes the mode marker");
            creative.add("hit",hit);
            check(publisher.publish(creative,NOW+424,524_000_000L),"Creative hit publishes on the first poll");
            var creativeHit=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            check(creativeHit.get("creative").getAsBoolean()&&creativeHit.get("hit").equals(hit),
                    "The Creative marker never modifies a pending hit");
            var outfit=other.deepCopy();outfit.addProperty("outfit",7052);
            check(publisher.publish(outfit,NOW+425,525_000_000L)&&!publisher.publish(outfit,NOW+426,526_000_000L),
                    "Equipment changes publish at once without continuous writes");
            check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("outfit").getAsInt()==7052,
                    "Helmet and empty chest slot retain their positions");
            check(publisher.publish(other,NOW+427,527_000_000L)&&
                    !JsonParser.parseString(Files.readString(file)).getAsJsonObject().has("outfit"),
                    "Removing the last armour piece clears the outfit immediately");
        }finally{Files.deleteIfExists(temp);Files.deleteIfExists(file);Files.delete(dir);}
    }
    private static void projectileReplies(){
        var envelope=GameplayCombatProtocol.identity(ID,WORLD,SURFACE,"minecome_gameplay_projectiles_host_v1");envelope.addProperty("seq",1);envelope.addProperty("utc_ms",NOW);envelope.addProperty("request_utc_ms",NOW-30);
        var reply=new JsonObject();reply.addProperty("operation","trace");reply.addProperty("projectile","d".repeat(32));reply.addProperty("segment",1);reply.addProperty("result","clear");reply.addProperty("reason","");reply.addProperty("actor_token",0);
        var zero=new JsonObject();zero.addProperty("x",0);zero.addProperty("y",0);zero.addProperty("z",0);reply.add("contact",zero.deepCopy());reply.add("normal",zero.deepCopy());reply.add("actor",JsonNull.INSTANCE);reply.add("before",JsonNull.INSTANCE);reply.add("after",JsonNull.INSTANCE);envelope.add("reply",reply);
        check(projectile(envelope.toString()).result().equals("clear"),"Native clear trajectory accepted with explicit null outcomes");
        for(String key:envelope.keySet()){var changed=envelope.deepCopy();changed.remove(key);rejectProjectile(changed.toString(),"Missing projectile root "+key);rejectProjectile(envelope.toString().replaceFirst("\\{","{\""+key+"\":"+envelope.get(key)+","),"Duplicate projectile root "+key);}
        for(String key:reply.keySet()){var changed=envelope.deepCopy();changed.getAsJsonObject("reply").remove(key);rejectProjectile(changed.toString(),"Missing projectile reply "+key);}
        for(String key:List.of("run","world_id","patch_run","patch_sha256","target_start_filetime")){var changed=envelope.deepCopy();changed.addProperty(key,"foreign");rejectProjectile(changed.toString(),"Foreign projectile owner "+key);}
        for(String raw:List.of("\"1\"","1.0","1e0","-1","true","null"))rejectProjectile(envelope.toString().replace("\"seq\":1","\"seq\":"+raw),"Exact projectile sequence "+raw);
        var scene=envelope.deepCopy();scene.getAsJsonObject("reply").addProperty("result","scenery");rejectProjectile(scene.toString(),"Scenery needs a real normal");scene.getAsJsonObject("reply").getAsJsonObject("normal").addProperty("z",1);check(projectile(scene.toString()).result().equals("scenery"),"Scenery contact admitted");
        var actor=envelope.deepCopy();var a=snapshot().getAsJsonArray("actors").get(0).deepCopy();actor.getAsJsonObject("reply").addProperty("result","actor");actor.getAsJsonObject("reply").addProperty("actor_token",1);actor.getAsJsonObject("reply").add("actor",a);check(projectile(actor.toString()).actor().token()==1,"Native actor generation and geometry admitted");
        var wrong=actor.deepCopy();wrong.getAsJsonObject("reply").addProperty("actor_token",2);rejectProjectile(wrong.toString(),"Actor token mismatch");wrong=actor.deepCopy();wrong.getAsJsonObject("reply").getAsJsonObject("actor").addProperty("alive",false);rejectProjectile(wrong.toString(),"Dead actor cannot admit arrow trace");
        var impact=actor.deepCopy();var h=impact.getAsJsonObject("reply");h.addProperty("operation","impact");h.addProperty("result","damaged");h.addProperty("before",100);h.addProperty("after",0);h.getAsJsonObject("actor").addProperty("health",0);h.getAsJsonObject("actor").addProperty("alive",false);check(projectile(impact.toString()).after()==0,"Lethal native impact accepted with dead actor snapshot");
        wrong=impact.deepCopy();wrong.getAsJsonObject("reply").addProperty("after",101);rejectProjectile(wrong.toString(),"Native damage cannot heal");wrong=impact.deepCopy();wrong.getAsJsonObject("reply").add("before",JsonNull.INSTANCE);rejectProjectile(wrong.toString(),"Damage needs real outcome");
        var second=scene.deepCopy();second.addProperty("seq",2);second.getAsJsonObject("reply").addProperty("projectile","e".repeat(32));
        var third=actor.deepCopy();third.addProperty("seq",3);third.getAsJsonObject("reply").addProperty("projectile","f".repeat(32));
        String pair="["+envelope+","+second+"]",triple="["+envelope+","+second+","+third+"]";
        check(GameplayProjectileProtocol.parseVolley(pair,2,ID,WORLD,SURFACE).getLast().result().equals("scenery"),"Two independent traces");
        check(GameplayProjectileProtocol.parseVolley(triple,3,ID,WORLD,SURFACE).getLast().actor().token()==1,"Third contact kept its actor");
        for(var raw:List.of(pair,triple+"{}",triple+"1","["+envelope+","+third+","+second+"]",
                "["+impact+","+second+","+third+"]","["+envelope+","+second+","+third+","+third+"]",
                triple.replace("e".repeat(32),"d".repeat(32)),triple.replace("\"seq\":2","\"seq\":2,\"seq\":2"),
                triple.replace("\"seq\":3","\"seq\":33"),triple.replace("\"seq\":3","\"seq\":\"3\""),
                triple.replace("\"seq\":3","\"seq\":3,\"bad\":true"),triple.replace(WORLD,"wrong"))){
            try{GameplayProjectileProtocol.parseVolley(raw,3,ID,WORLD,SURFACE);throw new AssertionError("Invalid volley accepted");}
            catch(IllegalArgumentException expected){checks++;}
        }
        var refused=envelope.deepCopy();refused.getAsJsonObject("reply").addProperty("operation","impact");refused.getAsJsonObject("reply").addProperty("result","rejected");refused.getAsJsonObject("reply").addProperty("reason","stale_contact");check(projectile(refused.toString()).result().equals("rejected"),"Rejected impact may have no actor/outcome");
        for(String raw:List.of("true","\"1\"","1e999","null"))rejectProjectile(scene.toString().replace("\"z\":1","\"z\":"+raw),"Invalid native normal "+raw);
        var request=new GameplayProjectileProtocol.Request(3,NOW,"impact","d".repeat(32),2,new GameplayCombatProtocol.Point(1,2,3),new GameplayCombatProtocol.Point(2,3,4),1,7);
        var encoded=GameplayProjectileProtocol.request(request,ID,WORLD,SURFACE);check(encoded.getAsJsonObject("request").get("damage_fraction").getAsDouble()==.35,"Actual vanilla projectile damage normalization preserved");
        var weapon=encoded.getAsJsonObject("request");
        check(!weapon.has("profile")&&!weapon.has("motion"),"No throwable extension on weapons");
        var far=new GameplayCombatProtocol.Point(1,6.75,3);
        var drift=new GameplayCombatProtocol.Point(0,1.75,0);
        var air=new GameplayProjectileProtocol.Request(4,NOW,"trace",request.projectile(),1,request.from(),far,0,0,"glide",drift);
        check(air.direct()&&GameplayProjectileProtocol.request(air,ID,WORLD,SURFACE).getAsJsonObject("request")
                .getAsJsonObject("motion").get("y").getAsDouble()==1.75,"Bow displacement includes the exact glide motion");
        for(String bad:List.of("missing","late","speed","base","impact","nan")){
            try{
                new GameplayProjectileProtocol.Request(4,NOW,bad.equals("impact")?"impact":"trace",request.projectile(),
                        bad.equals("late")?2:1,request.from(),far,0,0,"glide",switch(bad){
                    case "missing" -> null;
                    case "speed" -> new GameplayCombatProtocol.Point(0,4.001,0);
                    case "base" -> new GameplayCombatProtocol.Point(0,1,0);
                    case "nan" -> new GameplayCombatProtocol.Point(Double.NaN,0,0);
                    default -> drift;
                });
                throw new AssertionError("Accepted invalid gliding weapon "+bad);
            }catch(IllegalArgumentException expected){checks++;}
        }
        check(!GameplayProjectileProtocol.validStep(4.5,false)&&GameplayProjectileProtocol.validStep(4.5,true)
                &&!GameplayProjectileProtocol.validStep(0,true)&&!GameplayProjectileProtocol.validStep(7.13,true)
                &&!GameplayProjectileProtocol.validStep(Double.NaN,true),"Segment bounds depend on a captured launch");
        var m=new GameplayCombatProtocol.Point(.24,-.32,-.65);
        for(String profile:List.of("throw","potion","experience")){
            for(int segment:List.of(1,2)){
                var t=new GameplayProjectileProtocol.Request(4,NOW,"trace",request.projectile(),segment,
                        request.from(),request.to(),0,0,profile,segment==1?m:null);
                var payload=GameplayProjectileProtocol.request(t,ID,WORLD,SURFACE).getAsJsonObject("request");
                check(payload.get("profile").getAsString().equals(profile)&&payload.has("motion")== (segment==1)&&
                        (segment!=1||payload.getAsJsonObject("motion").get("z").getAsDouble()==-.65),"Trace profile and initial motion");
            }
        }
        for(String bad:List.of("impact","damage","actor","repeat","weapon","unknown","speed","height","nan")){
            try{
                new GameplayProjectileProtocol.Request(4,NOW,bad.equals("impact")?"impact":"trace",request.projectile(),
                        bad.equals("repeat")?2:1,request.from(),request.to(),bad.equals("actor")?1:0,bad.equals("damage")?1:0,
                        bad.equals("unknown")?"bad":bad.equals("weapon")?null:"throw",
                        switch(bad){
                            case "speed" -> new GameplayCombatProtocol.Point(.24,.321,0);
                            case "height" -> new GameplayCombatProtocol.Point(.24,-.31,-.651);
                            case "nan" -> new GameplayCombatProtocol.Point(Double.NaN,0,0);
                            default -> m;
                        });
                throw new AssertionError("Accepted invalid throw "+bad);
            }catch(IllegalArgumentException expected){checks++;}
        }
        for(String bad:List.of("null","[]","{}",envelope+"{}"," ".repeat(8193)))rejectProjectile(bad,"Bounded projectile document");
        rocketTraces(envelope.deepCopy(),actor.deepCopy());
    }
    private static void rejectRocket(Runnable action,String reason){
        try{action.run();throw new AssertionError(reason);}
        catch(IllegalArgumentException|IllegalStateException expected){checks++;}
    }
    private static void rocketTraces(JsonObject clear,JsonObject actor){
        var start=new Point(0,0,0);var end=new Point(1.6,0,0);
        String shot="d".repeat(32);
        for(double length:List.of(1.45,1.6,1.75)){
            var trace=new GameplayProjectileProtocol.Request(1,NOW,"trace",shot,2,start,new Point(length,0,0),0,0,"rocket",null);
            var r=GameplayProjectileProtocol.request(trace,ID,WORLD,SURFACE).getAsJsonObject("request");
            check(r.get("profile").getAsString().equals("rocket")&&!r.has("motion")&&!r.has("targets")&&!r.has("firework_stars"),
                    "Rocket sweep uses only the trace profile");
        }
        for(double length:List.of(1.449,1.751,Double.NaN,Double.POSITIVE_INFINITY))
            rejectRocket(()->new GameplayProjectileProtocol.Request(1,NOW,"trace",shot,1,start,new Point(length,0,0),0,0,"rocket",null),
                    "Rocket speed outside crossbow bounds");
        rejectRocket(()->new GameplayProjectileProtocol.Request(1,NOW,"trace",shot,1,start,end,0,0,"rocket",start),"Rocket carried motion");
        rejectRocket(()->new GameplayProjectileProtocol.Request(1,NOW,"impact",shot,1,start,end,0,0,"rocket",null),"Rocket direct impact");
        rejectRocket(()->new GameplayProjectileProtocol.Request(1,NOW,"trace",shot,1,start,end,1,0,"rocket",null),"Rocket actor grant");
        rejectRocket(()->new GameplayProjectileProtocol.Request(1,NOW,"trace",shot,1,start,end,0,1,"rocket",null),"Rocket direct damage");
        for(String operation:List.of("trace","impact"))
            rejectRocket(()->new GameplayProjectileProtocol.Request(1,NOW,operation,shot,1,start,end,0,0,"rocket",null,List.of(),
                    List.of(new GameplayPiercingProtocol.Damage(1,3))),"Rocket carried a piercing batch");
        var dispatch=new GameplayProjectileDispatch();
        dispatch.offer(new GameplayProjectileProtocol.Request(0,0,"trace",shot,1,start,end,0,0,"rocket",null),0);
        var q=dispatch.next(NOW-30,1);
        clear.getAsJsonObject("reply").getAsJsonObject("contact").addProperty("x",1.6);
        clear.getAsJsonObject("reply").add("contacts",new JsonArray());
        rejectRocket(()->dispatch.deliver(q,projectile(clear.toString()),NOW),"Piercing reply attached to a rocket");
        var hit=actor.getAsJsonObject("reply");hit.getAsJsonObject("contact").addProperty("x",1);
        var a=hit.getAsJsonObject("actor");a.addProperty("x",1.3);a.addProperty("y",0);a.addProperty("z",-1);
        dispatch.deliver(q,projectile(actor.toString()),NOW);
        check(dispatch.poll(shot,"trace",NOW).token()==1&&!dispatch.permits(shot,1,1)&&!dispatch.permitsPiercing(shot,1,0,1),
                "Rocket actor contact confers no direct damage authority");
        dispatch.finishActor(shot);check(!dispatch.busy(),"Rocket contact clears without an impact request");
    }
    private static GameplayBlastProtocol.Reply blast(JsonObject envelope){
        return GameplayBlastProtocol.parse(envelope.toString(),ID,WORLD,SURFACE);
    }
    private static void rocketBlasts(){
        String shot="d".repeat(32),owner="e".repeat(32);
        var center=new Point(SURFACE.centerX(),SURFACE.centerY(),SURFACE.centerZ());
        var tnt=new GameplayBlastProtocol.Request(1,NOW,"prepare",shot,owner,0,center,List.of());
        var original=GameplayBlastProtocol.request(tnt,ID,WORLD,SURFACE).getAsJsonObject("request");
        check(tnt.fireworkStars()==0&&!original.has("firework_stars")&&original.get("power").getAsString().equals("4"),
                "TNT retains integer power and no rocket fields");
        for(int stars:List.of(-1,8))
            rejectRocket(()->new GameplayBlastProtocol.Request(1,NOW,"prepare",shot,owner,0,center,List.of(),stars),"Invalid star count");
        for(int stars:List.of(1,4,7)){
            int limit=5+2*stars;
            var commit=new GameplayBlastProtocol.Request(2,NOW,"commit",shot,owner,1,center,List.of(new Target(1,limit)),stars);
            var r=GameplayBlastProtocol.request(commit,ID,WORLD,SURFACE).getAsJsonObject("request");
            check(r.get("power").getAsDouble()==2.5&&r.get("firework_stars").getAsInt()==stars&&
                    r.getAsJsonArray("targets").get(0).getAsJsonObject().get("damage_fraction").getAsDouble()==limit/20d,
                    "Rocket power, star count and damage fraction on commit");
            for(float amount:List.of(0f,-1f,Float.NaN,Float.POSITIVE_INFINITY,Math.nextUp((float)limit)))
                rejectRocket(()->new GameplayBlastProtocol.Request(2,NOW,"commit",shot,owner,1,center,List.of(new Target(1,amount)),stars),
                        "Rocket damage outside the star limit");
        }
        rejectRocket(()->new GameplayBlastProtocol.Request(1,NOW,"prepare",shot,owner,0,center,List.of(new Target(1,1)),1),
                "Firework preparation already carried damage");
        rejectRocket(()->new GameplayBlastProtocol.Request(2,NOW,"commit",shot,owner,1,center,List.of(new Target(1,1),new Target(1,2)),1),
                "Repeated firework target");
        var prepare=new GameplayBlastProtocol.Request(1,NOW,"prepare",shot,owner,0,center,List.of(),3);
        var body=GameplayBlastProtocol.request(prepare,ID,WORLD,SURFACE).getAsJsonObject("request");
        check(body.get("power").getAsDouble()==2.5&&body.get("firework_stars").getAsInt()==3,"Rocket preparation carries its profile");
        var envelope=GameplayCombatProtocol.identity(ID,WORLD,SURFACE,"minecome_gameplay_blasts_host_v1");
        envelope.addProperty("seq",1);envelope.addProperty("utc_ms",NOW+10);envelope.addProperty("request_utc_ms",NOW);
        envelope.add("reply",body);body.remove("targets");body.addProperty("prepare_seq",1);body.addProperty("reason","");
        body.addProperty("result","prepared");body.add("outcomes",new JsonArray());
        var actors=snapshot().getAsJsonArray("actors");body.add("actors",actors);var a=actors.get(0).getAsJsonObject();
        for(String mask:List.of("01","10","11")){
            a.addProperty("exposure",mask);var parsed=blast(envelope);
            check(parsed.fireworkStars()==3&&parsed.actors().getFirst().exposure().equals(mask),"Visible firework sample pair");
        }
        for(String mask:List.of("00","1","111","01x","1".repeat(45))){
            a.addProperty("exposure",mask);rejectRocket(()->blast(envelope),"Hidden or malformed rocket exposure "+mask);
        }
        a.addProperty("exposure","10");a.addProperty("x",center.x()+3);a.addProperty("z",center.z()+4);
        check(blast(envelope).actors().size()==1,"Actor on the five metre sphere");
        a.addProperty("z",center.z()+4.001);rejectRocket(()->blast(envelope),"Rocket actor beyond five metres");
        body.add("actors",new JsonArray());body.addProperty("result","empty");
        for(String raw:List.of("0","8","-1","1.0","1e0","true","null","\"3\"")){
            body.add("firework_stars",JsonParser.parseString(raw));rejectRocket(()->blast(envelope),"Invalid wire star count "+raw);
        }
        body.addProperty("firework_stars",3);body.addProperty("power",4);
        rejectRocket(()->blast(envelope),"TNT power with rocket stars");
        body.remove("firework_stars");check(blast(envelope).fireworkStars()==0,"TNT reply defaults to zero stars");
        body.addProperty("power",2.5);
        for(String operation:List.of("prepare","commit")){
            boolean commit=operation.equals("commit");
            body.addProperty("operation",operation);envelope.addProperty("seq",commit?2:1);
            for(String result:List.of(commit?"applied":"empty","rejected")){
                body.addProperty("result",result);body.addProperty("reason",result.equals("rejected")?"stale_source":"");
                rejectRocket(()->blast(envelope),"Missing star count on "+operation+" "+result);
                body.addProperty("firework_stars",3);check(blast(envelope).fireworkStars()==3,"Star count on "+operation+" "+result);
                body.remove("firework_stars");
            }
        }
    }
    private static GameplayProjectileProtocol.Reply projectile(String text){return GameplayProjectileProtocol.parse(text,ID,WORLD,SURFACE);}
    private static void rejectProjectile(String text,String reason){try{projectile(text);throw new AssertionError(reason);}catch(IllegalArgumentException expected){checks++;}}
    private static void snapshotFiles()throws Exception{
        Path directory=Files.createTempDirectory("minecome-combat-snapshot-");
        try{
            Path file=directory.resolve("host-combat.json");
            check(GameplayCombatSnapshot.read(file)==null,"Missing atomic publication is unavailable, not malformed");
            rejectFile(directory,"Directory is not a combat snapshot");
            Files.write(file,new byte[0]);check("".equals(GameplayCombatSnapshot.read(file)),"Empty snapshot remains available to the strict parser");
            Files.writeString(file,"x".repeat(131072),StandardCharsets.UTF_8);
            check(GameplayCombatSnapshot.read(file).length()==131072,"Snapshot at byte bound retained");
            Files.write(file,new byte[131073]);rejectFile(file,"Oversized file rejected before allocation");
            Files.write(file,new byte[]{(byte)0xc3,(byte)0x28});rejectFile(file,"Malformed UTF8 rejected without replacement characters");
            Files.writeString(file,snapshot().toString(),StandardCharsets.UTF_8);
            check(parse(GameplayCombatSnapshot.read(file)).seq()==1,"Complete valid file parsed");
            windowsSharing(file);
            Path link=directory.resolve("linked.json");boolean linked=false;
            try{Files.createSymbolicLink(link,file);linked=true;}catch(UnsupportedOperationException|FileSystemException unavailable){System.out.println("Combat snapshot symlink creation unavailable: "+unavailable.getClass().getSimpleName());}
            if(linked){rejectFile(link,"Symbolic link rejected instead of followed");Files.delete(link);}

            // Race the production reader against actual atomic file replacement,
            // including different byte lengths. A reader must see one intact
            // generation or unavailable; never a false malformed-file failure.
            Path temporary=directory.resolve("publication.tmp");var done=new AtomicBoolean();var failure=new AtomicReference<Throwable>();var writes=new AtomicInteger();
            var writer=new Thread(()->{try{
                for(int sequence=2;sequence<=501;sequence++){
                    var value=snapshot();value.addProperty("seq",sequence);value.getAsJsonArray("actors").get(0).getAsJsonObject().addProperty("x",sequence);
                    Files.writeString(temporary,value+" ".repeat(sequence%97),StandardCharsets.UTF_8);
                    long deadline=System.nanoTime()+2_000_000_000L;
                    for(;;){try{Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);break;}
                        catch(AccessDeniedException busy){if(System.nanoTime()>=deadline)throw busy;Thread.sleep(1);}}
                    writes.incrementAndGet();
                }
            }catch(Throwable error){failure.set(error);}finally{done.set(true);}},"CombatSnapshotAtomicWriter");
            long deadline=System.nanoTime()+10_000_000_000L;int reads=0,overlap=0;long previous=1;writer.start();
            try{
                do{
                    if(System.nanoTime()>=deadline)throw new AssertionError("Atomic snapshot race deadline");
                    String text=GameplayCombatSnapshot.read(file);if(text==null)continue;var value=parse(text);
                    if(value.seq()<previous||value.seq()>1&&value.actors().getFirst().x()!=value.seq())throw new AssertionError("Torn/reversed atomic snapshot");
                    previous=value.seq();reads++;if(writes.get()>0&&!done.get())overlap++;
                }while(!done.get());
            }finally{writer.join(3000);}
            if(failure.get()!=null)throw new AssertionError("Atomic publisher failed",failure.get());
            check(!writer.isAlive()&&writes.get()==500,"All500 actual atomic replacements completed");
            check(reads>0&&overlap>0,"Production reads overlapped active atomic replacement");
            check(parse(GameplayCombatSnapshot.read(file)).seq()==501,"Final complete publication retained");
            System.out.println("Combat snapshot atomic race: "+writes.get()+" replacements, "+reads+" reads, "+overlap+" during replacement");
        }finally{
            try(var children=Files.list(directory)){for(var child:children.toList())Files.deleteIfExists(child);}
            Files.delete(directory);
        }
    }
    private static void rejectFile(Path path,String reason)throws IOException{
        try{if(GameplayCombatSnapshot.read(path)==null)throw new AssertionError(reason+" was incorrectly ignored");throw new AssertionError(reason);}
        catch(IOException expected){checks++;}
    }
    private static void windowsSharing(Path file)throws Exception{
        if(!System.getProperty("os.name").startsWith("Windows"))return;
        long sourceUtc=parse(GameplayCombatSnapshot.read(file)).utc();
        // A real Windows handle denying read sharing reproduces the generic
        // FileSystemException seen during native atomic publication. No mocked
        // exception/message matching and no games or external helper process.
        try(var held=FileChannel.open(file,StandardOpenOption.READ,ExtendedOpenOption.NOSHARE_READ,
                ExtendedOpenOption.NOSHARE_WRITE,ExtendedOpenOption.NOSHARE_DELETE)){
            try(var attempted=FileChannel.open(file,StandardOpenOption.READ)){throw new AssertionError("Windows sharing fixture did not exclude readers");}
            catch(FileSystemException conflict){check(conflict.getClass()==FileSystemException.class,"Actual sharing violation is generic FileSystemException");}
            long begun=System.nanoTime();
            for(int i=0;i<32;i++)check(GameplayCombatSnapshot.read(file)==null,"Sharing conflict is unavailable without failing validation");
            check(System.nanoTime()-begun<2_000_000_000L,"Unavailable reads return promptly for ongoing guest publication");
        }
        var resumed=parse(GameplayCombatSnapshot.read(file));
        check(resumed.seq()==1&&resumed.utc()==sourceUtc,"Read resumes after handle closes without retimestamping source");
        check(!resumed.fresh(sourceUtc+501),"Recovery cannot renew an expired source snapshot");
        System.out.println("Combat snapshot Windows sharing: generic FileSystemException reproduced,32 unavailable reads, unchanged source deadline");
    }
    private static JsonObject snapshot(){
        var j=GameplayCombatProtocol.identity(ID,WORLD,SURFACE,"minecome_gameplay_combat_host_v1");j.addProperty("seq",1);j.addProperty("utc_ms",NOW);j.addProperty("hit_ack",0);
        var actors=new JsonArray();var a=new JsonObject();a.addProperty("token",1);a.addProperty("x",122.5);a.addProperty("y",2045.25);a.addProperty("z",56.75);a.addProperty("width",.6);a.addProperty("height",1.8);a.addProperty("health",100);a.addProperty("max_health",100);a.addProperty("alive",true);actors.add(a);j.add("actors",actors);
        var hurts=new JsonArray();var h=new JsonObject();h.addProperty("seq",1);h.addProperty("attacker_token",1);h.addProperty("damage",4);h.addProperty("kind","melee");h.addProperty("source_utc_ms",NOW);hurts.add(h);j.add("hurts",hurts);return j;
    }
}

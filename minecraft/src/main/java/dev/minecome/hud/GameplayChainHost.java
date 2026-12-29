package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlastProtocol;
import dev.minecome.gameplay.GameplayBlastProtocol.Request;
import dev.minecome.gameplay.GameplayCombatProtocol;
import dev.minecome.gameplay.GameplayCombatSnapshot;
import dev.minecome.terrain.GroundSurface;

import java.io.IOException;
import java.nio.file.*;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Standalone blast peer. Delay each half of the real exchange without blocking a tick. */
final class GameplayChainHost {
    private static final long DELAY_NS=75_000_000L;
    private final HudInputProtocol.Identity identity;
    private final String world;
    private final boolean finishEmpty,acrossRespawn;
    private boolean waitingForRespawn,replaced;
    private final GroundSurface surface;
    private final Path combat,guest,host;
    private final Set<String> prepared=new HashSet<>();
    private String owner,lastText;
    private Request pending,grant;
    private JsonObject answer;
    private long receivedAt,grantedAt,combatFrames,minDelay=Long.MAX_VALUE,maxDelay,maxAge;
    private int replies,committed,empty,offered;

    GameplayChainHost(Path evidenceDir,HudInputProtocol.Identity identity,String world,GroundSurface surface)throws IOException{
        if(!Boolean.getBoolean("minecome.gameplay")||!Boolean.getBoolean("minecome.gameplayStandalone")||
                !Boolean.getBoolean("minecome.gameplayCombat")||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Set.of("chain","chain-stack","chain-life").contains(System.getProperty("minecome.gameplayFixture",""))||!"standalone_fixture".equals(surface.sourceKind()))
            throw new IOException("Delayed blasts require the standalone chain fixture");
        this.identity=identity;this.world=world;this.surface=surface;
        // Keep the original ten-charge case on the two-message protocol.
        finishEmpty="chain-stack".equals(System.getProperty("minecome.gameplayFixture"));
        acrossRespawn="chain-life".equals(System.getProperty("minecome.gameplayFixture"));
        var dir=evidenceDir.toRealPath();
        combat=dir.resolve("host-combat.json");guest=dir.resolve("blasts.json");host=dir.resolve("host-blasts.json");
        for(var path:List.of(combat,guest,host))if(!Files.notExists(path,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Chain fixture transport already present: "+path);
    }

    private static boolean publish(Path path,JsonObject value)throws IOException{
        var temp=path.resolveSibling(path.getFileName()+".fixture.tmp");
        Files.writeString(temp,value.toString(),StandardOpenOption.CREATE_NEW);
        try{
            Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return true;
        }catch(FileSystemException busy){
            Files.deleteIfExists(temp);
            return false;
        }
    }

    private Request decode(String text)throws IOException{
        if(text.length()>8192)throw new IOException("Oversized chain blast");
        try{
            var j=JsonParser.parseString(text).getAsJsonObject();var q=j.getAsJsonObject("request");
            var p=q.getAsJsonObject("center");
            var center=new GameplayCombatProtocol.Point(p.get("x").getAsDouble(),p.get("y").getAsDouble(),p.get("z").getAsDouble());
            var r=new Request(j.get("seq").getAsLong(),j.get("utc_ms").getAsLong(),q.get("operation").getAsString(),
                    q.get("explosion").getAsString(),q.get("owner").getAsString(),q.get("prepare_seq").getAsLong(),center,List.of());
            // The only sender is GameplayBlasts.filesStep. Exact re-encoding also checks the
            // entire session identity, fixed power, empty targets, and duplicate or extra keys.
            var mc=GameplayCombatProtocol.toMinecraft(center,surface);
            if(!text.equals(GameplayBlastProtocol.request(r,identity,world,surface).toString())||
                    !r.explosion().matches("[0-9a-f]{32}")||!r.owner().matches("[0-9a-f]{32}")||
                    !(Math.max(Math.abs(center.x()),Math.max(Math.abs(center.y()),Math.abs(center.z())))<=100000)||
                    !surface.containsFeet(mc.x(),mc.z(),0))throw new IOException("Invalid chain blast identity, center or payload");
            if(r.seq()!=replies+1||r.seq()>20||owner!=null&&!owner.equals(r.owner()))
                throw new IOException("Chain blast sequence or owner changed");
            if(grant==null){
                if(!r.operation().equals("prepare")||r.prepareSeq()!=0||prepared.contains(r.explosion()))
                    throw new IOException("Expected unique chain prepare");
            }else if(!r.operation().equals("commit")||r.prepareSeq()!=grant.seq()||!r.explosion().equals(grant.explosion())||
                    !r.center().equals(grant.center()))throw new IOException("Chain commit differs from prepared blast");
            return r;
        }catch(RuntimeException e){throw new IOException("Malformed chain blast",e);}
    }

    private JsonObject reply(Request r,long now){
        var j=GameplayCombatProtocol.identity(identity,world,surface,"minecome_gameplay_blasts_host_v1");
        j.addProperty("seq",r.seq());j.addProperty("utc_ms",now);j.addProperty("request_utc_ms",r.utc());
        var body=GameplayBlastProtocol.request(r,identity,world,surface).getAsJsonObject("request");
        body.remove("targets");body.addProperty("prepare_seq",grant==null?r.seq():r.prepareSeq());
        body.addProperty("result",grant!=null?"applied":finishEmpty?"empty":"prepared");body.addProperty("reason","");
        var actors=new JsonArray();
        if(acrossRespawn&&grant==null&&replaced){
            // An exposed simulated target would be hurt if the replacement
            // could claim this blast. decode() insists on an empty commit.
            var actor=new JsonObject();
            actor.addProperty("token",1);
            actor.addProperty("x",r.center().x()+.75);actor.addProperty("y",r.center().y());
            actor.addProperty("z",r.center().z()-.06125);actor.addProperty("width",.6);actor.addProperty("height",1.8);
            actor.addProperty("health",100);actor.addProperty("max_health",100);actor.addProperty("alive",true);
            actor.addProperty("exposure","1".repeat(45));actors.add(actor);
        }
        body.add("actors",actors);body.add("outcomes",new JsonArray());j.add("reply",body);
        return j;
    }

    void tick()throws IOException{
        long now=System.currentTimeMillis();
        if(now>=identity.expires())throw new IOException("Chain fixture lease expired");
        var state=GameplayCombatProtocol.identity(identity,world,surface,"minecome_gameplay_combat_host_v1");
        state.addProperty("seq",combatFrames+1);state.addProperty("utc_ms",now);
        state.add("actors",new JsonArray());state.add("hurts",new JsonArray());state.addProperty("hit_ack",0);
        if(publish(combat,state))combatFrames++;

        String text=GameplayCombatSnapshot.read(guest);
        if(pending==null){
            if(text==null||text.equals(lastText))return;
            pending=decode(text);lastText=text;receivedAt=System.nanoTime();
        }else if(text!=null&&!text.equals(lastText))throw new IOException("Chain blast changed before acknowledgement");
        now=System.currentTimeMillis();
        long elapsed=System.nanoTime()-receivedAt;
        if(pending.utc()<=0||pending.utc()>now+50||now-pending.utc()>500||
                grant!=null&&System.nanoTime()-grantedAt>1_000_000_000L)
            throw new IOException("Chain blast source or grant expired");
        // Exercise an active grant across vanilla's replacement without
        // altering its timestamps, lease, fuse, or the normal receipt checks.
        if(acrossRespawn&&grant==null&&prepared.size()==1&&!replaced){
            waitingForRespawn=true;return;
        }
        if(text==null||elapsed<DELAY_NS)return;
        // A sharing conflict retries the same immutable receipt on a later tick.
        if(answer==null)answer=reply(pending,now);
        if(!publish(host,answer))return;
        offered+=answer.getAsJsonObject("reply").getAsJsonArray("actors").size();
        if(grant==null){
            owner=pending.owner();prepared.add(pending.explosion());
            if(finishEmpty)empty++;
            else{grant=pending;grantedAt=System.nanoTime();}
        }else{grant=null;committed++;}
        long delay=elapsed/1_000_000L;
        minDelay=Math.min(minDelay,delay);maxDelay=Math.max(maxDelay,delay);maxAge=Math.max(maxAge,now-pending.utc());
        replies++;pending=null;answer=null;
    }

    boolean awaitingRespawn(){return waitingForRespawn&&!replaced;}
    void replacedPlayer(){
        if(!awaitingRespawn()||pending==null||grant!=null||prepared.size()!=1)
            throw new IllegalStateException("No outstanding second blast at respawn");
        replaced=true;
    }
    boolean finished(int expected){
        return expected>0&&pending==null&&grant==null&&prepared.size()==expected&&committed+empty==expected&&replies==expected+committed;
    }

    JsonObject evidence(){
        var j=new JsonObject();
        j.addProperty("combat_frames",combatFrames);j.addProperty("actors",offered);j.addProperty("replies",replies);
        j.addProperty("prepared",prepared.size());j.addProperty("committed",committed);j.addProperty("empty_completed",empty);j.addProperty("unique_explosions",prepared.size());
        j.addProperty("pending",pending!=null||grant!=null);
        if(acrossRespawn)j.addProperty("crossed_respawn",waitingForRespawn&&replaced);
        j.addProperty("min_delay_ms",replies==0?0:minDelay);j.addProperty("max_delay_ms",maxDelay);j.addProperty("max_request_age_ms",maxAge);
        return j;
    }
}

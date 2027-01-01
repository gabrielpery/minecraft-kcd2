package dev.minecome.gameplay;

import com.google.gson.*;
import com.google.gson.internal.LazilyParsedNumber;
import com.google.gson.stream.*;
import dev.minecome.hud.HudInputProtocol;
import dev.minecome.terrain.GroundSurface;
import dev.minecome.terrain.GroundPatch;
import java.io.*;
import java.util.*;

/** Bounded, duplicate-safe combat snapshots. No game calls or mutable entities. */
public final class GameplayCombatProtocol {
    // Monotonic for one session, independent of the small live snapshot and queue limits.
    static final int MAX_ACTOR_TOKEN=10_000_000;
    public record Point(double x,double y,double z){}
    public record Actor(int token,double x,double y,double z,float width,float height,double health,double maxHealth,boolean alive){}
    /** Keep the original KCD vector in the immutable replay identity. It is
     * a direction of travel, never a location or a requested damage amount. */
    public record Hurt(long seq,int attackerToken,float damage,long sourceUtc,String kind,Point impactVelocity){
        public Hurt(long seq,int attackerToken,float damage,long sourceUtc,String kind){
            this(seq,attackerToken,damage,sourceUtc,kind,null);
        }
        public Hurt{
            if(impactVelocity!=null&&(!"projectile".equals(kind)||!bounded(impactVelocity.x())||
                    !bounded(impactVelocity.y())||!bounded(impactVelocity.z())||squared(impactVelocity)<=1e-12))
                throw new IllegalArgumentException("Invalid incoming projectile velocity");
        }
        private static boolean bounded(double n){return Double.isFinite(n)&&Math.abs(n)<=1_000_000;}
        private static double squared(Point p){return p.x()*p.x()+p.y()*p.y()+p.z()*p.z();}
        public Point travelDirection(){
            var p=impactVelocity;
            if(p==null)return null;
            // Host east, north, up -> Minecraft east, up, south.
            double n=Math.sqrt(squared(p));
            return new Point(p.x()/n,p.z()/n,-p.y()/n);
        }
    }
    public record Snapshot(long seq,long utc,List<Actor> actors,List<Hurt> hurts,long hitAck,boolean hurtAppend,long burnAck,int swordMask,int hitMask,int talkToken,String talkName){
        public Snapshot(long seq,long utc,List<Actor> actors,List<Hurt> hurts,long hitAck,boolean hurtAppend,long burnAck,int swordMask,int hitMask){
            this(seq,utc,actors,hurts,hitAck,hurtAppend,burnAck,swordMask,hitMask,0,"");
        }
        public String talkHint(long now){
            return talkToken!=0&&fresh(now)&&now-utc<=225?talkName:null;
        }
        public Snapshot(long seq,long utc,List<Actor> actors,List<Hurt> hurts,long hitAck,boolean hurtAppend,long burnAck,int swordMask){
            this(seq,utc,actors,hurts,hitAck,hurtAppend,burnAck,swordMask,swordMask);
        }
        public boolean fresh(long now){return now>=utc-50&&now-utc<=500;}

        /** An unchanged sample can deliver one first set of admitted hurts.
         * It cannot move actors, renew clocks or acknowledge an attack. */
        public boolean follows(Snapshot old){
            if(old==null)return true;
            if(seq!=old.seq)return seq>old.seq&&utc>=old.utc&&burnAck>=old.burnAck&&
                    (hitAck!=old.hitAck||swordMask==old.swordMask&&hitMask==old.hitMask);
            return hurtAppend&&!old.hurtAppend&&old.hurts.isEmpty()&&!hurts.isEmpty()&&
                    utc==old.utc&&hitAck==old.hitAck&&burnAck==old.burnAck&&swordMask==old.swordMask&&hitMask==old.hitMask&&
                    talkToken==old.talkToken&&talkName.equals(old.talkName)&&actors.equals(old.actors);
        }
    }
    private static final Set<String> ROOT=Set.of("schema","kind","run","world_id","target_pid","target_start_filetime","patch_run","patch_sha256","seq","utc_ms","actors","hurts","hit_ack");
    private static final Set<String> APPEND_ROOT,BURN_ROOT,BURN_APPEND_ROOT;
    static{
        var fields=new HashSet<>(ROOT);fields.add("hurt_append");APPEND_ROOT=Set.copyOf(fields);
        fields.add("burn_ack");BURN_APPEND_ROOT=Set.copyOf(fields);
        fields.remove("hurt_append");BURN_ROOT=Set.copyOf(fields);
    }
    private GameplayCombatProtocol(){}
    public static Point toMinecraft(Point p,GroundSurface s){return new Point(p.x()-s.centerX(),p.z()-s.centerZ()+GroundPatch.ANCHOR_Y,s.centerY()-p.y());}
    public static Point toHost(Point p,GroundSurface s){return new Point(s.centerX()+p.x(),s.centerY()-p.z(),s.centerZ()+p.y()-GroundPatch.ANCHOR_Y);}
    public static Snapshot parse(String text,HudInputProtocol.Identity identity,String world,GroundSurface surface){
        if(text==null||text.length()>131072)throw new IllegalArgumentException("Oversized combat snapshot");
        try(var reader=new JsonReader(new StringReader(text))){
            reader.setLenient(false);var root=element(reader,0).getAsJsonObject();if(reader.peek()!=JsonToken.END_DOCUMENT)throw new IOException("Trailing combat document");
            boolean append=root.has("hurt_append");
            boolean fire=root.has("burn_ack");
            int swordMask=root.has("sword_mask")?(int)integer(root,"sword_mask",1,255):0;
            if(swordMask!=0)root.remove("sword_mask");
            int hitMask=root.has("hit_mask")?(int)integer(root,"hit_mask",1,255):swordMask;
            if((swordMask&~hitMask)!=0)throw new IOException("Ignition without a confirmed hit");
            root.remove("hit_mask");
            int talkToken=0;String talkName="";
            if(root.has("talk_token")&&root.has("talk_name")){
                talkToken=(int)integer(root,"talk_token",1,MAX_ACTOR_TOKEN);
                talkName=string(root,"talk_name");
                if(talkName.length()>64||!talkName.equals(talkName.strip())||talkName.codePoints().anyMatch(
                        c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT||Character.getType(c)==Character.SURROGATE||
                                c==0x2028||c==0x2029||c==0xa7||c=='<'||c=='>'))throw new IOException("Invalid dialog label");
                root.remove("talk_token");root.remove("talk_name");
            }
            keys(root,fire?(append?BURN_APPEND_ROOT:BURN_ROOT):(append?APPEND_ROOT:ROOT));
            if(append&&!bool(root,"hurt_append"))throw new IOException("Invalid incoming append flag");
            if(integer(root,"schema",1,1)!=1||!string(root,"kind").equals("minecome_gameplay_combat_host_v1")||!string(root,"run").equals(identity.run())||
                    !string(root,"world_id").equals(world)||integer(root,"target_pid",1,Integer.MAX_VALUE)!=identity.targetPid()||
                    !string(root,"target_start_filetime").equals(Long.toUnsignedString(identity.targetStart()))||!string(root,"patch_run").equals(surface.run())||!string(root,"patch_sha256").equals(surface.sha256()))throw new IOException("Combat snapshot identity differs");
            long seq=integer(root,"seq",1,10_000_000),utc=integer(root,"utc_ms",1,Long.MAX_VALUE),ack=integer(root,"hit_ack",0,10_000_000);
            var actors=new ArrayList<Actor>();var tokens=new HashSet<Integer>();var list=array(root,"actors",32);
            for(var value:list){var a=value.getAsJsonObject();keys(a,Set.of("token","x","y","z","width","height","health","max_health","alive"));
                int token=(int)integer(a,"token",1,MAX_ACTOR_TOKEN);if(!tokens.add(token))throw new IOException("Duplicate native actor");
                double x=number(a,"x",-100000,100000),y=number(a,"y",-100000,100000),z=number(a,"z",-10000,10000);
                float width=(float)number(a,"width",.05,4),height=(float)number(a,"height",.05,8);
                double maximum=number(a,"max_health",.001,1000000),health=number(a,"health",0,maximum);boolean alive=bool(a,"alive");
                if(alive&&health<=0)throw new IOException("Native live actor has no health");
                actors.add(new Actor(token,x,y,z,width,height,health,maximum,alive));
            }
            if(talkToken!=0){
                boolean found=false;
                for(var actor:actors)if(actor.token()==talkToken&&actor.alive()){found=true;break;}
                if(!found)throw new IOException("Missing live dialog actor");
            }
            var hurts=new ArrayList<Hurt>();long previous=0;
            for(var value:array(root,"hurts",32)){
                var h=value.getAsJsonObject();
                boolean motion=h.has("impact_velocity");
                keys(h,motion?Set.of("seq","attacker_token","damage","kind","source_utc_ms","impact_velocity"):
                        Set.of("seq","attacker_token","damage","kind","source_utc_ms"));
                long number=integer(h,"seq",1,10_000_000);
                String kind=string(h,"kind");if(number<=previous||!Set.of("melee","projectile").contains(kind))throw new IOException("Invalid combat damage order/type");previous=number;
                long sourceUtc=integer(h,"source_utc_ms",1,Long.MAX_VALUE);if(sourceUtc>utc&&sourceUtc-utc>50)throw new IOException("Combat damage source is in the future");
                Point velocity=null;
                if(motion){
                    if(!h.get("impact_velocity").isJsonObject())throw new IOException("Expected impact velocity");
                    var v=h.getAsJsonObject("impact_velocity");
                    keys(v,Set.of("x","y","z"));
                    velocity=new Point(number(v,"x",-1e6,1e6),number(v,"y",-1e6,1e6),number(v,"z",-1e6,1e6));
                }
                hurts.add(new Hurt(number,(int)integer(h,"attacker_token",1,MAX_ACTOR_TOKEN),
                        (float)number(h,"damage",.001,1000),sourceUtc,kind,velocity));
            }
            if(append&&(hurts.isEmpty()||hurts.stream().anyMatch(h->!tokens.contains(h.attackerToken()))))
                throw new IOException("Missing attacker or hit in combat append");
            if(hitMask!=0&&ack==0)throw new IOException("Unbound damage result");
            return new Snapshot(seq,utc,List.copyOf(actors),List.copyOf(hurts),ack,append,fire?integer(root,"burn_ack",1,10_000_000):0,swordMask,hitMask,talkToken,talkName);
        }catch(IOException|RuntimeException e){throw new IllegalArgumentException("Invalid combat snapshot",e);}
    }
    public static JsonObject identity(HudInputProtocol.Identity id,String world,GroundSurface surface,String kind){
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind",kind);j.addProperty("run",id.run());j.addProperty("world_id",world);j.addProperty("target_pid",id.targetPid());j.addProperty("target_start_filetime",Long.toUnsignedString(id.targetStart()));j.addProperty("patch_run",surface.run());j.addProperty("patch_sha256",surface.sha256());return j;
    }
    static JsonElement element(JsonReader r,int depth)throws IOException{return element(r,depth,false);}
    static JsonElement element(JsonReader r,int depth,boolean allowNull)throws IOException{
        return element(r,depth,allowNull,4);
    }
    static JsonElement element(JsonReader r,int depth,boolean allowNull,int maxDepth)throws IOException{
        if(depth>maxDepth)throw new IOException("Combat nesting limit");
        return switch(r.peek()){
            case BEGIN_OBJECT->{r.beginObject();var j=new JsonObject();while(r.hasNext()){var key=r.nextName();if(key.length()>64||j.has(key)||j.size()>=32)throw new IOException("Duplicate/oversized combat object");j.add(key,element(r,depth+1,allowNull,maxDepth));}r.endObject();yield j;}
            case BEGIN_ARRAY->{r.beginArray();var a=new JsonArray();while(r.hasNext()){if(a.size()>=32)throw new IOException("Oversized combat array");a.add(element(r,depth+1,allowNull,maxDepth));}r.endArray();yield a;}
            case STRING->{var s=r.nextString();if(s.length()>128)throw new IOException("Oversized combat string");yield new JsonPrimitive(s);}
            case NUMBER->{var s=r.nextString();if(s.length()>64)throw new IOException("Oversized combat number");yield new JsonPrimitive(new LazilyParsedNumber(s));}
            case BOOLEAN->new JsonPrimitive(r.nextBoolean());
            case NULL->{if(!allowNull)throw new IOException("Unsupported combat null");r.nextNull();yield JsonNull.INSTANCE;}
            default->throw new IOException("Unsupported combat value");
        };
    }
    static void keys(JsonObject j,Set<String> names)throws IOException{if(!j.keySet().equals(names))throw new IOException("Combat fields differ");}
    static String string(JsonObject j,String n)throws IOException{var v=j.get(n);if(!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isString())throw new IOException("Combat string required");return v.getAsString();}
    static long integer(JsonObject j,String n,long min,long max)throws IOException{var v=j.get(n);if(!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isNumber()||!v.getAsString().matches("[0-9]+"))throw new IOException("Exact combat integer required");long x=Long.parseLong(v.getAsString());if(x<min||x>max)throw new IOException("Combat integer bounds");return x;}
    static double number(JsonObject j,String n,double min,double max)throws IOException{var v=j.get(n);if(!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isNumber())throw new IOException("Combat number required");double x=v.getAsDouble();if(!Double.isFinite(x)||x<min||x>max)throw new IOException("Combat number bounds");return x;}
    static boolean bool(JsonObject j,String n)throws IOException{var v=j.get(n);if(!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isBoolean())throw new IOException("Combat boolean required");return v.getAsBoolean();}
    static JsonArray array(JsonObject j,String n,int maximum)throws IOException{var v=j.get(n);if(!v.isJsonArray()||v.getAsJsonArray().size()>maximum)throw new IOException("Combat array required");return v.getAsJsonArray();}
}

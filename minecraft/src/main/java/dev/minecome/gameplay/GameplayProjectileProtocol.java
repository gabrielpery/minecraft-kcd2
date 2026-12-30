package dev.minecome.gameplay;

import com.google.gson.*;
import com.google.gson.stream.*;
import dev.minecome.hud.HudInputProtocol;
import dev.minecome.terrain.GroundSurface;
import java.io.*;
import java.util.List;
import java.util.Set;
import static dev.minecome.gameplay.GameplayCombatProtocol.*;

/** Immutable one-request/one-receipt trajectory transport, separate from eye-based melee. */
public final class GameplayProjectileProtocol {
    // GameplayGlideSafety admits at most 4 m/tick. A fully drawn bow adds
    // 3 m/tick plus vanilla spread. Tridents share the same launch overload.
    private static final java.util.regex.Pattern PROJECTILE_ID=java.util.regex.Pattern.compile("[0-9a-f]{32}");
    static final double GLIDE_STEP=7.125;
    static boolean validStep(double length,boolean glide){
        return length>=.00001&&length<=(glide?GLIDE_STEP:4);
    }
    static boolean validGlideMotion(double x,double y,double z){return x*x+y*y+z*z<=16.000001;}
    static boolean validGlideBase(double x,double y,double z){
        double squared=x*x+y*y+z*z;
        return squared>=.28*.28&&squared<=3.1*3.1;
    }
    public record Request(long seq,long utc,String operation,String projectile,int segment,Point from,Point to,
                          int token,float damage,String profile,Point motion,List<String> retired,
                          List<GameplayPiercingProtocol.Damage> targets){
        public Request(long seq,long utc,String operation,String projectile,int segment,Point from,Point to,
                       int token,float damage,String profile,Point motion,List<String> retired){
            this(seq,utc,operation,projectile,segment,from,to,token,damage,profile,motion,retired,List.of());
        }
        public Request(long seq,long utc,String operation,String projectile,int segment,Point from,Point to,
                       int token,float damage,String profile,Point motion){
            this(seq,utc,operation,projectile,segment,from,to,token,damage,profile,motion,List.of());
        }
        public Request(long seq,long utc,String operation,String projectile,int segment,Point from,Point to,int token,float damage){
            this(seq,utc,operation,projectile,segment,from,to,token,damage,null,null);
        }
        boolean direct(){return profile==null||"glide".equals(profile);}
        public Request {
            retired=List.copyOf(retired);
            if(!retired.isEmpty()&&(!"trace".equals(operation)||segment!=1||retired.size()>16||
                    retired.contains(projectile)||Set.copyOf(retired).size()!=retired.size()||
                    retired.stream().anyMatch(id->!PROJECTILE_ID.matcher(id).matches())))
                throw new IllegalArgumentException("Invalid retired projectile list");
            targets=List.copyOf(targets);
            int level=GameplayPiercingProtocol.level(profile);
            if("glide".equals(profile)){
                boolean trace="trace".equals(operation);
                if(!targets.isEmpty()||segment<1||from==null||to==null||
                        (trace?token!=0||damage!=0:!"impact".equals(operation)||token<=0||!(damage>0&&damage<=1000))||
                        (motion!=null)!=(trace&&segment==1))
                    throw new IllegalArgumentException("Invalid gliding weapon request");
                double x=to.x()-from.x(),y=to.y()-from.y(),z=to.z()-from.z();
                if(!validStep(Math.sqrt(x*x+y*y+z*z),true)||motion!=null&&
                        (!validGlideMotion(motion.x(),motion.y(),motion.z())||
                         !validGlideBase(x-motion.x(),y-motion.y(),z-motion.z())))
                    throw new IllegalArgumentException("Invalid gliding weapon motion");
            }else if(level>0||!targets.isEmpty())GameplayPiercingProtocol.validate(level,operation,token,damage,motion,targets);
            else if(profile!=null&&(!"trace".equals(operation)||token!=0||damage!=0||
                    !("throw".equals(profile)||"experience".equals(profile)||"potion".equals(profile)||"rocket".equals(profile))))
                throw new IllegalArgumentException("Invalid trace-only projectile");
            if("rocket".equals(profile)){
                // Yarn 1.21.1+build.3 CrossbowItem.getSpeed/shoot/createArrowEntity and
                // FireworkRocketEntity.tick, runtime/evidence/latency-20261229/*.txt.
                if(motion!=null||from==null||to==null)throw new IllegalArgumentException("Invalid rocket launch");
                double dx=to.x()-from.x(),dy=to.y()-from.y(),dz=to.z()-from.z();
                double length=Math.sqrt(dx*dx+dy*dy+dz*dz);
                if(!(length>=1.45&&length<=1.75))throw new IllegalArgumentException("Invalid rocket trace length");
            }
            if(motion!=null&&!"glide".equals(profile)&&(profile==null||segment!=1||
                    !(motion.x()*motion.x()+motion.y()*motion.y()<=.160000001&&Math.abs(motion.z())<=.65)))
                throw new IllegalArgumentException("Invalid launch motion");
        }
    }
    public record Reply(long seq,long utc,long requestUtc,String operation,String projectile,int segment,String result,String reason,
                        int token,Point contact,Point normal,Actor actor,Double before,Double after,
                        GameplayPiercingProtocol.Batch batch){
        public Reply(long seq,long utc,long requestUtc,String operation,String projectile,int segment,String result,String reason,
                     int token,Point contact,Point normal,Actor actor,Double before,Double after){
            this(seq,utc,requestUtc,operation,projectile,segment,result,reason,token,contact,normal,actor,before,after,null);
        }
    }
    private static final Set<String> ROOT=Set.of("schema","kind","run","world_id","target_pid","target_start_filetime","patch_run","patch_sha256","seq","utc_ms","request_utc_ms","reply");
    private static final Set<String> REPLY=Set.of("operation","projectile","segment","result","reason","actor_token","contact","normal","actor","before","after");
    private GameplayProjectileProtocol(){}
    public static JsonObject request(Request request,HudInputProtocol.Identity id,String world,GroundSurface surface){
        var j=identity(id,world,surface,"minecome_gameplay_projectiles_guest_v1");j.addProperty("seq",request.seq());j.addProperty("utc_ms",request.utc());
        var r=new JsonObject();r.addProperty("operation",request.operation());r.addProperty("projectile",request.projectile());r.addProperty("segment",request.segment());
        if(!request.retired().isEmpty()){
            var retired=new JsonArray();request.retired().forEach(retired::add);
            r.add("retired",retired);
        }
        if(!request.targets().isEmpty())r.add("targets",GameplayPiercingProtocol.targets(request.targets()));
        if(request.profile()!=null)r.addProperty("profile",request.profile());
        if(request.motion()!=null)r.add("motion",point(request.motion()));
        r.add("from",point(request.from()));r.add("to",point(request.to()));r.addProperty("actor_token",request.token());r.addProperty("damage_mc",request.damage());r.addProperty("damage_fraction",request.damage()/20d);j.add("request",r);return j;
    }
    public static Reply parse(String text,HudInputProtocol.Identity id,String world,GroundSurface surface){
        if(text==null||text.length()>8192)throw new IllegalArgumentException("Oversized projectile reply");
        try(var reader=new JsonReader(new StringReader(text))){
            reader.setLenient(false);
            var value=readReply(reader,id,world,surface);
            if(reader.peek()!=JsonToken.END_DOCUMENT)throw new IOException("Trailing projectile reply");
            return value;
        }catch(IOException|RuntimeException e){throw new IllegalArgumentException("Invalid projectile reply",e);}
    }
    static List<Reply> parseVolley(String text,int count,HudInputProtocol.Identity id,String world,GroundSurface surface){
        if(count<2||count>3||text==null||text.length()>8192)
            throw new IllegalArgumentException("Invalid projectile volley bounds");
        try(var reader=new JsonReader(new StringReader(text))){
            reader.setLenient(false);
            reader.beginArray();
            var values=new java.util.ArrayList<Reply>(count);
            for(int i=0;i<count;i++){
                var reply=readReply(reader,id,world,surface);
                if(!reply.operation().equals("trace")||reply.batch()!=null||
                        i>0&&(reply.seq()!=values.getFirst().seq()+i||reply.utc()!=values.getFirst().utc()||
                            reply.requestUtc()!=values.getFirst().requestUtc())||
                        values.stream().anyMatch(v->v.projectile().equals(reply.projectile())))
                    throw new IOException("Inconsistent projectile volley");
                values.add(reply);
            }
            reader.endArray();
            if(reader.peek()!=JsonToken.END_DOCUMENT)throw new IOException("Trailing volley reply");
            return List.copyOf(values);
        }catch(IOException|RuntimeException e){throw new IllegalArgumentException("Invalid projectile volley reply",e);}
    }
    private static Reply readReply(JsonReader reader,HudInputProtocol.Identity id,String world,GroundSurface surface)throws IOException{
        // reply.contacts[i].actor.token is the deepest accepted field.
        var j=element(reader,0,true,5).getAsJsonObject();keys(j,ROOT);
        if(integer(j,"schema",1,1)!=1||!string(j,"kind").equals("minecome_gameplay_projectiles_host_v1")||!string(j,"run").equals(id.run())||!string(j,"world_id").equals(world)||
            integer(j,"target_pid",1,Integer.MAX_VALUE)!=id.targetPid()||!string(j,"target_start_filetime").equals(Long.toUnsignedString(id.targetStart()))||
            !string(j,"patch_run").equals(surface.run())||!string(j,"patch_sha256").equals(surface.sha256()))throw new IOException("Projectile reply identity differs");
        long seq=integer(j,"seq",1,10_000_000),utc=integer(j,"utc_ms",1,Long.MAX_VALUE),requestUtc=integer(j,"request_utc_ms",1,Long.MAX_VALUE);
        var r=j.getAsJsonObject("reply");
        boolean batch=r.has("contacts")||r.has("outcomes");
        if(batch){
            var expected=new java.util.HashSet<>(REPLY);
            expected.add(string(r,"operation").equals("trace")?"contacts":"outcomes");keys(r,expected);
        }else keys(r,REPLY);
        String operation=string(r,"operation"),projectile=string(r,"projectile"),result=string(r,"result"),reason=string(r,"reason");
        if(!(operation.equals("trace")||operation.equals("impact"))||!PROJECTILE_ID.matcher(projectile).matches()||reason.length()>128)throw new IOException("Projectile reply operation/identity differs");
        int segment=(int)integer(r,"segment",1,4096),token=(int)integer(r,"actor_token",0,MAX_ACTOR_TOKEN);Point contact=point(r.getAsJsonObject("contact")),normal=point(r.getAsJsonObject("normal"));
        double normalSquared=normal.x()*normal.x()+normal.y()*normal.y()+normal.z()*normal.z();if(normalSquared>1.01)throw new IOException("Projectile normal bounds");
        Actor actor=null;
        if(!r.get("actor").isJsonNull()){
            var a=r.getAsJsonObject("actor");keys(a,Set.of("token","x","y","z","width","height","health","max_health","alive"));
            int actorToken=(int)integer(a,"token",1,MAX_ACTOR_TOKEN);double maximum=number(a,"max_health",.001,1_000_000),health=number(a,"health",0,maximum);boolean alive=bool(a,"alive");
            if(actorToken!=token||alive&&health<=0)throw new IOException("Projectile actor identity/health differs");
            actor=new Actor(actorToken,number(a,"x",-100000,100000),number(a,"y",-100000,100000),number(a,"z",-10000,10000),
                (float)number(a,"width",.05,4),(float)number(a,"height",.05,8),health,maximum,alive);
        }
        Double before=r.get("before").isJsonNull()?null:number(r,"before",0,1_000_000),after=r.get("after").isJsonNull()?null:number(r,"after",0,1_000_000);
        if(batch){
            if(token!=0||actor!=null||before!=null||after!=null||!reason.isEmpty()||
                    (result.equals("scenery")?normalSquared<.9:normalSquared>.00001))
                throw new IOException("Mixed or invalid piercing receipt");
            return new Reply(seq,utc,requestUtc,operation,projectile,segment,result,reason,0,contact,normal,null,null,null,
                    GameplayPiercingProtocol.decode(r,operation,result));
        }
        if(operation.equals("trace")){
            if(!Set.of("clear","scenery","actor","rejected").contains(result)||before!=null||after!=null||result.equals("actor")&&(actor==null||!actor.alive())||
                (result.equals("clear")||result.equals("scenery"))&&(token!=0||actor!=null)||result.equals("scenery")&&normalSquared<.9)throw new IOException("Projectile trace result differs");
        }else if(!Set.of("damaged","no_damage","rejected").contains(result)||(!result.equals("rejected")&&(token==0||before==null||after==null||after>before+.01)))throw new IOException("Projectile impact result differs");
        return new Reply(seq,utc,requestUtc,operation,projectile,segment,result,reason,token,contact,normal,actor,before,after);
    }
    static Point point(JsonObject j)throws IOException{keys(j,Set.of("x","y","z"));return new Point(number(j,"x",-100000,100000),number(j,"y",-100000,100000),number(j,"z",-100000,100000));}
    private static JsonObject point(Point point){var j=new JsonObject();j.addProperty("x",point.x());j.addProperty("y",point.y());j.addProperty("z",point.z());return j;}
}

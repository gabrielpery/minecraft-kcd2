package dev.minecome.gameplay;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static dev.minecome.gameplay.GameplayCombatProtocol.*;

/** Additional fields only for an explicitly profiled vanilla Piercing I–IV arrow.
 * All hits in a single vanilla tick share one source segment and one grant. */
public final class GameplayPiercingProtocol {
    static final int MAX_LEVEL=4;
    private GameplayPiercingProtocol(){}

    public record Contact(Actor actor,Point point){}
    public record Damage(int token,float amount){
        public Damage {
            if(token<1||token>MAX_ACTOR_TOKEN||!(amount>0&&amount<=1000))
                throw new IllegalArgumentException("Invalid piercing damage");
        }
    }
    public record Outcome(int token,String result,String reason,Double before,Double after){}
    public record Batch(List<Contact> contacts,List<Outcome> outcomes){
        public Batch {contacts=List.copyOf(contacts);outcomes=List.copyOf(outcomes);}
        boolean failed(){return outcomes.stream().anyMatch(o->o.result().equals("rejected"));}
    }

    static int level(String profile){
        if(profile==null)return 0;
        return switch(profile){
            case "pierce1"->1;case "pierce2"->2;case "pierce3"->3;case "pierce4"->4;
            default->0;
        };
    }
    static void validate(int level,String operation,int token,float amount,Point motion,List<Damage> targets){
        boolean trace="trace".equals(operation);
        if(token!=0||amount!=0||motion!=null||level<1||level>MAX_LEVEL||
                (!trace&&!"impact".equals(operation))||trace!=targets.isEmpty()||targets.size()>level+1)
            throw new IllegalArgumentException("Invalid piercing operation");
        if(!trace){
            var ids=new HashSet<Integer>();
            for(var target:targets)if(!ids.add(target.token()))throw new IllegalArgumentException("Repeated piercing target");
        }
    }
    static JsonArray targets(List<Damage> targets){
        var array=new JsonArray();
        for(var target:targets){
            var item=new JsonObject();item.addProperty("actor_token",target.token());
            item.addProperty("damage_mc",target.amount());item.addProperty("damage_fraction",target.amount()/20d);array.add(item);
        }
        return array;
    }

    static Batch decode(JsonObject body,String operation,String result)throws IOException{
        boolean trace=operation.equals("trace");
        if(trace){
            if(!result.equals("clear")&&!result.equals("scenery"))throw new IOException("Invalid piercing sweep result");
            var found=new ArrayList<Contact>();var tokens=new HashSet<Integer>();
            for(var value:array(body,"contacts",MAX_LEVEL+2)){
                var entry=value.getAsJsonObject();keys(entry,Set.of("actor","contact"));
                var a=entry.getAsJsonObject("actor");
                keys(a,Set.of("token","x","y","z","width","height","health","max_health","alive"));
                int id=(int)integer(a,"token",1,MAX_ACTOR_TOKEN);
                if(!tokens.add(id)||!bool(a,"alive"))throw new IOException("Duplicate or dead piercing target");
                double max=number(a,"max_health",.001,1_000_000);
                var actor=new Actor(id,number(a,"x",-100000,100000),number(a,"y",-100000,100000),number(a,"z",-10000,10000),
                        (float)number(a,"width",.05,4),(float)number(a,"height",.05,8),number(a,"health",.001,max),max,true);
                found.add(new Contact(actor,GameplayProjectileProtocol.point(entry.getAsJsonObject("contact"))));
            }
            return new Batch(found,List.of());
        }
        if(!operation.equals("impact")||!result.equals("applied"))throw new IOException("Invalid piercing receipt");
        var outcomes=new ArrayList<Outcome>();var tokens=new HashSet<Integer>();boolean failed=false;
        for(var value:array(body,"outcomes",MAX_LEVEL+1)){
            var o=value.getAsJsonObject();keys(o,Set.of("actor_token","result","reason","before","after"));
            int id=(int)integer(o,"actor_token",1,MAX_ACTOR_TOKEN);
            String status=string(o,"result"),why=string(o,"reason");
            Double before=health(o,"before"),after=health(o,"after");
            if(!tokens.add(id)||!Set.of("damaged","no_damage","rejected").contains(status))
                throw new IOException("Repeated or invalid piercing outcome");
            if(status.equals("rejected")){
                if(!why.matches("[a-z_]{1,80}")||(!why.equals("damage_unconfirmed")&&(before!=null||after!=null)))
                    throw new IOException("Invalid piercing rejection");
                failed=true;
            }else if(failed||!why.isEmpty()||before==null||after==null||before<=0||
                    (status.equals("damaged")?after>=before:!before.equals(after))){
                throw new IOException("Piercing health or outcome order differs");
            }
            outcomes.add(new Outcome(id,status,why,before,after));
        }
        if(outcomes.isEmpty())throw new IOException("Empty piercing impact");
        return new Batch(List.of(),outcomes);
    }
    private static Double health(JsonObject value,String key)throws IOException{
        return value.get(key).isJsonNull()?null:number(value,key,0,1_000_000);
    }

    static void verify(GameplayProjectileProtocol.Request request,GameplayProjectileProtocol.Reply reply){
        var batch=reply.batch();int n=level(request.profile());
        if((n>0)!=(batch!=null))throw new IllegalStateException("Piercing and regular receipts cannot be exchanged");
        if(batch==null)return;
        if(reply.token()!=0||reply.actor()!=null||reply.before()!=null||reply.after()!=null||!reply.reason().isEmpty())
            throw new IllegalStateException("Mixed piercing and single-target effects");
        var a=request.from();var b=request.to();
        if("impact".equals(request.operation())){
            if(!reply.result().equals("applied")||batch.outcomes().size()!=request.targets().size()||
                    !batch.contacts().isEmpty()||distanceSquared(reply.contact(),b)>.0001)
                throw new IllegalStateException("Piercing endpoints or counts changed");
            for(int i=0;i<batch.outcomes().size();i++)
                if(batch.outcomes().get(i).token()!=request.targets().get(i).token())
                    throw new IllegalStateException("Piercing outcome target changed");
            return;
        }
        if(!batch.outcomes().isEmpty()||batch.contacts().size()>n+2)
            throw new IllegalStateException("Too many contacts for piercing level");
        double dx=b.x()-a.x(),dy=b.y()-a.y(),dz=b.z()-a.z();
        double span=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(!Double.isFinite(span)||span<.000001||span>4.000001)throw new IllegalStateException("Invalid piercing segment");
        boolean wall="scenery".equals(reply.result());
        if(!wall&&(!"clear".equals(reply.result())||distanceSquared(reply.contact(),b)>.0001))
            throw new IllegalStateException("Piercing endpoint changed");
        double limit=wall?Math.sqrt(distanceSquared(reply.contact(),a)):span;
        double previous=-.002;
        for(var hit:batch.contacts()){
            var p=hit.point();var target=hit.actor();
            double x=p.x()-a.x(),y=p.y()-a.y(),z=p.z()-a.z();
            double along=(x*dx+y*dy+z*dz)/span;
            double perpendicular=x*x+y*y+z*z-along*along;
            if(!Double.isFinite(along)||along<-.002||along>limit+.002||along<previous-.00001||
                    perpendicular>.0025||Math.abs(p.x()-target.x())>target.width()/2+.35||
                    Math.abs(p.y()-target.y())>target.width()/2+.35||
                    p.z()<target.z()-.35||p.z()>target.z()+target.height()+.35)
                throw new IllegalStateException("Piercing contact order, segment or actor bounds changed");
            previous=along;
        }
    }
    private static double distanceSquared(Point a,Point b){
        double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();return x*x+y*y+z*z;
    }
}

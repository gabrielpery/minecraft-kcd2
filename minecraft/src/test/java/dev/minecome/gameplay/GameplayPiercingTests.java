package dev.minecome.gameplay;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayCombatProtocol.Point;
import dev.minecome.gameplay.GameplayPiercingProtocol.Damage;
import dev.minecome.gameplay.GameplayProjectileProtocol.Reply;
import dev.minecome.gameplay.GameplayProjectileProtocol.Request;
import dev.minecome.hud.HudInputProtocol;
import dev.minecome.terrain.GroundSurface;
import java.util.ArrayList;
import java.util.List;

/** Identity, ordering, geometry, grant lifetime and partial failures. */
final class GameplayPiercingTests {
    private final HudInputProtocol.Identity identity;
    private final String world;
    private final GroundSurface surface;
    private int checks;
    private static final String SHOT="1".repeat(32),NEXT="2".repeat(32);
    private static final Point FROM=new Point(0,0,2),TO=new Point(3,0,2);

    GameplayPiercingTests(HudInputProtocol.Identity identity,String world,GroundSurface surface){
        this.identity=identity;this.world=world;this.surface=surface;
    }
    private void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    private void reject(Runnable action){
        checks++;
        try{action.run();throw new AssertionError("Invalid piercing event accepted");}
        catch(IllegalStateException|IllegalArgumentException expected){}
    }
    private static Request trace(int level){return new Request(0,0,"trace",SHOT,1,FROM,TO,0,0,"pierce"+level,null);}
    private static Request impact(int level,List<Damage> targets){return new Request(0,0,"impact",SHOT,1,FROM,TO,0,0,"pierce"+level,null,List.of(),targets);}
    private static JsonObject point(double x,double y,double z){
        var p=new JsonObject();p.addProperty("x",x);p.addProperty("y",y);p.addProperty("z",z);return p;
    }
    private static JsonObject hit(int token,double x){
        var c=new JsonObject();var a=point(x+.3,0,1);
        a.addProperty("token",token);a.addProperty("width",.6);a.addProperty("height",1.8);
        a.addProperty("alive",true);a.addProperty("health",100);a.addProperty("max_health",100);
        c.add("actor",a);c.add("contact",point(x,0,2));return c;
    }
    private static JsonObject outcome(int token,boolean failure){
        var o=new JsonObject();o.addProperty("actor_token",token);
        o.addProperty("result",failure?"rejected":"damaged");o.addProperty("reason",failure?"target_changed":"");
        if(failure){o.add("before",JsonNull.INSTANCE);o.add("after",JsonNull.INSTANCE);}
        else{o.addProperty("before",100);o.addProperty("after",70);}
        return o;
    }
    private JsonObject envelope(Request q,boolean wall,JsonArray list){
        var j=GameplayCombatProtocol.identity(identity,world,surface,"minecome_gameplay_projectiles_host_v1");
        j.addProperty("seq",q.seq());j.addProperty("utc_ms",q.utc()+1);j.addProperty("request_utc_ms",q.utc());
        boolean trace=q.operation().equals("trace");var b=new JsonObject();j.add("reply",b);
        b.addProperty("operation",q.operation());b.addProperty("projectile",q.projectile());b.addProperty("segment",1);
        b.addProperty("actor_token",0);b.addProperty("reason","");b.addProperty("result",trace?(wall?"scenery":"clear"):"applied");
        b.add("contact",point(wall?2.5:3,0,2));b.add("normal",point(wall?-1:0,0,0));
        b.add("actor",JsonNull.INSTANCE);b.add("before",JsonNull.INSTANCE);b.add("after",JsonNull.INSTANCE);
        b.add(trace?"contacts":"outcomes",list);return j;
    }
    private Reply parse(JsonObject root){return GameplayProjectileProtocol.parse(root.toString(),identity,world,surface);}
    private void flight(int level,boolean wall,boolean failed){
        var d=new GameplayProjectileDispatch();d.offer(trace(level),0);
        var q=d.next(100,1);var contacts=new JsonArray();
        for(int i=1;i<=level+2;i++)contacts.add(hit(i,.35*i));
        var grant=envelope(q,wall,contacts);var body=grant.getAsJsonObject("reply");
        var malformed=body.remove("contacts");reject(()->d.deliver(q,parse(grant),101));body.add("contacts",malformed);
        body.addProperty("actor_token",1);reject(()->parse(grant));body.addProperty("actor_token",0);
        body.add("outcomes",new JsonArray());reject(()->parse(grant));body.remove("outcomes");
        contacts.add(hit(1,2.4));reject(()->parse(grant));contacts.remove(contacts.size()-1);
        var first=contacts.set(0,hit(100,2.6));
        reject(()->d.deliver(q,parse(grant),101));
        contacts.set(0,hit(1,.35));contacts.get(0).getAsJsonObject().getAsJsonObject("contact").addProperty("y",.1);
        reject(()->d.deliver(q,parse(grant),101));contacts.set(0,first);
        var good=parse(grant);
        d.deliver(q,good,101);check(d.retains(1)&&d.retains(level+2),"Every generation retained");
        check(!d.permitsPiercing(SHOT,1,0,1),"Receipt must be consumed on the server first");
        check(d.poll(SHOT,"trace",102)==good,"Sweep delivered once");
        check(!d.permits(SHOT,1,1)&&d.permitsPiercing(SHOT,1,0,1)&&!d.permitsPiercing(SHOT,1,0,2),"No single hit or substitution");
        reject(()->d.offer(impact(level,List.of(new Damage(2,6))),2));
        reject(()->d.offer(impact(level,List.of(new Damage(1,6),new Damage(3,6))),2));
        reject(()->d.offer(impact(level==1?2:1,List.of(new Damage(1,6))),2));
        var targets=new ArrayList<Damage>();
        for(int i=1;i<=level+1;i++)targets.add(new Damage(i,6));
        d.offer(impact(level,targets),3);targets.clear();
        var commit=d.next(104,4);
        var encoded=GameplayProjectileProtocol.request(commit,identity,world,surface).getAsJsonObject("request");
        check(commit.targets().size()==level+1&&encoded.getAsJsonArray("targets").get(0).getAsJsonObject()
                .get("damage_fraction").getAsDouble()==.3,"Damage snapshot and fraction");
        check(d.retains(1)&&!d.retains(level+2),"Retain only consumed rows while damage is outstanding");
        var results=new JsonArray();
        for(int i=1;i<=level+1;i++)results.add(outcome(i,failed&&i==level+1));
        var reply=envelope(commit,false,results);
        var last=results.set(level,outcome(76,false));
        reject(()->d.deliver(commit,parse(reply),105));
        var normal=results.set(0,outcome(1,true));reject(()->parse(reply));results.set(0,normal);results.set(level,last);
        check(!d.continuationPending(commit),"Cannot prequeue another segment before confirmation");
        d.deliver(commit,parse(reply),105);
        check(d.continuationPending(commit)==(!wall&&!failed),"Only a clear, accepted hit can resume");
        check(!d.continuationPending(q),"Earlier segment cannot act on the same UUID");
        d.removed(SHOT);
        check(d.poll(SHOT,"impact",106).batch().failed()==failed,"Outcome remains after vanilla discard");
        check(!d.continuationPending(commit),"Tick already consumed the continuation");
        reject(()->d.offer(impact(level,List.of(new Damage(1,6))),7));
        d.retire(SHOT);d.offer(new Request(0,0,"trace",NEXT,1,FROM,TO,0,0),8);
        check(d.next(107,9).retired().equals(wall||failed?List.of():List.of(SHOT)),"Only successful clear needs retirement");
    }

    int run(){
        reject(()->trace(0));reject(()->trace(5));reject(()->impact(1,List.of()));
        reject(()->new Damage(1,Float.NaN));reject(()->new Damage(0,1));reject(()->new Damage(2,0));
        reject(()->impact(1,List.of(new Damage(1,1),new Damage(1,2))));
        reject(()->impact(1,List.of(new Damage(1,1),new Damage(2,2),new Damage(3,3))));
        reject(()->new Request(0,0,"trace",SHOT,1,FROM,TO,0,0,"pierce1",new Point(0,0,0)));
        reject(()->new Request(0,0,"impact",SHOT,1,FROM,TO,0,0,"potion",null,List.of(),List.of(new Damage(1,5))));
        for(int i=1;i<=4;i++){flight(i,false,false);flight(i,true,false);flight(i,false,true);}
        return checks;
    }
}

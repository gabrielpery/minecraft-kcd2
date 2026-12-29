package dev.minecome.hud;

import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.util.Locale;
import net.minecraft.client.MinecraftClient;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;

/** Walk into a synthetic static plane using real client keys and observe both
 * vanilla owners. No position, inventory, block or velocity writes. */
final class GameplaySceneryFixture extends GameplayScenarioFixture<Vec3d> {
    private enum Wall { BOTH, UPPER, LOWER, CLEAR, SILENT }
    private volatile Wall wall=Wall.BOTH;
    private volatile Vec3d feet=Vec3d.ZERO;
    private long sent,previousSample,stoppedAt;
    private double lateral;
    private static final String EMPTY="0".repeat(96);

    GameplaySceneryFixture(Setup setup){super(setup);}
    @Override Vec3d read(ServerPlayerEntity p){return p.getPos();}
    @Override void inputTick(MinecraftClient c){
        feet=c.player.getPos();
        if(Math.abs(feet.z)>3||feet.x< -2||feet.x>3.4||Math.abs(feet.y-64)>.01)
            throw new IllegalStateException("Escaped test path "+stage+" "+feet);
        if(stage.equals("reverse")&&feet.x<.5||
                stage.equals("clear")&&feet.x>1.8||stage.equals("timeout")&&feet.x>1.8)hold(c);
    }
    static String plane(Vec3d center,double wallX,boolean glide,boolean upper){
        var out=new StringBuilder(96);
        for(int i=0;i<32;i++){
            double length=(wallX-center.x)/Math.cos((i+(glide&&upper?.5:0))*Math.PI/16);
            int mm=length<.05||length>(glide?7:3.5)?0:(int)Math.round(length*(glide?500:1000));
            out.append(String.format(Locale.ROOT,"%03x",mm));
        }
        return out.toString();
    }
    @Override void publishServices(long sequence)throws Exception{
        var mode=wall;var pos=feet;
        long now=System.currentTimeMillis();
        if(mode==Wall.SILENT||pos==Vec3d.ZERO||now-sent<80)return;
        String ring=plane(pos,1.4,false,false);
        if(writeSample(setup,pos,sequence,now,false,mode==Wall.BOTH||mode==Wall.LOWER?ring:EMPTY,
                mode==Wall.BOTH||mode==Wall.UPPER?ring:EMPTY))sent=now;
    }
    static boolean writeSample(Setup setup,Vec3d pos,long sequence,long now,boolean glide,String lower,String upper)throws Exception{
        var id=setup.identity();var surface=setup.movement().surface();
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_scenery_v1");
        j.addProperty("run",id.run());j.addProperty("world_id",setup.save().id().toString());
        j.addProperty("target_pid",id.targetPid());j.addProperty("target_start_filetime",Long.toUnsignedString(id.targetStart()));
        j.addProperty("patch_run",surface.run());j.addProperty("patch_sha256",surface.sha256());
        j.addProperty("sample",sequence);j.addProperty("utc_ms",now);
        var center=new JsonObject();center.addProperty("x",surface.centerX()+pos.x);
        center.addProperty("y",surface.centerY()-pos.z);center.addProperty("z",surface.centerZ()+pos.y-64);
        j.add("center",center);
        if(glide)j.addProperty("glide",true);
        j.addProperty("lower",lower);j.addProperty("upper",upper);
        var tmp=setup.directory().resolve("scenery-fixture.tmp");Files.writeString(tmp,j.toString());
        return HudFixtureCameraFiles.replace(tmp,setup.directory().resolve("host-scenery.json"));
    }
    private void record(String name,Vec3d server,MinecraftClient c){
        var j=new JsonObject();j.addProperty("ticks",elapsed());
        j.addProperty("client_x",c.player.getX());j.addProperty("server_x",server.x);
        j.addProperty("client_z",c.player.getZ());j.addProperty("server_z",server.z);
        j.addProperty("samples",movement.scenerySamples());j.addProperty("contacts",movement.scenerySteps());
        j.addProperty("server_contacts",movement.sceneryServerSteps());checks.add(name,j);
    }
    @Override String detail(MinecraftClient c){
        return "wall="+wall+" samples="+movement.scenerySamples()+" contacts="+movement.scenerySteps()+" local="+c.player.getPos();
    }
    @Override void advance(MinecraftClient c,Vec3d s){
        var local=c.player.getPos();
        if(Math.abs(s.y-64)>.01)throw new IllegalStateException("Unexpected support "+s);
        if(stage.equals("start")){
            if(movement.scenerySamples()<2||c.player.getRotationVector().x<.999)return;
            hold(c,'W');next("wall");return;
        }
        if(stage.equals("wall")||stage.equals("upper")||stage.equals("lower")||stage.equals("slide")){
            if(local.x>1.075||s.x>1.075)throw new IllegalStateException("Passed through "+stage+" "+s+" / "+local);
            if(stage.equals("slide")){
                if(Math.abs(local.z)<.68)return;
                hold(c);lateral=local.z;next("settle");return;
            }
            if(elapsed()<14||s.x<1.05||!s.isInRange(local,.01)||movement.scenerySteps()<2)return;
            if(stage.equals("wall")){
                if(!image("wall"))return;
                record(stage,s,c);hold(c,'W','D');next("slide");
            }else if(stage.equals("upper")){
                record(stage,s,c);wall=Wall.CLEAR;next("clear");
            }else{
                record(stage,s,c);stoppedAt=System.nanoTime();wall=Wall.SILENT;next("timeout");
            }
            return;
        }
        if(stage.equals("settle")){
            if(elapsed()<6||Math.abs(s.z)<.65||!s.isInRange(local,.01))return;
            if(s.x<1.05||s.x>1.075||Math.signum(s.z)!=Math.signum(lateral))throw new IllegalStateException("Lost contact on slide "+s);
            record("slide",s,c);hold(c,'S');next("reverse");return;
        }
        if(stage.equals("reverse")){
            if(elapsed()<8||local.x>.55||!local.isInRange(s,.015))return;
            boolean first=!checks.has("upper");
            record(first?"back":"back_again",s,c);previousSample=movement.scenerySamples();
            wall=first?Wall.UPPER:Wall.LOWER;next(first?"high":"low");return;
        }
        if(stage.equals("high")||stage.equals("low")){
            if(movement.scenerySamples()-previousSample<2)return;
            hold(c,'W');next(stage.equals("high")?"upper":"lower");return;
        }
        if(stage.equals("clear")||stage.equals("timeout")){
            if(s.x<1.8||!s.isInRange(local,.02))return;
            record(stage,s,c);
            if(stage.equals("clear")){hold(c,'S');next("reverse");return;}
            checks.addProperty("timeout_ms",(System.nanoTime()-stoppedAt)/1_000_000);
            if(image("free"))pass(c);
        }
    }
}

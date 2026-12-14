package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Short alternating strides with the normal movement input, only on disposable turn copies. */
final class GameplayCourtyardWalk {
    private final String run;
    private final Path start;
    private long began, startedUtc, sequence;
    private int ticks, steps, held, grounded;
    private Vec3d origin, previous;
    private double distance, excursion;
    private boolean done;

    GameplayCourtyardWalk(Path directory,String run){
        this.run=run;
        start=directory.resolve("courtyard-walk.start");
    }

    void tick(MinecraftClient client,GameplayMovement movement,boolean armed) throws IOException {
        if(done)return;
        var p=client.player;
        if(began==0){
            if(!Files.exists(start))return;
            if(Files.size(start)!=run.length()||!Files.readString(start).equals(run))throw new IOException("Wrong walking session");
            if(p==null||!armed||!movement.ready()||!p.isOnGround())return;
            origin=previous=p.getPos();began=System.nanoTime();startedUtc=System.currentTimeMillis();
        }
        if(!client.isOnThread())throw new IOException("Courtyard walk left client thread");
        if(!client.isIntegratedServerRunning()||p==null)throw new IOException("Courtyard walk lost world or player");
        if(!armed||!movement.ready())throw new IOException("Courtyard walk lost input or movement authority");
        if(client.currentScreen!=null)throw new IOException("Courtyard walk interrupted by a screen");
        if(p.getAbilities().flying)throw new IOException("Courtyard walk interrupted by flight");
        var pos=p.getPos();
        distance+=pos.subtract(previous).horizontalLength();
        previous=pos;
        excursion=Math.max(excursion,pos.subtract(origin).horizontalLength());
        if(p.isOnGround())grounded++;
        if(excursion>1.8)throw new IOException("Courtyard walk outside test area");
        long now=System.nanoTime();
        boolean ending=now-began>=19_500_000_000L;
        if(held!=0&&(ending||ticks%11==3)){
            movement.event(client,new HudInputProtocol.Event(++sequence,System.currentTimeMillis(),2,held,0,0,0),now);
            held=0;
        }
        if(ending){
            var out=new JsonObject();
            out.addProperty("run",run);out.addProperty("started_utc_ms",startedUtc);
            out.addProperty("ended_utc_ms",System.currentTimeMillis());
            out.addProperty("strides",steps);out.addProperty("distance",distance);
            out.addProperty("max_excursion",excursion);out.addProperty("grounded_ticks",grounded);
            out.addProperty("ticks",ticks);
            Files.writeString(start.resolveSibling("courtyard-walk.json"),out.toString(),java.nio.file.StandardOpenOption.CREATE_NEW);
            done=true;return;
        }
        if(ticks++%11!=0)return;
        // Prefer the key pointing home after the first step. Recompute from
        // the last accepted yaw because the view is turning throughout.
        var home=origin.subtract(pos);
        double yaw=Math.toRadians(p.getYaw());
        double forward=-Math.sin(yaw)*home.x+Math.cos(yaw)*home.z;
        double left=Math.cos(yaw)*home.x+Math.sin(yaw)*home.z;
        if(home.horizontalLength()<.37)held=(steps%4<2?'W':'D');
        else if(Math.abs(forward)>Math.abs(left))held=forward>0?'W':'S';
        else held=left>0?'A':'D';
        movement.event(client,new HudInputProtocol.Event(++sequence,System.currentTimeMillis(),1,held,0,0,0),now);
        steps++;
    }
}

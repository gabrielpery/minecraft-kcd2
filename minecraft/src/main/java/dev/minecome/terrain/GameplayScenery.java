package dev.minecome.terrain;

import com.google.gson.JsonObject;
import dev.minecome.hud.HudInputProtocol;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.*;
import net.minecraft.util.shape.*;

/** Latest native static-physics sweep. Never admitted into the ground cache or save.
 * The terrain worker owns the file. Only immutable points reach the game threads. */
public final class GameplayScenery {
    private static final AtomicReference<GameplayScenery> ACTIVE=new AtomicReference<>();
    private static final double RADIUS=.04, CONTACT=.006;
    private record Frame(GameplayScenerySample sample,long expires){}
    private final Path file;
    private final GameplayTerrainAdmission.TileReader reader=new GameplayTerrainAdmission.TileReader(4096);
    private Predicate<Entity> owns;
    private volatile Frame current;
    private long nextRead;
    private volatile long samples,refusals,contacts,serverContacts;

    GameplayScenery(Path directory){file=directory.resolve("host-scenery.json");}
    void attach(Predicate<Entity> owns){
        this.owns=owns;
        if(!ACTIVE.compareAndSet(null,this))throw new IllegalStateException("Scenery already attached");
    }
    void close(){ACTIVE.compareAndSet(this,null);}
    long samples(){return samples;}
    long contacts(){return contacts;}
    long serverContacts(){return serverContacts;}
    void evidence(JsonObject j){
        j.addProperty("scenery_samples",samples);j.addProperty("scenery_refusals",refusals);
        j.addProperty("scenery_steps",contacts);j.addProperty("scenery_server_steps",serverContacts);
    }

    // A stopped or late optional sensor must never stop terrain admission,
    // renew the last measurement, or leave an invisible wall behind.
    void read(GroundSurface surface,HudInputProtocol.Identity id,String world){
        long at=System.nanoTime();
        if(at-nextRead<0&&nextRead!=0)return;
        nextRead=at+34_000_000L;
        try{
            if(!reader.seen()&&!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)){
                nextRead=at+250_000_000L;return;
            }
            String text=reader.changed(file);if(text==null)return;
            long now=System.currentTimeMillis();
            var next=GameplayScenerySample.parse(text,surface,id,world,now);
            Frame prior=current;
            if(prior!=null&&(next.sample()<=prior.sample.sample()||next.utcMs()<prior.sample.utcMs())){
                refusals++;return;
            }
            long lifetime=1500-Math.max(0,now-next.utcMs());
            current=new Frame(next,at+lifetime*1_000_000L);
            samples++;
        }catch(IOException|IllegalArgumentException e){refusals++;nextRead=at+100_000_000L;}
    }

    public static List<VoxelShape> collisions(Entity entity,Vec3d move,List<VoxelShape> original){
        var active=ACTIVE.get();
        if(active==null||!(entity instanceof PlayerEntity player)||(move.x==0&&move.z==0)||
                !active.owns.test(player))return original;
        var frame=active.current;
        if(frame==null||frame.sample.points().isEmpty()||System.nanoTime()-frame.expires>=0||
                player.noClip||player.isSpectator()||player.hasVehicle()||player.isFallFlying()||
                player.getAbilities().flying||!player.isAlive())return original;
        var body=player.getBoundingBox();
        var sample=frame.sample;
        double dx=player.getX()-sample.x(),dz=player.getZ()-sample.z();
        if(dx*dx+dz*dz>6.25||Math.abs(body.minY-sample.y())>1.75)return original;
        var sweep=body.stretch(move);
        List<VoxelShape> result=null;
        for(var point:sample.points()){
            double x=point.x(),z=point.z(),y=point.y();
            if(y<body.minY-.04||y>body.maxY+.04||x+RADIUS<=sweep.minX||x-RADIUS>=sweep.maxX||
                    z+RADIUS<=sweep.minZ||z-RADIUS>=sweep.maxZ)continue;
            double x0=x-RADIUS,x1=x+RADIUS,z0=z-RADIUS,z1=z+RADIUS;
            // Keep contact stable under millimetre quantization. Never box a
            // player in when a late sample arrives already inside their body.
            if(x1>body.minX&&x0<body.maxX&&z1>body.minZ&&z0<body.maxZ){
                if(x1-body.minX<=CONTACT)x1=body.minX;
                else if(body.maxX-x0<=CONTACT)x0=body.maxX;
                else if(z1-body.minZ<=CONTACT)z1=body.minZ;
                else if(body.maxZ-z0<=CONTACT)z0=body.maxZ;
                else continue;
            }
            if(result==null)result=new ArrayList<>(original);
            // The shape starts vertically overlapping the body and extends
            // beyond its step height. It cannot support feet or cap a jump.
            // The next call retests the *measured* height against the new pose.
            result.add(VoxelShapes.cuboid(x0,body.minY-1,z0,x1,body.maxY+1,z1));
        }
        if(result==null)return original;
        if(player.getWorld().isClient)active.contacts++;else active.serverContacts++;
        return result;
    }
}

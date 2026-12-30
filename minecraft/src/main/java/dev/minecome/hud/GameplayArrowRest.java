package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.projectile.ArrowEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/** Isolated native-combat check, never allocated in Play. Match a single
 * unlit shaft's transform, submitted camera and readback by frame. */
final class GameplayArrowRest {
    private final JsonArray rows=new JsonArray();
    private JsonObject draw;
    private static final String[] OTHER_RENDERERS={
        "world_mobs","world_boats","world_carts","experience_orb_render_count","tnt_render_count",
        "falling_anvil_render_count","falling_granular_render_count","rendered_enchanting_books",
        "blast_particles","block_particles","fire_particles","hit_particles","effect_particles",
        "sweep_particles","heart_particles","smoke_particles"
    };
    private long started;
    private int frameCount;
    private float firstYaw,firstPitch,maxDeviation;

    void draw(MinecraftClient client,GameplayWorldRenderer.View view,
              GameplayProjectileRenderer.Projectile shot,float delta){
        draw=null;
        if(client.world==null||shot==null||shot.burning())return;
        var point=new Vec3d(shot.x(),shot.y(),shot.z());
        var match=client.world.getEntitiesByClass(ArrowEntity.class,new Box(point,point).expand(1),
            arrow->arrow.getUuid().equals(shot.id())&&arrow.getOwner()==client.player);
        if(match.size()!=1)return;
        var arrow=match.getFirst();
        // Pinned 1.21.1 ProjectileEntityRenderer.render bytes 12..47 and
        // shake at 95, using the exact partial tick from the model draw.
        var relative=point.subtract(view.origin());
        double z=relative.dotProduct(view.forward());
        if(!Double.isFinite(z)||z<=.05)return;
        double scale=1/(z*Math.tan(view.verticalFovRadians()*.5));
        var right=view.forward().crossProduct(view.up()).normalize();
        var item=new JsonObject();
        item.addProperty("id",shot.id().toString());
        float yaw=MathHelper.lerp(delta,arrow.prevYaw,arrow.getYaw());
        float pitch=MathHelper.lerp(delta,arrow.prevPitch,arrow.getPitch());
        if(frameCount==0){firstYaw=yaw;firstPitch=pitch;}
        // Cover the render frames between asynchronous colour/depth samples.
        maxDeviation=Math.max(maxDeviation,Math.max(Math.abs(yaw-firstYaw),Math.abs(pitch-firstPitch)));
        item.addProperty("frame",++frameCount);
        item.addProperty("yaw",yaw);
        item.addProperty("pitch",pitch);
        item.addProperty("max_angle_delta",maxDeviation);
        item.addProperty("shake",arrow.shake);
        item.addProperty("distance",z);
        item.addProperty("view_x",relative.dotProduct(right)*scale);
        item.addProperty("view_y",relative.dotProduct(right.crossProduct(view.forward()).normalize())*scale);
        draw=item;
    }
    void attach(JsonObject meta){
        if(draw!=null)meta.add("rest_draw",draw);
    }
    boolean sample(JsonObject meta,HudReadback.Completed frame,JsonObject item,long stamp){
        if(!meta.has("rest_draw"))return false;
        var shot=meta.getAsJsonObject("rest_draw");
        if(!shot.get("id").equals(item.get("id")))return false;
        for(String key:OTHER_RENDERERS)if(meta.get(key).getAsInt()!=0)return false;
        if(!meta.getAsJsonArray("burning_actor_tokens").isEmpty())return false;
        if(rows.size()>=128)throw new IllegalStateException("Resting arrow capture exceeded its sample limit");
        var layers=frame.layersBottomUp();
        int w=frame.width(),h=frame.height(),plane=HudPixels.byteSize(w,h);
        var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
        long x=0,y=0;int count=0;
        for(int i=0;i<plane;i+=4)if((layers[plane+i+3]&255)>8){
            float d=raw.getFloat(plane*2+i);
            if(d>0&&d<1){int pixel=i/4;x+=pixel%w;y+=pixel/w;count++;}
        }
        var row=shot.deepCopy();
        row.addProperty("utc_ms",stamp);
        row.add("x",item.get("x"));row.add("y",item.get("y"));row.add("z",item.get("z"));
        row.addProperty("pixels",count);
        double px=(w+h*shot.get("view_x").getAsDouble())*.5;
        double py=(h+h*shot.get("view_y").getAsDouble())*.5;
        row.addProperty("px",px);row.addProperty("py",py);
        if(count>0){
            row.addProperty("dx",x/(double)count+.5-px);
            row.addProperty("dy",y/(double)count+.5-py);
        }
        rows.add(row);
        if(started==0)started=stamp;
        return stamp-started>=2300;
    }
    JsonArray evidence(){return rows.deepCopy();}
}

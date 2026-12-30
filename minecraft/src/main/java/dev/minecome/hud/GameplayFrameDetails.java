package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;

/** Optional diagnostic samples. Geometry, game state, counts and camera
 * identity stay independent of how many example entities fit on the wire. */
final class GameplayFrameDetails {
    private static final int SAMPLE_LIMIT=32;
    private GameplayFrameDetails(){}

    static void add(JsonObject meta,List<GameplayDroppedItemRenderer.Item> items,
                    List<GameplayTntRenderer.Tnt> primed,List<GameplayProjectileRenderer.Projectile> shots){
        var drops=new JsonArray();
        for(int i=0;i<Math.min(SAMPLE_LIMIT,items.size());i++){
            var item=items.get(i);
            var d=new JsonObject();
            d.addProperty("id",item.id().toString());
            d.addProperty("item",item.item());
            d.addProperty("count",item.count());
            position(d,item.x(),item.y(),item.z());
            drops.add(d);
        }
        meta.add("dropped_items",drops);
        meta.addProperty("dropped_items_truncated",items.size()>SAMPLE_LIMIT);
        var tnt=new JsonArray();
        for(int i=0;i<primed.size();i++){
            var item=primed.get(i);
            var d=new JsonObject();
            d.addProperty("id",item.id().toString());
            d.addProperty("fuse",item.fuse());
            position(d,item.x(),item.y(),item.z());
            tnt.add(d);
        }
        meta.add("tnt",tnt);
        var projectiles=new JsonArray();
        for(int i=0;i<Math.min(SAMPLE_LIMIT,shots.size());i++){
            var shot=shots.get(i);
            var d=new JsonObject();
            d.addProperty("id",shot.id().toString());
            d.addProperty("type",shot.type());
            d.addProperty("owner",shot.owner().toString());
            if(shot.burning())d.addProperty("burning",true);
            position(d,shot.x(),shot.y(),shot.z());
            projectiles.add(d);
        }
        meta.add("projectiles",projectiles);
        meta.addProperty("projectiles_truncated",shots.size()>SAMPLE_LIMIT);
    }

    static HudFrameMetadata finish(JsonObject meta){
        var packet=HudFrameMetadata.take(meta);
        if(packet.withinLimit())return packet;
        // No capture is in flight yet. Only shorten optional examples after
        // the exact Gson representation exceeds the existing stream limit.
        boolean changed=trim(meta,"dropped_items");
        changed|=trim(meta,"projectiles");
        return changed?HudFrameMetadata.take(meta):packet;
    }
    private static boolean trim(JsonObject meta,String key){
        var examples=meta.getAsJsonArray(key);
        if(examples==null||examples.size()<=SAMPLE_LIMIT/2)return false;
        while(examples.size()>SAMPLE_LIMIT/2)examples.remove(examples.size()-1);
        meta.addProperty(key+"_truncated",true);
        return true;
    }
    private static void position(JsonObject d,double x,double y,double z){
        d.addProperty("x",x);
        d.addProperty("y",y);
        d.addProperty("z",z);
    }
}

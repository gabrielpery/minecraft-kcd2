package dev.minecome.hud;

import com.google.gson.*;
import java.lang.management.ManagementFactory;
import java.util.*;

final class GameplayFrameDetailsTests {
    private static JsonObject scene(int n){return scene(n,false);}
    private static JsonObject scene(int n,boolean flames){
        var m=new JsonObject();
        m.addProperty("state","hotbar");m.addProperty("screen",0);m.addProperty("screen_kind","none");
        m.addProperty("captured_utc_ms",1798403128625L);m.addProperty("selected_slot",1);
        m.addProperty("world_id",new UUID(91,73).toString());m.addProperty("gameplay",true);
        for(String name:List.of("no_world_pixels","hand_pixels","hand_pass_rendered","world_block_pixels",
                "world_block_outline","terrain_depth_occlusion","player_pixels"))m.addProperty(name,true);
        m.addProperty("perspective","THIRD_PERSON_BACK");m.addProperty("frame_format",2);
        for(String name:List.of("rendered_world_blocks","rendered_enchanting_books","terrain_depth_boxes",
                "experience_orb_render_count","falling_anvil_render_count","food_client","health_client"))
            m.addProperty(name,20);
        var camera=new JsonObject();
        camera.addProperty("utc_ms",1798403128618L);
        for(String key:List.of("origin","forward","up")){
            var axes=new JsonObject();
            axes.addProperty("x",-0.7515306750128762);
            axes.addProperty("y",0.6406321307532261);
            axes.addProperty("z",-0.1575397098354263);
            camera.add(key,axes);
        }
        camera.addProperty("vertical_fov",1.1961201499514862);
        camera.addProperty("near",.05);camera.addProperty("far",512.0);
        camera.addProperty("surround",true);camera.addProperty("orientation_echo",true);
        var tiles=new JsonArray();
        for(int i=1;i<=5;i++){tiles.add(i);tiles.add(120);tiles.add(128);tiles.add(2030);tiles.add(2012);}
        camera.add("tiles",tiles);m.add("world_camera",camera);
        var items=new ArrayList<GameplayDroppedItemRenderer.Item>();
        var shots=new ArrayList<GameplayProjectileRenderer.Projectile>();
        var primed=new ArrayList<GameplayTntRenderer.Tnt>();
        // Long decimal representations exercise the aggregate character budget.
        double x=-1.2789272382761838e-157,y=-54.384914815060986,z=-1.2789272382761838e-157;
        var owner=new UUID(23,12);
        for(int i=0;i<n;i++){
            if(i<GameplayDroppedItemRenderer.MAX_ITEMS)items.add(new GameplayDroppedItemRenderer.Item(
                new UUID(3,i),"minecraft:polished_blackstone_pressure_plate",64,x,y,z));
            if(i<GameplayProjectileRenderer.MAX_PROJECTILES)shots.add(new GameplayProjectileRenderer.Projectile(
                new UUID(5,i),"minecraft:spectral_arrow",owner,x,y,z,flames&&i%2==0));
            if(i<GameplayTntRenderer.MAX_TNT)primed.add(new GameplayTntRenderer.Tnt(new UUID(7,i),80,x,y,z));
        }
        m.addProperty("dropped_item_render_count",items.size());
        m.addProperty("tnt_render_count",primed.size());
        m.addProperty("projectile_render_count",shots.size());
        GameplayFrameDetails.add(m,items,primed,shots);
        return m;
    }
    private static void check(boolean ok){if(!ok)throw new AssertionError("Frame metadata budget");}
    private static void size(JsonObject m){
        var value=HudFrameMetadata.take(m);
        var exact=m.toString();
        check(value.withinLimit()==(exact.length()<=HudFrameMetadata.LIMIT));
        check(value.text().equals(exact));
        check(value.readOnly()==m);
    }
    static void verify(){
        for(boolean flames:new boolean[]{false,true})for(int n:new int[]{0,1,15,16,31,32,33,64,256}){
            var full=scene(n,flames);
            size(full);
            var length=full.toString().length();
            var camera=full.get("world_camera").toString();
            var frame=GameplayFrameDetails.finish(full);
            var tree=frame.readOnly();
            check(frame.withinLimit()&&frame.text().length()<=HudFrameMetadata.LIMIT);
            check(camera.equals(tree.get("world_camera").toString()));
            check(tree.get("dropped_item_render_count").getAsInt()==n);
            check(tree.get("projectile_render_count").getAsInt()==Math.min(n,64));
            check(tree.getAsJsonArray("tnt").size()==Math.min(n,16));
            int kept=length>HudFrameMetadata.LIMIT?16:Math.min(n,32);
            for(int i=0;i<kept;i++){
                var shot=tree.getAsJsonArray("projectiles").get(i).getAsJsonObject();
                check(shot.has("burning")==(flames&&i%2==0));
                if(shot.has("burning"))check(shot.get("burning").getAsBoolean());
            }
            for(String field:List.of("projectiles","dropped_items")){
                check(tree.getAsJsonArray(field).size()==kept);
                check(tree.get(field+"_truncated").getAsBoolean()==(kept<n));
            }
        }
        // The busy unlit scene can keep a full sample. Both a row of
        // burning arrows and a long fixture label can force compaction.
        check(scene(256).toString().length()<=HudFrameMetadata.LIMIT);
        check(scene(256,true).toString().length()>HudFrameMetadata.LIMIT);
        var overflow=scene(256);
        overflow.addProperty("world_blocks_fixture_stage","x".repeat(512));
        int before=overflow.toString().length();
        check(before>HudFrameMetadata.LIMIT);
        var compact=GameplayFrameDetails.finish(overflow);
        var report=compact.readOnly();
        check(compact.withinLimit()&&compact.text().length()<=HudFrameMetadata.LIMIT);
        check(report.get("dropped_item_render_count").getAsInt()==256);
        check(report.get("projectile_render_count").getAsInt()==64);
        check(report.getAsJsonArray("projectiles").size()==16&&report.getAsJsonArray("dropped_items").size()==16);
        check(report.get("dropped_items_truncated").getAsBoolean()&&report.get("projectiles_truncated").getAsBoolean());
        check(report.getAsJsonArray("tnt").size()==16);
        check(report.get("world_camera").equals(scene(0).get("world_camera")));
        System.out.printf("FRAME_BUDGET busy=%d extra=%d compact=%d%n",scene(256).toString().length(),before,compact.text().length());
        for(int i=-1;i<=1;i++){
            var boundary=new JsonObject();
            boundary.addProperty("payload","");
            boundary.addProperty("payload","a".repeat(HudFrameMetadata.LIMIT-boundary.toString().length()+i));
            size(boundary);
            check(GameplayFrameDetails.finish(boundary).withinLimit()==(i<=0));
        }
        for(char c:new char[]{'a','\n','\0','"','\\','\u2028','\u2029','\udfff','\u0001'}){
            for(int n:new int[]{0,255,2700,2790,8200,16384}){
                var m=new JsonObject();m.addProperty(String.valueOf(c),String.valueOf(c).repeat(n));
                m.addProperty("long",Long.MIN_VALUE);m.addProperty("double",-Double.MAX_VALUE);
                m.addProperty("small",Double.MIN_VALUE);m.add("null",JsonNull.INSTANCE);
                size(m);
            }
        }
        var numbers=new JsonObject();
        numbers.addProperty("unbounded",java.math.BigInteger.TEN.pow(16400));size(numbers);
        var nested=new JsonArray();
        for(int i=0;i<40;i++){var outer=new JsonArray();outer.add(nested);nested=outer;}
        numbers.add("nested",nested);size(numbers);
    }
    private static volatile int keepLength;
    static void benchmark(){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        var times=new long[12000];
        var m=scene(0);
        for(int trial=0;trial<8;trial++){
            boolean current=trial%2==1;
            long before=bean.getCurrentThreadAllocatedBytes();
            for(int i=0;i<times.length;i++){
                long t=System.nanoTime();
                var result=current?GameplayFrameDetails.finish(m):HudFrameMetadata.encoded(m.toString());
                check(result.withinLimit());
                times[i]=System.nanoTime()-t;
                if(i==0)keepLength=result.text().length();
            }
            long allocated=bean.getCurrentThreadAllocatedBytes()-before;
            Arrays.sort(times);
            if(trial>=2)System.out.printf("FRAME_META current=%s length=%d median_ns=%d p95_ns=%d bytes=%d%n",
                current,keepLength,times[times.length/2],times[times.length*95/100],allocated/times.length);
        }
    }
}

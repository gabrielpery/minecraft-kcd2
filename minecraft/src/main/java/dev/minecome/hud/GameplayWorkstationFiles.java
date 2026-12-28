package dev.minecome.hud;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.util.math.Vec3d;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

/** Fixture worker I/O shared by the anvil, grindstone and smithing table. Only isolated
 * sessions publish a simulated view. Connected tests keep the live lens. */
final class GameplayWorkstationFiles {
    private GameplayWorkstationFiles(){}

    static JsonObject writeImage(Path directory,String prefix,String stage,HudReadback.Completed f,boolean includeWorld)throws Exception{
        byte[] layers=f.layersBottomUp();HudLayerPixels.require(layers,f.width(),f.height());
        int plane=HudPixels.byteSize(f.width(),f.height());long pixels=0,worldPixels=0;
        for(int i=3;i<plane;i+=4){
            if((layers[i]&255)>8)pixels++;
            if((layers[plane+i]&255)>8)worldPixels++;
        }
        byte[] rgba=HudPixels.straightTopLeft(Arrays.copyOfRange(layers,0,plane),f.width(),f.height()),png=HudPixels.png(rgba,f.width(),f.height());
        String file=prefix+"-"+stage+".png";Files.write(directory.resolve(file),png,StandardOpenOption.CREATE_NEW);
        var p=new JsonObject();p.addProperty("stage",stage);p.addProperty("file",file);p.addProperty("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));
        p.addProperty("width",f.width());p.addProperty("height",f.height());p.addProperty("hud_pixels",pixels);p.addProperty("world_pixels",worldPixels);
        if(includeWorld){
            var world=HudPixels.straightTopLeft(Arrays.copyOfRange(layers,plane,2*plane),f.width(),f.height());
            var worldPng=HudPixels.png(world,f.width(),f.height());
            String worldFile=prefix+"-"+stage+"-world.png";
            Files.write(directory.resolve(worldFile),worldPng,StandardOpenOption.CREATE_NEW);
            p.addProperty("world_file",worldFile);p.addProperty("world_sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(worldPng)));
        }
        p.add("metadata",JsonParser.parseString(f.metadata()));return p;
    }

    static boolean publishView(Path directory,HudInputProtocol.Identity identity,GameplayMovement movement,long sequence,Vec3d f)throws Exception{
        var p=new JsonObject();p.addProperty("schema",1);p.addProperty("source_kind","standalone_hud_physical_view_fixture");p.addProperty("run",identity.run());
        p.addProperty("patch_run",movement.surface().run());p.addProperty("patch_sha256",movement.surface().sha256());
        p.addProperty("target_pid",identity.targetPid());p.addProperty("target_start_filetime",Long.toUnsignedString(identity.targetStart()));
        p.addProperty("seq",sequence);p.addProperty("utc_ms",System.currentTimeMillis());
        // Include real pitch for thrown items. The host basis is X,-Z,Y.
        // Rotate up with the sightline so the reader can validate both axes.
        f=f.normalize();double h=f.horizontalLength();
        if(!(h>1e-6))throw new IllegalArgumentException("Missing fixture heading");
        p.add("forward",vector(new Vec3d(f.x,-f.z,f.y)));
        p.add("up",vector(new Vec3d(-f.x*f.y/h,f.z*f.y/h,h)));
        Path temp=directory.resolve("host-view-fixture.tmp");Files.writeString(temp,p.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
        return HudFixtureCameraFiles.replace(temp,directory.resolve("host-view.json"));
    }

    private static JsonObject vector(Vec3d v){var j=new JsonObject();j.addProperty("x",v.x);j.addProperty("y",v.y);j.addProperty("z",v.z);return j;}
}

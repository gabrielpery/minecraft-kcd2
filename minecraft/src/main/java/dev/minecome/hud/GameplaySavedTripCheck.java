package dev.minecome.hud;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayAimReader;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.block.Blocks;
import net.minecraft.block.RedstoneLampBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;

/** Resume only the isolated save copy prepared from an earlier verified trip.
 * Exercises the ordinary loader, saved posture, native camera and movement.
 * No desktop input, item commands, server teleports or synthetic terrain. */
final class GameplaySavedTripCheck {
    private final Path saves;
    private final String run,source,digest,patch;
    private final UUID world;
    private final Vec3d expected;
    private final boolean glide,backup;
    private final int pages,count;
    private long sequence,started;
    private int stage,ticks,loadedBlocks;
    private Vec3d firstEye;

    GameplaySavedTripCheck(Path root,Path directory,String run)throws IOException{
        this.run=run;
        var file=directory.resolve("saved-trip.json");
        if(!run.matches("[0-9a-f]{32}")||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>(1<<20))
            throw new IOException("Invalid saved trip request");
        var j=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        source=j.get("source_run").getAsString();
        world=UUID.fromString(j.get("world_id").getAsString());
        digest=j.get("terrain_digest").getAsString();
        patch=j.get("patch_sha256").getAsString();
        pages=j.get("tiles").getAsInt();count=j.get("blocks").getAsInt();
        var p=j.getAsJsonObject("checkpoint");
        expected=new Vec3d(p.get("x").getAsDouble(),p.get("y").getAsDouble(),p.get("z").getAsDouble());
        glide=p.get("gliding").getAsBoolean();
        backup=j.has("backup")&&j.get("backup").getAsBoolean();
        if(j.get("schema").getAsInt()!=1||!"minecome_saved_trip_request_v1".equals(j.get("kind").getAsString())
                ||!run.equals(j.get("run").getAsString())||!source.matches("[0-9a-f]{32}")||source.equals(run)
                ||!digest.matches("[0-9a-f]{64}")||!patch.matches("[0-9a-f]{64}")||!Double.isFinite(expected.lengthSquared())
                ||pages<1||pages>GameplayTerrain.MAX_TILES||count<0||count>(backup?GameplayBlocks.EXPLORE_BLOCK_LIMIT:1)||p.get("flying").getAsBoolean()
                ||p.get("falling").getAsBoolean())throw new IOException("Invalid saved trip identity or checkpoint");
        saves=root.resolve("runtime/gameplay/saved-trip-"+run+"/saves");
    }
    void checkDestination(Path path)throws IOException{
        if(!saves.equals(path.toAbsolutePath().normalize())||!saves.equals(path.toRealPath())
                ||!Files.isRegularFile(saves.resolve("MineCome-Gameplay/level.dat"),LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Require an isolated trip copy before opening");
    }
    void checkWorld(GameplayWorld save,GameplayMovement movement)throws IOException{
        if(save.newlyCreated()||!world.equals(save.id())||!(movement.surface() instanceof GameplayTerrain map)
                ||map.tileCount()!=pages||!digest.equals(map.digest())||!patch.equals(map.sha256()))
            throw new IOException("Saved trip identity or initial terrain differs");
    }
    boolean waiting(){return stage!=1;}
    private void walking(MinecraftClient c,GameplayMovement movement,boolean pressed){
        movement.event(c,new HudInputProtocol.Event(++sequence,System.currentTimeMillis(),pressed?1:2,'W',0,0,0),System.nanoTime());
    }
    JsonObject tick(MinecraftClient c,GameplayMovement movement,GameplayBlocks blocks,
                    GameplayAimReader.RenderSample sample,boolean ready)throws IOException{
        if(started==0)started=System.nanoTime();
        if(System.nanoTime()-started>30_000_000_000L)throw new IOException("Saved trip did not settle at stage "+stage+", loaded matches "+loadedBlocks+"/"+count);
        if(!ready||!movement.ready()||!blocks.ready()||sample==null||!sample.fresh()||sample.perspective()!=0)return null;
        if(!c.isOnThread()||!c.isIntegratedServerRunning()||c.currentScreen!=null||!c.player.isAlive()
                ||c.player.isFallFlying()!=glide||c.player.getAbilities().flying||c.player.isSpectator()
                ||(!backup&&c.player.isCreative()==glide))
            throw new IOException("Saved trip owner or posture changed at stage "+stage+" ticks="+ticks+
                    " glide="+c.player.isFallFlying()+" expected="+glide+" feet="+c.player.getPos());
        if(blocks.ownedCount()!=count)throw new IOException("Reopened block ledger differs");
        var pos=c.player.getPos();
        var eye=sample.view().origin();
        if(stage==0){
            if(pos.distanceTo(expected)>.035)throw new IOException("Restored player moved before camera handoff: "+pos+" expected "+expected);
            if(eye.distanceTo(c.player.getEyePos())>.35)return null;
            // Wait for the host's level view before releasing flight physics.
            if(glide&&Math.abs(sample.view().forward().y)>.05)return null;
            // The ledger persists across unload. Require actual client chunks to
            // match every recorded coordinate and state before counting a restore.
            var shown=blocks.ownedBlockStates(c);
            loadedBlocks=shown.size();
            if(loadedBlocks!=count)return null;
            if(!backup&&count==1){
                var lamp=shown.values().iterator().next();
                if(!lamp.isOf(Blocks.REDSTONE_LAMP)||lamp.get(RedstoneLampBlock.LIT))throw new IOException("Reopened circuit state differs");
            }
            firstEye=eye;stage=1;
            return null;
        }
        ticks++;
        if(!glide&&ticks==1)walking(c,movement,true);
        if(!glide&&ticks==6)walking(c,movement,false);
        double travelled=pos.subtract(expected).horizontalLength();
        double cameraTravel=eye.subtract(firstEye).horizontalLength();
        if(ticks<(glide?11:16)||travelled<.12)return null;
        // A fast descent can cover more than the camera tolerance in one tick.
        // End the test input first, then compare actual eyes at the same stop.
        if(stage==1){
            movement.suspend(c);stage=2;return null;
        }
        double eyeError=eye.distanceTo(c.player.getEyePos());
        if(cameraTravel<.10||!(eyeError<=(glide?.08:.35))||movement.terrainTransition())return null;
        var result=new JsonObject();
        result.addProperty("kind","minecome_saved_trip_check_v1");result.addProperty("result","passed");
        result.addProperty("run",run);result.addProperty("source_run",source);result.addProperty("world_id",world.toString());
        result.addProperty("gliding",glide);result.addProperty("restored_tiles",pages);result.addProperty("restored_digest",digest);
        result.addProperty("backup",backup);result.addProperty("creative",c.player.isCreative());
        result.addProperty("final_eye_error_m",eyeError);result.addProperty("verified_loaded_blocks",loadedBlocks);
        result.addProperty("restored_blocks",count);result.addProperty("travel_m",travelled);result.addProperty("camera_travel_m",cameraTravel);
        return result;
    }
}

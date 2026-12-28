package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Standalone sloped Survival start. Submit commands through the same chat
 * control as Play. The outer check reads the actual client chat log. */
final class GameplaySurveyFixture extends GameplayScenarioFixture<GameplaySurveyFixture.State> {
    private static final List<String> COMMANDS=List.of("minecome survey","minecome survey iron",
            "minecome survey stone","minecome survey diamond");
    record State(Map<BlockPos,String> cells,boolean survival,Vec3d feet){}
    private int sent;
    private Map<BlockPos,String> actual;
    GameplaySurveyFixture(Setup setup){super(setup);}
    private Map<BlockPos,String> snapshot(PlayerEntity player){
        var result=new TreeMap<BlockPos,String>();
        for(var p:blocks.ownedBlocks())result.put(p,GameplayBlocks.stateName(player.getWorld().getBlockState(p)));
        return result;
    }
    @Override State read(ServerPlayerEntity player){
        return new State(snapshot(player),player.interactionManager.getGameMode()==GameMode.SURVIVAL,player.getPos());
    }
    @Override void advance(MinecraftClient c,State s){
        if(elapsed()<4||!s.survival||s.cells.size()!=9||!s.feet.isInRange(c.player.getPos(),.01)||
                !s.cells.equals(snapshot(c.player))||c.interactionManager==null||
                c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL)return;
        if(actual==null){
            actual=s.cells;
            var sum=Vec3d.ZERO;
            var proof=new JsonObject();
            int iron=0,stone=0,coal=0;
            for(var entry:s.cells.entrySet()){
                var pos=entry.getKey();
                sum=sum.add(Vec3d.ofCenter(pos));
                switch(entry.getValue()){
                    case "minecraft:coal_ore"->coal++;
                    case "minecraft:iron_ore"->iron++;
                    case "minecraft:stone"->stone++;
                    default->throw new IllegalStateException("Unexpected deposit material");
                }
                proof.addProperty(pos.toShortString(),entry.getValue());
            }
            if(iron!=3||coal!=2||stone!=4)throw new IllegalStateException("Incorrect starting outcrop");
            checks.add("blocks",proof);
            heading=sum.multiply(1.0/9).subtract(c.player.getEyePos()).normalize();
            next("query");return;
        }
        if(!actual.equals(s.cells))throw new IllegalStateException("Survey changed the outcrop");
        if(sent<COMMANDS.size()){
            command(c,COMMANDS.get(sent++));next("query"+sent);return;
        }
        if(elapsed()<10||!image("survey"))return;
        pass(c);
    }
}

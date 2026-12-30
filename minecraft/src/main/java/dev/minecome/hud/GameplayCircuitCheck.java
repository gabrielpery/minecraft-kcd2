package dev.minecome.hud;

import dev.minecome.gameplay.GameplayChunks;
import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayAimReader;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.block.Blocks;
import net.minecraft.block.ButtonBlock;
import net.minecraft.block.RedstoneLampBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Disposable connected travel check. All rays come from the host. The only
 * commands supply inventory items, with clicks using the normal controllers. */
final class GameplayCircuitCheck {
    private final String run;
    private final Path directory;
    private int stage,ticks;
    private long sequence;
    private BlockPos lamp,source,currentSwitch;
    private Vec3d lampDirection;
    private boolean unloaded,returned;

    GameplayCircuitCheck(Path directory,String run){this.directory=directory;this.run=run;}

    private HudInputProtocol.Event event(int kind,int code){
        return new HudInputProtocol.Event(++sequence,System.currentTimeMillis(),kind,code,0,0,0);
    }
    private void next(){stage++;ticks=0;}
    private void supply(MinecraftClient c,HudVanillaUiAdapter ui,GameplayMovement movement,String id)throws IOException{
        String command="item replace entity @s hotbar.0 with minecraft:"+id;
        movement.suspend(c);
        ui.apply(c,event(1,0xbf));ui.apply(c,event(2,0xbf));
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IOException("Circuit command entry failed");
        command.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+command))throw new IOException("Circuit command changed");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IOException("Circuit command refused");
        ui.apply(c,event(1,'1'));ui.apply(c,event(2,'1'));next();
    }
    private boolean holding(MinecraftClient c,Item item){
        return ticks>=6&&c.player.getInventory().selectedSlot==0&&c.player.getMainHandStack().isOf(item);
    }
    private void click(MinecraftClient c,GameplayBlocks blocks,int button)throws IOException{
        blocks.event(c,event(7,button));blocks.event(c,event(8,button));
        if(!blocks.hasPendingAction())throw new IOException("Circuit click rejected at "+stage+": "+blocks.evidence(c).get("last_result"));
        next();
    }
    private Vec3d target(MinecraftClient c,BlockPos pos,Vec3d origin,String name)throws IOException{
        var shape=c.world.getBlockState(pos).getOutlineShape(c.world,pos);
        var to=shape.getBoundingBox().getCenter().add(Vec3d.of(pos)).subtract(origin).normalize();
        var view=new JsonObject();view.addProperty("run",run);
        view.addProperty("x",to.x);view.addProperty("y",to.y);view.addProperty("z",to.z);
        var staging=directory.resolve("travel-"+name+".tmp");
        Files.writeString(staging,view.toString(),StandardOpenOption.CREATE_NEW);
        Files.move(staging,directory.resolve("travel-"+name+".json"));
        return to;
    }
    private boolean lit(MinecraftClient c){
        var state=c.world.getBlockState(lamp);
        return state.isOf(Blocks.REDSTONE_LAMP)&&state.get(RedstoneLampBlock.LIT);
    }
    private boolean powered(MinecraftClient c){
        var state=c.world.getBlockState(currentSwitch);
        return state.isOf(Blocks.OAK_BUTTON)&&state.get(ButtonBlock.POWERED);
    }
    private boolean complete(){return stage==12;}

    boolean tick(MinecraftClient c,HudVanillaUiAdapter ui,GameplayMovement movement,GameplayBlocks blocks,
                 GameplayAimReader.RenderSample sample)throws IOException{
        if(complete())return true;
        if(++ticks>115)throw new IOException("Circuit stage "+stage+" timed out: "+blocks.evidence(c).get("last_result"));
        if(!blocks.ready()||blocks.hasPendingAction()||sample==null||!sample.fresh()||sample.perspective()!=0)return false;
        var aim=sample.aim();
        var states=blocks.ownedBlockStates(c);
        var hit=blocks.hoveredBlock(c,aim);
        var hovered=hit==null?null:hit.getBlockPos();
        // This check will build a second full cube on the near vertical
        // face. Leave a complete empty cell around the player even when
        // the terrain rises after a previous trip. Use the real eye ray.
        boolean room=aim.terrainHit()&&aim.direction().z<=-.65&&aim.direction().y<=-.3&&
                aim.obstructionDistance()*-aim.direction().z>=2.25;
        switch(stage){
            case 0 -> {
                if(!room)return false;
                if(blocks.ownedCount()!=0)throw new IOException("Circuit requires a fresh world");
                supply(c,ui,movement,"redstone_lamp");
            }
            case 1 -> {if(holding(c,Items.REDSTONE_LAMP)&&room)click(c,blocks,1);}
            case 2 -> {
                if(states.size()!=1)return false;
                if(lamp==null){
                    lamp=states.keySet().iterator().next();
                    if(!states.get(lamp).isOf(Blocks.REDSTONE_LAMP))throw new IOException("Unexpected initial circuit block");
                    lampDirection=target(c,lamp,aim.origin(),"lamp");
                }
                // An exposed block on a slope need not intersect the ray
                // that originally hit the ground. Aim at its vertical face.
                if(!lamp.equals(hovered)||!hit.getSide().getAxis().isHorizontal()
                        ||aim.direction().dotProduct(lampDirection)<.9998)return false;
                if(lit(c))throw new IOException("Lamp lit before source");
                supply(c,ui,movement,"redstone_block");
            }
            case 3 -> {if(holding(c,Items.REDSTONE_BLOCK)&&lamp.equals(hovered))click(c,blocks,1);}
            case 4 -> {
                if(ticks<5||states.size()!=2||hovered==null||!states.containsKey(hovered)||
                        !states.get(hovered).isOf(Blocks.REDSTONE_BLOCK)||!lit(c))return false;
                source=hovered;
                if(source.getManhattanDistance(lamp)!=1)throw new IOException("Source is not adjacent");
                click(c,blocks,0);
            }
            case 5 -> {
                if(ticks<7||states.size()!=1||!lamp.equals(hovered)||lit(c))return false;
                supply(c,ui,movement,"oak_button");
            }
            case 6 -> {if(holding(c,Items.OAK_BUTTON)&&lamp.equals(hovered))click(c,blocks,1);}
            case 7 -> {
                if(states.size()!=2||!states.containsKey(source)||!states.get(source).isOf(Blocks.OAK_BUTTON))return false;
                currentSwitch=source;
                if(powered(c)||lit(c))throw new IOException("Button lit before press");
                target(c,currentSwitch,aim.origin(),"switch");next();
            }
            case 8 -> {if(ticks>=6&&currentSwitch.equals(hovered))click(c,blocks,1);}
            case 9 -> {if(states.size()==2&&powered(c)&&lit(c))next();}
            case 10 -> {if(!powered(c)&&!lit(c)&&currentSwitch.equals(hovered))click(c,blocks,0);}
            case 11 -> {
                if(ticks<5||states.size()!=1||!states.containsKey(lamp)||lit(c))return false;
                Files.writeString(directory.resolve("travel-circuit.done"),run,StandardOpenOption.CREATE_NEW);next();
            }
            default -> throw new IOException("Invalid circuit stage");
        }
        return complete();
    }

    void observe(MinecraftClient c,GameplayBlocks blocks)throws IOException{
        if(!complete())return;
        if(!GameplayChunks.loaded(c.world,lamp)){
            if(!unloaded&&blocks.ownedBlockStates(c).containsKey(lamp))throw new IOException("Unloaded lamp still in render snapshot");
            unloaded=true;
            returned=false;
        }else if(unloaded&&!returned){
            var restored=blocks.ownedBlockStates(c).get(lamp);
            if(restored!=null){
                if(!restored.isOf(Blocks.REDSTONE_LAMP)||lit(c))throw new IOException("Circuit changed across chunk unload");
                returned=true;
            }
        }
    }
    JsonObject proof(MinecraftClient c,GameplayBlocks blocks)throws IOException{
        var state=blocks.ownedBlockStates(c).get(lamp);
        if(!complete()||state==null||!state.isOf(Blocks.REDSTONE_LAMP)||lit(c)||unloaded&&!returned)
            throw new IOException("Lamp did not survive the route");
        var result=new JsonObject();
        result.addProperty("lamp",lamp.toShortString());result.addProperty("source",source.toShortString());
        result.addProperty("steps",stage);result.addProperty("unloaded",unloaded);result.addProperty("returned",returned);
        return result;
    }
}

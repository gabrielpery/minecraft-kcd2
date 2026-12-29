package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** Simulated static contacts only. Minecraft owns every placement, break and inventory change. */
final class GameplayWallFixture extends GameplayScenarioFixture<GameplayWallFixture.Body> {
    private record Contact(Vec3d point,Vec3d normal,BlockPos cell){}
    private static final List<Contact> WALLS=List.of(
            new Contact(new Vec3d(3.87,65.5,.5),new Vec3d(-1,0,0),new BlockPos(3,65,0)),
            new Contact(new Vec3d(2.78,65.5,.5),new Vec3d(-1,0,0),new BlockPos(2,65,0)),
            new Contact(new Vec3d(-3.15,65.5,.5),new Vec3d(1,0,0),new BlockPos(-3,65,0)),
            new Contact(new Vec3d(.5,65.5,3.17),new Vec3d(0,0,-1),new BlockPos(0,65,2)),
            new Contact(new Vec3d(.5,65.5,-2.75),new Vec3d(0,0,1),new BlockPos(0,65,-3)));
    private static final BlockPos EXTENSION=new BlockPos(1,65,0);
    private static final List<String> START=List.of("gamemode survival","item replace entity @s hotbar.0 with minecraft:stone 9");
    record Body(boolean creative,int slot,int count,int cells){
        static Body read(PlayerEntity p){
            int mask=0;
            for(int i=0;i<WALLS.size();i++)
                if(p.getWorld().getBlockState(WALLS.get(i).cell()).isOf(Blocks.STONE))mask|=1<<i;
            if(p.getWorld().getBlockState(EXTENSION).isOf(Blocks.STONE))mask|=32;
            var inv=p.getInventory();var stack=inv.getStack(0);
            return new Body(p.isCreative(),inv.selectedSlot,stack.isOf(Items.STONE)?stack.getCount():0,mask);
        }
    }
    private final boolean reopen;
    private int sent,placed;
    GameplayWallFixture(Setup setup){super(setup);reopen=setup.mode().endsWith("-reopen");}
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){return "local="+Body.read(c.player)+" placed="+placed+" cells="+blocks.ownedBlocks();}
    @Override Vec3d look(MinecraftClient c){return WALLS.get(1).point().subtract(c.player.getEyePos());}
    private GameplayBlocks.Aim contact(MinecraftClient c,int index){
        var hit=WALLS.get(index);var eye=c.player.getEyePos();var delta=hit.point().subtract(eye);
        return new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,
                delta.length(),false,eye,hit.normal());
    }
    @Override GameplayBlocks.Aim renderAim(){
        var c=MinecraftClient.getInstance();
        return c.player==null?null:contact(c,1);
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        return meta.get("world_block_outline").getAsBoolean()!=name.equals("hidden");
    }
    private void button(MinecraftClient c,int index,int code){
        blocks.aim(contact(c,index));
        GameplaySession.worldButton(c,event(7,code));GameplaySession.worldButton(c,event(8,code));
    }
    private boolean ready(Body b,int expected){
        return b.cells==((1<<expected)-1)&&b.count==9-expected&&blocks.ownedBlocks().size()==expected;
    }
    private void expectHover(MinecraftClient c,BlockPos expected){
        var hover=blocks.hoveredBlock(c,contact(c,1));
        if(expected==null?hover!=null:hover==null||!expected.equals(hover.getBlockPos()))
            throw new IllegalStateException("Unexpected selection "+hover+" vs "+expected);
    }
    @Override void advance(MinecraftClient c,Body b){
        if(c.currentScreen!=null||!b.equals(Body.read(c.player)))return;
        switch(stage){
            case "start" -> {
                if(reopen){
                    if(b.creative||!ready(b,6)||!image("restored"))return;
                    expectHover(c,EXTENSION);
                    checks.addProperty("restored_mask",b.cells);
                    command(c,"gamemode creative");next("break");return;
                }
                if(sent<START.size()){command(c,START.get(sent++));return;}
                if(b.creative||!ready(b,0))return;
                key(c,'1');next("build");
            }
            case "build" -> {
                if(b.creative||b.slot!=0||!ready(b,placed))return;
                if(placed==1){
                    if(!image("hidden"))return;
                    expectHover(c,null);checks.addProperty("occluded",true);
                }
                if(placed==5){
                    expectHover(c,WALLS.get(1).cell());button(c,1,1);next("extended");return;
                }
                button(c,placed,1);placed++;next("build");
            }
            case "extended" -> {
                if(!ready(b,6)||!image("attached"))return;
                expectHover(c,EXTENSION);
                checks.addProperty("stone_mask",b.cells);
                checks.addProperty("remaining",b.count);pass(c);
            }
            case "break" -> {
                if(!b.creative||!ready(b,6))return;
                button(c,1,0);next("exposed");
            }
            case "exposed" -> {
                if(b.cells!=31||b.count!=3||blocks.ownedBlocks().size()!=5||!image("exposed"))return;
                expectHover(c,WALLS.get(1).cell());checks.addProperty("after_break_mask",b.cells);pass(c);
            }
            default -> throw new IllegalStateException(stage);
        }
    }
}

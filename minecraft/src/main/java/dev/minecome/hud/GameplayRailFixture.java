package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.AbstractRailBlock;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.RailShape;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.entity.ItemEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** Captured ground, wired rails, a curve, a real slope support and a normal save. */
final class GameplayRailFixture extends GameplayScenarioFixture<GameplayRailFixture.Body> {
    private record Piece(int x,int y,int z,int slot,Block block){
        BlockPos pos(){return new BlockPos(x,y,z);}
    }
    private static final List<Piece> PARTS=List.of(
            new Piece(2,64,-2,0,Blocks.REDSTONE_BLOCK),
            new Piece(-2,64,-2,1,Blocks.RAIL),new Piece(-1,64,-2,2,Blocks.DETECTOR_RAIL),
            new Piece(0,64,-2,3,Blocks.ACTIVATOR_RAIL),new Piece(1,64,-2,4,Blocks.POWERED_RAIL),
            new Piece(2,65,-2,1,Blocks.RAIL),new Piece(-2,64,-1,1,Blocks.RAIL));
    private static final List<String> START=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:redstone_block",
            "item replace entity @s hotbar.1 with minecraft:rail 5",
            "item replace entity @s hotbar.2 with minecraft:detector_rail",
            "item replace entity @s hotbar.3 with minecraft:activator_rail",
            "item replace entity @s hotbar.4 with minecraft:powered_rail");
    record Body(boolean creative,int slot,int rails,int mask,int empty,RailShape bend,RailShape slope,boolean lit,int loose,int loosePowered){
        static Body read(PlayerEntity p){
            int mask=0,empty=0;RailShape bend=null,slope=null;boolean lit=false;
            for(int i=0;i<PARTS.size();i++){
                var part=PARTS.get(i);var s=p.getWorld().getBlockState(part.pos());
                if(s.isAir())empty|=1<<i;
                if(!s.isOf(part.block))continue;
                mask|=1<<i;
                if(s.getBlock() instanceof AbstractRailBlock rail){
                    if(i==1)bend=s.get(rail.getShapeProperty());
                    if(i==4){slope=s.get(rail.getShapeProperty());lit=s.get(Properties.POWERED);}
                }
            }
            int loose=0,loosePowered=0;
            for(var item:p.getWorld().getEntitiesByClass(ItemEntity.class,p.getBoundingBox().expand(5),ItemEntity::isAlive)){
                var dropped=item.getStack();
                if(dropped.isOf(Items.RAIL))loose+=dropped.getCount();
                if(dropped.isOf(Items.POWERED_RAIL))loosePowered+=dropped.getCount();
            }
            var inv=p.getInventory();var stack=inv.getStack(1);
            return new Body(p.isCreative(),inv.selectedSlot,stack.isOf(Items.RAIL)?stack.getCount():0,mask,empty,bend,slope,lit,loose,loosePowered);
        }
        boolean built(){return mask==127&&rails==2&&bend==RailShape.SOUTH_EAST&&slope==RailShape.ASCENDING_EAST&&lit;}
    }
    private int sent,placed,slot=-1;
    private final boolean reopen;
    GameplayRailFixture(Setup setup){super(setup);reopen=setup.mode().endsWith("-reopen");}
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){return "local="+Body.read(c.player)+" placed="+placed+" cells="+blocks.ownedBlocks();}
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofBottomCenter(PARTS.get(4).pos()).add(0,.19,0).subtract(c.player.getEyePos());}
    @Override GameplayBlocks.Aim renderAim(){
        var c=MinecraftClient.getInstance();
        return new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),c.player.getEyePos(),look(c).normalize(),4.5,true,-1,false);
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        return name.equals("drops")?meta.get("dropped_item_render_count").getAsInt()==2:meta.get("world_block_outline").getAsBoolean();
    }
    private void record(Body b){
        checks.addProperty("slope",b.slope.asString());checks.addProperty("bend",b.bend.asString());
        checks.addProperty("powered",b.lit);checks.addProperty("remaining_rails",b.rails);
    }
    @Override void advance(MinecraftClient c,Body b){
        if(c.currentScreen!=null||!b.equals(Body.read(c.player)))return;
        switch(stage){
            case "start" -> {
                if(reopen){
                    if(b.creative||!b.built()||blocks.ownedBlocks().size()!=7||!image("restored"))return;
                    record(b);command(c,"gamemode creative");next("break");return;
                }
                if(sent<START.size()){command(c,START.get(sent++));return;}
                if(b.creative||b.rails!=5||b.mask!=0)return;
                next("build");
            }
            case "build" -> {
                if(b.creative||b.mask!=(1<<placed)-1||blocks.ownedBlocks().size()!=placed)return;
                if(placed==PARTS.size()){
                    if(!b.built()||elapsed()<6||!image("track"))return;
                    record(b);pass(c);return;
                }
                var piece=PARTS.get(placed);
                if(slot!=piece.slot){slot=piece.slot;key(c,'1'+slot);return;}
                if(slot!=b.slot)return;
                use(c,Vec3d.ofBottomCenter(piece.pos()),piece.y==64);placed++;next("build");
            }
            case "break" -> {
                if(!b.creative||!b.built())return;
                aim(c,Vec3d.ofCenter(PARTS.getFirst().pos()),false);
                blocks.event(c,event(7,0));blocks.event(c,event(8,0));next("released");
            }
            case "released" -> {
                // AbstractRailBlock.neighborUpdate 37..57 drops both the
                // upper track and the slope that needed the raised support.
                if(b.mask!=78||b.empty!=49||b.bend!=RailShape.SOUTH_EAST||b.slope!=null||
                        b.lit||b.loose!=1||b.loosePowered!=1||blocks.ownedBlocks().size()!=4||elapsed()<6||!image("drops"))return;
                checks.addProperty("after_break",b.mask);checks.addProperty("rails_dropped",b.loose+b.loosePowered);pass(c);
            }
            default -> throw new IllegalStateException(stage);
        }
    }
}

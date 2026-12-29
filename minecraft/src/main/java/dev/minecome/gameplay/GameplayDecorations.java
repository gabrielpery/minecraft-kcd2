package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/** Vanilla entity uses at the same confirmed hits as building. No
 * provisional copies, custom entity data or direct equipment writes. */
public final class GameplayDecorations {
    private long placements,uses,attacks,refusals;
    private String last="none";

    public static boolean entity(Entity e){return e instanceof ArmorStandEntity||e instanceof ItemFrameEntity;}
    static boolean item(ItemStack stack){
        return stack.isOf(Items.ARMOR_STAND)||stack.isOf(Items.ITEM_FRAME)||stack.isOf(Items.GLOW_ITEM_FRAME);
    }
    boolean refuse(String why){last=why;refusals++;return true;}

    // Yarn 1.21.1+build.3 ArmorStandItem.useOnBlock 0..102 and
    // DecorationItem.useOnBlock 1..42,104..248. Only the stand uses
    // ItemPlacementContext. A frame always offsets from real backing.
    boolean place(MinecraftClient c,GroundSurface surface,BlockHitResult hit,boolean ground){
        var p=c.player;var world=c.world;var stack=p.getMainHandStack();
        boolean stand=stack.isOf(Items.ARMOR_STAND);
        if(hit==null||!item(stack)||stack.contains(DataComponentTypes.ENTITY_DATA)||
                !p.getAbilities().allowModifyWorld||p.isUsingItem())return refuse("item_or_mode");
        if(stand&&hit.getSide()==Direction.DOWN||!stand&&ground)return refuse("missing_support");
        if(ground){
            // A captured hillside is an air cell. Start above its fractional
            // floor so the stand can settle through normal gravity.
            var column=hit.getBlockPos();double x=column.getX()+.5,z=column.getZ()+.5;
            if(!surface.containsFeet(x,z,.5))return refuse("outside_ground");
            double y=surface.groundForFeet(x,z,EntityType.ARMOR_STAND.getWidth()*.5);
            if(!Double.isFinite(y))return refuse("floor");
            var base=column.withY((int)Math.ceil(y));
            if(!GameplayChunks.loaded(world,base)||!world.getBlockState(base).isAir())return refuse("covered_ground");
            hit=new BlockHitResult(Vec3d.ofBottomCenter(base),Direction.UP,base,false);
        }
        var anchor=hit.getBlockPos();
        if(!GameplayChunks.loaded(world,anchor)||!p.canInteractWithBlockAt(anchor,0))return refuse("reach");
        BlockPos at=stand?new ItemPlacementContext(p,Hand.MAIN_HAND,stack,hit).getBlockPos():anchor.offset(hit.getSide());
        if(!GameplayBlocksLedger.aboveFloor(surface,new GameplayBlocksLedger.Cell(at))||
                !GameplayChunks.loaded(world,at)||!world.getWorldBorder().contains(at)||
                !world.isInBuildLimit(at)||!world.getBlockState(at).isAir())return refuse("destination");
        if(stand){
            if(!world.isInBuildLimit(at.up())||!GameplayBlocksLedger.allowed(surface,new GameplayBlocksLedger.Cell(at.up())))
                return refuse("headroom");
            var box=EntityType.ARMOR_STAND.getDimensions().getBoxAt(at.getX()+.5,at.getY(),at.getZ()+.5);
            if(!world.isSpaceEmpty(box)||!world.getOtherEntities(null,box).isEmpty())return refuse("occupied");
        }
        var result=c.interactionManager.interactBlock(p,Hand.MAIN_HAND,hit);
        if(!result.isAccepted())return refuse("placement_declined");
        if(result.shouldSwingHand())p.swingHand(Hand.MAIN_HAND);
        placements++;last="placement_sent";return true;
    }

    // ClientPlayerInteractionManager.interactEntityAtLocation 1..64
    // subtracts the stand position and sends the real hit height.
    // ArmorStandEntity.interactAt 57..176 uses that for empty-hand
    // removal. ItemFrameEntity.interact 89..174 inserts or rotates.
    boolean interact(MinecraftClient c,EntityHitResult hit,boolean attack){
        var p=c.player;var target=hit.getEntity();
        if(!entity(target)||p.isUsingItem()||target.isRemoved()||c.world.getEntityById(target.getId())!=target)
            return refuse("entity_changed");
        if(attack){
            if(!target.isAttackable())return refuse("not_attackable");
            c.interactionManager.attackEntity(p,target);
            p.swingHand(Hand.MAIN_HAND);attacks++;last="attack_sent";return true;
        }
        var result=target instanceof ArmorStandEntity?
                c.interactionManager.interactEntityAtLocation(p,target,hit,Hand.MAIN_HAND):
                c.interactionManager.interactEntity(p,target,Hand.MAIN_HAND);
        if(!result.isAccepted())return refuse("use_declined");
        if(result.shouldSwingHand())p.swingHand(Hand.MAIN_HAND);
        uses++;last="use_sent";return true;
    }

    void evidence(JsonObject out){
        out.addProperty("display_placements",placements);out.addProperty("display_uses",uses);
        out.addProperty("display_attacks",attacks);out.addProperty("display_refusals",refusals);
        out.addProperty("display_last",last);
    }
}

package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.decoration.LeashKnotEntity;
import net.minecraft.item.LeadItem;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.ArmadilloEntity;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.entity.passive.WolfEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.SpawnEggItem;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

/** World clicks on real Minecraft creatures. The ordinary interaction
 * manager sends the packets. No entities, damage or inventory writes here. */
final class GameplayMobActions {
    private long eggs,interactions,attacks,refusals;
    private String last="none";

    // Yarn 1.21.1+build.3 ProjectileUtil.raycast (0..208) uses entity
    // targeting margins, eye containment and the closest intersection.
    static EntityHitResult target(World world,PlayerEntity player,GroundSurface surface,
                                  GameplayBlocks.Aim ray,double nearer){
        if(ray==null||!ray.obstructionKnown()||!ray.fresh(System.currentTimeMillis(),System.nanoTime())||
                ray.origin().squaredDistanceTo(player.getEyePos())>.35*.35)return null;
        double range=Math.min(ray.range(),player.getEntityInteractionRange());
        if(nearer>=0)range=Math.min(range,nearer-.001);
        if(ray.obstructionDistance()>=0)range=Math.min(range,ray.obstructionDistance()+.05);
        if(!(range>0))return null;
        var eye=ray.origin();var end=eye.add(ray.direction().multiply(range));
        var hit=ProjectileUtil.raycast(player,eye,end,new Box(eye,end).expand(1),
                mob->mob!=player.getVehicle()&&(mob instanceof MobEntity&&mob.getType()!=EntityType.ENDER_DRAGON||
                        mob instanceof LeashKnotEntity||GameplayDecorations.entity(mob)||GameplayCartActions.supported(mob)||
                        mob instanceof net.minecraft.entity.vehicle.BoatEntity)&&mob.isAlive()&&
                    !mob.isInvisible()&&!mob.isSpectator()&&mob.canHit()&&mob.getWorld()==world&&
                    surface.containsFeet(mob.getX(),mob.getZ(),.0001)&&
                    mob.getY()>=surface.heightAt(mob.getX(),mob.getZ())-.6&&
                    GameplayChunks.loaded(world,mob.getBlockPos()),range*range);
        if(hit==null||!player.canInteractWithEntity(hit.getEntity(),0))return null;
        if(blocked(world,player,eye,hit.getPos())||
                !ray.cameraOrigin().equals(eye)&&blocked(world,player,ray.cameraOrigin(),hit.getPos()))return null;
        return hit;
    }
    private static boolean blocked(World world,PlayerEntity player,net.minecraft.util.math.Vec3d origin,
                                   net.minecraft.util.math.Vec3d end){
        var hit=world.raycast(new RaycastContext(origin,end,RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE,player));
        return hit.getType()==HitResult.Type.BLOCK&&hit.getPos().squaredDistanceTo(end)>.000001;
    }

    private static boolean livestock(EntityType<?> type){
        return type==EntityType.COW||type==EntityType.MOOSHROOM||type==EntityType.SHEEP||
                type==EntityType.PIG||type==EntityType.CHICKEN||type==EntityType.RABBIT||type==EntityType.GOAT;
    }
    // An egg with ENTITY_DATA can request a completely different type or
    // carry passengers. Never dispatch a customized payload as a plain egg.
    private static EntityType<?> plainEgg(ItemStack stack){
        if(!(stack.getItem() instanceof SpawnEggItem egg)||stack.contains(DataComponentTypes.ENTITY_DATA))return null;
        var type=egg.getEntityType(stack);
        return livestock(type)||type==EntityType.VILLAGER||type==EntityType.WANDERING_TRADER||
                type==EntityType.ZOMBIE_VILLAGER||type==EntityType.HORSE||type==EntityType.WOLF||type==EntityType.ARMADILLO||
                type==EntityType.HUSK||type==EntityType.PILLAGER||
                type==EntityType.CREEPER||type==EntityType.SKELETON||type==EntityType.SPIDER||
                type==EntityType.ZOMBIE?type:null;
    }
    boolean refuse(String reason){
        last=reason;refusals++;return true;
    }

    // FenceBlock.onUseWithItem 0..42 predicts only a held lead on the
    // client. The server calls LeadItem.attachHeldMobsToBlock via onUse
    // even with an empty hand. Reuse the same seven-block search and
    // ClientPlayerInteractionManager.interactBlock (Yarn 1.21.1+build.3).
    // Never send a different held item through this untracked block use.
    boolean canHitch(PlayerEntity p){
        var held=p.getMainHandStack();
        return !p.isUsingItem()&&(held.isOf(Items.LEAD)||held.isEmpty()&&!p.shouldCancelInteraction());
    }
    boolean hitch(MinecraftClient client,BlockHitResult hit){
        var p=client.player;
        if(hit==null||!canHitch(p)||!client.world.getBlockState(hit.getBlockPos()).isIn(BlockTags.FENCES)||
                LeadItem.collectLeashablesAround(client.world,hit.getBlockPos(),e->e.getLeashHolder()==p).isEmpty())return false;
        var result=client.interactionManager.interactBlock(p,Hand.MAIN_HAND,hit);
        if(result.shouldSwingHand())p.swingHand(Hand.MAIN_HAND);
        interactions++;last="hitch_sent";return true;
    }

    /** Return false for ordinary item use (e.g. drawing a bow). */
    boolean interact(MinecraftClient client,EntityHitResult hit,boolean attack){
        var player=client.player;var e=hit.getEntity();var stack=player.getMainHandStack();
        if(client.world.getEntityById(e.getId())!=e||player.isUsingItem())return refuse("entity_or_hand_changed");
        if(attack){
            if(!e.isAttackable())return refuse("not_attackable");
            client.interactionManager.attackEntity(player,e);
            player.swingHand(Hand.MAIN_HAND);
            attacks++;last="attack_sent";return true;
        }
        boolean egg=stack.getItem() instanceof SpawnEggItem;
        if(egg&&plainEgg(stack)!=e.getType())return refuse("egg_species_mismatch");
        boolean care=e instanceof AnimalEntity animal&&livestock(e.getType())&&
                (animal.isBreedingItem(stack)||stack.isOf(Items.BUCKET)||stack.isOf(Items.SHEARS)||
                 stack.isOf(Items.BOWL)||egg);
        // Yarn 1.21.1+build.3 ArmadilloEntity.interactMob 2..59 and
        // brushScute 0..39. Vanilla checks age, drops a real item,
        // emits its game event and damages the brush by 16.
        if(e instanceof ArmadilloEntity animal)
            care=egg||animal.isBreedingItem(stack)||stack.isOf(Items.BRUSH);
        // Yarn 1.21.1+build.3 WolfEntity.interactMob 23..94,99..588.
        // The owner can also toggle sitting with ordinary held items.
        // Keep the normal interaction packet so the server alone decides
        // anger, taming, food, collar colour, armour and sit/follow state.
        if(e instanceof WolfEntity wolf){
            care=egg||wolf.isOwner(player)||wolf.isTamed()&&wolf.isBreedingItem(stack)||
                    !wolf.isTamed()&&!wolf.hasAngerTime()&&stack.isOf(Items.BONE);
        }
        // Yarn 1.21.1+build.3 VillagerEntity.interactMob 2..129 and
        // WanderingTraderEntity.interactMob 0..102 decide whether a
        // customer can open this merchant's actual server-side offers.
        // The matching egg must reach the same method for offspring.
        if(e.getType()==EntityType.VILLAGER||e.getType()==EntityType.WANDERING_TRADER)
            care=true;
        // ZombieVillagerEntity.interactMob 7..63 consumes a normal golden
        // apple only when the target has Weakness, then starts conversion.
        if(e.getType()==EntityType.ZOMBIE_VILLAGER&&stack.isOf(Items.GOLDEN_APPLE))care=true;
        if(e instanceof HorseEntity horse){
            // Yarn 1.21.1+build.3 HorseEntity.interactMob 1..102 and
            // AbstractHorseEntity.interactMob use this same interaction
            // for feeding, riding, equipping and the sneaking inventory.
            care=egg||horse.isBreedingItem(stack)||stack.isEmpty()||stack.isOf(Items.SADDLE)||
                    stack.isOf(Items.LEATHER_HORSE_ARMOR)||stack.isOf(Items.IRON_HORSE_ARMOR)||
                    stack.isOf(Items.GOLDEN_HORSE_ARMOR)||stack.isOf(Items.DIAMOND_HORSE_ARMOR)||
                    horse.isTame()&&player.shouldCancelInteraction();
            if(care&&(horse.hasPassengers()||player.hasVehicle()||player.isSpectator()||
                    player.getAbilities().flying||player.isFallFlying()||player.isUsingRiptide()))
                return refuse("horse_occupied_or_airborne");
        }
        // Yarn 1.21.1+build.3 MobEntity.interact 14..78 dispatches named
        // tags before Entity.interact 25..144 handles leads. Releasing a
        // knot goes through LeashKnotEntity.interact 17..180, including
        // all attached animals and Creative's special drop behaviour.
        if(e instanceof MobEntity mob){
            if(stack.isOf(Items.NAME_TAG)&&stack.contains(DataComponentTypes.CUSTOM_NAME))care=true;
            else if(mob.getLeashHolder()==player)care=true;
            else if(stack.isOf(Items.LEAD)){
                if(!mob.canLeashAttachTo())return refuse("cannot_leash");
                care=true;
            }
        }else if(e instanceof LeashKnotEntity)care=true;
        // Yarn 1.21.1+build.3 CreeperEntity.interactMob 7..127 checks
        // this tag, plays the effect and changes the fuse and item on the server.
        boolean ignite=e.getType()==EntityType.CREEPER&&stack.isIn(ItemTags.CREEPER_IGNITERS);
        if(!care&&!ignite){
            if(stack.getItem() instanceof BlockItem||egg||stack.isEmpty())return refuse("mob_in_front");
            return false;
        }
        // CowEntity.interactMob, AnimalEntity.interactMob and SheepEntity
        // handle milk, food, offspring and shears via the normal entity action.
        var result=client.interactionManager.interactEntity(player,e,Hand.MAIN_HAND);
        if(result.shouldSwingHand())player.swingHand(Hand.MAIN_HAND);
        if(egg)eggs++;else interactions++;
        last="interact_sent";return true;
    }

    // Yarn 1.21.1+build.3 SpawnEggItem.useOnBlock (117..221) uses the
    // clicked cell for an empty collision shape and the adjacent cell
    // otherwise. EntityType.getOriginY uses actual collision, including
    // the installed KCD ground, to settle the new mob.
    boolean spawn(MinecraftClient client,GroundSurface surface,BlockHitResult hit){
        var player=client.player;var world=client.world;
        var type=plainEgg(player.getMainHandStack());
        if(type==null)return refuse("unsupported_egg");
        var cell=hit.getBlockPos();
        if(!player.getAbilities().allowModifyWorld||!GameplayChunks.loaded(world,cell)||
                !player.canInteractWithBlockAt(cell,0))return refuse("egg_out_of_reach");
        var state=world.getBlockState(cell);
        var dest=state.getCollisionShape(world,cell).isEmpty()?cell:cell.offset(hit.getSide());
        double x=dest.getX()+.5,z=dest.getZ()+.5,r=type.getWidth()/2.0;
        if(!GameplayChunks.loaded(world,dest)||!surface.containsFeet(x,z,r)||
                !world.getWorldBorder().contains(dest)||!world.getBlockState(dest).isAir())
            return refuse("egg_outside_ground");
        double floor=surface.groundForFeet(x,z,r);
        if(!Double.isFinite(floor)||floor>dest.getY()+1)return refuse("egg_below_ground");
        var box=type.getSpawnBox(x,Math.max(floor,dest.getY()),z);
        if(world.isOutOfHeightLimit(dest.up((int)Math.ceil(type.getHeight())-1))||
                box.intersects(player.getBoundingBox())||!world.isSpaceEmpty(box))return refuse("egg_no_room");
        var result=client.interactionManager.interactBlock(player,Hand.MAIN_HAND,hit);
        if(!result.isAccepted())return refuse("egg_not_accepted");
        if(result.shouldSwingHand())player.swingHand(Hand.MAIN_HAND);
        eggs++;last="egg_sent";return true;
    }
    void evidence(JsonObject j){
        j.addProperty("egg_uses",eggs);j.addProperty("mob_interactions",interactions);
        j.addProperty("mob_attacks",attacks);j.addProperty("mob_refusals",refusals);
        j.addProperty("mob_last_action",last);
    }
}

package dev.minecome.hud;

import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.ZombieVillagerEntity;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.entity.projectile.thrown.PotionEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Difficulty;

import java.util.List;

/** A real Weakness splash and apple, followed by a save while converting.
 * The second guest waits for vanilla to finish. No tick speed, effect,
 * entity data, conversion timer or world state is written by the fixture. */
final class GameplayCuringFixture extends GameplayStallFixture<GameplayCuringFixture.State> {
    private static final List<String> SUPPLY=List.of(
            "gamemode survival",
            "difficulty normal",
            "gamerule doDaylightCycle false",
            "time set midnight",
            "weather clear",
            "gamerule doMobSpawning false",
            "clear @s",
            "item replace entity @s hotbar.0 with minecraft:stone 5",
            "item replace entity @s hotbar.1 with minecraft:fletching_table",
            "item replace entity @s hotbar.2 with minecraft:zombie_villager_spawn_egg",
            "item replace entity @s hotbar.3 with minecraft:oak_fence",
            "item replace entity @s hotbar.4 with minecraft:golden_apple",
            "item replace entity @s hotbar.5 with minecraft:splash_potion[potion_contents={potion:\"minecraft:weakness\"}]");
    private static final Vec3d DOWN=new Vec3d(.025,-1,0).normalize();
    private final Vec3d view;
    private final GameplayThrowPeer peer;
    private int sent;
    private String original;

    GameplayCuringFixture(Setup setup){
        super(setup);view=heading;peer=reopen?null:new GameplayThrowPeer(setup,false);
    }
    @Override void publishServices(long sequence)throws Exception{if(peer!=null)peer.step(sequence);}
    record State(int walls,int selected,int apples,int splashes,int used,int airborne,boolean survival,
                 String zombie,Vec3d pos,boolean weak,boolean converting,boolean strong,boolean baby,
                 String cured,boolean nausea,Vec3d look){}
    @Override State read(ServerPlayerEntity p){
        var world=p.getWorld();var box=new Box(HOME).expand(7);var inv=p.getInventory();
        var infected=world.getEntitiesByClass(ZombieVillagerEntity.class,box,ZombieVillagerEntity::isAlive);
        var healthy=world.getEntitiesByClass(VillagerEntity.class,box,VillagerEntity::isAlive);
        if(infected.size()+healthy.size()>1)throw new IllegalStateException("Duplicate stall occupant");
        var z=infected.isEmpty()?null:infected.getFirst();
        var v=healthy.isEmpty()?null:healthy.getFirst();
        return new State(built(p),inv.selectedSlot,inv.count(Items.GOLDEN_APPLE),inv.count(Items.SPLASH_POTION),
                p.getStatHandler().getStat(Stats.USED,Items.SPLASH_POTION),
                world.getEntitiesByClass(PotionEntity.class,box,e->e.getOwner()==p).size(),
                !p.isCreative()&&!p.isSpectator()&&world.getDifficulty()==Difficulty.NORMAL,
                z==null?"":z.getUuidAsString(),z!=null?z.getPos():v==null?null:v.getPos(),
                z!=null&&z.hasStatusEffect(StatusEffects.WEAKNESS),z!=null&&z.isConverting(),
                z!=null&&z.hasStatusEffect(StatusEffects.STRENGTH),z!=null&&z.isBaby(),
                v==null?"":v.getUuidAsString(),v!=null&&v.hasStatusEffect(StatusEffects.NAUSEA),p.getRotationVector());
    }
    private void apple(MinecraftClient c,State s){use(c,s.pos.add(0,s.baby?.91:1.7,0),false);}
    @Override String detail(MinecraftClient c){
        var b=blocks.evidence(c);
        return "walls="+index+" mob="+b.get("mob_last_action")+" throw="+b.get("throw_uses");
    }
    @Override void advance(MinecraftClient c,State s){
        var p=c.player;var inv=p.getInventory();
        if(c.currentScreen!=null||s.walls!=built(p)||s.selected!=inv.selectedSlot||
                s.apples!=inv.count(Items.GOLDEN_APPLE)||s.splashes!=inv.count(Items.SPLASH_POTION))return;
        if(!s.zombie.isEmpty()){
            if(original==null){original=s.zombie;checks.addProperty("zombie",original);}
            if(!original.equals(s.zombie))throw new IllegalStateException("Different infected villager");
        }
        if(s.pos!=null&&!new Box(HOME).expand(.02,1.6,.02).contains(s.pos))
            throw new IllegalStateException("Occupant escaped the stall");
        switch(stage){
            case "start" -> {
                if(reopen){
                    // ZombieVillagerEntity.writeCustomDataToNbt 112..145 and
                    // readCustomDataFromNbt 163..209 save and restore this job.
                    if(!s.survival||s.walls!=7||s.zombie.isEmpty()||!s.converting||s.weak||
                            s.used!=1||s.splashes!=0||s.apples!=0||!image("resumed"))return;
                    checks.addProperty("resumed",true);next("conversion");return;
                }
                if(sent<SUPPLY.size()){command(c,SUPPLY.get(sent++));return;}
                if(s.survival&&s.apples==1&&s.splashes==1&&s.used==0)next("walls");
            }
            case "walls" -> build(c,s.walls,s.selected,"infected");
            case "infected" -> {
                if(s.zombie.isEmpty()||s.weak||s.converting||Math.abs(s.pos.y-64)>.01||!select(c,s.selected,4))return;
                apple(c,s);next("refused");
            }
            case "refused" -> {
                if(elapsed()<8||s.apples!=1||s.zombie.isEmpty()||s.weak||s.converting)return;
                checks.addProperty("kept_apple",true);
                heading=DOWN;key(c,'6');next("toss");
            }
            case "toss" -> {
                if(s.selected!=5||s.look.dotProduct(DOWN)<.999||p.getRotationVector().dotProduct(DOWN)<.999||
                        !blocks.itemKeyReady(c)||!GameplayProjectiles.readyForDraw(c))return;
                use(c,p.getEyePos().add(DOWN.multiply(3)),false);next("splash");
            }
            case "splash" -> {
                if(s.splashes!=0||s.used!=1||s.airborne!=0||!s.weak)return;
                heading=view;key(c,'5');next("weak");
            }
            case "weak" -> {
                if(s.selected!=4||!s.weak||s.apples!=1||elapsed()<5||!image("weak"))return;
                checks.addProperty("weak",true);apple(c,s);next("converting");
            }
            case "converting" -> {
                if(!s.converting||!s.strong||s.weak||s.apples!=0||!image("converting"))return;
                checks.addProperty("converting",true);pass(c);
            }
            case "conversion" -> {
                // ZombieVillagerEntity.interactMob 48..63 picks 3600..6000 ticks.
                // tick 25..54 calls finishConversion, which replaces the entity
                // and gives the new villager Nausea (205..215).
                if(!s.zombie.isEmpty()&&!s.converting)throw new IllegalStateException("Lost conversion");
                if(s.cured.isEmpty()||!s.nausea||s.apples!=0||s.splashes!=0||!image("cured"))return;
                checks.addProperty("cured",s.cured);checks.addProperty("ticks",elapsed());
                checks.addProperty("nausea",true);pass(c);
            }
            default -> throw new IllegalStateException(stage);
        }
    }
}

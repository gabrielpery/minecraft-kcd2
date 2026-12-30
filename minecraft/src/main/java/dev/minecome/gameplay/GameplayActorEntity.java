package dev.minecome.gameplay;

import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.*;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.ArrowEntity;
import net.minecraft.entity.data.*;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.*;
import net.minecraft.util.Arm;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.server.network.ServerPlayerEntity;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Ephemeral, invisible actor target. Native code owns its position/lifetime;
 * the actual 1.21.1 LivingEntity damage pipeline owns cooldowns and modifiers.
 * Inspected mapped bytecode: runtime/evidence/combat-source-20261108.
 */
public final class GameplayActorEntity extends LivingEntity {
    public interface DamageSink {
        boolean accepts(GameplayActorEntity target,DamageSource source,float amount);
        void applied(GameplayActorEntity target,DamageSource source,float amount);
        default void attempted(GameplayActorEntity target,DamageSource source,boolean accepted){}
    }
    private static final TrackedData<Integer> TOKEN=DataTracker.registerData(GameplayActorEntity.class,TrackedDataHandlerRegistry.INTEGER);
    private static final TrackedData<Float> WIDTH=DataTracker.registerData(GameplayActorEntity.class,TrackedDataHandlerRegistry.FLOAT);
    private static final TrackedData<Float> HEIGHT=DataTracker.registerData(GameplayActorEntity.class,TrackedDataHandlerRegistry.FLOAT);
    private static final TrackedData<Boolean> LIT=DataTracker.registerData(GameplayActorEntity.class,TrackedDataHandlerRegistry.BOOLEAN);
    public static final EntityType<GameplayActorEntity> TYPE=EntityType.Builder.<GameplayActorEntity>create(GameplayActorEntity::new,SpawnGroup.MISC)
            .dimensions(.6f,1.8f).disableSaving().disableSummon().maxTrackingRange(10).trackingTickInterval(1).build("minecome:host_actor");
    private static boolean registered;
    private DamageSink sink;
    private static final class Measurement {
        final DamageSource source;
        final float amount;
        boolean entered;
        float applied;
        Measurement(DamageSource source,float amount){this.source=source;this.amount=amount;}
    }
    private Measurement measurement;
    public GameplayCombat.SwordAttack swordAttack(ServerPlayerEntity player,DamageSource source){
        return sink instanceof GameplayCombat combat?combat.swordAttack(this,player,source):null;
    }
    /** Scope the measurement to precisely one pre-authorized vanilla damage
     * call. Let LivingEntity.damage apply its normal hurt cooldown first. */
    GameplaySweep.Result measureSword(GameplayCombat owner,DamageSource source,float amount,BooleanSupplier vanilla){
        if(sink!=owner||measurement!=null||spinSource!=null||harming!=null||flame!=null||!Float.isFinite(amount)||amount<=0||amount>1000)
            return GameplaySweep.Result.MISSED;
        var sample=new Measurement(source,amount);
        measurement=sample;
        try{
            boolean accepted=vanilla.getAsBoolean();
            return sample.entered?new GameplaySweep.Result(accepted,sample.applied):GameplaySweep.Result.MISSED;
        }finally{measurement=null;}
    }
    private GameplayIgnition ignition,burnTick;
    private ServerPlayerEntity igniter;
    private int authorizedDuration;
    private static final class Flame {
        final ArrowEntity arrow;
        String projectile;
        boolean accepted;
        Flame(ArrowEntity arrow){this.arrow=arrow;}
    }
    private Flame flame;

    // Yarn 1.21.1+build.3 IgniteEnchantmentEffect.apply byte 12 and
    // Entity.setOnFireFor byte 9 both lead here. An invisible proxy must
    // not extend its clock from lava, rejected sweeps or unrelated attacks.
    @Override public void setOnFireForTicks(int ticks){
        if(ticks>0&&ticks==authorizedDuration)super.setOnFireForTicks(ticks);
    }
    void duringIgnition(int ticks,Runnable vanilla){
        if(authorizedDuration!=0)throw new IllegalStateException("Nested native actor ignition");
        authorizedDuration=ticks;
        try{vanilla.run();}finally{authorizedDuration=0;}
    }
    boolean igniteSword(ServerPlayerEntity owner,long sequence,int level,int before){
        var next=GameplayIgnition.sword(sequence,level,before,getFireTicks());
        if(next==null)return false;
        dataTracker.set(LIT,false);
        ignition=next;igniter=owner;return true;
    }
    public boolean renderApprovedFire(){return token()>0&&dataTracker.get(LIT)&&doesRenderOnFire()&&isAlive()&&isInvisible();}
    boolean confirmSword(long seq,boolean damaged){
        if(ignition==null||!ignition.pendingSword(seq))return false;
        if(damaged&&sink instanceof GameplayCombat combat&&combat.ownsBurn(this,igniter)){
            ignition.confirmSword(seq);dataTracker.set(LIT,true);return true;
        }
        clearIgnition();return false;
    }
    void clearIgnition(){
        if(ignition!=null&&ignition.current(getFireTicks()))extinguish();
        ignition=null;igniter=null;burnTick=null;
        dataTracker.set(LIT,false);
    }
    private ServerPlayerEntity flameShooter(ArrowEntity arrow,GameplayHarming hit){
        if(!(sink instanceof GameplayCombat)||getWorld().isClient||getServer()==null||!getServer().isOnThread()||
                arrow.getWorld()!=getWorld()||!arrow.isOnFire()||arrow.getPierceLevel()!=0||
                !(arrow.getOwner() instanceof ServerPlayerEntity shooter))return null;
        // Only a vanilla arrow or the exact, already inspected Harming I/II
        // payload can combine with Flame. Custom effects remain unsupported.
        var stack=arrow.getItemStack();
        if(hit==null&&(!stack.isOf(Items.ARROW)||stack.contains(DataComponentTypes.POTION_CONTENTS)))return null;
        var weapon=arrow.getWeaponStack();
        return weapon!=null&&weapon.isOf(Items.BOW)&&weapon.getEnchantments().getEnchantmentEntries().stream()
                .anyMatch(entry->entry.getKey().matchesKey(Enchantments.FLAME)&&entry.getIntValue()==1)?shooter:null;
    }
    boolean flameApplied(ArrowEntity arrow,String projectile){
        if(flame==null||flame.arrow!=arrow||flame.projectile!=null)return false;
        flame.projectile=projectile;return true;
    }
    void confirmFlame(String projectile,boolean damaged){
        if(ignition==null||!ignition.pending(projectile))return;
        if(damaged&&sink instanceof GameplayCombat combat&&combat.ownsBurn(this,igniter)){
            ignition.confirm(projectile);dataTracker.set(LIT,true);combat.confirmedFlame();
        }else clearIgnition();
    }
    private GameplayHarming harming;
    GameplayHarming harming(){return harming;}
    public void duringArrow(ArrowEntity arrow,Runnable vanilla){
        // Pinned PersistentProjectileEntity.onEntityHit 270..304 ignites
        // before damage, 612..615 restores the old counter on rejection.
        // Require the tracked physical delta AND vanilla acceptance.
        var hit=sink==null?null:GameplayHarming.begin(this,arrow);
        var shooter=flameShooter(arrow,hit);
        if(hit==null&&shooter==null){vanilla.run();return;}
        if(flame!=null||harming!=null)throw new IllegalStateException("Nested arrow hit");
        var contact=shooter==null?null:new Flame(arrow);
        int before=getFireTicks();
        harming=hit;flame=contact;
        try{
            if(contact==null)vanilla.run();
            else duringIgnition(100,vanilla);
            // Harming defers the one physical + magic damage submission
            // until onHit returns. Keep the Flame context until that exact
            // contact has supplied its projectile ID. Native confirmation
            // is still required before any subsequent fire tick can apply.
            if(hit!=null)hit.finish(this,sink);
            if(contact!=null){
                var next=GameplayIgnition.arrow(contact.projectile,before,getFireTicks());
                if(contact.accepted&&next!=null){dataTracker.set(LIT,false);ignition=next;igniter=shooter;}
                else if(getFireTicks()>before)setFireTicks(before);
            }
        }finally{harming=null;flame=null;}
    }
    @Override public boolean addStatusEffect(StatusEffectInstance effect,Entity cause){
        if(effect.getEffectType().equals(StatusEffects.INSTANT_DAMAGE))
            return harming!=null&&harming.effect(this,effect,cause);
        return super.addStatusEffect(effect,cause);
    }
    private ServerPlayerEntity spinSource;
    private Vec3d spinStart;
    /** Marks just the nested vanilla attack call on the integrated server. */
    public void duringSpin(ServerPlayerEntity source,net.minecraft.util.math.Box before,Runnable vanilla){
        var previous=spinSource;var priorFeet=spinStart;
        spinSource=source;spinStart=new Vec3d((before.minX+before.maxX)*.5,before.minY,(before.minZ+before.maxZ)*.5);
        try{vanilla.run();}finally{spinSource=previous;spinStart=priorFeet;}
    }
    Vec3d spinStart(){return spinStart;}
    boolean spinContact(ServerPlayerEntity source){return source!=null&&spinSource==source;}
    public static void register(){
        if(registered)return;registered=true;
        Registry.register(Registries.ENTITY_TYPE,Identifier.of("minecome","host_actor"),TYPE);
        FabricDefaultAttributeRegistry.register(TYPE,LivingEntity.createLivingAttributes().add(EntityAttributes.GENERIC_MAX_HEALTH,1024));
        EntityRendererRegistry.register(TYPE,context->new EntityRenderer<GameplayActorEntity>(context){
            @Override public boolean shouldRender(GameplayActorEntity entity,Frustum frustum,double x,double y,double z){return false;}
            @Override public Identifier getTexture(GameplayActorEntity entity){return Identifier.ofVanilla("textures/misc/white.png");}
        });
    }
    public GameplayActorEntity(EntityType<? extends GameplayActorEntity> type,World world){
        super(type,world);setNoGravity(true);noClip=true;setInvisible(true);setSilent(true);setHealth(getMaxHealth());
    }
    @Override protected void initDataTracker(DataTracker.Builder builder){super.initDataTracker(builder);builder.add(TOKEN,0);builder.add(LIT,false);builder.add(WIDTH,.6f);builder.add(HEIGHT,1.8f);}
    // In 1.21.1 LivingEntity starts with effectsChanged=true (78).
    // Its first tickStatusEffects (130) calls updatePotionVisibility,
    // clearing invisibility at 18 even on a proxy without any effects.
    // Keep the host body invisible while retaining the vanilla fire flag.
    @Override protected void updatePotionVisibility(){
        super.updatePotionVisibility();
        setInvisible(true);
    }
    public int token(){return dataTracker.get(TOKEN);}
    public void bind(int token,float width,float height,DamageSink sink){
        if(token<1||token>GameplayCombatProtocol.MAX_ACTOR_TOKEN||!Float.isFinite(width)||!Float.isFinite(height)||width<=0||width>4||height<=0||height>8)throw new IllegalArgumentException("Invalid host actor shape");
        if(token()!=0&&token()!=token)throw new IllegalStateException("Actor identity changed");
        dataTracker.set(TOKEN,token);dataTracker.set(WIDTH,width);dataTracker.set(HEIGHT,height);calculateDimensions();this.sink=sink;
    }
    @Override public void onTrackedDataSet(TrackedData<?> field){super.onTrackedDataSet(field);if(field.equals(WIDTH)||field.equals(HEIGHT))calculateDimensions();}
    @Override protected EntityDimensions getBaseDimensions(EntityPose pose){return EntityDimensions.changing(dataTracker.get(WIDTH),dataTracker.get(HEIGHT));}
    @Override public boolean damage(DamageSource source,float amount){
        var server=getServer();
        if(server==null||!server.isOnThread()||getWorld().isClient||sink==null)return false;
        if(measurement!=null){
            if(measurement.entered||measurement.source!=source||measurement.amount!=amount)return false;
            measurement.entered=true;
            return super.damage(source,amount);
        }
        if(source==getDamageSources().onFire()){
            var clock=burnTick;burnTick=null;
            int remaining=getFireTicks();
            if(clock==null||clock!=ignition||!clock.current(remaining)||remaining%20!=0||amount!=1f||
                    harming!=null||flame!=null||spinSource!=null||!(sink instanceof GameplayCombat combat))return false;
            var sample=new Measurement(source,amount);sample.entered=true;measurement=sample;
            boolean accepted;
            try{accepted=super.damage(source,amount);}finally{measurement=null;}
            if(accepted&&clock==ignition&&clock.due(remaining)&&sample.applied>0&&sample.applied<=1)
                combat.recordBurn(this,clock.source(),remaining,sample.applied);
            return accepted;
        }
        if(harming!=null){
            if(!Float.isFinite(amount)||amount<=0||amount>1000)return false;
            if(harming.updating())return harming.authorizeMagic(source)&&super.damage(source,amount);
            if(!harming.authorizePhysical(source))return false;
        }
        if(!Float.isFinite(amount)||amount<=0||amount>1000||!sink.accepts(this,source,amount)){sink.attempted(this,source,false);return false;}
        boolean accepted=super.damage(source,amount);
        if(flame!=null&&source.getSource()==flame.arrow)flame.accepted=accepted;
        if(harming!=null)harming.accepted(accepted);
        sink.attempted(this,source,accepted);return accepted;
    }
    @Override protected void applyDamage(DamageSource source,float amount){
        // 1.21.1 applies armour/effects/absorption inside super.applyDamage.
        // Read its real health delta, then restore this unsaved adapter before
        // the outer vanilla damage() checks death. Host death owns removal.
        float before=getHealth();super.applyDamage(source,amount);float applied=before-getHealth();setHealth(before);
        if(applied>0&&sink!=null){
            if(measurement!=null){
                if(measurement.entered&&measurement.source==source&&measurement.applied==0)measurement.applied=applied;
            }else if(harming!=null)harming.record(source,applied);
            else sink.applied(this,source,applied);
        }
    }
    @Override public void tick(){
        // runtime/evidence/latency-20261229/{Entity,LivingEntity}.txt:
        // Entity.baseTick checks water at 111, emits onFire at 178..204
        // and decrements at 215. LivingEntity handles wetness and immunity.
        var active=ignition;
        if(active==null)baseTick();
        else if(!active.current(getFireTicks())||!(sink instanceof GameplayCombat combat)||!combat.ownsBurn(this,igniter)){
            clearIgnition();baseTick();
        }else{
            burnTick=active;
            try{baseTick();}finally{burnTick=null;}
            if(active==ignition&&!active.observed(getFireTicks()))clearIgnition();
        }
        setVelocity(Vec3d.ZERO);
    }
    @Override public void updateTrackedPositionAndAngles(double x,double y,double z,float yaw,float pitch,int steps){refreshPositionAndAngles(x,y,z,yaw,pitch);}
    @Override public void takeKnockback(double strength,double x,double z){/* The native actor owns physical movement. */}
    @Override public boolean isPushable(){return false;}
    @Override public boolean collidesWith(Entity other){return false;}
    @Override public boolean isAttackable(){return true;}
    // PotionEntity.applySplashPotion checks this at byte 79. Local
    // status effects must never alter a projected KCD actor.
    @Override public boolean isAffectedBySplashPotions(){return false;}
    @Override public boolean canHit(){return isAlive();}
    @Override public Iterable<ItemStack> getArmorItems(){return List.of();}
    @Override public ItemStack getEquippedStack(EquipmentSlot slot){return ItemStack.EMPTY;}
    @Override public void equipStack(EquipmentSlot slot,ItemStack stack){}
    @Override public Arm getMainArm(){return Arm.RIGHT;}
}

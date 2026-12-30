package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.*;
import dev.minecome.terrain.GameplayMovement;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ChargedProjectilesComponent;
import net.minecraft.entity.projectile.ArrowEntity;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.TridentEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.CrossbowItem;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.math.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** Connected acceptance: a real native camera ray, vanilla melee/ranged input and
 * native health/ACK, then ordinary inventory and walking input. This fixture
 * never writes a camera/host snapshot, health, position, inventory or NPC.
 * Its external native helper owns the isolated test targets and removes them afterward.
 */
public final class GameplayNativeCombatFixture implements AutoCloseable {
    private record State(long at,int tick,UUID player,Vec3d position,Vec3d velocity,String mode,String held,int damage,int arrows,boolean using,int useTicks,boolean charged,Stock stock,String offhand,int offDamage,boolean offCharged,boolean usingOffhand,int loadedRounds,int pullTicks,JsonElement components,SpinState spin,SwordState sword,int ignitionLevel){}
    private record SpinState(boolean wet,boolean grounded,boolean spinning,int level,int count){}
    private record SwordState(int level,boolean ready){}
    private record Stock(int count,int slot,int loyalty,JsonElement identity,boolean inWorld,int departures,boolean swordIntact){}
    private record Throw(UUID id,UUID owner,double speed,boolean critical,JsonElement identity){}
    private record Bolt(UUID id,int tick,Vec3d origin,Vec3d velocity,boolean collectible,int pierceLevel){}
    private record RocketShot(UUID id,UUID owner,int tick,double speed){}
    private record Frame(String stage,HudReadback.Completed frame){}
    private final boolean projectileCheck=Boolean.getBoolean("minecome.gameplayProjectileCheck");
    private final boolean crossbowCheck=Boolean.getBoolean("minecome.gameplayCrossbowCheck");
    private final boolean piercingCheck=Boolean.getBoolean("minecome.gameplayPiercingCheck");
    private final String sweepMode=System.getProperty("minecome.gameplaySweepCheck","");
    private final boolean sweepCheck=!sweepMode.isEmpty();
    private final boolean aspectCheck=sweepMode.equals("fire");
    private final boolean flameCheck=Boolean.getBoolean("minecome.gameplayFlameCheck");
    private final boolean flameHarming=flameCheck&&Boolean.getBoolean("minecome.gameplayFlameHarming");
    private final JsonObject burnProof=new JsonObject();
    private List<GameplayCombatProtocol.Actor> burnVictims=List.of();
    private int burnStarted;
    private List<GameplayCombatProtocol.Actor> sweepPair=List.of();
    private double sweepDistance;
    private JsonArray sweepTargets=new JsonArray();
    private final boolean usesCrossbow=crossbowCheck||piercingCheck;
    private List<AlignedTarget> piercingPair=List.of();
    private JsonArray piercingTargets=new JsonArray();
    private final boolean tridentCheck=Boolean.getBoolean("minecome.gameplayTridentCheck");
    private final boolean riptideCheck=Boolean.getBoolean("minecome.gameplayRiptideCheck");
    private final boolean harmingAmmo=projectileCheck&&!tridentCheck&&!crossbowCheck&&(!flameCheck||flameHarming);
    private final JsonObject spin=new JsonObject();
    private Vec3d spinStart,spinView;
    private double cameraTravel,bodyTravel;
    private int releasedTick;
    private final String weapon=tridentCheck||riptideCheck?"trident":usesCrossbow?"crossbow":projectileCheck?"bow":"diamond_sword";
    private final List<Throw> throwsSeen=new CopyOnWriteArrayList<>();
    private int departures; // integrated server thread only
    private boolean returnVerified;
    private boolean crossbowLoadVerified,crossbowSecondClickVerified;
    private final List<String> CAPTURES=aspectCheck?List.of("before","hit","fire","inventory","walking","after"):
        flameCheck?List.of("before","hit","fire","scenery","inventory","walking","after"):
        riptideCheck?List.of("before","charging","hit","inventory","walking","after"):
        piercingCheck?List.of("before","loaded","hit","inventory","walking","after"):
        crossbowCheck?List.of("before","hit","burst","scenery","volley","inventory","walking","after"):
        projectileCheck?List.of("before","hit","scenery","inventory","walking","after"):List.of("before","hit","inventory","walking","after");
    private boolean sceneryVerified;private JsonObject sceneryProof;
    private final GameplayCombat combat;private final GameplayBlocks blocks;private final GameplayMovement movement;private final GameplayWorld save;
    private final Path directory;private final Consumer<JsonObject> completed;private final long created=System.nanoTime();
    private final AtomicReference<State> observed=new AtomicReference<>();private final AtomicReference<String> failure=new AtomicReference<>();private final AtomicBoolean observing=new AtomicBoolean();
    private final ArrayBlockingQueue<Frame> queue=new ArrayBlockingQueue<>(6);private final Map<String,JsonObject> images=new ConcurrentHashMap<>();private final Set<String> queued=new HashSet<>();
    private final List<String> commands=new ArrayList<>();private final JsonArray points=new JsonArray();
    private MinecraftServer server;private Object world,player;private UUID playerId;private HudVanillaUiAdapter ui;private GameplayAimReader.RenderSample sample;
    private long began,stageAt,sequence,compositionDwellAt,compositionWindowStartUtc,compositionWindowEndUtc;private int stage,ticks,readyTick=-1,held;private volatile boolean closed,finished;
    private int targetToken;private double beforeHealth,afterHealth,maximum,actualDamage,walkDistance,inventoryNativeHorizontalDrift;private Vec3d inventoryStart,inventoryEyeStart,walkStart,eyeStart;
    private boolean nativeHitVerified,durabilityVerified,inventoryVerified,walkVerified,renderVerified;private JsonObject initialCombat;
    private static final long REACTION_HOLD_MS=1200;
    private JsonObject reactionWindow;
    private long reactionStarted;
    private boolean hitPointRecorded;
    private boolean airSwingStarted,airSwingAnimated,drawAttackSuppressed;
    private HudReadback.Completed tridentFallback,volleyFrame;
    private boolean tridentOutside;
    private long lastLandingProbe,settledUtc;
    private int impactTick=-1,landingTicks;
    private int landingFrames,visibleLandings;
    private final GameplayArrowRest rest=projectileCheck&&!tridentCheck&&!crossbowCheck&&!flameCheck?
            new GameplayArrowRest():null;
    void observeArrow(MinecraftClient client,GameplayWorldRenderer.View view,
                      List<GameplayProjectileRenderer.Projectile> shots,float delta){
        if(rest!=null&&stage==24&&settledUtc>0)rest.draw(client,view,shots.size()==1?shots.getFirst():null,delta);
    }
    void attachArrow(JsonObject meta){if(rest!=null&&stage==24&&settledUtc>0)rest.attach(meta);}
    private boolean offhandDrinkUsing,offhandDrinkVerified;
    private boolean offhandShotVerified;
    private final List<Bolt> bolts=new CopyOnWriteArrayList<>();
    private long volleyFired,volleyElapsed;
    private boolean volleyVerified;
    private volatile RocketShot rocketShot;
    private static final int ROCKET_FIXTURE=2;
    private List<AlignedTarget> rocketPair=List.of();
    private JsonArray rocketTargets=new JsonArray();
    private JsonObject rocketContact;
    private long burstStarted;

    public GameplayNativeCombatFixture(GameplayCombat combat,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(Boolean.getBoolean("minecome.gameplayStandalone")||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||!Boolean.getBoolean("minecome.gameplayCombat")||!Boolean.getBoolean("minecome.gameplayCombatCheck"))throw new IllegalArgumentException("Explicit connected combat check required");
        if(piercingCheck&&(!projectileCheck||tridentCheck||riptideCheck||crossbowCheck||
                Boolean.getBoolean("minecome.gameplayScriptedWorld")||System.getProperty("minecome.playLaunch")!=null))
            throw new IllegalArgumentException("Piercing requires a separate connected projectile check");
        if(tridentCheck&&(!projectileCheck||crossbowCheck||Boolean.getBoolean("minecome.gameplayTridentFixture")))
            throw new IllegalArgumentException("Connected tridents require the native projectile check alone");
        if(riptideCheck&&(projectileCheck||tridentCheck||crossbowCheck||!Boolean.getBoolean("minecome.gameplayExplore")||
                Boolean.getBoolean("minecome.gameplayTridentFixture")||Boolean.getBoolean("minecome.gameplayScriptedWorld")||
                System.getProperty("minecome.playLaunch")!=null))
            throw new IllegalArgumentException("Riptide requires a separate connected Explore combat check");
        this.combat=combat;this.blocks=blocks;this.movement=movement;this.save=save;this.directory=directory.toRealPath();this.completed=completed;
        save.verifyOwnership();if(!save.newlyCreated()||Files.exists(this.directory.resolve("gameplay-native-combat-fixture.json")))throw new IOException("Native combat check requires fresh owned save and output");
        var writer=new Thread(this::writeLoop,"MineComeNativeCombatImages");writer.setDaemon(true);writer.start();
    }
    public void tick(MinecraftClient c,boolean armed,GameplayAimReader.RenderSample nativeSample){if(closed||finished)return;try{
        if(failure.get()!=null)throw new IllegalStateException(failure.get());long now=System.nanoTime();
        if(began==0){
            if(now-created>90_000_000_000L)throw new IllegalStateException("Native combat never armed");
            if(!armed||!movement.ready()||!blocks.ready()||!combat.ready()||nativeSample==null||!nativeSample.fresh()||nativeSample.schema()!=3||nativeSample.perspective()!=0)return;
            sample=nativeSample;begin(c);send(c,"gamemode survival");
            send(c,"item replace entity @s hotbar.0 with minecraft:"+weapon+
                    (aspectCheck?"[minecraft:enchantments={levels:{\"minecraft:fire_aspect\":2}}]":
                    flameCheck?"[minecraft:enchantments={levels:{\"minecraft:flame\":1}}]":
                    sweepMode.equals("edge")?"[minecraft:enchantments={levels:{\"minecraft:sweeping_edge\":3}}]":
                    riptideCheck?"[minecraft:enchantments={levels:{\"minecraft:riptide\":3}}]":
                    piercingCheck?"[minecraft:enchantments={levels:{\"minecraft:piercing\":1}}]":
                    tridentCheck?"[minecraft:enchantments={levels:{\"minecraft:loyalty\":3}}]":""));
            if(riptideCheck)send(c,"weather rain 60");
            if(projectileCheck&&!tridentCheck)send(c,"item replace entity @s hotbar.1 with "+
                    (harmingAmmo?"minecraft:tipped_arrow[minecraft:potion_contents={potion:\"minecraft:strong_harming\"}] 4":"minecraft:arrow 4"));
            if(tridentCheck)send(c,"item replace entity @s hotbar.1 with minecraft:iron_sword");
            key(c,'1');next(1,now);return;
        }
        owner(c);if(!armed)throw new IllegalStateException("Native combat input authority lost");
        if(now-began>45_000_000_000L||now-stageAt>15_000_000_000L)throw new IllegalStateException("Native combat deadline stage="+stage+" state="+combat.evidence(c));
        sample=nativeSample;
        if(sample==null||!sample.fresh()||sample.schema()!=3||sample.perspective()!=0){release(c);return;}
        observe();var s=observed.get();if(s==null||now<s.at()||now-s.at()>500_000_000L)return;ticks++;
        if(walkStart!=null&&c.player.getPos().subtract(walkStart).horizontalLength()>1)throw new IllegalStateException("Native combat walk exceeded one metre");
        switch(stage){
            case 1->{
                if(!s.mode().equals("survival")||!s.held().equals("minecraft:"+weapon)||s.damage()!=0||!combat.ready())return;
                if(riptideCheck){prepareSpin(c,s,now);return;}
                if(tridentCheck?!holdingTrident(c,s,0):!c.player.getMainHandStack().isOf(projectileCheck?(usesCrossbow?Items.CROSSBOW:Items.BOW):Items.DIAMOND_SWORD))return;
                if(readyTick<0){readyTick=s.tick();return;}if(s.tick()-readyTick<25)return;
                if(!piercingCheck&&combat.aimedTargetDistance(c,sample.aim())<0)return;
                if((flameCheck||aspectCheck)&&(s.ignitionLevel()!=(flameCheck?1:2)||
                        ignitionLevel(c.player.getMainHandStack())!=s.ignitionLevel()))return;
                if(piercingCheck){
                    if(s.arrows()!=4||!mainWeapon(c,s,0)||!alignPair(c))return;
                }else if(sweepCheck){
                    if(!prepareSweep(c,s))return;
                }else{
                    var actors=combat.knownActors();if(actors.size()!=1||actors.get(0).token()!=1)throw new IllegalStateException("Native combat fixture target is not isolated token1");
                    var target=aimedActor(c);if(target==null)return;targetToken=target.token();beforeHealth=target.health();maximum=target.maxHealth();
                    if(beforeHealth<=maximum*(flameHarming?.80:harmingAmmo?.60:tridentCheck?.40:.35))throw new IllegalStateException("Fixture NPC cannot survive the test hit");
                }
                if(!images.containsKey("before"))return;initialCombat=combat.evidence(c);point("before",c,s);
                if(projectileCheck){bowPress(c);next(20,now);return;}
                if(!combat.event(c,event(7,0)))throw new IllegalStateException("Native ray did not consume actor attack");combat.event(c,event(8,0));next(2,now);
            }
            case 50->chargeSpin(c,s,now);
            case 51->verifySpin(c,s,now);
            case 2->{
                var proof=combat.evidence(c);
                if(proof.get("attacks_dispatched").getAsLong()==1&&proof.get("outgoing_hits").getAsLong()==0&&!proof.get("pending").getAsBoolean()&&
                        (proof.get("server_rejected").getAsLong()>0||proof.get("rejected").getAsLong()>0))
                    throw new IllegalStateException("Native combat primary attack was rejected: "+(proof.has("last_rejection")?proof.get("last_rejection"):proof));
                if(proof.get("outgoing_hits").getAsLong()!=1||proof.get("hit_ack").getAsLong()!=1||proof.get("pending").getAsBoolean()||s.damage()!=1)return;
                var target=actor(targetToken);if(target==null||target.health()>=beforeHealth)return;afterHealth=target.health();actualDamage=proof.get("server_applied_damage").getAsDouble();
                if(Math.abs(actualDamage-7)>.01||Math.abs((beforeHealth-afterHealth)/maximum-actualDamage/20)>.02)throw new IllegalStateException("Native NPC health differs from vanilla sword damage: before="+beforeHealth+", after="+afterHealth+", max="+maximum+", MC="+actualDamage);
                if(sweepCheck&&!verifySweep(proof))return;
                nativeHitVerified=durabilityVerified=true;
                if(!hitObservationComplete(c,s))return;
                if(aspectCheck)waitForFire(s,now);else openInventory(c,now);
            }
            case 3->{
                if(!(c.currentScreen instanceof InventoryScreen))return;if(ticks==2)movementKey(c,'W',true);if(ticks==8)release(c);
                if(c.player.getPos().distanceTo(inventoryStart)>.03||s.position().distanceTo(inventoryStart)>.05)throw new IllegalStateException("Native combat inventory allowed movement");
                // Native idle animation can bob vertically; horizontal travel
                // must remain well below the smallest accepted walking step.
                inventoryNativeHorizontalDrift=Math.max(inventoryNativeHorizontalDrift,sample.aim().origin().subtract(inventoryEyeStart).horizontalLength());
                if(inventoryNativeHorizontalDrift>.08)throw new IllegalStateException("Native camera moved horizontally in inventory: "+inventoryNativeHorizontalDrift);
                if(ticks>=12&&images.containsKey("inventory")){release(c);inventoryVerified=true;point("inventory",c,s);key(c,'E');next(4,now);}
            }
            case 20->{
                if(!s.using())return;
                if(!tridentCheck&&!drawAttackSuppressed){
                    if(!c.player.isUsingItem()||(!piercingCheck&&combat.aimedTargetDistance(c,sample.aim())<0))return;
                    var hand=c.player.getActiveHand();
                    var held=c.player.getActiveItem();
                    if(!combat.event(c,event(7,0))||!combat.event(c,event(8,0))||
                            !c.player.isUsingItem()||c.player.getActiveHand()!=hand||
                            c.player.getActiveItem()!=held||combat.evidence(c).get("attacks_dispatched").getAsLong()!=0)
                        throw new IllegalStateException("Primary press interrupted draw or sent a melee attack");
                    drawAttackSuppressed=true;
                }
                // A partial bow draw leaves enough room for Harming II to
                // improve the hit. Keep the charged crossbow/throw timings.
                if(s.useTicks()<(tridentCheck?12:usesCrossbow?25:8))return;
                if(!usesCrossbow)GameplayProjectiles.measureRelease(c,1);
                blocks.event(c,event(8,1));next(usesCrossbow?25:21,now);
            }
            case 25->{
                if(s.using()||!s.charged()||!CrossbowItem.isCharged(c.player.getMainHandStack())||s.arrows()!=3||s.damage()!=0)return;
                var proof=combat.evidence(c).getAsJsonObject("projectiles");
                if(proof.get("traces").getAsLong()!=0||proof.get("impacts").getAsLong()!=0)throw new IllegalStateException("Crossbow loading fired before its second click");
                crossbowLoadVerified=true;
                if(piercingCheck&&(!images.containsKey("loaded")||s.loadedRounds()!=1||
                        !bolts.isEmpty()||!alignPair(c)||!GameplaySession.freshBlockInput(c,blocks)))return;
                point("crossbow_loaded",c,s);crossbowFire(c,1);next(21,now);
            }
            case 21->{
                var proof=combat.evidence(c).getAsJsonObject("projectiles");
                if(piercingCheck){verifyPiercing(c,s,now,proof);return;}
                if(proof.get("impacts").getAsLong()!=1||proof.get("pending").getAsBoolean())return;
                if(tridentCheck?!returned(c,s,proof,1):s.damage()!=1||s.arrows()!=3)return;
                var target=actor(targetToken);if(target==null||target.health()>=beforeHealth)return;
                afterHealth=target.health();actualDamage=proof.get("damage").getAsDouble();
                if(actualDamage<=0||actualDamage>20||Math.abs((beforeHealth-afterHealth)/maximum-actualDamage/20)>.02)throw new IllegalStateException("Native NPC health differs from vanilla projectile damage");
                if(harmingAmmo&&(proof.get("harming_hits").getAsInt()!=1||proof.get("harming_increases").getAsInt()!=1||
                        Math.abs(actualDamage-12)>.01))
                    throw new IllegalStateException("Missing vanilla Harming II bow impact");
                nativeHitVerified=durabilityVerified=true;
                if(crossbowCheck){if(s.charged())throw new IllegalStateException("Fired crossbow retained charged ammunition");crossbowSecondClickVerified=true;}
                if(!hitObservationComplete(c,s))return;
                if(flameCheck){waitForFire(s,now);return;}
                // An injured NPC can move away. The host acknowledges its
                // cleanup before creating the next independently owned actor.
                removeTarget("projectile",targetToken,crossbowCheck?37:22,now);
            }
            case 61->verifyFire(c,s,now);
            case 60->{
                if(removed("projectile",1)&&combat.knownActors().isEmpty())openInventory(c,now);
            }
            case 37->{
                if(!removed("projectile",targetToken))return;
                if(!readyBurstTargets(c))return;
                send(c,"item replace entity @s hotbar.3 with minecraft:crossbow");
                send(c,"item replace entity @s weapon.offhand with minecraft:firework_rocket[fireworks={flight_duration:1,explosions:[{shape:\"small_ball\",colors:[I;16724016]}]}]");
                key(c,'4');next(42,now);
            }
            case 42->{
                var ammo=c.player.getOffHandStack();
                if(!rocketRangeReady(c,s)||!s.offhand().equals("minecraft:firework_rocket")||
                        ammo.getCount()!=1||GameplayCrossbowRockets.stars(ammo)!=1||
                        !delayAfter(s,5)||!GameplaySession.freshBlockInput(c,blocks))return;
                bowPress(c);next(38,now);
            }
            case 38->{
                if(!s.using()||s.useTicks()<25)return;
                blocks.event(c,event(8,1));next(39,now);
            }
            case 39->{
                if(s.using()||!s.charged()||s.loadedRounds()!=1||!s.offhand().equals("minecraft:air")||
                        !c.player.getOffHandStack().isEmpty()||!rocketRangeReady(c,s))return;
                var rounds=c.player.getMainHandStack().getOrDefault(DataComponentTypes.CHARGED_PROJECTILES,
                        ChargedProjectilesComponent.DEFAULT).getProjectiles();
                if(rounds.size()!=1||GameplayCrossbowRockets.stars(rounds.getFirst())!=1||rocketShot!=null)
                    throw new IllegalStateException("Crossbow selected an arrow or fired during rocket loading");
                if(!GameplaySession.freshBlockInput(c,blocks))return;
                point("rocket_loaded",c,s);crossbowFire(c,1);next(40,now);
            }
            case 40->{
                var proof=combat.evidence(c);
                var blast=proof.getAsJsonObject("blasts");
                var missiles=proof.getAsJsonObject("projectiles");
                if(blast.get("empty_completed").getAsInt()!=0)
                    throw new IllegalStateException("Firework did not reach an exposed actor: "+missiles.get("last_reply"));
                if(blast.get("rejected").getAsInt()!=0||missiles.get("rejected").getAsInt()!=0)
                    throw new IllegalStateException("Native rocket was rejected: "+blast);
                if(rocketShot==null||blast.get("committed").getAsInt()!=1||blast.get("pending").getAsBoolean()||
                        !mainWeapon(c,s,3)||!images.containsKey("burst"))return;
                if(s.arrows()!=3||bolts.size()!=1||missiles.get("rocket_actor_contacts").getAsInt()!=1||
                        missiles.get("impacts").getAsInt()!=1||blast.get("rocket_bursts").getAsInt()!=1)
                    throw new IllegalStateException("Unexpected firework contact, number of hits or ammunition");
                if(!verifyBurstTargets(blast.getAsJsonArray("receipts")))return;
                rocketContact=missiles.getAsJsonObject("last_reply").deepCopy();
                if(rocketContact.get("actor_token").getAsInt()!=rocketPair.getFirst().actor().token())
                    throw new IllegalStateException("Rocket bypassed the front actor");
                point("rocket_hit",c,s);
                key(c,'1');next(41,now);
            }
            case 41->{
                if(!mainWeapon(c,s,1)||s.arrows()!=3||c.player.getInventory().selectedSlot!=0||!delayAfter(s,2))return;
                removeTarget("rocket",ROCKET_FIXTURE,22,now);
            }
            case 22->{
                if(!removed(crossbowCheck?"rocket":"projectile",crossbowCheck?ROCKET_FIXTURE:targetToken))return;
                if(!combat.knownActors().isEmpty()||!delayAfter(s,4))return;
                if(!tridentCheck&&!crossbowCheck){
                    // The isolated actor is gone. A single attack in clear air
                    // must animate the bow hand without shooting or mining.
                    if(!combat.ready()||!sample.aim().obstructionKnown()||sample.aim().obstructionDistance()>=0||
                            c.player.handSwinging||c.player.isUsingItem()||!GameplaySession.freshBlockInput(c,blocks))return;
                    blocks.tick(c,true);
                    var attack=event(7,0);
                    if(combat.event(c,attack))throw new IllegalStateException("Empty attack acquired an NPC");
                    blocks.event(c,attack,combat);
                    var release=event(8,0);
                    if(!combat.event(c,release))blocks.event(c,release,combat);
                    airSwingStarted=c.player.handSwinging&&c.player.preferredHand==Hand.MAIN_HAND;
                    if(!airSwingStarted||blocks.evidence(c).get("air_swings").getAsLong()!=1)
                        throw new IllegalStateException("Missing air attack: "+blocks.evidence(c).get("last_result"));
                    next(27,now);return;
                }
                if(tridentCheck){
                    if(!holdingTrident(c,s,1)||!readyToSwap(c))return;
                    GameplaySession.itemAction(c,'F');next(52,now);
                }
                else swapForScenery(c,s,now);
            }
            case 27->{
                if(c.player.handSwinging){
                    if(c.player.preferredHand==Hand.MAIN_HAND&&c.player.handSwingProgress>0)airSwingAnimated=true;
                    return;
                }
                if(!airSwingAnimated||s.damage()!=1||s.arrows()!=3||s.using()||
                        blocks.evidence(c).get("air_swings").getAsLong()!=1)
                    throw new IllegalStateException("Miss animation or bow state differs");
                swapForScenery(c,s,now);
            }
            case 52->{
                if(!s.held().equals("minecraft:air")||!s.offhand().equals("minecraft:trident")||
                        !c.player.getMainHandStack().isEmpty()||!c.player.getOffHandStack().isOf(Items.TRIDENT))return;
                key(c,'2');next(35,now);
            }
            case 35->{
                if(s.using()||!readyToSwap(c))return;
                if(tridentCheck?!loyaltyBesideSword(c,s,false):!offhandWeapon(c,s,1)||s.arrows()!=3)return;
                if(!delayAfter(s,3))return;
                GameplaySession.worldButton(c,event(7,1));
                if(!c.player.isUsingItem()||c.player.getActiveHand()!=Hand.OFF_HAND)
                    throw new IllegalStateException("Offhand draw failed after F: "+blocks.evidence(c).get("ranged_use"));
                next(23,now);
            }
            case 23->{
                if(!s.using()||s.useTicks()<(tridentCheck?12:crossbowCheck?25:3))return;
                if(!s.usingOffhand()||!c.player.isUsingItem()||c.player.getActiveHand()!=Hand.OFF_HAND||
                        (tridentCheck?!loyaltyBesideSword(c,s,false):!offhandWeapon(c,s,1)))
                    throw new IllegalStateException("Scenery shot lost its offhand owner during draw");
                if(!crossbowCheck)GameplayProjectiles.measureRelease(c,1);
                GameplaySession.worldButton(c,event(8,1));
                next(crossbowCheck?26:24,now);
            }
            case 26->{
                if(s.using()||!s.offCharged()||!CrossbowItem.isCharged(c.player.getOffHandStack())||s.arrows()!=2||!offhandWeapon(c,s,1))return;
                var proof=combat.evidence(c).getAsJsonObject("projectiles");
                if(proof.get("impacts").getAsLong()!=1||proof.get("scenery_hits").getAsLong()!=0)throw new IllegalStateException("Second crossbow load changed projectile contacts");
                point("crossbow_scenery_loaded",c,s);
                GameplayProjectiles.measureRelease(c,1);
                GameplaySession.worldButton(c,event(7,1));GameplaySession.worldButton(c,event(8,1));next(24,now);
            }
            case 24->{
                var proof=combat.evidence(c).getAsJsonObject("projectiles");
                if(proof.get("scenery_hits").getAsLong()!=1||proof.get("pending").getAsBoolean())return;
                if(tridentCheck&&!offhandShotVerified){
                    if(!loyaltyBesideSword(c,s,true))return;
                    offhandShotVerified=true;key(c,'1');return;
                }
                if(tridentCheck?!returned(c,s,proof,2):!offhandWeapon(c,s,2)||s.offCharged()||s.arrows()!=2)return;
                if(proof.get("impacts").getAsLong()!=1)throw new IllegalStateException("Scenery shot changed native NPC damage");
                returnVerified=tridentCheck;
                if(tridentCheck&&tridentFallback!=null&&!queued.contains("scenery")){
                    queueImage("scenery",tridentFallback);
                    tridentFallback=null;
                }
                if(!sceneryVerified){
                    sceneryVerified=true;sceneryProof=proof.deepCopy();impactTick=s.tick();
                }
                // The last observed server tick can predate the collision by
                // one poll. Require a fresh observation before counting ticks.
                if(!tridentCheck&&settledUtc==0&&s.tick()-impactTick>=10){
                    landingTicks=s.tick()-impactTick;
                    settledUtc=System.currentTimeMillis();
                }
                if(!images.containsKey("scenery"))return;
                if(!tridentCheck&&!readyToSwap(c))return;
                point("scenery",c,s);
                if(tridentCheck){openInventory(c,now);return;}
                GameplaySession.itemAction(c,'F');next(36,now);
            }
            case 36->{
                if(!mainWeapon(c,s,2)||s.arrows()!=2||!delayAfter(s,3))return;
                var uses=blocks.evidence(c).getAsJsonObject("ranged_use");
                if(uses.get("offhand_starts").getAsInt()!=1||uses.get("offhand_fires").getAsInt()!=(crossbowCheck?1:0))
                    throw new IllegalStateException("F did not route one shot through the offhand");
                point("weapon_returned",c,s);
                offhandShotVerified=true;
                if(crossbowCheck){
                    // Once both missiles are accounted for, use the actual
                    // second hand with a passive weapon in the main hand.
                    send(c,"item replace entity @s hotbar.2 with minecraft:wooden_sword");
                    send(c,"item replace entity @s weapon.offhand with minecraft:potion[potion_contents={potion:\"minecraft:healing\"}]");
                    key(c,'3');next(28,now);return;
                }
                openInventory(c,now);
            }
            case 28->{
                if(!s.held().equals("minecraft:wooden_sword")||!s.offhand().equals("minecraft:potion")||
                        !c.player.getMainHandStack().isOf(Items.WOODEN_SWORD)||!c.player.getOffHandStack().isOf(Items.POTION))return;
                blocks.tick(c,true);
                GameplaySession.worldButton(c,event(7,1));
                if(!c.player.isUsingItem()||c.player.getActiveHand()!=Hand.OFF_HAND)
                    throw new IllegalStateException("Connected offhand drink did not start");
                next(29,now);
            }
            case 29->{
                if(s.using()&&s.useTicks()>=3&&c.player.isUsingItem()&&c.player.getActiveHand()==Hand.OFF_HAND)
                    offhandDrinkUsing=true;
                if(s.using()||!s.offhand().equals("minecraft:glass_bottle")||!c.player.getOffHandStack().isOf(Items.GLASS_BOTTLE))return;
                GameplaySession.worldButton(c,event(8,1));
                if(!offhandDrinkUsing||!s.held().equals("minecraft:wooden_sword")||s.damage()!=0||s.arrows()!=2||
                        !c.player.getMainHandStack().isOf(Items.WOODEN_SWORD)||c.player.getMainHandStack().getDamage()!=0)
                    throw new IllegalStateException("Drink did not preserve the selected sword and ammunition");
                offhandDrinkVerified=true;key(c,'1');next(30,now);
            }
            case 30->{
                if(!s.held().equals("minecraft:crossbow")||!c.player.getMainHandStack().isOf(Items.CROSSBOW))return;
                if(s.damage()!=2||s.arrows()!=2||s.charged()||!s.offhand().equals("minecraft:glass_bottle"))
                    throw new IllegalStateException("Weapon changed while drinking");
                if(!combat.knownActors().isEmpty()||bolts.size()!=2)throw new IllegalStateException("Scenery range was not isolated");
                // Reload with the two remaining arrows and no fixture writes to the
                // projectile entities. Vanilla consumes one and creates three.
                send(c,"item replace entity @s hotbar.0 with minecraft:crossbow[minecraft:enchantments={levels:{\"minecraft:quick_charge\":3,\"minecraft:multishot\":1}}]");
                next(31,now);
            }
            case 31->{
                var held=c.player.getMainHandStack();
                if(!held.isOf(Items.CROSSBOW)||s.damage()!=0||s.arrows()!=2||s.charged()||s.pullTicks()!=10||
                        CrossbowItem.getPullTime(held,c.player)!=10||!held.getEnchantments().getEnchantmentEntries().stream()
                        .anyMatch(e->e.getKey().matchesKey(Enchantments.MULTISHOT)&&e.getIntValue()==1)||
                        !s.components().equals(GameplayRangedUse.componentIdentity(held,c.world.getRegistryManager()))){
                    readyTick=-1;return;
                }
                if(readyTick<0){readyTick=s.tick();return;}
                if(s.tick()-readyTick<5||!GameplaySession.freshBlockInput(c,blocks))return;
                bowPress(c);next(32,now);
            }
            case 32->{
                if(!s.using()||s.useTicks()<10)return;
                if(s.pullTicks()!=10)throw new IllegalStateException("Quick Charge III changed during draw");
                blocks.event(c,event(8,1));next(33,now);
            }
            case 33->{
                var held=c.player.getMainHandStack();
                if(s.using()||!s.charged()||s.loadedRounds()!=3||!CrossbowItem.isCharged(held)||s.arrows()!=1||
                        !s.components().equals(GameplayRangedUse.componentIdentity(held,c.world.getRegistryManager())))return;
                if(s.damage()!=0||bolts.size()!=2||!combat.knownActors().isEmpty())
                    throw new IllegalStateException("Unexpected shot or actor before Multishot release");
                if(!GameplaySession.freshBlockInput(c,blocks))return;
                point("multishot_loaded",c,s);volleyFired=System.nanoTime();crossbowFire(c,3);next(34,now);
            }
            case 34->{
                var proof=combat.evidence(c).getAsJsonObject("projectiles");
                if(proof.get("impacts").getAsInt()!=1||proof.get("rejected").getAsInt()!=0)
                    throw new IllegalStateException("Unexpected contact during Multishot: "+proof.get("last_reply"));
                if(bolts.size()!=5||s.using()||s.charged()||s.loadedRounds()!=0||s.arrows()!=1||s.damage()!=3||
                        proof.get("scenery_hits").getAsInt()!=4||proof.get("pending").getAsBoolean())return;
                if(volleyElapsed==0)volleyElapsed=(System.nanoTime()-volleyFired)/1_000_000L;
                var volley=bolts.subList(2,5);
                if(volley.stream().map(Bolt::tick).distinct().count()!=1||volley.stream().filter(Bolt::collectible).count()!=1||
                        proof.get("peak_active").getAsInt()<3||!s.offhand().equals("minecraft:glass_bottle"))
                    throw new IllegalStateException("Wrong volley ownership, flight or retained offhand");
                // Encode the unpooled image only after timing the last hit.
                if(volleyFrame!=null){queueImage("volley",volleyFrame);volleyFrame=null;}
                if(!images.containsKey("volley"))return;
                volleyVerified=true;point("multishot_landed",c,s);openInventory(c,now);
            }
            case 4->{if(c.currentScreen==null&&ticks>=5&&s.velocity().horizontalLength()<.004){walkStart=c.player.getPos();eyeStart=sample.aim().origin();movementKey(c,'S',true);next(5,now);}}
            case 5->{if(ticks>=5||c.player.getPos().subtract(walkStart).horizontalLength()>=.25){release(c);next(6,now);}}
            case 6->{
                if(ticks<20||s.velocity().horizontalLength()>.004||c.player.getVelocity().horizontalLength()>.004||!images.containsKey("walking"))return;
                var delta=c.player.getPos().subtract(walkStart);var nativeDelta=sample.aim().origin().subtract(eyeStart);walkDistance=delta.horizontalLength();
                if(walkDistance<.15||walkDistance>1||c.player.getPos().distanceTo(s.position())>.05||nativeDelta.horizontalLength()<.1||delta.subtract(nativeDelta).horizontalLength()>.25)throw new IllegalStateException("Native combat walk/camera mismatch: "+delta+" / "+nativeDelta);
                walkVerified=true;
                // ReShade emits native composition counters every five seconds.
                // Keep the post-walk HUD visible across two complete samples;
                // the script requires both counters to advance in this window.
                if(compositionDwellAt==0){compositionDwellAt=now;compositionWindowStartUtc=System.currentTimeMillis();}
                if(now-compositionDwellAt<11_250_000_000L)return;
                if(compositionWindowEndUtc==0)compositionWindowEndUtc=System.currentTimeMillis();
                if(!images.containsKey("after"))return;point("after",c,s);renderVerified=images.keySet().containsAll(CAPTURES);finish(c,true,null);
            }
            default->throw new IllegalStateException("Unknown native combat stage");
        }
    }catch(Exception e){finish(c,false,e.toString());}}
    // Keep the ordinary single-target sword, bow and crossbow checks in first
    // person before inventory or NPC removal. The host can match its buffered
    // frames to this confirmation. Neither a timestamp nor the guest HUD proves
    // that a native reaction was visible. Fire and multi-target checks retain
    // their own timing, as do the separate trident and Riptide checks.
    private boolean hitObservationComplete(MinecraftClient c,State s)throws IOException{
        if(!sweepCheck&&!flameCheck&&!tridentCheck&&reactionWindow==null){
            reactionStarted=System.nanoTime();
            var marker=new JsonObject();
            marker.addProperty("schema",1);marker.addProperty("kind","minecome_native_combat_reaction_window_v1");
            marker.addProperty("confirmed_utc_ms",System.currentTimeMillis());
            marker.addProperty("world_id",save.id().toString());marker.addProperty("weapon",weapon);
            marker.addProperty("actor_token",targetToken);marker.addProperty("server_tick",s.tick());
            marker.addProperty("before",beforeHealth);marker.addProperty("after",afterHealth);
            marker.addProperty("hold_ms",REACTION_HOLD_MS);
            var temporary=directory.resolve("combat-reaction-window.json.tmp");
            Files.writeString(temporary,marker.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
            Files.move(temporary,directory.resolve("combat-reaction-window.json"),StandardCopyOption.ATOMIC_MOVE);
            reactionWindow=marker;
        }
        if(!images.containsKey("hit"))return false;
        if(!hitPointRecorded){point("hit",c,s);hitPointRecorded=true;}
        if(reactionWindow==null)return true;
        long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-reactionStarted);
        if(elapsed<REACTION_HOLD_MS)return false;
        reactionWindow.addProperty("end_utc_ms",System.currentTimeMillis());
        reactionWindow.addProperty("elapsed_ms",elapsed);
        return true;
    }
    private void waitForFire(State s,long now){
        burnStarted=s.tick();
        if(flameCheck){
            var victim=actor(targetToken);
            if(victim==null||victim.health()!=afterHealth)throw new IllegalStateException("Missing arrow victim");
            burnVictims=List.of(victim);
        }else{
            burnVictims=sweepPair.stream().map(a->actor(a.token())).toList();
        }
        next(61,now);
    }
    private void verifyFire(MinecraftClient c,State s,long now)throws IOException{
        // Observe a full additional second after the enchantment would expire.
        // No synthetic ticks, setters or second attack during this interval.
        var burns=combat.evidence(c).getAsJsonObject("burns");
        if(s.tick()-burnStarted<(flameCheck?120:180)||burns.get("pending").getAsBoolean())return;
        int count=flameCheck?4:7;
        if(!images.containsKey("fire"))throw new IllegalStateException("No depth-tested native fire image");
        if(s.damage()!=1||!s.mode().equals("survival")||s.ignitionLevel()!=(flameCheck?1:2)||
                burns.get("ticks").getAsInt()!=count*burnVictims.size()||burns.get("dropped").getAsInt()!=0||
                burns.get("ack").getAsLong()!=burns.get("packets").getAsLong())
            throw new IllegalStateException("Missing or duplicate measured fire damage: "+burns);
        var targets=new JsonArray();
        for(var start:burnVictims){
            var end=actor(start.token());
            if(end==null||!end.alive()||end.maxHealth()!=start.maxHealth()||
                    Math.abs((start.health()-end.health())/end.maxHealth()-count/20.)>.001)
                throw new IllegalStateException("Fire health differs at token "+start.token()+" after "+s.tick()+" ticks: "+end);
            var target=new JsonObject();
            target.addProperty("token",start.token());target.addProperty("before",start.health());
            target.addProperty("max",start.maxHealth());target.addProperty("after",end.health());
            targets.add(target);
        }
        burnProof.add("targets",targets);burnProof.addProperty("begin_tick",burnStarted);
        burnProof.addProperty("end_tick",s.tick());burnProof.addProperty("weapon_wear",s.damage());
        if(flameCheck)removeTarget("projectile",targetToken,22,now);
        else openInventory(c,now);
    }
    private int ignitionLevel(ItemStack stack){
        if(!flameCheck&&!aspectCheck)return 0;
        var entries=stack.getEnchantments().getEnchantmentEntries();
        if(entries.size()==1)for(var entry:entries)
            if(entry.getKey().matchesKey(flameCheck?Enchantments.FLAME:Enchantments.FIRE_ASPECT))
                return entry.getIntValue();
        return -1;
    }
    private int swordLevel(ItemStack stack){
        if(!stack.isOf(Items.DIAMOND_SWORD))return -1;
        var enchants=stack.getEnchantments().getEnchantmentEntries();
        if(aspectCheck)return ignitionLevel(stack)==2?0:-1;
        if(enchants.isEmpty())return 0;
        if(enchants.size()==1)for(var entry:enchants)
            if(entry.getKey().matchesKey(Enchantments.SWEEPING_EDGE))return entry.getIntValue();
        return -1;
    }
    private boolean prepareSweep(MinecraftClient c,State s){
        int level=sweepMode.equals("edge")?3:0;
        if(s.sword().level()!=level||swordLevel(c.player.getMainHandStack())!=level||
                !s.sword().ready()||!c.player.isOnGround()||s.position().distanceTo(c.player.getPos())>.05)return false;
        var target=aimedActor(c);
        if(target==null||combat.knownActors().size()!=2||actor(1)==null||actor(2)==null)return false;
        var other=actor(3-target.token());
        if(other==null||!other.alive())return false;
        var spot=GameplayCombatProtocol.toMinecraft(new GameplayCombatProtocol.Point(other.x(),other.y(),other.z()),movement.surface());
        double range=s.position().distanceTo(new Vec3d(spot.x(),spot.y(),spot.z()));
        if(range>=3||target.health()<=target.maxHealth()*.35||other.health()<=other.maxHealth()*.3125)
            throw new IllegalStateException("Sword targets outside range or unsafe to hit");
        targetToken=target.token();beforeHealth=target.health();maximum=target.maxHealth();
        sweepPair=List.of(target,other);sweepDistance=range;
        return true;
    }
    private boolean verifySweep(JsonObject proof){
        var hits=proof.getAsJsonArray("last_sweep");
        double expected=sweepMode.equals("edge")?6.25:1;
        if(proof.get("sweep_attacks").getAsInt()!=1||proof.get("sweep_hits").getAsInt()!=1||
                Math.abs(proof.get("sweep_damage").getAsDouble()-expected)>.001||
                hits.size()!=1||hits.get(0).getAsJsonObject().get("token").getAsInt()!=sweepPair.get(1).token())
            throw new IllegalStateException("Vanilla did not sweep the adjacent target: "+hits);
        var rows=new JsonArray();
        for(var before:sweepPair){
            var current=actor(before.token());
            if(current==null||current.health()>=before.health())return false;
            boolean primary=before.token()==targetToken;
            double damage=primary?actualDamage:expected;
            if(!current.alive()||current.maxHealth()!=before.maxHealth()||
                    Math.abs((before.health()-current.health())/current.maxHealth()-damage/20)>.001)
                throw new IllegalStateException("KCD2 sword damage disagrees with server on token "+before.token());
            var row=new JsonObject();row.addProperty("token",before.token());row.addProperty("primary",primary);
            row.addProperty("before",before.health());row.addProperty("after",current.health());
            row.addProperty("max",before.maxHealth());row.addProperty("damage_mc",damage);
            if(!primary)row.addProperty("range",sweepDistance);
            rows.add(row);
        }
        sweepTargets=rows;return true;
    }
    private static int riptide(ItemStack stack){
        if(stack.isOf(Items.TRIDENT))for(var e:stack.getEnchantments().getEnchantmentEntries())
            if(e.getKey().matchesKey(Enchantments.RIPTIDE))return e.getIntValue();
        return 0;
    }
    private void prepareSpin(MinecraftClient c,State s,long now){
        if(!s.spin().wet()||!c.player.isTouchingWaterOrRain()||s.spin().level()!=3||s.spin().count()!=1||
                riptide(c.player.getMainHandStack())!=3||!c.player.isOnGround()||!s.spin().grounded()||
                s.velocity().horizontalLength()>.004||c.player.getPos().distanceTo(s.position())>.05)return;
        if(!delayAfter(s,12))return;
        var all=combat.knownActors();
        if(all.isEmpty())return;
        if(all.size()!=1||all.getFirst().token()!=1)throw new IllegalStateException("Riptide target is not isolated");
        var target=all.getFirst();
        var body=GameplayCombatProtocol.toMinecraft(new GameplayCombatProtocol.Point(target.x(),target.y(),target.z()),movement.surface());
        var projected=s.position().add(sample.aim().direction().multiply(3));
        double miss=new Vec3d(body.x(),body.y(),body.z()).subtract(projected).horizontalLength();
        if(!target.alive()||target.health()<=.4*target.maxHealth()||miss>.52)
            throw new IllegalStateException("Unsafe Riptide target or native heading mismatch: "+miss);
        targetToken=target.token();beforeHealth=target.health();maximum=target.maxHealth();
        if(!images.containsKey("before"))return;
        initialCombat=combat.evidence(c);point("before",c,s);
        spin.addProperty("target_error",miss);spin.addProperty("target",targetToken);
        bowPress(c);next(50,now);
    }
    private void chargeSpin(MinecraftClient c,State s,long now){
        if(!s.using()||!c.player.isUsingItem()||s.useTicks()<13||c.player.getItemUseTime()<13||!images.containsKey("charging"))return;
        if(!s.spin().wet()||!c.player.isTouchingWaterOrRain()||!s.spin().grounded()||!c.player.isOnGround()||
                s.usingOffhand()||s.damage()!=0||s.spin().level()!=3||s.spin().count()!=1)
            throw new IllegalStateException("Riptide weapon, footing or wetness changed");
        spinStart=s.position();spinView=sample.view().origin();releasedTick=s.tick();
        spin.addProperty("wet_both",true);spin.addProperty("charge_ticks",s.useTicks());
        point("charging",c,s);blocks.event(c,event(8,1));next(51,now);
    }
    private void verifySpin(MinecraftClient c,State s,long now){
        var delta=s.position().subtract(spinStart);
        var view=sample.view().origin().subtract(spinView);
        bodyTravel=Math.max(bodyTravel,delta.horizontalLength());
        cameraTravel=Math.max(cameraTravel,view.horizontalLength());
        spin.addProperty("max_body_travel",bodyTravel);spin.addProperty("max_camera_travel",cameraTravel);
        spin.addProperty("camera_error",view.subtract(delta).horizontalLength());
        spin.addProperty("server_wear",s.damage());spin.addProperty("server_ticks",s.tick()-releasedTick);
        if(s.tick()-releasedTick<24||s.spin().spinning()||c.player.isUsingRiptide()||!s.spin().grounded()||!c.player.isOnGround()||
                s.velocity().horizontalLength()>.004||c.player.getVelocity().horizontalLength()>.004||
                c.player.getPos().distanceTo(s.position())>.05||view.subtract(delta).horizontalLength()>.25)return;
        var proof=combat.evidence(c);
        if(proof.get("pending").getAsBoolean()||proof.get("hit_ack").getAsLong()!=1)return;
        var target=actor(targetToken);if(target==null||target.health()>=beforeHealth)return;
        afterHealth=target.health();actualDamage=proof.get("server_applied_damage").getAsDouble();
        var stack=c.player.getMainHandStack();
        if(proof.get("attacks_dispatched").getAsLong()!=0||proof.get("outgoing_hits").getAsLong()!=1||
                proof.get("riptide_attempts").getAsLong()!=1||proof.get("riptide_hits").getAsLong()!=1||
                !proof.getAsJsonObject("last_spin").get("contact").getAsBoolean()||Math.abs(actualDamage-8)>.01||
                Math.abs((beforeHealth-afterHealth)/maximum-actualDamage/20)>.02||
                s.spin().level()!=3||s.spin().count()!=1||s.damage()!=2||riptide(stack)!=3||stack.getDamage()!=2||
                bodyTravel<2.5||cameraTravel<1)
            throw new IllegalStateException("Riptide health, durability, camera or contact mismatch: "+spin);
        nativeHitVerified=durabilityVerified=true;
        if(!images.containsKey("hit"))return;
        point("hit",c,s);send(c,"weather clear");openInventory(c,now);
    }
    private boolean rocketRangeReady(MinecraftClient c,State s){
        var held=c.player.getMainHandStack();
        if(c.player.getInventory().selectedSlot!=3||!held.isOf(Items.CROSSBOW)||s.damage()!=0||s.arrows()!=3||
                !s.components().equals(GameplayRangedUse.componentIdentity(held,c.world.getRegistryManager())))return false;
        return readyBurstTargets(c);
    }
    private boolean readyBurstTargets(MinecraftClient c){
        var actors=combat.knownActors();
        if(actors.size()!=2||actor(ROCKET_FIXTURE)==null||actor(ROCKET_FIXTURE+1)==null)return false;
        var ray=sample.aim();
        var hits=alignedTargets(actors,ray.origin(),ray.origin().add(ray.direction().multiply(3.15)),.3f);
        if(hits.size()!=2||hits.get(1).entry()-hits.get(0).entry()<.5)return false;
        for(var hit:hits){
            var a=hit.actor();
            if(a.health()<=a.maxHealth()*.35)throw new IllegalStateException("Firework target may not survive");
        }
        if(rocketPair.isEmpty())rocketPair=hits;
        for(int i=0;i<hits.size();i++){
            var a=hits.get(i).actor();var prior=rocketPair.get(i).actor();
            if(a.token()!=prior.token()||a.health()!=prior.health()||a.maxHealth()!=prior.maxHealth())
                throw new IllegalStateException("Firework target or health changed before launch");
        }
        return true;
    }
    private boolean verifyBurstTargets(JsonArray receipts){
        if(receipts.size()!=2||combat.knownActors().size()!=2)
            throw new IllegalStateException("Expected one exposed actor behind the direct firework contact: "+receipts);
        var victims=new JsonArray();
        for(var hit:rocketPair){
            var start=hit.actor();var current=actor(start.token());
            if(current==null||current.health()>=start.health())return false;
            JsonObject matched=null;
            for(var row:receipts){
                var item=row.getAsJsonObject();
                if(item.get("actor_token").getAsInt()==start.token())matched=item;
            }
            if(matched==null||!current.alive()||current.maxHealth()!=start.maxHealth())
                throw new IllegalStateException("Missing or stale firework target");
            double damage=matched.get("damage_mc").getAsDouble();
            if(!matched.get("explosion").getAsString().equals(rocketShot.id().toString().replace("-",""))||
                    !matched.get("result").getAsString().equals("damaged")||!(damage>0&&damage<=7)||
                    Math.abs(matched.get("before").getAsDouble()-start.health())>.01||
                    Math.abs(matched.get("after").getAsDouble()-current.health())>.01||
                    Math.abs((start.health()-current.health())/start.maxHealth()-damage/20)>.001)
                throw new IllegalStateException("Firework damage does not match the live NPC: "+matched);
            var row=new JsonObject();
            row.addProperty("token",start.token());row.addProperty("entry",hit.entry());
            row.addProperty("before",start.health());row.addProperty("after",current.health());row.addProperty("maximum",start.maxHealth());
            victims.add(row);
        }
        rocketTargets=victims;return true;
    }
    private void removeTarget(String phase,int token,int following,long now)throws IOException{
        var remove=new JsonObject();remove.addProperty("schema",1);
        remove.addProperty("kind","minecome_native_"+phase+"_fixture_remove_v1");
        remove.addProperty("world_id",save.id().toString());remove.addProperty("actor_token",token);
        var requestFile=directory.resolve(phase+"-fixture-remove.json");
        var temporary=directory.resolve(phase+"-fixture-remove.json.tmp");
        Files.writeString(temporary,remove.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        Files.move(temporary,requestFile,StandardCopyOption.ATOMIC_MOVE);next(following,now);
    }
    private boolean removed(String phase,int token)throws IOException{
        var file=directory.resolve(phase+"-fixture-removed.json");
        if(!Files.exists(file))return false;
        var ack=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        if(ack.get("schema").getAsInt()!=1||!ack.get("world_id").getAsString().equals(save.id().toString())||
                ack.get("actor_token").getAsInt()!=token||!ack.get("removed").getAsBoolean())
            throw new IllegalStateException("Owned native NPC removal not confirmed");
        return true;
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning()||c.currentScreen!=null)throw new IllegalStateException("Owned native combat world required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();ui=new HudVanillaUiAdapter(c,true,true);began=stageAt=System.nanoTime();
        if(tridentCheck||riptideCheck)observeThrows();
        if(usesCrossbow)observeBolts();
        observe();
        // The passive KCD actor despawns quickly. Publish only after native
        // input and the current first-person camera have both been acquired.
        var ready=new JsonObject();
        ready.addProperty("schema",1);
        ready.addProperty("kind","minecome_native_combat_fixture_ready_v1");
        ready.addProperty("world_id",save.id().toString());
        var temporary=directory.resolve("combat-fixture-ready.json.tmp");
        Files.writeString(temporary,ready.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        Files.move(temporary,directory.resolve("combat-fixture-ready.json"),StandardCopyOption.ATOMIC_MOVE);
    }
    private void observeBolts(){
        ServerEntityEvents.ENTITY_LOAD.register((entity,w)->{
            if(closed||finished||w!=server.getOverworld())return;
            if(entity instanceof FireworkRocketEntity rocket&&rocket.getOwner()!=null&&playerId.equals(rocket.getOwner().getUuid())){
                double speed=rocket.getVelocity().length();
                if(!server.isOnThread()||!GameplayCrossbowRockets.shot(rocket)||GameplayCrossbowRockets.stars(rocket.getStack())!=1||
                        rocket.getOwner()!=server.getPlayerManager().getPlayer(playerId)||rocketShot!=null||
                        !Double.isFinite(speed)||speed<1.45||speed>1.75){
                    failure.compareAndSet(null,"Unexpected crossbow rocket, ammunition or speed");return;
                }
                rocketShot=new RocketShot(rocket.getUuid(),rocket.getOwner().getUuid(),server.getTicks(),speed);
                return;
            }
            if(!(entity instanceof ArrowEntity arrow)||
                    arrow.getOwner()==null||!playerId.equals(arrow.getOwner().getUuid()))return;
            double speed=arrow.getVelocity().length();
            if(!server.isOnThread()||arrow.getOwner()!=server.getPlayerManager().getPlayer(playerId)||
                    !arrow.isCritical()||!Double.isFinite(speed)||speed<3||speed>3.3||bolts.size()>=(piercingCheck?1:5)||
                    arrow.getPierceLevel()!=(piercingCheck?1:0)||
                    piercingCheck&&!arrow.getItemStack().isOf(Items.TIPPED_ARROW)||
                    bolts.stream().anyMatch(b->b.id().equals(arrow.getUuid()))){
                failure.compareAndSet(null,"Unexpected owner, speed or duplicate crossbow bolt");return;
            }
            bolts.add(new Bolt(arrow.getUuid(),server.getTicks(),arrow.getPos(),arrow.getVelocity(),
                    arrow.pickupType==PersistentProjectileEntity.PickupPermission.ALLOWED,arrow.getPierceLevel()));
        });
    }
    private static int loyalty(ItemStack stack){
        for(var e:stack.getEnchantments().getEnchantmentEntries())
            if(e.getKey().matchesKey(Enchantments.LOYALTY))return e.getIntValue();
        return 0;
    }
    private void observeThrows(){
        // Yarn 1.21.1+build.3 TridentItem.onStoppedUsing (104..207) damages
        // the item before spawning its entity, then removes it from the player.
        // Read spawn and inventory separately, both on the integrated server.
        ServerEntityEvents.ENTITY_LOAD.register((entity,w)->{
            if(closed||finished||w!=server.getOverworld()||!(entity instanceof PersistentProjectileEntity arrow)||
                    arrow.getOwner()==null||!playerId.equals(arrow.getOwner().getUuid()))return;
            try{
                if(riptideCheck||!server.isOnThread()||!(arrow instanceof TridentEntity trident)||throwsSeen.size()>=2||
                        arrow.getOwner()!=server.getPlayerManager().getPlayer(playerId)||
                        arrow.pickupType!=PersistentProjectileEntity.PickupPermission.ALLOWED)
                    throw new IllegalStateException("Unexpected native check projectile or owner");
                var item=trident.getItemStack();double speed=arrow.getVelocity().length();
                if(!item.isOf(Items.TRIDENT)||item.getCount()!=1||item.getDamage()!=throwsSeen.size()+1||
                        loyalty(item)!=3||arrow.isCritical()||!Double.isFinite(speed)||speed<2.3||speed>2.7||
                        throwsSeen.stream().anyMatch(t->t.id().equals(arrow.getUuid())))
                    throw new IllegalStateException("Wrong or duplicated Survival trident at launch");
                throwsSeen.add(new Throw(arrow.getUuid(),arrow.getOwner().getUuid(),speed,arrow.isCritical(),
                        GameplayRangedUse.componentIdentity(item,w.getRegistryManager())));
            }catch(RuntimeException e){failure.compareAndSet(null,e.toString());}
        });
    }
    private Stock stock(ServerPlayerEntity p){
        var inv=p.getInventory();int count=inv.count(Items.TRIDENT);
        var held=p.getOffHandStack().isOf(Items.TRIDENT)?p.getOffHandStack():inv.getStack(0);
        boolean inWorld=false;
        for(var t:throwsSeen){
            var live=p.getServerWorld().getEntity(t.id());
            if(live==null||live.isRemoved())continue;
            if(inWorld||!(live instanceof TridentEntity trident)||trident.getOwner()!=p||count!=0)
                throw new IllegalStateException("A thrown trident must leave the original inventory");
            inWorld=true;
        }
        if(inWorld)departures=throwsSeen.size();
        return new Stock(count,inv.selectedSlot,loyalty(held),GameplayRangedUse.componentIdentity(held,p.getWorld().getRegistryManager()),inWorld,departures,
                ItemStack.areEqual(inv.getStack(1),Items.IRON_SWORD.getDefaultStack()));
    }
    // Yarn 1.21.1+build.3 TridentEntity.tryPickup (0..34) and
    // PlayerInventory.insertStack (108..130) put the damaged weapon in
    // the first empty slot. Do not move it back to the offhand in code.
    private boolean loyaltyBesideSword(MinecraftClient c,State s,boolean returned){
        var inv=c.player.getInventory();var stock=s.stock();
        int wear=returned?2:1;
        if(stock.slot()!=1||inv.selectedSlot!=1||!stock.swordIntact()||
                !ItemStack.areEqual(c.player.getMainHandStack(),Items.IRON_SWORD.getDefaultStack())||
                !s.held().equals("minecraft:iron_sword")||!s.mode().equals("survival")||
                stock.count()!=1||inv.count(Items.TRIDENT)!=1||stock.inWorld()||stock.departures()!=wear||
                throwsSeen.size()!=wear||stock.loyalty()!=3||!stock.identity().equals(throwsSeen.get(wear-1).identity()))return false;
        if(returned){
            if(s.using()||c.player.isUsingItem()||!s.offhand().equals("minecraft:air")||!c.player.getOffHandStack().isEmpty())return false;
        }else if(!s.offhand().equals("minecraft:trident")||s.offDamage()!=wear||!inv.getStack(0).isEmpty())return false;
        var stack=returned?inv.getStack(0):c.player.getOffHandStack();
        return stack.isOf(Items.TRIDENT)&&stack.getDamage()==wear&&
                stock.identity().equals(GameplayRangedUse.componentIdentity(stack,c.world.getRegistryManager()));
    }
    private boolean holdingTrident(MinecraftClient c,State s,int wear){
        var stock=s.stock();var held=c.player.getMainHandStack();
        return !s.using()&&!c.player.isUsingItem()&&s.mode().equals("survival")&&!c.player.isCreative()&&
                s.player().equals(playerId)&&s.held().equals("minecraft:trident")&&held.isOf(Items.TRIDENT)&&
                s.arrows()==0&&stock.slot()==0&&c.player.getInventory().selectedSlot==0&&
                stock.count()==1&&c.player.getInventory().count(Items.TRIDENT)==1&&!stock.inWorld()&&
                stock.swordIntact()&&stock.loyalty()==3&&loyalty(held)==3&&s.damage()==wear&&held.getDamage()==wear&&
                throwsSeen.size()==wear&&stock.departures()==wear&&
                (wear==0||stock.identity().equals(throwsSeen.get(wear-1).identity()))&&
                stock.identity().equals(GameplayRangedUse.componentIdentity(held,c.world.getRegistryManager()));
    }
    private boolean returned(MinecraftClient c,State s,JsonObject proof,int wear){
        // The return counter increments when Loyalty starts homing. Also
        // wait for the entity to disappear and its exact damaged item to
        // be back in the selected slot on both game threads.
        if(proof.get("trident_returns").getAsInt()!=wear||!holdingTrident(c,s,wear))return false;
        var contact=proof.getAsJsonObject(wear==1?"last_impact":"last_scenery");
        var shot=throwsSeen.get(wear-1);
        if(!shot.id().toString().replace("-","").equals(contact.get("projectile").getAsString())||
                proof.get("tridents").getAsInt()!=wear||proof.get("peak_active").getAsInt()!=1||
                proof.get("actor_hits").getAsInt()!=1||proof.get("scenery_hits").getAsInt()!=wear-1||
                proof.get("damage").getAsDouble()!=8||proof.get("rejected").getAsInt()!=0||
                proof.get("trident_drops").getAsInt()!=0||proof.get("bow_arrows").getAsInt()!=0||
                proof.get("crossbow_arrows").getAsInt()!=0)
            throw new IllegalStateException("Unexpected native trident contact or ownership: "+proof);
        return true;
    }
    private GameplayCombatProtocol.Actor actor(int token){for(var a:combat.knownActors())if(a.token()==token)return a;return null;}
    private record AlignedTarget(GameplayCombatProtocol.Actor actor,double entry){}
    /** Predict order from the fresh native view, independently of the host's sweep
     * or its actor registry order. The actual impact still uses vanilla ballistics. */
    private List<AlignedTarget> alignedTargets(List<GameplayCombatProtocol.Actor> actors,Vec3d origin,Vec3d end,double margin){
        var hits=new ArrayList<AlignedTarget>();
        for(var a:actors)if(a.alive()){
            var p=GameplayCombatProtocol.toMinecraft(new GameplayCombatProtocol.Point(a.x(),a.y(),a.z()),movement.surface());
            double half=a.width()/2.;
            var box=new Box(p.x()-half,p.y(),p.z()-half,p.x()+half,p.y()+a.height(),p.z()+half);
            box.expand(margin).raycast(origin,end).ifPresent(v->hits.add(new AlignedTarget(a,v.distanceTo(origin))));
        }
        hits.sort(Comparator.comparingDouble(AlignedTarget::entry));
        return hits;
    }
    private boolean alignPair(MinecraftClient c){
        // PersistentProjectileEntity constructor (1.21.1+build.3, 7..13).
        // A downhill target can miss the eye ray but intersect a bolt.
        var origin=c.player.getEyePos().subtract(0,.1f,0);
        var hits=alignedTargets(combat.knownActors(),origin,origin.add(sample.aim().direction().multiply(3.15)),.3f);
        if(hits.size()!=2||combat.knownActors().size()!=2||hits.get(1).entry()-hits.get(0).entry()<.5)return false;
        var tokens=new HashSet<Integer>();
        for(var hit:hits){
            var a=hit.actor();
            if(a.health()<=a.maxHealth()*.65)throw new IllegalStateException("Insufficient native health for a critical bolt");
            tokens.add(a.token());
        }
        if(!tokens.equals(Set.of(1,2)))throw new IllegalStateException("Piercing range is not isolated");
        piercingPair=hits;
        targetToken=hits.getFirst().actor().token();
        beforeHealth=hits.getFirst().actor().health();
        maximum=hits.getFirst().actor().maxHealth();
        return true;
    }
    private void verifyPiercing(MinecraftClient c,State s,long now,JsonObject proof)throws IOException{
        if(proof.get("rejected").getAsInt()!=0||proof.get("impacts").getAsInt()>2)
            throw new IllegalStateException("Piercing flight refused or repeated: "+proof);
        if(proof.get("impacts").getAsInt()!=2||s.arrows()!=3||!mainWeapon(c,s,1)||s.loadedRounds()!=0)return;
        if(!nativeHitVerified){
            if(bolts.size()!=1||!bolts.getFirst().collectible()||rocketShot!=null||
                    proof.get("harming_hits").getAsInt()!=2||proof.get("harming_increases").getAsInt()!=2||
                    proof.get("piercing_batches").getAsInt()!=1||proof.get("piercing_hits").getAsInt()!=2)
                throw new IllegalStateException("Did not observe two impacts from one Survival bolt");
            var victims=new JsonArray();double total=0;
            var bolt=bolts.getFirst();
            var confirmed=alignedTargets(piercingPair.stream().map(AlignedTarget::actor).toList(),
                    bolt.origin(),bolt.origin().add(bolt.velocity()),.3f);
            if(confirmed.size()!=2||confirmed.getFirst().actor().token()!=targetToken)
                throw new IllegalStateException("Server bolt did not follow the expected pair order");
            for(var hit:confirmed){
                var a=hit.actor();var current=actor(a.token());
                if(current==null||current.health()>=a.health())return;
                if(!current.alive()||current.maxHealth()!=a.maxHealth())
                    throw new IllegalStateException("Piercing target identity or health changed");
                double delta=(a.health()-current.health())/a.maxHealth()*20;total+=delta;
                var row=new JsonObject();
                if(Math.abs(delta-12)>.01)throw new IllegalStateException("Harming II did not use the victim's hurt cooldown");
                row.addProperty("token",a.token());row.addProperty("entry",hit.entry());
                row.addProperty("before",a.health());row.addProperty("after",current.health());row.addProperty("maximum",a.maxHealth());
                victims.add(row);
                if(a.token()==targetToken)afterHealth=current.health();
            }
            actualDamage=proof.get("damage").getAsDouble();
            if(Math.abs(total-actualDamage)>.05)throw new IllegalStateException("Piercing damage differs from the two health changes");
            piercingTargets=victims;nativeHitVerified=durabilityVerified=crossbowSecondClickVerified=true;
        }
        if(!images.containsKey("hit")||proof.get("scenery_hits").getAsInt()!=1||proof.get("pending").getAsBoolean())return;
        sceneryVerified=true;sceneryProof=proof.deepCopy();point("hit",c,s);
        // The shared fixture is identified by its first registered token.
        // Its cleanup receipt must cover both actors before walking resumes.
        removeTarget("projectile",1,60,now);
    }
    private GameplayCombatProtocol.Actor aimedActor(MinecraftClient c){
        var ray=sample.aim();
        var end=ray.origin().add(ray.direction().multiply(Math.min(ray.range(),c.player.getEntityInteractionRange())));
        var hits=alignedTargets(combat.knownActors(),ray.origin(),end,0);
        return hits.isEmpty()?null:hits.getFirst().actor();
    }
    private void owner(MinecraftClient c){if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())throw new IllegalStateException("Native combat owner changed");}
    private void observe(){if(!observing.compareAndSet(false,true))return;server.execute(()->{try{
        if(closed||finished)return;var p=server.getPlayerManager().getPlayer(playerId);if(!server.isOnThread()||p==null||p.getWorld()!=server.getOverworld()||!save.saveName().equals(server.getSaveProperties().getLevelName()))throw new IllegalStateException("Native combat server owner changed");
        var held=p.getMainHandStack();observed.set(new State(System.nanoTime(),server.getTicks(),p.getUuid(),p.getPos(),p.getVelocity(),p.interactionManager.getGameMode().getName(),Registries.ITEM.getId(held.getItem()).toString(),held.getDamage(),p.getInventory().count(harmingAmmo?Items.TIPPED_ARROW:Items.ARROW),p.isUsingItem(),p.getItemUseTime(),CrossbowItem.isCharged(held),tridentCheck?stock(p):null,
                Registries.ITEM.getId(p.getOffHandStack().getItem()).toString(),
                p.getOffHandStack().getDamage(),CrossbowItem.isCharged(p.getOffHandStack()),p.isUsingItem()&&p.getActiveHand()==Hand.OFF_HAND,
                usesCrossbow?held.getOrDefault(DataComponentTypes.CHARGED_PROJECTILES,ChargedProjectilesComponent.DEFAULT).getProjectiles().size():0,
                crossbowCheck&&held.isOf(Items.CROSSBOW)?CrossbowItem.getPullTime(held,p):0,
                crossbowCheck?GameplayRangedUse.componentIdentity(held,p.getWorld().getRegistryManager()):null,
                riptideCheck?new SpinState(p.isTouchingWaterOrRain(),p.isOnGround(),p.isUsingRiptide(),riptide(held),p.getInventory().count(Items.TRIDENT)):null,
                sweepCheck?new SwordState(swordLevel(held),p.isOnGround()&&!p.isSprinting()&&p.getAttackCooldownProgress(.5f)>=1):null,
                ignitionLevel(flameCheck&&held.isEmpty()?p.getOffHandStack():held)));
    }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}});}
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++sequence,System.currentTimeMillis(),kind,code,0,0,0);}
    private void openInventory(MinecraftClient c,long now){
        inventoryStart=c.player.getPos();inventoryEyeStart=sample.aim().origin();key(c,'E');next(3,now);
    }
    private void send(MinecraftClient c,String command){owner(c);c.getNetworkHandler().sendChatCommand(command);commands.add(command);}
    private boolean readyToSwap(MinecraftClient c){
        return GameplaySession.freshBlockInput(c,blocks)&&blocks.itemKeyReady(c)&&!c.player.isUsingItem();
    }
    private boolean mainWeapon(MinecraftClient c,State s,int wear){
        var stack=c.player.getMainHandStack();
        return !s.using()&&s.held().equals("minecraft:"+weapon)&&s.offhand().equals("minecraft:air")&&
                c.player.getOffHandStack().isEmpty()&&stack.isOf(usesCrossbow?Items.CROSSBOW:Items.BOW)&&
                s.damage()==wear&&stack.getDamage()==wear&&!s.charged()&&!CrossbowItem.isCharged(stack);
    }
    private boolean offhandWeapon(MinecraftClient c,State s,int wear){
        var stack=c.player.getOffHandStack();
        return s.held().equals("minecraft:air")&&s.offhand().equals("minecraft:"+weapon)&&
                c.player.getMainHandStack().isEmpty()&&stack.isOf(crossbowCheck?Items.CROSSBOW:Items.BOW)&&
                s.offDamage()==wear&&stack.getDamage()==wear;
    }
    private void swapForScenery(MinecraftClient c,State s,long now){
        if(!mainWeapon(c,s,1)||s.arrows()!=3||!readyToSwap(c))return;
        GameplaySession.itemAction(c,'F');next(35,now);
    }
    private void bowPress(MinecraftClient c){blocks.tick(c,true);blocks.event(c,event(7,1));if(!c.player.isUsingItem())throw new IllegalStateException("Connected "+weapon+" use did not start: "+blocks.evidence(c).get("ranged_use"));}
    private void crossbowFire(MinecraftClient c,int rounds){
        blocks.tick(c,true);GameplayProjectiles.measureRelease(c,rounds);
        blocks.event(c,event(7,1));blocks.event(c,event(8,1));
    }
    private boolean delayAfter(State s,int duration){if(readyTick<0){readyTick=s.tick();return false;}return s.tick()-readyTick>=duration;}
    private void key(MinecraftClient c,int code){if(code=='E'){combat.suspend(c);blocks.suspend(c);movement.suspend(c);}ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void movementKey(MinecraftClient c,int code,boolean down){movement.event(c,event(down?1:2,code),System.nanoTime());held=down?code:0;}
    private void release(MinecraftClient c){if(held!=0)movementKey(c,held,false);}
    private void next(int value,long now){stage=value;ticks=0;readyTick=-1;stageAt=now;}
    private void point(String label,MinecraftClient c,State s){
        var p=new JsonObject();p.addProperty("stage",label);p.addProperty("server_tick",s.tick());
        p.add("client_position",vector(c.player.getPos()));p.add("server_position",vector(s.position()));
        p.add("native_eye",vector(sample.aim().origin()));p.add("native_camera",vector(sample.view().origin()));
        p.add("native_direction",vector(sample.aim().direction()));p.addProperty("native_sample_utc_ms",sample.aim().capturedUtcMs());
        boolean off=!tridentCheck&&(label.equals("crossbow_scenery_loaded")||label.equals("scenery"));
        p.addProperty("weapon_hand",off?"OFF_HAND":"MAIN_HAND");
        p.addProperty("held_damage",off?s.offDamage():s.damage());p.addProperty("arrows",s.arrows());p.addProperty("charged",off?s.offCharged():s.charged());
        if(flameCheck||aspectCheck)p.addProperty("ignition_level",s.ignitionLevel());
        if(sweepCheck){
            if(s.sword().level()!=(sweepMode.equals("edge")?3:0)||swordLevel(c.player.getMainHandStack())!=s.sword().level()||
                    s.damage()!=(label.equals("before")?0:1)||!s.mode().equals("survival"))
                throw new IllegalStateException("Sword or durability changed at "+label);
            p.addProperty("mode",s.mode());p.addProperty("held",s.held());
            p.addProperty("sweeping_edge",s.sword().level());p.addProperty("ready",s.sword().ready());
        }
        if(tridentCheck){
            int wear=switch(label){case "before"->0;case "hit"->1;default->2;};
            if(!holdingTrident(c,s,wear))throw new IllegalStateException("Trident stock changed at "+label);
            p.addProperty("mode",s.mode());p.addProperty("held",s.held());p.addProperty("slot",s.stock().slot());
            p.addProperty("trident_count",s.stock().count());p.addProperty("loyalty_level",s.stock().loyalty());
            p.addProperty("trident_departures",s.stock().departures());
        }
        points.add(p);
    }
    public String captureStage(){if(closed||finished||began==0||sample==null||!sample.fresh())return null;var c=MinecraftClient.getInstance();
        boolean moving=c.player==player&&c.player.getVelocity().horizontalLength()>.04;
        String name=switch(stage){
            case 1->readyTick>=0&&targetToken>0?"before":null;
            case 25->piercingCheck&&crossbowLoadVerified?"loaded":null;
            case 50->ticks>=7?"charging":null;
            case 2,21,51->nativeHitVerified?"hit":null;
            case 61->System.nanoTime()-stageAt>1_100_000_000L?"fire":null;
            // A Loyalty trident has already left the world by the time its
            // return is verified. Capture its flight, then match the UUID.
            case 24->(tridentCheck?throwsSeen.size()==2:sceneryVerified&&
                    (lastLandingProbe==0||System.nanoTime()-lastLandingProbe>=(rest!=null&&settledUtc>0?22_000_000L:60_000_000L)))?"scenery":null;
            case 34->bolts.size()==5&&volleyFrame==null&&volleyElapsed==0?"volley":null;
            case 40->rocketShot==null?null:"burst";
            case 3->ticks>=10?"inventory":null;
            case 5,6->moving&&!images.containsKey("walking")?"walking":walkVerified&&compositionWindowEndUtc>0?"after":null;
            default->null;
        };
        return name==null||queued.contains(name)||images.containsKey(name)?null:name;
    }
    public void captured(HudReadback.Completed frame){
        if(closed||finished)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();if(!meta.has("native_combat_stage"))return;
        String name=meta.get("native_combat_stage").getAsString();
        if(!CAPTURES.contains(name)||queued.contains(name))return;
        if(name.equals("fire")){
            var tokens=meta.getAsJsonArray("burning_actor_tokens");
            if(tokens==null||tokens.size()!=burnVictims.size()||meta.get("projectile_render_count").getAsInt()!=0||
                    meta.get("player_pixels").getAsBoolean()||meta.get("rendered_world_blocks").getAsInt()!=0||
                    meta.get("effect_particles").getAsInt()!=0)return;
            var seen=new HashSet<Integer>();for(var token:tokens)seen.add(token.getAsInt());
            for(var actor:burnVictims)if(!seen.contains(actor.token()))return;
        }
        if(name.equals("burst")){
            if(!meta.has("firework_particles")||meta.get("firework_particles").getAsInt()<8)return;
            // At this range the initial flash can cover the entire image.
            // Wait for the sparks to separate before saving a proof frame.
            long stamp=meta.get("captured_utc_ms").getAsLong();
            if(burstStarted==0)burstStarted=stamp;
            if(stamp-burstStarted<260)return;
        }
        if(name.equals("volley")){
            if(bolts.size()!=5||meta.get("projectiles_truncated").getAsBoolean())return;
            var drawn=new HashSet<UUID>();
            for(var value:meta.getAsJsonArray("projectiles")){
                var entry=value.getAsJsonObject();
                if(!entry.get("owner").getAsString().equals(playerId.toString())||!entry.get("type").getAsString().equals("minecraft:arrow"))return;
                var id=UUID.fromString(entry.get("id").getAsString());
                var pos=new Vec3d(entry.get("x").getAsDouble(),entry.get("y").getAsDouble(),entry.get("z").getAsDouble());
                for(var shot:bolts.subList(2,5)){
                    if(shot.id().equals(id)&&pos.squaredDistanceTo(shot.origin())>=16)drawn.add(id);
                }
            }
            if(drawn.size()!=3||volleyFrame!=null)return;
            volleyFrame=frame;
            return;
        }
        if(name.equals("scenery")){
            if(meta.get("projectile_render_count").getAsInt()<1)return;
            if(tridentCheck?!visibleTrident(meta,frame):!visibleLanding(meta,frame))return;
        }
        queueImage(name,frame);
    }
    private void queueImage(String name,HudReadback.Completed frame){
        if(queued.add(name)&&!queue.offer(new Frame(name,frame)))failure.compareAndSet(null,"Native combat capture queue full");
    }
    // At 40+ metres the cutout of a shaking arrow can slip between
    // samples. Observe the actual impact and the settled shaft separately.
    // A submission count, the previous shot and HUD-only pixels cannot pass.
    private boolean visibleLanding(JsonObject meta,HudReadback.Completed frame){
        if(sceneryProof==null||!sceneryVerified)return false;
        var items=meta.getAsJsonArray("projectiles");
        if(items==null||items.size()!=1||meta.get("projectiles_truncated").getAsBoolean()||
                meta.get("player_pixels").getAsBoolean()||meta.get("rendered_world_blocks").getAsInt()!=0||
                meta.get("dropped_item_render_count").getAsInt()!=0)return false;
        var item=items.get(0).getAsJsonObject();
        if(!item.get("type").getAsString().equals("minecraft:arrow")||
                !item.get("owner").getAsString().equals(playerId.toString())||
                !item.get("id").getAsString().replace("-","").equals(
                        sceneryProof.getAsJsonObject("last_scenery").get("projectile").getAsString()))return false;
        long now=System.nanoTime();
        long stamp=meta.get("captured_utc_ms").getAsLong();
        lastLandingProbe=now;
        landingFrames++;
        boolean visible=hasWorldDepth(frame);
        if(visible)visibleLandings++;
        // PersistentProjectileEntity.onBlockHit sets seven vanilla shake
        // ticks. Only keep a visible, settled frame after those ticks.
        if(settledUtc==0||stamp<=settledUtc)return false;
        if(rest!=null&&!rest.sample(meta,frame,item,stamp))return false;
        if(!visible&&stamp-settledUtc>550)
            failure.compareAndSet(null,"Settled arrow has no world colour/depth ("+visibleLandings+"/"+landingFrames+" visible)");
        return visible;
    }
    private boolean visibleTrident(JsonObject meta,HudReadback.Completed frame){
        var projectiles=meta.getAsJsonArray("projectiles");
        if(throwsSeen.size()!=2||projectiles==null||projectiles.size()!=1||meta.get("projectiles_truncated").getAsBoolean()||
                meta.get("player_pixels").getAsBoolean()||meta.get("rendered_world_blocks").getAsInt()!=0||
                meta.get("dropped_item_render_count").getAsInt()!=0)return false;
        var item=projectiles.get(0).getAsJsonObject();
        if(!item.get("type").getAsString().equals("minecraft:trident")||!item.get("owner").getAsString().equals(playerId.toString())||
                !item.get("id").getAsString().equals(throwsSeen.get(1).id().toString()))return false;
        // Retain one unpooled image for a nearby wall. On a longer flight
        // prefer proof with real pixels beyond the walking surface.
        boolean outside=!movement.surface().containsFeet(item.get("x").getAsDouble(),item.get("z").getAsDouble(),0);
        if(!outside&&tridentFallback!=null)return false;
        // The first frame can be entirely inside the near clipping plane.
        // Keep sampling until there is a visible world pixel with valid depth.
        if(!hasWorldDepth(frame))return false;
        if(!outside){tridentFallback=frame;return false;}
        tridentFallback=null;tridentOutside=true;return true;
    }
    private static boolean hasWorldDepth(HudReadback.Completed frame){
        var layers=frame.layersBottomUp();int plane=HudPixels.byteSize(frame.width(),frame.height());
        var raw=java.nio.ByteBuffer.wrap(layers).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<plane;i+=4)if((layers[plane+i+3]&255)>8){
            float depth=raw.getFloat(plane*2+i);if(depth>0&&depth<1)return true;
        }
        return false;
    }
    private void writeLoop(){try{while(!closed){var f=queue.poll(100,TimeUnit.MILLISECONDS);if(f==null)continue;var frame=f.frame();var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();boolean inventory=f.stage().equals("inventory");
        if(meta.get("frame_format").getAsInt()!=2||!meta.has("world_camera")||meta.get("screen").getAsInt()!=(inventory?1:0))throw new IllegalStateException("Native combat HUD/world capture differs: "+f.stage());
        byte[] layers=frame.layersBottomUp();HudLayerPixels.require(layers,frame.width(),frame.height());int plane=HudPixels.byteSize(frame.width(),frame.height());long pixels=0;for(int i=3;i<plane;i+=4)if((layers[i]&255)>8)pixels++;if(pixels<1000)throw new IllegalStateException("Native combat HUD pixels missing");
        byte[] png=HudPixels.png(HudPixels.straightTopLeft(Arrays.copyOfRange(layers,0,plane),frame.width(),frame.height()),frame.width(),frame.height());String file="native-combat-"+f.stage()+".png";Files.write(directory.resolve(file),png,StandardOpenOption.CREATE_NEW);
        var p=new JsonObject();p.addProperty("stage",f.stage());p.addProperty("file",file);p.addProperty("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));p.addProperty("hud_pixels",pixels);p.add("metadata",meta);        if(f.stage().equals("fire")||f.stage().equals("scenery")||f.stage().equals("volley")||f.stage().equals("burst")){long worldPixels=0,depthPixels=0;var raw=java.nio.ByteBuffer.wrap(layers).order(java.nio.ByteOrder.LITTLE_ENDIAN);for(int i=0;i<plane;i+=4)if((layers[plane+i+3]&255)>8){worldPixels++;float depth=raw.getFloat(plane*2+i);if(Float.isFinite(depth)&&depth>0&&depth<1)depthPixels++;}if(worldPixels<1||depthPixels<1)throw new IllegalStateException("Native combat world pixels/depth missing for "+f.stage());byte[] worldPng=HudPixels.png(HudPixels.straightTopLeft(Arrays.copyOfRange(layers,plane,plane*2),frame.width(),frame.height()),frame.width(),frame.height());String worldFile="native-combat-"+f.stage()+"-world.png";Files.write(directory.resolve(worldFile),worldPng,StandardOpenOption.CREATE_NEW);p.addProperty("world_file",worldFile);p.addProperty("world_sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(worldPng)));p.addProperty("world_pixels",worldPixels);p.addProperty("world_depth_pixels",depthPixels);}
        if(rest!=null&&f.stage().equals("scenery")){
            String rawFile="native-combat-scenery-layers.bin";
            Files.write(directory.resolve(rawFile),layers,StandardOpenOption.CREATE_NEW);
            p.addProperty("layers_file",rawFile);
            p.addProperty("layers_sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(layers)));
        }
        images.put(f.stage(),p);
    }}catch(Exception e){if(!closed)failure.compareAndSet(null,e.toString());}}
    private static JsonObject vector(Vec3d v){var j=new JsonObject();j.addProperty("x",v.x);j.addProperty("y",v.y);j.addProperty("z",v.z);return j;}
    private void finish(MinecraftClient c,boolean passed,String why){if(finished)return;finished=true;try{release(c);combat.suspend(c);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}catch(Exception e){passed=false;why=e.toString();}
        var p=new JsonObject();p.addProperty("schema",1);p.addProperty("kind","minecome_native_combat_fixture_v1");p.addProperty("result",passed?"passed":"failed");p.addProperty("failure",why);p.addProperty("world_id",save.id().toString());p.addProperty("actual_minecraft",true);p.addProperty("scripted_guest_input",true);p.addProperty("synthetic_host",false);p.addProperty("physical_native_keys_verified",false);p.addProperty("position_writes_used",false);p.addProperty("velocity_writes_used",false);p.addProperty("camera_writes_used",false);p.addProperty("direct_health_inventory_entity_writes",false);
        p.addProperty("player_id",String.valueOf(playerId));
        if(reactionWindow!=null)p.add("reaction_window",reactionWindow.deepCopy());
        p.addProperty("landing_frames",landingFrames);p.addProperty("visible_landings",visibleLandings);
        p.addProperty("landing_ticks",landingTicks);p.addProperty("settled_utc_ms",settledUtc);
        if(rest!=null)p.add("arrow_rest",rest.evidence());
        p.addProperty("trident_check",tridentCheck);
        p.addProperty("riptide_check",riptideCheck);if(riptideCheck)p.add("spin",spin.deepCopy());
        p.addProperty("sweep_check",sweepMode);if(sweepCheck)p.add("sweep_targets",sweepTargets.deepCopy());
        p.addProperty("flame_check",flameCheck);
        p.addProperty("flame_harming",flameHarming);
        if(flameCheck||aspectCheck)p.add("burn",burnProof.deepCopy());
        p.addProperty("air_swing_verified",airSwingStarted&&airSwingAnimated);
        p.addProperty("draw_attack_suppressed",drawAttackSuppressed);
        p.addProperty("offhand_drink_verified",offhandDrinkVerified);
        p.addProperty("offhand_shot_verified",offhandShotVerified);
        p.addProperty("piercing_check",piercingCheck);
        if(piercingCheck)p.add("piercing_targets",piercingTargets);
        if(usesCrossbow){
            p.addProperty("multishot_verified",volleyVerified);
            p.addProperty("multishot_ms",volleyElapsed);
            var shotRocket=rocketShot;
            if(shotRocket!=null){
                var rocket=new JsonObject();
                rocket.addProperty("id",shotRocket.id().toString());rocket.addProperty("owner",shotRocket.owner().toString());
                rocket.addProperty("tick",shotRocket.tick());rocket.addProperty("speed",shotRocket.speed());
                if(!rocketPair.isEmpty()){
                    var first=rocketPair.getFirst().actor();
                    rocket.addProperty("actor_token",first.token());rocket.addProperty("max_health",first.maxHealth());
                    rocket.addProperty("health_before",first.health());
                    if(!rocketTargets.isEmpty())rocket.add("health_after",rocketTargets.get(0).getAsJsonObject().get("after"));
                }
                rocket.add("targets",rocketTargets);rocket.add("contact",rocketContact);p.add("rocket",rocket);
            }
            var projectiles=new JsonArray();
            for(var shot:bolts){
                var item=new JsonObject();item.addProperty("id",shot.id().toString());item.addProperty("tick",shot.tick());
                item.add("origin",vector(shot.origin()));item.add("velocity",vector(shot.velocity()));item.addProperty("collectible",shot.collectible());
                item.addProperty("pierce_level",shot.pierceLevel());
                projectiles.add(item);
            }
            p.add("crossbow_bolts",projectiles);
        }
        if(tridentCheck){
            p.addProperty("trident_return_verified",returnVerified);
            p.addProperty("loyalty_inventory_return_beside_sword",offhandShotVerified);
            p.addProperty("trident_outside_surface_pixels",tridentOutside);
            var records=new JsonArray();
            for(var shot:throwsSeen){
                var j=new JsonObject();j.addProperty("id",shot.id().toString());j.addProperty("owner",shot.owner().toString());
                j.addProperty("initial_speed",shot.speed());j.addProperty("critical",shot.critical());records.add(j);
            }
            p.add("trident_throws",records);
        }
        p.addProperty("projectile_check",projectileCheck);p.addProperty("crossbow_check",crossbowCheck);p.addProperty("ranged_weapon",projectileCheck||riptideCheck?weapon:"");p.addProperty("crossbow_load_without_shot_verified",crossbowLoadVerified);p.addProperty("crossbow_second_click_fire_verified",crossbowSecondClickVerified);p.addProperty("native_projectile_scenery_verified",sceneryVerified);if(sceneryProof!=null)p.add("scenery_proof",sceneryProof);p.addProperty("native_health_damage_verified",nativeHitVerified);p.addProperty("durability_verified",durabilityVerified);p.addProperty("inventory_suppression_verified",inventoryVerified);p.addProperty("native_walking_verified",walkVerified);p.addProperty("render_pixels_verified",renderVerified);p.addProperty("target_token",targetToken);p.addProperty("native_health_before",beforeHealth);p.addProperty("native_health_after",afterHealth);p.addProperty("native_max_health",maximum);p.addProperty("vanilla_damage",actualDamage);p.addProperty("walk_distance",walkDistance);p.addProperty("elapsed_ms",began==0?0:(System.nanoTime()-began)/1_000_000);p.addProperty("stage",stage);p.add("points",points.deepCopy());if(initialCombat!=null)p.add("initial_combat",initialCombat);p.add("combat",combat.evidence(c));
        p.addProperty("inventory_native_eye_horizontal_drift",inventoryNativeHorizontalDrift);p.addProperty("inventory_native_eye_horizontal_limit",.08);p.addProperty("native_composition_window_started_utc_ms",compositionWindowStartUtc);p.addProperty("native_composition_window_completed_utc_ms",compositionWindowEndUtc);
        var a=new JsonArray();commands.forEach(a::add);p.add("commands",a);var captures=new JsonArray();for(var name:CAPTURES)if(images.containsKey(name))captures.add(images.get(name).deepCopy());p.add("images",captures);
        try{save.verifyOwnership();Files.writeString(directory.resolve("gameplay-native-combat-fixture.json"),p.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);}catch(Exception e){p.addProperty("result","failed");p.addProperty("failure",e.toString());}completed.accept(p);
    }
    @Override public void close(){if(closed)return;closed=true;var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player){release(c);combat.suspend(c);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}}
}

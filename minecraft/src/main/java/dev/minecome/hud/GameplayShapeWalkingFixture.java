package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** Real placement followed by ordinary key-driven client/server stepping and fence collision.
 * The standalone fixture never writes positions, velocity or block states directly.
 */
public final class GameplayShapeWalkingFixture {
    private record Placement(BlockPos cell,String item,float yaw){}
    private record State(long at,Vec3d position,Vec3d velocity,float yaw,boolean grounded,boolean flying,
                         String item,int slot,List<String> states,double support,
                         boolean survival,boolean climbing,boolean sneaking){}
    private final boolean ladder,plates;
    private boolean climbVerified,holdVerified;
    private double heldHeight;
    private final GameplayBlocks blocks;private final GameplayMovement movement;private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;private final Path directory;private final Consumer<JsonObject> completed;
    private final AtomicReference<State> observed=new AtomicReference<>();private final AtomicBoolean observing=new AtomicBoolean();
    private final AtomicReference<String> failure=new AtomicReference<>();private final AtomicReference<JsonObject> pendingResult=new AtomicReference<>();
    private final List<Placement> placements=new ArrayList<>();private final List<String> commands=new ArrayList<>();private final List<JsonObject> points=new ArrayList<>();
    private final Set<Integer> held=new HashSet<>();private MinecraftServer server;private Object world,player;private UUID playerId;private HudVanillaUiAdapter ui;
    private long begun,stageAt,actionAt,sequence;private int stage,ticks,index;private double ground;private Vec3d inventoryStart;
    private boolean slabVerified,stairVerified,inventoryVerified,descentVerified,fenceVerified,jumpVerified,finished;
    private double jumpPeak;private JsonObject result;private volatile boolean closing,written;private volatile float yaw=-90;private volatile long viewWrites;

    public GameplayShapeWalkingFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        ladder=mode.equals("shape-walking-ladder");
        plates=mode.equals("shape-walking-plates");
        if(!(plates||ladder||mode.equals("shape-walking"))||!Boolean.getBoolean("minecome.gameplayStandalone")||!Boolean.getBoolean("minecome.gameplayWorldBlocks"))throw new IllegalArgumentException("Explicit standalone world-block walking fixture required");
        this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;this.directory=directory.toRealPath();this.completed=completed;
        save.verifyOwnership();if(!save.newlyCreated()||Files.exists(this.directory.resolve("host-view.json"))||Files.exists(this.directory.resolve("gameplay-shape-walking-fixture.json")))throw new IOException("New isolated shape-walking fixture required");
        var worker=new Thread(this::writeLoop,"MineComeShapeWalkingFixture");worker.setDaemon(true);worker.start();
    }
    public void beforeTick(MinecraftClient c){if(closing||finished||begun==0||result!=null)return;try{requireOwner(c);movement.authority(c,System.nanoTime(),true);if(stage<=2)refreshPlacementAim(c);}catch(Exception e){complete(c,false,e.toString());}}
    public GameplayWorldRenderer.View view(){var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;var f=new Vec3d(-Math.sin(Math.toRadians(yaw)),0,Math.cos(Math.toRadians(yaw)));return new GameplayWorldRenderer.View(c.player.getEyePos(),f,new Vec3d(0,1,0),Math.toRadians(70));}
    public GameplayBlocks.Aim renderAim(){var v=view();return v==null?null:new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),v.origin(),v.forward(),4.5,true,-1,false);}
    public void tick(MinecraftClient c){if(closing||finished)return;try{
        if(result!=null){movement.suspend(c);blocks.suspend(c);if(written||failure.get()!=null){if(failure.get()!=null){result.addProperty("result","failed");result.addProperty("failure",failure.get());}finished=true;completed.accept(result.deepCopy());}return;}
        if(failure.get()!=null)throw new IllegalStateException(failure.get());if(!movement.ready()||!blocks.ready())return;if(begun==0)begin(c);requireOwner(c);
        long now=System.nanoTime();if(now-begun>65_000_000_000L||now-stageAt>14_000_000_000L)throw new IllegalStateException("Shape walking deadline stage="+stage+" index="+index+" movement="+movement.evidence(c));
        observe();var s=observed.get();if(s==null||now-s.at()>500_000_000L)return;ticks++;
        if(c.player.getAbilities().flying||s.flying()||c.player.isFallFlying())throw new IllegalStateException("Walking unexpectedly enabled flight");
        if(ladder){climb(c,s,now);return;}
        if(Math.abs(c.player.getZ())>.04||Math.abs(s.position().z)>.04)throw new IllegalStateException("Walking strayed from the controlled two-wide path");
        if(plates&&stage>=3){walkPlates(c,s,now);return;}
        switch(stage){
            case 0->{prepare(c);next(1,now);}
            case 1->{var p=placements.get(index);if(s.slot()!=0||c.player.getInventory().selectedSlot!=0||!s.item().equals("minecraft:"+p.item())||!Registries.ITEM.getId(c.player.getMainHandStack().getItem()).toString().equals(s.item())||Math.abs(MathHelper.wrapDegrees(s.yaw()-yaw))>.2||Math.abs(MathHelper.wrapDegrees(c.player.getYaw()-yaw))>.2)return;
                refreshPlacementAim(c);blocks.event(c,event(7,1));blocks.event(c,event(8,1));actionAt=now;next(2,now);}
            case 2->{if(s.at()<=actionAt||now-actionAt<300_000_000L||blocks.evidence(c).get("pending").getAsBoolean())return;
                for(int i=0;i<=index;i++){var p=placements.get(i);String id="minecraft:"+p.item();if(!(s.states().get(i).equals(id)||s.states().get(i).startsWith(id+"["))||!GameplayBlocks.stateName(c.world.getBlockState(p.cell())).equals(s.states().get(i)))throw new IllegalStateException("Walking fixture placement differs: "+s.states()+" controller="+blocks.evidence(c));}
                if(blocks.ownedBlocks().size()!=index+1)throw new IllegalStateException("Walking fixture ownership differs");index++;if(index<placements.size()){next(0,now);}else{index--;yaw=-90;key(c,'9');next(3,now);}}
            case 3->{if(Math.abs(MathHelper.wrapDegrees(s.yaw()+90))>.2)return;keys(c,c.player.getX()<1.05&&ticks%6==1?new int[]{'W'}:new int[0]);
                if(c.player.getX()>=1.05&&settled(c,s)){requireHeight(c,s,ground+.5,"bottom slab");slabVerified=true;point("standing_on_bottom_slab",c,s);next(4,now);}}
            case 4->{keys(c,c.player.getX()<1.95&&ticks%6==1?new int[]{'W'}:new int[0]);
                if(c.player.getX()>=1.95&&settled(c,s)){requireHeight(c,s,ground+1,"stair tread");stairVerified=true;point("standing_on_stair",c,s);keys(c);movement.suspend(c);key(c,'E');inventoryStart=s.position();next(5,now);}}
            case 5->{if(!HudVanillaUiAdapter.inventory(c.currentScreen))throw new IllegalStateException("Inventory did not open on stair");keys(c,ticks>=5&&ticks<=15?new int[]{'W'}:new int[0]);
                if(ticks>=24){if(inventoryStart.distanceTo(s.position())>.025||inventoryStart.distanceTo(c.player.getPos())>.025)throw new IllegalStateException("Inventory W moved off the stair");inventoryVerified=true;keys(c);key(c,'E');point("inventory_suppressed_on_stair",c,s);next(6,now);}}
            case 6->{keys(c,c.player.getX()>.2&&ticks%6==1?new int[]{'S'}:new int[0]);if(c.player.getX()<=.2&&settled(c,s)){requireHeight(c,s,ground,"ground after descent");descentVerified=true;point("descended_to_ground",c,s);yaw=90;next(7,now);}}
            case 7->{if(Math.abs(MathHelper.wrapDegrees(s.yaw()-90))>.2)return;keys(c,ticks%6==1?new int[]{'W'}:new int[0]);if(ticks>=48){if(c.player.getX()< -1.15||s.position().x< -1.15||c.player.getX()>-1.0||s.position().x>-1.0)throw new IllegalStateException("Fence did not stop normal walking at its actual narrow collision shape");requireHeight(c,s,ground,"fence stop");fenceVerified=true;point("stopped_by_fence",c,s);keys(c);jumpPeak=ground;next(8,now);}}
            case 8->{keys(c,ticks<=2?new int[]{0x20}:ticks<=20?new int[]{'W'}:new int[0]);jumpPeak=Math.max(jumpPeak,Math.min(c.player.getY(),s.position().y));if(c.player.getX()<-1.15||s.position().x<-1.15)throw new IllegalStateException("Ordinary jump crossed the 1.5-block fence");
                if(ticks>=32&&settled(c,s)){if(jumpPeak<ground+.7)throw new IllegalStateException("Fence check did not actually jump");requireHeight(c,s,ground,"fence landing");jumpVerified=true;point("fence_jump_blocked_and_landed",c,s);next(9,now);}}
            case 9,10,11,12->fenceRecovery(c,s,now);
            default->throw new IllegalStateException("Unknown shape-walking stage");
        }
    }catch(Exception e){complete(c,false,e.toString());}}
    // Run into the actual fence, then ask for movement in the other
    // direction while the original 500 ms timing window is still open.
    // The final turn uses the same held W throughout, with no new edge.
    private final JsonArray departures=new JsonArray();
    private long pressedAt,reverseAt;
    private double atFence;
    private JsonObject beforeReverse;
    private void fenceRecovery(MinecraftClient c,State s,long now){
        boolean turn=departures.size()==3;
        switch(stage){
            case 9 -> {
                if(ticks<14||!settled(c,s)||Math.abs(MathHelper.wrapDegrees(s.yaw()-90))>.2)return;
                if(s.position().x< -1.15||s.position().x> -1.0)throw new IllegalStateException("Lost fence contact");
                atFence=s.position().x;keys(c,'W');pressedAt=now;next(10,now);
            }
            case 10 -> {
                if(!turn)keys(c);
                if(now-pressedAt<235_000_000L)return;
                if(Math.abs(atFence-s.position().x)>.001||Math.abs(atFence-c.player.getX())>.001)
                    throw new IllegalStateException("Expected stationary contact while pressing into the fence");
                beforeReverse=movement.evidence(c);reverseAt=now;
                if(turn)yaw=-90;else keys(c,'S');
                next(11,now);
            }
            case 11 -> {
                if(!turn||c.player.getX()-atFence>.02)keys(c);
                if(s.at()<=reverseAt||s.position().x-atFence<.02||c.player.getX()-atFence<.02)return;
                keys(c);
                var after=movement.evidence(c);
                var p=new JsonObject();
                p.addProperty("action",turn?"turn":"reverse");
                p.addProperty("blocked_ms",(reverseAt-pressedAt)/1_000_000);
                p.addProperty("observed_ms",(s.at()-reverseAt)/1_000_000);
                p.addProperty("dx",s.position().x-atFence);
                for(var k:List.of("server_start_requests","server_start_publications","server_walk_publications"))
                    p.addProperty(k,after.get(k).getAsLong()-beforeReverse.get(k).getAsLong());
                departures.add(p);
                if(turn)complete(c,true,null);
                else next(12,now);
            }
            case 12 -> {
                if(ticks<9)return;
                keys(c,'W');
                if(ticks>=16&&settled(c,s)&&s.position().x<=-1.0){
                    keys(c);next(9,now);
                }
            }
        }
    }
    private void walkPlates(MinecraftClient c,State s,long now){
        if(Math.abs(MathHelper.wrapDegrees(s.yaw()+90))>.2)return;
        switch(stage){
            case 3->{
                if(!settled(c,s)||!platePair(c,s,false))return;
                requireHeight(c,s,ground,"starting ground");point("unpowered",c,s);next(4,now);
            }
            case 4->{
                keys(c,c.player.getX()<1.04&&ticks%6==1?new int[]{'W'}:new int[0]);
                if(c.player.getX()<1.04||!settled(c,s))return;
                requireHeight(c,s,ground+1.0/16,"carpet");
                if(!platePair(c,s,false))throw new IllegalStateException("Carpet walk unexpectedly powered a plate");
                point("carpet",c,s);next(5,now);
            }
            case 5->{
                keys(c,c.player.getX()<2.31&&ticks%6==1?new int[]{'W'}:new int[0]);
                if(c.player.getX()<2.31||!settled(c,s)||!platePair(c,s,true))return;
                requireHeight(c,s,ground,"plates");point("both_pressed",c,s);next(6,now);
            }
            case 6->{
                keys(c,c.player.getX()>.2&&ticks%6==1?new int[]{'S'}:new int[0]);
                if(c.player.getX()>.2||!settled(c,s)||!platePair(c,s,false))return;
                requireHeight(c,s,ground,"released ground");point("released",c,s);complete(c,true,null);
            }
            default->throw new IllegalStateException("Unexpected plate test stage");
        }
    }
    private boolean platePair(MinecraftClient c,State s,boolean pressed){
        String lamp="minecraft:redstone_lamp[lit="+pressed+"]";
        var expected=List.of(lamp,lamp,"minecraft:stone_pressure_plate[powered="+pressed+"]",
                "minecraft:light_weighted_pressure_plate[power="+(pressed?1:0)+"]",
                "minecraft:blue_carpet","minecraft:blue_carpet");
        if(!s.states().equals(expected))return false;
        for(int i=0;i<placements.size();i++){
            if(!expected.get(i).equals(GameplayBlocks.stateName(c.world.getBlockState(placements.get(i).cell()))))return false;
        }
        return true;
    }
    private static final String LADDER="minecraft:ladder[facing=west,waterlogged=false]";
    private void checkLadderCells(MinecraftClient c,State s,int count){
        var owned=blocks.ownedBlocks();
        if(owned.size()!=count)throw new IllegalStateException("Ladder ownership differs: "+owned);
        for(int i=0;i<count;i++){
            String expected=i<2?"minecraft:stone":LADDER;
            if(!expected.equals(s.states().get(i))||
                    !expected.equals(GameplayBlocks.stateName(c.world.getBlockState(placements.get(i).cell()))))
                throw new IllegalStateException("Ladder placement differs: "+s.states()+" controller="+blocks.evidence(c));
        }
    }
    private void climb(MinecraftClient c,State s,long now){
        var p=c.player;
        if(Math.abs(p.getZ())>.4||Math.abs(s.position().z)>.4||p.getX()>2.6||s.position().x>2.6)
            throw new IllegalStateException("Left the controlled ladder lane");
        if(stage==0){command(c,"gamemode survival");next(10,now);return;}
        boolean survival=s.survival()&&!p.isCreative()&&!p.isSpectator();
        if(stage==10){if(survival){prepare(c);next(1,now);}return;}
        if(!survival)throw new IllegalStateException("Left Survival during the climb");
        if(stage>=3)checkLadderCells(c,s,4);
        switch(stage){
            case 1->{
                var item="minecraft:"+placements.get(index).item();
                if(s.slot()!=0||p.getInventory().selectedSlot!=0||!s.item().equals(item)||
                        !Registries.ITEM.getId(p.getMainHandStack().getItem()).toString().equals(item)||
                        Math.abs(MathHelper.wrapDegrees(s.yaw()-yaw))>.2||
                        Math.abs(MathHelper.wrapDegrees(p.getYaw()-yaw))>.2)return;
                refreshPlacementAim(c);blocks.event(c,event(7,1));blocks.event(c,event(8,1));
                actionAt=now;next(2,now);
            }
            case 2->{
                if(s.at()<=actionAt||now-actionAt<300_000_000L||blocks.hasPendingAction())return;
                checkLadderCells(c,s,index+1);
                if(index+1<placements.size()){
                    index++;prepare(c);next(1,now);return;
                }
                // Spawn is exactly on a Z boundary. Walk slightly toward +Z,
                // keeping the player's floored feet in the one-wide ladder.
                yaw=-88;key(c,'9');next(3,now);
            }
            case 3->{
                if(Math.abs(MathHelper.wrapDegrees(s.yaw()-yaw))>.2||
                        Math.abs(MathHelper.wrapDegrees(p.getYaw()-yaw))>.2||s.slot()!=8||!settled(c,s))return;
                requireHeight(c,s,ground,"base before climb");point("wall_ready",c,s);keys(c,'W');next(4,now);
            }
            case 4->{
                if(Math.min(p.getY(),s.position().y)<ground+1.02)return;
                ladderPoint("climbed",c,s);climbVerified=true;
                keys(c,0x10);next(5,now);
            }
            case 5->{
                if(ticks<7||!p.isSneaking()||!s.sneaking()||Math.abs(p.getY()-s.position().y)>.015)return;
                ladderPoint("holding",c,s);heldHeight=p.getY();actionAt=s.at();next(6,now);
            }
            case 6->{
                if(!p.isSneaking()||!s.sneaking()||Math.abs(p.getY()-heldHeight)>.015||
                        Math.abs(s.position().y-heldHeight)>.015)
                    throw new IllegalStateException("Sneaking did not hold on the ladder");
                if(ticks<10||s.at()-actionAt<350_000_000L)return;
                ladderPoint("held",c,s);holdVerified=true;keys(c);next(7,now);
            }
            case 7->{
                if(p.isSneaking()||s.sneaking()||!settled(c,s))return;
                requireHeight(c,s,ground,"base after ladder descent");descentVerified=true;
                point("descended",c,s);complete(c,true,null);
            }
            default->throw new IllegalStateException("Unknown ladder stage");
        }
    }
    private void ladderPoint(String name,MinecraftClient c,State s){
        var upper=placements.get(3).cell();
        if(!upper.equals(c.player.getBlockPos())||!upper.equals(BlockPos.ofFloored(s.position()))||
                !c.player.isClimbing()||!s.climbing()||c.player.isOnGround()||s.grounded())
            throw new IllegalStateException("Client or server is not climbing the upper ladder at "+name);
        point(name,c,s);
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.player==null||c.world==null||!c.isIntegratedServerRunning()||c.getServer()==null)throw new IllegalStateException("Owned integrated client required");save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();ui=new HudVanillaUiAdapter(c,true,true);
        ground=movement.surface().heightAt(0,0);int y=(int)Math.rint(ground);if(Math.abs(ground-y)>1e-8||Math.abs(ground-movement.surface().heightAt(2.5,.5))>1e-8||Math.abs(ground-movement.surface().heightAt(-1.5,-.5))>1e-8)throw new IllegalStateException("Flat integer fixture ground required");
        if(ladder){
            for(int level=0;level<2;level++)placements.add(new Placement(new BlockPos(3,y+level,0),"stone",-90));
            for(int level=0;level<2;level++)placements.add(new Placement(new BlockPos(2,y+level,0),"ladder",-90));
            begun=stageAt=System.nanoTime();return;
        }
        if(plates){
            for(int z:new int[]{-1,0})placements.add(new Placement(new BlockPos(3,y,z),"redstone_lamp",-90));
            placements.add(new Placement(new BlockPos(2,y,-1),"stone_pressure_plate",-90));
            placements.add(new Placement(new BlockPos(2,y,0),"light_weighted_pressure_plate",-90));
            for(int z:new int[]{-1,0})placements.add(new Placement(new BlockPos(1,y,z),"blue_carpet",-90));
            begun=stageAt=System.nanoTime();return;
        }
        for(int z:new int[]{-1,0})placements.add(new Placement(new BlockPos(-2,y,z),"oak_fence",90));
        // The stair's high half faces the slab, giving two ordinary 0.5m steps.
        for(int z:new int[]{-1,0})placements.add(new Placement(new BlockPos(2,y,z),"oak_stairs",90));
        for(int z:new int[]{-1,0})placements.add(new Placement(new BlockPos(1,y,z),"oak_slab",-90));
        begun=stageAt=System.nanoTime();
    }
    private void prepare(MinecraftClient c){var p=placements.get(index);yaw=p.yaw();command(c,"item replace entity @s hotbar.0 with minecraft:"+p.item());key(c,'1');}
    private void refreshPlacementAim(MinecraftClient c){
        if(placements.isEmpty())return;
        var p=placements.get(index);var eye=c.player.getEyePos();
        boolean terrain=!ladder||index==0;
        // The second backing stone goes on the first one's top. Each
        // ladder goes on its support's exposed west face, not the ground.
        var target=terrain?new Vec3d(p.cell().getX()+.5,ground,p.cell().getZ()+.5)
                :index==1?new Vec3d(3.5,ground+1,.5):new Vec3d(3,p.cell().getY()+.5,.5);
        var delta=target.subtract(eye);
        if(delta.length()>4.5)throw new IllegalStateException("Walking fixture placement outside reach");
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),
                4.5,true,terrain?delta.length():-1,terrain));
    }
    private static boolean settled(MinecraftClient c,State s){return c.player.isOnGround()&&s.grounded()&&c.player.getVelocity().horizontalLength()<.004&&s.velocity().horizontalLength()<.004&&c.player.getPos().distanceTo(s.position())<.04;}
    private void requireHeight(MinecraftClient c,State s,double y,String name){double support=blocks.groundForFeet(c.world,c.player.getX(),c.player.getY(),c.player.getZ(),.3);if(Math.abs(c.player.getY()-y)>.015||Math.abs(s.position().y-y)>.015||Math.abs(support-y)>.015||Math.abs(s.support()-y)>.015)throw new IllegalStateException(name+" feet/support differ: client="+c.player.getY()+" server="+s.position().y+" support="+support+" server_support="+s.support());}
    private void point(String name,MinecraftClient c,State s){var p=new JsonObject();p.addProperty("stage",name);p.add("client_position",json(c.player.getPos()));p.add("server_position",json(s.position()));p.addProperty("client_grounded",c.player.isOnGround());p.addProperty("server_grounded",s.grounded());p.addProperty("client_support_y",blocks.groundForFeet(c.world,c.player.getX(),c.player.getY(),c.player.getZ(),.3));p.addProperty("server_support_y",s.support());if(ladder){
            p.addProperty("survival",s.survival()&&!c.player.isCreative()&&!c.player.isSpectator());
            p.addProperty("client_climbing",c.player.isClimbing());p.addProperty("server_climbing",s.climbing());
            p.addProperty("client_sneaking",c.player.isSneaking());p.addProperty("server_sneaking",s.sneaking());
        }
        if(plates){var states=new JsonArray();s.states().forEach(states::add);p.add("blocks",states);}
        points.add(p);
    }
    private void observe(){if(!observing.compareAndSet(false,true))return;server.execute(()->{try{if(closing||finished)return;var p=server.getPlayerManager().getPlayer(playerId);if(!server.isOnThread()||p==null||p.getWorld()!=server.getOverworld()||!save.saveName().equals(server.getSaveProperties().getLevelName()))throw new IllegalStateException("Shape walking server owner changed");var states=new ArrayList<String>();for(var placement:placements)states.add(GameplayBlocks.stateName(server.getOverworld().getBlockState(placement.cell())));observed.set(new State(System.nanoTime(),p.getPos(),p.getVelocity(),p.getYaw(),p.isOnGround(),p.getAbilities().flying,Registries.ITEM.getId(p.getMainHandStack().getItem()).toString(),p.getInventory().selectedSlot,List.copyOf(states),blocks.groundForFeet(server.getOverworld(),p.getX(),p.getY(),p.getZ(),.3),
                ladder&&p.interactionManager.getGameMode().getName().equals("survival"),ladder&&p.isClimbing(),ladder&&p.isSneaking()));}catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}});}
    private void requireOwner(MinecraftClient c){if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())throw new IllegalStateException("Shape walking fixture owner changed");}
    private void next(int value,long now){stage=value;stageAt=now;ticks=0;}
    private void keys(MinecraftClient c,int... values){var desired=new HashSet<Integer>();for(int v:values)desired.add(v);for(int v:new HashSet<>(held))if(!desired.contains(v)){movement.event(c,event(2,v),System.nanoTime());held.remove(v);}for(int v:desired)if(held.add(v))movement.event(c,event(1,v),System.nanoTime());}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++sequence,System.currentTimeMillis(),kind,code,0,0,0);}
    private void command(MinecraftClient c,String command){keys(c);movement.suspend(c);key(c,0xbf);if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("Shape walking chat absent");command.codePoints().forEach(cp->ui.apply(c,event(9,cp)));if(!ui.chatText(c).equals("/"+command))throw new IllegalStateException("Shape walking chat differs");ui.apply(c,event(10,13));ui.apply(c,event(11,13));if(c.currentScreen!=null)throw new IllegalStateException("Command did not submit");commands.add("/"+command);}
    private void complete(MinecraftClient c,boolean passed,String error){if(result!=null||finished)return;try{keys(c);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}catch(Exception e){passed=false;error=e.toString();}var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_shape_walking_fixture_v1");j.addProperty("mode",ladder?"shape-walking-ladder":plates?"shape-walking-plates":"shape-walking");
        if(ladder){j.addProperty("climb_verified",climbVerified);j.addProperty("sneak_hold_verified",holdVerified);}
        j.addProperty("result",passed?"passed":"failed");j.addProperty("failure",error);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",playerId==null?null:playerId.toString());j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);j.addProperty("velocity_writes_used",false);j.addProperty("block_state_writes_used",false);j.addProperty("slab_walking_verified",slabVerified);j.addProperty("stair_walking_verified",stairVerified);j.addProperty("inventory_suppression_verified",inventoryVerified);j.addProperty("descent_verified",descentVerified);j.addProperty("fence_blocking_verified",fenceVerified);j.addProperty("fence_jump_blocked_verified",jumpVerified);j.add("fence_departures",departures);j.addProperty("jump_peak_y",jumpPeak);j.addProperty("ground_y",ground);j.addProperty("stage",stage);j.addProperty("elapsed_ms",begun==0?0:(System.nanoTime()-begun)/1_000_000);j.addProperty("scripted_view_writes",viewWrites);var a=new JsonArray();points.forEach(a::add);j.add("positions",a);a=new JsonArray();commands.forEach(a::add);j.add("submitted_commands",a);j.add("movement",movement.evidence(c));j.add("blocks",blocks.evidence(c));result=j;pendingResult.set(j.deepCopy());}
    private static JsonObject json(Vec3d v){var j=new JsonObject();j.addProperty("x",v.x);j.addProperty("y",v.y);j.addProperty("z",v.z);return j;}
    private void writeLoop(){long seq=0;try{while(!closing){var proof=pendingResult.getAndSet(null);if(proof!=null){Files.writeString(directory.resolve("gameplay-shape-walking-fixture.json"),proof.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);written=true;}var j=new JsonObject();j.addProperty("schema",1);j.addProperty("source_kind","standalone_hud_physical_view_fixture");j.addProperty("run",identity.run());j.addProperty("patch_run",movement.surface().run());j.addProperty("patch_sha256",movement.surface().sha256());j.addProperty("target_pid",identity.targetPid());j.addProperty("target_start_filetime",Long.toUnsignedString(identity.targetStart()));j.addProperty("seq",++seq);j.addProperty("utc_ms",System.currentTimeMillis());double a=Math.toRadians(yaw);j.add("forward",json(new Vec3d(-Math.sin(a),-Math.cos(a),0)));j.add("up",json(new Vec3d(0,0,1)));Path temp=directory.resolve("host-view-fixture.tmp");Files.writeString(temp,j.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);if(HudFixtureCameraFiles.replace(temp,directory.resolve("host-view.json")))viewWrites++;Thread.sleep(25);}}catch(Exception e){failure.compareAndSet(null,e.toString());}}
    public void close(){if(closing)return;closing=true;var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player){keys(c);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}}
}

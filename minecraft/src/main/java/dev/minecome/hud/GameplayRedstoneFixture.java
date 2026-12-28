package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayBlocksPalette;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.*;
import net.minecraft.world.World;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** Isolated two-launch Play test. Only item supplies use chat commands.
 * All placement, presses and mining go through the normal button edges.
 * The integrated server observer never writes blocks or schedules ticks. */
final class GameplayRedstoneFixture {
    private static final BlockPos LAMP=new BlockPos(2,64,0),WALL=LAMP.west(),FLOOR=LAMP.south(),SOURCE=LAMP.north();
    private static final BlockPos TOP=LAMP.up();
    private static final BlockPos REMOTE=SOURCE.north(),NEAR_WIRE=SOURCE.up(),FAR_WIRE=REMOTE.up();
    private static final List<BlockPos> CELLS=List.of(LAMP,WALL,FLOOR,SOURCE,TOP,REMOTE,NEAR_WIRE,FAR_WIRE);
    private static final Vec3d EAST=new Vec3d(1,0,0),FACE=new Vec3d(2,64.5,.5),GAP=new Vec3d(2,64.5,.12);
    private static final Vec3d PAD=new Vec3d(2.5,64.05,1.5),POWER=Vec3d.ofCenter(SOURCE);
    private static final Vec3d HANDLE=new Vec3d(2.5,65.18,.5),GROUND_HANDLE=new Vec3d(2.5,64.18,-.5);
    private static final String AIR="minecraft:air",BLOCK="minecraft:redstone_block";
    private static final String DARK="minecraft:redstone_lamp[lit=false]",LIT="minecraft:redstone_lamp[lit=true]";
    private static final String OAK="minecraft:oak_button[face=wall,facing=west,powered=";
    private static final String STONE="minecraft:stone_button[face=floor,facing=east,powered=";
    private static final String LEVER="minecraft:lever[face=floor,facing=east,powered=";
    private static final String OFF=LEVER+"false]",ON=LEVER+"true]",OAK_UP=OAK+"false]",STONE_UP=STONE+"false]";
    private static final Vec3d DUST=new Vec3d(2.5,65.03,-1.5);
    private static final String BASE="minecraft:stone",CROSS="minecraft:redstone_wire[east=side,north=side,power=0,south=side,west=side]";
    private static final String DOT=CROSS.replace("side","none");
    private static String line(int power){return "minecraft:redstone_wire[east=none,north=side,power="+power+",south=side,west=none]";}
    private static final List<String> EMPTY=List.of(AIR,AIR,AIR,AIR,AIR),SAVED=List.of(LIT,OAK_UP,STONE_UP,BASE,ON,LIT,line(15),line(14));
    private record State(long at,int tick,int slot,String item,List<String> states,boolean powered,boolean remotePowered,Direction facing){}
    private record Sample(String name,HudReadback.Completed frame){}
    private final String mode;
    private final boolean resume;
    private final Repeaters gates;
    private final Entrances entrances;
    private final Doors doors;
    private final List<BlockPos> cells;
    private volatile Vec3d heading=EAST;
    private final GameplayBlocks blocks;
    private final GameplayMovement movement;
    private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;
    private final Path directory,witness;
    private final Consumer<JsonObject> completed;
    private final AtomicReference<State> observed=new AtomicReference<>();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final AtomicBoolean reading=new AtomicBoolean();
    private final AtomicReference<JsonObject> report=new AtomicReference<>();
    private final ArrayBlockingQueue<Sample> samples=new ArrayBlockingQueue<>(3);
    private final Map<String,JsonObject> images=new ConcurrentHashMap<>();
    private final Set<String> requested=new LinkedHashSet<>();
    private final List<String> commands=new ArrayList<>();
    private final JsonArray steps=new JsonArray();
    private volatile boolean stopping,written;
    private Object player,world;
    private UUID playerId;
    private MinecraftServer server;
    private HudVanillaUiAdapter ui;
    private Vec3d focus=FACE;
    private long sequence,entered;
    private int stage,buttons,states,leverStates,wireStates,repeaterStates;
    private String capture;
    private BlockPos outline;
    private boolean done,gapVerified;

    GameplayRedstoneFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!Set.of("redstone","redstone-resume","redstone-gates","redstone-gates-resume","redstone-access","redstone-access-resume",
                "redstone-doors","redstone-doors-resume").contains(mode)||!Boolean.getBoolean("minecome.gameplayStandalone")||
                !Boolean.getBoolean("minecome.gameplayWorldBlocks"))throw new IllegalArgumentException("Standalone redstone fixture required");
        this.mode=mode;resume=mode.endsWith("-resume");this.blocks=blocks;this.movement=movement;
        gates=mode.startsWith("redstone-gates")?new Repeaters():null;
        entrances=mode.startsWith("redstone-access")?new Entrances():null;
        doors=mode.startsWith("redstone-doors")?new Doors():null;
        cells=doors!=null?doors.positions:entrances!=null?entrances.positions:gates==null?CELLS:gates.positions;
        this.save=save;this.identity=identity;this.directory=directory.toRealPath();this.completed=completed;
        save.verifyOwnership();
        witness=save.directory().resolve(doors!=null?"minecome-doors-fixture.json":
                entrances!=null?"minecome-entrances-fixture.json":gates==null?"minecome-redstone-fixture.json":"minecome-repeaters-fixture.json");
        if(Files.exists(directory.resolve("host-view.json"))||Files.exists(directory.resolve("gameplay-redstone-fixture.json")))
            throw new IOException("Reused redstone evidence directory");
        if(resume){
            if(save.newlyCreated()||!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>4096)
                throw new IOException("Missing redstone checkpoint");
            var saved=JsonParser.parseString(Files.readString(witness)).getAsJsonObject();
            if(!save.id().toString().equals(saved.get("world_id").getAsString()))throw new IOException("Foreign redstone checkpoint");
            playerId=UUID.fromString(saved.get("player_id").getAsString());
        }else if(!save.newlyCreated()||Files.exists(witness,LinkOption.NOFOLLOW_LINKS))throw new IOException("New redstone test save required");
        var worker=new Thread(this::writeLoop,"MineComeRedstoneEvidence");worker.setDaemon(true);worker.start();
    }
    void beforeTick(MinecraftClient c){
        if(!stopping&&player!=null&&report.get()==null)movement.authority(c,System.nanoTime(),true);
    }
    GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();
        if(player==null||player!=c.player||stopping||done)return null;
        var eye=c.player.getEyePos();var f=focus.subtract(eye).normalize();
        return new GameplayWorldRenderer.View(eye,f,f.crossProduct(new Vec3d(0,1,0)).crossProduct(f).normalize(),Math.toRadians(70));
    }
    GameplayBlocks.Aim renderAim(){return view()==null?null:aim(MinecraftClient.getInstance(),focus,false);}
    private static GameplayBlocks.Aim aim(MinecraftClient c,Vec3d target,boolean terrain){
        var eye=c.player.getEyePos();var d=target.subtract(eye);
        if(d.length()<=0||d.length()>4.5)throw new IllegalStateException("Redstone aim outside reach");
        return new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,d.normalize(),4.5,true,terrain?d.length():-1,terrain);
    }
    private void begin(MinecraftClient c){
        if(!c.isOnThread()||!c.isIntegratedServerRunning()||c.getServer()==null||c.player==null||c.world==null||
                !c.player.isCreative()||resume&&!c.player.getUuid().equals(playerId))throw new IllegalStateException("Expected owned Creative player");
        server=c.getServer();player=c.player;world=c.world;playerId=c.player.getUuid();ui=new HudVanillaUiAdapter(c,true,true);
        for(var pos:cells)if(Math.abs(movement.surface().heightAt(pos.getX()+.5,pos.getZ()+.5)-64)>.0001)
            throw new IllegalStateException("Flat test surface required");
        if(entrances!=null)entrances.verifyRegistry();
        if(doors!=null)doors.verifyRegistry();
        for(var block:Registries.BLOCK){
            if(block instanceof ButtonBlock)buttons++;
            else if(block!=Blocks.LEVER&&block!=Blocks.REDSTONE_BLOCK&&block!=Blocks.REDSTONE_LAMP&&block!=Blocks.REDSTONE_WIRE&&block!=Blocks.REPEATER)continue;
            if(!GameplayBlocksPalette.supportsBlock(Registries.BLOCK.getId(block).toString()))throw new IllegalStateException("Missing redstone item");
            for(var state:block.getStateManager().getStates()){
                if(state.getRenderType()!=BlockRenderType.MODEL||!GameplayBlocksPalette.supportsState(GameplayBlocks.stateName(state)))
                    throw new IllegalStateException("Unrenderable redstone state "+state);
                if(block==Blocks.REPEATER){
                    if(state.getOutlineShape(c.world,TOP).isEmpty()||state.getCollisionShape(c.world,TOP).isEmpty())
                        throw new IllegalStateException("Missing repeater outline or collision "+state);
                    repeaterStates++;
                }
                if(block==Blocks.LEVER||block==Blocks.REDSTONE_WIRE){
                    if(state.getOutlineShape(c.world,TOP).isEmpty()||!state.getCollisionShape(c.world,TOP).isEmpty())
                        throw new IllegalStateException("Redstone outline or collision differs "+state);
                    if(block==Blocks.LEVER)leverStates++;else wireStates++;
                }
                states++;
            }
        }
        if(buttons!=13||leverStates!=24||wireStates!=1296||repeaterStates!=64||states!=1699)throw new IllegalStateException("Unexpected installed redstone state count");
        entered=System.nanoTime();
    }
    void tick(MinecraftClient c){
        if(stopping||done)return;
        if(report.get()!=null){
            if(!written&&failure.get()==null)return;
            var proof=report.get().deepCopy();
            if(failure.get()!=null){proof.addProperty("failure",failure.get());proof.addProperty("result","failed");}
            done=true;completed.accept(proof);return;
        }
        try{
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(!blocks.ready()||!movement.ready())return;
            if(player==null)begin(c);
            if(!c.isOnThread()||c.player!=player||c.world!=world||c.getServer()!=server||!c.isIntegratedServerRunning())
                throw new IllegalStateException("Redstone client ownership changed");
            var now=System.nanoTime();var state=observed.get();observe();
            if(now-entered>9_000_000_000L)throw new IllegalStateException("Redstone stage "+stage+" timed out, server="+state+" controller="+blocks.evidence(c));
            if(state==null||state.at()<=entered||now-state.at()>500_000_000L||c.currentScreen!=null||
                    blocks.hasPendingAction()||!read(c.world).equals(state.states())||
                    state.slot()!=c.player.getInventory().selectedSlot||!state.item().equals(Registries.ITEM.getId(c.player.getMainHandStack().getItem()).getPath()))return;
            if(doors!=null)doors.tick(c,state);
            else if(entrances!=null)entrances.tick(c,state);
            else if(gates!=null)gates.tick(c,state);
            else if(resume)reopen(c,state);else build(c,state);
        }catch(Exception e){finish(c,e.toString());}
    }
    private void build(MinecraftClient c,State s){
        var wall=List.of(DARK,OAK_UP,AIR,AIR,AIR);
        var both=List.of(DARK,OAK_UP,STONE_UP,AIR,AIR);
        switch(stage){
            case 0->{if(matches(s,EMPTY,false))supply(c,"redstone_lamp");}
            case 1->{if(holding(s,"redstone_lamp"))click(c,1,Vec3d.ofBottomCenter(LAMP),true);}
            case 2->{if(matches(s,List.of(DARK,AIR,AIR,AIR,AIR),false))supply(c,"oak_button");}
            case 3->{if(holding(s,"oak_button"))click(c,1,FACE,false);}
            case 4->{
                if(!matches(s,wall,false)||!image("wall",FACE,WALL,s))return;
                verifyGap(c);click(c,1,FACE,false);
            }
            case 5->{if(matches(s,List.of(LIT,OAK+"true]",AIR,AIR,AIR),true)&&image("pressed",FACE,WALL,s))next();}
            case 6->{if(matches(s,wall,false)&&image("released",FACE,WALL,s))supply(c,"stone_button");}
            case 7->{if(holding(s,"stone_button"))click(c,1,Vec3d.ofBottomCenter(FLOOR),true);}
            case 8->{if(matches(s,both,false)&&image("floor",PAD,FLOOR,s))click(c,1,PAD,false);}
            case 9->{if(matches(s,List.of(LIT,OAK_UP,STONE+"true]",AIR,AIR),true)&&image("floor_pressed",PAD,FLOOR,s))next();}
            case 10->{if(matches(s,both,false))supply(c,"redstone_block");}
            case 11->{if(holding(s,"redstone_block"))click(c,1,Vec3d.ofBottomCenter(SOURCE),true);}
            case 12->{if(matches(s,List.of(LIT,OAK_UP,STONE_UP,BLOCK,AIR),true)&&image("powered",POWER,SOURCE,s))supply(c,"lever");}
            case 13->{if(holding(s,"lever"))click(c,1,Vec3d.ofBottomCenter(TOP),false);}
            // Keep the light, camera and held item constant to isolate the moving handle.
            case 14->{if(matches(s,List.of(LIT,OAK_UP,STONE_UP,BLOCK,OFF),true)&&image("lever_off",HANDLE,TOP,s))click(c,1,HANDLE,false);}
            case 15->{
                if(!matches(s,List.of(LIT,OAK_UP,STONE_UP,BLOCK,ON),true)||!image("lever_on",HANDLE,TOP,s))return;
                var proof=blocks.evidence(c);
                if(proof.get("button_presses").getAsInt()!=2||proof.get("lever_toggles").getAsInt()!=1||
                        images.get("lever_on").get("world_sha256").equals(images.get("lever_off").get("world_sha256"))||
                        images.get("pressed").get("world_sha256").equals(images.get("wall").get("world_sha256"))||
                        images.get("pressed").get("world_sha256").equals(images.get("released").get("world_sha256")))
                    throw new IllegalStateException("Missing switch confirmation or model change");
                click(c,0,POWER,false);
            }
            // Replace the independent source with a stone base. The second lamp
            // is two cells away from the switch and supports the far dust.
            case 16->{if(matches(s,List.of(LIT,OAK_UP,STONE_UP,AIR,ON),true))supply(c,"redstone_lamp");}
            case 17->{if(holding(s,"redstone_lamp"))click(c,1,Vec3d.ofBottomCenter(REMOTE),true);}
            case 18->{if(matches(s,List.of(LIT,OAK_UP,STONE_UP,AIR,ON,DARK,AIR,AIR),true))supply(c,"stone");}
            case 19->{if(holding(s,"stone"))click(c,1,Vec3d.ofBottomCenter(SOURCE),true);}
            case 20->{if(matches(s,List.of(LIT,OAK_UP,STONE_UP,BASE,ON,DARK,AIR,AIR),true))supply(c,"redstone");}
            case 21->{if(holding(s,"redstone"))click(c,1,Vec3d.ofBottomCenter(FAR_WIRE),false);}
            case 22->{if(matches(s,List.of(LIT,OAK_UP,STONE_UP,BASE,ON,DARK,AIR,CROSS),true)){key(c,'9');next();}}
            case 23->{if(s.slot()==8&&s.item().equals("air")&&image("wire_cross",DUST,FAR_WIRE,s))click(c,1,DUST,false);}
            case 24->{if(matches(s,List.of(LIT,OAK_UP,STONE_UP,BASE,ON,DARK,AIR,DOT),true)&&image("wire_dot",DUST,FAR_WIRE,s))click(c,1,DUST,false);}
            case 25->{if(matches(s,List.of(LIT,OAK_UP,STONE_UP,BASE,ON,DARK,AIR,CROSS),true))next();}
            // Switch from an empty hand and click in the very same tick.
            // Vanilla has not sent the new selected slot to the server yet.
            // The wire also reaches power 15 before its first observation.
            case 26->{
                if(s.slot()!=8||!s.item().equals("air"))throw new IllegalStateException("Expected empty ninth slot");
                key(c,'1');
                if(c.player.getInventory().selectedSlot!=0||!c.player.getMainHandStack().isOf(net.minecraft.item.Items.REDSTONE))
                    throw new IllegalStateException("Dust slot did not change before click");
                click(c,1,Vec3d.ofBottomCenter(NEAR_WIRE),false);
            }
            case 27->{if(matches(s,SAVED,true)&&image("wire_power",DUST,FAR_WIRE,s))click(c,1,HANDLE,false);}
            case 28->{if(matches(s,List.of(DARK,OAK_UP,STONE_UP,BASE,OFF,DARK,line(0),line(0)),false)&&image("wire_dark",DUST,FAR_WIRE,s))click(c,1,HANDLE,false);}
            case 29->{if(matches(s,SAVED,true)&&image("wire_saved",DUST,FAR_WIRE,s))supply(c,"lever");}
            case 30->{if(matches(s,SAVED,true)&&holding(s,"lever"))finish(c,null);}
            default->throw new IllegalStateException("Invalid redstone creation stage");
        }
    }
    private void reopen(MinecraftClient c,State s){
        switch(stage){
            case 0->{
                if(!matches(s,SAVED,true)||!holding(s,"lever")||!movement.evidence(c).get("resume_position_restored").getAsBoolean()||
                        !image("resumed",DUST,FAR_WIRE,s))return;
                click(c,0,POWER,false);
            }
            case 1->{if(matches(s,List.of(LIT,OAK_UP,STONE_UP,AIR,ON,DARK,AIR,CROSS),true)&&image("wire_detached",DUST,FAR_WIRE,s))click(c,0,Vec3d.ofCenter(REMOTE),false);}
            case 2->{if(matches(s,List.of(LIT,OAK_UP,STONE_UP,AIR,ON),true)&&image("lever_power",HANDLE,TOP,s))click(c,1,HANDLE,false);}
            case 3->{if(matches(s,List.of(DARK,OAK_UP,STONE_UP,AIR,OFF),false)&&image("unpowered",HANDLE,TOP,s))click(c,1,Vec3d.ofBottomCenter(SOURCE),true);}
            case 4->{if(matches(s,List.of(DARK,OAK_UP,STONE_UP,OFF,OFF),false)&&image("ground_lever",GROUND_HANDLE,SOURCE,s))click(c,1,GROUND_HANDLE,false);}
            case 5->{if(matches(s,List.of(LIT,OAK_UP,STONE_UP,ON,OFF),true)&&image("ground_power",GROUND_HANDLE,SOURCE,s))click(c,0,GROUND_HANDLE,false);}
            case 6->{if(matches(s,List.of(DARK,OAK_UP,STONE_UP,AIR,OFF),false)&&image("ground_removed",PAD,FLOOR,s))click(c,0,PAD,false);}
            case 7->{if(matches(s,List.of(DARK,OAK_UP,AIR,AIR,OFF),false))click(c,1,HANDLE,false);}
            case 8->{
                if(!matches(s,List.of(LIT,OAK_UP,AIR,AIR,ON),true)||!image("lever_relit",HANDLE,TOP,s))return;
                // Breaking the lamp must also detach its powered lever and its wall button.
                verifyGap(c);click(c,0,GAP,false);
            }
            case 9->{if(matches(s,EMPTY,false)&&image("cleared",FACE,null,s))finish(c,null);}
            default->throw new IllegalStateException("Invalid redstone reopen stage");
        }
    }
    /** Two vanilla repeaters, one driving a lamp and one locking the first.
     * The eastward input is switched off before save. The only remaining
     * power source is on the northward locking line. */
    private final class Repeaters {
        private final BlockPos lamp=new BlockPos(3,65,1),main=lamp.west(),lever=main.west();
        private final BlockPos side=main.south(),battery=side.south();
        private final List<BlockPos> positions=List.of(lamp,main,lever,side,battery,
                lamp.down(),main.down(),lever.down(),side.down(),battery.down());
        private final List<BlockPos> order=List.of(lamp,battery,side,main,lever);
        private final Vec3d dial=new Vec3d(2.5,65.06,1.5),handle=new Vec3d(1.5,65.17,1.5);
        private final Vec3d sourceBase=new Vec3d(2.25,64,3.25);
        private int lockedAt=-1,heldTicks;
        private boolean groundRefused;
        private String gate(int delay,boolean locked,boolean powered){
            return "minecraft:repeater[delay="+delay+",facing=west,locked="+locked+",powered="+powered+"]";
        }
        private String lock(boolean on){
            return "minecraft:repeater[delay=1,facing=south,locked=false,powered="+on+"]";
        }
        private boolean circuit(State s,String output,String diode,String input,String latch,String source,
                                String outBase,String mainBase,String inBase,String sideBase,String powerBase){
            var wanted=List.of(output,diode,input,latch,source,outBase,mainBase,inBase,sideBase,powerBase);
            if(!s.states().equals(wanted)||s.powered()!=output.equals(LIT))return false;
            var owned=blocks.ownedBlocks();
            for(int i=0;i<positions.size();i++)
                if(owned.contains(positions.get(i))==wanted.get(i).equals(AIR))return false;
            return owned.size()==wanted.stream().filter(v->!v.equals(AIR)).count();
        }
        private boolean assembled(State s,int delay,boolean powered,String input,String latch,boolean batteryPresent){
            return circuit(s,powered?LIT:DARK,gate(delay,latch.equals(lock(true)),powered),
                    input,latch,batteryPresent?BLOCK:AIR,BASE,BASE,BASE,BASE,BASE);
        }
        private boolean held(State s){
            if(!assembled(s,4,true,OFF,lock(true),true)){lockedAt=-1;return false;}
            if(lockedAt<0)lockedAt=s.tick();
            heldTicks=s.tick()-lockedAt;
            return heldTicks>=12;
        }
        private boolean facing(MinecraftClient c,State s,Direction direction){
            return c.player.getHorizontalFacing()==direction&&s.facing()==direction;
        }
        void tick(MinecraftClient c,State s){
            if(resume){restore(c,s);return;}
            switch(stage){
                case 0->{if(blocks.ownedCount()==0)supply(c,"stone");}
                case 1,2,3,4,5->{
                    if(!holding(s,"stone")||blocks.ownedCount()!=stage-1)return;
                    var p=order.get(stage-1);
                    click(c,1,p.equals(battery)?sourceBase:Vec3d.ofBottomCenter(p.down()),true);
                }
                case 6->{if(circuit(s,AIR,AIR,AIR,AIR,AIR,BASE,BASE,BASE,BASE,BASE))supply(c,"redstone_lamp");}
                case 7->{if(holding(s,"redstone_lamp"))click(c,1,Vec3d.ofBottomCenter(lamp),false);}
                case 8->{if(s.states().getFirst().equals(DARK))supply(c,"redstone_block");}
                case 9->{if(holding(s,"redstone_block"))click(c,1,Vec3d.ofBottomCenter(battery),false);}
                case 10->{if(s.states().get(4).equals(BLOCK))supply(c,"repeater");}
                case 11->{
                    if(!holding(s,"repeater")||!facing(c,s,Direction.EAST))return;
                    if(!groundRefused){
                        // Height samples are walkable but cannot carry a redstone circuit.
                        blocks.aim(aim(c,new Vec3d(2.5,64,-1.5),true));
                        blocks.event(c,input(7,1));blocks.event(c,input(8,1));
                        var result=blocks.evidence(c).get("last_result").getAsString();
                        if(!"repeater_requires_owned_support".equals(result)||blocks.hasPendingAction()||blocks.ownedCount()!=7)
                            throw new IllegalStateException("Unexpected bare-ground attempt "+result);
                        groundRefused=true;
                        return;
                    }
                    click(c,1,Vec3d.ofBottomCenter(main),false);
                }
                case 12,13,14,15,16,17,18->{
                    int delay=(stage-12)%4+1;
                    if(!assembled(s,delay,false,AIR,AIR,true))return;
                    if(stage<=16&&!image(stage==16?"wrapped":"delay_"+delay,dial,main,s))return;
                    click(c,1,dial,false);
                }
                case 19->{if(assembled(s,4,false,AIR,AIR,true))supply(c,"lever");}
                case 20->{if(holding(s,"lever"))click(c,1,Vec3d.ofBottomCenter(lever),false);}
                case 21->{if(assembled(s,4,false,OFF,AIR,true)&&image("idle",dial,main,s))click(c,1,handle,false);}
                case 22->{
                    if(!assembled(s,4,true,ON,AIR,true)||!image("driving",dial,main,s))return;
                    heading=new Vec3d(0,0,-1);supply(c,"repeater");
                }
                case 23->{
                    if(holding(s,"repeater")&&facing(c,s,Direction.NORTH))click(c,1,new Vec3d(2.08,65,2.86),false);
                }
                case 24->{if(assembled(s,4,true,ON,lock(true),true)&&image("locked",dial,main,s))click(c,1,handle,false);}
                case 25->{if(held(s)&&image("held",dial,main,s))finish(c,null);}
                default->throw new IllegalStateException("Unknown repeater stage");
            }
        }
        private void restore(MinecraftClient c,State s){
            switch(stage){
                case 0->{
                    if(!held(s)||!holding(s,"repeater")||!movement.evidence(c).get("resume_position_restored").getAsBoolean()||
                            !image("resumed",dial,main,s))return;
                    click(c,0,Vec3d.ofCenter(battery),false);
                }
                case 1->{
                    if(assembled(s,4,false,OFF,lock(false),false)&&image("unlocked",dial,main,s))
                        click(c,0,Vec3d.ofCenter(lever.down()),false);
                }
                case 2->{
                    if(circuit(s,DARK,gate(4,false,false),AIR,lock(false),AIR,BASE,BASE,AIR,BASE,BASE))
                        click(c,0,Vec3d.ofCenter(main.down()),false);
                }
                case 3->{
                    if(circuit(s,DARK,AIR,AIR,lock(false),AIR,BASE,AIR,AIR,BASE,BASE)&&
                            image("detached",new Vec3d(2.5,65.06,2.5),side,s))
                        click(c,0,Vec3d.ofCenter(side.down()),false);
                }
                case 4->{
                    if(circuit(s,DARK,AIR,AIR,AIR,AIR,BASE,AIR,AIR,AIR,BASE))
                        click(c,0,sourceBase.add(0,.5,0),false);
                }
                case 5->{if(blocks.ownedCount()==2)click(c,0,Vec3d.ofCenter(lamp),false);}
                case 6->{if(blocks.ownedCount()==1)click(c,0,Vec3d.ofCenter(lamp.down()),false);}
                case 7->{if(circuit(s,AIR,AIR,AIR,AIR,AIR,AIR,AIR,AIR,AIR,AIR)&&image("cleared",dial,null,s))finish(c,null);}
                default->throw new IllegalStateException("Unknown repeater resume stage");
            }
        }
    }
    private boolean owns(State s,boolean power,String... wanted){
        if(!s.states().equals(List.of(wanted))||s.powered()!=power)return false;
        var owned=blocks.ownedBlocks();
        int count=0;
        for(int i=0;i<cells.size();i++){
            boolean present=!wanted[i].equals(AIR);
            if(owned.contains(cells.get(i))!=present)return false;
            if(present)count++;
        }
        return owned.size()==count;
    }
    /** East-facing placement on flat sampled ground. The same ray hits
     * the horizontal trapdoor and its upright panel at the far hinge. */
    private final class Entrances {
        private final BlockPos gate=LAMP,oak=REMOTE,iron=FLOOR,battery=iron.south();
        private final List<BlockPos> positions=List.of(iron,oak,gate,battery);
        private final Vec3d gateRay=Vec3d.ofCenter(gate);
        private final Vec3d oakRay=new Vec3d(2.92,64.1,-1.5),ironRay=new Vec3d(2.92,64.1,1.5);
        private final String closed="minecraft:oak_fence_gate[facing=east,in_wall=false,open=false,powered=false]";
        private final String open=closed.replace("open=false","open=true");
        private final String down="minecraft:oak_trapdoor[facing=west,half=bottom,open=false,powered=false,waterlogged=false]";
        private final String up=down.replace("open=false","open=true");
        private final String shut=down.replace("oak","iron"),raised=up.replace("oak","iron").replace("powered=false","powered=true");
        private int dry,wet;

        void verifyRegistry(){
            for(var block:Registries.BLOCK){
                if(!(block instanceof FenceGateBlock||block instanceof TrapdoorBlock))continue;
                var id=Registries.BLOCK.getId(block).toString();
                if(!GameplayBlocksPalette.supportsBlock(id))throw new IllegalStateException("Unsupported entrance "+id);
                for(var state:block.getStateManager().getStates()){
                    boolean water=block instanceof TrapdoorBlock&&state.get(TrapdoorBlock.WATERLOGGED);
                    if(state.getRenderType()!=BlockRenderType.MODEL||GameplayBlocksPalette.supportsState(GameplayBlocks.stateName(state))==water)
                        throw new IllegalStateException("Unexpected gate or trapdoor state "+state);
                    if(water)wet++;else dry++;
                }
            }
            if(dry!=992||wet!=640)throw new IllegalStateException("Unexpected gate and trapdoor counts "+dry+"/"+wet);
        }
        // read() runs separately on the client and the integrated server.
        // An open gate still has a selectable outline but no movement barrier.
        void verifyCollision(World world){
            var g=world.getBlockState(gate);
            if(g.isOf(Blocks.OAK_FENCE_GATE)){
                var shape=g.getCollisionShape(world,gate);
                if(g.getOutlineShape(world,gate).isEmpty()||g.get(FenceGateBlock.OPEN)!=shape.isEmpty()||
                        !shape.isEmpty()&&shape.getMax(Direction.Axis.Y)!=1.5)
                    throw new IllegalStateException("Gate outline or collision differs "+g);
            }
            for(var pos:List.of(iron,oak)){
                var t=world.getBlockState(pos);
                if(!(t.getBlock() instanceof TrapdoorBlock))continue;
                var shape=t.getCollisionShape(world,pos);
                boolean vertical=t.get(TrapdoorBlock.OPEN);
                if(shape.isEmpty()||shape.getMax(Direction.Axis.Y)!=(vertical?1:3/16.0)||
                        shape.getMin(Direction.Axis.X)!=(vertical?13/16.0:0))
                    throw new IllegalStateException("Trapdoor collision differs "+t);
            }
        }
        private boolean ready(State s,String metal,String wood,String fence,String source){
            return owns(s,source.equals(BLOCK),metal,wood,fence,source);
        }
        void tick(MinecraftClient c,State s){
            if(c.player.getHorizontalFacing()!=Direction.EAST||s.facing()!=Direction.EAST)return;
            if(resume){restore(c,s);return;}
            switch(stage){
                case 0->{if(ready(s,AIR,AIR,AIR,AIR))supply(c,"oak_fence_gate");}
                case 1->{if(holding(s,"oak_fence_gate"))click(c,1,Vec3d.ofBottomCenter(gate),true);}
                case 2->{if(ready(s,AIR,AIR,closed,AIR)&&image("gate_closed",gateRay,gate,s))click(c,1,gateRay,false);}
                case 3->{if(ready(s,AIR,AIR,open,AIR)&&image("gate_open",gateRay,gate,s))supply(c,"oak_trapdoor");}
                case 4->{if(holding(s,"oak_trapdoor"))click(c,1,Vec3d.ofBottomCenter(oak),true);}
                case 5->{if(ready(s,AIR,down,open,AIR)&&image("wood_closed",oakRay,oak,s))click(c,1,oakRay,false);}
                case 6->{if(ready(s,AIR,up,open,AIR)&&image("wood_open",oakRay,oak,s))supply(c,"iron_trapdoor");}
                case 7->{if(holding(s,"iron_trapdoor"))click(c,1,Vec3d.ofBottomCenter(iron),true);}
                case 8->{if(ready(s,shut,up,open,AIR)&&image("iron_closed",ironRay,iron,s))supply(c,"redstone_block");}
                case 9->{if(holding(s,"redstone_block"))click(c,1,Vec3d.ofBottomCenter(battery),true);}
                case 10->{if(ready(s,raised,up,open,BLOCK)&&image("iron_open",ironRay,iron,s))finish(c,null);}
            }
        }
        private void restore(MinecraftClient c,State s){
            switch(stage){
                case 0->{if(ready(s,raised,up,open,BLOCK)&&image("resumed",ironRay,iron,s))click(c,0,Vec3d.ofCenter(battery),false);}
                case 1->{if(ready(s,shut,up,open,AIR)&&image("unpowered",ironRay,iron,s))click(c,0,ironRay,false);}
                case 2->{if(ready(s,AIR,up,open,AIR))click(c,1,oakRay,false);}
                case 3->{if(ready(s,AIR,down,open,AIR)&&image("wood_shut",oakRay,oak,s))click(c,0,oakRay,false);}
                case 4->{if(ready(s,AIR,AIR,open,AIR))click(c,1,gateRay,false);}
                case 5->{if(ready(s,AIR,AIR,closed,AIR)&&image("gate_shut",gateRay,gate,s))click(c,0,gateRay,false);}
                case 6->{if(ready(s,AIR,AIR,AIR,AIR)&&image("cleared",gateRay,null,s))finish(c,null);}
            }
        }
    }
    /** Each door takes two owned cells and one action. Start under
     * a temporary low ceiling, then deliberately select both halves. */
    private final class Doors {
        private final BlockPos iron=FLOOR,wood=REMOTE,battery=iron.south();
        private final List<BlockPos> positions=List.of(iron,iron.up(),wood,wood.up(),battery);
        // Pinned DoorBlock.getHinge (281..392): east-facing clicks on
        // opposite sides of the centre give deterministic opposite hinges.
        private final Vec3d oakGround=new Vec3d(2.5,64,-1.75),ironGround=new Vec3d(2.5,64,1.75);
        private final String shut="minecraft:oak_door[facing=east,half=lower,hinge=left,open=false,powered=false]";
        private final String open=shut.replace("open=false","open=true");
        private final String closed=shut.replace("oak","iron").replace("left","right");
        private final String powered=closed.replace("false","true");
        private int checked;
        private boolean blocked;

        void verifyRegistry(){
            for(var block:Registries.BLOCK)if(block instanceof DoorBlock){
                if(!GameplayBlocksPalette.supportsBlock(Registries.BLOCK.getId(block).toString()))
                    throw new IllegalStateException("Missing door item "+block);
                for(var state:block.getStateManager().getStates()){
                    if(state.getRenderType()!=BlockRenderType.MODEL||!GameplayBlocksPalette.supportsState(GameplayBlocks.stateName(state)))
                        throw new IllegalStateException("Missing door state "+state);
                    checked++;
                }
            }
            if(checked!=1280)throw new IllegalStateException("Unexpected door state count "+checked);
        }
        void verifyCollision(World world){
            for(var pos:positions){
                var state=world.getBlockState(pos);
                if(!(state.getBlock() instanceof DoorBlock))continue;
                var shape=state.getCollisionShape(world,pos);
                var axis=state.get(DoorBlock.OPEN)?Direction.Axis.Z:Direction.Axis.X;
                if(shape.isEmpty()||shape.getMax(axis)-shape.getMin(axis)!=3/16.0||
                        shape.getMin(Direction.Axis.Y)!=0||shape.getMax(Direction.Axis.Y)!=1)
                    throw new IllegalStateException("Unexpected door collision "+state);
            }
        }
        // DoorBlock.getOutlineShape changes both axis and offset when a
        // panel swings. Aim at the actual panel on the requested half.
        private Vec3d centre(MinecraftClient c,BlockPos pos){
            var shape=c.world.getBlockState(pos).getOutlineShape(c.world,pos);
            if(shape.isEmpty())throw new IllegalStateException("Missing door outline at "+pos);
            return Vec3d.of(pos).add(shape.getBoundingBox().getCenter());
        }
        private boolean panel(MinecraftClient c,String name,BlockPos pos,State s){
            return image(name,centre(c,pos),pos,s);
        }
        private boolean ready(State s,String metal,String oak,String source){
            return owns(s,source.equals(BLOCK),metal,metal.replace("lower","upper"),oak,oak.replace("lower","upper"),source);
        }
        void tick(MinecraftClient c,State s){
            if(c.player.getHorizontalFacing()!=Direction.EAST||s.facing()!=Direction.EAST)return;
            if(resume){restore(c,s);return;}
            switch(stage){
                case 0->{if(ready(s,AIR,AIR,AIR))supply(c,"stone");}
                case 1->{if(holding(s,"stone"))click(c,1,oakGround,true);}
                case 2->{if(owns(s,false,AIR,AIR,BASE,AIR,AIR))click(c,1,Vec3d.ofBottomCenter(wood.up()),false);}
                case 3->{if(ready(s,AIR,BASE,AIR))click(c,0,Vec3d.ofCenter(wood),false);}
                case 4->{if(owns(s,false,AIR,AIR,AIR,BASE,AIR))supply(c,"oak_door");}
                case 5->{
                    if(!holding(s,"oak_door"))return;
                    click(c,1,oakGround,true);
                    blocked=!blocks.hasPendingAction()&&"door_headroom_blocked".equals(blocks.evidence(c).get("last_result").getAsString());
                    if(!blocked)throw new IllegalStateException("Door placement under a low ceiling was not refused");
                }
                case 6->{if(owns(s,false,AIR,AIR,AIR,BASE,AIR)&&panel(c,"blocked",wood.up(),s))click(c,0,centre(c,wood.up()),false);}
                case 7->{if(ready(s,AIR,AIR,AIR))click(c,1,oakGround,true);}
                case 8->{if(ready(s,AIR,shut,AIR)&&panel(c,"oak_shut",wood.up(),s))click(c,1,centre(c,wood.up()),false);}
                case 9->{if(ready(s,AIR,open,AIR)&&panel(c,"oak_open",wood.up(),s))supply(c,"iron_door");}
                case 10->{if(holding(s,"iron_door"))click(c,1,ironGround,true);}
                case 11->{if(ready(s,closed,open,AIR)&&panel(c,"iron_shut",iron.up(),s))supply(c,"redstone_block");}
                case 12->{if(holding(s,"redstone_block"))click(c,1,Vec3d.ofBottomCenter(battery),true);}
                case 13->{if(ready(s,powered,open,BLOCK)&&panel(c,"iron_open",iron.up(),s))finish(c,null);}
            }
        }
        private void restore(MinecraftClient c,State s){
            switch(stage){
                case 0->{if(ready(s,powered,open,BLOCK)&&panel(c,"resumed",iron.up(),s))click(c,0,Vec3d.ofCenter(battery),false);}
                case 1->{if(ready(s,closed,open,AIR)&&panel(c,"unpowered",iron,s))click(c,0,centre(c,iron),false);}
                case 2->{if(ready(s,AIR,open,AIR)&&panel(c,"iron_removed",wood,s))click(c,1,centre(c,wood),false);}
                case 3->{if(ready(s,AIR,shut,AIR)&&panel(c,"oak_closed",wood,s))click(c,0,centre(c,wood.up()),false);}
                case 4->{if(ready(s,AIR,AIR,AIR)&&image("cleared",Vec3d.ofCenter(wood.up()),null,s))finish(c,null);}
            }
        }
    }
    private void verifyGap(MinecraftClient c){
        var button=blocks.hoveredBlock(c,aim(c,FACE,false));var gap=blocks.hoveredBlock(c,aim(c,GAP,false));
        if(button==null||!button.getBlockPos().equals(WALL)||gap==null||!gap.getBlockPos().equals(LAMP)||
                !c.world.getBlockState(WALL).getCollisionShape(c.world,WALL).isEmpty())
            throw new IllegalStateException("Button outline, collision or background selection differs");
        gapVerified=true;
    }
    private boolean matches(State s,List<String> expected,boolean powered){
        if(expected.size()==5){expected=new ArrayList<>(expected);expected.addAll(List.of(AIR,AIR,AIR));}
        if(!s.states().equals(expected)||s.powered()!=powered||s.remotePowered()!=expected.get(5).equals(LIT))return false;
        var owned=blocks.ownedBlocks();
        for(int i=0;i<CELLS.size();i++)if(owned.contains(CELLS.get(i))==expected.get(i).equals(AIR))return false;
        return owned.size()==expected.stream().filter(item->!AIR.equals(item)).count();
    }
    private List<String> read(World world){
        if(entrances!=null)entrances.verifyCollision(world);
        if(doors!=null)doors.verifyCollision(world);
        return cells.stream().map(p->GameplayBlocks.stateName(world.getBlockState(p))).toList();
    }
    private void observe(){
        if(!reading.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(stopping||report.get()!=null)return;
                var w=server.getOverworld();var p=server.getPlayerManager().getPlayer(playerId);
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Redstone server ownership changed");
                observed.set(new State(System.nanoTime(),server.getTicks(),p.getInventory().selectedSlot,
                        Registries.ITEM.getId(p.getMainHandStack().getItem()).getPath(),read(w),w.isReceivingRedstonePower(cells.getFirst()),
                        gates==null&&w.getBlockState(REMOTE).isOf(Blocks.REDSTONE_LAMP)&&w.isReceivingRedstonePower(REMOTE),
                        p.getHorizontalFacing()));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{reading.set(false);}
        });
    }
    private void next(){stage++;entered=System.nanoTime();capture=null;}
    private HudInputProtocol.Event input(int kind,int code){
        return new HudInputProtocol.Event(++sequence,System.currentTimeMillis(),kind,code,0,0,0);
    }
    private void click(MinecraftClient c,int key,Vec3d target,boolean terrain){
        blocks.aim(aim(c,target,terrain));blocks.event(c,input(7,key));blocks.event(c,input(8,key));next();
    }
    private void key(MinecraftClient c,int code){ui.apply(c,input(1,code));ui.apply(c,input(2,code));}
    private static boolean holding(State s,String item){return s.slot()==0&&s.item().equals(item);}
    private void supply(MinecraftClient c,String item){
        String command="item replace entity @s hotbar.0 with minecraft:"+item;
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("Command screen missing");
        command.codePoints().forEach(cp->ui.apply(c,input(9,cp)));
        if(!ui.chatText(c).equals("/"+command))throw new IllegalStateException("Redstone command text changed");
        ui.apply(c,input(10,13));ui.apply(c,input(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Redstone command failed");
        commands.add("/"+command);key(c,'1');next();
    }
    private boolean image(String name,Vec3d target,BlockPos hover,State s){
        focus=target;capture=name;outline=hover;
        if(!images.containsKey(name))return false;
        var proof=new JsonObject();proof.addProperty("stage",name);proof.addProperty("tick",s.tick());
        proof.addProperty("powered",s.powered());proof.addProperty("remote_powered",s.remotePowered());proof.add("states",new Gson().toJsonTree(s.states()));steps.add(proof);
        return true;
    }
    String captureStage(){return capture==null||requested.contains(capture)||report.get()!=null?null:capture;}
    void captured(HudReadback.Completed frame){
        if(stopping||captureStage()==null)return;
        var meta=frame.description().readOnly();
        if(!meta.has("world_blocks_fixture_stage")||!capture.equals(meta.get("world_blocks_fixture_stage").getAsString())||
                meta.get("rendered_world_blocks").getAsInt()!=blocks.ownedBlocks().size()||meta.get("screen").getAsInt()!=0||
                meta.get("world_block_outline").getAsBoolean()!=(outline!=null))return;
        if(outline!=null){
            var p=meta.getAsJsonObject("outline_position");
            if(p.get("x").getAsInt()!=outline.getX()||p.get("y").getAsInt()!=outline.getY()||p.get("z").getAsInt()!=outline.getZ())return;
        }
        requested.add(capture);
        if(!samples.offer(new Sample(capture,frame)))failure.compareAndSet(null,"Redstone capture queue full");
    }
    private void writeLoop(){
        long seq=0;
        try{
            while(!stopping){
                var sample=samples.poll();
                if(sample!=null){
                    var image=GameplayWorkstationFiles.writeImage(directory,"redstone",sample.name(),sample.frame(),true);
                    if(!sample.name().equals("cleared")&&image.get("world_pixels").getAsInt()<100)
                        throw new IOException("Missing redstone model pixels");
                    images.put(sample.name(),image);
                }
                var proof=report.get();
                if(proof!=null){
                    if(!resume&&proof.get("result").getAsString().equals("passed")){
                        save.verifyOwnership();var owner=new JsonObject();owner.addProperty("world_id",save.id().toString());
                        owner.addProperty("player_id",playerId.toString());Files.writeString(witness,owner.toString(),StandardOpenOption.CREATE_NEW);
                    }
                    Files.writeString(directory.resolve("gameplay-redstone-fixture.json"),proof.toString(),StandardOpenOption.CREATE_NEW);
                    written=true;return;
                }
                GameplayWorkstationFiles.publishView(directory,identity,movement,++seq,heading);Thread.sleep(25);
            }
        }catch(Exception e){failure.compareAndSet(null,e.toString());}
    }
    private void finish(MinecraftClient c,String error){
        if(report.get()!=null)return;
        try{movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}catch(Exception e){error=e.toString();}
        var proof=new JsonObject();proof.addProperty("schema",1);proof.addProperty("kind","minecome_gameplay_redstone_fixture_v1");
        proof.addProperty("mode",mode);proof.addProperty("world_id",save.id().toString());proof.addProperty("player_id",String.valueOf(playerId));
        proof.addProperty("result",error==null?"passed":"failed");proof.addProperty("failure",error);proof.addProperty("stage",stage);
        proof.addProperty("actual_minecraft",true);proof.addProperty("standalone_scripted",true);proof.addProperty("live_kcd_verified",false);
        proof.addProperty("native_input_verified",false);proof.addProperty("direct_command_api_used",false);proof.addProperty("position_writes_used",false);
        proof.addProperty("registry_buttons_verified",buttons);proof.addProperty("registry_lever_states_verified",leverStates);proof.addProperty("registry_states_verified",states);
        proof.addProperty("registry_wire_states_verified",wireStates);
        proof.addProperty("registry_repeater_states_verified",repeaterStates);
        if(doors!=null){
            proof.addProperty("registry_door_states_verified",doors.checked);
            proof.addProperty("headroom_refused",doors.blocked);
            proof.addProperty("collision_verified",error==null);
        }
        if(entrances!=null){
            proof.addProperty("registry_access_states_verified",entrances.dry);
            proof.addProperty("registry_waterlogged_refused",entrances.wet);
            proof.addProperty("collision_verified",error==null);
        }
        if(gates!=null){
            proof.addProperty("held_lock_ticks",gates.heldTicks);
            proof.addProperty("bare_ground_refused",gates.groundRefused);
        }
        proof.addProperty("power_verified",error==null);proof.addProperty("gap_verified",gapVerified);
        proof.addProperty("render_pixels_verified",error==null);proof.addProperty("resume_verified",resume&&error==null);
        proof.add("submitted_commands",new Gson().toJsonTree(commands));proof.add("steps",steps);proof.add("blocks",blocks.evidence(c));
        var pictures=new JsonArray();for(var name:requested)if(images.containsKey(name))pictures.add(images.get(name));
        proof.add("images",pictures);report.set(proof);
    }
    void close(){stopping=true;}
}

package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.block.ShapeContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** Scripted real placement/merging, neighbour updates, partial model pixels and saved states. */
public final class GameplayShapesFixture {
    private static final String WITNESS="minecome-shapes-fixture.json",AIR="minecraft:air";
    private static final String STONE="minecraft:stone",TORCH="minecraft:torch",
            LADDER="minecraft:ladder[facing=west,waterlogged=false]",
            SOUL_WALL="minecraft:soul_wall_torch[facing=west]",
            LANTERN="minecraft:lantern[hanging=false,waterlogged=false]";
    private static final String GLASS="minecraft:glass",
            PANE="minecraft:glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]",
            LINKED_PANE="minecraft:glass_pane[east=false,north=false,south=true,waterlogged=false,west=false]",
            BARS="minecraft:iron_bars[east=false,north=true,south=true,waterlogged=false,west=false]";
    private static final Vec3d EAST=new Vec3d(1,0,0),NORTH=new Vec3d(0,0,-1);
    private record State(long at,Vec3d position,float yaw,int selected,String item,List<String> states,List<Double> collisionVolumes,List<Double> support,List<Integer> luminance,String slotZero){}
    private record Step(String name,int button,String item,Vec3d target,boolean terrain,Vec3d facing,List<String> states,int focus){}
    private record Sample(String stage,HudReadback.Completed frame,GameplayWorldRenderer.View view,BlockPos focus,List<Box> shapes){}
    private final boolean lights,windows;
    private final String slabItem,stairItem;
    private final String mode;private final GameplayBlocks blocks;private final GameplayMovement movement;private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;private final Path directory,witness;private final Consumer<JsonObject> completed;private final JsonObject expected;
    private final AtomicReference<State> observed=new AtomicReference<>();private final AtomicBoolean observing=new AtomicBoolean();private final AtomicReference<String> failure=new AtomicReference<>();
    private final AtomicReference<JsonObject> pendingResult=new AtomicReference<>(),pendingWitness=new AtomicReference<>();
    private final ArrayBlockingQueue<Sample> samples=new ArrayBlockingQueue<>(2);private final Map<String,JsonObject> images=new ConcurrentHashMap<>();private final Set<String> queued=new HashSet<>();
    private final List<BlockPos> cells=new ArrayList<>();private final List<Step> steps=new ArrayList<>();private final List<String> commands=new ArrayList<>();private final List<JsonObject> shapeChecks=new ArrayList<>();
    private MinecraftServer server;private Object world,player;private UUID playerId;private HudVanillaUiAdapter ui;
    private long begun,stageAt,actionAt,sequence;private int stage,index,ticks;private boolean finished,resumeVerified,raisedVerified,raisedMineVerified;private volatile boolean closing,written;private volatile long viewWrites;
    private volatile Vec3d hostForward=EAST;private JsonObject result;

    public GameplayShapesFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        lights=mode.equals("shapes-lights")||mode.equals("shapes-lights-resume");
        windows=mode.equals("shapes-windows")||mode.equals("shapes-windows-resume");
        boolean materials=mode.equals("shapes-materials")||mode.equals("shapes-materials-resume");
        slabItem=materials?"deepslate_tile_slab":"oak_slab";
        stairItem=materials?"waxed_weathered_cut_copper_stairs":"oak_stairs";
        if((!windows&&!lights&&!materials&&!Set.of("shapes","shapes-resume").contains(mode))||!Boolean.getBoolean("minecome.gameplayStandalone")||!Boolean.getBoolean("minecome.gameplayWorldBlocks"))throw new IllegalArgumentException("Explicit standalone shape fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;this.completed=completed;this.directory=directory.toRealPath();witness=save.directory().resolve(materials?"minecome-shapes-materials-fixture.json":windows?"minecome-shapes-windows-fixture.json":lights?"minecome-shapes-lights-fixture.json":WITNESS);save.verifyOwnership();
        if(Files.exists(this.directory.resolve("host-view.json"))||Files.exists(this.directory.resolve("gameplay-shapes-fixture.json")))throw new IOException("Shape fixture output exists");
        if(!mode.endsWith("-resume")){if(!save.newlyCreated()||Files.exists(witness,LinkOption.NOFOLLOW_LINKS))throw new IOException("New shape fixture save required");expected=null;}
        else{if(save.newlyCreated()||Files.isSymbolicLink(witness)||!Files.isRegularFile(witness)||Files.size(witness)>16384)throw new IOException("Owned shape witness required");expected=JsonParser.parseString(Files.readString(witness)).getAsJsonObject();if(expected.get("schema").getAsInt()!=1||!expected.get("world_id").getAsString().equals(save.id().toString()))throw new IOException("Shape witness identity differs");}
        var worker=new Thread(this::writeLoop,"MineComeShapesFixture");worker.setDaemon(true);worker.start();
    }
    public void beforeTick(MinecraftClient c){if(closing||finished||begun==0||result!=null)return;try{requireOwner(c);movement.authority(c,System.nanoTime(),true);refreshAim(c);}catch(Exception e){complete(c,false,e.toString());}}
    private int focus(){return stage==0?(expected==null?0:lights?3:windows?1:0):steps.get(index).focus();}
    private Vec3d viewTarget(MinecraftClient c){
        var pos=cells.get(focus());
        if(lights){
            var shape=c.world.getBlockState(pos).getOutlineShape(c.world,pos,ShapeContext.of(c.player));
            if(!shape.isEmpty())return shape.getBoundingBox().offset(pos).getCenter();
        }
        return Vec3d.ofCenter(pos);
    }
    public GameplayWorldRenderer.View view(){var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;var eye=c.player.getEyePos();var f=viewTarget(c).subtract(eye).normalize();var right=f.crossProduct(new Vec3d(0,1,0)).normalize();return new GameplayWorldRenderer.View(eye,f,right.crossProduct(f).normalize(),Math.toRadians(70));}
    public GameplayBlocks.Aim renderAim(){var v=view();if(v==null)return null;var cell=cells.get(focus());var state=MinecraftClient.getInstance().world.getBlockState(cell);if(state.isAir())return null;
        // Use the actual render camera ray, never a separate guessed hover box.
        var shape=state.getOutlineShape(MinecraftClient.getInstance().world,cell,ShapeContext.of(MinecraftClient.getInstance().player));
        var hit=shape.raycast(v.origin(),v.origin().add(v.forward().multiply(4.5)),cell);
        return hit==null?null:focus()==4?heightfieldAim(v.origin(),v.forward()):new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),v.origin(),v.forward(),4.5,true,-1,false);
    }
    public void tick(MinecraftClient c){if(closing||finished)return;try{
        if(result!=null){movement.suspend(c);blocks.suspend(c);if(written||failure.get()!=null){if(failure.get()!=null){result.addProperty("result","failed");result.addProperty("failure",failure.get());}finished=true;completed.accept(result.deepCopy());}return;}
        if(failure.get()!=null)throw new IllegalStateException(failure.get());if(!movement.ready()||!blocks.ready())return;if(begun==0)begin(c);requireOwner(c);long now=System.nanoTime();
        if(now-begun>55_000_000_000L||now-stageAt>8_000_000_000L)throw new IllegalStateException("Shape fixture deadline stage="+stage+" step="+index+" controller="+blocks.evidence(c));
        observe();var s=observed.get();if(s==null||now-s.at()>500_000_000L)return;ticks++;refreshAim(c);
        switch(stage){
            case 0->{var want=expected==null?states(AIR,AIR,AIR,AIR):savedStates();requireStates(c,s,want);if(expected!=null){if(windows)requireWindowItem(c,s,"iron_bars");if(!playerId.toString().equals(expected.get("player_id").getAsString())||!movement.evidence(c).get("resume_position_restored").getAsBoolean()||s.position().distanceTo(vector(expected.getAsJsonObject("position")))>.04)throw new IllegalStateException("Saved shape/player restoration differs");resumeVerified=true;}
                if(images.containsKey(expected==null?"empty":"resumed")){prepare(c);next(1,now);}}
            case 1->{var step=steps.get(index);if(step.item()!=null&&(s.selected()!=0||c.player.getInventory().selectedSlot!=0||!s.item().equals("minecraft:"+step.item())||!Registries.ITEM.getId(c.player.getMainHandStack().getItem()).toString().equals(s.item())))return;
                float yaw=step.facing().equals(NORTH)?180:-90;if(Math.abs(MathHelper.wrapDegrees(s.yaw()-yaw))>.2||Math.abs(MathHelper.wrapDegrees(c.player.getYaw()-yaw))>.2)return;
                refreshAim(c);blocks.event(c,event(7,step.button()));blocks.event(c,event(8,step.button()));actionAt=now;next(2,now);}
            case 2->{if(s.at()<=actionAt||now-actionAt<250_000_000L||blocks.evidence(c).get("pending").getAsBoolean())return;requireStates(c,s,steps.get(index).states());verifyShapes(c,s);key(c,'9');next(3,now);}
            case 3->{if(images.containsKey(steps.get(index).name())){index++;if(index==steps.size()){index--;validateImages();if(expected==null){if(!raisedVerified||!raisedMineVerified)throw new IllegalStateException("Raised ground proof incomplete");var w=new JsonObject();w.addProperty("schema",1);w.addProperty("world_id",save.id().toString());w.addProperty("player_id",playerId.toString());w.addProperty("fractional_ground_verified",true);w.add("position",json(s.position()));pendingWitness.set(w);}complete(c,true,null);}else{prepare(c);next(1,now);}}}
            default->throw new IllegalStateException("Unknown shape stage");
        }
    }catch(Exception e){complete(c,false,e.toString());}}
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||!c.isIntegratedServerRunning()||c.getServer()==null)throw new IllegalStateException("Owned integrated client required");save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();ui=new HudVanillaUiAdapter(c,true,true);
        int y=(int)Math.floor(movement.surface().heightAt(2.5,.5));double hill=movement.surface().heightAt(-1.5,2.5);if(Math.abs(hill-(y+.6))>1e-6)throw new IllegalStateException("Fractional shape terrain fixture missing");cells.addAll(List.of(new BlockPos(2,y,0),new BlockPos(1,y,0),new BlockPos(2,y,-1),new BlockPos(2,y,-2),new BlockPos(-2,y+1,2)));
        if(windows)windowSteps(y,hill);
        else if(lights)lightSteps(y,hill);
        else if(expected==null){
            steps.add(new Step("raised_slab",1,slabItem,new Vec3d(-1.5,hill,2.5),true,EAST,states(AIR,AIR,AIR,AIR,slab("bottom")),4));
            steps.add(new Step("raised_mined",0,null,new Vec3d(-1.5,y+1.5,2.5),false,EAST,states(AIR,AIR,AIR,AIR),4));
            steps.add(new Step("bottom_slab",1,slabItem,new Vec3d(2.5,y,.5),true,EAST,states(slab("bottom"),AIR,AIR,AIR),0));
            steps.add(new Step("double_slab",1,slabItem,new Vec3d(2.5,y+.5,.5),false,EAST,states(slab("double"),AIR,AIR,AIR),0));
            steps.add(new Step("top_slab",1,slabItem,new Vec3d(2,y+.75,.5),false,EAST,states(slab("double"),slab("top"),AIR,AIR),1));
            steps.add(new Step("straight_stair",1,stairItem,new Vec3d(2.5,y,-.5),true,NORTH,states(slab("double"),slab("top"),stair("north","straight"),AIR),2));
            steps.add(new Step("corner_stair",1,stairItem,new Vec3d(2.5,y,-1.5),true,EAST,states(slab("double"),slab("top"),stair("north","outer_right"),stair("east","straight")),2));
            steps.add(new Step("restored_stair",0,null,new Vec3d(2.5,y+.25,-1.5),false,EAST,savedStates(),2));
        }else{
            steps.add(new Step("mined_stair",0,null,new Vec3d(2.5,y+.25,-.5),false,EAST,states(slab("double"),slab("top"),AIR,AIR),0));
            steps.add(new Step("mined_top",0,null,new Vec3d(1.5,y+.75,.5),false,EAST,states(slab("double"),AIR,AIR,AIR),0));
            steps.add(new Step("cleared",0,null,new Vec3d(2.5,y+.5,.5),false,EAST,states(AIR,AIR,AIR,AIR),0));
        }
        begun=stageAt=System.nanoTime();key(c,'9');
    }
    private void lightSteps(int y,double hill){
        var empty=states(AIR,AIR,AIR,AIR);
        var backing=states(STONE,AIR,AIR,AIR);
        var westFace=new Vec3d(2,y+.5,.5);
        if(expected==null){
            steps.add(new Step("raised_torch",1,"torch",new Vec3d(-1.5,hill,2.5),true,EAST,states(AIR,AIR,AIR,AIR,TORCH),4));
            steps.add(new Step("raised_mined",0,null,new Vec3d(-1.5,y+1.3,2.5),false,EAST,empty,4));
            steps.add(new Step("backing",1,"stone",new Vec3d(2.5,y,.5),true,EAST,backing,0));
            steps.add(new Step("ladder",1,"ladder",westFace,false,EAST,states(STONE,LADDER,AIR,AIR),1));
            steps.add(new Step("ladder_mined",0,null,new Vec3d(1.9,y+.5,.5),false,EAST,backing,0));
            steps.add(new Step("wall_torch",1,"soul_torch",westFace,false,EAST,states(STONE,SOUL_WALL,AIR,AIR),1));
            // Aim above and beside the attachment. Removing its actual backing
            // must release the torch through vanilla neighbour updates.
            steps.add(new Step("backing_mined",0,null,new Vec3d(2,y+.94,.9),false,EAST,empty,0));
            steps.add(new Step("lantern",1,"lantern",new Vec3d(2.5,y,-1.5),true,EAST,savedStates(),3));
        }else steps.add(new Step("cleared",0,null,new Vec3d(2.5,y+.25,-1.5),false,EAST,empty,3));
    }
    private void windowSteps(int y,double hill){
        var empty=states(AIR,AIR,AIR,AIR);
        var glazed=states(STONE,GLASS,AIR,AIR);
        var isolated=states(STONE,GLASS,AIR,PANE);
        if(expected==null){
            steps.add(new Step("raised_slab",1,slabItem,new Vec3d(-1.5,hill,2.5),true,EAST,states(AIR,AIR,AIR,AIR,slab("bottom")),4));
            steps.add(new Step("raised_mined",0,null,new Vec3d(-1.5,y+1.5,2.5),false,EAST,empty,4));
            steps.add(new Step("backing",1,"stone",new Vec3d(2.5,y,.5),true,EAST,states(STONE,AIR,AIR,AIR),0));
            steps.add(new Step("window",1,"glass",new Vec3d(2,y+.5,.5),false,EAST,glazed,1));
            steps.add(new Step("pane",1,"glass_pane",new Vec3d(2.5,y,-1.5),true,EAST,isolated,3));
            steps.add(new Step("bars",1,"iron_bars",new Vec3d(2.5,y,-.5),true,EAST,savedStates(),2));
        }else{
            steps.add(new Step("disconnected",0,null,new Vec3d(2.5,y+.5,-.5),false,EAST,isolated,3));
            steps.add(new Step("pane_mined",0,null,new Vec3d(2.5,y+.5,-1.5),false,EAST,glazed,1));
            // The backing is visible through the glass but the glass still
            // intercepts a click. Aim at the exposed top of the stone.
            steps.add(new Step("glass_only",0,null,new Vec3d(2.5,y+1,.5),false,EAST,states(AIR,GLASS,AIR,AIR),1));
            steps.add(new Step("cleared",0,null,new Vec3d(1.5,y+.5,.5),false,EAST,empty,1));
        }
    }
    private String slab(String type){return "minecraft:"+slabItem+"[type="+type+",waterlogged=false]";}
    private String stair(String facing,String shape){return "minecraft:"+stairItem+"[facing="+facing+",half=bottom,shape="+shape+",waterlogged=false]";}
    private static List<String> states(String... states){var result=new ArrayList<>(List.of(states));if(result.size()==4)result.add(AIR);return List.copyOf(result);}
    private List<String> savedStates(){return windows?states(STONE,GLASS,BARS,LINKED_PANE):lights?states(AIR,AIR,AIR,LANTERN):states(slab("double"),slab("top"),stair("north","straight"),AIR);}
    private void prepare(MinecraftClient c){var s=steps.get(index);hostForward=s.facing();if(s.item()!=null){command(c,"item replace entity @s hotbar.0 with minecraft:"+s.item());key(c,'1');}}
    private void refreshAim(MinecraftClient c){if(stage==0)return;var step=steps.get(index);var eye=c.player.getEyePos();var delta=step.target().subtract(eye);double distance=delta.length();if(distance<=0||distance>4.5)throw new IllegalStateException("Shape action outside reach");blocks.aim(step.focus()==4?heightfieldAim(eye,delta.normalize()):new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,step.terrain()?distance:-1,step.terrain()));}
    /** Synthetic host terrain obstruction comes from the fixture's actual heightfield.
     * The raised slab's mining/hover rays must clear this surface, not bypass it. */
    private GameplayBlocks.Aim heightfieldAim(Vec3d origin,Vec3d direction){double hit=-1;var surface=movement.surface();for(int n=1;n<=450;n++){double distance=n*.01;var point=origin.add(direction.multiply(distance));if(!surface.containsFeet(point.x,point.z,.001))throw new IllegalStateException("Fractional fixture ray leaves captured coverage");if(point.y<=surface.heightAt(point.x,point.z)){double lo=distance-.01,hi=distance;for(int i=0;i<20;i++){double middle=(lo+hi)/2;var p=origin.add(direction.multiply(middle));if(p.y<=surface.heightAt(p.x,p.z))hi=middle;else lo=middle;}hit=hi;break;}}
        return new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),origin,direction,4.5,true,hit,hit>=0);
    }
    private void requireStates(MinecraftClient c,State s,List<String> want){int count=0;for(int i=0;i<cells.size();i++){if(!want.get(i).equals(s.states().get(i))||!want.get(i).equals(GameplayBlocks.stateName(c.world.getBlockState(cells.get(i)))))throw new IllegalStateException("Shape state differs step="+index+" expected="+want+" actual="+s.states()+" controller="+blocks.evidence(c));if(!want.get(i).equals(AIR))count++;}if(blocks.ownedBlocks().size()!=count)throw new IllegalStateException("Shape ownership count differs");}
    private static double volume(List<Box> boxes){double n=0;for(var b:boxes)n+=(b.maxX-b.minX)*(b.maxY-b.minY)*(b.maxZ-b.minZ);return n;}
    private static double expectedVolume(String state){
        // Yarn 1.21.1+build.3 PaneBlock.<init> and connectsTo: a 2x2
        // centre column with 2x7 arms to solid faces and other panes.
        return switch(state){
            case AIR->0;
            case STONE,GLASS->1;
            case PANE->4.0/256;
            case LINKED_PANE->18.0/256;
            case BARS->32.0/256;
            default->state.contains("type=double")?1:state.contains("slab")?.5:state.contains("outer_")?.625:.75;
        };
    }
    private static String slotZero(net.minecraft.entity.player.PlayerEntity player){
        var stack=player.getInventory().getStack(0);
        return Registries.ITEM.getId(stack.getItem())+"*"+stack.getCount();
    }
    private static void requireWindowItem(MinecraftClient c,State s,String item){
        if(!("minecraft:"+item+"*1").equals(s.slotZero())||!s.slotZero().equals(slotZero(c.player)))
            throw new IllegalStateException("Window fixture hotbar slot changed: "+s.slotZero());
    }
    private static Vec3d supportPoint(BlockPos p,String state){double x=.5,z=.5;if(state.contains("stairs")){if(state.contains("facing=north"))z=.75;else if(state.contains("facing=east"))x=.25;else if(state.contains("facing=south"))z=.25;else if(state.contains("facing=west"))x=.75;}return new Vec3d(p.getX()+x,p.getY()+(state.contains("type=bottom")||state.contains("stairs")?.5:1),p.getZ()+z);}
    private void verifyShapes(MinecraftClient c,State s){
        if(lights){verifyLights(c,s);return;}
        var proof=new JsonObject();proof.addProperty("stage",steps.get(index).name());var a=new JsonArray();for(int i=0;i<cells.size();i++){String state=s.states().get(i);var p=cells.get(i);var actual=c.world.getBlockState(p);double volume=volume(actual.getCollisionShape(c.world,p,ShapeContext.of(c.player)).getBoundingBoxes());if(Math.abs(volume-expectedVolume(state))>1e-8||Math.abs(volume-s.collisionVolumes().get(i))>1e-8)throw new IllegalStateException("Partial collision shape differs: "+state);
        if(!state.equals(AIR)){var point=supportPoint(p,state);double support=blocks.groundForFeet(c.world,point.x,point.y,point.z,.1);if(Math.abs(support-point.y)>1e-6||Math.abs(s.support().get(i)-point.y)>1e-6)throw new IllegalStateException("Owned shape support is not actual tread height: "+state+" client="+support+" server="+s.support().get(i));}
        var item=new JsonObject();item.addProperty("state",state);item.addProperty("collision_volume",volume);item.addProperty("server_collision_volume",s.collisionVolumes().get(i));item.addProperty("support_y",s.support().get(i));a.add(item);}proof.add("cells",a);
        if(windows){
            var item=steps.get(index).item();
            requireWindowItem(c,s,item!=null?item:expected==null?"oak_slab":"iron_bars");
            proof.addProperty("slot_zero",s.slotZero());
        }
        if(steps.get(index).name().equals("raised_slab")){var p=cells.get(4);double height=movement.surface().heightAt(p.getX()+.5,p.getZ()+.5);if(p.getY()!=(int)Math.floor(height)+1||!c.world.getBlockState(p.down()).isAir()||renderAim()==null||renderAim().obstructionDistance()!=-1)throw new IllegalStateException("Slab was not lifted above fractional host ground");proof.addProperty("host_ground_y",height);proof.addProperty("placed_y",p.getY());proof.addProperty("visible_top_y",p.getY()+.5);proof.addProperty("heightfield_aim_checked",true);raisedVerified=true;}
        if(steps.get(index).name().equals("raised_mined")){if(!raisedVerified||!s.states().get(4).equals(AIR))throw new IllegalStateException("Raised slab mining absent");raisedMineVerified=true;}shapeChecks.add(proof);}
    private void verifyLights(MinecraftClient c,State s){
        var step=steps.get(index);
        var proof=new JsonObject();proof.addProperty("stage",step.name());
        var checked=new JsonArray();
        for(int i=0;i<cells.size();i++){
            String name=s.states().get(i);
            var pos=cells.get(i);var state=c.world.getBlockState(pos);
            double volume=volume(state.getCollisionShape(c.world,pos,ShapeContext.of(c.player)).getBoundingBoxes());
            int emission=switch(name){case TORCH->14;case SOUL_WALL->10;case LANTERN->15;default->0;};
            boolean collision=switch(name){
                case AIR,TORCH,SOUL_WALL->volume==0;
                case STONE->volume==1;
                case LADDER,LANTERN->volume>0&&volume<.5;
                default->false;
            };
            if(!collision||Math.abs(volume-s.collisionVolumes().get(i))>1e-8||
                    state.getLuminance()!=emission||s.luminance().get(i)!=emission)
                throw new IllegalStateException("Light collision or luminance differs: "+name);
            var item=new JsonObject();item.addProperty("state",name);item.addProperty("luminance",emission);
            item.addProperty("server_luminance",s.luminance().get(i));item.addProperty("collision_volume",volume);
            item.addProperty("server_collision_volume",s.collisionVolumes().get(i));checked.add(item);
        }
        proof.add("cells",checked);
        if(step.name().equals("raised_torch")){
            var pos=cells.get(4);double height=movement.surface().heightAt(pos.getX()+.5,pos.getZ()+.5);
            var ray=renderAim();
            if(pos.getY()!=(int)Math.floor(height+.5)||!c.world.getBlockState(pos.down()).isAir()||
                    ray==null||ray.obstructionDistance()!=-1)throw new IllegalStateException("Raised torch terrain support or targeting differs");
            proof.addProperty("host_ground_y",height);proof.addProperty("placed_y",pos.getY());
            proof.addProperty("heightfield_aim_checked",true);raisedVerified=true;
        }
        if(step.name().equals("raised_mined"))raisedMineVerified=raisedVerified&&s.states().get(4).equals(AIR);
        shapeChecks.add(proof);
    }
    private void observe(){if(!observing.compareAndSet(false,true))return;server.execute(()->{try{if(closing||finished)return;var p=server.getPlayerManager().getPlayer(playerId);if(!server.isOnThread()||p==null||p.getWorld()!=server.getOverworld()||!save.saveName().equals(server.getSaveProperties().getLevelName()))throw new IllegalStateException("Shape fixture server owner changed");var states=new ArrayList<String>();var volumes=new ArrayList<Double>();var support=new ArrayList<Double>();var luminance=new ArrayList<Integer>();for(var cell:cells){var b=server.getOverworld().getBlockState(cell);String state=GameplayBlocks.stateName(b);states.add(state);if(lights)luminance.add(b.getLuminance());volumes.add(volume(b.getCollisionShape(server.getOverworld(),cell,ShapeContext.of(p)).getBoundingBoxes()));var q=supportPoint(cell,state);support.add(blocks.groundForFeet(server.getOverworld(),q.x,q.y,q.z,.1));}observed.set(new State(System.nanoTime(),p.getPos(),p.getYaw(),p.getInventory().selectedSlot,Registries.ITEM.getId(p.getMainHandStack().getItem()).toString(),List.copyOf(states),List.copyOf(volumes),List.copyOf(support),List.copyOf(luminance),windows?slotZero(p):null));}catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}});}
    private void requireOwner(MinecraftClient c){if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())throw new IllegalStateException("Shape fixture owner changed");}
    private void next(int value,long now){stage=value;stageAt=now;ticks=0;}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++sequence,System.currentTimeMillis(),kind,code,0,0,0);}
    private void command(MinecraftClient c,String command){movement.suspend(c);key(c,0xbf);if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("Shape command screen absent");command.codePoints().forEach(cp->ui.apply(c,event(9,cp)));if(!ui.chatText(c).equals("/"+command))throw new IllegalStateException("Shape command text differs");ui.apply(c,event(10,13));ui.apply(c,event(11,13));if(c.currentScreen!=null)throw new IllegalStateException("Shape command did not submit");commands.add("/"+command);}
    private List<String> names(){var names=new ArrayList<String>();names.add(expected==null?"empty":"resumed");steps.forEach(s->names.add(s.name()));return names;}
    public String captureStage(){if(closing||finished||result!=null||begun==0||ticks<12)return null;String name=stage==0?(expected==null?"empty":"resumed"):stage==3?steps.get(index).name():null;return name==null||queued.contains(name)||images.containsKey(name)?null:name;}
    public void captured(HudReadback.Completed frame){if(closing||finished||result!=null)return;var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();if(!meta.has("world_blocks_fixture_stage"))return;String name=meta.get("world_blocks_fixture_stage").getAsString();if(!names().contains(name)||!queued.add(name))return;var c=MinecraftClient.getInstance();var shapes=new ArrayList<Box>();for(var cell:blocks.ownedBlocks())for(var box:c.world.getBlockState(cell).getOutlineShape(c.world,cell,ShapeContext.of(c.player)).getBoundingBoxes())shapes.add(box.offset(cell));if(!samples.offer(new Sample(name,frame,view(),cells.get(focus()),List.copyOf(shapes))))failure.compareAndSet(null,"Shape image queue full");}
    private static boolean glazingView(String stage){
        return switch(stage){case "window","pane_mined","glass_only","resumed"->true;default->false;};
    }
    private int windowCount(String name){
        if(name.equals("empty"))return 0;
        var states=name.equals("resumed")?savedStates():steps.stream()
                .filter(step->step.name().equals(name)).findFirst().orElseThrow().states();
        return (int)states.stream().filter(s->!AIR.equals(s)).count();
    }
    private void validateImages(){for(String name:names()){var p=images.get(name);if(p==null)throw new IllegalStateException("Missing shape image "+name);var meta=p.getAsJsonObject("metadata");int count=windows?windowCount(name):lights?switch(name){
            case "empty","cleared","raised_mined","backing_mined"->0;
            case "ladder","wall_torch"->2;
            default->1;
        }:name.equals("empty")||name.equals("cleared")||name.equals("raised_mined")?0:name.equals("bottom_slab")||name.equals("double_slab")||name.equals("mined_top")||name.equals("raised_slab")?1:name.equals("top_slab")||name.equals("mined_stair")?2:name.equals("corner_stair")?4:3;
        if(meta.get("rendered_world_blocks").getAsInt()!=count||meta.get("screen").getAsInt()!=0||!meta.get("hand_pass_rendered").getAsBoolean()||meta.get("world_block_outline").getAsBoolean()!=(count>0))throw new IllegalStateException("Shape render/hover metadata differs: "+name);
        if(lights||windows){
            if(count>0&&p.get("focus_depth_pixels").getAsLong()<40)
                throw new IllegalStateException("Model absent from focus cell: "+name);
            if(windows&&glazingView(name)){
                int rays=p.get("window_rays").getAsInt(),face=p.get("glass_pixels").getAsInt();
                int visible=p.get(name.equals("glass_only")?"clear_pixels":"backing_pixels").getAsInt();
                if(rays<100||face<20||visible*3<rays)
                    throw new IllegalStateException("Missing glass or see-through pixels: "+name+
                            " rays="+rays+" glass="+face+" through="+visible);
            }
            continue;
        }
        if(count>0&&(p.get("occupied_samples").getAsLong()<50||p.get("occupied_mismatches").getAsLong()>p.get("occupied_samples").getAsLong()*.02))throw new IllegalStateException("Actual partial geometry pixels absent: "+name);
        if(Set.of("bottom_slab","top_slab","straight_stair","corner_stair","restored_stair","raised_slab").contains(name)&&(p.get("empty_samples").getAsLong()<20||p.get("empty_mismatches").getAsLong()>p.get("empty_samples").getAsLong()*.02))throw new IllegalStateException("Missing shape vacancy pixels: "+name+" proof="+p);
    }}
    private void complete(MinecraftClient c,boolean passed,String error){if(result!=null||finished)return;try{movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}catch(Exception e){passed=false;error=e.toString();}var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_shapes_fixture_v1");j.addProperty("mode",mode);j.addProperty("result",passed?"passed":"failed");j.addProperty("failure",error);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",playerId==null?null:playerId.toString());j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);j.addProperty("walking_verified",false);j.addProperty("render_pixels_verified",passed);j.addProperty("shape_support_verified",passed);j.addProperty("resume_verified",resumeVerified);j.addProperty("elapsed_ms",begun==0?0:(System.nanoTime()-begun)/1_000_000);j.addProperty("stage",stage);j.addProperty("index",index);var a=new JsonArray();commands.forEach(a::add);j.add("submitted_commands",a);a=new JsonArray();for(String name:names())if(images.containsKey(name))a.add(images.get(name).deepCopy());j.add("images",a);a=new JsonArray();shapeChecks.forEach(a::add);j.add("shape_checks",a);j.add("blocks",blocks.evidence(c));var s=observed.get();if(s!=null){a=new JsonArray();s.states().forEach(a::add);j.add("actual_states",a);j.add("server_position",json(s.position()));}result=j;pendingResult.set(j.deepCopy());}
    private static JsonObject json(Vec3d v){var j=new JsonObject();j.addProperty("x",v.x);j.addProperty("y",v.y);j.addProperty("z",v.z);return j;}
    private static Vec3d vector(JsonObject j){return new Vec3d(j.get("x").getAsDouble(),j.get("y").getAsDouble(),j.get("z").getAsDouble());}
    private void writeSample(Sample sample)throws Exception{var f=sample.frame();var rgba=HudPixels.straightTopLeft(f.bottomUp(),f.width(),f.height());var png=HudPixels.png(rgba,f.width(),f.height());Path file=directory.resolve("shapes-"+sample.stage()+".png");Files.write(file,png,StandardOpenOption.CREATE_NEW);var p=new JsonObject();p.addProperty("stage",sample.stage());p.addProperty("file",file.getFileName().toString());p.addProperty("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));p.add("metadata",JsonParser.parseString(f.metadata()));
        if(lights||windows){
            p.addProperty("focus_depth_pixels",focusDepthPixels(sample,p.getAsJsonObject("metadata"),p));
            images.put(sample.stage(),p);return;
        }
        long occupied=0,empty=0,badOccupied=0,badEmpty=0;var v=sample.view();var right=v.forward().crossProduct(v.up()).normalize();double focal=f.height()/(2*Math.tan(v.verticalFovRadians()/2));var cube=new Box(sample.focus()).contract(.04);
        // Test interior pixels against the real vanilla shape, excluding edges,
        // crosshair, hand and HUD. Empty rays must also miss every other owned model.
        for(int y=(int)(f.height()*.15);y<f.height()*.7;y+=3)for(int x=(int)(f.width()*.2);x<f.width()*.65;x+=3){if(Math.abs(x-f.width()/2)<20&&Math.abs(y-f.height()/2)<20)continue;var direction=v.forward().add(right.multiply((x+.5-f.width()/2.0)/focal)).add(v.up().multiply((f.height()/2.0-y-.5)/focal)).normalize();var end=v.origin().add(direction.multiply(6));if(cube.raycast(v.origin(),end).isEmpty())continue;boolean inside=false,near=false;for(var b:sample.shapes()){if(b.contract(.025).raycast(v.origin(),end).isPresent())inside=true;if(b.expand(.025).raycast(v.origin(),end).isPresent())near=true;}int alpha=rgba[(y*f.width()+x)*4+3]&255;if(inside){occupied++;if(alpha<200)badOccupied++;}else if(!near){empty++;if(alpha>8)badEmpty++;}}
        p.addProperty("occupied_samples",occupied);p.addProperty("occupied_mismatches",badOccupied);p.addProperty("empty_samples",empty);p.addProperty("empty_mismatches",badEmpty);images.put(sample.stage(),p);
    }
    /** Invert GameplayWorldRenderer's perspective depth inside the target cell.
     * An opaque wall behind a missing ladder or torch must not pass the check. */
    private int focusDepthPixels(Sample sample,JsonObject meta,JsonObject proof){
        if(meta.get("rendered_world_blocks").getAsInt()==0)return 0;
        var f=sample.frame();byte[] layers=f.layersBottomUp();
        HudLayerPixels.require(layers,f.width(),f.height());int plane=HudPixels.byteSize(f.width(),f.height());
        var data=java.nio.ByteBuffer.wrap(layers).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        var camera=meta.getAsJsonObject("world_camera");
        double near=camera.get("near").getAsDouble(),far=camera.get("far").getAsDouble();
        var v=sample.view();var right=v.forward().crossProduct(v.up()).normalize();
        double focal=f.height()/(2*Math.tan(v.verticalFovRadians()/2));
        boolean attached=sample.stage().equals("ladder")||sample.stage().equals("wall_torch");
        var region=new Box(sample.focus()).expand(.003);
        boolean window=windows&&glazingView(sample.stage());
        var interior=new Box(sample.focus()).contract(.08);
        int pixels=0,rays=0,glass=0,backing=0,clear=0;
        for(int y=f.height()/4;y<3*f.height()/4;y+=2)for(int x=f.width()/4;x<3*f.width()/4;x+=2){
            int offset=(y*f.width()+x)*4;
            int alpha=layers[plane+offset+3]&255;
            if(!window&&alpha<200)continue;
            var direction=v.forward().add(right.multiply((x+.5-f.width()/2.0)/focal))
                    .add(v.up().multiply((y+.5-f.height()/2.0)/focal));
            // Only sample rays crossing the interior of the glass and
            // reaching the inset stone face, never pixels alongside it.
            boolean through=false;
            double rearX=sample.focus().getX()+1;
            if(window&&direction.x>0){
                var rear=v.origin().add(direction.multiply((rearX-v.origin().x)/direction.x));
                through=rear.y>interior.minY&&rear.y<interior.maxY&&rear.z>interior.minZ&&rear.z<interior.maxZ&&
                        interior.raycast(v.origin(),rear).isPresent();
                if(through){rays++;if(alpha<9)clear++;}
            }
            if(alpha<200)continue;
            float z=data.getFloat(plane*2+offset);
            if(!(z>0&&z<1))continue;
            double distance=near*far/(far-z*(far-near));
            var hit=v.origin().add(direction.multiply(distance));
            if(region.contains(hit)&&(!attached||hit.x<sample.focus().getX()+.99))pixels++;
            if(through){
                if(Math.abs(hit.x-rearX)<.003)backing++;
                else if(region.contains(hit)&&hit.x<rearX-.01)glass++;
            }
        }
        if(window){
            proof.addProperty("window_rays",rays);proof.addProperty("glass_pixels",glass);
            proof.addProperty("backing_pixels",backing);proof.addProperty("clear_pixels",clear);
        }
        return pixels;
    }
    private void writeLoop(){long seq=0;try{while(!closing){var sample=samples.poll();if(sample!=null)writeSample(sample);var proof=pendingResult.getAndSet(null);if(proof!=null){var w=pendingWitness.getAndSet(null);if(w!=null){save.verifyOwnership();Files.writeString(witness,w.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);}Files.writeString(directory.resolve("gameplay-shapes-fixture.json"),proof.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);written=true;}var f=hostForward;var j=new JsonObject();j.addProperty("schema",1);j.addProperty("source_kind","standalone_hud_physical_view_fixture");j.addProperty("run",identity.run());j.addProperty("patch_run",movement.surface().run());j.addProperty("patch_sha256",movement.surface().sha256());j.addProperty("target_pid",identity.targetPid());j.addProperty("target_start_filetime",Long.toUnsignedString(identity.targetStart()));j.addProperty("seq",++seq);j.addProperty("utc_ms",System.currentTimeMillis());j.add("forward",json(new Vec3d(f.x,-f.z,f.y)));j.add("up",json(new Vec3d(0,0,1)));Path temp=directory.resolve("host-view-fixture.tmp");Files.writeString(temp,j.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);if(HudFixtureCameraFiles.replace(temp,directory.resolve("host-view.json")))viewWrites++;Thread.sleep(25);}}catch(Exception e){failure.compareAndSet(null,e.toString());}}
    public void close(){if(closing)return;closing=true;var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player){movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}}
}

package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.util.List;

/** Build through the lower side, climb up to extend the platform, climb
 * down and return. One Survival break must collapse the saved structure. */
final class GameplayScaffoldFixture extends GameplayScenarioFixture<GameplayScaffoldFixture.State> {
    private static final BlockPos BASE=new BlockPos(2,64,0);
    private static final List<BlockPos> CELLS=List.of(BASE,BASE.up(),BASE.up(2),BASE.up(2).east());
    private static final String COLUMN="minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]",
            EDGE="minecraft:scaffolding[bottom=true,distance=1,waterlogged=false]";
    // West face of a corner pole, also hittable with an empty hand.
    private static final Vec3d SIDE=new Vec3d(2,64.6,.06);
    private static final List<String> SETUP=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:scaffolding 4");
    private final boolean reopen;
    private int sent,built;
    private boolean mining;

    record Scene(List<String> cells,int slot,int stock,boolean empty,Direction facing){
        static Scene read(PlayerEntity p){
            return new Scene(CELLS.stream().map(pos->GameplayBlocks.stateName(p.getWorld().getBlockState(pos))).toList(),
                    p.getInventory().selectedSlot,p.getInventory().count(Items.SCAFFOLDING),
                    p.getMainHandStack().isEmpty(),p.getHorizontalFacing());
        }
    }
    record State(Scene scene,boolean survival,Vec3d feet,boolean ground,boolean climbing,boolean sneak,
                 int mined,int drops,int picked,int falling){}
    GameplayScaffoldFixture(Setup setup){
        super(setup);reopen=setup.mode().endsWith("-reopen");heading=new Vec3d(1,0,.2).normalize();
    }
    @Override State read(ServerPlayerEntity p){
        var w=p.getServerWorld();var bounds=new Box(BASE).expand(10);var stats=p.getStatHandler();
        int drops=0;
        for(var item:w.getEntitiesByClass(ItemEntity.class,bounds,e->!e.isRemoved()&&e.getStack().isOf(Items.SCAFFOLDING)))
            drops+=item.getStack().getCount();
        return new State(Scene.read(p),p.interactionManager.getGameMode()==GameMode.SURVIVAL,p.getPos(),
                p.isOnGround(),p.isClimbing(),p.isSneaking(),stats.getStat(Stats.MINED,Blocks.SCAFFOLDING),
                drops,stats.getStat(Stats.PICKED_UP,Items.SCAFFOLDING),
                w.getEntitiesByClass(FallingBlockEntity.class,bounds,e->!e.isRemoved()).size());
    }
    @Override String detail(MinecraftClient c){return "client="+Scene.read(c.player)+" feet="+c.player.getPos()+" owned="+blocks.ownedBlocks();}
    @Override Vec3d look(MinecraftClient c){
        return c.player.getX()<1?Vec3d.ofCenter(BASE.up()).subtract(c.player.getEyePos()):heading;
    }
    @Override void inputTick(MinecraftClient c){
        var p=c.player;
        if(p.getX()>3||p.getX()<-1||Math.abs(p.getZ())>1)throw new IllegalStateException("Left scaffold lane");
        if(stage.equals("enter")&&p.getX()>=2.1||stage.equals("ascend")&&p.getY()>=67||
                stage.equals("return")&&p.getX()<=.45)hold(c);
        if(mining&&blocks.hasPendingAction()&&!c.world.isAir(BASE))aim(c,SIDE,false);
    }
    private boolean matches(MinecraftClient c,State s,int count){
        var confirmed=blocks.ownedBlockStates(c);
        if(confirmed.size()!=count||blocks.ownedCount()!=count||s.falling!=0)return false;
        for(int i=0;i<4;i++){
            String id=i<count?(i==3?EDGE:COLUMN):"minecraft:air";
            if(!s.scene.cells.get(i).equals(id))return false;
            var block=confirmed.get(CELLS.get(i));
            if(i<count&&(block==null||!id.equals(GameplayBlocks.stateName(block))))return false;
        }
        return count+s.scene.stock+s.drops==4&&s.drops+s.picked==(count==0&&reopen?4:0);
    }
    private void mark(String name,State s){
        var j=new JsonObject();
        j.addProperty("tick",tick);j.addProperty("x",s.feet.x);j.addProperty("y",s.feet.y);j.addProperty("z",s.feet.z);
        j.addProperty("climbing",s.climbing);j.addProperty("ground",s.ground);j.addProperty("sneak",s.sneak);
        j.addProperty("owned",blocks.ownedCount());j.addProperty("edge",s.scene.cells.get(3));j.addProperty("stock",s.scene.stock);
        j.addProperty("mined",s.mined);j.addProperty("drops",s.drops);j.addProperty("picked",s.picked);
        checks.add(name,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(mining){blocks.event(c,event(8,0));mining=false;}
        if(!reopen&&sent<SETUP.size()){command(c,SETUP.get(sent++));return;}
        var p=c.player;
        if(elapsed()<3||!s.survival||c.currentScreen!=null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                !s.scene.equals(Scene.read(p))||s.scene.facing!=Direction.EAST||!blocks.itemKeyReady(c))return;
        boolean still=s.ground&&p.isOnGround()&&s.feet.isInRange(p.getPos(),.02)&&p.getVelocity().horizontalLengthSquared()<1e-6;
        switch(stage){
            case "start"->{
                if(!still||!matches(c,s,reopen?4:0))return;
                if(reopen){
                    if(elapsed()<20||!movement.evidence(c).get("resume_position_restored").getAsBoolean()||!image("restored"))return;
                    mark("restored",s);key(c,'9');next("mine");
                }else{key(c,'1');next("build");}
            }
            case "build"->{
                if(elapsed()<8||s.scene.slot!=0||!p.getMainHandStack().isOf(Items.SCAFFOLDING)||!matches(c,s,built))return;
                if(built<3){
                    use(c,built==0?Vec3d.ofBottomCenter(BASE):SIDE,built==0);built++;next("build");
                }else if(image("column")){
                    mark("column",s);hold(c,'W');next("enter");
                }
            }
            case "enter"->{
                if(!still||!s.climbing||!p.isClimbing()||!BASE.equals(p.getBlockPos()))return;
                mark(stage,s);hold(c,0x20);next("ascend");
            }
            case "ascend"->{
                if(!checks.has("climbed")&&s.climbing&&p.isClimbing()&&Math.min(p.getY(),s.feet.y)>65.4)mark("climbed",s);
                if(!checks.has("climbed")||!still||Math.abs(s.feet.y-67)>.01||!matches(c,s,3))return;
                mark("top",s);use(c,p.getPos().add(.03,0,0),false);next("edge");
            }
            case "edge"->{
                if(elapsed()<10||!still||!matches(c,s,4))return;
                mark(stage,s);hold(c,0x10);next("down");
            }
            case "down"->{
                if(!still||!s.sneak||!p.isSneaking()||Math.abs(s.feet.y-64)>.01)return;
                mark(stage,s);hold(c,'S');next("return");
            }
            case "return"->{
                if(!still||s.sneak||s.feet.x>.6||Math.abs(s.feet.y-64)>.01||!matches(c,s,4)||!image("platform"))return;
                mark("platform",s);pass(c);
            }
            case "mine"->{
                if(s.scene.slot!=8||!s.scene.empty||!matches(c,s,4))return;
                aim(c,SIDE,false);mining=true;blocks.event(c,event(7,0));next("collapsed");
            }
            case "collapsed"->{
                if(elapsed()<24||s.mined!=1||!matches(c,s,0))return;
                mark(stage,s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}

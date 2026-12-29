package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.block.entity.SignText;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.SignEditScreen;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.util.List;

/** Normal sign edits and save packets. Read all four rows on each side
 * independently in the integrated server and the actual client. */
final class GameplaySignFixture extends GameplayScenarioFixture<GameplaySignFixture.State> {
    private static final BlockPos POST=new BlockPos(2,64,0),BASE=new BlockPos(2,64,-2),BACK=BASE.up(),WALL=BACK.west();
    private static final Vec3d OAK=Vec3d.ofBottomCenter(POST).add(0,.74,0),BOARD=new Vec3d(2,65.53,-1.5);
    // WallSignBlock's board starts 4.5/16 above the cell base. Enter the
    // stone through the gap below it, without clicking the supporting floor.
    private static final Vec3d GAP=new Vec3d(2,65.07,-1.5);
    private static final String ORIGINAL="East gate|meadow|bridge|",REVISED="The "+ORIGINAL,MARKET="Market|west road||";
    private static final List<String> SETUP=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:oak_sign",
            "item replace entity @s hotbar.1 with minecraft:stone 2",
            "item replace entity @s hotbar.2 with minecraft:spruce_sign",
            "item replace entity @s hotbar.3 with minecraft:glow_ink_sac",
            "item replace entity @s hotbar.4 with minecraft:diamond_pickaxe",
            "item replace entity @s hotbar.5 with minecraft:yellow_dye",
            "item replace entity @s hotbar.6 with minecraft:honeycomb");
    private final boolean reopen;
    private boolean mining,faceWall;
    private int sent,edits;
    private String afterEdit;

    record Board(String block,String front,String back,boolean glow,String color,boolean wax){
        static String lines(SignText text){
            var rows=new String[4];
            for(int i=0;i<4;i++)rows[i]=text.getMessage(i,false).getString();
            return String.join("|",rows);
        }
        static Board read(PlayerEntity p,BlockPos pos){
            var w=p.getWorld();var state=GameplayBlocks.stateName(w.getBlockState(pos));
            if(!(w.getBlockEntity(pos) instanceof SignBlockEntity sign))return new Board(state,"","",false,"",false);
            return new Board(state,lines(sign.getFrontText()),lines(sign.getBackText()),sign.getFrontText().isGlowing(),
                    sign.getFrontText().getColor().getName(),sign.isWaxed());
        }
        boolean has(String content,boolean glowing){return front.equals(content)&&back.equals("|||")&&glow==glowing;}
    }
    record Scene(Board oak,Board wall,boolean base,boolean support,int slot,int signs,int stone,int ink){
        static Scene read(PlayerEntity p){
            var inv=p.getInventory();var w=p.getWorld();
            return new Scene(Board.read(p,POST),Board.read(p,WALL),w.getBlockState(BASE).isOf(Blocks.STONE),
                    w.getBlockState(BACK).isOf(Blocks.STONE),inv.selectedSlot,inv.count(Items.SPRUCE_SIGN),
                    inv.count(Items.STONE),inv.count(Items.GLOW_INK_SAC));
        }
    }
    record State(Scene scene,boolean survival,Vec3d feet,BlockPos editing,int mined,int drops){}
    GameplaySignFixture(Setup setup){super(setup);faceWall=reopen=setup.mode().endsWith("-reopen");}
    @Override State read(ServerPlayerEntity p){
        var w=p.getServerWorld();int drops=0;BlockPos editing=null;
        for(var e:w.getEntitiesByClass(ItemEntity.class,new Box(WALL).expand(7),e->!e.isRemoved()&&e.getStack().isOf(Items.SPRUCE_SIGN)))
            drops+=e.getStack().getCount();
        for(var pos:List.of(POST,WALL))if(w.getBlockEntity(pos) instanceof SignBlockEntity sign&&p.getUuid().equals(sign.getEditor()))
            editing=pos;
        return new State(Scene.read(p),p.interactionManager.getGameMode()==GameMode.SURVIVAL,p.getPos(),editing,
                p.getStatHandler().getStat(Stats.MINED,Blocks.STONE),drops);
    }
    @Override Vec3d look(MinecraftClient c){return (faceWall?BOARD:OAK).subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return "screen="+c.currentScreen+" client="+Scene.read(c.player)+" owned="+blocks.ownedBlocks();}
    @Override void inputTick(MinecraftClient c){
        if(mining&&blocks.hasPendingAction()&&c.world.getBlockState(BACK).isOf(Blocks.STONE))aim(c,GAP,false);
    }
    private void text(MinecraftClient c,String text){text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));}
    private void edit(MinecraftClient c,int key){ui.apply(c,event(10,key));ui.apply(c,event(11,key));}
    private void mark(State s){
        var j=new JsonObject();var v=s.scene;
        j.addProperty("tick",tick);j.addProperty("edits",edits);j.addProperty("owned",blocks.ownedCount());
        j.addProperty("oak",v.oak.block);j.addProperty("post",v.oak.front);j.addProperty("glowing",v.oak.glow);
        j.addProperty("wall",v.wall.block);j.addProperty("board",v.wall.front);j.addProperty("mined",s.mined);
        j.addProperty("drops",s.drops);j.addProperty("signs",v.signs);j.addProperty("ink",v.ink);
        j.addProperty("color",v.oak.color);j.addProperty("waxed",v.oak.wax);
        checks.add(stage,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(mining){blocks.event(c,event(8,0));mining=false;}
        if(!reopen&&sent<SETUP.size()){command(c,SETUP.get(sent++));return;}
        if(!s.survival||elapsed()<3||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL)return;
        if(!s.feet.isInRange(new Vec3d(0,64,0),.01)||!s.feet.isInRange(c.player.getPos(),.01))
            throw new IllegalStateException("Player moved while typing");
        var v=s.scene;
        if(c.currentScreen instanceof SignEditScreen){
            if(ui.inputMode(c.currentScreen)!=2)throw new IllegalStateException("Sign lost text input");
            if(!(faceWall?WALL:POST).equals(s.editing))return;
            switch(stage){
                case "write"->{text(c,"East gatex");edit(c,8);edit(c,13);text(c,"meadow");edit(c,13);text(c,"bridge");afterEdit="oak";}
                case "rename"->{edit(c,36);text(c,"The ");afterEdit="edited";}
                case "label"->{text(c,"Market");edit(c,13);text(c,"west road");afterEdit="wall";}
                case "typing"->{
                    if(elapsed()<5||edits==0&&!image("typing"))return;
                    hold(c);edit(c,27);edits++;next(afterEdit);return;
                }
                default->throw new IllegalStateException("Unexpected sign editor at "+stage);
            }
            hold(c,'W');next("typing");return;
        }
        if(c.currentScreen!=null||s.editing!=null||!v.equals(Scene.read(c.player))||!blocks.itemKeyReady(c))return;
        switch(stage){
            case "start"->{
                if(reopen){
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
                    next("reloaded");
                }else if(v.slot==0&&v.stone==2&&v.ink==1&&v.signs==1){
                    use(c,Vec3d.ofBottomCenter(POST),true);next("write");
                }
            }
            case "write","rename","label"->{ /* Waiting for the server to open the editor. */ }
            case "oak"->{
                if(!v.oak.has(ORIGINAL,false)||blocks.ownedCount()!=1||!image(stage))return;
                mark(s);key(c,'9');next("empty");
            }
            case "empty"->{if(v.slot==8&&c.player.getMainHandStack().isEmpty()){use(c,OAK,false);next("rename");}}
            case "edited"->{
                if(!v.oak.has(REVISED,false)||!image(stage))return;
                mark(s);key(c,'4');next("ink");
            }
            case "ink"->{if(v.slot==3){use(c,OAK,false);next("glowing");}}
            case "glowing"->{
                if(!v.oak.has(REVISED,true)||v.ink!=0||!image(stage))return;
                mark(s);key(c,'6');next("dye");
            }
            case "dye"->{if(v.slot==5){use(c,OAK,false);next("dyed");}}
            case "dyed"->{
                if(!v.oak.color.equals("yellow")||!v.oak.has(REVISED,true)||
                        c.player.getInventory().count(Items.YELLOW_DYE)!=0||!image(stage))return;
                mark(s);key(c,'7');next("wax");
            }
            case "wax"->{if(v.slot==6){use(c,OAK,false);next("waxed");}}
            case "waxed"->{
                if(!v.oak.wax||c.player.getInventory().count(Items.HONEYCOMB)!=0)return;
                mark(s);key(c,'9');next("testlock");
            }
            case "testlock"->{if(v.slot==8){use(c,OAK,false);next("locked");}}
            case "locked"->{
                if(elapsed()<8||!v.oak.wax||!v.oak.has(REVISED,true))return;
                mark(s);faceWall=true;key(c,'2');next("stone");
            }
            case "stone"->{if(v.slot==1){use(c,Vec3d.ofBottomCenter(BASE),true);next("support");}}
            case "support"->{if(v.base&&v.stone==1){use(c,Vec3d.ofBottomCenter(BACK),false);next("mount");}}
            case "mount"->{if(v.support&&v.stone==0){key(c,'3');next("place");}}
            case "place"->{if(v.slot==2){use(c,BOARD,false);next("label");}}
            case "wall","reloaded"->{
                if(!v.wall.has(MARKET,false)||!v.oak.has(REVISED,true)||!v.support||!v.base||v.signs+s.drops!=0||
                        blocks.ownedCount()!=4||!image(stage))return;
                mark(s);
                if(reopen){key(c,'5');next("break");}else pass(c);
            }
            case "break"->{
                if(v.slot!=4||!c.player.getMainHandStack().isOf(Items.DIAMOND_PICKAXE))return;
                aim(c,GAP,false);mining=true;blocks.event(c,event(7,0));next("detached");
            }
            case "detached"->{
                if(elapsed()<18||s.mined!=1||!v.base||v.support||!v.wall.block.equals("minecraft:air")||
                        v.signs+s.drops!=1||!v.oak.has(REVISED,true)||blocks.ownedCount()!=2||!image(stage))return;
                mark(s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}

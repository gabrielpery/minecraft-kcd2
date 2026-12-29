package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import net.minecraft.world.GameRules;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Separate plots for random grass growth, a fern upgrade and a sunflower
 * cutting. All placements, fertilization and the upper-half harvest use input. */
final class GameplayMeadowFixture extends GameplayScenarioFixture<GameplayMeadowFixture.State> {
    private static final BlockPos TURF=new BlockPos(2,64,0),SUN=new BlockPos(-3,65,0),FERN=new BlockPos(0,65,-3);
    private static final List<BlockPos> SOIL=List.of(TURF.north(),TURF,TURF.south(),SUN.down(),FERN.down());
    private static final Set<String> WILD=Set.of("minecraft:short_grass","minecraft:dandelion","minecraft:poppy",
            "minecraft:blue_orchid","minecraft:allium","minecraft:azure_bluet","minecraft:red_tulip","minecraft:orange_tulip",
            "minecraft:white_tulip","minecraft:pink_tulip","minecraft:oxeye_daisy","minecraft:cornflower","minecraft:lily_of_the_valley");
    private static final List<String> SUPPLY=List.of("gamemode survival","gamerule randomTickSpeed 0",
            "item replace entity @s hotbar.0 with minecraft:grass_block 3",
            "item replace entity @s hotbar.1 with minecraft:dirt 2",
            "item replace entity @s hotbar.2 with minecraft:sunflower",
            "item replace entity @s hotbar.3 with minecraft:fern",
            "item replace entity @s hotbar.4 with minecraft:bone_meal 3");
    private static final List<String> SHOTS=List.of("planted","grass","fern","bloom");
    private final boolean reopen;
    private int sent,step;
    private boolean mining;

    record Scene(Map<BlockPos,String> cells,int slot,int turf,int dirt,int fern,int flowers,int meal){
        static Scene read(PlayerEntity p){
            // Read the entire admitted footprint independently of the ledger.
            var w=p.getWorld();var inv=p.getInventory();var cells=new HashMap<BlockPos,String>();
            for(var pos:BlockPos.iterate(new BlockPos(-4,64,-4),new BlockPos(3,67,3))){
                var block=w.getBlockState(pos);
                if(!block.isAir())cells.put(pos.toImmutable(),GameplayBlocks.stateName(block));
            }
            return new Scene(Map.copyOf(cells),inv.selectedSlot,inv.count(Items.GRASS_BLOCK),inv.count(Items.DIRT),
                    inv.count(Items.FERN),inv.count(Items.SUNFLOWER),inv.count(Items.BONE_MEAL));
        }
    }
    record State(Scene scene,boolean survival,int speed,int uses,int drops){}
    GameplayMeadowFixture(Setup setup){super(setup);reopen=setup.mode().equals("meadow-reopen");}
    @Override State read(ServerPlayerEntity p){
        int drops=0;
        for(var item:p.getServerWorld().getEntitiesByClass(ItemEntity.class,new Box(SUN).expand(8),e->!e.isRemoved())){
            if(!item.getStack().isOf(Items.SUNFLOWER))throw new IllegalStateException("Unexpected meadow drop");
            drops+=item.getStack().getCount();
        }
        return new State(Scene.read(p),p.interactionManager.getGameMode()==GameMode.SURVIVAL,
                p.getServerWorld().getGameRules().getInt(GameRules.RANDOM_TICK_SPEED),
                p.getStatHandler().getStat(Stats.USED,Items.BONE_MEAL),drops);
    }
    @Override Vec3d look(MinecraftClient c){
        var focus=reopen||step>=9?SUN:step==8?FERN:TURF.up();
        return Vec3d.ofCenter(focus).subtract(c.player.getEyePos());
    }
    // Sunflowers face east. Look west and test the flower head above
    // the stem, clear of the item drops at ground level.
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        if(!(name.equals("bloom")||name.equals("reloaded")||name.equals("cut")))return;
        int w=frame.width(),h=frame.height(),plane=HudPixels.byteSize(w,h),petals=0;
        byte[] pixels=frame.layersBottomUp();
        HudLayerPixels.require(pixels,w,h);
        for(int y=3*h/5;y<h;y++)for(int x=w/3;x<2*w/3;x++){
            int offset=plane+(y*w+x)*4;
            int r=pixels[offset]&255,g=pixels[offset+1]&255,b=pixels[offset+2]&255;
            if((pixels[offset+3]&255)>230&&r>120&&g>90&&r>=g&&g>b+45)petals++;
        }
        image.addProperty("petal_pixels",petals);
    }
    @Override String detail(MinecraftClient c){return "step="+step+" client="+Scene.read(c.player)+" owned="+blocks.ownedBlocks();}
    @Override void inputTick(MinecraftClient c){
        if(mining&&blocks.hasPendingAction()&&!c.world.isAir(SUN.up()))aim(c,Vec3d.ofCenter(SUN.up()),false);
    }
    private static boolean pair(Map<BlockPos,String> cells,BlockPos low,String id){
        return (id+"[half=lower]").equals(cells.get(low))&&(id+"[half=upper]").equals(cells.get(low.up()));
    }
    // A grass use may produce one to three roots and any mix of plains
    // flowers or grass. Count pairs once and reject orphan or off-plot cells.
    private static int roots(State s,int done){
        var v=s.scene;var cells=v.cells;
        int soils=Math.min(done,5),uses=Math.clamp(done-7,0,3);
        int flowers=done<6||done==10?1:done==11?2:0;
        if(v.turf!=Math.max(0,3-done)||v.dirt!=2-Math.max(0,soils-3)||v.fern!=(done>=7?0:1)||
                v.flowers+s.drops!=flowers||v.meal!=3-uses)return -1;
        int count=soils;
        for(int i=0;i<soils;i++)if(!(i<3?"minecraft:grass_block[snowy=false]":"minecraft:dirt").equals(cells.get(SOIL.get(i))))return -1;
        if(done>=6&&done<11){
            if(!pair(cells,SUN,"minecraft:sunflower"))return -1;
            count+=2;
        }
        if(done>=9){
            if(!pair(cells,FERN,"minecraft:large_fern"))return -1;
            count+=2;
        }else if(done>=7){
            if(!"minecraft:fern".equals(cells.get(FERN)))return -1;
            count++;
        }
        int wild=0;
        if(done>=8){
            for(int i=0;i<3;i++){
                var root=SOIL.get(i).up();var plant=cells.get(root);
                if(plant==null)continue;
                if(pair(cells,root,"minecraft:tall_grass"))count+=2;
                else if(WILD.contains(plant))count++;
                else return -1;
                wild++;
            }
            if(!cells.containsKey(TURF.up()))return -1;
        }
        return cells.size()==count?wild:-1;
    }
    private void mark(String name,State s,int roots){
        var cells=new JsonObject();s.scene.cells.forEach((pos,id)->cells.addProperty(pos.toShortString(),id));
        var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("roots",roots);j.addProperty("uses",s.uses);
        j.addProperty("meal",s.scene.meal);j.addProperty("flowers",s.scene.flowers);j.addProperty("drops",s.drops);
        j.addProperty("owned",cells.size());j.add("cells",cells);checks.add(name,j);
    }
    private int slot(){return step<3?0:step<5?1:Math.min(4,step-3);}
    @Override void advance(MinecraftClient c,State s){
        if(mining){blocks.event(c,event(8,0));mining=false;}
        if(!reopen&&sent<SUPPLY.size()){command(c,SUPPLY.get(sent++));return;}
        var v=s.scene;
        if(elapsed()<3||!s.survival||s.speed!=0||c.currentScreen!=null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                !v.equals(Scene.read(c.player))||!blocks.itemKeyReady(c))return;
        var confirmed=blocks.ownedBlockStates(c);
        if(confirmed.size()!=v.cells.size()||confirmed.entrySet().stream().anyMatch(e->
                !GameplayBlocks.stateName(e.getValue()).equals(v.cells.get(e.getKey()))))return;
        switch(stage){
            case "start"->{
                if(reopen){
                    int wild=roots(s,10);
                    if(wild<1||!movement.evidence(c).get("resume_position_restored").getAsBoolean()||!image("reloaded"))return;
                    mark("reloaded",s,wild);key(c,'1');next("harvest");
                }else if(roots(s,0)==0){key(c,'1');next("select");}
            }
            case "select"->{
                if(v.slot!=slot())return;
                var target=switch(step){
                    case 5->Vec3d.ofBottomCenter(SUN);
                    case 6->Vec3d.ofBottomCenter(FERN);
                    case 7->Vec3d.ofCenter(TURF);
                    case 8->Vec3d.ofBottomCenter(FERN).add(0,.3,0);
                    case 9->Vec3d.ofCenter(SUN.up());
                    default->Vec3d.ofBottomCenter(SOIL.get(step));
                };
                use(c,target,step<5);next("verify");
            }
            case "verify"->{
                int wild=roots(s,step+1);
                if(wild<0||s.uses!=3-v.meal)return;
                if(step>=6){
                    String shot=SHOTS.get(step-6);
                    if(!image(shot))return;
                    mark(shot,s,wild);
                }
                if(++step==10){pass(c);return;}
                if(v.slot!=slot())key(c,'1'+slot());
                next("select");
            }
            case "harvest"->{
                // The duplicate may have scattered close enough to be picked up
                // into the first vacant slot. It is harmless for left-click.
                var hand=c.player.getMainHandStack();
                if(elapsed()<12||v.slot!=0||!hand.isEmpty()&&!hand.isOf(Items.SUNFLOWER)||roots(s,10)<1)return;
                aim(c,Vec3d.ofCenter(SUN.up()),false);mining=true;blocks.event(c,event(7,0));next("cut");
            }
            case "cut"->{
                int wild=roots(s,11);
                if(elapsed()<20||wild<1||!image(stage))return;
                mark(stage,s,wild);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}

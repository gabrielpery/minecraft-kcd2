package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.entity.CampfireBlockEntity;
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

import java.util.Comparator;
import java.util.List;

/** Cook four portions in a saved Survival world. Minecraft owns the timers,
 * item scatter, durability and pickup. No time skips or inventory writes. */
final class GameplayCampfireFixture extends GameplayScenarioFixture<GameplayCampfireFixture.State> {
    private static final BlockPos FIRE=new BlockPos(2,64,0);
    private static final Vec3d BASE=Vec3d.ofBottomCenter(FIRE),AIM=BASE.add(0,.25,0);
    private static final Box AREA=new Box(FIRE).expand(8);
    private static final List<String> SUPPLY=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:campfire",
            "item replace entity @s hotbar.1 with minecraft:iron_shovel",
            "item replace entity @s hotbar.2 with minecraft:flint_and_steel",
            "item replace entity @s hotbar.3 with minecraft:beef 4");
    private static final List<String> STEPS=List.of("placed","cold","relit","one","two","three","cooking");
    private final boolean reopen;
    private int sent,step;

    record Scene(String block,int cooking,int fires,int shovel,int flint,int raw,int steak,int slot){
        static Scene read(PlayerEntity p){
            var w=p.getWorld();var inv=p.getInventory();
            var shovel=inv.getStack(1);var flint=inv.getStack(2);
            int portions=-1;
            if(w.getBlockEntity(FIRE) instanceof CampfireBlockEntity fire&&!fire.isRemoved()){
                var slots=fire.getItemsBeingCooked();
                if(slots.size()!=4)throw new IllegalStateException("Campfire slot count changed");
                portions=0;
                for(var s:slots)if(!s.isEmpty()){
                    if(!s.isOf(Items.BEEF)||s.getCount()!=1)throw new IllegalStateException("Unexpected campfire ingredient");
                    portions++;
                }
            }
            return new Scene(GameplayBlocks.stateName(w.getBlockState(FIRE)),portions,inv.count(Items.CAMPFIRE),
                    shovel.isOf(Items.IRON_SHOVEL)?shovel.getDamage():-1,flint.isOf(Items.FLINT_AND_STEEL)?flint.getDamage():-1,
                    inv.count(Items.BEEF),inv.count(Items.COOKED_BEEF),inv.selectedSlot);
        }
    }
    record State(Scene scene,boolean survival,int uses,int drops,int picked){}
    GameplayCampfireFixture(Setup setup){super(setup);reopen=setup.mode().equals("campfire-reopen");}

    @Override State read(ServerPlayerEntity p){
        int drops=0;
        for(var item:p.getServerWorld().getEntitiesByClass(ItemEntity.class,AREA,e->!e.isRemoved())){
            if(!item.getStack().isOf(Items.COOKED_BEEF))throw new IllegalStateException("Unexpected campfire drop");
            drops+=item.getStack().getCount();
        }
        var stats=p.getStatHandler();
        return new State(Scene.read(p),p.interactionManager.getGameMode()==GameMode.SURVIVAL,
                stats.getStat(Stats.CUSTOM,Stats.INTERACT_WITH_CAMPFIRE),drops,stats.getStat(Stats.PICKED_UP,Items.COOKED_BEEF));
    }
    @Override Vec3d look(MinecraftClient c){return AIM.subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return "step="+step+" client="+Scene.read(c.player)+" feet="+c.player.getPos();}
    @Override boolean acceptsImage(String name,JsonObject meta){
        return meta.get("rendered_world_blocks").getAsInt()==1&&
                (!name.equals("cooked")||meta.get("dropped_item_render_count").getAsInt()>0);
    }
    private boolean fire(MinecraftClient c,State s,boolean lit,int shovel,int flint,int portions){
        var v=s.scene;var cells=blocks.ownedBlockStates(c);var cell=cells.get(FIRE);
        return cells.size()==1&&cell!=null&&v.block.equals(GameplayBlocks.stateName(cell))&&
                v.block.equals("minecraft:campfire[facing=east,lit="+lit+",signal_fire=false,waterlogged=false]")&&
                v.fires==0&&v.shovel==shovel&&v.flint==flint&&v.cooking==portions&&v.steak==s.picked&&
                v.raw+v.cooking+v.steak+s.drops==4;
    }
    private void mark(String name,State s){
        var v=s.scene;var j=new JsonObject();
        j.addProperty("tick",tick);j.addProperty("block",v.block);j.addProperty("shovel",v.shovel);j.addProperty("flint",v.flint);
        j.addProperty("raw",v.raw);j.addProperty("cooking",v.cooking);j.addProperty("uses",s.uses);
        j.addProperty("drops",s.drops);j.addProperty("steak",v.steak);j.addProperty("picked",s.picked);
        checks.add(name,j);
    }
    @Override void inputTick(MinecraftClient c){
        if(!stage.equals("walk"))return;
        // Face east and approach each scattered stack after putting the fire out.
        var p=c.player;
        var item=c.world.getEntitiesByClass(ItemEntity.class,AREA,e->!e.isRemoved()&&e.getStack().isOf(Items.COOKED_BEEF))
                .stream().min(Comparator.comparingDouble(e->p.squaredDistanceTo(e))).orElse(null);
        if(item==null){hold(c);return;}
        var d=item.getPos().subtract(p.getPos());
        if(Math.abs(d.x)>.5)hold(c,d.x>0?'W':'S');
        else if(Math.abs(d.z)>.5)hold(c,d.z>0?'D':'A');
        else hold(c);
    }
    @Override void advance(MinecraftClient c,State s){
        if(!reopen&&sent<SUPPLY.size()){command(c,SUPPLY.get(sent++));return;}
        var v=s.scene;
        if(elapsed()<3||!s.survival||c.currentScreen!=null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                !v.equals(Scene.read(c.player))||!blocks.itemKeyReady(c))return;
        switch(stage){
            case "start"->{
                if(reopen){
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean()||
                            !fire(c,s,true,1,1,4)||!image("reloaded"))return;
                    mark("reloaded",s);next("simmer");
                }else{
                    if(blocks.ownedCount()!=0||v.fires!=1||v.shovel!=0||v.flint!=0||v.raw!=4)return;
                    key(c,'1');next("select");
                }
            }
            case "select"->{
                if(v.slot!=Math.min(step,3))return;
                use(c,step==0?BASE:AIM,step==0);next("verify");
            }
            case "verify"->{
                int portions=Math.max(0,step-2);String name=STEPS.get(step);
                if(!fire(c,s,step!=1,step>=1?1:0,step>=2?1:0,portions)||s.uses!=portions||v.raw!=4-portions||
                        (step==1||portions==4)&&!image(name))return;
                mark(name,s);
                if(++step==STEPS.size()){pass(c);return;}
                if(step<=3)key(c,'1'+step);
                next("select");
            }
            // Checkpoints keep a stalled world detectable during the 600-tick recipe.
            case "simmer","roast"->{
                if(elapsed()<190||!fire(c,s,true,1,1,4))return;
                mark(stage,s);next(stage.equals("simmer")?"roast":"cooked");
            }
            case "cooked"->{
                if(!fire(c,s,true,1,1,0)||s.drops==0||!image(stage))return;
                mark(stage,s);key(c,'2');next("shovel");
            }
            case "shovel"->{if(v.slot==1){use(c,AIM,false);next("safe");}}
            case "safe"->{if(fire(c,s,false,2,1,0))next("walk");}
            case "walk"->{
                if(!fire(c,s,false,2,1,0)||v.steak!=4)return;
                hold(c);next("picked");
            }
            case "picked"->{
                if(elapsed()<12||!fire(c,s,false,2,1,0)||s.picked!=4||!c.player.isOnGround())return;
                mark(stage,s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}

package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.item.Item;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.block.SaplingBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;
import net.minecraft.world.World;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Disposable Survival orchard. Inspected Yarn 1.21.1+build.3
 * SaplingBlock.canGrow (0.45 chance per use) and TreeConfiguredFeatures.birch
 * and oak. Keep consumed bone meal even when the stage stays the same. */
final class GameplayOrchardFixture extends GameplayScenarioFixture<GameplayOrchardFixture.State> {
    private record Species(String name,Block sapling,Block log,Block leaves,Item planks,int height){}
    private final Species species;
    private final boolean reopen;
    private static final BlockPos SOIL=new BlockPos(1,64,0),ROOT=SOIL.up();
    private static final int MEAL=64;
    private static final List<String> COMMANDS=List.of("gamemode survival","weather clear","gamerule randomTickSpeed 0",
            "item replace entity @s hotbar.0 with minecraft:dirt",
            "item replace entity @s hotbar.1 with minecraft:birch_sapling",
            "item replace entity @s hotbar.2 with minecraft:bone_meal "+MEAL,
            "item replace entity @s hotbar.3 with minecraft:iron_axe");

    record Plot(boolean soil,String base,int stage,int trunk,int leaves,Set<BlockPos> cells){
        static Plot read(World world,Species species){
            var soil=world.getBlockState(SOIL);var root=world.getBlockState(ROOT);
            var cells=new HashSet<BlockPos>();
            if(soil.isOf(Blocks.DIRT))cells.add(SOIL);
            else if(!soil.isAir())throw new IllegalStateException("Unexpected soil "+soil);
            int logs=0,leaves=0;
            // Independently read the entire tree footprint, including cells
            // that might have been missed by the ownership update.
            for(var p:BlockPos.iterate(ROOT.add(-2,0,-2),ROOT.add(2,8,2))){
                var b=world.getBlockState(p);
                if(b.isAir())continue;
                if(b.isOf(species.leaves))leaves++;
                else if(b.isOf(species.log)&&p.getX()==ROOT.getX()&&p.getZ()==ROOT.getZ())logs++;
                else if(!p.equals(ROOT)||!b.isOf(species.sapling))
                    throw new IllegalStateException("Unexpected orchard block "+b+" at "+p);
                cells.add(p.toImmutable());
            }
            boolean sapling=root.isOf(species.sapling);
            return new Plot(soil.isOf(Blocks.DIRT),sapling?species.name+"_sapling":root.isOf(species.log)?species.name+"_log":"air",
                    sapling?root.get(SaplingBlock.STAGE):-1,logs,leaves,Set.copyOf(cells));
        }
    }
    record Stock(int slot,int dirt,int saplings,int meal,int axes,int damage,int logs,int planks){
        static Stock read(PlayerEntity p,Species species){
            var inv=p.getInventory();
            return new Stock(inv.selectedSlot,inv.count(Items.DIRT),inv.count(species.sapling.asItem()),
                    inv.count(Items.BONE_MEAL),inv.count(Items.IRON_AXE),inv.getStack(3).getDamage(),inv.count(species.log.asItem()),inv.count(species.planks));
        }
        JsonObject json(Plot p){
            var j=new JsonObject();j.addProperty("slot",slot);j.addProperty("dirt",dirt);
            j.addProperty("saplings",saplings);j.addProperty("bone_meal",meal);j.addProperty("axes",axes);
            j.addProperty("axe_damage",damage);j.addProperty("player_logs",logs);j.addProperty("planks",planks);
            j.addProperty("soil",p.soil);j.addProperty("base",p.base);j.addProperty("stage",p.stage);
            j.addProperty("trunk",p.trunk);j.addProperty("leaves",p.leaves);return j;
        }
    }
    record State(String mode,int randomTicks,int uses,Stock stock,Plot plot,int drops,int crafted,int inputs,int cursor,boolean ready){}
    private final JsonArray growth=new JsonArray();
    private int sent,treeLogs,treeLeaves;
    private boolean budding;

    GameplayOrchardFixture(Setup setup){
        super(setup);checks.add("growth",growth);
        species=setup.mode().contains("-oak")?new Species("oak",Blocks.OAK_SAPLING,Blocks.OAK_LOG,Blocks.OAK_LEAVES,Items.OAK_PLANKS,4):
                new Species("birch",Blocks.BIRCH_SAPLING,Blocks.BIRCH_LOG,Blocks.BIRCH_LEAVES,Items.BIRCH_PLANKS,5);
        reopen=setup.mode().endsWith("-reopen");
    }
    @Override void begin(MinecraftClient c){
        if(blocks.ownedBlocks().isEmpty()==reopen||movement.surface().heightAt(1.5,.5)!=64)
            throw new IllegalStateException("Unexpected orchard checkpoint");
    }
    @Override State read(ServerPlayerEntity p){
        var world=p.getServerWorld();int drops=0;
        for(var e:world.getEntitiesByClass(ItemEntity.class,new Box(ROOT).expand(5),
                item->!item.isRemoved()&&item.getStack().isOf(species.log.asItem())))drops+=e.getStack().getCount();
        var h=p.playerScreenHandler;
        int inputs=0;for(int i=1;i<=4;i++)inputs+=h.getSlot(i).getStack().getCount();
        var result=h.getSlot(0).getStack();
        return new State(p.interactionManager.getGameMode().getName(),world.getGameRules().getInt(GameRules.RANDOM_TICK_SPEED),
                p.getStatHandler().getStat(Stats.USED,Items.BONE_MEAL),Stock.read(p,species),Plot.read(world,species),drops,
                p.getStatHandler().getStat(Stats.CRAFTED,species.planks),inputs,h.getCursorStack().getCount(),
                result.isOf(species.planks)&&result.getCount()==4);
    }
    @Override String detail(MinecraftClient c){return "uses="+growth.size()+" client="+Stock.read(c.player,species)+" owned="+blocks.ownedCount();}
    @Override Vec3d look(MinecraftClient c){
        return Vec3d.ofBottomCenter(ROOT).add(0,treeLogs>0?2.4:.1,0).subtract(c.player.getEyePos());
    }
    @Override void inputTick(MinecraftClient c){
        if(stage.equals("frame")&&c.player.getX()<=-1.9||stage.equals("pickup")&&c.player.getX()>=.58)hold(c);
        if(stage.equals("chop"))aim(c,Vec3d.ofCenter(ROOT),false);
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        var layers=frame.layersBottomUp();var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
        int plane=HudPixels.byteSize(frame.width(),frame.height()),visible=0;
        for(int i=0;i<plane;i+=4){
            float d=raw.getFloat(2*plane+i);
            if(!Float.isFinite(d)||d<0||d>1)throw new IllegalStateException("Invalid orchard depth");
            if((layers[plane+i+3]&255)>8&&d>0&&d<1)visible++;
        }
        int models=image.getAsJsonObject("metadata").get("rendered_world_blocks").getAsInt();
        if(visible<100||("sapling".equals(name)?models!=2:models<=2))
            throw new IllegalStateException("Missing orchard geometry at "+name);
        image.addProperty("world_with_depth_pixels",visible);image.addProperty("depth_finite_unit_range",true);
    }
    private void record(String name,State s,Stock local,Plot plot){
        var j=s.stock.json(s.plot);j.add("client",local.json(plot));j.addProperty("tick",tick);
        j.addProperty("mode",s.mode);j.addProperty("random_tick_speed",s.randomTicks);j.addProperty("meal_uses",s.uses);
        j.addProperty("crafted",s.crafted);j.addProperty("inputs",s.inputs);j.addProperty("cursor",s.cursor);
        j.addProperty("owned",s.plot.cells.size());j.addProperty("dropped_logs",s.drops);checks.add(name,j);
    }
    private void frame(MinecraftClient c,State s){
        var p=s.plot;
        if(!p.base.equals(species.name+"_log")||p.trunk<species.height||p.trunk>species.height+2||
                p.leaves==0||p.cells.size()!=1+p.trunk+p.leaves)
            throw new IllegalStateException("Incomplete tree growth");
        treeLogs=p.trunk;treeLeaves=p.leaves;checks.addProperty("bone_meal_spent",s.uses);
        // Back up using movement input so the crown fits in the view.
        hold(c,'S');next("frame");
    }
    private int sourceSlot;
    private void resume(MinecraftClient c,State state,Stock b,Plot p){
        if(!state.mode.equals("survival")||state.randomTicks!=0||b.damage!=1||!p.soil||
                !p.base.equals("air")||p.trunk<species.height-1||p.leaves<=0)
            throw new IllegalStateException("Orchard checkpoint differs");
        var handler=c.player.playerScreenHandler;
        switch(stage){
            case "start" -> {
                if(!movement.evidence(c).get("resume_position_restored").getAsBoolean()||
                        state.drops!=1||b.logs!=0||b.planks!=0||state.crafted!=0)return;
                treeLogs=p.trunk;
                if(!image("reloaded"))return;
                record("reloaded",state,b,p);hold(c,'W');next("pickup");
            }
            case "pickup" -> {
                if(state.drops!=0||b.logs!=1||c.player.getVelocity().horizontalLengthSquared()>.0001)return;
                hold(c);record("pickup",state,b,p);movement.suspend(c);key(c,'E');next("inventory");
            }
            case "inventory" -> {
                if(!(c.currentScreen instanceof InventoryScreen)||handler!=c.player.currentScreenHandler)return;
                if(handler.getCraftingWidth()!=2||handler.getCraftingHeight()!=2||handler.getCraftingResultSlotIndex()!=0||
                        handler.getCraftingSlotCount()!=5||state.cursor!=0||state.inputs!=0)
                    throw new IllegalStateException("Unexpected inventory grid");
                sourceSlot=handler.slots.stream().filter(slot->slot.inventory==c.player.getInventory()&&
                        slot.getStack().isOf(species.log.asItem())).findFirst().orElseThrow().id;
                click(c,sourceSlot,0);next("held");
            }
            case "held" -> {
                if(state.cursor!=1||!handler.getCursorStack().isOf(species.log.asItem()))return;
                click(c,1,0);next("recipe");
            }
            case "recipe" -> {
                if(!state.ready||state.inputs!=1||state.cursor!=0||
                        !handler.getSlot(0).getStack().isOf(species.planks)||handler.getSlot(0).getStack().getCount()!=4)return;
                record("recipe",state,b,p);click(c,0,0);next("output");
            }
            case "output" -> {
                if(state.cursor!=4||state.inputs!=0||!handler.getCursorStack().isOf(species.planks))return;
                click(c,sourceSlot,0);next("crafted");
            }
            case "crafted" -> {
                if(state.cursor!=0||state.inputs!=0||state.crafted!=4||b.logs!=0||b.planks!=4||state.drops!=0)return;
                record("crafted",state,b,p);key(c,'E');next("closed");
            }
            case "closed" -> {
                if(c.currentScreen!=null||handler!=c.player.currentScreenHandler||state.cursor!=0||b.planks!=4)return;
                record("closed",state,b,p);pass(c);
            }
            default -> throw new IllegalStateException("Unexpected recovery step");
        }
    }
    @Override void advance(MinecraftClient c,State s){
        var b=s.stock;var p=s.plot;var local=Stock.read(c.player,species);var plot=Plot.read(c.world,species);
        if(!local.equals(b)||!plot.equals(p)||!p.cells.equals(blocks.ownedBlocks()))return;
        if(reopen){resume(c,s,local,plot);return;}
        if(c.currentScreen!=null)return;
        boolean growing=stage.equals("natural")||stage.equals("settle");
        if(!stage.equals("start")&&(!s.mode.equals("survival")||c.player.isCreative()||!growing&&s.randomTicks!=0))
            throw new IllegalStateException("Orchard requires Survival with random ticks off");
        switch(stage){
            case "start" -> {
                if(sent<COMMANDS.size()){command(c,COMMANDS.get(sent++).replace("birch_sapling",species.name+"_sapling"));return;}
                if(!s.mode.equals("survival")||c.player.isCreative()||s.randomTicks!=0||s.uses!=0||s.drops!=0||
                        !p.cells.isEmpty()||!b.equals(new Stock(0,1,1,MEAL,1,0,0,0))||!c.player.getMainHandStack().isOf(Items.DIRT))return;
                record("supplied",s,local,plot);use(c,Vec3d.ofBottomCenter(SOIL),true);next("dirt");
            }
            case "dirt" -> {
                if(!p.cells.equals(Set.of(SOIL))||b.dirt!=0)return;
                record("dirt",s,local,plot);key(c,'2');next("plant");
            }
            case "plant" -> {
                if(b.slot!=1||!c.player.getMainHandStack().isOf(species.sapling.asItem()))return;
                use(c,Vec3d.ofBottomCenter(ROOT),false);next("sapling");
            }
            case "sapling" -> {
                if(!p.cells.equals(Set.of(SOIL,ROOT))||p.stage!=0||b.saplings!=0||b.meal!=MEAL||!image("sapling"))return;
                record("sapling",s,local,plot);
                if(species.log==Blocks.OAK_LOG){
                    // Exercise randomTick, including growth with no pending
                    // action. Accelerate only this fresh standalone world.
                    command(c,"time set noon");next("sun");
                }else{key(c,'3');next("feed");}
            }
            case "sun" -> {command(c,"gamerule randomTickSpeed 1536");next("natural");}
            case "natural" -> {
                if(s.randomTicks!=1536||p.stage>=0)return;
                if(s.uses!=0||b.meal!=MEAL)throw new IllegalStateException("Natural growth consumed an item");
                record("natural",s,local,plot);
                command(c,"gamerule randomTickSpeed 0");next("settle");
            }
            case "settle" -> {
                if(s.randomTicks!=0)return;
                frame(c,s);
            }
            case "feed" -> {
                if(b.meal==0)throw new IllegalStateException("Exhausted bone meal");
                if(b.slot!=2||!c.player.getMainHandStack().isOf(Items.BONE_MEAL)||p.stage<0)return;
                use(c,Vec3d.ofCenter(ROOT),false);next("fed");
            }
            case "fed" -> {
                if(s.uses!=growth.size()+1||b.meal!=MEAL-s.uses||!p.soil)return;
                var j=b.json(p);j.addProperty("tick",tick);j.addProperty("owned",p.cells.size());
                j.addProperty("meal_uses",s.uses);growth.add(j);
                if(p.stage==1&&!budding){record("budding",s,local,plot);budding=true;}
                if(p.stage>=0){next("feed");return;}
                if(!budding)throw new IllegalStateException("Skipped observed birch stage");
                frame(c,s);
            }
            case "frame" -> {
                if(c.player.getX()>-1.9||c.player.getVelocity().horizontalLengthSquared()>.0001)return;
                if(p.trunk!=treeLogs||p.leaves!=treeLeaves||!image("tree"))return;
                record("tree",s,local,plot);key(c,'4');next("axe");
            }
            case "axe" -> {
                if(b.slot!=3||!c.player.getMainHandStack().isOf(Items.IRON_AXE)||b.damage!=0||b.logs+s.drops!=0)return;
                aim(c,Vec3d.ofCenter(ROOT),false);blocks.event(c,event(7,0));next("chop");
            }
            case "chop" -> {
                blocks.event(c,event(8,0));next("loot");
            }
            case "loot" -> {
                if(!p.soil||!p.base.equals("air")||p.cells.contains(ROOT)||p.trunk!=treeLogs-1||p.leaves!=treeLeaves||
                        b.axes!=1||b.damage!=1||b.logs+s.drops!=1||b.meal!=MEAL-growth.size())return;
                record("harvested",s,local,plot);pass(c);
            }
            default -> throw new IllegalStateException("Unknown orchard stage");
        }
    }
}

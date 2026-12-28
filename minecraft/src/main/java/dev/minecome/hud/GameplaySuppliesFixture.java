package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.CraftingScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.screen.AbstractRecipeScreenHandler;
import net.minecraft.screen.CraftingScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Start a fresh Survival world and use its supplies through normal UI clicks.
 * Reopen the same build and turn two of the three remaining logs into a tool. */
final class GameplaySuppliesFixture extends GameplayScenarioFixture<GameplaySuppliesFixture.State> {
    private static final BlockPos TABLE=new BlockPos(1,64,0);
    private static final int LOG=0,TOOL=7,PLANK=8,STICK=13;
    private final boolean reopen;
    private final ArrayDeque<Click> pending=new ArrayDeque<>();
    private View beforeClick;
    private int lastClick,clicks;

    record Click(int slot,int button){}
    record Cell(String id,int count){
        static final Cell EMPTY=new Cell("minecraft:air",0);
        static Cell read(ItemStack stack){
            if(stack.isEmpty())return EMPTY;
            if(!ItemStack.areItemsAndComponentsEqual(stack,stack.getItem().getDefaultStack()))
                throw new IllegalStateException("Unexpected supply components "+stack);
            return new Cell(Registries.ITEM.getId(stack.getItem()).toString(),stack.getCount());
        }
        boolean is(String item,int n){return count==n&&(n==0||id.equals("minecraft:"+item));}
    }
    // Keep the complete inventory, cursor, inputs and output in each paired
    // sample, including armour and offhand. No stacks cross game threads.
    record View(int slot,List<Cell> bag,int handler,int sync,List<Cell> grid,Cell cursor,String block){
        static View read(PlayerEntity p){
            var inv=p.getInventory();var bag=new ArrayList<Cell>(inv.size());
            for(int i=0;i<inv.size();i++)bag.add(Cell.read(inv.getStack(i)));
            var h=p.currentScreenHandler;
            int width=h==p.playerScreenHandler?2:h instanceof CraftingScreenHandler?3:0;
            if(width==0||!(h instanceof AbstractRecipeScreenHandler<?,?> recipe)||
                    recipe.getCraftingWidth()!=width||recipe.getCraftingHeight()!=width||
                    recipe.getCraftingResultSlotIndex()!=0||recipe.getCraftingSlotCount()!=1+width*width)
                throw new IllegalStateException("Unexpected starter crafting handler");
            var grid=new ArrayList<Cell>(recipe.getCraftingSlotCount());
            for(int i=0;i<recipe.getCraftingSlotCount();i++)grid.add(Cell.read(h.getSlot(i).getStack()));
            return new View(inv.selectedSlot,List.copyOf(bag),width==3?1:0,h.syncId,List.copyOf(grid),
                    Cell.read(h.getCursorStack()),GameplayBlocks.stateName(p.getWorld().getBlockState(TABLE)));
        }
        boolean supplies(){
            return bag.get(1).is("dirt",12)&&bag.get(2).is("oak_sapling",2)&&bag.get(3).is("bone_meal",8)&&
                    bag.get(4).is("bread",8)&&bag.get(5).is("torch",4)&&bag.get(6).is("water_bucket",1)&&
                    bag.get(9).is("water_bucket",1)&&bag.get(10).is("lava_bucket",1)&&
                    bag.get(11).is("wheat_seeds",4)&&bag.get(12).is("carrot",2)&&
                    bag.subList(STICK+1,bag.size()).stream().allMatch(Cell.EMPTY::equals);
        }
        boolean stock(int logs,int planks,int sticks,String tool){
            return bag.get(LOG).is("oak_log",logs)&&bag.get(PLANK).is("oak_planks",planks)&&
                    bag.get(STICK).is("stick",sticks)&&(tool==null?bag.get(TOOL).equals(Cell.EMPTY):bag.get(TOOL).is(tool,1));
        }
        int count(String item){return bag.stream().filter(c->c.id.equals("minecraft:"+item)).mapToInt(Cell::count).sum();}
        int inputs(){return grid.stream().skip(1).mapToInt(Cell::count).sum();}
        boolean result(String item,int n,int inputs){
            return cursor.equals(Cell.EMPTY)&&grid.getFirst().is(item,n)&&inputs()==inputs;
        }
        boolean clean(){return result("air",0,0);}
    }
    record State(String mode,View view,int planks,int tables,int sticks,int picks){
        boolean crafted(int lumber,int benches,int rods,int tools){
            return planks==lumber&&tables==benches&&sticks==rods&&picks==tools;
        }
    }
    GameplaySuppliesFixture(Setup setup){
        super(setup);reopen=setup.mode().endsWith("-reopen");
    }
    @Override void begin(MinecraftClient c){
        if(!blocks.ownedBlocks().equals(reopen?Set.of(TABLE):Set.of())||movement.surface().heightAt(1.5,.5)!=64)
            throw new IllegalStateException("Unexpected starter build or terrain");
        if(reopen)next("reloaded");
    }
    @Override State read(ServerPlayerEntity p){
        var stats=p.getStatHandler();
        return new State(p.interactionManager.getGameMode().getName(),View.read(p),
                stats.getStat(Stats.CRAFTED,Items.OAK_PLANKS),stats.getStat(Stats.CRAFTED,Items.CRAFTING_TABLE),
                stats.getStat(Stats.CRAFTED,Items.STICK),stats.getStat(Stats.CRAFTED,Items.WOODEN_PICKAXE));
    }
    @Override String detail(MinecraftClient c){
        return "screen="+c.currentScreen+" local="+View.read(c.player)+" pending="+pending+" owned="+blocks.ownedBlocks();
    }
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofCenter(TABLE).subtract(c.player.getEyePos());}
    private void mark(State s){
        var j=new JsonObject();var v=s.view;
        j.addProperty("mode",s.mode);j.addProperty("slot",v.slot);j.addProperty("tick",tick);
        j.addProperty("logs",v.count("oak_log"));j.addProperty("planks",v.count("oak_planks"));
        j.addProperty("tables",v.count("crafting_table"));j.addProperty("sticks",v.count("stick"));
        j.addProperty("picks",v.count("wooden_pickaxe"));j.addProperty("supplies_intact",v.supplies());
        j.addProperty("dirt",v.count("dirt"));j.addProperty("saplings",v.count("oak_sapling"));
        j.addProperty("bone_meal",v.count("bone_meal"));j.addProperty("bread",v.count("bread"));
        j.addProperty("torches",v.count("torch"));j.addProperty("water_buckets",v.count("water_bucket"));
        j.addProperty("lava_buckets",v.count("lava_bucket"));j.addProperty("seeds",v.count("wheat_seeds"));
        j.addProperty("carrots",v.count("carrot"));j.addProperty("owned",blocks.ownedCount());j.addProperty("block",v.block);
        j.addProperty("crafted_planks",s.planks);j.addProperty("crafted_sticks",s.sticks);
        j.addProperty("crafted_tables",s.tables);j.addProperty("crafted_pickaxes",s.picks);
        j.addProperty("handler",v.handler);j.addProperty("inputs",v.inputs());j.addProperty("cursor",v.cursor.count);
        j.addProperty("output",v.grid.getFirst().id);j.addProperty("mouse_clicks",clicks);
        checks.add(stage,j);
    }
    private int playerSlot(MinecraftClient c,int index){
        return c.player.currentScreenHandler.slots.stream()
                .filter(s->s.inventory==c.player.getInventory()&&s.getIndex()==index).findFirst().orElseThrow().id;
    }
    private void distribute(MinecraftClient c,int source,int... cells){
        int slot=playerSlot(c,source);
        int count=c.player.getInventory().getStack(source).getCount();
        if(count<cells.length)throw new IllegalStateException("Missing crafting ingredients");
        pending.add(new Click(slot,0));
        for(int cell:cells)pending.add(new Click(cell,1));
        if(count>cells.length)pending.add(new Click(slot,0));
    }
    private void take(MinecraftClient c,int times,int destination,String step){
        for(int i=0;i<times;i++)pending.add(new Click(0,0));
        pending.add(new Click(playerSlot(c,destination),0));next(step);
    }
    private boolean menu(MinecraftClient c,View v){
        return reopen?c.currentScreen instanceof CraftingScreen screen&&v.handler==1&&
                screen.getScreenHandler()==c.player.currentScreenHandler:
                c.currentScreen instanceof InventoryScreen inventory&&v.handler==0&&
                inventory.getScreenHandler()==c.player.playerScreenHandler;
    }
    @Override void advance(MinecraftClient c,State s){
        var v=s.view;
        if(!s.mode.equals("survival")||c.interactionManager==null||
                c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||!v.equals(View.read(c.player)))return;
        boolean placed=reopen||stage.equals("placed");
        if(!v.block.equals(placed?"minecraft:crafting_table":"minecraft:air")||
                !blocks.ownedBlocks().equals(placed?Set.of(TABLE):Set.of()))return;
        if(!v.supplies()){
            if(stage.equals("start")&&elapsed()<20)return;
            throw new IllegalStateException("Starter slots differ "+v.bag);
        }
        // Each click must change the authoritative slots and match the client
        // before the next click. Avoid treating the second result as a double-click.
        if(beforeClick!=null&&beforeClick.equals(v))return;
        beforeClick=null;
        if(!pending.isEmpty()){
            if(!menu(c,v))throw new IllegalStateException("Lost active crafting menu");
            if(clicks>0&&tick-lastClick<2)return;
            var action=pending.removeFirst();beforeClick=v;lastClick=tick;clicks++;
            click(c,action.slot,action.button);return;
        }
        switch(stage){
            case "start"->{
                if(c.currentScreen!=null||v.handler!=0||!v.clean()||!v.stock(4,0,0,null)||!s.crafted(0,0,0,0))return;
                mark(s);movement.suspend(c);key(c,'E');next("grid");
            }
            case "reloaded"->{
                if(c.currentScreen!=null||v.handler!=0||!v.clean()||!v.stock(3,0,0,null)||!s.crafted(4,1,0,0)||
                        !movement.evidence(c).get("resume_position_restored").getAsBoolean()||!image("reloaded"))return;
                mark(s);key(c,'8');next("open");
            }
            case "open"->{
                if(c.currentScreen!=null||v.slot!=TOOL||!c.player.getMainHandStack().isEmpty()||!blocks.itemKeyReady(c))return;
                use(c,Vec3d.ofCenter(TABLE),false);next("grid");
            }
            case "grid"->{
                if(!menu(c,v)||!v.clean())return;
                if(reopen)distribute(c,LOG,1,1);else distribute(c,LOG,1);
                next("lumber");
            }
            case "lumber"->{
                if(!menu(c,v)||!v.result("oak_planks",4,reopen?2:1))return;
                take(c,reopen?2:1,PLANK,"planks");
            }
            case "planks"->{
                if(!v.clean()||!menu(c,v))return;
                if(reopen){
                    if(!v.stock(1,8,0,null)||!s.crafted(12,1,0,0))return;
                    mark(s);distribute(c,PLANK,1,4);next("rods");
                }else{
                    if(!v.stock(3,4,0,null)||!s.crafted(4,0,0,0))return;
                    mark(s);distribute(c,PLANK,1,2,3,4);next("bench");
                }
            }
            case "bench"->{
                if(!menu(c,v)||!v.result("crafting_table",1,4))return;
                take(c,1,TOOL,"table");
            }
            case "table"->{
                if(!menu(c,v)||!v.clean()||!v.stock(3,0,0,"crafting_table")||!s.crafted(4,1,0,0))return;
                mark(s);key(c,'E');key(c,'8');next("place");
            }
            case "place"->{
                if(c.currentScreen!=null||v.slot!=TOOL||!c.player.getMainHandStack().isOf(Items.CRAFTING_TABLE)||
                        !blocks.itemKeyReady(c))return;
                use(c,Vec3d.ofBottomCenter(TABLE),true);next("placed");
            }
            case "placed"->{
                if(c.currentScreen!=null||!v.clean()||!v.stock(3,0,0,null)||!s.crafted(4,1,0,0)||!image("placed"))return;
                mark(s);pass(c);
            }
            case "rods"->{
                if(!menu(c,v)||!v.result("stick",4,2))return;
                take(c,1,STICK,"sticks");
            }
            case "sticks"->{
                if(!menu(c,v)||!v.clean()||!v.stock(1,6,4,null)||!s.crafted(12,1,4,0))return;
                mark(s);distribute(c,PLANK,1,2,3);distribute(c,STICK,5,8);next("recipe");
            }
            case "recipe"->{
                if(!menu(c,v)||!v.stock(1,3,2,null)||!v.result("wooden_pickaxe",1,5)||!image("recipe"))return;
                mark(s);take(c,1,TOOL,"crafted");
            }
            case "crafted"->{
                if(!menu(c,v)||!v.clean()||!v.stock(1,3,2,"wooden_pickaxe")||!s.crafted(12,1,4,1))return;
                key(c,'E');key(c,'8');next("equipped");
            }
            case "equipped"->{
                if(c.currentScreen!=null||v.handler!=0||v.slot!=TOOL||!v.clean()||!v.stock(1,3,2,"wooden_pickaxe")||
                        !s.crafted(12,1,4,1)||!c.player.getMainHandStack().isOf(Items.WOODEN_PICKAXE)||!image("equipped"))return;
                mark(s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        var layers=frame.layersBottomUp();var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
        int plane=HudPixels.byteSize(frame.width(),frame.height()),visible=0;
        for(int i=0;i<plane;i+=4){
            float d=raw.getFloat(2*plane+i);
            if(!Float.isFinite(d)||d<0||d>1)throw new IllegalStateException("Invalid starter table depth");
            if((layers[plane+i+3]&255)>8&&d>0&&d<1)visible++;
        }
        if(visible<100||image.getAsJsonObject("metadata").get("rendered_world_blocks").getAsInt()!=1)
            throw new IllegalStateException("Missing starter table geometry at "+name);
        image.addProperty("world_with_depth_pixels",visible);
    }
}

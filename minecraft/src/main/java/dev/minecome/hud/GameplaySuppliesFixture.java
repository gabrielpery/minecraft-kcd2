package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.CraftingScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.screen.AbstractRecipeScreenHandler;
import net.minecraft.screen.CraftingScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import net.minecraft.world.World;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Start a fresh Survival world and use its supplies through normal UI clicks.
 * Reopen to craft and use a pickaxe, then verify depletion on a third launch. */
final class GameplaySuppliesFixture extends GameplayScenarioFixture<GameplaySuppliesFixture.State> {
    private static final BlockPos TABLE=new BlockPos(1,64,0),TARGET=new BlockPos(0,64,2);
    // Independently specify the expected outcrop on the fixed level capture.
    private static final Map<BlockPos,Block> OUTCROP=Map.of(
            new BlockPos(-2,64,2),Blocks.COAL_ORE,new BlockPos(2,64,2),Blocks.COAL_ORE,
            new BlockPos(-1,64,2),Blocks.STONE,TARGET,Blocks.STONE,new BlockPos(1,64,2),Blocks.STONE,
            new BlockPos(-1,64,3),Blocks.IRON_ORE,new BlockPos(0,64,3),Blocks.IRON_ORE,
            new BlockPos(1,64,3),Blocks.IRON_ORE,new BlockPos(-1,65,3),Blocks.STONE);
    private static final int LOG=0,TOOL=7,PLANK=8,STICK=14,COBBLE=15;
    private final boolean reopen,returning;
    private final ArrayDeque<Click> pending=new ArrayDeque<>();
    private View beforeClick;
    private int lastClick,clicks;

    record Site(String table,String target,int stone,int coal,int iron,Set<BlockPos> cells){
        static Site read(World world){
            var cells=new HashSet<BlockPos>();int stone=0,coal=0,iron=0;
            for(var entry:OUTCROP.entrySet()){
                var block=entry.getValue();
                if(!world.getBlockState(entry.getKey()).isOf(block))continue;
                cells.add(entry.getKey());
                if(block==Blocks.STONE)stone++;
                else if(block==Blocks.COAL_ORE)coal++;
                else if(block==Blocks.IRON_ORE)iron++;
            }
            var table=world.getBlockState(TABLE);
            if(table.isOf(Blocks.CRAFTING_TABLE))cells.add(TABLE);
            return new Site(GameplayBlocks.stateName(table),GameplayBlocks.stateName(world.getBlockState(TARGET)),
                    stone,coal,iron,Set.copyOf(cells));
        }
        boolean matches(boolean placed,boolean mined){
            return table.equals(placed?"minecraft:crafting_table":"minecraft:air")&&
                    target.equals(mined?"minecraft:air":"minecraft:stone")&&stone==(mined?3:4)&&coal==2&&iron==3;
        }
    }
    record Click(int slot,int button){}
    record Cell(String id,int count){
        static final Cell EMPTY=new Cell("minecraft:air",0);
        static Cell read(ItemStack stack){
            if(stack.isEmpty())return EMPTY;
            if(!ItemStack.areItemsAndComponentsEqual(stack,stack.getItem().getDefaultStack())&&
                    !(stack.isOf(Items.WOODEN_PICKAXE)&&stack.getDamage()==1&&!stack.hasEnchantments()))
                throw new IllegalStateException("Unexpected supply components "+stack);
            return new Cell(Registries.ITEM.getId(stack.getItem()).toString(),stack.getCount());
        }
        boolean is(String item,int n){return count==n&&(n==0||id.equals("minecraft:"+item));}
    }
    // Keep the complete inventory, cursor, inputs and output in each paired
    // sample, including armour and offhand. No stacks cross game threads.
    record View(int slot,List<Cell> bag,int handler,int sync,List<Cell> grid,Cell cursor,Site site,int damage){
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
                    Cell.read(h.getCursorStack()),Site.read(p.getWorld()),inv.getStack(TOOL).getDamage());
        }
        boolean supplies(){
            return bag.get(1).is("dirt",12)&&bag.get(2).is("oak_sapling",2)&&bag.get(3).is("bone_meal",8)&&
                    bag.get(4).is("bread",8)&&bag.get(5).is("torch",4)&&bag.get(6).is("water_bucket",1)&&
                    bag.get(9).is("water_bucket",1)&&bag.get(10).is("lava_bucket",1)&&
                    bag.get(11).is("wheat_seeds",4)&&bag.get(12).is("carrot",2)&&bag.get(13).is("sugar_cane",1)&&
                    (bag.get(COBBLE).equals(Cell.EMPTY)||bag.get(COBBLE).is("cobblestone",1))&&
                    bag.subList(COBBLE+1,bag.size()).stream().allMatch(Cell.EMPTY::equals);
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
    record State(String mode,View view,int planks,int tables,int sticks,int picks,int mined,int pickedUp,int drops,
                 Vec3d position,Vec3d look){
        boolean crafted(int lumber,int benches,int rods,int tools){
            return planks==lumber&&tables==benches&&sticks==rods&&picks==tools;
        }
    }
    GameplaySuppliesFixture(Setup setup){
        super(setup);reopen=setup.mode().endsWith("-reopen");returning=setup.mode().endsWith("-return");
    }
    @Override void begin(MinecraftClient c){
        if(movement.surface().heightAt(1.5,.5)!=64||movement.surface().heightAt(.5,2.5)!=64)
            throw new IllegalStateException("Unexpected starter terrain");
        if(returning)next("depleted");else if(reopen)next("reloaded");
    }
    @Override State read(ServerPlayerEntity p){
        var stats=p.getStatHandler();
        int drops=0;
        for(var item:p.getWorld().getEntitiesByClass(ItemEntity.class,new Box(TARGET).expand(5),
                e->!e.isRemoved()&&e.getStack().isOf(Items.COBBLESTONE)))drops+=item.getStack().getCount();
        return new State(p.interactionManager.getGameMode().getName(),View.read(p),
                stats.getStat(Stats.CRAFTED,Items.OAK_PLANKS),stats.getStat(Stats.CRAFTED,Items.CRAFTING_TABLE),
                stats.getStat(Stats.CRAFTED,Items.STICK),stats.getStat(Stats.CRAFTED,Items.WOODEN_PICKAXE),
                stats.getStat(Stats.MINED,Blocks.STONE),stats.getStat(Stats.PICKED_UP,Items.COBBLESTONE),drops,
                p.getPos(),p.getRotationVector());
    }
    @Override String detail(MinecraftClient c){
        return "screen="+c.currentScreen+" local="+View.read(c.player)+" pending="+pending+" owned="+blocks.ownedBlocks();
    }
    @Override Vec3d look(MinecraftClient c){
        var target=switch(stage){
            case "focus","mine","loot","mined","depleted"->TARGET;
            default->TABLE;
        };
        return Vec3d.ofCenter(target).subtract(c.player.getEyePos());
    }
    @Override void inputTick(MinecraftClient c){
        // Refresh the held aim only for the original block. A new aim after
        // confirmation would start mining the iron ore behind it.
        if(stage.equals("mine")&&blocks.hasPendingAction()&&c.world.getBlockState(TARGET).isOf(Blocks.STONE))
            aim(c,Vec3d.ofCenter(TARGET),false);
        if(stage.equals("mined")&&(c.player.getZ()>=1.65||c.player.getInventory().count(Items.COBBLESTONE)>0))
            hold(c);
    }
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
        j.addProperty("sugar_cane",v.count("sugar_cane"));
        j.addProperty("free_hotbar",v.bag.subList(0,9).stream().filter(Cell.EMPTY::equals).count());
        j.addProperty("carrots",v.count("carrot"));j.addProperty("owned",blocks.ownedCount());j.addProperty("block",v.site.table);
        j.addProperty("target",v.site.target);j.addProperty("stone",v.site.stone);
        j.addProperty("coal_ore",v.site.coal);j.addProperty("iron_ore",v.site.iron);
        j.addProperty("cobblestone",v.count("cobblestone"));j.addProperty("pickaxe_damage",v.damage);
        j.addProperty("mined_stone",s.mined);j.addProperty("picked_up",s.pickedUp);j.addProperty("drops",s.drops);
        j.addProperty("x",s.position.x);j.addProperty("y",s.position.y);j.addProperty("z",s.position.z);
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
        // The shared runner suppresses advance() while a block action is pending.
        if(stage.equals("mine")){blocks.event(c,event(8,0));next("loot");return;}
        var v=s.view;
        if(!s.mode.equals("survival")||c.interactionManager==null||
                c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||!v.equals(View.read(c.player)))return;
        boolean placed=reopen||returning||stage.equals("placed");
        boolean mined=returning||stage.equals("loot")||stage.equals("mined");
        if(!v.site.matches(placed,mined)||!blocks.ownedBlocks().equals(v.site.cells))return;
        if(!mined&&(s.mined!=0||s.pickedUp!=0||s.drops!=0||v.damage!=0||v.count("cobblestone")!=0))
            throw new IllegalStateException("Unexpected mining progress before use");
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
                mark(s);heading=Vec3d.ofCenter(TARGET).subtract(c.player.getEyePos()).normalize();next("focus");
            }
            case "focus"->{
                if(elapsed()<3||!blocks.itemKeyReady(c)||s.look.dotProduct(heading)<.999||
                        c.player.getRotationVector().dotProduct(heading)<.999)return;
                aim(c,Vec3d.ofCenter(TARGET),false);blocks.event(c,event(7,0));next("mine");
            }
            case "loot"->{
                if(s.mined!=1||v.damage!=1||s.drops+v.count("cobblestone")!=1)return;
                var proof=blocks.evidence(c);
                if(proof.get("survival_breaks").getAsLong()!=1||proof.get("survival_preserved_ticks").getAsLong()<2)
                    throw new IllegalStateException("Missing held Survival mining");
                if(s.drops==1)hold(c,'W');
                next("mined");
            }
            case "mined","depleted"->{
                if(c.currentScreen!=null||v.handler!=0||!v.clean()||!v.stock(1,3,2,"wooden_pickaxe")||
                        !s.crafted(12,1,4,1)||s.mined!=1||s.pickedUp!=1||s.drops!=0||v.damage!=1||
                        v.count("cobblestone")!=1||!s.position.isInRange(c.player.getPos(),.01)||
                        c.player.getVelocity().horizontalLengthSquared()>1e-6||elapsed()<12)return;
                if(returning&&!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
                if(!image(stage))return;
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
        if(visible<100||image.getAsJsonObject("metadata").get("rendered_world_blocks").getAsInt()<1)
            throw new IllegalStateException("Missing starter geometry at "+name);
        image.addProperty("world_with_depth_pixels",visible);
    }
}

package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.*;
import dev.minecome.hud.mixin.HudHandledScreenAccessor;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.SmithingScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.screen.SmithingScreenHandler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;
import static net.minecraft.screen.SmithingScreenHandler.*;

/** Survival smithing through the real screen. Supplies are the only setup
 * commands. The observer reads the integrated server on its own thread. */
final class GameplaySmithingFixture {
    private record Gear(String item,int count,int damage,int work,String name,Map<String,Integer> enchants,
                        String pattern,String material){
        Gear(String item,int count){this(item,count,0,0,"",Map.of(),"","");}
    }
    private static Gear armor(String item,boolean trimmed){
        return new Gear(item,1,27,7,"Forge Ward 2",Map.of("minecraft:protection",3,"minecraft:unbreaking",2),
                trimmed?"minecraft:sentry":"",trimmed?"minecraft:gold":"");
    }
    private static final Gear EMPTY=new Gear("air",0),TABLE=new Gear("smithing_table",1),
            UPGRADE=new Gear("netherite_upgrade_smithing_template",1),INGOT=new Gear("netherite_ingot",1),
            TEMPLATES=new Gear("sentry_armor_trim_smithing_template",2),GOLD=new Gear("gold_ingot",2),
            LEFT_TEMPLATE=new Gear(TEMPLATES.item(),1),LEFT_GOLD=new Gear(GOLD.item(),1),
            DIAMOND=armor("diamond_chestplate",false),NETHERITE=armor("netherite_chestplate",false),
            TRIMMED=armor("netherite_chestplate",true);
    private static final Vec3d EAST=new Vec3d(1,0,0);
    private static final List<Gear> CLEAR=List.of(EMPTY,EMPTY,EMPTY,EMPTY);
    private static final List<Gear> PREVIEW=List.of(UPGRADE,DIAMOND,INGOT,NETHERITE);
    private record Contents(int sync,int selected,int xp,Gear cursor,List<Gear> slots,List<Gear> inventory){
        boolean open(){return sync>0;}
        // All expected stacks are distinct. Vanilla may move them on close.
        boolean has(Gear... stacks){return inventory.size()==stacks.length&&inventory.containsAll(List.of(stacks));}
    }
    private record State(long at,int tick,String mode,String block,Vec3d position,Contents contents){}
    // Yarn 1.21.1+build.3 SmithingScreen.drawBackground draws the stand at
    // x+141,y+75. Measure the chest, excluding the material and output slots.
    private record Preview(int x,int y,int width,int height){
        static Preview locate(SmithingScreen screen){
            var origin=(HudHandledScreenAccessor)screen;
            return new Preview(origin.minecome$originX()+125,origin.minecome$originY()+35,screen.width,screen.height);
        }
        int goldPermille(HudReadback.Completed f){
            int x0=x*f.width()/width,x1=(x+32)*f.width()/width;
            int y0=y*f.height()/height,y1=(y+20)*f.height()/height;
            if(x0<0||x1>f.width()||y0<0||y1>f.height()||x0>=x1||y0>=y1)
                throw new IllegalArgumentException("Smithing preview outside frame");
            int gold=0;
            byte[] rgba=f.layersBottomUp();
            for(int v=y0;v<y1;v++)for(int u=x0;u<x1;u++){
                int i=4*((f.height()-v-1)*f.width()+u);
                int r=rgba[i]&255,g=rgba[i+1]&255,b=rgba[i+2]&255;
                if((rgba[i+3]&255)>240&&r>120&&g>88&&g-b>=26&&r>=g)gold++;
            }
            return (int)(gold*1000L/((x1-x0)*(y1-y0)));
        }
    }
    private record Sample(String name,HudReadback.Completed frame,Preview preview){}
    private final String mode;
    private final boolean connected,resume;
    private final GameplayBlocks blocks;
    private final GameplayMovement movement;
    private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;
    private final Path directory,witness;
    private final Consumer<JsonObject> completed;
    private final AtomicReference<State> observed=new AtomicReference<>();
    private final AtomicBoolean reading=new AtomicBoolean();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final ArrayBlockingQueue<Sample> samples=new ArrayBlockingQueue<>(3);
    private final Map<String,JsonObject> images=new ConcurrentHashMap<>();
    private final Set<String> requested=new HashSet<>();
    private final ArrayDeque<Integer> clicks=new ArrayDeque<>();
    private final List<String> commands=new ArrayList<>();
    private final long created=System.nanoTime();
    private volatile boolean stopped,done;
    private volatile long viewWrites;
    private Object world,player;
    private MinecraftServer server;
    private UUID playerId;
    private BlockPos base;
    private Vec3d target,stationary;
    private boolean terrain,walking;
    private HudVanillaUiAdapter ui;
    private JsonObject expected;
    private long event,start,entered,previewStart,previewEnd;
    private int stage,lastClick=-10,previewTick;
    private boolean order,invalid,canceled,upgraded,trimmed,duplicate,suppressed;
    private String capture;

    GameplaySmithingFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
                              HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;
        this.identity=identity;this.directory=directory.toRealPath();this.completed=completed;
        connected=mode.equals("smithing-native");resume=mode.equals("smithing-resume");
        if(!Set.of("smithing","smithing-resume","smithing-native").contains(mode)||
                !Boolean.getBoolean("minecome.gameplayWorldBlocks")||connected==Boolean.getBoolean("minecome.gameplayStandalone")||
                connected!=Boolean.getBoolean("minecome.gameplaySmithingCheck"))
            throw new IllegalArgumentException("Explicit smithing fixture required");
        save.verifyOwnership();
        witness=save.directory().resolve("minecome-smithing-fixture.json");
        if(Files.exists(directory.resolve("gameplay-smithing-fixture.json"))||
                (!connected&&Files.exists(directory.resolve("host-view.json"))))throw new IOException("Fixture directory was reused");
        if(resume){
            if(save.newlyCreated()||!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>4096)
                throw new IOException("Missing smithing checkpoint");
            expected=JsonParser.parseString(Files.readString(witness)).getAsJsonObject();
            if(!expected.get("world_id").getAsString().equals(save.id().toString())||
                    !expected.get("kind").getAsString().equals("minecome_smithing_save_v1"))
                throw new IOException("Foreign smithing checkpoint");
        }else if(!save.newlyCreated()||Files.exists(witness,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Smithing supplies require an empty test save");
        var worker=new Thread(this::writeLoop,"MineComeSmithingEvidence");
        worker.setDaemon(true);worker.start();
    }
    void beforeTick(MinecraftClient c){
        if(start==0||stopped||done)return;
        if(!connected)movement.authority(c,System.nanoTime(),true);
        aim(c);
    }
    GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();
        if(start==0||done||stopped||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=Vec3d.ofCenter(base).subtract(eye).normalize();
        var up=f.crossProduct(new Vec3d(0,1,0)).crossProduct(f).normalize();
        return new GameplayWorldRenderer.View(eye,f,up,Math.toRadians(70));
    }
    private void begin(MinecraftClient c,GameplayAimReader.RenderSample sample)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning()||
                !c.options.getPerspective().isFirstPerson())throw new IllegalStateException("Integrated first person required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=connected?GameplaySession.nativeWorkstationUi(c):new HudVanillaUiAdapter(c,true,true);
        Vec3d f=connected?sample.view().forward():EAST;
        var flat=new Vec3d(f.x,0,f.z);
        if(flat.lengthSquared()<.1)throw new IllegalStateException("View too vertical");
        var p=connected?c.player.getPos().add(flat.normalize().multiply(2.5)):new Vec3d(2.5,64,.5);
        double x=Math.floor(p.x)+.5,z=Math.floor(p.z)+.5;
        if(!movement.surface().containsFeet(x,z,.5))throw new IllegalStateException("Uncaptured workstation target");
        base=BlockPos.ofFloored(x,movement.surface().heightAt(x,z)+.5,z);
        start=entered=System.nanoTime();
    }
    void tick(MinecraftClient c){tick(c,false,null);}
    void tick(MinecraftClient c,boolean armed,GameplayAimReader.RenderSample sample){
        if(done||stopped)return;
        try{
            long now=System.nanoTime();
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(now-created>145_000_000_000L||(start!=0&&now-entered>24_000_000_000L))
                throw new IllegalStateException("Smithing timed out at "+stage+" server="+observed.get());
            if(connected){
                if(!armed&&start!=0)throw new IllegalStateException("Lost host input");
                if(!armed||sample==null||!sample.fresh()||sample.schema()!=3||sample.perspective()!=0)return;
            }
            if(!movement.ready()||!blocks.ready())return;
            if(start==0)begin(c,sample);
            if(!c.isOnThread()||c.world!=world||c.player!=player||server!=c.getServer()||!c.isIntegratedServerRunning())
                throw new IllegalStateException("Workshop owner changed");
            observe();var s=observed.get();
            if(s==null||s.at()<=entered||s.at()>now||now-s.at()>500_000_000L||s.tick()-lastClick<2)return;
            var items=s.contents();
            if(!items.equals(contents(c.player))||!s.block().equals(GameplayBlocks.stateName(c.world.getBlockState(base))))return;
            if(items.open()!=(c.currentScreen instanceof SmithingScreen))return;
            if(items.open())handler(c);
            if(!items.open()&&c.currentScreen!=null||blocks.evidence(c).get("pending").getAsBoolean())return;
            if(items.xp()!=0)throw new IllegalStateException("Smithing changed XP");
            target=null;
            if(!clicks.isEmpty()){
                click(c,clicks.removeFirst());lastClick=s.tick();return;
            }
            if(stage!=5&&stage!=6&&!items.cursor().equals(EMPTY))return;
            if(resume)reopen(c,s,items);else transact(c,s,items);
        }catch(Exception e){finish(c,e.toString());}
    }
    private void transact(MinecraftClient c,State s,Contents items)throws IOException{
        switch(stage){
            case 0->{
                if(!s.mode().equals("creative")||!blocks.ownedBlocks().isEmpty()||items.open()||!items.inventory().isEmpty())
                    throw new IllegalStateException("Unexpected workshop starting state "+s);
                send(c,"gamemode survival");
                send(c,"item replace entity @s hotbar.0 with minecraft:smithing_table");
                send(c,"item replace entity @s hotbar.1 with minecraft:netherite_upgrade_smithing_template");
                send(c,"item replace entity @s hotbar.2 with minecraft:diamond_chestplate[damage=27,repair_cost=7,custom_name='\"Forge Ward 2\"',enchantments={levels:{\"minecraft:protection\":3,\"minecraft:unbreaking\":2}}]");
                send(c,"item replace entity @s hotbar.3 with minecraft:netherite_ingot");
                send(c,"item replace entity @s hotbar.4 with minecraft:sentry_armor_trim_smithing_template 2");
                send(c,"item replace entity @s hotbar.5 with minecraft:gold_ingot 2");
                next(1);
            }
            case 1->{
                if(!s.mode().equals("survival")||!items.has(TABLE,UPGRADE,DIAMOND,INGOT,TEMPLATES,GOLD)||
                        !c.player.getMainHandStack().isOf(Items.SMITHING_TABLE))return;
                use(c,true);next(2);
            }
            case 2,9->{
                if(!placed(s)||items.open()||!items.has(UPGRADE,DIAMOND,INGOT,TEMPLATES,GOLD))return;
                if(stage==9)canceled=true;
                key(c,'9');next(stage+1);
            }
            case 3,10->{
                if(items.selected()!=8||!c.player.getMainHandStack().isEmpty())return;
                use(c,false);next(stage+1);
            }
            // A rejected click leaves the exact stack on the cursor on both peers.
            case 4->{
                if(!items.open()||!items.slots().equals(CLEAR))return;
                move(find(c,GOLD),TEMPLATE_ID);next(5);
            }
            case 5->{
                if(!items.cursor().equals(GOLD)||!items.slots().equals(CLEAR))return;
                clicks.add(MATERIAL_ID);move(find(c,UPGRADE),MATERIAL_ID);next(6);
            }
            case 6->{
                if(!items.cursor().equals(UPGRADE)||!items.slots().equals(List.of(EMPTY,EMPTY,GOLD,EMPTY)))return;
                order=true;clicks.add(TEMPLATE_ID);move(find(c,DIAMOND),EQUIPMENT_ID);next(7);
            }
            case 7->{
                if(!items.slots().equals(List.of(UPGRADE,DIAMOND,GOLD,EMPTY))||!items.has(INGOT,TEMPLATES))return;
                invalid=true;move(MATERIAL_ID,find(c,EMPTY));move(find(c,INGOT),MATERIAL_ID);next(8);
            }
            case 8->{
                if(!items.slots().equals(PREVIEW)||!items.has(TEMPLATES,GOLD))return;
                key(c,'E');next(9);
            }
            case 11->{
                if(!items.open()||!items.slots().equals(CLEAR))return;
                recipe(c,UPGRADE,DIAMOND,INGOT);next(12);
            }
            case 12->{
                if(!items.slots().equals(PREVIEW)||!items.has(TEMPLATES,GOLD))return;
                if(stationary==null){
                    stationary=s.position();previewTick=s.tick();previewStart=System.currentTimeMillis();
                    walk(c,true);
                }
                if(stationary.distanceTo(s.position())>.02)throw new IllegalStateException("Movement escaped the workshop");
                if(!image("upgrade")||s.tick()-previewTick<8)return;
                walk(c,false);suppressed=true;
                if(connected&&System.currentTimeMillis()-previewStart<11_100)return;
                previewEnd=System.currentTimeMillis();move(OUTPUT_ID,find(c,EMPTY));next(13);
            }
            case 13->{
                if(!items.open()||!items.slots().equals(CLEAR)||!items.has(NETHERITE,TEMPLATES,GOLD))return;
                upgraded=true;recipe(c,TEMPLATES,NETHERITE,GOLD);next(14);
            }
            case 14->{
                if(!items.slots().equals(List.of(TEMPLATES,NETHERITE,GOLD,TRIMMED))||!items.inventory().isEmpty()||!image("trim"))return;
                move(OUTPUT_ID,find(c,EMPTY));next(15);
            }
            case 15->{
                if(!items.slots().equals(List.of(LEFT_TEMPLATE,EMPTY,LEFT_GOLD,EMPTY))||!items.has(TRIMMED))return;
                trimmed=true;move(find(c,TRIMMED),EQUIPMENT_ID);next(16);
            }
            case 16->{
                // Vanilla SmithingTrimRecipe.craft returns empty for an identical trim.
                if(!items.slots().equals(List.of(LEFT_TEMPLATE,TRIMMED,LEFT_GOLD,EMPTY))||!items.inventory().isEmpty())return;
                duplicate=true;key(c,27);next(17);
            }
            case 17->{
                if(!settled(s,items)||!image("closed"))return;
                if(!connected){
                    save.verifyOwnership();
                    Files.writeString(witness,checkpoint(s).toString(),StandardOpenOption.CREATE_NEW);
                }
                finish(c,null);
            }
            default->throw new IllegalStateException("Unknown smithing phase");
        }
    }
    private void reopen(MinecraftClient c,State s,Contents items){
        switch(stage){
            case 0->{
                if(!settled(s,items))return;
                if(!checkpoint(s).equals(expected))throw new IllegalStateException("Saved workshop changed");
                key(c,'9');next(1);
            }
            case 1->{
                if(items.selected()==8&&c.player.getMainHandStack().isEmpty()){use(c,false);next(2);}
            }
            case 2->{
                if(!items.open()||!items.slots().equals(CLEAR)||!image("resumed"))return;
                key(c,'E');next(3);
            }
            case 3->{if(settled(s,items)&&checkpoint(s).equals(expected))finish(c,null);}
        }
    }
    private boolean placed(State s){
        return s.block().equals("minecraft:smithing_table")&&blocks.ownedBlocks().size()==1&&blocks.ownedBlocks().contains(base);
    }
    private boolean settled(State s,Contents items){
        return placed(s)&&s.mode().equals("survival")&&!items.open()&&items.has(TRIMMED,LEFT_TEMPLATE,LEFT_GOLD);
    }
    private JsonObject checkpoint(State s){
        var j=new JsonObject();j.addProperty("kind","minecome_smithing_save_v1");
        j.addProperty("world_id",save.id().toString());j.addProperty("player_id",playerId.toString());
        j.addProperty("block",s.block());j.addProperty("x",base.getX());j.addProperty("y",base.getY());j.addProperty("z",base.getZ());
        j.add("inventory",new Gson().toJsonTree(s.contents().inventory()));j.addProperty("xp",s.contents().xp());
        return j;
    }
    private static Gear gear(ItemStack stack){
        if(stack.isEmpty())return EMPTY;
        var id=Registries.ITEM.getId(stack.getItem());var name=stack.get(DataComponentTypes.CUSTOM_NAME);
        var enchants=new TreeMap<String,Integer>();var entries=stack.getEnchantments();
        for(var e:entries.getEnchantments())enchants.put(e.getKey().orElseThrow().getValue().toString(),entries.getLevel(e));
        var trim=stack.get(DataComponentTypes.TRIM);
        return new Gear(id.getNamespace().equals("minecraft")?id.getPath():id.toString(),stack.getCount(),stack.getDamage(),
                stack.getOrDefault(DataComponentTypes.REPAIR_COST,0),name==null?"":name.getString(),Map.copyOf(enchants),
                trim==null?"":trim.getPattern().getKey().orElseThrow().getValue().toString(),
                trim==null?"":trim.getMaterial().getKey().orElseThrow().getValue().toString());
    }
    private static Contents contents(PlayerEntity p){
        var h=p.currentScreenHandler;
        var inputs=CLEAR;
        if(h!=p.playerScreenHandler){
            // Yarn 1.21.1+build.3 SmithingScreenHandler.getForgingSlotsManager
            // defines the four slots before ForgingScreenHandler adds 36 player slots.
            if(!(h instanceof SmithingScreenHandler)||h.syncId<=0||h.slots.size()!=40)
                throw new IllegalStateException("Unexpected smithing handler");
            inputs=List.of(gear(h.getSlot(TEMPLATE_ID).getStack()),gear(h.getSlot(EQUIPMENT_ID).getStack()),
                    gear(h.getSlot(MATERIAL_ID).getStack()),gear(h.getSlot(OUTPUT_ID).getStack()));
        }
        var all=new ArrayList<Gear>();
        for(int i=0;i<p.getInventory().size();i++){
            var stack=p.getInventory().getStack(i);
            if(!stack.isEmpty())all.add(gear(stack));
        }
        return new Contents(h.syncId,p.getInventory().selectedSlot,p.totalExperience,gear(h.getCursorStack()),inputs,List.copyOf(all));
    }
    private void observe(){
        if(!reading.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(stopped||done)return;
                var w=server.getOverworld();var p=server.getPlayerManager().getPlayer(playerId);
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Smithing server ownership changed");
                observed.set(new State(System.nanoTime(),server.getTicks(),p.interactionManager.getGameMode().getName(),
                        GameplayBlocks.stateName(w.getBlockState(base)),p.getPos(),contents(p)));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{reading.set(false);}
        });
    }

    private void aim(MinecraftClient c){
        if(target==null||c.currentScreen!=null||c.player!=player||c.world!=world)return;
        var eye=c.player.getEyePos();var d=target.subtract(eye);double length=d.length();
        if(!(length>0&&length<=4.5))throw new IllegalStateException("Workstation outside vanilla reach");
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,d.normalize(),4.5,true,terrain?length:-1,terrain));
    }
    private void use(MinecraftClient c,boolean place){
        terrain=place;double x=base.getX()+.5,z=base.getZ()+.5;
        target=new Vec3d(x,place?movement.surface().heightAt(x,z):base.getY()+.66,z);
        aim(c);blocks.event(c,input(7,1));blocks.event(c,input(8,1));
    }
    private SmithingScreenHandler handler(MinecraftClient c){
        if(!(c.currentScreen instanceof SmithingScreen screen)||screen.getScreenHandler()!=c.player.currentScreenHandler||
                screen.getScreenHandler().syncId<=0||screen.getScreenHandler().slots.size()!=40)
            throw new IllegalStateException("Detached smithing handler");
        return screen.getScreenHandler();
    }
    private int find(MinecraftClient c,Gear item){
        return handler(c).slots.stream().filter(s->s.inventory==c.player.getInventory()&&gear(s.getStack()).equals(item))
                .findFirst().orElseThrow().id;
    }
    private void recipe(MinecraftClient c,Gear template,Gear equipment,Gear material){
        move(find(c,template),TEMPLATE_ID);move(find(c,equipment),EQUIPMENT_ID);move(find(c,material),MATERIAL_ID);
    }
    private void move(int from,int to){clicks.add(from);clicks.add(to);}
    private void click(MinecraftClient c,int slotId){
        var slot=handler(c).getSlot(slotId);
        var screen=c.currentScreen;var origin=(HudHandledScreenAccessor)screen;
        float x=(origin.minecome$originX()+slot.x+8f)/screen.width,y=(origin.minecome$originY()+slot.y+8f)/screen.height;
        if(x<=0||x>=1||y<=0||y>=1)throw new IllegalStateException("Smithing slot outside screen");
        ui.apply(c,new HudInputProtocol.Event(++event,System.currentTimeMillis(),4,0,x,y,0));
        ui.apply(c,new HudInputProtocol.Event(++event,System.currentTimeMillis(),5,0,x,y,0));
    }
    private HudInputProtocol.Event input(int kind,int code){
        return new HudInputProtocol.Event(++event,System.currentTimeMillis(),kind,code,0,0,0);
    }
    private void walk(MinecraftClient c,boolean down){
        if(down==walking)return;
        walking=down;movement.event(c,input(down?1:2,'W'),System.nanoTime());
    }
    private void key(MinecraftClient c,int code){ui.apply(c,input(1,code));ui.apply(c,input(2,code));}
    private void send(MinecraftClient c,String command){c.getNetworkHandler().sendChatCommand(command);commands.add(command);}
    private void next(int value){stage=value;entered=System.nanoTime();capture=null;}

    private boolean image(String name){
        capture=name;
        return images.containsKey(name);
    }
    String captureStage(){return done||stopped||capture==null||requested.contains(capture)?null:capture;}
    void captured(HudReadback.Completed frame){
        if(captureStage()==null)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!meta.has("smithing_fixture_stage")||!meta.get("smithing_fixture_stage").getAsString().equals(capture)||
                !meta.get("screen_kind").getAsString().equals(capture.equals("closed")?"none":"SmithingScreen")||
                meta.get("rendered_world_blocks").getAsInt()!=1)return;
        requested.add(capture);
        var screen=MinecraftClient.getInstance().currentScreen;
        var preview=screen instanceof SmithingScreen smith?Preview.locate(smith):null;
        if(!samples.offer(new Sample(capture,frame,preview)))failure.compareAndSet(null,"Smithing frame queue full");
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!stopped){
                var sample=samples.poll();
                if(sample!=null){
                    var name=sample.name();
                    var picture=GameplayWorkstationFiles.writeImage(directory,"smithing",name,sample.frame(),
                            !connected||name.equals("closed"));
                    if(sample.preview()!=null)picture.addProperty("stand_gold_permille",sample.preview().goldPermille(sample.frame()));
                    images.put(name,picture);
                }
                if(!connected&&GameplayWorkstationFiles.publishView(directory,identity,movement,++sequence,EAST))viewWrites++;
                Thread.sleep(25);
            }
        }catch(Exception e){failure.compareAndSet(null,e.toString());}
    }
    private void cleanup(MinecraftClient c){
        if(ui!=null&&c.isOnThread()&&c.player==player){
            walk(c,false);movement.suspend(c);blocks.suspend(c);ui.releaseAndClose(c);
        }
    }
    private void finish(MinecraftClient c,String error){
        if(done)return;done=true;
        try{cleanup(c);}catch(Exception e){error=e.toString();}
        var p=new JsonObject();p.addProperty("kind","minecome_gameplay_smithing_fixture_v1");
        p.addProperty("result",error==null?"passed":"failed");p.addProperty("failure",error);p.addProperty("stage",stage);
        p.addProperty("mode",mode);p.addProperty("world_id",save.id().toString());p.addProperty("live_kcd_connected",connected);
        p.addProperty("actual_minecraft",true);p.addProperty("scripted_aiming",true);p.addProperty("scripted_mouse_input",true);
        p.addProperty("scripted_view_writes",viewWrites);p.addProperty("native_input_verified",false);
        p.addProperty("slot_order_verified",order);p.addProperty("incompatible_rejected",invalid);
        p.addProperty("canceled_inputs_returned",canceled);p.addProperty("upgrade_verified",upgraded);
        p.addProperty("trim_verified",trimmed);p.addProperty("duplicate_trim_rejected",duplicate);
        p.addProperty("inventory_suppression_verified",suppressed);
        p.addProperty("preview_start",previewStart);p.addProperty("preview_end",previewEnd);
        p.add("commands",new Gson().toJsonTree(commands));
        if(ui!=null)p.add("pointer",ui.pointerDiagnostics());
        var s=observed.get();
        if(s!=null)p.add("final_state",checkpoint(s));
        var pictures=new JsonArray();
        for(String name:List.of("upgrade","trim","closed","resumed"))if(images.containsKey(name))pictures.add(images.get(name));
        p.add("images",pictures);
        try{Files.writeString(directory.resolve("gameplay-smithing-fixture.json"),p.toString(),StandardOpenOption.CREATE_NEW);}
        catch(IOException e){p.addProperty("failure",e.toString());p.addProperty("result","failed");}
        completed.accept(p);
    }
    void close(){if(stopped)return;stopped=true;if(!done)cleanup(MinecraftClient.getInstance());}
}

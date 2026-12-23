package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.*;
import dev.minecome.hud.mixin.HudHandledScreenAccessor;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GrindstoneScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.screen.GrindstoneScreenHandler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** A disposable Survival workshop. Only the initial supplies are commands.
 * Transactions use the actual handled screen. The server observer only reads. */
final class GameplayGrindstoneFixture {
    private record Gear(String item,int count,int damage,int work,String name,Map<String,Integer> enchants){}
    private static final String CURSE="minecraft:vanishing_curse",PICK="diamond_pickaxe";
    private static final Gear FIRST=new Gear(PICK,1,1200,7,"Forge Edge 2",Map.of("minecraft:efficiency",3,CURSE,1));
    private static final Gear SECOND=new Gear(PICK,1,1100,3,"",Map.of("minecraft:unbreaking",2));
    private static final Gear AXE=new Gear("diamond_axe",1,200,0,"",Map.of());
    private static final Gear BOOK=new Gear("enchanted_book",1,0,3,"",Map.of("minecraft:efficiency",4));
    private static final Gear PLAIN=new Gear("book",1,0,0,"",Map.of());
    private static final Gear STONE=new Gear("grindstone",1,0,0,"",Map.of());
    private static final Gear EMPTY=new Gear("air",0,0,0,"",Map.of());
    private static final Gear SINGLE=new Gear(PICK,1,1200,1,"Forge Edge 2",Map.of(CURSE,1));
    // 1,200 + 1,100 damage less 1,561 durability and the 78 point grindstone bonus.
    private static final Gear RESULT=new Gear(PICK,1,661,1,"Forge Edge 2",Map.of(CURSE,1));
    private static final Vec3d EAST=new Vec3d(1,0,0);
    private static final List<Gear> CLEAR=List.of(EMPTY,EMPTY,EMPTY);
    private record State(long at,int tick,String mode,UUID player,String block,Vec3d position,int slot,
                         int xp,int orbs,boolean open,List<Gear> slots,List<Gear> inventory,List<String> mounts){}
    private record Sample(String name,HudReadback.Completed frame){}
    private final String mode;
    private final boolean connected,resume,mounting;
    private boolean jumping;
    private String wall,ceiling;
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
    private int stage,lastClick=-10,previewTick,pairXp,bookXp,orbPeak;
    private boolean invalid,canceled,single,repair,disenchanted,suppressed;
    private String capture;

    GameplayGrindstoneFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
                              HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;
        this.identity=identity;this.directory=directory.toRealPath();this.completed=completed;
        connected=mode.equals("grindstone-native");resume=mode.equals("grindstone-resume");mounting=mode.equals("grindstone-mounts");
        if(!Set.of("grindstone","grindstone-resume","grindstone-mounts","grindstone-native").contains(mode)||
                !Boolean.getBoolean("minecome.gameplayWorldBlocks")||connected==Boolean.getBoolean("minecome.gameplayStandalone")||
                connected!=Boolean.getBoolean("minecome.gameplayGrindstoneCheck"))
            throw new IllegalArgumentException("Explicit grindstone fixture required");
        save.verifyOwnership();
        witness=save.directory().resolve("minecome-grindstone-fixture.json");
        if(Files.exists(directory.resolve("gameplay-grindstone-fixture.json"))||
                (!connected&&Files.exists(directory.resolve("host-view.json"))))throw new IOException("Fixture directory was reused");
        if(resume){
            if(save.newlyCreated()||!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>4096)
                throw new IOException("Missing grindstone checkpoint");
            expected=JsonParser.parseString(Files.readString(witness)).getAsJsonObject();
            if(!expected.get("world_id").getAsString().equals(save.id().toString())||
                    !expected.get("kind").getAsString().equals("minecome_grindstone_save_v1"))
                throw new IOException("Foreign grindstone checkpoint");
        }else if(!save.newlyCreated()||Files.exists(witness,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Grindstone supplies require an empty test save");
        var worker=new Thread(this::writeLoop,"MineComeGrindstoneEvidence");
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
        var p=connected?c.player.getPos().add(flat.normalize().multiply(2.5)):new Vec3d(mounting?-2.5:2.5,64,.5);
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
                throw new IllegalStateException("Grindstone timed out at "+stage+" server="+observed.get());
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
            if(!clicks.isEmpty()){
                click(c,clicks.removeFirst());lastClick=s.tick();return;
            }
            if(!s.inventory().equals(inventory(c.player))||s.xp()!=c.player.totalExperience||
                    !s.block().equals(GameplayBlocks.stateName(c.world.getBlockState(base))))return;
            if(s.open()!=(c.currentScreen instanceof GrindstoneScreen)||!s.slots().equals(slots(c.player)))return;
            if(s.open())handler(c);
            if(!s.open()&&c.currentScreen!=null||blocks.evidence(c).get("pending").getAsBoolean())return;
            target=null;orbPeak=Math.max(orbPeak,s.orbs());
            if(mounting)mount(c,s);else if(resume)reopen(c,s);else transact(c,s);
        }catch(Exception e){finish(c,e.toString());}
    }

    // Standalone Creative test. Build a real pillar with a jump to reach
    // its top, then remove the middle block to expose the underside.
    private List<String> mounts(net.minecraft.world.World w){
        if(!mounting)return List.of();
        return List.of(base.east(),base.up(),base.up(2)).stream()
                .map(pos->GameplayBlocks.stateName(w.getBlockState(pos))).toList();
    }
    private void mountClick(MinecraftClient c,Vec3d point,int button){
        terrain=false;target=point;aim(c);
        blocks.event(c,input(7,button));blocks.event(c,input(8,button));next(stage+1);
    }
    private void jump(MinecraftClient c,boolean down){
        if(jumping==down)return;
        jumping=down;movement.event(c,input(down?1:2,0x20),System.nanoTime());
    }
    private void mount(MinecraftClient c,State s){
        if(!s.mode().equals("creative")||s.xp()!=0||!s.slots().equals(CLEAR))throw new IllegalStateException("Wrong mounting profile");
        if(!s.mounts().equals(mounts(c.world)))return;
        String side=s.mounts().get(0),middle=s.mounts().get(1),top=s.mounts().get(2);
        var center=Vec3d.ofCenter(base);
        switch(stage){
            case 0->{
                if(!blocks.ownedBlocks().isEmpty()||!s.inventory().isEmpty())throw new IllegalStateException("Unexpected starting blocks");
                send(c,"item replace entity @s hotbar.0 with minecraft:stone");
                send(c,"item replace entity @s hotbar.1 with minecraft:grindstone");next(1);
            }
            case 1->{if(c.player.getMainHandStack().isOf(Items.STONE)&&s.inventory().contains(STONE)){use(c,true);next(2);}}
            case 2->{if(s.block().equals("minecraft:stone")){key(c,'2');next(3);}}
            case 3->{if(s.slot()==1)mountClick(c,center,1);}
            case 4->{
                if(!GameplayBlocksPalette.grindstoneState(side))return;
                if(!side.equals("minecraft:grindstone[face=wall,facing=east]"))throw new IllegalStateException("Wall hit rotated to "+side);
                wall=side;mountClick(c,center.add(.75,0,0),1);
            }
            case 5->{if(s.open()&&image("wall")){key(c,'E');next(6);}}
            case 6->{if(!s.open())mountClick(c,center.add(.75,0,0),0);}
            case 7->{if(side.equals("minecraft:air")){key(c,'1');next(8);}}
            case 8->{if(s.slot()==0)mountClick(c,center.add(0,.499,0),1);}
            case 9->{
                if(!middle.equals("minecraft:stone")||!c.player.isOnGround())return;
                jump(c,true);next(10);
            }
            case 10->{
                if(c.player.getY()<=base.getY()+.8)return;
                jump(c,false);
                if(s.position().y>=base.getY()+.95&&c.player.getY()>=base.getY()+1)
                    mountClick(c,center.add(0,1.499,0),1);
            }
            case 11->{
                if(top.equals("minecraft:stone")&&c.player.isOnGround()&&Math.abs(s.position().y-base.getY())<.01)
                    mountClick(c,center.add(0,1,0),0);
            }
            case 12->{if(middle.equals("minecraft:air")){key(c,'2');next(13);}}
            case 13->{if(s.slot()==1)mountClick(c,center.add(0,1.501,0),1);}
            case 14->{
                if(!GameplayBlocksPalette.grindstoneState(middle))return;
                if(!middle.startsWith("minecraft:grindstone[face=ceiling,"))throw new IllegalStateException("Underside hit rotated to "+middle);
                ceiling=middle;mountClick(c,center.add(0,1,0),1);
            }
            case 15->{if(s.open()&&image("ceiling")){key(c,27);next(16);}}
            case 16->{
                if(!s.open()&&blocks.ownedBlocks().size()==3&&middle.equals(ceiling)&&side.equals("minecraft:air")&&
                        s.block().equals("minecraft:stone")&&top.equals("minecraft:stone"))finish(c,null);
            }
            default->throw new IllegalStateException("Unexpected mounting stage");
        }
    }
    private void transact(MinecraftClient c,State s)throws IOException{
        switch(stage){
            case 0->{
                if(!s.mode().equals("creative")||!blocks.ownedBlocks().isEmpty()||s.xp()!=0||!s.inventory().isEmpty())
                    throw new IllegalStateException("Unexpected workshop starting state "+s);
                send(c,"gamemode survival");
                send(c,"item replace entity @s hotbar.0 with minecraft:grindstone");
                send(c,"item replace entity @s hotbar.1 with minecraft:diamond_pickaxe[damage=1200,repair_cost=7,custom_name='\"Forge Edge 2\"',enchantments={levels:{\"minecraft:efficiency\":3,\"minecraft:vanishing_curse\":1}}]");
                send(c,"item replace entity @s hotbar.2 with minecraft:diamond_pickaxe[damage=1100,repair_cost=3,enchantments={levels:{\"minecraft:unbreaking\":2}}]");
                send(c,"item replace entity @s hotbar.3 with minecraft:diamond_axe[damage=200]");
                send(c,"item replace entity @s hotbar.4 with minecraft:enchanted_book[repair_cost=3,stored_enchantments={levels:{\"minecraft:efficiency\":4}}]");
                next(1);
            }
            case 1->{
                if(!s.mode().equals("survival")||!has(s,STONE,FIRST,SECOND,AXE,BOOK)||!c.player.getMainHandStack().isOf(Items.GRINDSTONE))return;
                use(c,true);next(2);
            }
            case 2->{
                if(!placed(s)||!has(s,FIRST,SECOND,AXE,BOOK))return;
                key(c,'9');next(3);
            }
            case 3->{
                if(s.slot()!=8||!c.player.getMainHandStack().isEmpty())return;
                use(c,false);next(4);
            }
            case 4->{
                if(!s.open()||!s.slots().equals(CLEAR))return;
                move(find(c,FIRST),0);
                if(!canceled){move(find(c,AXE),1);next(5);}else next(7);
            }
            case 5->{
                if(!s.slots().equals(List.of(FIRST,AXE,EMPTY))||s.xp()!=0||s.orbs()!=0)return;
                invalid=true;key(c,'E');next(6);
            }
            case 6->{
                if(s.open()||!has(s,FIRST,SECOND,AXE,BOOK)||s.xp()!=0||s.orbs()!=0)return;
                canceled=true;key(c,'9');next(3);
            }
            case 7->{
                if(!s.slots().equals(List.of(FIRST,EMPTY,SINGLE))||s.xp()!=0)return;
                single=true;move(find(c,SECOND),1);next(8);
            }
            case 8->{
                if(!s.slots().equals(List.of(FIRST,SECOND,RESULT))||s.xp()!=0||s.orbs()!=0||!has(s,AXE,BOOK))return;
                if(stationary==null){
                    stationary=s.position();previewTick=s.tick();previewStart=System.currentTimeMillis();
                    walk(c,true);
                }
                if(stationary.distanceTo(s.position())>.02)throw new IllegalStateException("Movement escaped the workshop");
                if(!image("repair")||s.tick()-previewTick<8)return;
                walk(c,false);suppressed=true;
                if(connected&&System.currentTimeMillis()-previewStart<11_100)return;
                previewEnd=System.currentTimeMillis();
                move(2,free(c));next(9);
            }
            case 9->{
                if(!s.open()||!s.slots().equals(CLEAR)||!has(s,RESULT,AXE,BOOK)||s.orbs()!=0||s.xp()==0)return;
                // Vanilla awards ceil(power/2)..2*ceil(power/2)-1. The curse
                // contributes no power. No Mending item or other XP source.
                if(s.xp()<17||s.xp()>33)throw new IllegalStateException("Unexpected repair XP "+s.xp());
                pairXp=s.xp();repair=true;move(find(c,BOOK),1);next(10);
            }
            case 10->{
                if(!s.slots().equals(List.of(EMPTY,BOOK,PLAIN))||s.xp()!=pairXp||!image("book"))return;
                move(2,free(c));next(11);
            }
            case 11->{
                if(!s.open()||!s.slots().equals(CLEAR)||!has(s,RESULT,AXE,PLAIN)||s.orbs()!=0||s.xp()<=pairXp)return;
                bookXp=s.xp()-pairXp;
                if(bookXp<16||bookXp>31)throw new IllegalStateException("Unexpected book XP "+bookXp);
                disenchanted=true;move(find(c,RESULT),0);next(12);
            }
            case 12->{
                // A curse-only item may have an identical vanilla preview.
                // Escape must return it without duplicating it or awarding XP.
                if(!s.slots().get(0).equals(RESULT)||!s.slots().get(1).equals(EMPTY)||
                        !(s.slots().get(2).equals(EMPTY)||s.slots().get(2).equals(RESULT)))return;
                key(c,27);next(13);
            }
            case 13->{
                if(!settled(s)||!image("closed"))return;
                if(orbPeak==0)throw new IllegalStateException("No live XP orbs observed");
                if(!connected&&!images.containsKey("orbs"))throw new IllegalStateException("No visible XP on the isolated world layer");
                if(!connected){
                    save.verifyOwnership();
                    Files.writeString(witness,checkpoint(s).toString(),StandardOpenOption.CREATE_NEW);
                }
                finish(c,null);
            }
            default->throw new IllegalStateException("Unknown grindstone phase");
        }
    }
    private void reopen(MinecraftClient c,State s){
        switch(stage){
            case 0->{
                pairXp=expected.get("repair_xp").getAsInt();bookXp=expected.get("book_xp").getAsInt();
                if(!settled(s))return;
                if(!checkpoint(s).equals(expected))throw new IllegalStateException("Saved workshop changed");
                key(c,'9');next(1);
            }
            case 1->{
                if(s.slot()==8&&c.player.getMainHandStack().isEmpty()){use(c,false);next(2);}
            }
            case 2->{
                if(!s.open()||!s.slots().equals(CLEAR)||!image("resumed"))return;
                key(c,'E');next(3);
            }
            case 3->{if(settled(s)&&checkpoint(s).equals(expected))finish(c,null);}
        }
    }
    private boolean placed(State s){
        if(!GameplayBlocksPalette.grindstoneState(s.block())||blocks.ownedBlocks().size()!=1||!blocks.ownedBlocks().contains(base))return false;
        if(!s.block().startsWith("minecraft:grindstone[face=floor,"))throw new IllegalStateException("Wrong mounting face "+s.block());
        return true;
    }
    private boolean settled(State s){
        return placed(s)&&s.mode().equals("survival")&&!s.open()&&s.orbs()==0&&s.xp()==pairXp+bookXp&&
                has(s,RESULT,AXE,PLAIN)&&s.slots().equals(CLEAR);
    }
    private JsonObject checkpoint(State s){
        var j=new JsonObject();j.addProperty("kind","minecome_grindstone_save_v1");
        j.addProperty("world_id",save.id().toString());j.addProperty("player_id",s.player().toString());
        j.addProperty("block",s.block());j.addProperty("x",base.getX());j.addProperty("y",base.getY());j.addProperty("z",base.getZ());
        j.add("inventory",new Gson().toJsonTree(s.inventory()));j.addProperty("xp",s.xp());
        j.addProperty("repair_xp",pairXp);j.addProperty("book_xp",bookXp);return j;
    }
    private static Gear gear(ItemStack stack){
        if(stack.isEmpty())return EMPTY;
        var id=Registries.ITEM.getId(stack.getItem());var name=stack.get(DataComponentTypes.CUSTOM_NAME);
        var enchants=new TreeMap<String,Integer>();
        var entries=stack.isOf(Items.ENCHANTED_BOOK)?stack.get(DataComponentTypes.STORED_ENCHANTMENTS):stack.getEnchantments();
        if(entries!=null)for(var e:entries.getEnchantments())
            enchants.put(e.getKey().orElseThrow().getValue().toString(),entries.getLevel(e));
        return new Gear(id.getNamespace().equals("minecraft")?id.getPath():id.toString(),stack.getCount(),stack.getDamage(),
                stack.getOrDefault(DataComponentTypes.REPAIR_COST,0),name==null?"":name.getString(),Map.copyOf(enchants));
    }
    private static boolean has(State s,Gear... items){
        // The tested stacks are unique. Closing can return them to different slots.
        return s.inventory().size()==items.length&&s.inventory().containsAll(List.of(items));
    }
    private static List<Gear> inventory(PlayerEntity p){
        var all=new ArrayList<Gear>();
        for(int i=0;i<p.getInventory().size();i++){
            var stack=p.getInventory().getStack(i);
            if(!stack.isEmpty())all.add(gear(stack));
        }
        return List.copyOf(all);
    }
    private static List<Gear> slots(PlayerEntity p){
        var h=p.currentScreenHandler;
        if(!h.getCursorStack().isEmpty())return List.of();
        if(h==p.playerScreenHandler)return CLEAR;
        if(!(h instanceof GrindstoneScreenHandler g)||g.syncId<=0||g.slots.size()!=39)
            throw new IllegalStateException("Unexpected grindstone handler");
        return List.of(gear(g.getSlot(0).getStack()),gear(g.getSlot(1).getStack()),gear(g.getSlot(2).getStack()));
    }
    private void observe(){
        if(!reading.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(stopped||done)return;
                var w=server.getOverworld();var p=server.getPlayerManager().getPlayer(playerId);
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Grindstone server ownership changed");
                int orbs=w.getEntitiesByType(EntityType.EXPERIENCE_ORB,new Box(base).expand(8),e->!e.isRemoved()).size();
                observed.set(new State(System.nanoTime(),server.getTicks(),p.interactionManager.getGameMode().getName(),p.getUuid(),
                        GameplayBlocks.stateName(w.getBlockState(base)),p.getPos(),p.getInventory().selectedSlot,p.totalExperience,orbs,
                        p.currentScreenHandler instanceof GrindstoneScreenHandler,slots(p),inventory(p),mounts(w)));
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
    private GrindstoneScreenHandler handler(MinecraftClient c){
        if(!(c.currentScreen instanceof GrindstoneScreen screen)||screen.getScreenHandler()!=c.player.currentScreenHandler||
                screen.getScreenHandler().syncId<=0||screen.getScreenHandler().slots.size()!=39)
            throw new IllegalStateException("Detached grindstone handler");
        return screen.getScreenHandler();
    }
    private int find(MinecraftClient c,Gear item){
        return handler(c).slots.stream().filter(s->s.inventory==c.player.getInventory()&&gear(s.getStack()).equals(item))
                .findFirst().orElseThrow().id;
    }
    private int free(MinecraftClient c){return find(c,EMPTY);}
    private void move(int from,int to){clicks.add(from);clicks.add(to);}
    private void click(MinecraftClient c,int slotId){
        var slot=handler(c).getSlot(slotId);
        var screen=c.currentScreen;var origin=(HudHandledScreenAccessor)screen;
        float x=(origin.minecome$originX()+slot.x+8f)/screen.width,y=(origin.minecome$originY()+slot.y+8f)/screen.height;
        if(x<=0||x>=1||y<=0||y>=1)throw new IllegalStateException("Grindstone slot outside screen");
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
    // Isolated camera only. Compare the same stationary world plane with
    // and without XP, independently of the menu, tooltips and hand overlay.
    private byte[] previewAlpha;
    private int orbPixels;
    String captureStage(int orbs){
        if(done||stopped)return null;
        if(!connected&&!resume&&!mounting&&orbs>0&&previewAlpha!=null&&!requested.contains("orbs"))return "orbs";
        return capture==null||requested.contains(capture)?null:capture;
    }
    void captured(HudReadback.Completed frame){
        if(done||stopped||capture==null&&previewAlpha==null)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!meta.has("grindstone_fixture_stage"))return;
        String name=meta.get("grindstone_fixture_stage").getAsString();
        if(requested.contains(name)||!meta.get("screen_kind").getAsString().equals(name.equals("closed")?"none":"GrindstoneScreen")||
                meta.get("rendered_world_blocks").getAsInt()!=(mounting?(name.equals("wall")?2:3):1))return;
        if(name.equals("orbs")){
            if(connected||previewAlpha==null||meta.get("experience_orb_render_count").getAsInt()<1||
                    meta.get("no_world_pixels").getAsBoolean()||meta.get("dropped_item_render_count").getAsInt()!=0)return;
            int found=0,plane=HudPixels.byteSize(frame.width(),frame.height());
            var pixels=frame.layersBottomUp();
            if(plane!=previewAlpha.length*4)throw new IllegalStateException("Workshop framebuffer resized");
            for(int i=0,j=plane+3;i<previewAlpha.length;i++,j+=4)
                if((previewAlpha[i]&255)<=8&&(pixels[j]&255)>32)found++;
            // A newly spawned orb can still be entirely inside the wheel.
            if(found<100)return;
            orbPixels=found;previewAlpha=null;
        }else{
            if(!name.equals(capture))return;
            if(name.equals("repair")&&!connected){
                int plane=HudPixels.byteSize(frame.width(),frame.height());
                var pixels=frame.layersBottomUp();previewAlpha=new byte[plane/4];
                for(int i=0,j=plane+3;i<previewAlpha.length;i++,j+=4)previewAlpha[i]=pixels[j];
            }
        }
        requested.add(name);
        if(!samples.offer(new Sample(name,frame)))failure.compareAndSet(null,"Grindstone frame queue full");
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!stopped){
                var sample=samples.poll();
                if(sample!=null){
                    var name=sample.name();
                    images.put(name,GameplayWorkstationFiles.writeImage(directory,"grindstone",name,sample.frame(),
                            mounting||!connected&&!name.equals("book")||name.equals("closed")));
                }
                if(!connected&&GameplayWorkstationFiles.publishView(directory,identity,movement,++sequence,EAST))viewWrites++;
                Thread.sleep(25);
            }
        }catch(Exception e){failure.compareAndSet(null,e.toString());}
    }
    private void cleanup(MinecraftClient c){
        if(ui!=null&&c.isOnThread()&&c.player==player){
            jump(c,false);walk(c,false);movement.suspend(c);blocks.suspend(c);ui.releaseAndClose(c);
        }
    }
    private void finish(MinecraftClient c,String error){
        if(done)return;done=true;
        try{cleanup(c);}catch(Exception e){error=e.toString();}
        var p=new JsonObject();p.addProperty("kind","minecome_gameplay_grindstone_fixture_v1");
        p.addProperty("result",error==null?"passed":"failed");p.addProperty("failure",error);p.addProperty("stage",stage);
        p.addProperty("mode",mode);p.addProperty("world_id",save.id().toString());p.addProperty("live_kcd_connected",connected);
        p.addProperty("actual_minecraft",true);p.addProperty("scripted_aiming",true);p.addProperty("scripted_mouse_input",true);
        p.addProperty("scripted_view_writes",viewWrites);p.addProperty("native_input_verified",false);
        p.addProperty("incompatible_rejected",invalid);p.addProperty("canceled_inputs_returned",canceled);
        p.addProperty("single_preview",single);p.addProperty("repair_verified",repair);
        p.addProperty("book_verified",disenchanted);p.addProperty("inventory_suppression_verified",suppressed);
        p.addProperty("new_world_pixels_with_orbs",orbPixels);
        p.addProperty("observed_orbs",orbPeak);p.addProperty("preview_start",previewStart);p.addProperty("preview_end",previewEnd);
        p.add("commands",new Gson().toJsonTree(commands));
        if(ui!=null)p.add("pointer",ui.pointerDiagnostics());
        var s=observed.get();
        if(s!=null)p.add("final_state",checkpoint(s));
        if(mounting){p.addProperty("wall",wall);p.addProperty("ceiling",ceiling);}
        var pictures=new JsonArray();
        for(String name:List.of("repair","orbs","book","closed","resumed","wall","ceiling"))if(images.containsKey(name))pictures.add(images.get(name));
        p.add("images",pictures);
        try{Files.writeString(directory.resolve("gameplay-grindstone-fixture.json"),p.toString(),StandardOpenOption.CREATE_NEW);}
        catch(IOException e){p.addProperty("failure",e.toString());p.addProperty("result","failed");}
        completed.accept(p);
    }
    void close(){if(stopped)return;stopped=true;if(!done)cleanup(MinecraftClient.getInstance());}
}

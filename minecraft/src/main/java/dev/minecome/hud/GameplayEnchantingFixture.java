package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.*;
import dev.minecome.hud.mixin.HudHandledScreenAccessor;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.block.Blocks;
import net.minecraft.block.EnchantingTableBlock;
import net.minecraft.block.entity.EnchantingTableBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.EnchantmentScreen;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.*;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.screen.EnchantmentScreenHandler;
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

/** Real survival table, slot packets, offer button and persisted enchantment components.
 * Commands supply only the starting materials and levels in a fresh owned world.
 * See Yarn 1.21.1+build.3 EnchantmentScreenHandler, EnchantmentScreen.mouseClicked
 * and EnchantingTableBlock.canAccessPowerProvider.
 */
public final class GameplayEnchantingFixture {
    private static final String WITNESS="minecome-enchanting-fixture.json";
    private static final List<String> STAGES=List.of("offers","result","closed","resumed");
    private record Offer(int cost,int required,int id,String enchantment,int level){}
    private record State(long at,int tick,UUID player,String mode,Vec3d position,int selected,
                         int tables,int shelves,int tools,int lapis,int level,int handler,int cursor,
                         boolean table,String block,int power,boolean toolInTable,int tableLapis,
                         Map<String,Integer> toolEnchantments,Map<String,Integer> tableEnchantments,Offer offer){}
    private record Click(int slot){}
    private record Sample(String stage,HudReadback.Completed frame){}
    private final String mode;
    private final boolean nativeMode;
    private final long created=System.nanoTime();
    private final GameplayBlocks blocks;
    private final GameplayMovement movement;
    private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;
    private final Path directory,witness;
    private final Consumer<JsonObject> completed;
    private final JsonObject expected;
    private final AtomicReference<State> observation=new AtomicReference<>();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final AtomicBoolean observing=new AtomicBoolean();
    private final ArrayBlockingQueue<Sample> samples=new ArrayBlockingQueue<>(3);
    private final Map<String,JsonObject> images=new ConcurrentHashMap<>();
    private final Set<String> queued=new HashSet<>();
    private final ArrayDeque<Click> clicks=new ArrayDeque<>();
    private final List<String> commands=new ArrayList<>();
    private MinecraftServer server;
    private Object world,player;
    private UUID playerId;
    private HudVanillaUiAdapter ui;
    private BlockPos base,lastPlacement;
    private Vec3d aimTarget,inventoryPosition;
    private GameplayAimReader.RenderSample nativeSample;
    private volatile Vec3d forward=new Vec3d(1,0,0);
    private volatile boolean closing,finished;
    private volatile long viewWrites;
    private boolean terrainTarget,placed,opened,offerVerified,spent,enchanted,suppressed,rendered,resumed,walkingHeld,powerVerified;
    private boolean missingLapisRejected,lowLevelRejected,unusedInputsReturned;
    private int stage,ticks,lastClickTick=-1,inventoryTick,cost,required;
    private long begun,stageAt,events,actionAt,clickCount,nativeDwellAt,nativeStartedUtc,nativeCompletedUtc;
    private List<BlockPos> shelves=List.of();
    private Offer selectedOffer;
    private Map<String,Integer> result;

    public GameplayEnchantingFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
                                  HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        nativeMode=mode.equals("enchanting-native");
        if(!Set.of("enchanting","enchanting-resume","enchanting-native").contains(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
            (nativeMode?Boolean.getBoolean("minecome.gameplayStandalone")||!Boolean.getBoolean("minecome.gameplayEnchantingCheck"):!Boolean.getBoolean("minecome.gameplayStandalone")))
            throw new IllegalArgumentException("Explicit WorldBlocks enchanting fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;this.directory=directory.toRealPath();this.completed=completed;
        save.verifyOwnership();witness=save.directory().resolve(WITNESS);
        if((!nativeMode&&Files.exists(this.directory.resolve("host-view.json")))||Files.exists(this.directory.resolve("gameplay-enchanting-fixture.json")))throw new IOException("Enchanting fixture output exists");
        if(!mode.equals("enchanting-resume")){
            if(!save.newlyCreated()||Files.exists(witness,LinkOption.NOFOLLOW_LINKS))throw new IOException("Enchanting fixture needs a new owned save");expected=null;
        }else{
            if(save.newlyCreated()||Files.isSymbolicLink(witness)||!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>16384)throw new IOException("Missing owned enchanting witness");
            var proof=JsonParser.parseString(Files.readString(witness,StandardCharsets.UTF_8)).getAsJsonObject();
            if(proof.get("schema").getAsInt()!=1||!proof.get("kind").getAsString().equals("minecome_gameplay_enchanting_witness_v1")||!proof.get("world_id").getAsString().equals(save.id().toString())||!proof.get("save").getAsString().equals(save.saveName()))throw new IOException("Enchanting witness identity differs");
            expected=proof.getAsJsonObject("state");
            var b=proof.getAsJsonObject("table");
            base=new BlockPos(b.get("x").getAsInt(),b.get("y").getAsInt(),b.get("z").getAsInt());
            cost=proof.get("cost").getAsInt();
            required=proof.get("required_level").getAsInt();
            if(cost<1||cost>3||required<cost||required>30||expected.getAsJsonObject("enchantments").size()<1)
                throw new IOException("Invalid saved enchanting proof");
        }
        var worker=new Thread(this::writeLoop,"MineComeGameplayEnchantingFixture");worker.setDaemon(true);worker.start();
    }
    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        try{owner(c);if(!nativeMode)movement.authority(c,System.nanoTime(),true);refreshAim(c);}catch(Exception e){complete(c,false,e.toString());}
    }
    public GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=Vec3d.ofCenter(base).subtract(eye).normalize();var right=f.crossProduct(new Vec3d(0,1,0)).normalize();
        return new GameplayWorldRenderer.View(eye,f,right.crossProduct(f).normalize(),Math.toRadians(70));
    }
    public GameplayBlocks.Aim renderAim(){return null;}
    public void tick(MinecraftClient c,boolean armed,GameplayAimReader.RenderSample sample){
        if(!nativeMode)throw new IllegalStateException("Native enchanting overload used by standalone fixture");
        if(closing||finished)return;
        if(begun!=0&&System.nanoTime()-begun>90_000_000_000L){complete(c,false,"Native enchanting deadline exceeded");return;}
        if(begun==0){
            if(System.nanoTime()-created>90_000_000_000L){complete(c,false,"Native enchanting never armed");return;}
            if(!armed||sample==null||!sample.fresh()||sample.schema()!=3||sample.perspective()!=0)return;
        }else if(!armed){complete(c,false,"Native enchanting input authority lost");return;}
        nativeSample=sample;
        if(sample==null||!sample.fresh()||sample.perspective()!=0){setWalking(c,false);return;}
        tick(c);
    }
    public void tick(MinecraftClient c){
        if(closing||finished)return;
        try{
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(!movement.ready()||!blocks.ready())return;if(begun==0)begin(c);owner(c);
            long now=System.nanoTime();if(now-begun>90_000_000_000L||now-stageAt>30_000_000_000L)throw new IllegalStateException("Enchanting timeout stage="+stage+" state="+state(observation.get()));
            observe();var s=observation.get();if(s==null||now<s.at()||now-s.at()>500_000_000L)return;
            if(!s.player().equals(playerId))throw new IllegalStateException("Enchanting observed player differs");
            ticks++;refreshAim(c);
            if(!clicks.isEmpty()){if(s.tick()-lastClickTick>=2){click(c,clicks.removeFirst());lastClickTick=s.tick();}return;}
            if(s.tick()-lastClickTick<2)return;
            if(expected!=null){resume(c,s,now);return;}
            create(c,s,now);
        }catch(Exception e){complete(c,false,e.toString());}
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning()||!c.options.getPerspective().isFirstPerson())throw new IllegalStateException("Owned first-person integrated client required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();ui=new HudVanillaUiAdapter(c,true);
        double x=1.5,z=.5;
        if(nativeMode){var f=nativeSample.view().forward();var flat=new Vec3d(f.x,0,f.z);if(flat.lengthSquared()<.1)throw new IllegalStateException("Native view too vertical");forward=flat.normalize();var target=c.player.getPos().add(forward.multiply(2.5));x=Math.floor(target.x)+.5;z=Math.floor(target.z)+.5;}
        if(base==null){
            if(!movement.surface().containsFeet(x,z,.3))throw new IllegalStateException("Table target lacks captured terrain");
            double ground=movement.surface().heightAt(x,z);
            base=BlockPos.ofFloored(x,ground,z);
            // GameplayBlocks raises a short model by one cell if fully covered by captured ground.
            if(base.getY()+.75<=ground+.05)base=base.up();
        }
        // Leave a one-cell air gap. From the standalone spawn both rows are
        // within reach. Place the distant columns first so nothing hides them.
        // KCD terrain may be sloped, so its separate check uses a bare table.
        if(!nativeMode){
            var row=new ArrayList<BlockPos>();
            for(int dx=-2;dx<=1;dx++)for(int dz:new int[]{-2,2})row.add(base.add(dx,0,dz));
            row.sort(Comparator.comparingDouble((BlockPos pos)->Vec3d.ofCenter(pos).squaredDistanceTo(c.player.getEyePos())).reversed());
            var layout=new ArrayList<>(row);
            for(int i=0;i<7;i++)layout.add(row.get(i).up());
            shelves=List.copyOf(layout);
        }
        begun=stageAt=System.nanoTime();
    }
    private void place(MinecraftClient c,BlockPos cell,long now){
        double x=cell.getX()+.5,z=cell.getZ()+.5;
        lastPlacement=cell;terrainTarget=cell.getY()==base.getY();
        // Upper shelves are ordinary right clicks on the lower shelf's top face.
        aimTarget=new Vec3d(x,terrainTarget?movement.surface().heightAt(x,z):cell.getY(),z);
        refreshAim(c);edge(c,7,1);edge(c,8,1);actionAt=now;
    }
    private boolean pending(MinecraftClient c,State s){
        return s.at()<=actionAt||blocks.evidence(c).get("pending").getAsBoolean();
    }
    private void openTable(MinecraftClient c){
        terrainTarget=false;aimTarget=Vec3d.ofCenter(base);
        refreshAim(c);edge(c,7,1);edge(c,8,1);
    }
    private boolean tableMatches(MinecraftClient c,State s){
        var owned=blocks.ownedBlocks();
        return s.table()&&c.world.getBlockState(base).isOf(Blocks.ENCHANTING_TABLE)&&owned.contains(base)&&
            owned.size()==1+shelves.size()&&s.power()==shelves.size()&&shelves.stream().allMatch(p->
                owned.contains(p)&&c.world.getBlockState(p).isOf(Blocks.BOOKSHELF));
    }
    private void create(MinecraftClient c,State s,long now)throws IOException{
        switch(stage){
            case 0->{
                if(!s.mode().equals("creative")||s.tables()!=0||s.shelves()!=0||s.tools()!=0||s.lapis()!=0||!blocks.ownedBlocks().isEmpty())
                    throw new IllegalStateException("Unexpected fresh enchanting state");
                send(c,"gamemode survival");
                send(c,"experience set @s 30 levels");
                send(c,"item replace entity @s hotbar.0 with minecraft:enchanting_table");
                send(c,"item replace entity @s hotbar.1 with minecraft:diamond_pickaxe");
                send(c,"item replace entity @s hotbar.2 with minecraft:lapis_lazuli 3");
                if(!shelves.isEmpty())send(c,"item replace entity @s hotbar.3 with minecraft:bookshelf "+shelves.size());
                next(1,now);
            }
            case 1->{
                if(!s.mode().equals("survival")||s.level()!=30||s.tables()!=1||s.shelves()!=shelves.size()||
                    s.tools()!=1||!s.toolEnchantments().isEmpty()||s.lapis()!=3||!c.player.getMainHandStack().isOf(Items.ENCHANTING_TABLE))return;
                place(c,base,now);next(2,now);
            }
            case 2->{
                if(pending(c,s)||!s.table()||s.tables()!=0||!blocks.ownedBlocks().contains(base))return;
                placed=true;aimTarget=null;
                if(!shelves.isEmpty()){key(c,'4');next(3,now);}
                else{key(c,'9');next(5,now);}
            }
            case 3->{
                if(s.selected()!=3||!c.player.getMainHandStack().isOf(Items.BOOKSHELF))return;
                place(c,shelves.get(shelves.size()-s.shelves()),now);next(4,now);
            }
            case 4->{
                if(pending(c,s)||s.shelves()+s.power()!=shelves.size()||s.power()+1!=blocks.ownedBlocks().size())return;
                if(s.power()==0||!blocks.ownedBlocks().contains(lastPlacement))return;
                aimTarget=null;
                if(s.shelves()==0){key(c,'9');next(5,now);}
                else next(3,now);
            }
            case 5->{
                if(s.selected()!=8||!c.player.getMainHandStack().isEmpty()||!tableMatches(c,s))return;
                openTable(c);next(6,now);
            }
            case 6->{
                if(!(c.currentScreen instanceof EnchantmentScreen)||s.handler()!=1)return;
                handler(c);opened=true;aimTarget=null;
                enqueue(itemSlot(c,Items.DIAMOND_PICKAXE));enqueue(0);
                if(!nativeMode&&!unusedInputsReturned){next(11,now);return;}
                enqueue(itemSlot(c,Items.LAPIS_LAZULI));enqueue(1);next(7,now);
            }
            // Exercise two disabled offers independently on the full-power
            // table. Start at 30 without lapis, then supply lapis at level 29.
            case 11->{
                var h=handler(c);
                if(!s.toolInTable()||s.tableLapis()!=0||s.lapis()!=3||s.level()!=30||s.cursor()!=0||
                        h.getLapisCount()!=0||h.enchantmentPower[2]!=30||c.player.experienceLevel!=30)return;
                clickAt(c,114,61);lastClickTick=s.tick();next(12,now);
            }
            case 12->{
                if(!s.toolInTable()||!s.tableEnchantments().isEmpty()||s.lapis()!=3||s.tableLapis()!=0||s.level()!=30)
                    throw new IllegalStateException("Unaffordable offer changed inventory without lapis");
                missingLapisRejected=true;
                send(c,"experience set @s 29 levels");
                enqueue(itemSlot(c,Items.LAPIS_LAZULI));enqueue(1);next(13,now);
            }
            case 13->{
                var h=handler(c);
                if(s.level()!=29||c.player.experienceLevel!=29||s.tableLapis()!=3||h.getLapisCount()!=3||
                        s.lapis()!=0||s.cursor()!=0||s.offer()==null||s.offer().required()!=30||h.enchantmentPower[2]!=30)return;
                clickAt(c,114,61);lastClickTick=s.tick();next(14,now);
            }
            case 14->{
                if(!s.toolInTable()||!s.tableEnchantments().isEmpty()||s.tableLapis()!=3||s.lapis()!=0||s.level()!=29)
                    throw new IllegalStateException("Unaffordable offer changed inventory below level 30");
                lowLevelRejected=true;key(c,0x1b);next(15,now);
            }
            case 15->{
                if(c.currentScreen!=null||s.handler()!=0||s.cursor()!=0||s.tools()!=1||s.lapis()!=3||s.level()!=29)return;
                unusedInputsReturned=true;
                send(c,"experience set @s 30 levels");next(16,now);
            }
            case 16->{
                if(s.level()!=30||c.player.experienceLevel!=30)return;
                openTable(c);next(6,now);
            }
            case 7->{
                if(!s.toolInTable()||!s.tableEnchantments().isEmpty()||s.tableLapis()!=3||s.lapis()!=0||s.tools()!=0||
                    s.cursor()!=0||s.level()!=30||s.offer()==null||!offerMatches(c,s.offer()))return;
                if(selectedOffer==null){
                    selectedOffer=s.offer();cost=selectedOffer.cost();required=selectedOffer.required();
                    if(!nativeMode&&(cost!=3||required!=30))throw new IllegalStateException("Missing full-power level 30 offer");
                    if(!tableMatches(c,s))throw new IllegalStateException("Lost enchanting shelf power");
                    offerVerified=true;powerVerified=!shelves.isEmpty();
                    inventoryPosition=s.position();inventoryTick=s.tick();setWalking(c,true);
                    if(nativeMode){nativeDwellAt=now;nativeStartedUtc=System.currentTimeMillis();}
                }
                if(!selectedOffer.equals(s.offer())||s.position().distanceTo(inventoryPosition)>.02)
                    throw new IllegalStateException("Offer changed or player moved before enchanting");
                if(s.tick()-inventoryTick<8||!images.containsKey("offers"))return;
                setWalking(c,false);suppressed=true;validateImage("offers","EnchantmentScreen");
                if(nativeMode){
                    if(now-nativeDwellAt<11_100_000_000L)return;
                    nativeCompletedUtc=System.currentTimeMillis();
                }
                // EnchantmentScreen.mouseClicked uses 108x19 buttons with origin (60,14).
                clickAt(c,60+54,14+19*(cost-1)+9);lastClickTick=s.tick();next(8,now);
            }
            case 8->{
                if(!s.toolInTable()||s.tableEnchantments().isEmpty()||s.cursor()!=0||s.tableLapis()!=3-cost||
                    s.lapis()!=0||s.level()!=30-cost||!images.containsKey("result"))return;
                result=s.tableEnchantments();
                if(result.getOrDefault(selectedOffer.enchantment(),0)!=selectedOffer.level())
                    throw new IllegalStateException("Enchantment did not include the displayed clue");
                if(!result.equals(enchantments(handler(c).getSlot(0).getStack())))return;
                validateImage("result","EnchantmentScreen");spent=true;
                enqueue(0);enqueue(playerSlot(c,1));next(9,now);
            }
            case 9->{
                if(s.tools()!=1||s.toolInTable()||s.cursor()!=0||!s.toolEnchantments().equals(result))return;
                key(c,'E');next(10,now);
            }
            case 10->{
                if(!settled(c,s)||!images.containsKey("closed")||!s.toolEnchantments().equals(result))return;
                validateImage("closed","none");rendered=true;enchanted=true;
                if(!nativeMode)writeWitness(s);
                complete(c,true,null);
            }
            default->throw new IllegalStateException("Unknown enchanting stage");
        }
    }
    private boolean settled(MinecraftClient c,State s){
        return c.currentScreen==null&&s.handler()==0&&s.cursor()==0&&s.tools()==1&&s.level()==30-cost&&s.lapis()==3-cost&&
            !s.toolEnchantments().isEmpty()&&s.toolEnchantments().equals(enchantments(c.player.getInventory().getStack(1)))&&
            s.tables()==0&&s.shelves()==0&&s.mode().equals("survival")&&tableMatches(c,s);
    }
    private void resume(MinecraftClient c,State s,long now){
        if(stage==0){
            if(!movement.evidence(c).get("resume_position_restored").getAsBoolean()||!settled(c,s))return;
            var actual=state(s);
            for(String key:List.of("player_id","mode","block","tool_count","level","lapis_count","enchantments","bookshelf_power"))
                if(!actual.get(key).equals(expected.get(key)))throw new IllegalStateException("Saved enchanting state differs: "+key);
            result=s.toolEnchantments();powerVerified=true;key(c,'9');next(1,now);
        }else if(stage==1){
            if(s.selected()!=8||!c.player.getMainHandStack().isEmpty())return;
            openTable(c);next(2,now);
        }else if(stage==2){
            if(!(c.currentScreen instanceof EnchantmentScreen)||s.handler()!=1||!images.containsKey("resumed"))return;
            var h=handler(c);
            if(!h.getSlot(0).getStack().isEmpty()||h.getLapisCount()!=0||!enchantments(h.getSlot(playerSlot(c,1)).getStack()).equals(result))
                throw new IllegalStateException("Resumed table or enchanted tool changed");
            opened=true;aimTarget=null;validateImage("resumed","EnchantmentScreen");rendered=true;
            key(c,'E');next(3,now);
        }else if(settled(c,s)&&result.equals(s.toolEnchantments())){
            enchanted=true;resumed=true;complete(c,true,null);
        }
    }
    private void writeWitness(State s)throws IOException{
        var p=new JsonObject();p.addProperty("schema",1);p.addProperty("kind","minecome_gameplay_enchanting_witness_v1");
        p.addProperty("world_id",save.id().toString());p.addProperty("save",save.saveName());
        p.add("state",state(s));p.add("table",position());p.addProperty("cost",cost);p.addProperty("required_level",required);
        save.verifyOwnership();Files.writeString(witness,p.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
    }
    private void refreshAim(MinecraftClient c){if(aimTarget==null||c.currentScreen!=null)return;var eye=c.player.getEyePos();var delta=aimTarget.subtract(eye);double distance=delta.length();if(distance<=0||distance>4.5)throw new IllegalStateException("Enchanting target outside vanilla reach");blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,terrainTarget?distance:-1,terrainTarget));}
    private void owner(MinecraftClient c){if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())throw new IllegalStateException("Enchanting fixture owner changed");}
    private static int count(PlayerEntity p,Item item){int n=0;for(int i=0;i<p.getInventory().size();i++){var stack=p.getInventory().getStack(i);if(stack.isOf(item))n+=stack.getCount();}return n;}
    private static Map<String,Integer> enchantments(ItemStack stack){
        if(!stack.isOf(Items.DIAMOND_PICKAXE)||!stack.hasEnchantments())return Map.of();
        var result=new TreeMap<String,Integer>();
        var component=stack.getEnchantments();
        for(var entry:component.getEnchantments())
            result.put(entry.getKey().orElseThrow().getValue().toString(),component.getLevel(entry));
        return Collections.unmodifiableMap(result);
    }
    private static Offer offer(EnchantmentScreenHandler h,ItemStack tool,int power,MinecraftServer server){
        if(!tool.isOf(Items.DIAMOND_PICKAXE)||tool.hasEnchantments()||h.getLapisCount()!=3)return null;
        // Recompute read-only reference costs using vanilla's RNG and actual accessible shelves.
        // Keep the table's random state, offer choice and enchantment list entirely server-owned.
        var random=net.minecraft.util.math.random.Random.create(h.getSeed());
        var registry=server.getRegistryManager().get(RegistryKeys.ENCHANTMENT);
        Offer best=null;
        for(int i=0;i<3;i++){
            int required=EnchantmentHelper.calculateRequiredExperienceLevel(random,i,power,tool);
            if(h.enchantmentPower[i]!=(required<i+1?0:required))
                throw new IllegalStateException("Offer does not reflect accessible bookshelf power");
            if(h.enchantmentPower[i]==0||h.enchantmentId[i]<0||h.enchantmentLevel[i]<1)continue;
            var entry=registry.getEntry(h.enchantmentId[i]).orElseThrow();
            best=new Offer(i+1,required,h.enchantmentId[i],entry.getKey().orElseThrow().getValue().toString(),h.enchantmentLevel[i]);
        }
        return best;
    }
    private boolean offerMatches(MinecraftClient c,Offer offer){
        var h=handler(c);int i=offer.cost()-1;
        return h.getLapisCount()==3&&h.getSlot(0).getStack().isOf(Items.DIAMOND_PICKAXE)&&c.player.experienceLevel==30&&
            h.enchantmentPower[i]==offer.required()&&h.enchantmentId[i]==offer.id()&&h.enchantmentLevel[i]==offer.level();
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(closing||finished)return;
                var p=server.getPlayerManager().getPlayer(playerId);var w=server.getOverworld();
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Enchanting server owner changed");
                var h=p.currentScreenHandler;
                var block=w.getBlockState(base);
                boolean table=block.isOf(Blocks.ENCHANTING_TABLE)&&w.getBlockEntity(base) instanceof EnchantingTableBlockEntity;
                int power=0;
                if(table)for(var offset:EnchantingTableBlock.POWER_PROVIDER_OFFSETS)
                    if(EnchantingTableBlock.canAccessPowerProvider(w,base,offset))power++;
                var tableHandler=h instanceof EnchantmentScreenHandler e?e:null;
                var tool=tableHandler==null?ItemStack.EMPTY:tableHandler.getSlot(0).getStack();
                observation.set(new State(System.nanoTime(),server.getTicks(),p.getUuid(),p.interactionManager.getGameMode().getName(),
                    p.getPos(),p.getInventory().selectedSlot,count(p,Items.ENCHANTING_TABLE),count(p,Items.BOOKSHELF),
                    count(p,Items.DIAMOND_PICKAXE),count(p,Items.LAPIS_LAZULI),p.experienceLevel,
                    tableHandler!=null?1:h==p.playerScreenHandler?0:-1,h.getCursorStack().getCount(),
                    table,GameplayBlocks.stateName(block),power,tool.isOf(Items.DIAMOND_PICKAXE),tableHandler==null?0:tableHandler.getLapisCount(),
                    enchantments(p.getInventory().getStack(1)),enchantments(tool),tableHandler==null?null:offer(tableHandler,tool,power,server)));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private EnchantmentScreenHandler handler(MinecraftClient c){
        if(!(c.currentScreen instanceof EnchantmentScreen screen))throw new IllegalStateException("Enchantment screen missing");
        var h=screen.getScreenHandler();
        if(h!=c.player.currentScreenHandler||h.syncId<=0||h.slots.size()!=38)
            throw new IllegalStateException("No owned vanilla enchanting handler");
        return h;
    }
    private int playerSlot(MinecraftClient c,int index){
        return handler(c).slots.stream().filter(s->s.inventory==c.player.getInventory()&&s.getIndex()==index).findFirst().orElseThrow().id;
    }
    private int itemSlot(MinecraftClient c,Item item){
        // Closing the screen can return an input to a different empty slot.
        return handler(c).slots.stream().filter(s->s.inventory==c.player.getInventory()&&s.getStack().isOf(item)).findFirst().orElseThrow().id;
    }
    private void enqueue(int slot){clicks.addLast(new Click(slot));}
    private void click(MinecraftClient c,Click action){
        var slot=handler(c).getSlot(action.slot());
        clickAt(c,slot.x+8,slot.y+8);
    }
    private void clickAt(MinecraftClient c,int dx,int dy){
        handler(c);
        var screen=c.currentScreen;var origin=(HudHandledScreenAccessor)screen;
        float x=(origin.minecome$originX()+(float)dx)/screen.width,y=(origin.minecome$originY()+(float)dy)/screen.height;
        if(x<=0||x>=1||y<=0||y>=1)throw new IllegalStateException("Enchanting click outside current screen");
        ui.apply(c,new HudInputProtocol.Event(++events,System.currentTimeMillis(),4,0,x,y,0));
        ui.apply(c,new HudInputProtocol.Event(++events,System.currentTimeMillis(),5,0,x,y,0));clickCount++;
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void edge(MinecraftClient c,int kind,int button){blocks.event(c,event(kind,button));}
    private void setWalking(MinecraftClient c,boolean held){if(walkingHeld==held)return;walkingHeld=held;movement.event(c,event(held?1:2,'W'),System.nanoTime());}
    private void send(MinecraftClient c,String command){owner(c);c.getNetworkHandler().sendChatCommand(command);commands.add(command);}
    private void next(int value,long now){stage=value;stageAt=now;ticks=0;}
    public String captureStage(){
        if(closing||finished||begun==0||ticks<12||!clicks.isEmpty()||nativeMode&&(nativeSample==null||!nativeSample.fresh()))return null;
        var c=MinecraftClient.getInstance();boolean table=c.currentScreen instanceof EnchantmentScreen;
        String name=expected!=null?stage==2&&table?"resumed":null:
            stage==7&&table&&offerVerified?"offers":
            stage==8&&table&&handler(c).getSlot(0).getStack().hasEnchantments()?"result":
            stage==10&&c.currentScreen==null?"closed":null;
        return name==null||queued.contains(name)||images.containsKey(name)?null:name;
    }
    public void captured(HudReadback.Completed frame){
        if(closing||finished)return;var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();if(!meta.has("enchanting_fixture_stage"))return;
        String name=meta.get("enchanting_fixture_stage").getAsString();if(!STAGES.contains(name)||!queued.add(name))return;
        if(!samples.offer(new Sample(name,frame)))failure.compareAndSet(null,"Enchanting capture queue full");
    }
    private void validateImage(String name,String screen){
        var image=images.get(name);if(image==null)throw new IllegalStateException("Missing enchanting image "+name);var m=image.getAsJsonObject("metadata");
        if(!m.get("screen_kind").getAsString().equals(screen)||m.get("frame_format").getAsInt()!=2||image.get("hud_pixels").getAsLong()<1000)throw new IllegalStateException("Enchanting screen pixels differ: "+image);
        if(!screen.equals("none")&&(!m.get("state").getAsString().equals("inventory")||m.get("screen").getAsInt()!=1))throw new IllegalStateException("Enchanting did not use inventory input mode");
    }
    private void writeSample(Sample sample)throws Exception{
        var f=sample.frame();byte[] layers=f.layersBottomUp();HudLayerPixels.require(layers,f.width(),f.height());int plane=HudPixels.byteSize(f.width(),f.height());long pixels=0,worldPixels=0;
        for(int i=3;i<plane;i+=4){
            if((layers[i]&255)>8)pixels++;
            if((layers[plane+i]&255)>8)worldPixels++;
        }
        byte[] rgba=HudPixels.straightTopLeft(Arrays.copyOfRange(layers,0,plane),f.width(),f.height()),png=HudPixels.png(rgba,f.width(),f.height());String file="enchanting-"+sample.stage()+".png";Files.write(directory.resolve(file),png,StandardOpenOption.CREATE_NEW);
        var p=new JsonObject();p.addProperty("stage",sample.stage());p.addProperty("file",file);p.addProperty("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));p.addProperty("width",f.width());p.addProperty("height",f.height());p.addProperty("hud_pixels",pixels);p.addProperty("world_pixels",worldPixels);
        if(sample.stage().equals("closed")||sample.stage().equals("resumed")){
            var world=HudPixels.straightTopLeft(Arrays.copyOfRange(layers,plane,2*plane),f.width(),f.height());
            var worldPng=HudPixels.png(world,f.width(),f.height());
            String worldFile="enchanting-"+sample.stage()+"-world.png";
            Files.write(directory.resolve(worldFile),worldPng,StandardOpenOption.CREATE_NEW);
            p.addProperty("world_file",worldFile);p.addProperty("world_sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(worldPng)));
        }
        p.add("metadata",JsonParser.parseString(f.metadata()));images.put(sample.stage(),p);
    }
    private static JsonObject vector(Vec3d v){var j=new JsonObject();j.addProperty("x",v.x);j.addProperty("y",v.y);j.addProperty("z",v.z);return j;}
    private JsonObject position(){var j=new JsonObject();j.addProperty("x",base.getX());j.addProperty("y",base.getY());j.addProperty("z",base.getZ());return j;}
    private JsonObject state(State s){
        var j=new JsonObject();if(s==null)return j;
        j.addProperty("player_id",s.player().toString());j.addProperty("mode",s.mode());
        j.addProperty("table_count",s.tables());j.addProperty("inventory_shelves",s.shelves());
        j.addProperty("tool_count",s.tools());j.addProperty("lapis_count",s.lapis());j.addProperty("level",s.level());
        j.addProperty("handler",s.handler());j.addProperty("cursor_count",s.cursor());
        j.addProperty("block_entity_present",s.table());j.addProperty("block",s.block());j.addProperty("bookshelf_power",s.power());
        j.addProperty("tool_in_table",s.toolInTable());j.addProperty("table_lapis",s.tableLapis());
        var enchants=new JsonObject();s.toolEnchantments().forEach(enchants::addProperty);j.add("enchantments",enchants);
        var input=new JsonObject();s.tableEnchantments().forEach(input::addProperty);j.add("table_enchantments",input);
        j.addProperty("server_tick",s.tick());j.add("position",vector(s.position()));return j;
    }
    private void complete(MinecraftClient c,boolean passed,String error){
        if(finished)return;finished=true;try{setWalking(c,false);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}catch(Exception e){passed=false;error=e.toString();}
        var p=new JsonObject();p.addProperty("schema",1);p.addProperty("kind","minecome_gameplay_enchanting_fixture_v1");p.addProperty("mode",mode);p.addProperty("result",passed?"passed":"failed");p.addProperty("failure",error);p.addProperty("world_id",save.id().toString());p.addProperty("actual_minecraft",true);p.addProperty("standalone_scripted",!nativeMode);p.addProperty("native_input_verified",false);p.addProperty("live_kcd_verified",false);p.addProperty("live_kcd_connected",nativeMode);p.addProperty("scripted_aiming",true);p.addProperty("scripted_mouse_input",true);p.addProperty("native_camera_preserved",nativeMode);p.addProperty("direct_world_inventory_entity_writes",false);p.addProperty("position_writes_used",false);p.addProperty("recipe_fill_used",false);p.addProperty("enchant_command_used",false);
        p.addProperty("table_placement_verified",placed);p.addProperty("enchanting_open_verified",opened);
        p.addProperty("inventory_suppression_verified",suppressed);p.addProperty("offer_verified",offerVerified);
        p.addProperty("xp_consumption_verified",spent);p.addProperty("lapis_consumption_verified",spent);
        p.addProperty("enchanted_tool_verified",enchanted);p.addProperty("render_pixels_verified",rendered);
        p.addProperty("bookshelf_power_verified",powerVerified);p.addProperty("bookshelf_count",shelves.size());
        p.addProperty("missing_lapis_rejected",missingLapisRejected);p.addProperty("low_level_rejected",lowLevelRejected);
        p.addProperty("unused_inputs_returned",unusedInputsReturned);
        p.addProperty("resume_verified",resumed);p.addProperty("mouse_clicks",clickCount);p.addProperty("scripted_view_writes",viewWrites);
        p.addProperty("cost",cost);p.addProperty("required_level",required);
        if(selectedOffer!=null){p.addProperty("clue",selectedOffer.enchantment());p.addProperty("clue_level",selectedOffer.level());}
        p.addProperty("elapsed_ms",begun==0?0:(System.nanoTime()-begun)/1_000_000);p.addProperty("last_stage",stage);
        p.addProperty("native_enchanting_started_utc_ms",nativeStartedUtc);p.addProperty("native_enchanting_completed_utc_ms",nativeCompletedUtc);
        var a=new JsonArray();commands.forEach(a::add);p.add("commands",a);
        a=new JsonArray();for(String name:STAGES)if(images.containsKey(name))a.add(images.get(name).deepCopy());p.add("images",a);
        var s=observation.get();if(s!=null)p.add("final_state",state(s));if(base!=null)p.add("table",position());
        if(ui!=null)p.add("pointer",ui.pointerDiagnostics());p.add("blocks",blocks.evidence(c));p.add("movement",movement.evidence(c));
        try{save.verifyOwnership();Files.writeString(directory.resolve("gameplay-enchanting-fixture.json"),p.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);}catch(Exception e){p.addProperty("result","failed");p.addProperty("failure",e.toString());}completed.accept(p);
    }
    private void writeLoop(){long sequence=0;try{while(!closing){
        var sample=samples.poll();if(sample!=null)writeSample(sample);
        if(nativeMode){Thread.sleep(25);continue;}
        var p=new JsonObject();p.addProperty("schema",1);p.addProperty("source_kind","standalone_hud_physical_view_fixture");p.addProperty("run",identity.run());p.addProperty("patch_run",movement.surface().run());p.addProperty("patch_sha256",movement.surface().sha256());p.addProperty("target_pid",identity.targetPid());p.addProperty("target_start_filetime",Long.toUnsignedString(identity.targetStart()));p.addProperty("seq",++sequence);p.addProperty("utc_ms",System.currentTimeMillis());var f=forward;p.add("forward",vector(new Vec3d(f.x,-f.z,0)));p.add("up",vector(new Vec3d(0,0,1)));
        Path temp=directory.resolve("host-view-fixture.tmp");Files.writeString(temp,p.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);if(HudFixtureCameraFiles.replace(temp,directory.resolve("host-view.json")))viewWrites++;Thread.sleep(25);
    }}catch(Exception e){failure.compareAndSet(null,e.toString());}}
    public void close(){if(closing)return;closing=true;var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player){setWalking(c,false);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}}
}

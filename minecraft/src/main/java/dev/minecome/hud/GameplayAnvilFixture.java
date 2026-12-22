package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.*;
import dev.minecome.hud.mixin.HudHandledScreenAccessor;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.AnvilScreen;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.*;
import net.minecraft.screen.AnvilScreenHandler;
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

/** Exercise real Survival anvil slots. Commands supply starting items and levels
 * in an owned test world. All results, XP deductions and wear come from vanilla.
 */
public final class GameplayAnvilFixture {
    private static final String WITNESS="minecome-anvil-fixture.json";
    private static final List<String> STAGES=List.of("repair","naming","combined","pair","books","closed","resumed");
    private static final String CUSTOM_NAME="Forge Edge 2";
    private static final List<String> KEY_STEPS=List.of("E","Backspace","2","Backspace","Enter");
    private static final Map<String,Integer> START=Map.of("minecraft:efficiency",1);
    private static final Map<String,Integer> MERGED=Map.of("minecraft:efficiency",2,"minecraft:unbreaking",2);
    private static final Map<String,Integer> PAIR=Map.of("minecraft:efficiency",2,"minecraft:unbreaking",1,"minecraft:fortune",1);
    private static final Map<String,Integer> BOOK=Map.of("minecraft:efficiency",5,"minecraft:unbreaking",2);
    private record Tool(int damage,int priorWork,Map<String,Integer> enchantments){
        boolean matches(int damage,int priorWork,Map<String,Integer> enchantments){
            return this.damage==damage&&this.priorWork==priorWork&&this.enchantments.equals(enchantments);
        }
    }
    private record State(long at,int tick,UUID player,String mode,Vec3d position,int selected,
                         int anvils,int tools,int diamonds,int books,int axes,int level,int handler,int cursor,
                         boolean anvil,String block,Tool tool,Tool left,Tool output,
                         boolean axeLeft,boolean axeRight,boolean diamondRight,boolean bookRight,
                         boolean emptySlots,int cost,Edges edges,String name,String outputName,Wear wear){}
    private record Wear(int boots,int damage,int leftDamage,int rightDiamonds,int outputDamage,Overflow overflow){}
    private record Overflow(int filler,int entities,int boots,int damage,int diamonds,boolean changed){}
    private record Edges(boolean upperAnvil,Tool right,Map<String,Integer> rightBook,
                         Map<String,Integer> outputBook,Map<String,Integer> inventoryBook,int bookWork){}
    private record Click(int slot){}
    private record Sample(String stage,HudReadback.Completed frame){}
    private final String mode;
    private final boolean nativeMode;
    private final boolean edgeMode;
    private final boolean wearMode;
    private final boolean overflowMode;
    private final boolean keyboardCheck=Boolean.getBoolean("minecome.gameplayAnvilKeyboardCheck");
    private int nativeEdits;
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
    private BlockPos base;
    private Vec3d aimTarget,inventoryPosition;
    private GameplayAimReader.RenderSample nativeSample;
    private volatile Vec3d forward=new Vec3d(1,0,0);
    private volatile boolean closing,finished;
    private volatile long viewWrites;
    private boolean terrainTarget,placed,opened,repaired,combined,suppressed,rendered,resumed,walkingHeld;
    private boolean incompatibleRejected,tooExpensiveRejected,lowLevelRejected,unusedInputsReturned;
    private boolean nameCanceled,renamed;
    private boolean landed,conflictRejected,pairVerified,booksVerified;
    private UUID savedFlight;
    private int pairCost,bookCost;
    private int wearRepairs,diamondsSupplied;
    private float pressedX,pressedY;
    private boolean breakVerified;
    private boolean nameOnlyPreview,fullInventoryReturned;
    private int stage,ticks,lastClickTick=-1,inventoryTick,repairCost,combinationCost;
    private long begun,stageAt,events,actionAt,clickCount,nativeDwellAt,nativeStartedUtc,nativeCompletedUtc;

    public GameplayAnvilFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
                                  HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        nativeMode=mode.equals("anvil-native");
        if(keyboardCheck&&!nativeMode)throw new IllegalArgumentException("Anvil key check requires native input");
        edgeMode=mode.equals("anvil-edges")||mode.equals("anvil-fall");
        overflowMode=mode.equals("anvil-overflow");
        wearMode=mode.equals("anvil-wear")||overflowMode;
        if(!Set.of("anvil","anvil-resume","anvil-native","anvil-fall","anvil-edges","anvil-wear","anvil-overflow").contains(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
            (nativeMode?Boolean.getBoolean("minecome.gameplayStandalone")||!Boolean.getBoolean("minecome.gameplayAnvilCheck"):!Boolean.getBoolean("minecome.gameplayStandalone")))
            throw new IllegalArgumentException("Explicit WorldBlocks anvil fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;this.directory=directory.toRealPath();this.completed=completed;
        save.verifyOwnership();witness=save.directory().resolve(WITNESS);
        if((!nativeMode&&Files.exists(this.directory.resolve("host-view.json")))||Files.exists(this.directory.resolve("gameplay-anvil-fixture.json")))throw new IOException("Anvil fixture output exists");
        if(!mode.equals("anvil-resume")&&!mode.equals("anvil-edges")){
            if(!save.newlyCreated()||Files.exists(witness,LinkOption.NOFOLLOW_LINKS))throw new IOException("Anvil fixture needs a new owned save");expected=null;
        }else{
            if(save.newlyCreated()||Files.isSymbolicLink(witness)||!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>16384)throw new IOException("Missing owned anvil witness");
            var proof=JsonParser.parseString(Files.readString(witness,StandardCharsets.UTF_8)).getAsJsonObject();
            if(proof.get("schema").getAsInt()!=1||!proof.get("kind").getAsString().equals("minecome_gameplay_anvil_witness_v1")||!proof.get("world_id").getAsString().equals(save.id().toString())||!proof.get("save").getAsString().equals(save.saveName()))throw new IOException("Anvil witness identity differs");
            expected=proof.getAsJsonObject("state");
            var b=proof.getAsJsonObject("anvil");
            base=new BlockPos(b.get("x").getAsInt(),b.get("y").getAsInt(),b.get("z").getAsInt());
            repairCost=proof.get("repair_cost").getAsInt();
            combinationCost=proof.get("combination_cost").getAsInt();
            if(edgeMode){
                savedFlight=UUID.fromString(proof.get("falling_id").getAsString());
                if(repairCost!=0||combinationCost!=0||!expected.get("block").getAsString().equals("minecraft:air"))
                    throw new IOException("Invalid suspended anvil state");
            }else if(repairCost!=2||combinationCost!=5)
                throw new IOException("Invalid saved anvil costs");
        }
        var worker=new Thread(this::writeLoop,"MineComeGameplayAnvilFixture");worker.setDaemon(true);worker.start();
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
        if(!nativeMode)throw new IllegalStateException("Native anvil overload used by standalone fixture");
        if(closing||finished)return;
        if(begun!=0&&System.nanoTime()-begun>90_000_000_000L){complete(c,false,"Native anvil deadline exceeded");return;}
        if(begun==0){
            if(System.nanoTime()-created>90_000_000_000L){complete(c,false,"Native anvil never armed");return;}
            if(!armed||sample==null||!sample.fresh()||sample.schema()!=3||sample.perspective()!=0)return;
        }else if(!armed){complete(c,false,"Native anvil input authority lost");return;}
        nativeSample=sample;
        if(sample==null||!sample.fresh()||sample.perspective()!=0){setWalking(c,false);return;}
        tick(c);
    }
    public void tick(MinecraftClient c){
        if(closing||finished)return;
        try{
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(!movement.ready()||!blocks.ready())return;if(begun==0)begin(c);owner(c);
            long now=System.nanoTime();
            long limit=keyboardCheck&&stage==22?55_000_000_000L:30_000_000_000L;
            if(now-begun>90_000_000_000L||now-stageAt>limit)throw new IllegalStateException("Anvil timeout stage="+stage+" state="+state(observation.get()));
            observe();var s=observation.get();if(s==null||now<s.at()||now-s.at()>500_000_000L)return;
            if(!s.player().equals(playerId))throw new IllegalStateException("Anvil observed player differs");
            ticks++;refreshAim(c);
            if(!clicks.isEmpty()){if(s.tick()-lastClickTick>=2){click(c,clicks.removeFirst());lastClickTick=s.tick();}return;}
            if(s.tick()-lastClickTick<2)return;
            if(edgeMode){edges(c,s,now);return;}
            if(wearMode){wear(c,s,now);return;}
            if(expected!=null){resume(c,s,now);return;}
            create(c,s,now);
        }catch(Exception e){complete(c,false,e.toString());}
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning()||!c.options.getPerspective().isFirstPerson())throw new IllegalStateException("Owned first-person integrated client required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=nativeMode?GameplaySession.nativeAnvilUi(c):new HudVanillaUiAdapter(c,true,true);
        double x=1.5,z=.5;
        if(nativeMode){var f=nativeSample.view().forward();var flat=new Vec3d(f.x,0,f.z);if(flat.lengthSquared()<.1)throw new IllegalStateException("Native view too vertical");forward=flat.normalize();var target=c.player.getPos().add(forward.multiply(2.5));x=Math.floor(target.x)+.5;z=Math.floor(target.z)+.5;}
        if(base==null){
            if(!movement.surface().containsFeet(x,z,.3))throw new IllegalStateException("Anvil target lacks captured terrain");
            base=BlockPos.ofFloored(x,movement.surface().heightAt(x,z)+.5,z);
        }
        if(edgeMode&&expected!=null){stage=7;key(c,'9');}
        begun=stageAt=System.nanoTime();
    }
    boolean editingAnvil(){return ui!=null&&ui.editingAnvil();}
    String hint(){
        return keyboardCheck&&stage==22&&nativeEdits<KEY_STEPS.size()?
                "Key check "+(nativeEdits+1)+"/5   Press "+KEY_STEPS.get(nativeEdits):HudAnvilInput.HINT;
    }
    // Only the real input reader calls this after applying a validated event.
    // Scripted guest keys cannot advance the check. Keep the test sequence
    // and progress only, never log arbitrary typed content.
    void nativeEdit(HudInputProtocol.Event event){
        if(!keyboardCheck||stage!=22||finished||event.kind()==11)return;
        boolean accepted=switch(nativeEdits){
            case 0->event.kind()==9&&(event.code()=='e'||event.code()=='E')&&
                    ui.matchesAnvilName(CUSTOM_NAME+(char)event.code());
            case 1,3->event.kind()==10&&event.code()==8&&ui.matchesAnvilName(CUSTOM_NAME);
            case 2->event.kind()==9&&event.code()=='2'&&ui.matchesAnvilName(CUSTOM_NAME+"2");
            case 4->event.kind()==10&&event.code()==13&&!ui.editingAnvil();
            default->false;
        };
        if(!accepted){failure.compareAndSet(null,"Unexpected anvil edit at step "+(nativeEdits+1));return;}
        nativeEdits++;
        System.out.println("MINECOME_ANVIL_KEY_ACCEPTED step="+nativeEdits);
    }
    private void place(MinecraftClient c,long now){
        double x=base.getX()+.5,z=base.getZ()+.5;
        terrainTarget=true;
        // For the stone support simulate a native hit at 64 with captured
        // collision at 63.875. Test the real fall onto that fractional slab.
        aimTarget=new Vec3d(x,edgeMode?base.getY():movement.surface().heightAt(x,z),z);
        refreshAim(c);edge(c,7,1);edge(c,8,1);actionAt=now;
    }
    private boolean pending(MinecraftClient c,State s){
        return s.at()<=actionAt||blocks.evidence(c).get("pending").getAsBoolean();
    }
    private void openAnvil(MinecraftClient c){
        terrainTarget=false;aimTarget=Vec3d.ofCenter(base);
        refreshAim(c);edge(c,7,1);edge(c,8,1);
    }
    private boolean anvilMatches(MinecraftClient c,State s){
        var block=c.world.getBlockState(base);
        // Each use may degrade the anvil. The saved variant and facing must
        // still match on both sides and after restart.
        return s.anvil()&&block.isIn(BlockTags.ANVIL)&&s.block().equals(GameplayBlocks.stateName(block))&&
            blocks.ownedBlocks().size()==1&&blocks.ownedBlocks().contains(base);
    }
    private void move(int from,int to){enqueue(from);enqueue(to);}
    private boolean offer(MinecraftClient c,State s,boolean book){
        var h=handler(c);
        int work=book?1:0,damage=book?0:200;
        var enchants=book?MERGED:START;
        return s.handler()==1&&s.cursor()==0&&s.tools()==0&&s.diamonds()==0&&s.books()==(book?0:1)&&
            s.left().matches(damage,work,START)&&(book?s.bookRight():s.diamondRight())&&
            s.output().matches(0,book?3:1,enchants)&&s.cost()>0&&s.cost()==h.getLevelCost()&&
            tool(h.getSlot(0).getStack()).equals(s.left())&&tool(h.getSlot(2).getStack()).equals(s.output())&&
            h.getSlot(1).getStack().isOf(book?Items.ENCHANTED_BOOK:Items.DIAMOND)&&
            h.getCursorStack().isEmpty()&&c.player.experienceLevel==s.level();
    }
    private boolean taken(MinecraftClient c,State s,boolean book){
        int remaining=30-repairCost-(book?combinationCost:0);
        return s.emptySlots()&&s.cursor()==0&&s.tools()==1&&s.diamonds()==0&&s.books()==(book?0:1)&&
            s.tool().matches(0,book?3:1,book?MERGED:START)&&s.level()==remaining&&
            c.player.experienceLevel==remaining&&s.tool().equals(tool(c.player.getInventory().getStack(1)))&&
            s.name().equals(CUSTOM_NAME)&&s.name().equals(customName(c.player.getInventory().getStack(1)))&&anvilMatches(c,s);
    }
    /** A separate fresh world for loss of support, two damaged tools, a
     * competing enchantment and two books. Only setup uses commands. */
    private void edges(MinecraftClient c,State s,long now)throws IOException{
        switch(stage){
            case 0->{
                if(!s.mode().equals("creative")||!blocks.ownedBlocks().isEmpty()||s.tools()!=0||s.anvils()!=0||s.books()!=0)
                    throw new IllegalStateException("Unexpected fresh anvil edge state");
                send(c,"gamemode survival");
                send(c,"experience set @s 30 levels");
                send(c,"item replace entity @s hotbar.0 with minecraft:stone");
                send(c,"item replace entity @s hotbar.1 with minecraft:anvil");
                send(c,"item replace entity @s hotbar.2 with minecraft:diamond_pickaxe[minecraft:damage=1200,minecraft:enchantments={levels:{\"minecraft:efficiency\":1,\"minecraft:fortune\":1}}]");
                send(c,"item replace entity @s hotbar.3 with minecraft:diamond_pickaxe[minecraft:damage=1000,minecraft:enchantments={levels:{\"minecraft:efficiency\":1,\"minecraft:unbreaking\":1}}]");
                send(c,"item replace entity @s hotbar.4 with minecraft:enchanted_book[minecraft:stored_enchantments={levels:{\"minecraft:silk_touch\":1}}]");
                send(c,"item replace entity @s hotbar.5 with minecraft:enchanted_book[minecraft:stored_enchantments={levels:{\"minecraft:efficiency\":4}}]");
                send(c,"item replace entity @s hotbar.6 with minecraft:enchanted_book[minecraft:stored_enchantments={levels:{\"minecraft:efficiency\":4,\"minecraft:unbreaking\":2}}]");
                send(c,"item replace entity @s hotbar.7 with minecraft:iron_pickaxe");
                next(1,now);
            }
            case 1->{
                if(!s.mode().equals("survival")||s.level()!=30||s.tools()!=2||s.anvils()!=1||s.books()!=3||
                        !c.player.getMainHandStack().isOf(Items.STONE))return;
                place(c,now);next(2,now);
            }
            case 2->{
                if(pending(c,s)||!s.block().equals("minecraft:stone")||!blocks.ownedBlocks().contains(base))return;
                aimTarget=null;key(c,'2');next(3,now);
            }
            case 3->{
                if(s.selected()!=1||!c.player.getMainHandStack().isOf(Items.ANVIL))return;
                terrainTarget=false;aimTarget=Vec3d.ofBottomCenter(base.up());
                refreshAim(c);edge(c,7,1);edge(c,8,1);actionAt=now;next(4,now);
            }
            case 4->{
                if(pending(c,s)||!s.edges().upperAnvil()||s.anvils()!=0||!blocks.ownedBlocks().contains(base.up()))return;
                placed=true;aimTarget=null;key(c,'8');next(5,now);
            }
            case 5->{
                if(ticks<6||s.selected()!=7||!c.player.getMainHandStack().isOf(Items.IRON_PICKAXE))return;
                if(!s.edges().upperAnvil()||!s.block().equals("minecraft:stone"))throw new IllegalStateException("Anvil fell through solid support");
                aimTarget=Vec3d.ofCenter(base);refreshAim(c);edge(c,7,0);actionAt=now;next(6,now);
            }
            case 6->{
                if(s.at()<=actionAt||s.block().equals("minecraft:stone"))return;
                edge(c,8,0);aimTarget=null;key(c,'9');next(15,now);
            }
            case 15->{
                // Exit on the first rendered falling frame. No teleport, block
                // mutation, velocity change or test-only physics pause.
                if(s.anvil())throw new IllegalStateException("Missed in-flight anvil checkpoint");
                var visible=blocks.anvils().visible();
                if(s.edges().upperAnvil()||visible.size()!=1||!blocks.ownedBlocks().isEmpty()||
                        blocks.evidence(c).get("anvil_fall_frames").getAsInt()<1)return;
                savedFlight=visible.getFirst().uuid();writeWitness(s);complete(c,true,null);
            }
            case 7->{
                if(!movement.evidence(c).get("resume_position_restored").getAsBoolean()||pending(c,s)||
                        !anvilMatches(c,s)||s.edges().upperAnvil()||s.selected()!=8||ticks<8)return;
                var b=blocks.evidence(c);
                if(b.get("anvil_falls").getAsInt()!=0||b.get("anvil_landings").getAsInt()!=1||
                        b.get("falling_anvils").getAsInt()!=0||b.get("anvil_resumed_falls").getAsInt()!=1||
                        !savedFlight.toString().equals(b.get("anvil_last_fall_id").getAsString()))
                    throw new IllegalStateException("Unconfirmed anvil resume or landing: "+b);
                var actual=state(s);
                for(String key:List.of("player_id","mode","tool_count","level","book_count","tool_damage","enchantments"))
                    if(!actual.get(key).equals(expected.get(key)))throw new IllegalStateException("Saved fall state differs: "+key);
                resumed=landed=true;openAnvil(c);next(8,now);
            }
            case 8->{
                if(!(c.currentScreen instanceof AnvilScreen)||s.handler()!=1||!s.emptySlots())return;
                opened=true;aimTarget=null;
                move(playerSlot(c,2),0);move(playerSlot(c,4),1);next(9,now);
            }
            case 9->{
                if(s.left().damage()!=1200||!s.edges().rightBook().equals(Map.of("minecraft:silk_touch",1))||s.cursor()!=0)return;
                if(s.cost()!=0||!handler(c).getSlot(2).getStack().isEmpty()||s.output().damage()!=-1||s.level()!=30)
                    throw new IllegalStateException("Fortune allowed Silk Touch");
                conflictRejected=true;
                move(1,playerSlot(c,4));move(playerSlot(c,3),1);next(10,now);
            }
            case 10->{
                if(s.left().damage()!=1200||s.edges().right().damage()!=1000||s.cursor()!=0||s.tools()!=0)return;
                // Remaining durability 361 + 561 + floor(1561 * 0.12) leaves 452 damage.
                if(!s.output().matches(452,1,PAIR)||s.cost()!=6||s.level()!=30)
                    throw new IllegalStateException("Unexpected pair repair "+s);
                if(!tool(handler(c).getSlot(2).getStack()).equals(s.output())||handler(c).getLevelCost()!=s.cost())return;
                pairCost=s.cost();
                if(!images.containsKey("pair"))return;
                validateImage("pair","AnvilScreen");move(2,playerSlot(c,2));next(11,now);
            }
            case 11->{
                if(!s.emptySlots()||s.cursor()!=0||s.tools()!=1||!s.tool().matches(452,1,PAIR)||s.level()!=30-pairCost||
                        s.books()!=3||!tool(c.player.getInventory().getStack(2)).equals(s.tool()))return;
                pairVerified=true;
                move(playerSlot(c,5),0);move(playerSlot(c,6),1);next(12,now);
            }
            case 12->{
                if(!s.edges().outputBook().equals(BOOK)||s.books()!=1||s.cursor()!=0||s.cost()!=7||
                        !enchantments(handler(c).getSlot(2).getStack()).equals(BOOK)||handler(c).getLevelCost()!=s.cost())return;
                bookCost=s.cost();
                if(!images.containsKey("books"))return;
                validateImage("books","AnvilScreen");move(2,playerSlot(c,5));next(13,now);
            }
            case 13->{
                if(!edgeResult(c,s))return;
                booksVerified=true;key(c,'E');next(14,now);
            }
            case 14->{
                if(c.currentScreen!=null||s.handler()!=0||!edgeResult(c,s)||!images.containsKey("closed"))return;
                validateImage("closed","none");rendered=true;complete(c,true,null);
            }
            default->throw new IllegalStateException("Unknown anvil edge stage");
        }
    }
    private boolean edgeResult(MinecraftClient c,State s){
        return s.emptySlots()&&s.cursor()==0&&s.tools()==1&&s.tool().matches(452,1,PAIR)&&s.books()==2&&
            s.edges().inventoryBook().equals(BOOK)&&s.edges().bookWork()==1&&
            enchantments(c.player.getInventory().getStack(5)).equals(BOOK)&&
            enchantments(c.player.getInventory().getStack(4)).equals(Map.of("minecraft:silk_touch",1))&&
            s.level()==30-pairCost-bookCost&&c.player.experienceLevel==s.level()&&anvilMatches(c,s);
    }
    private static int bootDamage(ItemStack stack){return stack.isOf(Items.DIAMOND_BOOTS)?stack.getDamage():-1;}
    private static Overflow overflow(PlayerEntity p){
        // Read on the owning server or client thread. Exclude transient /give
        // pickup animations, which are cobblestone and never an anvil input.
        int entities=0,boots=0,damage=-1,diamonds=0;boolean changed=false;
        for(var e:p.getWorld().getEntitiesByClass(ItemEntity.class,p.getBoundingBox().expand(12),item->!item.isRemoved())){
            var stack=e.getStack();
            if(stack.isOf(Items.DIAMOND_BOOTS)){
                entities++;boots+=stack.getCount();damage=stack.getDamage();
                changed|=stack.contains(DataComponentTypes.CUSTOM_NAME)||stack.getOrDefault(DataComponentTypes.REPAIR_COST,0)!=0;
            }else if(stack.isOf(Items.DIAMOND)){
                entities++;diamonds+=stack.getCount();
            }
        }
        return new Overflow(count(p,Items.COBBLESTONE),entities,boots,damage,diamonds,changed);
    }
    private Wear wearState(PlayerEntity p,ItemStack left,ItemStack right,ItemStack output){
        int damage=-1;
        for(int i=0;i<p.getInventory().size();i++){
            var stack=p.getInventory().getStack(i);
            if(stack.isOf(Items.DIAMOND_BOOTS)){damage=stack.getDamage();break;}
        }
        return new Wear(count(p,Items.DIAMOND_BOOTS),damage,bootDamage(left),
                right.isOf(Items.DIAMOND)?right.getCount():0,bootDamage(output),overflowMode?overflow(p):null);
    }
    private void supplyArmor(MinecraftClient c){
        send(c,"item replace entity @s hotbar.1 with minecraft:diamond_boots[minecraft:damage=200]");
        if(diamondsSupplied==wearRepairs*2){
            send(c,"item replace entity @s hotbar.2 with minecraft:diamond 64");diamondsSupplied+=64;
        }
    }
    // Deliberately hold the output click through vanilla's last wear step.
    // The server closes the handler asynchronously and must return both the
    // result on the cursor and any remaining materials exactly once.
    private void wear(MinecraftClient c,State s,long now){
        var armor=s.wear();int remaining=diamondsSupplied-2*wearRepairs;
        switch(stage){
            case 0->{
                if(!s.mode().equals("creative")||!blocks.ownedBlocks().isEmpty()||armor.boots()!=0||s.diamonds()!=0)
                    throw new IllegalStateException("Unexpected fresh wear state");
                send(c,"gamemode survival");send(c,"experience set @s 200 levels");
                send(c,"item replace entity @s hotbar.0 with minecraft:damaged_anvil");supplyArmor(c);next(1,now);
            }
            case 1->{
                if(!s.mode().equals("survival")||s.level()!=200||!c.player.getMainHandStack().isOf(Items.DAMAGED_ANVIL))return;
                place(c,now);next(2,now);
            }
            case 2->{
                if(pending(c,s)||!anvilMatches(c,s)||!s.block().startsWith("minecraft:damaged_anvil["))return;
                placed=true;aimTarget=null;key(c,'9');next(3,now);
            }
            case 3->{
                if(s.selected()!=8||!c.player.getMainHandStack().isEmpty())return;
                openAnvil(c);next(4,now);
            }
            case 4->{
                if(!(c.currentScreen instanceof AnvilScreen)||s.handler()!=1||s.cursor()!=0||
                        armor.boots()!=1||armor.damage()!=200||s.diamonds()+armor.rightDiamonds()!=remaining||
                        bootDamage(c.player.getInventory().getStack(1))!=200)return;
                opened=true;aimTarget=null;move(playerSlot(c,1),0);
                if(overflowMode){next(12,now);return;}
                if(armor.rightDiamonds()==0)move(playerSlot(c,2),1);
                next(5,now);
            }
            case 5->{
                if(s.cursor()!=0||s.diamonds()!=0||armor.leftDamage()!=200||armor.rightDiamonds()!=remaining||
                        armor.outputDamage()!=0||armor.boots()!=0||s.cost()!=2||handler(c).getLevelCost()!=2)return;
                var output=handler(c).getSlot(2);
                if(bootDamage(output.getStack())!=0||s.level()!=200-2*wearRepairs)return;
                press(c,output.x+8,output.y+8);wearRepairs++;next(6,now);
            }
            case 6->{
                if(s.level()!=200-2*wearRepairs||c.player.experienceLevel!=s.level())return;
                if(s.anvil()){
                    if(s.handler()!=1||s.cursor()!=1||armor.boots()!=0||armor.rightDiamonds()!=remaining||
                            bootDamage(handler(c).getCursorStack())!=0)return;
                    release(c);enqueue(playerSlot(c,1));next(7,now);return;
                }
                if(!s.block().equals("minecraft:air")||!blocks.ownedBlocks().isEmpty()||s.handler()!=0||
                        c.currentScreen!=null||s.cursor()!=0||armor.boots()!=1||armor.damage()!=0||
                        s.diamonds()!=remaining||count(c.player,Items.DIAMOND_BOOTS)!=1||count(c.player,Items.DIAMOND)!=remaining)return;
                ui.synchronizeScreen(c);
                ui.apply(c,new HudInputProtocol.Event(++events,System.currentTimeMillis(),3,0,pressedX,pressedY,0));
                release(c);
                var d=ui.pointerDiagnostics();
                if(d.get("cleanup_releases").getAsInt()!=1||d.get("late_releases_consumed").getAsInt()!=1||
                        d.get("held_buttons").getAsInt()!=0||d.get("pending_releases").getAsInt()!=0)
                    throw new IllegalStateException("Broken anvil leaked a pointer edge");
                key(c,'E');next(8,now);
            }
            case 7->{
                if(s.cursor()!=0||armor.boots()!=1||armor.damage()!=0||armor.rightDiamonds()!=remaining||
                        s.diamonds()!=0||bootDamage(c.player.getInventory().getStack(1))!=0)return;
                if(wearRepairs>=96)throw new IllegalStateException("No natural wear after 96 uses");
                supplyArmor(c);next(4,now);
            }
            case 8->{
                if(!(c.currentScreen instanceof net.minecraft.client.gui.screen.ingame.InventoryScreen)||ticks<3)return;
                key(c,'E');next(9,now);
            }
            case 9->{
                if(c.currentScreen!=null||s.handler()!=0||s.cursor()!=0||armor.damage()!=0||
                        armor.boots()!=1||s.diamonds()!=remaining||s.level()!=200-2*wearRepairs||ticks<3)return;
                breakVerified=true;repaired=true;complete(c,true,null);
            }
            case 12->{
                if(!overflowMode||s.cursor()!=0||armor.leftDamage()!=200||armor.rightDiamonds()!=0||s.diamonds()!=64)return;
                selectName(c);type(c,"Preview only");edit(c,13);next(13,now);
            }
            case 13->{
                if(s.cost()!=1||handler(c).getLevelCost()!=1||armor.outputDamage()!=200||
                        !s.outputName().equals("Preview only")||s.level()!=200)return;
                nameOnlyPreview=true;move(playerSlot(c,2),1);next(14,now);
            }
            case 14->{
                if(s.cost()!=3||handler(c).getLevelCost()!=3||armor.outputDamage()!=0||s.cursor()!=0||
                        armor.leftDamage()!=200||armor.rightDiamonds()!=64||!s.outputName().equals("Preview only"))return;
                // Fill all 36 carried slots while both inputs are in the handler.
                send(c,"give @s minecraft:cobblestone 2304");next(15,now);
            }
            case 15->{
                if(armor.overflow().filler()!=2304||count(c.player,Items.COBBLESTONE)!=2304||
                        armor.overflow().entities()!=0||s.level()!=200||s.cost()!=3)return;
                key(c,27);next(16,now);
            }
            case 16->{
                if(c.currentScreen!=null||s.handler()!=0||s.cursor()!=0||s.level()!=200||c.player.experienceLevel!=200||
                        s.diamonds()!=0||armor.boots()!=0||!anvilMatches(c,s)||ticks<5)return;
                var returned=new Overflow(2304,2,1,200,64,false);
                if(!returned.equals(armor.overflow())||!returned.equals(overflow(c.player)))return;
                fullInventoryReturned=true;complete(c,true,null);
            }
            default->throw new IllegalStateException("Unknown wear stage");
        }
    }
    private void create(MinecraftClient c,State s,long now)throws IOException{
        switch(stage){
            case 0->{
                if(!s.mode().equals("creative")||s.anvils()!=0||s.tools()!=0||s.diamonds()!=0||
                        s.books()!=0||s.axes()!=0||!blocks.ownedBlocks().isEmpty())
                    throw new IllegalStateException("Unexpected fresh anvil state");
                send(c,"gamemode survival");
                send(c,"experience set @s 30 levels");
                send(c,"item replace entity @s hotbar.0 with minecraft:anvil");
                send(c,"item replace entity @s hotbar.1 with minecraft:diamond_pickaxe[minecraft:damage=200,minecraft:enchantments={levels:{\"minecraft:efficiency\":1}}]");
                send(c,"item replace entity @s hotbar.2 with minecraft:diamond");
                send(c,"item replace entity @s hotbar.3 with minecraft:enchanted_book[minecraft:stored_enchantments={levels:{\"minecraft:efficiency\":1,\"minecraft:unbreaking\":2}}]");
                if(!nativeMode)send(c,"item replace entity @s hotbar.4 with minecraft:diamond_axe[minecraft:damage=200,minecraft:repair_cost=39]");
                next(1,now);
            }
            case 1->{
                if(!s.mode().equals("survival")||s.level()!=30||s.anvils()!=1||s.tools()!=1||
                        !s.tool().matches(200,0,START)||s.diamonds()!=1||s.books()!=1||s.axes()!=(nativeMode?0:1)||
                        !c.player.getMainHandStack().isOf(Items.ANVIL))return;
                place(c,now);next(2,now);
            }
            case 2->{
                if(pending(c,s)||s.anvils()!=0||!anvilMatches(c,s))return;
                placed=true;aimTarget=null;key(c,'9');next(3,now);
            }
            case 3->{
                if(s.selected()!=8||!c.player.getMainHandStack().isEmpty()||s.level()!=30||c.player.experienceLevel!=30)return;
                openAnvil(c);next(4,now);
            }
            case 4->{
                if(!(c.currentScreen instanceof AnvilScreen)||s.handler()!=1||!s.emptySlots())return;
                handler(c);opened=true;aimTarget=null;
                move(itemSlot(c,Items.DIAMOND_PICKAXE),0);
                if(!nativeMode&&!unusedInputsReturned){
                    move(itemSlot(c,Items.DIAMOND_AXE),1);next(5,now);
                }else{
                    move(itemSlot(c,Items.DIAMOND),1);next(10,now);
                }
            }
            // An incompatible tool must produce no result. Reuse the axe to
            // check that the 40-level Survival limit also hides a valid repair.
            case 5->{
                if(!s.left().matches(200,0,START)||!s.axeRight()||s.cursor()!=0)return;
                if(s.cost()!=0||s.output().damage()!=-1||!handler(c).getSlot(2).getStack().isEmpty()||s.level()!=30)
                    throw new IllegalStateException("Incompatible tools produced an anvil result");
                incompatibleRejected=true;
                move(0,playerSlot(c,1));move(1,0);move(itemSlot(c,Items.DIAMOND),1);next(6,now);
            }
            case 6->{
                if(!s.axeLeft()||!s.diamondRight()||s.cursor()!=0||handler(c).getLevelCost()!=40)return;
                if(s.cost()!=40||!handler(c).getSlot(2).getStack().isEmpty()||s.level()!=30)
                    throw new IllegalStateException("40-level Survival repair was available");
                tooExpensiveRejected=true;
                send(c,"experience set @s 0 levels");
                move(0,playerSlot(c,4));move(itemSlot(c,Items.DIAMOND_PICKAXE),0);next(7,now);
            }
            case 7->{
                if(s.level()!=0||!offer(c,s,false))return;
                enqueue(2);next(8,now);
            }
            case 8->{
                if(s.level()!=0||!offer(c,s,false))
                    throw new IllegalStateException("Output taken without enough experience");
                lowLevelRejected=true;key(c,0x1b);next(9,now);
            }
            case 9->{
                if(c.currentScreen!=null||s.handler()!=0||s.cursor()!=0||s.level()!=0||s.tools()!=1||
                        !s.tool().matches(200,0,START)||s.diamonds()!=1||s.books()!=1||s.axes()!=1)return;
                unusedInputsReturned=true;send(c,"experience set @s 30 levels");next(3,now);
            }
            case 10->{
                if(s.level()!=30||!offer(c,s,false)||!anvilMatches(c,s))return;
                if(repairCost==0){
                    repairCost=s.cost();
                    if(repairCost!=1)throw new IllegalStateException("Incorrect XP cost for one diamond");
                    inventoryPosition=s.position();inventoryTick=s.tick();setWalking(c,true);
                    if(nativeMode){nativeDwellAt=now;nativeStartedUtc=System.currentTimeMillis();}
                }
                if(s.position().distanceTo(inventoryPosition)>.02||s.cost()!=repairCost)
                    throw new IllegalStateException("Player moved or anvil cost changed during preview");
                if(s.tick()-inventoryTick<8||!images.containsKey("repair"))return;
                setWalking(c,false);suppressed=true;validateImage("repair","AnvilScreen");
                if(nativeMode&&now-nativeDwellAt<11_100_000_000L)return;
                selectName(c);next(16,now);
            }
            case 16->{
                if(ticks<4)return;
                // Inventory events already queued when the click selected the
                // field must not close it, take an item or steal the next up.
                key(c,'E');
                ui.apply(c,new HudInputProtocol.Event(++events,System.currentTimeMillis(),4,0,pressedX,pressedY,0));
                type(c,"Discard\ud83d\udc8e");edit(c,8);next(17,now);
            }
            case 17->{
                if(s.cost()!=2||!s.outputName().equals("Discard")||!offer(c,s,false))return;
                edit(c,27);release(c);next(18,now);
            }
            case 18->{
                if(s.cost()!=1||!s.outputName().isEmpty()||!offer(c,s,false))return;
                if(ui.inputMode(c.currentScreen)!=1||s.level()!=30||ui.pointerDiagnostics().get("late_releases_consumed").getAsInt()!=1)
                    throw new IllegalStateException("Canceled anvil name consumed XP, leaked pointer input or closed inventory");
                nameCanceled=true;selectName(c);next(19,now);
            }
            case 19->{
                if(ticks<4)return;
                type(c,CUSTOM_NAME);next(20,now);
            }
            case 20->{
                if(s.cost()!=2||!s.outputName().equals(CUSTOM_NAME)||!offer(c,s,false)||
                        !customName(handler(c).getSlot(2).getStack()).equals(CUSTOM_NAME))return;
                repairCost=s.cost();
                if(!images.containsKey("naming")||nativeMode&&now-stageAt<3_000_000_000L)return;
                validateImage("naming","AnvilScreen");
                if(keyboardCheck){
                    next(22,now);System.out.println("MINECOME_ANVIL_KEY_READY");return;
                }
                edit(c,13);next(21,now);
            }
            case 22->{
                if(nativeEdits!=KEY_STEPS.size()||!offer(c,s,false)||!s.outputName().equals(CUSTOM_NAME))return;
                next(21,now);
            }
            case 21->{
                if(ticks<4||!offer(c,s,false))return;
                if(ui.inputMode(c.currentScreen)!=1||s.cost()!=repairCost||!s.outputName().equals(CUSTOM_NAME))
                    throw new IllegalStateException("Name or pointer mode lost after Enter");
                renamed=true;
                move(2,playerSlot(c,1));next(11,now);
            }
            case 11->{
                if(!taken(c,s,false))return;
                repaired=true;
                move(playerSlot(c,1),0);move(itemSlot(c,Items.ENCHANTED_BOOK),1);next(12,now);
            }
            case 12->{
                if(s.level()!=30-repairCost||!offer(c,s,true))return;
                combinationCost=s.cost();
                if(combinationCost<=1||combinationCost>s.level())throw new IllegalStateException("Invalid combination cost");
                if(!images.containsKey("combined"))return;
                validateImage("combined","AnvilScreen");
                move(2,playerSlot(c,1));next(13,now);
            }
            case 13->{
                if(!taken(c,s,true))return;
                combined=true;
                if(nativeMode)nativeCompletedUtc=System.currentTimeMillis();
                key(c,'E');next(14,now);
            }
            case 14->{
                if(!settled(c,s)||!images.containsKey("closed"))return;
                validateImage("closed","none");rendered=true;
                if(!nativeMode)writeWitness(s);
                complete(c,true,null);
            }
            default->throw new IllegalStateException("Unknown anvil stage");
        }
    }
    private boolean settled(MinecraftClient c,State s){
        return c.currentScreen==null&&s.handler()==0&&s.anvils()==0&&s.mode().equals("survival")&&
            s.axes()==(nativeMode?0:1)&&taken(c,s,true);
    }
    private void resume(MinecraftClient c,State s,long now){
        if(stage==0){
            if(!movement.evidence(c).get("resume_position_restored").getAsBoolean()||!settled(c,s))return;
            var actual=state(s);
            for(String key:List.of("player_id","mode","block","tool_count","level","diamond_count","book_count",
                    "tool_damage","prior_work","enchantments","axe_count","custom_name"))
                if(!actual.get(key).equals(expected.get(key)))throw new IllegalStateException("Saved anvil state differs: "+key);
            key(c,'9');next(1,now);
        }else if(stage==1){
            if(s.selected()!=8||!c.player.getMainHandStack().isEmpty())return;
            openAnvil(c);next(2,now);
        }else if(stage==2){
            if(!(c.currentScreen instanceof AnvilScreen)||s.handler()!=1||!images.containsKey("resumed"))return;
            var h=handler(c);
            if(!s.emptySlots()||s.cost()!=0||!h.getSlot(0).getStack().isEmpty()||!h.getSlot(1).getStack().isEmpty()||
                    !h.getSlot(2).getStack().isEmpty()||!taken(c,s,true))
                throw new IllegalStateException("Resumed anvil or enchanted tool changed");
            opened=true;aimTarget=null;validateImage("resumed","AnvilScreen");rendered=true;
            key(c,'E');next(3,now);
        }else if(settled(c,s)){
            resumed=true;complete(c,true,null);
        }
    }
    private void writeWitness(State s)throws IOException{
        var p=new JsonObject();p.addProperty("schema",1);p.addProperty("kind","minecome_gameplay_anvil_witness_v1");
        p.addProperty("world_id",save.id().toString());p.addProperty("save",save.saveName());
        p.add("state",state(s));p.add("anvil",position());
        if(savedFlight!=null)p.addProperty("falling_id",savedFlight.toString());
        p.addProperty("repair_cost",repairCost);p.addProperty("combination_cost",combinationCost);
        save.verifyOwnership();Files.writeString(witness,p.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
    }
    private void refreshAim(MinecraftClient c){if(aimTarget==null||c.currentScreen!=null)return;var eye=c.player.getEyePos();var delta=aimTarget.subtract(eye);double distance=delta.length();if(distance<=0||distance>4.5)throw new IllegalStateException("Anvil target outside vanilla reach");blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,terrainTarget?distance:-1,terrainTarget));}
    private void owner(MinecraftClient c){if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())throw new IllegalStateException("Anvil fixture owner changed");}
    private static int count(PlayerEntity p,Item item){int n=0;for(int i=0;i<p.getInventory().size();i++){var stack=p.getInventory().getStack(i);if(stack.isOf(item))n+=stack.getCount();}return n;}
    private static Map<String,Integer> enchantments(ItemStack stack){
        if(!stack.isOf(Items.DIAMOND_PICKAXE)&&!stack.isOf(Items.ENCHANTED_BOOK))return Map.of();
        var result=new TreeMap<String,Integer>();
        var component=stack.isOf(Items.ENCHANTED_BOOK)?stack.get(DataComponentTypes.STORED_ENCHANTMENTS):stack.getEnchantments();
        if(component==null)return Map.of();
        for(var entry:component.getEnchantments())
            result.put(entry.getKey().orElseThrow().getValue().toString(),component.getLevel(entry));
        return Collections.unmodifiableMap(result);
    }
    private static Tool tool(ItemStack stack){
        return stack.isOf(Items.DIAMOND_PICKAXE)?
            new Tool(stack.getDamage(),stack.getOrDefault(DataComponentTypes.REPAIR_COST,0),enchantments(stack)):
            new Tool(-1,-1,Map.of());
    }
    private static Tool inventoryTool(PlayerEntity p){
        for(int i=0;i<p.getInventory().size();i++){
            var stack=p.getInventory().getStack(i);
            if(stack.isOf(Items.DIAMOND_PICKAXE))return tool(stack);
        }
        return tool(ItemStack.EMPTY);
    }
    private static String customName(ItemStack stack){
        var name=stack.get(DataComponentTypes.CUSTOM_NAME);
        return name==null?"":name.getString();
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(closing||finished)return;
                var p=server.getPlayerManager().getPlayer(playerId);var w=server.getOverworld();
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Anvil server owner changed");
                var h=p.currentScreenHandler;
                var block=w.getBlockState(base);
                var anvil=h instanceof AnvilScreenHandler a?a:null;
                var left=anvil==null?ItemStack.EMPTY:anvil.getSlot(0).getStack();
                var right=anvil==null?ItemStack.EMPTY:anvil.getSlot(1).getStack();
                var output=anvil==null?ItemStack.EMPTY:anvil.getSlot(2).getStack();
                observation.set(new State(System.nanoTime(),server.getTicks(),p.getUuid(),p.interactionManager.getGameMode().getName(),
                    p.getPos(),p.getInventory().selectedSlot,count(p,Items.ANVIL),count(p,Items.DIAMOND_PICKAXE),
                    count(p,Items.DIAMOND),count(p,Items.ENCHANTED_BOOK),count(p,Items.DIAMOND_AXE),p.experienceLevel,
                    anvil!=null?1:h==p.playerScreenHandler?0:-1,h.getCursorStack().getCount(),
                    block.isIn(BlockTags.ANVIL),GameplayBlocks.stateName(block),inventoryTool(p),tool(left),tool(output),
                    left.isOf(Items.DIAMOND_AXE),right.isOf(Items.DIAMOND_AXE),right.isOf(Items.DIAMOND),right.isOf(Items.ENCHANTED_BOOK),
                    left.isEmpty()&&right.isEmpty()&&output.isEmpty(),anvil==null?0:anvil.getLevelCost(),
                    edgeMode?new Edges(w.getBlockState(base.up()).isIn(BlockTags.ANVIL),tool(right),enchantments(right),
                        enchantments(output),enchantments(p.getInventory().getStack(5)),
                        p.getInventory().getStack(5).getOrDefault(DataComponentTypes.REPAIR_COST,0)):null,
                    customName(p.getInventory().getStack(1)),customName(output),wearMode?wearState(p,left,right,output):null));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private AnvilScreenHandler handler(MinecraftClient c){
        if(!(c.currentScreen instanceof AnvilScreen screen))throw new IllegalStateException("Anvil screen missing");
        var h=screen.getScreenHandler();
        if(h!=c.player.currentScreenHandler||h.syncId<=0||h.slots.size()!=39)
            throw new IllegalStateException("No owned vanilla anvil handler");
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
        press(c,dx,dy);release(c);
    }
    private void press(MinecraftClient c,int dx,int dy){
        handler(c);
        var screen=c.currentScreen;var origin=(HudHandledScreenAccessor)screen;
        float x=(origin.minecome$originX()+(float)dx)/screen.width,y=(origin.minecome$originY()+(float)dy)/screen.height;
        if(x<=0||x>=1||y<=0||y>=1)throw new IllegalStateException("Anvil click outside current screen");
        pressedX=x;pressedY=y;
        ui.apply(c,new HudInputProtocol.Event(++events,System.currentTimeMillis(),4,0,x,y,0));clickCount++;
    }
    private void release(MinecraftClient c){
        ui.apply(c,new HudInputProtocol.Event(++events,System.currentTimeMillis(),5,0,pressedX,pressedY,0));
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void selectName(MinecraftClient c){
        // AnvilScreen.setup draws the name widget at (62,24), size 103x12.
        clickAt(c,92,29);
        if(!ui.editingAnvil()||ui.inputMode(c.currentScreen)!=2)throw new IllegalStateException("Name field did not acquire text input");
    }
    private void type(MinecraftClient c,String name){
        if(!ui.editingAnvil())throw new IllegalStateException("Name field lost text input");
        name.codePoints().forEach(code->ui.apply(c,event(9,code)));
    }
    private void edit(MinecraftClient c,int code){ui.apply(c,event(10,code));ui.apply(c,event(11,code));}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void edge(MinecraftClient c,int kind,int button){blocks.event(c,event(kind,button));}
    private void setWalking(MinecraftClient c,boolean held){if(walkingHeld==held)return;walkingHeld=held;movement.event(c,event(held?1:2,'W'),System.nanoTime());}
    private void send(MinecraftClient c,String command){owner(c);c.getNetworkHandler().sendChatCommand(command);commands.add(command);}
    private void next(int value,long now){stage=value;stageAt=now;ticks=0;}
    public String captureStage(){
        if(closing||finished||begun==0||ticks<12||!clicks.isEmpty()||nativeMode&&(nativeSample==null||!nativeSample.fresh()))return null;
        var c=MinecraftClient.getInstance();boolean anvil=c.currentScreen instanceof AnvilScreen;
        String name=expected!=null&&!edgeMode?stage==2&&anvil?"resumed":null:
            stage==10&&anvil&&pairCost>0?"pair":
            stage==12&&anvil&&bookCost>0?"books":
            stage==10&&anvil&&repairCost>0?"repair":
            stage==20&&anvil&&ui.editingAnvil()&&repairCost==2?"naming":
            stage==12&&anvil&&combinationCost>0?"combined":
            stage==14&&c.currentScreen==null?"closed":null;
        return name==null||queued.contains(name)||images.containsKey(name)?null:name;
    }
    public void captured(HudReadback.Completed frame){
        if(closing||finished)return;var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();if(!meta.has("anvil_fixture_stage"))return;
        String name=meta.get("anvil_fixture_stage").getAsString();if(!STAGES.contains(name)||!queued.add(name))return;
        if(!samples.offer(new Sample(name,frame)))failure.compareAndSet(null,"Anvil capture queue full");
    }
    private void validateImage(String name,String screen){
        var image=images.get(name);if(image==null)throw new IllegalStateException("Missing anvil image "+name);var m=image.getAsJsonObject("metadata");
        if(!m.get("screen_kind").getAsString().equals(screen)||m.get("frame_format").getAsInt()!=2||image.get("hud_pixels").getAsLong()<1000)throw new IllegalStateException("Anvil screen pixels differ: "+image);
        if(!screen.equals("none")&&(!m.get("state").getAsString().equals("inventory")||m.get("screen").getAsInt()!=1))throw new IllegalStateException("Anvil did not use inventory input mode");
    }
    private void writeSample(Sample sample)throws Exception{
        var f=sample.frame();byte[] layers=f.layersBottomUp();HudLayerPixels.require(layers,f.width(),f.height());int plane=HudPixels.byteSize(f.width(),f.height());long pixels=0,worldPixels=0;
        for(int i=3;i<plane;i+=4){
            if((layers[i]&255)>8)pixels++;
            if((layers[plane+i]&255)>8)worldPixels++;
        }
        byte[] rgba=HudPixels.straightTopLeft(Arrays.copyOfRange(layers,0,plane),f.width(),f.height()),png=HudPixels.png(rgba,f.width(),f.height());String file="anvil-"+sample.stage()+".png";Files.write(directory.resolve(file),png,StandardOpenOption.CREATE_NEW);
        var p=new JsonObject();p.addProperty("stage",sample.stage());p.addProperty("file",file);p.addProperty("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));p.addProperty("width",f.width());p.addProperty("height",f.height());p.addProperty("hud_pixels",pixels);p.addProperty("world_pixels",worldPixels);
        if(sample.stage().equals("closed")||sample.stage().equals("resumed")){
            var world=HudPixels.straightTopLeft(Arrays.copyOfRange(layers,plane,2*plane),f.width(),f.height());
            var worldPng=HudPixels.png(world,f.width(),f.height());
            String worldFile="anvil-"+sample.stage()+"-world.png";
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
        j.addProperty("anvil_count",s.anvils());j.addProperty("block",s.block());
        j.addProperty("tool_count",s.tools());j.addProperty("tool_damage",s.tool().damage());j.addProperty("prior_work",s.tool().priorWork());
        j.addProperty("diamond_count",s.diamonds());j.addProperty("book_count",s.books());j.addProperty("axe_count",s.axes());
        j.addProperty("level",s.level());j.addProperty("handler",s.handler());j.addProperty("cursor_count",s.cursor());
        j.addProperty("empty_slots",s.emptySlots());j.addProperty("cost",s.cost());
        j.addProperty("custom_name",s.name());j.addProperty("output_name",s.outputName());
        if(s.wear()!=null)j.add("armor",new Gson().toJsonTree(s.wear()));
        if(s.edges()!=null){
            var book=new JsonObject();s.edges().inventoryBook().forEach(book::addProperty);j.add("stored_enchantments",book);
            j.addProperty("book_prior_work",s.edges().bookWork());j.addProperty("upper_anvil",s.edges().upperAnvil());
        }
        j.addProperty("left_damage",s.left().damage());j.addProperty("output_damage",s.output().damage());
        j.addProperty("diamond_right",s.diamondRight());j.addProperty("book_right",s.bookRight());
        var enchants=new JsonObject();s.tool().enchantments().forEach(enchants::addProperty);j.add("enchantments",enchants);
        var output=new JsonObject();s.output().enchantments().forEach(output::addProperty);j.add("output_enchantments",output);
        j.addProperty("server_tick",s.tick());j.add("position",vector(s.position()));return j;
    }
    private void complete(MinecraftClient c,boolean passed,String error){
        if(finished)return;finished=true;try{setWalking(c,false);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}catch(Exception e){passed=false;error=e.toString();}
        var p=new JsonObject();p.addProperty("schema",1);p.addProperty("kind","minecome_gameplay_anvil_fixture_v1");p.addProperty("mode",mode);p.addProperty("result",passed?"passed":"failed");p.addProperty("failure",error);p.addProperty("world_id",save.id().toString());p.addProperty("actual_minecraft",true);p.addProperty("standalone_scripted",!nativeMode);p.addProperty("native_input_verified",false);p.addProperty("live_kcd_verified",false);p.addProperty("live_kcd_connected",nativeMode);p.addProperty("scripted_aiming",true);p.addProperty("scripted_mouse_input",true);p.addProperty("native_camera_preserved",nativeMode);p.addProperty("direct_world_inventory_entity_writes",false);p.addProperty("position_writes_used",false);p.addProperty("recipe_fill_used",false);p.addProperty("enchant_command_used",false);
        p.addProperty("anvil_placement_verified",placed);p.addProperty("anvil_open_verified",opened);
        p.addProperty("inventory_suppression_verified",suppressed);p.addProperty("repair_verified",repaired);
        p.addProperty("combination_verified",combined);p.addProperty("xp_consumption_verified",repaired&&combined);
        p.addProperty("material_consumption_verified",repaired&&combined);p.addProperty("render_pixels_verified",rendered);
        p.addProperty("incompatible_rejected",incompatibleRejected);p.addProperty("too_expensive_rejected",tooExpensiveRejected);
        p.addProperty("low_level_rejected",lowLevelRejected);p.addProperty("unused_inputs_returned",unusedInputsReturned);
        p.addProperty("rename_verified",renamed);p.addProperty("rename_cancel_verified",nameCanceled);
        p.addProperty("keyboard_check",keyboardCheck);p.addProperty("native_name_edits",nativeEdits);
        p.addProperty("repair_cost",repairCost);p.addProperty("combination_cost",combinationCost);
        p.addProperty("resume_verified",resumed);p.addProperty("mouse_clicks",clickCount);p.addProperty("scripted_view_writes",viewWrites);
        if(wearMode){
            p.addProperty("wear_repairs",wearRepairs);p.addProperty("diamonds_supplied",diamondsSupplied);
            p.addProperty("break_verified",breakVerified);
            p.addProperty("name_only_preview",nameOnlyPreview);p.addProperty("full_inventory_returned",fullInventoryReturned);
        }
        if(edgeMode){
            if(savedFlight!=null)p.addProperty("falling_id",savedFlight.toString());
            p.addProperty("landing_verified",landed);p.addProperty("conflict_rejected",conflictRejected);
            p.addProperty("pair_verified",pairVerified);p.addProperty("book_merge_verified",booksVerified);
            p.addProperty("pair_cost",pairCost);p.addProperty("book_cost",bookCost);
        }
        p.addProperty("elapsed_ms",begun==0?0:(System.nanoTime()-begun)/1_000_000);p.addProperty("last_stage",stage);
        p.addProperty("native_anvil_started_utc_ms",nativeStartedUtc);p.addProperty("native_anvil_completed_utc_ms",nativeCompletedUtc);
        var a=new JsonArray();commands.forEach(a::add);p.add("commands",a);
        a=new JsonArray();for(String name:STAGES)if(images.containsKey(name))a.add(images.get(name).deepCopy());p.add("images",a);
        var s=observation.get();if(s!=null)p.add("final_state",state(s));if(base!=null)p.add("anvil",position());
        if(ui!=null)p.add("pointer",ui.pointerDiagnostics());p.add("blocks",blocks.evidence(c));p.add("movement",movement.evidence(c));
        try{save.verifyOwnership();Files.writeString(directory.resolve("gameplay-anvil-fixture.json"),p.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);}catch(Exception e){p.addProperty("result","failed");p.addProperty("failure",e.toString());}completed.accept(p);
    }
    private void writeLoop(){long sequence=0;try{while(!closing){
        var sample=samples.poll();if(sample!=null)writeSample(sample);
        if(nativeMode){Thread.sleep(25);continue;}
        var p=new JsonObject();p.addProperty("schema",1);p.addProperty("source_kind","standalone_hud_physical_view_fixture");p.addProperty("run",identity.run());p.addProperty("patch_run",movement.surface().run());p.addProperty("patch_sha256",movement.surface().sha256());p.addProperty("target_pid",identity.targetPid());p.addProperty("target_start_filetime",Long.toUnsignedString(identity.targetStart()));p.addProperty("seq",++sequence);p.addProperty("utc_ms",System.currentTimeMillis());var f=forward;p.add("forward",vector(new Vec3d(f.x,-f.z,0)));p.add("up",vector(new Vec3d(0,0,1)));
        Path temp=directory.resolve("host-view-fixture.tmp");Files.writeString(temp,p.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);if(HudFixtureCameraFiles.replace(temp,directory.resolve("host-view.json")))viewWrites++;Thread.sleep(25);
    }}catch(Exception e){failure.compareAndSet(null,e.toString());}}
    public void close(){if(closing)return;closing=true;var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player){setWalking(c,false);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}}
}

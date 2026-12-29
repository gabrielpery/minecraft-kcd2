package dev.minecome.hud;

import dev.minecome.hud.mixin.HudHandledScreenAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.MerchantScreen;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.screen.MerchantScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.village.TradeOffer;
import net.minecraft.village.VillagerProfession;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.List;

/** Build a working stall and trade via the vanilla buttons and output slot.
 * Neither the profession, offers, station memory nor payment slots are injected. */
final class GameplayTradingFixture extends GameplayStallFixture<GameplayTradingFixture.State> {
    private static final List<String> SUPPLY=List.of(
            "gamemode survival",
            "time set noon",
            "weather clear",
            "gamerule doMobSpawning false",
            "clear @s",
            "item replace entity @s hotbar.0 with minecraft:stone 5",
            "item replace entity @s hotbar.1 with minecraft:fletching_table",
            "item replace entity @s hotbar.2 with minecraft:villager_spawn_egg",
            "item replace entity @s hotbar.3 with minecraft:oak_fence",
            "item replace entity @s hotbar.6 with minecraft:emerald 24",
            "item replace entity @s hotbar.7 with minecraft:stick 64",
            "item replace entity @s hotbar.8 with minecraft:gravel 32");
    record Goods(String item,int count){
        static Goods of(ItemStack s){
            return s.isEmpty()?new Goods("",0):new Goods(Registries.ITEM.getId(s.getItem()).getPath(),s.getCount());
        }
        boolean covers(Goods g){return item.equals(g.item)&&count>=g.count;}
    }
    record Offer(Goods first,Goods second,Goods result,int uses,int xp){
        static Offer of(TradeOffer t){
            return new Offer(Goods.of(t.getDisplayedFirstBuyItem()),Goods.of(t.getDisplayedSecondBuyItem()),
                    Goods.of(t.getSellItem()),t.getUses(),t.getMerchantExperience());
        }
    }
    record Stock(int emerald,int stick,int gravel,int arrow,int flint){
        static Stock read(PlayerEntity p){
            var inv=p.getInventory();
            return new Stock(inv.count(Items.EMERALD),inv.count(Items.STICK),inv.count(Items.GRAVEL),
                    inv.count(Items.ARROW),inv.count(Items.FLINT));
        }
        Stock change(Goods g,int sign){
            int d=g.count*sign;
            return switch(g.item){
                case "" -> this;
                case "emerald" -> new Stock(emerald+d,stick,gravel,arrow,flint);
                case "stick" -> new Stock(emerald,stick+d,gravel,arrow,flint);
                case "gravel" -> new Stock(emerald,stick,gravel+d,arrow,flint);
                case "arrow" -> new Stock(emerald,stick,gravel,arrow+d,flint);
                case "flint" -> new Stock(emerald,stick,gravel,arrow,flint+d);
                default -> throw new IllegalStateException("Unexpected fletcher goods "+g);
            };
        }
        Stock paid(Offer o){return change(o.first,-1).change(o.second,-1).change(o.result,1);}
    }
    record Menu(List<Offer> offers,Goods first,Goods second,Goods output,Goods cursor){
        static Menu read(PlayerEntity p){
            if(!(p.currentScreenHandler instanceof MerchantScreenHandler h))return null;
            return new Menu(h.getRecipes().stream().map(Offer::of).toList(),Goods.of(h.getSlot(0).getStack()),
                    Goods.of(h.getSlot(1).getStack()),Goods.of(h.getSlot(2).getStack()),Goods.of(h.getCursorStack()));
        }
        boolean funded(Offer o){return first.covers(o.first)&&second.covers(o.second)&&output.equals(o.result);}
    }
    record State(int walls,int selected,String id,Vec3d pos,boolean fletcher,boolean serving,
                 int xp,int sales,Stock stock,Menu menu,Goods received){}
    @Override State read(ServerPlayerEntity p){
        var list=p.getWorld().getEntitiesByClass(VillagerEntity.class,new Box(HOME).expand(8),VillagerEntity::isAlive);
        if(list.size()>1)throw new IllegalStateException("Duplicate villager");
        var v=list.isEmpty()?null:list.getFirst();
        return new State(built(p),p.getInventory().selectedSlot,v==null?"":v.getUuidAsString(),v==null?null:v.getPos(),
                v!=null&&!v.isBaby()&&v.getVillagerData().getProfession()==VillagerProfession.FLETCHER,
                v!=null&&v.getCustomer()==p,v==null?0:v.getExperience(),
                p.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.TRADED_WITH_VILLAGER)),
                Stock.read(p),Menu.read(p),Goods.of(p.getInventory().getStack(5)));
    }
    private int sent,chosen;
    private Stock start,expected;
    private int sales,xp;
    private String id;
    private Offer offer;
    private Vec3d feetBefore,cameraBefore;
    private long menuOpened;
    private boolean nativeControls,offerPressed,exitPressed;
    void nativeEvent(HudInputProtocol.Event e){
        if(!nativeControls)return;
        if(stage.equals("offers")&&e.kind()==4&&e.code()==0)offerPressed=true;
        if(stage.equals("exit")&&e.kind()==1&&e.code()=='E')exitPressed=true;
    }
    private boolean nativeRequest()throws IOException{
        if(!connected)return false;
        var request=setup.directory().resolve("trading-controls.request");
        if(!Files.exists(request,LinkOption.NOFOLLOW_LINKS))return false;
        if(!Files.isRegularFile(request,LinkOption.NOFOLLOW_LINKS)||Files.size(request)!=32||
                !Files.readString(request).equals(setup.identity().run()))throw new IOException("Unexpected trading input request");
        return true;
    }
    GameplayTradingFixture(Setup setup){super(setup);}
    @Override String detail(MinecraftClient c){
        return "walls="+index+" local="+Menu.read(c.player)+" mob="+blocks.evidence(c).get("mob_last_action");
    }
    private void choose(MinecraftClient c,MerchantScreen screen,int row){
        // Yarn 1.21.1+build.3 MerchantScreen.init 28..85 lays out the first
        // seven buttons. method_19896 7..24 and syncRecipeIndex 11..46
        // refill inputs through switchTo and send the real select packet.
        var o=(HudHandledScreenAccessor)screen;
        clickAt(c,0,(o.minecome$originX()+25f)/screen.width,(o.minecome$originY()+27f+20*row)/screen.height);
    }
    @Override void advance(MinecraftClient c,State s)throws IOException{
        var p=c.player;
        if(s.walls!=built(p)||!s.stock.equals(Stock.read(p)))return;
        if(!s.id.isEmpty()){
            if(id==null){id=s.id;checks.addProperty("id",id);}
            if(!id.equals(s.id)||!new Box(HOME).expand(.01,1.5,.01).contains(s.pos))
                throw new IllegalStateException("Stall occupant changed "+s);
        }
        if(s.menu!=null){
            if(!(c.currentScreen instanceof MerchantScreen screen)||!s.serving)return;
            var local=Menu.read(p);
            if(local==null||!local.cursor.equals(s.menu.cursor)||!local.output.equals(s.menu.output))return;
            switch(stage){
                case "offers" -> {
                    if(s.menu.offers.size()!=2||!local.offers.equals(s.menu.offers))return;
                    int used=0;
                    for(var o:s.menu.offers)used+=o.uses;
                    if(used!=(reopen?1:0))throw new IllegalStateException("Offer history differs "+s);
                    if(!image(reopen?"reopened":"offers"))return;
                    // Leave the real offers open through several compositor samples.
                    if(connected){
                        // The host records depth counters every five seconds.
                        if(menuOpened==0){
                            menuOpened=System.nanoTime();
                            checks.addProperty("screen_start_utc_ms",System.currentTimeMillis());
                        }
                        if(System.nanoTime()-menuOpened<11_500_000_000L)return;
                        checks.addProperty("screen_end_utc_ms",System.currentTimeMillis());
                    }
                    if(nativeControls){
                        // The host must actually select a row. Both Minecraft
                        // peers must agree on the payment and the result.
                        if(!offerPressed)return;
                        chosen=-1;
                        for(int i=0;i<s.menu.offers.size();i++){
                            var row=s.menu.offers.get(i);
                            if(local.funded(row)&&s.menu.funded(row)){chosen=i;break;}
                        }
                        if(chosen<0)return;
                        checks.addProperty("native_offer",chosen);
                    }else{
                        // Prefer a two-input offer whenever the random pair includes one.
                        chosen=reopen?(s.menu.offers.getFirst().uses==0?0:1):s.menu.offers.get(1).second.count>0?1:0;
                    }
                    offer=s.menu.offers.get(chosen);
                    checks.addProperty("uses",used);checks.addProperty("offers",s.menu.offers.size());
                    checks.addProperty("item",offer.result.item);checks.addProperty("quantity",offer.result.count);
                    checks.addProperty("two_inputs",offer.second.count!=0);
                    if(!nativeControls)choose(c,screen,chosen);
                    next("funded");
                }
                case "funded" -> {
                    if(!local.funded(offer)||!s.menu.funded(offer))return;
                    checks.addProperty("funded",true);
                    if(reopen){key(c,'E');next("closed");return;}
                    expected=start.paid(offer);
                    click(c,2,0);next("pickup");
                }
                case "pickup" -> {
                    // TradeOutputSlot.onTakeItem 64..114 records exactly one
                    // sale, pays the merchant and advances its experience.
                    if(!s.menu.cursor.equals(offer.result)||s.menu.offers.get(chosen).uses!=1||
                            s.xp!=xp+offer.xp||s.sales!=sales+1)return;
                    click(c,35,0);next("refund");
                }
                case "refund" -> {
                    if(s.menu.cursor.count!=0||!s.received.equals(offer.result))return;
                    if(nativeControls){
                        if(!image("sold"))return;
                        next("exit");
                    }else{key(c,'E');next("closed");}
                }
                case "exit" -> { /* wait for the native inventory key */ }
                default -> throw new IllegalStateException("Unexpected merchant "+stage);
            }
            return;
        }
        if(c.currentScreen!=null||p.currentScreenHandler!=p.playerScreenHandler||s.serving)return;
        switch(stage){
            case "start" -> {
                if(reopen){next("job");return;}
                if(sent<SUPPLY.size()){command(c,SUPPLY.get(sent++));return;}
                if(!p.isCreative()&&s.stock.equals(new Stock(24,64,32,0,0)))next("walls");
            }
            case "walls" -> build(c,s.walls,s.selected,"job");
            case "job" -> {
                if(!s.fletcher||s.walls!=7||!select(c,s.selected,4))return;
                double floor=movement.surface().groundForFeet(s.pos.x,s.pos.z,.30);
                if(Math.abs(s.pos.y-floor)>.01)return;
                if(!reopen&&!image("stall"))return;
                nativeControls=nativeRequest();
                if(connected)checks.addProperty("native_controls",nativeControls);
                start=s.stock;expected=start;sales=s.sales;xp=s.xp;
                checks.addProperty("fletcher",true);
                use(c,s.pos.add(0,1.7,0),false);next("offers");
            }
            case "exit" -> {
                if(!exitPressed)throw new IllegalStateException("Merchant closed without the host E key");
                checks.addProperty("native_exit",true);
                next("closed");
            }
            case "closed" -> {
                if(!s.stock.equals(expected)||!s.fletcher||s.sales!=sales+(reopen?0:1)||
                        s.xp!=xp+(reopen?0:offer.xp)||!p.currentScreenHandler.getCursorStack().isEmpty())return;
                if(!image(reopen?"closed":"paid"))return;
                checks.addProperty("sales",s.sales);checks.addProperty("experience",s.xp);
                checks.addProperty("stock",s.stock.toString());checks.addProperty("returned_change",true);
                checks.addProperty("cancelled",reopen);
                if(!connected){pass(c);return;}
                feetBefore=p.getPos();cameraBefore=connectedView.origin();hold(c,'S');next("step");
            }
            case "step" -> {
                if(elapsed()<4)return;
                hold(c);next("camera");
            }
            case "camera" -> {
                if(elapsed()<15)return;
                var walked=p.getPos().subtract(feetBefore);
                var followed=connectedView.origin().subtract(cameraBefore);
                if(walked.horizontalLength()<.15||followed.horizontalLength()<.15||
                        followed.subtract(walked).horizontalLength()>.10)return;
                checks.addProperty("walk_after_close_m",walked.horizontalLength());
                checks.addProperty("host_after_close_m",followed.horizontalLength());
                checks.addProperty("camera_delta_error_m",followed.subtract(walked).horizontalLength());
                pass(c);
            }
        }
    }
}

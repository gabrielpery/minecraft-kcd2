package dev.minecome.hud;

import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/** Real Survival use against a player-poured pool, then a second cast toward
 * the end of known terrain. No position, velocity, wetness or tick edits. */
final class GameplayRiptideFixture extends GameplayScenarioFixture<GameplayRiptideFixture.Body> {
    private static final List<String> COMMANDS=List.of("gamemode survival","weather clear",
            "item replace entity @s hotbar.0 with minecraft:trident[minecraft:enchantments={levels:{\"minecraft:riptide\":3}}]",
            "item replace entity @s hotbar.1 with minecraft:water_bucket",
            "item replace entity @s hotbar.2 with minecraft:water_bucket");
    record Body(Vec3d position,int slot,boolean grounded,boolean wet,boolean using,int useTicks,
                boolean spinning,int tridents,int wear,int full,int empty,boolean survival,boolean offhand,boolean usingOffhand,boolean swordIntact){
        static Body read(PlayerEntity p,boolean survival){
            var inv=p.getInventory();boolean offhand=p.getOffHandStack().isOf(Items.TRIDENT);
            var weapon=offhand?p.getOffHandStack():inv.getStack(0);
            return new Body(p.getPos(),inv.selectedSlot,p.isOnGround(),p.isTouchingWater(),p.isUsingItem(),
                    p.getItemUseTime(),p.isUsingRiptide(),inv.count(Items.TRIDENT),
                    weapon.isOf(Items.TRIDENT)?weapon.getDamage():-1,inv.count(Items.WATER_BUCKET),
                    inv.count(Items.BUCKET),survival,offhand,p.isUsingItem()&&p.getActiveHand()==Hand.OFF_HAND,
                    inv.selectedSlot==3&&ItemStack.areEqual(p.getMainHandStack(),Items.IRON_SWORD.getDefaultStack()));
        }
    }
    private final GameplayThrowPeer peer;
    private final GameplayRiptidePeer contact;
    private final GameplayTrailAdmission tiles;
    private int issued,launches,expectedSlot=-1;
    private double highest,farthest;
    private boolean spinSeen,clientSpin;
    private Vec3d start;
    GameplayRiptideFixture(Setup setup){
        super(setup);
        tiles=new GameplayTrailAdmission(setup);
        contact=setup.mode().equals("riptide-hit")?new GameplayRiptidePeer(setup):null;
        peer=contact==null?new GameplayThrowPeer(setup,false):null;
    }
    @Override void publishServices(long seq)throws Exception{
        tiles.pump();if(contact==null)peer.step(seq);else contact.step(seq);
    }
    @Override Body read(ServerPlayerEntity p){
        return Body.read(p,p.interactionManager.getGameMode().getName().equals("survival"));
    }
    @Override String detail(MinecraftClient c){
        return "local="+Body.read(c.player,!c.player.isCreative())+" tiles="+tiles.acknowledged()+
                " use="+blocks.evidence(c).get("ranged_use");
    }
    private boolean select(MinecraftClient c,Body s,int slot){
        if(s.slot()==slot&&c.player.getInventory().selectedSlot==slot)return true;
        if(expectedSlot!=slot){key(c,'1'+slot);expectedSlot=slot;}
        return false;
    }
    private void down(MinecraftClient c){
        aim(c,c.player.getEyePos().add(heading),false);
        blocks.event(c,event(7,1));
    }
    private void up(MinecraftClient c){blocks.event(c,event(8,1));}
    @Override void advance(MinecraftClient c,Body s){
        var local=Body.read(c.player,!c.player.isCreative());
        if(c.currentScreen!=null||movement.terrainTransition()||!tiles.complete())return;
        if(!stage.equals("start")&&(!s.survival()||!local.survival()||s.tridents()!=1||local.tridents()!=1))
            throw new IllegalStateException("Riptide weapon or Survival ownership changed");
        var at=s.position();
        if(!movement.surface().containsFeet(at.x,at.z,.3)||!movement.surface().containsFeet(local.position().x,local.position().z,.3))
            throw new IllegalStateException("Launch crossed uncovered terrain");
        switch(stage){
            case "start" -> {
                if(issued<COMMANDS.size()){command(c,COMMANDS.get(issued++));return;}
                if(contact!=null&&issued==COMMANDS.size()){
                    command(c,"item replace entity @s hotbar.3 with minecraft:iron_sword");issued++;return;
                }
                if(!s.survival()||s.wear()!=0||local.wear()!=0||s.full()!=2||!GameplayProjectiles.readyForDraw(c))return;
                if(s.wet()||local.wet())throw new IllegalStateException("Expected a dry start");
                next("dry");
            }
            case "dry" -> {
                if(elapsed()<4||!select(c,s,0))return;
                down(c);up(c);
                if(!blocks.evidence(c).getAsJsonObject("ranged_use").get("last_result").getAsString().equals("trident_riptide_dry"))
                    throw new IllegalStateException("Dry Riptide handling differs");
                next("pour");
            }
            case "pour" -> {
                if(elapsed()<4||!s.grounded()||!local.grounded()||s.wear()!=launches||local.wear()!=launches||
                   s.using()||s.spinning()||!select(c,s,1+launches))return;
                var floor=new Vec3d(Math.floor(at.x)+.5,64,Math.floor(at.z)+.5);
                use(c,floor,true);next("pool");
            }
            case "pool" -> {
                if(!s.wet()||!local.wet()||s.empty()!=1+launches||!select(c,s,0))return;
                heading=launches==0?new Vec3d(1,contact==null?.18:.01,0).normalize():new Vec3d(0,.045,-1).normalize();
                next("wet");
            }
            case "wet" -> {
                if(elapsed()<5||!s.wet()||!local.wet()||s.wear()!=launches||!image(launches==0?"pool":"edge"))return;
                down(c);next(launches==0?"short":"charge");
            }
            case "short" -> {
                if(!s.using()||s.useTicks()<3)return;
                if(s.useTicks()>=9)throw new IllegalStateException("Missed short charge");
                checks.addProperty("short_ticks",s.useTicks());up(c);next("rest");
            }
            case "rest" -> {
                if(s.using()||local.using()||elapsed()<4)return;
                if(s.wear()!=0||s.spinning()||!s.wet())throw new IllegalStateException("Short use launched or consumed durability");
                if(contact!=null){
                    if(!blocks.itemKeyReady(c))return;
                    GameplaySession.itemAction(c,'F');next("swap");return;
                }
                down(c);next("charge");
            }
            case "swap" -> {
                if(!s.offhand()||!local.offhand()||!select(c,s,3)||!s.swordIntact()||!local.swordIntact()||elapsed()<5)return;
                if(s.wear()!=0||local.wear()!=0||!s.wet()||!local.wet())throw new IllegalStateException("Riptide swap changed wear or wetness");
                down(c);next("charge");
            }
            case "charge" -> {
                if(!s.using()||s.useTicks()<13)return;
                if(!s.wet()||!local.wet())throw new IllegalStateException("Left water before release");
                if(contact!=null&&(!s.usingOffhand()||!local.usingOffhand()||!s.swordIntact()||!local.swordIntact()))
                    throw new IllegalStateException("Riptide charge must use the offhand beside the original sword");
                start=at;highest=farthest=0;spinSeen=clientSpin=false;
                up(c);next("fly");
            }
            case "fly" -> {
                highest=Math.max(highest,at.y-start.y);
                farthest=Math.max(farthest,at.subtract(start).horizontalLength());
                spinSeen|=s.spinning();clientSpin|=local.spinning();
                // TridentItem.postDamageEntity also spends one durability on contact.
                int expectedWear=launches+(contact==null?1:2);
                if(!spinSeen||!clientSpin||elapsed()<24||s.spinning()||local.spinning()||!s.grounded()||!local.grounded()||
                        s.wear()!=expectedWear||local.wear()!=s.wear()||at.distanceTo(local.position())>.1)return;
                String key=launches==0?"boost":"edge";
                checks.addProperty(key+"_rise",highest);checks.addProperty(key+"_distance",farthest);
                checks.addProperty(key+"_damage",s.wear());checks.addProperty(key+"_land_z",at.z);
                if(contact!=null){
                    if(!s.offhand()||!local.offhand()||!s.swordIntact()||!local.swordIntact())
                        throw new IllegalStateException("Riptide contact changed the passive sword or trident hand");
                    checks.addProperty("offhand_contact",true);checks.addProperty("sword_intact",true);
                    if(contact.hit()==null||farthest<3)throw new IllegalStateException("Expected a real Riptide hit at distance "+farthest);
                    checks.add("contact",contact.hit().deepCopy());checks.addProperty("tiles",tiles.acknowledged());
                    pass(c);return;
                }
                if(launches++==0){
                    if(farthest<8||at.x<8)throw new IllegalStateException("Launch failed to cross the original patch");
                    next("pour");
                }else{
                    if(farthest<1||at.z<=-3.701)throw new IllegalStateException("Frontier displacement differs");
                    checks.addProperty("tiles",tiles.acknowledged());
                    pass(c);
                }
            }
            default -> throw new IllegalStateException("Unknown Riptide stage");
        }
    }
}

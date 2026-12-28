package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import java.util.List;
import java.util.Set;

/** Real tosses, including a refusal outside the captured surface. The
 * fixture supplies camera angles and normal input, never a landing. */
final class GameplayPearlFixture extends GameplayScenarioFixture<GameplayPearlFixture.State> {
    private static final List<String> SUPPLY=List.of("gamemode survival","gamerule naturalRegeneration false",
            "gamerule doMobSpawning false",
            "item replace entity @s hotbar.0 with minecraft:stone",
            "item replace entity @s hotbar.1 with minecraft:ender_pearl 5");
    private static final BlockPos STONE=new BlockPos(2,64,1);
    private static final Vec3d START=new Vec3d(0,64,0);
    private static final Vec3d FLOOR=new Vec3d(1,-.55,0).normalize();
    private static final Vec3d HIGH=new Vec3d(-.2,3,-1).normalize();
    private static final Vec3d TOP=new Vec3d(2.5,-.48,1.5).normalize();
    private final boolean reopen;
    private final GameplayThrowPeer peer;
    private int supplied;
    private boolean sawCooling;
    record Body(Vec3d at,int left,int selected,float health,boolean grounded,boolean cooling,Vec3d look){
        static Body read(PlayerEntity p){
            var inv=p.getInventory();
            return new Body(p.getPos(),inv.count(Items.ENDER_PEARL),inv.selectedSlot,p.getHealth(),p.isOnGround(),
                    p.getItemCooldownManager().isCoolingDown(Items.ENDER_PEARL),p.getRotationVector());
        }
    }
    record State(Body body,int used,int inFlight,boolean survival){}
    GameplayPearlFixture(Setup setup){
        super(setup);reopen=setup.mode().endsWith("-reopen");
        heading=reopen?new Vec3d(-1,-.6,0).normalize():FLOOR;
        peer=new GameplayThrowPeer(setup,reopen);
    }
    @Override void publishServices(long sequence)throws Exception{peer.step(sequence);}
    @Override boolean expectsRespawn(){return reopen&&stage.equals("respawned");}
    @Override State read(ServerPlayerEntity p){
        var entities=p.getWorld().getEntitiesByClass(EnderPearlEntity.class,p.getBoundingBox().expand(70),e->e.getOwner()==p);
        return new State(Body.read(p),p.getStatHandler().getStat(Stats.USED,Items.ENDER_PEARL),entities.size(),
                p.interactionManager.getGameMode()==GameMode.SURVIVAL);
    }
    @Override String detail(MinecraftClient c){
        return "local="+Body.read(c.player)+" pending="+movement.travelPending()+
                " arrived="+movement.completedPearls()+" rejected="+movement.deniedPearls()+" used="+blocks.evidence(c).get("pearl_uses");
    }
    @Override Vec3d look(MinecraftClient c){
        if(stage.equals("outside"))return HIGH;
        return Vec3d.ofCenter(STONE).subtract(c.player.getEyePos());
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        if(!name.equals("flight"))return true;
        return meta.get("projectile_render_count").getAsInt()==1&&
                meta.getAsJsonArray("projectiles").get(0).getAsJsonObject().get("type").getAsString().equals("minecraft:ender_pearl");
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        if(!name.equals("flight"))return;
        var bytes=frame.layersBottomUp();
        var depth=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int plane=HudPixels.byteSize(frame.width(),frame.height()),visible=0;
        for(int i=0;i<plane;i+=4){
            float z=depth.getFloat(2*plane+i);
            if(!Float.isFinite(z)||z<0||z>1)throw new IllegalStateException("Invalid pearl depth");
            if((bytes[plane+i+3]&255)>8&&z>0&&z<1)visible++;
        }
        image.addProperty("world_depth_pixels",visible);
    }
    private void mark(State s){
        var j=new JsonObject();var b=s.body;var p=b.at;
        j.addProperty("x",p.x);j.addProperty("y",p.y);j.addProperty("z",p.z);j.addProperty("health",b.health);
        j.addProperty("pearls",b.left);j.addProperty("used",s.used);j.addProperty("in_flight",s.inFlight);
        j.addProperty("arrivals",movement.completedPearls());j.addProperty("denied",movement.deniedPearls());
        checks.add(stage,j);
    }
    private boolean aimReady(Body b,Body local){
        return !b.cooling&&!local.cooling&&b.look.dotProduct(heading)>.999&&local.look.dotProduct(heading)>.999;
    }
    private void toss(MinecraftClient c){
        aim(c,c.player.getEyePos().add(heading.multiply(3)),false);
        blocks.event(c,event(7,1));blocks.event(c,event(8,1));
    }
    private static boolean onTop(Vec3d p){return Math.abs(p.y-65)<.01&&p.x>=2&&p.x<3&&p.z>=1&&p.z<2;}
    @Override void advance(MinecraftClient c,State s){
        if(!reopen&&supplied<SUPPLY.size()){command(c,SUPPLY.get(supplied++));return;}
        var b=s.body;var local=Body.read(c.player);
        if(stage.equals("died")){
            if(b.health>0||c.player.isAlive()||!movement.deathPending()||!clickRespawn(c))return;
            mark(s);next("respawned");return;
        }
        if(b.cooling&&local.cooling)sawCooling=true;
        if(s.inFlight>1)throw new IllegalStateException("Duplicate throw");
        if(c.currentScreen!=null||!s.survival||movement.travelPending()||!b.grounded||!local.grounded||
                b.left!=local.left||b.health!=local.health||b.selected!=local.selected||
                !b.at.isInRange(local.at,.01)||elapsed()<3)return;
        if(stage.equals("start")&&!reopen){
            if(b.left!=5||b.selected!=0||!b.at.isInRange(START,.01)||b.health!=20)return;
            use(c,Vec3d.ofBottomCenter(STONE),true);next("placed");return;
        }
        if(!blocks.ownedBlocks().equals(Set.of(STONE))||!c.world.getBlockState(STONE).isOf(Blocks.STONE))return;
        if(reopen){
            switch(stage){
                case "start"->{
                    if(!onTop(b.at)||b.left!=2||b.health!=10||s.inFlight!=0||elapsed()<65||!image("saved"))return;
                    mark(s);key(c,'2');next("wall");
                }
                case "wall"->{
                    if(b.selected!=1||!aimReady(b,local)||!blocks.itemKeyReady(c))return;
                    toss(c);next("near");
                }
                case "near"->{
                    // The scripted wall intersects the second segment. The
                    // original pre-contact position is on this side of it.
                    if(b.health!=5||b.left!=1||b.at.x<.9||b.at.x>1.6||Math.abs(b.at.y-64)>.01||
                            movement.completedPearls()!=1||!aimReady(b,local)||!blocks.itemKeyReady(c)||!image("near"))return;
                    mark(s);toss(c);next("died");
                }
                case "respawned"->{
                    if(b.health!=20||b.left!=0||s.inFlight!=0||movement.respawnPending()||movement.deathPending()||
                            elapsed()<12||!image("respawned"))return;
                    mark(s);pass(c);
                }
                default->throw new IllegalStateException(stage);
            }
            return;
        }
        switch(stage){
            case "placed"->{if(image("placed")){key(c,'2');next("ready");}}
            case "ready"->{
                // ServerPlayerEntity.damage checks the first 60 login
                // ticks before applying fall damage. Wait out that rule.
                if(elapsed()<65||b.selected!=1||!aimReady(b,local)||!blocks.itemKeyReady(c))return;
                mark(s);toss(c);toss(c);next("landed");
            }
            case "landed"->{
                if(s.used!=1||b.left!=4||b.health!=15||s.inFlight!=0||!sawCooling||
                        movement.completedPearls()!=1||movement.deniedPearls()!=0||elapsed()<9||
                        Math.abs(b.at.y-64)>.01||b.at.x<2||b.at.x>3.5||Math.abs(b.at.z)>.25||!image("landed"))return;
                mark(s);command(c,"minecome back");heading=HIGH;next("back");
            }
            case "back"->{
                if(movement.completedTravels()!=1||!b.at.isInRange(START,.01)||!aimReady(b,local)||!blocks.itemKeyReady(c))return;
                mark(s);toss(c);next("outside");
            }
            case "outside"->{
                if(!b.at.isInRange(START,.01)||b.health!=15)throw new IllegalStateException("Unexpected movement or damage during boundary check "+s);
                if(!image("flight")||s.inFlight!=0||s.used!=2||b.left!=3||movement.deniedPearls()!=1)return;
                mark(s);heading=TOP;next("aim");
            }
            case "aim"->{
                if(!aimReady(b,local)||!blocks.itemKeyReady(c))return;
                toss(c);next("top");
            }
            case "top"->{
                if(!onTop(b.at)||b.left!=2||b.health!=10||s.used!=3||s.inFlight!=0||
                        movement.completedPearls()!=2||movement.deniedPearls()!=1||elapsed()<15||!image("top"))return;
                mark(s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}

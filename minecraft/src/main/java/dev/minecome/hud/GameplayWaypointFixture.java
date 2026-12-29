package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.Set;

/** Save three positions through chat, change the build over one and restart.
 * Never write a position or NBT directly. Check both ends of each trip. */
final class GameplayWaypointFixture extends GameplayScenarioFixture<GameplayWaypointFixture.State> {
    private static final Identifier BOOK=Identifier.of("minecome","waypoints");
    private static final Vec3d HOME=new Vec3d(0,64,0),MILL=new Vec3d(-1.5,64.1175,1.5),QUARRY=new Vec3d(2.5,64,.5);
    private static final BlockPos WALL=BlockPos.ofFloored(QUARRY),ANCHOR=WALL.east();
    private static final Set<String> ALL=Set.of("home","quarry","mill");
    private final boolean reopen;
    private String previous;
    record State(Vec3d feet,Set<String> names,boolean anchor,boolean blocked,boolean grounded){}

    GameplayWaypointFixture(Setup setup){super(setup);reopen=setup.mode().endsWith("-reopen");}
    @Override void begin(MinecraftClient c){
        if(reopen)next("reloaded");
    }
    @Override State read(ServerPlayerEntity p){
        var root=p.getServer().getDataCommandStorage().get(BOOK);
        if(!root.isEmpty()&&(!root.getUuid("world").equals(setup.save().id())||!root.getUuid("player").equals(p.getUuid())))
            throw new IllegalStateException("Waypoint ownership mismatch");
        var world=p.getServerWorld();
        return new State(p.getPos(),Set.copyOf(root.getCompound("places").getKeys()),
                world.getBlockState(ANCHOR).isOf(Blocks.STONE),world.getBlockState(WALL).isOf(Blocks.STONE),p.isOnGround());
    }
    @Override String detail(MinecraftClient c){
        return "previous="+previous+" pending="+movement.travelPending()+" done="+movement.completedTravels()+
                " refused="+movement.deniedTravels()+" guide="+movement.waypointHint(c)+" local="+c.player.getPos();
    }
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofCenter(ANCHOR).subtract(c.player.getEyePos());}
    private boolean here(State s,Vec3d pos,int trips,int refusals){
        return s.feet.isInRange(pos,.002)&&movement.completedTravels()==trips&&movement.deniedTravels()==refusals;
    }
    private void record(MinecraftClient c,State s){
        var j=new JsonObject();var guide=movement.waypointHint(c);
        j.addProperty("tick",tick);j.addProperty("places",s.names.size());j.addProperty("obstructed",s.blocked);
        j.addProperty("x",s.feet.x);j.addProperty("y",s.feet.y);j.addProperty("z",s.feet.z);
        j.addProperty("trips",movement.completedTravels());j.addProperty("refused",movement.deniedTravels());
        j.addProperty("guide",guide==null?"":guide);checks.add(stage,j);previous=stage;
    }
    private void send(MinecraftClient c,State s,String text,String after){
        record(c,s);command(c,"minecome "+text);next(after);
    }
    @Override void advance(MinecraftClient c,State s){
        if(elapsed()<6||movement.travelPending()||!s.grounded||!c.player.isOnGround()||
                !s.feet.isInRange(c.player.getPos(),.002)||!c.player.isCreative())return;
        if(s.anchor!=c.world.getBlockState(ANCHOR).isOf(Blocks.STONE)||
                s.blocked!=c.world.getBlockState(WALL).isOf(Blocks.STONE))return;
        if(stage.equals("inventory")){
            if(HudVanillaUiAdapter.inventory(c.currentScreen)&&image(stage)){
                record(c,s);key(c,'E');next("resume");
            }
            return;
        }
        if(c.currentScreen!=null||!blocks.itemKeyReady(c))return;
        String guide=movement.waypointHint(c);
        switch(stage){
            case "start"->{
                if(!here(s,HOME,0,0)||!s.names.isEmpty()||!blocks.ownedBlocks().isEmpty())
                    throw new IllegalStateException("Waypoint fixture needs a new save");
                command(c,"item replace entity @s hotbar.0 with minecraft:stone");next("equip");
            }
            case "equip"->{
                if(!c.player.getMainHandStack().isOf(Items.STONE))return;
                use(c,Vec3d.ofBottomCenter(ANCHOR),true);next("build");
            }
            case "build"->{if(s.anchor)send(c,s,"mark Home","start_saved");}
            case "start_saved"->{if(s.names.equals(Set.of("home")))send(c,s,"ground 2 0","east");}
            case "east"->{if(here(s,QUARRY,1,0))send(c,s,"mark quarry","quarry");}
            case "quarry"->{if(s.names.size()==2)send(c,s,"mark HOME","duplicate");}
            case "duplicate"->{if(s.names.size()==2&&here(s,QUARRY,1,0))send(c,s,"track home","tracking");}
            case "tracking"->{
                if(guide==null||!guide.startsWith("home ")||!image(stage))return;
                record(c,s);key(c,'E');next("inventory");
            }
            case "resume"->{if(guide!=null&&guide.startsWith("home "))send(c,s,"visit HoMe","arrived");}
            case "arrived"->{
                if(here(s,HOME,2,0)&&guide!=null&&guide.endsWith("Here")&&image(stage))send(c,s,"untrack","cleared");
            }
            case "cleared"->{
                if(guide!=null||!image(stage))return;
                record(c,s);use(c,QUARRY,true);next("blocked");
            }
            case "blocked"->{if(s.blocked&&blocks.ownedCount()==2)send(c,s,"ground -2 1","slope");}
            case "slope"->{if(here(s,MILL,3,0))send(c,s,"mark mill","persist");}
            case "persist"->{if(s.names.equals(ALL))send(c,s,"track quarry","saved");}
            case "saved"->{
                if(guide==null||!guide.startsWith("quarry ")||!image(stage))return;
                record(c,s);pass(c);
            }
            case "reloaded"->{
                if(!movement.evidence(c).get("resume_position_restored").getAsBoolean()||!here(s,MILL,0,0)||
                        !s.names.equals(ALL)||!s.anchor||!s.blocked||guide!=null||!image(stage))return;
                send(c,s,"marks","list");
            }
            case "list"->send(c,s,"track home","tracked");
            case "tracked"->{if(guide!=null&&guide.startsWith("home "))send(c,s,"visit home","flat");}
            case "flat"->{if(here(s,HOME,1,0))send(c,s,"visit quarry","denied");}
            case "denied"->{
                if(!s.feet.isInRange(HOME,.002))throw new IllegalStateException("Blocked visit displaced the player");
                if(here(s,HOME,1,1)&&s.blocked&&guide!=null&&guide.endsWith("Here")&&image(stage))send(c,s,"back","returned");
            }
            case "returned"->{if(here(s,MILL,2,1))send(c,s,"unmark home","removed");}
            case "removed"->{
                if(guide==null&&s.names.equals(Set.of("quarry","mill")))send(c,s,"visit home","missing");
            }
            case "missing"->{if(here(s,MILL,2,1))send(c,s,"ground 0 0","near");}
            case "near"->{
                if(!here(s,new Vec3d(.5,64,.5),3,1)||!s.blocked)return;
                aim(c,Vec3d.ofCenter(WALL),false);blocks.event(c,event(7,0));blocks.event(c,event(8,0));next("mined");
            }
            case "mined"->{if(!s.blocked&&s.anchor&&blocks.ownedCount()==1)send(c,s,"visit quarry","open");}
            case "open"->{if(here(s,QUARRY,4,1))send(c,s,"visit mill","final");}
            case "final"->{
                if(!here(s,MILL,5,1)||guide!=null||s.blocked||!s.anchor||!image(stage))return;
                record(c,s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        // Restrict the guide colour test to the central upper HUD, away
        // from chat, toasts, the crosshair and the separate world layer.
        var data=frame.layersBottomUp();int w=frame.width(),h=frame.height(),teal=0;
        for(int y=h/16;y<h*16/100;y++)for(int x=w/4;x<3*w/4;x++){
            int i=((h-1-y)*w+x)*4;
            if(Math.abs((data[i]&255)-141)<=3&&Math.abs((data[i+1]&255)-238)<=3&&
                    Math.abs((data[i+2]&255)-228)<=3&&(data[i+3]&255)>245)teal++;
        }
        image.addProperty("guide_pixels",teal);
    }
}

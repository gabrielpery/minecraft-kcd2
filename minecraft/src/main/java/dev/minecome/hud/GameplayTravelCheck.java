package dev.minecome.hud;

import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import dev.minecome.gameplay.GameplayAimReader;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.terrain.GameplayMovement;
import dev.minecome.terrain.GameplayTerrain;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Vec3d;

/** Disposable connected-world check. Only the in-game input adapters receive
 * these edges. No desktop capture. Requires a fresh native camera and an
 * isolated, hidden Minecraft instance with a live integrated server. */
final class GameplayTravelCheck {
    private final int metres;
    private final Path directory;
    private final String run;
    private final long created=System.nanoTime();
    private long sequence,started;
    private int stage,ticks,forward,stalled;
    private boolean sprint,jump;
    private double down,up,walk,maximum,maxAltitude,maxDescent;
    private int groundedTicks;
    private boolean requestsRead;
    private GameplayCircuitCheck circuit;
    private boolean checkCommands;
    private final JsonObject commandTrips=new JsonObject();
    private Vec3d groundTrip,returnTrip;
    private long commandAt,lastViewTime;
    private int commandEpoch,freshViews;
    private double worstViewError;

    private void sendTrip(MinecraftClient c,HudVanillaUiAdapter ui,GameplayMovement movement,String text)throws IOException{
        movement.suspend(c);
        ui.apply(c,edge(1,0xbf));ui.apply(c,edge(2,0xbf));
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IOException("No command field on landing");
        text.codePoints().forEach(cp->ui.apply(c,edge(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IOException("Travel command field differs");
        ui.apply(c,edge(10,13));ui.apply(c,edge(11,13));
        if(c.currentScreen!=null)throw new IOException("Travel command did not submit");
        commandAt=System.nanoTime();commandEpoch++;lastViewTime=0;freshViews=0;worstViewError=0;
    }
    private boolean commandRoundTrip(MinecraftClient c,HudVanillaUiAdapter ui,GameplayMovement movement,
            GameplayAimReader.RenderSample sample,long now)throws IOException{
        if(commandEpoch==0){
            if(groundTrip==null||!c.player.isOnGround())throw new IOException("Missing route column or departure ground");
            returnTrip=c.player.getPos();
            sendTrip(c,ui,movement,"minecome ground "+(int)Math.floor(groundTrip.x)+" "+(int)Math.floor(groundTrip.z));
            return false;
        }
        long elapsed=(now-commandAt)/1_000_000;
        if(elapsed>7000||movement.deniedTravels()!=0||movement.completedTravels()>commandEpoch)
            throw new IOException("Travel did not reach the native camera, leg "+commandEpoch+" at "+c.player.getPos());
        if(movement.travelPending()||movement.completedTravels()!=commandEpoch||!c.player.isOnGround()||
                sample==null||!sample.fresh()||sample.perspective()!=0||sample.aim().observedAtNanos()<commandAt||
                sample.aim().capturedUtcMs()<=lastViewTime)return false;
        Vec3d feet=c.player.getPos(),expected=commandEpoch==1?groundTrip:returnTrip;
        if(!feet.isInRange(expected,.02))throw new IOException("Travel landing differs from captured column");
        var camera=sample.view().origin();
        double error=camera.subtract(feet).horizontalLength();
        lastViewTime=sample.aim().capturedUtcMs();
        if(!Double.isFinite(error)||error>.20){freshViews=0;worstViewError=0;return false;}
        worstViewError=Math.max(worstViewError,error);
        if(++freshViews<3)return false;
        var j=new JsonObject();j.addProperty("epoch",commandEpoch);
        j.addProperty("x",feet.x);j.addProperty("y",feet.y);j.addProperty("z",feet.z);
        j.addProperty("camera_error_m",worstViewError);j.addProperty("elapsed_ms",elapsed);j.addProperty("samples",freshViews);
        commandTrips.add(commandEpoch==1?"outbound":"inbound",j);
        if(commandEpoch==2)return true;
        sendTrip(c,ui,movement,"minecome back");
        return false;
    }

    private Vec3d origin,last,inventoryPosition;
    private int pulseCount=12;
    private boolean measureStride,longWalk;
    private final JsonArray pulseTimes=new JsonArray();
    private long pulseDue,pressedAt,pressedUtc,clientAt,readbackAt,readbackSeen,requestedUtc,receivedUtc;
    private int pulseTick,pulseDirection;
    private double restX,restCameraX;
    private static final int SPACE=32,SPRINT=17;

    GameplayTravelCheck(Path directory,String run,int metres){
        if(metres<72||metres>1024)throw new IllegalArgumentException("Travel distance outside test range");
        this.directory=directory;this.run=run;this.metres=metres;
    }
    private boolean requested(String name)throws IOException{
        var file=directory.resolve(name);
        if(!Files.exists(file,java.nio.file.LinkOption.NOFOLLOW_LINKS))return false;
        if(!Files.isRegularFile(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)||
                Files.size(file)!=32||!Files.readString(file).equals(run))
            throw new IOException("Travel request identity differs: "+name);
        return true;
    }
    private HudInputProtocol.Event edge(int kind,int key){
        return new HudInputProtocol.Event(++sequence,System.currentTimeMillis(),kind,key,0,0,0);
    }
    private void move(MinecraftClient c,GameplayMovement movement,int key,boolean fast,boolean rise){
        long now=System.nanoTime();
        if(forward!=key){
            if(forward!=0)movement.event(c,edge(2,forward),now);
            if(key!=0)movement.event(c,edge(1,key),now);
            forward=key;
        }
        if(sprint!=fast){movement.event(c,edge(fast?1:2,SPRINT),now);sprint=fast;}
        if(jump!=rise){movement.event(c,edge(rise?1:2,SPACE),now);jump=rise;}
    }
    private void inventory(MinecraftClient c,HudVanillaUiAdapter ui,GameplayMovement movement){
        movement.suspend(c);
        ui.apply(c,edge(1,'E'));ui.apply(c,edge(2,'E'));
    }
    private void wheel(MinecraftClient c,HudVanillaUiAdapter ui,int amount,int slot){
        var event=new HudInputProtocol.Event(++sequence,System.currentTimeMillis(),6,1,0,0,amount);
        HudInputProtocol.validateEvent(event,System.currentTimeMillis(),true,true,true,true);
        ui.apply(c,event);
        if(c.player.getInventory().selectedSlot!=slot)throw new IllegalStateException("Travel hotbar selection differs");
    }
    private void next(){stage++;ticks=0;stalled=0;}
    /** Preserve completed timings on interrupted courses without recording a passing fixture. */
    JsonObject interrupted(){
        var report=new JsonObject();
        report.addProperty("stage",stage);
        report.addProperty("requested_starts",pulseCount);
        report.add("walking_response",pulseTimes.deepCopy());
        return report;
    }
    /** Time from an injected guest edge to a changed Minecraft position and
     * then to receipt of a moved KCD camera. This includes the return path,
     * but neither the physical input device nor final monitor presentation. */
    void frame(MinecraftClient c,GameplayMovement movement,GameplayAimReader.RenderSample sample,boolean ready){
        if(stage!=0||pulseDue==0||!ready||sample==null||!sample.fresh()||sample.perspective()!=0||c.currentScreen!=null)return;
        long now=System.nanoTime();
        if(pressedAt==0){
            if(now<pulseDue||!c.player.isOnGround())return;
            pulseDirection=(pulseTimes.size()&1)==0?1:-1;
            restX=c.player.getX();restCameraX=sample.view().origin().x;
            pressedAt=now;pressedUtc=System.currentTimeMillis();pulseTick=ticks;
            move(c,movement,pulseDirection>0?'W':'S',false,false);
            return;
        }
        if(clientAt==0&&(c.player.getX()-restX)*pulseDirection>.005)clientAt=now;
        if(clientAt!=0&&readbackAt==0&&(sample.view().origin().x-restCameraX)*pulseDirection>.012){
            readbackAt=now;
            // These measurements have distinct clocks. The source UTC is
            // the request time. Observation and frame use this JVM's clock.
            readbackSeen=sample.aim().observedAtNanos();
            requestedUtc=sample.aim().capturedUtcMs();
            receivedUtc=System.currentTimeMillis();
        }
    }
    private boolean pulses(MinecraftClient c,GameplayMovement movement,long now)throws IOException{
        if(pressedAt!=0){
            if(ticks-pulseTick>=3)move(c,movement,0,false,false);
            if(ticks-pulseTick<16)return false;
            if(clientAt==0||readbackAt==0)throw new IOException("Missing walking response, pulse "+pulseTimes.size()+
                " client="+(clientAt>0)+" KCD="+(readbackAt>0));
            var sample=new JsonObject();
            sample.addProperty("press_utc_ms",pressedUtc);
            sample.addProperty("guest_us",(clientAt-pressedAt)/1000);
            sample.addProperty("camera_return_us",(readbackAt-pressedAt)/1000);
            sample.addProperty("aim_received_us",(readbackSeen-pressedAt)/1000);
            sample.addProperty("aim_wait_for_frame_us",(readbackAt-readbackSeen)/1000);
            sample.addProperty("sample_request_utc_ms",requestedUtc);
            sample.addProperty("sample_age_ms",receivedUtc-requestedUtc);
            pulseTimes.add(sample);
            pulseDue=pressedAt=clientAt=readbackAt=0;
        }
        if(pulseTimes.size()==pulseCount)return true;
        // Vary the phase against the 20 Hz client input sampler.
        if(pulseDue==0)pulseDue=now+(pulseTimes.size()%3)*15_000_000L;
        return false;
    }
    JsonObject tick(MinecraftClient c,HudVanillaUiAdapter ui,GameplayMovement movement,GameplayBlocks blocks,
                    GameplayAimReader.RenderSample sample,boolean armed)throws IOException{
        long now=System.nanoTime();
        // The 1 km test traverses 2 km including the return leg. Budget that
        // extra flight time separately from all camera and movement timeouts.
        long allowance=195_000_000_000L+Math.max(0,metres-700)*150_000_000L;
        if(now-created>allowance||ticks>2700)
            throw new IOException("Travel deadline at stage "+stage+" distance "+maximum);
        if(started==0){
            if(!armed||!movement.ready()||!c.player.isOnGround())return null;
            if(!c.player.isCreative()||!(movement.surface() instanceof GameplayTerrain))throw new IOException("Creative Explore world required");
            origin=last=c.player.getPos();started=now;
            Files.writeString(directory.resolve("travel.ready"),run,StandardOpenOption.CREATE_NEW);
        }
        if(!armed||!movement.ready()||!c.isOnThread()||!c.isIntegratedServerRunning())
            throw new IOException("Travel lost world, movement or input authority");
        if(stage!=3&&c.currentScreen!=null)throw new IOException("Travel interrupted by a screen");
        var pos=c.player.getPos();
        double distance=pos.subtract(origin).horizontalLength();
        maximum=Math.max(maximum,distance);maxAltitude=Math.max(maxAltitude,pos.y-origin.y);
        // Ascent is purely vertical. Fail promptly if a held Space was lost
        // after takeoff instead of idling through the entire route deadline.
        if(stage==4){
            if(pos.y-last.y<.001)stalled++;else stalled=0;
        }else if(pos.subtract(last).horizontalLength()<.001)stalled++;else stalled=0;
        if(stage==8)maxDescent=Math.max(maxDescent,last.y-pos.y);
        last=pos;ticks++;
        if(circuit!=null&&stage!=0)circuit.observe(c,blocks);
        switch(stage){
            case 0 -> {
                down=Math.max(down,c.player.getPitch());up=Math.max(up,-c.player.getPitch());
                if(ticks>700+(pulseCount-12)*20)throw new IOException("Travel setup timed out: "+down+" / "+up);
                if(down<89||up<89)return null;
                if(!requestsRead){
                    requestsRead=true;
                    if(requested("travel-circuit.request"))circuit=new GameplayCircuitCheck(directory,run);
                    if(requested("travel-timing.request"))pulseCount=48;
                    measureStride=requested("travel-stride.request");
                    longWalk=requested("travel-long-walk.request");
                    if(longWalk&&!measureStride)throw new IOException("Long walk needs frame sampling");
                    checkCommands=requested("travel-command.request");
                    if(checkCommands&&circuit!=null)throw new IOException("Choose a single building or command travel check");
                }
                if(circuit!=null&&!circuit.tick(c,ui,movement,blocks,sample))return null;
                if(Math.abs(c.player.getPitch())>2||Math.abs(c.player.getYaw()+90)>48)return null;
                if(pulseDue==0&&pulseTimes.isEmpty()&&!Files.isRegularFile(directory.resolve("travel-view.json")))return null;
                if(!pulses(c,movement,now))return null;
                ui.apply(c,edge(1,'1'));ui.apply(c,edge(2,'1'));
                wheel(c,ui,1,8);wheel(c,ui,-1,0);
                move(c,movement,'W',false,false);next();
            }
            case 1 -> {
                double goal=longWalk?32:measureStride?10:2.3;
                int limit=longWalk?220:measureStride?64:22;
                if(distance>goal||ticks>=limit){move(c,movement,0,false,false);next();}
            }
            case 2 -> {
                if(ticks<10||!c.player.isOnGround())return null;
                walk=distance;if(walk<(longWalk?32:1.65))throw new IOException("Ground stride too short: "+walk);
                inventoryPosition=pos;inventory(c,ui,movement);next();
            }
            case 3 -> {
                if(c.currentScreen==null||pos.distanceTo(inventoryPosition)>.025)throw new IOException("Inventory did not hold position");
                if(ticks==3){move(c,movement,'W',false,false);wheel(c,ui,-1,0);}
                if(ticks==7)move(c,movement,0,false,false);
                if(ticks>=12){inventory(c,ui,movement);next();}
            }
            case 4 -> {
                move(c,movement,0,false,ticks==3||ticks>=6);
                if(ticks>18&&!c.player.getAbilities().flying)throw new IOException("Double jump did not start flight");
                if(stalled>40)throw new IOException("Creative ascent stopped at "+pos+" after "+ticks+" ticks");
                if(pos.y-origin.y>76){move(c,movement,0,false,false);next();}
            }
            case 5,6 -> {
                if(!c.player.getAbilities().flying)throw new IOException("Unexpected landing after "+maximum);
                if(stalled>100)throw new IOException("Verified terrain stopped advancing at "+pos+" route "+stage);
                if(checkCommands&&stage==5&&groundTrip==null&&distance>=32){
                    double x=Math.floor(origin.x+(pos.x-origin.x)*32/distance)+.5;
                    double z=Math.floor(origin.z+(pos.z-origin.z)*32/distance)+.5;
                    if(!movement.committedSurface().containsFeet(x,z,.31))throw new IOException("Outbound column was not captured");
                    double y=movement.committedSurface().groundForFeet(x,z,.3);
                    if(!Double.isFinite(y))throw new IOException("Non-finite outbound column");
                    groundTrip=new Vec3d(x,y,z);
                }
                // Let vanilla coast after the release before reversing direction.
                if(stage==5&&distance>=metres||stage==6&&pos.x-origin.x<=9){
                    move(c,movement,0,false,false);next();
                }else if(ticks>=12)move(c,movement,stage==5?'W':'S',stage==5,false);
            }
            case 8 -> {
                // Second double jump disables Creative flight. Do not write
                // coordinates or velocities, even during the high-speed fall.
                move(c,movement,0,false,ticks==2||ticks==5);
                if(ticks>15&&c.player.getAbilities().flying)throw new IOException("Flight did not disengage");
                if(!c.player.getAbilities().flying&&c.player.isOnGround())groundedTicks++;
                else groundedTicks=0;
                if(ticks>160||groundedTicks>0&&maxDescent<1.7)throw new IOException("No high-speed landing");
                if(groundedTicks>=12)next();
            }
            case 7,9 -> {
                if(stage==7&&ticks<40||movement.terrainTransition())return null;
                if(stage==7){next();return null;}
                if(checkCommands&&!commandRoundTrip(c,ui,movement,sample,now))return null;
                if(distance>18||maximum<metres)throw new IOException("Return position outside route: "+pos);
                var result=new JsonObject();
                result.addProperty("kind","minecome_exploration_check_v1");result.addProperty("run",run);
                result.addProperty("result","passed");result.addProperty("scripted_guest_input",true);
                result.addProperty("down_degrees",down);result.addProperty("up_degrees",up);
                result.addProperty("walk_m",walk);result.addProperty("inventory_held",true);
                if(measureStride)result.addProperty("measured_stride",true);
                if(longWalk)result.addProperty("long_walk",true);
                result.addProperty("flight_excursion_m",maximum);result.addProperty("flight_height_m",maxAltitude);
                result.addProperty("return_distance_m",distance);result.addProperty("target_m",metres);
                result.addProperty("duration_ms",(now-started)/1_000_000);
                result.addProperty("landing_verified",stage==9&&c.player.isOnGround()&&!c.player.getAbilities().flying);
                result.addProperty("max_descent_step",maxDescent);
                if(circuit!=null)result.add("circuit",circuit.proof(c,blocks));
                if(checkCommands)result.add("command_travel",commandTrips);
                result.add("walking_response",pulseTimes);
                return result;
            }
            default -> throw new IOException("Invalid travel check stage");
        }
        return null;
    }
}

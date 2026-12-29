package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.terrain.GroundPatch;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.*;

/** Real vanilla TNT near the last captured column. No entity, fuse or block edits. */
final class GameplayChainFixture extends GameplayScenarioFixture<GameplayChainFixture.State> {
    private static final int MANUAL=4;
    private static final List<BlockPos> FLOOR=List.of(
            new BlockPos(3,64,-3),new BlockPos(3,64,-2),new BlockPos(3,64,-1),
            new BlockPos(3,64,0),new BlockPos(3,64,1),new BlockPos(3,64,2),
            new BlockPos(2,64,-2),new BlockPos(2,64,-1),new BlockPos(2,64,0),new BlockPos(2,64,1));
    private static final Box AREA=new Box(FLOOR.getFirst()).expand(32);
    private static final String RESISTANCE="attribute @s minecraft:generic.explosion_knockback_resistance base set ";
    private List<BlockPos> cells;
    private long clearAt,clearClock;
    private int misses;
    // Sample both worlds per UUID. In particular, an empty block ledger
    // does not prove a client removed an already primed TNT entity.
    private static final class Fuses {
        private final Map<UUID,Integer> last=new HashMap<>(),since=new HashMap<>();
        int longest;
        void sample(Map<UUID,Integer> observed,int tick){
            observed.forEach((id,fuse)->{
                Integer prior=last.put(id,fuse);
                if(!fuse.equals(prior))since.put(id,tick);
                else longest=Math.max(longest,tick-since.get(id));
            });
        }
        void record(JsonObject data,String prefix){
            var ids=new JsonArray();
            last.keySet().stream().map(UUID::toString).sorted().forEach(ids::add);
            data.add(prefix+"_ids",ids);
            data.addProperty(prefix+"_unchanged_ticks",longest);
        }
    }
    private final Fuses clientFuses=new Fuses(),serverFuses=new Fuses();
    private final int edge;
    private final List<String> supply;

    record Scene(int mask,int slot,boolean equipped,Map<UUID,Integer> fuses){
        static Scene read(PlayerEntity p,boolean resumed,List<BlockPos> cells){
            var w=p.getWorld();int mask=0;
            for(int i=0;i<cells.size();i++){
                var state=w.getBlockState(cells.get(i));
                if(state.isOf(Blocks.TNT))mask|=1<<i;
                else if(!state.isAir())throw new IllegalStateException("Unexpected chain cell at "+cells.get(i));
            }
            var fuses=new HashMap<UUID,Integer>();
            for(var entity:w.getEntitiesByClass(TntEntity.class,AREA,t->!t.isRemoved())){
                if(p instanceof ServerPlayerEntity&&(resumed?entity.getOwner()!=null:entity.getOwner()==null||!p.getUuid().equals(entity.getOwner().getUuid())))
                    throw new IllegalStateException("Chain TNT owner changed");
                fuses.put(entity.getUuid(),entity.getFuse());
            }
            boolean equipped=p.getInventory().getStack(0).isOf(Items.TNT)&&p.getInventory().getStack(1).isOf(Items.FLINT_AND_STEEL);
            return new Scene(mask,p.getInventory().selectedSlot,equipped,Map.copyOf(fuses));
        }
    }
    record State(Scene scene,double resistance){}
    private int sent,built,lit,lastIgnition,peakPaused,peakActive,clearTick=-1;
    private final Set<UUID> observed=new HashSet<>();
    private Set<UUID> manual=Set.of();

    private final boolean resume;
    private GameplayChainHost delayed;
    GameplayChainFixture(Setup setup,int count){
        super(setup);resume=setup.mode().equals("chain-reopen");
        // Build all of the far row before the near one. On slopes a
        // near cube can hide the top of a lower support behind it.
        var layout=new ArrayList<BlockPos>();
        if(connected){
            int layers=count>10?2:1;
            for(int z=count==30?-4:-3;z<=-2;z++)for(int y=0;y<layers;y++)for(int x:new int[]{-3,1,-2,-1,0})
                layout.add(new BlockPos(x,64+y,z));
            if(layout.size()!=count)throw new IllegalArgumentException("Unsupported connected chain size");
        }else{
            layout.addAll(FLOOR);
            if(setup.mode().equals("chain-stack"))for(var pos:FLOOR)layout.add(pos.up());
        }
        cells=List.copyOf(layout);edge=cells.size()-MANUAL;
        supply=List.of("item replace entity @s hotbar.0 with minecraft:tnt "+cells.size(),
                "item replace entity @s hotbar.1 with minecraft:flint_and_steel",RESISTANCE+"1");
    }
    private static Vec3d contact(BlockPos cell){
        var point=Vec3d.ofBottomCenter(cell);
        // Use the same reachable point for the measured terrain and
        // the click. The far diagonal centre can be outside 4.5 m.
        return cell.getZ()==-4?point.add(cell.getX()==-3?.4:0,0,.4):point;
    }
    @Override void begin(MinecraftClient c)throws java.io.IOException{
        if(connected){
            if(!setup.save().newlyCreated()||!c.player.isCreative()||!blocks.ownedBlocks().isEmpty()||
                    !(movement.surface() instanceof dev.minecome.terrain.GameplayTerrain terrain)||
                    !Boolean.getBoolean("minecome.gameplayCombat"))
                throw new IllegalStateException("Live chain needs a new connected Creative Explore world");
            cells=cells.stream().map(pos->{
                var point=contact(pos);
                double x=point.x,z=point.z;
                if(!terrain.containsFeet(x,z,.5))throw new IllegalStateException("TNT column outside captured terrain");
                int base=GameplayBlocks.fullCubeBaseY(terrain,terrain.heightAt(x,z));
                return pos.withY(base+pos.getY()-64);
            }).toList();
            return;
        }
        if(setup.save().newlyCreated()==resume||!c.player.isCreative()||!blocks.ownedBlocks().isEmpty()||
                !(movement.surface() instanceof GroundPatch patch)||!patch.wide()||
                !patch.sourceKind().equals("standalone_fixture")||patch.containsFeet(3.51,.5,.5))
            throw new IllegalStateException("Chain test needs its isolated Creative world and a fixed eight metre patch");
        for(var pos:cells)if(!patch.containsFeet(pos.getX()+.5,pos.getZ()+.5,.5)||
                patch.heightAt(pos.getX()+.5,pos.getZ()+.5)!=64)throw new IllegalStateException("Chain floor differs");
        if(!resume&&Boolean.getBoolean("minecome.gameplayCombat"))
            delayed=new GameplayChainHost(setup.directory(),setup.identity(),setup.save().id().toString(),patch);
    }
    @Override State read(ServerPlayerEntity p){
        if(!p.isCreative())throw new IllegalStateException("Chain test left Creative");
        return new State(Scene.read(p,resume,cells),p.getAttributeInstance(EntityAttributes.GENERIC_EXPLOSION_KNOCKBACK_RESISTANCE).getBaseValue());
    }
    @Override Vec3d look(MinecraftClient c){return new Vec3d(3,64.5,0).subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){
        return "built="+built+" lit="+lit+" cells="+blocks.ownedBlocks()+" tnt="+blocks.evidence(c).get("tnt");
    }
    @Override boolean acceptsImage(String name,JsonObject metadata){
        int count=metadata.get("tnt_render_count").getAsInt();
        if(name.equals("cloud")||name.equals("clear")){
            boolean cloud=name.equals("cloud");
            int particles=metadata.get("blast_particles").getAsInt();
            return count==0&&metadata.get("rendered_world_blocks").getAsInt()==0&&
                metadata.get("dropped_item_render_count").getAsInt()==0&&
                metadata.get("projectile_render_count").getAsInt()==0&&
                metadata.get("no_world_pixels").getAsBoolean()!=cloud&&
                (cloud?particles>=6:particles==0);
        }
        if(name.equals("before"))return count==0&&metadata.get("selected_slot").getAsInt()==0;
        if(!name.equals("primed")||count!=MANUAL||metadata.get("selected_slot").getAsInt()!=1)return false;
        var ids=new HashSet<UUID>();
        for(var value:metadata.getAsJsonArray("tnt")){
            var t=value.getAsJsonObject();if(t.get("fuse").getAsInt()<=0)return false;
            ids.add(UUID.fromString(t.get("id").getAsString()));
        }
        return ids.equals(manual);
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        if(!name.equals("cloud")&&!name.equals("clear"))return;
        int plane=HudPixels.byteSize(frame.width(),frame.height()),visible=0;
        var layers=frame.layersBottomUp();
        var raw=java.nio.ByteBuffer.wrap(layers).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<plane;i+=4){
            if((layers[plane+i+3]&255)<=8)continue;
            float depth=raw.getFloat(2*plane+i);
            if(Float.isFinite(depth)&&depth>0&&depth<1)visible++;
        }
        image.addProperty("depth_pixels",visible);
    }
    private int ledger(){
        int mask=0;
        for(var pos:blocks.ownedBlocks()){
            int i=cells.indexOf(pos);
            if(i<0)throw new IllegalStateException("Unexpected owned cell "+pos);
            mask|=1<<i;
        }
        return mask;
    }
    private void record(String label,State s,Scene local,JsonObject t){
        var j=new JsonObject();
        j.addProperty("tick",tick);j.addProperty("server_mask",s.scene.mask);j.addProperty("client_mask",local.mask);
        j.addProperty("ledger_mask",ledger());j.addProperty("server_active",s.scene.fuses.size());j.addProperty("client_active",local.fuses.size());
        j.addProperty("slot",s.scene.slot);j.addProperty("client_slot",local.slot);j.addProperty("resistance",s.resistance);
        j.addProperty("observed",observed.size());j.addProperty("peak_paused",peakPaused);j.addProperty("peak_active",peakActive);
        j.addProperty("last_ignition",lastIgnition);j.addProperty("clear_tick",clearTick);
        var ids=new JsonArray();manual.stream().map(UUID::toString).sorted().forEach(ids::add);j.add("manual_ids",ids);
        if(connected){
            serverFuses.record(j,"server");clientFuses.record(j,"client");
            j.addProperty("clear_utc_ms",clearAt);j.addProperty("sample_utc_ms",System.currentTimeMillis());
        }
        if(delayed!=null)j.add("delayed_host",delayed.evidence());
        j.add("tnt",t.deepCopy());checks.add(label,j);
    }

    @Override void inputTick(MinecraftClient c)throws java.io.IOException{
        if(delayed!=null)delayed.tick();
    }
    private boolean click(MinecraftClient c,Vec3d hit,boolean ground){
        if(!connected){use(c,hit,ground);return true;}
        // As in the two-charge check, do not repeat an admitted plan.
        var before=blocks.evidence(c);
        use(c,hit,ground);
        var after=blocks.evidence(c);
        for(String field:List.of("rejections","cancellations","places","tnt_ignitions"))
            if(!before.get(field).equals(after.get(field)))
                throw new IllegalStateException("Unexpected TNT "+field+" at "+hit+" result="+after.get("last_result"));
        if(!blocks.hasPendingAction()){
            if(++misses>=8)throw new IllegalStateException("TNT action not admitted at "+hit);
            return false;
        }
        misses=0;return true;
    }
    @Override void advance(MinecraftClient c,State s){
        if(c.currentScreen!=null)return;
        var remote=s.scene;var local=Scene.read(c.player,resume,cells);
        if(!c.player.isCreative())throw new IllegalStateException("Client left Creative");
        if(resume){
            // A copy of an older failed edge test can contain ownerless,
            // already-lit TNT. Let the saved fuses run without touching
            // the world, inventory, player attributes or controller.
            var t=blocks.evidence(c).getAsJsonObject("tnt");
            int total=t.get("resumed").getAsInt();
            if(total<1||t.get("boundary_recoveries").getAsInt()<1||t.get("explosions").getAsInt()!=total||
                    t.get("ownerless_resumed").getAsInt()!=total||t.get("primed").getAsInt()!=0||
                    t.get("active").getAsInt()!=0||t.get("paused_fuses").getAsInt()!=0||
                    !remote.fuses.isEmpty()||!local.fuses.isEmpty()||ledger()!=0||local.mask!=0||remote.mask!=0){
                clearTick=-1;return;
            }
            if(clearTick<0)clearTick=tick;
            if(tick-clearTick>=25){record("recovered",s,local,t);pass(c);}
            return;
        }
        if(sent<supply.size()){
            if(sent==0&&(s.resistance!=0||remote.mask!=0||local.mask!=0||!remote.fuses.isEmpty()||!local.fuses.isEmpty()))
                throw new IllegalStateException("Chain test has pre-existing TNT or protection");
            command(c,supply.get(sent++));return;
        }
        if(!remote.equipped||!local.equipped||!blocks.itemKeyReady(c))return;
        var t=blocks.evidence(c).getAsJsonObject("tnt");
        int paused=t.get("paused_fuses").getAsInt(),active=t.get("active").getAsInt();
        peakPaused=Math.max(peakPaused,paused);peakActive=Math.max(peakActive,active);
        observed.addAll(remote.fuses.keySet());
        if(connected){serverFuses.sample(remote.fuses,tick);clientFuses.sample(local.fuses,tick);}
        if(stage.equals("finish")){
            if(s.resistance!=0||remote.slot!=0||local.slot!=0)return;
            if(remote.mask!=0||local.mask!=0||ledger()!=0||!remote.fuses.isEmpty()||!local.fuses.isEmpty()||active!=0||paused!=0)
                throw new IllegalStateException("TNT reappeared after cleanup");
            if(tick-clearTick<24||!image("clear"))return;
            if(connected){
                if(clearAt==0){clearAt=System.currentTimeMillis();clearClock=System.nanoTime();}
                if(System.nanoTime()-clearClock<11_500_000_000L)return;
                if(!clientFuses.last.keySet().equals(observed))throw new IllegalStateException("TNT entity never reached the client");
            }
            record("finish",s,local,t);pass(c);return;
        }
        if(s.resistance!=1)return;
        if(stage.equals("blast")){
            if(tick-lastIgnition>(delayed!=null||connected?120+12*cells.size():160))throw new IllegalStateException("Chain exceeded the fuse window, server="+remote.fuses+
                    " client="+local.fuses+" ledger="+ledger()+" tnt="+t);
            boolean seen=image("cloud");
            if(delayed!=null&&!delayed.finished(cells.size())||!remote.fuses.isEmpty()||!local.fuses.isEmpty()||active!=0||paused!=0||
                    remote.mask!=0||local.mask!=0||ledger()!=0){clearTick=-1;return;}
            if(clearTick<0)clearTick=tick;
            if(tick-clearTick>40&&!seen)throw new IllegalStateException("Missing post-removal explosion particles");
            if(tick-clearTick<6||!seen)return;
            if(observed.size()!=cells.size()||t.get("primed").getAsInt()!=cells.size()||t.get("chain_primed").getAsInt()!=edge||
                    t.get("explosions").getAsInt()!=cells.size())throw new IllegalStateException("Incomplete chain "+t);
            command(c,RESISTANCE+"0");key(c,'1');next("finish");return;
        }
        int mask=((1<<built)-1)&~(((1<<lit)-1)<<edge);
        if(connected&&lit==0&&Integer.bitCount(remote.mask)==built&&remote.mask!=mask)
            throw new IllegalStateException("Placement hit the wrong cell at step "+built+", expected "+mask+" got "+remote.mask);
        if(connected&&lit>0&&remote.fuses.size()==lit&&remote.mask!=mask)
            throw new IllegalStateException("Ignition hit a neighbouring TNT, expected "+mask+" got "+remote.mask);
        if(remote.mask!=mask||local.mask!=mask||ledger()!=mask||remote.fuses.size()!=lit||
                !remote.fuses.keySet().equals(local.fuses.keySet())||active!=lit)return;
        switch(stage){
            case "start","build" -> {
                if(remote.slot!=0||local.slot!=0)return;
                if(built<cells.size()){
                    var hit=contact(cells.get(built));
                    boolean ground=!cells.contains(cells.get(built).down());
                    if(connected&&ground)hit=new Vec3d(hit.x,movement.surface().heightAt(hit.x,hit.z),hit.z);
                    if(!connected&&Math.abs(hit.z)>2)hit=new Vec3d(3.25,hit.y,Math.copySign(2.4,hit.z));
                    if(click(c,hit,ground)){built++;next("build");}
                }else if(image("before")){
                    record("before",s,local,t);key(c,'2');next("light");
                }
            }
            case "light" -> {
                if(remote.slot!=1||local.slot!=1)return;
                if(lit<MANUAL){
                    var hit=Vec3d.ofCenter(cells.get(edge+lit));
                    // From (0,0) the outer centres cross a voxel corner.
                    // Aim just inside the exposed south face of every charge.
                    if(connected)hit=hit.add(0,0,.45);
                    if(click(c,hit,false)){lit++;lastIgnition=tick;next("light");}
                }else{
                    manual=remote.fuses.keySet();
                    if(image("primed")){record("primed",s,local,t);next("blast");}
                }
            }
            default -> throw new IllegalStateException("Unexpected chain stage");
        }
    }
}

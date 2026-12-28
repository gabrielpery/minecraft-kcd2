package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.fluid.Fluids;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.HashSet;
import java.util.List;

/** A Survival pour and command-free reload on captured ground. */
final class GameplayLavaFixture extends GameplayScenarioFixture<GameplayLavaFixture.State> {
    private static final BlockPos CENTER=new BlockPos(2,64,0);
    // Same ray as GameplayWaterFixture. It clears the near wall and crosses
    // the top of the source before it hits the far wall's west face.
    private static final Vec3d TARGET=new Vec3d(3,64.8,.5);
    private static final List<BlockPos> WALLS=List.of(CENTER.east(),CENTER.south(),CENTER.north(),CENTER.west());
    private static final List<String> STAGES=List.of("supplied","far","south","north","dry");
    private static final String AIR="minecraft:air",STONE="minecraft:stone",LAVA="minecraft:lava[level=0]";
    private static final List<String> COMMANDS=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:stone 4",
            "item replace entity @s hotbar.1 with minecraft:lava_bucket");
    private final boolean reopen;
    private int sent,confirmed=-1;

    record Scene(List<String> walls,String center,boolean still,int slot,int stones,int full,int empty,
                 boolean inSlots,float health,boolean burning){
        static Scene read(PlayerEntity p){
            var w=p.getWorld();var inv=p.getInventory();
            var stone=inv.getStack(0);var bucket=inv.getStack(1);var fluid=w.getFluidState(CENTER);
            int count=inv.count(Items.STONE),full=inv.count(Items.LAVA_BUCKET),empty=inv.count(Items.BUCKET);
            boolean slots=(count==0?stone.isEmpty():stone.isOf(Items.STONE)&&stone.getCount()==count)&&
                    full+empty==1&&bucket.getCount()==1&&bucket.isOf(full==1?Items.LAVA_BUCKET:Items.BUCKET);
            return new Scene(WALLS.stream().map(pos->GameplayBlocks.stateName(w.getBlockState(pos))).toList(),
                    GameplayBlocks.stateName(w.getBlockState(CENTER)),fluid.getFluid()==Fluids.LAVA&&fluid.isStill(),
                    inv.selectedSlot,count,full,empty,slots,p.getHealth(),p.isOnFire());
        }
        JsonObject json(){
            var j=new JsonObject();var rim=new JsonArray();walls.forEach(rim::add);j.add("walls",rim);
            j.addProperty("center",center);j.addProperty("still",still);j.addProperty("slot",slot);
            j.addProperty("stones",stones);j.addProperty("lava_buckets",full);j.addProperty("empty_buckets",empty);
            j.addProperty("items_in_slots",inSlots);j.addProperty("health",health);j.addProperty("burning",burning);
            return j;
        }
    }
    record State(Scene scene,String mode,int pours,int pickups,int damage){}

    GameplayLavaFixture(Setup setup){super(setup);reopen=setup.mode().endsWith("-reopen");}
    @Override void begin(MinecraftClient c){
        var cells=new HashSet<>(WALLS);cells.add(CENTER);
        for(var pos:cells){
            double x=pos.getX()+.5,z=pos.getZ()+.5;
            if(!movement.surface().containsFeet(x,z,.3)||movement.surface().heightAt(x,z)!=64)
                throw new IllegalStateException("Lava basin needs flat captured ground");
        }
        if(reopen?!blocks.ownedBlocks().equals(cells):!blocks.ownedBlocks().isEmpty())
            throw new IllegalStateException("Unexpected lava checkpoint cells");
    }
    @Override Vec3d look(MinecraftClient c){return TARGET.subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return "client="+Scene.read(c.player)+" owned="+blocks.ownedBlocks();}
    @Override State read(ServerPlayerEntity p){
        // Inspected Yarn 1.21.1+build.3 BucketItem.use (177..184,341..348)
        // increments the item used, before exchanging it for the result.
        var stats=p.getStatHandler();
        return new State(Scene.read(p),p.interactionManager.getGameMode().getName(),
                stats.getStat(Stats.USED,Items.LAVA_BUCKET),stats.getStat(Stats.USED,Items.BUCKET),
                stats.getStat(Stats.CUSTOM,Stats.DAMAGE_TAKEN));
    }
    private boolean matches(MinecraftClient c,State s,int walls,int slot,boolean filled,int pours,int pickups){
        var scene=s.scene;
        if(scene.slot!=slot||!scene.inSlots||scene.stones!=4-walls||scene.full!=(filled?0:1)||
                scene.empty!=(filled?1:0)||scene.still!=filled||!scene.center.equals(filled?LAVA:AIR)||
                s.pours!=pours||s.pickups!=pickups)return false;
        for(int i=0;i<WALLS.size();i++)if(!scene.walls.get(i).equals(i<walls?STONE:AIR))return false;
        var cells=new HashSet<>(WALLS.subList(0,walls));
        if(filled)cells.add(CENTER);
        return cells.equals(blocks.ownedBlocks())&&cells.equals(blocks.ownedBlockStates(c).keySet());
    }
    private void record(String name,State s,Scene local){
        var j=s.scene.json();j.add("client",local.json());j.addProperty("tick",tick);j.addProperty("mode",s.mode);
        j.addProperty("owned",blocks.ownedCount());j.addProperty("vanilla_pours",s.pours);
        j.addProperty("vanilla_pickups",s.pickups);j.addProperty("damage_taken",s.damage);
        j.addProperty("stable_ticks",confirmed<0?0:tick-confirmed);checks.add(name,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(c.currentScreen!=null)return;
        var local=Scene.read(c.player);
        if(s.damage!=0||s.scene.health<20||local.health<20||local.burning||s.scene.burning)
            throw new IllegalStateException("Lava basin damaged the player");
        if(!reopen&&sent<COMMANDS.size()){command(c,COMMANDS.get(sent++));return;}
        if(!local.equals(s.scene)||!s.mode.equals("survival")||c.player.isCreative()||!blocks.itemKeyReady(c))return;

        if(!reopen&&checks.size()<STAGES.size()){
            int built=checks.size();
            if(!matches(c,s,built,0,false,0,0))return;
            String name=STAGES.get(built);
            if(built==WALLS.size()&&!image(name))return;
            record(name,s,local);
            if(built==WALLS.size()){key(c,'2');next("pour");}
            else{use(c,Vec3d.ofBottomCenter(WALLS.get(built)),true);next(STAGES.get(built+1));}
            return;
        }
        if(stage.equals("pour")){
            if(!matches(c,s,4,1,false,0,0))return;
            use(c,TARGET,false);next("filled");return;
        }
        boolean collected=stage.equals("collected");
        if(reopen&&!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
        if(!matches(c,s,4,1,!collected,1,collected?1:0)){
            if(confirmed>=0)throw new IllegalStateException("Lava or stock changed after confirmation");
            return;
        }
        // LavaFluid.getTickRate (0..19) is 30 ticks in the Overworld.
        if(confirmed<0)confirmed=tick;
        String name=reopen&&!collected?"reloaded":stage;
        if(tick-confirmed<35||!image(name))return;
        record(name,s,local);
        if(reopen&&!collected){use(c,TARGET,false);confirmed=-1;next("collected");}
        else pass(c);
    }

    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        int orange=GameplayLavaPixels.measure(frame,image);
        boolean filled=name.equals("filled")||name.equals("reloaded");
        int models=image.getAsJsonObject("metadata").get("rendered_world_blocks").getAsInt();
        if(models!=(filled?5:4)||filled&&orange<64)
            throw new IllegalStateException("Lava image differs at "+name+" models="+models+" orange="+orange);
    }
}

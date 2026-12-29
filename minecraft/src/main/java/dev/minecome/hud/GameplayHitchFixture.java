package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.LeashKnotEntity;
import net.minecraft.entity.passive.CowEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** Actual entity and block interactions, including tying with the last lead. */
final class GameplayHitchFixture extends GameplayScenarioFixture<GameplayHitchFixture.Body> {
    private static final BlockPos POST=new BlockPos(2,64,-1);
    private static final Vec3d FENCE=Vec3d.ofCenter(POST),KNOT=FENCE.add(0,-.125,0);
    private static final Vec3d SPAWN=new Vec3d(1.5,64,1.5);
    private static final List<String> START=List.of("gamemode survival","clear @s",
            "item replace entity @s hotbar.0 with minecraft:oak_fence",
            "item replace entity @s hotbar.1 with minecraft:cow_spawn_egg",
            "item replace entity @s hotbar.2 with minecraft:lead",
            "item replace entity @s hotbar.3 with minecraft:name_tag[custom_name='\"Mabel\"']");
    record Body(int slot,int leads,int dropped,boolean egg,boolean tag,boolean post,
                String id,String name,Vec3d pos,int knots,boolean atPost,boolean held,boolean free){
        static Body read(PlayerEntity p){
            var world=p.getWorld();var box=p.getBoundingBox().expand(14);
            var herd=world.getEntitiesByClass(CowEntity.class,box,CowEntity::isAlive);
            var knots=world.getEntitiesByClass(LeashKnotEntity.class,box,e->!e.isRemoved());
            if(herd.size()>1||knots.size()>1)throw new IllegalStateException("Extra cow or knot");
            var cow=herd.isEmpty()?null:herd.getFirst();
            var holder=cow==null?null:cow.getLeashHolder();
            int dropped=0;
            for(var e:world.getEntitiesByClass(ItemEntity.class,box,i->i.isAlive()&&i.getStack().isOf(Items.LEAD)))
                dropped+=e.getStack().getCount();
            var inv=p.getInventory();
            return new Body(inv.selectedSlot,inv.count(Items.LEAD),dropped,inv.getStack(1).isOf(Items.COW_SPAWN_EGG),
                    inv.getStack(3).isOf(Items.NAME_TAG),world.getBlockState(POST).isOf(Blocks.OAK_FENCE),
                    cow==null?"":cow.getUuidAsString(),cow==null||cow.getCustomName()==null?"":cow.getCustomName().getString(),
                    cow==null?Vec3d.ZERO:cow.getPos(),knots.size(),
                    holder instanceof LeashKnotEntity knot&&knots.contains(knot)&&POST.equals(knot.getAttachedBlockPos()),
                    holder==p,cow!=null&&holder==null&&!cow.mightBeLeashed());
        }
    }
    private final boolean reopen;
    private String id;
    private int requested=-1,sent;
    private Vec3d cow=SPAWN;
    GameplayHitchFixture(Setup setup){super(setup);reopen=setup.mode().endsWith("-reopen");}
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){return "local="+Body.read(c.player)+" last="+blocks.evidence(c).get("mob_last_action");}
    @Override Vec3d look(MinecraftClient c){return KNOT.lerp(cow.add(0,.75,0),.35).subtract(c.player.getEyePos());}
    @Override boolean acceptsImage(String name,JsonObject meta){
        int knots=meta.has("world_decorations")?meta.get("world_decorations").getAsInt():0;
        return knots==(name.equals("tied")||name.equals("restored")?1:0)&&meta.get("world_mobs").getAsInt()==1;
    }
    private boolean select(MinecraftClient c,Body b,int slot){
        if(requested!=slot){requested=slot;key(c,'1'+slot);return false;}
        return b.slot==slot&&c.player.getInventory().selectedSlot==slot;
    }
    @Override void advance(MinecraftClient c,Body b){
        var local=Body.read(c.player);
        if(c.currentScreen!=null||!b.id.equals(local.id)||!b.name.equals(local.name)||b.egg!=local.egg||
                local.tag!=b.tag||b.post!=local.post||b.leads!=local.leads||b.atPost!=local.atPost||
                b.held!=local.held||local.knots!=b.knots)return;
        if(!b.id.isEmpty()){
            if(id==null){id=b.id;checks.addProperty("id",id);}
            if(!id.equals(b.id)||b.pos.y<63.99)throw new IllegalStateException("Cow lost ground or identity");
            cow=local.pos;
        }
        switch(stage){
            case "start" -> {
                if(reopen){
                    if(!b.post||!b.atPost||!b.name.equals("Mabel")||b.leads+b.dropped!=0||
                            !select(c,b,7)||!image("restored"))return;
                    checks.addProperty("saved",true);
                    use(c,KNOT,false);next("release");return;
                }
                if(sent<START.size()){command(c,START.get(sent++));return;}
                if(!b.egg||!b.tag||b.leads!=1||!select(c,b,0))return;
                use(c,Vec3d.ofBottomCenter(POST),true);next("spawn");
            }
            case "spawn" -> {
                if(!b.post||!select(c,b,1))return;
                use(c,SPAWN,true);next("name");
            }
            case "name" -> {
                if(b.egg||id==null||!select(c,b,3))return;
                use(c,cow.add(0,.75,0),false);next("attach");
            }
            case "attach" -> {
                if(b.tag||!b.name.equals("Mabel")||!select(c,b,2))return;
                use(c,cow.add(0,.75,0),false);next("lead");
            }
            case "lead" -> {
                if(!b.held||b.leads+b.dropped!=0||b.knots!=0||!c.player.getMainHandStack().isEmpty()||!image("held"))return;
                checks.addProperty("held",true);use(c,FENCE,false);next("save");
            }
            case "save" -> {
                if(!b.atPost||!b.post||b.held||b.leads+b.dropped!=0||elapsed()<8||!image("tied"))return;
                checks.addProperty("tied",true);pass(c);
            }
            case "release" -> {
                if(b.atPost||b.knots!=0||!b.free||!b.post||!b.name.equals("Mabel")||b.leads+b.dropped!=1||
                        elapsed()<12||!image("free"))return;
                checks.addProperty("released",true);checks.addProperty("returned",b.leads+b.dropped);pass(c);
            }
        }
    }
}

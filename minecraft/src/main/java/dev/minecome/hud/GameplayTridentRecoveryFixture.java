package dev.minecome.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayRangedUse;
import dev.minecome.gameplay.GameplayWorld;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.TridentEntity;
import net.minecraft.item.Items;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;

/** Read-only witness for the second launch of the isolated Survival throw. */
final class GameplayTridentRecoveryFixture {
    final UUID shot,owner;
    private volatile JsonElement thrown;
    private volatile Vec3d origin;
    private final Vec3d from,to;
    private volatile boolean sameSegment;

    GameplayTridentRecoveryFixture(Path directory,GameplayWorld save)throws IOException{
        if(!directory.getFileName().toString().equals("combat-reopen"))
            throw new IOException("Only the dedicated trident reopen check may reuse its combat save");
        var parent=directory.resolveSibling("combat");
        var path=parent.resolve("gameplay-combat-fixture.json");
        if(!parent.toRealPath().equals(parent)||!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>131072)
            throw new IOException("Missing original trident throw receipt");
        var root=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        var previous=root.getAsJsonObject("trident");
        if(!root.get("kind").getAsString().equals("minecome_gameplay_combat_fixture_v1")||
           !root.get("result").getAsString().equals("passed")||!root.get("world_id").getAsString().equals(save.id().toString())||
           previous==null||!previous.get("retained_flight").getAsBoolean()||previous.getAsJsonArray("shots").size()!=4)
            throw new IOException("Trident reopen requires the successful first phase in this same world");
        var last=previous.getAsJsonArray("shots").get(3).getAsJsonObject();
        shot=UUID.fromString(last.get("id").getAsString());
        owner=UUID.fromString(last.get("owner").getAsString());
        var pending=parent.resolve("projectiles.json");
        if(!Files.isRegularFile(pending,LinkOption.NOFOLLOW_LINKS)||Files.size(pending)>16384)
            throw new IOException("Missing in-flight trident segment");
        var request=JsonParser.parseString(Files.readString(pending)).getAsJsonObject().getAsJsonObject("request");
        if(!request.get("operation").getAsString().equals("trace")||
            !request.get("projectile").getAsString().equals(shot.toString().replace("-","")))
            throw new IOException("Original throw segment belongs to another entity");
        from=point(request.getAsJsonObject("from"));to=point(request.getAsJsonObject("to"));
    }
    private static Vec3d point(JsonObject v){
        return new Vec3d(v.get("x").getAsDouble(),v.get("y").getAsDouble(),v.get("z").getAsDouble());
    }
    void verifySegment(Vec3d start,Vec3d end)throws IOException{
        if(sameSegment||from.squaredDistanceTo(start)>1e-10||to.squaredDistanceTo(end)>1e-10)
            throw new IOException("Unconfirmed flight across save: "+from+".."+to+" reopened "+start+".."+end);
        sameSegment=true;
    }

    /** Called on the server at entity load, which can precede client admission. */
    void loaded(TridentEntity trident){
        var stack=trident.getItemStack();
        if(thrown!=null||!shot.equals(trident.getUuid())||trident.pickupType!=PersistentProjectileEntity.PickupPermission.ALLOWED||
            !stack.isOf(Items.TRIDENT)||stack.getCount()!=1||stack.getDamage()!=4||trident.getVelocity().length()<2||
            stack.getEnchantments().getEnchantmentEntries().stream()
                .noneMatch(entry->entry.getKey().matchesKey(Enchantments.LOYALTY)&&entry.getIntValue()==3))
            throw new IllegalStateException("Wrong or duplicate saved Survival trident");
        origin=trident.getPos();
        thrown=GameplayRangedUse.componentIdentity(stack,trident.getWorld().getRegistryManager());
    }
    Vec3d origin(){return origin;}
    boolean returned(UUID player,int count,JsonElement held){
        return sameSegment&&owner.equals(player)&&count==1&&held.equals(thrown);
    }
    JsonObject evidence(){
        var p=new JsonObject();p.addProperty("id",shot.toString());p.addProperty("owner",owner.toString());
        p.addProperty("same_segment",sameSegment);p.addProperty("loaded",thrown!=null);p.add("original_stack",thrown);return p;
    }
}

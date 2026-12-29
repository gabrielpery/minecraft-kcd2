package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayPiercingProtocol.Damage;
import dev.minecome.gameplay.GameplayProjectileProtocol.Reply;
import dev.minecome.terrain.mixin.ProjectileOwnerAccessor;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** One server-side vanilla arrow. Only the current sweep owns its proxy grants.
 * Pinned Yarn 1.21.1+build.3 PersistentProjectileEntity.tick offsets 341..511,
 * onEntityHit 115..192 and canHit 0..34. Vanilla owns the combined entity
 * budget, breakage, weapon enchantments and damage, including local mobs.
 * Inspected in runtime/evidence/latency-20261229/PersistentProjectileEntity.txt. */
final class GameplayPiercingFlight {
    private record Candidate(GameplayActorEntity proxy,Vec3d entry){}
    final int level;
    final String profile;
    private final Set<Integer> spent=new HashSet<>();
    private final List<Candidate> ordered=new ArrayList<>();
    private final List<Damage> applied=new ArrayList<>();
    private BlockHitResult wall;
    private Vec3d direction;
    private boolean entitySelected;
    private int selected;

    GameplayPiercingFlight(int level){
        if(level<1||level>GameplayPiercingProtocol.MAX_LEVEL)throw new IllegalArgumentException("Piercing level");
        this.level=level;profile="pierce"+level;
    }
    void begin(PersistentProjectileEntity arrow,Reply trace,GameplayCombat combat,
               Function<GameplayCombatProtocol.Point,Vec3d> toWorld){
        ordered.clear();applied.clear();selected=0;entitySelected=false;wall=null;
        direction=arrow.getVelocity();
        if(arrow.getPierceLevel()!=level||trace.batch()==null||
                trace.batch().contacts().size()>level+2-spent.size())
            throw new IllegalStateException("Piercing sweep exceeded the remaining flight");
        for(var hit:trace.batch().contacts()){
            if(spent.contains(hit.actor().token()))throw new IllegalStateException("Piercing flight repeated a native target");
            ordered.add(new Candidate(combat.projectileActor(hit.actor()),toWorld.apply(hit.point())));
        }
    }
    void obstacle(BlockHitResult hit){
        wall=hit.getType()==HitResult.Type.BLOCK?hit:null;
    }
    // ProjectileUtil.getEntityCollision (six args) expands by 0.3f and tests
    // Box.raycast, but its result stores the entity position (offset 122 in
    // the seven-argument overload). Compare entries, never feet to faces.
    static double entrySquared(Vec3d from,Vec3d to,EntityHitResult local){
        if(local==null)return Double.POSITIVE_INFINITY;
        return local.getEntity().getBoundingBox().expand((double).3f).raycast(from,to)
                .map(from::squaredDistanceTo).orElse(0d);
    }
    EntityHitResult next(PersistentProjectileEntity arrow,Vec3d from,Vec3d to,EntityHitResult local){
        if(entitySelected&&(arrow.isRemoved()||direction.squaredDistanceTo(arrow.getVelocity())>1e-10||
                applied.size()!=selected))return null;
        if(selected<ordered.size()){
            var candidate=ordered.get(selected);
            double d=from.squaredDistanceTo(candidate.entry());
            if(d<=from.squaredDistanceTo(to)+1e-8&&
                    (wall==null||d<from.squaredDistanceTo(wall.getPos())-1e-8)&&
                    d<entrySquared(from,to,local)){
                selected++;entitySelected=true;
                return new EntityHitResult(candidate.proxy(),candidate.entry());
            }
        }
        if(local!=null){entitySelected=true;return local;}
        // Vanilla clears the pending block hit at 508 after piercing an
        // entity. Preserve a nearer block or KCD scenery cap on this same
        // segment, once, after the last entity and before movement at 514.
        if(entitySelected&&wall!=null&&!arrow.isNoClip()){
            var hit=wall;wall=null;
            ((ProjectileOwnerAccessor)arrow).minecome$hitOrDeflect(hit);
        }
        return null;
    }
    boolean accepts(GameplayActorEntity target,GameplayProjectileDispatch dispatch,String id,int segment){
        int index=applied.size();
        return selected==index+1&&spent.size()<level+1&&ordered.get(index).proxy()==target&&
                dispatch.permitsPiercing(id,segment,index,target.token());
    }
    void damage(GameplayActorEntity target,float amount){
        if(!spent.add(target.token()))throw new IllegalStateException("Piercing attempt repeated target");
        applied.add(new Damage(target.token(),amount));
    }
    boolean hasContacts(){return !ordered.isEmpty();}
    boolean hasDamage(){return !applied.isEmpty();}
    boolean refused(){return selected>applied.size();}
    List<Damage> targets(){return applied;}
    void end(){
        wall=null;direction=null;ordered.clear();applied.clear();
    }
}

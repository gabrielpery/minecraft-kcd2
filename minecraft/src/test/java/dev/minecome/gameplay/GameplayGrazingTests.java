package dev.minecome.gameplay;

import dev.minecome.terrain.GroundPatch;
import dev.minecome.terrain.GroundSurface;
import java.util.HashSet;
import java.util.List;
import java.util.function.DoubleUnaryOperator;

/** Pure pasture layout, inventory palette and ledger checks. */
final class GameplayGrazingTests {
    private GameplayGrazingTests(){}
    private static int checks;
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);checks++;}
    private record Tile(DoubleUnaryOperator floor) implements GroundSurface {
        public String run(){return "sheep-pasture";}
        public String sourceKind(){return "fixture";}
        public String sha256(){return "c".repeat(64);}
        public double centerX(){return 0;}
        public double centerY(){return 0;}
        public double centerZ(){return 0;}
        public boolean wide(){return true;}
        public List<GroundPatch.Point> points(){throw new AssertionError("Global point scan");}
        public List<GroundPatch.Slab> slabs(){throw new AssertionError("Global slab scan");}
        public List<GroundPatch.Cell> cells(){throw new AssertionError("Global cell scan");}
        public double groundForFeet(double x,double z,double radius){throw new AssertionError("Unexpected terrain query");}
        public boolean containsFeet(double x,double z,double radius){
            return Math.abs(x-16)+radius<=4&&Math.abs(z)+radius<=4;
        }
        public double heightAt(double x,double z){
            if(!containsFeet(x,z,.5))throw new AssertionError("Unadmitted pasture");
            return floor.applyAsDouble(x);
        }
    }
    static int run(){
        checks=0;
        var flat=new Tile(x->64.1);
        var first=GameplayPasture.meadow(flat,2,0,4,0,s->true);
        check(first!=null&&first.supports().size()==8&&new HashSet<>(first.supports()).size()==8,"distinct shelf cells");
        check(first.sheep().first().equals(new GameplayPasture.Spot(14.5,65,-1.5))&&
                first.sheep().second().equals(new GameplayPasture.Spot(16.5,65,-1.5)),"sheep on top");
        check(first.supports().stream().allMatch(p->p.y()==64&&p.z()<=-1.5),"clear centre lane");
        var second=GameplayPasture.meadow(flat,2,0,4,0,p->p.z()>0);
        check(second!=null&&second.supports().stream().allMatch(p->p.z()>=1.5),"blocked side fallback");
        check(GameplayPasture.meadow(flat,2,0,4,0,p->p.x()!=15.5)==null,"no incomplete beds");
        check(GameplayPasture.meadow(flat,2,0,16,0,p->true)==null,"no intersection with player");
        check(GameplayPasture.meadow(flat,4,0,4,0,p->true)==null,"other species");
        check(GameplayPasture.meadow(flat,-4,0,4,0,p->true)==null,"outside admitted tile");
        for(var bad:List.<DoubleUnaryOperator>of(x->Double.NaN,x->64.4,x->x<16?64:65,x->-57,x->314))
            check(GameplayPasture.meadow(new Tile(bad),2,0,4,0,p->true)==null,"invalid pasture height");
        String turf=GameplayCrops.GRASS,dirt=GameplayCrops.DIRT;
        check(GameplayBlocksPalette.supportsBlock("minecraft:grass_block")&&GameplayBlocksPalette.supportsState(turf),"canonical turf");
        check(GameplayBlocksPalette.placementMatches(turf,dirt)&&GameplayBlocksPalette.placementMatches(dirt,turf),
                "natural grass changes between placement and acknowledgement");
        String plant="minecraft:short_grass";
        check(GameplayBlocksPalette.supportsState(plant)&&!GameplayBlocksPalette.placementMatches(dirt,plant)&&
                !GameplayBlocksPalette.placementMatches(plant,dirt)&&!GameplayBlocksPalette.placementMatches(plant,turf),
                "Short grass is a separate cell, never a grazing or spread result for the soil");
        for(String bad:List.of("minecraft:grass_block","minecraft:grass_block[snowy=true]","minecraft:grass_block[age=0]","minecraft:short_grass[age=0]"))
            check(!GameplayBlocksPalette.supportsState(bad)&&!GameplayBlocksPalette.placementMatches(dirt,bad)&&
                    !GameplayBlocksPalette.placementMatches(bad,dirt),"untracked grass variant "+bad);
        for(boolean reload:List.of(false,true)){
            check(GameplayBlocksLedger.canReconcileChange(turf,dirt,reload),"grazing");
            check(GameplayBlocksLedger.canReconcileChange(dirt,turf,reload),"spread");
            for(String bad:List.of("minecraft:stone","minecraft:coarse_dirt","minecraft:oak_planks"))
                check(!GameplayBlocksLedger.canReconcileChange(bad,turf,reload)&&
                        !GameplayBlocksLedger.canReconcileChange(turf,bad,reload),"unrelated turf replacement");
        }
        check(GameplayCrops.tillable(turf)&&GameplayCrops.useResult(turf,"minecraft:farmland[moisture=0]"),"till grass");
        check(GameplayBlockTools.use(GameplayBlockTools.Tool.SHOVEL,turf).after().equals(GameplayCrops.PATH),"path grass");
        check(!GameplayCrops.canGrow(turf)&&!GameplayTreeParts.growable(turf)&&GameplayMeadow.fertilizable(turf),"grass uses guarded spread, never crop or tree growth");
        return checks;
    }
}

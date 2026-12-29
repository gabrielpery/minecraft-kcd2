package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayBlocksLedger.Cell;
import dev.minecome.terrain.GroundPatch;
import dev.minecome.terrain.GroundSurface;
import java.util.*;
import java.util.function.DoubleBinaryOperator;

final class GameplayMineralLayoutTests {
    private static final UUID WORLD=new UUID(1,2);
    private static final String STONE="minecraft:stone",COAL="minecraft:coal_ore",IRON="minecraft:iron_ore";
    private static int checks;
    private static void check(boolean ok,String rule){checks++;if(!ok)throw new AssertionError(rule);}
    private static void immutable(Runnable change){
        try{change.run();throw new AssertionError("Mutable outcrop layout");}
        catch(UnsupportedOperationException expected){checks++;}
    }
    private record Tile(int tx,int tz,DoubleBinaryOperator height) implements GroundSurface {
        public String run(){return "mineral-layout";}
        public String sourceKind(){return "fixture";}
        public String sha256(){return "a".repeat(64);}
        public double centerX(){return 100;}
        public double centerY(){return 200;}
        public double centerZ(){return 50;}
        public boolean wide(){return true;}
        public List<GroundPatch.Point> points(){throw new AssertionError("Global point scan");}
        public List<GroundPatch.Slab> slabs(){throw new AssertionError("Global slab scan");}
        public List<GroundPatch.Cell> cells(){throw new AssertionError("Global cell scan");}
        public double groundForFeet(double x,double z,double r){throw new AssertionError("Unexpected terrain query");}
        public boolean containsFeet(double x,double z,double r){
            return Math.abs(x-tx*8)+r<=4&&Math.abs(z-tz*8)+r<=4;
        }
        public double heightAt(double x,double z){
            if(!containsFeet(x,z,.5))throw new AssertionError("Sampled outside admitted tile");
            return height.applyAsDouble(Math.floor(x),Math.floor(z));
        }
    }
    private static List<Map<Cell,String>> starter(DoubleBinaryOperator height){
        return GameplayMineralLayout.choices(new Tile(0,0,height),0,0,WORLD);
    }
    private static boolean connected(Map<Cell,String> cells){
        var reached=new ArrayList<Cell>();
        reached.add(cells.keySet().iterator().next());
        for(int i=0;i<reached.size();i++){
            var a=reached.get(i);
            for(var b:cells.keySet())if(Math.abs(a.x()-b.x())+Math.abs(a.y()-b.y())+Math.abs(a.z()-b.z())==1
                    &&!reached.contains(b))reached.add(b);
        }
        return reached.size()==cells.size();
    }

    private static void invalid(Runnable r){
        try{r.run();throw new AssertionError("Invalid mineral site accepted");}
        catch(IllegalStateException|IllegalArgumentException expected){checks++;}
    }
    private static void savedSites(){
        var data=new net.minecraft.nbt.NbtCompound();
        data.putUuid("owner",WORLD);data.putInt("schema",1);data.putIntArray("sites",new int[]{});
        var sites=GameplaySurvivalSites.read(data,WORLD);
        int a=GameplaySurvivalSites.index(-1023,1023),b=GameplaySurvivalSites.index(1023,-1023);
        sites.record(b);sites.record(a);
        check(sites.isDirty()&&a!=b&&sites.size()==2,"Distinct site extrema persisted");
        var record=sites.writeNbt(new net.minecraft.nbt.NbtCompound(),null);
        var copy=GameplaySurvivalSites.read(record,WORLD);
        check(copy.generated(a)&&copy.generated(b)&&!copy.generated(GameplaySurvivalSites.index(0,0))&&
                !copy.isDirty()&&Arrays.equals(record.getIntArray("sites"),new int[]{a,b}),"Reload sorted depleted sites");
        invalid(()->copy.record(a));
        invalid(()->copy.record(a+1));
        invalid(()->GameplaySurvivalSites.index(0,1));
        invalid(()->GameplaySurvivalSites.index(-1026,0));
        invalid(()->GameplaySurvivalSites.read(record,new UUID(2,1)));
        for(int[] ids:List.of(new int[]{b,b},new int[]{a-1},new int[]{-1},new int[]{Integer.MAX_VALUE},new int[32769])){
            data.putIntArray("sites",ids);
            invalid(()->GameplaySurvivalSites.read(data,WORLD));
        }
        data.putString("sites","0");invalid(()->GameplaySurvivalSites.read(data,WORLD));
        record.putInt("schema",2);invalid(()->GameplaySurvivalSites.read(record,WORLD));
    }
    private static void pastures(){
        var sites=new net.minecraft.nbt.NbtCompound();
        sites.putUuid("owner",WORLD);sites.putInt("schema",1);sites.putIntArray("sites",new int[0]);
        var index=GameplaySurvivalSites.read(sites,WORLD);
        check(index.pastures()==0,"Old mineral data does not imply old livestock");
        int id=GameplaySurvivalSites.pastureIndex(2,0);
        index.populate(id);invalid(()->index.populate(id));invalid(()->index.populate(GameplaySurvivalSites.index(0,0)));
        var record=index.writeNbt(new net.minecraft.nbt.NbtCompound(),null);
        var copy=GameplaySurvivalSites.read(record,WORLD);
        check(!copy.isDirty()&&copy.populated(id)&&copy.pastures()==1&&copy.size()==0,"Pastures persist independently of mineral depletion");
        record.putIntArray("pastures",new int[]{id,id});invalid(()->GameplaySurvivalSites.read(record,WORLD));
        record.putIntArray("pastures",new int[]{0});invalid(()->GameplaySurvivalSites.read(record,WORLD));
        record.putInt("schema",1);invalid(()->GameplaySurvivalSites.read(record,WORLD));
        invalid(()->GameplaySurvivalSites.pastureIndex(Integer.MAX_VALUE,0));
        check(GameplayPasture.kind(2,0)==GameplayPasture.Species.SHEEP&&
                GameplayPasture.kind(-2,0)==GameplayPasture.Species.COW&&
                GameplayPasture.kind(0,2)==GameplayPasture.Species.PIG&&
                GameplayPasture.kind(0,-2)==GameplayPasture.Species.CHICKEN,"Four directions, four species");
        for(int x=-32;x<=32;x++)for(int z=-32;z<=32;z++)if(GameplayPasture.kind(x,z)!=null)
            check(x%3!=0||z%3!=0,"Pastures do not occupy mineral sites");
        check(GameplayPasture.kind(1,3)==GameplayPasture.Species.HORSE&&
                GameplayPasture.kind(-1,-3)==GameplayPasture.Species.HORSE,"Horses in both directions");
        check(GameplayPasture.kind(2,3)==GameplayPasture.Species.WOLF&&
                GameplayPasture.kind(-2,-3)==GameplayPasture.Species.WOLF,"Wolf packs away from sheep");
        check(GameplayPasture.kind(3,2)==GameplayPasture.Species.ARMADILLO&&
                GameplayPasture.kind(-3,-2)==GameplayPasture.Species.ARMADILLO,"Scutes in both directions");
        int pack=GameplaySurvivalSites.pastureIndex(-2,-3);
        copy.populate(pack);
        var packs=GameplaySurvivalSites.read(copy.writeNbt(new net.minecraft.nbt.NbtCompound(),null),WORLD);
        check(packs.populated(pack)&&packs.populated(id)&&packs.pastures()==2,"Wild wolves and sheep persist separately");
        invalid(()->packs.populate(pack));
        var horses=GameplayPasture.choose(new Tile(1,3,(x,z)->x%2==0?64.23:64.48),1,3,8,14,s->true);
        check(horses!=null&&horses.first().y()==64.48&&horses.second().y()==64.48&&
                horses.second().x()-horses.first().x()>=2,"Wide horse feet use highest touched slab");
        check(GameplayPasture.choose(new Tile(1,3,(x,z)->64+.3*(x%3)),1,3,8,14,s->true)==null,
                "A wide animal cannot straddle two individually shallow drops");
        var flat=new Tile(2,0,(x,z)->64.23);
        var pair=GameplayPasture.choose(flat,2,0,4.5,0,s->s.z()>0);
        check(pair!=null&&pair.first().y()==64.23&&pair.first().z()>0&&pair.second().z()>0&&
                pair.second().x()-pair.first().x()>=2,"Spawn two separated animals on a fractional shelf");
        check(GameplayPasture.choose(flat,2,0,16,0,s->true)==null,"Keep player clear");
        check(GameplayPasture.choose(flat,2,0,4,0,s->false)==null,"No room to spawn");
        check(GameplayPasture.choose(flat,4,0,4,0,s->true)==null,"No terrain beneath herd");
        check(GameplayPasture.choose(new Tile(2,0,(x,z)->x%2==0?62:64),2,0,0,0,s->true)==null,"Cliff edges excluded");
    }

    private static void deposits(){
        var tag=new net.minecraft.nbt.NbtCompound();
        tag.putUuid("owner",WORLD);tag.putInt("schema",1);tag.putIntArray("sites",new int[0]);
        var old=GameplaySurvivalSites.read(tag,WORLD);
        check(old.deposits()==0,"No implied deposits in an earlier world");
        int first=GameplaySurvivalSites.depositIndex(2,2),second=GameplaySurvivalSites.depositIndex(-2,-2);
        old.discover(first);old.discover(second);invalid(()->old.discover(first));
        var saved=old.writeNbt(new net.minecraft.nbt.NbtCompound(),null);
        var restored=GameplaySurvivalSites.read(saved,WORLD);
        check(!restored.isDirty()&&restored.deposits()==2&&restored.discovered(first)&&restored.discovered(second)&&
                restored.pastures()==0&&restored.size()==0&&Arrays.equals(saved.getIntArray("deposits"),new int[]{second,first}),
                "Distinct sorted deposit markers round trip without ores or livestock");
        int herd=GameplaySurvivalSites.pastureIndex(2,0),ore=GameplaySurvivalSites.index(0,0);
        restored.populate(herd);restored.record(ore);
        var copy=GameplaySurvivalSites.read(restored.writeNbt(new net.minecraft.nbt.NbtCompound(),null),WORLD);
        check(copy.generated(ore)&&copy.populated(herd)&&copy.discovered(first)&&copy.discovered(second),"All site receipts survive");
        invalid(()->restored.discover(ore));invalid(()->restored.discover(herd));
        invalid(()->restored.populate(first));invalid(()->restored.record(first));
        invalid(()->GameplaySurvivalSites.depositIndex(1028,2));
        invalid(()->GameplaySurvivalSites.depositIndex(Integer.MIN_VALUE,-2));
        for(int[] data:List.of(new int[]{ore},new int[]{herd},new int[]{first,first},new int[]{-1},new int[32769])){
            saved.putIntArray("deposits",data);invalid(()->GameplaySurvivalSites.read(saved,WORLD));
        }
        saved.remove("deposits");invalid(()->GameplaySurvivalSites.read(saved,WORLD));
        saved.putInt("schema",2);saved.putIntArray("deposits",new int[]{first});
        invalid(()->GameplaySurvivalSites.read(saved,WORLD));
        for(int x=-7;x<=7;x++)for(int z=-7;z<=7;z++){
            String kind=GameplayDeposits.sand(x,z);
            if(kind==null)continue;
            check(GameplayPasture.kind(x,z)==null&&x%3!=0&&z%3!=0,"Leave pastures and outcrops alone");
            var ground=new Tile(x,z,(a,b)->64.0);
            for(int n=0;n<16;n++){
                var site=GameplayDeposits.layout(ground,x,z,n);
                check(site.size()==6&&Collections.frequency(site.values(),kind)==4&&
                        Collections.frequency(site.values(),"minecraft:gravel")==2&&connected(site),
                        "Each deposit fits one admitted tile and supplies a TNT recipe");
            }
        }
        var flat=new Tile(2,2,(a,b)->64.0);
        var bank=GameplayDeposits.layout(flat,2,2,0);
        check("minecraft:sand".equals(bank.get(new Cell(14,64,14)))&&
                "minecraft:red_sand".equals(GameplayDeposits.sand(-2,2)),"Directional materials");
        check(GameplayDeposits.layout(flat,-2,2,0).isEmpty()&&
                GameplayDeposits.layout(new Tile(2,2,(a,b)->a<16?60:64),2,2,0).isEmpty()&&
                GameplayDeposits.layout(new Tile(2,2,(a,b)->Double.NaN),2,2,0).isEmpty(),
                "No unknown tile or cliff placement");
        var search=new HashMap<>(bank);
        search.put(new Cell(18,64,14),"minecraft:red_sand");search.put(new Cell(19,64,14),IRON);
        java.util.function.BiPredicate<Cell,String> loaded=(c,name)->true;
        for(String kind:List.of("sand","red_sand","gravel")){
            String text=GameplayMineralSurvey.find(search,14,64,14,kind,loaded);
            check(text.toLowerCase(Locale.ROOT).startsWith(kind.replace('_',' ')+" ")&&text.endsWith("Use a shovel or your hand."),
                    "Each loose material has a readable survey and tool hint");
        }
        check(GameplayMineralSurvey.find(search,14,64,14,null,loaded).startsWith("Iron ore"),"Default survey still selects ores");
    }

    private static void encounters(){
        var tag=new net.minecraft.nbt.NbtCompound();
        tag.putUuid("owner",WORLD);tag.putInt("schema",1);tag.putIntArray("sites",new int[0]);
        var sites=GameplaySurvivalSites.read(tag,WORLD);
        check(!sites.encounters()&&!sites.isDirty(),"No implicit encounter opt-in");
        invalid(()->sites.encountered(100));
        int deposit=GameplaySurvivalSites.depositIndex(2,2);
        sites.discover(deposit);sites.encounters(true);sites.encountered(100);
        invalid(()->sites.encountered(101));
        var saved=sites.writeNbt(new net.minecraft.nbt.NbtCompound(),null);
        var resumed=GameplaySurvivalSites.read(saved,WORLD);
        check(resumed.encounters()&&resumed.discovered(deposit)&&!resumed.isDirty(),"Night setting and deposits reopened");
        resumed.encounters(false);
        var off=GameplaySurvivalSites.read(resumed.writeNbt(new net.minecraft.nbt.NbtCompound(),null),WORLD);
        check(!off.encounters()&&off.discovered(deposit),"Opt-out persists");
        off.encounters(true);
        check(!off.encounterDue(699)&&off.encounterDue(700)&&!off.encounterDue(Long.MAX_VALUE),"Cooldown survives toggle");
        saved.putByte("encounters",(byte)2);invalid(()->GameplaySurvivalSites.read(saved,WORLD));
        saved.putBoolean("encounters",true);saved.putLong("next_encounter",-1);
        invalid(()->GameplaySurvivalSites.read(saved,WORLD));
        saved.remove("next_encounter");invalid(()->GameplaySurvivalSites.read(saved,WORLD));
        tag.putBoolean("encounters",true);invalid(()->GameplaySurvivalSites.read(tag,WORLD));

        var flat=new Tile(3,0,(x,z)->64.25);
        for(int direction=0;direction<32;direction++){
            var at=GameplayEncounterLayout.find(flat,0,0,direction,25,false,s->true);
            check(at!=null&&at.x()>24&&at.x()<27&&at.y()==64.25&&Math.abs(at.z())<3,"Admitted narrow trail");
        }
        var slope=new Tile(3,0,(x,z)->z<0?64:64.25);
        var wide=GameplayEncounterLayout.find(slope,0,0,0,25,true,s->true);
        check(wide!=null&&wide.y()==64.25,"Wide mob supported by highest touched floor");
        var cliff=new Tile(3,0,(x,z)->(Math.floorMod((int)x,2)==0?64:65));
        check(GameplayEncounterLayout.find(cliff,0,0,0,25,true,s->true)==null,"No cliff spawns");
        check(GameplayEncounterLayout.find(flat,0,0,0,25,true,s->false)==null,"No occupied spawns");
        check(GameplayEncounterLayout.find(flat,0,0,0,12,false,s->true)==null&&
              GameplayEncounterLayout.find(flat,Double.NaN,0,0,25,false,s->true)==null,"No near or invalid spawns");
    }

    static int run(){
        checks=0;
        savedSites();pastures();deposits();encounters();
        var search=Map.of(new Cell(0,64,0),STONE,new Cell(0,64,2),IRON,new Cell(0,64,-2),COAL,
                new Cell(1,64,0),"minecraft:deepslate_iron_ore",new Cell(51,64,0),"minecraft:diamond_ore",
                new Cell(-1,64,0),"minecraft:nether_quartz_ore");
        java.util.function.BiPredicate<Cell,String> loaded=(c,name)->true;
        check(GameplayMineralSurvey.find(search,0,64,0,null,loaded).startsWith("Coal ore 1.7 m north"),
                "Survey prefers nearest ore with stable coordinates on tie");
        check(GameplayMineralSurvey.find(search,0,64,0,"iron",loaded).contains("east at 1 64 0. Use a stone pickaxe"),"Deepslate and pick tier");
        check(GameplayMineralSurvey.find(search,0,64,0,"iron",(c,name)->c.x()!=1).startsWith("Iron ore 2.6 m south"),"Skip unloaded cell");
        check(GameplayMineralSurvey.find(search,0,64,0,"stone",loaded).startsWith("Stone 0.9 m southeast"),"Explicit stone survey");
        check(GameplayMineralSurvey.find(search,.5,66,.5,"stone",loaded).contains("below you"),"Vertical bearing");
        check(GameplayMineralSurvey.find(search,0,64,0,"diamond",loaded).startsWith("No diamond"),"No out-of-range result");
        check(GameplayMineralSurvey.find(search,0,64,0,null,(c,name)->false).startsWith("No ore"),"No unconfirmed cached result");
        invalid(()->GameplayMineralSurvey.find(search,0,64,0,"other",loaded));
        for(String id:List.of("minecraft:redstone_ore","minecraft:deepslate_redstone_ore")){
            String dark=id+"[lit=false]",lit=id+"[lit=true]";
            check(GameplayBlocksPalette.supportsBlock(id)&&!GameplayBlocksPalette.supportsState(id)&&
                    !GameplayBlocksPalette.supportsState(id+"[lit=True]"),"Ore requires canonical LIT state");
            for(String name:List.of(dark,lit)){
                var cells=Map.of(new Cell(-1,64,0),name);
                String text=GameplayMineralSurvey.find(cells,.5,64,.5,"redstone",loaded);
                check(text.startsWith("Redstone ore 1.1 m west")&&text.contains("an iron pickaxe")&&
                        GameplayMineralSurvey.find(cells,.5,64,.5,null,loaded).equals(text),"Both redstone varieties can be surveyed lit or dark");
                check(GameplayBlocksPalette.supportsState(name)&&GameplayBlocksPalette.placementMatches(dark,name)&&
                        GameplayBlocksPalette.placementMatches(lit,name),"Accept vanilla redstone ore lighting only");
                for(boolean reopening:List.of(true,false)){
                    check(GameplayBlocksLedger.canReconcileChange(name,dark,reopening)&&
                            GameplayBlocksLedger.canReconcileChange(name,lit,reopening),"Preserve a lighting change");
                    for(String other:List.of(STONE,COAL,"minecraft:redstone_block","minecraft:redstone_lamp[lit=true]",
                            id.equals("minecraft:redstone_ore")?"minecraft:deepslate_redstone_ore[lit=false]":"minecraft:redstone_ore[lit=true]")){
                        check(!GameplayBlocksPalette.placementMatches(name,other)&&
                                !GameplayBlocksLedger.canReconcileChange(other,name,reopening)&&
                                !GameplayBlocksLedger.canReconcileChange(name,other,reopening),"Reject ore substitutions");
                    }
                }
            }
        }
        var flat=new Tile(0,0,(x,z)->64);
        var choices=starter((x,z)->64);
        check(choices.size()==4&&new HashSet<>(choices).size()==4,"Four starter orientations");
        check(choices.get(0).equals(Map.of(
                new Cell(-2,64,2),COAL,new Cell(-1,64,2),STONE,new Cell(0,64,2),STONE,
                new Cell(1,64,2),STONE,new Cell(2,64,2),COAL,new Cell(-1,64,3),IRON,
                new Cell(0,64,3),IRON,new Cell(1,64,3),IRON,new Cell(-1,65,3),STONE)),"Starter footprint");
        check(choices.equals(GameplayMineralLayout.choices(flat,0,0,new UUID(5,6))),"Starter independent of seed");
        immutable(choices::clear);immutable(choices.get(0)::clear);
        for(var shape:choices)check(connected(shape)&&shape.keySet().stream().allMatch(c->GameplayBlocksLedger.allowed(flat,c)),
                "All starter rotations remain connected and admitted");
        var step=starter((x,z)->x==-2&&z==2?63.3:64);
        check(step.size()==4&&step.get(0).size()==9&&connected(step.get(0))&&
                COAL.equals(step.get(0).get(new Cell(-2,63,2)))&&STONE.equals(step.get(0).get(new Cell(-2,64,2))),
                "A lower column is grounded and joined by a face");
        check(starter((x,z)->x==-2&&z==2?62:64).size()==3,"Discard just the disconnected orientation");
        for(double y:new double[]{63.62,64.45,-12.38,-56,313})
            check(starter((x,z)->y).size()==4,"Safe grid fit at "+y);
        for(double y:new double[]{63.619,64.451,-57,314,Double.NaN,Double.POSITIVE_INFINITY})
            check(starter((x,z)->y).isEmpty(),"Unsafe base or cap at "+y);
        var shifted=starter((x,z)->x<=-3&&z<=0?64.25:64.49);
        check(!shifted.isEmpty()&&shifted.get(0).size()==9&&connected(shifted.get(0))&&
                shifted.get(0).keySet().stream().allMatch(c->c.x()<=-3&&c.x()>=-4&&c.z()>=-4&&c.z()<=0),
                "Fit an off-center shelf when every centered edge is unsafe");
        for(int coord:new int[]{1,-1,4,-5,1026,Integer.MAX_VALUE-1})
            check(GameplayMineralLayout.choices(new Tile(coord,0,(x,z)->64),coord,0,WORLD).isEmpty(),"Tile spacing and extent");
        check(GameplayMineralLayout.choices(flat,3,0,WORLD).isEmpty(),"Unadmitted tile");

        // A small shelf at the tile edge is safe. The rest is too steep.
        // No original shape starts at offset -4 or fits elsewhere here.
        var ledge=new Tile(3,0,(x,z)->(z==2&&x>=20&&x<=21||z==3&&x>=21&&x<=22)?64:64.49);
        for(int seed=0;seed<64;seed++){
            var id=new UUID(seed,17);
            var plans=GameplayMineralLayout.choices(ledge,3,0,id);
            var original=GameplayMineralLayout.choices(new Tile(3,0,(x,z)->64),3,0,id).get(0);
            check(plans.size()==1&&plans.get(0).size()==4&&connected(plans.get(0))&&
                    Set.copyOf(plans.get(0).values()).equals(Set.copyOf(original.values()))&&
                    plans.equals(GameplayMineralLayout.choices(ledge,3,0,id)),"Smaller vein keeps its ore on a narrow shelf");
        }
        check(GameplayMineralLayout.choices(new Tile(-3,0,(x,z)->64.5),-3,0,WORLD).isEmpty(),"No safe shelf");
        // Fixed seeds pin both coordinates and both halves of the world ID.
        var east=new Tile(3,0,(x,z)->64);
        check(GameplayMineralLayout.choices(east,3,0,WORLD).get(0).containsValue("minecraft:lapis_ore")&&
                GameplayMineralLayout.choices(east,3,0,new UUID(1,3)).get(0).containsValue("minecraft:gold_ore")&&
                GameplayMineralLayout.choices(east,3,0,new UUID(2,2)).get(0).containsValue(IRON),"World identity selects ore");
        check(GameplayMineralLayout.choices(new Tile(9,0,(x,z)->64),9,0,new UUID(1,36)).get(0).containsValue(IRON),
                "A rare roll at 72 metres uses a common ore");
        var kinds=new HashMap<String,Integer>();
        for(int tx=-30;tx<=30;tx+=3)for(int tz=-30;tz<=30;tz+=3){
            if(tx==0&&tz==0)continue;
            var tile=new Tile(tx,tz,(x,z)->64);
            var plans=GameplayMineralLayout.choices(tile,tx,tz,WORLD);
            check(plans.size()==4&&plans.equals(GameplayMineralLayout.choices(tile,tx,tz,WORLD)),"Stable orientation order");
            String ore=plans.get(0).values().stream().filter(s->!s.equals(STONE)).findFirst().orElseThrow();
            kinds.merge(ore,1,Integer::sum);
            for(var shape:plans)check(shape.size()>=4&&shape.size()<=7&&connected(shape)&&
                    Set.copyOf(shape.values()).equals(Set.of(STONE,ore))&&GameplayBlocksPalette.supportsState(ore)&&
                    shape.keySet().stream().allMatch(c->tile.containsFeet(c.x()+.5,c.z()+.5,.5)&&c.y()>=64&&c.y()<=65),
                    "Bounded, connected cluster with one ore kind");
            if(tx*tx+tz*tz<=81)check(!ore.equals("minecraft:diamond_ore")&&!ore.equals("minecraft:emerald_ore"),"Rare ore too close");
        }
        check(kinds.size()==8,"Every ordinary ore tier represented");
        for(String common:List.of(IRON,COAL,"minecraft:copper_ore"))for(String rare:List.of("minecraft:gold_ore","minecraft:lapis_ore","minecraft:redstone_ore[lit=false]"))
            check(kinds.get(common)>kinds.get(rare)&&kinds.get(rare)>kinds.get("minecraft:diamond_ore")&&
                    kinds.get(rare)>kinds.get("minecraft:emerald_ore"),"Ore frequency tiers");
        return checks;
    }
}

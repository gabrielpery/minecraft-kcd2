package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayBlocksLedger.Cell;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

/** Read-only survey of already loaded, owned Minecraft blocks. Coordinates
 * in KCD2 and Minecraft agree on east (+X) and north (Minecraft -Z). */
public final class GameplayMineralSurvey {
    public static final List<String> KINDS=List.of("stone","coal","iron","copper","gold","lapis","redstone","diamond","emerald",
            "sand","red_sand","gravel");
    private static final Set<String> PLAIN=Set.of("stone","sand","red_sand","gravel");
    private static final String[] BEARINGS={"east","southeast","south","southwest","west","northwest","north","northeast"};
    private static final int REACH=48;
    private static final Map<String,String> MINERALS;
    static {
        var names=new java.util.HashMap<String,String>();
        for(String name:PLAIN)names.put("minecraft:"+name,name);
        for(String kind:KINDS){
            if(PLAIN.contains(kind))continue;
            if(kind.equals("redstone")){
                for(String ore:GameplayBlocksPalette.REDSTONE_ORES.keySet())names.put(ore,kind);
                continue;
            }
            names.put("minecraft:"+kind+"_ore",kind);
            names.put("minecraft:deepslate_"+kind+"_ore",kind);
        }
        MINERALS=Map.copyOf(names);
    }
    private GameplayMineralSurvey(){}

    static String find(Map<Cell,String> cells,double x,double y,double z,String filter,BiPredicate<Cell,String> current){
        if(filter!=null&&!KINDS.contains(filter))throw new IllegalArgumentException("Unknown mineral");
        Cell closest=null;String kind=null;
        double nearest=REACH*REACH;
        for(var entry:cells.entrySet()){
            Cell c=entry.getKey();double dx=c.x()+.5-x,dy=c.y()+.5-y,dz=c.z()+.5-z;
            double d=dx*dx+dy*dy+dz*dz;
            if(!(d<=nearest)||d==nearest&&closest!=null&&c.compareTo(closest)>=0)continue;
            String name=entry.getValue(),candidate=MINERALS.get(name);
            if(candidate==null||(filter==null?PLAIN.contains(candidate):!filter.equals(candidate))||
                    !current.test(c,name))continue;
            nearest=d;kind=candidate;closest=c;
        }
        if(closest==null)return "No "+(filter==null?"ore":label(filter))+" loaded within "+REACH+" m. Explore farther and try again.";
        double dx=closest.x()+.5-x,dz=closest.z()+.5-z;
        String where=dx*dx+dz*dz<.25?(closest.y()+.5>y?"above you":"below you"):
                BEARINGS[Math.floorMod((int)Math.round(Math.atan2(dz,dx)*4/Math.PI),8)];
        String name=label(kind);
        return String.format(Locale.ROOT,"%s %.1f m %s at %d %d %d. Use %s.",
                Character.toUpperCase(name.charAt(0))+name.substring(1),Math.sqrt(nearest),where,
                closest.x(),closest.y(),closest.z(),switch(kind){
                    case "sand","red_sand","gravel"->"a shovel or your hand";
                    case "stone","coal"->"a wooden pickaxe or better";
                    case "iron","copper","lapis"->"a stone pickaxe or better";
                    default->"an iron pickaxe or better";
                });
    }
    private static String label(String kind){return PLAIN.contains(kind)?kind.replace('_',' '):kind+" ore";}
}

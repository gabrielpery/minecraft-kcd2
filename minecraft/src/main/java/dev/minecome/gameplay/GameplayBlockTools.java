package dev.minecome.gameplay;

import java.util.HashMap;
import java.util.Map;

/** Exact single use transitions. Minecraft owns interaction, wear, drops,
 * stats and block updates. This table only identifies the expected result
 * of a server-admitted click, never a general permission to change a cell.
 * Pinned Yarn 1.21.1+build.3 AxeItem.tryStrip/getStrippedState,
 * HoneycombItem.getWaxedState, ShovelItem.PATH_STATES. */
final class GameplayBlockTools {
    enum Tool { AXE, SHOVEL, HONEYCOMB, IGNITER }
    enum Kind { STRIP, PATH, WAX, UNWAX, SCRAPE, LIGHT, EXTINGUISH }
    record Change(Kind kind,String after){}
    private static final Map<String,Change> AXE, WAX;
    static {
        var axe=new HashMap<String,Change>();
        var wax=new HashMap<String,Change>();
        for(String id:GameplayBlocksPalette.blockIds()){
            if(!id.startsWith("minecraft:"))continue;
            String stripped="minecraft:stripped_"+id.substring("minecraft:".length());
            if(GameplayBlocksPalette.supportsState(stripped+"[axis=y]"))
                axe.put(id,new Change(Kind.STRIP,stripped));
        }
        // All five solid forms copy every property (stair corner, facing,
        // half, slab type and waterlogged). Doors have a second cell and
        // trapdoors have their own interaction, so neither is accepted here.
        var ids=new HashMap<GameplayBlocksPalette.Copper,String>();
        GameplayBlocksPalette.COPPER.forEach((id,form)->ids.put(form,id));
        GameplayBlocksPalette.COPPER.forEach((id,from)->{
            String bare=ids.get(new GameplayBlocksPalette.Copper(from.form(),from.weather(),false));
            if(from.waxed()){
                wax.put(bare,new Change(Kind.WAX,id));
                axe.put(id,new Change(Kind.UNWAX,bare));
            }else if(from.weather()>0){
                String previous=ids.get(new GameplayBlocksPalette.Copper(from.form(),from.weather()-1,false));
                axe.put(id,new Change(Kind.SCRAPE,previous));
            }
        });
        AXE=Map.copyOf(axe);WAX=Map.copyOf(wax);
    }

    // The controller passes the main hand only. AxeItem.shouldCancelStripAttempt
    // lets the offhand shield win until the player cancels interaction.
    static boolean axeTakesPriority(boolean shield,boolean cancelInteraction){
        return !shield||cancelInteraction;
    }
    static Change use(Tool tool,String state){
        if(tool==null||!GameplayBlocksPalette.supportsState(state))return null;
        if(tool==Tool.IGNITER||tool==Tool.SHOVEL&&GameplayCampfires.supported(state)){
            boolean light=tool==Tool.IGNITER;
            var after=GameplayCampfires.toggle(state,light);
            return after==null?null:new Change(light?Kind.LIGHT:Kind.EXTINGUISH,after);
        }
        if(tool==Tool.SHOVEL)return GameplayCrops.DIRT.equals(state)||GameplayCrops.COARSE.equals(state)||GameplayCrops.GRASS.equals(state)
                ?new Change(Kind.PATH,GameplayCrops.PATH):null;
        int i=state.indexOf('[');
        String id=i<0?state:state.substring(0,i);
        Change edit=(tool==Tool.AXE?AXE:WAX).get(id);
        if(edit==null||i<0)return edit;
        String result=edit.after()+state.substring(i);
        return GameplayBlocksPalette.supportsState(result)?new Change(edit.kind(),result):null;
    }
    private GameplayBlockTools(){}
}

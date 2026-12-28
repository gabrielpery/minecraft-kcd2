package dev.minecome.gameplay;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Exact item IDs and block states for validating saved storage before registry startup. */
public final class GameplayPortableStorage {
    static final String ENDER_CHEST="minecraft:ender_chest";
    static final String SHULKER_BOX="minecraft:shulker_box";
    static final Set<String> ITEMS;
    private enum Kind { ENDER, SHULKER }
    private static final Map<String,Kind> STATES;

    private GameplayPortableStorage(){}
    static {
        // Yarn 1.21.1+build.3 ShulkerBoxBlock.get(DyeColor) (0..199)
        // includes the undyed box for null and all sixteen dyed boxes.
        var ids=new HashSet<String>();
        ids.add(SHULKER_BOX);
        for(String color:List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
                "light_gray","cyan","purple","blue","brown","green","red","black"))
            ids.add("minecraft:"+color+"_shulker_box");
        var states=new HashMap<String,Kind>();
        // ShulkerBoxBlock.getPlacementState (0..17) takes the clicked side.
        // appendProperties (0..15) registers only FacingBlock.FACING.
        for(String id:ids)for(String side:List.of("north","south","east","west","up","down"))
            states.put(id+"[facing="+side+"]",Kind.SHULKER);

        // EnderChestBlock.appendProperties (0..21) and <clinit> (11..20)
        // declare horizontal facing and waterlogging. Play admits dry chests only.
        ids.add(ENDER_CHEST);
        for(String side:List.of("north","south","east","west"))
            states.put(ENDER_CHEST+"[facing="+side+",waterlogged=false]",Kind.ENDER);
        ITEMS=Set.copyOf(ids);
        STATES=Map.copyOf(states);
    }
    private static Kind kind(String state){return state==null?null:STATES.get(state);}
    public static boolean enderChest(String state){return kind(state)==Kind.ENDER;}
    public static boolean shulker(String state){return kind(state)==Kind.SHULKER;}
    public static boolean supported(String state){return kind(state)!=null;}
    public static boolean shulkerItem(String id){return id!=null&&!ENDER_CHEST.equals(id)&&ITEMS.contains(id);}
}

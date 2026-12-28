package dev.minecome.gameplay;

import java.util.*;

/** Bounded world-rendered palette: solid cubes, workstations, containers and dry shapes.
 * State names are canonical and validated without initializing Minecraft registries,
 * so saved ownership validation also runs in the offline protocol tests.
 */
public final class GameplayBlocksPalette {
    // Yarn 1.21.1+build.3 LadderBlock.appendProperties and getPlacementState.
    // The captured world has no water authority. Keep the dry orientations.
    private static final Set<String> LADDERS=Set.of(
            "minecraft:ladder[facing=north,waterlogged=false]",
            "minecraft:ladder[facing=south,waterlogged=false]",
            "minecraft:ladder[facing=east,waterlogged=false]",
            "minecraft:ladder[facing=west,waterlogged=false]");
    private static final Set<String> PLAIN;
    private static final Set<String> AXIS;
    private static final Set<String> SLABS;
    private static final Set<String> STAIRS;
    private static final Set<String> FENCES;
    private static final Set<String> PANES=Set.of("minecraft:glass_pane","minecraft:iron_bars");
    private static final Set<String> WALLS;
    private static final Set<String> SLAB_SUFFIXES=Set.of("[type=bottom,waterlogged=false]","[type=top,waterlogged=false]","[type=double,waterlogged=false]");
    private static final Set<String> STAIR_SUFFIXES;
    private static final Set<String> CONNECTION_SUFFIXES;
    private static final Set<String> WALL_SUFFIXES;
    private static final Set<String> FURNACE_IDS=Set.of("minecraft:furnace","minecraft:blast_furnace","minecraft:smoker");
    private static final Set<String> FURNACE_STATES;
    private static final String HOPPER="minecraft:hopper";
    private static final Map<String,String> HOPPER_FACING;
    private static final String BREWING="minecraft:brewing_stand";
    private static final Set<String> BREWING_STATES;
    private static final Set<String> BARREL_STATES;
    private static final Set<String> GRINDSTONE_STATES;
    private static final String LEVER="minecraft:lever";
    private static final Set<String> SWITCH_IDS;
    private static final Map<String,String> SWITCH_TOGGLES;
    private static final String REPEATER="minecraft:repeater";
    private record Gate(String facing,int delay){}
    private static final Map<String,Gate> REPEATERS;
    private static final String WIRE="minecraft:redstone_wire";
    private static final Set<String> WIRE_STATES;
    private static final Map<String,String> WIRE_TOGGLES;
    private static final Set<String> LAMP_STATES=Set.of("minecraft:redstone_lamp[lit=false]","minecraft:redstone_lamp[lit=true]");
    private static final List<String> ANVIL_IDS=List.of("minecraft:anvil","minecraft:chipped_anvil","minecraft:damaged_anvil");
    private static final Map<String,String> ANVIL_WEAR;
    static {
        var plain=new HashSet<String>();
        for(var name:List.of("stone","cobblestone","dirt","coarse_dirt","granite","polished_granite",
                "diorite","polished_diorite","andesite","polished_andesite","bricks","stone_bricks",
                "mossy_stone_bricks","cracked_stone_bricks","chiseled_stone_bricks","sandstone",
                "cut_sandstone","chiseled_sandstone","smooth_sandstone","red_sandstone","cut_red_sandstone",
                "chiseled_red_sandstone","smooth_red_sandstone","iron_block","gold_block","diamond_block",
                "emerald_block","lapis_block","coal_block","netherite_block","quartz_block","redstone_block",
                "chiseled_quartz_block","smooth_quartz","obsidian","crafting_table","smithing_table"))plain.add("minecraft:"+name);
        // Minecraft 1.21.1 blockstates/enchanting_table.json and bookshelf.json
        // each have one property-free variant. Only the regular bookshelf occurs
        // in data/minecraft/tags/block/enchantment_power_provider.json.
        plain.add("minecraft:enchanting_table");
        plain.add("minecraft:bookshelf");
        plain.add("minecraft:glass");
        for(var wood:List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry",
                "bamboo","crimson","warped"))plain.add("minecraft:"+wood+"_planks");
        for(var color:List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
                "light_gray","cyan","purple","blue","brown","green","red","black")){
            plain.add("minecraft:"+color+"_wool");plain.add("minecraft:"+color+"_concrete");
        }
        PLAIN=Set.copyOf(plain);var axis=new HashSet<String>();
        for(var wood:List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry")){
            axis.add("minecraft:"+wood+"_log");axis.add("minecraft:stripped_"+wood+"_log");
        }
        AXIS=Set.copyOf(axis);
        var slab=new HashSet<String>();var stair=new HashSet<String>();
        for(var material:List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry",
                "bamboo","crimson","warped","stone","cobblestone","granite","polished_granite","diorite",
                "polished_diorite","andesite","polished_andesite","brick","stone_brick","mossy_stone_brick",
                "sandstone","smooth_sandstone","red_sandstone","smooth_red_sandstone","quartz","smooth_quartz")){
            slab.add("minecraft:"+material+"_slab");stair.add("minecraft:"+material+"_stairs");
        }
        slab.add("minecraft:cut_sandstone_slab");slab.add("minecraft:cut_red_sandstone_slab");
        SLABS=Set.copyOf(slab);STAIRS=Set.copyOf(stair);
        // Inspected pinned Yarn1.21.1+build.3 SlabBlock/StairsBlock appendProperties
        // and their enums; stateName serializes these properties alphabetically.
        // Evidence: runtime/evidence/block-shapes-source-20261106.
        var stairSuffixes=new HashSet<String>();
        for(var facing:List.of("north","south","east","west"))for(var half:List.of("bottom","top"))
            for(var shape:List.of("straight","inner_left","inner_right","outer_left","outer_right"))
                stairSuffixes.add("[facing="+facing+",half="+half+",shape="+shape+",waterlogged=false]");
        STAIR_SUFFIXES=Set.copyOf(stairSuffixes);
        var fences=new HashSet<String>();
        for(var wood:List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry",
                "bamboo","crimson","warped"))fences.add("minecraft:"+wood+"_fence");
        fences.add("minecraft:nether_brick_fence");FENCES=Set.copyOf(fences);
        var walls=new HashSet<String>();
        for(var material:List.of("cobblestone","mossy_cobblestone","brick","granite","diorite","andesite",
                "stone_brick","mossy_stone_brick","sandstone","red_sandstone"))walls.add("minecraft:"+material+"_wall");
        WALLS=Set.copyOf(walls);
        // Yarn 1.21.1+build.3 PaneBlock extends HorizontalConnectingBlock.
        // Panes and iron bars have the same four dry direction flags as
        // fences, but Minecraft supplies their own collision and cutout model.
        // Pinned FenceBlock/WallBlock appendProperties, WallShape names and
        // neighbor updates inspected in runtime/evidence/connected-shapes-source-20261106.
        // stateName uses alphabetical ordering; all vanilla dry connections,
        // including wall post changes, must survive neighbor updates and saves.
        var connectionSuffixes=new HashSet<String>();var wallSuffixes=new HashSet<String>();
        for(var east:List.of(false,true))for(var north:List.of(false,true))
            for(var south:List.of(false,true))for(var west:List.of(false,true))
                connectionSuffixes.add("[east="+east+",north="+north+",south="+south+",waterlogged=false,west="+west+"]");
        for(var east:List.of("none","low","tall"))for(var north:List.of("none","low","tall"))
            for(var south:List.of("none","low","tall"))for(var up:List.of(false,true))
                for(var west:List.of("none","low","tall"))
                    wallSuffixes.add("[east="+east+",north="+north+",south="+south+",up="+up+",waterlogged=false,west="+west+"]");
        CONNECTION_SUFFIXES=Set.copyOf(connectionSuffixes);WALL_SUFFIXES=Set.copyOf(wallSuffixes);
        // Pinned AbstractFurnaceBlock appends only horizontal FACING and LIT;
        // its block entity changes LIT while retaining orientation and inventory.
        // Source: runtime/evidence/furnace-source-20261108/.
        var furnaces=new HashSet<String>();
        for(var id:FURNACE_IDS)for(var facing:List.of("north","south","east","west"))for(var lit:List.of(false,true))
            furnaces.add(id+"[facing="+facing+",lit="+lit+"]");
        FURNACE_STATES=Set.copyOf(furnaces);
        // Yarn 1.21.1+build.3 BrewingStandBlock.appendProperties and
        // BrewingStandBlockEntity.tick mirror the three occupied bottle slots.
        var stands=new HashSet<String>();
        for(int bits=0;bits<8;bits++)stands.add(BREWING+"[has_bottle_0="+((bits&1)!=0)+
                ",has_bottle_1="+((bits&2)!=0)+",has_bottle_2="+((bits&4)!=0)+"]");
        BREWING_STATES=Set.copyOf(stands);
        // Yarn 1.21.1+build.3 HopperBlock.getPlacementState directs a
        // vertical click down and a side click into the clicked face.
        // onBlockAdded and neighborUpdate can change ENABLED immediately.
        var hoppers=new HashMap<String,String>();
        for(var facing:List.of("north","south","east","west","down"))for(boolean enabled:List.of(true,false))
            hoppers.put(HOPPER+"[enabled="+enabled+",facing="+facing+"]",facing);
        HOPPER_FACING=Map.copyOf(hoppers);
        // Pinned BarrelBlock uses all six FACING directions and OPEN. Its
        // viewer manager changes only OPEN; rendering is the ordinary MODEL
        // path, and the actual 27-slot block entity owns inventory and drops.
        // Source: runtime/evidence/barrel-source-20261117/.
        var barrels=new HashSet<String>();
        for(var facing:List.of("north","south","east","west","up","down"))for(var open:List.of(false,true))
            barrels.add("minecraft:barrel[facing="+facing+",open="+open+"]");
        BARREL_STATES=Set.copyOf(barrels);
        // Yarn 1.21.1+build.3 AnvilBlock.appendProperties/getLandingState and
        // AnvilScreenHandler.onTakeOutput. Each wear step preserves FACING.
        var wear=new HashMap<String,String>();
        for(var facing:List.of("north","south","east","west")){
            var suffix="[facing="+facing+"]";
            for(int i=0;i<ANVIL_IDS.size();i++)
                wear.put(ANVIL_IDS.get(i)+suffix,i+1<ANVIL_IDS.size()?ANVIL_IDS.get(i+1)+suffix:"minecraft:air");
        }
        ANVIL_WEAR=Map.copyOf(wear);
        // Yarn 1.21.1+build.3 GrindstoneBlock.appendProperties and
        // WallMountedBlock.getPlacementState. Canonical property order.
        var grindstones=new HashSet<String>();
        for(var face:List.of("floor","wall","ceiling"))for(var facing:List.of("north","south","east","west"))
            grindstones.add("minecraft:grindstone[face="+face+",facing="+facing+"]");
        GRINDSTONE_STATES=Set.copyOf(grindstones);
        // Yarn 1.21.1+build.3 ButtonBlock and LeverBlock.appendProperties
        // expose the same FACE, FACING and POWERED properties.
        var switches=new HashSet<String>();
        switches.add(LEVER);
        for(var material:List.of("stone","polished_blackstone","oak","spruce","birch","jungle","acacia",
                "dark_oak","mangrove","cherry","bamboo","crimson","warped"))
            switches.add("minecraft:"+material+"_button");
        SWITCH_IDS=Set.copyOf(switches);
        var toggles=new HashMap<String,String>();
        for(var id:switches)for(var face:List.of("floor","wall","ceiling"))for(var facing:List.of("north","south","east","west")){
            String prefix=id+"[face="+face+",facing="+facing+",powered=";
            toggles.put(prefix+"false]",prefix+"true]");
            toggles.put(prefix+"true]",prefix+"false]");
        }
        SWITCH_TOGGLES=Map.copyOf(toggles);
        // Yarn 1.21.1+build.3 RedstoneWireBlock.appendProperties, WireConnection.
        // Neighbors can change all four arms while a signal changes POWER.
        var connections=List.of("none","side","up");
        var wires=new HashSet<String>();
        var shapes=new HashMap<String,String>();
        for(int power=0;power<=15;power++){
            for(var east:connections)for(var north:connections)for(var south:connections)for(var west:connections)
                wires.add(wire(east,north,power,south,west));
            var dot=wire("none","none",power,"none","none");
            var cross=wire("side","side",power,"side","side");
            shapes.put(dot,cross);shapes.put(cross,dot);
        }
        WIRE_STATES=Set.copyOf(wires);WIRE_TOGGLES=Map.copyOf(shapes);
        // Yarn 1.21.1+build.3 RepeaterBlock.appendProperties (0..33).
        // Power and lock follow scheduled neighbour updates. Neither
        // changes the placed direction or the player's delay setting.
        var gates=new HashMap<String,Gate>();
        for(var facing:List.of("north","south","east","west"))for(int delay=1;delay<=4;delay++){
            var gate=new Gate(facing,delay);
            for(boolean locked:List.of(false,true))for(boolean powered:List.of(false,true))
                gates.put(REPEATER+"[delay="+delay+",facing="+facing+",locked="+locked+",powered="+powered+"]",gate);
        }
        REPEATERS=Map.copyOf(gates);
    }
    private static String wire(String east,String north,int power,String south,String west){
        return WIRE+"[east="+east+",north="+north+",power="+power+",south="+south+",west="+west+"]";
    }
    private GameplayBlocksPalette(){}
    public static boolean supportsBlock(String id){return id!=null&&(GameplayChests.ITEMS.contains(id)||GameplayLights.ITEMS.contains(id)||id.equals("minecraft:ladder")||GameplayHinges.IDS.contains(id)||SWITCH_IDS.contains(id)||id.equals(WIRE)||id.equals(REPEATER)||id.equals("minecraft:redstone_lamp")||HOPPER.equals(id)||BREWING.equals(id)||FURNACE_IDS.contains(id)||ANVIL_IDS.contains(id)||id.equals("minecraft:grindstone")||id.equals("minecraft:barrel")||id.equals("minecraft:tnt")||PLAIN.contains(id)||AXIS.contains(id)||SLABS.contains(id)||STAIRS.contains(id)||FENCES.contains(id)||PANES.contains(id)||WALLS.contains(id));}
    public static boolean supportsState(String state){
        if(state==null)return false;if(PLAIN.contains(state)||GameplayChests.supported(state)||GameplayLights.supported(state)||ladderState(state)||GameplayHinges.supported(state)||switchState(state)||wireState(state)||repeaterState(state)||lampState(state)||hopperState(state)||brewingState(state)||furnaceState(state)||barrelState(state)||anvilState(state)||grindstoneState(state)||tntState(state))return true;
        for(var value:List.of("x","y","z")){
            var suffix="[axis="+value+"]";
            if(state.endsWith(suffix)&&AXIS.contains(state.substring(0,state.length()-suffix.length())))return true;
        }
        int properties=state.indexOf('[');
        if(properties>0){var block=state.substring(0,properties);var suffix=state.substring(properties);
            return SLABS.contains(block)&&SLAB_SUFFIXES.contains(suffix)||STAIRS.contains(block)&&STAIR_SUFFIXES.contains(suffix)||
                (FENCES.contains(block)||PANES.contains(block))&&CONNECTION_SUFFIXES.contains(suffix)||WALLS.contains(block)&&WALL_SUFFIXES.contains(suffix);}
        return false;
    }
    static boolean ladderState(String state){return state!=null&&LADDERS.contains(state);}
    static boolean hopperState(String state){return state!=null&&HOPPER_FACING.containsKey(state);}
    static boolean sameHopper(String before,String after){
        return hopperState(before)&&after!=null&&HOPPER_FACING.get(before).equals(HOPPER_FACING.get(after));
    }
    static boolean brewingState(String state){return state!=null&&BREWING_STATES.contains(state);}
    public static boolean furnaceState(String state){return state!=null&&FURNACE_STATES.contains(state);}
    public static boolean barrelState(String state){return state!=null&&BARREL_STATES.contains(state);}
    public static boolean grindstoneState(String state){return state!=null&&GRINDSTONE_STATES.contains(state);}
    static boolean switchState(String state){return state!=null&&SWITCH_TOGGLES.containsKey(state);}
    public static boolean buttonState(String state){return switchState(state)&&!state.startsWith(LEVER+"[");}
    static boolean leverState(String state){return switchState(state)&&state.startsWith(LEVER+"[");}
    static boolean switchToggle(String before,String after){return before!=null&&after!=null&&after.equals(SWITCH_TOGGLES.get(before));}
    static boolean repeaterState(String state){return state!=null&&REPEATERS.containsKey(state);}
    static boolean sameRepeater(String before,String after){
        var gate=before==null?null:REPEATERS.get(before);
        return gate!=null&&after!=null&&gate.equals(REPEATERS.get(after));
    }
    // RepeaterBlock.getPlacementState reads LOCKED from side power each
    // time. Re-evaluating the same click may change that one bit. Delay,
    // direction, and non-repeater placement requests remain exact.
    static boolean samePlacementRequest(String expected,String candidate){
        return expected!=null&&(expected.equals(candidate)||
                sameRepeater(expected,candidate)&&expected.endsWith(",powered=false]")&&candidate.endsWith(",powered=false]"));
    }
    static boolean repeaterCycle(String before,String after){
        var a=before==null?null:REPEATERS.get(before);
        var b=after==null?null:REPEATERS.get(after);
        return a!=null&&b!=null&&a.facing().equals(b.facing())&&b.delay()==a.delay()%4+1;
    }
    static boolean circuitUse(String state){return GameplayHinges.manual(state)||switchState(state)||wireState(state)||repeaterState(state);}
    static boolean wireState(String state){return state!=null&&WIRE_STATES.contains(state);}
    static boolean wireShapeEditable(String state){return state!=null&&WIRE_TOGGLES.containsKey(state);}
    static boolean wireToggle(String before,String after){return before!=null&&after!=null&&after.equals(WIRE_TOGGLES.get(before));}
    /** A button can release after dispatch but before lamp placement. Wire
     * can also change power and connections upon placement. The client must
     * still agree with the exact state observed on the server. */
    static boolean placementMatches(String predicted,String actual){
        return predicted!=null&&(predicted.equals(actual)||wireState(predicted)&&wireState(actual)||
                sameHopper(predicted,actual)||GameplayHinges.placement(predicted,actual)||GameplayLights.powerChange(predicted,actual)||sameRepeater(predicted,actual)||lampState(predicted)&&lampState(actual));
    }
    /** Used on already validated states to distinguish shape changes from substitutions. */
    static String windowKind(String state){
        if("minecraft:glass".equals(state))return state;
        if(state.startsWith("minecraft:glass_pane["))return "minecraft:glass_pane";
        if(state.startsWith("minecraft:iron_bars["))return "minecraft:iron_bars";
        return null;
    }
    static boolean lampState(String state){return state!=null&&LAMP_STATES.contains(state);}
    public static boolean anvilState(String state){return state!=null&&ANVIL_WEAR.containsKey(state);}
    public static boolean anvilWear(String before,String after){
        return before!=null&&after!=null&&after.equals(ANVIL_WEAR.get(before));
    }
    /** Normal vanilla placed TNT. Command-only unstable mining ignition is not admitted. */
    public static boolean tntState(String state){return "minecraft:tnt[unstable=false]".equals(state);}
    /** Only vanilla burn-state changes may reconcile a persisted furnace. */
    public static boolean sameFurnace(String before,String after){
        return furnaceState(before)&&furnaceState(after)&&before.substring(0,before.indexOf(",lit=")).equals(after.substring(0,after.indexOf(",lit=")));
    }
    /** Opening/closing never changes barrel orientation or inventory ownership. */
    public static boolean sameBarrel(String before,String after){
        return barrelState(before)&&barrelState(after)&&before.substring(0,before.indexOf(",open=")).equals(after.substring(0,after.indexOf(",open=")));
    }
    public static boolean containerState(String state){return furnaceState(state)||hopperState(state)||barrelState(state)||brewingState(state)||GameplayChests.supported(state);}
    /** The enchanting table keeps an entity, but its two slots belong to the open handler. */
    static boolean requiresBlockEntity(String state){return "minecraft:enchanting_table".equals(state)||containerState(state);}
    public static boolean sameContainer(String before,String after){return sameFurnace(before,after)||sameHopper(before,after)||sameBarrel(before,after)||brewingState(before)&&brewingState(after);}
    public static Set<String> blockIds(){var all=new TreeSet<>(PLAIN);all.addAll(AXIS);all.addAll(SLABS);all.addAll(STAIRS);all.addAll(FENCES);all.addAll(PANES);all.addAll(GameplayHinges.IDS);all.addAll(WALLS);all.addAll(FURNACE_IDS);all.add(BREWING);all.addAll(ANVIL_IDS);all.addAll(SWITCH_IDS);all.addAll(GameplayChests.ITEMS);all.addAll(GameplayLights.ITEMS);all.add("minecraft:ladder");all.add(WIRE);all.add(REPEATER);all.add("minecraft:redstone_lamp");all.add("minecraft:grindstone");all.add(HOPPER);all.add("minecraft:barrel");all.add("minecraft:tnt");return Collections.unmodifiableSet(all);}
}

package dev.minecome.gameplay;

import java.util.*;

/** Bounded world-rendered palette: solid cubes, workstations, containers and dry shapes.
 * State names are canonical and validated without initializing Minecraft registries,
 * so saved ownership validation also runs in the offline protocol tests.
 */
public final class GameplayBlocksPalette {
    // Yarn 1.21.1+build.3 LadderBlock.appendProperties and getPlacementState.
    // Keep dry orientations. Free water is handled separately from waterlogging.
    private static final Set<String> LADDERS=Set.of(
            "minecraft:ladder[facing=north,waterlogged=false]",
            "minecraft:ladder[facing=south,waterlogged=false]",
            "minecraft:ladder[facing=east,waterlogged=false]",
            "minecraft:ladder[facing=west,waterlogged=false]");
    // Minecraft 1.21.1 Yarn build 3 Blocks, PillarBlock, HayBlock and
    // GlazedTerracottaBlock. The connected fixture cross-checks each of
    // these families against the actual registered item and dry states.
    private static final List<String> WOODS=List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry");
    private static final Set<String> AXIS_SUFFIXES=Set.of("[axis=x]","[axis=y]","[axis=z]");
    private static final Set<String> GLAZED;
    private static final Set<String> CARPETS,PLATE_ITEMS;
    private static final Map<String,String> PLATES;
    private static final Set<String> HORIZONTAL_SUFFIXES=Set.of("[facing=north]","[facing=south]","[facing=east]","[facing=west]");
    record Copper(String form,int weather,boolean waxed){}
    static final Map<String,Copper> COPPER;
    private static final Set<String> PLAIN;
    private static final Set<String> AXIS;
    private static final Set<String> SLABS;
    private static final Set<String> STAIRS;
    private static final Set<String> FENCES;
    private static final Set<String> PANES;
    private static final Set<String> WALLS;
    // Yarn 1.21.1+build.3 SlabBlock.canFillWithFluid (2..27) rejects DOUBLE.
    private static final Set<String> SLAB_SUFFIXES=Set.of("[type=bottom,waterlogged=false]","[type=top,waterlogged=false]",
            "[type=bottom,waterlogged=true]","[type=top,waterlogged=true]","[type=double,waterlogged=false]");
    private static final Set<String> STAIR_SUFFIXES;
    private static final Set<String> CONNECTION_SUFFIXES;
    private static final Set<String> WALL_SUFFIXES;
    private static final Set<String> FURNACE_IDS=Set.of("minecraft:furnace","minecraft:blast_furnace","minecraft:smoker");
    private static final Set<String> FURNACE_STATES;
    private static final String HOPPER="minecraft:hopper";
    private static final Map<String,String> HOPPER_FACING;
    private static final String OBSERVER="minecraft:observer",DROPPER="minecraft:dropper";
    // Yarn 1.21.1+build.3 ObserverBlock.appendProperties (0..21) and
    // scheduledTick (0..75) change POWERED without rotating the sensor.
    private static final Map<String,String> OBSERVER_FACING=directionalStates(OBSERVER,"powered");
    // DropperBlock inherits DispenserBlock.appendProperties (0..21) and
    // neighborUpdate (0..113). DropperBlockEntity.<init> (0..9) uses DROPPER.
    private static final Map<String,String> DROPPER_FACING=directionalStates(DROPPER,"triggered");
    private static final String BREWING="minecraft:brewing_stand";
    private static final Set<String> BREWING_STATES;
    private static final Set<String> BARREL_STATES;
    // Yarn 1.21.1+build.3 StonecutterBlock.appendProperties uses HORIZONTAL_FACING.
    private static final Set<String> STONECUTTER_STATES=Set.of(
            "minecraft:stonecutter[facing=north]","minecraft:stonecutter[facing=south]",
            "minecraft:stonecutter[facing=east]","minecraft:stonecutter[facing=west]");
    private static final Set<String> GRINDSTONE_STATES;
    private static final String LEVER="minecraft:lever";
    private static final Set<String> SWITCH_IDS;
    private static final Map<String,String> SWITCH_TOGGLES;
    private static final String COMPARATOR="minecraft:comparator";
    private record Compare(String facing,String mode){}
    private static final Map<String,Compare> COMPARATORS;
    private static final String REPEATER="minecraft:repeater";
    private record Gate(String facing,int delay){}
    private static final Map<String,Gate> REPEATERS;
    private static final String WIRE="minecraft:redstone_wire";
    private static final Set<String> WIRE_STATES;
    private static final Map<String,String> WIRE_TOGGLES;
    // Yarn 1.21.1+build.3 RedstoneOreBlock.light and randomTick
    // change only LIT, for both the stone and deepslate ore.
    static final String REDSTONE_ORE="minecraft:redstone_ore",DEEP_REDSTONE_ORE="minecraft:deepslate_redstone_ore";
    static final Map<String,String> REDSTONE_ORES=Map.of(
            REDSTONE_ORE+"[lit=false]",REDSTONE_ORE,REDSTONE_ORE+"[lit=true]",REDSTONE_ORE,
            DEEP_REDSTONE_ORE+"[lit=false]",DEEP_REDSTONE_ORE,DEEP_REDSTONE_ORE+"[lit=true]",DEEP_REDSTONE_ORE);
    // Yarn 1.21.1+build.3 TargetBlock.appendProperties uses only
    // Properties.POWER. trigger and scheduledTick own pulses and reset.
    private static final String TARGET="minecraft:target";
    private static final Set<String> TARGET_STATES=java.util.stream.IntStream.rangeClosed(0,15)
            .mapToObj(power->TARGET+"[power="+power+"]").collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final Set<String> LAMP_STATES=Set.of("minecraft:redstone_lamp[lit=false]","minecraft:redstone_lamp[lit=true]");
    // ColoredFallingBlock has one state for each of these three blocks.
    private static final Set<String> GRANULAR=Set.of("minecraft:sand","minecraft:red_sand","minecraft:gravel");
    private static final Map<String,String> POWDER_CONCRETE;
    private static final List<String> ANVIL_IDS=List.of("minecraft:anvil","minecraft:chipped_anvil","minecraft:damaged_anvil");
    private static final Map<String,String> ANVIL_WEAR;
    static {
        // Yarn 1.21.1+build.3 PointOfInterestTypes 97..100 maps this
        // property-free table to FLETCHER. FletchingTableBlock.onUse
        // 0..3 returns PASS, so the table itself opens no crafting menu.
        var plain=new HashSet<String>();
        for(var name:List.of("stone","cobblestone","dirt","coarse_dirt","granite","polished_granite",
                "diorite","polished_diorite","andesite","polished_andesite","bricks","stone_bricks",
                "mossy_stone_bricks","cracked_stone_bricks","chiseled_stone_bricks","sandstone",
                "cut_sandstone","chiseled_sandstone","smooth_sandstone","red_sandstone","cut_red_sandstone",
                "chiseled_red_sandstone","smooth_red_sandstone","iron_block","gold_block","diamond_block",
                "emerald_block","lapis_block","coal_block","netherite_block","quartz_block","redstone_block",
                "chiseled_quartz_block","smooth_quartz","obsidian","crafting_table","fletching_table","smithing_table"))plain.add("minecraft:"+name);
        // Minecraft 1.21.1 blockstates/enchanting_table.json and bookshelf.json
        // each have one property-free variant. Only the regular bookshelf occurs
        // in data/minecraft/tags/block/enchantment_power_provider.json.
        plain.addAll(GRANULAR);
        plain.add("minecraft:enchanting_table");
        plain.add("minecraft:bookshelf");
        plain.add("minecraft:glass");plain.add("minecraft:tinted_glass");
        var panes=new HashSet<String>(List.of("minecraft:glass_pane","minecraft:iron_bars"));
        for(var wood:List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry",
                "bamboo","crimson","warped"))plain.add("minecraft:"+wood+"_planks");
        for(String name:List.of("smooth_stone","mossy_cobblestone","terracotta","clay","calcite","mud_bricks",
                "packed_mud","dripstone_block","dried_kelp_block","snow_block","packed_ice","blue_ice","honeycomb_block",
                "slime_block","bamboo_mosaic","prismarine","prismarine_bricks","dark_prismarine","sea_lantern",
                "tuff","polished_tuff","chiseled_tuff","tuff_bricks","chiseled_tuff_bricks",
                "cobbled_deepslate","polished_deepslate","chiseled_deepslate","deepslate_bricks",
                "cracked_deepslate_bricks","deepslate_tiles","cracked_deepslate_tiles","amethyst_block",
                "raw_copper_block","raw_iron_block","raw_gold_block","ancient_debris","gilded_blackstone",
                "netherrack","nether_gold_ore","nether_quartz_ore","nether_bricks","chiseled_nether_bricks",
                "cracked_nether_bricks","red_nether_bricks","quartz_bricks","smooth_basalt","soul_soil",
                "nether_wart_block","warped_wart_block","glowstone","shroomlight","blackstone","polished_blackstone",
                "chiseled_polished_blackstone","polished_blackstone_bricks","cracked_polished_blackstone_bricks",
                "end_stone","end_stone_bricks","purpur_block","crying_obsidian"))plain.add("minecraft:"+name);
        for(String ore:List.of("coal","copper","iron","gold","diamond","lapis","emerald")){
            plain.add("minecraft:"+ore+"_ore");plain.add("minecraft:deepslate_"+ore+"_ore");
        }
        for(String coral:List.of("tube","brain","bubble","fire","horn"))plain.add("minecraft:dead_"+coral+"_coral_block");
        var glazed=new HashSet<String>();var carpets=new HashSet<String>();
        var powders=new HashMap<String,String>();
        for(var color:List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
                "light_gray","cyan","purple","blue","brown","green","red","black")){
            plain.add("minecraft:"+color+"_wool");plain.add("minecraft:"+color+"_concrete");
            powders.put("minecraft:"+color+"_concrete_powder","minecraft:"+color+"_concrete");
            carpets.add("minecraft:"+color+"_carpet");
            plain.add("minecraft:"+color+"_stained_glass");
            panes.add("minecraft:"+color+"_stained_glass_pane");
            plain.add("minecraft:"+color+"_terracotta");glazed.add("minecraft:"+color+"_glazed_terracotta");
        }
        GLAZED=Set.copyOf(glazed);CARPETS=Set.copyOf(carpets);PANES=Set.copyOf(panes);
        // Yarn 1.21.1+build.3 PressurePlateBlock uses POWERED.
        // WeightedPressurePlateBlock uses the full 0..15 POWER range.
        var plates=new HashMap<String,String>();
        var types=new ArrayList<>(WOODS);
        types.addAll(List.of("bamboo","crimson","warped","polished_blackstone","stone"));
        for(String type:types){
            String id="minecraft:"+type+"_pressure_plate";
            for(boolean powered:List.of(false,true))plates.put(id+"[powered="+powered+"]",id);
        }
        for(String type:List.of("light","heavy")){
            String id="minecraft:"+type+"_weighted_pressure_plate";
            for(int power=0;power<=15;power++)plates.put(id+"[power="+power+"]",id);
        }
        PLATES=Map.copyOf(plates);PLATE_ITEMS=Set.copyOf(plates.values());
        var axis=new HashSet<String>();
        for(var wood:WOODS)for(String finish:List.of("","stripped_"))for(String cut:List.of("_log","_wood"))
            axis.add("minecraft:"+finish+wood+cut);
        for(var wood:List.of("crimson","warped"))for(String finish:List.of("","stripped_"))for(String cut:List.of("_stem","_hyphae"))
            axis.add("minecraft:"+finish+wood+cut);
        for(String name:List.of("bamboo_block","stripped_bamboo_block","basalt","polished_basalt","deepslate","bone_block",
                "quartz_pillar","purpur_pillar","hay_block","muddy_mangrove_roots","ochre_froglight","pearlescent_froglight","verdant_froglight"))
            axis.add("minecraft:"+name);
        AXIS=Set.copyOf(axis);
        var slab=new HashSet<String>();var stair=new HashSet<String>();
        var copper=new HashMap<String,Copper>();
        var weather=List.of("","exposed_","weathered_","oxidized_");
        for(boolean waxed:List.of(false,true))for(int age=0;age<weather.size();age++){
            String prefix="minecraft:"+(waxed?"waxed_":"")+weather.get(age);
            for(String form:List.of("copper","chiseled_copper","cut_copper","cut_copper_stairs","cut_copper_slab")){
                String block=prefix+form+(age==0&&form.equals("copper")?"_block":"");
                copper.put(block,new Copper(form,age,waxed));
                if(form.endsWith("_stairs"))stair.add(block);
                else if(form.endsWith("_slab"))slab.add(block);
                else plain.add(block);
            }
        }
        POWDER_CONCRETE=Map.copyOf(powders);
        plain.addAll(POWDER_CONCRETE.keySet());
        PLAIN=Set.copyOf(plain);COPPER=Map.copyOf(copper);
        for(var material:List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry",
                "bamboo","crimson","warped","stone","cobblestone","granite","polished_granite","diorite",
                "polished_diorite","andesite","polished_andesite","brick","stone_brick","mossy_stone_brick",
                "sandstone","smooth_sandstone","red_sandstone","smooth_red_sandstone","quartz","smooth_quartz",
                "bamboo_mosaic","mossy_cobblestone","mud_brick","prismarine","prismarine_brick","dark_prismarine",
                "tuff","polished_tuff","tuff_brick","cobbled_deepslate","polished_deepslate","deepslate_tile",
                "deepslate_brick","nether_brick","red_nether_brick","blackstone","polished_blackstone",
                "polished_blackstone_brick","end_stone_brick","purpur")){
            slab.add("minecraft:"+material+"_slab");stair.add("minecraft:"+material+"_stairs");
        }
        slab.add("minecraft:cut_sandstone_slab");slab.add("minecraft:cut_red_sandstone_slab");
        slab.add("minecraft:smooth_stone_slab");slab.add("minecraft:petrified_oak_slab");
        SLABS=Set.copyOf(slab);STAIRS=Set.copyOf(stair);
        // Inspected pinned Yarn1.21.1+build.3 SlabBlock/StairsBlock appendProperties
        // and their enums; stateName serializes these properties alphabetically.
        // Evidence: runtime/evidence/block-shapes-source-20261106.
        var stairSuffixes=new HashSet<String>();
        for(var facing:List.of("north","south","east","west"))for(var half:List.of("bottom","top"))
            for(var shape:List.of("straight","inner_left","inner_right","outer_left","outer_right"))
                stairSuffixes.add("[facing="+facing+",half="+half+",shape="+shape+",waterlogged=false]");
        STAIR_SUFFIXES=withWater(stairSuffixes);
        var fences=new HashSet<String>();
        for(var wood:List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry",
                "bamboo","crimson","warped"))fences.add("minecraft:"+wood+"_fence");
        fences.add("minecraft:nether_brick_fence");FENCES=Set.copyOf(fences);
        var walls=new HashSet<String>();
        for(var material:List.of(
                "andesite","blackstone","brick","cobbled_deepslate","cobblestone",
                "deepslate_brick","deepslate_tile","diorite","end_stone_brick","granite",
                "mossy_cobblestone","mossy_stone_brick","mud_brick","nether_brick","polished_blackstone",
                "polished_blackstone_brick","polished_deepslate","polished_tuff","prismarine","red_nether_brick",
                "red_sandstone","sandstone","stone_brick","tuff","tuff_brick"))walls.add("minecraft:"+material+"_wall");
        WALLS=Set.copyOf(walls);
        // Yarn 1.21.1+build.3 PaneBlock extends HorizontalConnectingBlock.
        // Panes and iron bars have the same four direction flags as
        // fences, but Minecraft supplies their own collision and cutout model.
        // Pinned FenceBlock/WallBlock appendProperties, WallShape names and
        // neighbor updates inspected in runtime/evidence/connected-shapes-source-20261106.
        // stateName uses alphabetical ordering; all vanilla connections,
        // including wall post changes, must survive neighbor updates and saves.
        var connectionSuffixes=new HashSet<String>();var wallSuffixes=new HashSet<String>();
        for(var east:List.of(false,true))for(var north:List.of(false,true))
            for(var south:List.of(false,true))for(var west:List.of(false,true))
                connectionSuffixes.add("[east="+east+",north="+north+",south="+south+",waterlogged=false,west="+west+"]");
        for(var east:List.of("none","low","tall"))for(var north:List.of("none","low","tall"))
            for(var south:List.of("none","low","tall"))for(var up:List.of(false,true))
                for(var west:List.of("none","low","tall"))
                    wallSuffixes.add("[east="+east+",north="+north+",south="+south+",up="+up+",waterlogged=false,west="+west+"]");
        CONNECTION_SUFFIXES=withWater(connectionSuffixes);WALL_SUFFIXES=withWater(wallSuffixes);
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
        // Yarn 1.21.1+build.3 ComparatorBlock.appendProperties (0..27)
        // and onUse (0..90). Analog output belongs to the block entity.
        var comparators=new HashMap<String,Compare>();
        for(var facing:List.of("north","south","east","west"))for(var mode:List.of("compare","subtract")){
            var setting=new Compare(facing,mode);
            for(boolean power:List.of(false,true))
                comparators.put(COMPARATOR+"[facing="+facing+",mode="+mode+",powered="+power+"]",setting);
        }
        COMPARATORS=Map.copyOf(comparators);
    }
    private static String wire(String east,String north,int power,String south,String west){
        return WIRE+"[east="+east+",north="+north+",power="+power+",south="+south+",west="+west+"]";
    }
    private static Set<String> withWater(Set<String> dry){
        var both=new HashSet<>(dry);
        for(var suffix:dry)both.add(suffix.replace("waterlogged=false","waterlogged=true"));
        return Set.copyOf(both);
    }
    private static Map<String,String> directionalStates(String id,String flag){
        var states=new HashMap<String,String>();
        for(String facing:List.of("north","south","east","west","up","down"))
            for(boolean on:List.of(false,true))states.put(id+"[facing="+facing+","+flag+"="+on+"]",facing);
        return Map.copyOf(states);
    }
    private GameplayBlocksPalette(){}
    private static final Set<String> MATERIALS=materials();
    private static final Set<String> BLOCKS=blocks();
    public static boolean supportsBlock(String id){return id!=null&&BLOCKS.contains(id);}
    public static Set<String> materialIds(){return MATERIALS;}
    public static Set<String> blockIds(){return BLOCKS;}
    public static boolean supportsState(String state){
        if(state==null)return false;
        if(PLAIN.contains(state)||GameplayPistonParts.supported(state)||GameplayWater.state(state)||GameplayLava.state(state)||
                GameplayTreeParts.supported(state)||GameplayMeadow.supported(state)||GameplayCrops.supported(state)||carpetState(state)||plateState(state)||GameplayRails.supported(state)||
                containerState(state)||GameplaySigns.supported(state)||GameplayScaffolding.supported(state)||GameplayCampfires.supported(state)||GameplayBeds.supported(state)||GameplayLights.supported(state)||ladderState(state)||
                GameplayHinges.supported(state)||switchState(state)||wireState(state)||repeaterState(state)||comparatorState(state)||
                lampState(state)||targetState(state)||REDSTONE_ORES.containsKey(state)||observerState(state)||anvilState(state)||grindstoneState(state)||stonecutterState(state)||tntState(state))return true;
        int properties=state.indexOf('[');
        if(properties>0){var block=state.substring(0,properties);var suffix=state.substring(properties);
            return AXIS.contains(block)&&AXIS_SUFFIXES.contains(suffix)||GLAZED.contains(block)&&HORIZONTAL_SUFFIXES.contains(suffix)||
                SLABS.contains(block)&&SLAB_SUFFIXES.contains(suffix)||STAIRS.contains(block)&&STAIR_SUFFIXES.contains(suffix)||
                (FENCES.contains(block)||PANES.contains(block))&&CONNECTION_SUFFIXES.contains(suffix)||WALLS.contains(block)&&WALL_SUFFIXES.contains(suffix);}
        return false;
    }
    static boolean carpetState(String state){return state!=null&&CARPETS.contains(state);}
    static boolean plateState(String state){return state!=null&&PLATES.containsKey(state);}
    static boolean samePlate(String before,String after){
        return plateState(before)&&after!=null&&PLATES.get(before).equals(PLATES.get(after));
    }
    static boolean ladderState(String state){return state!=null&&LADDERS.contains(state);}
    public static boolean observerState(String state){return state!=null&&OBSERVER_FACING.containsKey(state);}
    public static boolean dropperState(String state){return state!=null&&DROPPER_FACING.containsKey(state);}
    static boolean sameObserver(String before,String after){return sameFacing(OBSERVER_FACING,before,after);}
    static boolean sameDropper(String before,String after){return sameFacing(DROPPER_FACING,before,after);}
    private static boolean sameFacing(Map<String,String> states,String before,String after){
        String facing=before==null?null:states.get(before);
        return facing!=null&&after!=null&&facing.equals(states.get(after));
    }
    static boolean hopperState(String state){return state!=null&&HOPPER_FACING.containsKey(state);}
    static boolean sameHopper(String before,String after){
        return hopperState(before)&&after!=null&&HOPPER_FACING.get(before).equals(HOPPER_FACING.get(after));
    }
    static boolean brewingState(String state){return state!=null&&BREWING_STATES.contains(state);}
    public static boolean furnaceState(String state){return state!=null&&FURNACE_STATES.contains(state);}
    public static boolean barrelState(String state){return state!=null&&BARREL_STATES.contains(state);}
    public static boolean stonecutterState(String state){return state!=null&&STONECUTTER_STATES.contains(state);}
    public static boolean grindstoneState(String state){return state!=null&&GRINDSTONE_STATES.contains(state);}
    static boolean switchState(String state){return state!=null&&SWITCH_TOGGLES.containsKey(state);}
    public static boolean buttonState(String state){return switchState(state)&&!state.startsWith(LEVER+"[");}
    static boolean leverState(String state){return switchState(state)&&state.startsWith(LEVER+"[");}
    static boolean switchToggle(String before,String after){return before!=null&&after!=null&&after.equals(SWITCH_TOGGLES.get(before));}
    static boolean comparatorState(String state){return state!=null&&COMPARATORS.containsKey(state);}
    static boolean sameComparator(String a,String b){
        return comparatorState(a)&&b!=null&&COMPARATORS.get(a).equals(COMPARATORS.get(b));
    }
    static boolean comparatorCycle(String before,String after){
        var a=before==null?null:COMPARATORS.get(before);
        var b=after==null?null:COMPARATORS.get(after);
        return a!=null&&b!=null&&a.facing().equals(b.facing())&&!a.mode().equals(b.mode());
    }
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
    static boolean circuitUse(String state){return GameplayHinges.manual(state)||switchState(state)||wireState(state)||repeaterState(state)||comparatorState(state);}
    static boolean wireState(String state){return state!=null&&WIRE_STATES.contains(state);}
    static boolean wireShapeEditable(String state){return state!=null&&WIRE_TOGGLES.containsKey(state);}
    static boolean wireToggle(String before,String after){return before!=null&&after!=null&&after.equals(WIRE_TOGGLES.get(before));}
    /** A button can release after dispatch but before lamp placement. Wire
     * can also change power and connections upon placement. The client must
     * still agree with the exact state observed on the server. */
    static boolean placementMatches(String predicted,String actual){
        return predicted!=null&&(predicted.equals(actual)||wireState(predicted)&&wireState(actual)||
                GameplayScaffolding.neighbour(predicted,actual)||GameplayTreeParts.placementMatches(predicted,actual)||GameplayCrops.grown(predicted,actual)||GameplayCrops.grassChange(predicted,actual)||
                GameplayCane.samePlant(predicted,actual)||
                GameplayCrops.soil(predicted)&&GameplayCrops.soil(actual)||
                samePlate(predicted,actual)||GameplayRails.update(predicted,actual,false)||sameHopper(predicted,actual)||sameObserver(predicted,actual)||sameDropper(predicted,actual)||
                GameplayHinges.placement(predicted,actual)||GameplayLights.powerChange(predicted,actual)||sameRepeater(predicted,actual)||
                sameComparator(predicted,actual)||lampState(predicted)&&lampState(actual)||
                targetState(predicted)&&targetState(actual)||sameRedstoneOre(predicted,actual));
    }
    static boolean sameRedstoneOre(String before,String after){
        String id=before==null?null:REDSTONE_ORES.get(before);
        return id!=null&&after!=null&&id.equals(REDSTONE_ORES.get(after));
    }
    /** Used on already validated states to distinguish shape changes from substitutions. */
    static String windowKind(String state){
        int bracket=state.indexOf('[');
        if(bracket<0)return state.endsWith("glass")&&PLAIN.contains(state)?state:null;
        if(!state.startsWith("minecraft:iron_bars[")&&!state.contains("glass_pane["))return null;
        String id=state.substring(0,bracket);
        return PANES.contains(id)?id:null;
    }
    static boolean targetState(String state){return state!=null&&TARGET_STATES.contains(state);}
    static boolean lampState(String state){return state!=null&&LAMP_STATES.contains(state);}
    static boolean powder(String state){return state!=null&&POWDER_CONCRETE.containsKey(state);}
    static boolean hardens(String before,String after){
        return before!=null&&after!=null&&after.equals(POWDER_CONCRETE.get(before));
    }
    public static boolean granular(String state){return state!=null&&(GRANULAR.contains(state)||powder(state));}
    public static boolean fallingState(String state){return granular(state)||anvilState(state);}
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
    public static boolean containerState(String state){
        return furnaceState(state)||hopperState(state)||dropperState(state)||barrelState(state)||brewingState(state)||
                GameplayChests.supported(state)||GameplayPortableStorage.supported(state);
    }
    /** The enchanting table keeps an entity, but its two slots belong to the open handler. */
    static boolean requiresBlockEntity(String state){return "minecraft:enchanting_table".equals(state)||comparatorState(state)||containerState(state)||GameplaySigns.supported(state)||GameplayCampfires.supported(state)||GameplayBeds.supported(state);}
    public static boolean sameContainer(String before,String after){
        // Neither shulker animation nor Ender chest use changes the saved state.
        return sameFurnace(before,after)||sameHopper(before,after)||sameDropper(before,after)||sameBarrel(before,after)||
                brewingState(before)&&brewingState(after)||GameplayPortableStorage.supported(before)&&before.equals(after);
    }
    private static Set<String> materials(){
        var ids=new HashSet<>(PLAIN);
        for(var group:List.of(GLAZED,AXIS,SLABS,STAIRS,FENCES,PANES,WALLS))ids.addAll(group);
        return Set.copyOf(ids);
    }
    private static Set<String> blocks(){
        var ids=new TreeSet<>(MATERIALS);
        for(var group:List.of(GameplayBeds.ids(),GameplayTreeParts.IDS,GameplayMeadow.IDS,GameplayCrops.IDS,GameplaySigns.ITEMS,CARPETS,PLATE_ITEMS,GameplayRails.IDS,GameplayHinges.IDS,
                FURNACE_IDS,GameplayCampfires.IDS,ANVIL_IDS,SWITCH_IDS,GameplayChests.ITEMS,GameplayPortableStorage.ITEMS,GameplayLights.ITEMS))
            ids.addAll(group);
        ids.addAll(List.of("minecraft:piston","minecraft:sticky_piston",BREWING,HOPPER,DROPPER,OBSERVER,WIRE,REPEATER,COMPARATOR,GameplayScaffolding.ID,"minecraft:ladder","minecraft:redstone_lamp",TARGET,REDSTONE_ORE,DEEP_REDSTONE_ORE,
                "minecraft:grindstone","minecraft:stonecutter","minecraft:barrel","minecraft:tnt"));
        return Collections.unmodifiableSortedSet(ids);
    }

    // Yarn 1.21.1+build.3 Oxidizable.getDegradationResult copies
    // common properties. Waxed forms never weather. A later snapshot can
    // have skipped intermediate ages but cannot change the block's form.
    static boolean copperChange(String before,String after,boolean reopening){
        int a=before.indexOf('['),b=after.indexOf('[');
        Copper from=COPPER.get(a<0?before:before.substring(0,a));
        Copper to=COPPER.get(b<0?after:after.substring(0,b));
        if(from==null||to==null||!from.form().equals(to.form())||from.waxed()!=to.waxed()||
                from.weather()>to.weather()||from.waxed()&&from.weather()!=to.weather())return false;
        if(a<0||b<0)return a==b;
        if(before.regionMatches(a,after,b,before.length()-a)&&before.length()-a==after.length()-b)return true;
        // Only the computed corner shape can follow neighbours while live.
        int shape=before.indexOf(",shape=",a);
        return !reopening&&shape>a&&shape-a==after.indexOf(",shape=",b)-b&&before.regionMatches(a,after,b,shape-a);
    }
}

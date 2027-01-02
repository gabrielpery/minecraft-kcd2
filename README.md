# MineCome

**Minecraft × Kingdom Come: Deliverance II**

[![Platform: Windows x64](https://img.shields.io/badge/platform-Windows_x64-0078D4?style=flat)](docs/SETUP.md)
[![Status: experimental](https://img.shields.io/badge/status-experimental-orange?style=flat)](docs/PROGRESS.md)
[![Minecraft Java: 1.21.1](https://img.shields.io/badge/Minecraft_Java-1.21.1-62B47A?style=flat)](minecraft/gradle.properties)
[![Mod loader: Fabric](https://img.shields.io/badge/loader-Fabric-DBB790?style=flat)](minecraft/README.md)
[![KCD2 development build: 1.5.5](https://img.shields.io/badge/KCD2_dev-1.5.5-8A6D3B?style=flat)](kcd2/TOOLS-TEST.md)
[![Code license: GPL-3.0-or-later](https://img.shields.io/badge/code-GPL--3.0--or--later-brightgreen?style=flat)](LICENSE)

MineCome brings real Minecraft Java Edition gameplay and UI into KCD2. Minecraft
owns its blocks, inventory and interactions; KCD2 provides the host world. The
architecture draws on [SkyCraft and EldenCraft](docs/research/MASHUPS.md), including
capturing Minecraft's actual HUD and inventory pixels for display in the host renderer.

**Experimental Windows prototype.** The public repository contains source,
build scripts and development procedures. Running it requires your own
installations of both games and the [development tools](docs/SETUP.md).
See [what works today](#what-works-today) and the [full product target](docs/PRODUCT.md).

**Double-click [`Play-MineCome.cmd`](Play-MineCome.cmd) to play** on the configured
development machine. Have Steam open and signed in. Leave the launcher
terminal and KCD2 open. The KCD2 world can appear 30–60 seconds before
the Minecraft hotbar. The terminal shows which part is still loading.
Keep KCD2 in front with menus closed and release all controls.
Play starts automatically when the terminal reports **MineCome ready**.
In the world, this also appears above the hotbar. **F8 saves and stops
an active session.** Wait for the terminal to confirm the save. If it
offers a faster restart, leave KCD2 open and run the same launcher to
[resume that world](docs/GAMEPLAY_SESSION.md#reopening-play).
You can also close KCD2 normally after saving.
If the terminal closes early, run it once more and let it wait for the
previous client to finish. Follow any [request to close KCD2](docs/GAMEPLAY_SESSION.md)
in that terminal.

The first launch of `Play-MineCome.cmd` starts a new Creative world with an
empty inventory. Later launches restore that world's inventory, builds and position,
including an active Elytra glide. Land before saving to resume on the ground.
To change mode during play, use `/gamemode survival` or `/gamemode creative`.

Use [**Play-Survival.cmd**](Play-Survival.cmd) for a [separate Survival save](docs/GAMEPLAY_SESSION.md#survival-start)
with starter supplies for crafting, trees, farming and a cobblestone
generator. New Survival worlds also have [mineral outcrops](docs/GAMEPLAY_SESSION.md#finding-ore).
Use `/minecome survey` to locate ore. Explore diagonally to find
[sand and gravel](docs/GAMEPLAY_SESSION.md#sand-and-gravel-deposits).
Use `/minecome survey gravel` to point to a loaded gravel block.
After respawning, use [`/minecome death track`](docs/GAMEPLAY_SESSION.md#death-and-respawn)
to follow the HUD guide back to your last death. Drops can scatter or disappear.

KCD2's crosshair, health and stamina bars, weapon and consumable icons hide
during play and return afterward. **F1** toggles Minecraft's HUD and hand.
You can switch to another window with **Alt+Tab**. When you return, release
the keys and mouse buttons briefly so MineCome can resume input.
After a brief frame stall, release the controls the same way if input pauses.
See [controls and first launch](docs/GAMEPLAY_SESSION.md#play-on-the-configured-development-machine)
for setup, automatic loading and how to resume your world.

Play [streams terrain as you travel](docs/GAMEPLAY_SESSION.md#grow-captured-terrain-during-a-session).
Keep holding a movement key to resume as new ground loads. Brief waits stay
silent. If the game cannot verify the ground ahead, it shows a temporary
notice above the hotbar. The mouse wheel selects hotbar slots and scrolls
the inventory when a screen is open. Middle-click a highlighted block to
[pick it](docs/GAMEPLAY_SESSION.md#pick-block). You can also place a solid
cube against a [verified wall surface](docs/GAMEPLAY_SESSION.md#building-against-walls)
in the experimental building path. Minecraft sound
effects are enabled in Play. If they are silent, check **Java** in the Windows
Volume Mixer while the game is running. Play warns when Windows has muted the
Minecraft process or set its volume to zero. Use `.\Play-MineCome.cmd -MuteMinecraft`
to silence the guest for one session. The launcher leaves KCD2 audio alone.

Play uses shared memory for movement, camera updates and projectile
collisions. To compare with the file transport, run
`.\Play-MineCome.cmd -FileBridge` for
[one session](docs/GAMEPLAY_SESSION.md#check-automatic-play-and-movement-timing).

Play supports [redstone circuits](docs/GAMEPLAY_SESSION.md#redstone-and-supported-surfaces)
with buttons, levers, power blocks, lamps, dust, repeaters,
[comparators](docs/GAMEPLAY_SESSION.md#comparators),
[observers, droppers](docs/GAMEPLAY_SESSION.md#observers-and-droppers) and
[pistons](docs/GAMEPLAY_SESSION.md#pistons). Buttons and levers can sit on sampled
ground. Build a solid Minecraft foundation for dust, repeaters and
comparators. Sand, red sand and gravel settle on the captured ground.
You can build supports and mine them to let a column fall. Play saves
hold up to 4,096 placed blocks.

Play limits background Minecraft rendering to 60 FPS by default. To try a
different limit for one session, open PowerShell in this folder and run
`.\Play-MineCome.cmd -MinecraftFps 70`. The other choices are 60, 90 and
0 (unlimited). KCD2 has its own frame rate. Unlimited rendering reduced
KCD2 FPS and increased the age of the camera view in our
[courtyard test](docs/PROGRESS.md#minecraft-frame-rate-comparison).

## Conversations, Journal and armour

Stand still on the ground in first person, aim at a nearby person and
press **R** when **Talk** appears. In frontal dialogue shots you see your
Minecraft player, including their current skin and armour. KCD2 handles
the choices, skill checks, quests and shops. Trading uses KCD2 items and
groschen.

Press **I** while standing still in first person to open KCD2’s inventory,
then choose **Journal** to read or track a quest. Close the native screen
to resume Play. **E** still opens Minecraft’s inventory. **F8** saves the
Minecraft world only.

Minecraft armour supplies temporary clothing for uncovered native layers.
Full leather sets native Charisma to 10, chainmail 13, iron 17, gold 19,
diamond 22 and netherite 25. Play keeps Henry clean even without armour.
See [NPC interactions](docs/GAMEPLAY_SESSION.md#npc-interactions).

NPCs can retaliate and report assaults in both modes. Creative still protects
Minecraft hearts. Use `Play-MineCome.cmd -NoCreativeRetaliation` to skip new
attack notices in Creative. Existing hostility can continue.

## Combat, equipment and mobs

Play includes the experimental [`-Combat` profile](docs/GAMEPLAY_SESSION.md#npc-melee-bridge).
Aim at a KCD2 NPC and left-click to attack. Minecraft calculates weapon
damage, cooldown and durability. KCD2 controls the NPC's movement, AI
and [crime response](docs/research/KCD-COMBAT.md#settlement-reports-and-upright-hits).
Confirmed hits above two damage points also show Minecraft's damage particles.
A fully charged [sword sweep](docs/GAMEPLAY_SESSION.md#sword-sweeps)
can also hit nearby KCD2 NPCs, including bystanders. Stand still on
the ground while the sword recharges. Sweeping Edge increases damage
to the additional targets. [Fire Aspect and Flame](docs/GAMEPLAY_SESSION.md#fire-aspect-and-flame)
can set KCD2 NPCs on fire. Use an enchanted sword or fire an ordinary
arrow or an [Arrow of Harming](docs/GAMEPLAY_SESSION.md#arrows-of-harming)
from a Flame bow.
An automated two-game check passes a sword hit, inventory suppression, subsequent
walking, continued HUD composition and cleanup. Standalone Minecraft checks also
cover weapons, armor, cooldowns and block occlusion. A separate native hostile
comparison verifies that the combat profile suppresses player target lock while
enemy attacks continue, and restores the original settings afterward. The incoming
adapter now routes native unarmed, sword, bow and crossbow attacks into real Minecraft health,
with inventory damage verified for unarmed hits. Minecraft applies armor, hurt cooldowns
and Creative immunity. Native health is maintained as an owned proxy and restored
on stop; see [incoming combat design and limits](docs/research/INCOMING-COMBAT.md).
Automatic bow and crossbow checks passed real native projectile hits through
Minecraft's arrow damage source, continued HUD rendering and full cleanup. The earlier
unarmed check verified two real hits and inventory damage. These checks require no
manual attack sequence. Native knockback and some enchantment effects remain unfinished.

Use `/minecome encounters on` in a Survival-start world to enable
[hostile mobs at night](docs/GAMEPLAY_SESSION.md#night-encounters).
Creepers can damage your build. Use `/minecome encounters off` to
stop future spawns on captured ground.

For a [horse](docs/GAMEPLAY_SESSION.md#horses), look for a wild pair
in Survival or use a horse spawn egg. Right-click empty-handed to
mount. Once tamed, press E to equip a saddle and horse armour.
Hold and release Space to jump. Shift dismounts.

Find [wolves and armadillos](docs/GAMEPLAY_SESSION.md#wolves-and-armadillos)
on foot. Tame a wolf with bones, then right-click empty-handed to
have it follow or stay. Brush adult armadillos for scutes to craft
and repair wolf armour. Wolves can defend you against Minecraft mobs.

[Livestock](docs/GAMEPLAY_SESSION.md#livestock) can appear as you walk
in a Survival start. Look east of spawn for sheep, shear them and leave
grass for regrowth. You can also use a cow spawn egg on clear ground,
then right-click the cow with an empty bucket. The animal and the milk
survive a normal save and restart. For a Survival fight, try a
[husk egg](docs/GAMEPLAY_SESSION.md#husk-pursuit) for melee or a
[pillager egg](docs/GAMEPLAY_SESSION.md#pillagers) for crossbow fire.
[Creepers and skeletons](docs/GAMEPLAY_SESSION.md#creepers-and-skeletons)
also take plain spawn eggs. Bring flint and steel to light a creeper or
a shield to block a skeleton's arrows. Zombies and spiders can be placed
the same way.
Minecraft mobs can miss obstacles that only exist in KCD2.

**Swap hands with F.** Select a shield and press F to put it in the
offhand, then switch to your weapon. Q drops one item from the selected
slot. Hold Ctrl and press Q to drop the stack. These shortcuts work
while playing with the inventory and chat closed.

**Wear armour or Elytra** by selecting it in your hotbar and right-clicking
once. The previous piece returns to your hand. Aim away from workstations
or sneak to avoid opening them.

**Shields** work in either hand. Hold right-click to guard and release to
attack. You can carry a shield in the offhand alongside a sword. Minecraft
checks facing and applies shield wear. Face the incoming arrow, even if
the archer has moved. [The shield checks](docs/GAMEPLAY_SESSION.md#shields)
cover a real KCD2 archer, rear hits, switching hands and shield breakage.

Right-click to [throw a snowball, egg, splash potion or XP bottle](docs/GAMEPLAY_SESSION.md#throwing-items).
Minecraft handles healing, hatching and XP pickup. These throws can stop
at a KCD2 character without dealing weapon damage.

**Tridents work in either hand.** Press F with a trident selected to
move it to your offhand, then select a sword or leave the main hand empty.
A [Loyalty return](docs/PROGRESS.md#offhand-tridents) uses a free
inventory slot. Select the returned trident and press F to swap again.

To throw a [trident](docs/PROGRESS.md#thrown-tridents), hold right-click
for at least half a second and release. Collect it where it lands or use
Loyalty to bring it back. A live KCD2 check verified NPC damage, scenery
contact and both Loyalty returns, including a throw beyond the sampled ground.
[Riptide](docs/GAMEPLAY_SESSION.md#riptide) launches you along your aim
while wet. A spin can hit a KCD2 character on contact. The live test
verified the camera followed the lunge and the rebound.

**Bows and crossbows work in either hand.** Select one and press F to
move it to your offhand. Keep the main hand empty or switch to a sword.
Hold right-click to draw a bow and release to fire. Normal main-hand use
and interactive blocks keep priority. See [offhand archery](docs/GAMEPLAY_SESSION.md#offhand-archery).

Arrows test their actual flight segments against KCD2 scenery
and NPCs, stop at scenery, and transfer Minecraft-calculated impact damage to
native NPC health. Minecraft retains charge, ammunition, durability, embedded
arrow pickup and rendering. Opening inventory or losing focus cancels
an unfinished draw. Arrows follow confirmed flight segments through NPCs
and into scenery. A [Piercing hit](docs/PROGRESS.md#arrow-motion-after-a-hit)
now keeps the part of the flight that crossed the target. The
[direct reply path](docs/GAMEPLAY_SESSION.md#crossbow-rockets)
has been tested with the bow and crossbow against KCD2 NPCs and scenery.
[Embedded arrows](docs/PROGRESS.md#resting-arrows) keep their exact
angle after Minecraft's normal impact wobble. The world overlay uses
KCD2's stable display projection so temporal anti-aliasing doesn't
shift the arrow against the ground.
Slow collision replies can still pause flight. Left-clicking clear air
swings the main hand once.

Player-fired crossbow arrows now use the same native NPC/scenery collision path.
Hold right-click to charge, release to load, then right-click again to fire.
Minecraft owns Quick Charge, Multishot, ammunition, durability and the loaded
state. Opening inventory cancels a partial charge and preserves a loaded crossbow.
[Piercing I–IV](docs/GAMEPLAY_SESSION.md#piercing) can hit several targets in
one shot. A [Piercing I bolt](docs/PROGRESS.md#piercing-through-two-kcd2-npcs)
hit two KCD2 NPCs in order and kept flying until it reached scenery.
[Crossbow rockets](docs/GAMEPLAY_SESSION.md#crossbow-rockets) support
offhand loading, Multishot, flight and area damage. One
[single-star shot](docs/PROGRESS.md#blast-cover-and-paired-firework-damage)
damaged two KCD2 NPCs in a line. The farther NPC took less damage.
Rocket Multishot was checked with simulated targets.

[Arrows of Harming I and II](docs/GAMEPLAY_SESSION.md#arrows-of-harming)
work with bows and crossbows against KCD2 characters. A weak draw can
benefit more than a strong hit because Minecraft applies the hurt cooldown.
Other tipped effects and spectral highlighting do not carry over to KCD2.

In the [two-game check](docs/PROGRESS.md#multishot-and-hand-changes)
an ordinary bolt damaged a KCD2 NPC. A Quick Charge III crossbow with
Multishot I then sent three arrows into KCD2 scenery. All three landed
before the inventory and walking checks.

See [combat testing and limits](docs/GAMEPLAY_SESSION.md#npc-melee-bridge).

The experimental [TNT path](docs/GAMEPLAY_SESSION.md#tnt-and-owned-construction)
adds real ignition, animated fuses and chain explosions that destroy
Minecraft-owned construction. Block resistance and saved destruction remain
Minecraft-authoritative. Redstone can light a charge in either placement
order. Priming a charge with redstone or a creeper gives no native attacker
credit. With `-Combat`, player-attributed blasts transfer actual
vanilla explosion damage to nearby KCD2 NPCs, combining Minecraft cover with
native scenery visibility and preserving the original player's attribution.
An automated two-game check passes primary and chain blast damage to a native
NPC, an unharmed control outside the radius, continued rendering and cleanup.
Native wall-cover acceptance remains pending; automated source checks cover
partial and full occlusion. KCD2 buildings and terrain remain unchanged.
Native environmental explosion destruction is [optional and deferred](docs/research/TNT-SCENERY.md)
so it does not delay the playable release.

## Persistent worlds, travel and flight

The [gameplay session](docs/GAMEPLAY_SESSION.md) preserves your Minecraft
world, player state and construction between launches. Play combines
`-Combat` and `-Explore`, including movement, world blocks, hands, flight and
chat. The launcher selects these profiles for you. Walking continues without
a timer or automatic return to spawn.

Developers can test smaller profiles separately. `-Movement` uses Minecraft
walking on captured ground. `-Blocks` alone supports placement and mining of up
to 64 stones. The single-patch `-WorldBlocks` profile supports 256 blocks.
Play's expanding world supports 4,096. Isolated Minecraft checks cover
walking, inventory suppression, different block faces, Survival mining and
saved-world restoration. The two-game checks below describe which actions
also ran in KCD2 and where the tests used scripted controls.

The [`-Explore` profile](docs/GAMEPLAY_SESSION.md#grow-captured-terrain-during-a-session)
adds on-demand 8×8 metre terrain tiles, keeps the original coordinate origin and
saves admitted coverage for later launches. Used alone, it includes walking
and stone placement with the `-Blocks` native bundle. An automatic two-launch Minecraft check passes
tile admission, walking beyond the old edge, building on the new terrain,
inventory suppression and saved coverage/player/block restoration. That check
uses synthetic tiles and scripted input. A separate live KCD2 check passes actual
terrain capture, shared-edge validation and cleanup. An automatic two-game check
has flown 1,032 m from spawn and returned on real terrain, with a redstone lamp
that unloaded and reappeared at its original location. Explore saves
up to 32,768 connected tiles. Movement waits at unsampled edges and new tiles
must pass collision and save checks. Full-map collision is still incomplete.

The [`-Chat` profile](docs/GAMEPLAY_SESSION.md#type-minecraft-commands-from-kcd2)
adds real Minecraft chat and command entry to walking/building and can be combined
with `-Explore`. An automated two-launch Minecraft check passes typed mode/item
commands, text editing, movement suppression and saved game mode/inventory.
An automated live KCD2 check also typed and submitted `/gamemode survival` through
the native bridge. Minecraft confirmed the command and displayed the hearts and hunger bars.

Save [waypoints](docs/GAMEPLAY_SESSION.md#waypoints) with
`/minecome mark home`. Use `/minecome track home` for a distance
and direction guide, or `/minecome visit home` to return to a clear,
loaded destination. Names survive a restart.

In Play, stand still on dry ground and use
[`/minecome where`, `/minecome ground X Z` and `/minecome back`](docs/GAMEPLAY_SESSION.md#travel-commands-in-play)
to find your coordinates, land on captured terrain and return. Minecraft
`/tp` and `/teleport` also work on clear, loaded destinations with support
underfoot. [Isolated Minecraft checks](docs/PROGRESS.md#travel-commands)
verified safe landings, refusals, walking after a trip and reopening at the
saved position. The two-game camera check for these commands is pending.
[Ender pearls](docs/GAMEPLAY_SESSION.md#ender-pearls) can also take you to
nearby dry ground and raised blocks. Stay still for the landing. Minecraft
applies its usual damage, and a failed throw can still cost a pearl.

The [`-Flight` profile](docs/GAMEPLAY_SESSION.md#creative-flight) adds vanilla
Creative flight: double-Space toggles flying, Space/Shift rises/descends, WASD moves
and Ctrl sprints. Automated actual-Minecraft checks cover those controls, inventory
and chat suppression, landing and airborne save/reopen. An automated live KCD2
check also passes native takeoff, ascent, hovering, inventory and landing with the
HUD visible. Flight uses captured terrain and owned block collision.
Play and `-Flight -Explore` allow flight up to Minecraft Y316. The single-patch
test profile retains its 18 m ceiling. Some KCD2 objects still lack collision.

[Elytra flight](docs/GAMEPLAY_SESSION.md#elytra-flight) now uses vanilla glide,
mouse steering and right-click rocket boosting in the same Play profile.
Accepted boosts swing the hand that used the rocket. Two-game tests covered
both hands. In the [offhand check](docs/PROGRESS.md#offhand-flight-with-sound),
the rocket visibly moved in Minecraft's HUD layer and returned to rest.
KCD2 followed the lowered camera and continued drawing the HUD. The check
also verified the flight and launch sounds. A [separate flight](docs/PROGRESS.md#third-person-glide-and-landing)
verified the third-person glide, impact damage on a steep rise, landing
and walking after switching back to first person. A fully drawn bow
also works during a rocket boost. The arrow carries your flight speed
and checks the whole path for scenery and NPCs. Terrain and height
limits still apply.

## Building and survival

Lay [rails](docs/GAMEPLAY_SESSION.md#rails) on captured terrain or
Minecraft supports. Use a [minecart](docs/GAMEPLAY_SESSION.md#minecarts)
to ride the track or a chest or hopper cart to carry supplies. Use
right-click to board and Shift to leave. A [live Survival ride](docs/PROGRESS.md#riding-a-minecart-in-kcd2)
confirmed the KCD2 camera followed the cart and the first step after dismount.
Cargo and reopening a save after stopping aboard passed in standalone Minecraft.

Place a [sign](docs/GAMEPLAY_SESSION.md#signs) to label a trail or
chest room. Type your text, press Enter for a new line and Escape to
save. Dye, glow ink and honeycomb work on the placed sign.

Stack [scaffolding](docs/GAMEPLAY_SESSION.md#scaffolding) from the
ground, hold Space to climb and extend a platform from its top.

[Hoppers](docs/GAMEPLAY_SESSION.md#hoppers) can feed a chest. Sneak
while placing one on top, then release Sneak and put items in it.
Redstone power pauses the transfer.

[Chests](docs/GAMEPLAY_SESSION.md#chests) hold 27 stacks. Place two
matching chests side by side for a 54-slot inventory. Clear both lids
to open it. Breaking one side leaves the other half and its items in place.

[Shulker boxes and Ender chests](docs/GAMEPLAY_SESSION.md#shulker-boxes-and-ender-chests)
each hold 27 stacks. Mine a filled shulker box to carry its contents.
Place Ender chests in different locations to access the same personal
inventory. Both passed isolated Survival checks across two launches.

[Brewing stands](docs/GAMEPLAY_SESSION.md#brewing) keep their
bottles, fuel and progress between Play sessions. Hoppers, chests and
brewing stands have passed save and reload checks in isolated Minecraft worlds.

**[Water buckets](docs/GAMEPLAY_SESSION.md#water-and-irrigation)** can fill
a stone basin, irrigate farmland or waterlog a single slab, stair, fence,
wall, glass pane or iron bars. Right-click with an empty bucket to collect
the source. Mining the waterlogged block leaves the water behind.
To [fish](docs/GAMEPLAY_SESSION.md#fishing) in a Minecraft pond, right-click
with the rod, wait for the float to dip and right-click again.
[Row a boat or raft](docs/GAMEPLAY_SESSION.md#boats) on a Minecraft pond.
Use a chest boat for cargo. Press E aboard to reach its storage.

[Trade with villagers](docs/GAMEPLAY_SESSION.md#villagers-and-trading)
by right-clicking a merchant and selecting an offer. A fletching table
gives an unemployed adult a job. The KCD2 merchant check verifies
offer selection and closing the interface with E. Zombie villagers can appear during
optional night encounters. Use Weakness and a golden apple to cure one.

In Minecraft water, [swim](docs/GAMEPLAY_SESSION.md#swimming) with Ctrl and
W, surface with Space and dive with Shift. Use water to harden
[concrete powder](docs/GAMEPLAY_SESSION.md#concrete-powder) in all 16
colours, including powder falling into a pool.

**[Lava and cobblestone](docs/GAMEPLAY_SESSION.md#lava-and-cobblestone)**
work with Minecraft buckets. Pour into a stone basin, recover the source,
or let a flow meet a waterlogged stair to generate cobblestone. A source
touching water makes obsidian. [Isolated Minecraft checks](docs/PROGRESS.md#lava-and-renewable-cobblestone)
cover lava flow, damage, cooling and save recovery. The lava rendering
check in KCD2 is pending.

**[Block tools](docs/GAMEPLAY_SESSION.md#using-tools-on-your-build)** let you
strip logs, wax or scrape copper, and turn dirt into paths with a shovel.

**[Beds](docs/GAMEPLAY_SESSION.md#beds)** set a Survival checkpoint.
Right-click either end of a bed you placed. It works in daylight or at
night and leaves both game clocks running. If you break the bed, the
next respawn uses clear captured ground near the starting point.

**[Oak and birch trees](docs/GAMEPLAY_SESSION.md#trees)** grow from
saplings planted on Minecraft dirt. Harvest the logs and craft planks
in your inventory.

**[Farming](docs/GAMEPLAY_SESSION.md#farming)** works on Minecraft dirt you
place. Till it with a hoe and plant wheat, beetroot, carrots or potatoes.
Bone meal speeds growth. To eat a carrot or potato, aim away from the tilled plot.
For paper, plant [sugar cane](docs/GAMEPLAY_SESSION.md#sugar-cane) on
dirt beside water and harvest the upper two segments.

**Food and drinks** use Minecraft's own item effects. Hold right-click to
eat or drink. You can keep a sword, tool or mace selected with food or a drink
in your offhand. Milk clears effects. Survival drinking returns the empty
glass bottle or bucket. Releasing early or opening the inventory interrupts
use. The Minecraft checks cover eating, drinking and save reloads. The
two-game check verified an offhand potion and the returned bottle after
switching from a crossbow to a sword.
See [controls and tests](docs/GAMEPLAY_SESSION.md#survival-food-and-regeneration).

WorldBlocks now renders actual Minecraft dropped-item models, including their
vanilla bob/spin, in the same world/depth layer as blocks and Steve. Timed Survival
mining creates the real server drop; walking into it collects the stack through
Minecraft's pickup logic. An automated two-launch Minecraft check verifies item
identity, colour/depth pixels, pickup, pickaxe wear and saved inventory.
A coupled automated KCD2 check also passes mining, terrain recovery, walking
pickup and native world composition using the real camera and scripted guest
controls. Physical mining input was not repeated for this increment.
See [dropped items and automation](docs/GAMEPLAY_SESSION.md#dropped-items-and-survival-pickup).

Crafting now uses Minecraft's actual recipes, inventory slots and server handlers.
Use the inventory's 2×2 grid, then place a crafting table and right-click it for
the 3×3 grid in KCD2. An automated Minecraft check crafts logs into planks, sticks,
a table and a wooden pickaxe, then verifies the table and resulting inventory
after reopening the save. A coupled KCD2 check passes the same recipe chain with
the actual crafting screen streamed through the native renderer. These checks
use scripted guest controls; physical mouse crafting was not newly verified.
See [crafting controls and automation](docs/GAMEPLAY_SESSION.md#crafting).

**Enchanting** works in Play. Place an enchanting table, right-click it and
load an eligible item and lapis lazuli. Hover over an offer for its clue,
then click to enchant. For level-30 offers, place 15 regular bookshelves
around the table with a one-block air gap. Enchanted equipment survives a
save and restart. See [enchanting controls and tests](docs/GAMEPLAY_SESSION.md#enchanting).

**Anvils** let you repair equipment and combine enchantments in Play. Right-click
a placed anvil, put the item on the left and add a repair material, a matching
item or an enchanted book beside it. To rename the item, click the name,
type and press **Enter**. Take the result to pay the displayed cost.
You can also combine two enchanted books. Normal, chipped and damaged anvils
work. See [anvil controls and tests](docs/GAMEPLAY_SESSION.md#anvils).

**[Stonecutters](docs/GAMEPLAY_SESSION.md#stonecutting)** turn a single
piece of stone into stairs, slabs or another selected recipe. Change
recipes in the menu, then take the result to commit the cut.

**Grindstones** repair two matching items without spending levels. They
remove ordinary enchantments and keep curses. Use one enchanted item to
disenchant it, or an enchanted book to recover a regular book. Take the
result to release XP orbs. Use an anvil if you want to keep the enchantments.
See [grindstone controls and tests](docs/GAMEPLAY_SESSION.md#grindstones).

**Smithing tables** use the vanilla **Upgrade Gear** screen. Place a table
and right-click it. Add the template, equipment and material from left to
right. You can upgrade diamond gear to netherite or apply an armour trim.
Check the preview before taking the result.
See [smithing controls and tests](docs/GAMEPLAY_SESSION.md#smithing-tables).

Furnaces, blast furnaces and smokers use Minecraft's own screens, recipes and
fuel rules. Use a blast furnace for raw iron or a smoker for raw beef. Each
takes five seconds at 20 TPS. Right-click the placed block, put the ingredient
above the fuel and take the result from the right. Contents and unfinished
work survive a normal save and reopen. The block follows its facing and lit state.
See [furnace controls and automation](docs/GAMEPLAY_SESSION.md#furnace-smelting).

Storage barrels provide Minecraft's real 27-slot inventory in KCD2. Place one,
right-click to store or retrieve items, and close with E or Escape. Contents stay
inside across sessions; Survival mining drops the barrel and its remaining items.
Minecraft owns the inventory, item components, tool durability and drops.
Automated save/reload and connected KCD2 checks passed storage, retrieval and
contents drops; the existing furnace regression also passes.
See [storage controls and automation](docs/GAMEPLAY_SESSION.md#storage-barrels).

You can stop on Minecraft's death screen and reopen the same save later.
Click **Respawn** when you're ready, then use `/minecome death track` for
directions. The guide points to where you died. It can't recover destroyed
or expired drops. The [connected recovery check](docs/PROGRESS.md#survival-recovery-across-restarts)
verified the same dropped stack before and after restarting, walking back,
picking it up and reopening the world with no duplicates.
See [death and respawn](docs/GAMEPLAY_SESSION.md#death-and-respawn) for controls and limits.

## Player, camera and HUD

Play enables [`-HideNativeVitals`](docs/GAMEPLAY_SESSION.md#native-healthstamina-hud).
It hides KCD2's stats, both equipped-item squares, crosshair and action
hints during Minecraft play. The compass and subtitles remain available.
Original visibility returns on stop or loss of contact with Minecraft. Separate
diagnostic profiles keep KCD2's HUD unless they enable this option.

The [`-Hands` profile](docs/GAMEPLAY_SESSION.md#minecraft-hands-and-held-items)
adds Minecraft's first-person arm and held-item
rendering to the HUD stream. A real-Minecraft automated check captures empty hand,
stone, sword, swing and inventory transitions with transparent world pixels and
normal cleanup. An automated live KCD2 check also shows the arm and held stone,
hides them in chat/inventory, and restores the stone after inventory closes.
This profile uses the player's vanilla skin and item models.

The WorldBlocks renderer now also supports classic Steve's full body, armor and
held items in its separate world/depth layer. Automated actual-Minecraft checks
verify front/back views, equipment, walking animation, camera follow, inventory
suppression and restoration of first-person hands.
In KCD2, **F5** now requests first person → back → front → first person;
Minecraft follows the acknowledged native camera. Automated live checks pass
visible Steve, back/front mouse look, inventory look suppression, placement,
two mined blocks and the full F5 cycle back to first-person hands with the HUD
still visible. A further automated two-game check passes six walking strides in
each third-person view, inventory suppression and first-person return. These are
scripted guest key events through the live bridge; physical KCD keyboard input
was not repeated in that check. Block reach stays anchored to the player's eye,
and an owned-block visibility check rejects hidden targets. The camera now clips
against both native scenery and actual owned Minecraft camera shapes; an
eight-block fixture passes native back/front clearance checks. Play asks KCD2
to hide Henry's character model in first person and both third-person views.
It restores the model when Play ends. The native player remains active.
During turns, Play feeds KCD2's latest verified camera direction back to
Minecraft and projects each world pixel into KCD2's current view. Minecraft
now sends a frame on each available render, with a default 60 FPS cap. It spends
the five extra views on areas that actually contain blocks. A fast turn can
show those blocks immediately, with more detail when they occupy a small
part of the view. If no extra views are needed the main view gets all 720 rows.
Turning in place uses a cheaper direct lookup. Walking still uses each
pixel's depth. Detail can still change when a large build fills several views.
Hands and HUD stay at 1280×720. If KCD2's view or depth cannot be
verified, the world layer waits for a valid frame.
The automatic [camera turn check](docs/GAMEPLAY_SESSION.md#camera-turn-check)
measures delivery rate, view timing and block alignment on a disposable save.
See [progress](docs/PROGRESS.md) for results and remaining limitations.
See [player rendering and perspective](docs/GAMEPLAY_SESSION.md#player-rendering-and-perspective).

## Block rendering and collision

The [`-WorldBlocks` profile](docs/GAMEPLAY_SESSION.md#minecraft-world-blocks) adds
building materials including planks, stripped wood, oriented logs and pillars,
wool, terracotta, glazed terracotta, concrete, ores and copper. You can place
crafting tables, enchanting tables, bookshelves, anvils,
grindstones, stonecutters, smithing tables, furnaces, blast furnaces, smokers, brewing stands, barrels, chests, hoppers,
clear, stained and tinted glass, plain and colored panes, iron bars,
slabs and stairs, fences, gates,
doors, trapdoors, ladders, walls, torches, lanterns,
buttons, levers, pressure plates, carpets, redstone blocks, lamps,
[target blocks](docs/GAMEPLAY_SESSION.md#target-blocks),
repeaters, comparators and redstone dust. Right-click a wooden gate, wooden
or copper door, or wooden or copper trapdoor to toggle it. Iron panels
need redstone. A full-height door uses two cells. Place dust on solid Minecraft supports. See
[redstone and supported surfaces](docs/GAMEPLAY_SESSION.md#redstone-and-supported-surfaces).
Minecraft renders their actual state models
into a transparent layer aligned to KCD2's camera. It also owns placement,
collision, mining and saved block states. Hovered blocks use Minecraft's black shape outline,
with the same targeting checks as mining. An automated two-launch Minecraft check places
dirt, planks, bricks and a sideways log, verifies fourteen model/outline/UI images, reopens
the same save and breaks all four. Automated live KCD2 checks also place dirt and
bricks, restore them after reopening, keep them visible through inventory, and
remove each with an aimed click. The selection border also passed an automated
KCD2 placement/inventory/mining check. Automated Minecraft checks also verify
slab merging, stair corners, partial collision and saved shape states. A native
half-slab check found a terrain-height issue, now fixed and covered automatically.
A subsequent automated KCD2 check placed the slab above ground, merged it and
mined it; native stairs and walking over partial shapes remain unverified.
The palette also includes 60 dry slab, 56 stair, 12 fence and 25 wall types.
Fences and walls use vanilla neighbor
connections, outlines, collision and saved states. Automated Minecraft checks
place/connect/remove/reopen them, walk up and down slabs/stairs, and verify that
fences block normal walking and jumping. Inventory suppresses movement on stairs.
An automated KCD2 check also selected, placed and mined an oak fence with its
actual model and selection outline visible. Native walls and walking over partial
shapes still await acceptance; some automated clicks required retries.
A white line with a dark border marks the selected block under the crosshair.
Captured ground hides blocks and their outlines through a depth-only pass, and
hands and HUD stay visible. Automated Minecraft pixel checks and a live KCD2
buried-slab check cover this pass. It uses the approximate collision heightfield
and does not by itself occlude blocks behind trees, buildings or NPCs.
The renderer now transports world colour/depth separately from hands and UI,
with automated pixel and save/reopen checks. Native depth ordering is verified
in KCD2 against a controlled opaque object: nearer native geometry hides the
overlapping Minecraft blocks, farther geometry stays behind them, and removal
restores the blocks. Hands and HUD remain visible. This uses reflected KCD2 DXIL
projection data and matching depth resources; foliage and NPC scenes still need
broader coverage.
Play can keep **4,096 placed blocks** across the captured terrain in a save.
The [building guide](docs/GAMEPLAY_SESSION.md#minecraft-world-blocks) covers
supported shapes and redstone. Turning and reloading at the 4,096-block limit
passed in Minecraft.
Smaller builds have also been exercised during movement in KCD2.

<details>
<summary>Earlier fixed-area walking and terrain diagnostics</summary>

These tests used separate saves, fixed routes and automatic returns. The
[repeat-session development profile](kcd2/MOVEMENT-LAB.md#repeat-sessions-in-one-kcd-process)
ran two bounded sessions in one KCD2 process. The first ended cleanly. The
second reached a timeout while recording completion, so final cleanup for
that test remains unconfirmed. On a return visit, Play can restart a
completed KCD2 session and resume the saved Minecraft world.

An optional [larger walking area](kcd2/MOVEMENT-LAB.md#larger-fixed-walking-area)
captures 8×8 metres of terrain instead of 4×4. An automatic two-game check now
passes walking beyond three metres, jumping, KCD player/camera following and
restoration. A separate Minecraft check passes top/side placement, breaks,
inventory and resumed walking on captured KCD terrain. Physical controls and
HUD composition also pass a combined live check in this area. The starting stone
now appears ahead of the initial camera view.

The [two-tile corridor lab](kcd2/MOVEMENT-LAB.md#two-tile-corridor)
joins captured terrain into a 12×8 metre surface without changing the coordinate
origin. An automatic two-game walking check now moves KCD's player and camera
across the original patch edge and back from Minecraft server positions, then
restores the starting position. HUD streaming and cleanup also pass. This route
uses scripted controls and a standalone HUD receiver. A separate extended physical
walking/HUD profile now accepts the same corridor. Its automatic Minecraft check
crosses the old boundary, keeps the HUD rendering, blocks movement in inventory
and returns to the origin. Replaying its recorded server path through KCD also
passes native movement and exact restoration. A foreground corridor check now
passes walking, hotbar controls and inventory suppression with Minecraft's HUD
visible: 157 native readbacks, 862 HUD frames and exact restoration. The user
reports everything worked, with acceptable remaining choppiness/delay. This live
run reached X=3.576m, so it did not cross the old X=4 edge; the earlier native
replay crossed 4.824m. A later combined run crossed the boundary (trace X=5.884m).
The combined walking, aimed blocks and inventory profile now also accepts this
corridor with `-CorridorWalking -RepeatSession`. Automatic real-Minecraft checks
pass on flat and captured terrain: cross the old edge, return, place on top and
side faces, break the blocks, use inventory and resume walking. All imported
terrain cells stay unchanged. The combined corridor live check confirmed
walking across the old edge and top placement, but stopped
at the aiming cutoff with cleanup incomplete. That cleanup bug is now repaired
and passes an automatic Minecraft regression: late placement, owned-block cleanup,
continued HUD, inventory and later walking. The normal six-action block sequence
also passes. The focused KCD2 follow-up now passes too: one top-face placement,
automatic removal of both stones, continued HUD and later walking. The user
confirmed it worked, and the controller verified cleanup and restoration. This
focused check did not repeat the boundary crossing or inventory sequence. The
earlier 8×8m combined live result remains valid. These bounded labs retain fixed
coverage; the separate gameplay `-Explore` entry implements on-demand growth.
An automatic [terrain-extension check](kcd2/MOVEMENT-LAB.md#terrain-extension)
now adds a third captured tile while Minecraft is walking, growing collision
coverage from 12×8 to 16×8 metres without moving the coordinate origin. Both
Minecraft threads confirm the handoff before walking beyond the old edge. The
actual Minecraft/HUD check and automatic KCD2 player/camera follower have passed,
including the return and restoration. This is one bounded tile admission from
three pre-captured tiles. Admission now works in the physical walking controller's
automatic Minecraft test with blocks and inventory: both sides cross X=8.837m and
return, the owned stone survives admission, and all 190 imported cells stay unchanged.
Native replay support for this combined profile is implemented but its live run is
pending. This historical lab performs one prepared admission; sustained building
and on-demand terrain acquisition now have separate gameplay entries above.

The separate jump diagnostic currently exposes a temporary KCD camera-height
deviation during landing; it is not counted as a passing walking check.

</details>

## What works today

Two-game checks use the **official KCD2 1.5.5 development build**.
Isolated Minecraft tests run the real client and integrated server with
scripted inputs. They cannot verify physical KCD2 input or native rendering.
The **retail 1.5.6 route remains blocked** by its loader and address-library
requirements.

| Capability | Verified scope |
|---|---|
| Automatic startup | [Two live launches](docs/PROGRESS.md#startup-and-automatic-recovery) opened the same test world across a KCD2 restart. Both displayed the Minecraft HUD and activated controls with zero input events. |
| Native HUD | Live Play checks cover hiding the native crosshair, stats and equipped-item panels, restoring them on exit and toggling Minecraft's HUD with F1. |
| NPC combat | Automated two-game checks cover sword, bow, crossbow and TNT damage to native NPCs. Incoming unarmed, sword, bow and crossbow attacks reduce Minecraft health in Survival. Shield tests use scripted attackers in isolated Minecraft. |
| Minecraft stone in KCD2 | Actual Minecraft-derived stone appears and disappears in the official KCD2 development world after vanilla placement/breaking. |
| Hotbar and Creative inventory | Minecraft's real UI is composited inside KCD2. Physical slot selection, inventory opening/closing, clicks, dragging and scrolling have passed live tests. |
| Creative flight | Native KCD2 takeoff, ascent, hover, inventory and landing pass an automated live check with the HUD visible. Actual-Minecraft fixtures also verify descent, horizontal/sprint flight and airborne save/reopen. Play uses sampled ground and owned blocks with a Y316 ceiling. Single-patch tests retain the 18 m cap. See the separate Elytra path below. |
| Elytra | Both games passed rocket-assisted flight, third-person gliding, terrain impact damage, landing and walking again. Saving and reopening a glide passed in isolated Minecraft. Terrain coverage and the height ceiling still apply. |
| First-person hands and held items | The `-Hands` profile renders the actual vanilla arm, selected item and swing animation in the transparent stream. Seven actual-Minecraft image checks pass. An automated live KCD2 check passes arm/held stone and chat/inventory hiding/restoration. |
| Third-person Steve | WorldBlocks connects F5 to KCD2's acknowledged camera. Live checks pass Steve, back/front mouse look, inventory suppression, placement/mining and first-person return. Automated guest key events also drive six walking strides in each native view. Camera collision passes against controlled Minecraft walls; physical third-person walking keys and long sessions remain separate acceptance. |
| Additional world blocks | A two-launch Minecraft check covers dirt, planks, bricks and oriented logs. Automated live KCD2 checks cover dirt and brick placement, reopening, inventory and aimed removal. |
| Native occlusion | A controlled opaque KCD2 object hides a Minecraft wall when placed in front of it. The wall reappears when the object moves behind it or is removed. Foliage, transparent materials and NPCs need broader testing. |
| Camera and block controls together | KCD camera look works outside inventory and stays still inside it. Right-click/place and left-click/break work in one fixed nearby cell during a bounded live session. |
| Minecraft aiming | After fixing KCD's default stone rotation, a live right-click places on the original block's top face and the next two clicks break both blocks, with matching Minecraft/KCD records and user confirmation. The standalone actual-Minecraft lab passes 28 targeting/control scenarios with synthetic host rays, including hotbar changes while an action finishes. |
| Movement groundwork | In an automatic two-game test, KCD follows walking/jumping from the Minecraft HUD world over sampled KCD ground, then returns the player to the starting position. The same save completes its HUD/inventory sequence. This bounded scripted lab uses a standalone HUD receiver; the separate gameplay path removes its timed return. |

<details>
<summary>Earlier physical walking tests, F8 activation and timing results</summary>

In the [physical HUD walking lab](kcd2/MOVEMENT-LAB.md#physical-walking-with-the-hud-in-kcd),
F8 starts a timed check. That lab uses a 200 ms playback buffer and
automatically returns the player to the starting position. **Play starts
automatically and F8 saves and stops it.** The lab's input windows and
buffer timing apply only to the tests described here.

The physical lab passes repeated movement with Minecraft's real HUD, normal return to the
starting position and cleanup. An earlier live run passes all **156 source points
and delayed KCD readbacks**. The user confirms it works, with a little delay remaining.
Camera delivery stays fresh and the native finish restores the exact origin.

The buffer preserves Minecraft's server motion timing. The live runs used
parser warmup and fixed-schedule sampling together, so their individual
effects on responsiveness remain unclear. At a lab boundary, release controls
before pressing again in an allowed direction. The default lab permits five
seconds of input plus one second of settling.
The optional `-ExtendedWalking` mode passes **15 seconds of input** plus settling
inside the same 30-second HUD session, including repeated steps after the old cutoff.
Walking and aimed blocks now also pass in one automated Minecraft fixture on flat
ground and captured KCD terrain: walk, place/break on top and side faces, reopen
inventory, then walk again. This uses scripted rays and an explicit protected
terrain/build region. A separate combined live profile now also passes in KCD2:
walk, place on the stone's top face, break both blocks, open and close inventory,
then walk again with the hotbar visible. The latest `TopFaceInventory` check has
matching records for all **155 movement samples/readbacks** and three block actions.
Minecraft stays still throughout its 1.85-second inventory window, then both client
and server resume walking. The user reports **“all worked!”** The subsequent
`SideFaceInventory` check also passes with 156 matched movement updates, side
placement, both breaks, stationary inventory and walking afterward. Its first
placement request expired before reaching vanilla placement; a later click succeeded.
That test left the intermittent input delay unresolved. Its aiming window
ends before automatic restoration.

The input-phase repair and a first-step downhill transition fix now pass together
in KCD2. In the earlier short run, accepted keys reached Minecraft's movement
bindings a median 0.11 ms after receipt. Median capture-to-receipt time was
16 ms. Neither measurement includes the time to display a frame.

</details>

**Current limits.** Play runs in a separate single-player development world.
Collision depends on sampled ground and supported Minecraft blocks. Some
native obstacles, block types and combat effects remain unsupported.

See the [gameplay guide](docs/GAMEPLAY_SESSION.md) for current controls and
limits, [progress and evidence](docs/PROGRESS.md) for verification, and
[issue reports](docs/KNOWN_ISSUES.md) for earlier failures and open problems.
Evidence files, game assets and saves referenced there are
local test artifacts and are not included in a clone.

## Get the source

The repository is public. Cloning over HTTPS does not require a GitHub account or
private-repository access:

```powershell
git clone https://github.com/gabrielpery/minecraft-kcd2.git
Set-Location minecraft-kcd2
```

Follow [Windows setup](docs/SETUP.md) for prerequisites, environment discovery and
builds. The tested stack uses Windows x64, PowerShell 7, Visual Studio C++ tools,
Minecraft 1.21.1/Fabric and JDK 24. Build helpers also accept JDK 21; the automated
aiming lab currently requires JDK 24. No game, launcher account, SDK archive or
prebuilt game-ready package is supplied.

After installing the prerequisites, the source build starts with:

```powershell
.\tools\Discover-Environment.ps1 -IncludeHashes -OutputPath .\runtime\environment.json
.\scripts\Fetch-References.ps1
.\scripts\Init-Session.ps1
.\scripts\Build-Native.ps1
.\scripts\Build-Minecraft.ps1
```

These steps fetch pinned source dependencies, create a local bridge token, and
build/test the components. They do not install MineCome into a game. Game tests
require your own legitimate installations and separate test worlds. Back up saves
before deployment, and do not load newer retail saves in the older development game.

## Development guides

- [Setup and source builds](docs/SETUP.md)
- [Architecture](docs/ARCHITECTURE.md) and [wire protocol](protocol/PROTOCOL.md)
- [Standalone Minecraft aiming lab](minecraft/README.md#standalone-aimed-stone-lab)
- [Native-to-Minecraft aiming lab](minecraft/README.md#aimed-stone-network-lab)
- [Aimed controls and bounded live test](docs/research/AIMED-CONTROLS.md)
- [KCD stone display and console controls](kcd2/TOOLS-TEST.md)
- [HUD compositor and physical controls](docs/research/HUD-COMPOSITOR.md)
- [Automatic movement and HUD lab](minecraft/README.md#standalone-hud-ground-movement-lab)
- [HUD-world movement connected to KCD](minecraft/README.md#hud-world-coupled-movement-test)
- [Physical walking with the HUD in KCD](kcd2/MOVEMENT-LAB.md#physical-walking-with-the-hud-in-kcd)
- [Sampled-ground movement labs](kcd2/MOVEMENT-LAB.md)
- [Current progress](docs/PROGRESS.md) and [known issues](docs/KNOWN_ISSUES.md)

| Directory | Purpose |
|---|---|
| `kcd2/` | KCSE adapter, original Lua integration and official-tools host |
| `minecraft/` | Fabric mod, vanilla gameplay integration and isolated labs |
| `protocol/` | C++/Java codecs, coordinate math and transport contracts |
| `tools/` | Environment discovery, asset conversion and synthetic host tooling |
| `scripts/` | Dependency fetching, builds, deployment and bounded test controllers |
| `tests/` | Protocol, parser, lifecycle and cross-language checks |
| `docs/` | Architecture, setup, research and verification history |

Bug reports and contributions are welcome through
[GitHub issues](https://github.com/gabrielpery/minecraft-kcd2/issues) and pull
requests. Include the revision, exact game build, test procedure and relevant log
excerpt. Keep game assets, tokens, account data and saves out of submissions.
For code changes, read [the engineering rules](AGENTS.md) and distinguish automated
checks from observations in the actual games.

## License and credits

MineCome's original source is **GPL-3.0-or-later**; see [LICENSE](LICENSE).
[Third-party notices](THIRD-PARTY-NOTICES.md) cover KCSE/libKCD2, ReShade,
Fabric/Gradle and architectural references including SkyCraft and EldenCraft.
Dependency and game-asset licenses remain their own. Minecraft and KCD2 executables,
textures, models, saves, account credentials and proprietary SDK archives are not
distributed in this repository.

# Resume checkpoint — 2 January 2027

## Dialogue and Journal

Paused after the combined check at the user's request. Both test games
are closed and the disposable gear pack is archived. Run
`367dfaae9735428fbd3173be0acd276b` verified the skill checks, visible
armoured player, original hose, temporary tunic and tracked Journal
objective in one session. Both interactions returned control. The host
then stopped about 8.7 seconds later on `native_input_or_velocity`.

On resumption, inspect `Terminal.rejected_motion` and actor 12 in samples
5,730–5,733 of the Tachov run. The last four positions are in the
local `tachov18-native.log`. Check the blank frame after the persuasion
tutorial separately. The completed dialogue and Journal check does
not establish a clean end to this run.

See [live evidence](PROGRESS.md#dialogue-portraits-skill-checks-and-the-journal)
and [controls](GAMEPLAY_SESSION.md#npc-interactions). The installed
bundle is `runtime/hud-portrait-20270101b`. It uses both outfit table
parts. Keep test worlds separate from Play. Preserve automatic activation,
60 FPS and both 12-chunk distances.

R starts native conversations. I opens KCD2's inventory with the Journal
tab. E opens Minecraft inventory. F8 only saves Minecraft. Native quests
belong to the current KCD2 world.

Preserve the compositor acknowledgement before hiding the matching
dialogue double, restoration on camera cuts, and the native menu loading
signal on slow first opens. Require a complete identity and position
pair before publishing any actor update. For the missing identity at 4,295,
see the Tachov replay in the progress log and `Test-GameplayCombatHost.ps1`.

## Earlier movement and combat context

[January Play results](PROGRESS.md#walking-starts-survival-hits-and-the-january-play-stop)
cover the last session exit, sword swings, NPC reactions and walking.
The unexpected stop came from the native velocity guard. Minecraft
saved normally. Keep the live-actor overlap check separate from damage
acknowledgements. For earlier terrain work see [walking and terrain](PROGRESS.md#walking-and-terrain).

A Troskowitz report and guard response now have native evidence. A full
Survival player-to-witness exchange is still separate. Preserve the unlocked
camera, one damage application and KCD2's own AI decisions.

Both 30 FPS and normal runs confirmed uphill steps. A deliberate
camera interruption also verified that a held ascent resumes once on
a fresh reading. Keep the original input lease and the single pending
camera request. Automatic startup was verified on a disposable world.

For a longer comparison start a fresh development world, then run the
following from the project root in PowerShell 7. The test creates its own
Minecraft instance.

```powershell
& './scripts/Test-KcdExploration.ps1' -BundleDirectory 'runtime/hud-portrait-20270101b' -Metres 72 -MeasureStride -MeasureStarts -LongWalk -Effects -Scenery -RouteDegrees -25
```

It timestamps 48 starts, then walks 32 m before Creative flight.
Use the new disposable world only when memory permits. Count foreground
runs only if `KCD_START_FOCUS` confirms all 48 starts. Compare
`native-frames.json` with the local results in
`runtime/evidence/camera-steps-20270101-1459/RESULTS.md`.
The two foreground medians fell from the former 24.47 ms to 17.64
and 21.55 ms at different frame rates. Both walks had zero stopped
frames. Keep the 100 ms endpoint and the original server tick rate.

For any unpaired start inspect `ViewTiming.Pose.first_steps[].window`
in `host-movement.json` before changing the dispatch budget. Older
evidence lacks these fields. The landing, slow-frame and worker
fixes passed replay and host tests after the last foreground run.
The local evidence folder contains `verify_results.py` for live
receipts and `verify_pacing.py` for repeatable movement comparisons.
The follow-up KCD2 launch stayed in the background and was closed
before Minecraft started. No need to repeat the manual input sequence.

[Gliding shots and hit reactions](PROGRESS.md#gliding-shots-and-hit-reactions)
cover boosted bows, the first arrow tick, native NPC recoil and movement
pacing. The game still owns hit results. Keep the launch limited to the
same accepted arrow, server tick and checked ray. Preserve the 100 ms
interpolation bound. Use `Test-KcdElytra.ps1 -GlideBow -MeasureStride`
in a **fresh disposable instance** for the original midair shooting
failure. Use `Test-KcdExploration.ps1 -MeasureStride -RouteDegrees -25`
for the uneven walking route. Compare `native-frames.json` with the
recorded runs in `runtime/evidence/airborne-combat-20261230-1646/RESULTS.md`.
First-draw timings are scripted release to Minecraft layer submission.
Do not equate them with physical mouse-to-screen delay.

[Resting arrows](PROGRESS.md#resting-arrows) passed in both games. The
new compositor needs the matching shader. Keep the pre-lens bundle and
rollback chain intact. Run `Test-KcdCombat.ps1 -ProjectileCheck` only in
a fresh disposable session for this regression. The saved colour and
depth planes also support the offline `--resting-arrow` shader replay.

[Flame and Harming](PROGRESS.md#flame-with-arrows-of-harming) can share
one hit. For a new disposable test, use `-FlameCheck -HarmingAmmo`
with `Test-KcdCombat.ps1`. The regular Flame test still uses plain arrows.
Keep both effects bound to the same shooter, projectile and native actor.

[Fire Aspect and Flame](PROGRESS.md#fire-aspect-and-flame-against-kcd2-npcs)
passed with a Fire Aspect II two-actor sweep and a Flame I bow. Fire
uses the vanilla model position and actor-specific approvals. Keep the
proxy invisible after potion visibility refresh. Both effects, including
the burning arrow on scenery, were visible in KCD2. See
`runtime/evidence/enchantment-fire-20261230-1500/RESULTS.md`.

[Sword sweeps](PROGRESS.md#sword-sweeps-against-kcd2-npcs) passed
with a plain diamond sword and with Sweeping Edge III in two fresh
connected worlds. The ray to each secondary must exclude the actor
first. The other exclusion slot can still hit its body. Local details
are in `runtime/evidence/sword-sweep-20261230-1444/RESULTS.md`.

[Projectile replies](PROGRESS.md#timing-projectile-replies) use one
strict decoder across XML and the log. Compare the first request with
the most recent 48, matching by sequence. Grouped arrows share a
publication time. Both latest crossbow runs had zero waits after launch.
The first flight tick can still wait for KCD2. Preserve the
[late-reply fallback](PROGRESS.md#drawing-arrows-through-a-late-reply)
for busy frames. See `runtime/evidence/flight-reply-20261230-1540/TIMING.md`.

[Connected minecart travel](PROGRESS.md#riding-a-minecart-in-kcd2)
passed. The two-game test checks boarding, a 3.01 m powered ride,
dismount, camera and resumed walking. See
`runtime/evidence/ride-connected-20261230-1407/RESULTS.md`.

[Arrows of Harming](PROGRESS.md#arrows-of-harming) passed a live
partial bow draw and a Piercing I shot through two native targets.
The recorded runs are in `runtime/evidence/harming-20261230-1353/RESULTS.md`.

[Arrow motion](PROGRESS.md#arrow-motion-after-a-hit) now keeps the
completed move through Piercing targets. Multishot passed without a
mid-flight wait in the latest connected run. Slow initial replies can
still hold launch. See `runtime/evidence/arrow-motion-20261230-1344/RESULTS.md`.

[Riptide and input recovery](PROGRESS.md#riptide-and-input-recovery)
passed against a live KCD2 NPC. A deliberate hitch after the walk
expired both input leases. One pause and resume followed, then a clean
save. Check `runtime/evidence/riptide-connected-20261230-1249/RESULTS.md`.
The display-lens upgrade replaces the add-on and matching shader. Preserve the previous
bundle and the inherited backups.

[Fast restart](PROGRESS.md#reopening-play-without-restarting-kcd2)
passed two sets of three Survival launches in the KCD2 development window.
Run the same launcher again when the terminal offers a faster restart.
Every session still starts a fresh hidden Minecraft client. If a save or
release check fails, keep the evidence and use a fresh KCD2 process.
The last set saved on one short F8 tap after respawn, with inventory open
and after walking. Check `runtime/evidence/play-restart-20261230-1203/RESULTS.md`
for the exact records.

[Survival recovery](PROGRESS.md#survival-recovery-across-restarts)
passed in three launches of Minecraft and three connected stages.
`/minecome death track` points to the latest death block. The player
walked back, picked up the three diamonds and kept them on reload.
The KCD2 window accepted the confirmation menu and returned to walking.
For a future regression, use one disposable recovery directory across
all three stages. Verify remote blocks on the client after respawn.
The loaded terrain can grow during a return walk, so compare each new
tile with KCD2 and retain the previous terrain digest.

[Focus, sound and projectile checks](PROGRESS.md#play-focus-sound-and-projectile-motion)
passed in the development game. Switch back to KCD2 and release all keys
and buttons to resume. F8 still saves and stops. The Play launcher checks
the Java session in Windows and warns about mute or zero volume. Only the
user's explicit Windows mixer adjustment changes that setting. Play hides
the native crosshair. F1 also hides Minecraft's crosshair, hand and HUD.

[Directional shields](PROGRESS.md#directional-shields) passed with
KCD2 bow and crossbow NPCs. Keep the raw missile velocity and attacker
identity separate. The seven-hit Minecraft check deliberately puts the
sampled attacker on the opposite side from the incoming shot.

For [incoming hit timing](PROGRESS.md#incoming-hit-timing), compare
`Combat.Incoming.DeliveryReceipts` in `host-movement.json` with
`combat.incoming_receipts` in `gameplay-session.json`. A hit can be sent
before the next actor sample. The native RPG log and Lua clocks can
differ by hundreds of milliseconds. Use host UTC times to measure
transport. Preserve the actual source times for attribution and pacing.

[Third-person flight and landing](PROGRESS.md#third-person-glide-and-landing)
passed in both games with an offhand rocket and scenery sampling. For a
repeat, use `Test-KcdElytra.ps1 -LandAfterBoost` in a fresh development
world. A steep rise can deal normal Minecraft wall damage. The Lua
regression covers a 1.397 m native head after landing. The passing
live repeat settled at 1.606 m without the correction.

Ordinary Play uses the shared projectile channel. Compare
`Combat.Projectiles.Timing.First` and `Timing.Recent` in `host-movement.json`
with `combat.projectiles.recent_traces` in `gameplay-session.json`.
`BlockedByPriorMs` is part of `QueuedMs`. Add queue, HTTP, receipt and
publication once. Check `ViewTiming.SplitVolleyRequests` for URL splits.
Never extrapolate through an unconfirmed segment or retry an impact.

[Offhand tridents](PROGRESS.md#offhand-tridents) passed an offhand
Riptide contact in a Minecraft pool and a connected Loyalty throw
past the sampled ground. The trident landed back in the free slot
beside the selected sword. Test with `Test-GameplayRiptide.ps1 -Contact`
and `Test-KcdCombat.ps1 -BundleDirectory $bundle -TridentCheck`.

[Offhand archery](PROGRESS.md#offhand-archery) passed with bows and
crossbows. The two-game checks use the same F action as Play before
and after the scenery shot. The crossbow check then drinks an offhand
potion and fires Multishot. The bow check covers an empty swing and
attacking during a draw. The Loyalty trident stayed visible beyond
the walking area. All checks use disposable worlds.

[Play startup, movement and TNT](PROGRESS.md#play-startup-walking-response-and-tnt-cleanup)
passed in the development game. Play now waits for a post-load pose
before taking over the HUD. The failed launch saved normally after the
HUD lease ended. Look at the primary failure before any cleanup errors.

The [automatic launcher and recovery checks](PROGRESS.md#startup-and-automatic-recovery)
passed on a fresh world and after a KCD2 restart in the same disposable
world. Both runs had zero input events. Keep the terminal open and KCD2 in
front with controls released. F8 saves and stops active play. When the
test launcher exited during active play, Minecraft saved and closed in
1.67 seconds. Running Play again with KCD2 still open correctly waited
for that game to close and reopened the same save with the HUD active.

[Walking and flight checks](PROGRESS.md#walking-and-flight-verification)
measured a 30.1 ms median and 40.6 ms p95 across 192 scripted starts,
previously 40.2 and 60.4 ms. These timings omit keyboard hardware and
display. The old 224 ms outlier crossed multiple host stages. Use the
matching pose and camera sequences and retained timing windows to
diagnose any recurrence. No change to FPS settings is required.

The [live TNT checks](GAMEPLAY_SESSION.md#live-tnt-chain-checks) cleared
10, 20 and 30 charges, including 30 on the slope after a long trip.
Each test uses a separate disposable Minecraft world. If an entity
sticks again, retain the run folder and compare the two UUID lists
with completed blast receipts and the compositor's empty frame count.

The [launcher and villager checks](PROGRESS.md#first-combined-play-and-merchant-checks)
passed with both games. A Windows click in KCD2 selected an offer,
E closed the menu and the camera followed the next step. Two process
starts resumed the same test save. A third launch waited for foreground
focus and activated without a start key. Keep the original Play save
separate from all test instances.

[Crossbow rockets](GAMEPLAY_SESSION.md#crossbow-rockets) passed a single
slot-switch and shot followed by death in flight, one burst across
respawn and no leftover projectile. The host reply was simulated.

[Boats](GAMEPLAY_SESSION.md#boats) passed placement, chest access from
shore and aboard, rowing, water dismount, mounted quit, cargo recovery
and hull removal in standalone Minecraft. Verify the KCD2 view on water
when memory permits. Native lakes do not supply the Minecraft fluid.

[Survival TNT across respawn](GAMEPLAY_SESSION.md#charges-still-lit-at-respawn)
now keeps the original igniter and remembers arrival before knockback.
The 96 m and 544 m paired walks recorded [post-reply camera joins](PROGRESS.md#share-the-next-camera-sample-with-the-walking-step)
along with the input-to-camera timings.

[Armour stands and frames](GAMEPLAY_SESSION.md#armour-stands-and-frames)
and [leads and name tags](GAMEPLAY_SESSION.md#leads-and-name-tags)
passed the standalone Survival save, reload and item recovery tests.

[Wolves and armadillos](PROGRESS.md#wolves-and-armadillos) passed the
standalone Survival walks, crafting, travel, defence and reload checks.

[Combat reply timing](PROGRESS.md#combat-checks-in-the-development-world)
passed in both games. The bow sent 12 direct replies with four trace
wait ticks. TNT sent four direct replies with no channel wait. Neither
run used log fallback. The final 553 m route received 881 of 881
scenery samples with one recovered replacement.

[Horses](GAMEPLAY_SESSION.md#horses) passed taming, saddle and armour
inventory clicks, a ride to a simulated wall, a charged jump, Shift
and a mounted stop in Minecraft. A separate Survival walk found the
same two wild horses after a reload. Check real mounted camera height,
inventory input and collision with native scenery during a live session.

[Flight near scenery](PROGRESS.md#flight-past-static-scenery) passed
the standalone wall, landing and packet tests. Confirm a real near-vertical
surface in KCD2 when memory permits. Narrow objects can escape the rays.

[First-step timing](PROGRESS.md#earlier-walking-from-rest) improved
in isolated Minecraft. The latest 48-start comparison measured 12 ms
median to the first confirmed step and 28 ms at p95. The connected
96 m route measured 18.5 ms median to the server and 51.1 ms median
to the returned native camera sample (68.2 ms p95 across 48 starts).

[Minecarts](GAMEPLAY_SESSION.md#minecarts) passed a powered ride,
Shift dismount, boarding again and stopping Play in the seat. A second
route ended at the terrain edge. Both reopened beside the same cart.
Chest and hopper storage passed separately. Check the mounted camera
and physical boarding controls in KCD2 when memory allows.

[Rails](GAMEPLAY_SESSION.md#rails) passed a Survival layout, reload,
power and support removal in standalone Minecraft.

[Wall placement](GAMEPLAY_SESSION.md#building-against-walls) passed with
recorded Minecraft cells and simulated static contacts. Check for an
optional `wall_normal` in the v3 aim at a flat, close KCD2 wall. The new
Lua module loads per session. A native actor or ambiguous hit should leave
the field absent.

[Pick Block](GAMEPLAY_SESSION.md#pick-block) uses middle-click in the
world. Both launchers found the new add-on. The client and server agreed
in Survival and Creative. Physical middle-click still needs a live check.

[Play-Survival.cmd](../Play-Survival.cmd) starts a separate world with
[one-time supplies](GAMEPLAY_SESSION.md#survival-start). Both launchers
passed preflight. A fresh Survival start, crafting table, reload and
wooden pickaxe passed in the isolated guest without chat commands.
[Outcrops](GAMEPLAY_SESSION.md#finding-ore) are opt-in through the new
Survival save. The test also mined stone, picked up cobblestone and
verified a second reload. Use `/minecome survey iron` in chat. Diagonal routes have
[sand and gravel](PROGRESS.md#gathering-sand-on-foot) and eastward
pastures can supply wool. Bone meal can [spread grass and grow flowers](GAMEPLAY_SESSION.md#grass-and-flowers).
[Waypoints](GAMEPLAY_SESSION.md#waypoints) persist with the save.
Use `/minecome mark home`, `/minecome track home` and
`/minecome visit home` on a clear, loaded route.

[Riptide](GAMEPLAY_SESSION.md#riptide) passed a 26.57-block crossing
and a launch to the coverage edge in standalone Minecraft. The Windows
bridge and Lua accepted the full recording with simulated engine calls.
[Spin contact](PROGRESS.md#riptide-contact) passed with a simulated
actor and a live KCD2 NPC. Use `Test-KcdCombat.ps1 -RiptideCheck` with the installed bundle.

[TNT selection and cleanup](GAMEPLAY_SESSION.md#tnt-selection-and-cleanup)
passed on sloping ground in standalone Minecraft. Run
`Test-KcdTnt.ps1 -ScriptedWorld` on a fresh instance and a level KCD2
view to check the connected camera without desktop input.

[Offhand rocket boosts](PROGRESS.md#offhand-flight-with-sound) passed in
both games. `Test-KcdElytra.ps1 -OffhandElytra` measures visible swing
motion, audio, consumption and the KCD2 camera. Standalone Survival also
covered landing.

[Nearby static scenery](GAMEPLAY_SESSION.md#nearby-static-scenery) is on
in interactive Play. Both Minecraft owners passed the synthetic wall test.
Check native publication and timing with `Test-KcdExploration.ps1 -Scenery`
and verify a real wall before claiming live collision.

[Wooden signs](GAMEPLAY_SESSION.md#signs) use the regular Minecraft
editor. Press Escape to save your text.

[Piercing I](PROGRESS.md#piercing-through-two-kcd2-npcs) passed against
two KCD2 NPCs in one flight segment. The same bolt landed on scenery.
The [crowded targets](GAMEPLAY_SESSION.md#crowded-targets) check used
Minecraft with simulated native contacts. A [single-star firework](PROGRESS.md#blast-cover-and-paired-firework-damage)
now reaches two live NPCs lined up behind one another. Include
`-CrossbowCheck` in any regression around blast exposure. Keep the
independent collision class enabled. Only verified actors may be skipped.

[Scaffolding](GAMEPLAY_SESSION.md#scaffolding) supports climbing and side platforms.

[Concrete powder](GAMEPLAY_SESSION.md#concrete-powder) falls and hardens in water.
[Fish in a player-built pond](GAMEPLAY_SESSION.md#fishing) with a rod.
[Campfires](GAMEPLAY_SESSION.md#campfires) cook four portions outdoors and preserve their contents on reload. Optional [night encounters](GAMEPLAY_SESSION.md#night-encounters)
now persist in Survival-start saves. Recheck the [target border](PROGRESS.md#a-visible-border-on-the-current-mining-target)
and [bursting charges](PROGRESS.md#tnt-bursts-at-terrain-boundaries) in the
composed KCD2 view when memory allows. Minecraft alone passed the
missing-target, reload, [ten and twenty charges](PROGRESS.md#larger-tnt-chains), redstone and creeper checks.

Play starts automatically when both games are ready and KCD2 has focus
with neutral controls. F8 saves and stops Play. See the
[automatic startup and route checks](GAMEPLAY_SESSION.md#check-automatic-play-and-movement-timing)
and [input delivery checks](PROGRESS.md#camera-and-key-delivery).
[Direct camera reply conversion](PROGRESS.md#direct-camera-replies)
passed archived frame parity. The [paired routes](PROGRESS.md#connected-terrain-and-render-checks)
measured camera return time and verified [travel commands](PROGRESS.md#travel-commands)
after landing. On the last 544 m route the log reported
`solo_writes=10`, `paired_writes=35`, `paired_views=0`, 94 joined
walking views and 49 pose wakes. The changed camera sample came back
in 50.9 ms median and 67.9 ms p95 over 48 starts. The route, heading
and world must match before drawing performance comparisons.

The current launcher requests terrain as the player travels, enables effects
unless `-MuteMinecraft` is selected and supports hotbar scrolling. The world
palette now covers [targets](GAMEPLAY_SESSION.md#target-blocks), redstone blocks, lamps, buttons, levers, dust,
repeaters, [comparators](GAMEPLAY_SESSION.md#comparators),
[observers, droppers](GAMEPLAY_SESSION.md#observers-and-droppers) and
[pistons](GAMEPLAY_SESSION.md#pistons). It also supports
[waterlogged building shapes](GAMEPLAY_SESSION.md#water-and-irrigation),
[swimming](PROGRESS.md#swimming-in-player-built-water),
[oak and birch trees](GAMEPLAY_SESSION.md#trees),
[bed checkpoints](GAMEPLAY_SESSION.md#beds),
[Ender pearls](GAMEPLAY_SESSION.md#ender-pearls),
[thrown items](GAMEPLAY_SESSION.md#throwing-items) and
[lava generators](GAMEPLAY_SESSION.md#lava-and-cobblestone). See the
[lava checks](PROGRESS.md#lava-and-renewable-cobblestone) and
[glass and mining checks](PROGRESS.md#glass-water-and-survival-mining). Read the
[Play checkpoint](PROGRESS.md#play-controls-terrain-and-redstone) before
repeating any diagnostics. Use `Test-KcdExploration.ps1` and
`Test-KcdElytra.ps1 -ScriptedWorld` with fresh test worlds for unattended
two-game checks. These drive the official game APIs and the guest controls.
Use `Test-KcdSavedTrip.ps1` with the resulting evidence for a restart on a
copy. A kilometre round trip, lamp unload and return, and grounded and
Elytra restarts all passed. A byte-checked backup of the formerly failing
Play glide now reopens with all seven loaded states and a confirmed
position reset. An early stop before UI readiness released the join hold.
The saved-trip diagnostic only copies a matching backup in a dedicated
runtime evidence folder. Never point a test at the active Play folder.
The 48-start route returned the KCD2 camera in 85 ms at the median and
133 ms at p95. These checks cannot measure the user's physical keyboard,
speaker output, foreground FPS or scanout.

Enchanting, bookshelves and the floating book work. Henry's character slot
now stays suppressed across Play views. See the [latest evidence](PROGRESS.md#enchanting-and-kcd2-player-visibility).
The native draw call has no flag getter. At the next visual opportunity,
check looking down in first person and equipment after F5. The respawn
test needs nine valid tiles. The last successful fresh tools run started
near (128.179, 2032.651, 57.519). Leave rejected terrain unavailable.

Anvil repair, renaming, combining equipment and books, degradation and gravity
are implemented. See [the anvil results](PROGRESS.md#anvils) and
[controls](GAMEPLAY_SESSION.md#anvils). Keep using disposable test instances.

Grindstones now work on the same bundle, including XP pickup, repair,
disenchanting and floor, wall and ceiling placement. See the
[grindstone results](PROGRESS.md#grindstones-and-experience-orbs).
Run `scripts/Test-GameplayGrindstone.ps1` for the three isolated checks.
For the connected test use `-BundleDirectory $bundle` with a fresh tools
world. Clicks and aiming are scripted. No separate manual retest is pending.

[Smithing](PROGRESS.md#smithing-tables) passed the isolated upgrade, trim,
cancellation and command-free reload check. Use
`& ./scripts/Test-GameplaySmithing.ps1 -BundleDirectory $bundle` with the
loaded development game to check the live screen. Keep Play instances
separate from these fixtures.

Held drinks, shields in either hand and hotbar armour and Elytra swaps
passed isolated Minecraft tests. See [equipment swaps](PROGRESS.md#hotbar-equipment-swaps).
Cover the new controls together when checking the live window.

Play now stores [4,096 blocks](PROGRESS.md#larger-builds-and-frame-cost).
The full turn and reload passed in isolated Minecraft. The KCD2 courtyard
check stays at 60 blocks. Use the fixed 256-cell fixture for shader replay.

[Gates and trapdoors](PROGRESS.md#fence-gates-and-trapdoors) passed a
two-launch Minecraft test. [Two-cell doors](PROGRESS.md#double-height-doors)
also passed placement and command-free reload in Minecraft.

[Chests](PROGRESS.md#chests) and [brewing](PROGRESS.md#brewing-stands)
passed two-launch Survival storage checks on isolated saves. See
`scripts/Test-GameplayChests.ps1` and `scripts/Test-GameplayBrewing.ps1`.

[Stonecutting and pillager crossbows](PROGRESS.md#stonecutters-and-ranged-mobs)
passed isolated Survival checks using the smaller fixture heap. Play
still uses 4 GiB. For movement check the [first-step schedule](PROGRESS.md#first-step-sampling)
and report measured results from a two-game route separately.

[Block tools](PROGRESS.md#block-tools), [water and irrigation](PROGRESS.md#water-and-irrigation)
passed isolated Survival checks. Use the same Play bundle for the next
connected check. Include a turn past a filled basin if time permits.

## Performance checkpoint

The figures here refer to the earlier foreground walk. For the newer
isolated control and terrain measurements see the Play checkpoint above.
That foreground walk ran at 102.11 KCD2 FPS and 59.17 published Minecraft FPS with 12 / 18 ms
median / p95 direction age. All 2,983 measured turn frames reprojected.
See [the final comparison](PROGRESS.md#powershell-bridge-and-stopping-point-for-tuning).

```powershell
$run = 'runtime/evidence/gameplay-kcd-20261217-233319-94e699c8cdf84d879b8ddedd0b3bf69e'
& ./scripts/Measure-GameplayFpsSweep.ps1 -EvidenceDirectory $run
& ./scripts/Test-GameplayCameraTurnEvidence.ps1 -EvidenceDirectory $run -RequireContinuousTurns -RequireGpuDepth -RequireInputWake
& ./scripts/Test-GameplayTurnWall.ps1 -EvidenceDirectory $run -Courtyard -DuringSweep
```

For a future comparison, use the 14 December procedure below with
`-MinecraftFpsSweep 60,60,60`. WorldBlocks evidence updates on change and
shutdown. Its timestamp alone cannot establish whether Play is running.

## Previous run on 14 December

The 14 December tests used `runtime/hud-play-input-ready-20261214-b`.
Keep the logged-in user's Play world out
of all replay tests. The launcher preflight checks the exact tools
executable, proxy, shader compiler, add-on and shader.

See [the latest comparison](PROGRESS.md#release-check-for-the-camera-and-side-panels)
and [camera checks](GAMEPLAY_SESSION.md#camera-turn-check).

```powershell
$prior = 'runtime/evidence/gameplay-kcd-20261214-185848-919471af3efb41d889782cc99efe9b4d'
$run = 'runtime/evidence/gameplay-kcd-20261214-213222-834966f4b36a43cf82f1e7acd9c9fdbd'
& ./scripts/Measure-GameplayFpsSweep.ps1 -EvidenceDirectory $run -CompareWith $prior
& ./scripts/Measure-GameplayFpsSweep.ps1 -EvidenceDirectory $run
& ./scripts/Test-GameplayCameraTurnEvidence.ps1 -EvidenceDirectory $run -RequireContinuousTurns -RequireGpuDepth -RequireInputWake
& ./scripts/Test-GameplayTurnWall.ps1 -EvidenceDirectory $run -Courtyard -DuringSweep
Get-Content "$run/inactive-pan.json" -Raw | ConvertFrom-Json
```

For a new trial use `Prepare-NativeDepthFixture.ps1 -Courtyard` on the
disposable `runtime/gameplay/walk-20261214-tiles-a` with a fresh destination.
Use a new tools process and `Test-KcdGameplayCameraTurn.ps1 -Replay Courtyard -MeasureBaseline -MeasureWorkload`.
Keep KCD2 in front. This records both FPS measurements on the same engine
counter and stops Minecraft normally. The inactive comparison requires
the same KCD2 process and unchanged game log. `camera_walk` measures the
walk. Do not use the last 64 stationary samples to describe it.

Use `-WaitForNativeHud -RequireGpuDepth -RequireInputWake -MinecraftFpsSweep 60,70,0,60` for the latest sequence. The last
value controls walking. The other sequences below were `0,60` and
`60,70,90,0`. They finish with capped and uncapped walking respectively.

```powershell
& ./scripts/Measure-GameplayFpsSweep.ps1 -EvidenceDirectory 'runtime/evidence/gameplay-kcd-20261214-175245-6a443b49941846008a4359aec011492e'
& ./scripts/Measure-GameplayFpsSweep.ps1 -EvidenceDirectory 'runtime/evidence/gameplay-kcd-20261214-175711-304ca9c7e8da497caab201b67f8e5acd'
```

Keep 60 as the Play default. To try 70 for one launch, use
`.\Play-MineCome.cmd -MinecraftFps 70`. The latest walking pan delivered
59.11 published FPS with 101.36 KCD2 FPS and 12 / 19 ms camera age.
The inactive route measured 115.90 FPS. This run disabled profiling.
The session receipt also records
`side_block_draws` and `side_block_culled` across all rendering phases.
Unlimited rendering made KCD2 slower and delivered older directions.
The combined GPU colour and depth transfer, extra depth lock retries
and process scheduling changes were tested and removed. The fresh
composition comparison below put 0.770 ms of the 1.187 ms gap before
HUD attachment. The next useful comparison would separate the background
Minecraft render workload from the movement worker while checking the
same two FPS counters, the original camera timestamps and turn coverage.
Use the optional GPU depth check only on supported hardware. The
conventional fallback can be tested without that flag.

To isolate the HUD, add `-MeasureComposition` and compare the two
stationary pans. Omit `-MinecraftFpsSweep` for this test. The run in
`runtime/evidence/gameplay-kcd-20261214-213913-6ac6c7dfa8894c2fb946ac1199955328`
measured 106.05 FPS before attachment, 102.89 after attachment,
101.56 while walking and 115.48 after exit. Earlier trials under
`runtime/evidence` include

- Direct publication with the two standing comparisons, `gameplay-kcd-20261214-171320-e98e754766894170bed5a15c760572c9`
- Previous normal run, `gameplay-kcd-20261214-164922-4a77f7951d8e49449f6167bc802cf8b7`
- Before command-list changes, `gameplay-kcd-20261214-162646-ee5111993eab49a3b37cabe76020bad5`
- After command-list changes, `gameplay-kcd-20261214-163318-82892241cdeb42c88b87957c55e0153b`
- Normal launch with writer wake only, `gameplay-kcd-20261214-164029-59bc9b78f5c54acc83ec35d0d075aeec`
- Interrupted walk with four input events, excluded, `gameplay-kcd-20261214-164549-f52636f757134ff7852694990eed8b57`
- Previous release with additional read-only camera controls, `gameplay-kcd-20261214-161642-3a8184d2ae3f43e789b0fa576a1c9e20`

The previous two-pass shader is in local
`runtime/evidence/world-two-pass-20261214/MineComeWorldHud.fx`.
Earlier captures for comparisons

- Before the depth and first-person changes, `runtime/evidence/gameplay-kcd-20261214-160651-dc1d3a06541f43c8a05a9a1cff295517`
- Before the wake adjustment, `runtime/evidence/gameplay-kcd-20261214-160208-be6c88f1f29147309e54a5a09b277889`
- Previous build with workload counters, `runtime/evidence/gameplay-kcd-20261214-155622-10fe074f2cdc462a96903b4fd9510df4`
- Previous build without workload counters, `runtime/evidence/gameplay-kcd-20261214-154758-0324a95a5f3342c8ac06215571f1c5b0`
- Before this pass, `runtime/evidence/gameplay-kcd-20261214-142939-3b75c36883f54cb88d883625dc2eac39`
- Clock fix, `runtime/evidence/gameplay-kcd-20261214-144914-f902450f71e5463db16582b642dc05c7`
- Directory reads, `runtime/evidence/gameplay-kcd-20261214-145324-64bbe9895f1048eb9dc7fb553adfc9b0`
- Earlier descriptor build with native profiling, `runtime/evidence/gameplay-kcd-20261214-150039-9ad05a81f9964c4cb1ed393746c86233`
- Previous build without profiling, `runtime/evidence/gameplay-kcd-20261214-150447-5ec02882f20b486b8c95fa12aa3cbde4`
- CPU and GPU profiling with ordinary uploads, `runtime/evidence/gameplay-kcd-20261214-152944-01aed76eb448482880cc068d2ef01dfa`
- CPU and GPU profiling with local uploads, `runtime/evidence/gameplay-kcd-20261214-153746-827efac86261444ea3d66278c863ae58`
- Early buffer return before the readback change, `runtime/evidence/gameplay-kcd-20261214-154304-fb3c3256c6174d579881168ee6a27687`

Keep the exact identity, orientation, age and surface coverage guards,
including layout registration at AddonInit. The old missing-layout run
`runtime/evidence/gameplay-kcd-20261214-141529-46520b247bee4a1f8ffe4eeb04607e2b`
must still fail verification.

On the first unprofiled run with local uploads KCD2 measured 108.64 FPS
active and 129.63 inactive. The walk's camera request gap was 23 / 30 ms
median / p95. Draw direction age was 8 / 14 ms. No turn frames were skipped.
Use `Measure-GameplayFrameTiming.ps1 -EvidenceDirectory <run>` on the
two CPU and GPU profiling runs above. The mean GPU copy fell from
431 to 58 µs, while the moving effect group still cost about 275 µs.
The CPU and GPU stages overlap. Do not infer a guaranteed FPS improvement
from those savings. Check `gpu_staging.worker_copies` before interpreting
results on systems that may lack D3D12 GPU upload support.

Moving the fence signal to the end of the frame produced the same gap
(1.558 ms/frame) and was rolled back. The local experiment and patch
are in `runtime/evidence/gameplay-kcd-20261214-151426-d4a5b133af79449ebfaa442cb6065c89`.
The preceding readback change ran at 107.76 / 128.11 FPS active / inactive.
It delivered 59.31 guest frames/s and all 2,620 turn frames. Camera
requests during walking stayed at 23 / 30 ms median / p95, and request
to aim remained 12 / 20 ms. Capture to upload was 16 / 22 ms. Only two
images completed on the third idle poll. Keep the 4 ms copy reserve.

The previous release measured 110.98 / 131.14 FPS active / inactive,
59.26 guest images/s and 3,176 / 3,176 turn frames. Request to aim was
12 / 19 ms, request interval 24 / 29 ms and orientation age at draw 7 / 14 ms.
The small reduction in additional frame time is within run-to-run variation.
See `reader1-pan.json`, `reader2-pan.json` and `control-pan.json` in the
previous release directory for the separate read-only request experiment.
The new standing comparison measured 116.96 FPS before HUD activation
and 111.66 with it, against 130.57 after shutdown. Next, separate the
cost of running the movement bridge from running the offscreen renderer.
Compare the same standing pan with and without full guest image readback
in a disposable diagnostic. Keep normal Play and its input rules unchanged.
Use engine markers and compare the number of actual guest renders as well
as the frame rate of KCD2.

Preserve the 60 FPS guest target, full output size, point sampling and
depth checks. The five synthetic mask crossing differences on the previous build
also occur with the previous depth buffer. Compare against both that
buffer and the independent ideal geometry if changing depth reconstruction.

## Previous checkpoint — Elytra flight and rockets

Normal Play/WorldBlocks supports vanilla Elytra equip/jump/glide/steer and
main-hand rocket boost. Inventory/chat/stale authority hold only the exact client
player's travel. Actual swept collision remains vanilla; every glide step is
checked against captured terrain, the 18m ceiling and an 80m/s cap. Native eye
height is .4 while gliding and returns to standing. Old HUD-only Flight cannot
supply that posed camera and holds Elytra instead; normal Play is supported.
Gliding saves use a distinct checkpoint plus vanilla FallFlying NBT; reopening
holds pose/position through attachment, then resumes. Creative/falling saves remain
compatible. Source notes: `docs/research/ELYTRA.md`.

Do not repeat completed manual controls tests. Automatic evidence:

- `gameplay-elytra-20261117-185543-0fee00c772e74951b69dbee40f81c959/verification.json`:
  actual Minecraft equip, steering, rocket consumption/boost, inventory hold,
  landing with damage, walking and negative cases.
- `gameplay-elytra-20261117-185901-b0b06a2f281b4a9081df43a344b678e7/reverification.json`:
  both real mid-glide save/reopen phases passed; corrected verifier checks health
  at reopen rather than after the subsequent damaging landing. No rerun needed.
- `gameplay-flight-20261117-185650-13d46d801bd44088afd981f62a21731b/verification.json`:
  Creative flight and airborne reload still pass.
- `elytra-native-eye-20261117-185657-cbdcba0f17ba4e3b90faf7912350a2c1/verification.json`:
  native .4 eye and standing restoration, ten receipts each.
- `gameplay-kcd-20261117-190941-e678149fcb784524a2755476eb85fd36/native-elytra-verification.json`:
  coupled glide 3.56m, correct eye, inventory hold/resume, gliding save, 150 continued
  compositor/reprojection advances and complete cleanup. Uses real host view;
  fixture writes no camera, position, ability or glide flags.

Paths are under `runtime/evidence/`. Focused block 418/movement 46/glide 17/native Lua 47/
host 48/respawn 13/batch 17 checks pass. Scripts: `Test-GameplayElytra.ps1` (also
`-Persistence` and `-VerifyEvidenceDirectory`) and `Test-KcdElytra.ps1` (also verify).
Native fixture must use actual altitude and balanced server-timed jump holds:
terrain admission legitimately releases controls, so a stale fixture held-set
cannot be assumed to remain pressed. It pauses briefly before final camera proof.

Both games are closed normally. Renderer remains installed/unarmed; Play picks up
Java/script changes without reinstall. Tests used separate owned worlds; the
user's Play save was untouched. Native per-process session guard still requires
normal restart between connected checks; do not bypass it.

Updated 30 December. Main-hand and offhand rocket boosts passed. A
rocket-assisted landing and a third-person glide remain separate checks.
Full native walls, roofs and branch collision and unrestricted flight
remain unverified. Preserve the completed barrel and
crossbow milestones below.

## Prior checkpoint: persistent storage barrels verified

Barrels now work in the normal WorldBlocks/Play path: place, open the real 27-slot
screen, store/retrieve, close/reopen, retain contents across saves and mine them
with correct contents drops/tool wear. All six orientations and open/closed models
are supported. Exact block-entity and handler identity checks preserve ownership.

Automatic checks passed; do not repeat manual inventory/mining sequences:

- `gameplay-storage-20261117-183741-0b7eb35f80bd44c7a11c40fecd900f27/verification.json`:
  actual Minecraft create/save/reopen, exact slot/component retention, retrieval
  and survival mining with conserved drops.
- `gameplay-furnace-20261117-183842-6807136fa8e14ba18f616b057bdfcc44/verification.json`:
  existing furnace regression after shared container ownership changes.
- `gameplay-kcd-20261117-184229-a6ae06c5e0e5407f8a89432beee197c1/native-storage-verification.json`:
  live KCD2 storage, 160 continued composition/reprojection advances, exact drops,
  normal guest save/exit and native cleanup. No fixture camera override was used.

Evidence is under `runtime/evidence/`. Build/assemble and 418 block checks pass.
Both games are closed normally. Existing Play renderer remains installed/unarmed;
no installation is needed. All tests used isolated instances, not the user's Play
save. Scripts: `Test-GameplayStorage.ps1` and `Test-KcdStorage.ps1`; the latter can
re-verify evidence without launching games. No human acceptance is pending.

Next gameplay priority: advance required Elytra flight using the existing vanilla
player/Creative-flight and terrain authority paths. Preserve verified storage,
combat and launcher behavior; avoid repeating completed HUD/input tests.
See the current checkpoint for Piercing and crossbow fireworks.
Tipped and spectral arrow effects still need native support.

## Prior checkpoint: player crossbows verified

Player-fired Minecraft crossbows now hit KCD2 NPCs and scenery in the normal
`-Combat`/Play profile. Hold right-click, release to load, then click again to fire.
Vanilla owns charge, ammunition, durability and enchantments. Partial charging
cancels on inventory/authority loss; loaded weapons survive inventory transitions.

- Actual Minecraft: `gameplay-combat-20261114-224304-bcbbdc1fe7f24cd487b0c8a3ac785abb`
  passes cancellation, load/fire, no-ammo, Quick Charge III and Multishot I;
  five real arrows include three concurrent arrows, with synthetic scenery/NPC contacts.
- Actual KCD2: `gameplay-kcd-20261114-224156-16f41e30bef641e2ac19dd5eeaabe342`
  passes NPC health 100→60 from 8 vanilla damage, real scenery contact with 756 arrow
  colour/depth pixels, inventory suppression, 0.641 m walking, 181 post-walk HUD
  advances, save/normal exit and complete owned NPC cleanup.
- Existing bow regression: `gameplay-combat-20261114-224405-48537ba182c5414d97c872d7a31e8553`.

Evidence lives under `runtime/evidence/`; see PROGRESS for exact receipt names.
No repeat manual bow/inventory/walking check is needed. Cross-world stack identity
uses registry-key codec data; raw RegistryEntry equality rejected synchronized
Quick Charge/Multishot components. Same-world cancellation checks remain exact.
Standalone fixtures aim inward after real knockback. Native full-power scenery
checks need a downward initial view (about 35° worked) to land inside the captured
patch; a 24° shot hit correctly but landed 4.15 m out, past the 4 m render boundary.

**Machine state:** both games closed normally. The existing Play renderer remains
installed/unarmed; no native code/assets changed in this milestone. Normal Play
builds the updated Java source automatically. The user's persistent save was not
used by these isolated tests.

Current crossbow support includes Piercing I–IV and firework rockets.
Tipped/spectral arrow damage uses the shared
route; native potion/glowing effects remain unimplemented. Preserve this working
milestone and defer another open-ended latency-tuning cycle.


## Prior checkpoint: native ranged damage complete

Real KCD2 bow and crossbow hits now damage real Minecraft health through the
normal `-Combat` path. Both automatic coupled checks passed; do not repeat manual
melee/inventory/face checks or the old archer loadout experiments.

- Crossbow:20→6.7162 health,279 continued HUD composition/reprojection advances.
  `runtime/evidence/gameplay-kcd-20261114-220551-b985e754f5fa4de6b80653fb18a38eff/native-incoming-combat-verification.json`.
- Bow:20→9.16254 health,148 continued HUD composition/reprojection advances.
  `runtime/evidence/gameplay-kcd-20261114-220959-f8264d016d984e06999adc7d0913c963/native-incoming-combat-verification.json`.

Both prove exact real `MissileHit` attribution, vanilla arrow damage and adapter
cleanup, native NPC/holder removal, normal Minecraft save/exit and native state
restoration.130 parser checks and the Lua fixture lifecycle regression pass.
Source and resolved AI/template details: [incoming combat](research/INCOMING-COMBAT.md).

**Machine state:** both games closed normally. Production diagnostics/AI assets
are installed; owned temporary `minecome-ranged-fixture.pak` was hash-checked and
removed. Its ignored receipt records `restored=true`. Play renderer remains
`runtime/hud-play-20261109-152406-18a477d175e44d21989360cec8d314cb`, installed/unarmed.
`Play-MineCome.ps1 -PreflightOnly` passes without changes. No restart, installation
or human acceptance is pending. The user Play save remains untouched.

Outgoing ordinary-arrow crossbows are now verified above. Incoming native
crossbows remain complete; preserve both directions and the Play launcher.
Defer the known incoming log delay/armor-balance polish and optional native
scenery destruction.

The following sections retain earlier milestone details; this checkpoint takes
precedence over their dated machine state and historical next-work suggestions.

## Latest milestone: independent Play launcher and selective native HUD

Double-click `Play-MineCome.cmd` on this configured machine. It selects installed
PowerShell 7, verifies/reuses the renderer deployment, starts the native development
world, waits for a fresh player pose and connects the persistent `-Combat -Explore`
session. F8 saves/stops; normal use has no short timer or activation countdown.
The user save is `runtime/gameplay/play/instance`, separate from automated checks.
See [controls](GAMEPLAY_SESSION.md#play-on-the-configured-development-machine).

`-HideNativeVitals` now leases native `hud` instance0 clips `Stats`, `QAMWeapon`
and `QAMFood`. Health/stamina, horse/opponent bars and equipped weapon/consumable
squares hide; compass, subtitles, dialogue and prompts remain separate.
The earlier Stats-only native check verified explicit restoration and missing-peer
restoration after2.099s, with zero player/camera writes:
`runtime/evidence/hud-selective-validation-20261109-152332-5a41cd11702a48a6875528f7300f3fdf/result.json`.
The equipped weapon/consumable squares are now included after user feedback.
Current coupled proof:
`runtime/evidence/gameplay-kcd-20261109-161123-1a204f4054134cdcafc357c40e4c6296/play-verification.json`.
Its latest launch confirms all three clips hide/restore, normal save/exit and297
native composition/reprojection advances. The initial attempt stopped for HUD
publication staleness and restored every clip; the foreground retry passed without
relaxing freshness limits. No reinstall is needed: Play loads the revised Lua.

The module follows the existing movement owner/heartbeat and restores on cleanup.
Thirty-one Lua lifecycle cases cover false visibility, binding changes, failed
writes, timers, replacement owners and repeated sessions.

Cold loading required retrying read-only native pose timeouts. Restart required
waiting on the captured process handle because Windows can briefly enumerate a
dying process with no executable path. Only a successful same-instance Play
receipt permits normal console `quit`; foreign or unsuccessful sessions are
preserved. Never bypass deployment/session receipts or delete their tombstones.

The prior interrupted cleanup is complete: the old `hud-armed-incoming-20261109`
bundle was restored while KCD2 was closed. Play prepared a fresh verified bundle:
`runtime/hud-play-20261109-152406-18a477d175e44d21989360cec8d314cb`.
This installed bundle is intended to remain available for the user's launcher.

Automatic two-launch Play save/resume acceptance passes:
`runtime/evidence/gameplay-kcd-20261109-153150-e3ed8cfd0e31476e92abbd68e406e4ed/play-verification.json`.
Both runs have normal guest exit, native HUD restoration, movement/combat/terrain
cleanup and advancing compositor/reprojection counters. The second run restores
the same world UUID, terrain binding, checkpoint and empty block ledger. This
acceptance does not claim populated inventory retention or physical inputs.
Test instance: `runtime/gameplay/play-acceptance-20261109/instance`.

A third launch verified the repaired automatic normal-quit/restart path end to end,
then saved the same world with356 further composition/reprojection advances:
`runtime/evidence/gameplay-kcd-20261109-153428-fdbf0cf01e974bb98cfbb26903f0890b/play-verification.json`.
The offline verifier also passed through Windows PowerShell5.1→7 forwarding.

**Current machine state:** both games closed normally; renderer installed/unarmed.
Final `Play-MineCome.cmd -PreflightOnly` passes with installed=true and no changes.
No restoration/restart or repeat manual acceptance is pending. The default user
Play instance has not been used by these tests. Continue future gameplay work from
the saved launcher path; preserve this working startup/cleanup behavior.

## Previous armed milestone

The prior native sword milestone remains verified:
`runtime/evidence/gameplay-kcd-20261109-150004-56894fe8881d4de883f7197ce853ef65/native-incoming-combat-verification.json`.
Ranged native attacks are now complete as described above. The old non-firing
archer blocker was resolved by the isolated scheduled behavior and verified holder
template; no further loadout, courage or forced-context experiments are needed.

## Prior verified milestone: unarmed native incoming combat

Incoming combat now has production native logging/health ownership, exact actor
name/generation attribution with pinned telemetry GUIDs, immutable event delivery,
real vanilla damage/armor handling, and an entirely automatic coupled fixture.
See [INCOMING-COMBAT.md](research/INCOMING-COMBAT.md).

**Automatic two-game PASS:**
`runtime/evidence/gameplay-kcd-20261109-141001-8462b86ec10c4c6cafb563d0467dccd7/native-incoming-combat-verification.json`.
Two actual native hits6.342/3.2095 mapped to Minecraft1.2684/0.6419:
health20→18.7316→18.0897, ACK2. The second hit occurred in inventory.
NPC removal, three HUD captures,11.25-second post-hit dwell,201 native
composition/reprojection advances, normal save/exit and full native
health/buff/CVar/body/timer cleanup passed. No human test is needed to repeat it.

Already resolved: native HP1 produces zero attributed damage (use owned native
health upkeep); runtime soul/entity IDs are not log GUIDs (LogType2 includes exact
runtime names); live recoil roll must not use the initial teleport-seed1° guard
(renderer already retains the full rolled basis); fixed native/Windows clock
offset drifts (use bounded enclosing clock anchors, once per event).
Native injury and delayed Minecraft knockback need separate bounded windows:
500ms from native injury and750ms from a new consumed-hurt ACK. Send that ACK
before the next movement pose; duplicate ACKs cannot renew the window. Physical
velocity/position caps remain unchanged. The incoming fixture uses the existing
nine-tile initial Explore coverage because two knockbacks can leave an8×8 patch.

Reverify saved evidence without launching games:

```powershell
& './scripts/Test-KcdIncomingCombat.ps1' -VerifyEvidenceDirectory 'runtime/evidence/gameplay-kcd-20261109-141001-8462b86ec10c4c6cafb563d0467dccd7'
```

Both game clients are closed. Temporary bundle `runtime/hud-incoming-combat-20261109`
was restored, armed=false:
`runtime/evidence/gameplay-hud-restore-20261109-141156-caec5e4176bd4df8b266a51c74e14c89`.
The successful isolated instance was `runtime/gameplay/incoming-native-20261109-g`.

Armed and ranged acceptance are summarized above. Incoming
transport still adds roughly0.6–1s; native armor precedes Minecraft armor.
General poison/bleeding synchronization and optional native scenery destruction
remain deferred.

## Latest decision: defer native environmental explosion destruction

The user allowed this feature to be omitted if costly. Inspection found that
SkyCraft cuts native ground/rock meshes and collision separately while protecting
buildings; EldenCraft's current gathering design leaves native terrain intact.
KCD2's `DestroyableObject` can break/swap native props, but ordinary BasicEntity
objects, static brushes and terrain do not automatically support that route.
Existing authored-world use of DestroyableObject was not established. Do not
spend another iteration on this optional feature or claim a spawned barrel test
proves destruction of arbitrary world scenery.

Before the incoming-combat work above, production code was restored to the verified TNT/NPC implementation at
`389854301efbc97dfab576bf1a19a23b8097cead`. Interrupted, unverified scenery changes
are preserved outside the working tree at
`runtime/deferred/tnt-scenery-20261109/work-in-progress.patch` (52,680 bytes,
SHA256 `99d84ab8e8668936351dac82370d9734128878886284c7aeb7c9b40d06f234fd`).
Do not apply it automatically. Sources and design notes:
[TNT-SCENERY.md](research/TNT-SCENERY.md).

The unused fresh test world was closed normally. No scenery fixture or explosion
was run. Temporary installation restored and unarmed:
`runtime/evidence/gameplay-hud-restore-20261109-130132-99393ab42bd547c99e6f3305ec43d827`.
The incoming milestone above now connects unarmed native attacks. Preserve that
work and the passed TNT block/NPC milestone; no repeat manual test is needed.

## Latest work: TNT damages native NPCs, automatically verified

Preserve the connected `-Combat` TNT path. `GameplayBlasts` pauses an owned TNT
at its real detonation tail, prepares native NPC exposure, invokes unchanged
vanilla explosion code, and commits its actual damage through the existing
guarded console worker. Native scenery exposure and actor volume are immutable
detonation snapshots; later recoil/movement/cover changes cannot cancel or
reinterpret that event. Commit still requires the exact live entity/soul/raw
generation, original one-second grant and one-use explosion UUID. Keep native
float32 coordinate validation and immutable per-source timestamps; different
queued TNT sources need not have globally monotonic creation times.

**Actual two-game automatic PASS:**
`runtime/evidence/gameplay-kcd-20261109-121518-ec83927a36cc4bd0b892fd1263b9ee10/native-tnt-combat-verification.json`.
Primary plus chain explosion: native NPC100→43.3303833008→0; out-of-radius
control100 unchanged;2 preparations/2 commits/0 rejections. Vanilla damage
31.0536499, native damage clamped100. Independent Lua health sampler119 reads
per NPC. TNT/wool destruction, obsidian survival,96,296 TNT pixels,186 native
composition/reprojection advances across11.261s, save/normal exit and complete
NPC/path/timer/combat-policy/body cleanup passed. No manual test is needed to
repeat this milestone. Saved evidence can be reverified with:

```powershell
& './scripts/Test-KcdTntCombat.ps1' -VerifyEvidenceDirectory 'runtime/evidence/gameplay-kcd-20261109-121518-ec83927a36cc4bd0b892fd1263b9ee10'
```

Compilation/assemble,379 combat,387 block and50 blast-host checks passed, plus
Lua combat and fixture lifecycle regressions. The native dummy automatically
despawns after its initial wait/move plus ten seconds: verify fresh alive
near/control snapshots immediately after commits, retain independently sampled
health, then run the HUD dwell. Do not extend NPC lifetime or silently accept
missing actors. Fixture input actions wait for their own admitted confirmation.

Both game clients are closed; temporary WorldBlocks installation restored,
`armed=false`: `runtime/evidence/gameplay-hud-restore-20261109-121643-88c2def920c642c38d74f39da5faa9c5`.
The successful runner used `runtime/hud-tnt-combat-20261109`, isolated instance
`runtime/gameplay/tnt-combat-native-20261109-e`; these runtime assets stay ignored.

Next gameplay work: reciprocal native NPC attacks remain the largest combat
gap (see telemetry evidence below). Native geometry destruction, blast knockback
and a dedicated live wall-cover check are unfinished; cover logic has automated
simulated binding coverage. Full-reload ownerless TNT must not gain invented
native attacker attribution. Large simultaneous burst throughput is unverified.
Do not repeat the completed HUD/inventory/walking/TNT sequence without a relevant
change. The following TNT-only checkpoint is historical, not current scope.

## Previous work: TNT gameplay verified in both games

Preserve the implemented TNT path: vanilla flint-and-steel ignition, tracked
fuse/chain entities, actual vanilla rendering, captured-ground support and
owned-block explosion reconciliation. Ownership is bounded and frozen on stop;
lit-fuse persistence is implemented. The nearest-surface placement fix allows
nearer captured ground to win over a farther Minecraft block without relaxing
reach, visibility, coverage or placement collision.

Actual Minecraft **tnt + tnt-resume PASS**:
`runtime/evidence/gameplay-tnt-20261109-110746-30533f1dbb3c40f2922996cc3c667134/verification.json`.
Four Survival placements, one ignition, two real TNT/fuses/explosions, destroyed
TNT and wool, preserved obsidian, tool wear, isolated colour/depth pixels and
same-world saved state passed. Final compile, assemble and 387 block checks
passed, including four unadmitted-explosion chain regressions. The
PowerShell reload check was corrected for JSON key order while keeping exact
keys/values; `Test-GameplayTnt.ps1 -VerifyEvidenceDirectory <evidence>` reruns all
acceptance assertions without launching games.

**Coupled automatic PASS:**
`runtime/evidence/gameplay-kcd-20261109-113044-b6ffd37ed72446e885cee3785f462e0a/native-tnt-verification.json`.
World `b286724b-67db-46e5-9919-b9043eaac8a8`: primed=2, chain=1, explosions=2,
obsidian-only ledger; 94,560 isolated TNT colour/depth pixels and 15,333 after
pixels; 307 TNT render frames; 199 native composition/reprojection advances
during the full 11.25-second post-explosion dwell. Normal save/exit, cleanup and
body restoration passed; native camera unchanged. No human sequence was needed.
`Test-KcdTnt.ps1 -VerifyEvidenceDirectory <evidence>` verifies the saved run.

Next implement **native NPC blast damage**, preserving this TNT acceptance.
Do not repeat the passed fixture without relevant changes. Keep the guard that
prevents unadmitted explosions from removing owned TNT before chain admission.
Earlier failures were a transient directory rename, an expired 100 ms input
lease and obsidian outside the horizontal view. Startup now retries only
AccessDenied for at most 250 ms with unchanged staging/no overwrite; the final
fixture moved obsidian one cell farther, keeping pixel assertions unchanged.
Both game clients closed normally. The temporary installation is restored,
`armed=false`: `runtime/evidence/gameplay-hud-restore-20261109-113202-f39c86df3a9b438eadbc55ce73b1279b`.

Keep the remaining scope explicit: native NPC blast damage is not connected;
native geometry destruction is not established; lit-fuse save/resume has no
dedicated live proof; player blast damage was not acceptance-tested because
fixture-only protection is applied and restored. Reciprocal native attacks and
the arrow round-trip delay remain separate outstanding work. Older checkpoints
below are historical; their claims that TNT is wholly unimplemented are superseded.

## Current work: connected bows and confirmed arrow smoothing

Outgoing actual Minecraft primary melee → native NPC damage is already verified,
as are native visible hit reactions. Preserve the WUID attribution fix:
`player.this.id` for DealDamage, `player.id` for entity/ray APIs. Do not repeat
passive dummy reaction or Lua callback experiments.

This continuation adds owned player target-lock suppression to `-Combat`.
Official CombatDebug.TestLock identifies three player CVars; the session reads
all baselines before applying zero and restores exact owned values on stop/expiry.
Foreign values are preserved and unconfirmed cleanup refuses another session.
The host requires typed active/restored receipts. Native paired proof:
- Baseline real hostile NPC: health100→93.58099365, target lock observed.
  `runtime/evidence/combat-retaliation-20261109-092231-dbc5b712a46c49bb866e59922dc844e1/result.json`.
- Production free-aim policy: health100→78.81308746, target lock never observed,
  attacks continued; exact NPC/buff/callback/timer/CVar cleanup passed.
  `runtime/evidence/combat-retaliation-20261109-093152-cb6830f053b344efb5fdba6e6918683c/result.json`.
This proves native target-lock suppression, not the physical mouse or complete
hostile HUD experience. Native player protection remains fixture-only.

Real hostile attacks also produced zero Client.OnHit callbacks and a nil
hitReaction brain variable. These routes are closed for incoming damage; no more
passive probes. Native combat logging is promising: CombatDebug.StartLog with
LogType0 exposes exact actor GUIDs and CombatHit/SoulState/HealthValue damage.
A temporary .125s logging interval delivered five separate punches while active;
all seven prior logging settings were restored and the game exited normally.
Evidence: `runtime/evidence/combat-telemetry-stream-20261109-093151-edf1a91bfc464a4b87bfe58776aee321/cleanup.json`
and `runtime/evidence/combat-stream-watch-0ba69e97163c4ec9b8ce3e6d1e681160`.
Do not claim .125s delivery latency. Before production use, verify same-second
filename overwrite/loss, duplicate/partial-write handling, exact native actor
GUID mapping and raw damage at the immortality1HP clamp. IncomingDamageImplemented
remains false. Runtime observer scripts are ignored experiments, not a deployed
bridge. See `docs/research/KCD-COMBAT.md` for pinned sources and SDK limits.

Connected `-Combat` now enables bows. `GameplayProjectiles` gates actual vanilla
arrow ticks with native swept-segment replies through `GameplayProjectilesHost`
and the existing combat worker. UUID/shooter/weapon identity, initial native-eye
admission, endpoint continuity, actor generations, freshness and cached results
protect the separate projectile trace/impact route. Never send distant arrow
contacts through current-eye melee. Preserve vanilla charge/ammo/durability,
critical damage, embedding/pickup and nonfiring cancellation.

Coupled automatic PASS:
`runtime/evidence/gameplay-kcd-20261109-102336-74a2a3b6292f4a73bfc4a9c7f7c2b060/native-combat-verification.json`.
Actual vanilla arrow damage8 reduced native NPC health100→60; a second arrow
embedded in actual native ground after the owned NPC was removed. Its exact UUID
supplied838 isolated colour/depth pixels. Inventory suppression,0.641m walking,
advancing HUD composition/reprojection and normal save/cleanup passed. No human
attack sequence was needed. The fixture removal request now publishes atomically;
its final refinement compiled after the run. Exact scenery-UUID isolation was
also checked against the passing evidence and is now required by the runner.

Standalone actual-Minecraft synthetic contact PASS:
`runtime/evidence/gameplay-combat-20261109-100811-5b6142dbeb444767850ea2c70761bc36/verification.json`.
Native direct segments/deduplication/ground PASS:
`runtime/evidence/combat-native-20261109-100254-d5dbc257ee044dd196c2d9b2b8028e77`.
Focused Combat280, World37, projectile-host45, existing combat-host and Lua combat
checks passed; final assemble passed. Native actor ray/impact bounds include the
source-inspected vanilla0.3f projectile margin, leaving scenery and melee unchanged.
Do not regress this to raw native AABBs: the first horizontal shot grazed above
the NPC head. Aim slightly downward through the torso before a coupled check;
ordinary native mouse input established that aim for the passing run.

**Latest arrow smoothing PASS:**
`runtime/evidence/gameplay-kcd-20261109-104526-49ec8754f44c48deb5ea46253c110830/native-combat-verification.json`.
Preserve immediate next-segment publication from actual vanilla state, the urgent
projectile dispatch inside the same worker's camera-ACK wait, and render-only
confirmed-segment playback. The latter follows corners, caps lag at100ms and
resets immediately for contact/removal/respawn/discontinuities; it never changes
physics or predicts through unchecked scenery. Exact client entity generations
own playback; server snapshots are immutable.

Actual native run:8 traces,6 clear,1 actor,1 scenery, damage8/native100→60HP,
32 actual intermediate render samples,24 waiting server ticks (previously27),
inventory suppression,0.641m walking,194 further composition/reprojection frames,
normal save and cleanup. All6 clear segments prequeued.9 requests averaged135.8ms
publication→receipt:43.8ms dispatch wait +92.0ms native/log wait; maximum186ms.
This improves presentation but does not establish vanilla flight speed or human
smoothness acceptance. Any further substantial speed work must reduce native
round trips or safely batch checked paths; do not spend another iteration on
tiny interpolation tuning or repeat hitbox/manual checks.

Standalone actual Minecraft/synthetic host also passes:
`runtime/evidence/gameplay-combat-20261109-104430-ab15d62b37c145cc94b59f54d15a3712/verification.json`.
It records7 intermediate samples,3 waits across5 traces, intact damage/scenery
and cleanup. Compile +308 combat checks (28 interpolation),46 projectile-host,
existing combat-host and movement-worker checks passed. The mocked actual worker
regression returns the projectile reply in53ms during a180ms camera ACK, without
renewing deadlines or retrying. Both actual runners now require intermediate
render samples; the coupled result stores Minecraft counters alongside native
timing. Preserve immutable timestamps, ownership and duplicate protection.
Current bounds:16 active flights,64 retained records,4m segments,64m travel,10s.
Spectral/tipped bow arrows share the same base path but their special native
effects and separate live acceptance remain open. See the current crossbow checkpoint above.

The user also asked about TNT. After arrow smoothness, explosion work should
first destroy Minecraft-owned blocks and damage native NPCs. Arbitrary KCD2
building/terrain destruction has not been established; do not promise native
geometry destruction without inspecting actual support. Incoming native attacks
into Minecraft health remains the distinct blocker described above.

Latest earlier coupled melee proof:
`runtime/evidence/gameplay-kcd-20261108-215647-d4359c30548545cbb27c6f5ccca282ba/native-combat-verification.json`:
actual diamond-sword damage7, native100→65HP, durability, inventory suppression,
walking, advancing HUD composition/reprojection and normal cleanup. Native visual
reaction proof is `runtime/evidence/combat-reaction-20261108-221429-6f97fea063714c77a1f942e14b235b8c/visual-observation.json`.
Preserve immediate validated attack dispatch and unchanged freshness deadlines.
Windows sharing failures must not refresh stale snapshot timestamps.

Native test worlds closed normally. The latest temporary WorldBlocks installation
(`runtime/hud-projectile-smoothing-20261109`) is restored and unarmed:
`runtime/evidence/gameplay-hud-restore-20261109-104644-9fae40fc94f748d2969a7f6870cd6211`.
For a relevant coupled change, prepare/install a fresh owned WorldBlocks bundle
and run `scripts/Test-KcdCombat.ps1 -BundleDirectory $bundle -ProjectileCheck` in a fresh loaded
tools world. It starts Minecraft, owns/spawns/removes its passive NPC, fires at
the NPC and scenery, checks inventory/walking/HUD and saves normally without human input. Spawn the
short-lived path-follower only AFTER Minecraft readiness. One sustained session
per native process; verify receipts/PID rather than assuming an old installation.

## Latest gameplay milestone: death, respawn and preserved drops

Death/respawn is now implemented, superseding the earlier design-only status
below. The real DeathScreen and its enabled Respawn button use the existing HUD
pointer path. Same-UUID replacement players rebind movement, block ownership and
UI on their owning threads. Captured-ground spawn selection and separate native
death/relocation acknowledgements preserve ordinary pose speed/freshness guards.
The owned same-world loading screen closes only after acknowledged replacement,
received full chunk and matching destination; it cannot bypass a foreign world.

Actual-Minecraft two-launch PASS:
`runtime/evidence/gameplay-respawn-20261108-195728-3e5a1e52c4f743f0974f5adcd5fb77e0/verification.json`.
The fixture places a table, walks away, uses vanilla `kill @s`, observes health
zero and three dropped diamonds, clicks the actual Respawn button, verifies new
client/server players with health/food 20, and walks again. Reopen retains the
table, death statistic, player checkpoint and the same diamond UUID, count and
position. Actual death/HUD images and normal save/cleanup passed; inputs are
scripted, with no physical native-input claim.
The final rerun includes the corrected respawn world-render branch and requires
captured `world_camera` metadata, so UI-only frames cannot establish this pass.

Preserve the shutdown fix: server terrain collision remains installed through
world save and is released at SERVER_STOPPED. The session disconnects the owned
player/world before collecting final cleanup evidence. Earlier premature removal
let dropped items fall before saving. Also preserve the nine-tile prefetch:
vanilla death scatter can travel beyond the original 4m patch. Standalone admits
eight translated flat fixture tiles through the production admission/ack path;
native requires eight genuine neighbouring captures. Resume reuses saved tiles.

Final assemble passed. Focused checks passed: GroundPatch 3,726; acknowledgement
parser 171; Lua movement 42; PowerShell respawn host 13; terrain host 12.
Repeat `scripts/Test-GameplayRespawn.ps1` for
create/reload and `scripts/Test-KcdRespawn.ps1` for the connected check.
The early single-arm retry guard rejects a consumed tools process before the
60-second activation wait or launching Minecraft; use a fresh tools session.

Connected KCD2 automated PASS:
`runtime/evidence/gameplay-kcd-20261108-200330-a3cf004de7e04f23b48173bab56547f2/native-respawn-verification.json`.
Both lifecycle acknowledgements and client replacement reached epoch 1 with no
pending transition. Nine actual captured tiles reached generation 8 without
refusals. Native composition/reprojection advanced 162 frames during the 11s
death-screen dwell. Actual Respawn button, health/food 20, later walking, retained
table/drop, normal guest exit and host body restoration passed. Inputs were
scripted; no physical-input or post-composition screenshot acceptance is claimed.

Preserve native point matching: exact requested coordinates or their exact
float32 representation, not a distance tolerance. A lifecycle receipt waits for
completed interpolation (`f == 1`), exact SetWorldPos/readback and
`applied_seq == pose_seq == seq`. Fresh dead-state heartbeats renew freshness
without restarting interpolation.

KCD2 closed normally; the temporary HUD installation was restored and is unarmed:
`runtime/evidence/gameplay-hud-restore-20261108-200522-bde3690e29a64d6993e50835c2c9ac99`.
Existing furnace create/save/reopen regression also passed after the shared
shutdown change:
`runtime/evidence/gameplay-furnace-20261108-200547-d8d32b0078754b07816a9776763f4230/verification.json`.
Next concrete milestone: native NPC combat with Minecraft-authoritative damage.
Elytra and selective KCD health/stamina suppression remain required, alongside
preserving working crafting/smelting/food/mining/camera controls. Dedicated
already-dead startup, immediate autorespawn and cross-dimension travel remain
unverified. No manual microtest is needed now.

## Previous milestone: furnace smelting

WorldBlocks now supports actual furnaces, including facing/lit model states,
aimed right-click, FurnaceScreen input and vanilla fuel/recipes/output. Closing
keeps slots inside the actual FurnaceBlockEntity. Workstation use and saved
ownership tolerate lit-only changes; live entity replacement or changed facing/
type fails closed. Preserve the existing crafting, food and mining controls.

Actual-Minecraft two-launch PASS:
`runtime/evidence/gameplay-furnace-20261108-190913-834b94abeeff40838604653fe6774655/verification.json`.
First launch smelts/collects one stone, then saves second cobblestone inside
with 1,374 burn ticks and 17 cook ticks. Reopen completes/collects stone two,
leaving empty input/output and retained remaining fuel. Actual GUI clicks,
vanilla 200-tick recipe, movement suppression, images, save and cleanup passed.
Assemble and 350 block-policy checks pass. Repeat Test-GameplayFurnace.ps1;
Test-KcdFurnace.ps1 supports live execution or -VerifyEvidenceDirectory.

Connected KCD2 automated PASS:
`runtime/evidence/gameplay-kcd-20261108-191255-2832045e36df4fab887f159310a14a61/native-furnace-verification.json`.
Real native terrain/camera, both smelts/collection, closed-screen contents,
actual UI, suppression, save/body restore/cleanup passed. Composition/reprojection
advanced 134 frames over 4,997ms inside the 11s UI dwell. Scripted guest inputs,
no new physical mouse or post-composite screenshot claim. Furnace particles were
not newly verified. Avoid UI capture during active strict leases.
KCD2 closed normally; runtime/hud-furnace-20261108-a was restored, nothing armed:
`runtime/evidence/gameplay-hud-restore-20261108-191430-f362d7bb2d6e4ff0928eb8879a34d8bb`.

Next coordinated Survival work is [death/respawn](RESPAWN_PLAN.md). This is a
source-inspected implementation plan, not implemented code: real death UI,
same-UUID replacement on both game threads, safe captured spawn and acknowledged
native relocation are all needed. Do not relax ordinary pose velocity/freshness
guards. NPC combat, Elytra and selective KCD health/stamina suppression remain
required. Other containers/smokers/blast furnaces are not enabled by this increment.

## Previous milestone: inventory and table crafting

WorldBlocks now supports actual vanilla 2×2 inventory crafting, placed/saved
crafting tables and server-opened 3×3 crafting through aimed right-click.
HudVanillaUiAdapter accepts the real CraftingScreen, preserves mouse routing and
movement suppression, checks handler ownership and closes through vanilla so
unused inputs return. Table use takes precedence over food, follows vanilla
sneaking rules and preserves ledger ownership/revision. Native binaries/pins
unchanged. Preserve the prior mining/drop/pickup/food path.

Automated actual-Minecraft two-launch PASS:
`runtime/evidence/gameplay-crafting-20261108-185511-4a0d8c55afe64ef6b62f1a7fd1b2c3db/verification.json`.
Three logs → twelve planks → table/four sticks → wooden pickaxe using 34 real UI
click pairs. Placement/opening, leftover return, suppression, saved table/items/
crafting statistics, reopening table and normal save all passed.

Coupled KCD2 PASS:
`runtime/evidence/gameplay-kcd-20261108-185158-2e27daa4e86a44c385f317e63dae89ae/native-crafting-verification.json`.
Real native terrain/camera, same recipe sequence, actual CraftingScreen pixels,
158 composed/reprojected frames during a 5,002ms sample inside the 11s screen
dwell, body restore and cleanup. Scripted guest inputs, no physical native mouse
or new post-composite screenshot claim. Avoid UI capture during strict leases.

Repeat scripts/Test-GameplayCrafting.ps1 for standalone+resume, or
scripts/Test-KcdCrafting.ps1 for live / -VerifyEvidenceDirectory for saved proof.
KCD2 closed normally; runtime/hud-crafting-20261108-a restored, nothing armed:
`runtime/evidence/gameplay-hud-restore-20261108-185502-f342a2d808184e869c16e79a1d916f78`.
Assemble and 328 focused block-policy checks pass. Other containers/furnaces,
enchanting and recipe-search text/modifier shortcuts remain outside this increment.

Next: continue integrated Survival gameplay (combat/death/respawn or required
host NPC interactions), preserving crafting/mining/food. KCD health/stamina bars
still need session-scoped suppression/restoration; selective widgets and
dialogue/subtitle behavior need verification before enabling. Elytra and wider
host collision also remain required. No reason to repeat manual control microtests.

## Previous milestone: dropped items and Survival pickup

WorldBlocks now renders actual tracked ItemEntity models with vanilla bob/spin
and stack copies into the shared world colour/depth layer. Collection is bounded
at 256 items within 64m/captured coverage; diagnostic metadata lists at most 32.
Production Survival mining creates the real drop; ordinary walking collects it.
No replacement entities or direct inventory grants. Preserve working food use.

Automated fractional-terrain mining/pickup/reload PASS:
`runtime/evidence/gameplay-drops-20261108-183802-bed59b1055f749559106d8404ce27d3f/verification.json`.
Server cobblestone UUID matched 5,006 colour/depth pixels. Two walking pulses
collected it; stack count 1, pickup statistic 1, pickaxe damage 1 and position all
survived reopen. Real server item recovery count 1 proves the fractional case.

Coupled KCD2 automated PASS:
`runtime/evidence/gameplay-kcd-20261108-183922-1660051bed414aacb5545059f86757a1/native-drops-verification.json`.
Actual native terrain/camera; 2,122 guest item colour/depth pixels; native world
composition/reprojection advanced 147 frames over 4,994ms within an 11s drop dwell;
one walking pulse picked up cobblestone. Pose acknowledgement, normal save,
body restoration and cleanup pass. First-person camera override was never used,
so camera_restored=false is correct when camera_override_changed=false.
Scripted guest aiming/keys, no physical native-input or new screenshot-level
post-occlusion acceptance claim. Avoid UI capture during active strict leases.

The first native attempt exposed initial drop embedding in fractional terrain.
GroundItemCollisionMixin now runs a server-only bounded recovery via Entity.move,
with exact installed-world/known-footprint and real-block obstruction checks.
It excludes only the injected slab during that move, restores collision state,
and retains the real item/stack/gravity/pickup. Older nonintersecting buried items
are not recovered. All 37 focused ownership/geometry checks and assemble pass.
Fixture gives first spawned observations at most 2 server ticks to settle.

Repeat scripts/Test-GameplayDrops.ps1; use scripts/Test-KcdDrops.ps1 for a new
native test, or -VerifyEvidenceDirectory to validate existing receipts. Native
checks require a new owned instance and one fresh WorldBlocks tools process.
All test games closed normally. Temporary bundle runtime/hud-drops-20261108-a
restored; nothing armed. Restore receipt:
`runtime/evidence/gameplay-hud-restore-20261108-184144-3bf33b9ba0184d81911c225bcdb3c1e5`.
Native binaries/pins unchanged. Source details and evidence are in PROGRESS.md.

Crafting is now implemented above; NPC combat, death/respawn and Elytra remain
required. User explicitly
reminded us that KCD health/stamina widgets still overlap Minecraft's HUD. Track
session-scoped hiding/restoration. wh_ui_ShowHud only verifies a whole-HUD toggle;
selective widget IDs or sustained leases/dialogue/subtitle/compass behavior need
verification before enabling. Do not restart manual control microtests.

## Working capability

Follow PRODUCT.md. Preserve the persistent HUD/inventory/chat, walking/Creative
flight, Steve/hands, F5/mouse look, block shapes/outlines/building and camera
collision. Survival/NPC combat, Elytra, broader blocks and host collision remain
product work. Do not restart completed manual control tests.

## Historical renderer increment before the December camera fix

MineComeWorldHud.fx reprojects world colour and depth into the native camera.
Independent source-pixel quads and reciprocal-depth MAX arbitration preserve
separate surfaces. Holes remain transparent. Hands and the HUD stay unchanged.
The source size is 1280×720 and the renderer retains native projection and jitter.
The old 0.75 m and 20° limits and strict fallback were superseded in December.

Source camera UTC must be valid within 250ms AT CAPTURE. Image and unique current
native proof each remain within 250ms at presentation. No timestamp renewal and
no changes to input, movement or strict-fallback leases. This separation removed
the measured source-camera-age dropouts after valid capture.

Current native proof uses actual D3D12 descriptor tables/root CBVs, complete
command recordings, current present epoch/backbuffer/selected DSV. GenericDepth
DepthCopyBeforeClears must remain 0 (read only). Distinct CBV candidates reject;
identical aliases are revalidated. Stale/replayed/cross-present commands and
unknown depth writers poison proof. The exact fingerprinted depth-copy pair has
bounded source/SRV/sampler/draw checks; real auxiliary copies rescale 1707×960 to
2560×1440 and are deliberately rejected without blocking the selected DSV.
Accepted copy propagation has unit coverage, not live acceptance.

## Previous renderer/walking native evidence

runtime/evidence/gameplay-kcd-20261108-174025-18808e2f96c445fd9ddfc31282ec97fa

- Walking PASS: six strides each view, 4.013m/3.915m, max excursion 0.808m,
  inventory suppression, first-person return and normal save/cleanup.
- Camera collision PASS: 297 back/99 front samples, zero penetration.
- Stationary depth/reprojection PASS: 165/165 over 5001ms inside 12041ms dwell.
- Walking-sequence reprojection: 370/372 (99.46%), 0 camera-age rejections;
  the two remaining rejections were perspective-basis transitions. The interval
  includes releases/inventory pauses; do not label all frames continuous motion.
- Actual guest key events through vanilla client/server and native bridge;
  no new physical-input latency or subjective foliage appearance proof.
- Existing renderer alignment acceptance is preserved; no repeat manual check needed.

Final build fa6093837f47869b4dabd22d36d2dfe6eb75ed7faa0a422e8aae6f59b1f6f13e,
495616 bytes, includes an allocation-free single-descriptor copy and opt-in CPU
profiling. Bundle: runtime/hud-depth-profile-20261108-c.
KCD2 exited normally; the temporary installation was restored, nothing is armed.
Restore receipt: runtime/evidence/gameplay-hud-restore-20261108-174230-a9de473677c4493488f30f63b9126240.
Raw logs and all four verification receipts are saved with the live evidence.

## Validation and next work

Native profiling is complete for this increment. Baseline 7fab3a... to optimized
7095d2... reduced sampled descriptor-copy hold time 2.879→2.286 microseconds
(20.6%); all observed copies were single-entry. Default profiling is disabled;
enable MINECOME_DEPTH_PROFILE=1 only in the diagnostic game environment. Counter
summaries and hashes are saved as depth-profile-summary.json in each live run.

GameplayMovementHost now skips the outer 10ms idle sleep only with a pending
prefetched view. No-query idle, 40ms query floor, 5ms receipt polls, outer pose/
cancellation pass and original deadlines remain intact. All 44 host worker
checks pass, with new behavioral sleep assertions; native lock/copy tests pass.
Receipts: runtime/evidence/depth-profile-native-checks-20261108/.

Final live comparison reduced HTTP→first-observed-log mean 46.66→37.38ms, but
request→aim mean stayed essentially unchanged (74.56→74.28ms, last 64 samples).
HTTP/dispatch/publication variation offset the local gain. Do not claim reduced
overall physical-input latency. Keep both bounded optimizations; do not restart
an open-ended micro-timing loop. Batch wider-turn/flight/build visual acceptance
with the next integrated gameplay milestone and continue PRODUCT.md scope.

Chat build and focused host-depth/copy tests pass. Actual compiled FX GPU suite
passes 440 checks (WARP pixel readback plus hardware timing); exact copy shaders
pass 45 positive/negative checks using local captures, no assets in Git.
Unloaded GPU medians 0.393/0.634ms (15%/100% occupancy); concurrent KCD/headless
medians 1.60/2.18ms, peak 2.20ms. These exclude upload/compile and are not native
whole-frame timings. Evidence: world-reprojection-gpu-20261108 and
native-reprojection-checks-20261108-1507 under runtime/evidence.

Renderer tracking retains complete serialized callbacks; native cadence remains
around 35Hz. Sampled draw/binding work dominates the measured tracker CPU cost;
changing its synchronization needs a separate justified design. Large turns,
projection changes/disocclusions,
foliage transparency/TAA and general scenes need broader visual acceptance.
Batch any human check with the next visible gameplay milestone.

Use Test-KcdThirdPersonWalking.ps1, then preserve raw run-filtered ReShade.log as
native-depth-addon.log and kcd.log as native-movement.log. Run the saved-evidence
camera-collision, foliage-depth and world-reprojection verifiers. Their receipts
are immutable. World-reprojection PASS means nonzero actual execution; coverage
and subjective appearance remain separate. Keep KCD2 focused and avoid UI calls
during the active automated fixture. One WorldBlocks arm per fresh KCD process.

After closing KCD2 normally, restore the installed bundle BEFORE changing profile
pins. Build/stage a FRESH bundle. Original executables and retail saves untouched.
Only the exact official tools 1.5.5 executable is supported. Proxy unchanged:
f0552e7cc1ea8f1490e2953d562639843e13c478502ab40eb2c315beb1ecfeab.
JDK 24: C:/Program Files/Java/jdk-24. Existing bundled PowerShell 7, no admin needed.
Fixture source: runtime/gameplay/world-blocks-native-20261106/instance; seed eight
magenta_concrete cells at x{-1,0},y{65,66},z{2,-3} with Prepare-NativeDepthFixture.

Branch codex/initial-import; public github.com/gabrielpery/minecraft-kcd2.
Keep runtime/evidence, saves, downloaded SDKs and game shaders outside Git.
Do not replace File.Replace with File.Move(overwrite): actual reader contention
failed that earlier optimization. Unchanged Java/Lua/host suites already passed
before this renderer batch; do not rerun unrelated tests without a new reason.

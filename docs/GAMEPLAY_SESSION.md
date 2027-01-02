# Persistent gameplay session

This development path reuses one Minecraft world and keeps the HUD session alive
until explicit stop or loss of its peer. It has a separate protocol/profile from
the bounded movement labs. It is not yet the complete [product](PRODUCT.md).

The launcher prepares the Fabric client offline, then releases the
build tools before starting Minecraft. This uses the same local player
and classpath as the development client. A repeat launch still checks
the sources and compiles any changes. In the evidence folder,
`client.log` records `GAMEPLAY_CLIENT_PREPARED` and the elapsed
preparation time. See [launch memory](PROGRESS.md#gameplay-launch-memory).

KCD2 can return player coordinates while it is still loading a map.
During a level change Play waits for the engine's `Gameplay started`
message and a fresh pose after it before taking over the native HUD.
The Minecraft window can stay hidden during this wait. If the session
exits early, check `failure` in `verification.json` for the first cause.
The separate `cleanup_failure` field records any later shutdown problem.

The Play launcher stores its Creative world under
`runtime/gameplay/play/instance/saves/MineCome-Gameplay`. Running
`Start-GameplaySession.ps1` directly without an instance uses
`runtime/gameplay/instance/saves/MineCome-Gameplay`. Each owned world has a
stable UUID. New Creative worlds use Normal difficulty with commands
enabled and vanilla superflat ground. Reopening preserves player state,
inventory, game mode and game rules. An existing unmarked or incomplete
save is refused.

**The superflat world is bootstrap ground, not imported KCD2 terrain.** The original
UI-only connected profile leaves walking with KCD2. A separate `-Movement` profile
now implements Minecraft-authoritative walking on captured host collision, with
KCD2's player and camera following actual Minecraft server observations. Scripted
Minecraft walking/resume and native sustained attachment/HUD pass; physical
walking in this new profile still needs acceptance. The `-Blocks` profile extends
it with persistent owned stones and a native mirror. `-Explore` adds on-demand
terrain tiles and persists the admitted coverage, using the same blocks bundle.
The separate `-Chat` profile adds Minecraft's real chat editor and commands to
walking and blocks; it can also be combined with `-Explore`.
The additional `-Flight`, `-Hands` and `-WorldBlocks` profiles described below add
Creative flight, first-person hands/items, a bounded palette of Minecraft models
and native perspective control with Steve. Unrestricted blocks, cross-game
full host collision and wider Minecraft systems remain unfinished. Existing bounded gameplay labs remain
separate.

## Play on the configured development machine

Have the Steam desktop client running under your normal Windows account.
If Steam is starting or needs you to sign in, the launcher waits up to
two minutes and continues automatically. KCD2 still checks the licence.
If you see **No SteamApps**, dismiss the game's message, check that Steam
has finished starting with the game in your library, then launch again.

1. Double-click **`Play-MineCome.cmd`** in the repository folder. Leave the
   terminal open. It selects the installed PowerShell 7 runtime and checks
   the supported development build and renderer.
2. Keep KCD2 in front. Close menus and the console, then briefly release
   the keys and mouse buttons. The bridge starts automatically. No start key
   or countdown is involved. Wait for **MineCome ready** above the hotbar.
3. Play normally. **F8 saves and stops the session.** Wait for the save
   confirmation in the terminal before closing the game.

**Alt+Tab** suspends input without ending the world. MineCome silences guest
effects and releases movement, mining, item use and mouse buttons. Screens,
items on the inventory cursor and chat text stay open. Return to KCD2 and
release the controls briefly. Sound returns with input. Wait for the view
to resume before pressing a key again. Time can still pass in both
games while you are away. A closed game or disconnected bridge still stops play.

Keep KCD2 in front while measuring movement. The development build
can run at about 27 FPS in the background, even with ample GPU capacity.
A slower native frame delays both movement and camera readback.

If both input devices time out during a brief frame stall, release the
controls and wait for the view to resume. MineCome drops old inputs,
waits for Minecraft to acknowledge the pause and checks both devices
again. The 100 ms capture limit still applies. A lost connection,
changed device or invalid window can end the session.

The launcher uses the combined Combat/Explore profile. A first visit needs
a ground sample from the loaded native world. On later visits, Play can start
loading the hidden Minecraft client while a newly launched KCD2 finishes
loading. This needs a saved terrain binding, the matching tools process and
enough free memory. Play can also prepare the offline build while KCD2
loads and wait to start Java until the player is ready. With less memory
or missing readings, both stages wait. The launcher and KCD2 process IDs
and start times must match before Minecraft can open the save.

**If the world loads without a hotbar**, keep KCD2 and the terminal
open. In a sequential launch the hidden client can take another 30–60
seconds. The terminal reports build, resource, world and HUD progress.
Keep KCD2 in front with all controls released. Play starts automatically.
F8 saves and stops an active session.

If you close the terminal early, run Play once more. Minecraft checks the
launcher's identity during loading and play. It cancels before opening the
world or finishes saving and exits. The new terminal can wait up to 35
seconds for that client. It leaves a session in another live terminal alone.
If asked to close KCD2, close it normally and leave the new terminal open.
It can recover a leftover HUD activation once both games have exited and
the previous save, stream shutdown and launcher identity all match. A
missing or inconsistent record leaves the activation untouched.

If the hotbar appears but the ready message hasn't appeared, release any
held controls, including F8. The terminal can report a missing foreground
window, open ReShade overlay, unavailable mouse or held controls. The two
games must agree on the current input and camera before play begins.

If Windows reports low memory, Play warns before launch or before connecting
the second game. It checks available RAM and remaining commit headroom, which
includes Windows' paging allowance. The warning is advisory. Play doesn't close
other applications or change Windows memory settings.

Ordinary Play exchanges the latest confirmed server position, paired
camera/aim snapshots and projectile collision messages in run-specific
Windows shared memory. If the host cannot create the mappings, it selects
files before launching Minecraft.
For comparison, run `.\Play-MineCome.cmd -FileBridge` for one session.
The transport stays fixed until exit. Both paths validate the same run,
process, terrain, sequence, age and movement limits. Loss of a live mapping
cannot revive an old file. Shared sessions still save the final snapshots
and the normal terrain checkpoint. Neither a camera sample nor a key
press can create a player position.

Attached Minecraft guests and scripted checks now start with a hidden window.
An ordinary standalone Minecraft session stays visible and interactive. The
launcher does not select a desktop monitor or isolate Windows input. KCD2
still opens its own window and physical controls need foreground focus.

These hooks are scoped to the pinned Yarn 1.21.1+build.3 client. At bytecode
203–281 of `net.minecraft.client.util.Window.<init>`, Minecraft resets its
GLFW context hints and calls `glfwCreateWindow`. The guest requests a hidden,
unfocused window there, then restores the defaults. The original path stays
in place for fullscreen monitors, shared contexts and launches without the
gameplay flag and run ID. At 767–775, `MinecraftClient.<init>` assumes a
new window took focus. The mixin corrects only that initial argument for
the owned hidden handle. `onWindowFocusChanged` at 0–5 sets the client field.
Live callbacks still run. Local bytecode inspection is under
`runtime/evidence/runner-20261227/startup-{Window,MinecraftClient}.txt`.
The checks record initial visibility, focus gains, framebuffer dimensions
and the final window identity. They never request focus or move the pointer.

### Reopening Play

**F8 saves and stops Minecraft.** Wait for the terminal to confirm the
save. If it offers a faster restart, keep the KCD2 development world open
and run the same launcher with the same options. Minecraft starts a fresh
client and reopens the save. Bring KCD2 to the front, close menus and release
the controls. The HUD and controls activate automatically. When reopening a
saved death, use the buttons on the death screen once the terminal
reports **MineCome ready**. The hotbar hint stays hidden in menus.

Play stores its save in `runtime/gameplay/play/instance/saves/MineCome-Gameplay`.
A new Creative world starts at the terrain spawn with empty inventory.
Later sessions restore placed blocks and your last safe checkpoint, even in
mid-flight. To start on foot next time, land and let the player settle
before saving. For another world, start Play with a separate instance path
and use that same path each time you want to return to it.

```powershell
& ./Play-MineCome.cmd -InstanceDirectory (Join-Path $PWD 'runtime/gameplay/second-play')
```

Play Survival has its own save. Each launcher checks the exact instance,
world ID, level, HUD bundle and KCD2 process before reconnecting.
A normal exit from the death screen can also use this path. The world still
opens at the death screen until you choose Respawn.

Fast restart requires a clean shared-memory Play session. The controller
checks save completion, input acknowledgements, camera and body restoration,
the native HUD, terrain and combat cleanup. The renderer independently
checks the previous client exited, released the mouse and keyboard, hid
the overlay and finished the previous GPU work. Only then can a new client
request a fresh session. Each KCD2 process accepts at most 64 sessions.

A missing acknowledgement, an interrupted launch, a different save or
`-FileBridge` can require a fresh KCD2 process. Play can restart its own
confirmed saved development session. For an unknown or incomplete session,
close KCD2 normally if prompted. Retail KCD2 saves remain separate.

If Play was interrupted after both clients closed cleanly, an expired HUD
activation may remain behind. Play can archive it in the original evidence
directory after matching the run, saved configuration, world, processes and
shutdown records. Active, unknown or conflicting files are preserved. Running
`Play-MineCome.ps1 -PreflightOnly` reports pending recovery without changing files.

A long first step from the development spawn to a saved position can leave
KCD2 reporting the original head position for one callback. For at most 250 ms
after that first verified move, Play accepts the live first-person camera when
it matches the translated eye offset and the stale head still matches the old
position. Normal camera checks resume as soon as the head catches up.

| Control | Action |
| --- | --- |
| WASD, mouse, Space | Move, look, jump |
| Left / right mouse | Mine or attack / place or use |
| 1–9, wheel | Select a hotbar slot in the world. An open inventory keeps its own scroll controls. |
| F | Swap the selected stack with your offhand. Use it to equip a shield. |
| Q, Ctrl+Q | Drop one item or the entire selected stack into the world. |
| E | Open or close inventory |
| T or / | Chat and Minecraft commands |
| F1 | Hide or show Minecraft's HUD, hand and block outline in the world |
| F5 | Change perspective |
| Double Space in Creative | Toggle flight. Hold Space to rise or Shift to descend. |
| F8 | Save and stop MineCome |

New saves start in Creative by default. [Survival start](#survival-start) uses a separate world. Both allow commands. Use `/gamemode survival` or
`/gamemode creative` in chat. The launcher includes Minecraft blocks, hands/Steve,
crafting, food, storage barrels, bows, crossbow arrows, thrown tridents and the current NPC combat adapter. Existing coverage,
collision, palette and ranged-enemy limitations still apply; this remains a
configured-machine prototype, not a standalone redistributable release.

Play enables Minecraft effects through the local client's sound engine.
Inventory opens and closes have quiet cues. Sampled KCD terrain has no
material identifiers, so its footsteps use Minecraft's gravel sound group.
Vanilla blocks retain their own sounds. Music and records stay off in the
guest. `.\Play-MineCome.cmd -MuteMinecraft` silences Minecraft for a single
launch without changing system volume, KCD2 or saved audio options.
If Play reports a muted application or zero volume, open **Settings → System →
Sound → Volume mixer** while playing and check the Java entry for Minecraft.
Windows can share this setting across programs with the same Java executable.
The launcher reads the current client's mixer level and never changes it.
A positive mixer reading cannot verify your speakers or headphones.

Play hides KCD2's **Stats**, **QAMWeapon**, **QAMFood** and **Cursor** movie
clips. This removes the native crosshair, health and stamina bars, horse and
opponent bars, and equipped weapon and consumable icons. Minecraft draws its
own crosshair. The compass, subtitles, dialogue and separate interaction text
stay under KCD2's control. The native UI API restores each clip's original
visibility on stop or movement heartbeat expiry. Other diagnostic profiles
keep their previous HUD behavior unless you use `-HideNativeVitals` with
movement.

For a terminal launch (Windows PowerShell 5.1 also works):

```powershell
& './scripts/Play-MineCome.ps1'
```

No administrator mode or manual PowerShell installation is needed on the configured
machine. For another computer, complete [setup](SETUP.md) first; the launcher checks
existing prerequisites and does not download game assets or dependencies.

## Nearby static scenery

Play and Survival now request two horizontal rings of static KCD2 collision
samples while exploring. Walking into a measured wall or tree should stop
your forward movement and still let you slide sideways. The client and
integrated server use the same temporary points. They never become blocks,
a floor, a saved tile or a command destination.

Walking and Creative flight check near-vertical faces within 3.5 m
at heights of 0.85 and 1.55 m. Contacts expire after 1.5 seconds or
2.5 m of horizontal travel from the reading. During an Elytra glide
the same 64 rays reach 7 m, with two staggered rings at 0.20 and 0.48 m
above the estimated flight height. Glide contacts expire after 350 ms
and cannot obstruct walking after landing. Only measured contacts
inside the player's height range affect horizontal movement.

If Windows briefly denies replacement during a read, the bridge
retries the same scenery sample up to twice without sleeping the camera
worker. If still blocked, the worker retains the bytes for one later
attempt within 100 ms. A new valid scan or shutdown cancels the old
one. The background reader also retries a previously published file.
Failed reads never renew a contact. In `host-movement.json`, the
`Terrain` report counts retries in `SceneryRetries`, queued scans in
`SceneryDeferred` and salvaged samples in `SceneryRecovered`.
`SceneryDrops` separates inactive, malformed, obsolete and file access
failures. To stress the Windows file exchange without either game, build
the Minecraft `testClasses` and run `scripts/Test-GameplayScenerySharing.ps1`
in PowerShell 7.

The rays can miss narrow objects, overhangs, low obstacles and fast
changes in altitude. Mounted players, spectators and other actors skip
this layer. Captured ground and Minecraft collisions still apply when
the sensor is unavailable. `scripts/Test-GameplayAirWall.ps1` exercises
Creative takeoff, Survival gliding, landing and a stale profile with
simulated walls in an isolated Minecraft world.

To isolate an unexpected obstruction, close the session normally and run
`& '.\scripts\Play-MineCome.ps1' -NoSceneryCollision` from the project
folder. Include `-Survival` to use the separate Survival world. Use
`scripts/Test-GameplayScenery.ps1` for the standalone movement check with
a simulated wall and `scripts/Test-KcdExploration.ps1 -Scenery` with its
bundle argument for a paired terrain and movement run.

## Run the standalone guest

From the repository root on the configured development machine:

```powershell
& './scripts/Start-GameplayGuest.ps1'
```

This requires the built gameplay stream receiver and the installed JDK 24. The
script automatically selects existing PowerShell 7 when invoked from Windows
PowerShell 5.1. It does not install runtimes or require administrator mode. See
[setup](SETUP.md) for a machine that has not been configured.

Minecraft opens its own window with normal Minecraft controls. Chat/commands such
as `/gamemode survival`, `/gamemode creative` and `/give` are ordinary Minecraft
commands in that window. This entry does not connect to or launch KCD2.

Close Minecraft normally to save. Running the same command again reopens the same
world. Keep the terminal open until normal shutdown completes. Each launch creates
separate evidence under `runtime/evidence/gameplay-*`; evidence directories are not
the persistent world. The printed `stop_file` can also request a normal stop.

## Connect the sustained HUD to KCD2

The UI-only connected entry requires the v5 gameplay bundle and its matching
native component (input protocol 3, stream protocol 3). Older bounded HUD bundles
cannot read this protocol. Stage a fresh bundle and install it only while KCD2 is
closed:

```powershell
$bundle = Join-Path (Get-Location) ('runtime/hud-gameplay-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
& './scripts/Prepare-GameplayHud.ps1' -BundleDirectory $bundle
& './scripts/Install-GameplayHud.ps1' -BundleDirectory $bundle
& './scripts/Start-Kcd2ToolsTest.ps1'
```

After the fresh official tools world has fully loaded, run:

```powershell
& './scripts/Start-GameplaySession.ps1' -BundleDirectory $bundle
```

The installer/launcher check the exact supported Steam official-tools 1.5.5 image
and prepared bundle. This is not a retail KCSE release. The session launcher expects
KCD2 already open and preserves its process; it starts the persistent Minecraft
guest and arms the dedicated gameplay HUD.

Focus KCD2 with controls released. Activation is automatic, with no F8 countdown.
The connected controls currently cover hotbar selection and inventory input.
**F8 stops and saves**; it is not the activation key for this profile. The terminal
also prints a session stop-file path. KCD2 remains running after the guest stops.
The finite outer identity lifetime is 24 hours; short frame/input freshness checks
still stop control forwarding promptly on peer loss.

This native profile currently accepts one session per KCD2 process; restart the
test world for the next connected launch. The Minecraft save survives. After
closing KCD2, `Install-GameplayHud.ps1 -BundleDirectory $bundle -Restore` restores
the previous renderer files. A restored bundle is immutable evidence; choose a
fresh bundle directory to install again.

UI-only connected startup, automatic input arming and sustained native composition
passed an automatic 40-second KCD2 check (host launched at 60 FPS). The hotbar was
visible in a captured KCD2 frame; 733 frames uploaded, zero drops, normal stop/save and input
cleanup passed. Receipt:
`runtime/evidence/gameplay-kcd-20261105-171621-b063422fa5d64d6fa67539bff318d787/verification.json`.
No input events were recorded, so inventory-control acceptance in this new profile
is still pending. This does not establish Minecraft-driven movement.

### Check automatic Play and movement timing

Run `./scripts/Test-PlayMineComeAutomatic.ps1` for a read-only preflight.
Add `-LaunchTestWorld` to exercise the actual CMD launcher in a fresh
development world. It needs the Play renderer installed, no running KCD2,
12 GiB available RAM and 21 GiB free commit. The unattended check
passes `-RequireMemoryHeadroom` to Play. It rechecks before starting the
game and requires at least 3 GiB of RAM and 6 GiB free commit before
starting Minecraft. Parallel loading still needs the higher 14/21 GiB
initial and 7/11 GiB subsequent thresholds. Normal Play keeps its
advisory warnings.

Keep KCD2 in front with no controls held. The test creates a disposable
Minecraft world, observes
automatic activation and the ready cue, then requests a normal save after
16 seconds of active input ownership. No F8, scripted input or desktop
capture is involved. The verifier checks native composition and the number
of frames drawing the cue. It cannot prove what the player saw on screen.

To check a restart, add `-FirstEvidenceDirectory` with the first
`gameplay-kcd-...` directory. This requires the earlier automatic proof
and the same disposable instance. `-KeepTestWorld` leaves that KCD2
process open for a scripted route after saving.

Run `./scripts/Test-GameplayMovementHost.ps1 -MeasureWaits` in PowerShell 7
to compare ordinary Windows waits with the movement worker on your PC.
It runs without either game. The private timer needs no system setting.

At the edge of a capture, you can reverse or slide along the edge
even if the player is still coasting towards it. The movement guard
limits the remaining drift to keep the player inside sampled ground.

A fresh W, A, S or D press from rest can advance the next local tick
by up to 43.75 ms in Play. This requires a healthy camera feed, agreement
between both players on the ground and an unobstructed input state.
The client repays the time over at most seven ticks. It cannot advance
another tick until then. The normal input checks and server collision
still decide whether the player moves. Inventory, flight and mounted
movement do not request this adjustment.

On an uphill step, the game can report the position as soon as the
integrated server accepts it. For a rise over 30 cm, the server checks
the player's step height and the terrain under both feet. If one
grounded stride crosses a drop of 5 mm or less, the previous footprint
can confirm the takeoff height for smoothing only. The landing must
match measured ground. The bridge always stops at the confirmed position.

If the camera goes stale while input and the integrated server remain
live, the client releases the movement controls and stops flight drift.
A fresh camera can resume a held direction or an ongoing Creative
ascent within the key's original 150 ms input lease. Renewing input
cannot extend that deadline. Key-up, a menu, focus loss, a stale server
sample or a change of travel mode cancels the hold. Taps and new jumps
are never replayed. `movement.camera_hold_resumes` counts recoveries.

To isolate the guest, run `./scripts/Test-GameplayMovement.ps1 -MeasureStarts`.
It starts one disposable Minecraft world, queues 48 one-tick walks from
rest on a separate timer, then checks the first client displacement and
server movement for each. The log splits queueing and waiting for the
next movement tick. The camera and host are outside this measurement.

In an owned, fresh development test world, run
`./scripts/Test-KcdExploration.ps1 -BundleDirectory <installed-bundle> -Metres 96 -MeasureStarts`.
This uses 48 scripted starts at different phases of the 20 Hz simulation,
then checks walking, the inventory, flight and landing. Add `-LongWalk`
to walk 32 m and record native player and camera timing, including
stationary frames and speed variation. At least 28 m must fall inside
the measured window. Use `-FileBridge` to compare the file transport.
The test separates first guest movement, guest receipt
of the moved KCD2 camera and the next frame that observes that camera.
The UTC breakdown counts only unambiguous matches to a host position.
The JVM intervals use a monotonic clock. These timings exclude the
physical keyboard and display.

With `-MeasureStarts`, `KCD_START_FOCUS` groups the camera median
and p95 by whether KCD2 was in front at first pose dispatch. Missing
or ambiguous readings stay out of both groups. The full 48 measurements
remain in `KCD_START_TIMING`. The test never takes focus.

`./scripts/Test-GameplayExchange.ps1` checks the two
Windows transports and the production Java consumers without opening a game.

## Connect sustained walking and the HUD

`-Movement` selects a separate input-protocol-4 profile and matching native add-on;
its HUD stream still uses protocol 3. The UI-only protocol-3 bundle above cannot
be used for this entry. With KCD2 closed, run these commands from the repository
root. These scripts use existing PowerShell 7 automatically where required; no
administrator mode or additional runtime setup is needed on the configured
development machine.

```powershell
$bundle = Join-Path (Get-Location) ('runtime/hud-gameplay-movement-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
& './scripts/Prepare-GameplayHud.ps1' -Movement -BundleDirectory $bundle
& './scripts/Install-GameplayHud.ps1' -Movement -BundleDirectory $bundle
& './scripts/Start-Kcd2ToolsTest.ps1'
```

Once the fresh tools world loads, keep the player still and run:

```powershell
& './scripts/Start-GameplaySession.ps1' -Movement -BundleDirectory $bundle
```

The first attachment automatically captures a 9×9 grid covering one 8×8 metre
terrain patch around the KCD2 player. It copies that patch and its host-coordinate
origin into the owned Minecraft save. The first Minecraft position is placed on
the captured ground. Reopening uses the same patch bytes and world UUID, then
restores the last clean grounded position after both collision threads attach;
it does not reset inventory, health, hunger, game mode or abilities. The terrain
shapes are ephemeral collision only: their imported cells remain actual air and
are not written as blocks into the save.

Play's Explore mode samples the first 81 ground points over the same
vertical range used by its later tiles. New origins carry the
`vertical_profile` value `explore` and accept ground from 120 m below
to 224 m above the player, with an 8 m maximum neighbouring height
difference. This lets a fresh session start from a high ledge or a
position left in midair by a previous check. Every sample is still
required. Unmarked saves and fixed patches keep their existing bounds.

Focus KCD2 with controls released to arm automatically. WASD and Space feed
Minecraft's vanilla movement alongside hotbar selection and inventory controls.
Movement is suppressed while inventory is open. There is no F8 start countdown,
15-second walking cutoff, or timed return to the starting point. F8 requests the
normal stop/save. Loss of fresh input or camera observations releases movement
controls; the captured boundary pauses movement before uncaptured terrain. This
is a sustained session on one fixed patch, **not continuous free roaming**.
Creative and Elytra flight are not connected in this profile; activating flight
pauses forwarded walking without changing the saved abilities. It also does not
yet connect block placement/breaking or command typing from KCD2.

This movement-only profile uses one connected session per KCD2 process.
Restart the tools world before another connected launch. The owned world and
terrain mapping survive. After closing KCD2, restore the previous renderer with

```powershell
& './scripts/Install-GameplayHud.ps1' -Movement -BundleDirectory $bundle -Restore
```

A restored bundle remains immutable evidence; prepare a new bundle directory
before reinstalling. The profile is restricted to the exact official Steam tools
1.5.5 executable, as with the UI-only entry.

## Connect sustained building, walking and the HUD

`-Blocks` implies `-Movement` and selects input protocol 5. Use it consistently
when preparing, installing, starting and restoring its separate native bundle:

```powershell
$bundle = Join-Path (Get-Location) ('runtime/hud-gameplay-blocks-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
& './scripts/Prepare-GameplayHud.ps1' -Blocks -BundleDirectory $bundle
& './scripts/Install-GameplayHud.ps1' -Blocks -BundleDirectory $bundle
& './scripts/Start-Kcd2ToolsTest.ps1'
```

After the fresh tools world loads, keep the player still and run:

```powershell
& './scripts/Start-GameplaySession.ps1' -Blocks -BundleDirectory $bundle
```

Activation is automatic. In a new Creative world, use E to select stone from the
normal inventory. Right-click places held stone on sampled ground or an owned
stone face; left-click mines owned stone. In Survival, placement consumes the
held stack and mining requires holding attack for the vanilla tool/break time;
releasing early cancels it. Native camera look remains active
outside inventory. Inventory mouse clicks are separate from world clicks, and
opening inventory releases world actions and movement. F8 stops and saves.

Placement and breaking use actual vanilla interaction packets and server-confirmed
block states. The session does not seed a demo cube or replenish inventory. Up to
64 owned stone blocks can persist within the captured 8×8m patch, Y56–80 in the
mapped Minecraft coordinates. Imported terrain remains temporary collision rather
than saved blocks. Placing the first stone occupies the air cell containing the
native terrain hit; sloping ground can partially cover that cube. Native terrain
mining and other block types are not implemented here.

`minecome-blocks.json` inside the owned save records construction ownership and
the exact terrain binding. Normal stop preserves Minecraft construction and
removes only the session's native display entities. Reopening reconciles that
ledger against the actual server world and republishes the remaining stones.
An expired native heartbeat also removes those owned display entities.

This profile retains the movement bounds and one-session-per-KCD-process
limitation described above. Use `-Explore` below to grow beyond the initial patch.
After closing KCD2, restore with:

```powershell
& './scripts/Install-GameplayHud.ps1' -Blocks -BundleDirectory $bundle -Restore
```

The paired automatic check runs actual Minecraft twice with scripted controls:

```powershell
& './scripts/Test-GameplayBlocks.ps1'
```

It verifies ground/top/side placement, breaking, walking, inventory suppression,
normal save/cleanup, then the same world's block, inventory and location on
reopen before breaking the retained block. This proves the Minecraft/controller
path; it does not claim physical KCD input or the complete product scope.

`Test-GameplayBlocksSurvival.ps1` runs a separate actual Minecraft check of
Survival placement consumption, early-release cancellation and held pickaxe
mining. It uses vanilla commands only to prepare its isolated fixture world;
command typing from the KCD2 window is still unfinished.

## Grow captured terrain during a session

`-Explore` implies both `-Blocks` and `-Movement`. It reuses the blocks native
bundle: input protocol 5 and HUD stream protocol 3. Prepare and install with
`-Blocks` as shown above; there is no separate Explore add-on or native rebuild.
If that matching bundle is already installed, keep using it. Once a fresh supported
KCD2 tools world is loaded, keep the player still and start:

```powershell
& './scripts/Start-GameplaySession.ps1' -Explore -BundleDirectory $bundle
```

Controls and stop/save behavior are unchanged. As the player approaches the
coverage frontier, the host requests neighbouring 8×8 metre terrain tiles on a
fixed grid around the original capture. Admission preserves the base coordinate
origin and requires matching shared edges. Both Minecraft collision threads and
the durable terrain cache must accept a tile before movement can enter it.
The previous small radius protected players from walking or flying past the
available collision data. Play now requests new ground ahead of travel.
Keep holding the key while a new tile loads. Movement resumes when the
route is safe. A wait under nine ticks produces no message. Longer waits
show `Waiting for terrain...` above the hotbar. After about two seconds
the message suggests backing up if stuck. It disappears after about
four seconds and nearby reminders are suppressed for five seconds.
A full tile budget, the height ceiling and excess speed have separate
messages. Opening a screen clears the hint.

Where paths or buildings cut holes in the terrain, Play can use a static
floor at the missing point. This needs scenery collision enabled and at
least two nearby terrain samples. A ray within 1.6 m of their median
height must hit one upward-facing surface. Unverified gaps, mismatched
seams and refused slopes remain closed. A tile arriving nearby does
not interrupt use of an item on existing coverage.

Up to **32,768 tiles including the base** can be stored, with tile centres
up to 1,024 tiles (8,192 m) from the anchor on either axis. The storage budget
covers about 2.1 km² in total, distributed along the routes you take. It does
not imply an 8 km radius of fully captured terrain. Blocks on admitted terrain
can occupy Minecraft Y−56 through Y314. Owned construction still has a
separate 4,096-block limit in Play. Native buildings and other scenery are not complete
collision meshes. There is no terrain eviction yet.

The owned save stores its coverage index in
`MineCome-Gameplay/minecome-terrain/coverage.json`. Additional segments are
checked against tile hashes, coverage identity and shared edges at reopen.
The original small save format is still readable. The base binding, saved player position and
block ledger retain the same coordinates. **Reopen an expanded world with
`-Explore` again.** Single-patch mode cannot restore the expanded coverage and
refuses saved positions or owned blocks beyond its original patch. The
one-session-per-KCD-process restriction still applies;
restart KCD2 before reconnecting and restore the installation with `-Blocks`.

For an automatic **two-game** check, first load a fresh development world
at the normal test start. Leave the player alone. The command creates a
disposable Minecraft world and drives KCD2's official camera and movement
interfaces. It moves the test character. No desktop input is captured or
injected and no F8 press is needed.

```powershell
& ./scripts/Test-KcdExploration.ps1 -BundleDirectory $bundle -Metres 544 -RouteDegrees -8 -Effects -Circuit
```

The route checks vertical aim, wheel selection, walking and inventory,
terrain admission on the outward and return flights, a high drop and a
grounded checkpoint. The optional circuit uses native aim to place a lamp
and power source, remove the source, mount a button, press it, wait for
release and break the button. For routes of at least 512 m, the client
must see the lamp leave its loaded chunks and render list, then return
in the same state. A single in-memory read of the lamp cannot pass this test.
The route depends on the actual grade and visibility at the start. It
doesn't bypass obstruction, seam or slope checks. To inspect the recorded
result again, use `-VerifyEvidenceDirectory` with the printed evidence
directory instead of the live options.

Add `-MeasureStride` to sample a continuous walk of about ten metres.
The test logs the native feet and camera each frame and prints
`KCD_FRAME_PACING`. It measures changes in speed while the key stays
down. The separate `-MeasureStarts` check times the first movement.

For a longer timing comparison add `-MeasureStarts`. The check alternates
48 forward and backward starts, up from the usual 12. It measures the
interval from a scripted input edge to a changed guest position and to
a changed KCD2 camera sample reaching the guest. This includes the return
path. Neither physical key latency nor the display is part of this test.

To exercise a restart after that trip, set `$saved` to the full evidence
directory printed by a successful scripted exploration or boosted Elytra
check. Run the following in a development world at the same start.

```powershell
& ./scripts/Test-KcdSavedTrip.ps1 -BundleDirectory $bundle -SourceEvidenceDirectory $saved
```

The restart check validates the source run and copies only its disposable
Minecraft save. Each copy lives in a new `runtime/gameplay/saved-trip-<run>`
directory. It verifies the original world ID, terrain digest and page count,
lamp state if present, restored posture and server position. Movement must
resume in the game and in the KCD2 camera. The source and Play saves stay
closed. Use `-VerifyEvidenceDirectory` with the new output to replay the
checks without either game running.

For a saved Play incident, use `-BackupDirectory` only with an existing
backup under `runtime/evidence/<case>/play-copy` and the corresponding
Play evidence as `-SourceEvidenceDirectory`. This requires a clean guest
save with matching world, terrain, checkpoint and block records. The host
may have stopped with an error. The diagnostic copies that backup to a new
destination. It refuses the live Play directory. It checks each block state
and coordinate again in loaded chunks after reopening and waits for the
KCD2 eye to settle after the resumed motion. A distant block outside the
loaded area prevents this particular test from confirming a complete
restore. It does not remove the block. A cancelled copy can leave an
unpublished staging folder. The check never merges folders or overwrites
an existing destination.

The **Minecraft-only** check uses a separate owned instance and launches
actual Minecraft twice.

```powershell
& './scripts/Test-GameplayTerrain.ps1'
```

Passed receipt:
`runtime/evidence/gameplay-terrain-20261105-191017-ee2686489a414ba49e3ab306887d2b3e/verification.json`.
The first phase admits an east tile while walking, crosses the old X=4 boundary
to X=5.821, places two stones on new coverage, breaks the upper stone, suppresses
movement in inventory and resumes walking. It saves the player at X=5.179 and
retains the base stone at (7,64,0). The second phase restores both tiles, the player
and stone without a new admission, then walks again and breaks the retained stone.
Both launches save and clean up normally.

This proof uses explicitly synthetic terrain tiles and scripted input in actual
Minecraft. A separate live KCD2 capture check passes all 81 samples, shared-edge
validation, admission-file publication and native timer cleanup in 693ms:
`runtime/evidence/gameplay-terrain-capture-20261105-191937-77679be45b4d4619be9b208946fca580/verification.json`.
It uses a scripted frontier request without moving the native player or connecting
Minecraft. For subsequent connected tests see [Play verification](PROGRESS.md#play-controls-terrain-and-redstone).
The scripted routes bypass the physical keyboard and mouse.

## Survival start

Double-click **Play-Survival.cmd** in the project folder. It uses the same
automatic start and F8 save controls as ordinary Play. The separate save is
`runtime/gameplay/survival/instance/saves/MineCome-Gameplay`. When switching
between launchers, finish saving and close the previous KCD2 test world
normally. Each launcher can restart its own completed session.

On a fresh Survival save, the hotbar starts with four oak logs, 12 dirt,
two oak saplings, eight bone meal, eight bread, four torches and a water
bucket. Open **E** for a second water bucket, a lava bucket, four wheat
seeds, two carrots and one [sugar cane](#sugar-cane). You can gather materials
on KCD2's landscape. The ground itself supplies support and collision.

1. Craft one log into four planks. Fill the inventory grid with the planks
   to craft a table. Place the table and right-click it.
2. Make eight planks from two logs. Use two planks for sticks. For a
   wooden pickaxe, place three planks along the top and two sticks down
   the middle below them.
3. Plant saplings on dirt with room to grow. Keep a dirt area for farming.
   Use the buckets to [generate cobblestone](#lava-and-cobblestone).

Minecraft saves the current mode, inventory and construction. Changing
mode, dying and reopening a save do not grant another set of supplies.
Use `./scripts/Test-GameplaySupplies.ps1` for an isolated three-launch check.

## Finding ore

New Survival saves can generate small outcrops on clear, loaded terrain.
The starting formation has stone, coal and iron. Mine three stone blocks
with a wooden pickaxe, then use the cobblestone in the top row of a
pickaxe recipe. A stone pickaxe harvests iron ore. Smelt the raw iron in
a furnace. Minecraft saves your mining progress.

- `/minecome survey` reports the nearest ore within 48 metres, a compass
  bearing, Minecraft coordinates and the pickaxe tier needed.
- Use `/minecome survey stone` for plain stone. Other filters are `coal`,
  `iron`, `copper`, `gold`, `lapis`, `redstone`, `diamond` and `emerald`.
- Use `/minecome survey sand`, `/minecome survey red_sand` or
  `/minecome survey gravel` for loose materials.
  The search includes placed ores. It checks loaded Minecraft blocks and
  never loads more terrain or changes the world.

Explore on foot. The bridge tries one formation per 24 m region. Copper,
gold, lapis and redstone appear farther out. Use `/minecome survey redstone`
and bring an iron pickaxe or better to collect redstone dust. Both normal
and deepslate redstone ore can light up as you mine them. A partial swing
can leave a glowing ore block in place. The generator places the normal
variant. Both variants work for building and surveying.

### Sand and gravel deposits

In a Survival start, explore diagonally from spawn. The first candidate
banks are about 23 metres from the start. The eastern pair can supply
ordinary sand, the western pair red sand. Each successful site contains
four sand blocks and two gravel blocks, enough sand for a TNT recipe.
Walk on the ground as you approach. Flyovers, occupied sites and steep
banks can delay or prevent generation. These sites share the existing
quarter-build budget with mineral outcrops and pastures. Mining them
does not free their location for another deposit. Reopening an ordinary
Play world does not enable deposits.

`scripts/Test-GameplayBank.ps1` walks across synthetic tiles, harvests
sand and reopens that Survival save without commands.

### Rare ore

Diamond and emerald sites can start
beyond 72 m. A steep slope, a nearby build, a player, an entity or unloaded
terrain can prevent generation. The placement checks do not detect every
native tree or prop. Deposits share the construction budget. New ones
stop when adding a nine-block formation would exceed one quarter of that
budget, leaving the rest for building. Mined sites stay depleted. Older
worlds keep their existing landscape.

## Travel commands in Play

Open Minecraft chat with `/`. Stand still on dry ground. Commands use
Minecraft coordinates, with Y as height. A block column at X=2, Z=-3
has its centre at X=2.5, Z=-2.5.

| Command | Effect |
| --- | --- |
| `/minecome where` | Print the current Minecraft position in chat. |
| `/minecome ground 2 -3` | Land at the centre of that column at its captured terrain height. |
| `/minecome ground ~2 ~` | Use Minecraft's relative column syntax to move two columns east. |
| `/minecome back` | Return to the last completed departure in this session. Use it again to switch between the two places. |
| `/tp @s 2.5 64 -2.5` | Travel to exactly those coordinates if the ground or a solid build supports your feet there. |
| `/teleport @s ~1 ~ ~` | Move one metre east if the destination has the same floor height. |

All moves require teleport permission. Use `ground` for uneven paths.
Choose a clear, loaded column in terrain already captured during Play.
An obstructed destination, an unsupported height, flight, a pending
transition or leaving this Overworld can prevent a trip. A rejected trip
keeps the existing position and return point. The native camera still
owns the viewing direction. The saved position survives reopening, while
the return point lasts for the current session.

`Test-GameplayTravel.ps1` checks the Minecraft client and integrated
server with a disposable save. On a fresh supported KCD2 world, add
`-CommandTravel` to `Test-KcdExploration.ps1 -BundleDirectory $bundle
-Metres 96 -MeasureStarts` to check both cameras after landing and
return. Run the circuit check separately.

### Waypoints

Save up to 32 places per MineCome world. Stand still on a safe, dry
surface to mark your exact position. Use a short name (1–24 letters or
digits, with hyphens and underscores allowed after the first character).
Names ignore case. A duplicate name leaves the original position intact.

| Command | What happens |
| --- | --- |
| `/minecome mark home` | Save your position as `home`. |
| `/minecome marks` | List the names in this save. |
| `/minecome track home` | Show distance and direction while you travel. |
| `/minecome death` | Show the block where you last died, with distance and direction. |
| `/minecome death track` | Guide you back to that block without spending a saved waypoint. |
| `/minecome untrack` | Hide the guide. The saved location remains. |
| `/minecome visit home` | Teleport to the saved position if allowed. |
| `/minecome unmark home` | Delete this name and stop tracking it. |

The guide below the compass shows horizontal distance, a compass
heading and how far to turn. It also shows height differences of
three metres or more. Follow the indicated direction around obstacles.
The guide hides while you use a menu. Start tracking again after a
restart.

Only `visit` requires teleport permission. It uses the same checks as
other Play trips. If the destination is far away, track it on foot
until Minecraft has loaded the area. Clear any new obstruction before
visiting. A successful visit works with `/minecome back`.

## Throwing items

Right-click once with a snowball, egg, splash potion or bottle o' enchanting in
the main hand. Aim at your feet to splash yourself or collect the XP nearby.
The bottle arc differs from the snowball and egg arc. Walking contributes to
the throw. Minecraft handles collision with its own blocks, creatures and the
captured floor. A native scenery or actor hit stops the item. KCD2 characters
receive no splash effects or weapon damage from these items.

Use ordinary vanilla splash brews. Custom effects, lingering potions and the
four trial effects (Wind Charged, Weaving, Oozing and Infested) are outside
this path. Slow down before throwing while flying or falling quickly. A
projectile that leaves loaded captured space expires. The isolated check
`./scripts/Test-GameplayThrowing.ps1` uses actual Survival inventory, healing
and XP, with a simulated host. Connected scenery still needs verification.

## Ender pearls

Select an Ender pearl and right-click to throw. In a test world you can use
`/give @s ender_pearl 4`. Aim at nearby dry ground or a block's top and
stand still as the pearl lands. The player needs clear standing room on a
loaded, supported surface. A wall stops the throw on the near side. An
unsafe landing or flight out of captured terrain spends the thrown pearl
in Survival and leaves the player where they are. `/minecome back` returns
to the last successful departure.

Minecraft handles the item cooldown, ordinary five points of fall damage
before mitigation, possible endermite, and death or respawn. Avoid testing
on low health. A throw still in flight ends when the session closes.
`./scripts/Test-GameplayPearl.ps1` runs two isolated Survival launches with
a simulated scenery trace. A connected native throw still needs verification.

## Type Minecraft commands from KCD2

`-Chat` includes walking and blocks and selects input protocol 6. It uses a
separate native add-on with the pinned revision 6 ReShade proxy (6.8.0.8).
The older UI, movement and block profiles retain their revision 5 input contracts.
Prepare or install a new bundle only with KCD2 closed.

```powershell
$bundle = Join-Path (Get-Location) ('runtime/hud-gameplay-chat-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
& './scripts/Prepare-GameplayHud.ps1' -Chat -BundleDirectory $bundle
& './scripts/Install-GameplayHud.ps1' -Chat -BundleDirectory $bundle
& './scripts/Start-Kcd2ToolsTest.ps1'
```

After the fresh tools world loads:

```powershell
& './scripts/Start-GameplaySession.ps1' -Chat -Explore -BundleDirectory $bundle
```

Activation is automatic. **T** opens Minecraft chat, **/** opens it with a slash,
**Enter** submits, and **Escape** cancels. These are actual vanilla `ChatScreen`
inputs, including its command parser, completion and history. Try
`/gamemode survival`, `/gamemode creative` or `/give @s minecraft:stone 64`.
Walking, mining and hotbar shortcuts pause while typing; held keys must be
released before they can resume gameplay. **F8 still stops and saves.**

This first chat path supports keyboard text and Backspace, Delete, arrows,
Home/End and Tab. It does not forward chat mouse clicks, clipboard shortcuts,
modifier-based selection, IME, dead-key composition or AltGr. Characters use the foreground keyboard
layout with Shift/Caps Lock; the protocol accepts Unicode scalars. Fresh release
edges recover short unmodified taps between frames. Injected Unicode/paste
packets are not an equivalent input test, and ambiguous modifier taps are ignored.

Commands execute normally in Minecraft, but they do not remove bridge limits:
terrain coverage, stone-only rendering and walking bounds still apply. Creative
flight requires the additional `-Flight` switch below. Elytra flight, teleporting
outside captured coverage, other dimensions and NPC combat are not connected by
the chat profile.

After stopping the session and closing KCD2, restore with the matching profile:

```powershell
& './scripts/Install-GameplayHud.ps1' -Chat -BundleDirectory $bundle -Restore
```

`Test-GameplayChat.ps1` automatically launches actual Minecraft twice. It passes
typed mode/item commands, Unicode editing, cancellation, invalid-command recovery,
movement suppression and resumed walking, then restores Survival mode, seven
stone and the saved player checkpoint on reopening. Receipt:
`runtime/evidence/gameplay-chat-20261105-194848-15b871e71c884ede940e105526e4f985/verification.json`.
This scripted UI check does not itself prove physical KCD keyboard capture.

A separate automated live KCD2 check used Computer Use key taps through the native
bridge to open `/`, type `/gamemode survival` and submit it. The integrated server
confirmed Survival, its feedback and hearts/hunger appeared in KCD2, and all 21
native events were acknowledged. The 206-second session saved and cleaned up
normally. Evidence and observation scope:
`runtime/evidence/gameplay-kcd-20261105-201229-cf98ac724f5f4ce2a7b84e588b1f4bee/chat-observation.json`.
This proves that command path; it is not a human typing-speed or flight check.

## Minecraft world blocks

### Redstone and supported surfaces

The Play palette includes redstone blocks, redstone lamps, all thirteen vanilla
button types, levers, repeaters, redstone dust and all fifteen pressure plates.
Put a lamp next to a plate, then walk onto the plate and step off. Stone
and wood use an on/off state. The gold and iron plates produce variable
power. You can also place all sixteen dyed carpets. Plates and carpets
can sit on sampled floors or on suitable Minecraft blocks. For a flush
fit, use a level foundation. Thin surfaces can float above a steep slope.

Run `./scripts/Test-GameplayShapeWalking.ps1 -Plates` to check both
plate types, lamps and carpet height in an isolated Minecraft world.

On sampled slopes Explore snaps the
bottom of a full cube to the nearest grid level so that most of its side
stays exposed. This can leave a small gap or overlap on uneven ground.
Use a solid Minecraft block for a wall
or ceiling mount. Buttons and levers can also sit on sampled ground. Right-click
a switch to use it. Buttons release on Minecraft's normal schedule. Breaking
the supporting block can detach attached components.

Build a foundation with Minecraft blocks before placing **dust or repeaters**.
Sampled KCD2 ground has a height and collision but no vanilla block face
for a circuit. Right-click isolated dust with an empty hand to switch
between a dot and a cross.

For a working repeater circuit, place three solid blocks in a row. Stand
at the input end and look along the row. Put a lever on the first block,
a repeater on the middle one and a lamp on the last one. The repeater
sends power away from you. Right-click it to cycle through the four delays.
Powering a second repeater pointing into its side locks its current output.
Removing the side signal lets the first repeater follow its input again.
TNT keeps its separate ignition rules.

`./scripts/Test-GameplayRedstone.ps1` uses an isolated actual Minecraft
world and reopens it. It verifies the installed state space, lamp and
switch changes, dust power, support removal, rendering and persistence.
Add `-Repeaters` for the two-repeater circuit, locked save and recovery,
and the bare-ground rejection. Both tests run hidden without KCD2 or
physical input. For an offline check of a captured run use
`-VerifyEvidenceDirectory <folder>` with the same mode.

### Comparators

To make a container indicator, build a row of three solid Minecraft blocks.
Place a hopper at one end and a redstone lamp at the other. Look along the
row from the hopper toward the lamp and put a comparator in the middle.
Put items in the hopper. The lamp should light as the signal increases.
With an empty hand, right-click the comparator to switch between compare
and subtract modes. The direction, mode and analog output survive a restart.

Run `./scripts/Test-GameplayComparator.ps1` to exercise the circuit,
reopen it powered, then remove the stack and check that the lamp turns off.

### Rails

Place rails, powered rails, activator rails and detector rails on
captured ground or solid Minecraft blocks. Lay ordinary rails around a
corner to form a bend. To build an incline, place a solid block beside
the lower rail and continue the track on top of that block. A redstone
block at the raised end can also power the slope.

If you break the raised support, Minecraft drops both the upper rail and
the ascending piece. Flat track on captured ground stays put. Use
`scripts/Test-GameplayRail.ps1` for an isolated save and reload check.

### Horses

In a Survival-start world, explore on foot for [wild horses](#livestock).
In a sandbox you can also right-click clear ground with a plain horse
spawn egg. Leave at least two blocks of headroom and a clear cell on
each side. Approach on foot and right-click with an empty hand. Keep
mounting if the horse throws you off. Feeding it golden apples first
can help. Hearts mark a successful bond.

Once tamed, press E on horseback to open the horse inventory. Put a
saddle in the top slot and optional horse armour below. Close with E
or Escape. Look where you want to go, steer with WASD and hold then
release Space for a charged jump. Shift dismounts. The horse can
wander once you get off. Leave room for a safe dismount before
stopping Play. A normal stop while mounted saves you beside the
horse, with the saddle and armour still on it.

For a quick sandbox ride, try `/give @s horse_spawn_egg`,
`/give @s golden_apple 10`, `/give @s saddle` and
`/give @s iron_horse_armor`. These controls apply to Minecraft
horses. KCD2 horses use their own game systems.

### Boats

Build a pond with Minecraft water. Pour another bucket onto flowing
water to fill gaps. Allow enough room for a boat and keep the top
surface clear. Aim at the water and right-click with a boat or bamboo
raft, then right-click the empty seat to board. Hold W to row, use A
and D to steer and S to reverse. Press Shift to get out. A passenger
needs a clear landing beside the hull.

For cargo, use a boat or raft with a chest. Shift and right-click it
from outside or press E while aboard. Close the inventory to row
again. To break a boat, get out first and attack the empty hull.
The world layer draws up to 32 boats and minecarts combined within
48 blocks, with your own ride first.

If you stop Play aboard, the bridge parks the boat and looks for
safe ground or open water beside it. When you return, you may have
to swim. The hull and cargo stay in the Minecraft save. KCD2's own
rivers and lakes do not supply Minecraft water yet.

`scripts/Test-GameplayBoats.ps1` builds a pool and exercises a chest
boat across two launches of a disposable world.

### Minecarts

Right-click an empty rail with a minecart in your main hand. Leave room
for the whole cart and stand clear of the track. Right-click the empty
rideable cart to board. Look along the track and hold W to get moving.
Use powered rails for longer trips. Press Shift to leave. If you stop
Play while riding, the server stops the cart and saves your player on
nearby safe ground. On a bridge or in a tunnel, leave a level place to
get off.

A chest or hopper minecart opens its own inventory when you right-click
it. The cart, its contents and its position belong to the Minecraft
save. You can attack a cart from outside to break it. Ordinary, chest and hopper
minecarts share the rendering limit with [boats](#boats).

Run `scripts/Test-GameplayCart.ps1` for cargo and
`scripts/Test-GameplayRide.ps1` for a powered journey and reload.
Both use their own disposable worlds.

The [live ride check](PROGRESS.md#riding-a-minecart-in-kcd2) uses
`scripts/Test-KcdRide.ps1 -BundleDirectory $bundle -ExpectedGamePid $gamePid`
with the default north-facing Trosecko test start. It creates its own
world, enters Survival through chat and checks movement against actual
KCD2 camera samples. The cart starts half a metre south of the player's
origin. The measured seated displacement excludes the move to board it.
Inputs and aim are scripted. To verify saved results without starting
either game, use `-VerifyEvidenceDirectory $folder` on the same script.

### Target blocks

Build a shooting range by placing a redstone lamp above a target block.
Throw a snowball at the target. A hit near the centre gives a stronger
pulse, up to strength 15. Wait for the lamp to switch off before trying
again. A snowball powers the target for eight Minecraft ticks and an
arrow for twenty. A pulse can also ignite several adjacent TNT blocks.

For a repeatable check, run `scripts/Test-GameplayRange.ps1` to fire
20 snowballs or `scripts/Test-GameplayTarget.ps1` to test the lamp and
TNT. Both use a separate Minecraft world with simulated native traces.

### Observers and droppers

Place four blocks in a straight line. Start with a barrel to receive items,
then a dropper, an observer and a second barrel to watch. The hole on the
dropper should face the receiving barrel. The observer's face should look
at the second barrel, with its red dot toward the dropper. For both middle
blocks, look along the row toward the watched end during placement.

Right-click the dropper and put a stack in one of its nine slots. Open the
watched barrel, wait a moment and close it. Each change produces a short
pulse. The receiving barrel should now have two items. All six orientations
work with the vanilla signal rules. Dispensers are outside this check.

Run `./scripts/Test-GameplayObserver.ps1` to exercise this in Survival,
reload the same world and repeat the transfers with the remaining stack.

### Pistons

Try `/give @s sticky_piston`, `/give @s stone` and
`/give @s redstone_block`. Place the piston facing you and put stone
on its front. Put the redstone block on top of the base. Break the
power block to pull the stone back. A regular piston leaves it out.
Leave space for the moving blocks and room for the head in your build.

Minecraft computes the move, including its twelve-block limit. The
bridge accepts owned building materials with clear destinations above
the captured floor. It rejects a push that would destroy a component,
move a container or leave the captured terrain. The base and head of an
extended piston are saved as a pair. A temporary moving block cannot be
placed from the hotbar.

`./scripts/Test-GameplayPiston.ps1` runs a disposable push and pull test
with a restart, a two-block line and a blocked extension at the edge.

### Other supported blocks

`-WorldBlocks` includes `-Hands`, `-Flight`, `-Chat`, `-Blocks` and `-Movement`,
and combines with `-Explore`. It uses the same native Chat/Flight bundle. The
guest renders owned blocks with Minecraft's actual baked block-state models and
textures, aligned to the captured KCD camera position, basis and vertical FOV.
This profile disables the older native stone-only mirror to avoid double rendering.

A light line with a dark border marks the block under the crosshair. It
follows the actual selection shape, including steps and thin parts, and uses
the same approved eye ray, reach, ownership and obstruction checks as mining.
Inventory, chat, a hidden HUD, stale aim and closer obstructions suppress it.
Both strokes use Minecraft's line layer and the depth buffer shared by
the models and terrain. They move with the selected block during camera
reprojection. The displaced third-person camera cannot select another block.
The outline also accepts visible block-entity models such as chests.

#### Pick Block

Middle-click the outlined block to select its item. If you already have
it, Minecraft selects its hotbar slot or swaps it in from storage. Survival
requires a matching stack. In Creative, a missing item can be created
when a slot is available. A full hotbar can displace an item into storage.
If every slot is full, free one before picking a missing item.

This uses Minecraft's normal block pick result. It never copies container
contents or custom data with Ctrl, which is sprint in Play. An open inventory
still accepts only left and right clicks. The old two-button HUD profiles
keep their original controls.

#### Breaking feedback

Clicking once into clear air swings the main hand and resets attack strength.
An obstructed or stale view cannot start that swing. Release and click again
to mine a block after an empty swing.

In Survival, hold the attack button on a normal block model to see
Minecraft's cracking texture spread as you mine. Letting go early
clears the cracks. The texture follows the actual break stage, including
tool speed. Special models drawn by block-entity renderers still have
their selection border without this damage overlay.

Mining also swings the hand and sends stone or other block fragments
out of the face you hit. They can outlast the cracks for a short time.
Powered TNT gives off smoke as the fuse runs down. An eligible sword
attack can show its sweep and damage particles. These effects use the
Minecraft client's particle setting and share the depth buffer with
the models. An effect inside a block can be hidden from view.

With KCD2 closed, prepare/install a fresh bundle and start the test world:

```powershell
$bundle = Join-Path (Get-Location) ('runtime/hud-gameplay-world-blocks-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
& './scripts/Prepare-GameplayHud.ps1' -WorldBlocks -BundleDirectory $bundle
& './scripts/Install-GameplayHud.ps1' -WorldBlocks -BundleDirectory $bundle
& './scripts/Start-Kcd2ToolsTest.ps1'
```

Once the world has loaded:

```powershell
& './scripts/Start-GameplaySession.ps1' -WorldBlocks -Explore -BundleDirectory $bundle
```

Select a supported block from Creative inventory or obtain one through Minecraft
chat, for example `/give @s minecraft:oak_planks 64`. Right-click captured ground
or an owned block face to place; left-click to mine through the vanilla block
controller. Minecraft decides the placed state, including a log's axis. Block
identity and properties remain in the saved world and ownership ledger. Reopen
worlds containing these additional blocks with `-WorldBlocks`; the legacy stone
profile does not adopt unsupported saved states. Placement targets captured terrain, owned blocks and [some KCD2 walls](#building-against-walls).

### Building against walls

Aim at a clear, nearly vertical wall within reach and right-click with a
solid cube such as stone or planks. KCD2 must report the same static
surface on two rays. The back of the cube snaps to the nearest Minecraft
grid plane. A gap or overlap of up to half a block at the contact point
is possible. Move closer to a square-on view if the angle is too shallow.

This first placement requires an empty cell above the ground. It excludes
entities, falling material, block entities, fluids and partial shapes.
After placing the first cube, use its faces for stairs, torches and other
supported attachments. Mining the cube leaves the KCD2 surface alone.
The two-launch `Test-GameplayWall.ps1` check uses simulated wall contacts
in real Minecraft. Live surface identification is still pending.

Sand, red sand and gravel can stand directly on the sampled terrain.
Build a column on a dirt support and mine the dirt to let them fall.
Minecraft simulates the entity and decides whether to land or drop an
item. The saved ownership record moves only on successful placement.
Anvils use the same ground support and keep their own wear and damage
rules. Suspicious sand and suspicious gravel remain unsupported.

### Signs

Use a regular wooden sign on captured ground or a solid block. Aim at
a vertical face to mount it on a wall. If a wall is next to the
ground you clicked, Minecraft may choose the wall. Check the board's
orientation before typing.

Type directly into the sign. **Enter** moves to the next row, the
arrow keys move the cursor and **Escape** saves and closes. To revise
it, use an empty hand on the side you want to change. Use dye for
colour, a glow ink sac to make that side readable at night or an ink
sac to turn off the glow. Honeycomb seals both sides against edits.
Mine the sign to take it down. Removing a wall sign's support also
detaches it.

All eleven regular wood types are supported. Hanging signs are still
outside this set. `Test-GameplaySign.ps1` checks both placements, a
second text edit, dye, glow ink, wax, a restart and support removal.
`Test-GameplaySignBlast.ps1` checks that losing the sign to TNT
while typing releases the keyboard and restores inventory control.

### Scaffolding

Place the first piece on sampled ground or a solid Minecraft support.
Right-click the side of the bottom piece with more scaffolding to
add height. Walk into it, hold Space to climb and use Shift to descend.
Right-click the top face to extend the platform in the direction you
face. Add a support before extending beyond six pieces horizontally.
Mining the base drops any sections left without support.

`scripts/Test-GameplayScaffold.ps1` builds a platform in Survival,
climbs up and down, then reloads and removes the base.

### Concrete powder

All 16 colours fall like sand. Pour Minecraft water beside a dry wall,
place powder into a water source, or drop it into a pool to make solid
concrete of the same colour. A diagonal neighbour stays dry. To collect
the hardened block in Survival, mine it with a pickaxe. The checks are
`scripts/Test-GameplaySand.ps1` and `scripts/Test-GameplayPowder.ps1`.

A blast can throw drops, experience orbs, falling blocks and lit TNT.
Horizontal movement is clipped at the edge of the available collision
data while vertical speed is preserved. This does not add a barrier
between adjacent captured tiles.

The building palette covers 479 materials. It includes tuff, deepslate,
blackstone, prismarine, clay, terracotta, plain and glazed colours,
wood, pillars, wool, concrete and ore blocks. The exact list is in
[`GameplayBlocksPalette.java`](../minecraft/src/main/java/dev/minecome/gameplay/GameplayBlocksPalette.java).
There are 60 dry slab and 56 stair types. Unwaxed copper can weather.
Waxed copper retains its finish. Slabs can occupy the upper or lower
half or merge into double slabs. Stairs use vanilla
facing, upside-down placement and inner/outer corner updates. Their model,
selection border and player collision use the actual shape. Standing support
and checkpoints use each collision box's height rather than the whole cell.
The ownership ledger retains neighbor-driven stair shapes across saves.
Dry connected blocks add 12 fence types (the eleven supported woods and nether
brick) and 25 masonry wall types. Vanilla updates their arms and wall posts when
neighbors change. The renderer, selection outline and saved ledger follow those
states. Their collision rises 1.5 blocks, including the portion above the visible
model. You can [tie animals to fences](#leads-and-name-tags). Native
NPCs do not interact with these blocks.

Place a full-height door on captured ground or a solid Minecraft support.
Leave two clear cells and two free slots in your construction budget.
Minecraft chooses the hinge from where you click and nearby blocks. Either
panel can open a wooden or copper door. Power either half to operate an iron
door. Breaking either panel removes both. Use `scripts/Test-GameplayDoors.ps1`
for the isolated placement, power and save recovery check.

Place a normal, soul or redstone torch on the ground or a supported
block face. Lanterns and soul lanterns stand on the ground or a block
and can hang below a block. These lights use Minecraft block states.
They do not cast light on KCD2 scenery.

Attach a ladder to the solid side of a block you placed. Walk into the
ladder to climb, hold Shift to stay at the current height and let go of
both to slide down. The current terrain supports dry ladders.

Wooden fence gates fit into adjacent walls and open in the direction of use.
Place dry trapdoors on the upper or lower half of a block face. Right-click to
open wooden gates and wood or copper trapdoors. Sneak with a block in hand
to build against one. Redstone operates all these blocks, including iron
trapdoors, which cannot be opened by hand. Minecraft supplies the new
collision and outline after each change. The palette includes all eleven
woods and all eight waxed and unwaxed copper stages.
On captured ground, a short shape that would be buried is placed in the next
grid cell. This retains normal slab orientation and obstruction checks; the
block may sit above uneven ground because placement remains grid-aligned.
Use clear glass, any of the 16 stained glass colors or tinted glass for a
window. Tinted glass blocks light in Minecraft. Clear and stained glass also
come in panes.
Panes join other panes, iron bars and compatible solids. Removing a neighbor
updates the shape and collision. See [the window check](PROGRESS.md#windows-and-bars).
See [water and irrigation](#water-and-irrigation) for waterlogged shapes.
Play tracks **4,096 placed blocks per save** across all captured terrain.
When the build is full, mine one of its blocks before placing another.
Leaving the area unloads the blocks and keeps their places reserved.
Existing Play worlds use the larger limit on the next launch. The fixed
WorldBlocks test world keeps 256 positions and the stone-only diagnostic
keeps 64. The third-person camera still sends at most 512 collision boxes.
It combines adjacent boxes when that preserves the precise shape. If a
dense cluster of irregular shapes cannot fit, the camera retracts until
it has complete collision data again.

For an automated stress test, start with a completed `Test-GameplayWorldBlocks.ps1`
evidence folder. Run `scripts/Test-GameplayBuildCapacity.ps1 -SourceEvidenceDirectory <folder>`.
Add `-Explore` to seed 4,095 positions in a disposable copy. The default
seeds 255 positions in the fixed world. A real Minecraft client places the
last block, tries to exceed the limit, turns twice, closes, reopens, turns again,
mines the last block and replaces it with a redstone block. The test compares
the ledger, live snapshot and session record. The stream report holds counts and
a reference to `gameplay-session.json` so larger lists don't overflow the report.
The test uses Play's paced readback and MCV2 layer delivery during rotation.
Its native receiver has no input or orientation feedback. This runs
independently of KCD2.

Add `-ShaderReplay` to the fixed-world capacity test after building the Release
`minecome_world_reprojection_tests` target. It saves four local layer
snapshots from each turn under the test evidence directory (about 85 MiB).
It checks the exact session and camera before saving. After both launches
exit, it renders twelve views per snapshot through the project's shader on
D3D11 WARP. No desktop screenshots are taken. The test compares the output
against independent rays through the walls and the single nearby block.
The recent-view check simulates a 5.4° yaw change at 180°/s over 30 ms.
The distant-view checks deliberately force the smaller side tiles into view.
These tests do not measure the game's physical input or display latency.

Single-patch tests keep Y56–80. Explore permits Y−56 through Y314.
Minecraft handles player collision against owned blocks. This does not add
native KCD collision for NPCs.

`./scripts/Test-GameplayShapes.ps1` runs an isolated Minecraft save twice. Real
chat items and controller clicks verify bottom/top slabs, same-cell merging,
stair facing, a neighbor-driven corner and its restoration after mining. It
checks client/server collision volumes and support heights, thirteen actual model/
outline PNGs, exact saved states and mining after reopening. A fractional-height
terrain case verifies that a buried slab moves up one cell, remains targetable
with the terrain obstruction check, and can be mined. Final evidence:
`runtime/evidence/gameplay-shapes-20261106-141741-e1dac345d69a466abfab38b4408ec546/verification.json`.
Collision queries are verified; this fixture does not walk the player on stairs.
The initial native KCD2 check observed one rendered half slab and exposed that
terrain case. A later automated KCD2 check placed above ground, merged and mined
the slab with the depth pass active. Native stairs, walking over partial shapes
and precisely isolated top-face merge input remain unverified.

`./scripts/Test-GameplayGlazing.ps1` places a stained glass block in front of
white concrete, mines the glass and connects two blue panes in Survival. It
checks the captured colors, partial transparency and depth as well as all the
stained and tinted glass states in the installed game.

`./scripts/Test-GameplayConnectedBlocks.ps1` places oak fences and cobblestone
walls through the actual controller, verifies reciprocal connections and removal,
checks ten model/outline images, then reopens the save and mines both remaining
posts. It also checks 7,395 dry material states and 6,890 waterlogged variants against the installed registry,
including 4,242 states from 37 fences and walls. Run
`./scripts/Test-GameplayShapes.ps1 -Materials` for deepslate tile slabs,
waxed weathered cut copper stairs, corner updates, mining and saved collision.

`./scripts/Test-GameplayShapeWalking.ps1` uses ordinary movement keys on actual
controller-placed blocks. Both client and server step onto a bottom slab, onto
a stair, back down to ground, and stop at a fence. A normal jump cannot cross
the fence; inventory W input leaves the player still on the stair. No fixture
position, velocity or block-state writes are used. This is automated Minecraft
acceptance with the world/HUD layer active, not native KCD walking acceptance.
Evidence: `runtime/evidence/gameplay-shape-walking-20261106-163317-1ae31f8068074029892b6de9bb052720/verification.json`.

World blocks use the aspect-fit compositor. Normal coupled Play attempts a
readback on every Minecraft render at the 60 FPS cap. It polls again after
flushing the GPU queue and leaves unfinished work for the next render.
Diagnostic captures retain their 25ms interval on new cameras and 50ms on
repeated views. Capture preserves the original pose timestamp and the axes
actually used to draw the world. The
WorldBlocks profile now sends separate world colour, raw depth and foreground
hands/UI planes in schema3 format2; install the newly pinned Chat compositor and
shader together with the updated client. Older flat profiles remain format1.
World blocks depth-test against one another and the same
captured heightfield slabs used for player collision. The terrain pass writes
only depth, before block models and outlines; the hand pass clears depth again
so the actual hands and HUD remain visible. The immutable surface updates with
admitted terrain coverage. This is finite sampled-ground occlusion, not the
native scene depth buffer. An unsampled ground area or native object can still
be drawn behind a Minecraft block. Minecraft supplies model lighting; native
lighting/shadows and unrestricted building remain unfinished. Steve uses this
same world/depth layer in the perspective modes described below.

The native shader compares the projected world depth with ReShade's selected
KCD2 depth buffer, leaving hands/UI untouched. It requires the exact executable
and proxy, reflected camera/projection constants, matching live camera and depth
source/backup identity. KCD2 uses DXIL, so reflection uses its hash-pinned shipped
compiler and actual remapped bindings rather than assuming the source register.
Unavailable or mismatched metadata hides the world layer for that frame. Live
ordering is verified with a controlled opaque KCD object in front of and behind
a six-block Minecraft wall, including removal restoring the wall. Hands/HUD
remain foreground. This does not establish all foliage, transparent materials
or NPC cases. `Prepare-NativeDepthFixture.ps1` creates the isolated test save
through a vanilla load datapack; its seeded blocks are not placement/input proof.

`./scripts/Test-GameplayDepth.ps1` checks the production depth pass in actual
Minecraft using controlled render-only terrain boxes. Seven fixed-camera PNGs
verify no terrain colour, complete and partial occlusion of an owned block and
outline, no change with farther terrain, restoration, and preserved hands/HUD.
Real chat supplies the stone; normal controller placement/mining and save cleanup
are checked. It does not claim native scene-depth extraction. Evidence:
`runtime/evidence/gameplay-depth-20261106-143024-ca082235a246425b9920b905365d7ccc/verification.json`.

An automated native KCD2 session also observed the old buried slab hidden while
it remained in the ledger, with hands/HUD visible. It removed that test slab by
local chat command, placed/merged the corrected above-ground slab and mined it,
then saved normally with no remaining owned blocks. This verifies the captured
heightfield pass, not arbitrary native scenery depth. Evidence:
`runtime/evidence/gameplay-kcd-20261106-144335-b4b5531b272a4935a9b5bf42a72a9ba2/terrain-depth-observation.json`.

`./scripts/Test-GameplayWorldBlocks.ps1` launches isolated actual Minecraft twice.
Real ChatScreen commands supply items, then controller clicks place dirt, planks,
bricks and a sideways oak log. Fourteen captured PNGs verify model pixels, clear
surroundings, inventory with the blocks behind it, hidden hands, and restored
hands after closing inventory. Identical-camera captures check actual border
pixels on the targeted log, stale/obstructed/out-of-range suppression and return
after inventory. Projected edge bands exclude the crosshair, hand and hotbar.
The second launch checks exact saved states,
including `axis=x`, and mines all four blocks. Both normal saves and collision/
ownership cleanup pass. Evidence:
`runtime/evidence/gameplay-world-blocks-20261106-133430-88e40d3dc1904018b8fe47635874d13b/verification.json`.

Separate automated live KCD2 checks placed dirt on captured ground and bricks
on its top face, with actual server confirmation and visible models. The first
inventory open exposed a 380ms publication gap and correctly stopped the session.
The native WorldBlocks path now prepares the actual inventory before announcing
readiness; the 250ms freshness limit remains unchanged. A fresh session restored
both saved blocks, opened/closed inventory without losing the layer, then removed
each block with one aimed click. Its 104-second run published 1,830 frames with
a maximum publication gap of 77.98ms and saved/cleaned up normally. Observation:
`runtime/evidence/gameplay-kcd-20261106-131615-e75830f6a946424d8b4b232771114561/world-blocks-observation.json`.
These checks do not establish host depth occlusion or repeat walking/flight
acceptance with the new world layer.

The selection outline also passed an automated KCD2 visual/input check: brick
ground placement showed black edges, inventory closed back to the outlined
block, and an aimed click mined it with the HUD still present. The 121-second
session saved normally (2,284 outline frames; maximum publication gap 82.144ms).
Evidence:
`runtime/evidence/gameplay-kcd-20261106-133803-f26019fca51046919afbbf81a40eb7dc/outline-observation.json`.

After stopping the session with F8 and closing KCD2:

```powershell
& './scripts/Install-GameplayHud.ps1' -WorldBlocks -BundleDirectory $bundle -Restore
```

## Player rendering and perspective

WorldBlocks uses the installed Minecraft classic wide Steve skin for the owned
player's body, first-person arms and inventory preview. The real vanilla player
renderer supplies equipment and limb animation. Body geometry joins the same
world/depth layer as owned blocks; hands and UI keep their separate foreground
layer. No skin or model assets are shipped in this repository.

The automated check runs in a new isolated save:

```powershell
& './scripts/Test-GameplayPlayer.ps1'
```

It exercises vanilla front/back cameras, armor and a held sword obtained through
actual chat commands, third-person walking, inventory suppression and return to
first person. Captures include separate world pixels and float-depth coverage.
This fixture verifies actual Minecraft rendering independently of the native
integration check below.
The passing run contains nine stages/18 PNGs, matching 1.2915m client/server
walking, animated limbs and camera follow:
`runtime/evidence/gameplay-player-20261106-190337-1d5bd07bc530461584c97e10925786ab/verification.json`.

The earlier native camera-only check used the documented `CryAction.SetViewCamera` and
`CryAction.ResetToNormalCamera` pair behind the existing exact-tools guard.
Back 0.25m/300ms and front 2.5m/1000ms probes passed camera readback, unchanged
player feet and restoration. Their receipts are under
`runtime/evidence/perspective-probe-20261106-185859-488f32f8b87542a89f4f7334c3cc3e5d`
and `runtime/evidence/perspective-probe-20261106-185915-1383a49e9aca47fab5e38ab2d389201b`.

Native sessions start in first person and restore the guest's prior perspective
afterward. The implemented WorldBlocks input path uses **F5** to request first
person → back → front → first person while inventory/chat are closed. Minecraft
changes perspective only after receiving the native camera acknowledgement;
holding F5 does not repeat or change the selected hotbar slot.

The WorldBlocks pose includes `perspective_request` 0/1/2. Aim schema 3 carries
separate player-eye interaction and displaced render-camera data, admitted as one
sample. Block reach remains measured from the eye while Steve, blocks and their
depth use the actual camera. See the [snapshot contract](../protocol/HUD_STREAM.md#gameplay-pose-and-camera-snapshots).
Native mouse look uses the player's independent head direction, so the displaced
camera does not feed its own previous view back into aiming. KCD's head-position
getter freezes during the override; the bridge therefore preserves the local
eye offset observed before takeover, rotates it with live yaw and translates it
with the actual native feet. The acknowledged camera follows walking as well as
mouse look. Block interactions retain eye-based reach while the body, blocks,
outline and scene depth use that render view.

The 2.5m orbit clips against both physical KCD scenery and owned Minecraft
blocks. On the server thread, the bridge extracts vanilla camera collision
shapes from confirmed blocks, including partial shapes and fence gaps. Native
code sweeps against their boxes with 0.12m clearance and a further 0.03m surface
margin. The camera considers blocks within 16 m on each horizontal axis and
32 m vertically in Explore. For more than 64 nearby blocks, adjacent boxes
can merge only when their shared faces coincide exactly. This preserves gaps.
The bridge can examine up to 2,048 boxes and transmit up to 512. Endpoints
must be exactly representable in sixteenths, and each box axis must span at
most 2 m. The receiver installs complete snapshots in bounded chunks.
Every pose names its required geometry generation. Missing, incomplete or
superseded geometry collapses the orbit to the eye until the complete matching
set is installed; it never drops excess boxes to continue through a wall.
Selection additionally checks actual owned voxel shapes from the render camera
to the eye-ray hit. A nearer visible block rejects a hidden target; slab and
fence gaps remain usable. This visibility check does not extend reach and remains
separate from the camera collision sweep.

WorldBlocks uses KCD2's render-only `DrawSlot` binding to hide Henry's
character in slot 0 from the start of Play until cleanup. First-person hands
and both third-person views share this rule. Returning to first person
releases the camera while keeping the character hidden. The bridge repeats
the hide request on view changes, death, respawn and once per second to
handle engine refreshes. Native player physics and AI interactions stay active.

Play assumes an initially visible slot 0 and restores it on exit. There is
no getter for the slot draw flag. The bridge checks the bound player, slot
and API calls, but cannot preserve a hidden flag from another mod or verify
individual pixels from those calls. Separate equipment slots remain outside
this change. An incomplete release blocks a new movement session.

An automated live KCD2 back-view session passes visible Steve, native mouse yaw
and pitch, one block placement, two mined blocks and clean camera/body
restoration:
`runtime/evidence/gameplay-kcd-20261108-115405-eeaa84ce4ed44b948e9fb9b8b0bb3e65`.
The next native session observed front-view mouse look and inventory look
suppression. Its first-person return reached native camera acknowledgement but
exposed a delayed log-flush timeout; the host now flushes while waiting for that
receipt. Evidence:
`runtime/evidence/gameplay-kcd-20261108-120524-886c73ecc4424c8cab9a3bab93d87985`.

The repaired native session completed first person → back → front → first
person, with a fresh schema-3 acknowledgement of mode 0 and visible Minecraft
hand, hotbar and crosshair afterward. It stopped normally with no host or guest
failure and restored the native camera/body:
`runtime/evidence/gameplay-kcd-20261108-121206-2ea48f96077f4763a45f489df5863e51`.
It was manually stopped after those observations at 226.9 seconds. The launcher's
verification failed only the requested 240-second duration assertion; the full
duration smoke remains incomplete.
The subsequent combined walking/collision check passes in live KCD2:
`runtime/evidence/gameplay-kcd-20261108-124939-1ae7d0c08c614ae8b364b11f68b71051`.
Scripted guest key events drive vanilla Minecraft movement and the production
native pose follower through six strides in each third-person view: 4.01m
cumulative travel in back view and 3.91m in front, while remaining within 0.81m
of the start. Inventory keeps the player still, and first-person hand/HUD return,
save and camera/body cleanup pass. This verifies repeated integrated movement;
it does not claim physical Windows key routing or prolonged free roaming.

The same run passes independent native-camera clearance verification against
eight controlled magenta-concrete wall cells: 69 back and 66 front readbacks,
including clipped samples in both modes, with no penetration of the expanded
boxes. The source fixture was seeded through an isolated vanilla load datapack;
this camera test is not another placement-input acceptance. Partial-shape
geometry and malformed/chunked transport have focused automated coverage;
the live collision fixture currently uses full cubes.

With a fresh loaded KCD2 test world, installed WorldBlocks `$bundle` and isolated
`$instance`, the repeatable automated walking check is:

```powershell
& './scripts/Test-KcdThirdPersonWalking.ps1' -BundleDirectory $bundle -InstanceDirectory $instance
```

Keep KCD2 in front; no movement keys are needed. The wrapper checks all eight
image stages, repeated client/server/native displacement, inventory suppression
and normal cleanup. It also holds the back camera still for twelve seconds before
walking and records the interval for depth diagnostics. For the controlled eight-wall fixture, preserve that run's
native movement log and validate its saved geometry/readbacks with
`Test-KcdCameraCollisionEvidence.ps1 -EvidenceDirectory <saved-evidence-directory>`.
That verifier rejects changing geometry because a final snapshot alone cannot
prove earlier camera clearance. The receipts are `native-walking-verification.json`
and `camera-collision-verification.json` inside the run directory.

For foliage stability, copy the saved run's `native-hud.log` byte-for-byte to
`native-depth-addon.log` in that directory. The entire ReShade process log
includes pre-session records without a run ID and fails the identity check.
Then run
`Test-KcdFoliageDepthEvidence.ps1 -EvidenceDirectory <saved-evidence-directory>`.
It checks cumulative depth counters over intervals wholly inside the stationary
phase, requires at least four seconds and 120 frames, and fails on any missing
occlusion or readiness transition. Its immutable `foliage-depth-verification.json`
records failures as well as passes. This checks whole-frame depth stability;
it does not establish every foliage material's temporal appearance.

The WorldBlocks compositor projects captured world colour **and** depth into
the current native camera. Each source pixel has an independent quad. Nearest
depth wins overlaps and uncovered gaps remain transparent. HUD/hands are unchanged.
This profile requires a 1280×720 guest capture and current, unique native depth
provenance with GenericDepth `DepthCopyBeforeClears=0`. It reads that setting but
does not change it. If the current presentation lacks a valid camera or depth
source, only the HUD, hands and other screen overlays remain. Drawing the old
world image at its original screen coordinates made blocks follow the camera.

The original source camera must be within 250ms of capture. The image and native
proof each have their own 250ms limit at presentation. Translation stays bounded
to 4 m. The single-view format retains the 90° forward and up limits.

When Play has owned blocks, a little-endian 1 at byte 184 of the layered image
header identifies a surround frame. The original layout uses 1280×560 for
the usual 16:9 lens and five 256×160 tiles below it for right, left, back,
up and down. All share the same eye, block snapshot and light update.

Play now writes ASCII `MCP1` at 192 for adaptive surround frames. Bytes 196–245
hold five little-endian records of five unsigned 16-bit values each. The first
value selects the face (1–5 in the order above). Left, bottom, right and top
are face coordinates in 1/1024 units. Unused trailing records are zero.
Each tile covers a conservative rectangle containing projected block bounds.
Multiple tiles may cover disjoint parts of one face. Empty tiles donate
their space to the least detailed areas. With no tiles, the main view uses
all 1280×720 pixels. The receiver rejects inverted, overlapping, out-of-range
and noncontiguous records. Older frames without a marker keep their layout.
When an occupied face splits, the renderer trims each child to the padded
block bounds within its half. It tests block and terrain bounds against the
five planes of that tile. Objects crossing a plane stay eligible, including
tall models, blocks on tile seams and terrain near the eye.

KCD2 marks the display and depth rays separately. The Play add-on
reflects both `CV_ProjMatr` and `CV_ProjMatrUnjittered` from the same
camera buffer. It accepts the pair when the other fourteen entries match
and the sampling shift is within one native render texel on each axis.
The late colour overlay uses the display lens. The terrain depth lookup
applies the corresponding signed UV offset, including the inverted screen Y.
Missing or mismatched pairs retain the original raster lens. This preserves
off-centre cameras and requires no adjustment to either game's anti-aliasing.

The shader reconstructs each pixel using its lens and actual depth.
At a shared eye (within 0.25 mm), it traces the display screen ray
back into the atlas and uses point sampling without drawing any geometry.
For larger translations the worker bounds occupied pixels in each of two
row ranges. Empty world images draw only the HUD. If the two rectangles fit
in one quarter of the atlas, one compact pass processes them in the original
order. Larger bounds use a row batch or the full grid.

One geometry pass writes both components of an RG32F target with MAX
blending. Red keeps the original reciprocal depth for occlusion. Green
retains its upper 27 bits and stores the panel and even/odd source column
and row in the other five. For depths in one bin (under four parts per
million apart), the higher tag wins the colour tie. The final overlay
projects the visible point into that panel using the display lens,
finds the nearest matching texel centre and reads it without filtering.
This replaces redrawing all the geometry for colour. The target takes
the same space as the old R32F and RGBA8 pair.

The upload worker compares eight-row bands across all three planes and
trims each side in 64-pixel steps. A new band that would require a ninth
copy triggers a merge of the adjacent pair with the smallest extra area.
The staging offset remains aligned to 512 bytes and each row to 256.
Partial copies require an exact resident base sequence. A missed base or
dense change forces a full copy. To check large differences between real
frames, pass two or more MCV2 capture files to
`minecome_hud_stream_tests.exe --upload-replay`. It compares each
reconstructed texture byte for byte with the complete image.

Before scheduling geometry for a translated camera, KCD2 can discard the
secondary row range if every adaptive panel lies entirely outside the
target view. The check uses the display clip planes and the full
rectangle of every panel, from the guest near plane to infinity. It runs
on each presentation and never changes the stored bounds. A turn can use
the same resident pixels immediately. `offscreen_strips` counts omitted
row ranges. A remaining primary range can still use the compact path.

Only surround frames can cover a reverse turn with the previous frame. Extra views
cover block models, including their terrain depth test. Moving entities and
the outline use the main view. The separate 1280×720 foreground is unchanged.
Surfaces revealed by a change of position may still need a new frame.

Play writes ASCII `MCV1` or `MCV2` at image header offset 188 to request orientation
feedback. An active v6 input host can then return `MCV1` at 104, the original
presentation UTC in milliseconds at 108 and signed 16-bit normalized forward
and up triples at 116 and 122 in KCD coordinates. These fields are little-endian.
All zeroes mean no feedback. Only a verified presentation can supply these
axes, and only a newer sample at most 100ms old can affect the next world draw.
The presentation wakes the host worker to copy the latest sample under the
existing channel lock. After releasing the lock, the v6 writer signals
`Local\MineComeHudInputReady_<run>` for changed axes, input or state. The
reader waits on that auto-reset event for up to 3 ms while receiving camera
feedback. Each wake or timeout still requires a fresh read and all the
usual checks. Heartbeats alone do not signal the event.
If the event is unavailable the reader uses the original 1 ms poll with
an extra wake at draw time. Without orientation it polls at 5 ms.
The session's `input` report includes `input_ready_opened`,
`input_ready_wakes` and `input_ready_timeouts`. Reusing an image never
renews its acknowledgement or expiry time.
The render callback never waits for the worker. Position, lens, perspective,
hover, clicks and movement still use the original game-thread checks.

Play creates a `camera-layout.xml` in its new run directory. The KCD2
1.5.5 `CryAction.SaveXML` binding writes the confirmed camera sample to
`camera-reply.xml` using the [CryEngine XML definition format](https://www.cryengine.com/docs/static/engines/cryengine-3/categories/1638401/pages/1933313).
The worker checks the game log for errors first. It accepts one complete
reply for the outstanding run and sequence, and publishes aim and walking
direction together with the original request time. When the next request
is due, the worker combines it with an available pose. The worker
measures the normal 20 ms interval from dispatch. In shared memory
mode it can use time saved by late dispatches to pair an earlier
sample with a new step or turn. An unsupported path,
missing binding or failed write uses the game log instead. After a logged
reply the worker ignores any XML left over for that run.

On startup, the first XML reply can be ready on disk while the worker
is still reading it. If the acknowledgement expires, the worker can
discard that frame once and request a fresh sample. The original file
must have arrived within 250 ms and neither game may have reported a
move. The worker records the discarded frame in
`ViewTiming.DiscardedAttach`. It never publishes the old camera or
repeats a command. The usual deadlines apply throughout play.

A tools request can also finish in KCD2 while the worker is delayed.
For a timeout observed after 250 ms the only recoverable command is
an ordinary pose paired with its camera sample. The private reply must
match the exact run and both sequences, be unchanged during validation
and have arrived inside the 150 ms request budget. The worker discards
the view and requires a newer pose on its next poll, at most 100 ms old.
It stops on an absent pose, consecutive timeouts, a changed identity,
a mount, a transition or any extra action in the request. KCD2 still
enforces its own 400 ms movement lease. `ViewTiming.LastTimeout` records
the dispatch age, file time relative to dispatch and recovery sequence.

After a direct reply the movement worker keeps one loopback connection
for camera requests. Each command checks the executable path and creation
FILETIME on the same fresh process handle, then checks the listener before
closing the handle. The first read allows 4 KiB for the listener table.
Larger tables retain the bounded retries and 1 MiB limit. A lost response cannot trigger a transparent reconnect
and resend the command. Cleanup uses independent requests. Repeated
pose files only skip parsing if they exactly match the last validated
and dispatched pose in the same worker. Neither path extends a lease.

The same worker reads the guest's combat state. Minecraft checks it
every 20 ms. When the full idle payload is unchanged it republishes
after 100 ms. Changes and pending events keep the regular poll cadence.
Only identical idle files can reuse a parsed snapshot. The original
timestamp, 500 ms expiry, owner, sequence and acknowledgement checks
still apply on every read.

On the log path the bridge can publish an accepted walking direction while
the next standalone request is in flight. Both paths check freshness again
before the file rename. Each request needs its own acknowledgement. The
camera report separates request-to-aim, aim-to-movement and request-to-movement
times from the age of the presentation axes at the Minecraft draw.

For normal Play, Minecraft queues the world colour and depth into a reserved
pixel buffer before clearing the target for the HUD. The foreground goes
into the same buffer before one completion fence. This avoids an extra
full-size colour and depth copy. The timestamp comes from the world draw.

Play keeps the camera and rendered entity counts on each capture. Diagnostic
samples normally include up to 32 dropped items, 32 projectiles and 16 primed
TNT entities. If the combined frame metadata exceeds 16,384 characters, the
item and projectile examples shrink to at most 16 each and set their truncation
flags. This affects the diagnostic lists only. Oversized records that still
exceed the limit are rejected. When the character bound can be proved directly
from a frame's typed values, only observers requesting text need to serialize it.

Play first checks the readback fence after flushing the hidden window.
If the image is still pending and the vanilla limiter has at least 5 ms
left, Play uses 1 ms of that wait and polls again. When every outstanding
image is a direct mapped claim, the publisher handles the copy and the
threshold falls to 3 ms. Play allows up to three such checks. The outer
Minecraft 1.21.1 loop recomputes the remaining wait against its original
deadline. No busy wait or synchronous readback is added. This does not
change the frame cap or the recording fixtures' cadence.

If a mapped image is still pending when the next world draw begins,
Play checks its fence once before preparing the new view. This also
works when the vanilla limiter is disabled. An unfinished image keeps
the ordinary post-render check. The render thread never waits on a fence.

Connected WorldBlocks enables [raw layers](../protocol/HUD_STREAM.md)
only on matching 1280×720 surround frames. This removes the Java
alpha conversion and the second full-size scratch image on that path.
The native worker reverses rows and clamps colour during its existing
copy. Other frames use the original encoder. The optional frame-ready
event wakes the native worker after publication. The 5 ms polling
fallback and all timestamp and channel checks remain in force.

Play sets Minecraft to 60 FPS with VSync off and restores the prior
options on exit. A new movement press from rest can briefly shorten
the hidden client's frame waits. Within the first 6.25 ms the client
can check once after 1 ms and twice at about 2.8 ms intervals. It then
uses up to 120 FPS for the rest of the burst, limited to eight frames
or 64 ms, whichever comes first. Holding a key cannot extend it or
start another burst. Bursts are spaced at least 300 ms apart. One
fresh camera sample showing the step can also finish a wait early.

The client can advance one walking tick by up to 43.75 ms. It gives
that time back over at most 350 ms of game time before another
advance. The server stays at 20 ticks per second and KCD2 renders
independently. On OpenGL 4.4 or
`ARB_buffer_storage`, Play can read completed images through a persistent,
coherent mapping. Only a validated raw surround frame goes straight from
the mapped pixel buffer to the shared payload. The writer holds the existing
mutex, copies the three planes once and writes the header last. The render
thread polls the completion fence, skips slots the writer owns and retires
the mapping before deleting storage. A driver without this support keeps
the pooled readback path. Frames without the required camera metadata keep
their ordinary encoding.

In the camera report, `delivery.mapped_frames` counts directly published
images. Each saves one 11,059,200-byte heap copy. The byte total measures
copy volume. The movement host allows one outstanding camera request.
The long-run limit is 50 samples per second. Earlier late dispatches
can pay for a shorter interval down to 10 ms on a new step.

If D3D12 reports support for GPU upload heaps, Play offers the stream
worker two persistently mapped local buffers. These cost about 21.1 MiB
at 1280×720 for three planes. The worker stages validated rows before
publication and never calls the graphics API. The renderer claims only
an exact sequence and matching resident base. A new session discards
old offers. A submitted buffer remains protected by the staging fence
across session changes. If a mapping is unavailable or a delta has lost
its base, the render thread still has the ordinary upload ring and the
complete current image. Identical payloads still skip GPU copies.
The camera evidence report counts both copy paths under `gpu_staging`.

After the foliage verifier, run
`Test-KcdWorldReprojectionEvidence.ps1 -EvidenceDirectory <saved-evidence-directory>`.
Its immutable receipt requires nonzero native reprojection execution and reports
stationary and walking-sequence coverage separately. PASS does not itself claim
complete coverage, reduced physical-input latency, or perfect foliage appearance.

### Camera turn check

Use a fresh KCD2 tools process and a disposable world made with
`Prepare-NativeDepthFixture.ps1`. In PowerShell 7.3 or newer, run
`./scripts/Test-KcdGameplayCameraTurn.ps1 -InstanceDirectory <fixture-copy> -ExpectedGamePid <tools-pid>`.
It starts normal Play for 54 seconds and uses the official camera API for a
21-second yaw and pitch sweep. Keep controls released. The check resets the
camera in a finally block and waits for Play to save. The sweep is centred on a
southwest view. For a visible target, put the fixture wall about four metres
southwest of the saved eye at eye height.

For a walk without a desktop input lease, prepare a fresh 60-block copy
using `Prepare-NativeDepthFixture.ps1 -Courtyard` and a closed, empty owned
test world. Use a new destination named
`runtime/gameplay/turn-courtyard-scripted-<32 lowercase hex digits>`.
Pass that instance to the camera check with `-Replay Courtyard`,
`-ScriptedBundleDirectory <pinned Play bundle>` and `-RequireGpuDepth`.
This mode runs a 36-second session. It samples the KCD2 camera and player
during the turning walk, then replays four Minecraft frame buffers through
the shader. It never subscribes to desktop input. It cannot establish
physical input latency, actual foreground composition or screen FPS.
Recheck saved evidence with `Test-GameplayTurnWall.ps1` using
`-Courtyard -DuringSweep -ScriptedWorld -RequireGpuDepth`.

Add `-Replay Wall` for a three-wide, two-high magenta wall or `-Replay Pillars`
for three separated two-high columns. Build `minecome_world_reprojection_tests`
first. To prepare the column layout, run `Prepare-NativeDepthFixture.ps1`
with `-Pillars`, the closed Play instance as `-SourceInstance` and a new,
disposable `-DestinationInstance` under the project. The sweep uses only
that copy. It checks coverage before replaying the pre-turn image.
Pillar mode also copies three guest images during the pan, near both
extremes and during a faster crossing. Each adds about 11 MB of local
evidence. This extra copying is excluded from the standard wall benchmark.

The sweep reader copies one complete aim under the camera mutex without
consuming the guest's notification. In file mode it opens one version of
`gameplay-aim.json` at a time with
Windows delete sharing so the host can replace it while the test reads.
Only transient open conflicts get a bounded retry. A missing, invalid
or expired sample cannot be replaced with cached aim. Run
`./scripts/Test-GameplayMovementHost.ps1` to exercise concurrent replacement,
the direct camera channel and the log fallback without either game.

After one confirmed direct sample, the worker can prepare a pair of
camera messages while waiting for HTTP. The pair remains private in
memory or in two exclusively held temporary files. A file notification
from KCD2 is only a hint.
The worker still requires a successful response, drains the log for
rejections, checks the session and sequence and uses the original dispatch
timestamp. It checks freshness again before committing the pair or
renaming each file. A failed preparation discards the private data.
A missed notification or incomplete XML uses the normal read path.
The count of prepared replies is a subset of direct replies.

Replay the saved run with
`./scripts/Test-GameplayCameraTurnEvidence.ps1 -EvidenceDirectory <saved-directory>`.
Add `-RequireContinuousTurns` to apply the live test's coverage check. This
requires a tagged sweep and no world omissions in the interval bracketing
both sharp turns or the interior pan. Startup is outside those intervals.
The default replay still reports older captures without these counters.
`sweep_first_observation_age_ms` counts each confirmed direction once.
`sweep_poll_age_ms` measures how old the available sample is at every poll,
including repeated reads. `tail_request_interval_ms` measures the gaps
between consecutive camera requests at the end of Play.

New recordings include `camera_run` for all requests and `camera_walk`
for requests issued within the scripted walk. Each reports median,
95th percentile, maximum and counts for HTTP, aim and view publication
and gaps between updates. The walk uses a rolling buffer of 4,096 requests
and requires both ends of the walk to be present. Older recordings omit
these measurements. The live camera worker still checks all eight recent
log directories for late changes, including previously empty directories.
It now lists them directly through .NET to avoid periodic pauses.

The replay checks that the acknowledged direction changed, verifies normal
cleanup and reports the average native submission rate between periodic counters. The last
depth record covers only frames up to that record. Orientation timing compares
the request age and the selected direction's age on the same Minecraft draws.
It does not measure physical mouse latency.

On an instrumented build, `early_readbacks` reports how many frames
finished at the flush and during the existing wait. The `delivery` values
measure the age of the Minecraft capture at native upload submission or
acceptance of identical data, in whole milliseconds. The last bucket
includes all values of 251 ms or more. This excludes display scanout.

The launcher also records a pre-turn image in the ignored evidence folder.
For a three-wide, two-high magenta concrete fixture facing along Z, run
`./scripts/Test-GameplayTurnWall.ps1 -EvidenceDirectory <saved-directory>`
after building `minecome_world_reprojection_tests`. It checks the save, session
and frame identities, then replays the frozen frame against an independent
ray-box silhouette on a clear background. The compiled shader must reproduce
the wall from more than 90° away with at least 98% intersection over union
for adaptive frames (94% for the original layout). The separate CTest
`hud_world_reprojection_gpu` covers all six views, seams, single-pixel stripes,
native foreground occlusion and pixel agreement between compact and full draws.
For a saved column run, add `-Pillars` to `Test-GameplayTurnWall.ps1`. It
checks each column separately against its projected position as new faces
enter view. Add `-DuringSweep` for a pillar run containing the additional
images. This checks frame ordering, time windows and a change in the
guest's actual viewing direction. The comparison uses a clear background.
They cannot measure perceived blur during physical mouse movement.

For the combined first-person walking and turn test, use a grounded
MineCome test save with an empty block ledger and a resume point within
0.6 m of the captured centre on each horizontal axis. Use
`Prepare-NativeDepthFixture.ps1 -Courtyard` with the source and a new
destination. The preset uses 60 positions to build an
L-shaped checkerboard, including a brick row. The free-form fixture
limit remains 16. Always give the camera test the disposable **copy**.

Run `Test-KcdGameplayCameraTurn.ps1` with `-Replay Courtyard`, the copy
and the expected tools PID. It waits for the compositor's input lease for that run before
starting the 19.5-second movement sequence. The camera follows the measured KCD2 feet and the guest
sends ordinary movement key events during the sweep.
The comparison requires matching press counts, held ticks, grounded
motion, server displacement, simultaneous camera translation and
rotation, and no terrain boundary pauses. It never sends physical
keyboard or mouse input.

The replay requires at least five non-overlapping 100–150 ms windows
with at least 3 cm of horizontal travel and 150 degrees/s of rotation.
It uses pose timestamps and a conservative estimate from the two saved
direction components. It excludes the initial half-second and stops
at the end of the scripted walk.

After both games close, replay the saved files with
`./scripts/Test-GameplayTurnWall.ps1 -Courtyard -DuringSweep -EvidenceDirectory <saved-directory>`.
This checks the ledger and the walk, then evaluates the actual shader
at three look directions for each of four Minecraft captures. It tests
both the original eye and an additional 10 cm translation. Each reduced
draw that fits must exactly match full geometry. The ray-box reference
scores silhouette overlap, centre error and checker detail. It excludes
the brick row from black/white classification. Each translated view is
also drawn against synthetic stems and leaves with one-pixel openings.
At 35 cm every covered wall pixel must vanish. At 1.5 m some walls
cross the mask. Every pixel must match the result predicted by the
rendered depth with the shader's 3 cm host-depth bias. The replay
separately reports disagreements with independent ray-box geometry
at those crossings and the largest depth difference for visible walls.
Pixels in the openings must match the clear background pass exactly.
This does not measure live foliage coverage or physical display blur.

For a paired shader comparison, keep a copy of the previous two-pass
shader outside the checkout's tracked files. Run
`minecome_world_reprojection_tests.exe <current.fx> --hardware-compare <previous.fx> <turn-frame.bin>`.
This uses a hardware D3D11 device with a 2560×1440 output, a translated
eye and the same recorded 1280×720 input on both paths. It reports
pixel differences, requires identical coverage and bit-exact depth,
and times 21 alternating
pairs after four warmups. The pre-walk frame also uses translation and
looks back at the walls. For the six-view software comparison, append
the previous shader path after the three coordinates in the executable's
`--courtyard` invocation. Use `--clock-timing` to compare the clocks
used for the native sample and the presentation freshness check.

Add `-MeasureBaseline` to `Test-KcdGameplayCameraTurn.ps1 -Replay Courtyard`
to run a paired comparison automatically. Leave KCD2 in front for both
parts. The active sweep records KCD2 frame IDs and engine time at
3, 8, 13 and 18 seconds in `courtyard-pan.json`. After Minecraft exits
and the shader replay passes, the same tools process repeats the pan
with Play inactive. The result in `inactive-pan.json` includes
`active_engine.fps`, `inactive_pan_fps` and `extra_ms_per_frame`.

To run the second part separately after the guest has saved and exited, use
`./scripts/Measure-KcdCourtyardBaseline.ps1 -EvidenceDirectory <saved-directory> -ExpectedGamePid <pid>`.
It follows the recorded eye path for the same 21-second pan and reports
three five-second intervals of KCD2 engine frames. The installed add-on
remains loaded. Older recordings only provide compositor submissions
for the active pan in `live_pan_fps`. The engine comparison fields stay
empty for those recordings. The measured difference includes the guest,
bridge and rendering work.

Add `-MeasureWorkload` to a courtyard run with `-MeasureBaseline` for
process CPU and Windows GPU Engine counters over the same 3–18 second
interval. This requires the Windows performance counter category named
`GPU Engine` with `Utilization Percentage` timers. The live results are
in `courtyard-pan.json` under `workload`, and the second pass is in
`inactive-pan.json` under `inactive_workload`. The bridge includes the
PowerShell camera test. CPU cores count concurrent processor time across
threads. GPU time includes the process's 3D engines. A GPU percentage
does not include work in other queues or processes. Use the engine FPS
markers for elapsed frame time because these counters overlap.

The disposable courtyard can also change the Minecraft limit inside
one running pair of games. With the same copied instance and fresh test
process as above, pass `-Replay Courtyard -MeasureBaseline -MeasureWorkload
-MinecraftFpsSweep 60,0,90,70,60,0` to `Test-KcdGameplayCameraTurn.ps1`.
Omit `-MeasureComposition` for this comparison. Keep KCD2 in front.
The last value applies to walking. Earlier values select identical
20-second standing pans. Choose one to nine values from 60, 70, 80, 90,
100, 120 and 0. Zero selects Minecraft 1.21.1's unlimited option (260).
The timed session lasts 54 seconds plus 20 for each standing pan.
The fixture checks the window limit and VSync on the client thread.
Normal Play keeps its own 60 FPS limit and restores the prior options
on exit.

Run `./scripts/Test-GameplayFpsSweep.ps1` to check the calculation and
rejection of malformed data without either game. Replay a real run with
`./scripts/Measure-GameplayFpsSweep.ps1 -EvidenceDirectory <saved-directory>`.
Every phase measures seconds 3 to 18. `render_fps` counts hidden-window
render completions independently of GPU buffer availability. The writer
counts `published_fps`, checked against shared-header sequence numbers.
`upload_fps` uses the native counter intervals strictly inside that
window. KCD2 can reuse a frame, skip an intervening publication or
present a new view of the same pixels.

On JVMs with thread CPU counters enabled, the courtyard report also
shows the integrated server's simulation and view distances, ticks per
second, CPU milliseconds per tick and render thread CPU milliseconds
per frame. Each interval uses the difference between two readings on
the same threads. These figures exclude work delegated to other
threads and time spent waiting. Older recordings still work. CPU
deltas require matching simulation and view distances.

In WorldBlocks mode, `gameplay-blocks.json` records the initial state,
changes of ownership revision and the final state. Use the server
observations in `gameplay-session.json` to check continued updates on
an unchanged build. The legacy file relay still receives a heartbeat.

To compare saved sweeps, add `-CompareWith <earlier-directory>` to
`Measure-GameplayFpsSweep.ps1`. Both runs must use the same world and
ordered limits, include an ordinary inactive baseline and pass continuous
turn verification. Deltas are current minus earlier. The walk's
`extra_ms_per_frame` is the difference in KCD2 frame time between
the active and inactive pans in that session. Lower values are better.
Compare the raw FPS and the cost together, since other work on the PC
can affect both measurements.

`draw_p50_ms` and `draw_p95_ms` measure the age of the direction selected
for the Minecraft draw. `orientation_publish_p50_ms` and its p95 follow
that same direction on each published frame until shared memory is ready.
They exclude native composition, display scanout and the time before KCD2
sampled the view. Overall camera report percentiles mix limits in a sweep.
Use the per-phase report for comparisons.

With the normal raw Play layout, compatible drivers copy depth into the
mapped pixel buffer using a compute shader. The original depth read is
available on unsupported hardware and when other bindings are in use.
The final GPU fence still covers the entire frame. A verified camera
with no owned blocks now sends the same raw images with zero side panels.
The primary view uses all 720 rows in that case.

The optional Gradle task `hudDepthTransferTest` compares the GPU output
to a conventional depth read on a real OpenGL context. Run it separately
from a live session. To check a saved courtyard run, pass
`-RequireGpuDepth` to `Test-GameplayCameraTurnEvidence.ps1` alongside
`-RequireContinuousTurns`. This requires every direct depth transfer to
use the GPU. Omit the flag for historical or fallback runs.

On a current v6 installation, add `-RequireInputWake` to verify that the
reader opened the camera notification event, woke at least once and
closed its handles. The same option works on `Test-KcdGameplayCameraTurn.ps1`.
Check `side_blocks` for counts of side-panel model submissions made and
avoided across the full session. This compares the old tall bounds with
the tighter bounds for verified cubes. One block can appear in several
panels. The result excludes the primary view and cannot predict FPS.

For a fresh development world, use `-WaitForNativeHud` on
`Test-KcdGameplayCameraTurn.ps1`. The first pose can arrive while
loading still hides the game's HUD. This optional check waits for two
consecutive observations of Stats and both quick-access squares before
the test starts. It only reads visibility and times out after a minute.
Omit it if you have hidden these elements yourself. A later change by
the game still ends the test and preserves the new visibility.

For a closer comparison add `-MeasureComposition` to `-Replay Courtyard
-MeasureBaseline -MeasureWorkload`. This adds a stationary camera sweep
before the HUD attaches and repeats it after both sides confirm input.
Minecraft and the movement bridge run during both sweeps. The second
also includes input, presentation feedback and drawing. The guest rate
comes from two stream headers, without reading desktop pixels. The tool
compares origins, ordered stream sequences and times, then verifies both
sets of engine frame markers against the KCD2 log. Keep `guest-pan.json`
and `composed-pan.json` alongside the ordinary walking and inactive pans.
Use a separate normal run for whole-session direction age because the
pre-attachment interval has no presentation feedback.

For a separate comparison, run `Measure-KcdCourtyardBaseline.ps1` again
in the same tools process with `-EvidenceDirectory`, `-ExpectedGamePid`,
`-MeasureWorkload` and `-ReadOnlyCameraLoad`. Save its output separately
from `inactive-pan.json`. This repeats the inactive camera path with a
second loopback connection reading position, direction, up and FOV about
40 times per second. The report counts completed HTTP requests. It does
not attest to a sampled camera, execute the movement bridge, publish XML
or start Minecraft. The normal baseline omits this traffic.

For diagnostics, launch only the test process with `MINECOME_DEPTH_PROFILE=1`.
Its ReShade log includes sampled mutex waits and hold times, descriptor-copy
sizes and frame timings. Profiling is off by default. After a complete
camera test run `./scripts/Measure-GameplayFrameTiming.ps1 -EvidenceDirectory <run>`.
It first checks continuous turn coverage, then computes means between
periodic reports fully inside the pan.

The `callbacks` table includes command-list draws, bindings and buffer
updates that bypass the device-wide lock. Each worker samples one in
256 calls per category. The estimate multiplies mean wait plus hold time
by calls per presentation. It includes clock reads and excludes unlock.
It sums time across threads and can overlap other categories.

Each fifth copy or composition is sampled. CPU times cover selecting and
staging a buffer on the render thread, recording the copy, signalling the
fence, setting up the view and recording effects. Work performed earlier
on the worker is outside these CPU intervals. GPU timestamps bracket
the copy and the enabled ReShade techniques on the immediate command list.
The latter are grouped by rotation, translation or empty view. The eight
pairs of timestamps are read several samples later, so a few samples at
the boundaries can belong to an adjacent interval. Unavailable results
are counted separately. CPU and GPU work overlaps. Use the paired engine
counter to measure total frame time. Physical mouse latency needs a
separate measurement.

Input, pose, camera admission and cleanup also have automated contract/lifecycle
coverage. F5 applies only to WorldBlocks; legacy `-Hands` and flat-stream profiles
keep their first-person behavior.

## Minecraft hands and held items

`-Hands` includes `-Flight` (and therefore chat, walking and blocks). It reuses
the same native Chat/Flight bundle and adds the real Minecraft first-person hand
pass to the transparent HUD stream. It also combines with `-Explore`.

With KCD2 closed, prepare/install a fresh bundle and load a fresh test world:

```powershell
$bundle = Join-Path (Get-Location) ('runtime/hud-gameplay-hands-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
& './scripts/Prepare-GameplayHud.ps1' -Hands -BundleDirectory $bundle
& './scripts/Install-GameplayHud.ps1' -Hands -BundleDirectory $bundle
& './scripts/Start-Kcd2ToolsTest.ps1'
```

Once the world has loaded:

```powershell
& './scripts/Start-GameplaySession.ps1' -Hands -Explore -BundleDirectory $bundle
```

Hotbar selection changes the actual vanilla held model. An empty slot shows the
saved player's Minecraft arm/skin. Inventory and chat hide the hand pass; it
returns after closing them. The vanilla renderer supplies models, equip/swing
animation, projection and lighting. This does not force a Steve skin, render a
third-person character or add NPC combat. `-Hands` alone keeps stone-only building;
use `-WorldBlocks` above for the additional palette.

Hands share the existing 20 FPS HUD capture and aspect-fit scaling. They are a
first-person overlay without host-world depth occlusion. Opaque skin, stone and
an unenchanted sword have pixel checks; translucent/glint/special item renderers
need further coverage. Ordinary Minecraft world rendering remains suppressed;
`-WorldBlocks` adds a separate pass for owned blocks.

`./scripts/Test-GameplayHands.ps1` runs one isolated actual-Minecraft session. It
captures seven PNGs covering empty hand, stone, sword, swing, inventory, restored
sword and return to empty hand; checks actual hand-pass visibility, transparency
and changed pixels; then verifies normal save and collision/ledger cleanup.
It uses vanilla chat/hotbar/UI actions and a scripted vanilla swing. It does not
claim native attack or NPC combat acceptance.

After stopping and closing KCD2:

```powershell
& './scripts/Install-GameplayHud.ps1' -Hands -BundleDirectory $bundle -Restore
```

## Creative flight

`-Flight` includes chat, walking and blocks and uses the chat native bundle.
It can combine with `-Explore` for on-demand captured terrain. Prepare and install
the rebuilt bundle with KCD2 closed, then start a fresh development world:

```powershell
$bundle = Join-Path (Get-Location) ('runtime/hud-gameplay-flight-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
& './scripts/Prepare-GameplayHud.ps1' -Flight -BundleDirectory $bundle
& './scripts/Install-GameplayHud.ps1' -Flight -BundleDirectory $bundle
& './scripts/Start-Kcd2ToolsTest.ps1'
```

Once the world has loaded:

```powershell
& './scripts/Start-GameplaySession.ps1' -Flight -Explore -BundleDirectory $bundle
```

Use `/gamemode creative`, then double-tap **Space** to toggle vanilla flying.
**Space** rises, **Shift** descends, **WASD** moves, and **Ctrl** enables sprint
flight. Inventory and chat release controls and stop aerial drift. **F8** stops
and saves; a valid airborne checkpoint reopens with the saved vanilla Creative
flight abilities. Reopening that airborne save requires `-Flight`.
Stopping after flight is disabled also records the falling position and accumulated
fall distance. On reopening, vanilla physics completes that fall before controls
attach. Minecraft's normal login damage protection still applies; the bridge does
not force damage during that protection period.

Flight uses Minecraft's abilities, input and collision, with the host following
the authoritative position. Coverage remains the captured ground heightfield
and owned Minecraft stone; native buildings, branches and other unsampled
obstacles are not complete collision. Play and Explore allow feet up to
Minecraft Y316. The standalone single-patch profile retains its 18 m limit.
Flight stops at unknown terrain. Use Minecraft's default flight speed.
Elytra uses the glide path below.

After stopping and closing KCD2:

```powershell
& './scripts/Install-GameplayHud.ps1' -Flight -BundleDirectory $bundle -Restore
```

`./scripts/Test-GameplayFlight.ps1` runs actual Minecraft twice, using ordinary
jump/modifier input and real chat commands to exercise flight and airborne reload.
It does not force flight abilities or substitute scripted position changes.
Verification results and remaining live limits are recorded in `PROGRESS.md`.
The focused `./scripts/Test-GameplayFlight.ps1 -FixturePhase flight-fall` regression
switches from Creative flight to Survival, saves during the fall, then reopens
and checks restored fall distance, natural landing and vanilla login protection.

## Elytra flight

Normal Play includes Elytra. The older HUD-only Flight profile holds gliding
because its camera cannot follow a glide. Equip Elytra in the chest slot,
enter Survival, jump from a ledge and press **Space** again while airborne.
Steer with the mouse. Right-click a firework rocket in either usable hand to
boost. A successful use triggers Minecraft's hand swing and equip animation.
Minecraft controls consumption, acceleration, durability, landing and damage.
Rockets with explosion components retain vanilla self-damage. See
[crossbow rockets](#crossbow-rockets) for using fireworks as ammunition.

Inventory, chat or lost input/view authority hold a glide in place. Closing the
screen or restoring authority resumes it. This bridge-specific hold prevents
continued travel without usable controls. The saved glide has its own checkpoint
and vanilla `FallFlying` state. During an aerial reopen, the local player
waits from the initial world join through the server position reset. This
prevents the saved velocity from carrying the player into the ground during
the loading screen. Equipment and flight state still have to agree with the
saved pose. The bridge resets velocity and preserves the distinction between
Creative flight, a glide and a fall.

The camera follows Minecraft's 0.4 m gliding eye. On landing, KCD2 normally
resumes its own first-person head movement. On steep ground, its head can
stay low even after Minecraft stands up. When the unmodified KCD2 camera
and head agree at rest and stay more than 20 cm below the standing eye,
the bridge uses Minecraft's 1.62 m height for camera, aim and combat.
Gliding checks each vanilla movement step against captured coverage
before collision runs. Known terrain and
owned Minecraft blocks retain vanilla swept collision. Unsampled native walls,
branches and roofs remain a collision limitation. Play and Explore use the
same Y316 ceiling as Creative flight. Single-patch profiles retain the 18 m
limit over the anchor. The glide step limit is 4 m per tick (80 m/s).

A bow or thrown trident can travel farther than 4 m in one tick while
gliding. The bridge measures the motion that Minecraft adds to the weapon,
checks the original aim independently, then sweeps the whole flight segment.
A bad segment retires that projectile while the session keeps running.
Crossbows use a different launch method and retain their usual range checks.

Automatic checks:

```powershell
& './scripts/Test-GameplayElytra.ps1'
& './scripts/Test-GameplayElytra.ps1' -Persistence
```

The first uses real commands/input to equip, glide, steer, boost, hold inventory,
land and walk. It also checks rejected grounded rocket use and jumping without
an Elytra. The second saves while gliding and reopens the same isolated world.
Neither substitutes position, ability, inventory or glide-flag writes.

For a connected check in a fresh, level-facing KCD2 development test world,
keep the game open and use a new guest directory. This moves the test player
through the official game API with no desktop input. It checks crouch release,
gliding, inventory hold, vanilla rocket use after resuming and camera cleanup.

```powershell
$guest = Join-Path $PWD ('runtime/gameplay/flight-check-' + [guid]::NewGuid().ToString('N'))
& ./scripts/Test-KcdElytra.ps1 -ScriptedWorld -BundleDirectory $bundle -InstanceDirectory $guest
```

For [the offhand check with the native HUD and sound](PROGRESS.md#offhand-flight-with-sound),
start a fresh KCD2 development process. Keep it in the foreground with
the camera level and controls released. This check enables gameplay
effects and follows an offhand rocket next to a main-hand sword. It uses
the regular first-person renderer and measures the rocket's position
in the HUD readback before, during and after the boost.

```powershell
$guest = Join-Path $PWD ('runtime/gameplay/rocket-check-' + [guid]::NewGuid().ToString('N'))
& ./scripts/Test-KcdElytra.ps1 -OffhandElytra -BundleDirectory $bundle -InstanceDirectory $guest
```

To keep gliding past the boost and land, start another fresh development
world. Use the same level camera with no physical input. This route also
turns on Play's native scenery sampling. It cycles the view with F5,
checks the rendered player in flight, waits for ground contact, verifies
the first-person camera and takes a short step before saving. A steep
rise can cause Minecraft impact damage. The report includes its source.

```powershell
$guest = Join-Path $PWD ('runtime/gameplay/landing-' + [guid]::NewGuid().ToString('N'))
& ./scripts/Test-KcdElytra.ps1 -LandAfterBoost -BundleDirectory $bundle -InstanceDirectory $guest
```

For a boosted Survival bow shot, start another disposable world and run

```powershell
$guest = Join-Path $PWD ('runtime/gameplay/glide-shot-' + [guid]::NewGuid().ToString('N'))
& ./scripts/Test-KcdElytra.ps1 -GlideBow -MeasureStride -BundleDirectory $bundle -InstanceDirectory $guest
```

The check equips the Elytra, holds flight during inventory, boosts with
an offhand rocket, draws a bow and releases it at speed. It requires one
consumed arrow, a native sweep longer than 4 m, a rendered flight and
a scenery hit, then a landing and a walk. The launch report measures
each interval from the scripted release. `first_draw_ms` ends at the
first moving sample in Minecraft's world layer. KCD2 still has to
compose that frame.

`-MeasureStride` records independent native player and camera positions in
`native-frames.json`. The first-person speed measurement ends before F5
moves the camera behind the player.

Omitting these switches keeps the unboosted HUD comparison. Use
`-VerifyEvidenceDirectory` on a previously saved evidence folder to
check a receipt without starting either game.

## Automatic sustained movement check

```powershell
& './scripts/Test-GameplayMovement.ps1'
```

Add `-WorldBlocks` for a second profile that includes eight seconds of
continuous walking and automatic reversals after the late step. It checks
the accepted server positions against the ordinary end-of-tick samples,
reports their average time difference and verifies camera collision on
both launches. This measures when the server can send the step. Use the
[connected route](#check-automatic-play-and-movement-timing) to include KCD2.

Use `-Slope` to include the world-block checks on a ground patch that rises
6.25 cm per metre. The client walks uphill and downhill, reverses direction
and taps opposite keys between two ticks. The test checks each early change
in elevation against the server tick. Use `-MeasureStarts` separately on flat
ground so the two timings stay comparable.

The walking and reopen phases passed using one separate owned test instance and
the same explicit flat terrain fixture. The script launches actual Minecraft twice.
The first launch scripts early movement, inventory
suppression, resumed movement and another step after 21 seconds, then saves after
at least 35 seconds. The second launch checks the saved world/player identity,
game mode, abilities and location before walking again. It also checks both
collision threads, air-only imported cells, normal cleanup, and the bounded latest
server-pose file. This is standalone scripted input; even a passing result does
not establish physical KCD2 input or visible combined walking/HUD acceptance.

Combined evidence:
`runtime/evidence/gameplay-20261105-175426-6f1e55fbef314baabc1bb94deeec5011/walking-resume-verification.json`.
The 35-second phase produced 636 HUD frames; the saved location reopened exactly and
the player walked again. A decimal/float comparison bug in the fixture initially
rejected resume; only that shorter phase was repeated after fixing the validator.

The connected movement profile separately passed a 40-second native smoke with
live captured terrain, 601 poses, 401 camera samples and 734 HUD uploads/zero drops:
`runtime/evidence/gameplay-kcd-20261105-175248-793be9188b3642d9b4b8f793e4221e6e/verification.json`.
Its hotbar was visible in KCD and cleanup passed. No native input events were
recorded, so this does not prove physical walking in the new sustained profile.
The previous renderer installation was restored after the check.

## Crafting

The WorldBlocks gameplay profile uses Minecraft's actual recipes and crafting
handlers. Press **E** for Survival's 2×2 inventory grid. Craft a table from four
planks, select it and right-click captured ground to place it. Aim at the placed
table and right-click to open its 3×3 grid inside KCD2. Use the normal inventory
mouse controls to arrange ingredients and take the result; **E** or **Escape**
closes the screen and returns unused ingredients through the vanilla server.

Right-click uses a table before attempting placement or eating. Sneak with an
item held to place against it instead, following Minecraft's ordinary rule.
Ownership, reach and obstruction checks still apply. Movement, camera look and
world mouse actions pause while the crafting screen owns input. The placed table
and crafted inventory are saved in the existing persistent world.

Minecraft handles the crafting recipes, ingredient consumption and results.

Automated checks use isolated worlds and real GUI clicks:

```powershell
& './scripts/Test-GameplayCrafting.ps1'
```

The check crafts logs into planks, a table, sticks and a wooden pickaxe, verifies
unused ingredients return when the table closes, and reopens the same save.
`Test-KcdCrafting.ps1` performs the corresponding connected check with scripted
guest inputs in a fresh supported tools world. It also accepts
`-VerifyEvidenceDirectory` to inspect saved receipts without rerunning a game.

## Enchanting

1. Place an enchanting table on captured ground. Right-click it to open
   Minecraft's enchanting screen. The table uses its own animated book.
2. In Survival, put an eligible item in the first slot and lapis lazuli in the
   second. Hover over an offer to see its clue, level requirement and cost.
3. Click an affordable offer, then take the enchanted item. **E** or **Escape**
   closes the screen and returns unused ingredients according to Minecraft's
   inventory rules. Movement and camera look pause while the screen is open.

For full power, use 15 ordinary bookshelves with one block of air between
them and the table, at table height or one block higher. A level-30 offer
requires 30 levels and spends three levels and three lapis. Minecraft checks
the shelf positions, obstruction, offer seed, item and available resources.

`Test-GameplayEnchanting.ps1` builds a two-tier arrangement in an isolated
world, tests the missing-lapis and level-29 cases, cancels and reopens the
screen, takes a level-30 offer and verifies the item and costs after restart.
`Test-KcdEnchanting.ps1 -BundleDirectory $bundle` uses a fresh instance and
an already loaded supported KCD2 test world. It tests a table without shelves
on the captured terrain. Both checks use scripted guest clicks and support
`-VerifyEvidenceDirectory` for saved runs.

## Anvils

1. Select an anvil, chipped anvil or damaged anvil. Right-click captured
   ground or a solid block to place it. Right-click the anvil to open it.
2. Put the item you want to keep in the left slot. Put a repair material
   (for example, a diamond for a diamond pickaxe), a second matching item
   or a compatible enchanted book in the middle. Two enchanted books can
   also be combined. Check the result and its level cost on the right.
3. To rename an item, click its name after adding it to the left slot.
   The current name is selected. Type a replacement and press **Enter** to
   return to the slots, or **Escape** to undo the edit. The normal **E** and
   number keys type text while the hint is visible. A rename can also be
   the only operation, with the middle slot empty.
4. Take the result to complete the work. In Survival the server spends
   levels, consumes the required inputs and rolls for wear. Close with **E**
   or **Escape** to return unused inputs. If your inventory is full, check
   the ground for items dropped by Minecraft.

Minecraft calculates the result, including prior work penalties and the
extra durability for combining two tools. An incompatible pair such as
Fortune and Silk Touch alone gives no result. A Survival cost of 40 levels
or more is too expensive. Movement and camera look pause in the screen.
If the last use breaks the anvil, Minecraft closes the screen. Release
the mouse before starting another action.

Captured terrain supports anvils even though it consists of collision
shapes. The base snaps to the nearest Minecraft block height, so on
slopes there can be a gap or overlap of up to half a block. Removing
a supporting block starts a Minecraft falling entity.
The bridge tracks that entity and admits its landing only on available
cells within the captured build area. Vanilla handles wear, breakage,
blocked landings and item drops. Save and reopen normally to keep the
equipment, enchantments, levels and the anvil's condition and facing.

Run `scripts/Test-GameplayAnvil.ps1` for six isolated Minecraft launches.
They check Survival repair and renaming, cancellation, low levels, excessive
cost, tools, books, conflicting enchantments, reloading a falling anvil
and the final armor repair that breaks a damaged anvil. The last test
fills the inventory before canceling and checks both dropped inputs on
the server and client, including their counts and original damage. The wear check
uses Minecraft's normal chance of breakage, with a limit of 96 uses.
`scripts/Test-KcdAnvil.ps1 -BundleDirectory $bundle`
uses a fresh Minecraft instance and a loaded, supported KCD2 tools world.
It exercises repair, renaming and book application with scripted Minecraft
input while the native compositor runs. Both scripts accept
`-VerifyEvidenceDirectory` to check a saved run.

For a separate check of the keyboard bridge, add `-AnvilKeyboardCheck` to
`Test-KcdAnvil.ps1`. When **Key check** appears above the name, press **E**,
**Backspace**, **2**, **Backspace**, **Enter**, waiting for each prompt.
The check requires the KCD2 input reader to deliver those edits to the real
text field. The other clicks and the starting name are scripted. The ordinary
Play launcher never runs this sequence.

## Smithing tables

1. Place a smithing table, then right-click to open **Upgrade Gear**. In a
   world with commands you can get one with `/give @s smithing_table`.
2. For a netherite upgrade, put a netherite upgrade template on the left,
   diamond equipment in the middle and a netherite ingot on the right.
   For a trim, use a trim template, a compatible piece of armour and a
   trim material. A Sentry template and a gold ingot give a gold pattern.
3. Check the preview before taking the result. Taking it consumes the
   template and material. Reapplying the same trim and colour gives no
   output. Close with **E** or **Escape** to return unspent inputs.
   The table itself has no storage.

Run `& ./scripts/Test-GameplaySmithing.ps1` for a disposable Survival world
and a second launch without setup commands. The check uses real clicks on
Minecraft's screen from a scripted guest. It compares slot contents and
equipment components on the client and integrated server, checks the changed
colour on the armour stand and verifies the table and inventory after reload.
Use `-BundleDirectory $bundle` with a fresh, loaded KCD2 tools world for
the connected version. That version holds the upgrade preview for native
composition checks and uses a separate disposable instance. Neither test
requires the regular Play save.

## Stonecutting

Place a stonecutter on the ground or against a block and right-click it.
Put stone in the input slot, choose a recipe and take the result. You
can change recipes without removing the input. Each craft costs one
stone. For example, one selection offers two slabs and another offers
one stair. Closing the menu before taking a result returns the input.
The vanilla menu handles scrolling and recipe selection.

Run `scripts/Test-GameplayStonecutting.ps1` for a disposable Survival test.

## Grindstones

1. Right-click captured ground with a grindstone to set it upright.
   Click a Minecraft block's side to wall-mount it, or its underside
   to hang it from the ceiling. You can get one with
   `/give @s minecraft:grindstone` in a world that allows commands.
2. Right-click the grindstone to open **Repair & Disenchant**. Put one
   enchanted item or book in either input. To repair equipment, put
   two items of the same type and material in the two inputs.
3. Check the output before taking it. The grindstone strips ordinary
   enchantments and keeps curses. Use an [anvil](#anvils) to combine
   compatible enchantments. Closing with **E** or **Escape** before
   taking the output returns the ingredients without awarding XP.
4. Take the result and collect any XP orbs. The Minecraft server decides
   how much XP to release for removed enchantments. The renderer shows
   up to 128 tracked orbs within 32 blocks on captured terrain. This
   drawing limit has no effect on merging, pickup or XP rewards.

Terrain provides a floor. Direct wall and ceiling placement requires
a Minecraft block face. Like anvils, floor-mounted grindstones snap to
the nearest grid height and can overlap or float slightly on slopes.

Run `scripts/Test-GameplayGrindstone.ps1` for isolated Survival, reload
and Creative mounting checks. Add `-BundleDirectory $bundle` to run
the connected check in an already loaded development world with its own
temporary Minecraft save. Aiming and clicks are scripted in the guest.
Use `-VerifyEvidenceDirectory` to check either set of saved results.

## Hoppers

Hold Sneak while placing a hopper on top of a chest so the chest stays
closed. Release Sneak and right-click the hopper to open its five slots.
Items placed in the hopper should travel into the chest below. Placing
against the side of a container points the hopper into that container.
A powered hopper stops transferring. Remove the redstone power source to
start it again.

Minecraft owns the transfer, inventory, cooldown and saved items.
Play tracks the outlet and powered state. The
[automated Survival check](PROGRESS.md#hoppers) covers a hopper pointing
down into a single chest.

## Shulker boxes and Ender chests

Place a shulker box or Ender chest on captured ground or against a block.
Right-click to open it, move items with the mouse and press E to close.
Leave the lid clear. A shulker box opens away from the face you placed it
against. Sneak while placing another block on the container.

- A shulker box holds 27 stacks. Fill it, close it, mine it, collect the
  dropped item and place it elsewhere. The contents travel with the item.
  Each of the 16 dyed colours and the undyed box is supported. A shulker
  box cannot go inside another shulker box.
- An Ender chest accesses 27 slots belonging to your Minecraft player.
  Any other Ender chest in the same Play save opens the same inventory.
  Use a Silk Touch pickaxe to collect the chest itself. Place dry chests
  with open space above.

`scripts/Test-GameplayPortable.ps1` checks both storage types in Survival
across two launches using an isolated save. The second launch checks item
counts and slot contents without supplying more items.

## Chests

Right-click a regular or trapped chest to open its 27 slots. To make
a double chest, place a matching chest alongside the first, facing
the same way. The two halves share one 54-slot screen. Sneak with
a block selected to place it against a chest. Clear obstructions above
both lids before opening. Press **E** or **Escape** to close.

In Survival, an axe mines a chest and releases its own items. The
other half stays in place with its own inventory. The Minecraft save
stores the two inventories, and Minecraft renders the animated lids.
Only dry placements are supported. Trapped chest power output still
needs a separate circuit check.

`scripts/Test-GameplayChests.ps1` starts two disposable Minecraft
sessions. It covers a blocked lid, loading both halves, saving,
reopening, mining one side and using the surviving chest. See
[the verification results](PROGRESS.md#chests).

## Brewing

Place a brewing stand and right-click it. Put blaze powder in the fuel
slot, a water bottle in a bottom slot and nether wart above. Collect the
awkward potion when the bubbles finish, or leave it in place and add the
next ingredient. Minecraft handles the recipe, bottles, timer and fuel.
E closes the menu. You can close Play and continue a brew on the next
launch. Start with a normal stand. Custom prefilled or locked stand items
are outside the current placement rules.

## Campfires

Place a campfire or soul campfire and right-click it with raw food.
Each click adds one portion, up to four at once. The food sits on the
logs and cooks while the fire is lit. Walk over the finished drops to
pick them up. The cooking slots survive a save and restart.

Use a shovel on the top or side to extinguish the fire. A water bucket
also puts it out. Scoop the water back up before relighting the logs
with flint and steel or a fire charge. For a taller smoke column put a
hay bale underneath. A lit fire can hurt you if you stand on it.

Run `./scripts/Test-GameplayCampfire.ps1` for the Survival cooking,
reload and pickup check. Add `-Water` to check a soul campfire on hay
with a bucket and fire charge in a separate disposable world.

## Furnace smelting

Select a furnace, blast furnace or smoker and right-click captured ground to
place it. Right-click the block to open its Minecraft screen. Put ingredients
in the top slot and fuel in the lower slot, then take the output on the right.
Minecraft owns the recipes, fuel duration, cooking progress, inventory and
experience. The world model follows the block's facing and lit state.

| Workstation | Example input | Result | Time at 20 TPS |
| --- | --- | --- | --- |
| Furnace | Cobblestone | Stone | 10 seconds |
| Blast furnace | Raw iron | Iron ingot | 5 seconds |
| Smoker | Raw beef | Steak | 5 seconds |

**E** or **Escape** closes the screen. Ingredients, fuel and output stay in the
workstation when you close its screen or save and reopen the world.
Movement and camera input pause while its screen is open. Sneak with an
item held to place against a furnace instead of opening it.
Normal ownership, reach, captured-terrain and obstruction limits still apply.
Automated item transport remains separate work.

`Test-GameplayFurnace.ps1` uses real inventory clicks, waits for vanilla smelting,
and reopens the same saved furnace to finish another item. `Test-KcdFurnace.ps1`
exercises the connected path with scripted guest inputs and records native
composition while the furnace screen is open. Both scripts accept
`-FurnaceKind furnace` (default), `-FurnaceKind blast_furnace` or
`-FurnaceKind smoker`. Pass the same kind to `Test-KcdFurnace.ps1` with
`-VerifyEvidenceDirectory` to recheck a saved run without launching a game.

## Storage barrels

Place a barrel on captured terrain or against an owned block, then right-click
to open Minecraft's 27-slot storage screen. Move items with the existing inventory
mouse controls. **E** or **Escape** closes it; items remain in the barrel and
survive a normal save/reopen. Sneak with an item held to place against the barrel
instead of opening it. Movement and camera input stay suppressed while storage
is open.

All six barrel orientations and the open/closed model states use Minecraft's
normal block renderer. Minecraft's block entity owns the contents; MineCome does
not recreate or refill it when reopening a save. Survival mining uses the real
tool and drops both the barrel and its remaining contents. [Hoppers](#hoppers) can move items automatically.
Shulker boxes remain separate work.

`Test-GameplayStorage.ps1` automatically places a barrel, deposits and retrieves
items through the real screen, closes/reopens it, saves, restarts the same world,
retrieves another item and mines the barrel. It checks exact item conservation,
tool wear and dropped entities. `Test-KcdStorage.ps1` checks the connected path
and continued native composition with the storage screen open; its
`-VerifyEvidenceDirectory` option reads an existing result without another launch.
Both automatic storage checks pass, including exact saved contents and mining
drops. The native run recorded 160 composition/reprojection advances during the
storage dwell; see [the evidence](PROGRESS.md#persistent-storage-barrels).

## Fishing

Select a fishing rod in the hotbar, aim into a pond filled from Minecraft
water buckets and right-click once. Watch the float. When it dips amid
splashes, right-click again to reel in. Holding the button leaves the
line out. Switching to a different item clears the line if neither hand
holds a rod. Right-clicking a workstation still opens it.

Minecraft checks the water, rolls the catch and applies enchantments,
durability and XP. A small pool can produce food or junk. Treasure uses
Minecraft's open-water rules. KCD2 rivers and native NPCs are outside
the fishing simulation. The line and float share the scene depth test.
Minecraft's particle setting controls the bubbles, ripples and splash.

`scripts/Test-GameplayFishing.ps1` builds a basin in an isolated Survival
world, casts, changes slots and casts again. It waits for the server's
normal bite window and checks the line, float, rod damage and experience.

## Villagers and trading

A fletching table is a job site. Place it beside a reachable, unemployed
adult villager during Minecraft work hours. Right-click the **villager**
with an empty hand once it becomes a fletcher. The table itself has no
crafting screen. Select a row, check the price and take the result to
complete the trade. Press E to close. Minecraft returns unused payment
and keeps the merchant's stock, experience and trade history in the save.
Leave access to the job site for restocking. Offers vary by villager.

To start with eggs, use `/give @s villager_spawn_egg` and
`/give @s fletching_table`. Plain wandering trader eggs also work.
Custom entity data is refused. KCD2 towns do not generate Minecraft shops.

### Curing a zombie villager

[Survival night encounters](#night-encounters) can bring a zombie villager.
Keep it sheltered from Minecraft sunlight and away from other hostiles.
Splash it with Weakness, then right-click it with a regular golden apple.
The apple stays in your hand if the zombie villager does not have Weakness.
Keep your distance during conversion. The patient remains hostile and
gains Strength. A normal cure takes three to five minutes of loaded
Minecraft time and can be saved midway.

For a controlled trial, supply the items in Minecraft chat. This also
works if you have no brewing fuel.

```text
/give @s zombie_villager_spawn_egg
/give @s splash_potion[potion_contents={potion:"minecraft:weakness"}]
/give @s golden_apple
```

The standalone checks are `scripts/Test-GameplayTrading.ps1` and
`scripts/Test-GameplayCuring.ps1`. Each creates its own disposable world.
The second check waits out the normal cure after reopening.

To check a trade across both games, start a fresh Trosky development
world at its normal spawn with the Play bundle installed. Keep KCD2 in
front and leave the controls released. In PowerShell 7, run

```powershell
$game = Get-Process -Name KingdomCome -ErrorAction Stop
& ./scripts/Test-KcdTrading.ps1 -BundleDirectory $bundle -ExpectedGamePid $game.Id
```

This uses an isolated world, builds a stall, creates a fletcher with an
egg, aims the KCD2 camera and buys one random offer in Survival. It checks
the live compositor, both copies of the offer, experience, stock, change,
walking after close and restoration of the three native HUD clips.
The default check supplies the merchant clicks and E in Minecraft.

For a separate test of the host controls use a fresh KCD2 process and
add `-NativeControls`. Click either offer once in KCD2. Leave the menu
open for at least 12 seconds while the test records composition and
collects the result. When the purchase reaches the hotbar, press E once.
The click and E must reach the bridge. Payment collection and the
subsequent step still run automatically. Use `-VerifyEvidenceDirectory`
with the saved evidence path to recheck a completed run offline.

## Livestock

In a [Survival start](#survival-start) world, explore on foot to find
small pastures. The first possible sheep pair is about 16 m east of the
original spawn, cows to the west, chickens to the north and pigs to the
south. Horse pairs can appear on the next row of pastures to the
north or south, about 24 m from spawn and 8 m to either side.
The ground must be loaded, clear and fairly level. The game skips
crowded areas and respects `doMobSpawning`. Each pasture generates once.
Animals can wander, breed or die. KCD2 props outside the ground samples
can still overlap them.

A new sheep pasture on suitable level terrain can include a small raised
bed of eight grass blocks. Use shears on an adult sheep, collect the wool
and leave some grass. When the sheep eats, its coat grows back. Grass
can spread to adjacent dirt under Minecraft's normal light and cover
rules. The ledger tracks both changes and saves the blocks. You can dig
the grass, make paths or hoe it. Bone meal on grass is unavailable.
Older pastures stay as they were, and steep sites may have sheep without turf.

Run `scripts/Test-GameplayTrail.ps1 -Graze` for an isolated three-launch
check. The first walk and reopen use no commands. The optional last
launch equips shears via chat and starts Minecraft's grazing goal after
a normal shearing interaction. It checks the visible coat, wool drop,
durability, grass and server-side sheep identity. This isolates grazing
from random AI timing.

Spawn eggs also work in Play.

Select a plain cow, mooshroom, sheep, pig, chicken, rabbit, goat, horse,
[wolf or armadillo](#wolves-and-armadillos) egg.
Right-click clear captured ground or the face of a placed block with
enough room for the animal. In Survival you can get a cow egg with
`/give @s minecraft:cow_spawn_egg`. Use `/give @s minecraft:bucket`
for an empty bucket. Aim at an adult cow and right-click to milk it.

Left-click to attack. Right-click a matching animal with food, a bucket,
shears, a bowl or a matching egg to request its usual Minecraft action.
Minecraft decides the result and saves each animal. Animals in front of
a block take targeting priority. A nearer wall still blocks the hit,
including when it obscures the third-person camera.

The guest draws up to 64 tracked vanilla mobs within 48 blocks in the
main view. The superflat world beneath captured terrain is excluded.
[Horses](#horses) can be ridden. Other mounts and custom entity data
on eggs are unsupported. See the [Survival test](PROGRESS.md#livestock).

## Armour stands and frames

Right-click clear ground or a solid Minecraft block with an armour
stand. Leave two blocks of headroom. Right-click the stand with a
piece of equipment to put it on. With an empty hand, aim at the part
you want back. Aim high for a helmet and low for boots.

Regular and glow item frames need a supporting Minecraft block.
Right-click the frame with an item to display it and right-click
again to rotate it. In Survival, left-click once to pop out the
item and again to remove the empty frame. Plain stands and frames
are supported. Placement rejects custom entity data.

Run `scripts/Test-GameplayDisplay.ps1` for the standalone raised
ground, equipment, frame rotation, item recovery and reload check.

## Leads and name tags

Right-click a suitable animal with a lead, then right-click an
owned fence with the lead or an empty hand. This works even if you
used the last lead in your stack. Right-click the knot to release
the animal. In Survival, pick the lead back up. To name an animal,
rename a name tag at an anvil and right-click the animal with it.

`scripts/Test-GameplayHitch.ps1` checks the animal's name, the switch
from following the player to a fence, the rendered knot and the return
of exactly one lead after reloading and releasing the knot.

## Wolves and armadillos

In [Survival](#survival-start), walk about 16 blocks east or west of
spawn and 24 north or south to look for wolves. For armadillos, try
24 blocks east or west and 16 north or south. The same pattern repeats
every 48 blocks. Both need suitable open terrain. A sandbox also
accepts plain wolf and armadillo spawn eggs.

Right-click a calm wolf with bones until hearts appear. A successful
tame leaves it seated. Right-click empty-handed to have it follow you
or sit again. Dye changes its collar. Meat can heal it. A standing
wolf can defend you against Minecraft mobs. It does not fight KCD2
NPCs through the native damage bridge.

Brush adult armadillos to collect scutes. Bring two fresh brushes
for six scutes. At a crafting table, put one scute in the top left,
three across the middle and one in each bottom corner. Right-click
your adult wolf with the armour. To repair worn armour, make the wolf
sit and use more scutes. Use shears to remove the armour.

`scripts/Test-GameplayWolf.ps1` exercises taming, repairs, following,
travel, save, reload and defence. `scripts/Test-GameplayScute.ps1`
checks drops, brush breakage and crafting. The pasture and sand-bank
checks find both species by walking in fresh Survival worlds.

## Night encounters

In a world created with `Play-Survival.cmd`, try these commands in Minecraft chat.

| Command | Effect |
| --- | --- |
| `/minecome encounters on` | Allow occasional hostile mobs on explored ground at Minecraft night. |
| `/minecome encounters status` | Check this world's setting. |
| `/minecome encounters off` | Stop new encounters. Mobs already present keep their normal behaviour. |

Encounters start off. Enabling them allows real Creepers, skeletons,
spiders, zombies and [zombie villagers](#curing-a-zombie-villager)
with normal AI, combat and drops. A Creeper can
damage your build. The Minecraft clock and block lighting govern
spawns. KCD2 can look bright while it is night in Minecraft.

Explore at least 25 blocks on foot so there is dark, empty terrain
24–32 blocks away. The server checks for room in loaded chunks,
avoids world spawn, and skips steep edges. Peaceful difficulty,
Creative mode and `/gamerule doMobSpawning false` suppress new
encounters. At most one mob appears this way every 600 Minecraft ticks,
and none appear if four hostile mobs are already nearby. Both the
setting and this cooldown persist across reloads. A native prop that
doesn't appear in the terrain samples can still overlap a mob.

Run `scripts/Test-GameplayEncounters.ps1` to test the daylight control,
a nighttime spawn, rendering, reloading and switching off on a separate
Minecraft save with synthetic terrain.

## Husk pursuit

Use a plain husk spawn egg on open ground to start a Survival fight.
In a world with commands, `/give @s minecraft:husk_spawn_egg` supplies
one. A husk can follow you across the terrain captured by Play and take
health with a normal melee attack. Difficulty and game mode apply.
A husk can still be present after you reopen the save. Choose Creative
when you want to observe it without inviting an attack.

Land searches use the ground currently available to Minecraft and real
Minecraft obstacles. A KCD2 prop that isn't in the ground samples can
still obstruct the view without blocking a mob. Egg use is deliberate.
The bridge doesn't populate the countryside with hostile mobs.

## Pillagers

Right-click open ground with a plain pillager spawn egg. A pillager can
target you in Survival, aim its crossbow and fire. Use a shield or stand
behind a solid Minecraft wall. Difficulty, distance and line of sight
matter. Use Creative for a passive look at the mob. In a world with
commands, use `/give @s minecraft:pillager_spawn_egg`.

Minecraft owns the mob, flight and damage. Scenery that is only in KCD2
may obscure the shooter visually without stopping its arrows. Incoming
Minecraft shots cannot issue attacks on behalf of the player to KCD2.

Run `scripts/Test-GameplayRaid.ps1` to follow a single shooter and match
the same arrow at spawn, render submission and impact on a test save.

## Creepers and skeletons

Use plain creeper, skeleton, spider, zombie or zombie villager spawn
eggs on open ground.
Custom entity data is refused. For a controlled demonstration in Creative,
use `/give @s minecraft:creeper_spawn_egg` and right-click the creeper
with flint and steel or a fire charge. Its explosion can destroy a build
or start a TNT chain. Minecraft owns the timer, difficulty, block resistance
and `mobGriefing` rule. Keep clear in Survival.

Try `/give @s minecraft:skeleton_spawn_egg` in shade or at night. Skeletons
and zombies can burn in sunlight. Skeleton arrows use the tracked projectile
renderer and can reduce Survival hearts. KCD2-only scenery may still let a
shot through. The `-Skeleton` switch on `scripts/Test-GameplayRaid.ps1`
selects a night-time bow encounter in a disposable world.

## Dropped items and Survival pickup

The WorldBlocks profile also supports crafting tables; see
[crafting controls](#crafting) for the inventory and table workflow.

WorldBlocks now draws real tracked Minecraft item entities in the same world
colour/depth layer as blocks and Steve. Minecraft supplies the stack model,
bobbing, rotation, count-dependent copies and lighting. Drops inherit captured
terrain occlusion and the native scene-depth comparison. Rendering is bounded to
256 entities within 64 metres and the captured terrain footprint; this does not
delete or modify entities beyond that rendering scope.

In Survival, mine a placed stone with a suitable pickaxe, then walk over its
cobblestone drop. Vanilla owns loot generation, item physics, pickup delay,
inventory insertion, tool durability and saving. Collection removes the rendered
entity through Minecraft's normal entity tracking. No inventory grant substitutes
for pickup. Drop-only frames carry their own world pixels even with no owned
blocks or third-person Steve visible.

Run the isolated Minecraft checks for mining, drops, and melee hits with

```powershell
& './scripts/Test-GameplayMining.ps1'
& './scripts/Test-GameplayDrops.ps1'
& './scripts/Test-GameplayMobs.ps1'
```

The drops check matches the server drop UUID to rendered colour/depth pixels, waits for
the item to rest on captured collision, walks using released key pulses, verifies
pickup statistics and one point of pickaxe wear, then reopens the same save.
Its fractional-height test surface also forces a mined drop to start inside
captured ground. A server-side ItemEntity hook resolves that overlap with a
bounded vanilla movement call before normal item physics resumes. It preserves
the real entity and stack, refuses actual-block obstructions, and applies only
inside the installed terrain coverage; it does not grant items or teleport the
player. Recovery counts are included in the test evidence.
Scripted aiming and walking are explicit; physical mouse input is not claimed.
`Test-KcdDrops.ps1` runs the corresponding bounded check in an already-loaded,
exactly supported KCD2 tools world with a prepared WorldBlocks bundle and a new
isolated instance. Its native-only dwell verifies world composition advances
while the mined item exists, then releases native state and saves normally.
Use `-VerifyEvidenceDirectory '<saved evidence directory>'` to recheck receipts
without launching a game. This checks actual guest pixels, entity identity and
native composition progress; it does not assert physical input or native
post-occlusion screenshot visibility.

## Native health/stamina HUD

Play hides the native `Stats`, `QAMWeapon`, `QAMFood` and `Cursor` clips.
Interactive Play also hides `Hints` to avoid a conflicting E prompt.
KCD2 can restore hints independently during an interaction. Minecraft
supplies the crosshair. Stop or heartbeat expiry restores visibility.
See the [two-game checks](PROGRESS.md#play-focus-sound-and-projectile-motion).

## Lava and cobblestone

Use a lava bucket on clear ground or the inside face of a solid basin.
An empty bucket collects only a source. Flowing lava occupies build cells
and stops at the edge of captured ground. Lava keeps its own heat and
damage. Random ignition of nearby blocks is disabled in Play.

To build a renewable cobblestone generator with the Survival supplies,
use eight dirt blocks, one oak stair, water and lava. Craft the stair at a
crafting table using six oak planks in a staircase shape. Bring a wooden
pickaxe or better. This is the view from above with north at
the top. Each character is one cell. Leave the corners open.

```text
 #
#L#
#.#
#S#
 #
```

1. Place the dirt rim marked `#` on level ground. At `S`, put a bottom
   stair facing north so its high side faces the middle. You can put
   the stair down before closing the rim.
2. Waterlog the stair with a water bucket. The middle cell `.` should
   stay dry. If water spreads into it, collect the water and turn the stair.
3. Pour a lava source at `L`. Wait for the flow to turn into cobblestone
   in the middle. Mine that block and leave the source in place. Minecraft
   will refill the middle on a later fluid tick.

A lava **source** next to water yields obsidian. Use a diamond or netherite
pickaxe to harvest it. When lava flows straight down onto water it makes
stone in the lower cell.

`Test-GameplayLava.ps1` checks saving and scooping. `Test-GameplayGenerator.ps1`
builds the generator and mines both outputs. `Test-GameplayCooling.ps1`
checks a source that cools later and the downward reaction.
`Test-GameplayHeat.ps1` checks actual contact damage, burning and Fire
Resistance in a channel built on the captured floor.

## Water and irrigation

Hold a water bucket and right-click clear ground or the inner face of
a solid wall. In Survival the bucket comes back empty. Aim at the source
and right-click with an empty bucket to collect it. Flowing cells drain
on Minecraft's normal schedule.

For a simple farm, till nearby dirt and leave water in an open channel.
You can ring one cell with four solid blocks to make a compact reservoir.
Aim over the nearest wall at the inside of the far one to fill it.

To waterlog a single slab, stair, fence, wall, glass pane or iron bars,
use a water bucket on the block. Scoop the water to keep the dry block,
or mine the block to leave a source. The two share one cell in the save.
Double slabs and containers cannot be filled this way. Pistons will stop
before moving a wet block.

Flowing water uses the same build budget as placed blocks. It spreads
into clear space above the sampled floor and stops at the captured edge.
Water cannot yet be collected from KCD2 rivers. For lava reactions see
[lava and cobblestone](#lava-and-cobblestone).

- `scripts/Test-GameplayWater.ps1` fills, saves, reopens and drains the basin.
  Add `-Waterlogged` to fill and drain a bottom slab, then mine it under water.
- `scripts/Test-GameplayIrrigation.ps1` pours onto open terrain, checks
  farmland hydration and waits for the channel to drain.
- Add `-OpenSpread` for a spill over four chunks. The test checks the
  wet cells, floor and perimeter, then verifies that pickup drains
  the spill and leaves only the original barriers in the save.

### Swimming

In Survival, hold W and Ctrl to swim forward through Minecraft water.
Release W and press Space to surface in place. Hold Shift to dive. Watch
the air bubbles above the food meter. They refill when your head clears the
water. KCD2's own streams and ponds do not provide this physics yet.

`./scripts/Test-GameplaySwimming.ps1` builds a waterfall from two waterlogged
slabs, swims into it, checks the air display and backs out. It uses a fresh
hidden Minecraft world.

## Using tools on your build

Aim at a placed Minecraft block and right-click with the tool in your main hand.

- Use an axe on a log, wood, stem, hyphae or bamboo block to strip it.
  You keep the original axis. Sneak to use the axe with an offhand shield.
- Use honeycomb to wax solid copper, including cut copper stairs and slabs.
  An axe removes wax first. Each further use removes one oxidation stage.
- Use a shovel on dirt or coarse dirt to make a path. Leave the space above
  clear. A hoe tills a path into farmland, and solid cover turns it into dirt.

Minecraft applies the item costs and durability. These actions work on
your Minecraft construction. They leave KCD2 trees and terrain intact.
Run `scripts/Test-GameplayBlockTools.ps1` to check a Survival save and reopen.

## Trees

Place a dirt block, plant an oak or birch sapling on top, then give it
light and space. Wait for growth or use bone meal. A single application
can be consumed without visibly changing the plant. Harvest wood with
an axe, pick up the log and put it in the inventory grid for four planks.

Keep a five-by-five footprint clear around the trunk, with eight blocks
of height above the dirt. The sapling needs to be inside captured terrain
with enough free build capacity for the tree. A large branching oak needs
a wider clearing. If a selected tree cannot fit, Minecraft restores the
sapling and can try again. Oak and birch leaves placed by hand keep their
persistence. Generated leaves can decay normally when separated from logs.

`./scripts/Test-GameplayOrchard.ps1` grows a birch with bone meal and
chops a log. A second launch collects the saved drop and crafts planks.
Use `-Oak` to exercise natural growth with accelerated random ticks in the
disposable first launch.

## Farming

Place a Minecraft dirt block, leave the space above clear and right-click it
with a hoe. Coarse dirt takes a second pass. Select wheat seeds, beetroot
seeds, a carrot or a potato and right-click the tilled surface. Aim away
from the field to eat an edible crop.

Leave enough light for growth. Apply bone meal with right-click or wait
for Minecraft to grow the crop. Break mature plants with left-click to
harvest. Replant promptly. Empty dry soil can revert to dirt and jumping
on the field can trample it. Play supports Minecraft farmland placed or
tilled in your build. KCD2 grass and rivers do not supply farmland or
irrigation.

`./scripts/Test-GameplayGarden.ps1` uses a new Survival save, grows
wheat, reopens it, harvests the crop and replants a carrot.

## Grass and flowers

Right-click a Minecraft grass block with bone meal to grow a patch. Leave
two spaces clear above the grass. The outcome depends on Minecraft's
random choices and the growth stays within the loaded build area. Only
Minecraft grass supports this spread. The scenery in KCD2 is unchanged.

You can plant flowers, ferns, short grass and two-block plants on suitable
Minecraft soil. Bone meal grows a fern into a large fern and short grass
into tall grass. On a sunflower, lilac, rose bush or peony it drops a
duplicate flower. Either half can be harvested. Clear a tall plant before
building in its place.

Use `./scripts/Test-GameplayMeadow.ps1` to run a Survival growth,
reload and harvest check in an isolated world.

## Sugar cane

Place a dirt or grass block next to Minecraft water at the same height.
A waterlogged slab beside the soil works too. Plant the cane on top of
the soil. It grows up to three blocks tall while the area is loaded and
random ticks run. Leave space overhead and harvest only the upper two
segments for another crop. Use three cane in a row to craft paper.
Bone meal has no effect on Java Edition sugar cane.

New Survival starts include one cane. In an older save, use Creative
inventory or `/give @s minecraft:sugar_cane`. Existing inventories
receive no automatic refill.

`scripts/Test-GameplayCane.ps1` plants one cane beside a waterlogged
slab in an isolated Survival world. It calls the vanilla random-tick
method for 32 ticks to check each stage without waiting for random
selection. It then reopens that save, breaks both upper segments by hand
and verifies the retained root and both drops.

## Survival food and regeneration

Select food, a drinkable potion, milk, honey or an ominous bottle in the
hotbar and hold right-click. Aim away from workstations, switches and other
interactive blocks, which take priority on a normal click. Minecraft
decides whether the item can be used, how long it takes and how it changes
health, hunger, saturation and active effects. Survival potions leave a
glass bottle and milk leaves a bucket. Splash and lingering potions have
separate projectile mechanics and are outside this drink path.

You can also use **F** to put the food or drink in your offhand. Leave the
main hand empty or select a sword, tool or mace. A valid use of the tool
on a block still has priority. The offhand keeps the returned container.
Switching the selected slot or changing the held weapon cancels the action.

Release right-click or open inventory to cancel. Changing the slot, stack
components or game mode, or losing control of the session also interrupts use.
Press again to resume. A replacement container cannot start another action
under the original press.

Run the isolated Minecraft checks in PowerShell.

```powershell
& './scripts/Test-GameplayFood.ps1'
& './scripts/Test-GameplayDrinks.ps1'
```

Each check creates a disposable world, drives the normal controls and
reopens the save. The drink test verifies an interrupted healing potion,
replacement with a different potion in the same slot, recovery at full
hunger, Swiftness, milk clearing the effect and the returned containers.
Both tests check an interrupted and a completed offhand use beside a sword.
The connected crossbow test also switches to a sword, drinks from the
offhand and checks the empty bottle while both games are running.
Pass `-VerifyEvidenceDirectory` to the drink test to recheck an existing
run without opening Minecraft.

## Automatic persistence check

```powershell
& './scripts/Test-GameplayPersistence.ps1'
```

This uses a separate instance under its evidence directory, leaving the default
gameplay world alone. It performs two actual Minecraft launches, with a normal
save/shutdown between them. The first session lasts at least 35 seconds, sends
commands through Minecraft's client packet path, and verifies matching client and
server state. The second reopens the same world and verifies persistence, then
switches Creative → Survival through vanilla commands again.

Passed evidence:
`runtime/evidence/gameplay-persistence-20261105-170217-435f802075d347c982b362d2e32c75d9/verification.json`.
The same world/player identity retained Survival mode, 17 apples, one iron pickaxe,
health 16/20, food 11/20 and the saved game rule. Creation lasted 35.215 seconds; both launches
closed normally and the native standalone receiver confirmed the stream closed.

This proves the persistent guest, command packet path and saved survival state.
It does not prove physical command typing in KCD2, actual flight, imported host
collision or damage exchange with native NPCs. Those remain required product work.

## Beds

Place any of the 16 bed colours on two clear, supported cells at the
same height. The head goes away from you. Right-click either end from
close by to set your respawn point. The confirmation appears once the
server saves the head as your checkpoint. This works by day and at
night. It does not put the player to sleep or advance either game's clock.

Both halves and the checkpoint persist on a normal save. Minecraft chooses
the exit when you respawn. The bridge checks the matching pair, captured
support and standing room before transferring control. Mining either half
removes the pair and drops one bed in Survival.

These checks use separate background Minecraft worlds. The first saves
and reloads a bed, then checks night use and mining. The second tests
three deaths, including an obstructed starting point.

```powershell
& './scripts/Test-GameplayBed.ps1'
& './scripts/Test-GameplayBed.ps1' -Respawn
```

## Death and respawn

WorldBlocks accepts Minecraft's real death screen and Respawn button. Death
releases walking, mining and food controls; the button sends vanilla's respawn
packet. The new same-world player retains construction and terrain. Native
movement waits for an identity-bound relocation acknowledgment before returning
to ordinary controls. With no checkpoint or after Minecraft clears a missing
bed, the original captured starting point is tried first. If blocked, the
nearest clear cell centre in an eight-by-eight area around that point is
used. The search skips fluids, unsafe blocks and unloaded or uncaptured
ground. No safe candidate, an unsupported explicit destination or a changed
dimension stops the transfer.

Dropped inventory remains vanilla. Collision stays installed until the integrated
server finishes saving, so items left in captured terrain retain their positions
across a normal shutdown. Uncaptured terrain still cannot support items.
Click **Respawn** when you are ready. MineCome waits for the server and
KCD2 to agree on the new player position before it returns control.

To leave while dead, press **F8**, or click **Title Screen** and confirm
after Minecraft's brief delay. Both save and stop the bridge. KCD2 stays
open. If you choose **Respawn** on the confirmation screen instead,
Minecraft brings you back into the same world. To resume after stopping,
close the development game and run the same launcher again. The saved
death screen accepts the mouse once you release all keys and buttons.

To find your way back, use **`/minecome death track`**. The temporary
guide shows distance, compass heading and how far to turn. Use
`/minecome untrack` to hide it. Another death or restart clears this guide.
The location stays in your Minecraft save, so you can start tracking again.
Use `/minecome death` for a one-time reading, including the block coordinates.

The coordinates refer to your last death in Minecraft. Items can scatter,
be destroyed or despawn. The guide neither moves you nor changes how long
the drops last. With `keepInventory` enabled you can still use the command,
and the automatic reminder stays off.

To request a larger starting capture in an ordinary session, append
`-InitialTerrainRadius 1` to `Start-GameplaySession.ps1 -WorldBlocks`. It enables
Explore, samples eight neighboring tiles and retains each only after verified
admission. The resulting area is 24m square when all tiles succeed. Steep or
otherwise refused tiles stay unavailable; normal exploration limits still apply.

The following scripts use disposable saves. The first runs three Minecraft
launches. The second checks immediate respawn followed by a reload. The last
requires a loaded KCD2 development world and an installed WorldBlocks bundle.

```powershell
& './scripts/Test-GameplayRecovery.ps1'
& './scripts/Test-GameplayRespawn.ps1'
& './scripts/Test-KcdRespawn.ps1' -BundleDirectory $bundle -InstanceDirectory $newTestInstance
```

The [recovery test instructions](RESPAWN_PLAN.md#automated-verification)
also cover running all three stages with KCD2. That check follows the
same dropped stack across restart, checks the pickup statistic and
verifies the inventory after saving again.

Use a fresh KCD2 process for each scripted recovery stage. For an ordinary
interactive session, follow [Reopening Play](#reopening-play).

## TNT and owned construction

`-WorldBlocks` includes normal TNT (`unstable=false`). Place it through the usual
block controls and right-click it with flint and steel or a fire charge. Minecraft
owns ignition costs, fuse timing, gravity/bounce, explosion power, block resistance,
chain priming and drops. Its registered TNT renderer supplies the flashing and
swelling fuse model in the shared colour/depth pass. Destroyed owned blocks leave
the rendering/collision ledger and stay destroyed after saving and reopening.

Explosions affect Minecraft-owned construction. `-Combat` also implements native
NPC blast damage as described below. KCD2 buildings and terrain remain unchanged.
Vanilla Minecraft damage/knockback remains active; the automatic fixture alone
uses temporary Creative mode and a restored knockback-resistance attribute.
The world layer renders the vanilla explosion cloud even after the last TNT
entity disappears. The current Minecraft particle option controls emission.
Each particle uses the main world camera and scene depth. Primed TNT collides
with captured terrain and Minecraft blocks. Arbitrary KCD2 props can still
overlap primed TNT.

At most 16 lit TNT entities are admitted. Excess chain candidates remain unprimed
blocks. The movement guard checks the swept footprint before each vanilla
tick, including knockback from neighboring charges. It clips only horizontal
motion that would leave captured terrain. A saved charge partly over the
boundary can move back onto overlapping, clear terrain within one horizontal
metre. An unsupported or blocked charge waits out of view for safe coverage.
Closing a session preserves the vanilla fuse and velocity. Reopening a save
requires the original world and player tags. Minecraft drops the causing entity
on reload, so those charges still explode but cannot damage KCD2 NPCs.

The native damage channel handles one explosion at a time. If KCD2 reports
an empty eight-metre sphere, the scan completes the native side in one
reply and consumes the explosion ID. A nearby actor still needs a separate
damage commit. A missing or late reply cannot count as an empty scan.
When several player-owned charges reach the last tick together, later ones
wait before computing the final position and timestamp. The client waits
for authoritative removal. This may stagger a large burst. The bridge
still rejects stale replies, changed source identities and repeat grants.
You can power a placed charge or place one beside an active source.
For a quick check, place a redstone block next to TNT. Then place
another TNT on the opposite side of the redstone block. Both fuses
continue after the power source is removed. The second block can turn
straight into a lit entity. The bridge confirms its position, cause and
time on the server. Seeing air at the clicked position is insufficient.

Redstone, creepers and previously saved ownerless fuses can break
construction and hurt Minecraft entities. They carry no player attack
credit for KCD2 NPCs. Command-only unstable TNT is unsupported.

Automated checks use normal interaction packets and isolated saves:

```powershell
& './scripts/Test-GameplayTnt.ps1'
& './scripts/Test-GameplayPoweredTnt.ps1'
& './scripts/Test-GameplayCreeper.ps1'
& './scripts/Test-GameplayChain.ps1' -LocalOnly
& './scripts/Test-GameplayChain.ps1'
& './scripts/Test-GameplayChain.ps1' -Stack
# Fresh loaded tools world and fresh isolated Minecraft instance:
& './scripts/Test-KcdTnt.ps1' -BundleDirectory $bundle -InstanceDirectory $instance
# Recheck already-recorded evidence without another launch:
& './scripts/Test-GameplayTnt.ps1' -VerifyEvidenceDirectory $standaloneEvidence
& './scripts/Test-KcdTnt.ps1' -VerifyEvidenceDirectory $nativeEvidence
```

The checks verify Survival placement/ignition costs, a normal fuse and shortened
chain fuse, destruction of wool, preservation of obsidian, isolated TNT model
pixels and complete cleanup. The standalone check reopens the same save; the
native check requires continued HUD composition after the explosions. Scripted
aiming is explicit and no human controls or subjective effects are claimed.

The edge check places ten TNT blocks against the edge of a fixed terrain
patch, ignites four, and lets the remaining six chain. It checks the
tracked UUIDs, actual server entities, client entities and saved block
ledger. After entity removal it captures the blast and any remaining smoke with valid
depth and an empty frame after the particles expire. The default run connects the real combat channel to a delayed
local responder with zero actors. The ten-block test exercises explicit
commits. Add `-Stack` for a second layer of ten blocks and the one-reply
empty scan. At most 16 charges can be lit at once. A charge beyond that
limit stays a solid block and a later blast can ignite it.
`-LocalOnly` runs the charges with that channel off. The check never modifies the Play save. Use the connected
NPC check for actual KCD2 damage.

### Live TNT chain checks

Run `Test-KcdTnt.ps1` with `-TntChainSize 10`, `20` or `30` in a fresh
KCD2 tools world with the gameplay compositor installed. Use one HUD
session per KCD2 process. For example, from the repository root in
PowerShell with `$bundle` set to the installed gameplay bundle, run

```powershell
& './scripts/Test-KcdTnt.ps1' -BundleDirectory $bundle -TntChainSize 20
```

The test creates a separate Minecraft world under `runtime/gameplay/chain-<run>`.
It scripts Minecraft placement and ignition using the measured terrain
and the normal block controller. Four charges start the chain. The real
KCD2 camera, HUD and combat channel stay active. Each entity UUID must
appear on both Minecraft sides and match a completed KCD2 blast receipt.
The test checks that the ledger is empty and watches for reappearing
entities and stale world pixels for at least 11 seconds. The result in
`native-chain-verification.json` separates the time a fuse appeared
unchanged from the number of entities left frozen at shutdown.

At the last fuse tick, two charges can need the same native channel.
Only a charge stopped before its vanilla tick began can resume that tick
after a reply. The server rechecks its owner, world, entity and fuse.
An older charge can keep its place in the queue across a tick boundary,
but must be due again. The limit remains 16 active charges.

### TNT selection and cleanup

`scripts/Test-GameplayTnt.ps1 -Hover` places a small tower on a slope.
A level look ray selects and lights its upper charge. The test checks
the selected block coordinates, real Minecraft colour and depth, both
fuses, the surviving obsidian and a clean reload. The moving charge must
lose the outline as soon as it stops being a block.

With a fresh KCD2 test world open, `scripts/Test-KcdTnt.ps1 -ScriptedWorld`
accepts the usual bundle and empty instance directories. It uses the live
camera ray without arming input or moving the mouse. Start with a clear,
roughly level view and space for three blocks ahead. This mode checks
Minecraft output and the connected camera. Use the regular foreground
check for the final KCD2 composite.

### Charges still lit at respawn

When you die with TNT still burning, a charge waiting for a KCD2
visibility reply keeps its original igniter. The same Minecraft world
finishes the explosion once. A replacement player cannot claim new
damage against a native NPC from that pending charge. Any native grant
is closed with no targets. Charges that already applied damage keep
their original receipt.

`scripts/Test-GameplayBlastLife.ps1` places two Survival charges in
an isolated world. The first kills the player. The test uses the
normal death screen to respawn while the second is waiting for its
reply. It checks both charge IDs, the server and client replacements,
the incoming blast near spawn and the absence of frozen entities.
The responder simulates KCD2. The clock and expiry checks remain active.

### TNT damage to native NPCs

Use the existing WorldBlocks bundle with the combat profile:

```powershell
& './scripts/Start-GameplaySession.ps1' -BundleDirectory $bundle -Combat
```

Player-owned TNT and its chain explosions use the actual detonation centre,
regardless of the player's current view or melee reach. Before the vanilla
explosion runs, the native adapter prepares up to eight NPCs within its eight-metre
radius, with at most 128 visibility samples per actor. The samples follow Minecraft's exposure
lattice; Minecraft combines them with its own block raycasts. Partial cover
reduces exposure, and fully blocked actors receive no native damage. The actual
vanilla damage is then divided by 20 and mapped onto each NPC's maximum health,
attributed to the original native player with hit reactions requested.

The prepare/commit handoff retains the exact TNT UUID, owner, world and process
identity. Its native grant lasts at most one second from the original preparation
time, including at most 250ms of native ray collection. Commit rechecks the actor's
exact generation and alive state before applying damage once. The prepared volume,
health scale and scenery exposure belong to the detonation snapshot; later
movement, hit-reaction animation or changed cover does not reinterpret that event.
Changed actors, stale grants and ambiguous native results fail closed without
retrying damage. This does not require a fresh melee aim at the explosion.
Native knockback and destruction of native geometry are not transferred.
Environmental destruction by explosions is optional and deferred by the
9 November scope decision; see [the investigation](research/TNT-SCENERY.md).

Focused automated source/transport checks cover partial and full native cover,
multi-target damage, duplicate bursts, changed actors and cleanup. The connected
NPC blast check now passes with two isolated native NPCs: primary and chain
explosions reduced the nearby actor's health from 100 to 43.3303833008, then 0;
the control beyond the radius stayed at 100. Both bursts committed once, with
zero rejected outcomes. Actual vanilla damage totalled 31.0536499 Minecraft
health points; native damage was clamped to the remaining 100 health.

The same run verified TNT colour/depth pixels, 186 native composition/reprojection
advances during an 11.261-second post-explosion interval, normal client exit and
full cleanup. Receipt:
`runtime/evidence/gameplay-kcd-20261109-121518-ec83927a36cc4bd0b892fd1263b9ee10/native-tnt-combat-verification.json`.
The temporary renderer installation was restored afterward. These are scripted
guest controls; a dedicated live native wall-cover case remains unverified.
Run the check with a fresh loaded tools world:

```powershell
& './scripts/Test-KcdTntCombat.ps1' -BundleDirectory $bundle -InstanceDirectory $instance
# Verify the same saved receipts without launching either game:
& './scripts/Test-KcdTntCombat.ps1' -VerifyEvidenceDirectory $nativeCombatEvidence
```

## Equipping armour and Elytra

Select a helmet, chestplate, leggings, boots or Elytra in the hotbar and
press the right mouse button. Hold it down to keep the new equipment on.
Release before the next swap. An interactive block takes priority unless
you sneak. In Survival, Curse of Binding can prevent replacement.

Play sends Minecraft the ordinary main-hand use. The game selects the
armour slot and handles the inventory exchange, item damage, enchantments
and refusal. No creative-mode command is required to wear a piece you own.
Use F5 to inspect your gear.

## Shields

Put a shield in the hotbar or move it to the offhand slot in inventory.
For offhand use, keep the main hand empty or hold a sword, tool or mace.
Hold right-click while facing the incoming blow. Minecraft takes a few ticks
to raise the shield. Release before attacking, mining or using another
item. An interactive block under the crosshair takes priority on a fresh
right-click. Opening inventory or losing the session releases the guard.

Minecraft decides whether the incoming hit is blockable and how much
durability it costs. Blocked hits use Minecraft's damage-blocked statistic.
For native arrows the bridge uses the direction at impact for guarding
and knockback. A shot from behind can hurt you even if the shooter has
moved in front of you. When KCD2 supplies no usable velocity, Minecraft
uses the sampled attacker position as a fallback.

`& ./scripts/Test-GameplayShields.ps1` checks both hands, continuous
guard after wear, suppression of attacks, release on inventory, a rear hit,
breakage and damage after breaking. The test uses a real Minecraft player
and scripted host attacks. `-VerifyEvidenceDirectory` checks the saved
receipts, durability, health and image hashes without either game.

For a live check, run `Test-KcdIncomingCombat.ps1` with the installed
`-BundleDirectory`, `-ShieldGuard` and either `-IncomingWeapon bow` or
`-IncomingWeapon crossbow` in a fresh development world. The check
raises an offhand shield, blocks a native shot, lowers the shield and
waits for an unguarded shot. It compares client and server health, shield
wear, shot direction and knockback, removes its test NPC, then checks
continued HUD progress before closing the guest. The test scripts the
controls. Ordinary Play needs no extra switch.

## NPC interactions

In interactive Play, stand still on the ground in first person. Aim at
the person until **R Talk** appears, then press R once. KCD2 must offer
Talk and the closest hit must be that NPC within 4.5 metres. Native
scenery and Minecraft blocks can obstruct the view. The target must
still be in the crosshair when KCD2 receives the request.

Use native choices and shop controls. Minecraft input pauses while KCD2
owns the camera, including the transition to trade and repair menus.
Closing the interaction returns control after a fresh camera update.
KCD2 governs quest availability, skill checks, rewards and prices.
Purchases stay in Henry's inventory. F8 saves the Minecraft world only.

In Tachov, a live conversation with Zdenyek the Mouth produced a failed
Speech check, a successful Impress check and a new objective for
*The Axe from the Lake*. With full diamond armour, the native Charisma
stat was 22 and the Impress option showed 19.
The Journal showed the task as tracked, with the objective
**Find the axe from the story.** Both interactions returned control.
The [test report](PROGRESS.md#dialogue-portraits-skill-checks-and-the-journal)
covers a subsequent movement stop and a possible portrait gap.

### Dialogue camera

Minecraft renders the local player with the equipped items and skin in
front-facing player shots. KCD2 supplies the position and gaze. Play
hides the matching native dialogue double once the compositor draws
the Minecraft player for that shot. NPCs, reverse angles, distant views,
tutorials and the native inventory model stay with KCD2. The native
double returns if the camera cuts or Minecraft stops sending frames.

### Journal

From a standstill on native ground in first person, press **I** and choose
**Journal** in the native inventory. No target is required. Use KCD2's
own tabs and controls. Close the native screen to resume. The shortcut is
inactive while typing, flying, talking or in Minecraft menus. **E** opens
Minecraft's inventory as usual. The two games still save separately.

To check a completed test, use the directory printed after
`GAMEPLAY_SESSION_SAVED`. Run
[`Test-GameplayDialogueEvidence.ps1`](../scripts/Test-GameplayDialogueEvidence.ps1)
with `-EvidenceDirectory` pointing to that directory. It expects exactly
one conversation and one native inventory visit, two returns to Play,
rendered portrait frames, compositor acknowledgements and clean shutdown.
It reads saved logs without starting either game. Check the selected
Journal tab and quest text on screen during the run.

### Armour and Charisma

The server reads intact vanilla armour in worn slots. A turtle helmet
counts. Elytra alone, cosmetic heads, broken pieces and carried items do
not. Play checks upper and lower clothing separately. A tunic alone
leaves room for temporary hose. Hose alone leaves room for a temporary
tunic. A hat alone needs both. The temporary items give no defence. Play
removes its loans before opening Henry's own inventory and checks the
layers again after closing it. When Henry wears native gear, KCD2 counts
carried clothing too. Play leaves an ambiguous layer alone to protect
native gear, so a packed item can prevent a loan.

For a nonempty set, add 5 to the rounded weighted sum of material values.
Helmet, chest, legs and boots contribute 20%, 35%, 30% and 15%. Empty
slots score zero. Leather, chainmail, iron, gold, diamond, netherite and
turtle are worth 5, 8, 12, 14, 17, 20 and 10 respectively. Speech and
reputation stay with KCD2. Removing the last piece releases the Charisma
effect and the temporary clothes.

Play prevents normal dirt gain, even without armour. Scripts can mark
the body and garments dirty independently of the dirt stat. Play checks
both native flags once per second and cleans only when needed. Outfit
changes wait until native dialogue ends. Stop or expiry releases the
owned effect and the exact temporary items. The launcher checks both
table parts in the installed MineCome package.

## NPC melee bridge

`-Combat` adds the experimental NPC adapter to WorldBlocks. Aim and left-click
an NPC to send an actual Minecraft primary melee attack. Minecraft calculates
weapon damage, attack cooldown, critical damage and durability. The bridge maps
the resulting damage fraction onto the native NPC's maximum health. Native
NPCs keep their identity, movement and AI. Block mining keeps its existing path
when the crosshair does not select an NPC. Inventory and chat suppress attacks.
Left-clicks while using an item, including eating or drawing a bow, cannot
turn into melee attacks.

### Sword sweeps

Stand on the ground, stop sprinting and let the sword recharge before
left-clicking a KCD2 NPC. A vanilla sword sweep can catch other KCD2
actors close to that target, including bystanders. Minecraft decides
whether you swept and calculates each hit, including Sweeping Edge.
The whole swing uses one attack and one durability charge.

The bridge considers up to eight native actors including the target.
Each additional actor must be within three blocks of your feet and
overlap the target's expanded hitbox. Minecraft blocks and KCD2 scenery
can shield that actor. KCD2 rechecks position, sight and identity before
applying damage. A missed secondary hit leaves the primary hit intact.

Run `./scripts/Test-KcdCombat.ps1 -BundleDirectory $bundle -SweepCheck plain`
with a fresh Tools world. Choose `-SweepCheck edge` for Sweeping Edge III.
Each check uses two temporary actors in Survival and checks their health,
sword wear, inventory, walking and cleanup.

### Fire Aspect and Flame

Use a Fire Aspect I or II sword against a KCD2 actor. A successful
sweep can also light the nearby actors it hits. A Flame I bow accepts
ordinary arrows and [Arrows of Harming](#arrows-of-harming) I or II.
The potion and the physical hit share one damage calculation. If the
target survives, the fire can continue. Crossbows, unrelated sources
of fire and custom potion mixtures do not start this burn.
The world layer renders the Minecraft fire animation on lit arrows, even
after landing, and on burning Minecraft mobs. NPC fire is sized to a
player's width. This leaves the larger native hitbox intact.

Minecraft runs the fire timer, hit immunity and damage calculation.
Only a confirmed hit on a surviving actor can start dealing burn
damage. A fresh, uninterrupted hit on an unprotected target normally
adds three damage ticks for Fire Aspect I, seven for Fire Aspect II
and four for Flame. The flames follow the actor even when you aim away.
Losing the actor, death, extinguishing in Minecraft or leaving the
session can end the effect early. KCD2 scenery does not catch fire.
Water that exists only in KCD2 may not extinguish the Minecraft effect.

For a disposable two-actor test use
`./scripts/Test-KcdCombat.ps1 -BundleDirectory $bundle -SweepCheck fire`.
Use `-FlameCheck` for a Flame bow and a separate offhand shot into
scenery. Add `-HarmingAmmo` for the same check with Harming II.
Start a fresh Tools world per check.

### Incoming hits and remaining combat limits

The outgoing bridge covers melee, bows, crossbow arrows, thrown tridents and the TNT path above. Incoming native
unarmed, sword, bow and crossbow attacks now reduce real Minecraft health; unarmed hits are also
verified during inventory.
The adapter reads attributed native hit records, normalizes native health loss
to Minecraft's 20-health scale and invokes vanilla damage. Minecraft applies
armor, hurt cooldowns, Creative immunity and its own knockback. Native health is
temporarily maintained as a proxy, with its original health and owned protection
restored on stop. Use `-Combat -Explore` for room to move under knockback.
Outgoing knockback and other persistent effects remain unfinished. Native incoming damage still includes
native armor before Minecraft armor. These values may differ from
vanilla weapon parity. See [incoming source and limits](research/INCOMING-COMBAT.md).
The automated sword check now also verifies owned injury protection, preventing
new native bleeding from continuing after Minecraft stops. Minecraft's projectile
damage/Projectile Protection path is tested separately. Actual native bow and
crossbow hits now pass coupled checks through the production `MissileHit` reader,
including exact source attribution, vanilla arrow damage, adapter cleanup and
continued HUD composition. This is enabled by the normal `-Combat` profile.

The required combat model is free aiming and unrestricted movement. The adapter
owns three source-backed player lock settings during `-Combat`, restoring their
exact baselines on stop or lease expiry. A native hostile-NPC comparison verified
that target lock stayed off while attacks continued; the default settings locked
onto the same enemy. Physical hostile mouse/keyboard acceptance remains separate
from the automated incoming-hit check. NPC AI and attacks remain enabled.

Ordinary nonlethal hits on people suppress the physical collapse.
KCD2 decides how to react to a confirmed assault. Creative sends the same
notices by default. `-NoCreativeRetaliation` skips new notices in Creative
without clearing existing hostility. After KCD2 confirms
health loss, hits above two Minecraft damage points can also display
vanilla damage particles. A rejected hit produces no such burst.
The effect never deals extra damage or forces a combat lock.

Hold right-click to draw a bow and release to fire. Vanilla owns charge,
ammunition, durability, critical arrow damage and embedded-arrow pickup. Inventory
or lost authority cancels the draw without firing; already-fired arrows continue.
Each actual arrow segment queries native scenery and NPC collision. A nearer
Minecraft block or native obstruction wins. NPC damage uses vanilla's actual
impact calculation, attributed to the native player with a missile notice for a surviving human.

When firing a bow or trident in an Elytra glide, Minecraft adds the
player's motion. KCD2 checks the original aim separately and tests the
entire resulting path for obstacles. A charged crossbow uses its own
launch speed. The checks record a first moving frame only when the
projectile lives long enough to draw one.

To throw a trident, hold right-click for at least half a second and release.
A short press or opening inventory cancels the throw. Minecraft owns the weapon,
its wear and Loyalty. After an ordinary hit the trident can fall onto captured
ground for pickup. With Loyalty the returning weapon passes through walls and
can enter your inventory normally. Melee attacks still use left-click.

Press **F** with a trident selected to put it in the offhand. Keep the
main hand empty or select a sword, mace, tool or ordinary non-food item.
A usable block or compatible tool action still takes priority. Loyalty
returns the weapon to a free inventory slot. Select it and press F
again to move it back to your offhand.

A save during flight keeps the projectile. The next session checks the pending
segment again. KCD2 may reject it if the throw is already far from the player
or points away from the current view. If a trace is rejected or flight expires,
the Survival item drops at the last confirmed position. A Creative copy does
not create a free item. The [isolated throw test](PROGRESS.md#thrown-tridents)
uses real Minecraft and simulated host contacts. With a fresh development world open, run
`./scripts/Test-KcdCombat.ps1 -BundleDirectory $bundle -TridentCheck`
for the connected check. It creates a disposable save and one test NPC.
It verifies both Loyalty returns, wear, damage and scenery contact.
The first throw hits the test NPC. After an F swap the second throw
uses the offhand while an iron sword stays selected. The live check
recorded 57 outbound and 101 returning samples beyond the walking area.
The captured trident had 207 pixels
with valid depth outside the sampled area. Both throws returned to the same
slot with one additional point of wear each.

Crossbows use the same native collision path. Hold right-click to charge,
release to load, then right-click again to fire. Releasing a charge never fires
an arrow. Vanilla owns Quick Charge timing, Multishot arrows, ammunition,
durability and the charged item component. Partial loading cancels when inventory
opens or authority is lost. A loaded crossbow remains loaded through inventory
and fires only on a later click. The input path waits for authoritative charge
consumption before accepting another shot. The bridge refuses Piercing
levels above IV, mixed ammunition and oversized loads before firing.

#### Riptide

In Play or Survival, hold a trident with Riptide I, II or III in either
hand. Stand in player-placed water, aim, hold right-click for at least
half a second and release. Aim a little upward for distance. Minecraft
keeps the trident in hand and spends one durability on a Survival launch.
An early release costs nothing. A dry start shows a hint.

Minecraft decides whether you are wet. Rain and rivers drawn by KCD2
alone do not qualify. Use a water bucket for a reliable launch point.
At the edge of mapped terrain you can reach the last safe footing and
slide along the edge. If a second boost would exceed the camera speed
limit, MineCome cancels that cast. A spin can also hit a KCD2 NPC. An actual body
collision, clear path and recent matching positions in both games are
required. Minecraft determines the damage and charges one more point
of durability on contact. A live Survival check hit a KCD2 NPC once,
followed the lunge and rebound, then verified inventory and walking.

Run `./scripts/Test-GameplayRiptide.ps1` to check real Survival launches
in a separate Minecraft world with synthetic terrain and no native NPCs.
Add `-Contact` for an F swap, offhand spin, passive sword check and one
simulated actor on the vanilla damage path.
For a fresh development world, run
`./scripts/Test-KcdCombat.ps1 -BundleDirectory $bundle -RiptideCheck`.
Face level and leave input alone. It loads a new disposable Minecraft
world, sets rain in that world, charges Riptide III and measures a
single impact against a temporary passive NPC three metres ahead.
It checks the landing and control recovery, then removes the target.

#### Offhand flight boosts

While gliding with an Elytra, put firework rockets in your offhand and
right-click with the main hand empty or holding a sword, mace, mining tool
or ordinary non-food item. A compatible block or tool interaction keeps
priority. A bow or crossbow still uses its own input path. The game owns
the projectile, acceleration, durability and Survival inventory changes.

`scripts/Test-GameplayElytra.ps1 -Offhand` checks a Survival glide with
an iron sword, a repeated press, an inventory pause, a natural landing and
a grounded click. The regular check still exercises the main hand.
The [two-game check](#elytra-flight) covers the boost, sound, native
camera and saved glide with a main-hand sword.

## Offhand archery

Press F with a bow or crossbow selected. Keep the main hand empty or
hold a sword, mace, ordinary tool, arrows or a plain non-food item.
For a bow, hold right-click and release to shoot. A crossbow loads
on release and fires on the next click. Press F again to swap the items
back. With a sword and bow equipped, left-click attacks with the sword
when you are not drawing. Right-click draws the bow.

An interactive block, a compatible tool action or a usable main-hand
item takes precedence. Opening a menu or leaving KCD2 cancels a partial
draw without firing. A loaded crossbow keeps its charge. Trident throws
still use the main hand.

The [offhand tests](PROGRESS.md#offhand-archery) exercise both load and
release timing in a disposable Minecraft world. Use either of these
commands from the repository root.

```powershell
& ./scripts/Test-GameplayCombat.ps1 -ProjectileCheck -OffhandRanged
& ./scripts/Test-GameplayCombat.ps1 -CrossbowCheck -OffhandRanged
```

## Crossbow rockets

Put a rocket in your offhand and hold a crossbow in your main hand.
You can also hold the crossbow in your offhand and use main-hand
rockets while aiming into clear air on foot. A main-hand rocket
takes priority during an Elytra glide.
Hold right-click to draw, release to load and right-click again to fire.
Multishot loads three rockets from one item. A star gives the rocket a
damaging burst. Firing at a nearby wall can hurt you in Survival. Plain
rockets stop at a wall until their fuse expires and cause no blast damage.

The bridge checks each segment against native scenery, actors, Minecraft
blocks and captured ground before moving the rocket. Only a crossbow
shot can authorize a burst along its last verified segment. Each star
count from one through seven uses the five-metre vanilla radius. A ray
to the feet or to half-height must be clear in both worlds. KCD2 checks
the actor, cover and maximum possible damage again before applying a hit.
Minecraft handles the fuse, damage, sound and particles. Elytra boosters
stay on their separate vanilla path.

You can switch to a loaded crossbow and fire immediately. Selecting
the same weapon again before Minecraft confirms the shot cannot spend
its charge twice. If you die
after a rocket reaches its target, the pending explosion can finish
across respawn. It cannot award a native hit to your new life.
`Test-GameplayRocketLife.ps1` checks this with a delayed host reply.

`Test-GameplayCrossbowRockets.ps1` covers a loaded shot, a wall, an
occluded target, a plain rocket, duration III and Survival Multishot.
It runs Minecraft with a simulated host. The [connected check](PROGRESS.md#blast-cover-and-paired-firework-damage)
fires a bolt at one KCD2 actor, then loads a single-star rocket from
the offhand. The rocket hits the front of a fresh pair, damages both
actors according to distance, consumes no arrows and costs three points
of durability. Both actors must still be in range and exposed when the
damage is delivered.

A standing NPC no longer shields another NPC from the burst. KCD2 can
report two different colliders for one character. After checking the
character's identity, the bridge tests the rest of the line for real
obstacles, starting just before that collision. This also applies to
Piercing and TNT. Unknown obstacles and stale identities block the ray.

#### Crowded targets

Arrows stuck in a wall remain ordinary pickups. Only the next 16 flight
requests can be on the wire. A larger volley waits at the launch point
until a slot opens. The renderer gives live shots and the fishing line
priority when more than 64 projectiles are nearby. Removing an arrow's
support lets it fall onto a lower block or captured ground. A falling
pickup cannot request another hit on a KCD2 character, including on reload.

`Test-GameplayVolley.ps1` fills a target with 68 server-spawned arrows,
uses a charged crossbow, breaks the target and removes the lower stone
after reopening the same isolated save. The clear-ray responder is local.

#### Piercing

Use a crossbow with Piercing I–IV and line up targets. Level I can damage
two targets, level IV up to five. The arrow may keep flying after the last
damage roll. Minecraft discards it at the next entity. Blocks and scenery
stop the arrow even when it hits an entity in the same tick. Each NPC
can be struck once per arrow. The native side rechecks the same actor,
position and clear line of sight before applying each hit.

The renderer keeps the endpoint of each move Minecraft completed along
a clear segment. KCD2 confirms damage before the bridge requests another
segment. A matching reply can wake the Minecraft server between ticks
to start the next collision check. Position changes stay on the regular
server tick. If the server misses a reply and part of an arrow's last
completed move is still on screen, playback can use that remaining
distance for one extra tick. Launches and longer stalls can still pause.
See the [measured delay replay](PROGRESS.md#drawing-arrows-through-a-late-reply)
and the
[motion checks](PROGRESS.md#arrow-motion-after-a-hit).

`Test-GameplayPiercing.ps1` checks three actual shots, including a two-tick
flight and a working target block shielding a simulated NPC. The
[connected check](PROGRESS.md#piercing-through-two-kcd2-npcs) uses
`Test-KcdCombat.ps1 -BundleDirectory $bundle -PiercingCheck`. One real
Survival arrow struck two KCD2 NPCs on the same tick before hitting
scenery on a later tick. It used one arrow and one durability point.
Levels II–IV still need live coverage.

#### Arrows of Harming

Place an Arrow of Harming in your offhand or keep only those arrows in
your inventory. Fire a bow or load a crossbow as usual. In a world with
commands enabled you can supply Harming II arrows with
`/give @s minecraft:tipped_arrow[minecraft:potion_contents={potion:"minecraft:strong_harming"}] 8`.

A stronger initial hit leaves less for the potion to add. With the
[connected bow check](PROGRESS.md#arrows-of-harming), a hit of 3 became
12. A hit of 10 stayed at 10 in the Minecraft Harming I check. Each
victim of a Piercing shot uses its own hurt cooldown. The standard
one-tick effect runs during the hit so KCD2 can receive the total once.
A [Flame bow](#fire-aspect-and-flame) can also ignite a surviving
target. Its damage over time begins after KCD2 confirms that hit.
Custom mixtures, other effects and spectral outlines have no added
effect on KCD2 characters.

#### Crossbow checks

Automatic crossbow acceptance passes a real KCD2 NPC hit (health 100→60 from
8 vanilla damage), actual scenery collision with 756 arrow colour/depth pixels,
subsequent walking, 181 post-walk HUD composition/reprojection advances and full
save/cleanup. Receipt:
`runtime/evidence/gameplay-kcd-20261114-224156-16f41e30bef641e2ac19dd5eeaabe342/native-combat-verification.json`.
The separate actual-Minecraft fixture passes ordinary loading/firing, partial
cancellation, loaded inventory retention, no-ammunition behavior, and Quick Charge III
with Multishot I. It observes five distinct arrow UUIDs, including three concurrent
arrows, four synthetic scenery contacts and one synthetic NPC contact. Receipt:
`runtime/evidence/gameplay-combat-20261114-224304-bcbbdc1fe7f24cd487b0c8a3ac785abb/verification.json`.
The separate Minecraft fixture uses a [13.5 m target](PROGRESS.md#faster-multishot-flight)
for the last three arrows so that each flies multiple ticks before impact.
Run `./scripts/Test-GameplayCombat.ps1 -CrossbowCheck -DelayedVolley`
to hold a synthetic third-segment reply for at least 65 ms. This
standalone test uses a disposable world. It reports extra samples
during waits across the whole run. Omit `-DelayedVolley` for the control.
The current two-game `-CrossbowCheck` also exercises
[Quick Charge III and Multishot I](PROGRESS.md#multishot-and-hand-changes).
It fires a main-hand bolt at an NPC, loads and fires a single-star
rocket at a pair of NPCs, then uses the Play swap action to fire
an offhand bolt at scenery. A second swap returns the original weapon to
the main hand with its ammunition and wear accounted for. The
three-arrow volley must then land on native scenery.
It checks each projectile's identity, the rendered volley, ammunition,
wear and Survival pickup eligibility. The offhand shot must match the
player and arrow UUID, register a native contact and produce visible
colour and depth after the shaft settles. See the [timing
results](PROGRESS.md#projectile-handoff-and-landing-pixels).
The check supplies gameplay input
directly. It does not measure physical mouse timing.

Enchanted item snapshots compare serialized registry keys across client and
server registries. Cancellation on the same server still verifies the exact
active components.

The server queues the first collision query when vanilla spawns a new
arrow, trident or crossbow rocket. If the reply is ready on its first tick,
that tick can advance immediately. Otherwise the projectile waits at its
last confirmed point. A loaded arrow in a block stays embedded. It never
generates a new launch query just because the world reopened.

Play uses a separate shared-memory channel for projectile traces. Only
one message can be in flight. It carries a single request or up to three
consecutive Multishot traces. The entire reply must match before the next
message can start. Each arrow still needs its own collision result. Damage
and pickups stay separate. The worker can wake on a reply or check again
after four milliseconds. Neither game thread waits on the event.

At shutdown the host saves the last accepted message in `projectiles.json`
and the latest reply, if any, in `host-projectiles.json`. A group is an
ordered JSON array in both files. The fallback file transport sends one
request at a time.

The guest signals the movement worker when a request is ready. The worker
also polls if the signal is unavailable. With the direct camera channel,
Lua can return a projectile or explosion reply using a separate XML file
for each stream. A failed write switches that
stream back to the game log. No action is retried. Incoming NPC damage
and general combat snapshots still use the log.

The camera worker can dispatch traces while waiting for a view update.
Before it starts following the player, it prepares the collision message
parsers in memory. The renderer uses the timestamps of confirmed moves to
smooth the arrow path, including the final segment to a verified scenery
attachment. A confirmed arrow or trident can fly past the walking area.
A Loyalty return follows the original vanilla entity while its owner, UUID
and entity ID still match. Flight remains bounded by loaded chunks and range.
A removed projectile disappears immediately. Slow replies can delay volleys.

Compare `combat.projectiles.recent_traces` in `gameplay-session.json` with
`Combat.Projectiles.Timing.Recent` in `host-movement.json` by sequence.
Guest timings start when a segment enters the queue. `wire_start_ms`
measures its wait behind earlier shots. `received_ms` includes that wait,
host dispatch, native collision and delivery back to the guest.
`wait_ticks` counts ticks that could not advance. The host retains the last
48 replies with separate dispatch and native acknowledgement times.
Use `scripts/Test-GameplayExchange.ps1 -ProjectilesOnly` to check the channel
and `scripts/Test-GameplayDirectCombat.ps1` to exercise the XML replies.

The queue carries 16 flight requests at once. The ordinary flight limits
are 4 metres per segment, 64 metres of cumulative travel and 10 seconds.
Crossbow rockets can travel up to 96 metres to accommodate flight duration III.
Existing embedded arrows retain vanilla aging, save
and pickup. Ordinary and tipped arrows share the same collision path.
The [Harming effect](#arrows-of-harming) works on native NPCs.
Incoming events keep their original source timestamps and identities through
acknowledgement. Earlier checks measured roughly 0.6–1 s of incoming hit delay.
The bridge preserves vanilla hurt cooldowns. Death/respawn discards old-life pending
hits. Native camera recoil keeps its real basis in world rendering/reprojection.

Automated checks use isolated saves and require no manual attack sequence:

```powershell
& './scripts/Test-GameplayCombat.ps1'
# Adds vanilla bow charging/cancellation/ammunition and real arrow pixel checks:
& './scripts/Test-GameplayCombat.ps1' -BowCheck
# Real Minecraft arrows against explicitly synthetic native contacts:
& './scripts/Test-GameplayCombat.ps1' -ProjectileCheck
# Crossbow charging/cancellation/firing and explicitly synthetic native contacts:
& './scripts/Test-GameplayCombat.ps1' -CrossbowCheck
& './scripts/Test-GameplayPiercing.ps1'
# Throw, save during flight, reopen and verify Loyalty and ordinary pickup.
& './scripts/Test-GameplayCombat.ps1' -TridentCheck
# Installed WorldBlocks bundle and a fresh, loaded KCD2 tools world:
& './scripts/Test-KcdCombat.ps1' -BundleDirectory $bundle
# Actual bow arrows against an owned native NPC and real native scenery:
& './scripts/Test-KcdCombat.ps1' -BundleDirectory $bundle -ProjectileCheck
# Actual crossbow arrows against native NPCs and scenery (fresh loaded process):
& './scripts/Test-KcdCombat.ps1' -BundleDirectory $bundle -CrossbowCheck
# Real hostile hits, inventory damage, expanded terrain and continued HUD:
& './scripts/Test-KcdIncomingCombat.ps1' -BundleDirectory $bundle
# Actual native ranged hits (each check requires a fresh loaded native process):
& './scripts/Test-KcdIncomingCombat.ps1' -BundleDirectory $bundle -IncomingWeapon bow
& './scripts/Test-KcdIncomingCombat.ps1' -BundleDirectory $bundle -IncomingWeapon crossbow
# Reverify saved evidence without launching either game:
& './scripts/Test-KcdIncomingCombat.ps1' -VerifyEvidenceDirectory $evidence
```

The standalone check uses real Minecraft attack packets, cooldowns, durability,
armor, inventory and HUD pixels, with explicitly synthetic native actors. The
connected check creates one temporary NPC using the official debug template,
strikes it through the same production bridge, then checks inventory and walking.
It also requires native composition/reprojection to keep advancing after walking,
and verifies the native camera stays horizontally still in inventory. The coupled
check passes on the supported tools build; see [progress evidence](PROGRESS.md).
Its NPC expires automatically within two minutes and is removed on normal or
failed cleanup. This fixture does not establish hostile NPC retaliation or
physical mouse acceptance.

The projectile variant fires at the temporary native NPC, verifies native health
against actual vanilla arrow damage, removes that exact NPC, then fires a short
shot into native scenery. It requires actual arrow colour/depth pixels, inventory
suppression, later walking, continuing native composition and normal cleanup.
After the normal seven shake ticks and at least ten ticks since contact,
`-ProjectileCheck` monitors the isolated nearby arrow for another 2.3 seconds.
It compares the model angles between readbacks, stationary world coordinates
and the shaft's centroid relative to its projected pivot. The optional GPU replay
holds the last Minecraft colour and depth planes fixed at 2560×1440, changes
the subpixel offset and compares both projection paths in the compiled effect.
Use PowerShell 7 from the project root after building the native tests.

```powershell
$record = Get-Content (Join-Path $evidence 'gameplay-session.json') -Raw | ConvertFrom-Json -Depth 80
$shot = $record.fixture.images | Where-Object stage -CEQ 'scenery'
$planes = Join-Path $evidence 'native-combat-scenery-layers.bin'
if ((Get-FileHash $planes).Hash.ToLowerInvariant() -cne $shot.layers_sha256) { throw 'Different replay' }
& './build/native/Release/minecome_world_reprojection_tests.exe' './kcd2/hud/shaders/MineComeWorldHud.fx' --resting-arrow $planes $shot.metadata.world_camera.vertical_fov
```

The binary belongs only in the local evidence directory. This comparison
isolates projection sampling. Camera motion, grass cover and the initial
shaft wobble can legitimately change the picture.
Aim slightly downward before running it so the spawned NPC is targeted through
its torso rather than at the edge of its head.

# MineCome progress — 2027-01-02

## Dialogue portraits, skill checks and the Journal

**In Play.** Press R when Talk appears. Front-facing dialogue shots use
the local Minecraft player's skin, worn gear and gaze. Minecraft uses
the same lighting as its inventory preview. KCD2 keeps its player double
visible until the compositor draws the matching shot. Cuts and expired
frames restore the double. Reverse shots, tutorials and inventory models
stay native. Press I from a standstill in first person, then select
Journal. E still opens Minecraft's inventory. See
[controls and limits](GAMEPLAY_SESSION.md#npc-interactions).

**Live checks in Tachov.** A fresh 1.5.5 tools map used a save lock and
an isolated Minecraft world. KCD2 ran Zdenyek the Mouth's normal dialogue
and quest logic. The test used the native choices and read the resulting
Journal. It never set a quest stage.

**Combined result.** Run `367dfaae9735428fbd3173be0acd276b` used the
Talk signal, native reply buttons and the I shortcut in the same Play
session. Speech (8) failed and Impress (19) succeeded. The diamond-armoured
Minecraft player appeared in dialogue. After a focus change the portrait
returned. The Journal showed one active, tracked task, *The Axe from the
Lake*, its map, the story entry and **Find the axe from the story.**
This checked quest acceptance and the first objective only.

Henry kept his original *Hose joined*. Play supplied one temporary
tunic, removed it for the native inventory and put it back on exit.
KCD2 showed 22 Charisma in the inventory. Both interactions returned
control to Play. The Minecraft hotbar, hand and crosshair came back.
All 5,733 actor samples had matching identities.

**The full run still failed.** About 8.7 seconds after the Journal
closed, the movement guard reported `native_input_or_velocity`. Native
velocity reached 0.282 m/s with identical actual, owned and requested
positions, 100 health and no injury. Actor 12 approached just before
the stop. Its involvement is unconfirmed. Minecraft exited with code 0
but the host failed and the replay checker correctly rejected this run.
The native bar was visible behind the hotbar in the last capture.
HUD cleanup succeeded. Henry kept his original clothing and returned
to 3.25238 Charisma. Both test games closed. All 423 save files
matched the pre-test hashes.

One capture just after the Persuasion tutorial showed the choices
against an empty background. The log shows one poll with no portrait
between shots 2 and 3. The next close-ups showed the armoured player.
The exact duration and cause of the blank image are unknown. The tools
build also logged missing lip-sync animations during native speech.

**Other coverage.** Run `30811cf828894cd2b93f657dc31e8e61` showed
the unarmoured Minecraft player indoors. In
`2a1b003bf6db45bdac5ddf1ea3810cbf` a native tunic needed only temporary
hose. Full diamond gave 22 native Charisma. The Impress choice displayed
19. Speech failed, Impress succeeded and the new objective appeared over
the returning hotbar. KCD2 later showed it in the Journal. The Minecraft
session had already stopped by that point.

Separate native tests covered 11 clothing combinations, including a hat
alone, boots, gambeson and plate. Run `66b9df3404b94bdf9a9dc65909ed0452`
verified the I key and an empty Journal. The offline restart check then
miscounted that menu as a conversation. After separating the counters,
`87bad26b259a4e27a80ee395db576459` verified both handoffs, gear
restoration and a clean restart receipt. Two more Play sessions reused
one live KCD2 process successfully.

**Contact at rest.** A nearby actor's 0.31 m/s push ended the earlier
quest run. Another 0.86 m/s push with no drift ended
`f3015b92200649a999b7d23197985f27`. The stationary contact check now
requires a fresh approach, two matching overlap and separation checks,
limited drift and a 450 ms ceiling. Above 0.8 m/s it also requires close
near-radial contact and a measured closing speed at least as fast as the
push. The 1.5 m/s ceiling still applies. This grants no damage or
navigation permission. Regression tests cover overlapping and missing
boxes, wrong directions, slow approaches and stale samples. The original
logs lacked the smaller box extent and exact timing, so reproducing those
two precise collisions live remains unverified.

**Missing actor identity.** Indoor run
`2ca0eba0657e42b68016aa677dcccace` stopped at sample 4,295. The log
contained 4,296 position updates and 4,295 identity updates. Replaying
the eight-actor records around the gap reproduced the stop. Replaying
the full log after the fix published all 4,295 complete pairs. The
bridge kept 4,294 unchanged, dropped 4,295 and recovered at 4,296.

A position update with no matching identity cannot publish a target,
alter actor history or extend the sample deadline. An independent outfit
change still counts toward cleanup. The bridge rejects mismatched
identities and late replays. Sustained loss still ends Play. The cause
of the missing log line is unknown.

**Inventory load.** In `39284eb560e74cbf925a0e62ae1df8e0`, the
conversation ended normally. A 297 ms heartbeat during the
first inventory open overlapped a combat log rotation. The damage reader stopped
Play at rotation 2,524. The file contained only a clothing change.

The host now marks the exact request dispatched while KCD2 owns input.
One slow heartbeat in that state can advance the log if there is no
incoming hit. The host still checks file integrity and order. The
250 ms limit for timing damage is unchanged. A gap over one second
between reliable timestamps starts a fresh history on the next
hit-free update.

The failed rotation had no saved round-trip measurement. A replay
using the original files and native clocks with the measured heartbeat
duration reproduced the rejection and verified recovery at 2,525.
Regressions cover delayed hits, repeated stalls and later file changes.

**Automated checks.** All 58 Release CTest cases passed. The Java build
passed 1,000 HUD checks and 3,819 protocol checks. Combat, incoming damage,
movement, dialogue, upgrade, launcher, restart and replay checks passed.
[`Test-GameplayDialogueEvidence.ps1`](../scripts/Test-GameplayDialogueEvidence.ps1)
checks a completed session without launching either game. It rejected
ten deliberately invalid cases and five real runs with incomplete
handoffs or failed shutdown checks. It cannot verify the text or
selected tab in the Journal.

## NPC interactions and armour

**Implemented and installed.** Interactive Play adds a localized target name
and R prompt, a native dialogue and trade handoff, armour-based Charisma,
body and clothing hygiene, and an optional Creative retaliation opt-out.
Normal human hits no longer request the collapse reaction. See
[controls and limits](GAMEPLAY_SESSION.md#npc-interactions).

**Built and checked offline.** The Minecraft build, HUD and gameplay world
checks passed. The Release HUD build and 57 CTest cases passed, including
the Lua tests of all 2,744 equipment combinations against the actual table
parts. Simulated combat, movement, dialogue, replay and add-on upgrade checks
passed. Simulated checks do not establish native AI or rendering.

**Both games.** An R press entered a native conversation. The test tailor
showed the Talk prompt, a Lord Capon topic and native trade. A cap cost
8.9 groschen and sold back for 1.2 on the next launch in the same KCD2
process. The temporary outfit was absent from Sell. Two runs resumed
movement, restored five HUD clips, removed the exact temporary items and
effect, saved the guest and passed the restart checks. The second run
read saved diamond on sample one. Ten subsequent server equipment changes
all registered. Diamond read 22 in the shop. Forced dirt set both native
flags despite a zero dirt stat. Both cleared automatically during Play.
Evidence in gameplay runs `c5d7a24f81d54de0b0ccef5f8dae39d9` and
`2709e0cafd5740f5b0c9c868bda7a036`. Only the disposable guest had QA packs.

**Separate native check.** In Troskowitz a struck civilian entered Report.
A nearby guard entered Attack after 2.03 seconds. See retaliation run
`85cff447786645a49513a03903bcf15e`. The full two-game Survival report remains unverified.

**Earlier foreground walk.** Run `54a0661b984645198887e4d176309e85`
kept KCD2 in front for 48 of 48 scripted starts. Median camera age was
15.86 ms and p95 was 21.87 ms. The timed walk had no stopped frames.
These are bridge measurements. They exclude physical key-to-screen latency.

## Walking starts, Survival hits and the January Play stop

### Why Play closed

The 1 January Play run stopped with `native_input_or_velocity`. KCD2
reported a horizontal impulse of 0.46 m/s with no change from the
last written feet, no vertical velocity and full health. Minecraft
saved its chunks and exited normally. KCD2 also exited normally.
A nearby character is a plausible source. The saved proxy alone
cannot prove contact.

The movement check now recognizes a short outward separation while
walking. A fresh sample and a second lookup of the same living actor
must both overlap the player on the same floor. Position error may be
at most 1 cm, horizontal speed 1.5 m/s and vertical speed 0.5 m/s.
The allowance expires after 450 ms and grants no damage acknowledgement.
In a live KCD2 fixture, replaying the logged impulse failed away from
the test actor and passed on contact. The original shove was simulated.

### Sword swings and neutral actors

A fresh attack on a known obstruction or a miss now swings the hand.
A quick Survival release retires an unsent mining plan on that edge.
A new press cannot sustain the previous plan. A valid, fresh view more
than 35 cm behind the player's eye can animate a miss without giving
either position authority to mine. Menu and freshness checks still apply.

Real Minecraft fixtures with a simulated host covered two combat misses
and three sword taps. The third tap reproduced `eye_disagrees` with a
40 cm gap before the fix. Afterward, the stone tap, obstructed third-person
tap and displaced tap all swung. None wore the sword or started a late
break. A pickaxe still mined the stone and produced one drop.

After a nonlethal hit the bridge tells the struck actor who hit it.
KCD2 chooses how to respond. The old melee path took 35 HP from a
neutral civilian who stayed passive for ten seconds. With the fix,
both a civilian and a guard entered `crime_interruptAttack` after
one strike in separate KCD2 checks. Repeating the request caused no
second injury. The camera stayed unlocked. These checks used owned
test actors and the production damage path. They did not establish
that a witness will summon guards. See the [native reaction evidence](research/KCD-COMBAT.md#provoking-a-neutral-npc-2027-01-01).

### First movement and walking pace

After an idle period, a server-confirmed departure can share a camera
request using time saved by previous late dispatches. One unsent
stationary heartbeat may yield to the new position. The previous
response still has to finish. There is no extra request, new lease
or prediction. A verified first-person eye follows the fraction of
a stride that KCD2 has already applied, including after one skipped
idle update. This can avoid a full frame of camera wait.

Both coupled runs kept KCD2 in front for all 48 starts. Each sample
runs from a scripted press in Minecraft until the guest sees the
changed KCD2 camera. Hardware input and monitor scan-out are excluded.

| Build in the live run | Median | p95 | Timed walk | Camera speed variation | Stopped frames (feet / camera) |
| --- | ---: | ---: | ---: | ---: | ---: |
| First camera change | 17.64 ms | 28.96 ms | 29.95 m over 772 frames | 8.72% RMS | 0 / 0 |
| Skipped idle update handled | 21.55 ms | 37.18 ms | 30.00 m over 624 frames | 5.65% RMS | 0 / 0 |

The previous comparison measured 24.47 ms. The two newer walks ran
at approximately 109 and 88 native FPS. Different frame rates and
system load limit comparisons. The second run completed 44 paired
writes and 44 same-callback camera updates. Every paired sample used
the intended pose and moved the camera by 13–22 mm. One 62.54 ms
guest reading included a smaller initial movement below the test's
axis threshold. Native movement was visible in the reply at 18 ms.

There is no further whole native callback to remove on those 44
starts. Even making the other four instantaneous would leave a
19.66 ms median with the paired readings fixed. This bound applies
only to this recording. The game frame schedule, server, worker and
guest can all affect input latency. Future measured starts include
the scheduling window in `ViewTiming.Pose.first_steps[].window`.
The original recordings cannot uniquely identify each missed pairing.

In the first run, four previous view requests were sent between
server capture of the new position and its first host poll. There
were none in the second. Capture can precede publication, so the
earlier four positions may not yet have been readable. In the
second run, 9 of 13 poll waits of at least 6 ms overlapped a prior
request. Those overlaps accounted for 90 of the 178 total ms from
capture to poll across 48 starts, measured at millisecond resolution.

Two short downhill steps could produce a burst on landing. Lua now
preserves the previous horizontal pace for an aligned, adjacent
second gravity step with a confirmed landing. On 31 recorded walks
replayed through Lua with simulated bindings (9,736 frames), RMS speed
variation fell from 11.63% to 9.15%. Frames below 2.6 m/s fell from
120 to 79, and those above 5.85 m/s from 46 to 15. Estimated average
following distance expressed as time increased from 64.4 to 66.2 ms.
This is the steady walking tradeoff, separate from starting delay.

A repeated position during a long frame can slow a confirmed step
prematurely. The remaining distance now eases to the same endpoint.
At 50 FPS the speed on the affected frame increased from 1.68 m/s
to over 2.6 m/s without extending the original deadline. Across 270
simulated schedules the change removed all 41 slow frames in the
30–60 FPS group. The 75, 90, 120 and 144 FPS groups kept their
existing scores. In another 264 simulations with uneven frame times,
slow frames fell from 92 to 50. These compare just the last change,
using the same 2.6 m/s threshold.

All 10 remaining stationary frames in replay had reached their last
confirmed target. That target was already 111–190 ms old. Seven came
from one overloaded run. Continuing past it would require a new
accepted position or movement prediction. Keep the 100 ms limit.

The camera worker now builds bounded console batches in one pass
when they fit and validates simple combat heartbeats without a second
JSON parser. In isolated measurements the typical batch preparation
fell from 86 to 12 µs and a fresh idle combat read from 1.44 to
0.44 ms. Play also validates hits, burn and damage acknowledgements.
The exploration test runs without combat, so its timings cannot
measure the gain from the combat parser.

The Java build and HUD tests, 55 native and integration tests, and
580 host checks passed. The final host, landing and slow-frame changes
were checked after the two foreground runs. The latest Minecraft
fixtures used a simulated host. A later KCD2 launch stayed in the
background and was closed before the two games were paired.

## Walking and terrain

### Play session and terrain

The 30 December Play session stopped on a native velocity check. The
feet matched the last write, but KCD2 reported 1.02 m/s sideways
near a fallen NPC. Minecraft saved and exited cleanly. A disposable
KCD2 world reproduced the rejection. Two passes of 83 poses each
then completed and restored control. The original save stayed closed.

The new contact check requires a recent owned walk, full health and
both sampled and current bounds of the same dead actor. It expires
within 450 ms. It cannot authorize a new position or an attack.

Seven missing terrain tiles behind repeated prompts were holes in the
terrain mask. With scenery enabled, the sampler can use a single static
floor hit at the exact missing point near the median height of nearby
ground. Unverified gaps still block travel. Brief waits are quiet.
The next tile can start as soon as its predecessor is acknowledged.
KCD2 captured all seven tiles and one control. Java reopened all 499 tiles
using a copy of the 491-tile index. It verified 512 cell centres and 168 seam
crossings. Of these, 120 approached the missing tiles from previously
known terrain. The same walking, Creative and Elytra checks now admit
all 120 approaches and still block all 88 tested unknown crossings.

### Movement timing

A slow run had 108.4 ms median camera return across its first 30
starts. Minecraft moved in 5.6 ms. Long KCD2 frames kept an idle
request in flight on every press. The earlier capture cannot identify
the source of the frame drop. Limiting KCD2 to 30 FPS reproduced the
delay. Leaving an interruptible gap reduced median overlap with
the previous request from 14 to 2 ms over 24 comparable starts.

New presses can wake a host wait. The hidden client spends its short
frame burst earlier, and a camera showing real movement can wake a
frame after the burst. The server still runs at 20 Hz. The bridge can
carry a shallow descent across a change of ground flag at the same feet.

Lua paces short echoes and uneven steps to confirmed feet within
100 ms. A single rise above 30 cm needs the server's `terrain_rise`
flag, two measured supports and the player's actual step height
(Yarn 1.21.1 `Entity.adjustMovementForCollisions`, `LivingEntity.getStepHeight`).
It never changes velocity or authorizes movement.

The server can now report a step over 30 cm as soon as it has accepted
both feet on measured supports. A remote terrain append can overlap
the step if the original region still covers it. For interpolation only,
the preceding measured contact can explain one aligned, grounded stride
across a drop of at most 5 mm. The height must still match that contact.
This reduced one recorded uphill peak from 7.92 to 5.49 m/s in replay.

On the same uneven route, 48 scripted starts before and after the
changes measured 30.9 to 25.8 ms median camera return and 45.6 to
31.7 ms p95. Speed variation fell from 26.9% to 6.0% RMS across the
timed walk. One of 174 frames stopped before the changes and none
afterward. A longer test measured 24.2 ms median across 48 starts and
no stationary player or camera frame over 30.1 m (693 frames).
The interval is from a scripted press in Minecraft to the changed KCD2
camera seen by the guest frame. It excludes physical input and scan-out.

The 30 FPS test confirmed two rises, including one during a terrain
handoff. Speed variation fell from 10.55% to 6.26% across 213 frames.
At 30 FPS the first 24 camera returns improved from 101.8 to 69.7 ms
median. The test restored the original frame rate limit.

During a fresh launch, KCD2 wrote camera sample 1 in 22 ms but
the worker timed out before the first pose. A 335 ms delay in the
reader reproduced it. The worker can now discard that one stale
sample and request a fresh view if the file was on time and both
ends recorded no movement. It never republishes the old frame,
resends the original command, or extends a movement deadline.

A late uphill step can leave only a few millimetres of confirmed travel
before the next update. During uneven delivery the bridge reserves more
of an uphill step while less than half a stride remains. A regression
test using the measured intervals raised the slowest frame from 0.34 to
1.00 m/s with the same peak. Replaying 27 prior routes reduced frames
below 2.6 m/s from 92 to 86 out of 7,238. The estimated average lag
during continuous walking rose by 0.35 ms. Three longer gaps in older
traces still exhausted all 100 ms of confirmed movement.

### Pauses during a session

A background transition compressed four regular walking steps.
A frame timing replay reduced the peak from 9.23 to 6.22 m/s.
A second trace with only one host frame per arrival fell from
9.07 to 5.52 m/s. Both keep the original 100 ms deadline.

During a later ascent an HTTP timeout coincided with a 486 ms gap in
system sampling. The matching reply was on disk after 98 ms. A late
worker now discards the old camera and requires a new validated pose.
It accepts only a proved, timely pose and view pair. It never repeats
a command. Long interruptions can still stop a session.

A deliberate delay after KCD2 received a Creative ascent reproduced a
lost Space hold. The movement controls now release while the camera is
stale. Continuous input can resume only within the original key lease,
on a fresh camera and server observation. The test checks the current
view before each tick. Yarn 1.21.1 `ClientPlayerEntity.tickMovement`
and `KeyboardInput.tick` read and replace the prior jump and walking
levels. Preserving those levels for a resumed hold avoids a double tap.

KCD2 wrote a matching reply in 8 ms. The test worker saw it at 338 ms.
One camera interruption paused and resumed a held ascent exactly once.
The 80.6 m trip completed with no terrain hints or stationary frames
during the measured walk. Minecraft exited normally.

### Window focus

A live run with no test cap switched focus between starts 19 and 20.
With KCD2 in front the median camera return was 23.23 ms. The
remaining 29 starts took 74.65 ms median. The guest still moved in
about 2 ms. KCD2 then ran at 27.4 FPS while median GPU use dropped
from 99% to 37%. A separate background run had 69.39 ms median return
and 27.3 FPS. Both walks covered over 30 m with zero stationary frames.
Each full trip paused twice for terrain, resumed twice and showed no
terrain prompts. Neither hidden Minecraft window gained focus.

A separate 48-start foreground run measured 24.47 ms median, 30.07 ms
p95 and no stopped frames in 688 over 30.05 m. This was before the
last uphill reserve adjustment, which leaves the start path unchanged.
The 35–36 ms background cadence closely matches the December slowdown.
That earlier recording lacks focus evidence, so its cause is uncertain.

The scripted test now labels a matched start at dispatch with
`target_foreground`. It only reads a Boolean. A worker test and replay
of all three sets verified the breakdown. Older logs remain readable.
Normal Play still suspends input when KCD2 loses focus. The test uses
scripted movement to exercise the background path.

### Other checks

The 60-block courtyard reached 236°/s during turns, with KCD2 at
107.5 FPS and Minecraft at 63.7 frames/s. Offline replay of four
colour/depth sets measured at least 99.58% overlap, under 0.47 px
centroid error and no foreground leaks. A separate live HUD check
completed a rocket-boosted Elytra shot, inventory pause, perspective
change, fall damage and a walk after landing. No stationary frames
occurred during 48.8 m of measured flight.

An automatic Play launch in a disposable world recorded 971 new
composited and reprojected frames over ten seconds. It saved, released
controls and restored the native HUD, equipment and crosshair.

The Java build and HUD tests, 55 Release CTest cases, mapped exchange,
538 host checks and 48 terrain checks passed. Standalone Minecraft
passed 48 starts and a terrain save and reopen. The supported game
build, installed native bundle and saved terrain format are unchanged.

## Gliding shots and hit reactions

Minecraft's bow adds the airborne shooter's velocity to the shot. A
boosted shot could exceed the bridge's old 4 m range per tick and stop
the whole session. The bridge now validates both velocities and checks
the full path in KCD2. Only a verified gliding launch gets that range.
An invalid segment retires one flight. It cannot authorize damage,
shorten a ray, or leave a duplicate trident.

**Source.** Pinned Yarn 1.21.1+build.3 bytecode in
`runtime/evidence/airborne-combat-20261230-1646` confirms the inherited
velocity in `ProjectileEntity` lines 345–364, the calls from `BowItem`
126 and `TridentItem` 144, and the separate overload in `CrossbowItem`
270. `ServerWorld` 1584–1606, `PersistentProjectileEntity` 246–249,
`ArrowEntity` 121–159 and `SpectralArrowEntity` 46–70 support the
same-tick continuation. The server resumes only a first arrow tick
already stopped at the collision gate. A changed owner, age, position,
velocity, world or segment prevents the continuation. Every collision
still needs its own KCD2 receipt.

**Hit feedback.** The existing KCD2 damage call already requested hit
reactions. After confirmed health loss the bridge also restores the
vanilla damage particles that the invisible combat target masked.
`PlayerEntity.attack` lines 1246–1300 supply the damage threshold and
particle count. Each victim gets its own check. No extra damage, forced
knockdown or camera lock is added.

The disposable target test compares head and chest positions relative
to the actor's root against 16 idle samples. It uses the documented
`GetBonePos` binding and the installed male skeleton. Native animation
depends on actor state. In both games a diamond sword took health from
100 to 65, a Harming arrow to 40 and a crossbow bolt to 50. Distinct
motion first registered at 48, 42 and 43 ms respectively after damage.
The Minecraft layer rendered three, six and five damage indicators
respectively. Sweeping Edge and Piercing each hit two targets once.

On a repeat bow run the target's head and chest moved beyond the
idle threshold 48 ms after the health drop. The KCD2 window showed the
recoil and a burst of six indicators. The separate shot into scenery
first drew at 33.6 ms and passed 35 rest samples over 2.31 seconds.
A Loyalty trident also hit the actor and then scenery in two throws,
with the weapon returned and no duplicate drops.

**Movement.** The server can forward an accepted glide ahead of its
tick-end echo. The terrain reader looks farther along sustained travel.
KCD2 now paces repeated or combined steps using only confirmed positions.
The optional frame sampler reads the player and camera directly on the
game thread. In separate connected runs on the same downhill route,
stalled camera frames fell from five of 161 to zero of 195. On a route
25 degrees south of east, the count fell from 16 of 198 to two of 202.
On the opposite diagonal a packet flagged the player as falling without
changing the feet. Finishing the in-progress stride over that transition
reduced four stalled frames out of 190 to zero out of 192.

Two final passes over the southern slope had zero of 202 and one of
199 stalled frames. The 9.4 ms pause occurred during a 118 ms gap
between native updates. Interpolation ends within 100 ms and the player
stops at the last accepted position. Speed can vary on uneven ground.

**Starting from rest.** Each pass also had 48 scripted movement starts.
The first had a median of 93.9 ms from the input edge to the camera
return. Native sampling intervals were about 36 ms during the first
30 starts. The cause of this slow interval is unconfirmed. In the
repeat with KCD2 in front throughout, Minecraft started moving at a
median of 5.5 ms. The camera returned at 30.0 ms median and 39.7 ms
at the 95th percentile. These timings end before display presentation.
movement past an accepted point.

**Build and offline tests.** JDK 24 and Gradle offline passed 3,628
combat, 56,042 movement, 152 world and 881 HUD checks. All 54
Release CTest targets passed. The PowerShell checks covered 538
projectile cases, 477 movement cases, 41 terrain cases, 20 hit
verification cases, the combat channel and Windows shared memory
with the Java guest. Offline interpolation tests used a measured
8.75 mm scenery contact, where vanilla's 5 cm shaft adjustment can
otherwise look like a backwards hop. Connected shots verified a
stable landing. That exact near-contact case was replayed offline.

**Standalone Minecraft.** A separate save and reopen test resumed an
active Elytra glide with the same player and position, then landed
and saved on the ground.

**Connected tests on 30 December 2026.** In a clean Play instance the
player spawned on the ground with empty inventory. Ordinary Play
reopens the last world and can resume a saved glide. No default kit,
staged flight or build is injected by the launcher.

A Survival bow fired under rocket boost reached 4.62 m in one tick.
KCD2 checked four segments, the arrow stuck in scenery, 13 intermediate
samples rendered, and the player landed and walked again. The 62 flight
steps were accepted without terrain, boundary or speed holds. The KCD2
camera covered 46.6 m in the measured portion of the glide with no
stalled frames out of 126. Repeated runs can still see variation.
One earlier run hit a tools timeout after landing. The next runs
finished normally. Timeouts still stop the session safely.

A first boosted shot took 85.5 ms from scripted release to the first
moving Minecraft draw before class preparation and 50.5 and 57.2 ms in
two later runs. The corresponding Piercing runs went from 165.8 to
122.2 to 84.2 ms. Once the native reply reached Minecraft, the last
two Piercing runs took 41.5 and 0.38 ms respectively to use it. These
are individual samples. They exclude physical input and presentation
delay. The game threads and local tools requests still affect timing.

## Flame with Arrows of Harming

A Flame I bow can now ignite a KCD2 target with a standard Arrow of
Harming I or II. Minecraft still applies its own hit cooldown and potion
logic. Keeping both effects on the same confirmed projectile lets KCD2
receive the initial damage once. Later fire ticks require a surviving
target and the original native damage receipt. Custom mixtures and
burning arrows from unrelated sources gain no new fire permission.

The JDK 24 build passed 3,500 combat checks, 152 world checks and 881
HUD checks. The connected Survival test used the launcher's shared
memory channel. A partial draw with Harming II dealt 3 physical damage
and 9 potion damage. KCD2 recorded one hit from 100 to 40 and four
separate fire ticks down to 20. The shot consumed one arrow and one
point of durability. The fire layer covered 49,255 depth-tested pixels.
An independent offhand shot landed on scenery with 8,543 visible pixels.
Inventory suppression, walking, save and cleanup passed. The original
recording passed twice and all 38 changed copies failed verification.

A separate run through the file bridge retained the ordinary Flame
result of 100 → 85 → 65, with zero potion damage. Both original replays
passed and 30 modified recordings failed. These are scripted Survival
tests in fresh worlds. The combined live test covers Harming II. Level I
uses the same implementation with its own vanilla effect and amplifier.
Local records are in `runtime/evidence/flight-reply-20261230-1540/FLAME.md`.

## Timing projectile replies

The worker checks the same reply fields for direct XML and log fallback,
including duplicate names inside arrays. It uses the compiled reader for
the segment projection, normals and Piercing tolerances. The worker
prepares the single-arrow publish path in memory before entering play.
The first sample is retained separately from the latest 48. Correlate
each request by sequence. A volley has one publication timestamp for
every member, taken before writing diagnostic copies.

Three fresh processes per version handled 100 steps each, first with
one arrow and then groups of three. The benchmark included decoding the
guest request, reading the XML, validating the answer and publishing to
an in-memory test sink. Median times fell from 1.30 to 0.95 ms for
singles and 3.48 to 2.12 ms for groups. The comparison excludes KCD2
frame time and transport. All 313 recorded XML and log replies matched
after decoding. The PowerShell fixtures passed 525 projectile checks,
472 movement checks and 160 simulated direct shots with 161 blast replies.

In connected Survival, the two crossbow runs each completed 64 traces
without waiting mid-flight. The newer run used 37 direct replies,
including 15 volleys. A three-arrow launch checked at 9.6–10.0 ms and
received its reply at 30.7–31.2 ms. All three waited one tick before
moving. The median of the latest 48 replies was 29.2 ms, close to the
earlier 29.3 ms. The faster host work does not remove the game-frame
wait. KCD2 used both camera matrices on 2,348/2,348 reprojected frames.

The close bow repeat at 3.86 m had 17 tracking corrections and no
rotation or position change over 140 settled draws. All 35 matched
samples contained the shaft over 2.348 seconds. Relative variation
stayed below 0.22 source pixels per axis. Replaying the captured image
through the compiled shader changed up to 552 or 540 pixels with the
old projection, and zero with the new one.
A separate Piercing I bolt damaged two NPCs from 100 to 40 each, then
landed. It waited one tick for damage confirmation. The real inventory,
weapon wear, movement and session cleanup checks passed. See
`runtime/evidence/flight-reply-20261230-1540/TIMING.md`.

## Resting arrows

Two effects moved an embedded shaft after its normal seven shake ticks.
KCD2's 1707×960 scene used projection samples that spanned 1.36 horizontal
and 1.33 vertical display pixels at 2560×1440. Reapplying that shift to
Minecraft after temporal resolve made the shaft jump against the ground.
The compositor now reads `CV_ProjMatrUnjittered` as well as `CV_ProjMatr`
from the same reflected camera buffer. The former positions colour. Their
signed difference offsets the depth lookup. Both translated and shared-eye
paths retain sharp point sampling, true camera movement and off-axis lenses.

A separate recurring change of 0.79° survived this fix. The mapped 1.21.1
`EntityTrackerEntry.tick` rounds rotation at 412–438 and sends both angles
even for arrows at 723–763. `PersistentProjectileEntity.updateTrackedPositionAndAngles`
sets rotation at byte 13. Correcting the previous angle on the client tick
alone still allowed a 0.50° jump between ticks. A return injection now
restores both ends of the angle interpolation for a settled local shot.
The integrated server owns the pose. This leaves launch, active shake,
falling, pickup and return behavior with the existing paths.

The connected Survival bow check passed at 3.89 m. Seventeen incoming
rotations were corrected. All 140 measured draws held exactly the same
angles. All 36 colour/depth samples over 2.342 seconds had visible pixels,
unchanged world coordinates and less than 0.20 source pixels of relative
centroid variation per axis. KCD2 matched the display lens on 1,922/1,922
reprojected frames. The native NPC hit, offhand scenery shot, inventory,
later walking and shutdown passed. The shaft and Minecraft HUD were
visible in the host window with native vitals and reticle hidden.

The [compiled effect replay](GAMEPLAY_SESSION.md) held the actual guest
image and depth fixed across four sampling offsets. Before correction,
548 pixels changed with a shared eye and 539 after translation. Both
counts fell to zero. A separate 2.88 m capture changed 831 and 761 pixels
before correction and zero after. Grass, camera sway and moving geometry
can still change visible coverage in play.

The renderer pair upgrades together with verified backups and rollback.
The new bundle uses the existing proxy and settings. Local evidence is in
`runtime/evidence/flight-reply-20261230-1540/RESULTS.md`.

## Fire Aspect and Flame against KCD2 NPCs

The sword and bow bridges now carry confirmed ignitions. Fire Aspect I
and II use the mapped 1.21.1 sword post-attack callbacks. Flame I uses
a burning ordinary arrow and the actual bow. Minecraft owns the fire
counter, immunity and damage. A confirmed hit on a living actor enables
its own timer, including individual sweep targets. Each accepted damage
tick needs the original attack or projectile, a fresh actor sample and a
shorter remaining burn time. KCD2 rechecks identity and health for each
tick. An uncertain result is never retried as a new hit.

The first bow run stopped before activation after a 514 ms gap in KCD2
updates. The 400 ms movement limit stayed in place. The retry applied
all four burn ticks but the visual check caught a missing effect.
`LivingEntity.updatePotionVisibility` had cleared the proxy's invisible
flag on the first tick. The proxy now stays invisible. The world layer
uses the original `EntityRenderDispatcher.renderFire` at the model
position for NPCs, projectiles and mobs. The NPC effect is limited to
player width so a wide collision box cannot fill the view.

The Minecraft build, combat, projectile, blast, incoming, movement
and 54 native checks passed. A standalone Survival save kept the same
cow across restart. The sword hit took it from 10 to 3 HP and showed
flames, sweep and damage particles. Fresh connected Tools worlds used
scripted guest controls, temporary actors and disposable saves.

The Flame bow took a 100 HP actor to 85, then 65 after four damage
ticks. The second arrow burned on scenery with 10,952 depth pixels.
The live KCD2 window showed the smaller effect on the actor and the
arrow after landing.

One Fire Aspect II sweep took two actors from 100 HP each to 65 and
95, followed by seven ticks each, ending at 30 and 60. No extra damage
appeared through the expiry check. Both flames were visible together
in the KCD2 window.

Both sessions passed the saved evidence checks. The verifiers rejected
42 altered bow records, 35 altered sword burn records and 23 altered
sweep records. The checks included ammo or wear, walking, inventory
suppression, saving and cleanup. Physical controls, Fire Aspect I against a native NPC and
extinguishing in host-only water were outside those connected checks.
No KCD2 scenery burns. Local results are in
`runtime/evidence/enchantment-fire-20261230-1500/RESULTS.md`.

## Sword sweeps against KCD2 NPCs

A vanilla sword swing aimed at a KCD2 actor now carries up to seven
additional damage measurements in the same request. The two calls in
the mapped 1.21.1 `PlayerEntity.attack` at offsets 458 and 803 share
one attack context. Minecraft owns cooldown, Sweeping Edge, armour,
hit immunity and wear. Minecraft collision and KCD2 scenery can block a
secondary. KCD2 rechecks each actor independently before changing health.

The Java build, PowerShell host checks and native tests passed. The
first connected check saw the second actor as cover. Using the same
actor-first scenery check as explosions fixed it. A simulated wall in
the final 1% of that ray still prevented damage. The Lua tests include
seven secondaries, lethal hits, identity changes and uncertain readback.

Two fresh KCD2 Tools sessions with real Survival saves passed. Both
started with two 100 HP actors. The plain diamond sword left 65 and 95,
and Sweeping Edge III left 65 and 68.75. Each cost one durability point,
kept inventory movement suppressed, resumed walking, saved and removed
the pair. The verifier accepted both originals and rejected 23 altered variants of each.
The tests used scripted guest controls. Seven simultaneous secondary
hits and physical mouse input were outside the connected checks.
See `runtime/evidence/sword-sweep-20261230-1444/RESULTS.md` locally.

## Drawing arrows through a late reply

When a server tick actually waits for a follow-up arrow check or a
Piercing confirmation, the renderer can distribute the unseen remainder
of the previous confirmed step over that extra tick. It never reverses
an already displayed position, extrapolates past the verified endpoint,
or renews the budget on another miss. The normal clock and collision,
damage and pickup decisions are unchanged. There is no extra path to
show on launch, after reaching an endpoint or during a longer stall.

The full Minecraft build passed. Interpolation checks replayed a
recorded 66.71 ms reply at five frame rates across 40 phase offsets.
The real Minecraft standalone control took 425 ms for three arrows
travelling 13.5 m. With one delayed synthetic reply it took 508 ms,
including an 83 ms hold. Both finished all five segments per arrow.
Nine altered receipts failed the timing checks.

A fresh two-game Survival crossbow check recorded 64 traces, 37 mapped
request/reply pairs and zero rejections. All three Multishot launches
were ready by the first poll. Two later replies each cost all three
arrows a tick. Over the whole check, the renderer submitted 202 moving
samples including 21 during seven follow-up waits. The offhand arrow,
all three volley contacts, both rocket targets, inventory, walking and
shutdown passed. The settled offhand shaft had four colour/depth pixels.
One of six samples during the landing lacked a qualifying pixel.
These are renderer and server counts. Individual appearances on the
monitor and perceived latency were not measured.

See `runtime/evidence/confirmed-motion-20261230-1435/RESULTS.md`.

## Projectile handoff and landing pixels

The projectile I/O worker releases the mapping after signalling the host.
It waits for the reply event or the existing bounded poll. Busy and empty
reads are counted separately. The worker now checks each JSON document
once, including batched arrows. It still checks every field, trajectory,
grant and replay before publication. The file fallback retains its own
repeat checks. Integer tokens accept exact values such as `1.0` and
reject rounded fractions and underflow.

Across three alternating pairs of 100 synthetic packets per case, median
host processing fell from 2.13 to 0.86 ms for one clear ray and 6.96 to
2.20 ms for three. These include both directions on the host. They exclude
Minecraft, KCD2 and the actual transport.

The first connected crossbow check hit scenery but its single capture
had no qualifying world pixels. The revised check matches the owner and
arrow UUID, observes the shake and requires real colour and depth in a
frame captured after at least ten further server ticks. A fresh Survival
run passed all six landing samples, the NPC shot, both rocket targets and
all three Multishot impacts. The volley took 1.043 s. One 66.7 ms group
response cost all three shafts a tick on segment five. The separate
Piercing I and Harming II run reduced two KCD2 actors from 100 to 40 each
and landed on scenery. It recorded two launch waits, one impact wait and
zero waits over the next 13 traces. Neither run observed lock contention.
Both resumed walking and saved. These checks use scripted input.

Results and limits are in
`runtime/evidence/flight-timing-20261230-1414/RESULTS.md`.

## Riding a minecart in KCD2

A fresh two-game Survival check laid six blocks, including two powered
rails, placed a single cart, boarded, drove 3.01 m north, dismounted
with Shift and walked 0.857 m back. The KCD2 camera's horizontal travel
matched the server within 0.31 mm for the ride and 2.82 mm for the walk.
The comparison measures displacement after settling. It excludes latency.
The server reported 76 mounted ticks. The world layer submitted the cart
in 358 frames. Native counters recorded 482 compositions and reprojections.
The HUD, camera and controls were released and the world saved on foot.

The first verifier expected a number for the perspective name and included
the boarding offset in the ride. The corrected script checks FIRST_PERSON
and accounts for the move from the origin to the starting rail. It accepted
the original run and rejected 34 altered copies. The normal and edge
standalone rides also passed, including stopping aboard and opening the
save again. Physical keys, longer rides, slopes and every camera angle
remain unverified. See `runtime/evidence/ride-connected-20261230-1407/RESULTS.md`.

The ride and trading checks share HUD restoration checks. Two older
trade captures passed. A PowerShell 5 launch now also forwards a crossbow
rocket's fixture ID to PowerShell 7.

## Arrows of Harming

A bow or crossbow can fire Harming I and II arrows at KCD2 NPCs.
Minecraft's physical hit must succeed. For a standard Arrow of Harming,
the proxy runs the one-tick Instant Damage effect while it can still
identify that arrow, shooter and victim. This can bring the potion
effect forward by one victim tick. Vanilla processes both damage calls
and its hurt cooldown. KCD2 receives one measured health change for
each confirmed victim. No other magic source gains permission to
damage an NPC. Normal Minecraft targets use their original hit path.

* Three Minecraft shots with scripted collision replies gave ordinary
  hits of 10 and 8, three Harming II hits of 12 and a Harming I hit of
  10. Two walls stopped arrows and the vanilla target block emitted power.
* A partial bow draw dealt 3 physical and 9 additional damage in the
  two-game check. One NPC went from 100 to 40. The offhand follow-up
  landed in scenery without a second damage message.
* One Survival Piercing I shot through two real KCD2 NPCs used one
  tipped arrow and one durability point. Both went from 100 to 40.
  The two physical rolls totalled 16 and Harming II added 8 across the
  pair. The bolt reached scenery. Both tests passed inventory, walking,
  save and cleanup. The Piercing test rejected 20 altered records.

Other potion effects, custom mixtures and spectral outlines on KCD2
actors remain outside this implementation. See the local
`runtime/evidence/harming-20261230-1353/RESULTS.md` for the run IDs.

## Arrow motion after a hit

A Piercing hit used to drop the completed movement sample while the
bridge waited for damage confirmation. This could also invalidate the
next landing path. The renderer keeps that endpoint only when Minecraft
reaches the end of the checked segment. The next sweep still waits for
KCD2 to acknowledge the impact. A matching reply can wake the integrated
server before the next tick. The server owns the arrow and all movement.

The host now exercises the impact, Piercing and second Multishot packets
in memory during startup. Across six alternating fresh PowerShell
processes per version, median setup rose from 229 to 322 ms. Median
processing of the first two-target trace and impact fell from 46.3
to 9.4 ms. Those figures exclude both games and transport.

* Three real Minecraft shots against the test peer passed, including a
  two-segment flight into a wall. The guest recorded a completed move
  through the targets and three landing samples.
* One live Piercing I shot hit two KCD2 NPCs, leaving 65 and 60 health.
  The first reply took 58 ms. The shot waited one tick for the first
  trace and one for damage confirmation. The remaining traces needed
  no extra tick. The renderer counted 40 intermediate samples and three
  at landing. All 15 direct replies arrived and both actors were removed.
* The connected crossbow run had 64 traces. All three Multishot arrows
  waited at launch, then landed within 990 ms without another wait.
  A rocket damaged both NPCs in line. Both live runs passed inventory,
  walking, cleanup and save. Timing varies with frame load. These
  scripted checks do not measure perceived smoothness.

Local measurements and run IDs are in
`runtime/evidence/arrow-motion-20261230-1344/RESULTS.md`.

## Blast cover and paired firework damage

One KCD2 character could shield another from crossbow rockets. Two
runs reproduced this. Even with `ent_living` removed, the front NPC
blocked both samples for the rear one. The same rays with neither
actor present were clear. A live mask comparison identified the same
NPC's independent collider. Removing that entire class would also hide
unrelated objects. The bridge rechecks from 1 mm before the hit with
the verified body as first exclusion. Repeated bodies, invalid handles,
unknown objects and exhausted attempts remain opaque. This also protects
the clear portion of a Piercing sweep and TNT visibility samples.

The new `-CrossbowCheck` passed with real Minecraft and KCD2. One
single-star firework made one contact. It dealt 5.484 and 4.870
Minecraft damage, changing KCD2 health from 100 to 72.58 and 75.65.
Both results matched their independent distance calculations. The
rest of the session covered a separate arrow victim, offhand shooting,
potion use, three Multishot landings, inventory, walking and normal
shutdown. The fifth Multishot segment waited an extra tick. All shots
landed. Replay rejected 11 altered firework records.

Lua coverage includes secondary colliders, an intervening solid wall,
cover changing before damage, replacement entities, malformed masks
and repeated hits. The host passed 118 blast checks. Inputs were
scripted. The wall regression used simulated geometry.

The connected TNT check primed two charges, chained the second and
recorded two explosions, no active fuses and no frozen entities on
shutdown. The nearby NPC went from 100 to 0 health. The other NPC
stayed at 100, at least 10.63 m from either blast. Both fixtures
restored the paths and removed all test actors.

Local evidence in `runtime/evidence/paired-projectiles-20261230-1315/BLASTS.md`.

## Piercing through two KCD2 NPCs

`Test-KcdCombat.ps1 -BundleDirectory $bundle -PiercingCheck` passed in
both games. The first setup stopped before firing when the downhill
target fell below the eye ray. The check now uses the server's actual
bolt origin, velocity and Minecraft's 0.3f projectile margin to predict
the order independently. Gameplay hitboxes are unchanged.

A single collectible Piercing I bolt entered at 0.68 and 1.85 m.
The two damage rolls of 7 and 9 changed native health from 100 to 65
and 100 to 55. One pair of outcomes came back for the first segment.
The same arrow then struck scenery on segment 14. One launch tick
waited for native confirmation, with zero later waits. The check
verified one round, one wear point, both removals, inventory suppression,
a 0.64 m walk, 536 further compositions and reprojections, and normal
save and exit. Offline replay rejected 12 altered receipts.

The pair shares a timer and path callback. Each removal verifies its
own entity, name and soul. Lua regressions cover partial creation,
replacement, expiry and deferred removal. Inputs were scripted. The
live shot did not cover higher enchantment levels.

Local proof in `runtime/evidence/gameplay-kcd-20261230-132555-5902b8f14a664242a9ae58c512fae2f6/native-combat-verification.json`.

## Offhand tridents

Press F with a trident selected. An empty main hand or a passive weapon
leaves right-click available for the trident. A wet [Riptide](GAMEPLAY_SESSION.md#riptide)
spin rechecks the active hand, server wetness, held stack and selected
slot at release. Minecraft still owns the charge, damage, flight and
inventory insertion. See Yarn 1.21.1+build.3 `TridentItem.onStoppedUsing`
98–104 and 371, `PlayerEntity.getWeaponStack` 0–18 and
`PlayerInventory.insertStack` 108–130.

**Verified in both games.** A main-hand Loyalty III throw hit one KCD2
NPC for 8 damage. An F swap moved the returned weapon to the offhand.
With an iron sword selected, the next throw hit KCD2 scenery beyond the
sampled area. The same damaged item returned to the first free hotbar slot.
The sword was unchanged. Each throw spent one point of wear. The KCD2
check passed inventory suppression, walking, save and NPC removal.

**Verified in Minecraft.** A wet offhand spin in player-placed water
struck a simulated target for 8 damage, cost two durability and left the
iron sword intact. The main-hand test still crossed 26.57 m and stopped
at the mapped terrain edge on the second cast. The connected NPC spin
in the previous check used the main hand. Evidence is in
`runtime/evidence/tridents-offhand-20261230-1308/RESULTS.md`.

## Riptide and input recovery

A live Riptide III attack exposed a cause of disappearing HUDs. KCD2
registered the hit and a frame stall expired both 100 ms input leases.
The world was still in front, with fresh Minecraft frames and input
acknowledgments. The old build shut down before receiving the damage
receipt. The eligibility mask was 3072 and the mouse reported reason 11.

Play can now recover that specific timeout. The add-on releases both
devices, discards pending input and sends the same ordered pause used
for Alt+Tab. Minecraft must acknowledge it. The window, runtime,
device token, generation, clock, HUD and peer must match. Fresh leases
and released controls are required before input resumes. The input and
transport time limits are unchanged.

**Verified in both games.** The scripted
[Riptide check](GAMEPLAY_SESSION.md#riptide) hit one temporary passive
KCD2 NPC. Minecraft dealt 8 damage, spent two durability and spawned
zero trident projectiles. KCD2 health fell from 100 to 60 once.
The player moved 3.00 m on contact and rebounded. The camera travelled
2.08 m at peak. Settled horizontal displacement differed by 6.2 mm.
The inventory held position and a later step covered 0.64 m.

A separate, brief frame cap during that run reproduced both expired
leases. The cap returned to its original value. One acknowledged pause
and one resume followed. Native composition and reprojection advanced
by 512 frames in the measured window. The save finished, the NPC was
removed and the test world closed. No physical controls were used.
The native suite passed 27 tests. The five-version install, rollback
and both Play preflights passed. Local report and run identities are
in `runtime/evidence/riptide-connected-20261230-1249/RESULTS.md`.

## Reopening Play without restarting KCD2

After the terminal offers a faster restart, keep KCD2 open and run the
same launcher again. [Reopening Play](GAMEPLAY_SESSION.md#reopening-play)
starts a new Minecraft client on the saved world. The controls activate
automatically. The old Minecraft process must finish saving and exit.

- **Implementation.** The full gameplay renderer can accept up to 64
  independent sessions. It checks the controller's completed save, the
  previous client's identity and exit, released controls, hidden overlay
  and completion of the last GPU submission. The controller archives
  each acknowledgement. A failed handoff keeps the save and requires a
  fresh KCD2 process. Diagnostic sessions retain their own restrictions.
- **Respawn fix.** A 294 ms gap during player replacement ended an early
  attempt. Minecraft now waits for the first published frame from the
  confirmed replacement, suppresses old clicks and movement and accepts
  releases. This wait is bounded at 450 ms. The usual 250 ms input and
  active frame limits stay in place. A quick F8 tap also works when the
  press and release land between render callbacks.
- **Build and offline tests.** All 27 native HUD tests and the selected
  Java regressions passed. The Play tests covered 50 save and cleanup
  cases, 31 renderer handoffs, the four previous add-on profiles and both
  launcher preflights. The replay check rejected duplicate, mixed, skipped,
  reversed and unfinished sessions.
- **Live tests.** Two sets of three interactive Survival launches ran
  through the KCD2 window using disposable copies. Each set kept one
  KCD2 process. The first reopened a saved death, respawned, walked
  and restored the exact living position on the third launch. The final
  build saved with one short F8 tap after respawn, a second in inventory
  after reopening, and a third after walking on the next launch. All
  nine input events in the final set were acknowledged. Each session
  started with an empty input queue and advancing depth composition.
- **Launch time.** Only the short-lived offline Gradle build uses the
  faster Java startup mode on the tested configuration. Two comparisons
  produced identical client arguments and classpaths. Preparation in
  the last two connected runs took 10.65 and 8.53 seconds respectively.
  This excludes opening Minecraft and loading the world.

Local records are in `runtime/evidence/play-restart-20261230-1203/RESULTS.md`.
Run `scripts/Test-PlayMineComeReopen.ps1` with the completed evidence
directories in order to check a series with unchanged construction.
The 64-session ceiling was tested offline. The live series reached three.

## Survival recovery across restarts

Use `/minecome death` for the last death block or `/minecome death track`
for a temporary heading and distance. The reminder appears once after a
same-world respawn with inventory loss enabled. The guide clears on a
later death, restart or `/minecome untrack`. The original Minecraft
location remains available. Items keep their normal scatter and lifetime.

A saved death now takes precedence over an older living checkpoint.
Play can activate on a confirmed pointer screen with full mouse capture.
It holds movement and world clicks until both views return to the world.
The adapter cancels pointer events left in flight across replacement.
The combat controller receives each durable terrain update alongside
the block controller, including multiple updates between client ticks.

- **Built and offline tested.** Java, the native gameplay HUD and the
  Lua movement checks passed. The upgrade verifies each earlier chat
  bundle before replacing the add-on. The restore chain and both Play
  preflights passed.
- **Minecraft alone.** `gameplay-recovery-20261230-115736-d78ef2422336431d990e6c6dc77d6612`
  passed through three launches. Both choices on Minecraft's delayed
  confirmation were exercised. Title Screen saves and stops the bridge.
  Respawn keeps the original player replacement. The check holds
  the button through replacement, then sends a late move, wheel event
  and release. It verifies one consumed release, no held buttons
  and no change of slot.
- **Connected.** `gameplay-recovery-20261230-112446-7df62a40a5604159aaa5cb9f823c677c`
  passed in three separate KCD2 development processes. The second
  session reopened dead and followed the guide to the three diamonds.
  The last reload preserved the crafting table, pickup count, inventory
  and death block, with zero loose copies. KCD2 reported 482 composed
  frames in that check. A shorter first attempt had ended between the
  renderer's periodic reports. The connected check now waits through
  at least one report after activation. Play has no extra wait.
- **Window input.** In the KCD2 window, automated mouse clicks selected
  Title Screen, waited for the buttons to enable and selected Respawn.
  The hearts, hotbar and hand returned. A W tap registered, all nine
  events were acknowledged, and no block was placed or broken.
  Run `gameplay-kcd-20261230-115038-6aa2c9aac5ea45ccb0b6f516f128b332`
  used a copy of the dead save without a Minecraft fixture.
  A separate confirmation of Title Screen saved the dead player and
  ended the bridge. An earlier test confirmed only six of seven events.
  The exit path now allows up to 250 ms for the release. All seven
  events including the final button release were acknowledged in
  `gameplay-kcd-20261230-120117-280c571a889349e88ef078b2300292b4`.

[Recovery checks and limits](RESPAWN_PLAN.md) describe the scripted input,
the separate development worlds and the saved evidence.

## Incoming hit timing

The host prepares the event reader before control reaches the player.
KCD2's existing health observer can request an earlier log read. Only
verified, attributed native events reach Minecraft. With a recent sample
of the same actor, the host can deliver one batch without waiting for
the next pose. Minecraft keeps the original actor clock and accepts no
position or ACK changes on that update. [Details and timing limits](research/INCOMING-COMBAT.md#transport-and-replay)
include the original fallback.

After the queue drains, an independent shot can shed an earlier delay
once three conditions hold. The source hits must be over two seconds
apart, at least one second must have elapsed since application and
vanilla's cooldown must have cleared. Delayed bursts keep their own
spacing. No cooldown is reset.

The full 28-task Java build passed. Standalone checks covered 1,112
combat cases, 161 incoming reader cases, 472 movement worker checks,
16 Lua tests and one-use delivery with an unchanged actor. Replaying
the same first arrow record in fresh workers took 74.6 ms cold and
18.4–19.4 ms after preparing the reader.

| Native check | Blocked shot | Unguarded shot |
| --- | ---: | ---: |
| Bow before early publication | 160 ms | 122 ms |
| Bow with early reads and publication | 173 ms | 168 ms |
| Bow after preparation, publication and pacing fixes | 103 ms | 60 ms |
| Crossbow before early publication | 154 ms | 142 ms |
| Crossbow after preparation, publication and pacing fixes | 123 ms | 42 ms |

These are single two-game sessions measured from the host's log
processing pass to Minecraft's server decision. They exclude time
waiting for a native record, input and display. The first early-delivery
change did not improve the bow result. The final crossbow run avoided
64.1 ms of old pacing on the second shot. The shield lost 14 durability,
health went from 20 to 6.65286 only after release, and the HUD advanced
565 frames after NPC removal.

The final bow run left health at 20 on the shielded shot and 9.177 on
release. The guard used 11 durability. The HUD advanced 557 frames after
removal. Both tests restored native health and left no arrow adapters.

## Directional shields

The server now takes arrow direction from the [native missile
record](research/INCOMING-COMBAT.md#direction-of-impact). The original
NPC still receives credit. The compiled combat checks cover missing,
invalid and changed motion. In Minecraft, seven scripted hits checked
both hands, wear, rear damage, inventory release and breakage. Front
shots were blocked even when the sampled archer was behind the player.
The rear shot took health from 20 to 12 with the guard raised.

In the development game, `Test-KcdIncomingCombat.ps1 -IncomingWeapon bow
-ShieldGuard` recorded a real native archer. The shield lost 11 durability
and health stayed at 20. The next shot after release reduced health to
9.06966. Both native directions and Minecraft impulses agreed. The HUD
advanced 568 frames after NPC removal. Native health returned to its
baseline, with no arrow adapters left. Scripted actions supplied the
guard inputs. The original RPG timestamp implied ages of 636 and 659 ms.
Those include clock differences. See [the common-clock comparison](#incoming-hit-timing).

## Third-person glide and landing

The new `Test-KcdElytra.ps1 -LandAfterBoost` route uses the existing
offhand boost, native scenery samples and the same F5 action as Play.
It checks flight in rear view, front view on the ground, and the return
to first person before a short W step. It takes a grounded checkpoint.
The separate airborne save and reopen path is unchanged.

**Two games.** In run `48d2d371ae9841dc9487bf98b9a17fad`, the offhand
rocket moved 376.5 px and returned. The boost covered 33.59 m horizontally.
All 86 scenery samples reached Minecraft, including 63 while gliding.
Eight distinct server ticks showed an airborne player draw, a camera
behind the eye and depth-tested world pixels. KCD2 composited 1,120
frames during the test window. The player struck a steep rise at speed.
Minecraft attributed 10.40 damage to `fly_into_wall`. The camera returned
to a 1.606 m standing height. The player walked again, saved on the ground
and released both camera and body overrides. This used scripted input and
read the Minecraft layers before composition. No visual judgment of the
finished pose or complete coverage of native scenery is implied.

**Camera fix.** In `270a360ff4ad4c25b9c108112a570238` the final eye was
1.397 m above the feet on the slope. The old code corrected heights below
1.27 m. The new lower threshold is 1.42 m, allowing 20 cm of ordinary head
motion. It still requires a confirmed standing pose, stationary feet,
agreement between the native head and the unowned camera, and a second
observation. The passing live run did not reproduce the low stance.
The Lua regression reproduced the exact offset and now checks the camera
and both aim paths at 1.62 m. All 16 Lua suites and 56,016 movement checks
passed. The verifier rejected 19 altered landing records and accepted
the previous airborne-save record.

## Multishot timing during the combined combat run

Only the shared-memory worker waits to gather Multishot arrows. Complete
groups, combat work, queue barriers and cancellation wake it immediately.
Vanilla spawns shafts separately. One launch took 1.24 ms to offer all
three, so the launch budget is 4 ms from the first offer. Subsequent
partial groups retain the 0.75 ms budget. The server never waits on the
worker. Each ray must still clear the native and Minecraft collision checks.

The host prepares the grouped codec at startup. The direct channel uses
the existing compact Lua rejection handler for a single volley. With a
combat sample, pose and view due, the encoded test request took 1,730
bytes in one GET. Its former handler needed two GETs. Compound commands
and log fallback retain their original handlers. The fixture still requires
one frame showing all three moving arrows and encodes it after the last hit.

**Compiled and isolated.** The Java checks passed, including 1,070 combat
checks. The host passed 472 movement and 412 projectile checks with
simulated transport. Neither run used live input.

**Two games.** Each row used three arrows and 47 individual trace replies
after the NPC, firework, scenery and potion checks. Wait counts sum the
missed Minecraft ticks across the three shafts. Times are in milliseconds.

| Change | Mean queue | Mean reply | Longest reply | Launch waits | Later waits | Shot to last contact |
|---|---:|---:|---:|---:|---:|---:|
| Previous grouped run | 1.47 | 37.42 | 63.01 | 3 | 3 | 1,053 |
| Wake on completion | 2.05 | 36.66 | 99.03 | 4 | 3 | 1,059 |
| Longer launch budget and compact guard | 1.93 | 41.33 | 73.88 | 6 | 7 | 1,146 |
| Prepared codec and deferred test images | 0.42 | 30.11 | 38.23 | 3 | 0 | 1,009 |

In run `451285460f914de8874dde8899ceaa01`, the 44 in-flight segments
were ready on the first poll. The host sent 65 operations in 37 messages
with no volley split at the URL limit. The arrow took the first NPC from
100 to 45 health and the star rocket took the second to 72.68. Inventory,
walking, target removal and saving passed. Each row measures a single run.
The last comparison changed two things together. It does not isolate the
cost of each change or guarantee a fixed response time.

## Crossbow fireworks against a KCD2 NPC

The Survival check fired an ordinary arrow at one KCD2 test actor, then
loaded an offhand firework into a second crossbow. The host removed the
first NPC and confirmed cleanup before introducing the firework target.
A wounded actor can flee the fixed aim.

| Observation | Result |
| --- | --- |
| Ordinary arrow | 100 → 60 health |
| One star, one blast | 100 → 72.74 health on the second actor |
| Minecraft blast damage | 5.4522, applied once |
| Ammunition and wear | One rocket, no extra arrow, three points of wear |
| Minecraft world layer | 98 firework particles and 79,911 pixels with depth |

The first run found the actor's own body blocking the torso exposure
ray. In a live 1.5.5.0 comparison, excluding the actor first cleared the
ray. Removing the actor gave the same result. The ground still blocked
the feet. Rockets and TNT now exclude the sampled actor first for blast
rays. Flight still excludes the shooter first. Both keep the full scenery
mask for ordinary collision.

A second run found a rejected hit after a 65 ms round trip. In the Lua
test, moving two millimetres changed the damage limit. The new code uses
the frozen detonation sample to validate falloff, then rechecks actor
identity, health scale, bounds, radius and exposure before applying damage.
The tests cover changed cover, movement across the radius, replay and
inflated damage. A separate two-game TNT check took the near NPC from
100 to zero. The control remained at 100 beyond 10.68 m. Both checks
verified owned actor removal and combat cleanup.

* Firework run `6fd7cad7af5d49f783dea718c500dccd`
* TNT run `db71e754b5a94952aabd687fbe321ab6`

The firework run continued through the offhand scenery shot, a potion,
Multishot, inventory and walking. A later segment of this volley missed
a poll across all three arrows. This check used scripted controls and
read the Minecraft layer before composition.

## Offhand archery

Bows and crossbows now use either hand in Play. During a draw the client
checks its active hand, selected slot and the passive item in its other
hand. Before starting it also compares the server's weapon components.
Cancelling a draw clears the matching use on the server without firing.
Main-hand items, compatible tool actions and interactive blocks have
priority.

Two fresh development KCD2 runs used the same F swap and right-click
code as Play. Each hit an NPC with the main hand, swapped the weapon,
landed an offhand shot against KCD2 scenery and swapped it back. Both
weapons returned with two points of wear and two arrows remaining.
Inventory, walking, HUD rendering and save cleanup passed. These runs
supplied guest actions programmatically.

| Check | NPC health | Native scenery contacts | Input swaps | Run ID |
| --- | --- | ---: | ---: | --- |
| Bow | 100 → 60 | 1 | 2 | `7123ece775e94488a939b820e9a7f8cc` |
| Crossbow | 100 → 45 | 4 | 2 | `cff9761565c54fd9a092f8d4be5d43d9` |

In this bow run, each arrow waited one tick at launch. No later segment
waited. The crossbow's last three arrows made 44 checks with one wait
per arrow at launch and none in flight. The last impact took 955 ms.
Unconfirmed positions are never drawn past the last checked segment.

The separate Survival checks with a main-hand iron sword verified four
offhand bow draws and six crossbow draws on the client and server.
Cancellation, partial charges, no ammunition, wear and Multishot passed.
The crossbow rocket fixture also swapped a Multishot crossbow into the
offhand. It loaded three rockets from one main-hand item and used nine
points of durability without trying to boost the player. The rocket,
Piercing, Riptide and trident reload checks used simulated host contacts.

A crossbow charge now belongs to the physical slot that holds it.
Firing, briefly selecting a block and immediately returning to the
weapon used to let a stale client state start another use. The server
now identifies each uninterrupted charge. Spending one leaves other
weapons available. The Survival regression retries in the same client
callback, before the discharge arrives. Main-hand and offhand runs
each blocked one duplicate and completed three real shots, including
the Multishot volley. The separate eight-rocket range also passed.
The runs used Minecraft with simulated host contacts.

| Check | Run ID |
| --- | --- |
| Rapid main-hand reselection | `874234fe3bfc47cb8251e802ffe4cb84` |
| Rapid offhand reselection | `bcc5b1be231144058fca94eee8aaeaa8` |
| Loaded firework crossbows | `cd36a24321834722813843486c73fdd8` |

## Offhand flight with sound

The development KCD2 session and Minecraft ran together with an iron
sword in the main hand and three fireworks in the other. After a glide
and inventory hold, the test supplied a use press, a duplicate down
event and release. The server counted one use. Two rockets remained.
The player travelled 32.74 m horizontally through the boost.

The active renderer recorded 14 hand passes during the swing. Red
pixels on the rocket side of the 1280×720 first-person HUD moved
371 px and returned to their starting position. KCD2 advanced both
composition and reprojection by 1,136 frames over the glide window.
The camera matched the 0.4 m eye and restored on shutdown. This
measures the HUD readback and renderer progress separately.

Minecraft submitted one Elytra loop and one firework launch. Windows
recorded 810 nonzero peaks across 1,492 samples of that Java process.
Music and record submissions stayed at zero. The test rejected
modified evidence for a static hand, wrong hand, no return, duplicate
launch, disabled effects and two rockets consumed.

The live check uses `Test-KcdElytra.ps1 -OffhandElytra`, scripted guest
actions and a disposable world. The run ID is
`d4812109f9b0408aa4c72f3f98c77f2f`.

## Multishot and hand changes

### Three simultaneous arrows against KCD2 scenery

Two runs of `Test-KcdCombat.ps1 -CrossbowCheck` sent the same three
arrows along 14, 18 and 12 verified segments. The shared channel now
groups up to three pending Multishot traces. Each arrow still needs
its own contact and each impact still needs its own acknowledgement.

| In the three-arrow shot | Separate messages | Grouped messages |
| --- | ---: | ---: |
| Mean queue time | 19.6 ms | 1.4 ms |
| Mean time from submission to reply | 43.5 ms | 37.1 ms |
| Wait ticks at launch, total | 5 | 3 |
| Wait ticks in flight, total | 15 | 0 |
| Time to last contact | 1,258 ms | 940 ms |

Across the full scenario, 60 queries took 34 messages including 14
groups. The first shot hit a native NPC, the second hit scenery, and
all three Multishot arrows landed on scenery. Minecraft charged one
arrow and three points of wear for the volley. One arrow was eligible
for Survival pickup. Inventory and walking continued. Results can vary under load.

The evidence IDs are `ce2316740c5c478b8ccc1a7774caa88a` and
`9b22d3ad83e74e078e917013830b047a`.

### Swapping an item before use

World actions held back during F or pick-block now wait for matching
server and client hands. Releases still get through. The Survival
fixture rejected a right-click in the same input batch as a swap.
The first use after input resumed raised the shield in the correct
hand. Release, swap back, Q and Ctrl+Q passed. The Creative and
Survival pick-block checks also passed. Evidence IDs are
`85be5b2a4ecd4e64b08c51da5515bca6` and `2bb9e09d9cec4ad3b68c19ac6cefd296`.

## Play focus, sound and projectile motion

### Installed and checked in both games

Play waits for released controls when KCD2 comes back to the foreground.
An ordinary application switch used to terminate the input session after
repeated window checks. The new input messages suspend and restore the
gameplay profile only. They release held actions and silence the Minecraft
listener while away. The simulation can continue. F8 is still the stop key.

* A normal automatic launch completed two switches to another Windows
  application and back. The same session recorded two listener mutes,
  two restores and a clean save after 134.5 seconds. A separate keyboard
  check kept the Creative tab open across a switch, walked after returning
  and showed the effect of F1. Both checks used real foreground changes.
* An additional Play run sent the Windows Alt+Tab shortcut while switching
  between KCD2 and Calculator. Across 65.95 seconds the same session recorded
  two ordered suspend/resume pairs, two mutes, two restores, no gameplay
  inputs from the shortcut and a clean save. The run ID was
  `d0dce0b033314d01a0685378e847ddbc`.
* The KCD2 `Cursor` clip disappeared with the health and equipment UI.
  Live frames showed the Minecraft crosshair, then no crosshair with F1.
  Native visibility returned on shutdown.
* Play warns about a muted or zero-volume Java audio session. The launch
  check is read-only. In the walking check Java produced 839 nonzero mixer
  samples out of 3,356. The meter cannot confirm speaker output.
* A live Elytra boost produced 15 frames of vanilla hand movement. The
  following walk covered 104.6 m, 17 terrain tiles, three placements and
  two breaks with sound enabled. Combat, walking and flight fixtures use
  scripted guest actions on isolated saves.

* An empty left click swings the held bow once. Attacking during a draw
  leaves the active weapon alone. The connected bow and crossbow checks
  confirmed NPC damage followed by scenery contact without a melee hit.
  The crossbow check switched to a sword, used a healing potion in the
  offhand and kept the glass bottle. Inventory and walking still worked.
* The renderer follows confirmed positions through impact and keeps
  tracking owned arrows and Loyalty tridents beyond the sampled ground.
  Intermediate trident samples increased from 5 to 48 in two runs of the
  same scenario. The latter included 3 landing samples, 57 outward and
  85 return samples beyond the walking area. Two throws returned the
  same trident with two points of wear.

### Arrow timing in development KCD2

The movement worker can send a collision query while waiting for the
camera. The guest and host exchange each request and acknowledgement
in a dedicated memory mapping. A reply signal wakes the combat worker.
Lua still checks every segment, and damage still needs its own receipt.
No game thread waits for the notification. A late reply can still hold
a shot at the last confirmed point.

| Crossbow check | Host mean, 16 replies | First reply | Held ticks |
| --- | ---: | ---: | ---: |
| Before connection reuse | 33.2 ms | 83 ms | 2 |
| Reused connection and warmed codec | 26.6 ms | 53 ms | 2 |
| Offhand check before the shared channel | 26.9 ms | 46 ms | 4 |
| Same check with the shared channel | 25.0 ms | 46 ms | 1 |

In the last run the guest received all 16 replies. Its one wait was on
the NPC shot's launch tick. All 13 subsequent segments of the scenery
shot were ready on time. It hit at about 41 m with 39 intermediate
samples, including 3 on the last segment. The actor's health went from
100 to 55. These are individual runs with variable timing and vanilla
damage rolls. The host times exclude guest queueing and display.

### Compiled and isolated checks

The native HUD build, its four native suites, upgrade checks, Gradle
checks, movement and HUD input tests passed. Two Windows processes
verified the projectile mapping, contention, identity and length checks,
a lost signal, shutdown archives and cleanup. Host tests checked the
first urgent wake with no file present, matching replies and malformed
requests. Actual standalone Minecraft runs covered offhand food and
drinks, interruption and reload, offhand rocket use and a three-arrow
volley with a simulated peer.

Local evidence in `runtime/evidence/` includes the following run IDs.

| Scenario | Run |
| --- | --- |
| Automatic Play with two switches | `879f374e3b6c4ec99c22afadd0cd85a3` |
| Inventory, F1 and walking | `1aa57169b19f4fed9c0a3f96a6c60fb6` |
| Elytra | `5cf575447dee493ba7a1b1d20fc1cac0` |
| Terrain and sound | `39c3b4e80f204cbdb380b62e43b17fab` |
| Bow | `a3a30ca45e0846b48c821c277a4bf857` |
| Loyalty trident | `3ab5c55ab85e49dd88316594c83db090` |
| Crossbow before shared channel | `3e2e5b89cb6b482db87518fa9509594f` |
| Crossbow on shared channel | `0fdabea56b6747f1b8a6f0dee4cd56bc` |
| Bow with `-FileBridge` | `34de26bf278743d69cfaf610494774ca` |

The forced file transport also passed against KCD2. The bow changed
health from 100 to 70, embedded its second arrow, handled an empty swing,
then passed inventory suppression, walking, save and shutdown checks.

## Recovering Play startup and tracing slow steps

### Startup and automatic recovery

In the first December 29 evening run the Play terminal ended while the
hidden client was loading. In the next run KCD2 logged a normal window
close about one second before Minecraft was ready. Neither reached the
HUD handoff. Windows denied the final process check during shutdown.

Play now reports progress while the guest loads. When restarting, it can
wait up to 35 seconds for a previous Play guest whose exact launcher
process has exited. It never kills a client. On a returning launch with
room for the offline build but insufficient headroom for full parallel
startup, Play can prepare the client early. Opening the save still requires
the launcher, the KCD2 process and the fresh player release to agree.
The guest checks both process identities through the first input handoff.
It keeps checking the launcher during active play. A clean shutdown on
launcher loss now permits recovery of a leftover HUD activation before
expiry. The launcher compares the two handoff files, the exact game,
launcher and client identities, both copies of the activation and the
world, shutdown, cleanup and exit records. Only after the three processes
are gone can it archive that file. A live or unverified session stays intact.

The automatic two-game check opened a fresh disposable world, saved it
and reopened it after restarting KCD2. Both launches activated with zero
input events. The native compositor recorded 1,711 frames on the first
launch and 1,481 on the return. Both restored the KCD2 HUD and equipment
icons. A separate check ended the actual disposable launcher process
five seconds into active play. Minecraft recorded `launcher_closed`,
released controls and saved all dimensions. The helper reported a clean
exit within 1.67 seconds. The normal Play command recognized the matching
interruption while KCD2 was open and waited for that process to close.
It then archived the exact activation and reopened the same Minecraft
world in a fresh development game. The compositor recorded 1,101 frames
with no startup keypress. Saving restored both HUD and equipment panels.
These checks used test instances. They did not require physical input.

The four-launch `Test-GameplayPersistence.ps1 -PreloadCheck` passed with
real Minecraft. Cancellation before release preserved all 20 saved files.
Closing the temporary launcher during world load saved all dimensions,
released the lock and allowed the next launch to verify the saved Survival
state and inventory. An interrupted build-only check started no guest.

### Movement and the earlier 224 ms step

The hidden 60 FPS client can now interrupt an in-progress frame wait on a
fresh movement key. The wake carries no input. The render thread checks
the queued edge, screen, player and session before changing its deadline.
The first two waits can run at 240 Hz during the first 8.33 ms. The same
eight-frame, 64 ms limit and 300 ms cooldown apply. A stationary start
can advance one client tick up to 37.5 ms. The clock returns the full
advance over up to six ticks. The integrated server stays at 20 ticks per
second. For a confirmed step, a fresh first-person view moving in the
right direction can shorten one of the remaining waits in that same
eight-frame budget. Camera validation stays on the render thread.

Two 48-start `Test-GameplayMovement.ps1 -MeasureStarts` runs each reached
actual server movement in 1 ms median, 13 ms p95 and 15 ms maximum.
With the same short frame pacing but no wake, that test took 7 ms median.
These timings include independently scheduled guest input. They exclude
keyboard hardware, KCD2 and monitor presentation.

Replaying the December 29 long circuit isolates the 224.286 ms return
to its fourth start. The server observed motion after 17 ms. The bridge
validated it 37 ms later and spent 14 ms preparing the batch. Another
54 ms elapsed before the request that returned a changed view. Minecraft
received that view 100.234 ms later and used it after 2.052 ms. The next
two starts also waited 36–37 ms for validation. The old rolling log lost
the individual camera requests, so it cannot establish the underlying
stall or attribute 100 ms to HTTP alone. The current host keeps two
prior views and up to six following views for each of the first 64 starts.
The timestamps include pose polling, camera dispatch, HTTP completion,
receipt parsing and publication. The corresponding pose and view sequences
distinguish a slow reply from waiting for a later camera update.

### Walking and flight verification

The final four courses completed 48 timed starts each. Across 192 starts,
the median fell from 40.224 to 30.144 ms and p95 from 60.388 to 40.569 ms.
The slowest was 78.763 ms. The clock starts at a scripted movement edge
and ends when a Minecraft frame sees the changed KCD2 camera. It excludes
the keyboard and final monitor presentation. Background load varied.

The median time to Minecraft movement fell from 11.003 to 5.988 ms.
After the camera reply reached Minecraft, the median wait for its next
frame fell from 3.888 to 0.295 ms. At the other end the host can recheck
one newly arrived step right before sending a camera query. Only an unsent
read-only query can yield, once per view. The full checks run again before
it sends anything. The four courses recorded 22,074 direct camera replies,
no skipped timeouts, no stalled starts and no unpaid timing advance.
Each landed, released the controls and restored the camera.

An earlier course stopped during Creative flight after an overwritten
pose. A recorded 12-pose regression covers the failure. When one pose is
missing, three consistent level steps can use previously unused time
within the existing Creative speed limit. They consume the credit once.
The descent check can also retain one unsupported falling observation
when the server reports ground contact early.

Two later attempts at a shifted starting spot hit scenery before any timed
input. The circuit check can now try seven headings to find bare terrain.
It stops before testing movement if the view stays blocked. The final
course from the development spawn found terrain on the first try,
operated the lamp and oak button and flew 553 m out and back.

## Play startup, walking response and TNT cleanup

### Minecraft closing at startup

The failed Play run recorded a normal Minecraft stop and a completed
save. KCD2 could return a valid player pose before the level was ready.
When gameplay started, the game changed the visibility of the native
HUD, ending MineCome's ownership of the three clips. The bridge then
asked Minecraft to exit. A later terrain cleanup error obscured the cause.

Play now requires a fresh pose after the current map's gameplay marker.
Already-loaded worlds without a map transition in the recent log can
still start. The host finishes the receipt batch before ending a lost
HUD lease and preserves a simultaneous movement terminal. Verification
keeps the primary error separate from a subsequent cleanup failure.

A parallel Play launch and a sequential launch reopened the same
disposable world through `Play-MineCome.cmd`. The parallel test log
showed valid poses during loading. Only the pose after the marker led to
HUD acquisition. Both runs activated on focus with zero input events,
saved, restored the native HUD and shut down cleanly. The second launch
also passed the paired save check. The regular Play world was untouched.

### Walking from rest

The hidden Minecraft client can use a 120 FPS limit for up to 64 ms
after a fresh walking edge, with a 300 ms cooldown. The usual 60 FPS
setting, 20 Hz simulation and 25 ms maximum tick advance are unchanged.
The renderer can peek at an eligible queued edge without consuming it.
KCD2 keeps the first camera request alive across fast callbacks while
the native view is unchanged, up to the original 20 ms limit. A turn,
new pose or replacement request can still supersede the wait.

The timing starts at a scripted walking press in Minecraft and ends when
Minecraft receives a changed KCD2 camera sample. It includes the bridge
in both directions and excludes keyboard hardware and monitor delay.
Each row contains 48 starts. The exploration fixture uses actual game
physics and the live KCD2 camera with desktop input and HUD capture off.

| Route | Guest movement median | Camera median | Camera p95 |
| --- | ---: | ---: | ---: |
| 96 m baseline | 18.5 ms | 51.5 ms | 69.0 ms |
| 96 m revised | 10.4 ms | 34.9 ms | 52.5 ms |
| 544 m baseline | 18.6 ms | 50.9 ms | 67.9 ms |
| 544 m first revised run | 11.2 ms | 44.9 ms | 97.1 ms |
| 544 m warm repeat | 11.1 ms | 36.0 ms | 59.6 ms |
| 544 m cold repeat | 10.9 ms | 42.5 ms | 59.0 ms |

Across the four revised runs, the median was 40.2 ms and p95 was
60.4 ms (192 starts). A cluster in the first long run had a worst
sample of 224.3 ms. Its host read and native camera return were both
slow. The warm and cold repeats peaked at 59.8 and 68.3 ms. The cause
of the outlier remains uncertain. The original two runs measured
51.3 ms median and 69.0 ms p95 (96 starts). The long-route repeats also
verified the circuit after unloading, scenery capture and the return.

### Larger TNT chains in KCD2

A charge at its final tick used to lose the rest of that tick when the
single native blast channel was busy. A verified reply can now release
the next due source on the Minecraft server thread. The queue stores
only calls cancelled at the head of the tick, is bounded by the 16 active
charges and drops stale permissions. Across adjacent ticks it preserves
the order of waiting UUIDs. A fresh cancellation, unchanged fuse, same
world, chunk, owner and live entity are all required to resume. Native
prepares, grants, damage commits and timeouts retain their original
identity and timestamps. During terrain admission TNT can also use its
committed cells when the server has installed the direct additive
successor. An unrelated page or uncommitted new cell remains ineligible.

The [live chain test](GAMEPLAY_SESSION.md#live-tnt-chain-checks)
uses a disposable Minecraft world with a live KCD2 camera, terrain,
compositor and combat channel. It places the far row first on uneven
ground, lights four charges with the normal block controller and tracks
every primed UUID through the client, server and native blast replies.
The aim and inputs are scripted. No operating-system keystrokes are
required. There were no NPCs inside these blast radii.

| Charges | Chain ignitions | Peak active | Explosions | Empty KCD2 frames after cleanup |
| ---: | ---: | ---: | ---: | ---: |
| 10 | 6 | 9 | 10 | 937 |
| 20 | 16 | 16 | 20 | 519 |
| 30 | 26 | 16 | 30 | 513 |
| 30 on a slope after travel | 26 | 16 | 30 | 976 |

The early 20-charge trials spent up to nine client samples on one
unchanged fuse. With ordered resumption the longest observed wait
was three client samples at spawn and two on the slope. Brief stalls
remain possible. Both 30-charge runs used all 16 active slots and
cleared the server, client and saved ledger. Both stayed clear through
11.5 seconds of observation. The frame counts are differences between
KCD2 depth counters sampled within that interval. These checks do not
measure visual smoothness or keyboard latency.

In a separate two-charge test, both blasts committed once against
the nearby KCD2 test NPC. Its health went from 100 to 0. The control
actor stayed at 100. Its closest blast was 10.69 m away. The test
confirmed both actors were gone and restored the native controls.
The first attempt stopped before ignition because the temporary NPCs
despawned while waiting for focus. Returning focus to KCD2 when
Minecraft hid its window kept the repeat inside their lifetime.

Two standalone Minecraft checks delayed the simulated host's replies.
All ten charges in the damage test and all twenty in the stacked test
finished despite 114 and 239 waits for the blast channel, respectively.
These checks exercised delayed replies independently of the live runs.

The slope also exposed two setup errors. A near cube hid a lower
support in the row behind it. The chain now builds both layers of the
far row first. The circuit test now looks down 38 degrees to stay
within the original 4.5 m ray on that slope. A return to the same
position confirmed the lamp and switch worked across unloading.

The full Gradle check and all 54 native tests passed. The movement
host passed 451 checks and the blast host passed 118. Nine negative
checks against copies of the live evidence rejected duplicates,
wrong identity, frozen state, bad resumption counts and invalid
cleanup observations.

## First combined Play and merchant checks

The normal launcher passed with Steam open. Two clean KCD2 starts
opened the same disposable world and checkpoint with no input events.
After the terrain fixes another fresh launch waited in the background,
activated on focus and saved normally. All three checks verified
continued composition and restoration of Stats, QAMWeapon and QAMFood.

A Survival fletcher stall now uses the host view. Its fence and walls
share a level base at the Trosky test spawn. The egg ray crosses the
middle of the stall to avoid the nearer side wall. The first paired
run traded an emerald and ten gravel for ten flint with scripted
inputs. A second run used an automated mouse click in the KCD2 window
to fund an offer and E to close it. One emerald bought 16 arrows.
The test collected the output, confirmed one sale, experience and
change on the server, and walked 0.64 m after the menu closed. Camera
displacement differed by 5.4 mm. The native compositor recorded 953
frames during the offer interval. The input check exercises the host
path through Windows. The stall setup, aim, output pickup and walk
remain scripted. No physical mouse or keyboard claim.

The [paired check](GAMEPLAY_SESSION.md#villagers-and-trading) uses a
fresh instance. The standalone sale and reopen check also passed.
A fresh curing run finished 5,136 vanilla ticks after reopening.

## Connected terrain and render checks

An airborne start exposed a mismatch between the initial ground
probe and the wider range used for subsequent tiles. At the same
KCD2 position the old probe returned 35 of 81 points. The Explore
probe now returned all 81, including ground 8.6 m below the actor.
The Lua, PowerShell, C# and Java checks keep the fixed-patch bounds
and reject incomplete captures. The scripted glide reload now waits
for a level native view before measuring travel. The downward camera
check accepts a nearer measured surface in scenery mode. A missing,
unknown or out-of-range hit still fails.

The paired Elytra run used a rocket and saved during flight. Reloading
a copy restored the glide. A further 104.5 m Creative flight started
from the airborne position and landed. Its 18-tile copy resumed on
foot. A 553 m circuit run unloaded and reloaded the lamp and returned
to a grounded checkpoint. The separate reload recovered the lamp,
93 terrain tiles and a 1.09 m walk. The 96 m command run verified a
round trip and 48 starts. Median input to the guest step was 18.5 ms.
The changed camera sample returned in 51.1 ms median and 68.2 ms p95.
These intervals start at a scripted input edge and omit display time.

A 60-block courtyard replay followed a 22.9 m walk. Across the fast
turns, the compositor reprojected all 2,477 considered world frames.
There were 26 skipped frames elsewhere in the run. In the matched
15-second pan KCD2 recorded 101.93 FPS with the bridge active and
114.11 FPS inactive. Across the longer run Minecraft published 59.11
FPS and KCD2 averaged 95.08 FPS. Median camera orientation age at draw
was 10 ms with a 17 ms p95. Input latency is measured separately.

The long route exposed interference between Windows file replacement
and the guest reading temporary scenery. The writer now retries the
same bytes and can defer one scan for up to 100 ms. A newer scan,
timeout or shutdown discards the queued data. Under deliberate
contention 24,000 replacements completed, including 1,642 recovered
publications and one deferred scan. The reader saw six temporary
misses, reached the last sequence, and found no torn, reordered or
retimed data. Separate locked-handle tests verify permanent failure.

Before the deferred retry, a 553 m outbound flight lost one of 883
scans. A repeat of the same route after the fix delivered all 881
scans, recovered one write, admitted all 96 tiles and brought the
lamp back after unloading. The final 48 scripted starts measured
18.6 ms median to the guest step and 50.9 ms median to the returned
camera sample (67.9 ms p95). The open route recorded no wall contacts,
so a live wall collision remains unverified.

## Combat checks in the development world

The sloped TNT check now uses the same base cell as full-cube ground
placement and places the distant obsidian first so the near TNT column
cannot block the ray. A two-game run with a live KCD2 camera saw the
target outline in the Minecraft layer and cleared it after ignition.
In the composited combat run both charges exploded, zero primed
entities remained, and the compositor drew another 443 frames.
Two blast commits took the nearby NPC from 100 to 0 health while the
control at least 10.55 m away stayed at 100. All four replies arrived
directly, with four guest wake signals and zero channel wait ticks.
Both test NPCs were removed. This covers a pair of charges on the
test slope. Larger chains were outside this live test.

The final bow check fired two Minecraft arrows. One hit the isolated
KCD2 target, reducing its health from 100 to 65. The other hit scenery.
All 12 projectile replies used the direct channel, with 12 guest wake
signals, zero log replies, zero launch wait ticks and four trace wait
ticks. Inventory suppression, walking, continued composition and actor
cleanup passed. These actions used scripted guest input.

## Villagers and trading

Plain villager, wandering trader and zombie villager eggs are accepted.
Reach, terrain, nearer obstacles and ownership checks still apply.
A fletching table is a placeable job site. Only an active, matching
merchant handler can take pointer input through the HUD. Minecraft
owns the offers, both inputs, sale, experience and refunds.

Standalone Survival tests built a stall and let an adult acquire the
fletcher profession. One roll traded 32 sticks for an emerald. Another
took an emerald and ten gravel for ten flint. Each save reopened with
the same villager, one used offer and the same experience. Selecting a
second offer and closing it with E returned the unused payment.
The Java checks passed. Minecraft verified 479 dry materials and 7,412
dry states. The first wall image also caught six flying block particles.
The standalone shape check now waits for a frame with no block debris
before comparing the post and open space. Its deadlines and 2% mismatch
limit are unchanged.

Night encounters now split the existing zombie chance between zombies
and zombie villagers. The encounter regression rolled a spider.
A separate Survival test used an egg to isolate curing. It kept the
first apple before Weakness, threw a real splash potion, consumed one
apple and saved during conversion. The same zombie villager resumed.
Minecraft completed the cure after 4,103 more ticks with no timer edits.
The potion trace used a standalone peer. Commands supplied the items.
Natural zombie villager encounters, curing and wandering trader offers
are still unverified in KCD2.

## Steam startup

A fresh KCD2-only launch showed `SteamApi_Init failed` and then
`License not verified - No SteamApps`. Steam was still starting.
Play and the direct tools launcher now wait for Steam before running
the development executable. The check only reads the installed client's
local readiness state. The normal Play loop also recognises the exact
failure in a fresh game log.

Both preflights reported Steam ready and left the games closed. Launcher
tests rejected stale process and log records. A full launch from a stopped
Steam client remains unverified.

## Firing on a slot change and dying during a shot

A Survival test selected a loaded crossbow and clicked in the same tick.
It first lost the click. The bridge now checks a fresh server snapshot
of that exact hotbar slot. It reuses the weapon component key until the
stack changes and rechecks ammunition, wetness and player ownership.

The same test reproduced a session stop when the shooter died in flight
and another when respawn discarded a rocket awaiting its blast reply.
The first fix keeps already launched shots under the same server player
until replacement. A rocket already at its hit point keeps its original
entity through respawn. Its final burst cannot credit a KCD2 hit to the
new life.

`Test-GameplayRocketLife.ps1` passed in standalone Minecraft with one
shot, two confirmed segments, one respawn, one burst and zero surviving
rockets. The simulated host granted two actors and received no damage.
The ordinary eight-rocket range, Piercing, the 69-arrow volley and reload,
Riptide contact and the two-charge TNT respawn checks also passed.
The delayed native response was simulated. Actual KCD2 timing remains
to be measured.

## Riding and saving boats

Boats and rafts now use the same world layer and movement bridge as
minecarts. Placement requires a fresh, unobstructed water hit on both
sides. Minecraft owns rowing, steering, chest contents and drops.
A dismount can land in water when there is no clear dry spot. Play
waits for matching water contact on reload before releasing movement.

`Test-GameplayBoats.ps1` built a pool with 20 deep cells in an isolated
world. A Survival chest boat accepted five diamonds, opened the same
chest with E aboard, rowed 2.95 blocks and turned 33 degrees. The player
got out in water, boarded again and stopped Play in the seat. The next
launch found the same boat, recovered all five diamonds and broke the
hull. Swimming, water, horse, cargo cart and terrain-edge rides passed.
The Windows and Lua movement checks used simulated engine calls. The
mounted camera and actual scenery contact in KCD2 remain unverified.

## Survival charges and respawning

The Survival check reproduced a session stop with `Prepared TNT changed`
after a vanilla respawn during a delayed second explosion. The guest now
keeps the exact igniter, completes the charge and retires its grant without
assigning NPC damage to the replacement player. It records the client
arrival as soon as the right destination and chunk are present. The bridge
still waits for the respawn acknowledgements, even if knockback has already
moved the player.

Three isolated runs observed two real explosions, one respawn, no paused
fuses and a settled transition. The last simulated host offered an exposed
actor on the second charge and received zero damage. A ten-charge run and
a twenty-charge stack finished with no paused fuses and a clear final
frame. Bed respawns, crossbow fireworks and the separate two-launch death
and drop test passed. A death drop can land on the return path. Checks
now require its exact identity or all three diamonds and the server's
matching pickup statistic.

Full Gradle checks, 118 simulated blast checks, 29 lifecycle/drop checks
and replay of the earlier KCD2 respawn evidence passed. A new paired run
of the delayed chain remains unverified. See
[charges still lit at respawn](GAMEPLAY_SESSION.md#charges-still-lit-at-respawn).

## Share the next camera sample with the walking step

The movement worker now releases a direct camera request as soon as
it has validated and published its reply on a stride wake. The worker
can include the next due sample with that stride. A pending reply never
holds up movement. A simultaneous rejection still stops the request.

The regression first reproduced a stride sent without its due sample.
All 398 simulated worker checks passed after the change. In a paired
run, compare `ViewTiming.JoinedAfterReply` with `PosesWithView` and
the input-to-camera percentiles. The counter describes scheduling.
The transport can still split a long URL.

## Armour stands and item frames

The world renderer now submits armour stands and both item frames
through Minecraft's own entity renderers, including when no blocks are
in the view. Interactions use the confirmed eye ray. The server receives
the exact hit on the stand for slot selection.

- `gameplay-display-20261229-074931-3d1c42dfd1224e68969b454b280abc86` placed a
  stand on flat ground. World pixels showed the helmet, boots, rotated
  diamond and the apple in the glow frame.
- `gameplay-display-20261229-075132-0f024a0533fc46e3a83369c70d7acbf6` kept an
  unsupported frame in inventory, settled the stand on a 0.375 m rise
  and passed the same save check. All three UUIDs and the rotation
  persisted. Two different empty-hand hits retrieved the helmet and
  boots. The diamond and frame returned once each, both supports intact.

These are real standalone Survival tests. The KCD2 projection of the
new models has not been checked.

## Leads and name tags

Right-clicking an animal with a lead or renamed name tag now uses
Minecraft's entity interaction. A verified fence can take the last
lead even with an empty hand. The mob renderer draws the rope and
the world pass draws the targetable knot. Empty scenes skip the query.

`gameplay-hitch-20261229-074433-f84e39fa0b57478bb55497823a5f59a0` named a
cow, transferred a single lead from player to post and rendered the
rope and knot. The same cow remained tied after reopening. Releasing
the knot returned exactly one lead and left the fence intact. The
Java wire and block checks passed. This used real Minecraft in a
standalone world. The composed KCD2 view remains unverified.

## Wolves and armadillos

Play now accepts plain wolf and armadillo eggs. In Survival-start worlds
both species also generate in pairs on clear captured ground. The
existing herd ledger prevents duplicates. Minecraft owns the taming
roll, sitting, follow AI, gear, defence, drops and crafting.

Standalone Minecraft checks used a disposable world and ordinary
inputs. Item scenarios used chat for initial supplies. The two walks
used no commands. Each checked the save in a second launch.

- `gameplay-wolf-20261229-073108-43b20a3f334c49dba35bb145afafea47` used
  four bones, lime dye and two scutes. The wolf followed on foot,
  caught up after travel to X 30.5 and stayed seated across reload.
  Shearing removed its armour. A husk then hurt the player. Minecraft
  identified the wolf as the attacker that reduced the husk to 16.064.
- `gameplay-scute-20261229-073617-7842cd849f914c19b8de66818da2604c` brushed an
  adult six times, broke one brush and used 32 durability on the next.
  Six dropped scutes produced one server-recorded set of wolf armour.
- `gameplay-pasture-20261229-073249-c09b2a114f6845ed89971f1c70d93eab` reached
  two horses and two wolves. The renderer and server agreed on all four
  identities before and after reopening.
- `gameplay-bank-20261229-073826-bd9ef150ebea45fdbd6c80de96d9393c` found the
  same two armadillos on both launches. The player kept the mined sand
  and the bank remained depleted.

The composed KCD2 view has not been tested for these interactions.
Native NPCs are outside the wolf target set. Animals use Minecraft
terrain navigation and can still pass through native props.

## Combat reply timing

New projectiles request their first native trace as soon as vanilla
inserts them. Melee, incoming hit acknowledgements, TNT and projectiles
can wake the existing file worker and signal the console owner after
publication. The signal carries no data. The console owner validates
every request and preserves the single pending transaction per stream.
During direct camera sessions, projectile and blast replies each have a
separate XML file. Each can independently fall back to the game log.

Standalone Minecraft with simulated KCD2 contacts passed these checks.

- Bow run `20261229-072244-31ee2184943e425fb03c2e8728dc3a28`
  sent both launch queries and three follow-ups. One launch was ready
  on its first tick. One tick waited for collision.
- Crossbow run `20261229-072327-aef594cc3e6149499e5e3a9258c12d90`
  had three of five launches ready on the first tick. The 17 traces
  required nine held ticks. The 13.5 m Multishot volley took 408 ms.
  The earlier `071049` comparison recorded 15 waits and 465 ms.
  The phase of each launch within the server tick affects both figures.
- Trident run `20261229-072412-24cb83e5f5c3431184d4a5ee7a081680`
  preserved all four throws and three Loyalty returns. The saved trident
  was picked up on restart. Only the new throw issued a launch query.
- `gameplay-volley-20261229-072523-7cb4cb1aac6347b9a55a588f2c275341`
  saturated all 16 slots. All 69 embedded arrows reopened without a
  new launch request. Removing the support released 34 on reload.
- `gameplay-chain-stack-20261229-072210-c2d54613c6cf49f8a916cd17a86bd0f8`
  lit 20 charges including 16 via other explosions. All 20 exploded with
  delayed host replies. The final world layer was clear.

The full Java check and 53 native tests passed. The focused Java
combat suite included a real Windows event and closed-worker checks.
The movement host and direct reply fixtures passed. A simulated XML
comparison of 256 traces and 257 blast replies measured 4.56 ms median
and 7.18 ms p95 for host publication. This excludes both engines.
The live game still needs a comparison against the previous log path.

## Horses

The bridge now distinguishes a Minecraft horse from an ordinary player
and a minecart. The held controls go to Minecraft. The horse's AI uses
the captured floor to find a destination for taming, while landings use
loaded, hazard-checked space near the mount. Static scenery follows the
rider and checks the combined width and height. Free horses keep normal
AI and the captured terrain edge. They do not receive the rider's rays.

- `gameplay-horse-20261229-065728-c8a427baaf214c9f84d1c2b845854d06`
  fed ten golden apples, earned the server's tame flag and owner, opened
  the horse screen with E and used pointer clicks for the saddle and iron
  armour. A two-metre simulated wall stopped the horse at 1.261 m after
  five contact updates. The horse jumped 1.665 m. Shift, boarding again,
  stopping in the seat and reopening beside the same equipped horse
  passed. All 200 recorded positions, 144 mounted, passed the Windows
  movement reader and Lua with simulated engine calls.
- `gameplay-pasture-20261229-065511-7f8d4d57d77d468e9558be4c5edfd66b`
  walked to a new pasture in Survival without commands. Four terrain
  admissions, one pair of wild horses and the same two rendered UUIDs
  after reopening passed. The rail edge and passenger reload also passed
  with the shared dismount checks.

Run `Test-GameplayHorse.ps1` and `Test-GameplayPasture.ps1` from
`scripts/` for isolated clients. Live KCD2 camera, real scenery and
hardware controls on horseback still need verification.

## Flight past static scenery

The KCD2 terrain sampler now reads the current movement mode and verifies
the same player and pose before and after each scan. In a glide it uses
the last two accepted heights to choose where to cast the next rays.
The height adjustment is limited to 1.5 m. It cannot change a position
or camera. The relay validates both wire profiles. Minecraft supplies
short-lived lateral collision shapes to vanilla movement.

- Creative flight stopped at Minecraft X 1.060 and Survival Elytra at
  X −1.159 in `gameplay-air-wall-20261229-063524-8faf3272db684157b2452824945a3da2`.
  The glide contact was 6.66 m above the floor. The test observed
  48 glide contacts, landed, then walked through stale low readings
  to X −2.198. An earlier run passed below a stale scan during descent.
  The revised sampling height addressed that case.
- The same 148 movement frames passed Windows and Lua replay. The actual
  terrain script produced 44 scans against simulated planes. The Windows
  relay accepted all 44 with the correct profile, including 25 glide scans.
- Walking, sliding, retreat and expiry passed again in
  `gameplay-scenery-20261229-063624-7623eda36fae4e749303da5dc10d6fb9`.
  The Java suite, 34 terrain host checks and 53 native tests passed.

Minecraft ran normally in disposable worlds. Engine physics were
simulated. Live wall coverage, fast glides and damage on impact are
unverified.

## Walking near a capture edge

The sweep at vanilla movement now also covers fixed rectangular captures
with the flight controller installed. These runs no longer reserve a full
air coast for ordinary ground input. Both fixed and expanding terrain
can admit a retreat or lateral input while clipping outward drift.
The unguarded profiles still reserve the full coast.

- The Java suite passed, including 8,192 seeded step vectors and tests
  for turning, jumping, flying, corners and release momentum.
- On the same short walking route in a disposable game,
  the slope test recorded zero boundary pauses, down from 21. Nine
  reversals, the inventory check, both sub-tick taps, reload and later
  walking passed. The Windows and Lua replay accepted all 693 recorded
  positions. Engine functions were simulated.
  Evidence `gameplay-movement-20261229-062456-73a28a489aef4a9d8c7788067e64526a`.
- Creative flight and resume passed in
  `gameplay-flight-20261229-062727-4d3bed8a75084d7f92b29f7b03d8a43a`.
  Offhand-boosted Elytra passed in
  `gameplay-elytra-20261229-062826-800bc8abdc8941019b7c0d8bbfd5b16c`.

These are standalone Minecraft checks. The fixed-patch count does not
measure Explore's route length or the KCD2 camera.

## Earlier walking from rest

A fresh direction edge can use the next client tick up to 25 ms early.
The render clock repays up to one eighth of each following frame until
the full lead has been returned. The server rate, normal client tick
path, key ownership, input acknowledgements and movement packets remain
unchanged. Reversals during movement cannot earn another advance.

**Standalone Minecraft with an independent Windows event reader.** Each
run scheduled 48 alternating W and S starts at 837 ms intervals. Times
are median / p95 in milliseconds, rounded down. The last column measures
from the server observation to receipt of the first-step wake in Windows.

| Run | Press to server | Wait after input dispatch | Windows wake |
| --- | --- | --- | --- |
| Before | 26 / 48 | 17 / 34 | 1 / 2 |
| First run | 12 / 28 | 0 / 17 | 1 / 2 |
| Repeat | 11 / 29 | 0 / 17 | 1 / 2 |

All three runs produced 48 matching grounded starts and 48 Windows
events with no source or boundary pauses. The new runs advanced 35 and
32 ticks respectively. Both repaid all advances. The test excludes
physical keys, KCD2 and the display.

- Baseline `gameplay-movement-20261229-061338-8f5fe5858fc74c49a82e3b6d2345f0fa`
- First `gameplay-movement-20261229-061808-fcdb2ba5fe184ccd81f6232b6940248a`
- Repeat `gameplay-movement-20261229-062144-ddebc3a407ff4ff08d0fc1318799b37b`

In `gameplay-movement-20261229-062002-aac36d20007341aea2d537cffcacf265`, ten
walking reversals, both sub-tick taps, inventory suppression and reload
passed. All 141 early walking observations matched, including 17 slope
steps. The fixed patch still applied the old air braking distance during
21 input ticks. The clock tests cover 15 through 360 FPS, repayment,
stalls, pause, overlap and elapsed time after release.

## Minecarts

Play now sends normal use, attack, board and inventory interactions to
Minecraft. The world layer draws the registered passenger, chest and
hopper cart renderers. Track alignment and off-rail moves check the
cart footprint against captured terrain. Riding has a distinct movement
flag through the Windows and Lua readers. A seated player cannot trigger
walking prediction. Shift and shutdown look for a safe nearby landing.

- `gameplay-cart-20261229-055519-0283c0a192e24e7b88e7b6fe9b69dcba`
  placed three carts on captured ground. The server recovered five
  diamonds and seven iron ingots from the two original inventory carts
  after reload. Breaking the passenger cart left both stores intact.
- `gameplay-ride-20261229-060418-560190ec2664427ebd87b7349d8321bb`
  travelled 4.01 blocks to a stop, dismounted with Shift, boarded again
  and stopped Play while riding. Reload found the same cart and a
  standing player 0.95 blocks away horizontally.
- `gameplay-ride-edge-20261229-060651-0195f32fb27e49ffbd5abf9819fbf278`
  omitted the stopper. The cart travelled 5.01 blocks and stopped with
  its outer edge at the coverage limit. Dismount, boarding again and
  reload all passed. Use `Test-GameplayRide.ps1 -Edge` to repeat.

The Windows reader and Lua movement script accepted all 128 and 142
recorded poses, including 68 and 79 mounted samples respectively.
Minecraft ran in standalone Survival. The Lua replay used simulated
engine bindings. The connected KCD2 view and physical controls still
need verification.

## Railway track

Play admits 92 vanilla states across the four rail types. The support
change covers a captured floor at the exact rail position. The ascending
end still requires a solid support. Water and material changes cannot
pass as a connection or power update.

`gameplayBlocksTest` passed. In `gameplay-rail-20261229-055008-ff9496c1537140f2b8683896c018d768`,
Survival placed seven blocks with both a powered slope and a curve.
The reopened client and server agreed on every cell. Breaking the high
support dropped a plain and a powered rail. Both entities were counted
and rendered. The first test expected the slope to flatten and was
corrected against `AbstractRailBlock.neighborUpdate`. Paired display and
controls are still unverified for track.

## Building on static wall contacts

The movement module can attach an optional wall normal to an eye sample.
It keeps the nearest full ray for occlusion, excludes entity hits and
requires a matching static-only hit before reporting a nearly axis-aligned
wall. Ground and empty views skip the third ray. The host and guest require
a finite opposing unit normal, a valid distance and a non-terrain result.
The client and server recheck the same air cell, reach, coverage,
obstructions, placement shape and collision. No support block is inserted.

The movement Lua tests, 322 host checks and the block, input and movement
JVM tasks passed. The Java checks cover all four signs and 1,524 distances.
The first isolated test tried to compute its ray at the temporary spawn.
The scenario renderer now waits for an admitted view.
`Test-GameplayWall.ps1` passed in `gameplay-wall-20261229-054043-719c6b08c39b46088e0d63bd6007c8ab`.
Five Survival wall placements and a normal adjacent placement consumed six
stones. A nearer wall hid the target behind it. A reload recovered all six
cells and breaking the extension selected the exposed block. These checks
use scripted wall evidence. Live KCD2 wall identity and alignment still
require a paired run.

## Pick Block in Play

The current chat profile sends middle-click in the world. The inventory
pointer and legacy profiles keep two buttons. A closer KCD2 actor suppresses
both picking and the hover outline. See [controls](GAMEPLAY_SESSION.md#pick-block).

- Native Release built and 53 CTests passed. The camera, block and input
  JVM tests passed. ReShade's input implementation determines the index.
- In standalone Minecraft, `Test-GameplayPickBlock.ps1` passed in
  `gameplay-pick-20261229-053110-588662e1d71d4325b749b804e2ef3cb3`. The guest
  and server matched on hotbar selection, moving seven slabs out of
  storage, refusing a missing Survival item and keeping 2,240 stones
  when Creative used a free storage slot. A nearer simulated obstruction,
  an immediate drop during the swap and a completely full inventory all
  prevented changes. The first run caught an acknowledgement left pending
  after a rapid command. The fix observes the hand and slot each tick.
  `Test-GameplayItemKeys.ps1` also passed.
- The add-on upgrade verified both profiles, preserved the previous backup
  chain and replaced one unarmed add-on. All five companion files kept
  their timestamps and hashes. The normal and add-on rollback preflights
  and both launchers passed. A synthetic test exercised both rollback paths.
  Physical middle-click capture and any simultaneous KCD2 response remain
  unverified. No paired game was started for this result.

## Riptide contact

The standalone Survival check `Test-GameplayRiptide.ps1 -Contact` passed
in `gameplay-riptide-hit-20261229-051738-e4675244876146c59d46e90fbb3e5ead`.
Minecraft applied 8 damage to the temporary actor, with two points of wear
for the launch and hit together. The ordinary melee regression also passed.

Inspected Yarn 1.21.1 build 3 `LivingEntity.tickRiptide` calls
`attackLivingEntity` at byte 72 and clears the spin flag at byte 135.
The bridge observes that specific call and its actual pre-travel box.
Sampling only at the end of a tick had combined two displacements and
prematurely reported walking. The first recording reproduced the KCD2
velocity rejection at position update 61. The corrected recording passed
all 82 updates and the hit through both Windows readers and both Lua
modules. The replay bound the recording to the test session and its first
actor. Its simulated health went from 100 to 60 once, even on duplicate
delivery. Real KCD2 contact remains unverified.

Native checks require a matching spin less than 300 ms old, overlap with
the same actor in the old and current sample, and a clear scenery ray.
They consume contact once per spin. The regular camera-directed melee
check stays separate.

## Riptide launches

Minecraft Survival recorded a 26.57-block launch and a stop at Z = -3.6899999
on the second cast. The player retained the trident with two points of wear.
The dry attempt and three-tick release cost nothing. The guest recorded
38 spinning ticks and no thrown trident in
`gameplay-riptide-20261229-050514-d27c7b323f354bf0bc08c83afbd2b763`.
Four real terrain admissions used synthetic surfaces. A local replay sent
all 140 recorded positions through the Windows validator, command formatter
and Lua movement session with simulated engine bindings. Neither KCD2
camera motion nor a native actor hit has been verified for this action.

The terrain guard retains the covered portion of a step that reaches a
missing tile. It checks the entire footprint again before movement,
including inside corners. The rapid movement allowance requires a server
spin, with one transition back to ordinary movement. Walking, glide and
command travel keep their own checks.

Java movement, block, combat and glide tests passed along with 294 host
checks and the Lua movement suite. The regular throw regression recorded
four throws, three Loyalty returns and the same in-flight trident after
a reload. A plain trident still landed and could be picked up.

## TNT hover through a chain reaction

Standalone Minecraft passed the slope check and a reload in
`gameplay-tnt-20261229-045407-c0b0353da8ed499aab65862feabb932a`. The
same level ray selected and ignited the upper charge at (2, 65, 0).
The world layer contained 1,636 bright pixels beside dark edges before
ignition and none on the isolated moving charge. Both fuses ended in
explosions. No active or frozen TNT remained. Only obsidian survived in
the ledger after reopening. The earlier flat layout also passed.

Both existing foreground TNT recordings, including the one with NPCs,
still pass the verifier. The new unattended KCD2 mode needs a live run.
It checks camera ownership and Minecraft frames separately from screen
composition.

## Direct camera replies

The camera worker now decodes and checks each XML reply's run and
sequence in the bounded C# reader. It prepares both the schema 3 aim and
the player look frame from the same request. HTTP acceptance, receipt
checks, cancellation and original timestamps still govern publication.
Log-only and old camera profiles retain their existing paths.

Replaying 144 first-person KCD2 replies produced the same aim and view
bytes as the preceding implementation. The 70 archived pairs with matching
sequences also matched their files. The other 74 saves had different final
XML and publication sequences. A synthetic third-person case checks the
two camera origins separately. All 264 movement-host worker checks passed,
including a forced failure between private file writes.

Across three warmed PowerShell runs per version, each reading and preparing
1,600 real XML samples, the median of run medians changed from 294.4 to
172.1 µs. Median measured allocation per pair dropped from 109,352 to
52,480 bytes. This measures host conversion only. Paired motion-to-camera
latency still needs a fresh run.

## Offhand flight boosts

The selected hand, slot, player, main item, rocket count and rocket components
must agree with the integrated server before the normal use packet is sent.
In standalone Survival run `gameplay-elytra-20261229-043645-4c815b72efcd4c959abef90f25f0ee4f`,
a repeated down edge spent one of three offhand rockets and recorded one
vanilla use. The main-hand iron sword remained equipped through landing.
The inventory held for 18 ticks, walking resumed and a grounded click
consumed nothing. Main-hand flight and crossbow rockets also passed.
The offhand boost has yet to run through live KCD2 input.

## Walking against static scenery

Implemented and compiled KCD2 static ray sampling on the exploration timer,
the temporary host snapshot and player-only vanilla movement collisions.
The existing 9×9 ground captures and their saved coverage stay independent.
The inspected Minecraft 1.21.1 Yarn build 3 `Entity.adjustMovementForCollisions(Vec3d)`
reuses the entity collision list for ordinary and step-up resolution. The
new mixin adds only vertical contacts that overlap the moving body.
The Lua service uses the same inspected physics binding as ground capture
with the static category from the installed `Cloth.lua`.

Verified in standalone Minecraft with simulated sensors. In
`gameplay-scenery-20261229-042742-43a2e95e52244f3691d90ff5ca2821d2`
both players stopped at x=1.060 m before a plane at x=1.400 m.
Holding forward while strafing moved 0.926 m sideways. Reverse, each
height independently, explicit clear and sensor timeout all passed. A
separate Lua → PowerShell → Java replay with simulated native physics gave
40 packets and 1,072 points within 0.47 mm of that plane. Median host time
for parsing and file publication on that replay dropped from 1.94 to
0.82 ms. The real KCD2 mask, actual scenery contact, frame cost and camera
latency still need paired verification.

## Crossbow fireworks

Six trigger pulls launched eight rockets, including a Multishot volley.
One plain rocket expired against the wall. The seven explosive ones
produced three acknowledged hits and a blocked target. Duration III
travelled 44 ticks before expiring. The Survival volley consumed one rocket,
used nine durability and took the nearby player from 20 to 16.66 health.

The [range check](GAMEPLAY_SESSION.md#crossbow-rockets) captured flight
and explosion particles from the Minecraft client. Replaying all 67
messages through the PowerShell, Lua and Java layers gave 58 traces,
seven preparations, two commits and the same three hits. Five empty
sweeps needed no commit. KCD2 APIs were simulated. Live rocket damage,
flight visibility and the living-body mask for Piercing still need the
paired environment.

## Crowded targets and falling arrows

A 65th arrow could end the session while older shafts were still embedded.
The native queue now counts outstanding traces and impacts separately from
settled arrows. The client reuses immutable poses until they change.
Dislodged arrows stay on approved ground and keep their spent state when
a saved wall breaks.

The [range test](GAMEPLAY_SESSION.md#crowded-targets) delivered 69 hits
from 69 traces, kept a maximum of 16 requests in flight, then released
all 69 arrows. All survived reloading, and removing the lower block moved
the remaining 41 onto terrain without another trace. This used Minecraft
and a local responder. Native gameplay remains a separate check.

## Piercing crossbows

The bridge now returns ordered contacts up to the next wall. Minecraft
chooses the actual hits, including nearer local entities. A single-use
reply carries the damage for that part of the flight. KCD2 rechecks
identity, age, geometry and cover before every health change. A failed
target stops further changes in that batch.

`Test-GameplayPiercing.ps1` fired three real charged crossbows in a
disposable world. Piercing I hit two targets and spared the third. A
Piercing IV arrow hit three across two ticks and stopped at 5.53 m.
Piercing II hit one and powered a target at 1.95 m, shielding the NPC
behind it. The six Minecraft rolls totalled 58 damage. Offline replay of
those four segments and four impact batches through Lua, the PowerShell
host and the Java reader confirmed 290 HP across 100-HP simulated targets.

The bow, Multishot and trident checks passed, including an actual trident
save and pickup on reload. Fixed a fixture aim that could put its wall
outside the capture after a few centimetres of recoil. The projectile host
passed 352 checks and Java combat and world suites passed 737 and 114.
The Lua combat test covers contact order, changing cover, moving actors,
partial failures and old grants. KCD2 physics and live Piercing hits
remain unverified.

## Larger TNT chains

The native scan now spends the explosion ID immediately if it finds no
eligible actors. Every other successful scan keeps the separate damage
commit. An expired, missing or rejected reply still stops the exchange.
Chain children inherit the discarded parent's attribution without counting
the parent as another visible charge.

`Test-GameplayChain.ps1 -Stack` placed 20 blocks on two levels, lit four by
hand and observed 16 chain ignitions in an isolated Minecraft client and
integrated server. All 20 exploded. The saved ledger and final depth frame
were empty, with no suspended fuses. In the delayed zero-actor simulation,
the older exchange used 40 replies and cleared 209 ticks after ignition.
The one-reply path used 20 replies, peaked at 16 active charges and cleared
in 144 ticks. The local run without the exchange took 106 ticks. These are
individual runs with randomized fuses. The ten-charge case retained all
ten explicit commits. Java, PowerShell and Lua checks covered empty scans,
duplicate IDs, false claims of damage and a subsequent real grant to a
test actor. Live KCD2 timing and NPC retesting remain pending.

## Movement and camera collision validation

The PowerShell movement worker now calls its C# reader once to validate a
new position. The reader checks the original JSON types and field names,
then returns the same PowerShell object format. All identity strings use
ordinal equality. The reader can reuse box dimensions when the entire
packed string matches. It still validates the camera origin, player
distance, sequence, clock, movement mode and terrain bounds each time.

Local replay used a captured position with an in-memory source. Each
case measured validation and Lua command preparation for 1,100 updates
after warmup. The 512-box payload exercised the maximum size.

| Camera boxes | Step | Median before | Median after | Allocation before and after |
| --- | --- | ---: | ---: | ---: |
| 0 | Continuing | 440 µs | 110 µs | 113 to 69 KB |
| 0 | First | 600 µs | 131 µs | 116 to 71 KB |
| 512 | Continuing | 1,268 µs | 247 µs | 404 to 158 KB |
| 512 | First | 924 µs | 295 µs | 407 to 159 KB |

A separate replay used the saved payloads and timestamps from 256
KCD2 sessions. Both readers rejected the same four older payloads.
The other 252 produced identical Lua commands, including nine glides
and 151 positions with non-empty geometry. This comparison isolates
decoding. It does not measure the live KCD2 camera or validate the
original game process again.

All 259 host checks, the Windows/Java exchange, terrain reader and host
suites, HTTP connection tests and local listener ownership test passed.

## Repeated movement input reads

A Play input poll used to rebuild all 64 retained events even when
only the camera changed. The reader now validates every header, compares
the already-consumed bytes against a private snapshot and parses each
new event. Any change to the retained part triggers a full check. The
reader reuses its acknowledgement buffer. No allowances changed for
timing, ring capacity, activation or process identity.

In a warm JDK 24 replay with one W event every 50 reads, the median
cost per poll went from 509 to 118 ns and allocation from 3,354 to
116 bytes. The replay used 21 batches of 10,000 polls per case. With
a new event on every read it went from 548 to 169 ns. Measurements
cover Java decoding alone. They do not predict end-to-end camera delay.

The Win32 test delivered 70 events in order across a wrap, updated
the camera without replaying a key and verified all acknowledgement
fields at shutdown. The input, stream and gameplay wire suites passed
963, 873 and 13,984 checks respectively.

## Waypoints in Play

`Test-GameplayWaypoint.ps1` saved three named positions through
Minecraft chat. It rejected a duplicate, visited the original, added
a stone over another mark and reloaded at Y 64.1175. The reopened
world retained the names and started with guidance off. Visiting the
blocked mark left the player at home and preserved the previous trip.
After mining the obstruction the visit succeeded. The two sessions
completed eight trips with matching departure and arrival receipts.

The HUD showed 764 guide pixels while tracking, zero in inventory,
440 on arrival and zero after turning guidance off. This is a real
Minecraft capture. Check the position below the KCD2 compass in a
future paired run. The guide is a straight bearing, without pathfinding.

Storage uses Yarn 1.21.1+build.3 `DataCommandStorage.get/set` under
`minecome:waypoints`. All writes run on the integrated server.
Visits pass through the existing Play teleport code. The movement
suite covers malformed and foreign storage, name collisions, capacity,
wrapped yaw, vertical differences and removal of the active mark.

## Wooden signs

`Test-GameplaySign.ps1` opened the real sign editor in Survival.
It saved three lines, re-opened the oak sign, inserted text at the
start, applied glow ink, yellow dye and wax, and tried editing again.
Movement while typing stayed suppressed. The oak and spruce wall
labels matched in the client and integrated server after restarting.
Removing the backing stone detached one spruce sign. The oak sign
kept its text, colour, glow and seal.

`Test-GameplaySignBlast.ps1` caught a rejected floor click beside
obsidian. Minecraft chose the wall. Sign and light placement now
check the actual winning support. The repeat run kept Home down in
the editor with one live fuse. TNT exploded, the sign disappeared,
two late text events were discarded, and E and slot selection worked
again. Only the obsidian survived. The shaped-block and lamp tests
passed, including reload. All six anvil phases passed with the shared
keyboard handler.

The editor uses the pinned Yarn 1.21.1+build.3
`AbstractSignEditScreen.blockEntity` and `render`. The placement
and support checks follow `VerticallyAttachableBlockItem.getPlacementState`
and `SignBlock.canPlaceAt`. Only vanilla block entities store the text.
The Java ledger checks cover 440 regular sign states. These runs used
dry signs inside real Minecraft. KCD2 keyboard delivery and the
composed view still need a paired run.

## Firing into a Minecraft wall

The native combat module used to count an arrow or snowball that
stopped on a nearer Minecraft block as still flying. Sixteen of those
within ten seconds could reject the next launch. New launches carry
the IDs of flights completed locally, including unused actor contacts.
Each layer verifies the list before consuming it. The 16 active
flights limit, session history and one-use damage grants remain.

`Test-GameplayRange.ps1` sent 20 Creative snowballs into a target in
3.04 seconds. The actual server recorded 20 uses and 20 hits over 61
ticks. The standalone peer accepted 40 segments, neither client nor
server retained a projectile, and the target returned to zero power.
The Lua test ran 45 launches with retirement and separately refused
a seventeenth simultaneous flight and damage after retirement. The
PowerShell projectile host passed 258 checks. A paired live firing
range still needs KCD2.

## Faster Multishot flight

`scripts/Test-GameplayCombat.ps1 -CrossbowCheck` now puts the final
synthetic wall 13.5 m away. Minecraft fired three real arrows, each
travelling five segments to its scenery contact. The interval from
the first arrow's creation to the last wall contact fell from 1060 ms
to 444 and 446 ms in two runs. Total held projectile ticks across all
five shots dropped from 50 to 14. The same run verified four scenery
hits and one actor hit. These are isolated game measurements with a
synthetic 25 ms host loop. KCD2 timing remains to be measured.

The worker can send another arrow's immutable segment immediately
after accepting a reply. An actor contact reserves the next dispatch
until Minecraft resolves the hit. A first regression lost the damage
receipt for a returning Loyalty trident. Pending impacts now outlive
the rendered flight. The repeat verified eight damage, three returns
and the same fourth weapon after restart. Bow, snowball, egg, potion,
experience bottle, pearl, target and paired TNT checks passed. Shutdown
rejects late offers while respawn drains an issued request in order.

## Camera polling after the first shot or blast

The camera worker used to parse and serialize the most recent projectile
and blast requests on every poll, even after both had been handled.
It now reads both bounded files but skips JSON work when the text
matches the last accepted request exactly. Identity, sequence, clock,
grant and acknowledgement checks stay active. Tests include a changed
file with identical length and modification time and a repeated bad
request.

In 600 local PowerShell polls with one unchanged request in each file,
median time fell from 3.62 ms to 0.40 ms and p95 from 7.31 ms to
0.60 ms. Allocations on the worker thread averaged 126 KB per poll,
down from 1.30 MB. Both trials dispatched exactly two commands. This
measures the urgent command check alone. Projectile, blast, combat and
movement host tests passed. Live camera timing still needs a paired run.

## Redstone target practice

Compiled and verified in isolated Minecraft with an empty synthetic
host. `Test-GameplayTarget.ps1` placed a target and lamp, then used a
snowball. The server recorded a hit at strength 15 and the lit lamp
was visible to the renderer. Both reset. A second hit primed two
adjacent TNT blocks together. Both exploded. No fuses or blocks
remained 26 ticks later. Four clear projectile segments and zero
native damage receipts were recorded. The block and world tests
also passed. The composed KCD2 view has not been checked here.

## Climbing a scaffold

Implemented, compiled and checked in a separate Minecraft Survival
world. `Test-GameplayScaffold.ps1` built three levels by clicking low on
a column, walked inside and climbed from Y64 to Y67. A top click added
a side platform with distance 1. Shift returned the player to Y64. After
a second launch the four pieces survived and mining just the base
cleared all four, with one collected and three drops on the ground.

The first run blocked a vertical climb near the surveyed edge by
reserving horizontal space for a sprint jump while standing still.
The fix keeps the velocity and sprint checks and lets a stationary
player climb. The block, movement and mineral tests passed as did the
separate swimming and Creative flight runs. Wet scaffolds and the
combined KCD2 view remain unverified.

## Fishing in a player-built pond

Rod clicks use Yarn 1.21.1+build.3 `FishingRodItem.use`, with the
bobber's movement clipped only at the edge of captured ground. The
registered renderer draws the line and float. The effect pass now
includes Minecraft's fishing, splash and bubble particles.

Two isolated Survival runs of `Test-GameplayFishing.ps1` caught cod
and awarded 5 and 4 XP. A slot change cleared the first cast each time.
The second run measured 455 red float pixels and 684 dark line pixels
with depth on the first cast, zero on release, then 353 and 681 on the
second cast. A bite followed by retrieval used one point of durability
and cleared the hook. Water effects appeared in 702 frames.
`Test-GameplayThrowing.ps1` also passed four throws. Live KCD2 fishing,
native rivers and hooking native actors are outside these results.

## Concrete powder

The Play palette now has all 16 powder colours. Dry powder uses the
existing falling-block support and rendering. A colour change needs the
matching vanilla neighbour update, placement or landing. Falling powder
may replace a tracked water cell. The final write check covers the fast
water hit that can bypass the normal support test in Yarn 1.21.1+build.3
`FallingBlockEntity.tick` at 77–228 and 326–446. The mixins observe
`ConcretePowderBlock.getStateForNeighborUpdate` and `onLanding`.

- **Standalone Minecraft** passed `Test-GameplayPowder.ps1`. Cyan powder
  fell after mining a dirt support and hardened on a bucket pour. A red
  diagonal remained dry. After reopening, magenta powder replaced the
  saved source with matching concrete. A pickaxe cleared the centre and
  lime powder fell from a ledge into the refilled pool. All seven owned
  states matched with zero rejected actions and no lingering entity.
- `Test-GameplayConnectedBlocks.ps1` checked the registered palette of
  478 materials and 7,411 states. `Test-GameplaySand.ps1` passed both
  launches. The block and movement suites passed 155,473 and 326 checks.
  KCD2 has not been run with powder.

## Selection outline in the world compositor

`Test-GameplayWorldBlocks.ps1` saved the raw colour and depth layers from
a matching stale and live aim at an oak log in Minecraft. The visible edge
had 904 paired light and dark samples, zero after an obstruction or miss,
and 904 again after a save and reopen.

Run `scripts/Test-GameplayOutlineReplay.ps1 -EvidenceDirectory <world-blocks run root>`
with the Release `minecome_world_reprojection_tests` target. The production
shader on D3D11 WARP matched every in-frame reference sample to within
one output pixel at 2560×1440. The five views included two opposing
camera turns and two lateral steps while turning. A synthetic surface
at 0.5 m hid all five views without leaks. Passing the stale frame twice
failed as expected. All 53 native tests passed. This replay uses real
guest layers and simulated host depth. A fresh live Play run is pending.

## First movement between camera requests

The mapped worker can now tag a solo, server-confirmed first step when
the next camera request is not due. KCD2 uses the same first fraction
as a [paired step](#first-movement-in-a-paired-camera-request).
Only the next legitimate camera reply can report movement. The solo
path issues no additional request and preserves the original motion
segment, timer and endpoint. It leaves pending views alone.

- **Standalone** passed 248 simulated transport checks and all 53 CTest
  cases. The worker emitted one matching pose-only marker, one matching
  paired marker and no marker on the legacy file route in separate runs.
  Pre-write and post-write checks reject unsafe input, failed position
  writes and inconsistent readbacks. Old 104 m travel evidence still
  passed verification.
- **Simulated timing** in `runtime/evidence/latency-20261229/solo-sweep.log`
  used 121 arrival offsets per rate at 60, 83, 100, 114 and 144 Hz, with
  camera readback one engine frame behind position. Of 605 trials, the
  first sample showing movement arrived earlier in 456 and tied in 149.
  At 100 Hz the mean delay from pose delivery to that sample fell from
  15.868 to 10.868 ms. This excludes input, dispatch and presentation.
- **Pending live** measurement in KCD2. Record `solo_writes` and
  `paired_writes` on the 48-start route before claiming a change in play.

## Grass and flower growth

Minecraft's own grass and flower selection now runs over owned grass
blocks. Candidate cells must be clear, loaded, inside the captured
terrain and within the remaining build budget. Both halves of a tall
plant must agree before the bridge publishes them. A grass meal needs a
server use receipt even though the block under the crosshair stays turf.

- **Compiled and checked** with 154,678 block checks and 326 movement
  checks. Grazing still changes the soil independently of plants above.
- **Isolated Minecraft** passed `Test-GameplayMeadow.ps1` in
  `gameplay-meadow-20261229-010725-c8d3f3eecf1e4fbd979a242d8f0c6f70`.
  Grass spread to two roots. Both grew taller, as did a manually planted
  fern. A sunflower dropped a copy, survived a relaunch and dropped
  again after a single upper-half break. The world layer went from
  6,494 yellow petal pixels on reload to zero above the stem after cutting.
  The two drops and all eleven remaining cells matched the saved world.
- **Live KCD2** composition remains untested for the new plants.

## Cooking on campfires

Both campfire types use Minecraft's block entity, food recipes, shovel,
ignition tools, signal smoke and waterlogging. The renderer draws the actual
food slots and the translucent smoke layer. A food click needs a free slot,
a vanilla recipe and a new server interaction statistic. It never writes
the inventory or completes a recipe on a bridge timer.

- **Compiled and tested** with 154,613 block checks and 326 movement checks.
- **Isolated Minecraft** passed `Test-GameplayCampfire.ps1` in
  `gameplay-campfire-20261229-005238-9be31f2bf1e84a00a14afce06030b90a`.
  A Survival player placed, extinguished and relit the fire. Four portions
  of beef stayed on the logs across a normal save and relaunch. All four
  steaks dropped after cooking, rendered and entered the inventory on foot.
  The captured cooking layer showed food, flames and smoke.
- **Isolated water and ignition** passed `Test-GameplayCampfire.ps1 -Water`
  in `gameplay-signal-fire-20261229-005853-14876a829d6b452da3048417fc4c6e33`.
  A soul campfire on hay kept its signal flag and one portion of cod
  through a bucket pour, water collection and fire charge relight.
- **Live KCD2** composition remains untested for this addition.

## First movement in a paired camera request

A normal first-person ground start can now take its first partial step
in the KCD2 game-thread camera callback when both commands arrive in
the same frame. Minecraft must have confirmed the grounded movement.
The host must pair that exact sequence with a view and the Lua follower
must still be at the confirmed starting point. The fraction is less
than a quarter of the step. The scheduled timer keeps the original
segment and deadline. The camera still needs a real engine readback.
File transport, subsequent strides, flight, relocations and superseded
requests keep the timer path.

- **Built and checked** with 244 PowerShell checks and 53 native and
  Lua tests. The mapped worker sent one matching step number in the
  paired sample. The legacy path sent none. The Lua cases cover delayed
  camera movement, cancellation, stale poses, slopes and readback errors.
- **Isolated Minecraft** marked all 48 starts. Scripted input reached
  server movement at a median of 26 ms and p95 of 47 ms. The paired
  callback happens downstream and cannot reduce that guest interval.
- **Simulated engine** with a camera following on its next frame. In
  105 paired comparisons over 60–144 Hz the initial write happened
  5.44 ms earlier on average and the changed sample arrived one frame
  sooner. The equivalent live gain is unknown. The next KCD2 route
  reports `paired_writes` and `paired_views` in `KCD_START_MATCHES`.

## Night encounters in Survival

`/minecome encounters on` enables [night encounters](GAMEPLAY_SESSION.md#night-encounters)
in Survival-start worlds. Previous site data loads with encounters off.
The new code addresses the missing Minecraft floor under captured terrain.
Vanilla handles the resulting mobs. No KCD2 actor or time change is involved.

The build passed 154,492 block, 326 movement and 444 combat checks.
An isolated Survival world admitted four eastward tiles and stayed quiet
at noon. At midnight the server spawned a zombie at (28.5, 64, 0.5).
The same UUID reached the client and the render submission. The preference
survived reopening. Turning it off stopped the midnight checks and added
no mobs. A separate daylight walk reopened with both original sheep
and no duplicate herds. The other three night species and live KCD2
presentation have not been verified in this scenario.

## Seeing a hit, mining strike or burning fuse

The world pass draws selected live Minecraft effects at their own
depth, with separate limits for block debris, opaque sprites and lit
sprites. Normal block input now swings the hand and brings back the
fragments from a sustained Survival mining action. Rendering never
advances a fuse or spawns a particle.

The Java build and isolated guest checks passed. Mining showed 3,037
and 4,049 pixels of debris in front of the stone and none after release.
The terrain depth check still required zero pixels behind the foreground
and after the last chip faded. The saved cow took one hit from 10 to 3
health with a visible sword sweep and three damage sprites submitted.
Two powered charges showed 287 smoke pixels above the settled models,
then both exploded. The ten-charge test with delayed acknowledgements
finished with ten explosions and zero remaining world pixels.
The changed outline also survived reopening. A live KCD2 composite
of these effects remains to be checked.

## Joining a walking update and a camera request

On the December 27 route, 95 poses went out within 3 ms before a
separate camera request. The host can now advance that request by up
to 3 ms to join a continuing, near-straight walk. It never holds a
movement update. Only earlier late requests can fund the advance.
A full 10 ms remains available for the first stride. Reversals,
compound commands, pending receipts, invalid timing and steep height
changes cannot use this path. The route prints `KCD_WALK_VIEWS`.

All 231 host contract checks passed. A separate scheduling replay used
the last 64 camera timings each from the 20:24:52 and 02:05:05 UTC
runs. Across 600 simulated walking phases per recording, the new code
could join 14,208 of 14,644 and 15,228 of 15,312 timing opportunities.
The average advance at eligible joins was 1.58 ms. A stress simulation
of 1,228,800 dispatches stayed inside the long-run 50 Hz budget. These
are scheduling checks. A new connected route is needed for an actual
camera or FPS comparison.

## Gathering sand on foot

Survival exploration can now supply sand, red sand and gravel from
six-block deposits, on separate tiles from ore and livestock. The world
retains a separate set of depletion markers. Old site indices load unchanged.
Only owned and loaded cells appear in `/minecome survey sand`,
`/minecome survey red_sand` and `/minecome survey gravel`.
They do not replace ore in an unfiltered search.

Two isolated sessions of `Test-GameplayBank.ps1` (16:09:35 UTC) walked
17.36 m in real Minecraft across four new synthetic terrain tiles, generated
a bank, hand-mined a sand block, collected the drop and reopened at the
saved position with one sand item, five remaining bank blocks and all nine
starting rocks. No commands or new generation on reload. The separate
eastward trail still passed, including both sheep on reload. Layout tests
passed 3,208 cases including depleted sites, invalid indices and slopes.
A walk to a deposit on a live KCD2 landscape is pending.

The Windows PowerShell handoff now retains the local chain test, grazing,
skeleton and survey-patch options. All 920 checks passed under each shell.
Play preflight and the session guard passed.

## Sand and gravel

The falling block controller reserves space for anvils, sand, red sand
and gravel together. The original anvil tags survive upgrades. Each block
can transfer ownership only after landing successfully in an empty
available cell. Sand and gravel cannot acquire anvil wear or open a screen.
A swept footprint limits knockback for falling blocks, item drops and
experience orbs at terrain edges. It leaves vertical motion unchanged.
Inspected Yarn 1.21.1+build.3 `FallingBlock.scheduledTick` 29..37,
`FallingBlockEntity.tick` 42..45 and 446..512, `ItemEntity.tick` 261..264,
`ExperienceOrbEntity.tick` 335..338 and `ColoredFallingBlock`.

Two isolated Minecraft Survival launches passed `Test-GameplaySand.ps1`
(16:00:22 UTC). Five placements, two dirt supports mined, two actual
falls, 36 frames showing falling models and three settled blocks. The
same three cells reopened with no extra entity. `Test-GameplayConnectedBlocks.ps1`
at 16:02:53 verified 462 materials, 7,395 dry states and 6,890 waterlogged
states. The block suite passed 154,151 checks. All six launches of
`Test-GameplayAnvil.ps1` (16:03:59) passed. An anvil saved in flight
resumed and landed once. Repair, combining enchantments, wear and
full-inventory handling remained intact. The two dropped-item sessions
at 16:07:23 also passed, including pickup after reload.

The latest outline run (16:01:42) measured 1,108 dark and 904 bright
changed pixels against the same oak block. All 904 bright pixels had a
dark neighbour. A miss, blocked view and stale target cleared the line.
Restoring the aim and reopening produced the same counts. This is
Minecraft layer evidence. Live KCD2 composition is pending.

## Powered charges and hostile mobs

Redstone ignition now covers either placement order. The observer
associates each receipt with a live fuse, its ignition cause, exact cell
and request time. Each registered explosion can light more TNT up to
the 16-entity limit. Creepers keep their vanilla identity. No tagged fuse
can damage KCD2 NPCs without a matching live Minecraft player as its
actual attacker. Inspected Yarn 1.21.1+build.3 `TntBlock.onBlockAdded`
15..29, `neighborUpdate` 2..16, `onDestroyedByExplosion` 37..80 and
`CreeperEntity.interactMob` 7..127 and `explode` 25..71.

Plain creeper, skeleton, zombie and spider eggs use the existing
collision, targeting and entity rendering paths. The projectile layer
accepts arrows of tracked skeletons as well as pillagers.

Real Minecraft trials on disposable saves passed on 28 December.
`Test-GameplayPoweredTnt.ps1` at 15:57:02 UTC verified three placements,
two powered fuses and two explosions. The source was removed by hand and
the world cleared at tick 87. In `Test-GameplayCreeper.ps1` at 15:57:50,
the mob detonated, destroyed glass and started a 22-tick chain fuse.
The real cause remained the creeper. The delayed bridge replay at 15:58:29
prepared and committed all ten charges. No paused fuses or pixels remained.

`Test-GameplayRaid.ps1 -Skeleton` at 15:59:09 observed the bow draw,
matched the arrow at launch, render and impact and measured 20 to 16
health in Survival. The controlled night check excludes unrelated wild
spawns. Spiders and zombies are build-checked. These trials did not
launch KCD2.

## Sugar cane and paper supplies

Fresh Survival saves have one cane in the main inventory. Both free
hotbar slots, existing inventories and the previous starter counts are
unchanged. The block path validates actual owned soil, water and cane
segments. Growth reserves space in the same construction ledger before
the vanilla tick can add a block. The ledger retains the exact age.
Client rendering can use the same plant with a delayed age counter,
since the 16 possible ages have one model. Bone meal remains unavailable.
Inspected Yarn 1.21.1+build.3 `SugarCaneBlock.randomTick` offsets
2..126 and `canPlaceAt` 2..139.

`Test-GameplayCane.ps1` passed across two isolated Survival launches
(`gameplay-cane-20261228-153544`). A dirt block beside a waterlogged
slab supported a plant through 32 scripted vanilla random ticks and
two extensions. Reopening and harvesting the two upper segments left
the root and yielded two cane. `Test-GameplaySupplies.ps1` passed three
launches with no setup commands, duplicate supplies or extra outcrops
(`gameplay-supplies-20261228-153401`). The block suite passed 153,311
checks. Live KCD2 presentation and natural growth timing remain separate.

## Survival mining progress on the block

Mining uses Minecraft's own break stage and destruction layer for ordinary
block models. It requires an active held strike and the same confirmed
hover block. The border's bright core uses a small view offset to avoid
depth conflicts on sloping edges. The depth test remains enabled. Special
block-entity damage overlays are still separate work. Inspected Yarn
1.21.1+build.3 `ClientPlayerInteractionManager.getBlockBreakingProgress`
0..22, `WorldRenderer.render` 1818..1928 and `BlockRenderManager.renderDamage`
1..51.

The real Survival run `gameplay-mining-20261228-152857` compared the same
visible stone face before, during and after a partial break. At stages
1 and 6 the image changed by 1,600 and 11,162 sampled pixels. Releasing
the button restored every sampled pixel. A subsequent pickaxe strike
produced one cobblestone for one durability point. All four captures had
a visible, depth-matched bright outline at all 772 sampled locations.
`Test-GameplayMining.ps1` uses an isolated Minecraft server and client.
The new overlay has not yet been observed through the live KCD2 pass.

## Visible TNT explosions

The main view reads the active client particle manager's lit queue on the
render thread and submits living Minecraft explosion sprites in the same
world projection and depth buffer as the blocks. The independent effect
camera leaves input, hands and sound unchanged. Empty-world optimization
resumes after the last particle. The only new mixin provides read access.
Inspected Yarn 1.21.1+build.3 `ParticleManager.renderParticles` 1..254,
`ExplosionLargeParticle.getType` 0..3, `ExplosionEmitterParticle.tick`
3..154, `BillboardParticle.buildGeometry` 4..55 and the lit sheet.

`Test-GameplayChain.ps1` passed with 10 explosions and 20 delayed local
replies. The cloud persisted after the scene had zero TNT blocks and
entities. A frame with 63 particles had 282,527 nontransparent pixels
with valid world depth. The later frame contained zero world pixels.
See `gameplay-chain-20261228-151656`. The standard Survival TNT and
destruction reload also passed (`gameplay-tnt-20261228-151754`). Both
are real Minecraft captures. Live KCD2 composition remains to check.

## Shearing and grazing in Survival

New sheep sites can supply an eight-block grass bed. Existing saves
keep their pastures. The server checks available block capacity, open
space and ground before installation. Failed spawns roll back the
animals and turf. The ledger admits vanilla changes between owned grass
and dirt. Inspected Yarn 1.21.1+build.3 `EatGrassGoal.tick` offsets
91..168 and `SpreadableBlock.randomTick` offsets 3..17 and 89..144.

`Test-GameplayTrail.ps1 -Graze` passed across three isolated Minecraft
launches with synthetic terrain (`gameplay-trail-20261228-151004`).
The initial 12.73 m walk and reload preserved two sheep and all eight
pasture blocks with no commands. The third launch equipped shears via
chat and exercised the normal use action. One wool dropped and the tool
lost one durability. The same sheep regrew its coat after 20 scripted
goal ticks, leaving seven grass blocks and one dirt block. This tests
the vanilla meal and regrowth. Natural AI timing and live KCD2 remain
unverified. The block suite passed 153,001 checks.

## A visible border on the current mining target

The separate Minecraft world layer now draws a bright stroke inside a
dark one along the actual outline shape. Both use the same depth and
camera as the model, including rendered block entities. Selection still
requires the controller's current admitted target. Inspected Yarn
1.21.1+build.3 `RenderLayer.draw` offsets 0..12, the lines render phase
and `ShaderProgram` line-width lookup. No new mixin or native binary.

`Test-GameplayWorldBlocks.ps1` passed in real Minecraft, including save
and reopen (`gameplay-world-blocks-20261228-150712`). Against the same
oak log without an outline, 1,121 visible wood pixels darkened and 891
brightened. All 891 bright samples had a dark neighbor within three
pixels and depth within 3 cm of the wood. Missed, obstructed and stale
aim produced zero such pairs. The line returned after inventory.
`Test-GameplayDepth.ps1` also passed foreground terrain occlusion
(`gameplay-depth-20261228-150923`). This checks the actual layers before
KCD2 composition. A fresh live comparison of the new colors is pending.

## TNT bursts at terrain boundaries

A primed charge could leave part of its 0.98 m footprint outside the
captured area. The tick guard then kept pausing its fuse. A copy of a
December 23 save contained this geometry. The fix limits the horizontal
sweep including tile gaps, allows short inward recovery from an overlapping
clear cell, and hides truly unsupported charges until they can run safely.
Vanilla still moves, decrements, discards and explodes the entity.
Inspected Yarn 1.21.1+build.3 `TntEntity.tick` offsets 5..16 and 60..91
and the explosion velocity update at 855..858. No new hook was added.

Real isolated Creative chain tests at the patch boundary gave these results.

- The old build exploded 2 of 10 and left 8 paused after 160 server ticks
  (`gameplay-chain-20261228-145023`). With the fix all 10 exploded
  (`gameplay-chain-20261228-145206`). Reopening a disposable copy of the
  original failure recovered all 8 saved charges without a setup command.
- The connected path admits the final vanilla tick before a new prepare
  timestamp is taken, one source at a time. A local responder delayed all
  20 replies by at least 75 ms. Both runs finished with 10 UUIDs, 10
  prepares, 10 commits, 0 remaining entities and 0 saved blocks. The first
  cleared in 154 ticks from the last ignition (`150358`). With direct
  notification to the server, 16 of 20 replies beat the next ordinary
  check and clearance took 138 ticks (`150630`). Random chain fuses
  vary. These runs had zero actors and do not measure live NPC damage.
- Java block, combat and world tests passed, as did the PowerShell blast
  and combat checks. The existing KCD2 damage check remains a separate
  test for real actors and scenery.

## Finding livestock on foot

Survival terrain can now populate a pair of sheep, cows, chickens or
pigs at clear sites. The server checks the floor, neighboring cells,
player distance, loaded chunks, entities, mob rule and local population.
Pasture IDs persist alongside the mineral index. The existing mineral-only
index remains readable. Vanilla controls mob AI, tracking, drops and save
data. Inspected Yarn 1.21.1+build.3 EntityType.create (72..190),
SheepEntity.initialize and ServerWorld.spawnEntity.

The two-launch `Test-GameplayTrail.ps1` run used real Survival with
four additional synthetic terrain tiles, ordinary movement input and
zero setup commands. After 12.73 m it found six remote mineral cells
plus two adult sheep, with matching IDs in both worlds and the rendered
layer. Both sheep and all fifteen cells survived reopening at the same
position. No second herd or outcrop was generated. Evidence prefix
`gameplay-trail-20261228-144549`. The isolated block suite passed 152,614
checks. Live KCD2 scenery and other generated species remain separate.

## Redstone ore in Survival

Redstone is now one of the regional ore rolls. Both stone and deepslate
varieties support vanilla lighting and mining. A change of the lit property
preserves ownership, but changing ore type or substituting a lamp is denied.
Inspected Yarn 1.21.1+build.3 RedstoneOreBlock.onBlockBreakStart, onSteppedOn,
onUseWithItem, light and randomTick. See [Finding ore](GAMEPLAY_SESSION.md#finding-ore).

In isolated Minecraft, `Test-GameplayOre.ps1` placed four ore blocks,
interrupted two attacks, found both lit variants through chat, then mined
the other two with an iron pickaxe. The server produced eight dust and
two tool uses. Both lit blocks persisted. Five world captures passed in
`gameplay-ore-20261228-143409`. The 152,116 block checks include 2,415
mineral and survey checks.

Off-center shelves and a smaller fallback shape now preserve the original
ore roll on slopes. Replaying validated heights from seven previous
KCD2 routes against 50 seeds per eligible tile gave a safe geometric
candidate in 1,500/1,500 cases, up from 1,330/1,500. This measures fit
before live player, terrain, entity, chunk and capacity checks. The ore
fixture used supplied ore blocks. Live multi-region mining remains separate.

## First-step camera follow-up

An ordinary solo first step can use previously earned camera time when
its response completes, even if it was too early to share a request.
The next dispatch spends that allowance once, with at least 10 ms
between dispatches and a long-run limit of 50 samples per second. The
host checks for an earlier acknowledged XML reply after rearming its
watcher. A duplicate accepted position can no longer make Lua forget
the first-step camera while it waits for the engine to catch up.
The original camera deadline, handoff time and verified feet remain intact.

The race fixture initially published one of two camera pairs. It now
publishes both while a concurrent rejection still blocks the second.
All 208 host checks passed. The new Lua regression reproduced an old
eye at one of three duplicate timings before the fix and now covers
all three plus a turn and expiry. Across 4,608 simulated eligible
starts at 50–144 FPS, the first changed eye arrived earlier in 3,161,
unchanged in 1,447 and later in zero. Replaying observed response
times from two runs gave 2.17 and 3.63 ms mean scheduling savings
among eligible unpaired starts. Both estimates are simulations.
Use `follow_samples_advanced` in the next live `KCD_START_WAKE` report.

## Early Survival cobblestone

The [renewable generator](GAMEPLAY_SESSION.md#lava-and-cobblestone) now has an early-game
recipe using eight dirt blocks, a waterlogged oak stair and lava. In
isolated Minecraft, `Test-GameplayGenerator.ps1` verified every placed
cell, both wooden pickaxe uses, regeneration after mining, cobblestone
loot and the final obsidian reaction. The fixture supplies the finished
materials and tools. This was a real client and integrated server run,
without live KCD2. Evidence prefix `gameplay-generator-20261228-142403`.

## Mineral outcrops and survey

Fresh Survival worlds opt into ore generation. Each admitted region can
supply one small cluster on safe terrain. Generation requires grounded
movement, loaded air, clearance from entities and construction, and
available capacity. Minecraft's server places ordinary blocks in the
owned build and records depleted sites with the world's UUID. The survey
command checks the actual loaded state. Inspected Yarn 1.21.1+build.3
PersistentStateManager.get, readNbt 107..130, PersistentState.writeNbt,
World.setBlockState and the existing Fabric command registration.

Java passed 96 world, 326 movement and 151,990 block checks, including
2,289 mineral layout, survey and persistence checks. The three-launch
Survival run `gameplay-supplies-20261228-140456-acc31e60179d496d812d064e9c147cf1` confirmed nine
mineral blocks, command-free crafting through the pickaxe, one mined
stone, one cobblestone collected, one wear and no regeneration on return.

The first centered layout could not fit the captured slope. Shifting it
along a tile edge gave three choices on each of four prior spawn
captures. `scripts/Test-GameplaySurvey.ps1` passed on both a synthetic
slope and a replay of the recorded starting grid
(`gameplay-supplies-survey-20261228-141255-5db914e42f85476a9d1e1dabfda445c3`). The client drew nine
blocks and correctly reported coal, iron, stone and missing diamonds in
chat. These are isolated client and server results. Live composition
and exploration through multiple remote deposits remain to be checked.

## Survival start

[Play-Survival.cmd](../Play-Survival.cmd) selects a separate persistent
instance. The fresh-world path selects Survival in vanilla LevelInfo and
the first owned server ticks provision an empty local inventory once.
The existing-world path never selects a mode or grants supplies. Inspected
Yarn 1.21.1+build.3 IntegratedServerLoader, LevelInfo, ServerPlayerEntity
and PlayerInventory.insertStack(int, ItemStack), including addStack at 42.

The launcher path and alias tests passed, including Windows PowerShell 5.1
to PowerShell 7 handoff. Java passed 96 world, 326 movement, 149,701 block
and 182 respawn checks. `scripts/Test-GameplaySupplies.ps1` used real
Minecraft twice in `gameplay-supplies-20261228-135516-ee1951e7742d440db042fba545dc8249`.
Twelve ordinary UI clicks produced a table from one log and the player
placed it. Reload kept three logs, the table and the other supplies. A
further 24 clicks produced a wooden pickaxe in slot 8 with one log,
three planks and two sticks left. Neither run sent a command. As with
the persistence fixture, only the disposable test disables random mob
spawns. KCD2 startup in this mode still needs connected verification.

## Thrown items and close-range rendering

Play now routes main-hand snowballs, eggs, regular splash potions and XP bottles through vanilla item use. Each outbound segment can stop at Minecraft geometry, captured ground or a closer KCD contact. These trace-only requests cannot authorize weapon damage, and projected native actors ignore splash effects. The server observes the actual movement added to the first segment. KCD checks the intrinsic aim and speed while raycasting the full segment. This also applies to pearls.

Inspected Yarn 1.21.1+build.3 SnowballItem, EggItem, ExperienceBottleItem, ThrowablePotionItem, ProjectileEntity.setVelocity(Entity,FFFFF) 67..110, PotionEntity.applySplashPotion 79 and FlyingItemEntityRenderer.render 0..29. The renderer also checks the delayed position against the camera at 0.72 m. In the two-session pearl replay `gameplay-pearl-20261228-134448-878ce65fcd93442f9eb96a28456ca0df`, the first recorded mid-flight frame had 5,410 depth pixels. The earlier close-up had 186,985. Capture timing varies.

Build and offline checks passed for world admission (87), projectiles and combat (444), blocks (149,701), movement (326), the PowerShell host (235), and both Lua combat tests. Two isolated `scripts/Test-GameplayThrowing.ps1` runs used a real Minecraft Survival client with a simulated KCD peer. Both produced four throws and 12 traces, including a walking snowball, verified stack decrements, healing from 12 to 16 and XP pickup (7 and 8). The final run `gameplay-throwing-20261228-134629-7709b84764864e75a9b3d9e9fe85ada4` recorded 27,312 depth pixels on the snowball. The trident save/reopen, crossbow and bow projectile checks passed. Connected native contacts and foreground presentation remain to be verified.

## Ender pearl travel

Play uses EnderPearlItem.use and the vanilla EnderPearlEntity collision path. Minecraft owns the cooldown, decrement, damage, death and respawn. A landing requires a fresh world and a clear loaded player footprint on dry ground. Ground hits on top of construction can land there, while walls use the near side. Use /minecome back after a successful trip.

Inspected Yarn 1.21.1+build.3 EnderPearlItem, EnderPearlEntity.onCollision (110, 240..284), ThrownEntity.tick (11..27), ProjectileUtil and FlyingItemEntityRenderer. The build passed 81 world, 326 movement and 149,701 block checks. scripts/Test-GameplayPearl.ps1 ran two Minecraft Survival launches in `gameplay-pearl-20261228-133220-15ccd6e155514cda98cab53b6c706eeb` with a simulated host. Confirmed five actual throws and 19 traces. Tested a duplicate click during cooldown, ground and raised landings, an out-of-area throw without displacement, a command-free reload on the raised block, a wall contact and lethal damage followed by normal respawn. Random mob spawning was off only in these test saves. The two-launch command travel and trident regressions passed. A frame near launch showed an oversized pearl. Presentation at close range and KCD2 scenery need further verification.

## Connected trident check

The native combat fixture can run two distinct Loyalty III throws in a
new, disposable world. It requires eight points of damage against the
owned NPC, its removal, a scenery hit with the second projectile, a real
return after each throw and two points of wear on the same item. The
verifier ties the guest UUIDs and contact segments to the host receipts.

The code compiled. Isolated launch validation rejected invalid argument
and VM combinations. The existing two-launch Minecraft trident regression
passed again in `gameplay-combat-20261228-131703-ba781829e0e7443491157c94deb17eca`
with simulated contacts. The new connected branch still needs both games.

## Observers and droppers

Play supports six observer and dropper directions and the dropper's
vanilla nine-slot menu. Power changes may preserve an existing device.
Changing its facing, substituting a dispenser or replacing its inventory
entity fails validation. The pinned 1.21.1+build.3 sources inspected
were `ObserverBlock`, `DispenserBlock`, `DropperBlock`, their block entities
and `Generic3x3ContainerScreenHandler`.

The build passed 149,701 block checks and 67 world checks.
`scripts/Test-GameplayObserver.ps1` ran two Minecraft Survival launches in
`gameplay-observer-20261228-130652-d4707c7c87d541f08fcf631c838afec7`.
Opening and closing a watched barrel transferred one diamond per observer
pulse. A six-item stack became four in the dropper and two in the receiving
barrel. A command-free reload preserved those counts and repeated the
cycle to finish with two and four. Both runs confirmed the menus, rendered
four world blocks, found no loose diamonds and recorded two rising edges.
This used the isolated guest. Live KCD2 presentation remains unverified.

## Camera delivery during movement requests

While a standalone pose is in flight, the mapped worker can publish the
previous camera's delayed timer reply. That sample's own HTTP request
must already have passed. Its original sequence, timestamp, deadline,
cancellation and validation still apply. A pending log line keeps priority
over the camera. The pose still needs a successful answer of its own.
`ViewTiming.ViewsDuringPose` counts these publications.

The standalone direct-stride fixture first reproduced one visible pair
instead of two before the pose reply. After the change both pairs were
visible, and injecting a rejection instead left only the first pair.
All 205 host checks, loopback HTTP and Java/Windows exchange checks
passed. The previous 3,258-sample route already prepared 3,245 replies
during camera HTTP. This targets a specific delay, with its frequency
and impact on a new two-game route still to measure.

## First camera sample on shallow ground

On a walking start, the movement host can now attach a camera request to
an accepted horizontal step of up to 32 cm total travel with up to 8 cm
of elevation change. The request uses existing time credit with no extra
sampling budget. KCD2 can defer that single reply until its verified feet
and actual view catch up. Vertical-only corrections, jumps, overdue samples
and other perspectives keep the ordinary path. Native position writes
remain on the engine timer.

The 53 native and Lua checks and 204 movement host checks passed. The
`latency-20261228/startHill.py` timing replay compared `01907cb` with
6.25 cm starts at 50 to 144 FPS. Of 9,216 schedules, 8,082 showed the
step earlier and 1,134 tied. When eligible to pair, the mean elapsed time
to the first changed camera sample was 5.62 ms versus 16.43 ms with
immediate eye updates and 17.59 ms versus 29.37 ms with one frame of
eye delay. This models receipt timing only, excluding game load, input
latency and presentation. A two-game comparison is pending.

## Portable storage

Play now supports 17 shulker box variants in six orientations and dry
Ender chests in four orientations. Shulker boxes use the actual handler,
renderer, animated lid test and mined item component. Ender chests use
the player's inventory and verify its active chest and menu on the
server. Nonstandard block-entity overrides, nested boxes and extra filled
slots are rejected before placement.

The block suite passed 148,291 assertions. In real Minecraft Survival,
`Test-GameplayPortable.ps1` deposited seven diamonds, refused nesting and
mined a filled cyan box. The second launch placed the recovered box
elsewhere and retrieved all 16 emeralds from its last slot. Another Ender
chest held the original seven diamonds. Stacking an undyed box above the
cyan box blocked the lower lid. Nine HUD and world captures matched the
expected screen types and block counts. The save and controls shut down
cleanly on both launches. The existing single and double chest regression
also passed across save and reopen. Evidence in
`gameplay-portable-20261228-124410-2802951b248a4a5bb21ec0a55f1bf158` and
`gameplay-chests-20261228-124523-eb7499d7e88748298dfd4543ca3dac67`.

The isolated checks exclude KCD2 input and final composition. See
[storage controls](GAMEPLAY_SESSION.md#shulker-boxes-and-ender-chests).

## Thrown tridents

Play sends main-hand trident charges and releases through Minecraft. The
existing native sweep handles outbound segments. Loyalty leaves that queue
on return. An ordinary rebound can settle on a Minecraft block or sampled
ground without another damage claim. Riptide is refused before use. The
ranged controller also skips serializing unrelated held items each tick.

The initial restart exposed a gap between collision shutdown and Minecraft's
last chunk save. The saved trident missed the first surface on reload.
An owner check now holds an outbound trident before admission and during
shutdown. A stopped projectile stays in the chunk, with no inventory refund.

- Built against Yarn 1.21.1+build.3. The two read-only Mixin accessors use
  `ProjectileEntity.ownerUuid` (read from NBT before player resolution) and
  `TridentEntity.dealtDamage` (set before damage, suppressing subsequent hits).
  See the pinned bytecode in local `latency-20261228`.
- Real Minecraft, `Test-GameplayCombat.ps1 -TridentCheck` with simulated
  native contacts. Checked short charge, inventory cancellation, blocked
  Riptide, 50,051 trident pixels with depth, scenery, one 8-point hit and
  a nearer Minecraft wall. Three Loyalty III returns. The fourth throw
  resumed with the same UUID, both exact segment endpoints, four points of
  wear and the original enchantment. After one return to inventory a second,
  ordinary trident dealt 8 damage, landed and was collected with one wear.
  Both launches saved normally. Evidence in
  `gameplay-combat-20261228-123442-ee58823cae4c49c98ac6cf39e62adb3c`.
- Regression runs passed with real Minecraft bows and crossbows against
  simulated contacts. The latter included Quick Charge III and Multishot.
- No claim yet about live trident contacts, appearance in KCD2 or a native
  launch rejected far from the owner. The latter uses a recoverable Survival
  item drop. See the [ranged controls and tests](GAMEPLAY_SESSION.md#npc-melee-bridge).

## Walking over slopes and quick reversals

Two short taps on opposite keys in a single client tick now take consecutive
turns. Holding both directions still cancels. Inventory, disconnect and input
expiry clear the queue. The server can send a continuing grounded step over a
rise or drop up to 8 cm as soon as vanilla accepts the move. Both feet positions
must match sampled terrain. Steps onto placed blocks, jumps and unconfirmed
landings still use the regular snapshot.

- Built and checked 326 JVM movement assertions, all 53 native and Lua tests,
  both PowerShell entry points and Play preflight.
- Real Minecraft, isolated `Test-GameplayMovement.ps1 -Slope`, save and reopen.
  The first pass matched 142/142 early poses to the regular tick, including
  16/16 changes in ground height sent a mean 38.66 ms earlier in that tick.
  Batched A and D taps moved the client 9.8 cm left and 4.4 cm back in
  consecutive ticks. A separate flat run recorded 48 starts with a median of
  24 ms to the first server move, p95 43 ms and maximum 49 ms.
- KCD2's Lua follower now paces shallow ground changes and turns using frame
  intervals. Across 672 simulated routes and packet schedules against
  `8713810`, mean horizontal speed error (normalized RMS) went from 14.46%
  to 8.05% and modeled follow time from 72.57 to 70.94 ms. Some individual
  routes still stalled briefly. These checks exclude display and host latency.
  A connected timing run is pending.

Local evidence in `gameplay-movement-20261228-121338-15aa1c568c2e4ec39a1e4d3cedd212c1`,
`gameplay-movement-20261228-121521-e45915a618254b25958a1429dbce5467` and
`latency-20261228/hill-compare.log`.

## Travel commands

Play validates the current player and the destination on the server before
letting Minecraft execute `/tp` or `/teleport`. See [travel commands](GAMEPLAY_SESSION.md#travel-commands-in-play)
for checking a position, landing on uneven ground and returning. Unloaded
destinations, other dimensions, flight and moving departures are outside
this first version. Viewing direction continues to follow KCD2.

The original position stays visible to the host until the matching
departure receipt and vanilla teleport confirmation arrive. The second
receipt must confirm the same player, world, epoch, origin and destination.
Input resumes once both owners settle. The new pair shares the death
sequence counter without authorizing a respawn. Normal speed and terrain
checks still apply to other poses.

* **Built and isolated.** Gradle check passed, including 182 receipt and
  235 movement checks. The movement host passed 204 worker checks,
  20 lifecycle checks and 33 terrain checks. Lua passed 90 simulations.
  The two PowerShell versions each passed 823 bootstrap checks.
* **Real Minecraft.** `Test-GameplayTravel.ps1`, run
  `115928-cd2c144289a9472990633cf860b39938`, used the Survival chat field.
  An occupied stone and an unvisited destination were refused in place.
  Absolute and relative vanilla trips succeeded. The ground command reached
  (-1.5, 64.1175, 1.5) and back returned to (1.5, 64, -1.5). After walking
  east, a command-free second launch recovered (1.927, 64, -1.5), the
  same stone, inventory and 20 health and food. This used fixture receipts.
* **KCD2 pending.** The optional `-CommandTravel` exploration check samples
  three distinct fresh first-person camera updates at each stop and
  verifies the final native receipt against the saved checkpoint.
  Old 96 m and 553 m checks still replay. Those recordings have no new
  travel commands.

## Finishing world saves

The disposable bed run ending `114554-7fded104c68b4fd08a70bb185d5b8efd`
finished three real deaths and respawns, then stalled at “Saving worlds”.
Two JVM thread samples at 53 and 107 seconds showed the server inside
`unloadChunks` processing immediate retries. The harness timed out and
that specific disposable JVM was stopped. Its save is excluded from proof.

The Play integrated server now processes a snapshot of the pending unload
queue on each shutdown pass. A chunk waiting on a live reference can retry
on the next pass, after the server has had a chance to run pending tasks.
Minecraft still owns all saving, reference checks and the final queue drain.
The limit is inactive during normal ticks and in other worlds.

* Built and isolated. The completed-future regression in `gameplayWorldTest`
  queues the same retry for eight passes. Other chunks save immediately.
  The deferred chunk saves exactly once after release.
* Real Minecraft. `Test-GameplayBed.ps1 -Respawn` passed on two fresh
  runs at 11:50 and 11:52 UTC. The final build saved all dimensions at
  11:53:07 and exited normally. The thread race itself is intermittent.
  These runs used separate worlds without KCD2.

## Lava and renewable cobblestone

Play tracks all 16 lava states above the captured floor, checks the source
and destination on both game threads and renders the solid fluid layer
before transparent blocks. The bridge accepts hardening of an existing
cell only after the corresponding vanilla reaction. Waterlogging stays
water-only. Lava keeps contact damage. The owned session suppresses random
lava ignition because the bridge cannot track spreading fires.

**Build.** Gradle `check --continue` passed, including 147,703 block checks.
Both PowerShell hosts passed 816 bootstrap checks. Play preflight passed.

**Real Minecraft tests on isolated worlds, 28 December.**

- **Buckets.** The Survival basin had 0, 5,579, 5,579 and 0 orange pixels
  with world depth before pouring, after pouring, on reopening without
  commands and after scooping. Both bucket exchanges and the player health
  checks passed (`gameplay-lava-20261228-112154`).
- **Generator.** The [eight-block rim](GAMEPLAY_SESSION.md#lava-and-cobblestone)
  produced two cobblestone blocks, two vanilla mining stats, two points of
  pickaxe wear and one obsidian block when the source was moved to the
  output (`gameplay-generator-20261228-112545`).
- **Cooling.** A previously stable source turned to obsidian next to water.
  Mining with a diamond pick freed the cell. Lava descending into water
  produced stone. The enclosed test ended with nine owned blocks, two
  confirmed solidifications and zero unintended flows
  (`gameplay-cooling-20261228-113024`).
- **Heat.** Flow reached the player at level 4 and inflicted four damage.
  Fire Resistance held health at 16 for 67 more ticks. Four flow cells
  stayed above the floor. The filled channel had 12,598 orange pixels with
  depth (`gameplay-heat-20261228-113247`).
- Waterlogged slab persistence and underwater mining, plus the stained
  glass and depth check, passed with the shared renderer.

These checks exercise the real Minecraft guest. KCD2 composition and
natural basalt generation have not yet been checked with lava.

## Camera and key delivery

The active Play worker drains waiting keys and commits them with the current
camera axes in one Win32 transaction. An empty batch still refreshes the
heartbeat and reads the Minecraft acknowledgement. Readiness and activation
keep their separate pre-arm checks. The transaction still validates the
identity, expiry, guest process, acknowledgement, ring capacity and every
event under the shared protocol. A timeout preserves the entire unsent batch.

**Windows checks.** All 518 input checks and 53 CTest cases passed.
The real mapping test holds the guest mutex, retries a complete W tap with
changed axes, observes a single wake and checks closure and corrupt data.
A local Release comparison in `latency-20261228/armed-frame` measured
10,000 uncontended batches per path at 0.9 µs median before and 0.5 µs
after. With the mutex deliberately unavailable, 12 samples per path took
11.64 and 5.70 ms at the median respectively. These numbers cover worker
time only. They do not measure normal lock contention or camera latency.

**Installed.** Verified the rollback copy, updated the unarmed development
bundle to `hud-play-frame-20261228` and checked the exact add-on pin.
Play preflight found automatic activation enabled and the normal 60 FPS
Minecraft limit. Both PowerShell hosts passed 796 bootstrap checks. All
27 Play save files matched the earlier backup. The two-game activation
and route checks still need sufficient free memory.

## Walking away from a collision

The first-step request used to live for the whole 500 ms measurement window,
even after its packet deadline had passed. Pressing against a fence could
therefore keep the next key or a change of heading off the early path.
The client now retires an expired request using the same 150 ms monotonic
and 200 ms capture limits as the packet check. It discards a blocked timing
sample only with matching stationary feet. The server must still accept
the actual movement. No displacement, synthetic key or extra hold is added.

**Measured in isolated Minecraft.** `Test-GameplayShapeWalking.ps1` compares
three W-to-S reversals and a held-W turn after about 250 ms of fence contact.
Before the change none of the four published at packet return. Afterward
all three reversals published at first step and the turn used the continuing
stride path. The fixture maximum fell from 343 to 51 ms in part because it
no longer charges blocked W time to S. This is not a measured display gain.
The separate 48-start `Test-GameplayMovement.ps1 -WorldBlocks -MeasureStarts`
run measured 26 ms median, 48 ms p95 and 50 ms maximum to server movement,
with all 48 packet publications. Local evidence from 28 December includes
shape runs 110646 and 110813 and movement run 110952. The 235 movement
and 906 HUD checks passed. A new coupled route remains outstanding.

## Bed checkpoints

Play supports all sixteen colours. Placement reserves two supported spaces.
The server confirms a click on either end only after vanilla sets the head
as the unforced Overworld spawn. Sleeping and time skipping stay off so
the two clocks and camera are left alone. Respawn uses the exit chosen by
Minecraft, checked against the saved pair, available ground and headroom.
If the checkpoint is gone and the starting corner is blocked, the new
search considers only clear, loaded, captured ground nearby.

**Build and standalone checks.** Gradle `check --continue` passed, including
146,910 block checks. These cover the 256 possible states, paired updates,
malformed keys and the inclusive interaction range. See the pinned 1.21.1
Yarn and Fabric references at the interaction and respawn sites.

**Real Minecraft, isolated saves.** `Test-GameplayBed.ps1` from Windows
PowerShell placed a red bed, saved the checkpoint, reloaded and set it again
at midnight. The two images each contained 45,952 red bed pixels with valid
depth. Mining the head removed both halves and produced one bed. The
`-Respawn` run used the normal death screen three times. It returned to the
bed surface at (2.5, 64.5625, 1.5), to (-0.5, 64, -0.5) beside a dirt block
after the bed was removed, then to (0, 64, 0) after clearing the dirt.
All three replacements restored 20 health and reconnected controls.
`Test-GameplayRespawn.ps1` also passed both launches. Local runs
`gameplay-bed-20261228-110151`, `gameplay-bed-life-20261228-110243`
and `gameplay-respawn-20261228-105901` used disposable worlds.
A bed-specific KCD2 relocation and visual check is still outstanding.

## Walking after a camera request

Continuing level steps now signal their own event after a successful mapped
commit. The host knows the current request time even while the guest has
only the previous camera. It may leave an idle wait if at least 10 ms
remains before the next sample. Late notifications keep the original timer.
First steps still use their priority event. File transport keeps polling for
continuing steps. No pose content, tick rate or authority checks changed.

- **Windows and Java.** The two-process exchange test coalesced a first
  step with a newer walking pose and observed one priority wake. An
  independent stream observed one walking wake and no priority wake. Both
  returned the newest archived position. The 202 host checks include late
  hints, turn deadlines, simultaneous events and cancellation. The loopback
  HTTP suite and 227 movement and 906 HUD checks passed.
- **Estimated dispatch only.** A phase sweep used the last 63 intervals
  from the 28 December 02:05 and 27 December 20:24 runs, one possible
  stride per millisecond and 1 ms of host preparation. Compared with using
  the previous reply time, the current-request rule advanced modeled sends
  by another 2.99 and 1.34 ms per stride. The model holds the recorded
  camera times fixed. Mixing in those recorded HTTP durations estimated
  0.14 and 0.06 ms extra overlap per stride with the next camera deadline.
  This is not a measured in-game gain. The next live exploration check
  reports `KCD_WALK_WAKE` beside `KCD_START_WAKE`.

## Glass, water and Survival mining

- Stained blocks and panes in all sixteen colors plus tinted glass are
  available in Play. Transparent models and water now share a sorted layer
  in each panel, so a wet stained pane can contribute both geometry and fluid.
  The installed 1.21.1 registry check covered 459 materials, 7,392 dry
  states and 6,890 wet states. It rejected all 60 double-slab water states.
- In the isolated Survival client, `Test-GameplayGlazing.ps1` measured the
  white backing, red tint and partially transparent side, restored backing
  after mining, and joined blue panes. All 1,600 sampled pixels per check
  passed the color and depth comparisons. KCD2 compositing of these materials
  still needs a native check.
- A long break could lose its confirmation when Minecraft removed the target
  on the client. The controller now waits for the original final strike to
  settle and cancels a partial strike immediately. A held repeat needs a newer
  aim after success or cancellation. The water test also takes collision and
  ownership from the same server observation.
- `Test-GameplayWater.ps1 -Waterlogged` reproduced the unwanted second break
  before the fix. Afterward it held through 201 ticks, confirmed one strike,
  retained all four walls, and collected the released water with no spill.
  `Test-GameplayBlocksSurvival.ps1` verified one early pickaxe cancellation
  followed by one successful break. Both used disposable Minecraft saves.

## Oak and birch trees

Oak and birch saplings now grow into harvestable trees on player-placed
dirt. Minecraft chooses the feature, shape and drops. The integration checks
the loaded area, clearance and remaining build capacity before generation,
then records the resulting logs and leaves together. This applies to random
ticks as well as bone meal. Player-placed leaves keep their persistence.

In the isolated Survival client, `Test-GameplayOrchard.ps1` grew a birch
with three bone meal (7 logs and 54 leaf blocks). The `-Oak` run grew
6 logs and 56 leaf blocks without bone meal using an accelerated random
tick rate in a disposable world. Each run mined one log, closed with the
drop still on the ground, reopened the save, picked it up and crafted four
matching planks with an empty cursor and grid afterward. The tests covered
ordinary trees. The larger branching oak has a separate clearance check
and still needs a generated example. Neither run measured KCD2 rendering.

## Swimming in player-built water

The movement boundary now distinguishes a vertical swim stroke from a ground
jump and accounts for water movement efficiency. It still checks the existing
terrain edge and stopping distance. Grounded shallow water keeps the land jump
rule. All 27 tasks in the Java check build succeeded or were current, including
227 movement assertions.

The real Minecraft Survival check built a waterfall, entered the swimming
pose on both client and server (0.4 m eye height), surfaced, dove and backed
out. In this fixture the corrected speed estimate removed 12 boundary pauses,
leaving zero pauses and zero filtered inputs. The lowest observed air was 253
of 300. The HUD had 576 opaque blue pixels in its air row while submerged
and zero before and after. Air recovered to 300 and health stayed at 20.
This uses Minecraft water and a simulated host view. Native KCD2 water and
two-game swimming remain unverified.

## Waterlogged construction

- A bucket can fill or drain an owned single slab, stair, wall, fence,
  glass pane or iron bars. The collision shape and exposed water draw in
  one occupied cell. Bucket validation checks the same block on both sides.
  Covered spaces, wet double slabs and piston transport of a source are refused.
- The standalone Survival run of `Test-GameplayWater.ps1 -Waterlogged`
  placed a stone slab, filled it and reopened it in a second client. Collecting
  the water left a dry slab. Refilling and mining it left a water source,
  which the player collected. Wet frames had 9,743 blue basin pixels and dry
  frames had zero. The collision and inventory assertions passed.
- `Test-GameplayConnectedBlocks.ps1` matched the installed game's registry
  for 7,119 dry states, 6,634 wet states and 60 rejected double slabs across
  426 materials. `Test-GameplayIrrigation.ps1 -OpenSpread` passed again,
  including drainage across four chunks. These checks use the integrated
  Minecraft server. KCD2 composition of a wet block remains unverified.

## Comparators

- Play supports all 16 comparator states. It checks placement support, direction,
  mode changes and the actual comparator block entity, including its saved output.
- The two-launch Minecraft test built a hopper, comparator and lamp over three
  supports. One stack of 64 diamonds in the hopper produced output 3. The
  comparator switched to subtract mode and the lamp stayed lit after reload.
  Taking back all 64 diamonds reduced output to 0 and turned the lamp off.
- `Test-GameplayComparator.ps1` exercised the real Minecraft client and integrated
  server in an isolated save. The circuit has yet to be checked inside KCD2.

## Camera and movement waits

A private Windows high-resolution timer now wakes the movement host for
short waits. The managed timeout remains the fallback. Cancellation has
priority. A ready camera is checked before consuming a simultaneous stride,
and a stride can interrupt a direct camera wait. All player writes stay in
the game-owned callback. Direct mapped turns may use up to 3.33 ms of earlier
dispatch slack per sample. First steps draw from the same balance. There
is still only one pending view and a 50 Hz long-run ceiling.

**Isolated Windows measurements.** With the games closed,
`Test-GameplayMovementHost.ps1 -MeasureWaits` alternated 48 samples of
each timer per duration. A requested 2 ms wait measured 11.87 / 17.70 ms
median / p95 with an ordinary event timeout and 2.46 / 2.69 ms with
the worker. The 10 ms wait measured 10.30 / 21.54 and 10.32 / 10.39 ms
respectively. System timer resolution varies with other running software.

**Contracts and replay.** 196 movement host checks, the local HTTP and
cross-process exchange tests passed. Replaying 63 prior dispatch intervals
from `gameplay-kcd-20261227-202452-3ffe40f1f1184f76add6788703ca434e`
with a simulated turn advanced 41 requests. The mean interval fell from
22.60 to 20.69 ms. A fixed direction left all 63 unchanged. This replay
holds publication time and scheduling overhead constant. The next live
route reports timer, stride and turn counters separately. Neither the
replay nor the Windows microbenchmark measures physical input to display.

## Pistons

Minecraft's piston event supplies both the move list and the result.
The bridge checks sources, destinations, space for a head and occupied
cells on the integrated server. It commits only the verified payloads,
including overlapping pushes, in the same build revision. The client
uses the vanilla moving block renderer and rechecks the block entity
while it moves. Loaded base and head states must agree.

- **Build and offline checks.** Gradle check passed, including 35,739
  block assertions, six directions, head identity and render bounds.
- **Isolated Minecraft.** `gameplay-piston-20261228-092000-43cb4ceb3ff64dc88e4ab9c9b31036aa`
  pushed and released stone, pushed stone and cobblestone together
  and saved with the sticky piston extended. On reload it pulled only
  the stone. Server and client layouts, both saved ledgers, rendered
  color and depth were checked. The client match saw moving cells
  on eight ticks before reload and three afterward. A powered base at
  the capture edge stayed retracted with one refusal.
- **Scope.** Ordinary building materials only. A move that needs
  Minecraft's separate list of destroyed blocks is declined. No
  KCD2 display or physical control claim for this change.

## Guest walking latency

**Isolated Minecraft.** `gameplay-movement-20261228-085711-aba36da1d84d41fabdc386c9704ce362`
completed 48 alternating one-tick starts from rest, spaced 837 ms apart
on a worker clock to vary phase against the client tick. None triggered
a source or boundary pause. Median and p95 in milliseconds follow.

| From the scheduled worker's actual press | Median | p95 |
| --- | ---: | ---: |
| Client receives the input | 8 | 16 |
| Direction enters the tick | 24 | 48 |
| Player position changes on the client | 25 | 49 |
| Server records the first change | 24 | 49 |

The dispatch-to-tick wait alone was 17 ms median and 35 ms p95. All
48 starts published early server observations. Displacement uses a
monotonic clock at client tick end. Input and server samples use UTC
milliseconds and may precede the end-of-tick observer. The test excludes
hardware, KCD2, the display and the return trip. The coupled route uses
different input scheduling, so these figures cannot establish a speedup
against its earlier timings.

## Water and irrigation

Play passes the admitted bucket aim to vanilla on both the client and
integrated server. The same loaded cell and ground height constraints
guide water spread and ledger validation. Capture edges and capacity
limit new flow. The world layer renders real fluid geometry using the
vanilla section coordinates, including negative sections.

- **Build and offline tests.** The Java block suite passed 35,632 checks,
  including all 16 levels, state transitions and floor bounds.
- **Isolated Survival.** In `gameplay-water-20261228-084922-b91dd6f82fbc403486ababb1756c6cad`,
  a four-wall reservoir went from zero water-colored pixels in the
  center to 5,579 after a pour. The world layer retained all 5,579 on
  reload and returned to zero after bucket collection. Earlier the
  verifier incorrectly counted blue-gray stone as water. The current
  check requires a stronger blue tint and finite depth.
- **Flow.** `gameplay-irrigation-20261228-085343-777f0c41af054b5aa32c462c0943021d`
  recorded a ground pour across a section boundary, level 1 and 2
  flows, farmland at moisture 7 in clear weather, pickup and complete
  drainage. The scripted save accelerated random ticks to observe
  hydration. Play uses the world's normal game rules.
- **Open spread.** `gameplay-irrigation-open-20261228-090114-19bf81c49d6640b5a74497b21b898639`
  filled 40 cells across four chunks. Client and server both observed
  water contact. The floor and perimeter stayed clear, and collecting
  the source left exactly eight guard blocks in the save.
- **Scope.** Only clear space, no waterlogging or lava. Native KCD2
  presentation and physical bucket controls have not been verified.

## Block tools

The Play block controller accepts a tool transformation on an owned cell
after checking the selected item, current state, hit and reach. It permits
one exact result through the ledger. The client waits for agreement with
the integrated server. An offhand shield takes priority over stripping
unless the player sneaks.

**Isolated Survival.** In `gameplay-tools-20261228-083818-bd60a00fb92e43ee850d5bed3aed9abb`
a sideways oak log kept its Z axis through stripping. Honeycomb waxed
oxidized copper. Two axe uses removed the wax then one oxidation stage,
and a second honeycomb protected the result. A shovel made a path. All
three cells survived reload. The hoe tilled the path, and mining the
stripped log produced one matching item. Durability and stacks matched.
This save used disabled random ticks for reproducible oxidation.
The separate garden test still passed seed, harvest and replant checks.
The Java suite passed and the final 34,986 block assertions cover all
63 strip orientations, copper forms, paths and shield priority.
Physical input and KCD2 presentation remain to be checked.

## Stonecutters and ranged mobs

- **Source and build.** Added all four stonecutter facings and the actual
  recipe screen. The server must own the menu at the selected block.
  Accepted plain pillager eggs and rendered tracked pillager arrows
  with their actual owner. Player projectile authority is unchanged.
- **Isolated Minecraft.** A cancelled stair preview returned the input.
  Two crafts made four slabs, and a recipe switch produced a stair. The
  server confirmed two separate menu opens. Evidence
  `gameplay-stonecutting-20261228-083728-9ccd51653e9a46ae8da5d3cc50c71060`.
  In `gameplay-raid-20261228-083320-8e54e091aaf348478653a529b2d62ce2`
  a pillager targeted the Survival player, charged a crossbow and
  fired. One arrow UUID matched the tracked render submission and
  server damage source. Health fell from 20 to 16.
- **Launcher.** Scripted standalone fixtures now request a 2 GiB heap.
  Play and connected sessions keep 4 GiB. Both launch plans and 41
  invalid variants passed validation tests. The single JVM peaked at
  2,036 MiB of private memory in the cutter run and 2,173 MiB in the
  pillager run, including allocations outside the heap.
- **Live KCD2.** Physical clicks, native composition and a connected
  fight remain unverified for these additions. Minecraft mob shots
  do not yet collide with host-only props.

## Farming

Play routes tilling, sowing, fertilizing and harvesting through Minecraft
interactions. The state ledger accepts soil moisture, drying and forward
crop growth. The 1.21.1 Yarn build 3 `HoeItem`, `CropBlock` and
`BeetrootsBlock` define the transitions. For beetroot, a valid bone meal
use can advance zero stages. The controller checks the server's use
statistic updated by `ItemStack.useOnBlock` before confirming. Food
evidence tracks an active main-hand use, so planting an edible crop
doesn't count as eating.

In two isolated Survival launches, `Test-GameplayGarden.ps1` placed dirt,
tilled it, planted wheat and observed age 0, 4 and 7. I checked the
rendered mature wheat. The same field reopened at age 7. Breaking it
dropped one wheat and three seeds. Planting a carrot on that field
registered zero meals, zero rejected food inputs and zero block
rejections. The food and drink regressions passed, including three
completed drinks out of five attempts. All 34,760 block checks passed.
Beetroot and potato have state coverage. A live KCD2 garden remains
unverified.

## Pressure plates and carpet

Play now accepts 13 regular plates, both weighted plates and 16 carpet
colours. A floor can be an owned support or an exposed sample in the
installed world. Yarn 1.21.1 build 3 `AbstractPressurePlateBlock` and
`CarpetBlock` call `canPlaceAt` to check support, including during
neighbour changes. The hook supplies only the missing floor when the
cell below is air. Minecraft owns activation, power and release timing.

`Test-GameplayShapeWalking.ps1 -Plates` passed in isolated Minecraft.
Six placements produced two lamps, one stone and one light weighted
plate, and a blue runner. Client and server measured Y 64.0625 on the
carpet, powered both lamps at X 2.38 and released them after backing
away. No placements were rejected. Both redstone regression launches,
the full Java check (including 34,418 block checks) and launcher
preflight passed. Thin surfaces can sit above uneven ground. The
position measurements are from Minecraft, with live KCD2 still pending.

The guest also suspends the new-player movement tutorial while Play
uses external controls. It restores the previous option on teardown.
The HUD capture retained normal recipe notifications.

## Building materials

There are now 60 dry slab families, 56 stair families and 25 wall
families. Added materials include terracotta, glazed colours, ore,
pillars, bark, tuff, deepslate, prismarine, Nether and End blocks and
solid copper at each stage of weathering. Copper changes follow
Yarn 1.21.1 build 3 `Oxidizable.getDegradationResult`. Doors and
trapdoors retain their existing hinge logic.

Both launches of `Test-GameplayConnectedBlocks.ps1` matched 426
materials and 7,119 dry states to Minecraft's own registry, item and
model types. The checks included 4,242 fence and wall states. In
`Test-GameplayShapes.ps1 -Materials` the player placed deepslate tile
slabs above a 0.6 m rise, merged two slabs, made an upper slab and
joined two waxed weathered cut copper stairs into a corner. Removing
the neighbour restored the straight stair. The client and server agreed
on support height and collision volumes. The next launch reopened
three shapes and mined them. I checked the captured corner image.
All 34,021 block checks passed. The registry pass does not establish
individual placement for every variant. Both runs were isolated from KCD2.

## First step sampling

On the mapped Play path, a confirmed level first step can share a single
request with the next camera sample up to 10 ms early. The worker earns
that time from previous intervals over 20 ms and spends it only once.
The average ceiling stays at 50 Hz. It never holds a pose, supersedes
an outstanding view, or advances a deadline. File sessions keep the
ordinary sampling interval.

**Automated checks.** 180 host contract checks and the local HTTP suite
passed. A Lua timing replay varied the time to the next camera request
from 0 to 10 ms, timer phase, 50–144 FPS and a simulated zero or one
frame of eye delay. Of 4,608 paired starts, 1,134 returned the changed
camera sooner and none later. Mean improvement within that window was
1.69 ms for immediate eye updates and 0.01 ms for a one-frame lag.
This models the timer only. The next coupled run should inspect
`ViewTiming.AdvancedStepViews` alongside the 48 measured starts.

## Input delivery during camera waits

The native Play add-on now wakes the input worker once after a frame
queues events. If the camera wake has already been consumed, input no
longer depends on the worker's next 5 ms poll. Empty frames do not
produce another wake. A test with the render mailbox and real Windows
event consumed the camera wake first and then delivered an ordered W tap.
All 475 native input checks and 53 CTest targets passed.

A committed stride can now interrupt a pending direct camera wait with
at least 165 ms remaining. The movement host keeps the same camera
request and deadline, rechecks cancellation and checks an arriving reply
before dispatch. Urgent combat still takes priority. All 179 host checks
passed. File and mapped fixtures withheld the reply until the new stride
was sent. Cancellation during the process check suppressed that send.
The loopback tools connection checks passed.

The previous unarmed `hud-play-input-20261228` development bundle
matches the Release build. Play preflight selected automatic activation
with the Minecraft cap at 60. The fresh-world check still requires
12 GiB available RAM and 21 GiB free commit. These results don't
measure physical input delay or confirm a two-game startup.

## Hoppers

Play accepts the ten combinations of outlet direction and enabled state
from Yarn 1.21.1 build 3 `HopperBlock`. Power changes preserve the
inventory and outlet. The server checks the original block entity, reach
and the first five `HopperScreenHandler` slot owners. Minecraft handles
transfer through `HopperBlockEntity.serverTick` and its normal save data.

`scripts/Test-GameplayHoppers.ps1` passed both isolated Survival launches.
The player placed a chest and a downward hopper, powered it and deposited
seven diamonds through the vanilla screen. All seven remained there for
23 server ticks. After the power source was mined, the server reported
six in the hopper and one in the chest, then zero and seven. The same
save reopened with those final counts in both menus. No interaction was
rejected. The block tests passed 33,481 checks. Side outlets have logic
coverage. Live KCD2 placement and native pointer input remain unverified.

## Husk pursuit

A plain husk egg now starts a vanilla Survival encounter. The collision
surface already supported entity feet. Before this change, the same
husk targeted the stationary player for ten seconds and closed zero
metres. Its path had only one node.

The named Minecraft 1.21.1 Yarn build 3 bytecode shows
`MobNavigation.findPathTo(BlockPos,int)` scanning WorldChunk block
states, `PathContext.getNodeType` consulting a shared cache, and
`LandPathNodeMaker.getFeetY(BlockPos)` checking the block shape below.
The hooks in `terrain/mixin/Ground{MobNavigation,PathContext,LandPath}Mixin`
supply a search-local floor for the installed Play server world, apply
the node override after the cache and retain fractional step heights.
They don't place terrain blocks, change the path cache or drive the mob.

`scripts/Test-GameplayPursuit.ps1` passed in a disposable Minecraft
Survival save. Without movement input the husk followed a four-node
route, closed 2.39 m and took health from 20 to 17. With `-Slope` a new
husk descended 0.50 m, closed 2.39 m and caused the same damage. Both
matched the attacking UUID to the client and server mob. The slope
frame included 23,174 depth-bearing world pixels. The movement suite
passed 218 checks and block tests passed 33,368. These are isolated
Minecraft and logic checks. Live KCD2 pursuit remains unverified.

## Livestock

Play now draws nearby Minecraft mobs using their registered renderers,
including vanilla pose interpolation, hurt and death rendering. The
camera and eye rays check reach and obstruction before entity clicks.
Gameplay targets and Minecraft mobs compete on distance for melee.
Supported plain eggs go through the usual block or entity interaction
packet. Riding and custom egg payloads have no bridge yet.

`scripts/Test-GameplayMobs.ps1` passed on a fresh Survival save and
a command-free reopen. One cow egg produced a grounded, AI-enabled cow
at the target. One empty bucket became milk. I checked the captured cow
frame, which contained 98,013 world pixels with depth. The same UUID,
health and milk returned. A single charged diamond sword hit reduced
health from 10 to 3 on both client and server, with one point of wear.
Crossbow and melee tests with the simulated native peer also passed.

The drop test no longer assumes a scattered item lands at least 40 cm
beyond pickup range. It requires a real key pulse, a measured horizontal
approach to the same item, a pickup statistic and stock conservation.
The rerun advanced 2.32 m and reopened with the item. Rendering in live
KCD2, other livestock interactions and navigation require further checks.

## Continuing walk handoff

A server-accepted level stride can interrupt the mapped host's idle
wait if the previous camera request is at most 10 ms old when the worker
commits the pose. The second half of the 20 ms interval stays available
to batch that pose with a camera query. A newer stationary update can
replace an optional wake. First steps always keep their original wake,
including on the file path. These hints never supply coordinates.

The movement tests passed 202 checks and the HUD tests passed 906.
The host passed 173 simulated cases, HTTP connection checks and a
cross-process Windows/Java exchange with one committed coalesced wake.
The 10 ms window is a scheduling choice. Timing a new 96 m coupled route
is still necessary before attributing a live improvement. Compare
`server_walk_wakes`, capture-to-batch, unpaired pose requests and view
intervals with the [earlier walk](#camera-and-walking-handoff).

## Windows and bars

Play now accepts plain clear glass and every dry directional state of
glass panes and iron bars. Minecraft supplies the cutout models, outline
and collision. The ledger accepts connection changes and rejects a glass
pane becoming a different material.

The block and wire tests and `scripts/Test-GameplayShapes.ps1 -Windows`
passed. In actual Minecraft the fixture placed glass in front of stone,
connected a pane and iron bars, then reloaded with no setup commands.
Mining the bars disconnected the pane. The same view sampled 1,536 glass
pixels and 4,890 pixels of stone behind it. Removing the backing left
4,890 clear pixels and the same glass coverage. Both launches closed
normally with zero rejected actions. This verifies the Minecraft layer.
The KCD2 composition and native scenery behind a window need live coverage.

## Gameplay launch memory

The gameplay worker runs `prepareMineComeClient` offline in a
single-use Gradle build. It resolves the pinned Loom client classpath
and VM options and exits before Java starts in the owned instance.
The worker checks the launch identity, keeps Java stdout and stderr,
waits for the real client and reports its exit code. A task graph
containing both preparation and `runClient` is rejected. Direct
developer `runClient` invocations remain available.

The old worker kept the wrapper and a warmed build daemon alive for
the whole session. Together they used about 1 GiB of private memory
during the isolated chest and mining tests. The new path had just
the Minecraft JVM at resource and world readiness. A warm, unchanged
source tree took 6.9 to 7.7 seconds to prepare in a fresh Gradle process.
This trades some time against an already-running daemon on repeat starts.

`scripts/Test-GameplayPersistence.ps1 -PreloadCheck` passed with a
fresh world, safe cancellation preserving 20 save files and a normal
reopen. `scripts/Test-GameplayClientLaunch.ps1` covers invalid plans.
These are isolated Minecraft and launch checks. They do not establish
foreground activation or measure KCD2 FPS.

## Chests

The Play guest now accepts dry regular and trapped chests. Minecraft
renders the actual block entities, including their lids. A double chest
requires matching, owned halves with the expected facing and partner,
both on placement and on reload. MineCome confirms both changes together
and checks the identity and size of the open inventory. Mining one side
preserves the other chest. A held attack waits for a fresh target after
a completed break.

The Java build, launcher preflight and two actual Minecraft Survival
runs of `scripts/Test-GameplayChests.ps1` passed. Each run used two
processes. A plank above the far lid prevented opening the near side.
After mining the plank, four inventory clicks put seven diamonds and
16 cobblestone into opposite halves. Reopening required no commands.
Mining the diamond side dropped one chest and seven diamonds. The
remaining three-row menu held all 16 cobblestone. Checks require the
server to observe those drops and track items after pickup. The fixture
also verified the rendered layers and movement suppression in the menu.
KCD2 input, trapped chest signals and trapped chest rendering remain
untested in this check.

## Brewing stands

Play admits the eight bottle configurations, checks the original stand
entity and its five slots, and uses the vanilla brewing screen. An ordinary
stand has an empty container component. Placement compares its contents
with the registered defaults so this component alone cannot block a click.

`scripts/Test-GameplayBrewing.ps1` passed in actual Survival Minecraft.
Six clicks supplied a water bottle, nether wart and blaze powder. The brew
saved with 381 ticks left and was active at 344 after a fresh launch.
Two clicks moved the finished awkward potion to the player with 19 uses
of fuel left. The furnace and barrel checks also passed. KCD2 menu input
for brewing has not been tested yet.

## Torches and lanterns

Play uses the wall or floor state selected by Minecraft's torch item.
Captured ground can support standing lights. An attached or hanging
light requires a suitable Minecraft surface. The offline tests cover
24 states, including lit and unlit redstone torches and dry lanterns.

`scripts/Test-GameplayShapes.ps1 -Lights` passed with real Minecraft.
A torch on ground at Y 64.6 placed at Y 65. The ladder and wall soul
torch each had depth samples in front of their backing stone. Removing
that stone also released the torch. A lantern remained after a restart
and could be mined. The original slab and stair check also passed.
Hanging lights and redstone torch behavior still need gameplay coverage.
KCD2 lighting and visual acceptance are separate.

## Climbing

Play accepts all four dry ladder orientations and verifies the actual
backing block selected by Minecraft. In `scripts/Test-GameplayLadders.ps1`,
real Survival Minecraft placed two stones and two ladders, walked up,
held at Y 65.3304 on client and server while sneaking, then slid to Y 64.
No flight, position or velocity writes were used. The save tests keep
all four orientations and reject malformed, wet or reoriented states.
KCD2 camera follow during a climb remains unverified.

## Offhand and dropping items

Play accepts F for a vanilla hand swap, Q for one item and Ctrl+Q for the
stack. The [input rules](../protocol/HUD_INPUT.md#gameplay-profile-6-perspective-request)
keep these separate from inventory and chat. In real Survival Minecraft,
`scripts/Test-GameplayItemKeys.ps1` passed a slot change and F in one
batch, the reverse exchange and a slot change and Q in one batch.
The pickaxe and shield kept 17 and 21 damage. Client and server agreed
on five stones, then four, then zero left in hand and five on the ground.
The single drop rendered with depth. Empty Q and both inventory keys
caused no extra action. The mining, pickup and reopen check also passed.

The Play add-on was rebuilt and installed unarmed in the tools build.
All 53 native tests passed. The actual launcher preflight selects the
new profile. Windows PowerShell now preserves the door, entrance and
large-build test switches in the handoff to PowerShell 7. Physical F/Q
and the new install in KCD2 still need a combined check.

## Camera and walking handoff

Play and connected WorldBlocks sessions can send the confirmed player
position and paired camera/aim updates through [two local Windows
mappings](../protocol/HUD_STREAM.md#gameplay-pose-and-camera-snapshots).
The original file path remains available with `-FileBridge`. Both
validate the same snapshots. When a normal tick overtakes an unsent
first step, the newest coordinates retain the wake-up. On a short,
level first step, the game timer can now take the pending camera sample
after checking the actor's new position. If the camera still trails
the actor, the next sample retains the original request time.

- **Built and tested in isolation.** Java checks, 52 native tests and
  154 PowerShell host checks passed. The host test covers a failed
  response after the private camera pair was prepared. The next camera
  never became readable. The guest and host tests also checked coalescing,
  expiry, recovery, mismatched identity and the final on-disk snapshots.
- **Windows process comparison.** In one alternating 256-trial run per
  transport, a synthetic pose and paired reply took 2.646 ms median and
  3.325 ms p95 through files, versus 0.045 ms and 0.076 ms through shared
  memory. This excludes the game engines, physical input and display.
  Evidence `exchange-f6b99352651c4c31867efa046b8dcdc0`.
- **Real Minecraft.** The standalone file-backed movement check walked
  1.506 m, saved, reopened the same world and walked 1.291 m. Both
  launches ended normally. The separate Play save and backup matched all
  27 baseline hashes. Evidence
  `gameplay-movement-20261228-010937-894f8b74f3444a9687c649f669fe563a`.
- **Two-game verification.** [The automatic launch and route
  checks](GAMEPLAY_SESSION.md#check-automatic-play-and-movement-timing)
  are separate from these results. Before the new transfer path, 48
  scripted starts took 35.82 ms median to guest movement and 85.37 ms
  median to observe a changed KCD2 camera, with 133.30 ms p95 for the
  latter. Evidence
  `gameplay-kcd-20261227-202452-3ffe40f1f1184f76add6788703ca434e`.

**Walking and camera timing in isolation.** The movement timer now checks
for a lagging first-person view even if its request arrives just after the
first step. Sustained level walking paces the confirmed distance left in
each step without predicting positions. In 2,304 simulated starts with the
real Lua timer, 306 returned a moved camera sooner and none later. When the
request arrived separately and the camera trailed by one frame, the median
from the pose command to the sample fell from 28.25 to 17.05 ms. In 160
constant-speed simulated walks, relative variation in per-frame travel
fell from 13.96% to 5.81%. The worst packet-stall profile traded 0.53 ms
of average lag for more even movement. These measurements exclude keyboard,
Minecraft, rendering and display time.

The host now decodes each pose or camera record once. The 173 host checks
passed and replay preserved the commands for 230 recorded poses and the
values from 145 paired camera replies. The exploration report pairs guest
movement with each returned camera independently. The earlier 48 starts
above took another 50.50 ms median after the guest moved, with 82.56 ms
p95. A new connected run is still needed to measure the change.

**Confirmed walking between server ticks.** Play can forward a small level
step as soon as Minecraft accepts the position packet. The server reads its
own player and rechecks camera collision. It skips an identical end-of-tick
publication once, and continues observing the world, health, terrain and
checkpoints on every tick. A different perspective, eye height, position,
surface or nearby collision shape gets a fresh publication.

**Two standalone Minecraft launches passed** using
[`Test-GameplayMovement.ps1 -WorldBlocks`](GAMEPLAY_SESSION.md#automatic-sustained-movement-check).
The eight-second walk included ten reversals. All 150 early follow-up
positions matched the subsequent end-of-tick sample. The mean time between
those server observations was 37.89 ms. After the save was reopened all
five follow-ups matched, averaging 8.62 ms. The lead varies with the phase
between client and server ticks and excludes transport, camera and display
latency. Both runs had zero source pauses. Evidence
`gameplay-movement-20261228-054420-cc31ae7f0d1b4461a8a46239b5b3b637`.

## Play controls, terrain and redstone

[Play controls](GAMEPLAY_SESSION.md#play-on-the-configured-development-machine)
and [terrain](GAMEPLAY_SESSION.md#grow-captured-terrain-during-a-session)
describe the current limits. Use the pinned Play bundle, an isolated Minecraft
instance and the supported development build for connected tests.

**Automatic Play startup.** Double-click `Play-MineCome.cmd`. The older
timed input labs use F8 to begin. Play already had automatic activation,
but a press during the two settling frames could close the connection, or
the HUD could appear before the first useful click. Play now waits for a
stable foreground device for 200 ms and two neutral observations with
keyboard capture, mouse buttons, the rendered screen and the guest in
agreement. An early press delays the handoff until release. The green
**MineCome ready** message lasts two seconds. F8 saves and stops Play.
After activation, loss of focus or the input lease still ends ownership.

- A returning Play instance can load hidden Minecraft resources alongside
  a fresh KCD2 launch. This requires a saved terrain binding and at least
  14 GiB available RAM and 21 GiB commit headroom before launch, then
  7 GiB and 11 GiB respectively. First visits and lower or unknown memory
  use sequential loading. The launcher still verifies the native player.
  Minecraft checks the launcher, game, both process start times and the
  unique run before opening the save. The four-minute KCD2 deadline is
  separate from the 120-second world-open budget.
- Normal world input now checks 29 virtual keys instead of scanning all
  256 every frame. Text and screen transitions retain the full scan.
  The Windows input mapping test passed ten consecutive runs with an
  early W and right click, release, automatic readiness, the first
  deliberate inputs on the channel and an F8 stop. The test uses simulated
  frame samples without desktop input. All 52 native tests and Gradle
  `check` passed. The query count measures only input sampling.
- The Windows PowerShell handoff now passes the declared Play and test
  options, including `-MuteMinecraft`. Both shells passed 635 bootstrap
  checks each. Installed launcher preflights confirmed automatic Play,
  muted automatic Play and a separate timed courtyard diagnostic.
  The latter requires a valid duration before any launch. The readiness
  monitor starts at the current renderer log position just before
  activation. It consumes complete lines once. A replay of an actual
  input receipt and a separate one-byte-at-a-time test after replacing
  the old log each printed exactly one ready message.
- `Test-GameplayPersistence.ps1 -PreloadCheck` used three real hidden
  Minecraft launches with a controlled readiness signal. Cancelling the
  second launch before world open left all 20 test save files unchanged.
  The third restored the same Survival world, inventory, health and hunger
  3.7 seconds after release. None acquired focus. Random mob spawning is
  suppressed only in newly created persistence fixtures after a slime
  killed the stationary test player. All 27 original Play save files
  matched their backup.
  Evidence `gameplay-persistence-20261227-225630-1a4e55f00e9c4061b43c6f5af1c3f80d`.
- **Renderer correction.** The selective-r6 input profile had the
  selective-r5 depth check compiled into its add-on. The hotbar could
  appear with zero depth compositions. CMake now checks the reviewed
  proxy digest, source revision and upstream commit and passes the
  digest into the native build. The DLL check remains exact at runtime.
  The new test rejects an old compiled add-on and five incompatible
  profiles. All 53 native tests and 652 PowerShell checks per shell passed.
- **First live observation.** The corrected Play build started without
  F8 and showed the hotbar, hand and crosshair. It recorded 119 ready
  frames and 906 depth compositions with no source error in ten seconds.
  Foreground ownership ended before the save request. Play saved on
  focus loss. This run does not count as a complete restart check.
  Evidence `gameplay-kcd-20261228-020505-c2cacb147742450fa40158dcd7bcffba`.

**Controls and sound.** The Play path retains short movement and jump edges,
handles release and rearming per key, and routes wheel steps to the hotbar
or the active Minecraft screen. A steep look can reach both poles. Collision
and targeting use the confirmed camera view. Play enables the local Minecraft
effects engine, including steps on sampled ground and inventory cues. Music
stays off. `-MuteMinecraft` suppresses effects for that launch. Diagnostic
profiles stay silent unless sounds are explicitly requested.

**Movement.** The first small step can publish as soon as the integrated server
accepts it. Packet coordinates never supply a pose. A stationary tick can
contribute up to one tick of unused travel time to a batched move. A falling
player gets a larger downward velocity allowance, with the original horizontal
limit. Near a rapid landing the KCD2 head animation can lag several metres.
The bridge checks the real first-person camera against the current feet and
the delayed head against at most 250 ms of recent native descent samples.
Unmounted, alive, linked-entity, camera and source-lease checks still apply.

**Exploration.** Each accepted page supplies an 8 m square of collision.
The host plans ahead along the route. The client, server and saved hashes
must agree before the edge opens. The index grows incrementally and queries
nearby columns for collision and drawing. Reload verifies segmented coverage
and old flat indexes. The limit of 32,768 pages (about 2.1 km² of sampled
ground) and the 256 player-block budget are independent. Gaps, steep seams,
rivers and native structures can still limit a route.

**Travel feedback.** A sustained blocked step can now explain the terrain,
height, speed or tile limit directly above the hotbar. It does not change
input, movement authority or chat. A real Minecraft fixture with a delayed
page kept W held through 19 blocked ticks. The hint appeared once across
12 frames, travel resumed, and placing and removing a block beyond the old
edge passed. The reopened world had no stale hint. This was a standalone
guest test with a delayed terrain fixture. It did not exercise physical input or composition.
Evidence `gameplay-terrain-20261227-203844-4719ca107ef544a5bd9de6e02cccc48d`.

**Repeaters.** Play now accepts the 64 canonical repeater states. Use a
solid Minecraft foundation. Vanilla decides direction, delay, power and
side locking. A side lock may change while Minecraft evaluates a placement.
The bridge still checks direction and delay, and waits for client and
integrated server agreement on the resulting state. The controller caches
the block type and rechecks the actual support each tick.

- The hidden test placed ten blocks, cycled all four delays, wrapped to
  one and returned to four. A second repeater held the lamp on after
  the lever switched off. The lock survived longer than the maximum
  repeater delay both before and after reopening. Breaking the power
  source released the lock. Seven breaks plus support loss cleared all
  ten positions. The one deliberate placement on sampled ground failed
  without dispatch and a subsequent supported placement succeeded.
- The fixture checked the 1,699 installed states in the redstone test,
  including outlines and collision for all 64 repeater states. All 4,096
  pairs of repeater states were also tested offline. Seven altered test
  records failed verification, covering changed states, command, image,
  world startup, ground refusal and time under lock.
- The only commands supplied hotbar items. Rendering, inventory actions
  and the server ran in Minecraft. A KCD2 session with repeaters remains
  unverified. See [the circuit example and test flags](GAMEPLAY_SESSION.md#redstone-and-supported-surfaces).
  Local evidence `gameplay-redstone-20261227-222511-145849ccb99e40f684549d0d78f38a8c`.
  The original button, lever, wire and lamp test also passed on the same
  build in `gameplay-redstone-20261227-222601-abb72dcd1d4043da8470777e75c57f1d`.

**Separate Minecraft runs.** The redstone test covers all thirteen button
materials, lamps, redstone blocks, levers, wire, support loss, detachment,
power propagation, rendering and a command-free reopen. Before and after
the server admission change, the same 17 fresh and 9 reopened operations
completed without a rejection. Queue-to-dispatch medians fell from 50/49 ms
to 15/14 ms. Queue-to-confirmation medians fell from 100/100 ms to 65/64 ms.
The first confirmed guest world layer followed at 66/65 ms median. These
intervals exclude physical input, KCD2 composition and display scanout.
Local evidence under `runtime/evidence`:

- `gameplay-redstone-20261227-180340-44f400f877784765956f6b05838a4341`
- `gameplay-redstone-20261227-181037-87481c01c7fb4e0ba87cd58aed6c5eb7`

**Two-game checks.** The scripted tests run real Minecraft controls and
physics with the official KCD2 test world. They have no desktop input or
capture arm. They cannot establish physical mouse feel, speaker output,
the final image on either monitor or KCD2 foreground FPS.

- An earlier long flight stopped on one late camera read. The read-only
  request can now borrow up to 75 ms of the original acknowledgement budget.
  The 250 ms source deadline and single-dispatch movement writes are unchanged.
- The next run caught a lamp at Y63 under a sampled height of 63.689. The
  confirmed KCD2 ground ray hit before its wall button. Direct Explore ground
  placement now rounds full cubes to the nearest level. Aim, shape checks and
  native obstruction remain active. The host turns toward the placed lamp
  and the actual button in two separate steps.
- The first successful return failed the new unload check. In the pinned
  client, `ClientWorld.isChunkLoaded` always returns true. The client now
  asks the chunk manager directly without loading missing chunks. The next
  553.07 m outbound trip and return proved both disappearance from the render
  snapshot and restoration of the same dark lamp. There were three placements,
  one press and two breaks, all six changes rendered, with zero rejections.
  Both engines agreed on 113 tiles. The walk covered 2.79 m, the native
  pitch reached ±89.95°, ascent reached 77.21 m and the session saved grounded.
  The mixer accepted 17 effect submissions with none for music or records.
  Evidence `gameplay-kcd-20261227-190836-5302163e688348da91258c82b933abc4`.
- A longer flight reached 1,032.17 m from spawn and landed within 3.37 m
  of the start. All 172 pages matched, with no boundary waits. The client
  unloaded the dark lamp at (0, 64, −4) and rendered it again on return.
  All 10,581 submitted frames completed. Entity counts matched on all
  10,513 world passes and 6,694 passes skipped world drawing.
  The 12 starts had median times of 28.6 ms to Minecraft movement and
  85.9 ms to received KCD2 camera displacement. The slowest camera
  observation was 117.9 ms.
  Evidence `gameplay-kcd-20261227-191537-dbbca9a69f894146933b4d028fc6ff7f`.
- Each route measures 12 scripted starts. Before early publication the two
  medians from edge to received KCD camera displacement were 120.6 and
  153.6 ms. The above run measured 35.7 ms to Minecraft movement and 101.0 ms
  to the KCD camera receipt. The latter includes the return channel. Test
  load and tick phase vary, so these are observations rather than an FPS or
  input-to-display guarantee.
- A separate glide after crouching, standing and Creative takeoff passed
  240 inventory hold ticks in Survival. After resuming, vanilla consumed one
  of three rockets and logged one use. The server travelled 39.45 m further.
  All 48 swept steps passed with no clipping, the session saved gliding and
  native cleanup restored the camera.
  Evidence `gameplay-kcd-20261227-191400-97f84637f9ac4b4abb0600ac847bcf20`.

**Reopening saved trips.** Two fresh, disposable copies were opened against
a new KCD2 process. The grounded player and camera continued for 1.09 m
after restoring the exact lamp state and position and all 172 pages. The
other player resumed gliding, moved 0.91 m horizontally on the server and
saved while still gliding. The native camera followed the glide and its
override was released. Grounded first-person walking used the native
camera without taking ownership. All 67 files in the two source saves
matched pre-run hashes. The replay refuses the Play instance, an existing
destination and filesystem redirects.

- Grounded `gameplay-kcd-20261227-193753-b68df91001644f8bb2e3d5dd4972d429`
- Gliding `gameplay-kcd-20261227-193854-912f2f3e73404f819d7fb5906a5c586a`

**Play-save recovery.** The guest had saved an equipped glide normally
when the native camera stopped. A byte-matched backup reproduced a second
problem. The player descended 5.97 m behind the loading screen before
attachment, losing vanilla flight. The client now holds local travel on
aerial rejoin until the integrated server resets the checkpoint. It still
requires the correct flight state. No item, mode or flight flag is granted.
An older pending native camera read can no longer overwrite a newer
successful one. The new Lua test failed with three receipts instead of two
before the fix. All 74 simulated movement cases passed after the camera
and coalesced-tick changes.

The corrected two-game replay held 36 loading ticks, reopened all seven
pages and checked all seven log positions and axes against loaded chunks.
The integrated server confirmed the teleport and the client matched its
coordinates and posture before the hold released. The replay accepted ten
gliding steps while looking down, moved 0.389 m horizontally and returned
the camera and body to baseline. Settled eye error was under 0.000025 m.
All 27 original save files and their backup still matched their hashes.
The stopped-eye measurement does not estimate lag in motion. Local evidence
`gameplay-kcd-20261227-202804-4d607151a7824a98ac6769e8ef433f9e`.

A separate test deliberately stopped after JOIN and before UI readiness.
The launcher correctly refused to report a completed session. The guest
released the join hold with zero accepted steps and exited normally. Both
vanilla player records retained the precise starting position and glide.
The copy process holds the source session lock, verifies the staged files
and rechecks the source before publishing. It refuses locked or linked
saves. Local evidence `gameplay-kcd-20261227-202703-9cce488f7d8748278e0da80addb8b383`.

**Bridge responsiveness.** The guest signals a per-run Windows event after
publishing the first accepted short stride. The host still reads and validates
the same file. A missing signal falls back to polling. Two 48-start routes
with the same heading and distance measured the following intervals. Each
finished over 104 m from the start before returning. Times are milliseconds.

| Measurement | Polling | First stride signal |
| --- | ---: | ---: |
| Median accepted start pose to outgoing batch | 13 | 7 |
| Median scripted edge to guest motion | 35.23 | 35.06 |
| Median scripted edge to returned KCD2 camera | 93.71 | 85.32 |
| 95th percentile to returned camera | 154.32 | 151.19 |

The runs captured 4,426 and 4,649 guest frames respectively, about 60 per
second. These are local background samples, with different terrain page
counts and ordinary load variance. Neither had a stale-source pause.

- Polling `gameplay-kcd-20261227-201652-783a30a08692471a894c0c95aa489b3e`
- Signalled `gameplay-kcd-20261227-201444-a508fb2ed35847b2a31cce21057f17fc`

The next trial caught a Creative stop on sequence 1286. A repeated
position and an overwritten update preceded two two-step batches. The
native follower now preserves unused time across a measured gap of up to
150 ms when a sequence is missing. It grants no extra distance to the gap
itself and still caps spare time at one tick. A replay of the failing
sequence passes, including rejection of another unjustified double step.

A regular server tick and its first accepted move can arrive within one
millisecond. Keeping measured microseconds in the existing source clock
avoids dropping the second pose. The subsequent 48-start route returned
from 104.45 m and saved normally. Median and p95 camera return were
85.37 and 133.30 ms. The median request-to-view interval was 12 ms.
Capture completed 4,450 of 4,450 submissions. Publication took 5 ms at
the median and 8 ms at p95, with no stale frames dropped.
Evidence `gameplay-kcd-20261227-202452-3ffe40f1f1184f76add6788703ca434e`.

A prior run timed out after the native side had already replied. A single
timed-out direct camera batch can now be dropped when the matching camera
file proves receipt within the same 250 ms lease. The host never resends
it or publishes the expired frame. Actions, lifecycle changes, mismatched
positions, missing or repeated late replies still stop the run. Tests cover
the recorded timeout and invalid variations. The successful 48-start runs
did not need this recovery. The launcher also surfaces a matching guest
error when startup ends before the movement-ready file appears.

**Work avoided.** The 553 m trip captured all 6,805 submitted frames.
Of 6,736 world passes, 2,816 needed no world draw. Client entity lifecycle
counts matched the live index throughout. The renderer skipped 26,944 spatial
queries and used 6,389 smaller terrain depth passes across the primary and
side views. The counters describe work skipped relative to an unconditional
pass. The previous XP path already skipped empty orb queries.

The depth pixel check caught an overbroad empty-world optimisation. A
collision patch may supply terrain depth without coloured block pixels.
World drawing can now be omitted only on a streamed, first-person view with
no owned geometry and no relevant entities. Its depth buffer is cleared
before reuse. The pixel check passed again on the corrected renderer in
`gameplay-depth-20261227-192158-1ce09f1340cf4b5db40844b0d4ca389c`.

The corrected renderer subsequently completed 6,810 of 6,810 submitted
frames on a 553.07 m outward trip and return with the working circuit,
effects, inventory and landing. There were 96 admitted pages, no boundary
waits and zero entity-count mismatches. The route covered 2.79 m on foot.
The camera return median was 94.4 ms for 12 starts.
Evidence `gameplay-kcd-20261227-193941-1ecbf7a00c834d428401b4caabd91dc4`.

**Release checks.** The updated aerial handshake passed a second boosted
Survival resume and the 172-page grounded restart. All 67 source files matched.
Three separate Minecraft save/reopen pairs passed for Creative flight, an
ordinary fall and Elytra. The fall resumed its accumulated distance, reached
7.54 m and landed at player age 29 during vanilla login protection. Health
remained 20. The test did not require a damage event in that grace period.

- Survival glide `gameplay-kcd-20261227-202913-3150623efdce48f4b9382493bd0d7522`
- Grounded trip `gameplay-kcd-20261227-203000-27b7ebd0b82e47d4bb0fb69d3574797f`
- Minecraft `gameplay-flight-20261227-203050`,
  `gameplay-flight-fall-20261227-203157` and `gameplay-elytra-20261227-203301`

Gradle `check`, 52 native tests, 58 offline PowerShell test files, 151
movement host checks, 76 save staging checks and the Play preflight passed.
The launcher verifier passed on copies of two historical sessions from
14 December (12:23 and 12:34). A pair with separate instance folders was
correctly refused. These are archived composition receipts. The new scripted
sessions did not take desktop focus for input or test physical devices.
The tools process exited normally and all 1,007 non-telemetry KCD2 files
matched the pre-deployment backup.

The pose reader opens the current file once, bounds the UTF-8 decode and
reuses an identical prior string only after comparing contents. In three
local trials of 3,000 reads of a 690-byte pose, allocated bytes per read
fell from 6,496 to 1,488 for a new value and 80 for an unchanged one.
The build daemon also gets one chance to release excess heap before
launching the game. One launch returned 316 MiB in 71 ms. There is no
periodic garbage collection request in either game.

The following standalone benchmarks measure individual components.

- At 32,768 synthetic pages, retained heap fell from about 736 MiB to
  331 MiB. The replay uses the same collision grid and seam checks.
  Run `gameplayTerrainTest -PterrainCapacity` with the pinned JDK.
- A 5,120-page write test reopened in 0.96 seconds. Median per-page save
  time was 7.71 ms for the first 512 and 11.13 ms for the last 512. Use
  the optional `gameplayTerrainSaveBenchmark` task.
- Across three 12,000-sample runs with the same 64 mixed shapes, median
  camera geometry time fell from 14.74 to 2.87 µs per capture. Median
  allocation fell from 26,560 to 1,059 bytes. Every call still compares
  the live shape boxes. Run `gameplayBlocksTest --args=benchmark`.

## Hidden Play client and render costs

**Compiled and verified with actual Minecraft.** The Play guest and scripted
tests create their own window hidden and unfocused. The manual standalone client
stays visible. Every scripted guest now checks startup, focus gains and cleanup.
Two launches each passed for persistence, Elytra, redstone, terrain, block
outlines, connected blocks, enchanting, dropped items and TNT. The crossbow
fixture also passed. These launches did not need desktop input or change
another window's focus. KCD2 still needs focus for interactive input.

The render pass caches only the ordering of immutable block snapshots. It
reevaluates models, culling and draws every frame. On the local JVM, repeated
traversal and tracking of 256 entries took 18.1 µs versus 23.1 µs and allocated
zero versus 12,384 bytes per pass. At 60 entries the same comparison took
4.4 versus 5.8 µs. Run `gameplayWireTest --args=block-pass` to measure this
step in isolation.

The frame metadata size guard skips formatting when a conservative bound
fits. Near the 16,384-character limit it still measures exact JSON. Excess
optional drop and projectile samples are shortened with truncation flags,
preserving counts, camera identity and game state. A synthetic 16,786-character
case shrank to 10,386. For an ordinary 1,251-character record, the guard
took 0.2 versus 4.6 µs and allocated 24 versus 9,560 bytes in the local test
(`hudStreamTest --args=frame-metadata`). These are component measurements.

Local evidence `build-capacity-2b28ce672466416384f77a185f4b0513` passed
fresh and reopened 256-block turns. The guest delivered 478/478 turning
frames. Capture-to-publication medians were 3 ms in each phase, with 95th
percentiles of 7 and 6 ms. These exclude host rendering and display latency.
The updated hidden startup has yet to be measured with both games together.

**Layer replay.** With `-ShaderReplay`, 256-block save and reopen runs delivered
237/237 and 238/238 rotating frames. Eight actual guest frames produced 96
fixed and translated views in the compiled shader on WARP. Minimum silhouette
intersection over union was 0.99472 and the worst silhouette centroid error
was 0.735 pixels at 1280×720. Neither synthetic foreground test leaked
covered pixels. Local evidence `build-capacity-88f2f101698e4c7a924dcd00322d093a`.

Profiles through known concrete boundaries also compare the largest adjacent
pixel change with the local contrast over 24 pixels. A step must carry 85% of
that contrast. Low contrast and holes count as misses. With 5.4° of simulated
turning, at least 99.2% passed, and at least 91.6% also fell within one pixel.
For extreme turns much of the view comes from small side tiles. As few as 37%
of profiles met both conditions in one fixed view. Sharpness of individual
edges and alignment of the overall silhouette therefore have separate scores.
These are frozen-frame tests, without a running KCD2 renderer.

**Chunk lookups.** The client now groups confirmed cells by chunk and
checks the current chunk ring once per occupied chunk per snapshot. It
retains no chunk references, revisits all loaded states and discards
unloaded geometry immediately. All panels use that same render-thread
snapshot. Tests also cover predicting one state, dropping a group and
returning with a different chunk object or the same interned block states.

An extra diagnostic reader initially coincided with one busy publication.
With recording disabled, all 480 turning frames arrived. The recorder now
prepares its buffer ahead of time and checks the direction after releasing
the lock. It discards any sample that changed before the full copy.
The next recorded run passed 478/478 turning frames and all 96 views.
The two guest launches made 2,468 direct chunk lookups for 157,900 loaded
block checks, down from one lookup per check. This measures the snapshot
code only. Capture-to-publication p95 was 7 and 6 ms. Extreme rotations
still rely on lower-resolution side panels. Worst silhouette error was
0.779 pixels. The recent-turn single-step score stayed above 99.1%.
Evidence `build-capacity-202d23ea238f4e8ca75cfee26fae4cad` (unrecorded)
and `build-capacity-fcc7d79325194a0a8e3f84dd17afe310` (recorded).

## Camera file delivery

**Automated.** A Windows camera replacement hit its 100 ms deadline in the
full suite and again on sample 289 in a two-reader stress run. The fixture
and PowerShell writers now vary the retry delay from 1 to 4 ms. They retain
the original bytes, capture time and deadline. Repeated reads reuse the last
immutable payload. A second size check bounds the actual handle's contents
even if a rename occurred since inspecting the path. Both readers refuse
symbolic links on open and reject malformed UTF-8.

Run `hudPhysicalMovementTest --args=camera-stress` in the pinned Gradle
environment. Two runs with the final Java retry completed 3,200 atomic
replacements. The slowest took 32.25 ms. Both readers skipped intermediate
updates as expected, saw no torn or regressed bytes and finished at the
last sequence. Repeated 512-byte file reads allocated about 944 bytes per
call compared with 1,240 before. Read times varied in both directions.
The PowerShell lock and host tests passed 151 checks. This reproducer
does not rule out longer Windows sharing failures on another run.

## Larger builds and frame cost

**Play.** Explore saves track up to 4,096 confirmed positions. Fixed
WorldBlocks diagnostics retain 256. The older
stone relay retains its 64-position limit. An unloaded chunk stays in the
ledger. A falling anvil or an admitted placement reserves room. Changing a
supported block in place can still succeed when the build is full. Block
snapshots now hand an immutable map to the file writer. The writer converts
it to JSON once for the save and live snapshot. The bounded stream report
contains the world, revision and count, with a pointer to the full session
report. Earlier WorldBlocks saves need no conversion.

**Camera.** The server reuses immutable positions and checks nearby collision
shapes every tick. In large builds it merges adjacent boxes only along
matching faces and preserves the 2 m maximum extent. Comparing 1,048,576
sixteenth-block cells per layout found identical coverage for a solid floor,
a rail grid and mixed steps and posts. The floor took 64 boxes instead of
256 and the rails took 512 instead of 1,024. An extra isolated rail exceeded
the 512-box limit and correctly withheld the entire geometry update.
The orbit returns to first person when geometry is incomplete.

**Measured layout work.** The guest reuses the per-session list of candidate
blocks and scratch space for the surrounding camera views. All 4,800 layouts
in four rotating fixtures matched the earlier results exactly. Three
12,000-call trials on the same 60-block courtyard measured 5,091 to 2,233
bytes per call and a median of 5.7 to 4.9 µs using the middle trial of each
series. Run `gameplayWireTest --args=benchmark` for the current component.
This benchmark excludes drawing, file I/O and both game frame rates.

**Resource warning.** Play warns if the initial sample shows under 8 GiB
available RAM or 15 GiB commit headroom. With the host open it uses 2 GiB and
4 GiB respectively. Failure to read Windows counters leaves launch available.
These values are warnings only. The launcher does not change system settings.

**Expanded builds.** `Test-GameplayBuildCapacity.ps1 -Explore` passed
two isolated Minecraft launches on a disposable save. A vanilla function
seeded the lower walls and a solid upper tower. The guest placed the 4,096th
block, refused an extra placement, reopened all states, mined the last
block and placed redstone in the freed slot. The two four-second turns
delivered 236 and 237 world frames, all complete. Capture to publication
at p95 took 20 and 18 ms. The 2,088 enclosed cells per frame kept their
collision and ownership but needed no model submission. Minecraft still
checked every loaded state. This excludes native display and input latency.

Foot support queries now use the columns intersecting the footprint.
Server reconciliation checks each chunk once per pass without forcing
a load. Tests cover loss of a neighbour, resource reload, empty cells,
a full 512-box camera packet, an unmergeable build, recovery as obstacles
leave range, and 4,096-cell save and backup validation. A widespread build
may extend beyond loaded chunks. The strict backup diagnostic only reports
a full visual restore when every cell has been seen on the client.

**Fixed-world regression.** After the expansion, `-ShaderReplay` on the
256-block scene passed 96 replay views across eight real Minecraft frames.
Both occlusion leak checks returned zero. Maximum centre error was 0.55 px
on rotations and 0.84 px with translation. This used the local D3D shader,
separately from the tower test.

**Earlier fixed-world Minecraft.** `Test-GameplayBuildCapacity.ps1` seeded 255 blocks in
a disposable world. Minecraft placed dirt in the last slot, turned twice at
180°/s, refused another placement, saved, reloaded, turned twice more, mined
the dirt and placed a redstone block. The final ledger, live snapshot and
session report agreed. The native receiver accepted layered pixels and
observed shutdown. Both launches submitted all 256 models on every turn
frame. This counts submitted geometry, not all pixels being visible at once.

| Phase | Full turns in frames | Mapped raw frames | Published FPS over session | Capture to publish p95 |
| --- | ---: | ---: | ---: | ---: |
| First launch | 241/241 | 241 | 58.56 | 22 ms |
| Reopen | 238/238 | 238 | 58.37 | 22 ms |

Evidence `build-capacity-209ff684b8664b8880c1eda601b7713a`. An earlier
diagnostic capture sampled at most 20 times a second. The capacity test now
uses Play's render cadence, shared GPU buffers and MCV2 for the turn. Its
receiver has no physical input and sends no native orientation feedback.
The test does not measure KCD2 composition or physical key latency.

The same ledger and terrain changes passed separate Minecraft redstone,
terrain, shape, anvil and Elytra save/reopen tests. The scripted KCD2
courtyard route now has a no-input verifier. Its in-memory regression checks
reject a different save, another process, input activation, missing GPU work
and stale views. A replay of the previous 60-block KCD2 frames remains a
separate shader test. The latest fresh KCD2 launch left only about 635 MiB
of commit headroom, so it was closed before starting the second game.

## Double-height doors

Play implements door placement, power and opening either half on all 20
materials. The KCD2 terrain supplies support to the lower panel only. Both
cells must be available, collision-free and inside the admitted area.
Checkpoints require a matched pair with identical facing, hinge and power.

`scripts/Test-GameplayDoors.ps1` passed in isolated Minecraft. It checked
1,280 registered states, a low ceiling refusal with the stone preserved,
opposite hinge choices, opening an oak door from the top, powering an iron
door, and saving both open. On the command-free restart it removed power,
closed the oak door from below, and broke the iron and oak doors from
opposite halves. Ten frames covered both stages. Cleanup left zero owned
positions and no world pixels. Tests rejected incomplete saves and checked
door reservations against falling anvils. All six Minecraft anvil cases
also passed, including a real fall and landing. The new controls still need
live KCD2 coverage.

## Fence gates and trapdoors

Implemented and compiled dry gate and trapdoor placement and use for Play.
The isolated `scripts/Test-GameplayGates.ps1` test passed on two Minecraft
launches. The registry check accepted all 992 dry states across 31 block
types and rejected all 640 waterlogged states. Minecraft placed an oak gate
and wood and iron trapdoors, opened the first two by hand and raised the
iron panel with a redstone block. Eleven frames, client and server collision
checks, and a command-free reopen covered these changes and their reversal.
Breaking the four blocks left zero world pixels. Opening from the opposite
side and copper ageing have state-transition tests. Live KCD2 interaction
and the passage of native NPCs through gates have no verification.

## Hotbar equipment swaps

Implemented and compiled main-hand armour and Elytra use in Play. The
isolated Survival run of `scripts/Test-GameplayPlayer.ps1` passed with six
uses and one Curse of Binding refusal. Holding use did not swap the item
back. Chestplate and Elytra kept 21 and 4 damage across both swaps, with
all six pieces accounted for. The third-person wings frame carried valid
depth on all 32,191 player pixels. Walking, inventory and the return to
first person also passed. This is real Minecraft evidence from scripted
controls. Equipment swaps in the live KCD2 window remain unverified.

## Shields

The [shield controls](GAMEPLAY_SESSION.md#shields) support both hands,
with a sword still visible in the main hand during an offhand guard.
A real Minecraft Survival player blocked four of six scripted incoming
hits through the combat bridge. Consecutive melee and arrow hits wore
a shield by 9 points each. The offhand shield blocked an arrow, let a
rear hit through, and a replacement with one durability left broke on
a blocked arrow. The next frontal hit dealt damage. Health went from
20 to 12 to 4. Inventory lowered the guard, no simultaneous attack
escaped, and both hand captures and native-damage adapter cleanup passed.
The host was simulated. A real KCD2 attacker has yet to test the shield.
The previous bow and crossbow regression also passed.
Evidence `gameplay-shield-20261228-055313-a9dfb34dd1f54af8b30a5dc6c6a10b60`
and `gameplay-combat-20261228-055354-ddf1737df8cf4b8f83b86c3acdb8b623`.

## Drinks and status effects

The [held-use controller](GAMEPLAY_SESSION.md#survival-food-and-regeneration)
accepts drinkable potions, milk, honey and ominous bottles. The real Minecraft
Survival test interrupted a healing potion, replaced a potion in the held
slot, then finished three drinks in five starts. Health rose from 12 to 16
at full hunger. Swiftness appeared and milk cleared it. The second launch
retained two empty bottles and a bucket without setup commands. This
checks scripted Minecraft input and game state. Honey, ominous bottles
and the native KCD2 presentation have no separate drink check yet.
The original bread, hunger, regeneration and reload check also passed.
Evidence `gameplay-drinks-20261228-054606-6e0976fa5246408d86f061d6c2809a57`
and `gameplay-food-20261228-054714-25920ea0c3414960bd1a3bdfe1f45510`.

## Smithing tables

Play can place a smithing table, open Minecraft's **Upgrade Gear** screen
and perform vanilla upgrades and trims. See [controls and automated
checks](GAMEPLAY_SESSION.md#smithing-tables).

**Standalone Survival and save reload passed.** The guest placed a table on
a slope, checked wrong-slot clicks and an incompatible recipe, canceled a
valid preview and reopened the empty table. It upgraded a diamond chestplate
and applied a gold Sentry trim. Both peers retained the name, 27 damage,
prior work cost of 7, Protection III and Unbreaking II. Taking each result
spent one template and material. A duplicate trim produced no output.
Movement remained suppressed during the preview. Gold-coloured pixels on
the stand's chest rose from 1.7% to 13.0%. The command-free launch reopened
the table and retained the finished item and both leftover ingredients.
The dedicated KCD2 composition check is pending. Physical input was not
used. Evidence `gameplay-smithing-20261228-053713-e2a0236fcde44d1c8a27436aa0e4cc39`.

## Grindstones and experience orbs

Play uses Minecraft's own grindstone screen, repair rules, curse handling
and XP rewards. The player can mount a grindstone on captured ground or on
a Minecraft block. See [controls](GAMEPLAY_SESSION.md#grindstones).

**Minecraft.** The first placement on bare ground picked a wall mount.
The virtual terrain has collision but its block cells are air, so Minecraft
prioritized the player's view direction. For a grindstone on an owned
virtual floor, the bridge now gives the floor priority. The corrected run
placed a floor mount at Y 64. A separate Creative test built a pillar,
opened a wall mount, removed it, jumped to build higher, removed the
middle support and opened a ceiling mount under the remaining top block.
All 12 mounting states passed the block ownership and reload checks.

The Survival test rejected a mismatched axe and returned both inputs
on close. Two pickaxes with 1,200 and 1,100 damage combined to one with
661 damage. The result kept *Forge Edge 2* and Curse of Vanishing,
removed Efficiency and Unbreaking and reduced the prior work penalty
from seven to one. The repair released 26 XP and converting an enchanted
book to a regular book released 31. A command-free restart preserved the
inventory and 57 XP with no new orbs.

The isolated world layer gained 3,921 visible pixels as the orbs emerged
above the wheel. The camera was stationary and the HUD was a separate
layer. When no orbs are loaded the renderer skips the spatial query.
An orb or falling anvil on its own now counts as world content in the
frame metadata. The verifier rejected the original mounting defect and
26 modified test results.

**Connected KCD2.** The development window showed Repair & Disenchant
with both tools in the slots. The native compositor drew and reprojected
453 frames between the two samples during the preview. Minecraft submitted
orbs in 85 frames and the server awarded 27 XP for the repair and 31 for
the book. The award varies by design. The camera was live. Aiming and
16 Minecraft clicks were scripted. The mouse path still needs human
coverage for this screen. Both games closed normally. All 27 Play save
files matched their original hashes.

The local evidence can be checked without either game running.

```powershell
& ./scripts/Test-GameplayGrindstone.ps1 -VerifyEvidenceDirectory 'runtime/evidence/gameplay-grindstone-20261222-220849-1437ca876ec3432194127a830812106d'
& ./scripts/Test-GameplayGrindstone.ps1 -VerifyEvidenceDirectory 'runtime/evidence/gameplay-kcd-20261222-220114-02a88754e6e344388a7866b8404b933c'
& ./scripts/Test-GameplayAnvil.ps1 -VerifyEvidenceDirectory 'runtime/evidence/gameplay-anvil-20261222-220454-7f70f10868ca40bebd0854cef49ff7ec'
```

## Anvils

Play supports intact, chipped and damaged anvils in all four orientations.
Right-click a placed anvil to repair equipment, rename it or combine tools
and enchanted books. Minecraft owns the slots, XP cost, prior work,
enchantment compatibility, wear and drops. Click the name to edit it.
**Enter** returns to the slots and **Escape** undoes the edit.
See [controls and tests](GAMEPLAY_SESSION.md#anvils).

**Survival and persistence.** Six isolated Minecraft sessions verified a
one-diamond repair that cost two levels with the rename and another five
levels to apply a book. The same undamaged pickaxe named *Forge Edge 2*
reloaded with Efficiency II, Unbreaking II, prior work 3 and player level 23.
The server rejected an unrelated tool, a 40-level Survival repair, taking
a result at level zero and the Silk Touch conflict with Fortune.
Canceling returned both inputs.

Removing a stone support started a real falling entity. The same UUID
resumed mid-fall and landed once at Y 64 on a test surface at 63.875.
Placement and landing use the nearest block height. On slopes the
base can sit up to half a block above or below the terrain. Combining
two damaged tools left 452 damage at a cost of six levels. Two books
combined to Efficiency V and Unbreaking II at a cost of seven. In the wear
world the damaged anvil broke on its ninth armor repair. The server returned
one undamaged pair of boots and 46 diamonds. The UI consumed the delayed
release and reopened the inventory with no held buttons.

In another world, a name-only preview cost one level. A diamond repair
with the same name preview cost three. After all 36 inventory slots were
filled, canceling dropped the original unnamed boots with damage 200 and
a stack of 64 diamonds. Both the server and client saw exactly those
two item entities. All 200 levels remained. Only this last phase needed
a restart after an interruption. The verifier rejected 15 altered copies
of the session results.

**Connected KCD2.** The first attempt after relaunch lost both input
leases 16 ms after activation when the device configuration changed.
Play now waits for 200 ms of continuous neutral, eligible frames on a stable
mouse generation before claiming input. Loss of eligibility after activation
still ends the session. A native test covers the failure sequence.
The two subsequent connected runs completed. They do not establish a
failure rate for every focus change.

The live KCD2 development build showed the Minecraft anvil with the real
repair cost and name. The ordinary scripted run composited and reprojected
925 frames during the measured screen interval. The additional keyboard
run composited and reprojected 2,301. Automated keystrokes sent to the KCD2
window entered E and 2, erased each with Backspace and returned to the slots
with Enter. The client checked the field after each key through the native
input reader. The initial name, aiming and 14 mouse clicks were scripted
in Minecraft. Neither run claims a human keyboard or physical mouse test.

Both servers confirmed the named tool, enchantments and level 23.
Both clients exited normally, with input released, no camera override to
restore and the host body restoration dispatched. All 27 files in the Play
save retained their original hashes. The new development bundle is
`runtime/hud-play-anvil-20261222`. The Play launcher found it automatically.
Gradle checks passed, including 978 block checks. All 52 native tests passed.

Recheck the local results from the repo root.

```powershell
& ./scripts/Test-GameplayAnvil.ps1 -VerifyEvidenceDirectory 'runtime/evidence/gameplay-anvil-20261222-050353-e6135c95824f4e5dade58bbc34d1b12f'
& ./scripts/Test-KcdAnvil.ps1 -VerifyEvidenceDirectory 'runtime/evidence/gameplay-kcd-20261222-045402-c9ea26039889442297f014c1f8d247c9'
& ./scripts/Test-KcdAnvil.ps1 -VerifyEvidenceDirectory 'runtime/evidence/gameplay-kcd-20261222-045931-cbb43f8db9c54507a0e77e4bdf532f21' -AnvilKeyboardCheck
```

## Enchanting and KCD2 player visibility

Play now supports enchanting tables, the animated book, ordinary bookshelves
and Minecraft's enchanting screen. The client renders the book on its table
in the main and side views. The server owns the table, item, power, offers
and costs. The bridge checks the selected block entity and screen handler.
See [controls and tests](GAMEPLAY_SESSION.md#enchanting).

**Standalone Minecraft.** The final two-launch run placed a table, eight
ground-level shelves and seven upper shelves. Selecting the level-30 offer
without lapis or at level 29 left the tool unchanged. Cancel returned both
inputs. Reopening and clicking the offer spent three lapis and three levels.
The same diamond pickaxe with Efficiency IV and Unbreaking III, level 27,
the table and all 15 shelves survived a restart. Earlier two-shelf testing
also passed. The saved world frame shows the book above the table.

**Live KCD2.** A separate zero-shelf test placed a table, opened its screen
and enchanted a pickaxe. The native renderer composited and reprojected 460
frames during that screen. These checks used scripted Minecraft input and
starting materials in isolated worlds. Physical clicks were not retested.

**Henry's character.** Previously normal first person restored the slot
while the bridge was active. Play now suppresses slot 0 at startup and
keeps it suppressed on camera release, death and respawn. The live walk
passed six strides in each third-person view and returned to first person
with suppression still active. The first respawn test hit a refused steep
tile at the default spawn. The check now reports a refused tile immediately.
The retry started 8 m east and 8 m south on a previously sampled tile and
captured all nine tiles anew. It passed death, drops, respawn, construction
and walking afterward. The native death and respawn acknowledgements both
recorded suppression. Both sessions restored slot 0 on exit. These are
validated calls, without a draw-flag getter or a new visual check of Henry.

Gradle checks, the PowerShell movement and respawn checks, the launcher
tests and seven Lua suites passed. Simulations include failed slot writes,
camera changes, loss of input, stale actors and cleanup timer failure.
All 27 Play save files retained their hashes.

| Local evidence under `runtime/evidence` | Directory |
| --- | --- |
| Full-power enchanting and reload | `gameplay-enchanting-20261218-135702-26cd9da1598b470aa5c1968b8e32e368` |
| KCD2 enchanting | `gameplay-kcd-20261218-134632-450db14cb381438bb9ca301716f3b229` |
| Walking and F5 | `gameplay-kcd-20261218-135159-04ff9e26c48247619195a4ca6b124bef` |
| Respawn and body lifecycle | `gameplay-kcd-20261218-135917-6aa6b20581b74ae6a1a7e801f74a0cca` |

## Blast furnaces and smokers

Play now supports both workstations with their own vanilla screen, block
entity, recipes, fuel and saved contents. Ownership follows changes to the
lit flag only when the block type and facing agree. The renderer uses the
existing Minecraft model path. The installed KCD2 bundle is unchanged.

The Java block, HUD input and wire checks passed (459, 366 and 4,085 checks).
Six standalone Minecraft launches exercised the three recipes in
[Furnace smelting](GAMEPLAY_SESSION.md#furnace-smelting). Each pair placed a
workstation, collected a result, saved a second input while burning and
finished it after reopening the same world. The two new recipes took 100
ticks each and cobblestone took 200. The verifier rejected 18 deliberately
mismatched workstation or UI reports. The older ordinary furnace recording
also passed revalidation.

Two fresh connected KCD2 sessions passed placement, loading fuel, cooking,
screen close and reopen, collection of both products and clean shutdown.
KCD2 composited and reprojected 472 frames during the smoker screen and 475
during the blast furnace screen. Both saved the correct lit block. These
checks used scripted Minecraft aim and clicks with a live KCD2 camera and
renderer. Physical mouse input was not retested. Launcher preflight passed
and all 27 Play save files matched their previous hashes.

Local recordings for `Test-KcdFurnace.ps1 -VerifyEvidenceDirectory` under
`runtime/evidence` are listed below.

| FurnaceKind | Recording |
| --- | --- |
| `smoker` | `gameplay-kcd-20261217-234005-bc0d089e9ee34261ab414081f8102084` |
| `blast_furnace` | `gameplay-kcd-20261217-234249-82b9e677b0e64ae79b801ac7e09535e9` |

## PowerShell bridge and stopping point for tuning

Play opens a single bounded snapshot for each pose, validates numeric JSON
tokens and reads camera replies with a bounded XML reader. Nested diagnostic
snapshots now follow the supervisor's 100 ms interval. Movement and camera
decisions still run every pass. Idle combat work and repeat scans of completed
terrain tiles were reduced. Nine focused PowerShell suites passed.

The final 60-block courtyard replay kept the 60 FPS Minecraft cap and both
distances at 12 chunks. Walking stayed at 102.11 KCD2 FPS. Published Minecraft
frames rose from 58.98 to 59.17 FPS within run-to-run variation. Direction age
at publication stayed at 12 ms median and 18 ms p95. This measures the age of
the sampled direction, excluding display latency. Inactive KCD2 reached
115.13 FPS. The gap remains. Further tuning needs a measured bottleneck.

The walk covered 22.49 m in Minecraft with turns up to 235.3°/s. All 2,983
measured turn frames reprojected the world. Four saved-frame checks found
no depth mismatches or leaks, with block centre error under 0.19 pixels.
Local evidence is in `runtime/evidence/gameplay-kcd-20261217-233319-94e699c8cdf84d879b8ddedd0b3bf69e`.

## Background server work and camera updates

Play now shares the immutable ownership map across unchanged ticks
and writes block evidence on startup, revision changes and shutdown.
The file worker sleeps until signalled. The separate legacy relay
keeps its periodic writes. The server still checks loaded chunks,
block changes and container identity every tick. It caches names for
up to 256 immutable block states and reuses camera geometry only after
checking every position and current full-cube shape. Footing checks
skip distant columns before querying the world.

**Controlled trials.** Each run had six standing pans and a walk with
60 owned blocks. Minecraft retained the 60 FPS limit and 12 chunks of
view distance. At simulation distances of 12, 9 and 5 chunks, the
paired standing pans averaged 107.53, 107.28 and 107.20 KCD2 FPS. The
smaller ranges saved little CPU time and could suspend distant entities.
Play keeps the full range. A second trial varied the input reader's
fallback wait between 3, 6 and 10 ms. Median direction age stayed at
11–12 ms. Play keeps the 3 ms fallback and the native wake event.

With the server changes, block evidence writes dropped from 3,588 to
2 on the unchanged build. Server movement observations were 3,528 and
3,529. At matching settings in phases 1, 6 and 7, server thread CPU
time per tick changed from 3.658, 2.708 and 3.646 ms to 2.865, 2.822
and 3.438 ms. The mean dropped 8.9% with variation between phases.
Walking changed from 104.91 to 103.35 KCD2 FPS and 59.22 to 59.20
published Minecraft FPS. These trials show less background work.
They do not establish a KCD2 frame rate gain.

**Initial Play check.** After putting the footprint check ahead of
world reads, a fresh launch on 17 December ran two standing pans and
a walk. Both distances were 12 chunks and each phase observed 300
server ticks during its middle 15 seconds.

| Route | KCD2 FPS | Minecraft rendered / published FPS | Server CPU ms/tick | Direction age at publication, median / p95 |
| --- | ---: | ---: | ---: | ---: |
| Standing 1 | 103.01 | 59.07 / 59.07 | 3.594 | 12 / 18 ms |
| Standing 2 | 102.49 | 59.08 / 59.08 | 4.219 | 12 / 19 ms |
| Walking | 100.03 | 58.86 / 58.86 | 4.010 | 13 / 19 ms |

KCD2 measured 116.03 FPS after exit. Running both added 1.379 ms per
frame. The comparable 16 December walk below added 0.976 ms. Neither
the 114 FPS target nor a reduction in camera age was demonstrated.
The camera measurement excludes physical input and display. In the
separate movement path, 807 requests reached the aim file in 11 / 19 ms
and movement file in 12 / 20 ms. The server thread used about 0.08 of
a CPU core during the walk, out of 0.66 for the Minecraft process.

**Verification.** The live walk covered 22.60 m in Minecraft and 22.70 m
in KCD2 with turns up to 220.2°/s. All 2,943 measured frames reprojected
without a skipped world layer or rejected basis. All 5,568 paired reads
used GPU depth. Four saved frames showed at most 0.171 px centre error,
over 99.98% checker accuracy, three analytic depth disagreements and
zero occlusion leaks or changes outside the target. The 19-transition
upload replay passed. No manual assessment of motion was made.

Actual Minecraft placement, mining, connected block and furnace
reopen tests passed. A connected-block test interrupted overnight
was rerun from a new fixture. The Java HUD, wire, movement, block and
terrain checks passed alongside the PowerShell sweep, block host,
worker and Play preflight tests. The 27 Play files and all 21 source
save files retained their original hashes.

**Background file reads.** A local Java Flight Recorder profile on
the same copied build identified repeated large allocations on the
combat and terrain threads. Combat now reads the opened file's actual
length plus a guard byte. Terrain reuses a bounded buffer and compares
all bytes before decoding. A different tile with the same timestamp
and length still undergoes the full validation and acknowledgement
sequence. Both readers retain their original poll intervals.

A separate JDK 24 loop replayed the profile's 406-byte combat and
14,444-byte terrain files on disk. After warmup, four batches of 1,000
reads per case gave the following allocated bytes per read on the
polling thread. The loop compared the previous combat reader with the
new one, and the previous terrain read and decode with the new reader
on an unchanged tile. It excludes the one-time scratch buffer.

| Reader | Before | After |
| --- | ---: | ---: |
| Combat | 133,336 | 2,664 |
| Terrain | 58,880 | 1,104 |

At 50 combat and 100 terrain reads per second this would avoid
12.3 MB/s of allocations. Actual polling rates depend on I/O and
scheduling. A separate four-buffer test of the 11,059,200-byte
publication copy found no consistent advantage for LWJGL memcpy over
Java's bulk copy. Play keeps the original publication path.

The combat checks exercised 500 actual atomic replacements, 32
Windows sharing failures, oversized files and malformed UTF-8. Tile
checks covered same-size replacement, a shorter file, malformed bytes,
limits and durable admission. All 426 combat and 51 terrain admission
checks passed along with wire, movement, block and terrain tests.

**Unprofiled verification after both reader changes.** All three
phases measured 12 / 18 ms median / p95 direction age at publication.
The standing pans reached 104.66 and 104.15 KCD2 FPS at 59.00 and
59.03 published Minecraft FPS. The walk measured 102.11 KCD2 FPS,
58.98 Minecraft FPS and 19.99 server ticks/s. All 885 rendered frames
in the walking interval reached publication. The server used 3.542 ms
of CPU per tick. A new terrain tile was admitted and acknowledged.

KCD2 reached 114.96 FPS after exit, for 1.095 ms extra per frame
during the walk. Compared with the unprofiled run earlier today this
is 2.08 more KCD2 FPS, 0.12 more Minecraft FPS and 1 ms less median
direction age. Earlier runs vary by at least this much. Recovering
another 1.02 ms per frame would be needed to reach 114 FPS.

The 36 strides covered 22.56 m in Minecraft and 22.71 m in KCD2.
Peak rotation reached 227.6°/s. All 2,514 measured frames reprojected
without world skips or basis rejections. All 5,575 paired transfers
used GPU depth. Four saved views showed no occlusion leaks, exterior
changes or analytic depth disagreements, under 0.20 px centre error
and over 99.98% checker accuracy. The 19-transition upload replay
and launcher preflight passed. Both source saves retained their hashes.

Local evidence under `runtime/evidence`

- Simulation comparison, `gameplay-kcd-20261216-233405-40e642f5bab045c0b83df980bb9b1240`
- Block changes and input waits, `gameplay-kcd-20261216-234135-c4010876495a4b86a020469886a68773`
- Before reader changes, `gameplay-kcd-20261217-111054-ec27e54ce65246bc8ccab73c73d202ad`
- Temporary JVM profiling, `gameplay-kcd-20261217-111806-28391919a3fe48ef939cfe1ea1a359cc`
- After reader changes, `gameplay-kcd-20261217-112407-8a93b2d7b8eb4b6895182b57f267b566`

## Lighting reuse and early camera writes

**Implemented and compiled.** Play shares Minecraft's block lighting
cache across panels of a single world draw. It clears the cache before
items and entities, including on a failed block draw. The lens,
texture resolution, block positions and depth passes remain unchanged.
The movement worker writes its two private files while the
direct request is in flight. Publication still requires the original
timestamps and acceptance checks. Combat schema checks now compare
exact field names without sorting.

**Controlled comparisons.** The 60-block courtyard ran eight 15-second
standing intervals at a 60 FPS Minecraft limit. The order was default,
cache, cache with 40 ms polling, 40 ms polling, then the reverse.
Minecraft averaged 0.415 CPU cores with the lighting cache and 0.492
without it. The equivalent KCD2 rates were 103.26 and 103.18 FPS. Those
small FPS differences are within the variation between passes.
The 40 ms request interval saved 0.071 cores in the bridge and gained
0.63 KCD2 FPS on average. Play retains 20 ms for more frequent aim
and movement updates. The diagnostic camera driver shares the bridge
process and each process measurement includes all its threads.

In a second run, waiting directly on an OpenGL fence during Minecraft's
existing limiter slots lowered median transfer time from 5 to 4 ms,
but p95 direction age rose from 18 ms to 26–27 ms. KCD2 also fell from
103.37 to 102.50 FPS across the paired pans. Removed the fence waits and
both sets of experiment switches.

A trial that delayed terrain setup until the first model in each side
panel measured 100.33 KCD2 FPS walking at 58.96 Minecraft FPS, with
115.29 FPS after exit. The earlier walk measured 101.36 FPS and 115.90
after exit. The difference is small and the comparison cannot isolate
this change, so the extra rendering branch was removed.

**Live release check.** Both standing pans and the walk kept the
Minecraft limit at 60 FPS. The engine and Minecraft counters covered
the middle 15 seconds of each 20-second route.

| Route | KCD2 FPS | Minecraft rendered / published FPS | Direction age at publication, median / p95 |
| --- | ---: | ---: | ---: |
| Standing 1 | 104.74 | 59.20 / 59.20 | 12 / 18 ms |
| Standing 2 | 105.41 | 59.18 / 59.18 | 12 / 17 ms |
| Walking | 103.72 | 59.14 / 59.14 | 12 / 17 ms |

After exit KCD2 ran at 115.40 FPS. The walk added 0.976 ms per frame.
Reaching 114 FPS under those conditions would require recovering another
0.87 ms. The 14 December walk measured 101.36 FPS at 59.11 Minecraft FPS
and 12 / 19 ms. Its preceding phases included unlimited rendering. The
different warmup and session variation limit comparisons. Direction age
runs from KCD2's axis sample to Minecraft publication and excludes physical
input and display. In the separate movement path, 813 requests during the
walk took 11 / 18 ms to publish aim and 12 / 19 ms to publish movement,
down from 12 / 20 and 13 / 21 ms, respectively.

**Verification.** KCD2 reprojected all 3,044 frames in the measured turns
without a rejected basis or skipped world frame. The walk covered 23.19 m
in Minecraft and 23.36 m in KCD2, peaking at 232.8°/s. All 5,593 paired
depth transfers used the GPU. Four saved frames replayed with at most
0.171 px centre error, over 99.99% checker accuracy and no occlusion
leaks. These checks cover saved images and frame counters. There was no
manual assessment of motion. The earlier attempt lost foreground focus
and stopped safely before the baseline. It is excluded.

The 19-transition upload replay and all 52 native tests passed. The Java
HUD, movement and wire tests passed, as did the PowerShell movement,
combat, workload and rate checks. The launcher passed preflight. All 27
Play files and 21 source save files matched their pre-test hashes.

Local evidence under `runtime/evidence`

- Lighting and interval comparison, `gameplay-kcd-20261216-163449-f3fcb3d259e444689086cc565c5f81d1`
- Fence wait comparison, `gameplay-kcd-20261216-164127-e12278e249cb41e39ed93afa76cab477`
- Deferred terrain setup, `gameplay-kcd-20261216-164631-c1e97472409644ef9817831143a562f6`
- Interrupted when KCD2 lost focus, excluded, `gameplay-kcd-20261216-165210-b5eeb122fdf94919ac5c09d16ccb2adf`
- Release at 60 FPS, `gameplay-kcd-20261216-232657-7866b0f2a8a94f8ea04af96b553c3aed`

## Release check for the camera and side panels

The installed Play bundle includes camera wake notifications and tighter
side-panel culling. The frame cap is still 60. The final run disabled
profiling and repeated the earlier sequence on the same 60-block layout.
Each phase measured 15 seconds with the engine's own frame markers.

| Route and Minecraft limit | KCD2 FPS | MC rendered FPS | MC published FPS | Direction age at publication, median / p95 |
| --- | ---: | ---: | ---: | ---: |
| Standing 60 | 104.16 | 59.14 | 59.14 | 12 / 18 ms |
| Standing 70 | 101.94 | 68.70 | 68.70 | 13 / 19 ms |
| Standing unlimited | 78.17 | 352.75 | 225.83 | 21 / 34 ms |
| Walking 60 | 101.36 | 59.11 | 59.11 | 12 / 19 ms |

In the walk the earlier build delivered 99.21 KCD2 and 58.90 Minecraft
FPS with 13 / 19 ms camera age. Age starts at the original direction
sample in KCD2 and ends at Minecraft publication. It excludes input before
the sample, subsequent reprojection and display. At unlimited rate
rendering increased from 348.81 FPS but publication fell from 235.39 FPS.
When Minecraft runs ahead it can replace pending images between uploads.

After Minecraft exited the same camera route reached 115.90 FPS, up from
114.41 in the earlier session. The extra time per host frame decreased
from 1.339 to 1.238 ms. The 114 FPS goal remains open. Both sessions had
different inactive rates, so the entire 2.15 FPS walking gain cannot be
attributed to the changes.

**Verification.** The 36 strides covered 22.38 m in Minecraft and
22.57 m in KCD2. Peak rotation reached 237.4°/s. The walk reprojected
2,876 of 2,876 frames with no basis rejections. Two initial samples
were missing before measurement. All four phase counts matched the
game log. The reader recorded 10,750 event wakes. The renderer made
1,022,636 side-panel submissions and avoided 130,825 (11.34%) over
the entire session. All 10,317 direct depth transfers used the GPU.

Replay of four saved images showed at most 0.266 px centre error, over
99.98% interior checker accuracy, no occlusion leaks and no unintended
exterior changes. The 19-transition upload replay passed. These are
recorded-frame tests. The launcher passed preflight and all 22 Play
files and 21 source fixture files kept their original hashes.

**Where the time goes.** A separate run held the Minecraft limit at 60.
The two standing pans used the same camera route. Only the second had
input capture, feedback and composition enabled. The inactive pan ran
after Minecraft exited. The table orders the measurements by workload.

| Workload | KCD2 FPS | Added time vs previous row |
| --- | ---: | ---: |
| KCD2 after exit | 115.48 | — |
| Background Minecraft and movement bridge | 106.05 | 0.770 ms |
| HUD and world visible | 102.89 | 0.290 ms |
| Walking and turning | 101.56 | 0.127 ms |

Minecraft published 58.94 and 58.98 FPS during the standing pans.
About 65% of the 1.187 ms gap appeared before attachment. These are
sequential measurements. They do not isolate the individual costs of
the bridge, the diagnostic camera driver, Minecraft or GPU scheduling.
All 2,504 measured turn frames reprojected, with a peak speed of
249.9°/s. Four more saved views had zero occlusion leaks, two analytic
depth disagreements and at most 0.234 px centre error. The upload
replay passed all 19 transitions. All 52 CTest tests passed.

**Native depth lock experiment.** The first attempt stopped during
the initial pan. All three native HUD elements were hidden at startup.
KCD2 then made them visible. The visibility lease yielded, the guest
saved and the incomplete attempt was excluded. The new optional
`-WaitForNativeHud` check asks for two consecutive, separately tagged
readbacks before the automated run. No visibility changes are forced.
The replay tool also reports the side-view counts, when present.

A clean profiled retry compared a short bounded processor pause before
blocking on a busy depth lock with the original blocking path. The retry
walked at 102.03 KCD2 FPS and 59.09 Minecraft FPS against 114.93 KCD2 FPS
after exit. Sampled draw wait increased from 11.93 to 23.68 µs and the
aggregate draw estimate from 287 to 408 µs per presentation. These are
worker times that overlap other work. The 0.96 FPS difference was smaller
than variation between segments, and uncapped publication fell from
228.35 to 223.40 FPS. The pause was removed. The original event-enabled
add-on was restored from the verified bundle before the final test.

Seven invalid wake and cleanup records and four invalid side totals
were rejected. Legacy records remain readable without the strict
event flag. The readiness check also rejected a mismatched nonce, an
echoed command and a broken sequence of observations.

Local evidence under `runtime/evidence`

- Excluded startup, `gameplay-kcd-20261214-212427-a213153acfdc47fa92d45c2ed3aaf933`
- Profiled lock retry, `gameplay-kcd-20261214-212714-d6076e1110954cf49816e03a561ca118`
- Unprofiled release, `gameplay-kcd-20261214-213222-834966f4b36a43cf82f1e7acd9c9fdbd`
- Background and HUD comparison, `gameplay-kcd-20261214-213913-6ac6c7dfa8894c2fb946ac1199955328`

## Camera notifications and block visibility

When the game presents a valid camera the v6 input writer now wakes
Minecraft's background reader after the updated sample is visible.
The optional event also wakes the reader for keys and state changes.
It never grants input ownership. The existing mapping, timestamps,
mutex, sequence and expiry checks still apply. In a separate first
walk, the new reader woke 10,562 times across the session and recorded
25,589 timeouts. The 60 FPS walk measured 99.52 KCD2 FPS and 58.94
published Minecraft FPS. Direction age at publication fell from
13 / 19 to 12 / 19 ms median / p95. The prior run had a slightly
smaller gap to its own inactive rate, so the event by itself has
no demonstrated KCD2 throughput gain.

For side views the renderer now omits confirmed plain cubes wholly
outside a panel. It verifies the actual baked vertices and excludes
offset, weighted and custom models from the tighter test. The model
check lasts one frame to respect resource reloads. The initial wide
bounds still govern panel occupancy and terrain. The primary view,
selection outline, field of view and sampling are unchanged. In four
recorded views this saved 39 of 344 side submissions. Independent
corner tests found all eight vertices on the outside of a shared
clipping plane in every case.

**Alternatives measured and removed.** In paired 60 FPS standing pans,
lowering Minecraft process priority or restricting its CPU set gave
102.37 and 102.42 KCD2 FPS against 101.84 normally. These differences
were small compared with variation within the pans. A GPU experiment
packed both world colour and depth in one pass. All 2,764,800 pixel
pairs matched in the hardware check. In Play it shortened the median
draw-start to publication interval by about 0.5 ms, but increased guest
3D engine use from 2.7% to 4.4% and KCD2 averaged 101.89 FPS versus
102.91. A shorter first wait averaged 102.28. Play retains the original
scheduling and depth-only compute pass.

**Coupled verification.** The next fresh tools process ran the same
60, 70, unlimited, 60 sequence with native profiling enabled. Across
the session the guest submitted 1,016,974 side block models and
avoided 127,803 (11.16%). The host recorded 103.27 FPS in the first
60 FPS standing pan and 101.07 FPS in the walk. Camera direction
age was 6 / 13 ms when drawing and 12 / 19 ms at publication for the
walk. Those measurements exclude physical input and display. The identical pan after
Minecraft exited reached 114.89 FPS. The added time per host frame was
1.190 ms, down from 1.339 ms in the prior release trial. The size of a
repeatable gain remains uncertain given run-to-run variation.

Minecraft rendered and published 59.06 FPS while walking. The earlier
release averaged 58.90. KCD2 reprojected 2,840 / 2,840 turn frames across
36 strides, 22.48 m in KCD2 and a peak rotation of 240.3°/s. Two missing
samples preceded the measured pans. The 19-transition upload replay
passed. Replay of the four saved views had a maximum centre error of
0.215 px, minimum interior accuracy above 99.98% and zero occlusion leaks.
All 10,406 direct depth transfers used the GPU. The camera request to aim
file interval stayed at 12 / 20 ms, a separate overlapping measurement.

The live check required GPU depth, continuous turns and input event
delivery. The input reader recorded 10,684 wakes and closed cleanly.
Old evidence passes compatibility mode and fails when the event is
required. Six native test suites and 366 input, 691 HUD, 4,080 gameplay
wire and 55 movement checks passed. The launcher passed preflight.
All 22 Play files and 21 source fixture files kept their original hashes.

Local evidence under `runtime/evidence`

- Scheduling, `gameplay-kcd-20261214-205857-c4c4aa5a3e3b4ea4a4bb9883e929bd39`
- Combined transfer, `gameplay-kcd-20261214-210526-16597b1f115242ee93a19cf3a27a5190`
- Camera notifications, `gameplay-kcd-20261214-211212-1256995cb9364919bf644fc2890072eb`
- Side panel culling with profiling, `gameplay-kcd-20261214-211810-d01f93bed26b416cb7196269df6265ba`

## Camera updates and frame metadata

The movement worker checks the collision generation, completeness, fixed
origin and packed boxes directly after validating a pose. A stable build
no longer goes back through the JSON writer every tick. The same request
cadence, expiry and ownership rules apply. Cancelling the worker now wakes
its short polling waits immediately. HTTP failure, fallback to the log
and shutdown still go through the existing receipt checks.

Each gameplay frame now carries its captured metadata through readback
and publication. The text for observers and the 16,384-character limit
are unchanged. The publisher makes a private copy when annotating a
saved screenshot. The camera used for the closing header keeps its
original timestamp.

**Isolated checks.** Repeating the collision comparison on a captured
60-block pose took about 4–6 µs after warmup, previously about 22 µs.
With 512 boxes the new path took 8–11 µs. A local Java loop using the
recorded hotbar fields and a camera built from the final aim sample
allocated 10,072 bytes per iteration versus 34,400. That loop includes
constructing the test frame. It excludes rendering, transport and game
logic. These figures cannot establish an FPS gain.

**GPU submission experiment.** With the worker changes, four standing
pans at the 60 FPS limit alternated ordinary submission, earlier world
submission twice, then ordinary submission. KCD2 averaged 99.87 and
100.58 FPS respectively. Capture to publication was 5 / 7 ms median /
p95 in all four pans. The difference in FPS was small compared with the
spread of individual five-second intervals. The extra flush was removed.
The final walk in the same session used ordinary submission and projected
all 2,864 frames with 97.97 KCD2 and 59.07 published Minecraft FPS.

**Final build.** Two fresh tools sessions used copies of the same
60-block courtyard and the same ordered frame limits. The earlier
session already had GPU depth transfer. The later one added the movement
and metadata changes. Each row covers seconds 3–18 of one pan.

| Route and limit | KCD2 FPS | MC rendered FPS | MC published FPS | Camera age, median / p95 |
| --- | ---: | ---: | ---: | ---: |
| Standing 60 | 100.57 | 58.99 | 58.99 | 13 / 19 ms |
| Standing 70 | 99.07 | 68.64 | 68.64 | 13 / 19 ms |
| Standing unlimited | 75.00 | 348.81 | 235.39 | 21 / 35 ms |
| Walking 60 | 99.21 | 58.90 | 58.90 | 13 / 19 ms |

Walking went from 98.53 to 99.21 KCD2 FPS and from 58.99 to 58.90
Minecraft FPS. The respective inactive pans reached 115.91 and 114.41
FPS. The added time per KCD2 frame fell from 1.522 to 1.339 ms. These
are observations from two sessions. Background workload can change.
Unlimited rendering increased render throughput while publishing 1.80
fewer images per second than before. The default remains 60.

The camera direction was 7 / 13 ms old at draw and 13 / 19 ms old at
publication during walking. The previous publication ages were 13 / 20 ms.
The movement worker's separate request-to-aim timing improved from
13 / 21 to 12 / 20 ms. These intervals overlap and exclude physical
input and display latency.

All 2,807 world frames reprojected through the walking turns. Three
misses were recorded before the first timed pan. The 36 strides covered
22.46 m in Minecraft and 22.57 m in KCD2, with peak rotation of 227°/s.
All 10,713 direct depth transfers ran on the GPU. Shader replay measured
at most 0.29 px centre error, 99.99% interior checker accuracy or better
and no occlusion leaks. The 19-transition upload replay also passed.
An earlier attempt completed the walk but reported an invalid Windows
GPU counter interval. It was excluded and the full sweep reran with
the same timer checks.

**Checks.** The live sweep required GPU depth for every direct read.
Offline tests passed 691 HUD, 3,998 wire and 55 movement checks plus
2,764,800 hardware depth comparisons, 100 worker checks, the local HTTP
fixture, six integrated block worker checks and 15 terrain checks.
The workload and rate tests rejected malformed data. Comparing the two
saved sweeps in either direction produced opposite deltas. Comparing a
run with itself or a different sequence failed as intended. All 22 Play
save files and 21 source fixture files retained their original hashes.

Local evidence under `runtime/evidence` includes the following runs.

- Early submission trial, `gameplay-kcd-20261214-184708-f28f523ec77c4930ae84144a305ee0e2`
- Incomplete GPU interval, excluded, `gameplay-kcd-20261214-185358-0df8971ca4d04facaf67e2c3b3f4cec0`
- Final comparison, `gameplay-kcd-20261214-185848-919471af3efb41d889782cc99efe9b4d`

## Background depth transfer

Play uses a compute shader to copy Minecraft's depth texture directly
into the depth plane of its mapped pixel buffer. It still
renders at 1280 × 720, defaults to 60 FPS and uses point sampling. No
installation or profile change is required. On the tested PC, this reduced
Minecraft CPU time and camera age. KCD2 gained less than two FPS in the
controlled standing comparison.

**Live comparison.** Seven phases used one KCD2 tools process, one
Minecraft client, a copied 60-block courtyard and a fixed 60 FPS limit.
Temporary profiling code recorded render-thread wall time around the
depth call and alternated how depth moved to the pixel buffer. The six
standing pans ran in the order A, B, C, C, B, A. Each measured seconds
3–18. The figures below average the two pans per method. The last two
columns show individual pan timings.

| Depth path and idle check | KCD2 FPS | MC rendered FPS | MC CPU cores | MC 3D engine | Depth call, median | Camera age, median / p95 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| A · Original, 1 ms | 99.43 | 58.90 | 0.844 | 2.20% | 4.245 and 4.346 ms | 16 / 23 and 17 / 23 ms |
| B · GPU, 1 ms | 100.76 | 59.05 | 0.600 | 2.72% | 0.031 and 0.031 ms | 13 / 20 and 13 / 19 ms |
| C · GPU, 2 ms | 98.86 | 58.99 | 0.578 | 2.75% | 0.031 and 0.031 ms | 13 / 20 and 13 / 21 ms |

Play uses B. The same process used roughly 29% less Minecraft CPU time
per rendered frame than A, with a small increase in 3D engine use.
The depth call returns while the GPU works. Its timing measures CPU
time inside the call, including waits. It excludes later GPU work. Capture-to-publication
fell from 8 / 11 ms to 5 / 7 ms. Camera age measures the direction
used at draw until that image is published. It excludes input before
the KCD2 sample, later reprojection and display. The final 36-stride
walk in this comparison used C. It reprojected 2,838 of 2,838 frames
through turns with 97.41 KCD2 and 58.99 Minecraft FPS.

**Empty areas.** A separate 32-second Play session with no owned blocks
used all 720 rows for the primary view and no side tiles. It published
1,910 raw frames directly from the mapped buffers and averaged 58.88
published FPS including startup. KCD2 recorded 2,655 full-height views
and two initial missing samples. Minecraft saved and exited normally.

**Production build.** The final run used B with all temporary profiling
and switches removed. It compared three standing pans with a walk in
the same process. All rates use the common 15-second pan interval,
except the upload counter which samples the middle 10 seconds.

| Route and limit | KCD2 FPS | MC rendered FPS | MC published FPS | HUD uploads/s | Camera age, median / p95 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Standing 60 | 99.74 | 59.01 | 59.01 | 58.00 | 13 / 20 ms |
| Standing 70 | 98.46 | 68.58 | 68.58 | 66.49 | 13 / 19 ms |
| Standing unlimited | 74.07 | 327.46 | 237.19 | 72.51 | 22 / 35 ms |
| Walking 60 | 98.53 | 58.99 | 58.99 | 57.89 | 13 / 20 ms |

The matching inactive pan reached 115.91 KCD2 FPS. The unlimited client
often ran out of available readback buffers. Rendering faster than KCD2
can display adds contention, so the launcher still defaults to 60.

All 10,709 paired reads used GPU depth. During the walk, all 2,829
world frames reprojected. The 36 strides covered 22.72 m in Minecraft
and 22.82 m in KCD2. Peak turn speed was 242°/s. Replaying the recorded
images through the shader gave 0.21 px worst centroid error, at least
99.99% checker accuracy with translation, and no occlusion leaks.
This measures shader alignment against the recorded camera, excluding
any error in mapping the actual scenery to that camera.

**Checks.** The OpenGL hardware test matched all 2,764,800 D24 depth
samples bit for bit against conventional reads on three successive
frames. It also checks both colour planes, binding restoration and
fallback. Older or incompatible drivers use the previous readback.
HUD, wire and movement tests passed, as did the native 19-transition
upload replay. The launcher preflight and installed bundle hashes
matched. All 22 Play save files and all 21 source fixture files were
unchanged. Two earlier interrupted input sessions were excluded.

Local evidence under `runtime/evidence` includes the following runs.

- Depth comparison, `gameplay-kcd-20261214-182207-d477bee9644b4588bceee29f950196b2`
- Empty world, `gameplay-kcd-20261214-182814-9a46fb2c1b424792b55abf8c2968defb`
- Production sweep and walk, `gameplay-kcd-20261214-183513-23c8989d6a644922b472097b340d0efa`

## Minecraft frame rate comparison

**Recommendation.** Keep the 60 FPS default. Double-clicking
`Play-MineCome.cmd` uses it. The launcher accepts `-MinecraftFps 70`,
`-MinecraftFps 90` or `-MinecraftFps 0` as one-session alternatives.
Zero selects Minecraft's unlimited mode with VSync off. Only the Minecraft
limit changes. The current HUD installation, host rendering, resolution,
point sampling, terrain and camera checks are unchanged.

**Measurement.** The test used disposable copies of the same 60-block
courtyard, a verified tools game, real background Minecraft rendering,
the active HUD and movement bridge. It counted Minecraft's hidden renders,
published frames, KCD2's uploads and KCD2 engine frames separately.
Each 15-second window begins after a three-second warmup. Upload rates
use complete native samples inside that window. Camera age follows the
direction selected at draw to the instant Minecraft publishes that image.
This is an internal measurement. It excludes earlier physical input and
later host composition, reprojection and display time.


| Session and route | MC limit | MC rendered | MC published | KCD2 uploads | KCD2 FPS | Camera age at publication, median / p95 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| A · Standing | Unlimited | 132.77 | 132.77 | 78.01 | 83.72 | 23 / 32 ms |
| B · Standing | 60 | 58.85 | 58.85 | 57.79 | 97.53 | 18 / 24 ms |
| B · Standing | 70 | 68.17 | 68.11 | 65.30 | 96.30 | 17 / 24 ms |
| B · Standing | 90 | 86.83 | 86.83 | 72.09 | 91.80 | 19 / 29 ms |
| C · Standing | 70 | 68.09 | 68.09 | 64.40 | 92.73 | 18 / 26 ms |
| C · Standing | 60 | 58.79 | 58.79 | 57.89 | 95.55 | 18 / 24 ms |
| C · Standing | Unlimited | 129.98 | 129.98 | 76.70 | 81.32 | 24 / 34 ms |
| A · Walking | 60 | 58.80 | 58.80 | 57.88 | 95.21 | 18 / 24 ms |
| C · Walking | 70 | 68.09 | 68.09 | 65.40 | 91.46 | 18 / 25 ms |
| B · Walking | Unlimited | 139.34 | 139.34 | 77.33 | 82.19 | 23 / 32 ms |

Rates are frames per second. KCD2 selects available Minecraft images for
upload and can reuse an image across presentations. On the walk, removing
the cap raised median direction age at draw from 8 to 10 ms and median
time from capture to publication from 8 to 12 ms. The repeat in session C
also showed older directions with unlimited rendering. Compare like
routes, as machine load can vary between sessions.

After Minecraft exited, a repeat on the same KCD2 engine counter reached
109.77, 109.73 and 108.00 FPS in sessions A, B and C. The extra KCD2
frame time with the bridge active was 1.39 ms at 60, 3.05 ms unlimited
and 1.67 ms at 70. Choosing 70 delivered more Minecraft frames at a
small cost on this PC. Uncapping more than doubled the cost per KCD2
frame relative to 60.

The uncapped walk used an average 1.84 CPU cores in the Minecraft
process, up from 0.93 at 60. The movement bridge stayed close to 0.69
cores in both. The Minecraft 3D engine counter rose from 2.20% to
4.58%. These process counters overlap and do not isolate a bottleneck.
Walking camera requests reached a view in 14 / 23 ms at 60 versus
15 / 26 ms unlimited (median / p95). Those times overlap the direction
age measurement and must not be added to it.

**Live checks.** Each walk used 36 strides. The three walking turn
windows reprojected every host frame considered (2,737, 2,471 and 2,624).
The initial reports recorded six, two and two skips as the view came
online. B also recorded 21 invalid views after the walk. No measured
pan or walk showed a skipped world frame. No pauses in movement, outside
input, pending slots or mapped-buffer fallbacks occurred.

**Image replay.** Four captures per walk passed the shader replay.
The largest centroid error including translated views was 0.276 px.
Checker accuracy was at least 99.99% and no occlusion leak was found.
The analytic check counted four disagreeing pixels in A and none in
B or C. The native upload replay passed all 19 transitions. The 22 Play
files and 21 original fixture save files matched their pre-test hashes.

**Frame delivery.** The renderer now polls a still-pending direct
readback before starting the following world draw. A completed image can
reach the writer earlier, including in unlimited mode where the normal
FPS limiter never runs. During the vanilla wait, a purely mapped queue
needs 3 ms of remaining time to fit a 1 ms poll. Pooled copies still
require 5 ms. Neither path adds a blocking GPU wait. Report generation
now follows producer shutdown and release of outstanding readbacks.
Across the three sessions, 3,111 pre-draw polls completed the latest
outstanding image before the next draw.

**Test reliability.** Only the copied courtyard can change the rate during
a run. It acknowledges changes with an atomic rename, checks the actual
window setting and VSync, and records the initial setting and each change.
The aim reader retries a briefly missing generation inside its original
35 ms bound. All identity, sequence and freshness checks still apply.
The launcher preflight passed for all four options via Windows PowerShell
and PowerShell 7. Java passed 686 HUD, 3,998 wire and 55 movement checks.
The movement host passed 99 checks including missing and delayed files.
The offline test in `Test-GameplayFpsSweep.ps1` checked a local midnight
crossing and rejected nine malformed reports.

The table excludes runs interrupted by file contention, focus loss or
outside input. An early uncapped walk recorded a pending slot because
the report preceded cleanup. It fails the strict verifier and is also
excluded from the final results.

Local evidence below `runtime/evidence`, in launch order

- `gameplay-kcd-20261214-175245-6a443b49941846008a4359aec011492e` (unlimited, walk 60)
- `gameplay-kcd-20261214-175711-304ca9c7e8da497caab201b67f8e5acd` (60, 70, 90, walk unlimited)
- `gameplay-kcd-20261214-180352-84c29d922cfc4c5ca727e9165fc91144` (70, 60, unlimited, walk 70)

Use [the courtyard procedure](GAMEPLAY_SESSION.md#camera-turn-check)
to replay the measurements. No install, save or game assets were added
to the repository.

## Background rendering and movement dispatch

**Play** uses the existing `runtime/hud-play-lists-20261214-b` installation.
Java and the host script load the changes on launch. The guest stays at
1280×720, VSync off and a 60 FPS limit. KCD2 presents independently.

**Implementation.** On compatible drivers, the writer reads finished raw
layers directly from Minecraft’s mapped pixel buffer. The completion fence
and a single reader per slot protect the image through publication. The
pooled path handles other frames. The renderer clears colour without
saving unused framebuffer state and avoids setting up depth draws for
terrain outside the view. The movement worker updates its counters and
log cursor directly. It keeps the identity checks, one outstanding camera
request, 20 ms minimum interval and original timestamps.

**Isolated checks.** With the actual GL 3.2 context and `ARB_buffer_storage`,
nine alternating pairs of 80 full frames each measured a median 1.054 ms
for the old transfer and 0.496 ms for direct publication. This measures the
copy after fence completion, excluding GPU rendering and mutex acquisition.
A seven-pair mock of camera dispatch and receipt processing fell from
1.054 to 0.445 ms per iteration with HTTP and the process gate stubbed.
These savings occur on different threads. They do not add up to a KCD2
frame-time gain.

**Live comparison.** Each courtyard trial walked 36 strides through a
60-block build and replayed the camera turns in the same KCD2 process
after Minecraft exited. The paired engine frame counters gave

| Trial | KCD2 walk FPS | Inactive FPS | Added ms/frame | Minecraft images/s |
| --- | ---: | ---: | ---: | ---: |
| Previous Play | 103.33 | 124.58 | 1.651 | 59.16 |
| Direct with standing comparisons | 94.33 | 101.50 | 0.749 | 58.77 |
| Direct ordinary Play | 94.39 | 110.61 | 1.554 | 58.63 |

The first run also measured 98.88 FPS standing before HUD activation
and 93.15 with composition. It published all 5,060 eligible frames
directly, avoiding 55.96 GB of heap copies. The game saved and shut
down normally. After correcting the verifier to count pooled and mapped
completions separately, the saved evidence passed and the inactive pan
ran separately in the same process. The two earlier background-window
attempts never activated input and are excluded.

Ordinary Play published 3,194 direct images, one fewer than it borrowed.
There was one busy mutex skip, one replaced queued frame and no stale
drops. Neither trial had a mapping fallback or a source pause. The guest
rate was within 1% of the prior normal run. The inactive baselines varied
too much to establish an overall FPS gain. The ordinary walk’s median /
p95 request-to-aim time was 13 / 22 ms, orientation age at draw 9 / 15 ms
and capture-to-upload time 17 / 24 ms. These stages overlap. They do
not measure physical input to display delay.

**Verification.** The two live windows projected 2,305 / 2,305 and
2,740 / 2,740 frames through turns. Each session missed two initial camera
samples before the sweep. Four images per session replayed through the
shader on WARP. The maximum centroid error including translation was
0.260 px, with no occlusion leaks and two analytic depth disagreements
in the second set. Recorded upload replay matched all 19 transitions.
The host suite passed 97 checks. Offline Java tests passed 686 HUD,
3,988 gameplay wire and 55 movement checks. Five malformed mapping reports
were rejected. Play preflight passed and all 22 Play save files and 21
source fixture files matched their original hashes.

Local evidence
- Standing comparisons and walk, `gameplay-kcd-20261214-171320-e98e754766894170bed5a15c760572c9`
- Ordinary walk, `gameplay-kcd-20261214-172001-dd74c1f5577744ed8c05399c6ca127a2`
- GL copy test, `runtime/evidence/20261214-prearm-readback/gpu-copy-results.txt`

## Movement delivery and command-list overhead

**Installed** in `runtime/hud-play-lists-20261214-b`. The renderer keeps
the most recently used command list next to its exclusive lock. It
rechecks scene dimensions when the viewport, target or depth binding
changes. Identical pipelines reuse the previous binding key while still
checking the descriptor version and draw epoch. Play retains the 60 FPS
guest target, full resolution, depth tests and point sampling.

**Where the time goes.** Two profiled sessions used the same 60-block
build and the KCD2 engine's 15-second frame counts. Both stationary
passes run Minecraft and the movement bridge. The second adds the HUD,
input and presentation feedback. Only the active walk changes position.
The final pass runs after Minecraft saves and exits.

| KCD2 FPS | Guest before HUD | HUD standing | HUD walking | Inactive |
| --- | ---: | ---: | ---: | ---: |
| Previous locks | 117.83 | 111.39 | 107.48 | 130.26 |
| Revised locks and cache | 116.96 | 111.66 | 108.77 | 130.57 |

The stationary HUD increment was 0.491 then 0.406 ms/frame. Minecraft
published 59.38–59.45 images/s in the four standing pans. Estimated
command-list draw wait plus hold time fell from 732 to 562 µs per
presentation and constant-buffer updates from 556 to 450 µs. These
totals span worker threads. The remaining gap starts before the HUD
attaches, so attributing all of it to GPU composition would be misleading.

**Movement.** The file writer wakes for each new pose, readiness and
close. It drains the last pending sample on shutdown. Play now watches
for camera file replacements. Missed notifications have a 16 ms fallback
and I/O retries retain the 5 ms interval. Freshness still comes from
the original timestamp and sequence. The terrain worker skips stationary
frontier searches and compares at most two approaching edges directly.
All 1,200 synthetic choices matched the old search, including no-ops.

In the standalone 20 Hz test, median / p95 pose visibility changed from
7.09 / 12.27 ms to 1.78 / 2.30 ms. For 64 camera replacements at 24 ms
intervals, median / p95 Java reader delivery changed from 3.81 / 5.90 ms
to 0.64 / 0.76 ms with 181 reads instead of 257. Both tests include
filesystem work. Neither measures physical input to display latency.

**Ordinary Play settings.** With profiling disabled, the writer change
alone measured 107.90 FPS walking, 130.42 FPS inactive and 59.22 guest
images/s. All 2,646 turn frames projected. Three stale camera frames
and two frames without a sample were recorded in the first reporting
interval, before the timed turns. An additional trial ended early with
four external input events and a walking control error. It is excluded.
The test now identifies which control check failed.

The final run with both delivery changes and the terrain search measured
**103.33 FPS walking, 124.58 inactive and 59.16 guest images/s**.
KCD2 retained 82.9% of its inactive rate, compared with 82.7% previously.
The additional time per frame was 1.651 ms versus 1.600 ms. There is
no demonstrated whole-game FPS improvement. During the final walk,
request to aim took 13 / 20 ms median / p95. Camera direction at
Minecraft draw was 8 / 15 ms old, and capture to native upload took
15 / 22 ms. These intervals overlap. The preceding run measured
12 / 19 ms, 7 / 14 ms and 15 / 21 ms respectively.

**Block stability.** The final walk covered 23.15 m in 36 strides with
38 fast-turn intervals and a peak of 256.6 degrees/s. All 2,959 turn
frames projected. Two startup frames lacked a camera sample. Across
the three completed runs with the revised renderer, all 8,250 frames
in the turn windows projected. The final replay used four captured
images in 24 views. Worst centre error was below 0.184 px, minimum
overlap was 99.64%, interior accuracy 99.98% and edge accuracy 96.66%.
Of 563,183 strict mask pixels, 542 correctly showed nearer blocks.
None leaked through nearer scenery. These replay checks cannot measure
physical display blur or live foliage.

**Checks.** All 52 native tests passed. The Java movement, terrain,
admission and wire suites passed 5,033 checks. Host terrain, paired
workload, missing layout and missing profile tests passed. Upload
replay reconstructed 19 transitions exactly. The installed add-on and
shader match the Play launcher profile. The 22 Play files and all
21 source fixture files retained their hashes. Both games are closed.

## Camera worker and graphics command costs

**Previous build** in `runtime/hud-play-depth-20261214-a`. Play now keeps the
first 16 binding-zero constant buffer slots in each graphics command
list. Other slots use the full 64-bit key. Changing the root signature,
overwriting a slot or destroying its resource still invalidates the old
binding. The frame reader can convert eight pixels together on Windows
x64 with AVX2. The ordinary implementation remains available and depth
is still copied bit for bit. Unchanged idle combat state is published
every 100 ms. Changed state and active events retain
the original poll cadence. The pose worker rechecks the complete bytes,
owner, acknowledgement, sequence and age before reusing a parsed packet.

**Standalone measurements.** Nine alternating pairs of 262,144 synthetic
graphics updates and lookups per sample measured 25.68 to 6.56 ns with
a reset every 16 updates, and 6.72 to 4.43 ns with a reset every 65,536.
For six rotating pairs of full-size frame buffers, the median frame
conversion fell from 905 to 699 µs. Both paths matched the reference
for every 8-bit colour and alpha combination. All 19 recorded image
transitions reconstructed exactly. With the same idle files across
1,000 paired reads, host processing averaged 0.961 versus 0.433 ms.

**Movement.** The worker now wakes 1 ms before the camera is due.
The 20 ms gate still starts at dispatch. A pose ready before the camera
is sent immediately. In the first comparison with this change, 1,075 of
1,078 poses were scheduled with a view. Three were sent just ahead of it.
The number of requests in excess of the view count fell from 190 to 31.
This includes split and unrelated commands. During the walk the median
request interval went from 23 to 24 ms, p95 from 39 to 29 ms.

**Additional changes in the installed build.** First-person movement now
omits the unused second snapshot and the construction of a view when
there is no pending request or camera override. Each tick still checks
all five player flags and verifies position writes. Camera overrides
and release keep their fresh readback. In a standalone Lua 5.2 simulation
with 20 Hz poses, the median time per 100 Hz tick across nine alternating
7,500-tick trials fell from 53.1 to 28.8 µs. Real engine calls cost extra.

On AVX2 machines, validating depth during the row copy saves a second
read of 3.52 MiB per Minecraft image. Negative zero is accepted and
copied unchanged. Three 288-sample comparisons using six rotating images
saved about 80 µs per frame over a separate SSE2 check. The median
producer lock interval increased by 10–13 µs. Separate AVX2 validation
saved 47–60 µs in the same test. The fallback still checks every value
after releasing the mutex.

**Live 60-block courtyard.** Each trial used a new KCD2 tools process
and an offline copy of the same Minecraft world. The engine timed the
same 15 seconds of the scripted camera path, first with 36 strides and
then after Minecraft had saved and exited. Only the active pass walked.

| Change | KCD2 active FPS | Inactive FPS | Extra ms/frame | Guest frames/s | Turn frames drawn |
| --- | ---: | ---: | ---: | ---: | ---: |
| Previous build with workload counters | 108.81 | 128.95 | 1.435 | 59.16 | 3,114 / 3,114 |
| Inline slots, colour conversion, idle state | 109.47 | 129.53 | 1.415 | 59.29 | 2,649 / 2,649 |
| Camera wake adjustment | 105.78 | 128.05 | 1.644 | 59.22 | 3,071 / 3,071 |
| Fused depth check and native first-person tick | 110.98 | 131.14 | 1.385 | 59.26 | 3,176 / 3,176 |

This build had the smallest measured gap in the table. The difference from
the earlier 1.435 ms/frame is only 0.050 ms, within the variation between
runs. A steady FPS gain has not been established.

Walking request to aim was 12 / 19 ms median / p95, with a 59 ms
maximum. Request to view was 13 / 20 ms. The camera direction used
by Minecraft was 7 / 14 ms old at draw time. The sweep observer saw
24 / 37 ms. Image capture to native upload took 15 / 21 ms. These
intervals overlap. They cannot measure physical mouse-to-screen latency.
The full session had one 125 ms request to aim outside the scored walk.

There were two initial frames without a camera sample. During the turns
there were no missed projections. Minecraft skipped one publication on
a busy mutex and replaced two queued images. No images expired. The
previous build also skipped one publication on a busy mutex.

**Process counters.** During the installed build's moving pan, Windows
reported 85.59% 3D engine activity for KCD2 and 2.32% for Minecraft.
With the bridge inactive KCD2 used 95.52%. Each game had one reported
3D engine. This gives about 7.70 ms and 0.21 ms of 3D work per host
frame versus 7.27 ms inactive. CPU time summed across KCD2 threads
went from 39.56 ms/frame inactive to 48.86 active. Minecraft occupied
0.97 cores and the bridge including the test harness occupied 0.63.
The measurements overlap and exclude other GPU queues.

**Read-only control.** The same process ran two more pans with about
40 additional read-only camera commands per second on one persistent
connection, then a final ordinary pan. In order, the measurements were
131.14, 130.94, 130.25 and 130.25 FPS. The middle passes completed 590
and 593 timed HTTP requests. The largest paired difference was 0.012 ms
per frame. This test isolates the additional connection and simple reads.
It excludes movement callbacks, XML, guest work and active drawing.

**Image checks.** The installed build covered 36 strides, 22.58 m in
Minecraft and 22.69 m in KCD2, reaching 225.9 degrees/s. Four captured
images were replayed in 24 views with synthetic occlusion. Worst centre
error was 0.228 px rounded up. Minimum silhouette overlap was 99.58%,
interior accuracy 99.98% and edge accuracy 96.81%. All 558,618 pixels
behind the near mask were hidden. The deeper mask had zero leaks,
outside changes or analytic disagreements. An earlier trial before
the wake adjustment had one analytic disagreement. These tests do not
measure display blur or every kind of live foliage.

**Verification.** The Release add-on and shader match the installed
launcher profile. All 52 CTest cases passed. The 97 movement checks, six combined worker checks,
424 Java protocol checks, idle snapshot, HTTP, owner and counter tests
passed. Missing layout and timing evidence still failed verification.
The 22 Play save files and 21 source files all retained their hashes.
The tools test has closed and Play is unarmed.

## Moving texture uploads off the render thread

Play now uses two persistently mapped video-memory buffers when the
D3D12 device supports GPU upload heaps. They require about 21.1 MiB for
the current 1280×720 three-plane image. The worker writes only validated
rows. The renderer checks both sequence and resident base before using
a buffer and returns it only after the copy fence completes. Device loss
stops new offers. The regular upload ring remains available for missed
deltas, busy buffers and other hardware. Replay reconstructed all bytes
across 15 recorded image transitions and 87 copy commands.

**Why use a worker?** In a standalone hardware test, a full frame took
412 µs median to write to a regular upload buffer and 977 µs to a local
one. Streaming stores took 430 and 977 µs respectively. Writing the
local buffer directly on the render thread would be expensive.

**Live timing.** Two diagnostic trials sampled every fifth copy and
composition. These are mean microseconds over 15 seconds during the
moving pan. GPU times are measured asynchronously, with zero unreadable
timestamp pairs in either interval. The effects timings include the
enabled ReShade techniques. CPU and GPU work overlap.

| Stage | Ordinary upload | Local worker upload |
| --- | ---: | ---: |
| CPU staging on the render thread | 247.47 | 22.95 |
| CPU recording copies | 17.98 | 18.10 |
| CPU signalling the fence | 71.43 | 72.90 |
| CPU view setup | 97.53 | 93.51 |
| GPU copies | 431.47 | 58.00 |
| GPU effects on rotation | 88.74 | 69.44 |
| GPU effects on translation | 287.01 | 275.45 |

The local buffer trial used 2,410 worker copies and 148 render-thread
copies. The next build also checks for completed copies when KCD2
redisplays the same image. It used 2,443 worker copies and 132
render-thread copies. Neither run dropped an upload.

**Camera and tracking.** The draw tracker now keeps two exact pipeline
records per hash bucket. On the two profiled runs the second entry
matched 550 and 412 times per frame, and 15.5 and 18.4 draws per frame
still acquired the main lock. Previous runs had 48–83 such draws.
The pose worker checks duplicate fields and exact field sets together.
With 128 boxes, median / p95 pose preparation went from 1.610 / 2.378
to 1.086 / 1.628 ms in 1,500 alternating samples per version.
The same process handle now covers the executable path, creation
time and listener check on every command. Most listener tables fit
the first read. In 2,000 paired checks on a local test listener, gate
time fell from 244 / 293 to 120 / 158 µs. The 20 ms minimum interval
and original freshness limits still apply.

**Whole-game comparisons.** Fresh KCD2 tools launches and disposable
Minecraft copies used 60 blocks and 36 strides. The engine measured
the same recorded route after Minecraft saved and exited. Only the live
phase walked the player. The FPS gap varies between runs.

| Trial | Active FPS | Inactive FPS | Extra ms/frame | Guest frames/s | Turn frames drawn |
| --- | ---: | ---: | ---: | ---: | ---: |
| Previous build | 107.96 | 129.72 | 1.554 | 59.28 | 2,622 / 2,622 |
| Ordinary uploads, profiling | 106.14 | 125.39 | 1.446 | 59.20 | 2,571 / 2,571 |
| Local uploads, profiling | 104.83 | 129.24 | 1.802 | 59.14 | 2,581 / 2,581 |
| Early buffer return, profiling off | 108.64 | 129.63 | 1.490 | 59.25 | 2,633 / 2,633 |
| Earlier readback check, profiling off | 107.76 | 128.11 | 1.474 | 59.31 | 2,620 / 2,620 |

An initial attempt stopped after a stale render and a tools request
timeout before the pan. Minecraft saved and exited. In the profiled
local upload run an inactive marker interval was 5.238 seconds, outside
the allowed 5 ± 0.2 seconds. Only that inactive comparison was repeated
in the same process. All complete runs passed continuous turn checks.

With early buffer return, the median / p95 walking request interval
was 23 / 30 ms, request to aim 12 / 19 ms and observed sample age
25 / 36 ms. Across 24 replay views, maximum centre error was 0.211 px,
minimum silhouette overlap 99.60% and minimum edge accuracy 96.70%.
The deeper synthetic mask had zero leaks or crossing disagreements.

**Installed session.** The hidden Minecraft window now starts polling a
pending image when at least 5 ms remain in the original 60 FPS wait.
It can make up to three checks during that wait. The last two runs had
154 of 3,333 and 94 of 3,347 readbacks complete later. Only two frames
needed and completed on the third check. The first check also started
earlier and the scene varied. Capture to native upload stayed at 16 / 22 ms
compared with 14 / 21 ms before this iteration. Two pending publications
were replaced, none expired, and 2,467 of 2,568 transfers used local memory.

In the final walk the request gap was again 23 / 30 ms median / p95,
compared with 25 / 36 ms before this iteration. Request to aim stayed
at 12 / 20 ms with a 55 ms maximum during the walk. The highest value
across the entire session was 162 ms. The observer saw 25 / 40 ms sample
age and Minecraft drew with 8 / 15 ms direction age. The full-session
periodic rate was 100.49 submissions/s. The paired measurements still
show about 1.5 ms/frame of cost with Minecraft active. The copy savings
are clear, but whole-game FPS and physical input response remain open.

The 36 strides covered 23.17 m with 35 fast-turn intervals and a peak
of 245.6 degrees/s. All measured turn frames drew. Two earlier startup
frames lacked a camera sample. Across the final 24 replay views, worst
centre error was 0.291 px rounded up, minimum silhouette overlap 99.58%,
minimum interior accuracy 99.98% and minimum edge accuracy 96.81%.
The near mask hid all 555,466 test pixels. The deeper mask had zero leaks,
outside changes or disagreements with the reference geometry. Replays
cannot measure physical mouse latency, monitor blur or live foliage.

The Release add-on and shader match the pinned launcher profile for
`runtime/hud-play-local-20261214-b`. Eleven native tests, 4,493 Minecraft
checks, 97 movement and six combined worker checks and the loopback owner
test passed. The original 22 Play save files and 21 source fixture files
kept their SHA-256 hashes. The diagnostic logs and test worlds stay local.

## Walking performance and camera stalls

**Built and installed.** Play uses one geometry pass to find the front
pixel when moving. Depth keeps full precision. A separate tag identifies
the correct panel and source texel for a point read in the final overlay.
In a near tie within four parts per million the larger tag wins colour.
Rotation at the same eye still uses the direct path. Minecraft skips
invisible back faces of terrain slabs when the near plane cannot cut them.
This changed 4,122 quads to 1,978 in the standalone terrain fixture.
All 2,061 tested rays retained the same depth.

**Camera timing.** The first trial lost one of 2,700 turn frames with a
sample age rejection. A follow-up clock check reproduced a possible cause.
A coarse FILETIME read trailed a freshly captured C++ timestamp by up to
2 ms. The age check now uses the capture clock. There were zero inversions
in 100,000 consecutive comparisons. The log did not record the sign of
that first rejection. The 250 ms limit and original timestamps remain.

Every quarter second, listing nine empty folders in the camera worker
took 13.38 / 19.46 ms median / p95 in a standalone test. Using .NET file
enumeration and skipping the empty sorting pipeline took 1.01 / 2.33 ms
in a second test. All recent directories still get checked for late files
and content changes. The worker also reuses encoded commands and records
timing over the full walk without adding file writes to the loop.

**Live tests.** Fresh KCD2 tools processes and disposable Minecraft worlds,
60 blocks and 36 strides. FPS in the first two columns comes from periodic
submissions. The last three columns show walking median / p95 in ms.
The first trial is excluded from continuous coverage results.

| Change | KCD2 FPS | Pan FPS | Guest images/s | Request gap | Request to aim | Published view gap |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Previous build | 102.83 | 109.13 | 59.44 | — | — | — |
| First one-pass trial | 103.75 | 111.56 | 59.28 | 24 / 42 | 12 / 18 | 25 / 46 |
| Corrected clock and shader | 102.17 | 109.00 | 59.26 | 25 / 44 | 12 / 20 | 26 / 47 |
| Faster directory checks | 102.86 | 109.13 | 59.32 | 24 / 33 | 11 / 19 | 25 / 37 |
| Descriptor and upload changes | 102.13 | 108.52 | 59.27 | 25 / 31 | 12 / 19 | 26 / 36 |
| Installed build, profiling off | 101.13 | 108.08 | 59.28 | 25 / 36 | 12 / 20 | 26 / 38 |

The 95th percentile age at the turn observer fell from 50 ms to 39 and
38 ms after changing directory reads. Direction age at Minecraft draw
remained 7–8 / 14 ms. The corrected shader, directory and descriptor
runs respectively drew all 2,646, 2,661 and 2,649 frames in the measured
windows. Two startup frames per run lacked a camera sample.

**Isolated costs.** With the same recorded Minecraft images, a hardware
D3D11 comparison at 2560×1440 alternated 21 pairs after four warmups.
On the clock-corrected run's three moving views the previous shader took
0.450, 0.385 and 0.399 ms median. The installed shader took 0.319, 0.263
and 0.276 ms. The pre-walk image is also translated in this benchmark.
It measured 0.224 versus 0.221 ms, with an earlier recording measuring
0.225 versus 0.246 ms. The four corrected images had one colour difference
in 14,745,600 pixels and identical coverage. Software replay of the
descriptor run had eight colour differences in 22,118,400 pixels and no
lost or gained coverage. A trial that moved address calculation to the
vertex stage changed edge coverage at 1440p and was discarded.

The native tracker counts read-only draws under the existing command
locks and skips descriptor copies when both exact hash buckets are empty.
Occupied buckets always use the original exact lookup. Median cost per
copy fell from 10.10 / 12.76 / 19.19 / 36.11 ns to 2.37 / 6.81 / 15.05 /
31.71 ns in the Release fixture at 0, 1, 4 and 16 tracked slots per 16.
The masks add 10 KiB per registry. Sampled descriptor lock hold time
fell from 381 to 229 microseconds per frame across the last two profiled
runs. Several threads contribute to this estimate.

On 19 transitions between recorded MCV2 images, smaller aligned upload
rectangles and bounded merges reduced traffic from 118,943,744 bytes
in 114 copies to 117,067,776 bytes in 104. Every reconstructed byte
matched. A tighter merge threshold took 148 copies for 115,963,904 bytes
and was discarded. These are separated views. Per-session traffic
depends on how much of the image changes.

**Paired run without CPU profiling.** With the installed build KCD2's
own engine counter measured 107.96 FPS with Play and 129.72 FPS after
the guest saved and exited. The three segments were 107.61, 109.39
and 106.89 versus 130.91, 128.30 and 129.93. This is 1.554 ms/frame
additional time over the scored 15 seconds. The add-on stayed loaded.
The player was walking only in the active half. Both halves moved the
camera over the recorded route. The single-pass shader made measured
GPU work cheaper, but there is no dependable whole-game FPS gain over
the previous build. This comparison does not isolate individual costs
or establish a performance ceiling.

The walk covered 22.26 m over 36 strides, with 33 separate moving
intervals exceeding 150 degrees/s and a peak of 249.9 degrees/s.
All 2,622 measured turn frames drew. Two earlier startup frames had
no native sample. Of 3,334 guest publications, four pending images were
replaced and none expired. Aim delivery was 12 / 20 ms during the walk
with a 55 ms maximum. The longest gap between requests was 79 ms.
The turn observer saw sample age of 26 / 43 ms. Orientation age at draw
was 7 / 14 ms. Capture to native upload took 14 / 21 ms. The stages
overlap and none measures physical mouse to display delay.

Software replay across 24 views showed at least 99.52% silhouette
overlap, at most 0.358 px centre error, at least 99.98% interior accuracy
and 96.84% edge accuracy. All 565,996 pixels behind the near test mask
were hidden. There were no leaks or changes in the gaps. Five crossing
pixels on the deeper mask differed from ideal ray-box geometry.
The masks are synthetic. Live foliage motion, physical input and monitor
blur remain unverified. ReShade still logs X4000 warnings on successful
compiles.

An exact comparison on this run's four captures matched the previous
shader's depth bit for bit on 14,745,600 hardware pixels at 2560×1440
and 11,059,200 translated software pixels at 1280×720, including the
five disputed crossings. Coverage matched. Two colour pixels differed
in the hardware comparison and nine across the six software views per
capture. On the three hardware pan views, median GPU time fell from
0.452 / 0.392 / 0.297 ms to 0.325 / 0.268 / 0.211 ms. The rear-panel
pre-walk view took 0.246 ms versus 0.225 ms previously.

**Validation.** Six focused Release CTests passed. Offline Minecraft
assembly and 5,469 Java checks passed. The PowerShell suites passed 92
movement and timing checks, 138 incoming reader checks, 6 combined worker
checks, 12 terrain, 9 blocks and 13 respawn checks plus the host protocol
suite. The paired camera test now records KCD2 engine IDs at the same
four points during both pans. It validates the active IDs against the
live log and only runs the inactive path after normal save, cleanup and
strict coverage verification. Older captures retain their original
submission metric. See [camera checks](GAMEPLAY_SESSION.md#camera-turn-check)
for the replay commands.

**Discarded D3D12 experiment.** ReShade selective-r5 flushes the
immediate command list before a fence signal. An experimental build
moved the signal to `reshade_present` after effects. The relevant
sources are `runtime.cpp:936`, `d3d12_impl_command_queue.cpp:130–134`,
`dxgi_swapchain.cpp:1008–1009` and
`d3d12_impl_command_list_immediate.cpp:119–125`. It issued 2,526 signals
for 2,526 staged images with no drops. All 2,630 turn frames drew.
The same paired engine test measured 107.99 FPS active and 129.84 FPS
inactive, a difference of 1.558 ms/frame. Capture to upload measured
16 / 22 ms versus 14 / 21 ms previously. The changed images required
more bytes in this trial, so the cause of that variation is uncertain.
The change failed to show a useful improvement. The original fence
ordering and tested add-on were restored and their hashes checked.

Play uses `runtime/hud-play-rank-20261214-e`. The test copies and saved
recordings stay local. The add-on and shader match the pinned profile.
All 22 original Play save files and all 21 original walking source files
retained their SHA-256 values.

## Camera delivery and steep walls

**Built and installed.** Play now keeps one HTTP connection to the checked
local tools process. A second connection for the same command is rejected
before .NET can silently repeat a state change. Only a byte-identical copy
of the last validated, sent movement pose skips parsing. The original
camera timestamps, fallback and 250 ms freshness limit remain in effect.

The producer wakes the compositor after releasing the frame lock. It
checks pending GPU reads earlier during the existing 60 FPS wait and
wakes the orientation reader when a frame is due. For opted-in 1280×720
surround images it sends the three original planes. The native snapshot
reverses the rows and clamps RGB to alpha in the copy. This saves a
separate Java conversion and preserves exact float depth. The polling
fallback and earlier encodings still work.

**Live comparisons.** Same 60-block courtyard, fresh tools process and
disposable save per run. Camera and upload times are median / p95 in ms.
Camera is the last 64 requests to published aim. Upload measures Minecraft
capture to native upload. Neither measures physical mouse to display time.

| Change | KCD2 FPS | Pan FPS | Guest images/s | Camera | Upload |
| --- | ---: | ---: | ---: | ---: | ---: |
| Starting build | 101.31 | 107.48 | 59.40 | 15 / 22 | 18 / 24 |
| Connection reuse plus experimental draw change | 98.98 | 105.79 | 59.44 | 12 / 20 | 19 / 26 |
| Frame signal and earlier polls, draw change removed | 98.48 | 105.51 | 59.31 | 13 / 20 | 18 / 25 |
| Wake backoff, cheaper process check and repeat pose handling | 99.93 | 105.86 | 59.44 | 12 / 20 | 16 / 22 |
| Fused native copy | 101.60 | 108.73 | 59.45 | 11 / 20 | 15 / 22 |
| Steep walls and corrected startup order | 101.30 | 108.01 | 59.41 | 12 / 18 | 15 / 22 |
| With inline bindings and command list reuse | 102.83 | 109.13 | 59.44 | 11 / 21 | 15 / 21 |

The corrected startup run used one connection for 1,991 camera requests.
HTTP took 8.98 / 15.61 ms and draw orientation age was 7 / 14 ms.
There were 3,236 direct raw frames, 3 mailbox replacements, no expired
publications and no dropped native uploads. The turn window covered
2,628 of 2,628 frames. Two startup frames lacked native camera samples.
The 36 strides totalled 22.59 m, with 34 fast moving windows and a peak
estimated turn rate of 223 degrees/s. The worst of 24 replay views
measured 0.319 px silhouette centre error. Minimum overlap was 99.61%.
All 560,812 strictly masked wall pixels were hidden.

**Remaining cost.** With Play inactive in that same process the recorded
camera path reached 125.81 FPS, a gap of about 1.31 ms per frame.
This compares KCD2 engine frames with active compositor submissions.
It includes the extra guest and camera work. Three other inactive
runs ranged from 126.77 to 130.55 FPS. Windows 3D engine counters
during movement averaged 85.94% for KCD2 and 2.43% for Minecraft.
KCD2 averaged 92.93% during the inactive pan. These samples do not
attribute the difference to any single subsystem.

**Binding cost.** Command list lookups now reuse the exact last entry
under its existing lock. Reset and destruction invalidate it. Low root
parameters use inline storage with the original map for other indices.
The Release `minecome_host_depth_tests.exe --root-timing` benchmark
compares 262,144 updates and lookups per sample. Median time fell from
21.59 to 4.48 ns with frequent resets and from 4.44 to 3.99 ns with
long-lived bindings. These are synthetic timings. In Play, sampled draw
lock hold time fell from about 131 to 121 microseconds per frame, while
the estimated aggregate wait across threads rose from 228 to 254
microseconds. These overlapping samples cannot be added to frame time.
The small FPS difference is within observed run-to-run variation.

**Installed run.** One connection handled 1,996 camera requests. HTTP
took 9.47 / 17.31 ms. The direction used at draw was 7 / 14 ms old.
Minecraft published 3,333 frames, including 3,238 raw frames. Two
pending images were replaced by newer ones. No stale publications or
missing pipeline layouts were recorded. Two startup frames lacked a
camera sample. All 2,662 turn frames drew with no fallback.

This run walked 23.29 m cumulatively over 36 strides. It included
31 distinct moving windows at or above 150 degrees/s, peaking at
237.6 degrees/s. Across four recorded Minecraft images, three camera
angles each and two eye positions, worst silhouette centre error was
0.223 pixels. Minimum silhouette overlap was 99.58%, checker interior
accuracy 99.98% and checker edge accuracy 96.82%. All 12 applicable
reduced draws matched full draws. All 555,772 near-mask samples were
hidden. The deeper mask also had zero leaks, changes outside the mask
or disagreements with ray-box geometry on this set.

The same inactive pan reached 127.38 FPS, again a difference of about
1.31 ms/frame. The paired comparisons therefore show no detectable
reduction in total frame overhead from the last lookup change. The
faster binding operations and lower median camera age justify keeping
the tested build. The 95th percentile camera response is still variable.

**Startup.** One additional run failed. All 4,933 frames lacked native
camera evidence, with 16,800,239 missing layout lookups. The startup
worker was completing the identity checks after device creation. The
ReShade layout event is emitted only at creation. Play now completes
the same executable, proxy and shader compiler checks in AddonInit
before registering callbacks. The next two launches completed them
233 ms before the first command queue. This closes the ordering race.
The failed log cannot distinguish all possible causes of missing handles.
The evidence checker now identifies that log explicitly.

**Geometry.** Only a consistent inverse-depth gradient over three
diagonal samples in one panel permits a corner correction up to 4%
and 9 cm. Otherwise the 1% and 3 cm limits still apply. Replaying the
same steep view from the fused-copy run improved silhouette centre error
from 0.651 to 0.081 pixels with a simulated 10 cm step. Another view
went from 0.425 to 0.511 pixels. A separate 8 cm depth step left the
expected two-pixel gap. No colours are blended.

The GPU replay also inserts moving synthetic stems and leaves. At 35 cm
every covered wall pixel must vanish. At 1.5 m the wall sometimes passes
in front. The two previous capture sets showed zero leaked or changed
pixels against the GPU depth winner. In one view two threshold pixels
differed from the independent ray-box calculation. These are synthetic
occluders. Physical display blur and real foliage remain unmeasured.
ReShade still warns about possible uninitialised variables in
McWarpPixel and McRotation (X4000). Both GPU test paths passed.

**Standalone.** Release build and six native test groups, Java assembly
and 3,403 Java checks, 78 host checks and six worker checks passed. Tests
exercise all 65,536 alpha/channel pairs, live local shared memory with
encoding transitions, socket reuse, redirects and dropped responses.
A warm alternating probe with 120 requests per mode measured 7.08 / 11.23 ms
with fresh connections and 5.27 / 10.15 ms with reuse. The earlier wall
and three-pillar GPU replays passed.

## Walking past textured walls

**Built and installed.** The Play renderer now trims unchanged columns
from GPU uploads as well as skipping unchanged rows. It compares all
three layers, including depth and clears. If publication order changes
or an update cannot fit the command budget, it retains the full transfer
path. For larger scenes, two shorter geometry draws cover up to 360 or
504 occupied rows. They operate on the exact uploaded image and preserve
raster order. The full draw remains available.

**Camera and movement.** The guest reuses a confirmed block map only
while its ownership revision and every client block state still match.
Lighting and queued chunk work finish before it reads the latest drawing
axes. The sampled eye, click ray and freshness limits stay unchanged.
The host checks the packed camera boxes without per-coordinate strings.
Replaying one 60-block pose 400 times after warmup reduced median read
and validation time from 3.40 ms to 1.45 ms.

**Live Play.** Each run started with a fresh copy of the same grounded
save in a new KCD2 tools process. Two walls of 60 blocks total used
brick and black and white concrete. During a 21-second camera sweep,
the guest applied ordinary movement presses and releases. The KCD2
camera followed the confirmed player position at a 1.62 m eye height.
The player stayed within 1.8 m of the starting point. Travel below is
cumulative horizontal distance. These are individual scripted runs,
with 45 seconds of periodic counters and a 15-second interior pan.
Camera delivery is median / p95 of the final 64 requests to published aim.

| Build | KCD2 FPS | Pan FPS | Minecraft images/s | Camera ms | Walked | Turn frames drawn |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Prior renderer | 97.51 | 103.85 | 59.36 | 17 / 23 | 22.68 m | 2,501 / 2,501 |
| Shorter draws and uploads | 100.18 | 105.28 | 59.39 | 14 / 21 | 22.23 m | 2,586 / 2,586 |
| With shared corner correction | 101.31 | 107.48 | 59.40 | 15 / 22 | 23.25 m | 2,627 / 2,627 |

The final run had 36 strides and 277 samples with simultaneous motion
and rotation. There were 34 distinct moving intervals at 150 degrees/s
or faster. The estimated lower bound on angular speed over moving
100–150 ms windows reached 191 degrees/s at p95 and peaked at
252 degrees/s, using timestamps from the poses. Two startup
frames were skipped outside the turn window. The compositor used the
360-row draw 467 times and the 504-row draw 1,343 times during turns.
Total bytes copied to GPU staging fell from 12.25 GB to 10.23 GB.
Capture to upload fell from 19 / 26 to 18 / 24 ms and the age of the
orientation at draw fell from 9 / 16 to 8 / 15 ms. These intervals
overlap. None measures physical input to display latency.

One launch never acquired foreground input and produced no compositor
frames. It is excluded. The driver now requires both sides of the input
lease for the exact run before starting the walk. ReShade compiled the
installed shader with X4000 warnings about possible uninitialised output
in McWarpPixel and McRotation. The GPU checks below passed.

**Image quality.** A sideways step can open cracks between adjacent
samples on a sloped surface. The shader now estimates each shared corner
from inverse depth at diagonally adjacent sample centres. It never mixes
colour samples. It skips panel boundaries and large depth changes and
limits the correction to 3 cm and about 1% along the source axis.
An isolated test of the old shader on 100,800 single-pixel stripe samples
showed 1,820 gaps and 140 colour mismatches. The repaired shader had no
gaps, mismatches or blended samples on the same test.

**Captured frame replay.** On the same four captures from the prior
renderer, the worst silhouette centre error with a 10 cm simulated eye
shift fell from 2.78 to 0.31 pixels. Minimum silhouette overlap rose
from 98.19% to 99.61% and interior checker accuracy from 98.37% to
99.88%. The shorter draws matched full geometry exactly in all 15
applicable comparisons.

On the final live run's four captures, the D3D11 replay checked three
directions and two eye positions each. Worst centre error was 0.17 px
or less at the captured eye and 0.27 px or less with the extra shift.
Minimum silhouette overlap was 99.52%. Interior checker classification
was 100% at the captured eye and at least 99.93% after translation.
The least accurate translated edge region scored 96.65%. All 12
applicable shorter draws matched full geometry. The earlier wall and
three-pillar captures also passed with the final shader. These tests
use a clear background. They do not score occlusion by native foliage,
subjective motion blur or a physical mouse sweep.

**Other checks.** Six native test targets passed. With 320 occupied
rows, GPU time on a synthetic D3D11 frame fell from 0.41 to 0.22 ms.
With 460 rows it fell from 0.42 to 0.30 ms. The stream tests include
random rectangle reconstruction, clears and skipped updates. Java
assembly and 3,372 checks passed. There were 73 host movement and six
combined worker checks. The separate Minecraft world-block test placed
real models, checked outline pixels and reopened the saved world.
The standalone tests do not establish KCD2 frame rates.

## Fast turns and walking cadence

**Implemented, built and installed.** KCD2 now tracks individual descriptor
copies in bounded indexed storage. It resolves public ReShade handles in
small batches before locking. All metadata lookups, writes and invalidations
still happen under the lock. On this machine the sampled time holding the
lock for descriptor copies fell from 337 to 197 microseconds per frame in
the first comparison. The measurements exclude handle resolution outside
the lock. They do not isolate total frame cost.

Minecraft keeps the detail allocation stable when two projected tiles
differ by less than 2%. Plain cubes use their own height. Fences, walls
and unknown states keep the taller allowance. The six-block wall gained
24.8% in minimum vertical sampling density for the test viewpoint.
All 918 tested points stayed covered through 17 nearby yaw angles.

The host reserves private files while it waits for a direct camera sample.
When KCD2 writes the XML first, the worker parses and encodes it while
HTTP finishes. The worker writes only after validating the response,
draining the log for rejections and matching the original request. Shorter error
handlers let more pose and camera commands share the same dispatch.
Walking uses a 65–100 ms smoothing window based on how often Minecraft
sends positions. It accounts for up to 16 ms already elapsed when a
position arrives. Repeat messages let the current step finish. Glide,
lifecycle and perspective transitions keep their separate checks.

**Live KCD2 and Minecraft.** Fresh processes with the same six blocks.
The three-pillar runs used the same scripted sweep on separate saves.
Each run has 45 seconds of frame counters and a 15-second interior pan.
Aim and walking are median / p95 from the last 64 bridge requests.

| Run | KCD2 FPS | Pan FPS | Minecraft images/s | Aim (ms) | Walking direction (ms) | Turn coverage |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Prior build | 91.92 | 98.25 | 59.32 | 17 / 23 | 19 / 25 | 2,387/2,387 |
| Renderer and staging | 92.54 | 99.31 | 59.28 | 17 / 24 | 18 / 24 | 2,375/2,375 |
| Separated pillars | 94.54 | 100.75 | 59.37 | 17 / 21 | 18 / 22 | 2,463/2,463 |
| Shorter commands | 94.19 | 100.15 | 59.34 | 19 / 27 | 20 / 28 | 2,443/2,443 |
| Early preparation | 95.62 | 102.22 | 59.37 | 15 / 23 | 17 / 24 | 2,491/2,491 |
| Early preparation, pillar captures | 94.17 | 99.48 | 59.36 | 15 / 21 | 16 / 22 | 2,431/2,431 |

The last wall run prepared 1,819 of 1,843 direct replies early. Available
aim age at each sweep poll fell from 30 / 54 to 28 / 51 ms. Request
spacing fell from 29 / 50 to 27 / 44 ms. The direction used at draw was
9 / 16 ms old. Capture to upload was 19 / 26 ms. Eight frames were missed
outside the turn window at startup. Save, shutdown and reopening the same
six blocks passed. These individual runs vary with the scene and do not
establish physical mouse-to-display latency.

**Shader replay of Minecraft captures.** On a clear background, the
compiled shader reproduced the last wall through a 150.13° change with
99.85% intersection over union against independent ray-box intersections.
The first three-pillar replay gave at least 98.33% overlap and at most
0.43 pixels of centre error across three different target directions.

The final pillar run sampled four different Minecraft images, one before
turning and three during the sweep. Across the nine mid-turn projections
the worst centre error was 0.195 px and minimum overlap was 98.93%.
Including the pre-turn image, the worst centre error was 0.522 px and
minimum overlap was 98.78%. All 921,361 visible pixels passed the magenta
colour check. This measures projection against known coordinates, with
no scenery in the replay. It cannot establish subjective image sharpness
or exclude effects from the display, foliage or host post-processing.

**Walking.** A separate live HUD session completed six strides in each
third-person view with inventory suppression, re-entry and camera
restoration. The final applied sequence matched the last requested pose
(590). During walking 989 of 990 frames were covered. A change between
third-person views exceeded the four-metre translation limit for one frame.
In a standalone 4 m/s replay at 20 Hz source and 100 Hz host,
12 ms of alternating arrival jitter previously left 24 of 115 frames
stationary. With the new follow timing there were zero stationary frames.
This is a controlled movement comparison.

**Standalone checks.** Six native tests passed, including 8,000 descriptor
operations against a reference model. A synthetic five-build shader test
covered 16 views, including 180° cuts, with no holes in 10,892 seam pixels,
no blended pixels and at least 99.82% stripe agreement. Java assembly and
2,905 wire, HUD stream and input checks passed. The worker tests include
failed HTTP after early preparation, log fallback and concurrent file
replacement. The separate HTTP tests covered response status, size and
deadline. No original Play save was used for the sweeps.

## Camera delivery and Play performance

**Built and installed.** The native add-on reads aligned, verified D3D12
upload ranges with SSE4.1 where available. It still compares two complete
reads and falls back to normal copies for other CPUs and addresses. Play
in Minecraft skips offscreen geometry and stages world colour, depth and
the foreground with a single fence. At 1280×720 that avoids an intermediate
7.37 MB copy per frame. Resolution and the 60 FPS guest cap are unchanged.

KCD2 sends the original, confirmed camera sample through a session-specific
XML file. This removes the wait for the game log to flush. The log remains
available on unsupported paths and after a failed write. The host publishes
aim and walking direction from the same sample before processing the next
pose. The sweep now allows Windows to replace the aim file while it reads
one complete version. An earlier run stopped recording during the file
conflict and is excluded from the comparison.

**Live, offline Play.** Same PC, same copied six-block save, new KCD2 tools
process each time. Each session ran for 54 seconds. The native counters span
45 seconds including 15 seconds of panning. Timing pairs show the median
and 95th percentile of the last 64 camera requests.

| 14 December build | KCD2 FPS | Pan FPS | Minecraft images/s | Uploads/s | Request to aim | Request to walking direction | Interval between requests |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Same-day reference | 89.50 | 94.07 | 59.28 | 56.99 | 54 / 66 ms | 58 / 69 ms | 57 / 67 ms |
| Direct replies | 98.71 | 104.31 | 59.38 | 57.80 | 15 / 23 ms | 16 / 24 ms | 36 / 58 ms |
| Batched camera and pose | 94.28 | 100.77 | 59.38 | 57.49 | 18 / 23 ms | 19 / 25 ms | 29 / 49 ms |
| Batched with startup fix | 91.92 | 98.25 | 59.32 | 58.18 | 17 / 23 ms | 19 / 25 ms | 29 / 50 ms |

The two batched runs made 1,760 and 1,708 host requests versus 2,560 in
the reference and 2,623 with standalone prefetch. Both kept the available
direction fresher between requests. At every sweep poll, including repeated
reads, the age distribution fell from 80 / 108 ms in the reference to
34 / 59 ms with direct replies and 30 / 55 then 30 / 54 ms with batching.
We kept batching for that consistency and lower request count. The standalone
run had the highest KCD2 rate. These are individual measurements in a
variable scene. No general FPS gain is guaranteed.

The initial direct run covered 2,558/2,558 turn frames. The batched runs
covered 2,449/2,449 and 2,387/2,387, including the sharp turns and reset.
The last run missed five frames at startup. It paired 3,235 world captures
with no abandoned or busy slots. At the Minecraft draw, direction age was
9 / 16 ms. Capture to native upload was 19 / 26 ms, down from 22 / 28 ms.
The real shader replayed a frozen pre-turn image through 150.13° with
99.82% intersection over union against an independent wall silhouette.
Play reopened the same six blocks and shut down normally. These are
scripted camera and compositor checks. Physical mouse-to-display latency
and perceived blur are still unmeasured.

**Reliability.** A repeat stopped during first-pose processing. The worker
had taken its timestamp before parsing the pose, so a fresh guest file
could appear more than 50 ms in the future. An 80 ms delay reproduced the
same failure in the worker test. Refreshing the comparison clock after the
pose read fixed the test without changing timestamps or widening the skew
or expiry limits. The failed run has no performance result.

**Automated checks.** The 69 worker checks include cancellation at the
dispatch boundary, fallback to the buffered log and 250 competing atomic
replacements of the aim file after a deliberate lock. The reader observed
all 251 versions including the initial file. Six combined worker checks,
the guest snapshot validation tests, the Lua movement tests and six native
suites passed. The Java checks passed for gameplay wire (881), HUD stream
(637) and input (353). The Play save matched all 22 original SHA-256 hashes.

**Third-person regression with direct replies.** The recording fixture
passed six strides in each perspective, inventory suppression, collision
generation checks and first-person return. Native depth and reprojection
checks admitted all 419 stationary presentations and 989/990 during the
walking sequence. The skipped frame moved the eye about 5 m during a
perspective switch, beyond the 4 m reprojection limit. This fixture uses
a different capture cadence from Play.

**Final batched build.** The same third-person sequence and cleanup passed
in a fresh process. All 416 stationary frames and 965/966 walking frames
were reprojected. The same five-metre perspective change accounted for the
one skipped frame. The camera and player body were restored at shutdown.

## Faster movement updates and offscreen blocks

**Implemented, built and installed.** The Play bridge publishes the last
confirmed walking direction during the next independent camera request.
Both freshness checks and the original timestamp remain in force. Minecraft
trims sparse views and checks each tile before drawing terrain or blocks.
KCD2 can skip the side views when the entire set is out of sight. Native
depth tracking now rechecks a cached buffer when its descriptor changes
without invalidating every other buffer on unrelated writes.

**Live Play on a disposable six-block world.** These are individual runs
on the same PC, with 45 seconds of host counters and a 15-second interior
pan. Minecraft still targets 60 FPS at 1280×720. The two latency columns
use the final 64 game-thread requests in each run.

| Build | KCD2 FPS | Pan FPS | Minecraft images/s | KCD2 uploads/s | Aim to movement p50 / p95 | Request to movement p50 / p95 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 13 Dec | 92.73 | 98.33 | 59.34 | 57.03 | 17 / 25 ms | 69 / 82 ms |
| 14 Dec before offscreen check | 89.21 | 93.13 | 59.27 | 56.88 | 3 / 11 ms | 58 / 71 ms |
| 14 Dec offscreen check | 90.00 | 95.34 | 59.22 | 56.98 | 3 / 10 ms | 58 / 71 ms |

The offscreen check processed all 2,325 frames around the turns, including
five reverse views. Its first counter included all 12 initial omissions.
It skipped 1,731 offscreen strips. The frozen 150° turn reached 99.83%
intersection over union with the independent wall silhouette. Direct and
geometry paths differed at one silhouette pixel. Play reopened the same
six blocks with normal shutdown. A separate attempt without foreground
focus never armed and was excluded.

Drawing used a direction aged 9 ms median and 16 ms p95. Capture to native
upload took 22 / 29 ms. The remaining request-to-aim time was 55 / 67 ms.
These clocks cover different parts of the pipeline. The test doesn't measure
mouse-to-screen delay or subjective blur. The results show a shorter movement
handoff. KCD2 FPS remained below the previous day's result, and the small
difference between the two runs today may include normal variation.

**Standalone checks.** All six native suites passed, including compiled
shader tests for a hidden striped wall that becomes visible on a 180°
turn using the same pixels. The Java checks covered tile seams, sparse
builds, a 32-block wall, odd pixel widths, reused buffers and every
colour/alpha pair. Local timing of the conversion on a captured Play
frame fell from 0.73 to 0.39 ms with byte-identical output. The movement
host passed 50 checks including delayed responses and stale samples.
The loopback HTTP tests also verified callback failures and error responses.

**Third-person regression.** A fresh instance passed six strides from
behind and six from the front, inventory movement suppression, collision
generation checks and the return to first person. The depth test admitted
430/430 stationary presentations and 935/940 in the walking sequence.
All five rejections fell in the five-second window containing the rear to
front camera change. The first moved the eye about 5 m, beyond the 4 m
limit. Median direction age at draw was 13 ms and p95 was 21 ms in this
recording fixture. The regular Play save matched all 22 backup file hashes.

## 13 December 2026

## Sharper turns and lower frame cost

**Implemented, built and installed.** Play allocates the same 1280×720
world image according to visible block bounds. Spare panels increase detail
on occupied directions. When all blocks fit in front, the main view uses
the entire image. KCD2 reads the current view directly from the atlas on
a turn in place. Walking retains depth-tested geometry and can use smaller
passes when occupied areas fit in a quarter of the grid. The host reuses
validated pipeline metadata and unchanged rows, checks depth four samples
at a time on x64 and signals the worker on presentation. Minecraft's cap
remains 60 FPS. The original input, reach and freshness checks still apply.

**Automated two-game results.** The same copy of the Play save contained a
six-block wall. These are native submissions, distinct received images and
guest publications, each averaged over its own measured interval. The pan
is the 15-second interior interval. The full comparison uses 45 seconds
between native counters. All runs used the official tools build.

| Check | KCD2 FPS | KCD2 pan FPS | Minecraft FPS | New images/s in KCD2 | Draw direction age, median / p95 |
|---|---:|---:|---:|---:|---:|
| Previous Play | 87.88 | 93.40 | 59.19 | 54.99 | 14 / 22 ms |
| Adaptive views | 93.04 | 99.48 | 59.24 | 56.24 | 8 / 16 ms |
| Compact walking passes | 92.10 | 98.34 | 59.17 | 54.76 | 9 / 17 ms |
| Installed Play build | 92.73 | 98.33 | 59.34 | 57.03 | 9 / 16 ms |

The installed build reprojected all 2,401 frames around the pan and two sharp
cuts. Six presented views faced more than 90° away from the source.
The first counter already contained all ten startup omissions. The last
depth receipt recorded 2,846 direct and 1,738 compact frames out of 4,584
reprojected. The upload worker avoided 75.15% of the full copy volume.
Play reopened the same position and six saved blocks.

The 150.08° replay used 152,620 occupied secondary pixels instead of
6,173 on the previous build. The projected wall silhouette reached
99.81% intersection over union against independent ray tests, up from
98.72%. Direct and full paths differed on two silhouette pixels. These
measurements cover detail available in the frozen source and alignment.
Large builds can still spread detail over multiple faces. Newly exposed
surfaces can wait for the next publication. Entities use the main view.
No physical mouse or subjective image-quality test was performed. The
last 64 gameplay requests took a median 53 ms to supply aim. Rendering
uses a more recent direction without changing that gameplay authority.

**Frame delivery.** A trial waking the worker on every guest release
reduced receipt to 51.13 images/s and measured 25 / 34 ms median / p95
capture age at upload. It was removed. The installed Play client instead
uses time already budgeted for the frame limiter.
Of 3,351 completed readbacks, 517 were ready at the immediate flush and
2,516 more finished during 2,614 idle checks. The median capture age at
native upload was 21 ms and p95 was 28 ms.
The capture age ends when the native upload is queued or the identical
image is accepted. It excludes GPU completion, scanout and physical input.
The older low-cadence build reached 98.90 native FPS overall with only
21.73 Minecraft images/s. Rates here depend on the scene and shared GPU.

**Third person.** The compact build passed six strides in each view, held
the player still in inventory and returned to first person. The measured
stationary interval covered 430/430 frames. The walking sequence covered
99.59%, with four rejections in the interval containing the F5 camera cut.
The first rejected view moved the camera about five metres, beyond the
four-metre guard. Median direction age was 13 ms and p95 was 23 ms.
This fixture records sample images at its own cadence. The later
limiter change applies only to render-paced Play.

**Standalone tests.** Six native CTests passed. The compiled shader
resolved one-pixel stripes through a reversal. Compact draws matched
the full reference in all tested pixels, including translated surfaces,
seams and foreground occlusion. A 15%-occupied hardware test measured
0.394 ms for the full geometry pair plus composition, 0.134 ms compact
and 0.020 ms direct. Each is the median of five GPU samples. Java assembly,
542 gameplay wire, 574 stream and 353 input checks passed.

**Local evidence.** Use the [turn check](GAMEPLAY_SESSION.md#camera-turn-check)
with `runtime/evidence/gameplay-kcd-20261213-220729-cbcc94fef6674f55a79700c881c19c7c`
and `runtime/evidence/gameplay-kcd-20261213-221623-f46d7dc535a44ee58f7eabc7be2ec7a4`.
The installed build ran at `runtime/evidence/gameplay-kcd-20261213-223110-622aefae2a4f4e4c901500b38daf505b`.
Walking receipts are in `runtime/evidence/gameplay-kcd-20261213-221943-8a6b902a977e48a8b305434afd3050cf`.
The installed bundle is `runtime/hud-play-adaptive-20261213-d`.
The default preflight passed with the games closed. All 22 original
Play save files matched the backup by SHA-256.

## Play frame rate and fast turns

**Implemented, compiled and installed.** The original 21.73 FPS measurement
counted new Minecraft images reaching KCD2. Rendering the same image in a
new KCD view was already faster. Play now captures every available render at
the 60 FPS limit. A second nonblocking poll after the GPU flush can deliver
work before the FPS limiter sleeps. The HUD and hand layer stays at 1280×720.

When the save contains owned blocks, 1280×560 of the world layer covers the
normal lens. The other five views get 256×160 pixels each. They share the
same player location, lighting and readback. The renderer skips faces with
no blocks and culls terrain slabs outside each secondary view. An abrupt
turn can briefly show the lower resolution. Players, other entities and
outlines use the main view. Missing depth, expired evidence, moving more
than four metres between samples or revealing an occluded surface can still
leave gaps. The overlay stays independent of these checks.

### Automated evidence

Play used a separate copy of the airborne save with a six-block wall.
The baseline received 21.73 new frames/s and submitted 98.90 native frames/s.
The first complete run with camera feedback published 59.21 Minecraft
frames/s, received 55.11 new frames/s and submitted 87.64 native frames/s.
These are measured rates from this test scene. The native rate includes
reuse of Minecraft frames.

On 3,227 draws the original camera request age was 82 ms at the median
and 113 ms at the 95th percentile. Feeding the latest verified KCD2
presentation axes to Java reduced the orientation age on the same draws to
14 and 22 ms. 3,198 draws used that newer orientation.
The original game-thread sample still supplies position, FOV, perspective,
targeting, movement and expiry. These measurements exclude hardware input
and final display latency.

The counter interval bracketing both sharp cuts and the 21-second pan
reprojected all 2,279 world frames, including nine where the new view was
more than 90° away from the source. The first counter before the scripted
turn accounted for all 10 omissions across the full run. A separate replay
turned a single frozen Minecraft frame 150.07° toward the fixture. The compiled shader
achieved 98.45% intersection over union against the calculated wall silhouette
with an empty host background. This verifies real block pixels independently
of the live submission counters.

### Final buffer and restart check

The final run in `runtime/evidence/gameplay-kcd-20261213-214340-6a0607b2b7cb411db3c998cbfbf80adc`
reopened the same six-block save through Play. Keeping three raw buffers for
readback, queued image and publication reduced allocations from 67 to 3 across
3,322 readbacks. No pending slots remained at stop. The final rates were
59.19 Minecraft publications/s, 54.99 new uploads/s and 87.88 native
submissions/s. This is a trade between more distinct Minecraft images and
fewer native submissions in this scene.

Median orientation age fell from 81 to 14 ms and the 95th percentile from
113 to 22 ms on 3,221 draws. The separate gameplay request-to-aim median
was 55 ms over the last 64 receipts. All 2,280 frames around the turn
sequence reprojected, including five reverse frames. The first periodic
counter already contained all nine startup omissions. The frozen frame
replay at 150.092° scored 98.72% intersection over union. Both final runs
saved and stopped normally. The launcher verifier confirmed the position,
block ledger, HUD restoration and save identity across restarts.

- The [turn and replay scripts](GAMEPLAY_SESSION.md#camera-turn-check) use
  `runtime/evidence/gameplay-kcd-20261213-213741-1efe7cf1eab44eb6a8c557e29fd827cb`. The earlier complete run is
  `runtime/evidence/gameplay-kcd-20261213-211955-9b7d2914e9824e1e9e816c8ef10315fb`.
- Two intermediate trials ended early. Explorer took foreground focus in one.
  In the other, KCD2 logged a GPU fence timeout and the tools request exceeded
  its limit. Both clients saved and exited. Neither trial counts as a pass.
- The six native CTests cover the compiled shader, depth, stream and input
  contracts. Java tests cover camera fallback, all side frusta, cadence,
  input, world placement and movement. The worker tests use a simulated
  transport and exercise partial and delayed acknowledgements.
- The [walking check](GAMEPLAY_SESSION.md#player-rendering-and-perspective)
  ran on `runtime/evidence/gameplay-kcd-20261213-214103-3f3336d31c3b4c82a452942c2aa8819f`.
  Six strides in each third-person direction, movement suppression in inventory
  and return to first person passed. Median orientation age fell from 83 to
  19 ms. Stationary depth coverage was 100% for the measured interval and
  walking reprojection covered 99.57%. A preliminary launch timed out while
  the game was loading, before activation. The check passed on the loaded world.

The deployment for this earlier run was `runtime/hud-play-surround-20261213-b`.
The default launcher preflight passed with both games closed. All 22 original
Play save files matched the pre-test backup by SHA-256.

## Camera alignment and Play performance

**Installed and tested in both games.** The previous renderer could draw a
captured Minecraft image at its old screen coordinates when reprojection
failed. In the November Play log, 517 of 4,267 frames failed camera validation.
The first rejection included a roughly 28° turn. The compiled shader now
projects a marker from that recorded view to within 0.12 pixels of an
independently computed point at 1280×720. A separate yaw sweep, near/far
overlap, camera cut and missing-proof cases pass. With no verified view the
world layer stays transparent while hands and HUD remain visible.

### Live camera sweep

The normal Play launcher reopened a separate copy of the saved airborne world
with six blocks added by a fixture. The same 21-second turn sequence ran on
three successive builds. The frame rates below use KCD2 compositor submissions
between the first and last periodic counters in each run, about 45 seconds.

| Build | Native frames/s | Reprojected / considered |
| --- | ---: | ---: |
| First alignment, command recording and buffer reuse changes | 51.78 | 2,549 / 2,559 |
| Deferred descriptor resolution and repeated-draw checks | 49.94 | 2,455 / 2,469 |
| Resource-to-descriptor index added | 98.90 | 4,835 / 4,859 |

The last change removed a scan of the full descriptor registry during each
resource release. The last five-second report included 67,557 releases since
startup. The middle run saved cleanly but a PowerShell output error lost its
separate sweep observations. Its numbers come from the native log. The final
run used the corrected test and recorded 377 distinct acknowledged camera
samples. The last 64 request-to-aim times had a median of 52 ms and a 95th
percentile of 67 ms. Of 1,214 completed Minecraft readbacks, 1,212 reused buffers.
There were zero dropped uploads, source pauses or boundary pauses. Reopening
preserved all six blocks and the saved position. All 22 original save files
matched their backup by SHA-256.

The native frame rate includes reuse of the last captured image in the current
camera. Minecraft delivered 1,174 uploads over about 55 seconds. These tests
measure different parts of the pipeline. Fast cuts can still briefly hide
world content, and newly visible surfaces need another guest image. Visual
smoothness, individual foliage pixels and end-to-end mouse latency were not
measured. The user's previous free-play session averaged 38.78 native frames/s
in different conditions, so it is only a historical reference.

### Resume and regression coverage

The first attempt exposed stale native head data after a distant initial
position restore. A bounded first-person check now handles that transition.
Hovering or moving back into known terrain no longer requires extra clearance
on the opposite edge. The full player footprint and outward braking checks
remain in force. Play can archive an expired activation after validating the
closed session and matching world. Recovery refuses unknown or active files.

Run identifiers under `runtime/evidence/` are `e26ad38f3e9743fe88529b2a482e72c7`,
`4865e42ad45a4ad7a83e5235d78d7609` and `0112628dd9974801a0fca3a52f99144e`.
See [camera turn check](GAMEPLAY_SESSION.md#camera-turn-check) for the driver
and replay verifier. Five native tests passed, including the real compiled
effect. The Minecraft stream, cadence, render timing, movement, terrain,
admission, glide, Lua movement, PowerShell worker, launcher, session guard and
recovery tests passed.

### Third-person follow-up

The final build completed six strides in each third-person view, movement
suppression in inventory and the return to first person. The camera and body
were restored. Depth verification counted 378/378 reprojected frames in the
complete stationary interval and 895/902 in the walking sequence. Those
intervals are subsets of the test. They measure camera and depth continuity.
Visual foliage appearance remains unverified.

Run `99ba4ae83d9d4f36a6fca3c4c225a74e` followed one tools timeout during level
loading before Minecraft started. The first depth replay used the entire
ReShade process log and rejected its startup records, which have no run ID.
That failure is preserved. The passing replay in the sibling `-session-log`
directory uses the launcher's unmodified, run-specific `native-hud.log` and
hash-matched copies of all three source receipts.

## Elytra and rocket flight

**Implemented, compiled and automatically verified in both games.** Normal Play/WorldBlocks
now forwards the vanilla Elytra jump edge and mouse view, supports immediate
main-hand rocket boosting and follows the actual gliding eye height. Vanilla
owns physics, consumption, durability, damage and landing. Inventory/chat or lost
input/view authority hold the exact client player's travel; known terrain and
owned blocks still use vanilla swept collision. Unknown coverage and the existing
height ceiling remain bounded. No full native scenery collision claim is made.

A separate gliding checkpoint preserves real `FallFlying` across save/reopen.
Creative and ordinary falling checkpoints remain compatible. See
[implementation/source notes](research/ELYTRA.md) and
[controls](GAMEPLAY_SESSION.md#elytra-flight).

Automatic evidence under `runtime/evidence/`:

- `gameplay-elytra-20261117-185543-0fee00c772e74951b69dbee40f81c959/verification.json`:
  actual vanilla equip, glide, steer, one consumed rocket/boost, inventory hold,
  natural landing with damage, walking, and negative grounded/no-Elytra cases.
- `gameplay-elytra-20261117-185901-b0b06a2f281b4a9081df43a344b678e7/reverification.json`:
  both actual mid-glide save/reopen phases pass. The first wrapper incorrectly
  compared final landing health to pre-flight health; read-only reverification
  correctly checks health at reopen and preserves the original failed receipt.
- `gameplay-flight-20261117-185650-13d46d801bd44088afd981f62a21731b/verification.json`:
  existing Creative flight and airborne reload regression passed.
- `elytra-native-eye-20261117-185657-cbdcba0f17ba4e3b90faf7912350a2c1/verification.json`:
  actual KCD2 stationary glide camera at feet+0.4 and normal standing restoration,
  ten receipts each, zero position writes, complete camera/body/timer cleanup.

Focused checks: 418 block, 46 movement/checkpoint, 17 glide safety, 47 native Lua,
48 host transport, 13 respawn and 17 console-batch checks pass. Build/assemble pass.
Coupled live acceptance also passes:
`runtime/evidence/gameplay-kcd-20261117-190941-e678149fcb784524a2755476eb85fd36/native-elytra-verification.json`.
Actual Minecraft glided 3.56 metres with KCD2 following the 0.4-metre eye, held
inventory, resumed flight and saved a gliding checkpoint. There were 150 continued
native composition/reprojection advances; camera/body cleanup and guest exit were
normal. The fixture handles additive-terrain control handoffs using balanced,
server-timed jump holds. It does not weaken movement authority guards.

Physical mouse/key feel, third-person Elytra appearance and rocket effects in a
live native frame remain unverified; native rocket flight/landing is not claimed
by the coupled check. Vanilla boost and landing/damage are verified separately in
actual Minecraft. Both test games are now closed normally. No renderer reinstall
or manual retest is required to continue implementation.

## Persistent storage barrels

**Implemented and automatically verified in both games.** WorldBlocks/Play now
supports vanilla barrels, all six orientations, open/closed models and the real
27-slot inventory. Right-click opens storage; E/Escape closes it. Contents remain
in the actual block entity across screen transitions and normal save/reopen.
Survival mining drops the barrel and its remaining contents with vanilla tool wear.
The existing inventory input path suppresses movement while storage is open.

Ownership retains the exact server block entity and checks that the screen handler
uses that inventory. Saved state reconciliation permits only the barrel's OPEN
transition at the same orientation. It does not recreate inventories or admit
replacement containers. Furnaces retain their original behavior.
Pinned source evidence: `runtime/evidence/barrel-source-20261117/`.

Automatic actual-Minecraft save/reopen acceptance passes:
`runtime/evidence/gameplay-storage-20261117-183741-0b7eb35f80bd44c7a11c40fecd900f27/verification.json`.
It deposits seven diamonds and sixteen cobblestone in the first/last barrel slots,
retrieves two diamonds, closes/reopens and saves. A second launch verifies all
27 slots and saved components, retrieves one more diamond, then mines the barrel.
The resulting drops contain exactly one barrel, four diamonds and sixteen
cobblestone; the player retains three diamonds and the axe gains one damage.
The existing furnace create/save/reopen regression also passes:
`runtime/evidence/gameplay-furnace-20261117-183842-6807136fa8e14ba18f616b057bdfcc44/verification.json`.

Automatic coupled KCD2 acceptance passes:
`runtime/evidence/gameplay-kcd-20261117-184229-a6ae06c5e0e5407f8a89432beee197c1/native-storage-verification.json`.
It verifies placement, the actual storage UI, deposit/retrieval, screen reopen,
inventory movement suppression, survival mining and exact contents drops. Native
composition and reprojection both advance 160 frames during the storage dwell.
Normal guest save/exit and host body/control cleanup pass; no fixture camera
override was used. Computer Use also observed the populated barrel UI in KCD2.
These checks use scripted guest controls, not a new physical mouse acceptance.

Compilation, assemble and 418 block-policy/ownership checks pass. Both games
closed normally afterward. The installed Play renderer remains ready; no native
code/assets or the user's persistent Play save changed. README/gameplay guidance
also removes obsolete claims that native health/equipment widgets still need hiding.
Chests, double chests, shulker boxes and hopper automation remain unsupported.


## Player crossbows hit native NPCs and scenery

**Implemented and automatically verified in both games.** Hold right-click to
charge, release to load, then click again to fire. Vanilla owns ammunition,
charged components, Quick Charge, Multishot and durability. Inventory/authority
loss cancels partial charging; loaded weapons survive inventory transitions.
A post-fire acknowledgement gate prevents stale charged state from initiating
an unintended reload. Cross-world weapon comparison now uses registry-key codec
data: raw enchantment RegistryEntry equality rejected synchronized enchanted
weapons. Same-world cancellation and active-stack checks remain exact.

Actual Minecraft acceptance:
`runtime/evidence/gameplay-combat-20261114-224304-bcbbdc1fe7f24cd487b0c8a3ac785abb/verification.json`.
It passes cancellation, short-release rejection, loading without firing, charged
inventory retention, second-click fire, Quick Charge III, Multishot I, no-ammo,
durability and arrow pixels. Five real arrows include three concurrent Multishot
arrows; explicitly synthetic contacts verify four scenery hits and one NPC hit.
The existing bow/projectile regression also passes:
`runtime/evidence/gameplay-combat-20261114-224405-48537ba182c5414d97c872d7a31e8553/verification.json`.

Actual KCD2 acceptance:
`runtime/evidence/gameplay-kcd-20261114-224156-16f41e30bef641e2ac19dd5eeaabe342/native-combat-verification.json`.
Two ordinary crossbow arrows produce one native NPC impact (100→60 health from
8 vanilla damage) and one native scenery contact with 756 arrow colour/depth pixels.
Inventory suppression, 0.641 m later walking, 181 post-walk composition/reprojection
advances, normal save/exit and owned NPC cleanup pass. These are scripted guest
controls; native Multishot and subjective physical-input feel were not separately
tested. Compilation, 413 combat/protocol checks and 38 world/profile checks pass.

The test now aims inward after real Minecraft knockback, preserving terrain margins
without moving the player. An initial native shot hit just beyond the 8×8 test patch
and was correctly excluded by the renderer; a 35° downward initial view kept the
retry inside coverage. No renderer bounds or freshness limits were relaxed.
Production arrow rendering still requires captured terrain, with existing 64 m / 10 s
flight limits. Piercing and firework crossbows show an unsupported-action message;
multi-NPC continuation and rocket entity/explosion handling remain separate work.
Normal, tipped and spectral arrows share the route, but native potion/glowing
effects remain unimplemented. Both games closed normally after verification.


## Native bows and crossbows damage Minecraft health

**Implemented, installed and automatically verified in both games.** The incoming
reader now admits actual `MissileHit` events as vanilla projectile damage. It
validates native attacker/victim identity, weapon, nullable ammunition, impact
vectors, material IDs and attributed health loss; original event hashes,
generation/clock bounds and exactly-once acknowledgements remain enforced.
No new direct Minecraft health writes or duplicate rendered projectiles are used.

The native archer blocker was fixture AI configuration. Original MineCome tables
pair a Switching starter with the shipped Scheduler and an individually owned
SmartObjectHolder. `System.SpawnEntity` with lowercase `properties` correctly
sets its template; XGen spawning had silently retained the default template.
The fixture verifies the actual template before spawning its NPC, removes both
owned resources independently and preserves foreign replacements. Production
assets are packaged with the existing diagnostics mod; no global AI is replaced.

Automatic coupled acceptance:

- Crossbow: Minecraft health20→6.7162;279 post-hit composition/reprojection advances.
  `runtime/evidence/gameplay-kcd-20261114-220551-b985e754f5fa4de6b80653fb18a38eff/native-incoming-combat-verification.json`.
- Bow: Minecraft health20→9.16254;148 post-hit composition/reprojection advances.
  `runtime/evidence/gameplay-kcd-20261114-220959-f8264d016d984e06999adc7d0913c963/native-incoming-combat-verification.json`.

Both verify a real native projectile, matching immutable source, vanilla arrow
source/tags, client/server health, adapter/NPC/holder cleanup, continued HUD,
normal save/exit and restored native health/protection/logging state. Native-only
captures additionally observed three crossbow and five bow hits, including null
ammo records. These are automated guest-control checks, not new physical-input
acceptance.130 incoming-parser checks and the real-Lua fixture lifecycle suite pass.

Both games closed normally. The temporary AI pak was removed after hash ownership
verification; the production diagnostics package and existing Play renderer stay
installed. Launcher preflight passes with no changes or required installation.
The user's persistent Play save was not used. Incoming log latency and combined
native/Minecraft armor balance remain known limits; general status effects and
outgoing Minecraft crossbows remain separate work.

## Equipped weapon and consumable HUD squares now hide too

The user confirmed native bars disappeared but their flanking equipment squares
remained. These are sibling clips, `QAMWeapon` and `QAMFood`, in the installed
HUD.xml lines694–695. The existing HUD lease now owns all three clips separately,
captures all visibility baselines before writing, and restores each exact baseline
on stop/peer loss. Compass, subtitles, dialogue and prompts remain unchanged.
No renderer rebuild or installation is needed; the next Play launch loads the Lua.

Thirty-one Lua lifecycle tests and45 host checks pass. A real Play session passes
all three hide/restore readbacks, normal save/exit, and297 native composition and
reprojection advances across18.6s:
`runtime/evidence/gameplay-kcd-20261109-161123-1a204f4054134cdcafc357c40e4c6296/play-verification.json`
(latest launch's `native_equipment_hidden_and_restored=true`; the earlier launch
in this comparison predates icon suppression). An initial attempt hit the existing
HUD publication-stale stop; all three clips still restored. The foreground retry
passed without changing stream freshness thresholds. Both games closed normally.

## Play launcher and native health/stamina hiding

**Implemented and automatically verified in both games.** `Play-MineCome.cmd`
provides one double-click entry for the persistent Combat/Explore profile. It
selects installed PowerShell 7 even from Windows PowerShell5.1, verifies the
renderer deployment, waits through native loading and opens the dedicated save.
Activation is automatic; F8 saves/stops. The next launch restarts only its own
successfully saved native session. Neither game assets nor a general installer
are bundled; the existing development setup is still required.

The new optional movement-owned HUD lease hides only native `hud` instance0's
`Stats` clip via the documented UIAction API. It leaves compass, subtitles,
dialogue and prompts alone, restores the original visibility at stop, and restores
on missing peer heartbeat. Actual native explicit-stop and2.099s peer-expiry
readbacks pass, with no camera/position writes:
`runtime/evidence/hud-selective-validation-20261109-152332-5a41cd11702a48a6875528f7300f3fdf/result.json`.
Twenty-seven real-Lua/simulated-engine lifecycle tests also pass.

Automatic Play acceptance created a save, closed Minecraft normally, loaded the
same save with its terrain/checkpoint, and verified native bars hidden/restored
in both sessions. Native composition/reprojection advanced386 and352 frames.
Evidence:
`runtime/evidence/gameplay-kcd-20261109-153150-e3ed8cfd0e31476e92abbd68e406e4ed/play-verification.json`.
The smoke sessions use an isolated instance and do not claim new physical-input
or populated-inventory persistence acceptance. Existing gameplay fixtures cover
those underlying systems. The user instance remains separate and ready for play.

Cold-start testing fixed premature read-only HTTP timeouts during map loading;
normal-restart testing fixed Windows returning a dying process with no executable
path. The launcher retains exact process/start/endpoint ownership and deployment
receipts. Focused launcher tests,12 session-guard tests and45 host transport checks
pass. No manual test was requested.

A final third launch exercised automatic normal KCD shutdown/restart and saved
resume end to end, with356 additional composition/reprojection advances:
`runtime/evidence/gameplay-kcd-20261109-153428-fdbf0cf01e974bb98cfbb26903f0890b/play-verification.json`.
Both games closed normally after testing. The verified Play renderer remains
installed and unarmed; default launcher preflight passes with no changes.

## Armed incoming damage verified; ranged native source still blocked

The final automatic coupled sword check passes real native damage into Minecraft:
health20→17.45866, continued HUD composition, normal save/exit and complete
session cleanup. Evidence:
`runtime/evidence/gameplay-kcd-20261109-150004-56894fe8881d4de883f7197ce853ef65/native-incoming-combat-verification.json`.
The11.25-second post-hit window includes144 native composition/reprojection
advances. Stab/slash/smash mappings use official tables; actual longsword captures
confirm stab0/5 and slash1/6. Native discovery covers32m; melee reach is unchanged.

Fixed residual native bleeding: the session owns the official injury-protection
buff separately from death protection, preserves earlier injuries, and removes
only its own instances. A live three-hit sword capture retains positive health
damage while leaving no new injuries and stable HP100 after cleanup.

Minecraft's incoming projectile adapter uses actual vanilla arrow damage tags
and Projectile Protection. An automated real-Minecraft regression passes
armored damage6.464 and protected damage4.396 for identical8-point inputs,
four acknowledged hits, two adapters removed, and outgoing bow/collision tests.
Build,413 combat checks, host and Lua incoming/outgoing regressions pass.

**Native ranged acceptance is not complete.** The native bow/crossbow fixtures
did not fire or consume ammunition; no ranged cause schema has been assumed.
Details and failed-trial evidence are in [NEXT_SESSION.md](NEXT_SESSION.md) and
[INCOMING-COMBAT.md](research/INCOMING-COMBAT.md). No manual test was requested.

The interrupted cleanup was completed in the subsequent Play milestone: KCD2
was already closed, and the temporary `runtime/hud-armed-incoming-20261109` bundle
was restored before the new launcher deployment. The current machine checkpoint
is in [NEXT_SESSION.md](NEXT_SESSION.md).

## Native unarmed attacks now damage Minecraft health

**Implemented, compiled and automatically verified in both games.** The `-Combat`
path reads actual attributed KCD2 hit records, binds exact native actor generations,
and delivers immutable damage events to the real Minecraft server. Vanilla applies
health loss, armor, hurt cooldowns, Creative immunity and knockback. Native health
is maintained only as an owned proxy and restored on stop. Incoming native armed
and ranged attacks are not enabled yet.

Coupled PASS:
`runtime/evidence/gameplay-kcd-20261109-141001-8462b86ec10c4c6cafb563d0467dccd7/native-incoming-combat-verification.json`.
Two actual native hits6.342/3.2095 produced Minecraft1.2684/0.6419 damage:
health20→18.7316→18.0897 with ACK2. A hit during inventory, NPC removal, three HUD
captures and11.25s continued rendering passed; native composition/reprojection
advanced201 frames. Save/normal exit and native health, protection, logging,
movement/body and timer cleanup passed. All interaction in this check was scripted;
physical keyboard/mouse acceptance is not claimed.

The integration fixes native/Windows clock drift with bounded historical anchors,
preserves full recoil camera roll, and acknowledges consumed Minecraft hits before
applying their knockback poses. Duplicate acknowledgements cannot renew a native
reaction allowance. Expanded terrain accommodates knockback without bypassing
coverage boundaries. Native scenery destruction remains deferred.

Actual standalone Minecraft armor acceptance also passed (20→12 unarmored;
20→13.536 armored; chestplate wear2). Focused checks passed:409 combat,505 physical
movement,1092 initial input/pose,61 incoming-reader checks, combat-host regression,
43 Lua movement cases and native incoming/outgoing melee/projectile/TNT suites.
See [source, ownership and limitations](research/INCOMING-COMBAT.md).

Both clients closed normally and the temporary bundle was restored, armed=false:
`runtime/evidence/gameplay-hud-restore-20261109-141156-caec5e4176bd4df8b266a51c74e14c89`.

## Native environmental explosions deferred

The user agreed that destruction of KCD2 scenery by TNT/other explosions can be
omitted if it slows delivery. It is now optional, not a release gate. Verified
Minecraft construction destruction and native NPC blast damage remain working.

Research identified the native DestroyableObject damage/state/model-swap path,
but not a general way to destroy ordinary static scenery or terrain. SkyCraft
implements a separate mesh and collision excavation system; EldenCraft keeps
native terrain intact. See [the pinned source findings](research/TNT-SCENERY.md).
Experimental prop changes were archived, then removed from the working code;
they were not compiled or live-verified and are not a shipped capability.
The unused test world closed normally and its temporary installation was restored:
`runtime/evidence/gameplay-hud-restore-20261109-130132-99393ab42bd547c99e6f3305ec43d827`.
Next priority is reciprocal native NPC attacks, not environmental explosions.

## TNT now damages native KCD2 NPCs

`-Combat` connects player-owned vanilla TNT and chain explosions to native NPC
health. Minecraft computes actual explosion damage using its own collider rays
combined with native scenery visibility sampled at detonation. The immutable
blast records its source UUID, owner, actor generations, volume and exposure;
native damage is applied once within the original one-second grant. Later hit
animations or moving cover do not reinterpret an explosion that already happened.
Native health scales the actual Minecraft damage by maximum health / 20, clamps
at zero, and attributes the hit to the player with native reactions enabled.

**Coupled automatic PASS:**
`runtime/evidence/gameplay-kcd-20261109-121518-ec83927a36cc4bd0b892fd1263b9ee10/native-tnt-combat-verification.json`.
Two real owned TNT explosions reduced the isolated native NPC's health
**100 → 43.3303833008 → 0**. A second NPC outside the blast radius stayed at100.
Both bursts prepared and committed once with zero rejection; actual vanilla
damage totalled31.0536499 and native damage clamped to100. Independent native
sampling recorded119 health observations per NPC. The test also preserved
obsidian, destroyed wool/TNT, captured96,296 TNT colour/depth pixels, and kept
native composition/reprojection advancing by186 during the11.261-second
post-explosion dwell. Normal save/exit, both test-actor removals, timer/path/
combat-policy cleanup and body restoration passed. No physical input or manual
visual judgment was required or claimed.

Compilation/assemble,379 combat checks,387 block checks,50 blast transport
checks and the Lua combat/fixture lifecycle suites passed. Regressions include
full/partial cover, target replacement, movement/recoil after detonation,
duplicate requests, original expiry, queued source timestamps and exact native
float32 centre conversion. The official passive dummy despawns automatically;
the fixture verifies fresh live near/control snapshots immediately after both
commits, independently samples health until removal, then checks HUD continuity.
It does not treat disappeared NPCs as unchanged health.

Both game clients closed normally. The temporary installation is restored and
unarmed: `runtime/evidence/gameplay-hud-restore-20261109-121643-88c2def920c642c38d74f39da5faa9c5`.
`Test-KcdTntCombat.ps1 -VerifyEvidenceDirectory <evidence>` rechecks the saved
acceptance without launching either game.

Remaining limits: no destruction of native buildings/terrain or native blast
knockback; no dedicated live wall-cover acceptance. Fully blocked and partial
cover cases have simulated binding tests. Full-reload TNT without its original
vanilla causing entity does not invent native player attribution. Large
simultaneous TNT bursts are bounded but were not live acceptance-tested.
Reciprocal native NPC attacks and arrow transport latency remain separate work.
The previous TNT-only checkpoint below is historical; its native-damage gap is
superseded by this section.

## TNT ignition, chain explosions and persistent block destruction

WorldBlocks now admits player-ignited vanilla TNT, renders its actual tracked
entity with Minecraft's fuse flash/scale, and reconciles explosions with the
owned-block ledger. Chain ignition, captured-ground support, bounded ownership,
shutdown freezing and saved lit-fuse ownership are implemented. Placement also
now selects nearer captured ground instead of a farther Minecraft block; normal
reach, coverage, camera visibility and collision checks remain in place.

**Actual Minecraft and same-world reload PASS:**
`runtime/evidence/gameplay-tnt-20261109-110746-30533f1dbb3c40f2922996cc3c667134/verification.json`.
Four Survival placements, one flint-and-steel ignition, two real TNT entities,
their normal/shortened chain fuses and two explosions passed. Both TNT blocks
and white wool became air; obsidian alone remained in the ledger. Tool wear,
isolated TNT colour/depth pixels, disappearance, restored fixture protection,
normal save and exact saved inventory/block state on reload passed. The saved
verifier compares exact state keys/values independently of JSON member order.
Final compilation, assemble and 387 focused block checks passed, including four
regressions that preserve owned TNT before an unadmitted explosion can remove it.

**Coupled KCD2 automatic PASS:**
`runtime/evidence/gameplay-kcd-20261109-113044-b6ffd37ed72446e885cee3785f462e0a/native-tnt-verification.json`.
Two primed entities, one chain ignition and two explosions left only obsidian.
The isolated TNT frame contains 94,560 colour/depth pixels; the after frame has
15,333 obsidian pixels. TNT rendered for 307 frames, and native composition and
reprojection each advanced by 199 during the 11.25-second post-explosion dwell.
Normal client exit, entity/control cleanup and body restoration passed; the
native camera was untouched. Input was scripted, with no manual test required.

Earlier retries exposed a transient first-attach directory sharing failure
(now bounded to 250 ms with unchanged staging and no overwrite), one expired
100 ms input lease, and obsidian outside the horizontal native view. The final
fixture moved obsidian one cell farther without weakening pixel assertions.
Both game clients closed normally. The temporary installation is restored and
unarmed: `runtime/evidence/gameplay-hud-restore-20261109-113202-f39c86df3a9b438eadbc55ce73b1279b`.

Limits: native NPC blast damage is not connected; destruction of KCD2 geometry
is not established. Lit-fuse save/resume is implemented but lacks a dedicated
live acceptance check. Player explosion damage was not acceptance-tested: the
fixture temporarily protects the player and restores the original setting.
Native NPC blast damage is the next gameplay milestone. Historical sections
below retain the earlier arrow milestone and its limits.

## Confirmed arrow interpolation and earlier collision dispatch

The existing single console worker now dispatches projectile requests during its
camera acknowledgement wait, preserving camera deadlines, request timestamps,
ownership and melee cadence. A focused worker regression published a projectile
reply in53ms while its180ms camera acknowledgement was still outstanding.

The world renderer now interpolates along consecutive confirmed server segments
instead of compressing each movement into one client tick. Playback retains
corners and stays within100ms; contact, removal, respawn or a discontinuity clears
it immediately. It changes only presentation, never collision or physical state.

**Actual two-game automatic PASS:**
`runtime/evidence/gameplay-kcd-20261109-104526-49ec8754f44c48deb5ea46253c110830/native-combat-verification.json`.
Eight traces yielded6 clear segments, one native NPC hit and one scenery hit.
Vanilla damage8 reduced native NPC health100→60; the second arrow embedded in
actual native ground. The actual renderer submitted32 intermediate confirmed
positions. Inventory suppression,0.641m walking,194 further native composition
and reprojection frames, normal save and complete cleanup passed. Input was
scripted; no manual test or subjective smoothness acceptance is claimed.

The9 requests averaged135.8ms from publication to native receipt:43.8ms before
dispatch and92.0ms after dispatch, with186ms maximum total. Waiting server ticks
were24 versus27 in the preceding8-trace native run. This is a modest improvement,
not vanilla-speed flight. The remaining native round trip needs a transport or
checked-path batching change, rather than more interpolation tuning or repeated
manual comparisons. Do not relax collision/freshness to conceal the delay.

Standalone actual Minecraft with synthetic contacts also passed, including7
intermediate render samples, damage, scenery, charge/ammo/durability and cleanup:
`runtime/evidence/gameplay-combat-20261109-104430-ab15d62b37c145cc94b59f54d15a3712/verification.json`.
Compilation and308 focused combat checks (28 interpolation checks),46 projectile
host checks, existing combat host and actual worker regressions passed.

KCD2 exited normally; the temporary installation is restored and unarmed:
`runtime/evidence/gameplay-hud-restore-20261109-104644-9fae40fc94f748d2969a7f6870cd6211`.
This supersedes the unmeasured timing-refinement status below. TNT destruction
and reciprocal NPC damage remain separate unfinished gameplay milestones.

## Bow arrows hit native scenery and NPCs

Connected `-Combat` now enables ordinary bow input. Real vanilla arrows query
their actual flight segments against native scenery and NPCs; nearer Minecraft
blocks still win. Scenery uses vanilla embedding/aging/pickup, and NPC impacts
use actual vanilla arrow damage before one attributed native damage call.
Projectile UUIDs, continuous endpoints, actor generations, freshness and cached
receipts prevent changed or duplicate requests from applying another hit.
Native actor collision includes vanilla's source-inspected0.3f arrow margin;
scenery and melee bounds are unchanged. Client rendering follows the checked
server flight while a native reply is pending.

**Coupled automatic PASS:**
`runtime/evidence/gameplay-kcd-20261109-102336-74a2a3b6292f4a73bfc4a9c7f7c2b060/native-combat-verification.json`.
A real bow-fired arrow dealt8 Minecraft damage and reduced the owned native
NPC from100 to60HP. After confirmed removal of that NPC, a second real arrow
embedded in native ground. The scenery capture contains exactly that arrow's
UUID and838 colour/depth pixels, with no other world-layer content; its PNG was
visually inspected. Eight traces, one actor impact and one scenery hit completed
without rejection or pending work. Inventory suppressed walking, subsequent
movement covered0.641m, and both native composition/reprojection counters grew
by192 in the post-walk observation. Save, NPC removal, native settings and all
bridge cleanup passed. Input was scripted; no physical bow-input claim.

Additional evidence:
- Actual Minecraft with explicitly synthetic native contacts passed:
  `runtime/evidence/gameplay-combat-20261109-100811-5b6142dbeb444767850ea2c70761bc36/verification.json`.
  Vanilla damage10 produced50 synthetic native HP damage; charge, ammunition,
  durability, cancellation, no-ammo and existing melee regressions also passed.
- Direct native trace/damage/duplicate/ground checks passed:
  `runtime/evidence/combat-native-20261109-100254-d5dbc257ee044dd196c2d9b2b8028e77`.
- Compilation, Combat280, World37, projectile-host45, existing combat-host and
  Lua combat regressions passed, including the subsequent actor-margin fix.

The first coupled shot grazed above the raw native head AABB. Inspecting the
pinned vanilla collision implementation exposed the missing arrow-specific
margin. The final check also aimed through the torso using normal native mouse
input; no camera/health/position writes or expanded scenery bounds were used.
An earlier standalone fixture placed its embedded arrow inside pickup range;
the fixture was moved farther away, preserving normal pickup behavior.
Review also made the fixture's NPC-removal request publication atomic and tied
scenery-frame acceptance to the exact native-contact UUID. The latter assertion
was applied to the passing saved evidence; the publication change compiled.

The user observed very laggy/uneven arrow travel. A first timing improvement
now queues the next trace immediately after a confirmed clear vanilla tick,
using actual post-tick position/velocity. It prequeues only for the sole airborne
arrow, preserving multi-arrow scheduling. No unchecked simulation or relaxed
freshness was introduced. Actual Minecraft synthetic-host PASS:
`runtime/evidence/gameplay-combat-20261109-103239-25283b0c5a3c4adc931c8ebf8a22710c/verification.json`.
All3 clear segments used immediate dispatch; blocked flight ticks fell6→2 across
5 traces compared with the earlier same fixture. Scenery, damage, ammunition,
durability, cancellation, old melee behavior and cleanup still passed. The final
timing refinement is compiled/standalone-verified, not yet measured in another
native run. The earlier coupled final trace took122ms request→reply and its impact
took158ms; native transport delay remains the next performance priority.

Limits: native replies gate each flight tick, adding visible travel latency.
There are16 active-flight and64 retained-record bounds,4m segments,64m cumulative
travel and10s flight lifetime. Spectral/tipped bow arrows use the same base
collision path but were not separately live-tested, and their native special
effects are not transferred. Crossbows, piercing, native knockback and reciprocal
Minecraft health remain unfinished. This supersedes the standalone-only bow
status below.

KCD2 closed normally and the temporary HUD installation was restored/unarmed:
`runtime/evidence/gameplay-hud-restore-20261109-102504-a96c9ce8013a4492986166e6e99b22e4`.

## Vanilla bow use and real arrow rendering

Implemented bow press/hold/release using vanilla item packets, with real tracked
arrows rendered by Minecraft's registered model renderer in the existing world
colour/depth pass. Inventory and lost authority use an ordered, nonfiring cancel;
pending cancellation also suppresses late vanilla release. Exact-server shutdown
clears pending owners. The new input remains limited to `-BowCheck` in the
standalone combat fixture until native projectile collision is implemented.

Actual-Minecraft PASS:
`runtime/evidence/gameplay-combat-20261109-094544-dfcbf0e9bcb441969e789aace246807f/verification.json`.
Partial/full charges generated two real owned arrows (speeds0.813/3.005, only
the full charge critical), consumed two arrows and wore the bow twice. Inventory
and authority-loss cancellations consumed nothing; no-ammo use produced no shot.
Both real arrow UUIDs reached the renderer; the isolated PNG contains6612 arrow
pixels, all with world depth, and was visually inspected. Existing melee, armor,
inventory, occlusion, save and normal cleanup checks also passed in that run.
No synthetic projectile entities or player position writes were used. The fixture
waits for vanilla knockback to settle, then aligns its backstop and view with the
actual player; it does not relax captured-terrain or renderer ownership checks.

Build and focused Blocks350/Combat214/World33 checks passed. This is standalone
Minecraft proof, not yet bow combat inside KCD2. Native scenery/NPC trajectory
collision and an impact contract distinct from current-eye melee remain next;
connected bows then crossbows can use that shared path.

## Native hostile attacks without target lock

The opt-in combat session now owns the three documented player lock CVars and
restores their exact baselines on stop/lease expiry. Partial setup rolls back;
foreign changes are not overwritten. Unconfirmed restoration refuses reuse, and
the host requires typed active/restored receipts.

The paired native comparison used a temporary hostile NPC with its
AI and attacks enabled. Default settings produced native health 100→93.58099365
and target lock. With the production policy active, attacks still landed
(100→78.81308746), target lock stayed off, and NPC/buff/callback/timer/CVar cleanup
passed. Evidence:
`runtime/evidence/combat-retaliation-20261109-092231-dbc5b712a46c49bb866e59922dc844e1/result.json`
and `runtime/evidence/combat-retaliation-20261109-093152-cb6830f053b344efb5fdba6e6918683c/result.json`.
This is native lock suppression, not yet combined hostile HUD/physical-camera
acceptance. The temporary native protection remains fixture-only.

Real attacks again produced zero Lua OnHit callbacks and nil hitReaction state.
Native combat logging did expose five actual punches with actor GUIDs and matching
health deltas, delivered while the game remained active. Logging settings were
restored. Before using this for Minecraft health, establish lossless delivery
(filenames have second resolution), duplicate handling, exact actor mapping and
damage behavior at the immortality clamp. Incoming native damage stays disabled.
Sources and evidence: [native combat notes](research/KCD-COMBAT.md).

Both native worlds were closed normally. No HUD bundle was installed or armed.
Focused Lua lifecycle/fixture/retaliation and host restoration checks passed.

## Correct native attacker attribution and observed hit reactions

Corrected outgoing damage to use `player.this.id` (WUID), following official
hostage scripts; `player.id` remains the entity handle for aiming/rays. Missing
or changed WUIDs reject damage, including replacement during native raycasting.
The production native check passed HP100→65, duplicate protection and exact
cleanup in `runtime/evidence/combat-native-20261108-221428-7cc1bb949525489495c705b993dece07/result.json`.

Native screenshots show the owned NPC recoiling with hit reactions enabled and
remaining upright in the suppressed control. The default body-part settings used
by gameplay also recoil. All observed runs had matching damage/cleanup receipts;
no user testing or forced animation was used. Evidence and scope are recorded in
`runtime/evidence/combat-reaction-20261108-221429-6f97fea063714c77a1f942e14b235b8c/visual-observation.json`.
This is direct native visual proof, not a new full two-game visual acceptance.
The documented animation getters stayed idle/nil even during the visible recoil.

The earlier owned-NPC protection experiment verified native immortality at1HP and exact
buff removal. It did not establish a usable incoming hit callback. The legacy
ServerHit route had no native damage effect, and the documented brain variable
was nil on the dummy. Player protection/retaliation and hostile lock suppression
were still disabled at that checkpoint; the hostile comparison above supersedes
the lock-policy status. The required next weapon milestone
is vanilla bows (charge, ammunition, rendered arrows and native scenery/target
collision), followed by crossbows. See [combat evidence](research/KCD-COMBAT.md).
The final protection experiment used the corrected WUID and still produced zero
callbacks. Four registered Lua CTests and the PowerShell float-receipt regression
passed. KCD2 was closed normally; this native-only continuation did not alter the
previously restored, unarmed HUD installation.

## NPC primary melee bridge

Added the opt-in `-Combat` gameplay profile. Invisible, unsaved Minecraft actor
proxies follow fresh native NPC snapshots. Actual vanilla attack packets own
primary weapon damage, cooldowns, critical modifiers and durability; native code
revalidates the exact actor generation, eye, reach, real AABB and scenery ray
before applying attributed damage normalized to the NPC's maximum health.
Inventory/chat suspend attacks, and block targeting retains its existing path.
Native NPC movement/AI is not replaced.

Connected KCD2 automated PASS:
`runtime/evidence/gameplay-kcd-20261108-215647-d4359c30548545cbb27c6f5ccca282ba/native-combat-verification.json`.
An actual vanilla diamond-sword attack produced 7 damage and reduced the owned
native NPC from 100 to 65 HP, with one acknowledgement and zero rejected/replayed
hits. Sword durability, inventory movement suppression in both games, 0.641m of
subsequent walking and normal save/cleanup passed. Native composition and
reprojection each advanced another 321 frames during the post-walk observation.
The temporary NPC and path wrapper were removed/restored. Inputs were scripted;
this passive-NPC check does not establish hostile retaliation or lock suppression.
KCD2 was closed normally and the previous renderer installation restored unarmed:
`runtime/evidence/gameplay-hud-restore-20261108-215807-3123a19ae7e44eb7a393c45889eaebe5`.

Actual-Minecraft automated PASS:
`runtime/evidence/gameplay-combat-20261108-215206-2b9cb32bbcb94397a6b018e13b73083c/verification.json`.
Fists/wooden sword/diamond sword delivered 1/4/7 damage; the immediate second
sword attack delivered reduced damage. Sword and armor durability, incoming
8-damage vs reduced armored damage, inventory suppression, Minecraft-block
occlusion, HUD pixels and cleanup passed. Host events in this test are synthetic.
Build and 214 protocol/coordinate/file checks pass, including 500 actual concurrent
atomic replacements and an exclusive Windows handle reproducing the generic
sharing exception. Windows sharing conflicts preserve the last accepted source
timestamp; no freshness deadline is extended. Actual attack packets now dispatch
immediately after selection, eliminating two redundant tick waits while retaining
the complete server authority/raycast gate. Rejected attacks report their exact
reason and sample ages instead of waiting for an ambiguous timeout.
Existing host worker 44,
Lua movement 42 and new combat transport/lifecycle/owned-NPC tests also pass.

Scope remains **primary outgoing melee**, not complete combat. Native incoming
attacks need a proven pre-damage hook before they can safely use Minecraft health
without killing the underlying KCD player. The later native hostile comparison
above verifies target-lock suppression. Ranged/sweep attacks, native knockback and secondary enchantment
effects remain open. Free aiming and unrestricted movement are explicit product
requirements. Binding evidence and concrete blockers are in
[research/KCD-COMBAT.md](research/KCD-COMBAT.md).

The connected automatic fixture uses the official path-follower dummy, which
self-despawns after its short AI routine. It must spawn after Minecraft readiness,
not before Minecraft startup. Native deletion is deferred; the fixture requests
removal once and checks actual disappearance with bounded callbacks. Snapshot
publication retries Windows sharing conflicts without replaying native damage.

## Death/respawn lifecycle and saved dropped items

Existing furnace create/save/reopen regression passed after the shared shutdown
change: `runtime/evidence/gameplay-furnace-20261108-200547-d8d32b0078754b07816a9776763f4230/verification.json`.

Implemented actual DeathScreen pointer routing and vanilla Respawn-button use,
same-UUID client/server replacement reconciliation, preserved block ownership,
captured-ground spawn selection and independent native death/relocation
acknowledgements. Ordinary pose speed/freshness limits remain unchanged. The
same-world loading-screen handoff requires the admitted replacement, matching
destination, actual received full chunk and required acknowledgements.

Actual-Minecraft create/reload PASS:
`runtime/evidence/gameplay-respawn-20261108-195728-3e5a1e52c4f743f0974f5adcd5fb77e0/verification.json`.
Production placement creates a table; real walking separates the player from
spawn; vanilla `kill @s` produces health zero, one death and an actual stack of
three diamonds. A mouse click on the enabled vanilla Respawn button creates new
client/server player objects with the same UUID, health/food 20 and empty
inventory. Construction survives and subsequent walking works. Reload retains
the table, death statistic, checkpoint and identical diamond entity UUID/count/
position. Death/HUD pixel captures, normal exit and cleanup pass. Setup uses
ordinary commands; the fixture does not write health, inventory, positions or
item velocity directly, and does not call requestRespawn directly.
The final rerun fixes a missing `else` in the respawn world-render branch and
requires captured `world_camera` metadata, verifying that the actual world view
is present alongside the UI.

The automated run exposed a real save bug: removing ephemeral server collision
before the final save allowed remaining items to fall. Server collision now
remains installed until SERVER_STOPPED, and the session disconnects the owned
player/world before final cleanup evidence. The successful reload preserves the
diamond position exactly. Vanilla death scatter also exceeds the original 4m
capture; the fixture now requires nine admitted tiles. Standalone publishes eight
explicitly synthetic flat neighbours through production terrain admissions and
checks all durable acknowledgements. Native mode requires genuine host captures;
saved coverage needs no new admissions on reopen.

Final assemble passes. Focused checks pass: GroundPatch 3,726; strict acknowledgement
parser 171; Lua movement 42; PowerShell respawn host 13; terrain host 12.
Receipt parsing rejects malformed,
duplicate, stale, foreign or out-of-order receipts and changed current-epoch
origins/targets; already consumed receipts cannot authorize another transition.
`Test-GameplayRespawn.ps1` repeats create/reload; `Test-KcdRespawn.ps1` provides
the connected check.
An early single-arm retry guard now rejects a consumed tools process before the
60-second activation wait or Minecraft launch, avoiding a doomed repeat run.

Connected KCD2 automated PASS:
`runtime/evidence/gameplay-kcd-20261108-200330-a3cf004de7e04f23b48173bab56547f2/native-respawn-verification.json`.
Both lifecycle acknowledgements and client replacement reached epoch 1 with no
pending transition. Nine genuine captured terrain tiles reached generation 8
without refusals. Native composition and reprojection each advanced 162 frames
during the 11-second death-screen dwell. The actual Respawn button, health/food
20, later walking, preserved table/drop, normal guest exit and host body restore
all passed. These were scripted guest inputs; no new physical-input or
post-composition screenshot acceptance is claimed.

Native point validation now accepts only exact requested coordinates or their
exact float32 representation. Lifecycle receipts wait for completed interpolation
(`f == 1`), exact SetWorldPos/readback and `applied_seq == pose_seq == seq`.
Fresh dead-state heartbeats preserve the interpolation segment while renewing
freshness, avoiding perpetual restarts before the acknowledgement point.
KCD2 closed normally; the temporary HUD installation was restored and is unarmed:
`runtime/evidence/gameplay-hud-restore-20261108-200522-bde3690e29a64d6993e50835c2c9ac99`.

Next required milestones are native NPC combat, Elytra and selective KCD
health/stamina suppression. Dedicated already-dead startup, immediate autorespawn
and cross-dimension travel remain unverified. Earlier furnace/crafting/mining
evidence below is unchanged.

## Furnace smelting and saved contents

WorldBlocks now admits the eight vanilla furnace facing/lit states. Aimed
right-click opens its actual FurnaceScreenHandler before food or placement,
while preserving sneaking, reach, obstruction and ownership checks. The UI uses
the existing inventory pointer and movement suppression path. Vanilla controls
fuel, recipes, cooking, output, experience and saved block-entity data.

Workstation use accepts a lit-only state change while its packet is in flight.
The ownership ledger also reconciles lit-only drift between the final snapshot
and world save on reopening. Orientation/type changes and replacement of a live
tracked FurnaceBlockEntity are rejected. Other container types, smokers and
blast furnaces remain excluded. Native binaries and compatibility pins are unchanged.

Actual-Minecraft two-launch check PASS:
`runtime/evidence/gameplay-furnace-20261108-190913-834b94abeeff40838604653fe6774655/verification.json`.
Ordinary GUI clicks loaded one coal and cobblestone, the vanilla 200-tick recipe
produced stone, and taking the output used the real furnace slot. The first
launch saved with stone count one, another cobblestone still inside the furnace,
1,374 burn ticks and 17 cook ticks. Reopening retained the real furnace and
remaining fuel, completed the second smelt and collected stone count two with
empty input/output slots. Both launches closed normally; no direct world,
inventory or block-entity writes. Actual furnace UI images, input suppression,
lit-state reconciliation and saved player/construction identity passed. Setup
used vanilla item/mode commands; this standalone check uses scripted clicks.
Assemble and 350 focused block-policy checks pass.

Coupled KCD2 automated PASS:
`runtime/evidence/gameplay-kcd-20261108-191255-2832045e36df4fab887f159310a14a61/native-furnace-verification.json`.
Real captured terrain and acknowledged native camera, production placement/use,
fuel and two smelts, close/reopen contents, output collection, actual FurnaceScreen
pixels and movement suppression all passed. Native composition/reprojection
advanced 134 frames over 4,997ms inside the 11-second UI dwell. Normal guest save,
host body restoration and resource cleanup passed. These are scripted guest
clicks with the live native bridge, not new physical-mouse or screenshot-level
post-composite acceptance. Furnace smoke/flame particles were not newly verified.
KCD2 closed normally; the temporary installation was restored and nothing is armed:
`runtime/evidence/gameplay-hud-restore-20261108-191430-f362d7bb2d6e4ff0928eb8879a34d8bb`.

Death/respawn remains a coordinated follow-up, detailed in
[the implementation plan](RESPAWN_PLAN.md). It needs actual death-screen routing,
same-player replacement reconciliation, supported captured-ground spawn selection
and an acknowledged native relocation. Ordinary pose velocity/freshness guards
must stay intact. The plan is inspected design, not an implemented feature.

## Vanilla inventory and crafting-table recipes

The sustained WorldBlocks session now accepts the real 2×2 inventory crafting
grid and server-opened 3×3 CraftingScreen. Crafting tables join the supported
palette, render/collide/save as ordinary owned blocks, and open through the
existing aimed right-click controller. Table use retains reach, obstruction,
ownership and vanilla sneaking rules, takes precedence over food, and does not
change the construction ledger. Mouse clicks route through the existing UI
adapter; Minecraft owns recipes, slot synchronization and result consumption.
Closing through E/Escape returns unused ingredients through the vanilla handler.
Movement is suppressed while crafting. Other containers/furnaces/enchanting and
recipe-search text/modifier shortcuts are not newly implemented or verified.

Actual-Minecraft crafting/save/reopen PASS:
`runtime/evidence/gameplay-crafting-20261108-185511-4a0d8c55afe64ef6b62f1a7fd1b2c3db/verification.json`.
Using 34 actual UI click/release pairs, three logs became twelve planks, one table,
four sticks and one wooden pickaxe. Production placement/right-click opened the
table; a spare plank returned on closing. Reopening retained the placed table,
pickaxe, three planks, two sticks and exact crafting statistics, then reopened
the same table. Both launches saved and closed normally. Setup uses vanilla
command packets; recipes are not auto-filled and inventory/world state is not
written directly. Captured UI shows the actual 2×2/3×3 recipes and result slots.

Coupled KCD2 automated PASS:
`runtime/evidence/gameplay-kcd-20261108-185158-2e27daa4e86a44c385f317e63dae89ae/native-crafting-verification.json`.
The same sequence used live captured terrain and the acknowledged native camera
without fixture camera writes. Native composition/reprojection advanced 158
frames over 5,002ms within the 11-second table-screen dwell. Actual crafting UI
pixels, input suppression, normal save, body restoration and resource cleanup
passed. These are scripted guest clicks through the production UI adapter, not
a new physical native-mouse or post-composite screenshot acceptance claim.

`Test-GameplayCrafting.ps1` repeats both Minecraft launches. `Test-KcdCrafting.ps1`
runs the coupled check or validates saved receipts with -VerifyEvidenceDirectory.
Assemble and 328 focused block-policy checks pass. KCD2 closed normally and the
temporary installation was restored; nothing remains armed. Restore receipt:
`runtime/evidence/gameplay-hud-restore-20261108-185502-f342a2d808184e869c16e79a1d916f78`.
Native binaries and compatibility pins are unchanged. KCD health/stamina widget
suppression remains pending, as do NPC combat, death/respawn and Elytra.

## Dropped items, timed mining and walking pickup

WorldBlocks now submits tracked vanilla ItemEntity models to the existing world
colour/depth layer, preserving stack models, bob/spin and count-dependent copies.
Collection is bounded to 256 eligible entities within 64m and captured coverage;
it sorts that bounded set by distance. Metadata reports the full count and up to
32 entity identities to stay within the frame protocol limit. Drop-only frames
are no longer classified as empty world frames. No replacement item entities or
inventory grants are used.

Actual-Minecraft two-launch verification PASS:
`runtime/evidence/gameplay-drops-20261108-183802-bed59b1055f749559106d8404ce27d3f/verification.json`.
Production controls placed and mined stone in Survival, consumed one stone,
added one pickaxe damage, rendered the server's cobblestone UUID (5,006 colour
pixels with matching finite depth), and collected it through two walking pulses.
Reopening preserved cobblestone count one, pickup statistic one, tool wear and
position; no mined block or collected entity reappeared. Both launches closed
normally. Earlier flat-terrain mining/pickup/reload also passed at
`runtime/evidence/gameplay-drops-20261108-182557-ed3adcf6a2e04411bb2a8cc86a83cef9/verification.json`.

The first coupled KCD run exposed a fractional-height terrain bug: vanilla drops
can spawn inside the placed block below captured ground. A server-only item tick
hook now resolves bounded terrain overlap through Entity.move, retaining the
actual stack, gravity and pickup. Only the installed terrain's injected shapes
are excluded during that single upward recovery; real block obstructions remain
checked. Unknown footprints, unrelated worlds and unbounded lifts are refused.
The fractional standalone test forces this case and verifies one actual recovery.
It uses setup command packets and scripted aiming/keys, not physical-input proof.

Coupled KCD2 verification PASS:
`runtime/evidence/gameplay-kcd-20261108-183922-1660051bed414aacb5545059f86757a1/native-drops-verification.json`.
The fresh tools world used its actual captured terrain and native camera. Mining
produced the same server UUID rendered into 2,122 colour/depth pixels; one terrain
recovery and one walking pulse collected it. Native composition and reprojection
both advanced 147 frames over 4,994ms inside the 11-second drop dwell. Native pose
application, normal save, body restoration and resource cleanup passed. No camera
override was used, so resetting one was unnecessary; the first receipt validator
incorrectly required a reset, and was corrected/replayed against these saved
receipts without repeating the game. This verifies the connected render/pickup
pipeline, not physical mouse input or a new screenshot-level native occlusion
acceptance. Temporary pre-walk source pauses held no movement keys.

`Test-GameplayDrops.ps1` repeats the fractional mining/pickup/reload check;
`Test-KcdDrops.ps1` runs the coupled check, or verifies its saved evidence with
`-VerifyEvidenceDirectory`. Assemble and all 37 collision ownership/geometry
checks pass. KCD2 closed normally; the temporary renderer installation was restored:
`runtime/evidence/gameplay-hud-restore-20261108-184144-3bf33b9ba0184d81911c225bcdb3c1e5`.
Nothing remains armed. Native binaries are unchanged by this feature.

The native health/stamina bars remain an explicit UI task. The verified whole-HUD
toggle is not enabled by default: sustained lease/restoration and dialogue,
subtitle and compass behavior need integration, or verified selective widget IDs.

## Survival food through the gameplay mouse controller

Held right-click with a main-hand FOOD component now calls vanilla interactItem.
A narrow redirect preserves that admitted hold when Minecraft's own use key is
up; it does not synthesize a use-key press or invoke block interaction under the
crosshair. Vanilla owns use duration, consumption, nutrition, effects and healing.
Release, attack, menus, selected item/slot/mode changes, stale authority and
shutdown cancel the hold. A new press is required after interruption.

Actual-Minecraft two-launch verification PASS:
`runtime/evidence/gameplay-food-20261108-175737-4ef70f7c300e42af90de52e819c84c7c/verification.json`.
The isolated Hands-profile world exercised the production controller, five
interruptions (release, slot, inventory, disabled authority, game mode), full
hunger refusal, two actual server-counted bread consumptions (food 11→16→20),
and vanilla regeneration (health 12→13). Reopening preserved health 13, food 20,
saturation 10, exhaustion 2 and four remaining bread exactly. Both launches saved
and closed normally. No direct health/hunger/inventory writes or synthetic use
key; setup used actual vanilla command packets. Scripted camera/input on a
synthetic terrain patch, **not a new live KCD2 or physical-input eating claim**.
The first fixture attempt lacked its required camera lease and stopped before
food testing; the harness was corrected, without relaxing movement admission.

`Test-GameplayFood.ps1` repeats both launches without manual input. Java compile,
323 block-policy checks and 230 input-protocol checks pass. The sustained profiles
inherit this control through their existing Blocks path; native binaries and
renderer pins are unchanged. General item/offhand use, combat, death/respawn,
crafting and dropped-item rendering remain unfinished gameplay work.

The actual-Minecraft Survival placement/release/held-mining regression also PASS:
`runtime/evidence/gameplay-blocks-survival-20261108-175905-ffeeff34593640869c1ffec4abea5362/verification.json`.
It confirms the shared mouse controller still places, cancels an early mining
hold, completes timed mining and cleans up normally. All test game processes
closed normally; KCD2 was not launched or modified for this increment.

## Camera scheduling and measured renderer overhead

Single-entry native descriptor copies now snapshot their source on the stack,
avoiding a temporary vector allocation while preserving overlap and overwrite
invalidation. Larger copies keep their full snapshot. Opt-in CPU profiling
(`MINECOME_DEPTH_PROFILE=1` before launching the test game) samples one in 256
callbacks per category/thread; ordinary gameplay does not run the profiling
clocks. Raw timing includes mutex wait/hold costs, not whole-frame GPU time.

Live baseline `gameplay-kcd-20261108-173023-7fab3a60a3ee483fb041b49f97281e74`
recorded 571,048 single-entry copies in its measured 15-second window, with no
larger copies. The optimized comparison
`gameplay-kcd-20261108-173541-7095d2de88a1409092026ce3d289e308` reduced sampled
mean descriptor-copy lock-held time from 2.879 to 2.286 microseconds per callback
(20.6%). Native presentation rates were 32.94 and 36.74/s respectively; this
single comparison does not establish a general frame-rate gain. The optimized
run passed walking/inventory/cleanup and camera collision (229 back/99 front),
with 155/155 stationary and 386/388 walking-sequence reprojected frames.

Camera publication also avoids the extra 10ms idle sleep when a prefetched
request already exists. It still returns through the outer pose/cancellation
pass, keeps the 40ms query floor and 5ms receipt poll, and preserves timestamps
and deadlines. The measured HTTP-to-log-observation gap includes our own delayed
polling; it must not be attributed entirely to the engine. The 44 host worker
contract checks pass, including pending/no-query sleep behavior, stale receipts,
pose fairness and cancellation. Focused native lock/copy tests also pass.
Saved standalone receipts: `runtime/evidence/depth-profile-native-checks-20261108/`.

Final combined run `gameplay-kcd-20261108-174025-18808e2f96c445fd9ddfc31282ec97fa`
passed six walking strides in each view, inventory suppression, first-person
return, normal save/cleanup and collision (297 back/99 front samples). It retained
165/165 stationary and 370/372 walking-sequence reprojected frames (99.46%), with
only two perspective-basis rejections and no camera-age rejection in those
intervals. Against the native-only comparison, HTTP completion to first observed
log bytes fell from 46.66 to 37.38ms, while total request-to-aim publication stayed
essentially unchanged at 74.56→74.28ms (last 64 saved samples). HTTP, dispatch and
publication variation offset the local scheduling gain. This is not evidence of
reduced overall physical-input latency. KCD2 exited normally and the temporary
installation was restored; no manual test was required.

## World colour and depth reprojection

Implemented a separate WorldBlocks rendering path that projects each captured
Minecraft world pixel into the current native view. Independent pixel quads
prevent triangles connecting unrelated depths; reciprocal-depth MAX blending
selects the nearest overlapping surface before resolving colour. Disoccluded
gaps remain transparent. HUD, hands and inventory retain their original pixels.
The first profile requires the exact 1280×720 guest capture; unsupported geometry
falls back to the existing strict camera-match checks.

Native proof now belongs to the exact current presentation, backbuffer and
selected depth source. Unknown/conflicting depth writers, dropped recording
callbacks and stale samples reject the proof. No previous-frame camera is reused.
Reflected matrix packing and projection jitter are preserved. GenericDepth
preservation mode must be 0; the integration does not change the user's setting.
The source camera must be valid within 250ms at image capture. The captured image
and current native proof each retain an independent 250ms presentation limit,
with a separate 0.75m/20° reprojection bound. Original timestamps, input/movement
leases and the strict same-UV 3cm match tolerance are unchanged.

Standalone validation uses the **actual compiled FX**, not duplicated shader
equations. D3D11 WARP passes camera translation/rotation/jitter, foreground
occlusion, draw-order-independent nearest overlap, depth discontinuities,
transparent gaps, unchanged HUD and the production 1280×720 grid. Hardware
readback verifies occupied output before GPU timestamps: median 0.393ms for 15%
occupancy and 0.634ms for 100%, maximum 0.847ms across the recorded five-frame
samples. These timings exclude uploads and compilation and are not live KCD2
frame timings. Evidence: `runtime/evidence/world-reprojection-gpu-20261108/`.

Final live comparison `gameplay-kcd-20261108-151825-4f3bbaf2222645ac9fd7366f5e11a058`
passes six walking strides in each third-person view, inventory suppression,
first-person return and camera collision (238 back/100 front samples). Reprojection
executes on 186/186 stationary frames and 354/356 frames (99.44%) in the fully
covered walking-sequence intervals, including release/inventory pauses. Both
remaining rejections are perspective-basis changes; no camera-age rejection
remains in those intervals. The preceding comparison reached 345/360 before the
render-only capture/presentation lease separation. This is not a physical-input
latency or subjective foliage-appearance claim. The final ambiguous-binding and
reused-command guards produced no false rejections in those intervals. KCD2
exited normally and the temporary installation was restored after the check.

The first failed comparisons retained walking, inventory and collision but exposed
incomplete command-recording callbacks, omitted descriptor-table layout variants,
and KCD2's fullscreen native depth-copy pass. Descriptor table variants are now
resolved, and complete recording callbacks are retained. The guarded copy path
recognizes the exact captured shader pair by size/SHA256 and must trace its current source view;
it does not exempt arbitrary unreflected writers. Shader captures and disassembly
remain outside Git. The actual auxiliary copy resizes 1707×960 to 2560×1440 and is
deliberately rejected; it does not block the selected native depth. Accepted copy
propagation itself has unit coverage, not live acceptance.
`Test-KcdWorldReprojectionEvidence.ps1` distinguishes nonzero
native reprojection execution from coverage and subjective foliage appearance.
Focused CTests pass, including 440 actual-FX checks after the lease change.
Concurrent KCD2/headless GPU measurements are slower than the unloaded figures
above: median 1.60/2.18ms, peak 2.20ms; both sets exclude uploads/compilation.

## Faster camera publication and stationary foliage stability

Implemented and live verified a shorter camera handoff. Each WorldBlocks camera
snapshot is published immediately after its native acknowledgement, before the
next HTTP query. The next query overlaps the legacy movement-view publication;
the worker still processes poses and cancellation between acknowledgements.
Each file keeps the original sequence/UTC and its independent 250ms age check.
The request timestamp now brackets the actual sample dispatch, after identity
validation and earlier split requests. Native Lua emits an immediate receipt
delimiter, with a 15ms host fallback for buffered replies.

Minecraft wakes its camera reader on file changes and its image publisher on
new frames. A new verified camera may capture after 25ms; duplicate views retain
50ms. Opaque-pixel conversion avoids redundant divisions, with exhaustive
colour/alpha equivalence coverage and unchanged raw depth bits. None of these
changes renew a stale sample or widen camera alignment tolerances.

Automated two-game evidence:
`runtime/evidence/gameplay-kcd-20261108-135115-2a216a227e374c5e9b779bb43700dadc`.
The strict saved-evidence foliage verifier passes **392/392 stationary frames**
over 4,996ms inside a 12,030ms dwell: zero readiness transitions and zero
camera-age, sample-age, source, position, basis or projection failures. The
earlier recorded stationary baseline was 325/441 with 79 readiness transitions.
Intermediate failed comparisons remain preserved; they were not relabelled.

The final 64 camera samples average 74.63ms between requests and 73.30ms from
request to renderer-file publication, including 14.36ms from ACK to publication.
These are transport measurements, not physical key-to-screen latency. The same
run passes six strides in each third-person view, inventory suppression,
first-person return and normal save/cleanup. Independent collision verification
checks 235 back / 100 front native samples with zero penetration. No user input
was needed. GPU capture completed all 621 enqueued frames with no busy skips or
fence-timeout polls.

**Remaining:** moving-view foliage flashing is not fully fixed. Two complete
walking/inventory intervals retained depth on 249/341 and 439/459 frames. The
latter had 18 position mismatches, one basis mismatch and one camera-age failure.
The current same-UV compositor cannot correctly combine two different cameras.
The next rendering change needs world-colour/depth reprojection to the current
proven native view, including disocclusion handling; hands/UI stay separate.
Do not replace this with a wider tolerance, renewed UTC, or stale matching proof.
The stationary pass also does not prove all foliage alpha/jitter behaviour.

Validation: Java assemble, 230 wire checks, 458 stream checks including actual
Win32 transport, 323 block checks; 35 Lua movement cases; 44 host-worker groups;
six combined block/terrain worker cases. A premature fixture-cancellation race
in the latter now waits for both required expanded dispatches within its original
deadline; final terrain ordering assertions remain strict. The new
`Test-KcdFoliageDepthEvidence.ps1` checks saved native counters and refuses to
overwrite evidence. Native addon/shader binaries did not change in this batch.
Current deployment and next implementation are in `docs/NEXT_SESSION.md`.

## Owned-block camera collision and integrated third-person walking

Implemented, compiled and live verified camera clipping against server-confirmed
owned Minecraft blocks. The producer uses actual `getCameraCollisionShape`
voxel boxes, including partial shapes. A bounded, atomic generation carries up
to 512 boxes for the existing 64-block ledger; poses bind the required generation.
The native camera sweeps with 0.12m clearance and combines the result with native
scenery clipping. Incomplete or mismatched geometry collapses the orbit to the
eye until a complete generation arrives; interaction reach stays eye-based.

The automated coupled-game test passed in both back and front perspectives:
six alternating strides each, cumulative travel 4.013m / 3.915m, maximum
excursion 0.808m, inventory movement suppression, first-person return and normal
save/cleanup. Sixteen PNGs record eight stages. Input was scripted through the
guest key adapter and vanilla client/server movement, not physical Windows keys;
the fixture does not write player position, velocity or camera. The ordinary
production bridge still applies its owned native player poses.

Evidence: `runtime/evidence/gameplay-kcd-20261108-124939-1ae7d0c08c614ae8b364b11f68b71051`.
`native-walking-verification.json` passes, and the independent
`camera-collision-verification.json` checks actual native camera readbacks:
69 back / 66 front samples, 45 / 66 clipped, zero segment penetration into the
expanded fixture boxes. The eight magenta blocks were prepared in a disposable
save, so this test does not claim new placement proof. Existing live placement
and aiming evidence below remains valid.

Two concrete failures found during this work are fixed: KCD's `GetHeadPos` can
freeze under the camera override while native feet move, and a concurrent server
observation could appear newer than a caller's earlier clock reading, falsely
clearing held movement. Camera following now translates the bounded initial
local eye offset with actual native feet and live yaw. Observation freshness
reads the immutable sample before the clock, retaining the 250ms expiry.
The passing run recorded zero source pauses while a movement key was held.
Original failed runs `33f9667359a04903968ddb5f69a64d06` and
`31f1499086f54a3ba18e3b39386108bc` remain preserved locally.

Focused validation: Java assemble, 323 block checks and 42 movement checks;
33 Lua movement cases; 39 host-worker test groups, including maximum geometry
chunking, malformed/replayed generations and cleanup. Native depth regressions
also pass. Reusable automation is `scripts/Test-KcdThirdPersonWalking.ps1` and
`scripts/Test-KcdCameraCollisionEvidence.ps1`.

The reported foliage/Steve flashing is a real remaining rendering issue. A
depth-source mismatch is fixed by retaining metadata per selected depth resource
rather than allowing an auxiliary target to replace it. The first moving run
still rejected camera alignment/age on many frames; no claim of fully resolved
foliage flicker is made from that run.

The final 31.469-second coupled run also passes all walking/collision assertions:
`runtime/evidence/gameplay-kcd-20261108-130101-5e1f8cec43244b5199caeffe9976f712`.
It adds a 12.046-second stationary back-view interval and checks 177 back / 65
front native readbacks with zero penetration. The guest now admits the newest
native camera at render-frame start as well as before clicks, removing up to one
50ms tick of waiting. The immutable sample stays pinned through perspective,
aiming, render and capture metadata; original timestamps and expiry limits remain.
Java wire tests pass 215 checks, including ten frame-admission regressions.

The stationary comparison establishes a remaining cause of flashing: in one
complete five-second interval, depth was available on 325/441 frames; all 116
rejections were guest camera age above 250ms, with zero position, basis,
projection or depth-source mismatches. Depth readiness toggled 79 times.
See `host-depth-analysis.json` and `native-depth-addon.log` in the final evidence
directory. This is whole-frame occlusion disabling, not proof of coplanar mesh
z-fighting. Transport/capture latency still needs reduction. Any remaining
temporal alpha/jitter artifacts need assessment after that correction; neither
the depth-source fix nor frame admission alone is claimed to cure all flicker.

Both games are closed and the renderer baseline is restored:
`runtime/evidence/gameplay-hud-restore-20261108-130327-0461c330d7f344349c5a0792b2abafa0`.
The current prepared bundle is `runtime/hud-camera-depth-20261108`; its updated
addon/profile is pinned. No manual test was requested for this milestone.

## Native third-person Steve, mouse look and aimed building

WorldBlocks now connects F5 perspective requests to the native camera and waits
for its acknowledgement before changing Minecraft's view. Schema 3 keeps the
player-eye interaction ray separate from the displaced render camera; reach,
mining and placement retain their existing checks. Native camera clipping uses
bounded scene raycasts. Henry's character slot 0 is hidden only while the
third-person override owns a known visible baseline; cleanup restores that
baseline without hiding the entity or disabling its physics.

Automated Computer Use acceptance in KCD2 passed for the back view: F5 displayed
Steve with Henry suppressed; mouse yaw/pitch worked; an oak slab was placed and
mined through the eye-based targeting path. The 243,069ms session recorded one
placement, two breaks, zero rejections, 11,072 player-render frames and 4,267
captures, then saved and exited normally. The second break removed one cell of
the disposable magenta wall during a Computer Use drag; this was an actual
mining input, not unexplained block loss. Evidence:
`runtime/evidence/gameplay-kcd-20261108-115405-eeaa84ce4ed44b948e9fb9b8b0bb3e65/verification.json`
and its `gameplay-session.json` / `capture/stream-result.json`.

Native cleanup returned `explicit_stop`, `camera_restored=true`,
`body_restore_dispatched=true` and `body_hidden=false`:
`runtime/evidence/gameplay-movement-20261108-115432-4def0261e48b421fba1b1fdfbf78b8d8/verification.json`.
The host now rejects failed terminal results or missing/failed camera/body
restoration proof, while retaining an earlier session failure as the primary
reason. This is restoration of an owned visible baseline, not a getter-backed
claim that arbitrary prior slot flags were recovered.
If bounded restoration fails, a later native Begin refuses
`prior_cleanup_incomplete` while the terminal state still owns the camera or body
restore obligation. It cannot silently adopt a broken prior view as a baseline.

Automated Java assemble and focused suites pass (353 HUD-input, 205 gameplay-wire,
300 block and 37 movement checks). Native input/chat suites pass (397 and 1,729
checks); Lua camera lifecycle tests and 26 movement cases pass. The host worker test passes
29 groups, including legacy behavior, all three perspective requests, independent
eye/render data and failed-cleanup cases. No input ABI or ReShade proxy change
was needed; the rebuilt Chat addon hash is pinned in the existing profile.

Third-person selection now rejects targets hidden by owned Minecraft geometry
between the render camera and eye-ray hit. The shared hover/client/server check
uses real voxel shapes, preserving slab/fence gaps and the 4.5m eye reach.
At this earlier checkpoint it did not yet clip the orbit camera against owned
Minecraft blocks; the milestone above adds that collision.

A subsequent native run verified front Steve, yaw/pitch and inventory mouse
suppression, but returning to first person exposed a buffered-log ACK failure:
`runtime/evidence/gameplay-kcd-20261108-120524-886c73ecc4424c8cab9a3bab93d87985/native-perspective-observation.json`.
Native mode 0 was emitted within 120ms; the host missed its unterminated log tail.
Flush-only requests during the existing 300ms wait now expose delayed receipts
without resampling, renewing their timestamp or extending the deadline. The
worker regression reproduced the failure and passes after the fix.

The final native run observed the full F5 cycle 0→1→2→0. Fresh schema 3 receipts
confirmed each requested mode, and the first-person hand, white crosshair and
hotbar remained visible after return. It recorded 2,481 player-render frames,
3,963 completed captures and no session/host failure; normal shutdown restored
the camera and Henry's visible baseline. Evidence:
`runtime/evidence/gameplay-kcd-20261108-121206-2ea48f96077f4763a45f489df5863e51/native-perspective-observation.json`
and its saved `back-view-aim.json`, `front-view-aim.json`,
`first-person-return-aim.json` and `host-movement.json`.
The agent requested stop at 226,920ms after the visual check; the launcher's
240,000ms duration assertion therefore failed. That original failure receipt is
preserved. This is perspective-transition acceptance, not a passed 240s smoke.

At this earlier checkpoint native third-person walking was unverified: Computer Use's brief W
taps recorded zero movement events. The separate actual-Minecraft player fixture
passed nine stages/18 PNGs, including 1.2915m matching client/server walking:
`runtime/evidence/gameplay-player-20261108-114203-c9f9e299830e417bbfc3a41b776a8ca4/verification.json`.
Owned-block camera clipping and repeated walking are now verified above. The
WorldBlocks/chat addon permits one accepted arm per KCD process; a same-process retry did not arm
and was stopped normally. Use a fresh KCD process for this profile.

Both games are now closed and the renderer baseline was restored:
`runtime/evidence/gameplay-hud-restore-20261108-121748-7a1474e0745449b7adc531ebdfc6fd63`.
The disposable fixture instance and original failed receipts are retained locally.
Broader host collision, full block coverage, Survival/NPC combat and Elytra remain
unfinished. Prior feature evidence below remains valid; do not repeat completed
acceptance sequences without a related change.

## 6 November: Steve body/equipment rendering and native camera capability

Implemented and compiled the real local-player renderer in WorldBlocks' separate
world/depth layer. It uses vanilla pose interpolation, limb animation, armor and
held-item features with classic wide Steve from installed Minecraft assets.
First-person arms/inventory use the same scoped skin. No copied game assets,
entity-position writes or native binary changes are involved.

Actual-Minecraft scripted acceptance PASS (6,534ms, nine stages/18 PNGs): back and
front views, equipment via real ChatScreen commands, walking animation, camera
follow, matching client/server 1.2915m movement, inventory suppression, first-person
body removal and hand return, saved state and clean shutdown. Every visible body
pixel has valid same-frame world depth. The initial extended fixture hit its
conservative movement forecast boundary before capture two; a shorter stride
fixed the fixture without changing production guards. Final evidence:
`runtime/evidence/gameplay-player-20261106-190337-1d5bd07bc530461584c97e10925786ab/verification.json`.
Assemble and existing 252 block/37 movement checks pass; focused review found no
rendering/cleanup regressions.

Native camera-only acceptance also PASS with no human inputs. The documented
CryAction camera override/reset pair was exercised behind the exact-tools process
gate. Back 0.25m/300ms and front 2.5m/1000ms matched requested camera readbacks,
preserved feet and restored the original camera/basis/FOV. Receipts:
`runtime/evidence/perspective-probe-20261106-185859-488f32f8b87542a89f4f7334c3cc3e5d`
and `runtime/evidence/perspective-probe-20261106-185915-1383a49e9aca47fab5e38ab2d389201b`.
The new probe has 23 Lua lifecycle cases and four offline runner scenarios; its
registered CTest passes. KCD was closed normally after restoration.

At this earlier checkpoint, native F5 and integrated third-person gameplay were
still pending. The 8 November milestone above supersedes that limitation; these
standalone/camera-only receipts retain their original narrower scope.

## Connected fences/walls and actual partial-shape walking

WorldBlocks now supports 12 dry fence types and 10 masonry wall types, including
all canonical vanilla arm/post states. Existing vanilla placement, neighbor
updates, rendering, outline, collision and ownership persistence handle these
shapes; no native binary or shader change is required. Wet states, gates, leads,
containers and other dynamic interactions remain excluded. Pinned bytecode and
all 22 multipart resources were inspected under
`runtime/evidence/connected-shapes-source-20261106` (not shipped).

Offline assemble, 252 block checks and 37 movement checks PASS. The actual
Minecraft two-launch check passes on its first run: real controller placement,
reciprocal fence/wall connections, removal restoring the original post, exact
save/reopen/mining, 1.5-block collision support and ten PNGs. All 22 registry IDs
and 1,812 dry state combinations are accepted; model posts and transparent gaps
are checked against real pixels. Evidence:
`runtime/evidence/gameplay-connected-20261106-163159-b21f62d6c2cb471caeb7be0fcdedb051/verification.json`.

The new walking check also passes first run (13.355s of actions): ordinary keys
step both client and server onto bottom slabs (Y64.5), up to stairs (Y65), back
to ground, and against a fence. Inventory W input keeps the player on the stair;
a real jump rises but cannot cross the 1.5-block fence. Blocks were placed through
the production controller, with no fixture position/velocity/block-state writes.
World/HUD rendering, authoritative feet/support, saved checkpoint and normal
collision/ledger cleanup pass. This is actual Minecraft acceptance with scripted
input, not native KCD walking acceptance. Evidence:
`runtime/evidence/gameplay-shape-walking-20261106-163317-1ae31f8068074029892b6de9bb052720/verification.json`.

Native automated fence acceptance also completed without user input. Creative
inventory supplied the oak fence; right-click placed it at (0,65,-3), connected
north to the existing full block. Computer Use observed the actual post, held
item and selection outline in KCD2, then its removal. Ledger revisions 14→15→16
confirm one placement/one break and the original six-cell wall preserved.
The 348,389ms run saved normally, acknowledged 40/40 input events and uploaded
6,052 frames with zero drops. Evidence:
`runtime/evidence/gameplay-kcd-20261106-164555-e4a786edaca946908957c3dfad578c43/native-fence-observation.json`.
This is native fence placement/render/mining acceptance, not wall or native
walking acceptance. Both placement and mining needed a second click; two
controller rejections were recorded, without per-rejection cause history.
Computer Use text entry produced no chat characters; real key input and inventory
worked. Do not count that attempt as native command-typing acceptance.

An earlier native attempt stopped after 167s when both 100ms input leases expired
(eligibility mask 3072), despite fresh frames/ACKs and foreground state. It saved
normally, not a Minecraft crash. BUSY deferrals recovered earlier in that run;
the specific renewal stall is unknown. Restart was needed before reattachment.
Preserved in `gameplay-kcd-20261106-163705-54fc956f14d241358d906fe949ec1eb8/native-connected-attempt.json`
under runtime/evidence. Keep this reliability limitation for focused follow-up;
do not loosen the ownership deadline to hide it. Both clients are now closed and
the renderer bundle restored:
`runtime/evidence/gameplay-hud-restore-20261106-165259-d72ea05e646f47a7b285a45cb719f705`.

## Native occlusion acceptance and mouse renewal repair

The missing mouse was physical: Windows reported zero present mouse devices,
matching KCD's DirectInput failure. Reconnecting restored two present devices;
fresh KCD startup initializes its hardware mouse. No driver or Windows setting
was changed, and input eligibility remains intact.

Actual Minecraft magenta-concrete models now pass controlled native occlusion
in KCD2. A native CGF cube in front hides only overlapping world pixels; moving
that same cube behind the Minecraft wall leaves the wall visible; removing it
restores the complete wall. Hands and hotbar remain foreground. Computer Use
observed these states directly, including the native cube before Minecraft
started. This proves opaque native geometry, not every foliage/NPC/material
path. The seeded wall is a visual fixture, not new player-placement evidence.

`Prepare-NativeDepthFixture.ps1` creates a new disposable instance from a closed,
owned native save with an empty block ledger. It preserves source hashes and
uses a vanilla 1.21.1 load datapack to seed the copied ledger's cells before
reconciliation. No game assets or saves are committed. The original source save
remains unchanged.

The first two visual runs exposed a separate input race: a BUSY renewal at the
proxy lock revoked capture and ended the session. The coordinated proxy/addon
repair leaves BUSY requests unapplied, preserving only the original lease
deadline. Eligible same-mode renewals pause forwarding, release held world
intents and require a successful recheck plus neutral recovery. Acquisition,
mode/drain changes, expiry and busy release remain fail-closed. This behavior is
gated to the rebuilt proxy's exact SHA256, independently of DXC availability.
Focused capture/adapter, forwarding, host-depth and FX compiler tests pass;
the adapter suite covers 816 checks. The Chat deployment profile pins the new
proxy, addon and verified build receipt.

Final live acceptance passes with the repaired build: 183,181ms, 3,141 uploaded
frames/zero drops, 14,218 native-depth compositions at the last sample, all 18
input events acknowledged and normal save/client exit. Three BUSY renewals were
deferred and recovered; Computer Use changed Creative inventory tabs before and
after recovery. Near/far/removal occlusion passed again in this same session.
Evidence: `runtime/evidence/gameplay-kcd-20261106-161735-3ee10184931741c48178183b37841036/native-depth-mouse-observation.json`.
The earlier visual runs (155723-06655f8c6f70409a86c7f70a27c0cdca and
160528-bc165c2b06d744ad8f4e242db791fe06) retain their premature BUSY shutdown logs;
the latter's unbounded-session receipt alone is not stability acceptance.
Both game clients are closed, the temporary native cube is removed and the
renderer is restored: `runtime/evidence/gameplay-hud-restore-20261106-162248-762efa63dc7246fa816d3632eff9d9bb`.

## Separate world, depth and foreground layers

Implemented and compiled schema3 format2: same-frame overlay RGBA, owned-world
RGBA and raw float depth, copied under one GPU fence. Minecraft hands/HUD and
inventory remain in the foreground; only owned models/outlines participate in
scene-depth comparison. The native compositor uploads one persistent three-plane
atlas, preserves the camera belonging to the resident upload, and keeps the
existing captured-ground pass as fallback. Flat/lab profiles retain format1.
The gameplay mapping capacity is now 24,883,456 bytes; logical dimensions and
input coordinates are unchanged. Malformed depth/camera/frame data fail closed.

KCD projection tracking uses reflected `CBPerViewGlobal` fields from actual
shader bytecode, public ReShade command callbacks, and CPU-visible upload buffers.
No guessed engine offsets or near/far constants. Native depth requires a fresh
matching camera/lens/viewport and the exact GenericDepth original/backup resource
association. Reading its source-specific metadata also requires the exact loaded
selective-r5 proxy SHA256. Unsupported/reflection-stripped shaders leave the
comparison disabled. The game actually uses DXIL (inside DXBC containers), with
engine-remapped registers/spaces. The reader now uses the game's hash-pinned
`Win64Shared/dxcompiler.dll` and resolves reflected registers dynamically. Actual
installed linearize/vegetation VS/PS reflection passes offline: 1,136-byte buffer,
respectively b0/space1 and b0/space3. The original source declaration b6/space0 is
not assumed to survive compilation. Installed shader evidence stays in ignored
`runtime/evidence/host-depth-source-20261106/`; game shader assets are not shipped.

Automated checks pass: Java assemble/456 transport checks, native stream framing
and shared-memory tests, actual DXBC reflection/projection tests, and both real
ReShade FX entrypoints. Actual-Minecraft independent plane/pixel check passes:
`runtime/evidence/gameplay-depth-20261106-151022-fba9233a74bb4c4fad770063eca892a9/verification.json`.
Paired model/outline/inventory/save regression passes:
`runtime/evidence/gameplay-world-blocks-20261106-151408-6da5602ad31f4809969fd27774dc5585/verification.json`.
That regression caught and fixed a startup condition requiring a hover ray to
render models; a valid render camera now suffices, as before. No fixture
thresholds or freshness checks were relaxed.

The first two native 90-second checks displayed the actual hotbar/held slab and
closed normally, but correctly failed full-session acceptance because input never
armed. The second isolates this to prearm bit512, mouse reason1/no_device and zero
mouse devices. KCD itself logs "no mouse installed" and fails its system mouse
creation with 0x80040154 before Minecraft attaches. No eligibility requirement was
removed. Evidence:
`runtime/evidence/gameplay-kcd-20261106-152656-d849056044ea4e41a26e85cd79d93742/native-mouse-failure.txt`.
The first stream published 1,628 frames with maximum gap86.2878ms; the second
published1,637/max96.8321ms. Neither run verifies input or native scene occlusion.

After the DXIL/register-space correction, the final 35-second native run verified
actual extraction and source association: 37,169 reflected shaders, 5,593 buffer
reads/zero map failures, 5,401 accepted views, 4,165 submitted views and 2,803
compositions with native depth enabled. 643 guest publications/max gap79.2234ms;
613 uploads/zero drops and 3,174 total compositions, normal client exit. Receipt:
`runtime/evidence/gameplay-kcd-20261106-153528-6e51e45c7a534d3da26669851edd994d/native-depth-observation.json`.
The saved scene contained no owned blocks and the same missing mouse device
prevented input activation. Visible block occlusion remains unverified; the
original full-session failure receipt is preserved. All temporary renderer
installations were restored, with both game clients closed. Final restore:
`runtime/evidence/gameplay-hud-restore-20261106-154102-5c8f3fda52834d8799461c59f58415ce`.

## Captured-terrain depth

WorldBlocks now writes the current immutable collision heightfield's finite
slabs into depth before rendering owned models and outlines. It uses the same
camera/projection, writes no terrain colour, restores render state, and clears
depth separately for actual hands/HUD. No native protocol, shader or binary
change. This covers captured ground, not native buildings/trees/NPCs or the
entire underground volume.

Actual-Minecraft depth fixture PASS on first run:
`runtime/evidence/gameplay-depth-20261106-143024-ca082235a246425b9920b905365d7ccc/verification.json`.
Seven fixed-camera PNGs use controlled render-only boxes through the production
pass. The baseline has 12,915 block/outline samples; nearer terrain hides all,
farther terrain retains all, partial cover retains 5,038/hides 7,877, and removing
the occluder restores all. No stray terrain pixels; hands/hotbar stay visible.
One real chat-supplied stone is placed/mined and the save closes normally.
Offline assemble and 181 checks pass. Relevant paired regressions also PASS:
`runtime/evidence/gameplay-shapes-20261106-143130-7c1c9b72f46e46229fc1d089ed760d48/verification.json`,
`runtime/evidence/gameplay-world-blocks-20261106-143230-3652ede30e8f4c3abad192d942d5f983/verification.json`.

Pinned API/source inspection:
`runtime/evidence/terrain-depth-source-20261106`. ReShade already exposes DEPTH,
but complete scenery occlusion requires a separate guest world-depth layer and
verified KCD projection parameters. The flattened HUD/hand/world RGBA stream
cannot safely implement it with a shader-only change.

The first native attempt exposed a Windows atomic-publication race:
`runtime/evidence/gameplay-kcd-20261106-143603-0d6361ff84f24c52b02e96f625694b94`.
Host-view sequence35 published, but aim remained34 when ReplaceFile returned
Win32 1175. The existing 100ms retry now includes that documented non-destructive
failure, preserving the original bytes/timestamp; 1176/1177 still fail closed.
Final errors identify the destination/code/duration. Focused host checks PASS10,
including actual file-sharing recovery. Combined worker checks PASS6 after fixing
their unrelated mock trajectory, which previously ended during startup before
terrain admission could run. No freshness limits or native guards were relaxed.

Automated native visual/input check PASS:
`runtime/evidence/gameplay-kcd-20261106-144335-b4b5531b272a4935a9b5bf42a72a9ba2/terrain-depth-observation.json`.
The saved pre-fix slab at (0,63,-4) stayed in the ledger but was hidden under the
sampled ground; hands/HUD remained visible. A real typed local setblock command
removed it. Two subsequent placements produced a visible double slab at
(0,64,-4), confirming the ground-height correction; left-held camera drag mined
it. This does not isolate exact top-face input or prove native stair/walking
behavior. The 192s session published 3,405 frames, with maximum publication gap
79.7135ms, 11,180 terrain-depth render frames, normal save/cleanup and no remaining
owned blocks. One preceding attachment was attempted during KCD loading and
timed out before arming (`c1ebb41dfe824114bc231d99f9337d4c`); no renderer crash.
Both games closed normally; prior renderer restored:
`runtime/evidence/gameplay-hud-restore-20261106-144842-fe11669edcab43c7aa118a3017b31f78`.

## Slabs and stairs

Implemented and compiled 30 dry slab and 28 stair block types in WorldBlocks.
Vanilla ItemPlacementContext selects replacement versus adjacent cells, allowing
same-cell double-slab merging even at the owned-cell capacity. Placement uses
actual vanilla entity collision checks instead of a full-cell box. Supported
item state overrides also receive a final shape collision check. Standing
support uses real collision boxes, including half-height treads. Existing server
reconciliation persists stair corner updates. Renderer/outline already consume
actual shapes; native protocol/binary and GroundCollision mixin are unchanged.

Automated paired actual-Minecraft PASS on first run:
`runtime/evidence/gameplay-shapes-20261106-135408-ff9f0a17c862498dbc143f812db5630d/verification.json`.
Real chat items and vanilla clicks place bottom slab, merge double, place top
slab, place north-facing stair and an east-facing neighbor; the first stair
becomes outer_right and returns straight when its neighbor is mined. Client and
server collision volumes/support heights pass. Eleven PNGs have zero mismatches
between predicted occupied/empty regions and actual pixels. Exact states survive
reopening, then all three remaining cells are mined and saved normally. This
checks collision queries, not a claim of actual player walking on the shapes.
Offline assemble and 181 focused checks pass. All 58 IDs match pinned resources;
API inspection is under runtime/evidence/block-shapes-source-20261106.
The existing cube/outline/inventory paired regression also passes:
`runtime/evidence/gameplay-world-blocks-20261106-135601-b89cee8489734b0089045ec6d89359e1/verification.json`.

Native partial check:
`runtime/evidence/gameplay-kcd-20261106-135937-1280e71f3aff4dd190245e8e70b6a848/shapes-observation.json`.
Computer Use supplied oak slab through vanilla chat and placed a visible half
slab at (0,63,-4). Its top63.5 was below the actual terrain hit63.614 and sampled
ground63.689, correctly preventing targeting through the host ground. Fixed
short-shape ground placement to use the next grid cell when otherwise buried;
it rejects a still-buried result and preserves full-height placement/obstruction.
The native session saved normally on focus loss, with no crash or stale frame
failure (5,336 publications, max gap81.993ms). KCD closed; prior renderer restored.
One pre-fix slab remains saved. Native merge/stairs and the ground correction
remain unverified; no manual test is required for this implementation milestone.

Final paired actual-Minecraft regression PASS:
`runtime/evidence/gameplay-shapes-20261106-141741-e1dac345d69a466abfab38b4408ec546/verification.json`.
Adds ground Y64.6 placement at Y65, targetable outline/support Y65.5 and mining using
a ray checked against the fixture heightfield. Thirteen PNGs plus all original
shape/save/reopen checks; zero occupied/empty pixel mismatches. Final offline
build and 181 checks pass.

## Hovered-block outline

Implemented and compiled in `-WorldBlocks`: the fresh admitted mining ray selects
the confirmed owned block, and the renderer draws its actual vanilla outline
shape with the vanilla black/0.4 line layer. Camera and ray share one publication;
UI, hidden HUD, third person, stale aim, native obstruction and reach suppress
the outline. No guessed target box or new native binary. Existing host depth
limitation remains.

Automated paired actual-Minecraft PASS, fourteen PNGs:
`runtime/evidence/gameplay-world-blocks-20261106-133430-88e40d3dc1904018b8fe47635874d13b/verification.json`.
The same camera/scene produces 2,529 changed edge pixels (1,265 darkened) for the
targeted log, zero changed edges for stale/obstructed/out-of-range samples, and
restores the border after inventory. The mask excludes crosshair/hands/HUD.
Four-type placement, exact save/reopen, mining and normal cleanup still pass.
Offline assemble and 117 focused checks pass.

Automated live KCD2 PASS, no human test:
`runtime/evidence/gameplay-kcd-20261106-133803-f26019fca51046919afbbf81a40eb7dc/outline-observation.json`.
Computer Use placed bricks directly on captured ground, observed black selection
edges, opened/closed actual inventory and observed the border return, then mined
the selected block. Two placements/two breaks confirmed, zero blocks left. A
camera drag mined the first block because it also holds left mouse; no separate
native look-away proof is claimed. The 121s session rendered 2,284 outline frames,
published 2,143 frames (maximum gap 82.144ms), saved and cleaned up normally.
Inventory capture confirms no outline. KCD closed and prior renderer restored.
Walking/flight and host depth were not tested by this stationary check.

## Actual Minecraft world blocks

Implemented and compiled `-WorldBlocks`, including Hands/Flight/Chat/Blocks/Movement
and optional Explore. Confirmed owned block states render through Minecraft's
actual baked models and textures using the captured native camera position,
direction, up vector and vertical FOV. Strict aim schema2 shares that camera with
the existing targeting path; old stone profiles retain schema1 and their native
mirror. WorldBlocks disables that mirror, so models are not drawn twice.

The bounded palette supports dirt, masonry, planks, logs, wool, concrete and
mineral blocks. Vanilla placement, mining and collision remain authoritative;
the ownership ledger now preserves canonical states, including oriented logs
and block-state item components. No Minecraft assets are shipped in Git.
Opaque full cubes only; capacity64 and Y56..80 remain. This layer handles
block/block depth, but cannot yet hide blocks behind KCD terrain or objects.

Automated actual-Minecraft paired check PASS:
`runtime/evidence/gameplay-world-blocks-20261106-131410-b90d6a6eca0246ed8d1c5c426c107399/verification.json`.
Real ChatScreen commands supply dirt, oak planks, bricks and oak log. Vanilla
controller clicks place four blocks, including `oak_log[axis=x]`; nine PNGs check
model pixels, clear surroundings, inventory hiding hands and closing back to
the world. A second launch retains the exact world/player/states, then mines all
four. Normal saves and collision/ownership cleanup pass. Root inspected PNGs.
Offline build and117 focused checks pass, as do9 host worker/contract checks,
Lua movement lifecycle and PowerShell parsing. These alone are not native proof.

Automated live KCD2 rendering/input PASS:
`runtime/evidence/gameplay-kcd-20261106-131615-e75830f6a946424d8b4b232771114561/world-blocks-observation.json`.
Computer Use supplied dirt and bricks through native Minecraft chat in the
preceding run, placed dirt directly on captured ground and bricks on its top,
and observed both actual textures over KCD scenery. First inventory opening
caused a380ms publication gap and a controlled save/shutdown under the existing
250ms guard. Native WorldBlocks startup now renders the actual inventory before
publishing READY, without weakening freshness or processing stale input.
The retry restored both saved blocks, opened/closed inventory with world pixels
preserved and hands correctly hidden/restored, then broke each with one aimed
click. It ran104s with1830 publications and max78ms publication gap; normal save,
host cleanup and native bundle restoration passed. Both games are closed.
An intermediate pre-arm attempt timed out while KCD was still loading.

No manual testing was required. This stationary check does not revalidate
walking, flight, frontier crossing or host depth. Player collision with owned
blocks and placement on captured ground already exist; arbitrary host wall/tree
surfaces and NPC block collision do not. Hovered-block outline is the next small
rendering feature. Full block shapes, third-person Steve, Survival/NPC combat
and Elytra remain required product work.

## Actual Minecraft hands and held items

Implemented and compiled `-Hands`, including Flight/Chat/Blocks/Movement and
optional Explore, on the existing HUD3/input6 Chat native bundle. No native binary
or renderer-proxy change. The normal `GameRenderer.renderHand` and
`HeldItemRenderer.renderItem` path supplies the player's actual skin/arm, selected
item model, equip/swing animation, lightmap and projection. Transparent clearing
now precedes that pass, and the GUI pass preserves its pixels. The skipped world
renderer's depth/lighting/dispatcher prerequisites are prepared explicitly from
inspected pinned 1.21.1 bytecode. Inventory/chat/third person suppress hands;
existing HUD-only labs keep their previous behavior.

Actual Minecraft image check PASS on its first run:
`runtime/evidence/gameplay-hands-20261106-124151-40b756f8a9a74603aeb42bfa6702df55/verification.json`.
Seven PNGs capture empty hand, held stone, unenchanted diamond sword, a vanilla
swing, inventory, restored sword and empty hand again. Actual hand-pass calls,
transparent clear regions and changed image bytes verify the result; normal save
and movement/block cleanup pass. Item commands use real ChatScreen input and
client/server inventory agreement. The swing is scripted through vanilla's
animation/packet API and does not establish native attack or combat support.
The image worker stays off the render thread; the run completed 92 PBO readbacks
without busy skips. Root visually inspected the actual PNGs.

Automated live KCD2 check PASS:
`runtime/evidence/gameplay-kcd-20261106-124608-4bcb28a9873c418fa72fbf184702f769/hands-observation.json`.
Computer Use observed the actual arm, typed `/give minecomelab stone` through
Minecraft chat, and observed the held stone over KCD2 terrain. Chat and Creative
inventory hid the hand layer; closing inventory restored the stone. The session
ran for 282 seconds, captured 1,985 hand frames and uploaded 5,010 HUD frames with
zero drops. All 40 native input events were acknowledged. Normal Minecraft save,
input/movement/block/terrain cleanup and native bundle restoration passed; both
games are closed. This check did not repeat walking, flight, attacks or terrain
frontier crossing. Native log `visual_verified=false` remains unchanged because
visual evidence is recorded separately rather than inferred from frame counters.

The layer retains the existing 20 FPS capture/aspect-fit compositor. It has no
host-world depth occlusion and uses the saved player's skin rather than forcing
Steve. This hands-only milestone did not cover non-stone world blocks (added
above). Third-person Steve, translucent/glint/special item
coverage, NPC combat and host lighting integration remain unfinished.

## Creative flight in sustained gameplay

Implemented and compiled `-Flight`, including chat, walking and blocks, with
optional `-Explore`. Native input 6 forwards Shift/Ctrl and preserves short Space
tap edges until vanilla consumes them. Actual Minecraft abilities handle double
Space takeoff/landing, ascent, descent and sprint flight; no forced flying state.
Inventory, chat, lost authority and terrain admission release controls and stop
flight inertia. Flight uses captured heightfield/owned-stone collision, conservative
braking bounds and an 18m feet ceiling above the original capture origin. The
native follower admits default sprint-flight speed only with the explicit profile.
Other movement profiles retain their speed admission and input behavior.

Actual Minecraft paired flight check PASS:
`runtime/evidence/gameplay-flight-20261105-202840-dbf5c73f022645229d03dd00213087c4/verification.json`.
Vanilla takeoff, ascent, descent, horizontal/sprint motion, inventory/chat
suppression, command mode changes and landing passed. A second takeoff saved
airborne at (0.502,67.619,1.602); reopening retained the same world/player and
vanilla flight abilities, then ascended/descended/landed. Both saves and collision/
ledger cleanup passed. This fixture uses ordinary input and real ChatScreen
commands, without ability or position writes.

Automated live KCD2 flight check PASS:
`runtime/evidence/gameplay-kcd-20261105-203016-5755cf27bbf549a3a956968e384a247a/flight-observation.json`.
Computer Use double-Space took off through the native bridge; a later Space tap
rose further. The actual KCD camera hovered while E opened/closed Minecraft's
Creative inventory, then double-Space landed with the hotbar still present.
Client/server each recorded 1,300 flying ticks and maximum altitude 2.438m.
All 15 native events were acknowledged; 2,130 HUD frames uploaded with zero drops.
Normal save and movement/block/terrain cleanup passed. This sequence does not
claim native horizontal/sprint/held-Shift, airborne reconnect or frontier crossing;
the actual-Minecraft fixture covers the flight mechanics separately.

Checkpoint handling also records current airborne/falling state on the server
cleanup thread before removing collision, avoiding a stale flying checkpoint
after a mode change. Falling checkpoints preserve accumulated fall distance and
resume through vanilla landing. Minecraft's actual `ServerPlayerEntity` constructor
sets 60 ticks of join invulnerability, so an immediate Survival landing after
reopening can correctly leave health unchanged. The bridge preserves that rule;
it does not force damage. Focused actual-Minecraft save/reopen PASS:
`runtime/evidence/gameplay-flight-fall-20261105-203651-2903172718104064b8ae261d787ddf7d/fall-continuation-verification.json`.
The actual Survival fall saved at Y67.274 with fall distance 4.844m; the unchanged
checkpoint reopened, accumulated 7.539m, naturally landed at player age 26 with
health 20 under login protection, and saved a grounded checkpoint with full cleanup.
The original paired receipt preserves the incorrect damage-expectation failure;
only resume was repeated after correcting the fixture and adding observations.
Final Gradle assemble and movement checks passed. Earlier flight and native proofs
precede this checkpoint fix; the focused continuation verifies the changed path.

Focused checks passed: native chat/input 1,425 and legacy input/movement suites,
Java movement 37, wire 193 and legacy HUD input 353, the gameplay Lua movement
suite and console batching 17. Launchers parse and forward `-Flight` through the
PowerShell 7 bootstrap. KCD2 closed normally and its prior renderer was restored:
`runtime/evidence/gameplay-hud-restore-20261105-203542-39a8a3005fc14292b98ce41f91b09092`.
No manual user test was required. Full host obstacle collision, arbitrary flight
speeds, Elytra, Steve/hands/general blocks and cross-game combat remain unfinished.

## Vanilla chat and commands in sustained gameplay

Implemented and compiled the separate `-Chat` profile, which includes walking
and blocks and can combine with `-Explore`. Input 6 extends the frozen input 5
contract with T/slash openers, Unicode scalars and explicit editing keys. The
existing v5 ReShade proxy is reused. Minecraft receives real `ChatScreen`
`charTyped`/`keyPressed` calls on its client thread; vanilla handles command
parsing, submission, completion and history. No direct command-execution shortcut.
ACK screen 2 identifies chat; the unchanged HUD 3 frame represents it as screen 1.
Movement/mining release before entry, typing cannot select hotbar slots, and
held controls must release before returning to gameplay. Old profiles stay separate.

Actual Minecraft paired check PASS:
`runtime/evidence/gameplay-chat-20261105-194848-15b871e71c884ede940e105526e4f985/verification.json`.
142 typed scalar events and 14 editing actions cover Unicode/surrogate deletion,
Home/End/Delete, cancellation, `/gamemode survival`, `/give @s minecraft:stone 7`,
invalid-command recovery and return to Creative/Survival. Twenty chat suppression
ticks keep the player still, followed by 0.642m authoritative walking. The second
launch retains the same player/world, Survival, seven stone and checkpoint, then
executes commands and walks again. Both save and clean up normally. This is
scripted real Minecraft UI evidence, not native keyboard acceptance.

An automatic combined `-Chat -Explore` KCD2 run exposed a pre-existing console
batch truncation: a Lua EOF parse error preceded camera lease expiry. Harmless
native probes established that the encoded request length, not decoded Lua
length, determines truncation. `GameplayMovementHost` now splits between complete
generated statements at a 2,000-character encoded-path bound, including endpoint
and flush overhead. Seventeen focused checks exercise the real worker/runspace,
four simultaneous calls, complete ordering, maximum 64-block payload and cleanup.
No source freshness limits or Lua motion behavior changed. Failed evidence and
exact probe requests remain in
`runtime/evidence/gameplay-kcd-20261105-195328-5cef5bd5d2cc496f9250bb9b1ecd87c7`.

The repaired combined native session PASS:
`runtime/evidence/gameplay-kcd-20261105-200138-efb79224a520488c99a493134b2a3a50/verification.json`.
89.538 seconds active, 1,595 uploaded HUD frames, 941 poses, 764 camera views and 1,231 console
requests, maximum encoded path 1,728. HUD composition was visually observed;
normal save and movement/block/terrain cleanup all passed. Computer Use taps of
T, slash and 2 produced zero native events, so this run does not prove physical
chat or movement. `chat-observation.json` records that limitation explicitly.

Native addon build and 648 chat checks pass, alongside existing gameplay/input
suites. Java gameplay wire 185 and legacy HUD input 353 pass; Gradle assemble and
PowerShell parsing/bootstrap forwarding pass. Actual Win32 translation verifies
plain/Shift/Caps behavior using nonmutating `ToUnicodeEx` flag 4. Keyboard-only chat
does not support clipboard, modifier selection, IME, dead-key composition, AltGr
or chat mouse clicks. The new profile also recovers a short unmodified tap when
ReShade reports a fresh release between two eligible up samples. It emits one
text event or a balanced editor/UI pair, without repeat state or transition
replay. Physical held-state sampling remains separate. Ambiguous modifier taps
are suppressed; this is not a queued character stream or complete event history.

The rebuilt native input then passed an automated live KCD2 command check:
`runtime/evidence/gameplay-kcd-20261105-201229-cf98ac724f5f4ce2a7b84e588b1f4bee/chat-observation.json`.
Computer Use opened slash, typed `/gamemode survival`, and pressed Enter through
the native bridge. The real server logged Survival and the visible KCD2 frame
showed vanilla command feedback, hearts and hunger. All 21 native events were
acknowledged: 17 text scalars, one opener pair and one submit pair. This establishes
native command entry with automated key taps, not human typing speed or flight.
The session ran 206.458 seconds, uploaded 3,737 HUD frames with zero drops, and
saved/cleaned up normally; 2,947 console requests stayed within the encoded bound.
KCD2 was closed normally and the prior renderer restored with the matching Chat
bundle. No manual user test was required.

## On-demand terrain in sustained gameplay

Implemented and compiled `-Explore`, which implies blocks/movement and reuses the
existing input5/HUD3 native profile. The same console worker requests neighboring
8×8m terrain tiles when actual server movement approaches an uncovered edge.
The base origin and protocol identity stay fixed. Both Minecraft collision owners
must install the immutable successor and the coverage cache must persist before
controls resume. Block ownership and native bounds grow with acknowledged terrain.
Up to64 tiles, offsets[-8,8] and64 owned stones; no eviction or full-world collision.
Unknown/steep terrain remains a boundary rather than fabricated ground.

Actual Minecraft paired test PASS:
`runtime/evidence/gameplay-terrain-20261105-191017-ee2686489a414ba49e3ab306887d2b3e/verification.json`.
The first launch admitted a synthetic east tile during play, crossed the former
X4 boundary to X5.821, placed ground/top stones on added terrain, broke the upper
stone, verified20 inventory suppression ticks and later walking, and saved X5.179
plus stone(7,64,0). Reopen retained the same two-tile digest/world/player, walked
again and broke the saved stone without another admission. Zero block rejections;
normal saves, terrain ownership and collision/ledger cleanup passed.

Live KCD2 acquisition PASS in693ms:
`runtime/evidence/gameplay-terrain-capture-20261105-191937-77679be45b4d4619be9b208946fca580/verification.json`.
81 actual terrain rays, nine numbered batches, exact lattice/shared-edge checks,
one published admission and explicit native timer cleanup. This is a read-only
capture component test with a scripted frontier request. No native player movement
or coupled Minecraft admission is claimed. No manual test was requested.

The checks caught and fixed three integration issues: frontier acquisition began
after the conservative walking guard stopped movement (now requests at3.25m from
the edge); KCD's logger truncates long records (now nine bounded batches plus a
compact final receipt); native intermediate coordinate arithmetic rounded the
last row across a float boundary (now adds one combined integer offset, preserving
the requested lattice). Tolerances were not loosened. Earlier failed receipts
remain under `runtime/evidence/gameplay-terrain*`; no false success replacement.
Admission close/drain and pending-generation publication races were also fixed.
The host rereads durable acknowledgement after reading a block snapshot to cover
concurrent publication. All cleanup commands remain independent on failure.

Focused checks passed: Java terrain42/admission42/blocks68/movement14/world21,
Gradle assemble, six combined-worker scenarios, terrain host9, movement host9,
blocks host9, and all three registered gameplay Lua suites (movement11/blocks8/
terrain8). KCD closed normally; no renderer deployment changes this iteration.
Physical expanded walking/building acceptance remains deferred to a larger
milestone. Commands from KCD, Creative flight, general blocks, Steve/hands,
cross-game Survival/combat and Elytra remain required unfinished product work.

## Persistent stone construction in the sustained session

Implemented and compiled a separate `-Blocks` gameplay profile (input protocol 5,
HUD schema 3). It implies sustained movement and uses normal vanilla placement
and mining packets, exact native camera rays, server-confirmed stone ownership
and a persistent ledger bound to the same world/terrain origin. No seeded cube,
inventory reset, block-action demo cutoff or deletion of Minecraft construction
on stop. The native mirror owns at most 64 corner-aligned entities and removes
only those display entities when the session ends or its heartbeat expires.
Inventory and world mouse events are distinct; native camera look is preserved.

Actual Minecraft paired check PASS on the first attempt:
`runtime/evidence/gameplay-blocks-20261105-182327-bc99a613c7d245f0849181bd7549a97c/verification.json`.
The first launch used actual vanilla ground/top/side placement (3), broke the two
added stones, walked before/after inventory, verified 22 inventory suppression
ticks and saved one owned stone. Zero rejected actions; 0.857m client/server walk.
The second launch retained world/player identity, the stone, inventory and player
location, then broke the saved stone. Both normal saves and collision/ledger
cleanup passed. These were scripted standalone controls, not physical KCD input.

Native input/profile tests passed: 328 gameplay and 397 channel/contract checks.
Java checks: blocks/aim 61, wire 56, movement 14 and world 21 passed; `assemble`
passed. UI-only input 3 and movement-only input 4 artifacts remain unchanged.
A scoped Survival-mining mixin prevents the vanilla client from cancelling an
admitted held action each tick. Actual Survival check PASS on the first attempt:
`runtime/evidence/gameplay-blocks-survival-20261105-183226-f248758e20ea483394859d689b53ada4/verification.json`.
Placement consumed one stone (64→63); an early release retained the block; a
second held attack mined it with an iron pickaxe (10 preserved ticks). Normal
save, ledger and collision cleanup passed. This does not establish NPC combat,
native drops rendering or the complete Survival loop.

The new native profile ran for 92.242s with 1,650 uploaded HUD frames, zero drops,
1,045 server pose updates and 826 exact native camera/aim samples. Computer Use
saw the hotbar/crosshair and moved the native camera down; the dual ray correctly
classified terrain at approximately 1.79m. Two mouse edges were acknowledged;
the empty-world attack was rejected as expected. Its E key tap was not recorded,
so this is not a keyboard/inventory or block-placement acceptance result.
Evidence: `runtime/evidence/gameplay-kcd-20261105-182859-d32d4ea23f7d42b7874b830b3a280ecc`.
The guest saved/closed cleanly, but the session's overall verification failed:
the host missed the asynchronous block-terminal log record, even though KCD
logged explicit stop, zero entities and cancelled timers. The worker now emits
a read-only flush while awaiting cleanup records; a regression reproducing the
unterminated final line passes. Preserve the failed receipt as evidence.

Native mirror follow-up PASS in 1.004s:
`runtime/evidence/gameplay-block-mirror-20261105-183456-8ca9a1db2e6a49be986c9b889a85bf76/verification.json`.
Two synthetic native cells were created with exact corner-pivot local/world
boxes and zero rotation. Reconciliation removed the upper stone; explicit stop
removed both owned entities, count zero and timers cancelled. This verifies the
native mirror and terminal readback, not a coupled Minecraft placement or new
physical block-input acceptance. Focused PowerShell checks: movement host 9,
blocks host 9, combined worker 2. Registered Lua suites: movement 11, blocks 7.
Both games closed normally. All six prior renderer files restored/hash-verified:
`runtime/evidence/gameplay-hud-restore-20261105-183621-994152be36fc4bbe891dc2ef1a9d0a4f`.

Scope remains stone only on one fixed captured 8×8m patch, mapped Y56–80.
Rolling terrain, general blocks, commands from KCD, Steve/hands, health/combat
integration and flight remain required unfinished product work.

## Sustained walking, terrain binding and saved location

The separate `-Movement` gameplay profile now connects vanilla Minecraft walking
to imported KCD ground and an ongoing native position follower. It uses input
protocol 4 alongside HUD schema 3; UI-only protocol 3 and bounded labs are preserved.
There is no 15-second movement cutoff or automatic return to origin. Inventory
releases movement; the last clean grounded position and captured terrain origin
persist with the world. Stop returns native controls and cancels owned timers.

Actual Minecraft walking PASS: 35.038s, early and post 21-second walking, real
inventory suppression/resumption,636 HUD frames and both collision threads.
Saved position X1.291498509/Y64/Z0 was restored exactly on reopen; the resumed
player walked another 1.2915m, retained Creative abilities, and closed normally.
The initial reopen validator falsely compared Gson float objects with parsed
decimals. That validator was fixed and only the shorter resume phase repeated.
Combined evidence:
`runtime/evidence/gameplay-20261105-175426-6f1e55fbef314baabc1bb94deeec5011/walking-resume-verification.json`.
Inputs/camera are scripted in this standalone check, not native physical input.

Actual KCD2 connection PASS, host 60 FPS:
`runtime/evidence/gameplay-kcd-20261105-175248-793be9188b3642d9b4b8f793e4221e6e/verification.json`.
The guest ran 41.717s on a fresh live 81-point capture. 601 authoritative poses and
401 native camera samples passed; 734 HUD uploads, zero drops, 2487 submissions.
Computer Use showed the Minecraft hotbar/crosshair in KCD. Native stop was explicit,
timers cancelled, checkpoint saved, collision removed, and guest exited normally.
No input events were recorded: this establishes sustained native attachment/HUD,
not new physical walking acceptance. A late automated W tap was outside the active
stream and supplies no movement proof. No user test was requested.

Focused checks passed: 21 world, 19 wire, 14 movement, 353 existing HUD-input;
88 native gameplay, 383 native input, 8 Lua lifecycle and 9 host worker/contract.
Windows atomic camera/pose writes now tolerate brief sharing conflicts without
renewing old capture timestamps. Capture reuses the verified listener ownership
helper instead of the unreliable CIM listener-state query on this machine.

Current scope is one 8×8m sampled patch with frontier braking, not free roaming.
Block mirroring, rolling terrain admission, host command typing, flight and Steve/
combat remain required work. New gameplay currently allows one session per KCD
process. Both games closed normally; six prior renderer files restored and verified:
`runtime/evidence/gameplay-hud-restore-20261105-175526-28eada4f3a554adabf82d57466a0edea`.
See [GAMEPLAY_SESSION.md](GAMEPLAY_SESSION.md) for the exact development commands.

## Persistent session foundation — actual Minecraft save/reopen passed

The separate gameplay entry reuses `MineCome-Gameplay` with an owned world UUID,
preserving its inventory, game mode and player state. It does not seed/reset a
disposable Creative lab on each launch. Regular lifetime is explicit stop/peer
closure, bounded by a 24-hour session identity; short freshness leases remain.
Bounded lab profiles and their verified walking/block behavior are unchanged.

Actual two-launch proof:
`runtime/evidence/gameplay-persistence-20261105-170217-435f802075d347c982b362d2e32c75d9/verification.json`.
Creation ran for 35.2 seconds, saved normally and reopened the same world/player.
Seventeen apples, an iron pickaxe, Survival mode, health16, food11 and the changed
regeneration rule survived. Vanilla command packets changed Creative/Survival
abilities on resume. This verifies guest commands, not typing commands from KCD2
or actual flying. Bootstrap collision is vanilla superflat, not imported KCD.

The native gameplay addon and v5 ReShade proxy compile with schema3 HUD/input,
neutral automatic activation and F8 stop. The v5 keyboard lease captures only UI
keys outside inventory; KCD retains native world movement and camera. Minecraft
authoritative walking/terrain/blocks are **not connected in this new profile**.
Connected guest rendering reuses the verified hidden-window cleanup path.

Java world/protocol checks and existing HUD regressions passed. Native profile,
adapter, stream and input checks passed; full pinned v5 proxy build/export passed.
See [GAMEPLAY_SESSION.md](GAMEPLAY_SESSION.md) for entry points and limitations.

Native smoke PASS with KCD2 launched at60FPS:
`runtime/evidence/gameplay-kcd-20261105-171621-b063422fa5d64d6fa67539bff318d787/verification.json`.
The guest ran40.546s; native input automatically armed,733 frames uploaded with
zero drops and2498 compositor submissions. A Computer Use frame visibly showed
Minecraft's hotbar/crosshair on the native world. Explicit stop saved normally,
closed both peers, completed input cleanup and kept Minecraft hidden until exit.
No input events were recorded, so this is sustained composition/lifecycle proof,
not a new inventory-controls or movement acceptance. No manual test was requested.
Both games closed normally afterward; all six original renderer files were restored
and hash-verified. New v5 binaries remain staged, not currently installed. One
gameplay session per KCD process is implemented; same-process rearm remains work.

## Product target and physical-controller admission checkpoint

The user confirmed Steve/hands/equipment, Minecraft health/hunger and combat with
KCD2 NPCs, general building/mining and reference parity, including vanilla commands,
Creative flight and Elytra/rockets. [PRODUCT.md](PRODUCT.md) defines the required
scope and delivery order. These are not established by current Creative stone labs.
Next: a sustained reusable gameplay session, general visuals and Survival/combat.
Manual acceptance remains deferred to a larger milestone.

Terrain admission now connects the existing physical walking controller, HUD,
owned-block ledger and inventory. The stable original origin and full planned
imported-cell reservation survive server-first, then client admission. Held input
resumes after the pause; the existing seed survives and uses the same block ledger.

Fresh actual-Minecraft evidence:
`runtime/evidence/hud-physical-fixture-20261105-161657-96911b0ddfd345fabdbc5851d073af57/verification.json`.
Client/server reach X=8.836764818m and return within 0.029064m. Five movement pulses,
six block actions, inventory suppression/resumption and cleanup pass. Admission
takes 100ms with advancing trace; there are 113 walking HUD frames and 10 beyond
the old edge. All 190 imported cells remain air. Source hashes/trace are verified
and Minecraft exits normally. Inputs/rays are scripted; this does not verify new
native physical input or visible KCD composition.

The October30 run completed its game sequence but its validator wrongly demanded
one binding application per press. Admission releases and reapplies a held key.
Validation now preserves first-application latency and requires an intervening
release for reapplication; missing/unordered/misattributed bindings still fail.
The old failed receipt is unchanged; the fresh run establishes the pass.

Explicit native buffered extension replay and `Test-CoupledPhysicalExtension.ps1`
are implemented but the new native run is pending. The wrapper captures terrain,
runs Minecraft, then replays its server trace in an already-open tools world.
It claims sequential replay, not simultaneous HUD composition. PowerShell5
forwarding now preserves fixture/replay parameters. Existing corridor bounds,
15s+1s physical duration and 400ms host lease are unchanged.

Java `check` and `remapJar` passed during implementation; the fresh fixture build
and game run passed. Focused PS checks: fixture258, wrapper36, extension entry18,
buffered receipts126 and replay26. Lua:106 simulated-engine movement cases.
No manual test requested or native DLL changed; latest Minecraft session closed.


## Terrain grows during walking — automatic two-game checks passed

Implemented one adjacent-tile admission while Minecraft is walking. A strict
three-tile capture plan retains the original coordinate anchor and all existing
collision geometry. At X=4.5 the controller releases its movement keys, installs
the successor collision map on the server thread, waits for a fresh matching
observation and installs it on the client thread. Walking then resumes beyond the
old X=8 edge, reaching at least X=9.5 before returning. Coverage grows from 12×8m
to 16×8m; cleanup releases the exact generation on each thread. Existing physical
corridor profiles and their limits are unchanged.

The read-only KCD sampler uses 243 terrain rays. All three tiles are captured
before walking; only collision admission happens on approach. This is not yet
repeated streaming or integration with physical walking/blocks/inventory.

Automatic real-Minecraft check on captured KCD terrain passed:
`runtime/evidence/hud-stream-20261030-141708-0f1698cc05b742ae865fbef561b6abda/verification.json`.
Both threads reached X=10.044m and returned within 0.166m of their start. Two HUD
frames covered the handoff, 34 the extended area and 43 the return. All 190 imported
cells remained literal air, both collision maps were released and Minecraft exited
normally. No post-settle position corrections occurred.

The automatic two-game follower also passed:
`runtime/evidence/coupled-ground-extension-20261030-141952-bc914da302d44129b61d2202ebcb02a8/verification.json`.
It verified 50 fresh real-server frames / 50 delayed KCD receipts, crossing and
return, exact KCD restoration, normal Minecraft exit and restored FPS settings.

A targeted review caught a handoff wait that could stop publishing poses while
KCD's 400ms lease remained active. The wait now keeps publishing only fresh advancing
server observations. The dedicated delayed-handoff regression passed:
`runtime/evidence/coupled-ground-extension-20261030-142552-c0239cd2416e439f9d2955f733ad642c/verification.json`.
Its actual 604.25ms handoff published 5 fresh trace samples; 56 frames/receipts reached
KCD, both Minecraft threads reached X=10.030m, and 11/35/44 HUD frames covered
handoff/extended area/return. Cleanup and player/FPS restoration passed. The 600ms
fixture is explicit; normal admission has no artificial delay. Deadlines and
leases were not enlarged.

Java compilation, focused data/geometry/trace/mode tests, PowerShell capture and
proof tests, and 104 Lua movement cases passed. Changed shared receiver paths also
passed the existing corridor/physical regressions. `remapJar` succeeded. Native
DLLs were unchanged. These runs use scripted controls and a standalone HUD receiver;
new physical controls and visible KCD composition are deliberately not claimed.
The assistant-owned fresh KCD world was closed normally after restoration; no
manual testing was requested.

Automatic entry points and scope: [movement lab](../kcd2/MOVEMENT-LAB.md#terrain-extension).
Continue integrating the handoff with physical walking and the owned-block ledger,
using combined automatic fixtures. The user has deferred manual tests to a larger
milestone.

## Focused KCD2 cutoff check passed — user accepted

The user-started `CutoffCleanup` check passed in KCD2. Run
`c79b036835ea489a9183166bbb2b99ee` confirmed one top-face placement, automatically
removed both owned stones on client and server, then continued walking and HUD
publication. The user answered **“worked fine”** to the explicit question about
automatic disappearance, the HUD remaining visible and the later step.

The controller verified 156 forwarded movement frames / 156 native readbacks,
144 protected imported cells, completed support/stone cleanup, player restoration
and restoration of the original FPS cap. Minecraft exited with code 0. Two W
presses were recorded, including one after block cleanup. Evidence:
`runtime/evidence/hud-walking-aimed-20261030-135944-4e85c9966916415fa1b48be044b86054/verification.json`
and the separate `manual-acceptance.json`. The generated proof remains unchanged;
visual acceptance is explicitly the user's report. This focused northward check
did not recross the old east boundary or repeat inventory, already covered by
prior evidence. No repeated cutoff acceptance check is needed.

## Live startup ownership check repaired

The first 30 October retry was blocked before gameplay by the TCP ownership check.
A direct bounded HTTP capability query succeeded, while Windows' listener-only
owner table returned the unique 127.0.0.1:1403/KCD PID row with inconsistent
`dwState` metadata (0/1 instead of 2). Sentinel-prefilled buffers reproduced it.
The guard now derives listening status from the documented
`TCP_TABLE_OWNER_PID_LISTENER` selection; exact address, port uniqueness, PID,
executable hash and process start checks remain. Six actual ephemeral-listener
checks passed, including wrong PID, wildcard/different loopback, duplicate-port
and stopped-listener rejection. Fresh KCD preflight passed.
Evidence: `runtime/evidence/cutoff-startup-20261030-134317/diagnosis.json`.

The assistant-started HUD run `b0ca8e2fffef45ba92f5a11cf6b6c868` then timed out
waiting for F8: zero input events and zero movement frames. The prompt-window
check found only 6 seconds remaining, so no late user prompt was sent. Minecraft
exited normally and the original KCD FPS cap was restored. This is not a test
of the cutoff repair. Evidence:
`runtime/evidence/hud-walking-aimed-20261030-135251-daff777e3805480e8b1ff19755b86db5/verification.json`.

The expired arm was archived with its receipt and a fresh world launched.
The user now starts `Start-HudWalkingAimed.ps1 -Scenario CutoffCleanup` directly;
a cyan READY line gives instructions in the terminal. This removes chat delivery
from the activation handoff without extending any lease or deadline. The next
run passed with user acceptance, as recorded above.

## Cutoff cleanup repaired — automatic and focused KCD checks passed

The 12-second aiming cutoff now drains dispatched actions, removes only the
confirmed owned stones, waits for matching client/server AIR, and removes the
owned support before publishing final closure. The HUD and camera continue
through that work. Cleanup retains the original 12s active / 3s drain limits;
imported terrain remains protected. Cleanup evidence is separate from gameplay
breaks and is bound to the early closed receipt and final guest/native proof.

Captured-terrain automatic regression `1e3cd9bdc0f14acdb02a255888f9887f` passed:
upper placement confirmed at 11.235s, cutoff at 12.009s with two stones, complete
closure at 12.143s. Two HUD frames were captured during cleanup; both client and
server reached X=4.823781m, all 144 imported cells stayed unchanged, and inventory
suppression plus 0.995m of later walking passed. Evidence:
`runtime/evidence/hud-physical-fixture-20261030-132516-1e3cd9bdc0f14acdb02a255888f9887f/verification.json`.

The unchanged six-action captured-terrain sequence also passed after the repair:
`runtime/evidence/hud-physical-fixture-20261030-132657-f8d29441c7dd49f7b8141d4a0579ad2d/verification.json`.
Maximum X=5.082572m, 11 crossing and 16 block HUD frames, 144 protected cells,
top/side place and break, inventory and resumed movement. Both runs verified
source hashes, movement traces, cleanup and normal Minecraft exit. Their input
and host rays are scripted; native HUD composition is not established by them.

Compiled Java and focused checks passed: physical 454, aim gate 32, aimed proof 67;
PowerShell fixture 253, relay/closure 238, controller 257 and corridor entry 27.
The explicit `-LateCutoff` fixture is opt-in. `-Scenario CutoffCleanup` prepares
one shorter native acceptance check (place once, leave both blocks, watch cutoff
and later walking). No native DLL change was needed. The focused KCD check has
now passed above; preserve the failed 29 October result below unchanged. Do not
repeat unrelated control/latency checks.

## Combined live follow-up: cutoff cleanup failure

The user confirmed walking and top placement, then the Minecraft HUD disappeared.
Run 44fdf3a60e624f0c921598176f9ccb04 reached client/server X=5.8844196m, crossing
the old edge. 124 frames were forwarded with 119 readbacks; KCD player and FPS
restoration passed. Bootstrap and top placement were confirmed; no breaks arrived.

The top click arrived 11.155s after first movement. The fixed 12s aim cutoff closed
logical authority at 12.029s with two stones and incomplete owned-world cleanup.
Camera lease expiry at 12.802s followed shutdown; it is secondary. The prompt
incorrectly allowed about 15s. Full combined acceptance remains failed.

Evidence: runtime/evidence/hud-walking-aimed-20261029-233406-8c36e85079df4280baed80031ea905d0/.
This was the pre-repair failure. The automatic reproduction and repair above
supersede its next action; the original failed result remains unchanged.


## Corridor walking with aimed blocks — ACTUAL-MINECRAFT PASS; KCD LIVE PARTIAL

The explicit `-CorridorWalking -RepeatSession` combined profile is implemented.
It joins the existing extended walking controller, hotbar/inventory and aimed
stone bridge over the immutable 12×8m capture. A fixed owned support beside the
terrain places the seed at (-1, floor(initial player Y), -5); top and EAST-face
placement stay outside every protected imported cell. The host controller binds
the same capture, tile hashes, player anchor and corridor follower profile.
Live capture and standalone fixture provenance remain separate.

Both automatic actual-Minecraft fixtures passed:

- Flat run `6016bca217f14dd68cb1cbf8619287d2`: maximum X=4.961m, return within
  0.0083m, 160 protected cells and 15 HUD frames during block interactions.
- Captured-terrain run `3f46a989741d4bde982e7b1e522341b6`: maximum X=4.823781m,
  return within 0.117886m, 10 crossing HUD frames, 15 block-interaction HUD frames
  and 144 protected cells. Six vanilla actions confirmed bootstrap, top place,
  upper break, EAST place, side break and seed break. Inventory suppression,
  resumed movement, cleanup, source hashes and movement trace verification passed.

Evidence is in `runtime/evidence/hud-physical-fixture-20261029-232349-6016bca217f14dd68cb1cbf8619287d2/verification.json`
and `runtime/evidence/hud-physical-fixture-20261029-232502-3f46a989741d4bde982e7b1e522341b6/verification.json`.
These use scripted controls/rays and a standalone HUD receiver. They do not
establish physical input or HUD composition in KCD2. The first fixture exposed
an old zero-yaw assumption; mode validation and both constructors now share the
explicit -90-degree corridor heading while legacy fixtures retain zero degrees.
The original failed evidence remains intact.

The repeat/aimed bundle `runtime/hud-compositor-walking-corridor-aimed-20261029`
is now installed with the existing pinned `c5353e4b…` addon. The explicit
physical-to-repeat transition verified all six owned files and changed only the
addon; no DLL rebuild was required. Update receipt:
`runtime/evidence/hud-update-20261029-232323-f10b39f3ff864a2594295efb575eba1d/update.json`.
The expired plain physical arm was archived with exact hash and dead-process
checks. A fresh KCD2 world is open for `TopFaceInventory`; combined corridor live
acceptance did not pass; see the latest cutoff-cleanup result above.

## Physical corridor HUD and controls — LIVE USER ACCEPTANCE

Foreground run `2a2b53983db449b59979f21dd60637d5` passed 157 source points and
delayed native readbacks, 862 actual Minecraft HUD frames and exact player
restoration. The user reported: “it worked all fine, still a bit choppy/delayed
but it's okay. continue”. Walking with the HUD, hotbar controls and inventory
movement suppression worked. Remaining subjective choppiness is recorded.

Client/server maximum X was 3.5762478m. This check did **not** cross the original
X=4 edge. The earlier recorded-controller native replay reached 4.82378m; keep
that separate from foreground input/composition acceptance. Any further live
crossing check should be batched with the next integrated milestone.

Evidence:
`runtime/evidence/hud-walking-20261029-230705-6f95a1b3caab42aca886a805b844e9d9/manual-acceptance.json`
and its adjacent `verification.json`. KCD PID52208 was closed normally afterward.
At that point, the installed bundle was the plain physical profile in
`runtime/hud-compositor-walking-corridor-20261029`, with pinned addon `869fc9a8…`.
The repeat/aimed bundle in `runtime/hud-compositor-walking-corridor-aimed-20261029`
was staged only. Its subsequent installation is recorded above. The updater
passed 34 new transition checks and 171 existing profile checks without rebuilding
a DLL.

## Physical controller on expanded terrain — AUTOMATIC CONTROLLER/REPLAY PASS

Added an explicit extended physical walking/HUD corridor profile, preserving the
initial settled anchor, two-tile provenance, rectangular bounds, source timing
and exact collision cleanup. Combined corridor aimed blocks were added afterward,
as recorded above; the existing 8×8m combined live result remains valid.

Captured-terrain fixture `d8dfe1edd3724a999ecf91083f4fc6f2` passed: client/server
X=4.824m, return within0.118m, five W/S pulses, inventory movement suppression,
253 HUD frames including10 crossing frames, source hashes and cleanup. Native
replay `fbfc11b45b9843a9b2fc467ba2ae2275` passed156 forwarded/readback points,
actual KCD displacement4.824m, maximum actor error0.000031m, exact restoration
and FPS restoration. This validates recorded controller playback; it does not
claim foreground physical input, native HUD composition or visual smoothness.

The first captured test requested X=5.5 and hit the existing conservative coast
braking guard during a small descent. Its failed evidence97e91b7da1ee45f3adf16f10bf511513
is retained. The test now turns at X=4.5, fully beyond the original edge including
the whole player footprint. Production braking and all limits are unchanged.
The runner also handles empty startup logs and can retain an owned test world
for setup diagnosis, avoiding repeated reloads. KCD54112 was closed normally.

The physical bundle was staged separately with an exact repeat-to-physical
update preflight. Its subsequent installation and foreground acceptance are
recorded above; current installation state is in NEXT_SESSION.md.

## Expanded terrain drives KCD walking — AUTOMATIC TWO-GAME PASS

The new coupled corridor route follows real Minecraft server observations across
the two-tile 12×8m surface while preserving the original capture alignment.
It requires terrain from the exact running KCD process, exclusive mode/trace
identities and the inset rectangle; existing physical/native-HUD profiles are
unchanged. Paused Minecraft input still publishes advancing, fresh server
observations, preventing an unnecessary follower lease expiry.

Walking controller `3c51920138ab4cebab27a93304458ed8` passed: 36 forwarded frames,
35 delayed native movement readbacks, actual KCD X displacement 6.076m from the
capture origin, a return across the old X=4 edge, settled return and exact saved
origin restoration. Maximum camera error was 0.058m, below the unchanged 0.15m
limit. The native standalone receiver accepted 471 actual Minecraft HUD frames;
collision/input cleanup, normal Minecraft shutdown and original FPS restoration
passed. KCD PID31304 was then closed normally. No manual test was needed.

Evidence: `runtime/evidence/coupled-movement-20261029-215241-3c51920138ab4cebab27a93304458ed8/verification.json`.
Fresh terrain capture: `ground-corridor-20261029-215241-996020b00b0a4151aaace5cbe265de63`.
Run `scripts/Test-CoupledGroundCorridor.ps1 -LaunchTestWorld` to automate a fresh
world and both-game walking check; omit the launch flag to preserve an existing
loaded world. PowerShell 7 is selected automatically. This does not establish
physical input or native HUD composition over the corridor, or rolling terrain.

The optional `-IncludeJump` remains a failing diagnostic. Controllers
`608fc0a02eeb466c8d2ba61d3846de99` and `0522c94041d54470bfd3fce629a71254` completed
actor movement, return, restoration and Minecraft/HUD proof, but recorded native
camera-height deviations of 0.295m and 0.363m during landing. Actor readbacks matched
every target exactly. A single 1ms-cadence experiment did not solve it and was
reverted to the original 40ms cadence/budget. Both failures remain intact. The
explicit walking profile skips jump, rejects jump trace phases and uses a distinct
proof kind; all camera/position/freshness bounds remain unchanged.

Focused validation passed: Java terrain/trace 2264, mode 183, legacy physical 383;
Lua follower 96; PowerShell corridor follower 103, legacy coupled 97, trace receiver
16 groups, wide profile 68, corridor helpers 39 and legacy ground helpers 134.
An old-process capture was also rejected against the actual new KCD process.

The complete one-command fresh-world route then passed independently as controller
`123b870a55fe4ff1bdd40d64a8f45588`: 38 forwarded frames and native readbacks, maximum
actual X displacement 5.872m, camera error below 0.051m, 480 HUD frames, full
restoration and cleanup. The wrapper closed its owned KCD PID52588 normally;
no KCD or Minecraft client remained. Evidence:
`runtime/evidence/coupled-movement-20261029-215918-123b870a55fe4ff1bdd40d64a8f45588/verification.json`.

## Joined terrain with a fixed origin — STANDALONE ACTUAL-MINECRAFT PASS

Two overlapping wide captures now form one immutable 12×8m collision surface,
retaining the first capture's coordinate origin. Capture validates all 162 terrain
rays, stationary player, overlapping heights/normals, source snapshot, exact game
identity and both raw tile hashes. Minecraft builds the whole map before publishing
it and releases only its exact world/run/hash owner. Existing live bounds remain
unchanged; rolling replacement and live KCD following over the join are next work.

Real capture `5eb9ebb1940f49599ffd2b74e3ae9524` passed in KCD PID 41288, which was
then closed normally. Actual Minecraft run `bbbe7a8590f54996a14896d1a7e79e48`
passed on that capture: client/server walked 5.544m to X6.044 beyond the original
X4 edge, jumped/landed and returned within 0.063m. The standalone native receiver
accepted 321 real HUD frames, with 41 beyond the old edge and 23 during return.
No post-settle corrections; underlying vanilla cells remained air; both proxies
and held controls released. KCD compositing and physical input were not exercised.

Evidence:

- `runtime/evidence/ground-corridor-20261029-205630-5eb9ebb1940f49599ffd2b74e3ae9524/verification.json`
- `runtime/evidence/hud-stream-20261029-210115-bbbe7a8590f54996a14896d1a7e79e48/verification.json`

The first capture attempt timed out before sampling. Capture now performs bounded
readiness queries before its single module-load attempt and records preparation
failures. A synthetic actual run then stopped for client/server disagreement; the
first captured run crossed and jumped but stopped on an expired synthetic hold.
Corridor-only input backpressure and release-before-tick handling resolved those
specific failures without relaxing existing bounds. Original failed evidence is
retained. Passing focused checks: Java geometry/sequence 1827, mode 123, physical 383,
collision ownership 25; PowerShell capture 33, preparation 11, corridor proof 23 and
existing ground 134; Lua capture 8. No native addon change or manual test this turn.

## Wider-area gameplay and facing bootstrap — LIVE PASS

The user confirmed two combined runs worked in the same KCD2 process: the stone
appeared ahead, walking and top placement/breaks worked, inventory suppressed
movement, and walking resumed with the HUD visible. First run
`d2aece664fe444988e368d8d1b9860f0` passed156 movement frames/readbacks, restoration
and native retirement `generation=1 state=idle`:
`runtime/evidence/hud-walking-aimed-20261029-201902-52c493592de141e0b67dc87c5e97a35d/`.

Second run `2ed8bd8b0e6e4ea2aef1cf0ce3a01ae8` completed gameplay, wrote
`input_completed` and exited0. Its controller had already hit the112s limit,
roughly3s before that completion record arrived. It therefore withheld the
retirement proof, and native retirement reported `cleanup_timeout`. This confirms
same-process gameplay reuse, not final exhausted-state acceptance. Original failed
evidence is retained:
`runtime/evidence/hud-walking-aimed-20261029-202118-2cc13e07fda8437eb95a7a775735371a/`.
The separate `post-run-audit.json` passes nine existing retained-evidence checks,
including all156 readbacks, exact restoration, scenario completion and resource
cleanup. It preserves the original failure and grants no rearm authority.
Both games were closed normally afterward and the final expired arm archived.

The controller now permits up to5s of receipt-only waiting after trace completion,
aimed cleanup, stopped camera and native restoration. A117s limit measured before
the unchanged120s GPU lease preserves a3s restoration reserve; GPU restoration
also precedes JVM shutdown waiting. All238 focused controller checks pass.
Replaying the retained terminal and real result time fits a conservative budget
by906ms, although the old exact pre-budget timestamp was not recorded. No new live
retirement pass is claimed, and original input/freshness limits are unchanged.

## Facing bootstrap — IMPLEMENTED / COMPILED / MINECRAFT PASS

Wide walking/aiming now selects its initial owned stone support from the captured
footprint perimeter nearest a fresh validated host-camera heading. It retains
the existing height, reach, ownership and terrain protections. Narrow support
remains fixed at x2. The selected support and source heading are recorded in
`stone_bridge.build_support.selection`. No native repeat-session code changed.

The preceding live controller `0ee4decd20b24fe2b8bf35cb0208589c` registered F8 and
confirmed a native stone spawn, but the fixed eastward stone was outside the last
recorded view. Pressing F8 again cancelled normally; no crash or movement pass was
established. Evidence:
`runtime/evidence/hud-walking-aimed-20261029-195358-02a76a68a7334a3c94a6d6587267071b/`.

Actual Minecraft facing fixture `49ac63b83cfe43519c197ed0ca5e9c94` passed all six
vanilla block actions, walking, stationary inventory, resumed walking, complete
cleanup and source-hash verification. Its support was `(-1,63,4)`, with UP/NORTH
placement. Evidence:
`runtime/evidence/hud-physical-fixture-20261029-201042-49ac63b83cfe43519c197ed0ca5e9c94/verification.json`.
Optional standalone command:

```powershell
& './scripts/Test-HudPhysicalMovementFixture.ps1' -ExtendedWalking -WideWalking -AimedBlocks -FacingSeed
```

The first fixture `16494f36467843a0b4a2de33d46bf0a6` completed its six actions but
failed after Windows blocked a camera-file replacement. The fixture-only writer
now abandons that 100 ms-old publication and publishes a new sample on its next
update. Production's 300 ms reader allowance is unchanged. Java compilation,
ground-patch checks and physical-movement checks passed before the actual fixture.
The subsequent live runs above confirmed wider-area KCD composition and gameplay
reuse. Final native retirement acceptance remains pending.

## Repeat build startup — AUTOMATIC PASS

The installed repeat add-on loaded into a fresh pinned KCD2 process with its exact
module hash, successful registration, executable compatibility and HUD shader
compilation. The world reached RUNNING and a read-only 81-point terrain capture
passed. No arm file or accepted input/frame session appeared. The owned test world
closed normally. Evidence:
`runtime/evidence/hud-repeat-startup-20261028-25139366d6ed4d678c606c774269f31b/verification.json`.
The initial tail-only readiness observer missed the load marker amid log output;
the full fresh log plus terrain readback verified readiness instead. This confirms
startup only; live controls, composition and two-session retirement remain pending.

## Repeat-session installation — VERIFIED, LIVE ACCEPTANCE PENDING

With both games closed and no leftover arm files, the guarded updater verified
both six-file bundles, disabled the owned proxy, installed the staged repeat
add-on and re-enabled the proxy unarmed. Installed-profile verification passed
without further changes. Receipt:
`runtime/evidence/hud-update-20261028-182335-a328f8eca0994dd0927935076feb99e2/update.json`.
Both games were closed at that checkpoint; no new live result was claimed. NEXT_SESSION.md starts
with the exact launch commands and two-session acceptance steps. No new launcher
or repeated game test was needed for this preparation.

## Larger area — SCRIPTED TWO-GAME MOVEMENT AND COMBINED MINECRAFT PASS

The existing coupled harness now supports `-WideWalking`, retaining explicit
scripted provenance, authenticated live terrain, original deadlines and restoration.
Run `6615c9eb30984caa91463af12a5e5ac6` passed: 3.018 m client/server movement,
jump/landing, 25 forwarded poses, 24 confirmed KCD player/camera updates, restored
position and frame cap. Evidence:
`runtime/evidence/coupled-movement-20261028-173613-6615c9eb30984caa91463af12a5e5ac6/`.

Wide walking also supports `-AimedBlocks` in the actual Minecraft fixture. Run
`0c33d84d3f504c638765c9a9b3d74535` used the captured KCD terrain and passed 2.587 m
walking, six top/side placement/break confirmations, inventory suppression, resumed
walking, 71 walking HUD frames and complete cleanup. Imported terrain was unchanged;
source hashes matched. Evidence:
`runtime/evidence/hud-physical-fixture-20261028-174140-0c33d84d3f504c638765c9a9b3d74535/`.
The initial combined run exposed a diagnostic screenshot limit at cleanup; the
validated combined fixture now permits exactly its nine known stages, retaining
the existing eight-state limit for other modes. Focused Java, Lua and PS checks
pass. Both games closed normally; no installed addon or persistent setting changed.
Physical input, KCD HUD composition in the wider area, and the two-session addon
still need their batched live acceptance. These scripted results do not establish
continuous free roaming or those remaining checks.

## Larger fixed walking area — IMPLEMENTED / COMPILED / MINECRAFT PASS; KCD LIVE PENDING

Optional `-WideWalking` connects an 81-point KCD capture to Minecraft collision,
physical HUD input, trace admission and the KCD follower. The captured footprint
is 8×8 metres with a four-metre radial movement limit; default sessions retain
their previous area. Explicit area selection and matching receipts are required
throughout. Existing timing, vertical, inventory and restoration limits remain.
Combined aiming moves its owned support outside the larger imported terrain.

Automatic Minecraft fixture `997f5dd5373e46a1bccd7a0d954211d1` passed: client and
server each reached 3.234 metres, beyond the old two-metre limit; five input pulses,
72 walking HUD frames, zero inventory displacement, later movement and complete
cleanup. Evidence is in
`runtime/evidence/hud-physical-fixture-20261028-170749-997f5dd5373e46a1bccd7a0d954211d1/`.
No physical input or KCD composition is claimed by this fixture. Focused Java
checks (ground1567/physical345), Lua checks (ground16/movement90), wide PS checks58
and relevant existing controller/fixture checks pass. KCD was not launched; no
installed addon was changed. Live larger-area acceptance remains pending, and
continuous terrain streaming remains unfinished.

## Repeat sessions — IMPLEMENTED / COMPILED / OFFLINE VERIFIED; LIVE PENDING

The opt-in walking-repeat addon now integrates the existing two-generation policy:
fresh channels, queues, input gates and diagnostics; render-thread hide/capture
retirement; retained same-size GPU resources without a new GPU wait. Native input
faults, failed cleanup, stale identities, changed image size and a third session
cannot rearm. Controller completion is hashed and bound to the old arm/process;
the next explicit invocation archives that arm only after the native retirement ACK.
Existing installed artifacts and the frozen walking-aimed profile remain intact.

Built the new addon and staged `runtime/hud-compositor-walking-repeat`. Targeted
native input/movement/world/rearm tests pass. Controller checks179, repeat checks33
(including retained actual successful-run evidence), and profile checks155 pass.
These establish compilation and automated behavior, not a live two-session result.
No games were launched or installations changed for this work.

## First-use admission warm-up — OFFLINE PASS, LIVE COMPARISON PENDING

`Initialize-HudWalkingAimedAdmissionWarmup` now exercises the real snapshot reader,
foreground query and settled policy before Minecraft launches. It uses a separate
create-new `diagnostic-aim-view.json` and disposable synthetic policy state; query
results are discarded. It grants no authority, creates no permits or clicks, sends
no HTTP and never writes the live view path. Existing input clocks and limits stay
unchanged. Bounded per-click timing fields now separate selection, final admission,
send and total processing, including rejection/error paths, without per-click file IO.

Focused warm-up15 and controller179 checks pass. Retained offline measurements:
`runtime/evidence/hud-aim-admission-offline-20261028-161412-d64f9fe773c4410f80ae35f279f3e7c0/warmup-comparison.json`.
Snapshot first/repeated calls cost24.9087/1.7074 ms; settled policy56.2046/1.1871 ms;
foreground1.9812/.0408 ms. These are isolated startup/function measurements, not
game-input latency or proof that the live first-click failure is fixed. The latest
live comparison below predates this warm-up and remains failed.

## First-click comparison still expires; cleanup cutoff reached — FAILED

HUD `1ec548ae2a1f4e42b60c54c79ab3b771`, probe `18efa61cbae141d383077103d1a3c324`:
`runtime/evidence/hud-walking-aimed-20261028-160030-18efa61cbae141d383077103d1a3c324/`.
This comparison includes the duplicate-admission removal below. The first click
still gets stale result 3 before reaching the HUD arena. Controller observation to
dispatch takes 132 ms (physical edge to dispatch 176 ms); the second takes 33 ms and
places successfully from the same position. The subsequent break also succeeds.
The user confirms second-attempt placement without stepping back, then reports
that the HUD disappeared after breaking the added block.

The original seed remains when the existing 12-second aim cutoff closes. Closure
reports owned_count=1 and incomplete guest/support cleanup; the controller therefore
fails and stops the relay/HUD. It forwards 125 movement points, restores KCD's player
through failure cleanup and receives native removal/authority-cleanup acknowledgment.
Minecraft saves and exits with code 0; the complete scenario did not pass. Preserve the earlier
full side-face pass separately. No input lease or cutoff was enlarged. First-use
processing is under automated investigation; no latency improvement is established.

## Combined side-face placement, inventory and resumed walking — LIVE PASS

HUD `557a41b52b7142bfa9fd98e999074f08`, probe `af23ad5d4c154c0b8de845fee2508f9a`:
`runtime/evidence/hud-walking-aimed-20261028-154714-af23ad5d4c154c0b8de845fee2508f9a/`.
`SideFaceInventory` passes 156/156 movement updates and KCD readbacks, WEST-face
placement, added-block and seed breaks, inventory suppression and resumed walking.
The inventory window lasts 1994.2718 ms with 209 observations, zero client/server
displacement and a subsequent accepted S step of .222952 m on both sides. There
are 665 camera samples with no worker failure, full aimed/support cleanup before
follower restoration, zero remaining owned stones and Minecraft exit 0. Native
input closes normally at its 30,000 ms activation limit with 27/27 events acknowledged.

The user confirms it worked, but needed another placement click after stepping
back. Request 1 / permit 47 was rejected as stale (`input_unavailable`, result 3),
with permit-derived capture age 505.5376 ms against the existing 500 ms limit;
`vanilla_queued=false`. It never reached Minecraft's placement/collision check.
Request 2 / permit 75 placed successfully at age 303.225 ms, followed by two
confirmed breaks. Thus this proves the completed side-face sequence, not reliable
first-click placement. The user's feedback is separate from primary machine flags.

The retry includes the camera snapshot reader repair and exact prompt-deadline
metadata. Java maps the existing monotonic stream start to UTC once; controller
READY output reports absolute deadlines. `Read-HudInputPromptWindow` re-reads
identity, liveness and the current clock before a human prompt, preserving the
existing controller margin and all gameplay/freshness limits. It rejects legacy,
expired or too-short metadata. It does not claim to observe F8 activation itself.
The fresh pre-prompt check returned 32 seconds, and the user was offered 20 seconds.
Prompt checks29, controller checks159, Java compilation and inventory checks35 pass.

## First-click processing reduction — AUTOMATED PASS

The earlier side-face run's first click was captured at 15:48:20.006, observed by
the controller at 20.093 and dispatched at 20.196 UTC. Its permit was already
installed at 19.910. The 505.5376 ms guest value measures original permit-derived
age, not physical click age; the click itself spent 190 ms before dispatch. There
is no per-function timing evidence attributing all 103 ms of controller processing
to one check.

`Invoke-HudWalkingAimedClicks` performed the same settled/foreground admission
twice consecutively. It now performs it once in the sender's final BeforeDispatch
callback, preserving exact owner checks, original edge/permit timestamps and the
subsequent 250/350/500 ms freshness bounds. No denied edge is retried. Controller
169, relay 165 and permit 23 checks pass, including expiry during final admission
with no HTTP dispatch or intent recorded. This removes duplicate work; live
comparison results must establish whether first-click responsiveness improves.

## Repeatable session lifecycle — STANDALONE PREPARATION

`kcd2/hud/rearm_policy.hpp` now defines a single-owner policy for at most two
explicit sessions in one game process. A second session requires generation-bound
closed-input acknowledgment, empty event queues, retired renderer ownership,
released/drained mouse capture, producer exit and verified controller cleanup.
Replayed identities, changed image dimensions and incomplete retirement are
rejected; session failure prevents rearm. Owner snapshots are values, so an old
callback cannot silently inherit a later generation through a reference alias.

The dedicated `hud_explicit_rearm_policy` CTest builds and passes 363 assertions,
including setup assertions; independent review found and corrected the alias
hazard. This is not connected to any addon, arm script or live profile. KCD still
needs restarting between current tests. Integration requires generation-owned
worker/channel state and renderer retirement without a render-thread GPU wait.
Existing one-shot profiles and installed artifacts are unchanged.

## Side-face retry received a stale activation prompt — INCOMPLETE

HUD `ee5f7e5f0b704689ba94acec6ca987b9`, probe `5fa3810b938b4ff1bcd83158945b51b5`:
`runtime/evidence/hud-walking-aimed-20261028-153111-5fa3810b938b4ff1bcd83158945b51b5/`.
The controller's buffered READY line still advertised 42 seconds when retrieved
at 15:32:36 UTC. The user prompt was sent at 15:32:44.138 and promised 35 seconds,
but the guest ended its activation wait at 15:32:47.550: only 3.412 seconds later.
The user pressed F8 immediately, saw the hotbar, then saw it disappear after W.
This was an invalid test opportunity, not evidence of a new gameplay crash.

The guest records `waiting_60s_complete`, no accepted input or movement, and
normal Minecraft exit 0; KCD remained alive. There were 823 camera samples with
no camera worker failure. `user-feedback.json` preserves the user's observation;
`prompt-timing-diagnosis.json` matches the chat's question timestamp to native
closure, and `reshade.log` preserves the original native receipts. Primary machine
visual flags are unchanged. Do not infer successful side-face play from this run.

## Computer Use keyboard attempt did not activate the bridge — INCOMPLETE

HUD `8e968faa4bf340209f2c8b838d40de94`, probe `bd53c4362e0646b28c6540363e4a152e`:
`runtime/evidence/hud-walking-aimed-20261028-151957-bd53c4362e0646b28c6540363e4a152e/`.
This retry selected the default `WalkingBreak` scenario. Computer Use's
`@oai/sky` `press_key` calls returned for F8 at UTC-ms 1793200869912 and slot 2 at
1793200886465, but neither registered in the HUD input bridge. The guest finished
with `input_cancelled` / `waiting_60s_complete`, zero applied input events and
`host_armed=false`. There were 811 camera samples, zero forwarded movement points
and no started movement; Minecraft exited normally with code 0.

No camera snapshot read failure occurred in this run. Because the bridge never
activated, this is not a completed walking test or a live validation of the reader
repair during movement, and it supplies no side-face evidence. The reason the
keypresses did not register is undetermined. Computer Use has successfully closed
and relaunched the test games, but autonomous gameplay controls remain unverified.

## Combined side-face attempt stopped on a camera snapshot read — FAILED

`SideFaceInventory` run `aee7bfb17fa54dc18a665f767468af67`, probe
`0c7a45dd698f49ec990a414dfb3dc028`, evidence:
`runtime/evidence/hud-walking-aimed-20261028-150753-0c7a45dd698f49ec990a414dfb3dc028/`.
The controller's `Get-Content` read of `host-view.json` in `HudGroundMovement.ps1`
failed with a Windows sharing violation. Only 74 source points were forwarded and
70 delayed readbacks were retained; this is partial movement evidence, not a
successful side-face scenario. Failure cleanup restored KCD's player and stopped
the relay. Minecraft reported the stream failure, saved and exited with code 0;
KCD remained alive. The user reports **“didnt do anything just crashed.”** That
observation is saved separately in `user-feedback.json` without changing the
primary failed receipt.

A narrow snapshot reader using `FileShare.ReadWrite | FileShare.Delete` is now
implemented, with **138 camera checks and 159 controller checks passing**. It has
not yet passed a replacement live walking/side-face test. This read failure is
separate from the earlier fixture's exhausted 100 ms camera-file **replacement**
retry budget, whose lock holder remains unknown.
The successful top-face milestone below remains valid; side-face live coverage
is still pending.

The immediately preceding attempt,
`runtime/evidence/hud-walking-aimed-20261028-150658-1332a14ecd05467a9d707a9c19bb7dd0/`,
timed out on the debug HTTP request during probe initialization, before compositor
arming or the controller START message. Its folder contains only
`movement_probe.lua`; it is not a gameplay trial. Bringing KCD to the foreground
allowed the subsequent controller to initialize. These failures do not establish
a new input or face-targeting defect.

## Combined top-face placement, inventory and resumed walking in KCD2 — PASS

`TopFaceInventory` passes with HUD `17311ef5fda841d6869e9cbe3484af1f`, probe
`6a7cde05c377471e9c7b92bcfb091222`, evidence:
`runtime/evidence/hud-walking-aimed-20261028-150034-6a7cde05c377471e9c7b92bcfb091222/`.
The user confirms **“all worked!”** All **155 source points and delayed native
readbacks** match. Actual vanilla client/server records confirm a non-bootstrap
placement against the seed's UP face, removal of the added upper block, and seed
removal. Owned stones and support are cleaned up before follower restoration;
the client exits normally with code 0.

The actual inventory window lasts **1,850.4451 ms**, with 194 fresh observations,
zero client/server displacement and zero movement bindings. A fresh S press after
closing reaches the actual vanilla binding; both Minecraft sides then move
**0.859955 m**. Machine evidence records the face-action sequence and this separate
inventory/resumption interval. It does not timestamp block actions relative to
inventory, infer an OS keypress from a missing packet, or set visual proof flags.
The user's physical-control and display confirmation remains separate. E can open
and close inventory; Escape is not required for this check.

The combined controller now accepts explicit verification scenarios:
`WalkingBreak` remains the unchanged default, `TopFaceInventory` requires the
seed's UP face, and `SideFaceInventory` requires WEST. Each enhanced scenario
requires the added-block break, seed break, empty ownership/support cleanup and
an inventory interval followed by actual resumed walking. Side-face live coverage
is pending. Scenario selection changes proof requirements, not the renderer,
movement authority, leases or session duration.

`HudMovementInventoryEvidence` observes actual client screens, bindings and fresh
client/server positions only in the combined live/fixture modes. Its bounded
receipt retains at most four windows and 32 delivered movement edges. Verification
requires a naturally closed window of at least 250 ms, at least three fresh
observations and two server-sequence advances, grounded positions within .01 m,
no stale observations/nonzero bindings, and at least .05 m of actual client/server
movement after a new accepted post-close walking edge. A native-filtered W press
inside inventory is absent from the guest stream and is not invented as evidence.

The same collector also passes in actual standalone Minecraft run
`8fe454e8df144b17a0bc2a0b949e0c1d`, evidence:
`runtime/evidence/hud-physical-fixture-20261028-145757-8fe454e8df144b17a0bc2a0b949e0c1d/`.
All 95 pinned source hashes match. Supplemental `inventory-verification.json`
verifies two windows of 782.7226 ms and 803.7647 ms, both with zero drift and
subsequent client/server walking. Scripted inputs and synthetic host rays remain
explicit; this fixture does not prove KCD compositing or physical input. The 35
collector checks and 159 controller checks pass alongside the existing physical
and aimed checks. The 200 ms buffer, sampled terrain, 15-second movement session,
12-second aim cutoff, completion tail and 30-second HUD lifetime remain unchanged.

## First combined physical walking, aimed break and HUD in KCD2 — PASS

HUD `179b92e699de495880dec7d6f6ac7449`, probe `8cdbdbd02281412a86fb584a0dd9eab1`:
`runtime/evidence/hud-walking-aimed-20261028-142552-8cdbdbd02281412a86fb584a0dd9eab1/`.
User confirmation: **“Done, worked perfectly.”** The session performs a real W step,
settled aimed left-click removal, then an S step with the hotbar visible. Minecraft
and native KCD records confirm all 156 movement waypoints/readbacks and the one
network break; the bootstrap placement and break leave zero owned stones.

Guest movement 15,505ms, 158 trace records, maximum walk .847736m, zero post-settle
corrections. Two boundary pauses/one resumption retain the sampled-ground limits.
The stream published 909 HUD frames; 806 camera samples were fresh. Owned support
cleanup performs exactly two separate writes (BEDROCK setup/AIR removal). Aiming
closes before follower restoration, with both independent native input and engine
cleanup acknowledged; the follower restores, GPU cap restores, proxies/input/mappings
release, and Minecraft exits 0. Primary machine receipts retain visual_verified=false;
the separate user-feedback receipt records the human observation without rewriting them.

The new frozen compositor profile combines protocol 2 physical input and selective
world clicks in `MineComeHudWalkingAimed.ini`. Java pins the build support/patch/save,
withholds walking until vanilla bootstrap confirmation, requires fresh neutral
grounded client/server and mapped host agreement, stops new aiming 12s after first
movement, drains pending vanilla work, and emits identity-bound readiness/closure
through the evidence writer. The controller requires 200ms settled samples and exact
camera sequence correlation, consumes declined edges once, uses 150ms intent dispatch,
and stops the relay asynchronously before follower finish. Failure cleanup revokes
known aimed authority before ending movement. Older profiles stay separate.

The optional native external-pose mode reuses original walking camera receipts,
validates run/sequence/engine time/freshness and sends zero additional SamplePose
calls. It does not rebase rays, widen .25m eye tolerance, modify Lua or change the
200ms playback buffer. Five related native tests pass, including old relay modes
and an external-pose synthetic real-wire test. Java build/assemble, 24 new gate checks,
336 physical checks, 26 writer checks pass. New combined controller 77/profile 147
checks plus existing fixture 196/relay 165 and renderer/profile regressions pass.

Lifecycle review caught and fixed the unstarted `-1` movement timestamp being
mistaken for a cutoff; regression coverage includes that case. Stream metadata
explicitly marks scripted_input=false only for the new combined live mode. The
owned bundle update completed at
`runtime/evidence/hud-update-20261028-142142-ac73673d4aad41d4a94522d1bd2829e4/`.
Combined top placement/inventory is verified in the later milestone above.
Remaining: combined live side coverage, longer/persistent sessions and real terrain
placement. This is a verified bounded milestone, not a final retail build.

## Walking, aimed blocks and HUD together in actual Minecraft

**Earlier guest milestone: source implemented, compiled and standalone verified.**
`Test-HudPhysicalMovementFixture.ps1 -ExtendedWalking
-AimedBlocks` runs one owned world with fixed initial alignment: vanilla bootstrap,
W/W/S walking, top placement/upper break, west placement/west break, seed break,
inventory suppression, then resumed W/S movement. All six block actions have real
client and integrated-server confirmation; movement uses vanilla controls.

`HudBuildRegion` keeps imported collision cells and the fixture support out of
mutable ownership. `AimedStoneArena` applies the optional policy at selection,
queue, dispatch and server precheck while retaining its confirmed-stone ledger
and eye/reach checks. `GroundCollision.matches` binds the helper to the installed
world, patch run and hash. One BEDROCK support setup and cleanup write are recorded
separately from the arena's zero direct block writes. Actions require fresh,
grounded client/server agreement within .01m, neutral controls, horizontal speed
below .03 and bounded vertical residual velocity. Normal cleanup verifies edited
cells AIR, unchanged imported cells, support restoration, proxy/control release
and normal Minecraft exit.

Actual flat run **PASS**: `b5f250088e4841088fffebef1ea8cdb0`, evidence
`runtime/evidence/hud-physical-fixture-20261028-135417-b5f250088e4841088fffebef1ea8cdb0/`.
Duration15,504ms,158 trace records,259 UI frames including14 during aimed actions,
five pulses/six confirmed actions,1.498988m maximum walk and zero corrections.
Movement before and after interactions is .641819m each. Complete receipt36,537bytes.

Actual captured-terrain run **PASS**: `61868402650549db9387657daf1b8065`, evidence
`runtime/evidence/hud-physical-fixture-20261028-135545-61868402650549db9387657daf1b8065/`.
Duration15,508ms,158 records,258 UI frames including15 during aimed actions,
five pulses/six actions, .637031m maximum walk and zero corrections. Movement before
interactions .220139m, after .641819m. Complete receipt37,435bytes. The original
`ground-patch-20261028-131456-9f4aeb95285b4f3bbff56bc8c8f345e8/ground-patch.json`
hash remains `93e1ced12e3f5340b2337fabeee885513055e42a76b9eb188485125967a4c23c`.
Both runs verify zero inventory displacement, full cleanup and all92 source hashes.
Both use synthetic host rays; neither claims KCD compositing or physical input.

Validation: compilation/assembly;96 build-region checks;336 physical-mode/input
checks;196 fixture receipt/profile checks;26 evidence-writer checks. Existing
actual Minecraft aiming also passes all28 scenarios after the arena change:
`runtime/evidence/aimed-stone-20261028-133833-c360373cce28416593baaaae60138c25/`.

Two failed trials are preserved. `9e80ade840a24a25ab9b5732cf797c77` confirms six
block actions but stops before resumed walking when camera-file replacement is
denied for100ms. The lock holder is unknown; a scratch concurrent-reader test saw
transient denials but no exhausted retry budget. The unchanged retry
`6038039bc41144e4ace15a2ca72611a8` completes movement but exceeds the64KiB pretty
JSON result limit. Combined-only compact JSON now preserves all fields and explicit
nulls within the unchanged64KiB limit. Legacy formatting remains unchanged. Neither
failed trial counts as a full PASS; camera code has not been changed speculatively.

The later live milestones above use a dedicated controller/compositor capability,
settled host playback before issuing an aim permit, and revocation before native
movement restoration. The .25m eye tolerance is unchanged; rays are not rebased and
no second high-rate pose sampler runs beside the walking camera requests. The
verified live walking profile and 200 ms buffer remain unchanged.

## Optional 15-second walking mode

**Live PASS:** HUD `a673494c0d084564ac3c83e3fdcdd47d`, probe
`e50b03b5a7eb4f1c92b58f42d3da012b`, evidence:
`runtime/evidence/hud-walking-20261028-131455-e50b03b5a7eb4f1c92b58f42d3da012b/`.
All **156 forwarded source points and 156 delayed native readbacks** verify.
Guest duration is 15,560 ms with 158 trace records, client/server walk 0.606181 m,
zero corrections and three boundary pauses/two resumptions. All 611 camera views
are fresh; normal restoration, camera/resource cleanup, FPS restoration and Minecraft
exit pass. The user confirms "worked. still delay, but worked." This repeat used
W/S near the start and again after eight seconds; inventory evidence is separate.

Derived `timing-analysis.json` preserves seven source hashes. Four W/S/W/S presses
pair to actual bindings; the last two arrive at 5.90 and 6.81 seconds after the
first. Median producer capture-to-receipt is33 ms and receipt-to-binding0.1289 ms;
these are not hardware/display latency. The trace is121,488 bytes, native history
174 receipts; exact restoration occurs at15,815.24609 ms after129 writes including
restoration. All retained readback errors are zero; maximum segment observation
gap17.1814 ms. The original fixed200 ms playback buffer remains unchanged.

Implemented explicit `-ExtendedWalking` on the walking starter/controller and
standalone fixture. Short mode remains the default. The extended profile uses
15 seconds of input plus one second settling, 16-second source timestamps,
an 18-second native deadline, 2,047 ordinary writes plus restoration, 256 native
receipts and a 256 KiB trace. The 200-record ceiling and existing freshness,
geometry, input, fixed 200 ms buffer and restoration checks remain. Matching
session markers and distinct source kinds reject cross-profile evidence. A first
movement press must arrive within 12 seconds after F8 so completion fits the
unchanged 30-second HUD lifetime. Inventory and boundary pauses cannot renew it.

Validation: Java compilation/assembly; 327 input checks; 1,547 ground/trace checks;
87 Lua cases; 101 buffered controller checks; 149 physical receiver checks;
87 parser warmup checks; 80 append-only/coupled checks; 97 fixture receipt checks.
The Lua harness traverses a full 16-second source timeline with 161 delayed ACKs,
more than 511 writes and exact restoration. It also tests lease/deadline/source/
sequence/spatial/write/receipt limits and module reload for both new and older
active followers. These Lua checks use a harness, not a live game.

Actual Minecraft fixture `e0636c8c8087435588172cfe5513d343` passes in
`runtime/evidence/hud-physical-fixture-20261028-130405-e0636c8c8087435588172cfe5513d343/`:
five W/W/S/W/S pulses, inventory reopened after six seconds and held still,
later walking, 15,593 ms duration, 159 trace records, 255 real HUD/inventory
frames, client/server maximum walk 1.498988 m, zero corrections and normal exit.
This fixture does not arm the compositor or call KCD2.

An additional automated Minecraft fixture uses numeric samples from the actual
KCD terrain capture: `e13eb8ecdd1e4f69b4b12d740e1d92cf`, evidence
`runtime/evidence/hud-physical-fixture-20261028-131809-e13eb8ecdd1e4f69b4b12d740e1d92cf/`.
It passes all five pulses and the reopened-inventory checks:15,517 ms,158 records,
252 UI frames,0.637031 m client/server maximum walk,zero corrections,4 boundary
pauses,12 reopened-inventory frames and zero inventory movement. It preserves
original capture hash `93e1ced12e3f5340b2337fabeee885513055e42a76b9eb188485125967a4c23c`
while explicitly labelling the copy as a standalone fixture. It is not additional
live KCD proof. Legacy receiver16 cases and movement-path23 checks also pass.

First live extended attempt: HUD `3641392e225c4629a1fadabf05a996f3`, probe
`a3735cb0c58f4ab6919ea481215ba453`, evidence in
`runtime/evidence/hud-walking-20261028-130751-a3735cb0c58f4ab6919ea481215ba453/`.
The user reports "all worked fine", including later walking, inventory and HUD.
The recorded run is **not a full PASS**: KCD lost foreground focus 13,515 ms after
activation, ending input after about 11 seconds of movement. Native evidence
records `eligibility_lost`, foreground false, with fresh ACK and HUD publications.
Guest trace ends STOPPED; controller rejects incomplete movement. 109 sources
were forwarded, 106 had delayed ACKs before cleanup; restoration, camera shutdown
and FPS restoration succeeded. Original failed verification and post-run logs are
preserved. Its consumed arm was archived after normal Alt+F4 closure; the repeat
above passes full completion without code changes.

Walking plus aimed placement is still separate work. The current walking world
uses collision-only terrain and AIR-cell checks; aimed bootstrap expects a solid
Minecraft support block. The walking compositor also lacks world-click capture.
Integration needs an explicit owned-block/terrain contract and a settled-position
click barrier for the 200 ms host lag, preserving the existing eye/reach checks.

## Latest live PASS: earlier input and first-step descent

The user confirms **"it worked this time, but there is still a little delay."**
HUD `477d2e51c02a4c4fbd61815bcb45a7c2`, probe
`b850ba28250a4a0f8e90edb611996d89`, passes 57/57 source transfers and delayed KCD
readbacks in `runtime/evidence/hud-walking-20261028-124409-b850ba28250a4a0f8e90edb611996d89/`.
Normal `explicit_end` restores the exact origin with zero error after 167 writes
including restoration and 5,865.31 ms. All 467 camera publications are fresh;
timers, camera resources, FPS and Minecraft clean up normally. Maximum client/server
walk is 0.594361 m with zero corrections and four boundary pauses/resumptions.
The user verified slot 2 selection before moving. No inventory opening was tested.

New timing evidence pairs five accepted W/S/A/D/W presses to actual pre-vanilla
bindings: producer capture-to-receipt UTC delays 56/3/17/7/16 ms (median 16),
receipt-to-binding JVM delays 8.8987/0.1413/0.0837/0.1114/0.0865 ms (median 0.1114).
All five pair without cancellation or ambiguity; 16 edges/25 binding states are
untruncated. Three later presses are correctly blocked after five seconds.
First source capture-to-dispatch is 56 ms, subsequent median 17.5 ms.
`timing-analysis.json` includes original rows, six source hashes and methods.
Capture is the input producer's observation, not physical key actuation. These
are not native application/display latency or a measured before/after comparison.
The deliberate 200 ms playback buffer remains the largest known fixed delay;
keep this stable baseline while extending walking and integrating interactions.

Two earlier attempts this round remain failed historical evidence. `4a7fb2...`
never activated: native/guest both recorded zero input events, no movement trace
or forwarded positions, and normal guest timeout. The user's "almost no delay"
report from that attempt cannot establish integration performance. Its camera
request executed but returned no sample; the rejection reason was not recorded.
The request now emits a separate bounded, JSON-safe rejection receipt with exact
run/sequence, and the worker reports the reason promptly. Rejections never publish
views, retry or renew leases. Tests: camera delivery 72, receipt cursor 75, exact
generated Lua wrapper 33, all passing.

`6cd20f...` activated and received W, but its first motion sample was airborne on
a small descent. The validated grounded SETTLING anchor had not established
receiver ground provenance, so seq 3 became `observe`; the controller stopped
camera delivery and the guest's camera lease then expired. Native writes were
zero and the actor remained at the origin. Buffered physical mode now establishes
ground provenance from its fresh exact supported anchor; stale/invalid anchors
and legacy profiles retain previous behavior. Tests: physical receiver 137,
warmup 86, buffered proof 79. Read-only replay at the original recorded validation
times accepts seq 1–3 as begin/sample/sample. Original failed receipts are unchanged.
The controller also reports refused sequence/phase/kind instead of an ambiguous
expired-or-unsupported error. This repair and the earlier START phase are exercised
by the latest full live PASS above.

Current state: KCD PID 9224 remains open, Minecraft closed normally, `b850ba...`
arm consumed. Both failed arms and the prior `38d11...` arm are archived. Escape
stopped Computer Use this turn. The handoff has exact future cleanup/start commands.

## New input-phase repair: compiled and standalone verified

Physical input used to be consumed at the end of Minecraft's client tick, while
movement KeyBindings were written at the next tick's start. `HudStreamLab` now
consumes the complete ordered physical/UI queue at START before vanilla polling.
The standalone physical fixture uses the same phase; other HUD profiles retain
their original END path. Ownership, freshness, deadlines, inventory suspension,
post-tick server observations and cleanup remain enforced. This removes the
mandatory extra client tick in source. This was first verified standalone below;
the subsequent live result is recorded above.

Actual Minecraft run `cf2fbd1c64b347d8951a27545f9e146b` passes the updated verifier:
`runtime/evidence/hud-physical-fixture-20261028-121745-cf2fbd1c64b347d8951a27545f9e146b/`.
It performs three W/W/S pulses, holds both client and server still in inventory,
publishes 106 real HUD frames, and completes 58 trace records in 5,562 ms.
Client/server maximum walk is 1.498988 m with zero corrections. Proxies, camera
worker and controls release and Minecraft exits normally. Original scripted
receipt-to-KeyBinding delays are 8.9611/0.2784/0.2117 ms, from the shared JVM clock.
No native input mapping, KCD commands or renderer arming occurs in this fixture;
these are not physical input-to-display measurements.

Bounded `physical_movement.input_timing` now retains original capture UTC,
receipt monotonic/UTC time, accepted-down decisions and actual binding snapshots.
Movement-edge watermarks do not imply every consumed edge affected vanilla;
batched down/up can cancel. Diagnostics never drive movement or renew leases.
After the fixture, retention was capped at 32 entries per series with explicit
truncation/full counters. Its 8 events and 12 states fit that cap. Worst-width,
nested pretty JSON remains below 24 KiB, leaving at least 40 KiB of the stream
receipt for existing evidence. Final Java24 compilation, `assemble` and 299 physical-input
checks pass, including signed-clock, cancellation, export mutation and byte-bound
cases. The earlier 200 ms native buffer and working installed bundle are unchanged.

The user requested automated work only this round. Both games are closed; the
expired `38d11...` arm is now archived by its ownership receipt. The next human
comparison should assess this phase change and collect the new timing evidence,
without rerunning the already passed baseline below. See the updated handoff.

## Latest live result: walking and HUD pass with normal completion

The user reports **"still delay, but smooth"**. HUD run
`650a8e00939c4831981f75828b79ff62`, probe
`38d11f6a4fb943348636cef27b855de9`, passes fully:
`runtime/evidence/hud-walking-20261027-181108-38d11f6a4fb943348636cef27b855de9/`.
The controller exits 0 with 56 forwarded sources and 56 valid delayed readbacks.
Native `explicit_end` returns the actor to the exact origin, with zero error and
cancelled timers, after 137 writes including restoration and 5,830.59 ms.
All 588 camera publications remain fresh, camera resources close, FPS restores,
and Minecraft completes its trace and exits normally. Client/server maximum
walking distance is 0.594376 m, with four boundary pauses, three resumptions and
zero corrections. This run does not open inventory; that earlier evidence remains
separate.

The native path retains 80 readbacks, each one frame after its write: median
16.113 ms and maximum 16.960 ms, with zero position errors and no intermediate
source holds. First source capture-to-dispatch is directly measured at 50 ms;
later captures take median 20 ms (8–34 ms). First sample validation, preparation
and HTTP request cost 4.936/10.227/18.649 ms; the parser warmup costs 744.634 ms
before arming. Source capture intervals are median 100.381 ms/max 133.976 ms,
versus 100.916/166.572 ms in `fa370...`; actual server-source maximum gap falls
from 201.099 to 151.432 ms.

Conditional camera-clock alignment estimates first capture-to-native acceptance
at 68.4 ms versus 123.8 ms previously, and first actual position write at 279.3 ms
versus 333.9 ms. Those separate-run estimates include cached-frame uncertainty.
No physical key capture/application or display timestamp series is available;
this is not a measured key-to-photon improvement, nor proof that warmup or cadence
alone caused it. `latency-analysis.json` preserves the methods, original calibration
rows, source hashes and comparison limits without changing the primary PASS.

Implementation `d150024667683ce6366f4800528528d8b9ab9f0b` (fixed sampling) on
`c90da08973da9db54ad2c7a1c94d2def1b34cec0` (warmup/native finish) is now exercised
in a passed combined physical test. Keep the intentional 200 ms buffer: this
run's reconstructed right-point requirement is 97.812 ms, but earlier replay
`477...` requires 188.903 ms. A blanket 150 ms setting would underrun that earlier
trace. The next work is remaining latency measurement/tuning or longer walking
and integration with the already working aimed-block controls, not repeating
this passed comparison.

At that baseline's completion KCD PID 50636 remained open with its arm consumed.
It has since closed and the exact `38d11...` arm has been archived. The previous
`2dd6...` arm is already archived too. Recheck current process/tool state before acting.
The concise [NEXT_SESSION.md](NEXT_SESSION.md) contains exact commands and limits.

## Earlier implementation and evidence

**Additional offline implementation:** `MovementTraceSink` now anchors ordinary
HUD_PHYSICAL/HUD_PHYSICAL_FIXTURE publication to 100 ms slots from the first
successfully written sample. Late callbacks skip elapsed slots instead of moving
all subsequent deadlines. Actual capture/server timestamps remain untouched;
there are no synthetic catch-up records. Forced initial/final samples still obey
freshness and sequence checks, and physical timestamps must advance strictly.
Clock overflow is rejected before schedule state changes. Legacy GROUND and
HUD_COUPLED spacing remains unchanged.

Java24 `compileJava`, `groundPatchTest` (807 checks, including the trace cases) and
`hudPhysicalMovementTest` (282 checks) pass without launching either game.
In the deterministic synthetic six-second jitter test, legacy scheduling emits
59 samples and accumulates 155 ms drift; the fixed schedule emits 60 with maximum
55 ms lateness, within the test's 56 ms maximum callback interval. This measures
scheduling only, not physical keypress or display latency. Full six-second
initial/ordinary/forced-final/termination tests with 128-character run identifiers
and long double fields fit 57,069 bytes for physical and 57,699 for fixture traces:
61 samples, 63 records, intact 2 KiB end reserve and unchanged 64 KiB/200-record
limits. Independent review found no blocker. The 200 ms playback buffer and all
native limits are unchanged. The subsequent passed live comparison above records
actual cadence; it does not attribute the improvement to scheduling alone.

**Previous physical run: smoother movement, but the original normal-finish
verification failed.** The user reports that it worked and
was "a lot smoother", with a delay between keypress and movement. HUD run
`fa370b398a9243e69ee15924cf777c4d`, probe
`2dd6df695d15485cb84082793245d970`:
`runtime/evidence/hud-walking-20261027-165506-2dd6df695d15485cb84082793245d970/`.
All 52 forwarded sources receive 52 valid delayed readbacks. An independent
read-only proof accepts every source crossing and the immutable playback epoch;
`path-verification.json` preserves that narrower result. Minecraft completes its
trace in 5,511 ms with equal client/server maximum travel of 0.594374 m, four
boundary pauses, three resumptions and zero corrections. Two authoritative
`LANDING` samples pass through the combined path, covering the previous phase
failure. This run does not reopen inventory; earlier inventory evidence remains
separate.

The primary verification remains **failed**, with restoration not accepted by the
expected normal-finish contract. Its actual native terminal is `restored`, reason
`frame_lease_expired`: the watchdog returns the actor to the exact starting
position with zero readback error and cancels timers after 138 total writes and
5,859 ms. FPS restoration, all 768 fresh camera publications/resource closure and
Minecraft cleanup pass. This is a finish-handshake race, not missing actor
restoration. The original failed verification is unchanged. The native
end-of-stream repair now passes separate autonomous replay
`02e045ab5635428f99f7fd8614a3ab2b`:
`runtime/evidence/buffered-movement-replay-20261027-170751-02e045ab5635428f99f7fd8614a3ab2b/`.
It acknowledges all 51 scripted source points, then restores through
`explicit_end` with zero error, cancelled timers and FPS restoration. It takes
5,871.826 ms and 64 writes including restoration. The final source now triggers
normal restoration in the game without waiting for controller polling; the
original 400 ms target lease and 200 ms playback delay stay unchanged. Source
checks pass 79 Lua cases. This replay has no Minecraft, HUD or physical controls;
it does not turn the previous 52-source physical run into a clean normal-finish
pass. The later `650a...` physical run above verifies normal finish; the original
`fa370...` failed result remains unchanged.

`latency-analysis.json` retains the original timing data and its limitations.
The follower reports 344 observations, retaining 71; all retained readbacks occur
one native frame after their write, median 16.037 ms and maximum 16.296 ms, with
zero actor errors. There are 137 movement setters and one restoration setter,
with no retained intermediate source holds. Source capture intervals are median
100.916 ms, maximum 166.572 ms; actual server-source intervals reach 201.099 ms.
The sampled server observation is median 37.738 ms old.

Per-key capture/application timestamps are not persisted, so exact physical
keypress-to-motion or input-to-photon latency is unavailable. Nearby camera
request/receipt clock alignment estimates the first source capture reaches
native acceptance after about 124 ms, compared with 35 ms median for later
captures. The first native write is about 334 ms after that initial trace capture;
these are clock-alignment estimates with cached-frame uncertainty. The directly
measured native acceptance-to-first-write interval is 210.068 ms, including the
intentional 200 ms buffer. The 100 ms source sampler also limits onset timing
resolution; its delay cannot be assigned to individual keys from this evidence.

A pure offline profile now reproduces substantial first-use overhead in five
fresh PowerShell processes, each replaying the exact hashed 52-point trace twice.
The first edge's begin parse, first sample parse and source normalization cost
68.28–90.09 ms combined (median 69.13 ms); the second pass costs 6.36–8.13 ms
(median 6.73 ms). Median stage costs are 38.76/11.73/19.41 ms cold versus
2.58/3.88/0.318 ms warm. Receiver construction costs about 142 ms, but already runs
before activation and is not counted in that edge overhead. Original record UTC
is supplied only as a synthetic pure-parser clock. No game calls or physical
latency measurements are made. The reproducible script and five measurements
are in `runtime/evidence/hud-source-cold-profile-fa370b-20261027/`.

Diagnostic warmup is now implemented in
`Initialize-HudBufferedMovementPipeline`, before arming/readiness. It validates
the patch and uses independent disposable receiver/source state for three
explicitly diagnostic in-memory records; no source points are published and the
native follower is not started. Five new fresh-process profiles now measure the
first exact recorded begin/sample/normalization at 7.67–9.93 ms, median 8.52 ms,
compared with the earlier 69.13 ms cold median: 60.61 ms less pure processing.
Stage medians are 3.19/4.40/0.901 ms. Warmup itself costs median 245.14 ms before
arming. Each process then replays all 52 original points twice with unchanged
trace/patch hashes. Evidence is in
`runtime/evidence/hud-source-warmed-profile-fa370b-20261027/`; no game calls or
physical latency claims are made. Warmup's 86 checks and the existing 79 buffered
checks pass.

Keep the 200 ms smoother baseline. Actual dispatch metadata now records
receive/validation/preparation/request stages and original source age; source
freshness is checked after preparation at dispatch. The later `650a...` combined
run records actual timing without isolating the warmup's individual contribution.
Do not start the eight-second native follower early. Reducing the buffer to 150 ms would
outrun a known next-point arrival in the earlier autonomous replay by 38.903 ms;
the latest run alone would hide that regression. Faster physical-only source
sampling is a later bounded comparison, with existing byte/record and freshness
limits explicitly accounted for.

### Previous combined buffered phase failure

**Source-time playback passes its autonomous replay, but the first combined
buffered run stops at a terrain-transition phase mismatch.** HUD run
`d838afda4ed44e9a855e5da65cb47c07`, probe
`d257ab3e82644a0b9e02612185d4db00`, fails after two forwarded sources and before
any KCD position writes:
`runtime/evidence/hud-walking-20261027-163234-d257ab3e82644a0b9e02612185d4db00/`.
Sequence 4 is labelled `RESTING` while its authoritative server has
`on_ground=true`, `proxy_support=false` and a 0.0784 m descent; the client has
already landed on the lower sampled slab. Buffered playback correctly refuses
to omit that unsupported source point. Java now labels this authoritative
transition as `LANDING`; receiver bounds and physical motion remain unchanged.
The phase correction now compiles: 180 ground-patch and 282 physical-controller
checks pass, alongside 119 PowerShell receiver checks. Captured-terrain
actual-Minecraft fixture `21862be610794462b3ed1437b7802477` passes, with 103 published
frames, 11 inventory frames and 31 walking frames. Scripted W/W/S pulses move
client and server equally by 0.446445/0.640961/0.640961 m, with zero inventory
movement or corrections, then finish in 5,524 ms. Its 100 ms source samples do
not contain the brief unsupported transition, so this run does not establish
regression coverage. Evidence:
`runtime/evidence/hud-physical-fixture-20261027-164007-21862be610794462b3ed1437b7802477/`.

Targeted synthetic fixture `5750b05f92b64938ba7025140d8c33ad` is rejected before
movement because its modified terrain exceeds the existing 0.5 m adjacent-height
bound. That guard remains unchanged. Revised synthetic fixture
`40b64199deda490893f786a0b42e7b27` passes in 5,563 ms with W/W/S distances
0.446445/0.640961/0.856736 m on both client/server, 10 inventory frames and 32
walking frames, zero inventory movement/corrections and complete cleanup. It
also emits no unsupported `LANDING` source sample, so its coverage remains
limited to working movement over its labelled synthetic patch. Evidence:
`runtime/evidence/hud-physical-fixture-20261027-164644-40b64199deda490893f786a0b42e7b27/`.

The exact failed captured sequence 4 is covered by the Java regression and
PowerShell receiver tests plus a read-only replay of that record in memory.
Another fixture is not needed for this narrow phase-label correction; the next
check is the combined live retry. These fixtures use scripted controls and
separate terrain provenance. They neither arm KCD's renderer nor establish
combined smoothness.

The user's apparent immediate Minecraft closure is not a process crash: its
recorded exit code is zero and the helper reports `BUILD SUCCESSFUL`. Controller
cancellation stops the camera worker, then the guest fails its camera lease and
exits normally. All 579 camera publications were fresh and resources closed.
The native terminal receipt is `rejected/explicit_end`, with zero writes,
unchanged origin, zero player error and cancelled timers. The primary
`restoration_verified=false` flag means no restoration event was performed;
it does not indicate unrecovered actor movement. FPS restoration passes. These
facts and the original failed result are retained in `failure-analysis.json`.
No buffered smoothness result was obtained; the earlier still-choppy report
remains the last completed visual comparison.

The buffer intentionally adds 200 ms of playback latency to preserve the actual
server-observation timeline instead of compressing irregular arrivals into fixed
100 ms segments. No new native bundle is required.

Replay `477989b1edd34c10b5d90c437d8006fd` passes all 51 forwarded source points
and 51 corresponding observed crossings, with actor and FPS restoration:
`runtime/evidence/buffered-movement-replay-20261027-162624-477989b1edd34c10b5d90c437d8006fd/`.
This is scripted playback of the previous captured trajectory in real KCD.
Minecraft, HUD composition and physical input were not active. It is not a
combined visual or input-latency result.

Its `timing-analysis.json` records 163 observations, of which 101 are retained;
46 receipts explicitly omit intermediate samples to fit the native log budget.
There are 64 ordinary setters plus one restoration setter. All retained samples
advance exactly one native frame, median 34.42 ms and maximum 34.91 ms. The
aggregate reported observation gap reaches 35.16 ms. This is the measured native
frame cadence of this replay, not a claim of 60 FPS presentation or skipped
callbacks. Position readback errors are zero. Retained camera-to-player offset
changes are median 0.26 mm, maximum 5.38 mm; these snapshots do not prove rendered
smoothness.

Actual server-observation intervals span 97.77-201.27 ms. Playback source time
follows one immutable epoch without fixed-duration compression. The largest
measured movement speed between retained consecutive native frames is 3.688 m/s,
compared with 3.692 m/s on the source timeline. Only the final source point has
a retained hold observation; no intermediate underrun is observed in the retained
samples. The intended 200 ms delay is 199.951 ms in the native float32 clock.
Relative source-timeline-to-delayed-ACK time is median 254 ms, maximum 268 ms;
this includes crossing quantization and readback and is not input-to-photon time.

All 59 matching follower lines from the rotated native log parse, with a maximum
full-line length of 3,793 bytes, below the 3,800-byte serialization budget.
Per-line hashes and lengths are saved in the analysis. The first buffered replay
`5ec108...` failed when the native logger truncated a longer JSON line at about
4,095 bytes; its separate `cleanup-verification.json` confirms exact actor
restoration, and FPS restoration passed. Replay `6ef373...` reached 50/51 source
points before the old 250 ms controller drain ended; restoration passed. The
initial fix waited for the final source ACK within 400 ms. That controller order
is now superseded by immediate end-of-stream sealing: native Lua waits for the
final observation and restores without controller ACK polling. The original
400 ms target lease is unchanged.

Current validation passes 79 Lua cases, 79 buffered PowerShell checks,
86 diagnostic-warmup checks, 119 physical-profile checks, 134 ground-movement
checks, 80 coupled-proof checks and 32 timed-follower checks. `2e75faf` is pushed alongside the earlier checkpoints. The new buffered
implementation and phase correction are now pushed as `11b1b76`; its full hash
and verified publication state are recorded below.

### Previous combined physical result: fixed-duration interpolation

**Repeated physical walking works with the HUD; smoothness remains unfinished.**
Latest combined HUD run `725d69490f464ca989fccb3783a7cba4` passes 49 forwarded
Minecraft server poses, 49 delayed KCD applied readbacks, the movement trace,
player restoration, camera cleanup and temporary FPS restoration. The camera
worker published 484 samples with no stale discards. Minecraft records four
accepted movement edges, two boundary pauses and two resumptions, equal
client/server maximum displacement of 0.758 m, zero corrections and completion
in 5.565 seconds. The user's report remains decisive: "still choppy, maybe a
LITTLE better". This is a technical pass for bounded controls, not smooth,
continuous or exclusive movement.

Evidence, excluded from Git:
`runtime/evidence/hud-walking-20261027-154252-c869ec4362fc44d69f6f10516665149a/`.
Its `timing-analysis.json` compares the latest timed interpolation against the
previous two-step run `0e14e63e600849b1af0a70449369f3f1`:

- The latest follower executes 125 setters across 18 moving segments, with six
  or seven writes per segment. Within-segment write intervals are median
  16.07 ms, maximum 16.90 ms; retained normal-frame readback errors are zero.
  The older midpoint/endpoint observations were about 48.10 ms apart.
- All 31 stationary target segments perform zero setters. The new maximum
  recorded increment is 0.093 m, compared with a 0.316 m interval between old
  observations. Inputs differ, so this is not a controlled comparison of
  perceived smoothness.
- Four of 14 transitions between consecutive moving segments still pause
  47.19–64.32 ms between endpoint write and next first write. Source captures
  remain median 101 ms apart, maximum 168 ms. A 0.575 m source change over
  167 ms is replayed over a fixed 100 ms, followed by a segment only 0.052 m
  long. Sparse arrivals and abrupt segment-speed changes remain concrete leads.
- Camera request-to-publication during movement is median 63 ms, maximum 98 ms,
  with no stale discards. Receipt lookup is median 1.80 ms, maximum 5.18 ms.
  Endpoint camera-to-player offset changes are at most 2.7 mm, versus 17.0 mm
  in the older run. Independent sampled offsets also stay stable. These records
  show no large relative-camera jumps; they cannot exclude presentation stutter.
- Moving-target acceptance to delayed endpoint ACK is median 132 ms, maximum
  161 ms. Stationary ACKs take about one game frame. Neither measure is physical
  input-to-photon latency. Source records retain capture time, not dispatch time.

The two boundary pauses and real control releases intentionally interrupt
movement; they must remain distinct from rendering jitter. The earlier `0e14...`
run passed 51 forwarded/50 applied poses and 483 fresh camera samples; the user
confirmed all directions worked but described very choppy motion. Its original
receipts and separate `timing-analysis.json` remain preserved.

That fixed-duration follower requests a 1 ms timer and advances an immutable
selected segment over 100 ms of engine time. It skips stationary setters and
caps physical writes at 512; the legacy cap stays 200. The original 400 ms
accepted-target lifetime, eight-second deadline, two-metre sphere and restoration
guards remain unchanged. Source checks pass 47 Lua cases and 17 PowerShell
interpolation-proof checks.

An earlier autonomous probe also passes five nonzero segments and one stationary
target:
`runtime/evidence/physical-follower-scripted-20261027-153609-198d8a567af448718f191a4984127621/`.
Each moving segment has six or seven setters and six to eight later observations;
median observed gaps are 20.75 ms in the first segment and 16.11–16.36 ms
subsequently, maximum 21 ms. The stationary target has zero setters and a later
16.36 ms observation. All position errors are zero; actor and FPS restore.
Two earlier cadence probes (`bd3ce0a7...`, `152ce02b...`) retained exact positions
and restoration but failed strict cadence at about 34 ms. A read-only timer probe
`d9589118d00247bbb0690508e2968042` observes consecutive native frame IDs at about
16 ms for a rearmed 1 ms timer. Console flushing was reduced to every 100 ms and
the foreground request was confirmed belatedly; the improvement cannot be
attributed solely to polling or focus. These autonomous checks do not establish
subjective smoothness; the later combined run above still looks choppy.

Commits `a59403c`, `f6f8ea9` and `2e75faf` are pushed to the public default
branch. The fixed-duration implementation and its still-choppy combined result
are preserved there; the later source-time buffer is described above.

### Earlier technical pass and completed camera repairs

Live run `c398308550e6446db5d79bd176a1709b` passes five forwarded Minecraft
server poses, five matching delayed KCD readbacks and player restoration. The
movement trace passes, the camera worker closes its resources, and the temporary
FPS cap restores. This is the first completed technical check for this physical
HUD profile. The user's observation is narrower: they moved only a tiny distance,
the movement was jittery, and pressing W again did not work. The receipt keeps
`visual_verified=false` and does not establish usable or continuous walking.

Evidence, excluded from Git:
`runtime/evidence/hud-walking-20261027-142059-6cf16f5625e34739a9f1b77b5bc74200/`.
Local checkpoint `a59403c` preserves the camera and one-step baseline before the
following usability changes. KCD was subsequently closed normally with `WM_CLOSE`
and exit code 0; Minecraft was also closed before the independent checks.

### Camera and completion repairs verified by that run

`HudCameraDelivery.ps1` now requests and publishes camera samples in a bounded
worker, so arming or movement commands cannot suspend it. Profiling isolated the
remaining log cost: reopening a recently written file took several milliseconds
per poll. Retaining an unbuffered read handle reduced a saved 567-record append
benchmark from 9.09 ms median to 0.41 ms, with explicit cleanup and rotation tests.
This is a local component measurement, not player input latency. A live camera-only
check continued during ten 500 ms caller stalls without starting Minecraft or
moving KCD's player. Later live controller runs also stopped their workers cleanly.

The worker uses a 110 ms monotonic minimum interval: at most 1,019 requests within
112 seconds, below Lua's unchanged 1,024-sample limit. Original request timestamps,
the 300 ms camera lifetime, 250 ms input limit and 400 ms follower lease remain
unchanged. Temporary camera snapshots use atomic replacement without
a durable disk barrier; the source timestamp is never refreshed on publication.

Live run `e81cfb5cf4444a97a7d73ba964e120cd` recorded two matching delayed KCD
movement readbacks, no camera expiry, and verified player/FPS restoration. It
failed when walking downhill exceeded the existing 0.2 m descent bound. The new
input gate checks braking clearance across the sampled slabs before accepting
another tick of movement, using vanilla acceleration, drag and jump limits.
It releases input without writing Minecraft position or velocity.

The next active attempt, `f14d88a1da744fe8a6209dfcc9c0d004`, exposed a premature
completion check: the client had walked 0.15149 m while the fresh server sample
still reported 0.098 m. Completion now waits for 500 ms of continuous settled
observations before accepting or rejecting both displacement proofs, inside the
original one-second settling and six-second total limits. A focused regression
replays that lag, catch-up, insufficient movement and interrupted settlement.

Earlier run `3e315dd5cbab4ac3a2c626764346a11a` expired waiting for F8 while the user
was away. It received no activation or input, forwarded no movement, and does not
verify the completion repair. Its 781 camera publications had no stale discards;
maximum old-source age before the next publication was 282 ms, and mean receipt
lookup was 1.748 ms. The worker closed and the temporary FPS cap restored. The
controller reports failure because no actual input session completed. An intervening no-W run and a
pre-arm HTTP timeout likewise establish no walking success. These failures remain
part of the history; the later technical pass does not turn them into successes.

No-input evidence: `runtime/evidence/hud-walking-20261027-141302-a427385635e14bbf83c4c3a94350d5d9/`.
Baseline validation completed before the usability changes: Java suites passed
242 physical movement, 156 ground and 353 input checks. PowerShell suites pass
57 camera-worker, 74 receipt-cursor, 23 path, 90 physical-profile, 134 ground and
80 coupled checks. The installed native walking bundle remains unchanged.

### Walking usability components and the previous two-step follower

- A sampled-terrain boundary now pauses movement instead of ending the trial.
  Controls must be released before a fresh press can resume in an allowed
  direction. Repressing never renews the original five-second input window;
  there is still at most one further second for settling.
- The physical profile now permits vertical offsets from -1.5 m to +1.5 m inside
  the same 2 m follower sphere. Minecraft uses a 1.75 m predictive radius, a 1.8 m
  hard radius and a predictive vertical envelope of -1.45 m to +1.45 m, together
  with sampled-ground coverage. The legacy scripted follower keeps its original
  -0.2 m to +1.5 m limits.
- Physical KCD targets now use a midpoint write followed by the exact endpoint,
  on separate 40 ms timer ticks. The endpoint is acknowledged only after another
  normal game frame. Receipts retain both actual midpoint and endpoint
  observations; midpoint motion is not reported as an applied server target.
  New pending targets coalesce while a segment finishes. Each segment retains
  its own 400 ms lifetime from Lua acceptance; later arrivals cannot renew it.
  This is an arrival lifetime, not a claim about an absent cross-process source
  timestamp. The fixed eight-second follower deadline and restoration remain.

The updated Lua movement suite passes 40 cases in the real Lua 5.2 VM with
simulated engine bindings, including drift, expired segments, interruption,
restoration and unchanged legacy behavior. Visual smoothness is still unverified.

Two independent checks now pass so further diagnosis does not depend on
repeated short user-input windows. `Test-HudPhysicalMovementFixture.ps1` uses
explicitly scripted input with the actual Minecraft controller, physics,
inventory and HUD, without KCD composition or physical-input authority.
`Test-KcdPhysicalFollower.ps1` checks small scripted KCD targets and observed
midpoint/endpoint positions, without Minecraft, HUD arming or physical keys.
The independent KCD probe now passes at five scripted horizontal offsets:
+0.2 m, +0.4 m, +0.1 m, -0.1 m and back to the origin. All observed midpoint and
delayed endpoint errors were zero. Target receipt ages were 96.49–146.59 ms from
Lua acceptance; these are not physical-input latency measurements. The actor
returned to the original position, owned timers were cancelled and the temporary
FPS budget restored to -1. Evidence:
`runtime/evidence/physical-follower-scripted-20261027-144521-6d622dba7e2b42fd8b45a9e8ca5bd1fc/`.
No Minecraft, HUD or physical-input path was involved, and visual smoothness
remains unverified.

The actual-Minecraft flat fixture also passes, run
`70db9fa42a8a4e4c8dd48ad2b5974ef4`. Three scripted presses, W/W/S, moved both client
and integrated server approximately 0.857 m, 0.642 m and 0.857 m respectively,
with zero disagreement. The second W reached a boundary pause; after release,
S resumed movement away from it. The proof records one pause and one resumption.
W while inventory was open produced zero displacement on both sides. It captured
nine inventory and 32 walking HUD frames, published 102 frames, and wrote 52 trace
records. The movement completed in 5.536 seconds with zero corrections and clean
controls, collision proxies, camera worker and mapping teardown. Saved inventory
and hotbar PNGs were visually inspected and contain the expected actual UI.
Evidence:
`runtime/evidence/hud-physical-fixture-20261027-145207-70db9fa42a8a4e4c8dd48ad2b5974ef4/`.
This is actual Minecraft controller/physics/HUD evidence with scripted input and
flat fixture terrain, not physical input or composition inside KCD.

The captured-terrain replay also passes, run
`664e98c29ee14d94b2a6acf6e26192db`, using numeric samples from `c398...` and heading
-171.788791435144 degrees, relabelled with explicit fixture provenance. W/W/S
moved both client and server approximately 0.447 m, 0.641 m and 0.641 m with zero
disagreement. Maximum walking displacement was 1.088 m and the minimum vertical
offset was -0.154 m. Two boundary pauses and two resumptions are recorded, with
zero corrections and zero inventory-W movement on either side. The run captured
ten inventory and 31 walking HUD frames, published 103 frames and produced 52
trace records in 5.508 seconds. Controls, proxies, camera worker and mapping all
cleaned up; the temporary host FPS budget restored. Both fixture clients exited.
Evidence:
`runtime/evidence/hud-physical-fixture-20261027-145410-664e98c29ee14d94b2a6acf6e26192db/`.
This confirms the updated controller against the captured terrain values. It
still does not replay live physical input or compose the HUD in KCD.

Two earlier fixture failures are retained: run
`3f8a5c49d00a4133b87a87d255075423` hit the producer constructor's fixture-route
guard, and `50341a5ce8d040efb0386d748eabd26b` hit a Windows `AccessDenied` during
atomic camera-file replacement. The route guard is repaired. The fixture camera
publisher now retries the exact prepared bytes for at most 100 ms without
refreshing capture time, with a regression using a real Windows handle that
denies delete sharing. Updated validation passes 282 Java controller checks,
43 PowerShell fixture checks, 107 physical-profile checks and 16 legacy trace
checks, alongside the 40 Lua movement cases and actual-KCD probe above.
Ground checks (160) and reverse-input checks (353) also passed.

These changes require no replacement native bundle on the existing test machine.
Historical process sequence: 45644 closed normally and its `725d...` arm was archived. Process 34088
then consumed its activation in `d838...`/probe `d257...`; Minecraft exited. The
user has now closed 34088 normally and its exact `d257...` arm is archived.
KCD process 33860 then consumed its HUD activation in `fa370b...`/probe `2dd6...`.
It has since closed and that exact arm is archived. Replacement process 48256 was
also closed by the user before a new comparison. The subsequent `650a...` physical
run on process 50636 passes normal finish and the full combined path with warmup
and fixed sampling. KCD 50636 remains open, Minecraft is closed, and the exact
`38d11...` arm is consumed. Source-time buffering and the phase correction were
pushed in `11b1b76`, normal completion/warmup in `c90da08`, and fixed sampling in
`d150024`. The current handoff supersedes the older process state; recheck tools
and processes before any later test.

## 20 October 2026 checkpoint

**Wrap-up: partial physical walking reaches KCD; complete live check still fails.**
Latest run `c427a5fc08bf4874a00f5f3cc64b04f4` records actual Minecraft walking
of 0.75389 blocks on the client and 0.626906 on the integrated server before the
camera lease expires. Its four-record trace produces one forwarded server pose.
The saved KCD receipts contain one matching delayed `applied_readback`, sequence 3,
at approximately 0.2495 metres displacement, followed by verified `explicit_end`
restoration. The outer receipt reports `delayed_readbacks=0` because its success
counting stage was never reached; that field does not erase the underlying
applied receipt. This is partial movement evidence, not a completed walking pass.
The user reports that Minecraft appeared to crash after walking began.

The new diagnostic records camera sequence 290 at source age 322 ms: request
UTC 1792512591788, observed by Java at 1792512591979, rejected at 1792512592110.
Sequence 291 is published at 1792512592117, seven milliseconds after rejection.
The worker's last read is only 1 ms old and its maximum polling gap is 42 ms, so this
attempt does not indicate reader starvation. Incremental parsing fixed the
growing-history cost, but camera roundtrip/controller publication still takes
roughly 120–190 ms. The next step is to profile console HTTP, guard and path-validation
timing before another human retry. Keep the original 300 ms camera lifetime and
100 ms I/O retry bound; extending leases is not the planned repair.

Evidence:
`runtime/evidence/hud-walking-20261020-170855-731e410d62f944fc98f58fef5bd9b1b8/verification.json`
and its `kcd-receipts.json`. Work stops here for the user's requested wrap-up;
resume from this timing diagnosis. No further live test is claimed.

**Physical HUD walking implementation and earlier camera timing repair.**
The separate `Start-HudWalkingLab.ps1` connects physical WASD/Space events to
vanilla Minecraft movement in the same fresh world that supplies the HUD.
It captures real KCD ground, checks the owned client/server collision installations,
and uses fresh, session-bound KCD camera direction for Minecraft yaw and pitch.
Fresh integrated-server positions drive the bounded KCD follower while the
existing compositor displays Minecraft's actual UI.

This is an explicit walking profile with its own add-on and
`MineComeHudMovement.ini`, reusing the frozen revision4 renderer. Its input
protocol2 adds the five movement keys; protocol1 and the existing aimed/stone
profiles retain their original scope. It does not publish stone-click intents.
F8 requires all 16 watched keys to be neutral. Movement releases before inventory
transitions, on lost authority and at completion; closing inventory requires
neutral controls and a fresh press before movement can resume.

The lab accepts movement for up to five seconds from the first accepted movement
edge, followed by at most one second of neutral settling. It can stop earlier at
the sampled footprint or displacement limit. The HUD remains bounded to 30 seconds
after F8. The game-owned eight-second follower deadline and 400 ms lease remain;
the controller verifies delayed player readbacks and return to the owned starting
position. KCD camera look remains native. Neither `FreezeInput` nor a physics
enable/disable method is used, and full-world or exclusive movement authority
is not claimed. The temporary 60 FPS cap has its existing 120-second engine
deadline and must restore.

Native and Java sources compile and focused protocol, held-key, camera-file,
collision ownership, trace and lifecycle checks pass. Independent native review
passed. The four deployment/profile PowerShell suites pass 676 checks under
both Windows PowerShell 5.1 and PowerShell 7, including the new explicit walking
rollback and unchanged legacy profile cases. A startup failure caused by a
Windows camera-file sharing race is repaired with a bounded 100 ms filesystem
retry. Retrying retains the original sample and expiry; malformed data or wrong
identity is still terminal and no input or camera lease is extended.

Combined live check `1bbb94b95bf44903aec2ca23a1f64dcb` fails when the active
camera lease expires after W. The user confirms the HUD appears and inventory
works in the new profile, but walking does not. The controller records zero
forwarded poses and zero delayed movement readbacks, so the KCD follower never
starts. The temporary frame cap restores. The file-sharing exception is resolved;
HUD/inventory visibility does not establish composition during actual walking.

Investigation measured another timing cost: reparsing the growing camera log
history took about 101 ms at 336 samples. The controller now uses an incremental
cursor that parses each complete record once. It retains the unfinished UTF-8
tail until a newline arrives, enforces the existing 8 MiB probe-log bound, rejects
malformed records, and commits a batch to the cache only after parsing succeeds.
All 59 cursor regressions pass. An unchanged poll against the actual saved
335-record log measures 0.089 ms median and 0.26 ms at the 95th percentile.
These are local parser measurements, not end-to-end input latency.

The Java camera reader now polls every 5 ms and records the exact immutable sample,
original deadline and worker timing at rejection. Independent review confirms
these diagnostics grant no authority. The original 300 ms camera freshness and
100 ms filesystem retry limits remain unchanged; repeated bytes cannot refresh
either sample authority or its deadline. The later run above reaches partial
movement but still expires, so these timing repairs do not complete the walking
milestone.

The original failed receipt is preserved at
`runtime/evidence/hud-walking-20261020-170132-17025444a2274b4786836879fcb7bd41/verification.json`.
A complete physical walking pass remains unverified. The earlier scripted pass
below remains a separate milestone; this bounded lab is not the final continuous
playable build.

**HUD-world movement connected to the bounded KCD follower.** The new
`Start-HudCoupledMovementLab.ps1` captures fresh KCD terrain, creates a new
Minecraft HUD world over that patch, and forwards fresh integrated-server
positions during its scripted walk/jump/landing sequence. Its movement trace ends
before the later 20-second inventory sequence. The existing game-owned eight-second
deadline, 400 ms lease, actor guards and return-to-origin behavior are unchanged.
The HUD goes to the standalone native receiver; this mode does not arm composition
in KCD or forward physical walking controls.

Fresh two-game run `391e9d463edc4789b6bb425eec84a183` passes the complete
controller. Both Minecraft sides walk 1.291498509 blocks, jump and land on the
captured KCD ground without post-settle corrections. Twenty-one forwarded
server samples have 21 matching delayed KCD readbacks covering walking and
vertical jumping. The game-owned follower ends after 2.56 seconds, confirms the
player's return and delayed camera following, and cancels its timers.

HUD run `32757a254fbe4ebdbb31190c7c90a989` uses that exact Minecraft save and
25-record movement trace. Completed readbacks include six walking, two jumping
and 21 landing frames. The native receiver accepts 435 frames, all four expected
hotbar/inventory states, stale-frame hiding, resumption and closure. Both collision
installations and synthetic controls are released; Java/native/helper exit
normally. The temporary 60 FPS cap remains owned until completion and its original
value is restored. KCD stays open in the fresh test world.

The source compiled and passed 2,872 focused Java checks, 134 HUD movement
PowerShell checks, 80 coupled-proof checks, 16 receiver scenario groups and 68
existing aimed-controller checks. Independent review passed, and Windows
PowerShell 5.1 successfully handed preflight to PowerShell 7. This verifies the
bounded scripted connection from the actual HUD world to KCD, not sustained
movement authority, physical walking controls, placed-block collision or HUD
composition during movement.

Passing evidence:
`runtime/evidence/coupled-movement-20261020-162621-391e9d463edc4789b6bb425eec84a183/verification.json`.

The first two-game run, `010ae6c76ba342baa8716c79f7ff5b79`, fails the controller's
new target-correlation check after 21 applied KCD readbacks and confirmed player/
camera restoration. Minecraft's movement trace and HUD receiver independently
pass, and the temporary 60 FPS cap is restored. All 69 target coordinates in
21 applied and two heartbeat receipts exactly match the float32 conversion of
the forwarded positions. The new validator incorrectly compared against the
original double with a one-micrometre tolerance; the largest observed difference
is 0.00000376425 metres. Its original failed receipt is preserved. The corrected
comparison requires the exact float32 projection, rejecting unprojected doubles
and adjacent float32 values. The official `SetWorldPos(Vec3)` documentation and
inspected `Vec3_tpl<f32>`/script-value declarations corroborate that representation;
no native ABI calls or gameplay tolerances changed.

Evidence:
`runtime/evidence/coupled-movement-20261020-162157-010ae6c76ba342baa8716c79f7ff5b79/verification.json`.

**Walking, jumping and HUD capture verified in the same actual Minecraft world.**
The new opt-in `Start-HudGroundMovementLab.ps1` passes run
`bee8b2aae29f4b2787ba693c03994093`. It creates one fresh Creative save, imports
a synthetic 25-point flat ground patch into the existing collision adapter, and
uses ordinary Minecraft movement with scripted key states. Client and integrated
server both record 1.291498509 blocks of walking, an airborne phase and landing.
There are zero post-settle position corrections. Completed HUD readbacks include
six frames from the walking phase, two from jumping and 22 from landing.

After movement, the same world completes the normal hotbar/inventory sequence.
The native receiver accepts 434 nontransparent frames across all four expected
UI states and verifies stale-frame hiding, fresh resumption and closure. Client
and server release their own collision installation; synthetic controls are
released and Java/native processes exit normally. The saved inventory capture
was visually inspected. Movement-phase counts describe completed Minecraft
readbacks, not separate native verification of every phase.

This is standalone integration with synthetic ground and input. It does not
connect to KCD, prove collision against placed blocks, or enable shared walking.
The mode requires explicit standalone configuration, rejects competing labs and
cannot arm the live compositor. Existing HUD modes remain the default. Independent
review caught and resolved key cleanup after player replacement and missing
zero-valued phase counters. Compilation and 2,810 focused Java checks pass,
alongside 62 new PowerShell checks, 68 existing aimed-controller checks and the
new launcher's preflight, including its Windows PowerShell 5.1 handoff to
PowerShell 7.

Evidence:
`runtime/evidence/hud-stream-20261020-145651-bee8b2aae29f4b2787ba693c03994093/verification.json`.
The next integration work is connecting the HUD world's movement to the existing
KCD input and player-following paths, with ownership and cleanup kept explicit.

**Autonomous activation attempt inconclusive; normal desktop close verified.**
HUD run `1511d9ae36cd413595a072b9e73d8641` rendered in KCD, but Computer Use
sent F8 at 14:45:09.075 UTC, after Minecraft's 60-second prearm window had ended
at 14:45:05.384 UTC. No input session or stone action began. The original failed
controller receipt is retained; the attempt establishes neither working nor
broken F8 delivery. Java exited normally, and the temporary host frame cap was
restored. Computer Use subsequently closed the owned KCD test window with
Alt+F4, and process absence was confirmed. Its expired arm was archived.
Automated game input is still separate from the earlier successful human checks.

**Agent launch and visual access verified; desktop gameplay input remains
unverified.** On the user's request to enable autonomous demos, the normal
`Start-Kcd2ToolsTest.ps1` launch succeeded for the exact supported executable
(PID 47364). Computer Use selected the returned official-tools window, brought
it forward and captured the loaded Trosky test world. No permission settings,
renderer bounds or game files were changed. An initial `GetCursorPos` access
error cleared on the documented single recovery attempt. Escape dispatches
returned successfully but did not visibly open a menu, so this check does not
establish keyboard or mouse gameplay control. The next automation check should
verify hotbar/inventory input receipts before attempting precise world aiming;
the documented desktop API has no button-free relative mouse movement.

**Top-face targeting verified after correcting the entity rotation.** Live run
`7ab72119af9e4401bed3cbbb6337aa42` passes the intended three-action sequence:
one right-click hits the original seed's UP face and places directly above it;
the next two clicks break the upper block and seed. The user reports “worked
perfectly.” All three physical intents have matching original rays, canonical
requests/results, Minecraft client/server confirmations and KCD acknowledgements
(564, 629 and 674). There are no refusals, stale results or queue drops.
Minecraft finishes with zero owned or pending stones; Java/native exit normally,
and engine cleanup, independent input cleanup and frame-cap restoration pass.

Before that check, automatic live diagnostic
`e3eb3bbcfa9a45a68363f46355b0d1f5` verified zero rotation, actual world bounds and
exact shared faces for seed, top and west neighbours, then removed all three
temporary objects. This used the real KCD sink; it did not claim Minecraft input.
The physical check then verified placement on the original top, rather than the
earlier UP placement on an added side block. The HUD closed on foreground loss
11.062 seconds after activation, so this does not establish 30-second stability
or complete coverage of every face.

Evidence:
`runtime/evidence/stone-alignment-fix-20261020-152807-e3eb3bbcfa9a45a68363f46355b0d1f5/verification.json`
and
`runtime/evidence/hud-input-20261020-142820-7ab72119af9e4401bed3cbbb6337aa42/verification.json`.

**Visible targeting offset diagnosed in the live engine.** The top-only retry
`f074546edb4441f69c8951d727ba0b5c` reproduced the user's mismatch: aiming at the
visible top could place against the face toward the player. A subsequent bounded
automatic measurement found that `System.SpawnEntity` had given the stone a
world Z rotation of approximately -90 degrees. The source CGF and its local
bounds were correct, but the actual world bounds were shifted one unit toward
negative X from Minecraft's targeting box.

For the first saved click, the ray intersects the measured visible cube's top at
distance 1.006076 m. It reaches Minecraft's logical west face at 1.634615 m,
0.343107 m below its top. Sixty-one surrounding camera samples have unchanged
direction, ruling out camera turning during dispatch for this click. This
explains the user's report; earlier local-bounds and requested-position receipts
did not establish the object's actual world transform.

The diagnostic used the production stone sink, read actual world position,
angles, scale, slot transform and world bounds, then ended its own temporary
session. Engine cleanup confirms no active session, owned objects or pending
removals. Evidence:
`runtime/evidence/stone-world-bounds-20261020-151821-c2493cc15cef4baa8170cbb74166322f/fresh-kcd-complete.log`.
Both spawn paths now explicitly set the documented world angles to zero and
require the actual world bounds to match the mapped cell before acknowledging
success. Existing objects are rechecked before `already_present`; a mismatched
object enters the normal tracked cleanup path. All 64 Lua lifecycle cases pass,
including a mock of the observed -90-degree default, ignored/failed orientation
writes, malformed/shifted/scaled geometry and deferred cleanup.

Independent review passed. With KCD closed, the repaired Lua package was
installed and its source hash verified as
`3422859e62afafda5f5afb83d20ac6cf14c325b5031608ee6478b1781abd23a9`.
The previous package is backed up at `runtime/packages/previous-20261020-152428`.
The compiled stone asset is unchanged. The subsequent automatic world-bounds
measurement and visual top-face check above both pass.

The retry itself records two network placements, three breaks and final
Minecraft air with no owned/pending work. No permit-expiry rejection occurred;
the first request entered at 304.77 ms. Its original controller receipt remains
failed because it rejected three native `engine_session_unready` refusals while
earlier removals awaited engine acknowledgement. The audit repair accepts only
refusals inside a uniquely corroborated pending-removal-to-ACK interval and keeps
them separate from guest actions. It passes 165 PowerShell 7 checks, including
the Windows PowerShell 5.1 handoff, and five read-only saved-run replay
expectations. Original evidence hashes remain unchanged. This repairs evidence
classification, not visual alignment.

**Face-placement attempt: two faces confirmed in the records; full live check
failed.** Run `3c111cfc7ed242089dff99066a0ca7ae` confirms placement against the
seed's WEST face, then against the new block's UP face, followed by breaking both
added blocks. Requests 2, 3, 10 and 12 have matching original rays, Minecraft
client/server confirmations, adjacent cells and mapped KCD acknowledgements
(sequences 601, 643, 735 and 762). The user saw front-face placement and both
breaks, but did not identify a successful top placement. This does not verify
the intended top-first sequence or reliable response.

The first click reached Minecraft at an original-permit age of 508.3593 ms and
was refused before selection. Another request reached the adapter at 437.8217 ms
but expired before dispatch; three later placements were rejected by the vanilla
interaction. Repeated clicks exhausted the bounded physical-click allowance.
The final seed-break request was cancelled on closure, leaving one guest-owned
stone and one cancelled pending action. The original controller receipt remains
failed. Java and native exited normally; KCD replica cleanup, independent
input-end acknowledgement and frame-cap restoration succeeded. Replica cleanup
is not evidence of a Minecraft break.

Evidence:
`runtime/evidence/hud-input-20261020-135644-3c111cfc7ed242089dff99066a0ca7ae/verification.json`.
The renderer snapshot is preserved as `capture/reshade-observed.log`, SHA256
`898c2065de7ec0d4c4c81bea20582ba9a1152626ba10dde1bb2af47494b2c61a`.
The next live check isolates the original seed's top face with three actions:
place once, break the added upper block, then break the seed.

**Permit-install delay repair: built and simulated integration verified; live
retry pending.** Minecraft already issues permits every 100 ms. The native relay
also waited 100 ms between installations, adding a second scheduling delay while
the original permit aged. Native now installs the newest eligible permit without
that extra timer. Monotonic IDs prevent repeated installation; latest-only
selection coalesces backlog, and the retained records remain bounded at 16.
Original receipt times, generation checks, 500 ms expiry and single-use physical
capture are unchanged. This is a bounded work path, not a strict 10 HTTP calls
per second limit against an authenticated peer sending faster permits.

The release tools host builds and all three simulated HTTP suites pass (stone,
interactive stone and aimed input). Added integration checks cover one
installation per original ID, no installation while the peer is quiet despite
continued polling, and acknowledgement of a new permit without further peer
issuance. They do not measure live latency. Native executable SHA256:
`cfc98a194e1a50bb948f39a481a65926cabc89cacc5553a4bcb7bb50e3e091f0`.
The expired failed-run arm was archived with KCD closed; no renderer change or
game launch was needed for this repair.

**Hotbar changes after dispatch: implemented and verified in actual Minecraft.**
The aimed arena now checks the original slot's item/count on both client and
server during confirmation, independently of the currently selected slot.
Selection must still match before dispatch and immediately after the vanilla
call. Target, ownership, ray, reach, freshness and world/player checks remain.

Run `3e32c1486caf41e4ad1d712ed4e112e4` passes **28 standalone scenarios**:
switching before dispatch produces a normal refusal; switching after placement
or breaking preserves confirmation; the following action remains usable.
Both switched actions observed slot 1 selected on client and server while the
original slot 0 retained 64 stone. The main arena records 20 requests and
10 confirmed actions (five placements and five breaks), zero owned/pending
stones and final air at all four used cells.

A separate auxiliary arena places and breaks its seed through vanilla APIs,
then deliberately changes the original stack after dispatch. The expected
`selected_stack_changed_during_action` failure remains enforced. Its stale
ownership receipt is preserved; independent client/server air observations
prove the block is gone, and inventory restoration is verified before the main
scenarios start. No direct block writes are used.

The Fabric build/remap and existing automated suites pass, including 3,819
protocol checks. The receipt validator passes 98 checks in PowerShell 5.1 and 7.
The actual fixture recompiles the final sources, verifies their hashes, restores
options, saves the isolated world and exits normally. KCD is not connected to
this fixture; rapid slot switching during an aimed KCD action still needs live
coverage. Evidence:
`runtime/evidence/aimed-stone-20261020-143821-3e32c1486caf41e4ad1d712ed4e112e4/verification.json`.

**First-click aimed break verified after the latency repair.** Run
`dc93d381b60b4461952d024017b186c7` passes the bounded live controller: one physical
click, one captured ray, one canonical request, one confirmed Minecraft
client/server break and the matching KCD removal acknowledgement. There are no
native refusals, guest stale replies or queue drops. The user reports “barely any
delay.” The hitbox and original 500 ms permit lifetime were unchanged.
The controller observed the physical edge after 19 ms and sent its Lua capture
after 69 ms. Minecraft admitted it at an original-permit age of 371.975 ms;
the canonical request-to-result interval was 165.093 ms. These are separate
measured intervals, not a complete click-to-displayed-frame latency.

Java and native exit normally, the guest reports `input_completed`, world
cleanup and independent input-end acknowledgement pass, and the temporary
60 FPS cap is restored. The renderer recorded 108 uploaded frames and closed
on foreground loss to Explorer 6.7 seconds after F8. This verifies the single
break and prompt visual response; it does not establish 30-second stability,
input exclusivity, placement across block faces or shared movement.
Original evidence:
`runtime/evidence/hud-input-20261020-132449-dc93d381b60b4461952d024017b186c7/verification.json`.
The next targeting milestone is aimed placement and removal on multiple faces
without moving the player's feet.

**Earlier live aimed break confirmed after several refused clicks.** Run
`67b5fd8e70bc46ed97fc8f52d999489b` records physical click 6, its original permit 83,
the same-callback KCD camera ray, native `AIM_REQUEST`, a confirmed Minecraft
client/server break, the matching block event and KCD removal acknowledgement.
The user saw the stone disappear after trying several spots. There were seven
physical clicks: three native permit-expiry refusals, two unknown/consumed-permit
refusals, one guest transport stale refusal, and one confirmed break. No hitbox
change follows from these refusals: most never reached Minecraft selection.
An analytical check of the saved rays against the logged engine cube bounds
also finds that the first expired ray and the successful sixth ray intersect
that same cube. This calculation is not a substitute for Minecraft's raycast.

The guest reports `input_completed`; Java and native exit normally, and replica
cleanup, independent input-end acknowledgement and frame-cap restoration pass.
The renderer closes on foreground loss about 10.5 seconds after F8, so this is
not a full 30-second stability result. The original controller receipt remains
failed because its validator assumed every captured intent reached the guest.
The repaired validator passes 124 checks and a read-only replay of this run,
separating five native refusals and one transport stale reply from the actual
adapter action. An intermediate `cleanup_pending` receipt must match the exact
later removal session, sequence and cell; it is not a second action. Both earlier
zero-action runs remain rejected and original receipt hashes are unchanged.
Replay evidence is
`runtime/evidence/aimed-outcome-replay-20261020-e22930bbe4a340f9828d8322d8c1985f/verification.json`.

The lower-latency native path is now built and independently reviewed. It parses
only complete critical records through the existing bounded, end-anchored
parsers, processes each once, and retains the original age/reset history of
incomplete fragments. Aimed log polling runs every 5 ms; pose requests remain
at least 50 ms after completion of the previous request. Healthy endpoint/world
guards and original permit expiry remain intact. All three tools HTTP integration
suites pass, including a split closing brace, dispatch before any later newline,
and no replay when the separator finally arrives. The subsequent first-click
run above verifies prompt response in the actual games.

**First revision 4 live attempt: click capture passed; aimed break not verified.**
Run `0565b12d8af64ad7980a7999b870e844` admitted one physical break intent and
its KCD camera sample without the previous origin/capture rejection. The user
reported that the stone disappeared when clicked. However, native logged
`queued aim expired or reset` before any `AIM_REQUEST`; Minecraft received no
aimed action. The disappearance was engine-session cleanup after transport
closure, not a confirmed vanilla break. The guest exited normally with an
explicit failed-session receipt. Engine cleanup, independent input-end
acknowledgement and frame-cap restoration passed.

The saved log combines queue expiry, pose readiness and generation checks, so it
cannot establish which condition fired. The observed click-to-Lua dispatch was
80 ms, while permit installation to camera capture already took 275 ms.
The native repair now separates expired unsent intents from authority failure,
records original permit ages, and reduces the minor2 receive wait from 25 to 5 ms.
The bridge suite passes 1,806 checks, including a deterministic loopback case
that holds an admitted request beyond 500 ms, verifies no socket request/result
and retained arena/seed state, then completes a new fresh request. Stale authority
still closes the session. Simulated HTTP aimed integration also passes.
The PowerShell audit passes 88 checks and keeps local drops separate from guest
actions; the strict bounded live proof cannot certify a dropped intent.
A new live test is still required; no successful crosshair result is claimed
from this run.

**Aimed-control repair: actual Minecraft regression passed; revised renderer
awaits live KCD verification.** The interrupted October 13 run
`5334822edbd5464397d6131962ff576e` bootstrapped its seed stone, but confirmed no
aimed action. Four physical clicks reached native validation: three were refused
by the bridge and one was stale or unready. The three captured origins were
0.177945, 0.157205 and 0.150575 metres from the mapped guest eye, exceeding its
previous 0.15 allowance. The HUD ended after about 11 seconds with
`world_click_delivery_failed`; the saved renderer log also records capture
revocation for lock contention. The log does not identify the contending caller.
Java and native processes exited normally, engine cleanup and input-end
acknowledgements passed, and the temporary frame cap was restored.

Mapped request-view origins now allow 0.25 metres on both native and guest
paths. This preserves the captured ray, 0.15 anchor/current-host agreement,
4.5-unit range, original permit expiry, ownership and Minecraft's actual
interaction-reach checks. Specific native refusal reasons replace the previous
generic bridge refusal. Actual Minecraft run
`7291a5e04c4c44ec983f44be9e50447e` passes **25 scenarios**, including the measured
offset, the 0.25 boundary and rejection immediately beyond it. It retains four
confirmed placements and four breaks, final air, zero owned/pending work,
restored options and normal exits. Host rays are synthetic; KCD was not connected.

Selective renderer revision 4 separates read-query contention from failed
capture mutations. A busy query grants no authority and cannot extend the
original lease; forwarding waits for validated capture and neutral controls.
Capture request/release contention still revokes ownership. World-click
diagnostics record distinct refusal reasons without creating physical-input
records. The revised renderer has its own build and profile; revisions 1–3
remain frozen. See the [renderer repair record](research/HUD-COMPOSITOR.md#capture-query-contention--2026-10-20)
for deployment and verification status.

Revision 4 is now built, independently reviewed and installed unarmed, with both
changed revision 3 files backed up. Seven native renderer/input suites pass
1,897 checks; the revision matrix passes 369 checks under PowerShell 5.1 and 7.
Existing world/selective profiles pass 110/142 checks, and the aimed controller
passes 68. The native bridge and simulated HTTP aimed integration pass, as do
the full Fabric build/remap and 3,819 protocol checks. Build/installation
success does not establish live targeting.

With KCD closed on October 20, the expired arm from the failed run was preserved
in its original evidence directory using the default closed-game archival path.
No new KCD test has run during these repairs. The next manual check is one
stationary, aimed break of the seed stone; previously verified hotbar/inventory
and fixed-cell interactions do not need a separate repeat.

## Earlier implementation and verification

**Bounded aimed HUD controller: implemented; actual HUD adapter verified in
Minecraft. Actual KCD crosshair verification is next.** `Start-AimedHudLab.ps1`
initially selected the selective revision3 renderer, offscreen presentation and
temporary 60 FPS host cap. Its explicit mode routes physical click edges through
the original acknowledged Minecraft permit and validates separate guest, native
and engine receipts. Legacy fixed-cell defaults are preserved. Both the controller
and direct arming helper reject mismatched guest/profile combinations. No KCD
launch, renderer installation or frozen bundle replacement occurred for this work.

Actual Minecraft run `621e1eaf8c7d4de3970637fdfdc9667d`, in
`runtime/evidence/hud-aimed-bridge-20261013-201501-621e1eaf8c7d4de3970637fdfdc9667d`,
passes on its first attempt. A fresh `MineCome-HudStream-UUID` save exercises the
production `HudAimedStoneBridge`: one vanilla bootstrap placement, one aimed
network break, independent client/server confirmation, matching native result and
block events, then independently observed final air. It ends with zero owned
stones or pending work, restored options, a persisted save and normal
Java/wrapper/native exits. Source and native hashes stayed stable through the run.
Arming and host rays are synthetic; the fixture neither renders the HUD nor
connects to KCD or verifies physical input.
The final PowerShell validator also passes a read-only replay of this unchanged
receipt plus 20 tamper rejections. Its original snapshot and evidence remain
preserved; this validation required no repeat game run.

The Minecraft build/remap passes, including 3,819 protocol checks, aimed mode/proof
checks (9/49), and existing HUD gate/proof/mode checks (51/227/2,048). Controller
coverage passes 68 aimed cases and 1,009 legacy cases; the aimed relay passes 73.
Mouse/world/selective/revision profile regressions pass (23/110/142/269), with the
latter three also checked under PowerShell 5.1. The PowerShell bootstrap preserves
explicit Java/bundle paths and passes nine cases under both PowerShell versions.

Review found that replaying the growing relay JSON journal could take roughly
442 ms, exceeding the 250 ms physical-edge limit. Dispatch now checks ownership
and the exact original permit acknowledgement, followed immediately by foreground
and freshness checks. Full historical correlation runs outside that path. The
representative 289 KB journal test takes approximately 23 ms when warmed; external
ownership/HTTP calls are mocked, so this is not an end-to-end live latency claim.
Original native/guest permit expiry remains enforced. Native shutdown now waits
for both replica cleanup and the separate input-gate end acknowledgement; its
simulated-engine integration passes with the second acknowledgement delayed.

The next live check keeps the player still, turns to the seed stone and breaks it
with the crosshair. The seed lies along world +X, independently of the initial
camera direction. Automatic reseeding and rapid inventory changes during a
pending block action remain outside this first check. Commands and limits are in
[aimed controls](research/AIMED-CONTROLS.md).

The read-only host sampler now has an actual KCD receipt:
`runtime/evidence/aim-probe-20261013-202430-c09cec132527421f8f934ad8ba36f361`.
It verifies the current camera origin/forward and a known-clear 4.5-unit
`ent_all` segment with player exclusion in official tools PID2140. The source
snapshot matches its hash, and camera/obstruction share the same engine time.
No movement, block mutation or aimed action was dispatched; this sample does not
establish visual crosshair alignment.

Preflight then found the expired activation from run
`70ed9e3b395d44a48993f9d59c89dac5`. The newly started renderer logged
`config_target`, so that old PID/start pair had never activated this process.
The explicit `Archive-HudArm.ps1 -ExpiredPriorProcess` path now checks the exact
receipt/INI identities, expired lease, absent original target and producer IDs,
and the pinned newer official-tools process before preserving the file in its
original evidence directory. It passes 29 pure checks under PowerShell 5.1 and 7
and existing profile regressions. Actual archival passed with PID2140 left open,
and the aimed controller's preflight then passed. This does not permit a second
accepted HUD session in one game process; default closed-game archival is unchanged.

**Earlier aimed host-control milestone: implemented and compiled before the
bounded live controller above.**
The explicit tools-host aimed mode maps replicas through the exact acknowledged
arena, waits for the engine bootstrap receipt, then installs original Minecraft
permits in a separate Lua gate. A physical-click selector admits only an unused
permit acknowledged before that click. Lua samples camera and obstruction in the
same callback; native validation retains the original permit age and generation.
The new aimed HUD adapter uses actual Arena actions and a separate readiness/proof
contract. At this stage the existing live controller and fixed-cell controls were unchanged.
No KCD launch, add-on installation or frozen live-bundle replacement occurred.

The native Release build and all **30 CTest suites pass**, including existing
stone/input HTTP tests and the new simulated-engine aimed integration. The latter
checks exact alignment, bootstrap acknowledgement, original permits, matching
Lua receipts, stale/replayed/refused captures and replica cleanup. Lua intent
coverage passes 569 checks; the existing aim sampler passes 1,533. Physical-edge
admission passes 23 checks under both PowerShell 5.1 and 7. Guest mode and proof
contracts pass 9 and 48 checks; the proof validator replays exact owned cells
rather than accepting cleanup from action counts alone. These contracts do not
establish an actual integrated aimed HUD/KCD session.
The full Fabric build/remap also passes, with 3,819 protocol checks and the
existing HUD gate/proof/mode checks (51/227/2,048).

Actual Minecraft regression run `96d8cf1be9224d2d95dac6fc314c99e1`, in
`runtime/evidence/aimed-stone-20261013-200034-96d8cf1be9224d2d95dac6fc314c99e1`,
passes **22 scenarios** with synthetic host rays. The additional case queues a
valid break, revokes action authority before vanilla dispatch, then independently
checks unchanged cells on client and server. The run retains four confirmed
placements, four confirmed breaks, final air, zero ownership/pending work,
restored options and normal Java/wrapper exits. Source hashes are stable.
The updated receipt validator passes 37 checks in both PowerShell versions.

The later bounded controller joining these components and validating the
distinct guest, native and engine receipts is recorded above; actual KCD crosshair
verification remains outstanding. Two limits remain explicit: replica cleanup does not prove the
separate Lua input gate ended, and changing the selected slot/stack after vanilla
dispatch but before authoritative confirmation can end the experimental HUD
session under the existing Arena contract. See [aimed controls](research/AIMED-CONTROLS.md).

**Public source repository.** The user made `gabrielpery/minecraft-kcd2` public;
GitHub metadata confirms public visibility and the existing `codex/initial-import`
default branch. README, setup and known issues now describe public cloning, the
verified prototype scope and fresh-clone prerequisites. Historical local evidence
and staged game artifacts remain outside Git. The PowerShell 7 bootstrap now
preserves an explicit `-JavaHome`; eight argument/exit-code regression checks
pass under both PowerShell 5.1 and 7 without launching a game.

**Aligned aiming over the bridge: implemented, compiled and verified with actual
Minecraft and a synthetic native host.** Optional protocol minor2 adds one
immutable arena agreement, expiring single-use guest permits, aimed requests and
explicit client/server-confirmed results. Both sides validate current session,
fresh camera poses, bounds and ownership. The host acknowledges the alignment
only after the consumer acknowledges previous-session cleanup. Existing minor0/1
callers retain their behavior; the live controller did not enable minor2 at this stage.

Run `e78ba82a6d23467eba714c1a82871983`, in
`runtime/evidence/aimed-bridge-20261013-193528-e78ba82a6d23467eba714c1a82871983`,
passes on its first actual-game attempt. A fresh UUID Minecraft world confirms
an initial vanilla stone placement, then receives a native C++ BREAK request
with an issued permit and aligned ray. Minecraft's real outline raycast selects
the stone's WEST face; the vanilla break is confirmed independently by its client
and integrated server. The native host receives both the terminal result and
removal event before sending GOODBYE. Final observations confirm air, zero owned
stones, no pending action, two sent events with none dropped, restored options,
a persisted save and normal Java/wrapper/native exits. Source and native-binary
hashes remain unchanged through the run. This verifies a networked Minecraft
action, not live KCD aiming or an engine-rendered replica acknowledgement.
The receipt validator passes 226 synthetic rejection/correlation checks under
PowerShell 5.1 and 7. Additional ID bounds found by those checks also pass a
read-only revalidation of this unchanged actual-game evidence; the original
validator is preserved beside the run's receipts. No repeat game test was needed.

The full native Release build and all 28 CTest suites pass, including legacy
tools-host integration. Focused coverage includes 1,578 native session checks,
414 existing codec checks and 336 aimed/shared-golden checks. The Fabric build
and remapping pass with 3,819 Java protocol checks plus existing stone/HUD
gate, proof and mode checks (51/227/2,048). No installed game renderer or frozen
live-test bundle was replaced. The later optional host-control implementation
is recorded above. See [the networked lab](../minecraft/README.md#aimed-stone-network-lab).

**Camera movement with HUD controls: live verified in revision 3.** The user
reports "it worked!" for camera movement before/after inventory, inventory cursor
control and stone place/break. Run `70ed9e3b395d44a48993f9d59c89dac5` reaches its
full 30-second activation deadline. Diagnostics confirm 2,704 pure helper-window
motions passed and 276 nonzero DirectInput X/Y observations passed through.
Three place/break cycles have Minecraft client/server and KCD engine evidence;
220 UI events were applied. Java and relay exited 0, cleanup completed and the
temporary FPS cap restored. The overall controller result remains failed because
14 Lua-admitted intents produced 13 guest/native results; the native relay
explicitly refused the final intent after peer disconnect. The verifier did not
distinguish that undispatched refusal from a missing guest reply. The corrected
verifier passes 330 relay and 1,009 controller checks plus a read-only replay of
the unchanged live evidence. Explicit terminal refusals remain separate from
completed Minecraft actions. The raw failed result is preserved. Free aiming
and continuous gameplay remain unfinished.

**Minecraft aimed actions: implemented, compiled and actual-game standalone
verified.** `AimedStoneArena` now selects owned stones with Minecraft's real
outline raycast and passes the returned face/hit point to vanilla actions.
Run `d388905d36fa4865892a77ce69cc572d`, in
`runtime/evidence/aimed-stone-20261013-191056-d388905d36fa4865892a77ce69cc572d`,
passes all 21 scenarios. All six faces are selection-verified; placement is
verified on UP and EAST, not all six directions. Four placements and four breaks
are independently confirmed by the client and integrated server. The run checks
nearest-block selection, a miss, unowned floor, host obstruction/unavailability,
stale data, eye/alignment mismatch and rejection of a reused request ID. Turning
the view after queuing does not change the pending target. All four cells used by
the fixture are rechecked as air on both threads, with zero remaining ownership,
no pending action, restored options, a persisted fresh UUID save and Java/wrapper
exit 0. Host rays and fixture teleports are synthetic; KCD was not connected.

The component permits one bootstrap and at most 16 confirmed stones in a bounded
5×5×5 volume, with immutable alignment, a 4.5-unit/500 ms host ray limit and
0.15-block agreement with the actual player's eye. Review fixed a preproof
scheduling race, consumed rejected IDs and strengthened proof/chunk freshness.
The earlier run `ee3a0b858a0841b9b7d0847bde2a1575` completed the same gameplay
checks but failed controller validation because Gson omitted a null failure
field. Its failed evidence is preserved. The corrected writer produces the
fully verified run above; 31 receipt regression cases pass in both PowerShell
5.1 and 7. Fabric build/remap succeeds; existing protocol and stone gate/proof/
mode checks pass. The default bridge, live HUD controls and installed renderer
remain unchanged. Shared alignment and transport have since passed the network
lab above; the newer source integration and remaining live controller work are
recorded at the top of this page.

**Crosshair targeting groundwork: read-only host aim sample implemented and
standalone verified.** The new separate Lua probe captures camera origin/forward
and nearest host obstruction in one call. It checks every hit, distinguishes
unavailable data from clear space, and makes no game-state changes. Fourteen
mock-engine groups pass 1,533 checks; host receipt validation passes 343 checks.
Its caller preserves source/log evidence and pins the existing tools process.
This read-only probe alone does not verify a live ray sample or live KCD aimed
action. The separate minor2 alignment/network result is recorded above. See the
[aim sample contract](../protocol/PROTOCOL.md#read-only-host-aim-sample-implemented-no-aimed-request-enabled).

**Selective capture implementation and earlier checks.** A separate
API v2 renderer preserves DirectInput camera axes while capturing world buttons,
then captures the full mouse for Minecraft inventory. Screen transitions drain
old input and require matching UI acknowledgements and rendered screens before
forwarding clicks. The selective compositor compiles and its 107 forwarding
checks pass; the previous three input variants still compile independently.
The final native adapter passes 775 checks; Selective/World/Mouse profile suites
pass 142/110/23 under both PowerShell 5.1 and 7. The pinned custom runtime build
passed source/provenance checks. Installation changed only the owned proxy and
addon after a verified 1,013-file save/profile backup, initially unarmed.
The first live attempt loaded the runtime and received frames, then stopped
before F8 because the controller misread an ordered-dictionary arm receipt.
That controller-only fix now passes 1,008 checks, including direct and JSON
receipt representations. That first attempt exercised no selective controls.
The subsequent run `ef8f44bfc62944faaf2bfea7dda8c091` completed two place/break
cycles in both games and delivered 85 inventory/key events. The user confirmed
everything except camera movement worked. ReShade's window/raw-message filters
still block movement despite the DirectInput repair. A separate revision 2
admits only owned, settled world-motion messages while retaining button capture;
its 223 policy/adapter checks, three upstream-SDK compilation checks, addon and
full runtime builds pass. Live camera verification remains outstanding. The live controller also
correctly retained failure because its last target-absent receipt was lost on
graceful relay disconnect. Java exited normally, cleanup completed, and the
temporary FPS cap restored. This run is partial evidence, not an overall pass.
Revision 2 has now been installed through the human-run restart after a verified
1,015-file save/profile backup; the fresh host loads the motion add-on unarmed.
The repaired relay journals matched results before disconnect while preserving
all command and game-write reset gates. Its 1,086 native, 275 relay and 1,008
controller checks pass. Fresh run `27420095abc54651ae5d3ec5bbbc7369` passes the
controller and confirms one place/break cycle plus 97 UI events, with normal
cleanup and restored FPS. The user confirms inventory and stone interaction,
but camera look still fails. The new counters show 1,333 passed window-movement
messages and zero nonzero DirectInput X/Y observations. The registered raw-input
helper-window path is a source-backed repair target; its use by KCD is
not yet directly established. The user confirms normal KCD camera movement
returns after Minecraft closes. Revision 3 now binds the helper exception to
the same-call resolved owner and successful mouse registration while retaining
foreground, lease, mode and pure-relative-motion checks. It passes independent
review, 138 focused native checks and a fresh pinned runtime build. The separate
runtime 6.8.0.5/addon bundle is staged; 544 profile checks per PowerShell version
and 1,008 controller checks pass. The exact revision 2 to 3 update preflight
passes. The human-run restart verified a new 1,016-file save/profile backup and
installed revision 3 unarmed. The fresh host loads the raw-owner addon and HUD
shader; live preflight passes. The completed revision 3 result is recorded above.
This still operates the fixed stone cell. Shared Java/C++ aiming geometry passes
198/222 assertions against the same golden vectors, but no aiming protocol or
live crosshair interaction has been enabled. See the
[selective capture record](research/HUD-COMPOSITOR.md#selective-camera-capture--2026-10-13).

**Physical world clicks: implemented, built and live verified.** Run
`62b35872e09d44a3b6b3a5474131e24e` passed four physical clicks and two
place/break cycles, with the user's report: "it worked fine." Both games confirmed
the operations, final air and cleanup; Java/relay exited 0 and the temporary host
FPS cap restored to -1. No keyboard or inventory events were needed. Focus loss
ended activation after 13.719 seconds, so this is not a full 30-second endurance
or inventory-transition check. The separate World profile maps fresh right/left
presses to the existing authenticated place/break relay. It uses the actual
selected Minecraft stone stack and client/server confirmations, with no timed
placement sequence. Inventory transitions retain button ownership; held presses
cannot become world actions. The existing mouse-only profile is preserved.
The bounded check intentionally freezes KCD mouse look for up to 30 seconds and
still targets one verified nearby cell. Free aiming, arbitrary blocks and normal
continuous play remain unfinished. See the [World profile record](research/HUD-COMPOSITOR.md#physical-world-click-profile--2026-10-13).

**A real Minecraft stone block is now visible in a loaded KCD2 development world.**
The user's 2026-10-11 screenshot and matching game logs verify this first live display,
alongside communication between both real games. A second user-provided screenshot
verifies the texture sharpness fix, with crisp front and side faces. Occlusion, parallax and full
coordinate calibration remain separate checks. Real Minecraft placement and breaking
have also made the stone appear and disappear in KCD2, confirmed by the user's live
observation. The final automated two-game run passes matching engine spawn,
deferred removal and cleanup acknowledgements with zero owned/pending replicas.
No retail native-engine hook is enabled.

**Combined HUD and stone guest: implemented, built and standalone verified.**
One owned Minecraft world now supplies genuine HUD pixels, selected inventory
items and vanilla block interactions through the existing authenticated protocol.
The fresh run `11f348f356984192a50f20d858d3ba30` passed eight UI events and six
requests: two placements, two breaks, and placement refusals for dirt selection
and an open inventory. All four changes had fresh client/server agreement; the
target ended as air, inventory stayed unchanged and Java exited normally.
The host peer was synthetic and KCD was closed. Live arming explicitly rejects
this fixture. The follow-on explicit `-StoneLive` controller now connects the same
guest to the real relay and verifies owned cleanup; its combined live check passes below.
See [combined guest evidence](research/HUD-COMPOSITOR.md#combined-hud-and-stone-guest--2026-10-13).

**Combined live controller implemented and built:** after physical F8 activation,
it sends one stone intent through KCD's existing console API, waits for both actual
Minecraft confirmation and a KCD engine spawn acknowledgement, then requests a break
after ten seconds. Exact process/session checks, an owned token, immutable deadline,
matching guest/native receipts and graceful relay cleanup are required. A fresh
standalone real-Minecraft regression passed after fixing a transient Windows file
sharing collision in the test peer.

**Combined live HUD and blocks verified:** run `a80522b281a64a238e8d66a61dee7fbe`
passes, and the user confirmed seeing both the HUD and stone appearance/removal.
The same guest's selected stone produced one client/server-confirmed place and
break; KCD acknowledged spawn, removal and zero-owned cleanup in one session.
The guest published 577 frames; KCD uploaded 559 and submitted 2,330 draws with no
upload drops. Java and relay exited normally, and the temporary 60 FPS cap restored
to -1. Focus loss ended input after 18.375 seconds, after the block cycle completed;
this is not another full 30-second test. Physical world-click evidence is recorded
in the newer milestone above.

**Current UI milestone: live Minecraft inventory mouse control inside KCD2.**
The user confirms the physical test worked. All 639 events were acknowledged,
including 635 pointer events with 20 clicks, 26 drag callbacks and 32 wheel calls.
The full 30-second activation ended on its timer, with KCD still in foreground,
fresh frames/ACKs and normal Minecraft exit 0. The hook recorded 1,535 immediate
state suppressions and matching drains, with zero drain failures. Its release
receipt still marked the final drain pending, so final native drain completion
and general host input exclusivity are not independently claimed.
The user noticed the guest window reappearing and lag during shutdown; cleanup
restored visibility before the seven-second save/exit path. The repair is now
compiled and independently reviewed: the explicit live-mouse guest stays hidden
through exit, with truthful cleanup evidence and actual Java exit verification.
Its automated checks and live hidden-window/process-exit diagnostics now pass in
the combined stone run. A separate user judgment of no-popup behavior was not requested.

**Inventory responsiveness:** mouse-enabled offscreen inventory now captures once
per rendered frame under the existing 30 FPS guest cap. A real isolated Minecraft
run completed all 43 pointer-fixture events and 11 inventory stages: successful
inventory captures averaged 32.9 ms apart (about 30 Hz), while hotbar captures kept
their existing cadence. All 692 focused Java checks and review pass. There were
no readback busy skips or fence-timeout polls; Minecraft exited normally. This is
standalone evidence, not a KCD display-rate or end-to-end latency measurement.
The next inventory session still needs to confirm perceived smoothness. The
combined stone run verifies hidden-exit diagnostics without opening inventory. See the dated evidence in
[HUD research](research/HUD-COMPOSITOR.md#inventory-capture-cadence--2026-10-13).

**Earlier keyboard milestone and accepted HUD size:** The user accepted the sizing in the earlier run
and now confirms "done, no kcd menu opened, worked" with the updated add-on.
Ten physical press/release events for 1, 2, 9, E and Escape were delivered and
acknowledged, including actual Creative inventory opening/closing. The latest
Minecraft run published 493 genuine frames and KCD uploaded 471. The hidden guest
and temporary 60 FPS host cap completed with real closed ACK, full cleanup and
restoration to the original uncapped KCD setting.

This verifies the short keyboard sequence, the reported absence of a KCD menu
during it, and live sizing. The diagnostic build records foreground loss after
15.766 seconds: KCD's window stayed valid/visible, but Explorer owned foreground;
ACK/image ages were only 19/47 ms. This is the intended focus-loss stop, and no
native gate fix is indicated. The later mouse run above now verifies the full
30-second duration; the earlier uninstrumented 10.47-second stop still has no established cause.
Minecraft saved and exited normally with code 0 in both runs.
All nine slots and server-confirmed stack swapping remain separately verified by
the standalone 31-event fixtures. Opt-in host HUD suppression is now implemented
and live setting/readback restoration passes; its combined visual result remains
unverified. General KCD input exclusivity and health integration remain unfinished.
Earlier failed runs and their evidence are preserved below.

The follow-on guest update handles vanilla drag ownership, wheel sensitivity,
and button releases across inventory closure. A separate opt-in 43-event fixture
now verifies real stack splitting, drag distribution, scrolling and held-button
close/reopen behavior, with fresh integrated-server inventory observations at all
11 stages. All events ran in the hidden, unfocused Minecraft guest. This is
standalone guest evidence. The separate physical mouse profile has now also
completed the live run summarized above.
The reviewed native first-close diagnostic build is now
installed and has supplied the live foreground-loss evidence above. See the
implementation record in [HUD research](research/HUD-COMPOSITOR.md).

A separate pinned ReShade 6.8.0 full-add-on source build now extends the existing
DirectInput hook with a 100 ms renewable inventory mouse lease. The add-on forwards
client-relative pointer positions, left/right clicks, drag and wheel events to
actual vanilla screens, and draws a cursor over the genuine Minecraft pixels.
Unknown devices/layouts, stale state or lost focus refuse or end capture. Closing
inventory releases the guest buttons before returning physical input to KCD.
The keyboard build remains separate.

The mouse profile passes five focused native/shader suites, 590 Java checks,
23 profile/rollback checks under both PowerShell 5.1 and 7, and a fresh real
43-event inventory fixture. That fixture ran with KCD closed: all 11 stages,
fresh server observations, 218 published/216 received frames and normal exit 0
passed. This is standalone evidence. The custom proxy/add-on were installed
unarmed after backing up 1,010 save/profile files and the previous renderer.
Live loading and inventory interaction now pass; general camera/input exclusivity
remains a separate qualification.
The installed configuration also skips ReShade's persistent tutorial prompt;
its brief startup/loading splash remains enabled.

**Current build: interactive one-cell stone controls live verified.** KCD console
commands `minecome_place`/`minecome_break` now request real Minecraft vanilla
actions through an opt-in minor1 protocol. Both real games now confirm placement
and removal after the relay log-framing fix; the user confirmed seeing the stone.
Both games stayed open during repair.
The earlier visual milestone and automatic mirroring proof remain historical;
the separate recovered-session receipts verify the new control commands.

**Current movement milestone: bounded coupled movement live verified.** Real vanilla
Minecraft walking, jumping and landing use a static, approximate patch sampled
from live KCD2 terrain. Fresh integrated-server poses now move KCD2's player;
delayed player/camera readbacks and restoration pass. KCD-focused keyboard/mouse
forwarding and full-world movement authority remain unfinished.

**Current movement-input milestone: external records drive real Minecraft.** A fresh scripted
producer now passes actual client/server walking, jumping, landing, yaw/pitch changes
and terminal key release in a new isolated world. Physical KCD movement-input delivery remains
unverified. The new consumer lab has no KCD movement follower.
Explicit key bindings and a session-bound starting camera are now implemented.
The updated Minecraft lab adopted the supplied initial angles on both sides and
completed its movement/view proof; the new KCD capture path still awaits a live run.

## Evidence matrix

| Feature | Source/build | Standalone verification | Actual game verification |
|---|---|---|---|
| KCSE adapter/version metadata | MineCome.dll Release built against actual KCSE API | DLL exports, wrong-version refusal, load/lifecycle/shutdown passed | Not loaded in retail; map/loader prerequisite missing |
| C++/Java wire codecs | C++20 and Java21 bytecode built | Protocol/coordinate tests, adversarial framing/auth/timeout/reconnect test passed | Real Fabric client connected |
| Java checks | Updated Fabric build succeeds | 3,428 protocol/socket checks,25 smoke timing checks and17 input-gate checks passed | Earlier dynamic smoke and new real console-driven client/server placement/removal verified |
| C++/Lua tests | Updated Native Release succeeds | Eight CTest suites pass across focused runs:414 protocol checks,1,017 mailbox checks, stone mapping/receipt tests,57 real-Lua lifecycle cases, legacy and interactive HTTP fixtures | Lua/HTTP engine bindings in these tests are simulated |
| Cross-language state/events | Native host and actual Java codec | Final run:55 host poses,56 guest poses,1 synthetic block event in integration.mjs | Explicitly synthetic peers for this check |
| KCD Lua/debug integration | Original manifest/script and C++WinHTTP adapter | Parser, quaternion basis, explicit FOV tests passed | Official1.5.5 game initialized module; loaded Trosky player/camera, HTTP Ping and Minecraft receipts verified |
| PowerShell debug requests | PowerShell7 helpers implemented | Direct loopback, disabled proxies/redirects, capability checks, response limits and absolute body deadline regression passed | User invoked Ping, Pose and ShowStone successfully against the loaded world |
| Two real game processes | Fabric plus official tools relay | Transport shared with tested core | User-run world test:449 KCD player/camera samples,1562 Minecraft poses,2 block events; game log confirms both event receipts |
| Minecraft player/camera | Fabric snapshots on actual client ticks | Finite fields/space validation | Unique flat world, actual player/camera/eye positions sent to host |
| Vanilla placement/breaking | Uses vanilla Creative inventory/interaction packets | Test checks both client and integrated server | Server/client stone after placement, air after break; native harness received add/remove events |
| Transient stone mirroring | Native copied mailbox, console consumer and original Lua sink built; current source loaded separately from the open package | Ordered ACKs, deferred deletion, finite bounds, missing ACK, Begin rejection recovery, failed cleanup, reconnect, harness rejection and lease cases pass | User confirmed appearance/removal from vanilla MC placement/break. Final real two-game run passes exact Begin, spawn119, deferred removal442 and cleanup ACK with zero owned/pending replicas |
| Interactive stone input | Original Lua commands, minor1 codec/mailboxes, native relay and fixed-cell Creative lab compiled; log-framing fix built and relay replaced while games stayed open | Exact request/action/result, capacity, replay, expiry, generation, cancellation, stale HTTP backlog, unterminated engine log tails and action gates pass | Real commands drive vanilla client/server stone and air, with matching KCD spawned/removed receipts; user confirmed seeing placed stone |
| Read-only ground query | Separate original Lua probe and exact-version/process/hash/HTTP-owner-gated PowerShell controller implemented |13 focused cases pass in real Lua5.2 with simulated engine bindings | One actual terrain ray returned finite hit position/normal/distance; hit height exactly matched the independent terrain elevation query. No movement or geometry streaming verified |
| Sampled-ground movement lab | Fabric1.21.1 collision mixins, bounded25-point Lua sampler and isolated lab compile; remapped JAR assembled |85 parser/coordinate/shape/sequence checks and14 real-Lua sampler cases pass | Real KCD2 supplied25 valid terrain hits; real Minecraft client/server walked1.2915m, became airborne, and landed on imported approximate slabs with literal underlying blocks remaining air. KCD2 movement not applied |
| Bounded coupled movement | Java trace assembled; PowerShell receiver/controller and game-thread Lua follower implemented |126 Java ground/trace checks,25 Lua follower cases with simulated bindings,15 final receiver cases pass; final guards also validate the historical live trace offline | Real Minecraft vanilla client/server walking, jumping and landing;22 forwarded server frames,21 delayed KCD player/camera readbacks, exact starting-position restoration and normal Minecraft exit0 |
| Lua input observer | Short leased callback wrapper preserves original callback and restores only its own handler |20 simulated-binding Lua cases pass |Final timed human check captured three real jump/press/value1 callbacks,13.5983m player displacement and view changes; watched walking/mouse callbacks were absent. Callback restored. Full input forwarding remains unfinished |
| Windows walking/mouse source | Separate read-only C++20 helper and pure Java decoder/session gate compile; Fabric JAR reassembled |598 native state/wire checks and148 Java framing/identity/lease/mouse checks pass |Actual15s OS registration/cleanup and301 neutral records pass; Java validates the exact historical recording. Physical control delivery remains unverified |
| External input applied to Minecraft | Bounded daemon file reader, game-thread lab and PowerShell controller compile |266 reader checks with zero skips,148 decoder/gate and126 ground checks pass |Fresh scripted producer and synthetic flat ground drive real Minecraft client/server walking0.8571695m, jump/landing, yaw/pitch, terminal neutral controls, zero post-settle corrections and normal exit. No physical KCD input or coupled authority claim |
| Starting view and key bindings | Read-only Lua camera capture, strict Java view seed and configurable native capture built |75 Java view checks,23 simulated-engine Lua cases,125 binding checks plus598 state checks;16 PS binding and14 marker cases pass |Actual MC client/server adopted synthetic yaw45/pitch−10, walked1.0727511m, jumped/landed and applied mouse once. New KCD capture and physical remapped keys are not yet live verified |
| Minecraft block model/atlas | Actual BakedModel and GPU atlas exporter built | Six quads,24 vertices, atlas bounds checked | Real1024×512 atlas exported and visually inspected |
| CryEngine block asset | Original OBJ→FBX converter plus installed official RC | FBX→CGF and texture TIFF→DDS compile succeeded; pixels compared | User screenshots show Minecraft stone in KCD2 world and verify the sharpness revision |
| World position/scale/depth | Algebraic hypothesis/tests | Known basis and inverse tests | Live entity bounds span1×1×1 engine units; depth/parallax and cross-game calibration still unverified |
| Original saves protection | Backup script | 982 copied files SHA256 verified | Original saves were not opened for the tests |
| Static Minecraft UI composition | Actual vanilla capture and original ReShade D3D12 add-on built | 36 Java capture checks; reset and aspect-fit contracts pass | User confirmed HUD visible in KCD2; logs record all three snapshot submissions and lease expiry |
| Continuous vanilla UI transport | Java21/JNA producer, bounded Win32 channel and native receiver built | 168 Java stream checks and 146 native checks pass; existing 36 snapshot checks still pass | Fresh real Minecraft world sent 344 nontransparent frames, four vanilla UI states, pause/resumption and closed marker to standalone receiver; no KCD compositor was armed |
| Continuous KCD UI compositor | Separate exact-tools D3D12 add-on installed with aspect fit, persistent texture and fenced upload slots | Native contract/lifecycle review and checks pass | Latest live run uploaded 471 frames/submitted 1,973 draws with zero drops; earlier user-accepted HUD size preserved. KCD's duplicate HUD remains |
| Reverse HUD input and background presentation | Separate exact-identity input channel, bounded hidden/offscreen presentation and callback-based focus readiness built | Hidden fixtures pass all 31 events, nine slots, inventory open/close and server-confirmed swap | Ten physical 1/2/9/E/Escape press/release events acknowledged/applied; user confirms controls worked with no KCD menu. The later mouse run completed the full 30 seconds; general host exclusivity remains unverified |
| Render-driven inventory capture | Mouse-enabled offscreen inventory captures once per rendered frame with the existing 30 FPS cap; hotbar timer unchanged | 45 cadence checks plus 647 pointer/stream/input/cleanup checks pass; actual 43-event Minecraft fixture measured mean 32.9 ms inventory capture intervals with no PBO busy skips/timeouts | Updated inventory cadence awaits a live inventory check; the combined stone run verifies hidden-exit diagnostics and normal Java exit |
| Inventory pointer lifecycle | Single active drag button, screen-owned releases, vanilla wheel scaling and explicit live opt-in built | 45 pointer policy/state, 192 stream/receipt and 353 input checks pass; actual hidden 43-event fixture verifies splitting/drag/scroll/held-close at 11 stages | User-confirmed physical mouse interaction; 635 pointer events and actual click/drag/wheel callbacks applied |
| Combined HUD and stone guest | Existing HUD world and selection drive vanilla stone interactions; explicit live relay controller and guest profile built | Actual Minecraft passed eight UI events, six authenticated requests, two placements/two breaks with client/server agreement and two exact placement refusals; unchanged inventory, restored cell and normal exit. Live controller lifecycle/receipt tests and native relay integration pass separately | User confirmed combined HUD and stone appearance/removal. One real client/server place/break matched KCD spawn/remove/cleanup, with normal Java/relay exit and restored FPS. Physical block controls remain unfinished |
| Host inventory mouse capture | Original pinned ReShade hook, API, add-on and cursor shader built; exact bundle installed | 56 native capture/SDK adapter checks, 95 forwarding/diagnostic checks, 338 input checks and both FX compilations pass; 23 profile/rollback checks pass in PS5.1 and PS7 | Full 30-second live activation, 1,535 immediate suppressions/drains and zero drain failures; final drain completion/general exclusivity not independently verified |
| Temporary host GPU-budget comparison | Shared opt-in Lua/PowerShell helper and live controller integration reviewed | 22 simulated-engine Lua cases and 98 assertions across 11 simulated-console scenarios pass; capped standalone fixture passed | Latest combined live run passed with verified −1→60→−1 restoration through requested End before expiry and timer cancellation |
| Bounded host HUD suppression | Opt-in `-HideHostHud` in the Live input lab; documented whole-HUD CVar, engine-timer writes and independent finally restoration | 29 simulated-engine Lua cases and 397 controller checks pass, including both HUD/FPS cleanup after failure | Actual tools `wh_ui_ShowHud` readback passes 1→0→1 and timer cancellation. Combined visual scope, subtitles/dialogue behavior and health integration remain unverified |

## Current artifacts

- Native DLL: `build/native/kcd2/Release/MineCome.dll`.
- Fabric runtime mod: `minecraft/build/libs/minecome-fabric-0.1.0.jar`.
- Official development bridge: `build/native/kcd2/Release/minecome_tools_host.exe`.
- Actual Minecraft model: `minecraft/run/minecome-export/stone/stone.obj`, `stone.mtl`,
  `block-atlas.png`. Source is actual vanilla baked geometry, not a handmade cube.
- Compiled CryEngine model: `runtime/compiled-block/Data/objects/minecome/stone.cgf`,
  `stone.mtl`, `block-atlas.dds`, with hashed provenance and live_draw_verified=false
  for each new compilation. A separate human verification record confirms the
  latest revision's live display and sharp appearance; compilation alone never sets it.
- Actual gameplay image: `minecraft/run/screenshots/minecome-smoke-placement.png`.
- Preserved Minecraft proof: `minecraft/evidence/live-smoke-final.log`.
- Native receipt proof: `runtime/logs/minecraft-final-world-peer.log`.
  Final real Minecraft run sent901 poses and2 actual stone add/remove events to the
  explicitly simulated C++ host; this is not a loaded KCD2-world gameplay test.
- KCD game command receipts: `runtime/logs/tools-live-evidence.log` and preserved
  `runtime/logs/tools-before-map-restart.log`.
- User's actual world proof: `runtime/evidence/live-world-20261011/user-screenshot.png`
  (4480×1440, SHA256 `fb01d17104c41006439ca5193fa1ce0c3bfc2075d43d832989185da4ef7716f9`).
  That directory preserves Minecraft/relay logs, KCD command receipts, and the
  original blurred material's compilation/deployment fingerprints before revision.
  The screenshot is human-provided evidence, not an agent-controlled GPU capture.
- Sharpness proof: `runtime/evidence/sharp-stone-20261011/user-screenshot.png`
  (SHA256 `66e83cf7df3b59562652c7197ce5a6a07dec0d6c9c7eb81951eaafeae893d0b9`).
  That directory preserves compilation/deployment fingerprints and `verification.json`
  linking the user's explicit confirmation and image to the unchanged staged package.
- Machine-specific inventory/hashes: `runtime/environment.json`.
- Existing saves backup: `runtime/backups/20261011-145242/kingdomcome2` and backup.json.

Runtime assets, game logs, worlds, credentials and backups stay local and ignored.
Source docs retain reproducible commands and the evidence summary.

The official-tools `Mods/minecome` package was updated only after verifying its
existing SHA256 against our own deployment record; its prior package/manifest were
backed up. The updated package contains the original transient entity test and actual
compiled Minecraft assets. The user successfully ran `scripts/Start-Kcd2ToolsTest.ps1`
after the agent's live-world launch was rejected by automatic review. All initial test game/host processes
have closed normally or been recovered as recorded. The user's then-loaded development
world stayed open during the earlier automatic mirroring tests; owned Minecraft/relay
processes saved/exited normally. The user has since closed KCD2.

Earlier Java hardening followed the initial live gameplay test and was verified with standalone
and loopback regressions: strict UTF-8/HELLO lengths, absolute fragmented handshake
deadline, empty GOODBYE, stale host pose expiry, bounded event draining and rejection
of invalid outgoing space/role. Previous Fabric jar SHA256:
`1421924607162227f56018c2bab9161146e92915bb2c5c508b16cba8dee1a1f5`.
The user then launched the final development sources through Loom and verified
communication with the loaded KCD2 world. The fresh Minecraft log records
`VANILLA_SMOKE_PASS`, host poses received=57, and normal world saving/shutdown.

## Phase status

0. **Reconnaissance/architecture/build system: implemented.** All requested source
   projects inspected and pinned; game/tools/dependency versions discovered. Official
   native framework limitations and a working debug alternative documented.
1. **Communication: live verified through official tools.** Real Fabric mod and KCSE DLL built;
   standalone C++/Java and real loaded-world bridge pass. The retail KCSE game
   initialization test remains blocked by the missing validated address library.
2. **Read-only state: live verified.** Actual Minecraft world positions and loaded
   KCD player/camera sampled and exchanged. A local bounded Minecraft-to-KCD
   follower now passes live player/camera readback and restoration. General
   calibration, FOV/projection and sustained movement authority remain unverified.
3. **First block: visible in live KCD2.** Native asset compilation, real world loading
   and display are verified by the user's test. Material sharpness is now live verified;
   occlusion/parallax need targeted visual checks. The user performed the launch
   after automatic approval review rejected the agent's attempt.
4. **Transient stone updates: live observed.** Actual MC feed drives
   a bounded KCD stone sink via acknowledged engine-console commands. World/session
   changes clear/reauthenticate; failed removal is retained/retried. The user confirmed
   actual appearance/removal. The final live rerun passed exact Begin/spawn/removal/
   cleanup receipts after handling deferred deletion. Persistent and general blocks
   are not implemented. First console-controlled single-cell placement/breaking is
   now live verified through actual Minecraft client/server and KCD engine receipts.
5. **Initial collision/movement prototype live verified.** Real vanilla Minecraft
   uses approximate sampled ground on both game threads and briefly drives KCD2's
   player/camera. General collision streaming, KCD input and sustained authority remain.
6–7. **UI foundation implemented; broader gameplay remains.** Static vanilla HUD
   display is live verified in KCD2. Continuous vanilla UI transport passes with
   real Minecraft and a standalone receiver; the installed streaming compositor
   now displays the HUD inside KCD2. Inventory input, hands, NPC/combat, terrain
   deformation, mobs and advanced features remain unfinished.

## Next concrete verification

The sharper material was compiled and staged in the owned official-tools package
(SHA256 `a6ad4df11600b78ff9102f3386f58ce22a5a93a3e706b8146f9fa9e75489083e`).
All262,144 DDS pixels match the original16×16 stone pixels repeated32×32, and
all24 remapped UV corners select the same source colours/orientation. Three official
RC stages passed; the DDS is512×512/1,048,712bytes and the material470bytes.
The point-filter hint is included but may be ignored by stock Illum. The user has
verified this asset-level mitigation in a fresh live frame: crisp front and side
faces, with the explicit report "Fixed it!". The installed package matched
the hash above at that verification. Its Lua sink has since been updated; the current
package hash is in `runtime/lua-deployment.json`. Previous owned packages are preserved.

`scripts/Start-BlockMirrorTest.ps1` runs against the already-loaded fresh official
development world. Real MC creates a new UUID lab, waits for fresh KCD player/camera,
places stone, holds15 seconds after client/server confirmation, then breaks it. The
native host uses a session-local display island, with CALIBRATED still false. The
user has confirmed appearance/removal; the final ordered removal ACK retest passed.
Parallax, occlusion and distance/minification quality remain separate visual checks.
Do not use newer retail saves in this build. In parallel, obtain/generate a verified retail
Steam1.5.6 address map and add a pre-hook loader compatibility gate before enabling
native engine access. Do not call either route playable based on an asset build or
handshake alone.

## Stone mirroring continuation

Updated Fabric JAR SHA256:
`c825108bc4f6a5089d8a9f35135d9ff90c6df65d27f251d4b665e97f010ca237` (52,377bytes).
Native7/7CTest passed with the original HTTP/engine/Minecraft fixture explicitly
labelled simulated; its local evidence is `runtime/tools-stone-fixture-*/verification.json`.
Lua lifecycle tests now cover46 cases in the existing Wireshark Lua5.2 DLL without
installing anything. This DLL uses simulated engine bindings; live receipts are separate.
The owned development package was hash checked, backed up, and updated while KCD2
was closed. It retains the same sharp Minecraft CGF/MTL/DDS contents.

The new actual Minecraft dynamic smoke passed against the explicitly synthetic
native host on38773: client and integrated server confirmed stone at16:26:24,
vanilla break issued at16:26:39, and both confirmed air at16:26:41. The native host
received exactly two events17.097352seconds apart; Java queued2/sent2/dropped0.
Evidence is `minecraft/evidence/dynamic-smoke-20261011`. This validates Minecraft
and the new timing/session transport; it does not establish a live KCD sink.

## Live dynamic stone continuation

`runtime/evidence/block-mirror-20261011-165548` preserves the actual two-game run.
Fresh Minecraft UUID0d0ff987-a4f6-4fec-9a75-d7b92349239f sent add/remove sequences120/441
at(-5,-60,-4). Both client and integrated server confirmed stone at16:56:37, vanilla
break followed at16:56:52 after the15-second hold, and both confirmed air at16:56:54.
The client queued2/sent2/dropped0 and saved every dimension before exit0.

KCD accepted exact session1791734195516527 and spawned the actual stone geometry with
one-unit bounds. It reported cleanup_pending for sequence441, then ended with
owned_count0/pending_count0. The native host received747 live KCD player/camera samples,
1,820 Minecraft poses and2 block events. The user explicitly confirmed: "Yes, it
appeared and disappeared." This is human visual observation; no new KCD frame was
captured. The archived Minecraft screenshot is separate (SHA256
b440d1ff0dc8cd1426b49ecbbbc159309b07f88617972006b208a00ee5802461).

The strict test correctly remained false for ordered removal ACK, because it ended
the session on pending deletion. Lua now retains the original removal metadata and
emits removed exactly once after actual absence; the native consumer waits within
the original two-second deadline. Seven suites including46 Lua cases pass.

The real VM rounded the previous numeric session1791733572711306 to1791733520138240;
no Apply was sent after that mismatched Begin. IDs now remain canonical decimal text
across the float32 Lua boundary. The numeric-ID failure is preserved separately in
`runtime/evidence/block-mirror-20261011-164527`. The current workspace source hash and
installed open package fingerprint remain distinct in each run record.

The final run `runtime/evidence/block-mirror-20261011-170737` passed with fresh UUID
ab32daa1-3972-4454-be0e-6d010ac2fd60. Exact engine session1791734901712424 acknowledged
spawn sequence119 at MC(-4,-60,-7); removal sequence442 emitted cleanup_pending then
removed for the same session and sequence. Engine End returned ended with zero
owned/pending replicas, and the native consumer recorded the matching cleanup ACK.
Vanilla client/server confirmed stone17:08:23, break17:08:38 and air17:08:40. Minecraft
saved all dimensions and exited0. `run.json` reports VanillaSmokeVerified=true and
EngineMirroringAcknowledged=true. VisualVerified remains false for this final rerun;
the prior user's explicit visual observation is recorded only against its own run.
The relay expired normally with placed1/removed1/rejected0/cleanup_acktrue,
717 fresh KCD world/camera samples,1,803 Minecraft poses and exactly2 block events.
Only the user's existing KCD2 process remained open when that run finished; it is
closed at the current continuation.

The loaded Lua snapshot and source both hash to
`ca643cf32442336ec375131287ee73a3df12aee505cf95e0b4ea75e27d914a81`.
The helper uses a fresh read-only snapshot path with Script.LoadScript and proves
evaluation by a changed function reference plus decimal_text_v1. Actual old-path
ReloadScript left functions unchanged and is not used as reevaluation proof.
Native tools host hash:
`85099fd5066080cd5ee4f81a6334e078409139927af30635cb1ac4c1778261a9`.
The updated package is prepared locally with unchanged sharp assets (SHA256
`bd1443b067de51cd9d31423cbe505b0e5584b4af7954a7fb915633e00eb2fc95`), but the user's
open game retains its recorded older package. Stage the prepared source with the
owned staging helper only after KCD2 closes normally. Every new test helper invocation
loads and verifies the current original Lua snapshot without replacing that open pak.

## Interactive build continuation

The first interactive implementation is source-complete for a bounded one-cell lab:
Lua registers two console commands and emits exact decimal-text request IDs;
the official-tools relay forwards fresh intents; Java client ticks invoke vanilla
Creative placement/breaking in a new UUID flat save. It performs no automatic
actions and has no automatic Minecraft exit. The existing real block observer and
acknowledged Lua display sink handle resulting changes. Result1 establishes dispatch
only; separate client/integrated-server observations and KCD engine receipts are
required before a live action is considered verified.

Checks are focused on changed features: input format/negotiation,16-slot mailboxes,
ID replay, one-second expiry, stale world/session/reset, explicit cancellation,
HTTP outage backlog and vanilla action gates. A stale log backlog defect was caught
and fixed: recovery cannot make old console intentions new requests. The focused
native HTTP fixture passes and is explicitly simulated in
`runtime/tools-stone-fixture-hcBK4s/verification.json`. Default minor0 behavior and
the legacy fixture also pass. Eight native suites passed across those focused runs;
Lua57, native protocol414 and mailbox1,017 checks; Java3,428 plus25 timing and17
action-gate checks. No live game was launched for this new feature.

Current remapped Fabric JAR:72,239bytes, SHA256
`2247d13ed2df216b6214eac83193e0b968c641bd9c4667bd32bcbc90fa51e69b`.
Current native tools host SHA256:
`1a32bbfde616304ef98e3c88da5c0541d1e7fc81aa55eb9fc0b8c708c4e5b8b0`.
Current original Lua:33,634bytes, SHA256
`54167f3b6e2628e23db09ab19c970584a5c81ab65c67806e25e51bc53bee9aa6`.
Offline package `build/packages/interactive-stone-20261011/data/minecome.pak` hashes
to `5447e70ce9315668574385c75121d2e719de492bbfe90bbc4c559efdef014ac9`.
Its four entries match current source and the unchanged sharp CGF/MTL/DDS exactly.

With KCD2 closed, the owned staging helper verified the old package/manifest,
backed them up in `runtime/packages/previous-20261011-211052`, and staged the
interactive source. Installed pak SHA256:
`04d9bc27f32a91ca04ef655157989bf46b93bc4c1f4f4cb92302e783109578fc`;
manifest SHA remains `dbb73b2152507136b9c56ab7b8558feabef7c524c40009ea9247cd2d0e6cf776`.
Different archive timestamps make offline/staged pak hashes different; their
contained source/assets are checked independently. The earlier tested live snapshots
and packages retain their historical hashes above.

Use `scripts/Start-InteractiveStoneLab.ps1` after manually loading the fresh official
tools world. It verifies new Lua command registration and waits for
`INTERACTIVE_STONE_LAB_READY`. Try `minecome_place`, then `minecome_break`, in the
KCD console and close Minecraft normally. Its owned stop file requests native
cleanup and bounded shutdown. New evidence goes to `runtime/evidence/interactive-stone-*`.
The prepared `scripts/Test-BlockRelayLoss.ps1` is a separate expected-fault check
for actual engine lease expiry after stopping only its verified owned relay; live
execution remains pending. Its closed-game refusal and syntax were verified.

The requested first major objective—both real processes communicating with actual
Minecraft stone visible in KCD2—has been achieved. The recovered live session also
verifies the interactive commands. Next priorities are supported movement/camera
authority and KCD collision export. Then expand selection/blocks, inventory/HUD and world persistence before
calling a build broadly playable. NPC/combat and terrain deformation remain later
phases. A final release date is not defensible until movement and collision hooks
are demonstrated. Future checks follow changed features and milestone gates;
unchanged stone assets do not require repeated static display tests.

## Live interactive repair and verification

The user's first console test exposed actual log behavior absent from the initial
fixture: KCD commonly leaves its newest record without a final newline. The relay
kept a stale flag until its whole read buffer became empty; after a reconnect that
buffer never emptied, so healthy later intents were rejected as `stale_log_batch`.
All four original user inputs reached KCD Lua but were rejected before Java.

The relay now tracks stale provenance and first-byte age per carried line. Finishing
that old line releases its taint; independent later lines use their own batch's
age/generation. Partial old inputs and interruption backlogs still reject. The
focused fixture now uses prefix CRLF with an unterminated final record, matching
the real game. It passes fresh reconnect recovery, stale outage rejection, matching
actions/results and final cleanup. Bounded shutdown also performs a read-only
SamplePose so the final End receipt gets its next separator. Evidence:
`runtime/tools-stone-fixture-giijPd/verification.json`. Only changed behavior was
retested; the earlier eight-suite baseline remains recorded above.

The repaired host was first built separately while the old executable remained
running. The captured owned relay36964 then received its own graceful stop file;
its engine End acknowledged zero owned/pending entities. Both KCD PID54132 and
Minecraft PID42156 stayed open. The standard host was rebuilt only after the old
relay exited, and replacement relay18440 accepted the existing real Fabric client
without restarting its UUID world. Current standard native host SHA256:
`e66a839b4fb3f153281115ed9a0b74200f228263deb15d1e15326b788345cc6f`.
The separately built fixture host hashes to
`c458cdad3b9e1d8dc47e99a74d2cc81220ab82e3575b282a645b7b1abae25834`.
Both contain the same repaired source; different build paths produce different binaries.
Lua, Fabric and sharp assets were unchanged.

In the existing lab UUIDba028c54-81dd-45a9-b8f4-7a47286a2af7, request6 placed stone
at MC(0,-60,9). Real client and integrated server confirmed it at21:32:38. Native
sequence526 spawned the actual geometry in exact engine session1791750759087564
at approximately(124.57,2045.35,56.18). The user answered "Yes, I can see the stone."
Request10 broke it at21:33:31; both real Minecraft states confirmed air, and the
same engine session/sequence1514 progressed cleanup_pending→removed with zero owned
entities. Further request11 re-placed it with confirmed client/server state and
engine sequence2089. A stone was intentionally left for the user's manual controls.
Human appearance is verified; human removal observation was not separately requested.
Current session shutdown/lease-loss testing remains separate and pending.

`runtime/evidence/interactive-recovery-20261011-213123` preserves the old executable
and logs, new relay provenance, actual Minecraft/engine snapshots and verification.
A one-session owner observes only the captured Minecraft PID/path/creation time
and requests graceful relay stop through its own file when that client exits.
It never stops either game. The replacement relay itself has a30-minute deadline.
The original helper's record remains separate from this recovered live session.

## Movement milestone: first live ground-interface probe

The next playable milestone is KCD-focused input driving vanilla Minecraft walking,
jumping and collision, with KCD's player/camera following Minecraft's result.
At the time of the first probe it was not implemented. Exact1.21.1 bytecode and matching Yarn documentation
identify the vanilla input/collision paths in `docs/research/MOVEMENT.md`.
Installed KCD spawn scripts verify position and actor-view setters; their constraints
and unresolved guards are recorded in `docs/research/KCD-MOVEMENT.md`.
The pinned SkyCraft source targets a different Minecraft version and its hooks
cannot be copied directly.

`kcd2/probes/ground_probe.lua` is an original, explicitly invoked diagnostic outside
the installed mod package. It performs one8m downward ray, excludes the player,
uses only exported entity masks, checks bounded finite hit fields, and compares
`System.GetTerrainElevation`. Unknown return shapes are reported without geometry
claims. It does not move entities, install timers or reload the live stone sink.
Thirteen focused cases pass using the existing Lua5.2 library; engine functions in
those cases are simulated.

`scripts/Test-KcdGroundProbe.ps1` verifies the discovered official Steam tools
executable's exact hash/version, captures its process identity, and checks that it
owns the numeric loopback port1403 before each console dispatch. A unique immutable
source snapshot, changed function reference, fresh log offset and matching GUID
receipt distinguish actual evaluation from an HTTP200. Log capture is capped to a
fixed extent within8MiB. Its read-only preflight and actual execution passed while
both games remained open; no active binary or installed package was replaced.

At21:47:33 on2026-10-11, actual KCD PID54132 returned one `ent_terrain` hit beneath
player `(1.4335724,2005.4136963,72.3600693)`. The ray started1m above the player and
returned distance1m, normal `(0.0965667,-0.2414021,0.9656085)`, and hit Z equal to
terrain elevation72.3600693. This verifies one live ground query, not a complete
collision mesh, buildings, streaming coverage, movement authority or camera follow.
Probe SHA256:
`5eed5916204de8a5002ded81301cd02e4dc267c8aefaa1336e9b2a2f4f006829`.
Evidence: `runtime/evidence/ground-probe-20261011-214733-56fd0292a0634ca9a60b2ff2d2912fe7`
contains the source snapshot, fresh engine log, receipt and provenance.

Next implementation gate: bounded host-derived collision coverage in a separate
owned Minecraft lab, installed on both client and integrated-server threads; then
short leased input through the normal vanilla tick and measured walking/jumping.
Only after that proof should KCD position/camera authority follow the guest. General
terrain, structures, stale-coverage recovery and coordinate calibration remain work.

## Live sampled-ground movement lab — 2026-10-12

The new opt-in lab installs immutable, exact-world-scoped collision shapes on both
Minecraft game threads. It uses the inspected1.21.1 collision-shape call through
a MixinExtras0.4.1 wrapper, leaving the normal movement tick responsible for motion,
gravity, jumping and landing. The first launch exposed a mixin package error:
ordinary classes cannot share the reserved mixin package. The mixins were moved
to `dev.minecome.terrain.mixin`; the corrected actual game then initialized and
ran successfully. The failed launch created no world and its evidence is retained.

The new read-only sampler performs25 terrain-only rays in a5×5 grid, excludes the
player, and withholds every geometry result if player identity/position changes.
The controller loads a unique immutable snapshot, verifies the exact tools
executable/hash/PID and ownership of port1403, and combines only matching fresh
receipts. Complete delimited log records avoid premature parsing of a nested JSON
object from a partial write. Supplied live files must match their adjacent captured
verification, source snapshot, run token and content hashes; a provenance label
alone is insufficient. Fourteen focused real-Lua5.2 sampler cases passed, with
engine bindings simulated. The PowerShell scripts parse; their partial-record
regression and actual capture passed.

Each sampled quad becomes a0.5m-thick horizontal slab at its four corners' average
height, yielding16 slabs across4×4m. Minecraft receives the KCD basis
`(x-centerX,64+z-centerZ,-(y-centerY))`. This is an explicitly approximate heightfield,
not general terrain/structure geometry or a streaming collision service. The new
UUID save uses an empty flat Adventure world, with proxy cells confirmed as air on
both sides. Server flight validation is allowed only in that new lab because its
air-block check cannot recognize proxy support; the player's flying ability remains
false. No gameplay physics is reimplemented.

Both installations acknowledge before a single vanilla server teleport. Subsequent
ticks set only bounded held-key state, read immutable server observations, and
refuse stale coverage, expired input, menus, world changes and post-settle corrections.
Both client and server must record walking, becoming airborne, and landing with
proxy support. Query counts also include diagnostic support checks and alone do not
demonstrate movement. The previous pause-on-lost-focus option restores at shutdown.
The lab saves its new world and exits normally after40 seconds.

The first corrected run used a labelled fixture and proved only the real Minecraft
hook/path. Evidence:
`runtime/evidence/ground-movement-20261012-093200-1377d50698f7454eaa3fb68a553d06c9`.
It walked1.3339m and passed client/server airborne and landing checks, then exited0.

After the user loaded the official test world, actual KCD PID47092 produced25 valid
terrain hits around `(120.1787033,2040.6510010,56.2934151)` with stable player identity.
Capture:
`runtime/evidence/ground-patch-20261012-093530-c023b27019c74a3d920410e50e38116d`.
Probe SHA256:
`56b033ad1bc9dc1b6283ffcf1c626e3c479c4b8135dcb92dcdb0e48a1f0d6bdf`.
Captured patch SHA256:
`48a7af5b65a6de98a70cf7e96641b2dd2bdbd71f57075ab9e73fbbf24ba3514a`.

The real Minecraft lab consumed that exact patch. At09:35:56 Europe/London,
client and server both confirmed1.2914985m walking, airborne motion and landing.
Final feet were `(-0.7914985,64.1895218,0.5)` in the lab. Two initial position packets
were counted; none occurred after stable-ground handoff. The lab exited0 normally
at09:36:38. Evidence:
`runtime/evidence/ground-movement-20261012-093528-19984ff6a26a4d7a99b32e56ef32ca7c`.
KCD2 remained open and its player was never moved by this test.

The Fabric build passed85 new ground parser/transform/shape/sequence checks,
alongside the required3428 protocol,25 smoke timing and17 input-gate checks.
Following the runtime package fix, source classes ran successfully and the final
runtime JAR was reassembled:108,327bytes, SHA256
`6c2b4f9862828d40c6dc5f3cef3c2f114a91be5263b24b6871e6a2d6df64ebf4`.
The actual games ran development classes; this is not a separate packaged-JAR
installation test. Existing native binaries, installed Lua pak and stone assets
were not changed by this milestone.

At this milestone the next checks were KCD input delivery and bounded player/camera
following; the continuation below records their distinct outcomes. Stock action
names are known, but ordinary movement delivery to Lua is not yet established;
`docs/research/KCD-INPUT.md` distinguishes UI listeners from actual gameplay input.
Full terrain streaming, walls/ceilings, rebindable input, authority recovery and
retail native deployment remain outstanding. Reproduction: `kcd2/MOVEMENT-LAB.md`.

## Live coupled movement — 2026-10-12

The supported tools route now has a bounded, actual Minecraft-to-KCD follower.
`scripts/Test-CoupledMovement.ps1` authenticates the exact running tools executable,
process creation time and numeric loopback listener owner before dispatch. The
public Windows owner-PID TCP table avoids a slow per-frame network cmdlet. A unique
immutable Lua snapshot must change the expected function reference and produce
matching fresh game receipts. HTTP200 remains dispatch evidence only.

An initial capability probe verified the actual actor's userdata identity, `nil`
linked-entity contract, stationary velocity, ordinary camera and supported state
readers. A separate one-shot probe moved X by0.1m on the game thread, measured
camera following on later frames, restored the original position, and confirmed
timer cancellation. Evidence:
`runtime/evidence/movement-probe-20261012-100202-9d50f46e472c423491afe484af55aae4`.
This primitive alone was not Minecraft movement authority.

The full coupled run used KCD PID47092, started08:33:05.9483691Z, and the official
1.5.5.0 tools executable SHA256
`a32d077e6b54e5cd0c5a5f3194f473779706ff266a711e4745ccdb598843340a`.
Its immutable follower source and current source both hash to
`d946fc75e1fac243799f50d347867da0ac6b928572189b7f1c45221e9a4a7ee8`.
Fresh25-ray ground capture:
`runtime/evidence/ground-patch-20261012-103223-1b86b4835fd048e7aff977bc0ff287ad`.
Patch SHA256:
`a7e6df101f0021bba7722ca8cfa3948ea7b8aab54e91f8a089bfb48e25a16f0c`.

At10:32:51 Europe/London, actual Minecraft save
`MineCome-Ground-bceaa18e-a33e-41ea-ae3c-9821176beae7` passed client/server walking
of1.2914985m, becoming airborne and landing against that exact patch. No position
corrections occurred after the stable-ground handoff. The trace contains26 complete
records, with separate client prediction and advancing server observations.

The controller forwarded22 fresh server frames;21 delayed KCD game-frame receipts
confirmed the corresponding player positions and ordinary camera following.
Target X spanned1.2914963m. Target Z spanned1.5264473m including both jumping and
ground-height differences. Maximum camera-offset error was0.0912572m against the
probe's0.15m tolerance. These are logged engine readbacks, not a human visual test
or a claim of smooth sustained gameplay.

The game-owned follower returned the player to the captured starting position
`(120.2775345,2044.7459717,56.0587387)` after2.573s. Its later terminal receipt
confirmed actual position readback, camera-offset error0.0417432m, explicit end
and all owned timers cancelled. The owned Minecraft helper40660 exited0 after
normal lab saving/shutdown. KCD stayed open at test completion. Primary evidence:
`runtime/evidence/coupled-movement-20261012-103222-acc3d355b4264e3f8d74076c47e54d3f`
contains the source snapshot, capabilities, NDJSON trace, forwarded frames, fresh
game log, delayed receipts, independent Minecraft log and `verification.json`.

The follower enforces a400ms arrival lease, fixed8s absolute deadline, identity
and state checks, small displacement bounds and guarded restoration. Native KCD
physics remains active; unexpected state/navigation relinquishes ownership rather
than promising a general rollback. The controller sends only the latest valid
server sample, with a150ms HTTP deadline; the game independently consumes queued
values on its own thread. Lua's initial first-pose deadline is800ms. No movement
callback, action map, native input freeze, original game executable, installed
package or native binary was replaced by this milestone.

Focused verification:126 Java ground/trace checks and remapped JAR assembly pass;
25 real-Lua5.2 follower cases and20 input-observer cases pass with simulated engine
bindings. The final receiver passes15 standalone PowerShell cases. Its final
compound-observation-age and successful-end correlation guards were added after
the live run. The recorded trace passes those guards in a separate offline replay
using per-record UTC times; all22 recorded dispatches also satisfy the final300ms
observation-age bound, with maximum82.9525ms measured at HTTP completion.
`offline-replay.json` explicitly records that this is historical validation, not
a second live run. Final receiver SHA256:
`0b7d42837c2fc438adc213b3fe666f6c13641f199e9315386c1516542911376c`.

Current Fabric JAR:118,812bytes, SHA256
`cefe3f945f97a913b0bdefc65af9bb12899b78850b395468c1587bd6f4d4664a`.
The actual Minecraft run used development classes; this hash identifies the built
artifact and does not claim a separately installed packaged-JAR test.

The temporary Lua input observer expired and restored its original callback.
The60s window recorded zero whitelisted events and55 stationary position/direction
samples. The user's "done" reply came afterward; a later capability sample showed
movement, so delivery of real movement/mouse actions to Lua remains inconclusive.
Evidence:
`runtime/evidence/input-probe-20261012-100653-d3e5a984d29744d29b152481c91e81dc`.
Observer source SHA256:
`583aea483f0f5d8931c324819aa915f83b3e85cea3d08f181a140c1abdd3d92f`.
The existing game callback was delegated unchanged; no input events were injected.

The next playable gate is KCD-focused keyboard/mouse intent driving Minecraft,
with focus/menu neutralization and release/timeout recovery. Streaming collision,
structures, rotation/FOV alignment and sustained exclusive movement authority
remain separate work. This result proves a short local follower over approximate
ground, not completion of those requirements or the final build. Reproduction:
`kcd2/MOVEMENT-LAB.md` and `scripts/Test-CoupledMovement.ps1`.

## Source repository and input recheck — 2026-10-12

The project now has its own local Git repository under MineCome, with origin
`https://github.com/gabrielpery/minecraft-kcd2.git`. The existing parent workspace
and unrelated `repbase` directory are outside this source repository. Publication
excludes `runtime`, `minecraft/evidence`, build outputs, token files, downloaded
references, SDKs, game assets and saves. The normal Gradle wrapper is retained
with its embedded Apache licence and existing third-party notice. Text attributes
keep the Unix Gradle launcher executable-compatible through LF line endings;
the local Git index also records its executable bit.

The reloaded official tools process50544 acknowledged a fresh60s input observer.
Its lease expired and restored the exact callback, with zero action receipts and
76 stationary position/direction samples. The capture remains inconclusive for
physical input delivery; an empty callback log alone does not prove that gameplay
actions are unavailable to Lua. Evidence:
`runtime/evidence/input-probe-20261012-143555-490f58f86d8841968ec0471601ef810d`.
The controller now waits for the matching asynchronous installation receipt
before reporting that the observer is armed.

The initial source import was pushed as commit `98acd75` on
`codex/initial-import`. A fresh remote read confirmed the exact local commit at
both that branch and remote HEAD; the local source working tree was clean.
At the initial import, the then-private source repository contained 119 files. The three personal
executable examples were replaced with portable PowerShell7/Python instructions.

The user reported that the first prompt was missed, so its zero-motion recording
must not be interpreted as a failed input route. The restarted observer was
announced visibly and the user replied "done" during the requested test. Final
evidence:
`runtime/evidence/input-probe-20261012-144246-5530fe25909c46969d6a6052bd1b1c9a`.
It contains77 position/view samples, maximum player displacement13.5983179m and
maximum change in the forward unit vector1.7893179. Three callbacks reported
`action:"jump", activation:"press", value:1`; no jump release, watched movement
or watched mouse action was captured. The60s game-owned lease restored the exact
original callback and the explicit end acknowledged restoration again. The
module hash remained `583aea483f0f5d8931c324819aa915f83b3e85cea3d08f181a140c1abdd3d92f`.

This is actual partial semantic-input proof. The player and view changed during
capture, so absence of the watched walking/mouse action names is now a meaningful
observation for this callback/build. It does not prove every Lua input interface
is incapable of reading them. The original `PhysicalInputDeliveryVerified:false`
field remains conservative for complete forwarding; `analysis.json` records
the separately proved jump callback and missing movement/camera callbacks.
Next implementation needs a supported walking/mouse capture path with focus/menu
neutralization, bindings and release/timeout handling. No further repetition of
this same callback test is needed before investigating that route.

## Windows input capture layer — 2026-10-12

`tools/input_capture` now contains an original standalone Windows Raw Input
helper and pure state machine. It observes literal W/A/S/D, Space and left Shift
plus relative mouse movement in the exact target process's foreground window.
It does not replace a game callback, suppress native input, inject keys or enable
Minecraft game-thread application. The exact pinned tools executable/process gate
remains in `scripts/Test-KcdRawInputCapture.ps1`; the helper additionally pins PID,
creation FILETIME and a live process handle. No game address map or engine offsets
are used by this route.

Focus changes disarm the helper through both current-foreground checks and a
same-thread out-of-context foreground-event observer. A fresh F8 press with
controls released is required to rearm; a neutral first sample prevents inherited
held inputs from resuming. Unsupported actions, device changes and malformed or
stale packets disarm. Prior-phase queued packets are discarded without renewing
the epoch, avoiding starvation from a rapid mouse stream. Mouse movement is
bounded and consumed once; no other app metadata or typed-text stream is recorded.
F8 is a manual latch, not proof of engine gameplay/menu state, and remains visible
to KCD2. Literal mappings and mouse gain still require integration/configuration.

The writer uses a new resolved local evidence path, a1MiB/2500-record bound,
fixed20Hz sampling, bounded message batches and an independent15–120s deadline.
Termination clears controls, unregisters the two own Raw Input classes, removes
the foreground observer and closes its own resources. The wrapper only recovers
the exact helper it created; it never stops KCD2.

`ExternalInputDecoder`, `ExternalInputRecord` and `ExternalInputSessionGate` are
pure Java receiver components, with no game calls. They validate exact fields,
finite/bounded values, duplicate keys, UTF-8, process/session identity, sequence,
record age and a local monotonic lease. Invalid, stale or replayed data closes the
session with neutral controls. Focus/menu/lease reset requires a new neutral
armed sample. Fresh mouse frames accumulate until consumption within bounds,
with the earliest pending delta's expiry retained; newer frames cannot extend
old mouse intent. Malicious decimal exponents are bounded before conversion.

Final focused verification: native Release builds, its state-test executable
passes598 checks, `externalInputTest` passes148 checks, and the remapped Fabric
JAR assembles. The first Windows lifecycle attempts refused startup because
this system's registration readback omitted the requested `DEVNOTIFY` bit.
The gate now permits only that omission: exact own window and two classes remain
required, and `NOLEGACY`, interception-related flags and all other flags fail.
Removal readback must report zero registrations. This is a measured local API
result, not a documented universal normalization rule. Actual hot-unplug event
delivery is not yet physically verified. Both refused-run logs remain local.

The final15s lifecycle against KCD PID50544 passed with299 focused/disarmed
samples plus one begin and one neutral end:301 complete records,111,960bytes,
terminal elapsed15009ms. Actual stdout confirms two own registrations, foreground
observer removal, zero remaining registrations and `duration` termination;
stderr is empty. This proves OS lifecycle and neutral capture while the actual
KCD window was foreground, not real key/mouse delivery or Minecraft control.
Evidence:
`runtime/evidence/raw-input-20261012-151641-cb88db680dfe4b1d847134dcc55adde3`.
Trace SHA256:
`edefa13040dcbad77db43e9d7ae7623c69d4508a21a2eeb06554465089e9b333`.
Immutable helper SHA256:
`0433db85ed4875b25704d01f7849a890798e721a547a3b8ab01781fcd09353a4`.
Native platform-source SHA256:
`94e5b431b41a2f5dd95b5fe67a22c1e32d31ccef48bfbfef87f591d13b22bead`.

The standalone Java historical-recording checker accepted that exact301-record
file, with299 samples and zero active samples. It uses recorded UTC and a fictional
local elapsed clock; its result is labelled `HISTORICAL_INPUT_RECORDING_VALIDATED`
and does not claim a fresh live session. Current Fabric JAR:140,601bytes, SHA256
`c94b8c51c0097c38400f4da32a7e8644086f436a7b4e3f830497542cbb39d8bd`.
It has not been installed or tested as a packaged mod. The existing Lua sink,
movement follower, installed assets and game executables were not changed.

Next: complete-line file reading and game-thread input application in an owned
Minecraft lab, followed by physical input proof and engine menu/input ownership.
Sustained coupled authority must keep the existing follower guards and account for
KCD's native physics/input remaining active. No additional repetition of the old
Lua callback test is needed. Reproduction and primary API sources:
`docs/research/WINDOWS-INPUT.md` and `scripts/Test-KcdRawInputCapture.ps1`.

## External input applied to real Minecraft — 2026-10-12

The complete-line file reader and isolated game-thread consumer are implemented.
`scripts/Start-ExternalInputLab.ps1 -Fixture` starts a new UUID Adventure world,
waits for stable client/server grounding and reader readiness, then creates a fresh
scripted input producer. The input format tag is not source authentication:
`FixtureInput:true`, expected PID/creation identity1/1 and synthetic ground identify
this run explicitly. No KCD process is needed or moved by this mode.

The daemon reader validates the resolved evidence path before READY, requires a new
file, opens once and provides complete LF records through a copied bounded queue.
Partial EOF is neither an END nor a lease renewal. UTF-8/line/byte/record bounds,
overflow, replacement and truncation fail with neutral controls. All reader IO and
channel cleanup stay off the game thread; close signals the daemon without waiting.
The first focused run found that the installed Windows JDK's public fileKey is null.
The corrected Windows path opens through a private hard-link identity witness,
checks Files.isSameFile and removes its own link on daemon exit. Unsupported storage
fails closed. The final ownership guard never removes a link whose creation failed.

The opt-in lab applies held key bindings and ordinary vanilla look deltas on the
client thread. Sensitivity/invert follow inspected1.21.1 Mouse bytecode, including
Entity's own0.15 look factor. Toggle-sprint, smooth-camera and spyglass modes refuse.
World/player identity, Adventure mode, nonflying abilities, fresh server state,
sampled coverage, menus and post-settle corrections remain guarded. The normal
vanilla movement/collision tick owns walking and jumping after one startup teleport.
The existing ordinary Minecraft/stone modes are mutually exclusive with this lab.

Actual game evidence:
`runtime/evidence/external-input-20261012-191252-7ec0c61766434285b7a08582db61b80b`.
The new save was `MineCome-ExternalInput-d104c973-4af3-4391-836c-eaea8e0cc258`.
Both real client and integrated server walked0.8571695263m, became airborne, landed,
and agreed on final yaw94.5/pitch-1.8000002 versus initial90/0. One relative mouse
delta was consumed once. All six held controls were released after the terminal
record; the world was grounded and resting. Post-settle corrections were zero
(the two startup corrections formed the baseline). Minecraft saved and exited
normally; the owned launcher returned0 and no diagnostic identity link remained.

The fresh fixture contained90 complete records/31,417bytes. Input SHA256:
`f965a3b136ec9cf9c0313efa0038eab7a44eb48863019316daef9e7192354a5d`.
Patch SHA256:
`7dc5ff50109d0a0d0683088ea7e6eba2d3fd6bbc9538579725b76ff08c894fad`.
Lab source SHA256:
`14dc20a586725980daf78530c43a17fc6559bcb4fe735bf8884a56afacfd21c7`.
Reader source during that live run:
`734aa6a355636ddfe2b2b318eeb48c0845e6e42562de81af0d562284d1203a19`.
The subsequent witness-creation ownership guard is covered by the final focused
suite; the movement run was not repeated for that exceptional cleanup-only change.
Final reader source:
`a4d74da5f5ce8df2a85f099204383a45da34535d279674013cf6e5a4d43ecd42`.

Focused checks:148 decoder/session cases,126 ground/trace cases and266 file-reader
checks with zero skips; remapped JAR assembly succeeds. The file checks include
actual Windows hard-link cleanup while a writer remains open with no write/delete
sharing, plus replacement, truncation, UTF-8 fragmentation, bounds and symlinks.
That Windows-only test uses the tested JDK's ExtendedOpenOption; production code
uses ordinary Java file APIs. Final JAR166,148bytes, SHA256:
`85bb16a1ed19a8141e7dbc26927e65c3717b1fd467e69cc29b77ba2ba87d2ed8`.
The game run used Loom development classes; the packaged JAR is assembled, not
separately installed/live verified. No assets, saves, credentials or runtime evidence
are published to Git.

Physical KCD key/mouse delivery, explicit engine gameplay/menu state, configurable
bindings, view alignment and sustained authority remain. KCD native input/physics
stays active, so this consumer lab must remain separate from the player follower.
The non-fixture controller route captures ground and starts the existing scoped
Windows helper after readiness; its combined physical delivery still needs a human
input run. Procedure: `docs/SETUP.md#external-input-applied-to-minecraft`.

## Starting camera and configurable controls — 2026-10-12

The external-input lab now initializes Minecraft from an explicit starting camera
instead of fixed yaw90/pitch0. The new read-only `view_seed.lua` captures player
position plus camera forward/up using already-inspected Lua APIs. It preserves
raw player/id/API identity, copies vectors, checks that the player stayed within
0.1m and refuses invalid, non-unit, nonorthogonal, rolled or near-vertical views.
The player handle requirement matches the userdata observed in earlier actual
movement-capability receipts. The new module itself has not run in KCD; both games
were closed before this turn's owned Minecraft fixture.

`Capture-InputViewSeed.ps1` uses the existing exact tools process/hash/endpoint gate
and immutable unique source loading. It requires one fresh matching engine receipt
and ground-center agreement, then records patch hash, input run, target PID/start,
source provenance and capture time. Java's bounded strict parser verifies the same
identity and geometry association, converts KCD forward to Minecraft yaw/pitch,
and rechecks the60s snapshot age before the sole initial server teleport. Two stable
seconds of matching client/server angles are required before accepting controls.
Later camera motion remains ordinary Minecraft mouse handling. This is a starting
snapshot, not sustained KCD camera synchronization or input/physics ownership.

The native observer and both PowerShell entry points accept explicit six-key
bindings: forward/back/left/right/jump/sprint. Defaults are W,S,A,D,SPACE,LSHIFT;
allowed alternatives are uppercase letters, arrows, SPACE and left/right Shift/Ctrl.
Duplicate or unsupported keys reject before observation. F8 remains fixed for arming.
Configured keys drive both raw-event mapping and held-key suppression; wire records
remain semantic. KCD's own bindings/settings are not changed or automatically read.
The native helper acknowledges its selected bindings, checked by each controller.

Focused results: native Release builds;125 binding and598 state checks pass.
Java hostViewSeedTest passes75 cases and JAR assembly succeeds. The read-only Lua
probe passes23 cases in actual Lua5.2 with simulated engine bindings. PowerShell
binding validation passes16 cases;14 marker cases reject wrong/missing/duplicate
view hashes, source kinds and initial-view proof flags. Existing unrelated suites
were not rerun. The final controller marker guard was added after the live fixture;
it accepts that exact historical READY/PASS pair offline, without claiming a new run.

Actual Minecraft evidence:
`runtime/evidence/external-input-20261012-192835-1e69e789a42445fdbc12e064b93e7e15`.
Save: `MineCome-ExternalInput-98c93664-e00a-482a-a32c-d01a02eb852b`.
Both client/server initialized yaw45/pitch−10, walked1.0727510592m, jumped and landed,
then agreed on final yaw49.5/pitch−11.8 after one mouse application. All controls
were neutral at END, there were zero post-settle corrections and the owned launcher
exited0 after normal save/shutdown. The input, flat terrain and initial view were
explicit fixtures. Ninety records were received. The selected arrow/RCTRL binding
argument was recorded but not exercised by physical keys in this synthetic producer.

View file SHA256:
`1c53aa02ece04382dbd05daacff0fb7207d88d57ea4397317edba3a4d0190b9e`.
HostViewSeed source SHA256:
`153dcd19ee35c85c5be24413b71f86a294f7e6a5237fc5bb08146b4d6f79a847`.
ExternalInputLab source SHA256:
`f2223797d47b50831728340ce41c20fcfa6824e99bd0b32605ab79373d612b0c`.
Lua view source SHA256:
`e056562a837c267f7ace312096887d32376e4770c27eb6c999ebb15638c9c638`.
Native helper86,528bytes, SHA256:
`3ea4a9d81ec43eebc025df68d05320abb2933cafb99ff326dc48b6e76084aeb4`.
Fabric JAR175,548bytes, SHA256:
`1d2532cbcc0f6f2c522f14f2aa422c08364069f58f8173f20dee102f376f3872`.
Loom development classes provided the live Minecraft proof; the assembled JAR is
not separately installed/live verified. Runtime evidence, worlds and assets remain
ignored and local.

Source inspection found partial death/dialogue/save-load/calendar state getters,
but no established generic menu/cutscene getter or matching prior FreezeInput-state
getter. GameRules.IsFrozen is entity freeze, not input freeze. No native KCD input
or physics takeover was added. Physical KCD controls, live starting-camera capture,
ongoing view alignment and sustained world movement authority remain separate work.

## Physical-input readiness and focus-switch recovery — 2026-10-12

The combined lab now waits up to60s for the first sampled F8 arm before starting
its15–40s active interval (default30s). A focus loss/rearm never renews that timer.
The native optional wait and duration must sum to at most120s; the standalone
observer's default remains its original fixed duration. The lab's input105s,
world135s and global180s bounds allow this wait without changing the300ms input
lease,120s protocol session,20s producer-file creation deadline or bounded queues.
Fifteen new deadline cases join the native suite (613checks passed).

Two actual combined attempts captured fresh KCD terrain and camera and reached
matching initial Minecraft client/server views:
`runtime/evidence/external-input-20261012-194153-1748ddd8a2f74ad09d584733b248c7db`
and
`runtime/evidence/external-input-20261012-194550-e0d857bd357a4a1d8e900562bea55c12`.
Neither established physical movement delivery. The first stopped before arming
when a server observation was older than250ms; the native helper observed F8 later.
The second paused controls on that condition, then rejected a queued expired input
sample. Both failures released controls and saved/stopped the owned Minecraft
instance; only the owned input helper was terminated during controller cleanup.
KCD remained open. Failed attempts are retained rather than counted as successes.

The initial-view Lua module is now live verified on the pinned official tools
executable, PID54808, creation FILETIME134363039636611832. Its unchanged source
hash is `e056562a837c267f7ace312096887d32376e4770c27eb6c999ebb15638c9c638`.
The second view receipt is in
`runtime/evidence/input-view-20261012-194552-7414ffa6cc304421a58f85d6f7169890`.
Both sides started yaw−175.33249/pitch7.1751018, matching that captured view.

The owned Minecraft lab now calls public Mouse.unlockCursor while active to prevent
local foreground mouse motion from changing its camera. This method and Mouse.tick's
focus/cursor-lock guard were inspected in the exact cached Yarn1.21.1+build.3 merged
JAR (SHA256 `06a137a0b9597798455412349a45255ee37f351ceaa37d731096880be6c6a727`),
using javap. unlockCursor only changes cursor state and GLFW cursor mode; external
changeLookDirection still applies normally. See the primary method contract:
https://maven.fabricmc.net/docs/yarn-1.21.1+build.3/net/minecraft/client/Mouse.html#unlockCursor().

Fresh server observations remain required before applying controls. Scheduling gaps
pause input with a fresh-neutral barrier, skip proof collection, reset landing
settling and stop after2s without a fresh observation. The live consumer additionally
discards validated expired SAMPLE records, advancing only ordering/count state and
clearing all held/mouse state. They cannot renew a lease or replay motion. A new
fresh released-controls sample is required before normal input resumes. Strict
receive remains unchanged for other consumers; malformed, foreign, replayed, future,
stale BEGIN/END and over-budget records still close the live gate.

The first recovery fixture (`external-input-20261012-195039-8d5c9c276fbd4c6089733151d18b06b1`)
correctly discarded expired input but still missed movement while both renderers
were running. Observations previously depended on client requests; they now publish
an immutable sample directly from Fabric END_SERVER_TICK on the server thread, with
the same owned-world/player/proxy checks. The callback contract was inspected in the
cached fabric-lifecycle-events-v1 sources. Temporary lab settings disable window
vsync, cap rendering at60fps and reduce view/simulation distance to4/5; saved settings
restore at CLIENT_STOPPING without an options.write call. Exact cached Window and
GameOptions bytecode was inspected. Driver/swap blocking was a possible explanation
for earlier stalls, not an established engine diagnosis. An intervening fixture
`external-input-20261012-195445-32d0b91a1ba540d3955380ba1a8ecab4` exited normally before
world creation/readiness; it provides no movement proof.

Final recovery fixture passed in the actual Minecraft client/integrated server with
KCD also open:
`runtime/evidence/external-input-20261012-195840-452f657d7e4a4de6bdf3f17054bebb7b`.
The intentionally expired held-forward/mouse17,11 sample was discarded, then fresh
neutral input restored normal application. Both sides walked1.0727510592m, jumped,
landed and changed yaw45→49.5/pitch−10→−11.8. Only the one intended fresh mouse
application reached the player;91records were received, with zero post-settle
corrections or server-observation pauses. All controls were neutral at END. The
launcher exited0 and restoration was acknowledged (vsync true,120fps, distances12/12);
the local options file retained those original values. This is scripted-input proof,
not physical input proof. Focused Java decoder/session checks now pass194cases;
native state/deadline checks pass613 and Release/JAR builds succeed.

Final lab source SHA256:
`9da55e139a2e6c4f1d45b57335700c88f0e1792d05bbc24ad7b1acfd476afdd1`.
Session gate source SHA256:
`2994785325b0c8e1459b30d9b2bdb105050436d9c0bde201cb592c86d1053638`.
Native helper88,064bytes, SHA256:
`a11101b55755e82ac919ae70782bae12d62e8165e087dade38950b0ef72113c3`.
Fabric JAR177,788bytes, SHA256:
`65fecb6dabf9b3e5de93695f68f955e219c4d0979a895858441eda54f1dd0742`.
Actual game runs use Loom development classes; the packaged JAR remains assembled,
not separately installed/live verified. Assets, saves and runtime evidence stay local.

The final physical two-game check passed:
`runtime/evidence/external-input-20261012-195929-2fe9fb3d71534af7af29206cbd9d6d4e`.
The user confirmed the F8/W/Space/mouse actions. Fresh exact-process checks targeted
the restarted tools PID3004/creation FILETIME134363050534931108, not the earlier
PID54808. Captured KCD ground and camera seeded the new Minecraft world. Both client
and server walked0.4261759414m, jumped and landed, and changed yaw−170.09227→−143.39227
and pitch0→−49.800007. There were zero post-settle corrections and zero server
observation pauses. Fifteen expired samples were discarded without aborting or
replaying controls; this is functional forwarding proof, not a low-latency guarantee.

The immutable native helper produced1173records over58,607ms. Its first arm arrived
at28,600ms, followed by the complete30s active interval. There were121armed samples,
including6forward,5jump and38nonzero mouse samples; the real consumer reported
25mouse applications. All controls were neutral at END. Native registration removal
and foreground-observer unhook both passed, Minecraft restored settings and exited
normally, and the controller returned0. KCD was neither repositioned nor stopped.

The source-independent Java marker remains conservatively
`physicalInputVerified=false`; `physical-analysis.json` separately records the
human-confirmed actions plus owned native executable, process/run identity and real
client/server receipts that establish physical forwarding for this session. No source
tag alone is treated as physical authentication. Input SHA256:
`c1f31be2e136ba3eb4d42cf51c221966c10f0e236bd4726830db185574dcd350`.
View SHA256:
`e400a8660cf6892917e63633a1f85ab4fd63aa80f6f90d338d9789f088a5e4fb`.
Patch SHA256:
`110c039bc4aba0b89527be87cd9007daae00470df058bbb7627747dec54c94db`.
Sustained camera/input ownership, generic engine menu state, streaming collision and
combining the input consumer with the KCD follower remain unfinished. No unverified
native hook, KCD input suppression or physics takeover was introduced.

## External-input pose export and live control capabilities — 2026-10-12

The external-input lab now exports immutable client/server position, velocity,
grounding and yaw/pitch at up to10Hz. A bounded daemon writes a new NDJSON file;
Minecraft's game threads perform no output file operations. Samples require an
advancing server sequence and observed age at most250ms. The stream reserves its
terminal slot within512records/1MiB. A final fresh server sample and completed
flush/close are required before the lab reports success, within its existing4s
terminal deadline. Review caught and fixed a failure/completion read race.

Every record binds input run/process, patch/view hashes and the isolated world,
and explicitly remains audit-only/follower-ineligible. Coordinates are projected
in patch space, with the initial Minecraft baseline recorded separately. The input
dispatch watermark is not a server acknowledgement. This adds the position/view
output needed by a future coupled controller without changing the working follower.

The automatic actual-Minecraft run passed in
`runtime/evidence/external-input-20261012-202526-c1b240aa3bb340a687c2315fa97bd862`.
Client and integrated server both walked0.8571695116m, jumped, landed and changed
yaw45→49.5/pitch−10→−11.8. The deliberately expired input was discarded; one fresh
mouse application, zero post-settle corrections and terminal neutral input were
confirmed. Minecraft restored its prior settings and exited normally; KCD PID3004
remained running. This run uses synthetic input and ground, not new physical-input
proof. The earlier human-confirmed physical result remains valid for that version.

The new export contains59records/57server samples,76,136bytes, with a passed end
and matching final server sequence. Its source identity, framing, finite values,
coordinate/view projection and terminal fields also pass the final offline validator.
Recording SHA256: `23595374ed119fe6c66cdb1681d5491f00481fd0be9dbe610193c84876833209`.
Focused checks pass:1092 Java writer assertions,16 PowerShell validator cases and
21 Lua control-probe cases. The Fabric JAR assembles to192,880bytes, SHA256
`d92f87b76b4786ec68b0dd3e93bb2bc1efe1ad06d93751b2ae70e4707dff243c`.
The live run used Loom development classes; this packaged JAR was not separately
installed. `implementation-verification.json` records the final source/build hashes.

A separate read-only live probe passed against the pinned official tools executable:
`runtime/evidence/control-capabilities-20261012-201510-c8e580acb2e642e4b2caa6cb79bcf04d`.
It confirmed `ActionMapManager.EnableActionFilter` is absent, although its state
reader exists. `g_gameRules.game.FreezeInput` and `player.EnablePhysics` exist;
global `GameRules` and bound `IsFrozen` are absent. Nine partial state getters
returned actual booleans with stable actor/function identity. No mutation was
requested. Prior input/physics state and reliable restoration remain unproved, so
the physical-input consumer and KCD follower are still separate. See
[KCD input research](research/KCD-INPUT.md#live-control-capability-inspection--2026-10-12).

## Vanilla HUD/inventory renderer capture — 2026-10-12

The UI path now follows the inspected SkyCraft/EldenCraft renderer architecture:
normal vanilla rendering supplies captured UI pixels; an original ReShade D3D12
add-on supplies host composition. No separate desktop window or redrawn inventory
is used. The source pins and exact capture/render contracts are in
[HUD compositor research](research/HUD-COMPOSITOR.md).

The first automatic capture exposed a startup ordering issue: suppressing world
rendering before the terrain screen completed caused its 30-second fallback. The
fix lets normal terrain loading finish before the owned capture mode starts.
The corrected actual-Minecraft run passed, with normal process shutdown, in
`runtime/evidence/hud-export-20261012-204553-727d31c1b69241b6b8226bd0bb120df6`.
Its fresh save was `MineCome-Hud-987997db-0e12-44ae-a595-2126bb1a25c4` and run token
`efc51913f05740b7aacc9df2dabedfec`. All three 854×480 frames were rendered through
Minecraft 1.21.1's normal GUI path and copied using asynchronous OpenGL readback.

Actual client and integrated-server inventories agreed on nine item IDs/counts.
Frame 1 selected slot 0; frame 2 selected slot 1; frame 3 opened the actual
`CreativeInventoryScreen`. PNGs were visually inspected: crisp vanilla item icons,
counts, selection, chat/advancement toasts and Creative inventory were present.
Hotbar frames retained over 275,000 fully transparent pixels each; inventory retained
its normal translucent full-screen dimming. This is Creative UI proof, not a
Survival health/hunger or crafting-interaction proof.

Raw RGBA SHA256 values:

- Frame 1: `ab78df38db3b6901788f878e147ba0ed7ed509bf0aaa57702b368afc832dd2b9`.
- Frame 2: `ff3c4138f77a9ab985f10b94ed2aea544b3ae406535dd0e997f65ae6b1b85d35`.
- Frame 3: `302485c1c9fefeeb92db394516740f764d9e4ad5b7da902f65ef60e2fed54234`.

The final guest source assembles and passes 36 focused pixel/output checks. The
live run used Loom development classes; the assembled mod was not separately
installed. Existing movement/input/stone components were not changed.

KCD composition was unverified at this capture stage; the later live preview below
records the user's first visible HUD confirmation. Three captured snapshots cycle
only for the initial renderer proof. Continuous transport, physical inventory
controls, menu arbitration and sustained gameplay are subsequent implementation.

### Native compositor build and startup investigation

The original D3D12 ReShade add-on and FX now build. Final focused validation passes
117 native contract/lifecycle checks and all four DXBC shader entries at two
resolutions. The final add-on SHA256 is
`a9bb60999fb526df64b3c61975431aed7c0b85728dc21a30db91b41bfccea484`.
Final source review fixed reset cleanup using effect handles after ReShade had
destroyed them, and made the unarmed render path return before shader access.
The tests exercise invalidated handles, reset/reinitialization, repeated cleanup
and owned-resource release. This is offline validation, not a live crash fix.

The official ReShade 6.8.0 add-on runtime was hash-checked and extracted without
running its installer. The six-file private bundle was installed with KCD closed;
no original game executable or base asset was overwritten. Installation and the
rollback helper support Windows PowerShell 5.1. No preview arm file was created.
The first user-started process (PID 48224) registered the unarmed add-on, created a
2560×1440 SDR D3D12 runtime and compiled the actual HUD effect before crashing
during loading. There was no owned texture upload or submitted Minecraft frame.
Logs and the rollback record are preserved in
`runtime/evidence/hud-startup-crash-20261012-205804`.

After normal process exit, only the owned, pinned DXGI proxy was renamed to
`dxgi.dll.minecome-disabled`; the add-on, configuration and logs were retained.
The user then reported another loading crash with the hook disabled. Fresh game
logs in `runtime/evidence/loading-crash-hook-disabled-20261012-210223` end at the
same MFX collisions-loading line, and ReShade's log did not update. No corresponding
Application crash event, exception stack or process exit code was available.
The cause remains unproven. At this stage the fixed source bundle was staged in
`runtime/hud-compositor-resetfix`; the later deployment and preview are recorded below.

The new manual `Start-Kcd2ToolsDiagnostic.ps1` records the missing process exit code,
sampled modules and memory during a bounded 120-second launch. Windows PowerShell
5.1 parsing, read-only exact-executable/hook preflight and the public Windows memory
query pass. No game was started by those checks. A fresh user-run diagnostic is
now preserved in
`runtime/evidence/tools-startup-diagnostic-20261012-201214-1b3de6fc259a4282a316450302d68141`.
The user confirmed the same loading failure. PID 49532 exited after 28.462 seconds
with code 250 (`0x000000FA`). All six complete module snapshots omitted ReShade and
the MineCome add-on; CryRenderD3D12 was observed. Across 28 samples, peak game private
memory was 3,823,595,520 bytes and minimum available system commit was 5,373,673,472
bytes. There were no memory/module sampling errors. These results do not identify
the cause or establish continuous module absence between samples. The existing
launcher and working movement/stone code are unchanged.

The diagnostic now offers explicit `-WithoutMods` isolation through Warhorse's
documented empty mod-order list, with ownership-checked restoration after process
exit. It preserves existing mod orders and both installed mod packages. Windows
PowerShell 5.1 preflight, cached-helper compatibility and empty-file Win32 identity
checks pass. Default launching arguments remain unchanged; live mod exclusion is
not inferred from file creation and must be checked in the resulting game log.

The actual `-WithoutMods` run in
`runtime/evidence/tools-startup-diagnostic-20261012-202201-861e685726ac49efb65ca5bed6faa380`
also failed. Its fresh log explicitly reports `0 mods enabled`, with neither mod's
startup script loaded. PID 52160 exited with the same code 250 after 28.462 seconds;
minimum sampled available system commit was 5,098,078,208 bytes. The renderer hook
remained disabled. This rules out a requirement for either mod to reproduce this
failure, without identifying its cause. The helper conservatively retained its empty
list because the exited process was still enumerated while its handle remained open.
After all processes closed, the exact unchanged owned file was verified and removed;
`post-exit-mod-cleanup.json` records restoration of the previous mod-loading setup.
Cleanup now checks process exit state and disposes temporary process wrappers;
six focused cases cover live, exited, absent and inaccessible process states.

### Successful explicit PowerShell 7 launch

The user repeated the same zero-mod diagnostic through the installed bundled
PowerShell 7.6.5 executable and reported `world ready`. Evidence is preserved in
`runtime/evidence/tools-startup-diagnostic-20261012-204806-0878b89fc0bb475d9cfb2694a95e7e55`.
PID 48368 remained alive through the complete 120-second monitor. The official
Console API returned HTTP 200; the copied game log confirms `0 mods enabled`.
The renderer hook remained disabled and no debugger was attached. A separate
`user-confirmed-world-ready.json` records user confirmation, the running process
identity, the observed PowerShell 7 parent and module snapshot. The temporary
owned empty mod-order list remains pending cleanup after normal game closure.

The successful run produced 118 memory samples without errors. Peak private memory
was 11,389,657,088 bytes; minimum available system commit was 313,569,280 bytes.
It began with less available commit than either earlier failed diagnostic. Its
commit limit increased by 3,256,639,488 bytes at approximately 69 and 73 seconds,
after the earlier failures' 28-second point. This does not prove shell-version
causation or identify the original exit-250 cause. The working PowerShell 7 launch
path is retained; no memory settings or unrelated applications were changed.

A proposed CDB observer was tested only against an original local fixture. Exit
capture and second-chance AV capture passed, but running-timeout cleanup changed
the fixture's later exit code to `0x80000004`. It was never used on KCD. Its
unvalidated source and evidence were preserved under
`runtime/evidence/startup-debug-deferred-20261012` and removed from the user-facing
scripts. No debugger is installed or running as part of the working game session.

Both user launch helpers now forward Windows PowerShell 5.1 invocations to an
existing PowerShell 7 runtime, preferring the installed bundled executable. They
preserve the current console and bound arguments, including explicit false
switches, without installing anything or closing the caller. Future diagnostic
launch receipts record the actual shell path and version. Six non-game forwarding
cases and parsing under both shells pass; an actual PS5 preflight correctly
refuses while the existing PID 48368 remains open. Evidence is in
`runtime/evidence/powershell7-bootstrap-final-1296d58fce3b42dc9eee5b6ddf92fb18`.

`Update-HudCompositor.ps1` now prepares an ownership-checked update from the disabled
original installation to the staged reset fix. Read-only preflight verifies all
six old and new files; only the 299,008-byte add-on changes. The updater backs up
owned bytes, uses atomic replacement, checks closed-game/executable identity on
forward and rollback mutations, and re-enables the owned proxy last. Eight focused
filesystem cases pass under Windows PowerShell 5.1; independent source review
confirmed the rollback guards. Evidence is in
`runtime/evidence/hud-update-fixture-709a44bba6ec46d29d7d9c05e9382316`.

### First visible KCD HUD preview

With all KCD processes closed, the updater replaced the owned add-on with the
reset-fixed build and re-enabled the pinned DXGI proxy. Other bundle files were
unchanged. Backups and deployment receipts are in
`runtime/evidence/hud-update-20261012-210428-0718f9a4d7d749e383037d73b5e20701`.
The user then launched PID 55096 and confirmed `world ready`. Its loaded module
paths and hashes match the repaired installation, and the fresh ReShade log
records successful compilation of the actual HUD effect.

The existing genuine three-frame capture was armed for 40 seconds with run
`a5b34e65665d45f1b180fbdd0c1fc852`. Native receipts record accepted arming, created
resources, submissions of snapshots 1, 2 and 3, and lease expiry. The process
remained alive. The user confirmed that the Minecraft HUD appears when tabbing
into KCD2 and works, while reporting that it looks too small. This is user visual
confirmation of the HUD, not an agent screenshot inspection or separate visual
confirmation of every captured state. The native submission events cover all
three states. Evidence and the exact user report are preserved in
`runtime/evidence/hud-preview-arm-20261012-210833-a5b34e65665d45f1b180fbdd0c1fc852`.

The sizing issue is reproducible in `fit_rect`: 854×480 into 2560×1440 has a
limiting scale of about 2.998, which integer rounding reduces to 2. The resulting
1708×960 canvas begins at (426,240), explaining the inset appearance. The correction
removes that rounding, retaining aspect ratio and point sampling while using the
available backbuffer area. At this resolution the fit becomes 2560×1438.876 pixels,
leaving only the subpixel top/bottom margins required by the small aspect mismatch.
It builds in `build/hud-aspect-fit-20261012` and passes 131 focused contract checks,
including the actual resolution, noninteger scaling, aspect mismatch and bounds.
The new add-on SHA256 is
`819499b52971d5027745be24e136b4a428975d108870ee0f70c1edfdf60b69cb`.
The separate static bundle was staged in `runtime/hud-compositor-aspect-fit`;
verification is in `build/hud-aspect-fit-20261012/verification.json`. At that stage
the installed add-on and its original artifact remained unchanged. The later
continuous build below includes the same correction; live corrected sizing is
still unverified. The updater accepts this
exact build hash alongside the prior reset-fix hash, retaining its original defaults
and all ownership/rollback checks. Full script parsing and 17 focused hash-admission
checks pass in each of PowerShell 5.1 and 7.6.5; these execute only the extracted
allowlist/guard, not the updater. Evidence is in
`runtime/evidence/hud-update-admission-fcfd50ce37a54c5bb8cb70b71142d86a`.
The proposed static-only deployment was superseded by the continuous build below;
the separate aspect-fit bundle was not installed.

This run kept the owned empty mod list from the successful baseline so only the
renderer changed. No continuous UI stream, slot clicks, crafting or host input
suppression was exercised by this static preview. The subsequent deployment below
archived its expired arm after ownership verification.

## Continuous vanilla UI stream — 2026-10-12

The completed snapshot lab remains intact. A separate Java21/JNA mode captures
the normal vanilla GUI through the existing three PBOs, discards older completed
capture IDs and publishes the latest frame from a worker. The original channel
in `protocol/HUD_STREAM.md` uses a fresh named mapping and mutex, exact producer
and target PID/FILETIME identities, immutable expiry and bounded waits. Invalid,
closed or exited peers terminate reception; stale frames cannot refresh the
resident image. No engine offsets or game-thread mapping/file IO were introduced.

The real run in
`runtime/evidence/hud-stream-20261012-212421-479e9128381f425f8c6c3f9ae73bdc4d`
created `MineCome-HudStream-404335e7-563f-46b1-bf16-1d80005edfc9` and sent 344
nontransparent frames to the standalone native receiver. Both sides observed
hotbar selection 0, selection 1, the actual Creative inventory screen, and selection
2 after closing that screen. Fresh client/server inventories agreed before each
capture. The preserved PNG samples were visually inspected as actual vanilla UI.
The intentional publication pause made the receiver's freshness gate inactive;
fresh reception resumed afterward. The receiver observed the closed marker, and
Minecraft saved and exited normally. All mapping/mutex handles were released.
The target was the standalone controller process: no KCD compositor was armed,
and the receipt explicitly keeps `kcd_compositing_verified=false`.

Validation passes 168 Java stream checks, the existing 36 snapshot checks and
146 native checks. The separately frozen native build and review receipt is
`runtime/evidence/hud-stream-native-frozen-3bc7270598a34b42bc8738cb919966e2/verification.json`.
Its add-on SHA256 is
`d7ebc92b59f7971998f1eafb5afe433b5bc44b84a272bcfc9840c49e1d1e6fd8`.
The actual transport run records its own receiver hash; it is distinct from the
subsequently rebuilt frozen artifact. Compilation and standalone evidence do not
establish live D3D12 composition.

The stream add-on uses the aspect-fit correction, a persistent texture and three
fenced upload buffers. It checks the age of the frame actually uploaded, even
while newer frames arrive. Busy upload slots drop updates. ReShade's public APIs
can internally flush or wait; no absolute nonblocking renderer claim is made.
Expiry hides the layer, with GPU resources retained until safe reset/unload.
Independent review resolved a contended-callback lifetime race and confirmed
effect-handle invalidation, upload ordering and worker exception containment.

With every KCD process closed, the owned expired static arm was archived and the
updater replaced only the former add-on. The previous bytes and receipts were
backed up; the pinned owned proxy was enabled last. Preflight passed in PowerShell
5.1 and 7.6.5. The installed bundle is `runtime/hud-compositor-stream`, and
`runtime/evidence/hud-update-20261012-213418-25efcf776e664040bd9047eb4974aa82/update.json`
records `updated_unarmed`, no game launch and no preview arming. The unchanged
owned empty mod-order list remains for the controlled renderer comparison; its
ownership-checked restoration is still owed after that comparison and normal
closure.

The subsequent live check used a fresh user-started tools world and
`Start-HudStreamLab.ps1 -Composite` with the explicit installed stream bundle in
PowerShell 7.3 or later; its results follow below.
Physical slot selection, inventory clicks, crafting, held hands, survival HUD
coverage and KCD menu/input arbitration remain unfinished.

### First live continuous display

The user started tools PID 54196 and confirmed world readiness. Run
`3cd7ea7bb557436cba1f428b94f7b72d` then created a fresh Minecraft world and published
240 nontransparent frames. The native receiver observed all four UI states,
stale-frame hiding, fresh resumption and the closed marker. KCD's loaded stream
add-on accepted the same run, uploaded 200 fresh frames and submitted 1,882 draws,
with zero busy-slot drops or renderer failure events. Minecraft saved and exited
normally; KCD remained alive. These are renderer submission receipts, separately
from the user's visual evidence.

The user confirms seeing the HUD but reports it is now "a bit large" and that
KCD's own HUD remains. They did not separately confirm every slot transition or
the inventory opening/closing. The complete report, native log, process/artifact
identities and controller results are preserved under
`runtime/evidence/hud-stream-20261012-214338-3cd7ea7bb557436cba1f428b94f7b72d`.
The full-canvas fit and vanilla GUI scale are separate concerns: this capture is
854x480 at Minecraft GUI scale 2, enlarged to the host canvas. The GUI needs a
smaller presentation while preserving correct anchors. No KCD health publication
or native HUD suppression exists yet; this remains a Creative UI lab. The stream
is closed and its owned arm awaits cleanup after normal KCD closure.

## Vanilla inventory input and smaller layout — 2026-10-12

The separate input mode uses a 1280x720 capture at vanilla GUI scale 2, preserving
full-canvas aspect fit and pixel sampling. On a 2560x1440 host this changes effective
GUI scale from approximately 6 to 4. The isolated Minecraft window/options are
restored on shutdown. Live sizing still needs the user's observation.

The new reverse channel is documented in `protocol/HUD_INPUT.md`. Exact paired
process identities, a 64-record ordered ring, client-tick acknowledgements and
250 ms freshness bound input. Game calls remain on the Minecraft client thread.
The separate native `hud_input_addon.cpp` and `MineComeHudInput.ini` leave the
previous stream source/artifact intact. F8 enables one keyboard session of at most
30 seconds after a fresh composed image, ready guest and neutral controls. Only
1-9, E and Escape are forwarded. Focus loss, ReShade overlay, stale input, closure
or runtime reset ends ownership; the next-frame blocking request then stops.
This is not verified KCD input exclusivity or automatic host-menu arbitration.
Live mouse forwarding is disabled because the inspected ReShade DirectInput8
polling path preserves mouse axes. The test requires host menus/console closed.

The real fixture in
`runtime/evidence/hud-input-20261012-220732-28aaccdc10d74b0cb5a10ddb08eca7e3`
passed all 31 acknowledged events, selected all nine hotbar slots and opened/closed
the actual Creative inventory. Three ordinary vanilla slot clicks swapped stone64
and dirt32; final client and integrated-server inventories agree. It published
32 real UI frames and the native fixture received 30. Controls, image mapping and
input mapping were released, including a published terminal client ACK. Minecraft
saved and exited normally. The genuine 1280x720 PNG samples were visually inspected.
No KCD compositor or physical host input was exercised by this fixture.

The first run exposed image starvation when the snapshot proof gate waited for
every rapidly changing selected slot to agree with the server. Interactive mode
now renders normal client predictions while truthfully marking pending server
confirmation; authoritative final proofs still require server agreement. The
successful retry exercised 13 pending and 18 confirmed captures, retaining the
250 ms input freshness limit. The failed run remains in evidence under
`hud-input-20261012-220451-ae51df56f91f414089c83f9142ac6cf9`.

Validation passes 325 Java input checks, 174 stream/layout checks, the existing
36 snapshot checks and 216 native input checks. Independent review covered the
transport, UI calls, callback lifetime, controller and arm archival. Final native
build evidence is
`runtime/evidence/hud-input-native-frozen-4c924c5ffdbe4d5ca3f3e917d449ff51/verification.json`.
The input add-on SHA256 is
`d7de884b798c6480efc24981ce409821192a7fcd56f6c2361ff32ec2755eefca`.
Final Fabric JAR SHA256 is
`e9e89cac0e81d052538bd195a25d588769442c67ff7f912ab2c363b27c08863e`.

KCD subsequently closed normally with `WM_CLOSE`, exit code 0. The unchanged
diagnostic-owned empty mod-order file was removed only after matching its original
file identity, timestamps, size and hash. Ordinary mod discovery is restored;
both mod packages are unchanged. The cleanup receipt and normal-close log are in
`runtime/evidence/tools-startup-diagnostic-20261012-204806-0878b89fc0bb475d9cfb2694a95e7e55`.
The owned expired stream arm was archived beside its original arming receipt.
Before deployment, all 1,008 current save/profile files were backed up and hash
verified under `runtime/backups/20261012-230838`.

At this deployment, `runtime/hud-compositor-input` was installed unarmed. Both
PowerShell 5.1 and 7 preflight passed; only the owned add-on changed, its previous
bytes were backed up and the pinned proxy was enabled last. Deployment receipt:
`runtime/evidence/hud-update-20261012-220935-ae5ecddf2d944d7292c41c5fc7981447/update.json`.
No game launch was performed by that deployment. The subsequent user-started
live attempts are recorded below. KCD HUD suppression, health mapping, mouse
inventory controls, crafting and general gameplay ownership remain unfinished.

### First live keyboard attempt

The user started a fresh tools world and confirmed readiness. Run
`39d46065f12f450e8fe60dcbc57e618b` accepted the image arm, published 41 Minecraft
frames and uploaded 24 in KCD with 179 submitted draws. It ended before the F8
activation: no keyboard ownership and no input events were recorded. The native
receiver rejected a waiting-state acknowledgement as `ack_stale`. That build
combined old, future and regressed timestamps under this reason and recorded no
exact timing details, so the precise timestamp failure is not proven. Source
review found that both peers treated old readiness as terminal before ownership.

Minecraft saved and exited normally. KCD PID 45948 remained alive, and the user
confirmed the failed attempt. The guest released its handles but did not publish
its terminal client ACK within the original 250 ms cleanup rendezvous; the
controller correctly rejected this as a successful input run. Evidence, the copied
native log and host identity observation are preserved under
`runtime/evidence/hud-input-20261012-221347-39d46065f12f450e8fe60dcbc57e618b`.
Live keyboard behavior and satisfactory GUI sizing remain unverified. Its expired
owned input arm remains in place until normal KCD closure and verified cleanup.

### Waiting-state repair and delayed real-client regression

Waiting readiness now becomes temporarily ineligible when the real client ACK,
image or host heartbeat is old. It can recover only on fresh client observations;
F8 cannot acquire ownership during the gap. Armed input still expires at 250 ms,
and malformed, zero, future or regressed timestamps, changed identities and
immutable expiry remain terminal. Timestamp checks now use receipt time after
mutex work, and both peers recheck the lease there. This avoids interpreting a
newer real timestamp against a pre-wait clock sample. Worker diagnostics now
distinguish rejection reasons and record actual ACK ages/timestamps.

Closure releases controls immediately and gives the guest worker a separate
bounded one-second rendezvous for the client-generated closed ACK, including
mutex retries. The native add-on withdraws ownership before a final 1.5-second
ACK grace when the image stream ends. No timestamp is manufactured, no deadline
is renewed, and no closed session can resume input.

The actual regression run
`runtime/evidence/hud-input-20261012-222339-c67562e8e7734eaf958b9b9e6ef58b08`
deliberately withheld ready ACKs for 498 ms and the final client ACK for 550 ms.
The native peer observed a maximum prearm ACK age of 553 ms, 51 stale observations
and one recovery, then all 31 UI events, nine selections and real inventory
open/close passed. Stone/dirt swapping again agreed on client and server. Native
closed-ACK wait was 609 ms. The run published 65 UI frames, received 52 and saved
and exited normally with every cleanup flag true. KCD remained open but was not
the fixture target; this does not establish live physical input or live sizing.

The updated pure Java suite passes 353 checks and native suite 243; final Java and
native compilation/remapping passed, with independent review of waiting recovery,
active expiry, callback lifetime, fixture routing and cleanup. Frozen native
evidence is
`runtime/evidence/hud-input-waitfix-native-frozen-b8d6ba96e5cd437facf9bbdad9e21b15/verification.json`.
Add-on SHA256:
`56fb1cca6806a1cca41c9e1875da56ec1895e9781d0251bf6153d880cbd0bb80`.
Fabric JAR SHA256:
`1829334c03f050ef73aec6ddbdddeba911d4cc3dcd8638ac62f5c35fb6ef098b`.

After the user closed KCD, the owned expired input arm was archived and all 1,008
save/profile files were backed up again under `runtime/backups/20261012-232513`.
PowerShell 5.1 and 7 preflight passed. The updater installed only the repaired
owned add-on, preserving the previous bytes and enabling the pinned proxy last.
Current bundle and input-mode default: `runtime/hud-compositor-input-waitfix`.
Deployment receipt:
`runtime/evidence/hud-update-20261012-222531-279ecff953e3418591c3fa0276601090/update.json`.
It was installed unarmed before the second user-started live attempt below. The original input
and continuous stream artifacts remain available as separately verified builds.

### Second live keyboard attempt

Run `5854a3c5336448158a97e26b8bf42b57` used the repaired add-on in user-started
KCD PID 54424. Waiting recovered seven times, with a maximum prearm ACK age of
1,654 ms. F8 then activated both native and guest ownership. About 1.7 seconds
later the render gate closed ownership before any UI key events were sent.
The broad `ownership_closed` reason cannot identify its exact eligibility cause.
Closure was 256 ms after the last real ready ACK, which is consistent with the
250 ms freshness gate, but this alone does not establish the cause of the gap.

Minecraft published 220 frames; KCD uploaded 195 and submitted 1,746 draws. The
user confirmed seeing the HUD initially, then thought Minecraft had crashed.
Its logs instead show the controller's normal cancellation path, save and exit.
The closed client ACK and all handle releases succeeded. No inventory opening,
slot selection or host keyboard exclusivity was verified, and GUI size was not
accepted. KCD remained alive. Evidence and the copied native log are under
`runtime/evidence/hud-input-20261012-222727-5854a3c5336448158a97e26b8bf42b57`.

The recorded 1,031 ms callback gap and 1,135 ms image age are whole-run maxima,
not necessarily armed-phase measurements. The callback also skips overlays, so
it is not a direct measurement of every Minecraft tick. The inspected 1.21.1
render loop has no automatic background frame limiter in this path. VSync was
enabled and buffer swaps share the tick thread. At this stage a blocked
presentation was a hypothesis; the following diagnostic measured actual tick and
render stages to locate the stall without another physical F8 attempt.

### Background presentation diagnosis

The standalone real-client comparison
`runtime/evidence/hud-input-20261012-223940-b34b431d725246beb50153cec21f39d2`
completed two 12-second unfocused phases while the user kept KCD in front.
Minecraft tick observations and focus callbacks establish its unfocused state;
KCD foreground is user-reported, not independently sampled. One interrupted phase
was restarted before measurement. With original VSync/120 FPS settings the maximum
tick gap was 1,090 ms and desktop buffer swap took 1,047 ms. With VSync disabled
and a 60 FPS cap, those maxima were 701 ms and 679 ms. Every captured slow stack
was inside `GLFW.glfwSwapBuffers`; event-poll freeze was false and PBO operations
were short. This locates the stall in desktop presentation, but does not identify
the driver's underlying reason or establish that VSync alone causes it.

The following UI sequence failed the unchanged 250 ms ACK gate after six sent
events and five applied events; the armed tick gap reached 343 ms. It did not
verify the inventory. Minecraft saved and exited normally, published 590 frames,
released its mappings/handles and published its closed ACK. The native fixture
reported `ack_aged` and did not receive that final ACK before its failure exit.
Original VSync/120 FPS values were restored in both options and the actual Window;
the options file also retained those values. The controller correctly reports
failure, while the completed comparison remains useful diagnostic evidence.

The comparison adds bounded stage/tick/PBO timing and up to eight slow-thread
samples, captured outside the render thread. Pure timing tests pass 38 checks,
Java input tests 353, and the native diagnostic/receipt suite 259. A separately
compiled native add-on now records the first ownership-close cause and fixed
eligibility snapshot, without changing its gate. That add-on is not installed;
the KCD session at that time retained the previous waitfix build. Native build evidence:
`runtime/evidence/hud-input-timing-native-frozen-9018b84a73a2471a83a184e75d1fea0f`.

The first targeted follow-up kept the actual vanilla HUD framebuffer/PBO route
and skipped the separate desktop buffer swap in an explicit, bounded input mode.
No timeout relaxation or fabricated tick/ACK is involved. Its live and standalone
verification are tracked separately below when completed.

The first offscreen trial
`runtime/evidence/hud-input-20261012-224748-38ac40544c84474fbaa506e53c3b95b7`
completed 12,004 ms unfocused with 240 tick observations and no focus reset.
The maximum tick gap fell to 54 ms and the preserved swap wrapper took at most
0.831 ms; no slow stack samples occurred. VSync remained enabled and the original
120 FPS setting was retained. The trial skipped 1,411 desktop swaps and continued
publishing actual frames, demonstrating that offscreen presentation removes the
previous desktop stall in this measured interval.

The input sequence still failed: two events were applied, then the guest detected
`Own image publication stale`. Native sent three events and observed guest
closure. There were 605 published frames, 17 mailbox replacements, zero mutex
misses and zero stale-frame drops. The largest armed tick gap was only 50 ms.
Thus this attempt does not verify background inventory input. Image handles were
released and Minecraft saved/exited normally, but the failure path did not retain
the complete input cleanup proof. At that point publication and evidence work
shared one worker; the following repair separated them while preserving the
freshness limit.

The evidence-I/O separation passed 15 blocked-writer checks and the existing 174
stream checks. Control JSON now uses a separate bounded worker and PNG encoding
runs only after image-channel closure. The follow-up real run
`runtime/evidence/hud-input-20261012-225636-2ab9113cd7f44aa69659f08ab881e7ff`
still failed image freshness, after 15 applied events and eight observed slots.
Its new failure snapshot identifies the cause: all three PBO slots were pending,
the oldest was 251 ms old, and fence completion age reached 575 ms during the run.
The publication worker was waiting for a frame, with 280 ms since publication.
Pixel conversion took at most 6.72 ms, mapping writes 0.53 ms, and the completed
receipt write 1.51 ms. There were no stale-server capture skips; the server
observation was 33 ms old. Armed client tick gaps stayed at most 51 ms.

This confirms GPU readback backlog rather than evidence I/O as the remaining
cause in that run. The separation remains useful hardening. All 404 published
frames and truthful failure details were preserved; the real closed ACK,
input/image handle cleanup and evidence-worker shutdown succeeded. Minecraft
saved and exited normally. This motivated the following reduction in redundant
GPU work, with no change to the freshness limit.

### 2026-10-13: capped offscreen GPU workload trial

The scoped offscreen mode now caps the owned guest at 30 FPS and skips the unused
desktop framebuffer draw as well as the desktop swap. The inspected draw's GL
state epilogue is preserved; actual vanilla HUD rendering and PBO copies remain
active. Original option and Window settings are recorded separately and restored
on cleanup. Other modes retain their ordinary presentation behavior.

Actual run
`runtime/evidence/hud-input-20261012-230605-08c656378fc04555983218243fc6c9dc`
completed 12,063 ms unfocused at the verified 30 FPS setting, with 241 client tick
observations and no focus reset. Across the session, 517 desktop draws and swaps
were skipped and 517 GL flushes were issued. The run published 200 real hotbar
frames, of which the native fixture received 199. It applied 16 input events
unfocused; native sent 17 and observed eight selected slots. It did not open the
inventory or verify the ninth selection or stack swap.

The guest again closed with `Own image publication stale`. At the failure,
all three PBOs were pending, the oldest was 267 ms old, and the publisher was
waiting for a frame 294 ms after its last publication. Maximum fence completion
age reached 967 ms. There were no stale-server capture skips, and the server
observation was 18 ms old. Armed client tick gaps stayed at most 67 ms, with no
slow render-thread samples. Pixel conversion, mapping writes and receipt I/O
peaked at 5.98 ms, 0.35 ms and 1.97 ms respectively. The cap and blit omission
therefore did not resolve GPU readback completion delays in this run.

The guest released controls, published its real closed ACK, closed input/image
handles and stopped its evidence worker. The native fixture reported failure
and did not record the final ACK in its failure path. VSync remained enabled;
the original 120 FPS option and actual Window cap were restored without an
explicit options-file write. Minecraft saved all dimensions and exited with
code 0. The controller correctly reports failure. KCD was neither launched nor
stopped by this standalone check, and no compositor was armed. Physical KCD
input, live GUI sizing, host input exclusivity and host HUD/health integration
remain unfinished; further work is focused on the measured pending GPU fences.

### 2026-10-13: desktop clear omission and paired fence diagnosis

The opt-in offscreen helper now also omits the inspected outer
`MinecraftClient.render` clear at bytecode offset 330, before the owned framebuffer
is bound. It acts only for the exact color/depth mask 16640, a zero draw-framebuffer
binding, and the existing world/window/lease guard. The genuine HUD color and
vanilla depth clears on the owned framebuffer remain active. Paired fence
diagnostics place an additional fence immediately before `glReadPixels`, while
the original fence after that call remains the sole permission to map pixels.
Both use zero-timeout polling; the diagnostic fence cannot refresh the stream.

Actual run
`runtime/evidence/hud-input-20261012-231138-fb7f035c9abc4d4b8d5cd5c00376923d`
completed 12,007 ms unfocused with 240 tick observations at 30 FPS. It exercised
570 omitted desktop clears, 570 omitted draws/swaps and 570 GL flushes. The run
published 206 frames, with 205 received by native. It applied four unfocused
events from five sent and observed two selected slots, then failed with
`Own image publication stale`; the inventory was never opened.

At failure all three fences before readback were still pending, with observed
ages of 235, 168 and 100 ms. The publisher was waiting for a frame 263 ms after
its last publication. The largest observed pre-read fence age was 1,039 ms;
the largest additional interval between observing the pre-read and post-read
fences complete was 32 ms. These are CPU poll observations, not precise GPU
timer durations. They locate the long delay in GPU commands preceding readback,
rather than principally in mapping/copying pixels to CPU memory. They do not yet
identify the driver's scheduling reason or prove contention from another process.
Armed tick gaps remained at most 67 ms, server-stale skips were zero, map/copy
peaked at 7.76 ms and receipt I/O at 1.50 ms. Repeated end-of-frame flushes mean
a missing flush is not established as the cause.

The guest released controls, published its real closed ACK, closed input/image
handles and stopped the evidence worker. Native retained failure without recording
the final ACK in its failure path. Original enabled VSync and 120 FPS settings
were restored in options and the Window. Minecraft saved normally and exited
with code 0. The controller correctly reports failure; the helper remains opt-in,
all freshness limits are unchanged, and no new KCD compositing, physical input,
inventory or sizing result is claimed. Possible GPU contention is the next
investigation, not a verified explanation.

### 2026-10-13: bounded host frame-cap comparison prepared

`kcd2/probes/hud_gpu_budget_probe.lua` and `scripts/Test-HudGpuBudget.ps1` now
isolate whether reducing KCD's frame workload changes the existing offscreen
fixture result. The planned comparison changes the previously observed uncapped
`sys_MaxFPS=-1` to 60 while requiring `r_VSync=0`; the fresh run re-reads both
values. A positive cap already at or below 60 is rejected. The Minecraft fixture,
250 ms freshness limits and installed compositor remain unchanged.

The probe schedules its pause-updating expiry before the deferred cap write and
limits the engine-timer lease to 120 seconds. Exact run/state/timer identities
prevent stale callbacks from acting on a newer run. End and expiry restore only
the still-owned cap, preserve external changes and verify the original value by
readback. The controller always requests End in `finally`; a valid comparison
requires the requested nonexpired end, actual restoration and timer cancellation.
Engine stalls can delay script timers, so this is not an independent UTC watchdog.

The real Lua 5.2 VM passes 22 simulated-engine cases covering those paths,
including setter failures after mutation, logging failure, reload, external
changes and failed restoration. Independent source and wrapper review found no
blocker. These checks do not establish live CVar/timer behavior or GPU improvement.
The attempted live invocation stopped at preflight because the old KCD PID 54424
had closed; no host cap was changed and no Minecraft process was started.

`Archive-HudArm.ps1` archived the exact owned expired arm for run
`5854a3c5336448158a97e26b8bf42b57` while KCD was closed. Its receipt is
`runtime/evidence/hud-input-20261012-222727-5854a3c5336448158a97e26b8bf42b57/capture/arm-archive.json`.
The installed `runtime/hud-compositor-input-waitfix` artifact is unchanged and
unarmed. The user was then asked to restart with `scripts/Start-Kcd2ToolsTest.ps1`;
the resulting actual comparison is recorded below.

Once that world is ready, the controller command is:

```powershell
& 'C:/Users/xephi/.cache/codex-runtimes/codex-primary-runtime/dependencies/native/powershell/pwsh.exe' -NoProfile -File 'C:/Users/xephi/Documents/ChatGPT/New project/MineCome/scripts/Test-HudGpuBudget.ps1'
```

This runs the standalone Minecraft fixture against the existing KCD session's
temporary frame cap. It does not arm KCD input, launch or close KCD, or establish
physical hotbar/inventory interaction. A comparison result and verified host-cap
restoration are required before choosing the next implementation change.

### 2026-10-13: host cap restored, comparison invalid because focus never changed

The user-started KCD tools process is PID 46236, created at
`2026-10-13T11:43:27.2961094Z`. Host-budget run
`9354dbc5a9e3459e8c1ddfea711bb0f9` applied `sys_MaxFPS=60` from the exact original
value −1. Its 120-second timer then expired and restored −1 with readback success.
The controller records `restoration_verified=true` and `comparison_valid=false`;
expiry is deliberately not accepted as a valid completed comparison. Receipts are
under `runtime/evidence/hud-gpu-budget-20261013-124533-9354dbc5a9e3459e8c1ddfea711bb0f9`.

The paired Minecraft fixture `6c7341981e1344a2ae437816ae60403d` recorded 2,003
focused ticks and zero unfocused ticks. It never completed the required 12-second
unfocused phase, never armed input and sent/applied zero events. It reached its
100-second waiting limit, published 1,492 real HUD frames, then completed the
normal save/shutdown path. Real closed ACK and handle cleanup succeeded, and the
original enabled-VSync/120 FPS option and Window settings were restored. The native
fixture retained `guest_closed` failure and received 1,491 frames.

Maximum observed own-image age was 85 ms and pre-read fence age 39 ms, but those
measurements were obtained while Minecraft remained focused. They do not prove
that capping the host resolves the background GPU backlog. Full guest receipts
are under `runtime/evidence/hud-input-20261013-114534-6c7341981e1344a2ae437816ae60403d`.
The frozen 22-case source/test review receipt is
`runtime/evidence/hud-gpu-budget-native-frozen-b8c6c066d2d44500a62fda949f75f6b7/verification.json`.

The installed waitfix add-on remains unchanged and unarmed; this comparison did
not launch or stop KCD. At this point automatic hiding of the owned guest window
was being implemented to establish the required background condition without a
timed user handoff. Its first trial follows below. No new physical keyboard, inventory,
sizing or host-input exclusivity proof is claimed.

### 2026-10-13: owned window hidden, readiness blocked by the wrong focus check

The first hidden-window fixture,
`runtime/evidence/hud-input-20261013-115450-6d5b5e35855643f29a86824c671b3c10`,
verified `visible_after_hide=false` for the owned Minecraft window. Its raw GLFW
focus query reported true after hiding, while Minecraft's genuine focus state
was false: actual tick diagnostics recorded zero focused and 2,003 unfocused
ticks. The hidden-phase readiness condition nevertheless required the raw query
to become false, so its timer never completed. Input never armed and zero events
were sent or applied. The controller correctly retained failure after the
100-second waiting limit, with 1,496 genuine HUD frames published and received.

During that waiting phase the maximum client tick gap was 75 ms, readback age
38 ms, published capture age 48 ms and publication gap 91.8 ms. Those observations
are useful diagnostics, but the blocked gate prevented testing the input sequence.

The real closed ACK and all image/input handle cleanup succeeded. The guest
restored enabled VSync and 120 FPS in options and the Window, restored the
original visible/focus-on-show settings without requesting focus, and exited
normally with code 0. This verifies the bounded hide/restore path, not a successful
background inventory sequence or a resolution of GPU starvation. KCD was neither
armed, launched nor stopped by the fixture.

[GLFW 3.4's Win32 focus query](https://github.com/glfw/glfw/blob/3.4/src/win32_window.c#L1803-L1806)
compares against `GetActiveWindow`. Microsoft's
[API documentation](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-getactivewindow)
defines that result within the calling thread's message queue and distinguishes
the global foreground window. The exact bundled version was then verified as
GLFW 3.4.0 Win32 WGL within LWJGL 3.3.3. The narrow readiness correction uses the
genuine Minecraft focus callback together with verified hidden visibility and
retains the raw GLFW value as a diagnostic. It does not fabricate focus or change
the 250 ms freshness limits. Its completed standalone result follows.

### 2026-10-13: hidden, unfocused inventory fixture passes with KCD uncapped

The corrected, independently reviewed build has remapped JAR SHA256
`AB16828D0BF7C747D80A41DA6C99EFABBC0D85BF6BDE0CD8D8DD710E4B37EDB3`.
Actual fixture `ec8509f6af394e11a3e9ba5c8b062e5a` passes under
`runtime/evidence/hud-input-20261013-120534-ec8509f6af394e11a3e9ba5c8b062e5a`.
The host-settings receipt records KCD `sys_MaxFPS=-1` and `r_VSync=0`;
this successful trial did not require the temporary 60 FPS host cap. KCD's
foreground status was not independently recorded, so this does not establish the
same GPU scheduling conditions as a KCD-focused live test.

Minecraft was focused before its owned window was hidden. One genuine focus-loss
callback followed, and the 12,058 ms readiness phase recorded 241 unfocused ticks
and zero focused ticks, with unchanged framebuffer dimensions. Across the run,
276 ticks and all 31 applied events were hidden and unfocused, with no visible or
focused event applications. The native fixture acknowledged all 31 events,
observed all nine slots and inventory opening/closing; final integrated-server
proof confirms the stack swap.

The guest published 205 genuine HUD frames and the native receiver received 204.
Maximum own-image age was 155 ms and readback completion age 125 ms, with zero
fence-timeout polls. The existing 250 ms gates were unchanged. This is a successful
bounded background fixture, not a general GPU performance guarantee.

Real closed ACK, input/image handle cleanup and original enabled-VSync/120 FPS
option/Window restoration all passed. Original visibility and focus-on-show
settings were restored with focus disabled during showing and no focus request;
the client remained unfocused. The controller did not arm KCD, launch or stop it.
The installed waitfix add-on remains unchanged. The following separate live
check tests actual KCD-focused keyboard delivery; GUI sizing and host-input
exclusivity remain unverified.

### 2026-10-13: hidden live attempt still closes on stale GPU images

Live run `e63eeea7a7a54655b6871d8369993970`, at
`runtime/evidence/hud-input-20261013-120701-e63eeea7a7a54655b6871d8369993970`,
targeted the existing KCD PID 46236 and armed the installed waitfix compositor.
Both native and Minecraft ownership activated after F8, but no UI events were
applied. The guest reported stale own-image publication, and the controller
correctly recorded failure after 534 published frames. Maximum observed own-image
age was 466 ms; the failure snapshot shows the publisher awaiting a frame with
all three pre-read fences pending. Their maximum observed age was 469 ms, while
current server observation age was only 3 ms and no server-stale captures were
skipped. Hidden presentation has therefore not resolved the live GPU backlog.

The user reported that Minecraft appeared as a black window and then closed,
and the remaining keys did not work. The receipts show the controlled failure
cleanup and normal exit 0: real closed ACK, controls/handles released, visibility
and focus-on-show restored without requesting focus, and enabled VSync/120 FPS
restored in both options and the Window. KCD was neither launched nor stopped.
This run adds no physical hotbar/inventory, sizing or host-exclusivity proof.

The following diagnostic repeats the standalone hidden fixture under the bounded
60 FPS host cap. The preceding standalone pass remains valid within its recorded
conditions, without establishing live KCD GPU stability.

### 2026-10-13: capped hidden fixture passes with verified requested restoration

Host-budget run `febe0c161705407f9995f4207894bcd4` completed with
`fixture_passed=true`, `restoration_verified=true` and `comparison_valid=true`.
It changed KCD PID 46236 from `sys_MaxFPS=-1` to 60, then restored −1 through
`requested_end` before the 120-second lease expired; timer cancellation passed.
Receipts are at
`runtime/evidence/hud-gpu-budget-20261013-130919-febe0c161705407f9995f4207894bcd4`.

Its paired fixture, at
`runtime/evidence/hud-input-20261013-120919-60ce70cb803543d1a4decb5dbc2f8926`,
passes all 31 hidden/unfocused events, all nine slots, inventory opening/closing
and the integrated-server-confirmed stack swap. The 12,029 ms preparation phase
had 241 unfocused ticks and zero focused ticks; the complete run had 276 hidden/
unfocused ticks. Minecraft published 202 genuine frames and the receiver saw 201.
Maximum own-image age was 131 ms and readback completion age 43 ms, with zero
fence-timeout polls. Real closed ACK, handle cleanup, visibility/focus-on-show and
enabled-VSync/120 FPS restoration all passed, followed by normal exit 0.

The user was instructed to keep KCD in front, but no independent host-foreground
record was collected. This is a valid capped standalone fixture and restoration
result, not live compositing or proof that the cap fixes the earlier KCD-focused
failure. No physical inventory keys or host-input exclusivity are established.

The explicit `Start-HudInputLab.ps1 -Mode Live -OffscreenPresentation -HostGpuBudget`
option is now implemented. It applies the unchanged 60 FPS/120-second Lua lease
after Minecraft readiness and exact Java process validation, before compositor
arming. Shared `scripts/HudGpuBudget.ps1` also serves the fixture wrapper. Its
`finally` path checks restoration/readback; overall success requires a valid
budget, with `body_passed` recorded separately from that final verdict.

`tests/hud_gpu_budget.Tests.ps1` passes 98 assertions across 11 simulated-console
scenarios. The extracted helper also passed an actual −1→60→−1 check in KCD PID
46236, with cap, restoration and budget validity all true:
`runtime/evidence/hud-gpu-budget-20261013-131823-a11a2771df5c4b8789e69dbbe6ce5f17/budget-verification.json`.
Final independent controller review passed. No native add-on or Minecraft JAR
changed for this controller work. The user then restarted KCD with the unchanged
waitfix installation for the combined live check below.

### 2026-10-13: short live keyboard sequence and HUD size verified

Run `3f322ff93e6a4b35b1b64dd3f16410f4`, under
`runtime/evidence/hud-input-20261013-122232-3f322ff93e6a4b35b1b64dd3f16410f4`,
used the unchanged waitfix add-on in fresh KCD PID 48640, started at
`2026-10-13T12:20:51.6014572Z`. The user confirmed the HUD size was perfect and
all requested controls worked. Ten physical press/release events for 1, 2, 9,
E and Escape were sent, acknowledged and applied; the actual Creative inventory
opened and closed, with a captured inventory sample at selected slot index 8.
All nine slots and stack swapping remain standalone-fixture evidence.

The controller records `body_passed=true` and `result=passed`; the guest records
`input_completed`, `end_reason=host_closed` and no failure. It published 496 genuine
frames; native receipts show 478 uploads, 2,001 submissions and zero drops.
Maximum own-image age was 140 ms, measured readback age 46 ms and tick gap 108 ms.
The guest recorded 670 hidden/unfocused ticks and one actual focus-loss callback.
All ten events and the real closed ACK were acknowledged. Settings, visibility,
controls and image/input handles were restored/released; normal saves and exit 0
show that Minecraft's closing window was not a crash.

Native timestamps put keyboard arming at 13:23:27.197 and ownership closure at
13:23:37.670, approximately 10.47 seconds later. The installed add-on lacks the
new first-close diagnostics, so the exact trigger is unknown; neither 30-second
expiry nor focus loss is established. This is short live keyboard/sizing proof,
not full-duration operation or KCD menu/input exclusivity.

Host-budget run `11e7171fd8fb4966a351c72b2a7349ad` verified −1→60→−1 through
requested End before expiry, with timer cancellation and valid restoration:
`runtime/evidence/hud-gpu-budget-20261013-132304-11e7171fd8fb4966a351c72b2a7349ad/budget-verification.json`.
Next implementation work is full-session close diagnostics and mouse ownership;
KCD HUD suppression and health integration remain separate unfinished work.

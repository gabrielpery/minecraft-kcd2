# Native attacks and Minecraft health

The incoming adapter consumes actual KCD2 RPG `CombatHit` and `MissileHit` records. It does not
infer attacks from health polling or manufacture hits in the acceptance fixture.
Minecraft applies the admitted damage on its server thread with its own armor,
hurt cooldown, Creative immunity and death/respawn behavior.

## Native source and identity

Inspected official `CombatDebug.StartLog`/`StopLog` code supports local RPG logging,
`SetCVar` and `wh_rpg_ResetLogging`. The installed tools binary documents target2
as local files; target1 is remote telemetry and is not used. LogType2 includes
both persistent soul GUIDs and exact runtime entity names. Live evidence confirms
that these names match `entity:GetName()`, including the unique fixture name.

Entity GUIDs and soul runtime IDs are **not** telemetry soul GUIDs. Actual probes
returned a numeric entity-GUID table and `[soul-593]` for the player, whereas the
telemetry contained a different persistent GUID. Do not substitute those IDs.

Each native sample binds a unique runtime name to its existing exact
entity/soul/generation token and first-observed native clock. The reader matches
that name, rejects pre-generation events, then pins the telemetry GUID. Nearby
duplicate names, including the player's name, cannot be used for attribution.
Melee admission includes the official weapon-table pairs stab0→4/5,
slash1→5/6, smash2→4 and unarmed4/5/6/7/9→4. Actual longsword captures
corroborate slash1/6 and stab0/5. Unknown classifications remain unsupported.
Actual crossbow and bow captures establish a distinct `MissileHit` cause, with
attacker/victim identities, impact velocity, target normal, weapon, ammunition
and surface/material IDs. It has no melee attack/damage-type pair. The parser
validates that schema and its attributed `HealthValue` before admitting the
immutable `projectile` kind. Later actual impacts can report null ammunition;
that does not replace or weaken the required attacker attribution. Both bow and
crossbow damage have passed coupled-game acceptance checks.

## Damage and native health

`HealthValue` is the attributed native health loss, **not pre-clamp weapon damage**.
A live hit at protected native HP1 produced value0. Keeping the native player
immortal at1HP therefore cannot provide continuing incoming damage.

During the owned combat lease, official `Soul.SetState('health', value)` keeps
the native player at its maximum health, with an owned official immortality buff
as a death guard. Official feature tests also use this setter. Minecraft health
is never replenished by that operation. The adapter restores the original native
health, its own buff instance and all nine logging CVars on cleanup while their
identities remain owned. The actual normalized hit is native loss/native maximum
times20; native armor already participates in that native loss, and Minecraft
armor then processes the translated hit. This is an initial damage balance,
not a claim of exact vanilla weapon parity or complete native status-effect sync.

Armed native hits also need session-owned injury protection. Without it, a
successful sword check left native bleeding running after the health guard ended.
The official nonpersistent `bleeding_protection` buff sets `hin=0`
(`Inter_HitInjury`), separately from `hlh` (`Inter_HealthLossHit`). The adapter
requires an absent baseline, owns the returned buff instance and removes that
exact instance on cleanup. It never clears pre-existing injuries. Its effect on
actual hit telemetry and post-session health is checked separately from presence.

Incoming damage carries an immutable `melee` or `projectile` kind through its
queue. Minecraft uses its normal mob-attack source for melee and its actual
`DamageSources.arrow` source for admitted native projectiles. The latter uses a
short-lived, unspawned arrow to identify the weapon, shooter and direction.
A `finally` block discards it. This preserves vanilla projectile tags, armor
and Projectile Protection. An actual Minecraft fixture measured 6.464 armored
damage versus 4.396 with Projectile Protection IV for the same 8-point hit,
with two adapters created and removed and none left active.

### Direction of impact

A verified `MissileHit` carries the original `impact_velocity` to Minecraft.
The server maps east, north and up to X, negative Z and Y, then normalizes
the vector. The immediate damage source sits one unit upstream of the
player with this velocity. The original captured NPC remains the attacker.
This uses the pinned Yarn 1.21.1 methods `LivingEntity.blockedByShield`,
`DamageSource.getPosition`, `ProjectileEntity.getKnockback` and
`PlayerEntity.damageShield`. The adapter supplies no extra damage or
impulse. Vanilla applies its own knockback even on some blocked hits.

Each component must be finite and within ±1,000,000. Velocity of length at
most 0.000001 has no reliable direction. The host omits that vector and
preserves the historical actor-position fallback. A malformed explicit
vector, a vector on melee or a republished event with different motion
fails validation. Melee and old projectile packets remain readable.

## Transport and replay

Each rotation closes an epoch into a unique directory. Reusing the default
same-second filename can overwrite batches, so it is unsuitable as an event
queue. Buffered events may land in a later epoch. Enforce session and actor
generation lower bounds and preserve earlier events that arrive in a later batch.

The regular interval is 250 ms. The existing native health observer now
sends an optional timing hint on a new loss. The next two rotations may
run as close as 60 ms apart, with only one close request in flight. This
window expires after 350 ms. Both reads still require a closed directory,
a settling period and an audit of prior files. The hint carries a sequence
and a native clock. It cannot identify an attacker, affect an ACK, refresh
a source timestamp or apply damage. Lost hints leave normal logging active.

An event cursor is the epoch, file and array index, protected with content
hashes. Identical attacks at distinct cursors remain distinct. The adapter
keeps 32 native clock samples and reconstructs each event's UTC timestamp
using the enclosing send and receipt brackets. It never extrapolates.
The timestamp persists across publication and retries. Stale first
admissions fail. Pending hits retain the original attacker until Minecraft
acknowledges them. Minecraft preserves the original spacing within a burst
and discards old-life hits on respawn. When no hit is pending, a source
gap over two seconds starts a separate burst only if at least one second
has elapsed since application and vanilla's damage cooldown has cleared.
This prevents one delayed hit from delaying the next encounter. The bridge
never writes `Entity.timeUntilRegen`. The pinned 1.21.1 `LivingEntity.damage`
sets it to 20 on a full hit.

The RPG event timestamp and Lua's clock can differ by hundreds of
milliseconds even at the same health restoration. Use these timestamps for
the established ordering and freshness checks. Use the host receipt and
publication times to measure transport. A clock-derived event age by itself
does not measure how long a hit took to appear on screen.

The movement worker prepares the JSON readers with a local record that
has no health effects before taking over the camera. It accepts no
combat input from this step. For a controlled two-shot check, compare
`HintReceipts` and `DeliveryReceipts` in the host's `Combat.Incoming`
with Minecraft's `incoming_receipts`. The server records time from
admission through the damage decision and any delay avoided by starting
a separate burst. Multiple hits can share a notice, and a late notice
can arrive after delivery. Only compare one-to-one notices after
checking the raw hit records.

The optional `hurt_append` flag delivers an admitted batch with an existing
actor sample at most once. That packet must have an empty hit list, the
same attacker objects, unchanged ACK and a sample no more than 200 ms old.
The guest checks the actor list, timestamp and ACK on reuse. It rejects
a second append, an unknown attacker and an empty update. The ordinary
sample stream still carries every pending hit until ACK. A missed update
can arrive on the next sample, with no duplicate damage.

Native actor discovery covers 32 m, with the existing eight-actor limit. Ranged
NPCs can retreat beyond the old 16 m radius before firing. Enlarging discovery
does not increase melee reach or permit damage from an unidentified attacker.

Native health upkeep may generate empty-cause healing records. They are ignored;
only attributed `CombatHit` or `MissileHit` health losses can produce Minecraft damage.

## Native hit reactions

The movement adapter tolerates a native horizontal hit impulse up to3m/s for at
most500ms after observed native health loss, under the same exact combat and
movement owner. It retains the vertical-velocity and0.35m position guards. This
allowance never creates a Minecraft hit or resets velocity. Repeated health reads
cannot extend it.

Minecraft processes the hit after native log delivery, so its knockback can arrive
after that initial window. The guarded host forwards the consumed-hurt ACK before
the next movement pose. Each new cumulative ACK grants a separate750ms window;
duplicates replay the original receipt and cannot renew it. Physical caps and
position-drift checks remain unchanged. The automatic fixture uses nine captured
tiles to accommodate real knockback instead of bypassing the terrain boundary.

Moving camera snapshots validate their actual orthonormal basis and derive
movement yaw/pitch from forward. They no longer reuse the initial teleport
seed's1-degree roll restriction. Native recoil legitimately rolls the camera;
world rendering and depth reprojection keep its full original up vector. The
initial seed contract and native camera settings remain unchanged.

## Evidence

Runtime evidence stays outside Git:

- **Native bow coupled acceptance PASS:**
  `gameplay-kcd-20261114-220959-f8264d016d984e06999adc7d0913c963`:
  a real native arrow caused54.1873 native damage and10.83746 Minecraft damage,
  health20→9.16254. The production packaged fixture, vanilla arrow attribution,
  continued HUD composition, normal save/exit and complete native cleanup passed.
- **Native crossbow coupled acceptance PASS:**
  `gameplay-kcd-20261114-220551-b985e754f5fa4de6b80653fb18a38eff`:
  a real native bolt caused66.419 native damage and13.2838 Minecraft damage,
  health20→6.7162. Actual vanilla arrow attribution, native attacker/holder
  removal,279 post-hit composition/reprojection advances, normal save/exit
  and complete native cleanup passed. No manual attack sequence was needed.
- **Native projectile source capture PASS:**
  `armed-capture-20261114-220128-3e34409ee95b4eac994f0e2b8ed7283b`
  records three actual crossbow `MissileHit` events.
  `armed-capture-20261114-220304-973ebb153b7c4413adc1e84131d1fc67`
  records actual native bow impacts with the same cause schema and complete
  cleanup, no new injuries and native HP100 restored. This bow capture does
  not claim that a connected Minecraft session received its hits.
- **Final sword acceptance with injury protection PASS:**
  `gameplay-kcd-20261109-150004-56894fe8881d4de883f7197ce853ef65`:
  Minecraft health20→17.45866,11.25 seconds of post-hit HUD composition,
  144 composition/reprojection advances, normal save/exit and both protection
  instances, health, logging, NPC and movement restored.
- **Native injury prevention PASS:**
  `armed-capture-20261109-144045-340a9b993c8e40829232d71cfe04ae52`:
  actual sword losses8.92498/8.88051/7.94642, no new native injuries, HP100
  stable for five seconds after both guards were removed.
- **Actual Minecraft projectile regression PASS:**
  `gameplay-combat-20261109-143250-0ec06c3e506f411baa67018b07048563`:
  four incoming hits, projectile protection, adapter cleanup and outgoing bow
  flight/scenery/NPC impact checks. Incoming host events are explicitly synthetic.
- **Sword coupled acceptance PASS:**
  `gameplay-kcd-20261109-142935-aef9646234a34d53bf99504bb695c23a`:
  an actual native longsword slash caused8.92364 native damage and1.784728
  Minecraft damage, health20→18.215271. The native HUD continued composing
  for11.25 seconds after removal, with202 composition/reprojection advances.
  Save/exit and native health, buff, logging, NPC and movement cleanup passed.
- `armed-capture-20261109-142738-5b495f41eaee4d0c887b21f20187361e`:
  nine actual native sword hits, slash1/6 and stab0/5, with complete cleanup.
- **Coupled acceptance PASS:**
  `gameplay-kcd-20261109-141001-8462b86ec10c4c6cafb563d0467dccd7`:
  two real native hits6.342/3.2095, Minecraft20→18.7316→18.0897, ACK2;
  inventory damage, NPC removal, three captures and11.25s continued HUD passed.
  Native composition/reprojection advanced201 frames, and original native health,
  protection, logging and movement state were restored. Source-to-Minecraft
  application was913/923ms in this run. No physical keyboard/mouse claim.
- `incoming-validation-20261109-131516-bbc1a2c79a1147dbbc666fd4c426b194`:
  disproved pre-clamp damage and direct runtime-ID/GUID equivalence.
- `incoming-validation-20261109-132611-ba094725ea6243ac9f720d0df8a6effc`:
  exact runtime names, three actual native hits and health upkeep; repeated file
  hashes did not change. The isolated helper conservatively refused its final
  health restore after a last injury, which is not a production cleanup PASS.
- `incoming-production-20261109-133308-c738a60381ad4744aee071b25b39b626`:
  actual native production Begin/Sample/End, with health/buff/CVar restoration.
- `gameplay-combat-20261109-131936-d14966f718914b9f998713a4d05e8ac4`:
  actual standalone Minecraft health20→12; armored20→13.536, armor wear2;
  exactly two immutable incoming receipts and normal cleanup. Source events in
  this standalone check were synthetic.

Use `Test-KcdIncomingCombat.ps1` for the connected acceptance check and its
`-VerifyEvidenceDirectory` option to recheck saved evidence without starting
either game. Default `-IncomingWeapon unarmed` waits for two real hostile attacks,
including a hit in inventory. `-IncomingWeapon sword` needs one real armed hit,
then removes the attacker and checks continuing HUD composition; requiring another
armed hit could kill the test player. Verification binds the observation to the
original source event, acknowledged damage and authoritative Minecraft health.

`-IncomingWeapon bow` and `-IncomingWeapon crossbow` now pass this same connected acceptance.
Each armed profile removes the attacker after one admitted hit, then verifies
continued HUD composition and cleanup.

The ranged fixture uses original, unique soul/brain/template records: a type6
Switching starter requests a missile behavior through the shipped type9 Scheduler
and `AddInterrupt`. These shapes follow the official `closedCastle` switching,
`autotest/scheduler.xml` and `test_of_everything/test_shooting.xml` definitions.
The behavior lives on one separately owned `SmartObjectHolder`. It must be
created through `System.SpawnEntity` with lowercase `properties`; the earlier
XGen spawn call ignored that override and retained the default template, leaving
the requested behavior unavailable. The fixture verifies the actual template
before creating its NPC and resolves the holder with `GetMyWUID` rather than
assuming it exposes a `this` proxy. Both resources share bounded cleanup; replacements
are preserved while independently owned resources are removed. Existing NPC AI,
melee/passive fixtures and game data records are not overwritten. Equipping a
weapon alone is still not proof of a shot: acceptance requires the original
native event, acknowledged vanilla damage and authoritative Minecraft health.

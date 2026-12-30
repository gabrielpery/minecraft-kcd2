# Death and respawn integration

Minecraft owns death, dropped inventory, Survival state and the Respawn
button in the integrated Overworld. KCD2 follows an explicitly acknowledged
relocation. Ordinary pose speed and freshness checks are unchanged.

## Lifecycle

- Fresh server death observations freeze the last valid owned pose and release
  movement, mining and food actions. DeathScreen uses the normal HUD pointer path;
  world keys, E, Escape and chat cannot bypass it.
- A reopened world can present DeathScreen before its first playable frame.
  On that path the HUD waits for the guest and composed pixels to agree
  on a pointer screen, full mouse capture and two neutral samples. Walking
  and world clicks stay disarmed until the world view returns and settles.
  A late move, scroll or button release from the old screen is discarded
  during player replacement. The hotbar stays on its current slot.
- Fabric AFTER_RESPAWN queues the exact dead-to-live replacement. On the next
  server tick, the coordinator verifies the same server, world, UUID and network
  handler, including the handler's newly assigned player and UUID-manager entry.
  Teleporting inside the callback would move the old player.
- The default destination is the captured origin. An explicit Overworld spawn is
  admitted only with captured support and clear body/head space. Unsupported or
  blocked destinations stop the session; unrelated flat-world spawn is not used.
- Native death acknowledgment precedes one relocation for that epoch. Receipts
  bind run, world, process, patch, epoch, origin and target. Missing, changed,
  stale or replayed transitions cannot authorize an ordinary teleport.
- Client/server controllers explicitly rebind, retaining terrain, placed blocks
  and furnace identities while clearing old actions and observations. Late mouse
  release edges survive the UI rebind. The temporary terrain screen closes only
  after the new identities, native acknowledgment, received chunk and client pose
  agree; its usual renderer-ready condition cannot finish with terrain rendering
  suppressed by the HUD compositor.

## Persistence and coverage

Captured collision remains installed through the integrated server's final save.
The session closes the player connection, performs vanilla disconnect, then
releases collision at SERVER_STOPPED. Previously, drops could fall through the
removed terrain during shutdown and reopen far below it. No entity position,
velocity, inventory or death state is rewritten to repair this.
A death-screen shutdown deliberately leaves the last living checkpoint
alone. When the integrated server loads a dead player, the saved vanilla
position takes precedence over that older checkpoint and its flight flags.
A position outside captured support or inside a block falls back to clear
ground near the origin. A fresh death acknowledgement is required before
the host can acknowledge the replacement. The ordinary Respawn button
still determines when the living player enters the world.

The hook on `DeathScreen.onTitleScreenButtonClicked` keeps Minecraft's
confirmation labels, 20-tick button lock and original respawn callback.
For the active, dead player in a MineCome world only, the prompt keeps
the server ticking. Confirming exit requests the same orderly save as
F8 before the client disconnects. The input reader accepts the final
left-button release for up to 250 ms, ending that wait on focus loss.
No other click or key can activate an action after confirmation.

`ServerPlayerEntity.onDeath` records the block in `LastDeathLocation`.
`PlayerEntity` reads and writes it, and `ServerPlayerEntity.copyFrom`
preserves it across replacement. The chat command and the temporary HUD
guide read that same field. Neither writes a waypoint or enumerates items.

`Start-GameplaySession.ps1 -InitialTerrainRadius 1` enables exploration and
prefetches the eight neighboring tiles through real capture and durable admission.
Together with the original tile this provides a 24m-by-24m starting area when all
captures succeed. Refused terrain remains unknown. The respawn fixture requires
this ring because ordinary death drops can scatter beyond the original 8m area.
Items outside captured coverage still lack host collision; the ring is not an
unlimited-world guarantee.

## Automated verification

`Test-GameplayRecovery.ps1` exercises a shutdown on the death screen. It
uses a new disposable Survival world, leaves a crafting table behind,
walks out, drops three diamonds on death and saves. The second launch
requires the same position, dead player and item entity, clicks Respawn
and delays releasing the mouse until the player changes. It checks
`/minecome death track`, walks to the scattered stack and verifies
Minecraft's pickup statistic. A third launch checks the saved inventory,
death coordinates and construction, with no duplicate drop or active guide.

Run the script without arguments for Minecraft alone. This exercises
both choices on the confirmation screen. The connected sequence stops
on the death screen and uses the direct Respawn button. It uses scripted
Minecraft input and the real KCD2 camera. It never clicks Respawn
automatically in ordinary Play.

For the connected check, load a fresh development world and supply
`-BundleDirectory`. After each of the first two stages, restart KCD2 in
a fresh development world. Supply the same bundle and the printed
`-ContinueFrom` directory. Use `-VerifyEvidenceDirectory` to check a
finished run offline.

`Test-GameplayRespawn.ps1` passes two actual Minecraft launches in
`runtime/evidence/gameplay-respawn-20261108-195728-3e5a1e52c4f743f0974f5adcd5fb77e0/verification.json`.
It places a crafting table, walks away, uses vanilla Survival death with
keepInventory disabled, clicks the actual enabled Respawn button, verifies both
player replacements and continued walking, then saves and reopens. The same
three-diamond item entity, position and table survive reload. Nine terrain tiles
are admitted and retained. Standalone acknowledgments are explicitly local;
this result does not claim a native relocation.

`Test-KcdRespawn.ps1` runs the connected counterpart or validates an existing
receipt with `-VerifyEvidenceDirectory`. It requires genuine host terrain/camera,
matching native lifecycle acknowledgment, death-screen image bytes, compositor
progress during the death screen, post-respawn walking and normal cleanup.
Physical mouse acceptance is separate from scripted guest input.

Connected KCD2 PASS:
`runtime/evidence/gameplay-kcd-20261108-200330-a3cf004de7e04f23b48173bab56547f2/native-respawn-verification.json`.
Nine genuine terrain tiles, both lifecycle acknowledgements, actual button use,
health/food restoration, retained construction/drop and subsequent walking pass.
Native composition and reprojection each advanced 162 frames during the death
screen dwell; the client saved and closed normally and the native body restored.
This uses scripted guest input and logged composition, not a new physical-input
or post-composite screenshot claim.

The connected test exposed native float32 coordinate conversion and an early
acknowledgement while the follower was still interpolating. Lifecycle receipts
now require the exact original or float32-rounded target, a completed segment,
same-thread position readback and `applied_seq == pose_seq == seq`. Fresh frozen
poses renew their lease without restarting interpolation; ordinary movement
limits are unchanged. A consumed single-arm gameplay HUD process is rejected
before another Minecraft launch, with a clear KCD restart instruction.

Focused checks cover 171 strict acknowledgment cases, 42 Lua binding cases,
13 PowerShell lifecycle groups and 12 terrain-host groups. Existing movement and
block regressions remain applicable.

## Limits

Cross-dimension respawn, beds/anchors outside admitted coverage, automatic instant
respawn and cross-world travel are outside this check. An automatic
recovery of expired or destroyed items would change Minecraft's rules.
The guide points to the recorded location even after items despawn.

## Inspected source

Pinned Minecraft 1.21.1/Yarn evidence is under ignored
`runtime/evidence/respawn-source-20261108/`: PlayerManager, ServerPlayerEntity,
ServerPlayNetworkHandler, ClientPlayNetworkHandler, DeathScreen, WorldLoadingState
and MinecraftClient. Installed Fabric AFTER_RESPAWN and SERVER_STOPPED hooks were
inspected. SERVER_STOPPED runs after vanilla final save and world closure.
The confirmation uses the pinned `DeathScreen` constructor call at offsets
12–55, its choice handler and the inspected `TitleScreenConfirmScreen`,
`ConfirmScreen` and `Screen` bytecode in
`runtime/evidence/recovery-20261230-1038/`. No native offsets changed.

# Bounded HUD input v1

Separate reverse transport for the isolated vanilla UI lab. The proven image
stream remains unchanged. The exact host (or explicitly labelled standalone
fixture process) creates `Local\MineComeHudInput_<run>` and
`Local\MineComeHudInputLock_<run>`, refusing existing objects. The Minecraft
worker opens them and checks both process handles and creation FILETIMEs.
Mapping and mutex operations occur only on workers, with at most 5 ms mutex
waits. Abandonment, overflow, malformed input or identity changes end the session.

The mapping is exactly 2,816 bytes: a 256-byte header and a ring of 64 records,
40 bytes each. All integers are little-endian. Reserved fields must be zero.
The identity matches the paired image stream: producer means Minecraft, target
means host. A fixture must use its own actual process as the target.

| Offset | Type | Meaning |
|---|---|---|
| 0 | 8 bytes | ASCII `MCHUDI01` |
| 8 | u32 | Version 1 |
| 12 | u32 | Mapping bytes 2816 |
| 16 | 32 bytes | Run, lowercase hex |
| 48 | u32 | Minecraft producer PID |
| 52 | u32 | Host target PID |
| 56 | u64 | Minecraft creation FILETIME |
| 64 | u64 | Host creation FILETIME |
| 72 | u64 | Immutable expiry UTC milliseconds, same image lease |
| 80 | u64 | Last event sequence, starts at 0 |
| 88 | u64 | Host worker publication UTC milliseconds |
| 96 | u32 | Host state: 0 waiting, 1 armed, 2 closed |
| 100 | u32 | Retained records, min(last sequence,64) |
| 104..127 | bytes | Zero |
| 128 | u64 | Last event consumed by Minecraft client tick |
| 136 | u64 | Last Minecraft client-tick acknowledgement UTC milliseconds |
| 144 | u32 | Guest state: 0 waiting, 1 ready, 2 closed |
| 148 | u32 | Guest screen: 0 none, 1 actual vanilla inventory |
| 152 | u32 | Guest selected hotbar slot, 0..8 |
| 156..255 | bytes | Zero |

The host owns bytes 0..127 and all event records. The guest owns bytes 128..255.
Each writer preserves the other side's bytes under the shared mutex. A waiting
guest uses a zero acknowledgement area; ready/closed acknowledgements carry a
client-tick timestamp and sequence no later than the host's last event. Host
states only advance waiting -> armed -> closed (waiting -> closed also allowed).
Closed is terminal. One activation per process/session; no renewal or re-arm.

Record sequence N lives at `256 + ((N-1) % 64) * 40`:

| Record offset | Type | Meaning |
|---|---|---|
| 0 | u64 | Sequence, starts at 1 and increases exactly once per event |
| 8 | u64 | Capture UTC milliseconds |
| 16 | u32 | Kind: 1 key down, 2 key up, 3 pointer move, 4 button down, 5 button up, 6 wheel |
| 20 | u32 | Key: Windows VK 0x31..0x39, E=0x45, Escape=0x1b; button: 0 left, 1 right; otherwise 0 |
| 24 | f32 | Pointer x in normalized source canvas coordinates [0,1] |
| 28 | f32 | Pointer y in normalized source canvas coordinates [0,1] |
| 32 | i32 | Wheel notches -16..16, nonzero for wheel; otherwise 0 |
| 36 | u32 | Zero |

Coordinates must always be finite/in range. Key events use x=y=0. Mouse events
use the same inverse aspect-fit mapping as image composition; outside-canvas
clicks are rejected. Wheel has code=0; pointer move has code=value=0. Event
timestamps must be within 250 ms of receive time (up to 100 ms in the future).
No reader may skip missing sequences. A ring about to overwrite an event not yet
acknowledged closes instead. Repeated polls do not replay events. Duplicate downs,
unmatched ups and invalid key/button codes are rejected by the client input gate.

Both peers enforce the original image expiry and its initial monotonic remaining
lifetime (at most 180 seconds), plus exact process identities. Host heartbeat,
guest acknowledgement and client application have a 250 ms freshness limit.
Before the host is armed, an old but structurally valid ready acknowledgement
makes the peer unavailable for activation; it does not close the waiting session.
Only a genuinely fresh client-tick acknowledgement restores readiness. Zero,
excessively future, regressed or malformed acknowledgement fields remain fatal.
Once armed, an old publication/event or acknowledgement releases all guest
controls and ends activation; it cannot resume on a new heartbeat. After closure,
the host may keep the closed mapping while the paired image stream remains alive.
When the image channel ends, its worker permits at most another 1,500 ms, capped
by the original lease, to observe a real final client acknowledgement. The
standalone fixture caps its final ACK wait at 1,500 ms after closing input.
Neither grace restores input ownership. Acknowledgements
come from the client tick, never fabricated by the worker. An idle ready tick
advances time but not sequence.

An F8 edge arms only an already visible,
freshly composed stream with a fresh ready guest and neutral tracked keys. The
native renderer requests next-frame blocking before accepting later UI keys.
Focus loss, ReShade overlay, stale peer, stream closure, reset or 30 seconds after
arming ends ownership and stops requesting blocking. The F8 opener itself can
reach KCD. The game must be in its fresh test world with menus/console closed;
generic KCD menu/cutscene ownership is not yet established.

The separate live mouse profile forwards these pointer records only to actual
vanilla inventory screens. Its pinned custom ReShade build adds a renewable
100 ms strict mouse lease; state, buffered and peek paths suppress mouse input
and drain on release. The public ReShade block call alone is insufficient.
Inventory screen transitions require the guest ACK and uploaded image to agree
before pointer ownership resumes. Two neutral captured frames prevent held
buttons from carrying into another screen. Live inventory interaction passed;
general host input exclusivity and final native drain completion remain separate
qualifications in `docs/PROGRESS.md`.

The explicit World profile adds **no new UI wire kinds**. With the inventory
closed, fresh right/left presses become place/break intents for the existing
authenticated stone protocol. A bounded native queue passes run-tagged records
to the controller through ReShade's worker log:

```text
[MineComeWorldInput] {"schema":1,"run":"<32 lowercase hex>","sequence":1,"utc_ms":<capture time>,"action":1}
```

The controller starts reading at the log's current end before arming, validates
the file identity and exact run/sequence, and declines expired or too-rapid
clicks. At most 16 presses can be emitted. It checks the captured KCD process
and foreground immediately before dispatch; ambiguous dispatches are never
retried. Each dispatched click is correlated with the Lua request ID, guest
result, client/server block confirmation and KCD engine acknowledgement.
An input ACK alone is never block confirmation.

World mode retains the strict mouse lease throughout the 30-second activation,
including the closed inventory: **KCD camera movement is intentionally frozen**.
The target remains the verified nearby cell; this is not crosshair targeting.
Gamepad input, normal mouse look, host physics and arbitrary block types remain
outside this bounded check. The frozen mouse-only profile remains available.

## Gameplay profile 6 perspective request

The sustained Chat/WorldBlocks profile uses `MCHUDI06` and the same 40-byte
records. It accepts F5 (`VK 0x74`) as kinds 1/2; profiles 1–5 reject it. The Chat
addon dispatches one paired down/up only with layered frame format 2 and guest
screen 0. Inventory/chat and screen transitions suppress it. A held F5 does not
repeat, open chat, alter the selected slot or shift the movement-key mapping.
The existing full-keyboard lease remains unchanged.

F and Q (VK 0x46 and 0x51) use paired kinds 1/2 in this profile only.
They require format 2, matching world pixels and acknowledgement, and the
world mouse lease. Alt and simultaneous F+Q suppress the request. Ctrl
travels on the existing movement channel, before Q. The current, leased
Ctrl state chooses a whole stack. Without it, Q drops one. Text entry
uses its normal editor channel. Inventory, a busy hand or an outstanding
block action cannot send a hand command. The client syncs its selected
slot through the interaction manager before asking vanilla to swap hands
or drop the selected item. There is no item ID or quantity on the wire.

For profile 6, kind 6 with code 1 is a world hotbar scroll. Both pointer
coordinates must be zero and the signed detent count must be nonzero in
−16…16. Inventory uses the existing code 0 pointer scroll. Screen changes
discard mismatched events, so a delayed inventory scroll cannot move a hotbar
selection or vice versa. Profiles 1–5 reject code 1 for wheel events.
The revision 6 gameplay proxy accumulates signed Windows wheel units across
frames until a complete detent (120). A change of mouse owner, mode or capture
generation, an inactive or draining lease, a reversed clock or a gap over
250 ms discards the remainder. A full detent in the other direction works
immediately. The guest separately applies discrete scrolling and sensitivity
before cycling slots and resets its own fraction on reversal or lost ownership.

A fresh key release between two eligible up samples can recover a short tap.
World W/A/S/D and Space tolerate a steady Ctrl or Shift across both frames.
Alt, a changing modifier or a screen transition disables that inference. Text
and UI recovery requires plain keys. Held world keys rearm independently
after release, including across inventory transitions.

On the owned Minecraft client thread, F5 cycles the **requested** perspective
0 → 1 → 2 → 0 (first person, back, front). The request travels in the WorldBlocks
pose file; the local Minecraft perspective changes only when a fresh native
schema 3 aim/camera sample acknowledges its actual perspective. Position,
lens, perspective, interaction and expiry use that admitted sample. See the
[gameplay camera snapshots](HUD_STREAM.md#gameplay-pose-and-camera-snapshots).
This path is implemented and covered by automated contracts; integrated native
perspective/input acceptance is recorded in `docs/PROGRESS.md`.

### Optional render direction

Only an armed profile 6 host with a matching `MCV1` request on the layered
image stream may use bytes 104..127. All zeros mean no feedback. Otherwise
104..107 carry ASCII `MCV1`, 108..115 the original native presentation UTC
in milliseconds (u64), 116..121 the forward vector and 122..127 the up
vector. Each triple contains signed little-endian 16-bit components divided
by 32767. The value −32768 is invalid. Squared length must differ from one
by less than 0.02 and absolute dot product must be at most 0.02.

The nonzero timestamp must fall within the 100 ms preceding or including the
host heartbeat. Only a newer, still fresh orientation can change the drawing
direction. It creates no input event or acknowledgement and cannot extend a
gameplay sample or substitute for a fresh aiming ray.

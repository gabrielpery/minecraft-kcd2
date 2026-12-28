# Bounded UI stream v1

Original CPU shared-memory transport for genuine vanilla UI pixels. This is separate
from the gameplay socket protocol and from the completed static snapshot proof.
All Win32 mapping/mutex access happens on workers, never a game/render thread.

The producer creates a pagefile-backed mapping named
`Local\MineComeHud_<run>` and a mutex named `Local\MineComeHudLock_<run>`, where
`run` is exactly 32 lowercase hexadecimal ASCII characters. Existing named objects
are refused by the producer. The reader opens existing objects only. Both sides
acquire the mutex with a bounded wait (at most 5 ms); busy means skip, and an
abandoned mutex terminates the session. The producer writes a complete header and
frame while holding the mutex; the reader copies and validates the private
256-byte header before copying its bounded payload under the same mutex. Pixel
validation and conversion happen after release. No cross-language atomic assumptions.

The mapping is exactly 8,294,656 bytes: a 256-byte header and at most
1920 * 1080 * 4 bytes. All integers are unsigned little-endian. Reserved bytes are
zero. Header offsets:

| Offset | Type | Value |
|---|---|---|
| 0 | 8 bytes | ASCII `MCHUDS01` |
| 8 | u32 | Schema 1 |
| 12 | u32 | Header length 256 |
| 16 | 32 bytes | ASCII run token |
| 48 | u32 | Producer PID |
| 52 | u32 | Target PID |
| 56 | u64 | Producer creation FILETIME |
| 64 | u64 | Target creation FILETIME |
| 72 | u64 | Immutable session expiry, Unix UTC milliseconds |
| 80 | u64 | Strictly increasing frame sequence, first frame 1 |
| 88 | u64 | Capture UTC milliseconds |
| 96 | u32 | Width, 1..1920 |
| 100 | u32 | Height, 1..1080 |
| 104 | u32 | Row pitch, width * 4 |
| 108 | u32 | Pixel bytes, width * height * 4 |
| 112 | u32 | Format 1: straight RGBA8, top-left |
| 116 | u32 | State: 0 waiting, 1 frame, 2 closed |
| 120 | u32 | Selected hotbar slot, 0..8 |
| 124 | u32 | Screen: 0 none, 1 vanilla inventory |
| 128..255 | bytes | Zero |
| 256.. | bytes | Frame payload; unused trailing capacity ignored |

State 0 repeats valid immutable identity and format 1, but sequence, capture time,
dimensions, pitch, payload length, selected slot and screen are all zero. State 2
repeats the last published header with only state changed to 2 (or the waiting
header if no frame was published); it requires no fresh timestamp or new sequence
and its payload is ignored. Identity and reserved-byte checks apply in every state.
Waiting after an accepted frame and any publication after closed are rejected.

Immutable identity comes from a controller-created fresh session and a producer
ready receipt. A renderer arm supplies run, producer/target PID and creation time,
and expiry. Initial remaining lifetime must be positive and at most 180 seconds;
the receiver also imposes that initial remaining lifetime on its monotonic clock.
It never accepts renewal or a second producer in one session. Dimensions become
fixed on the first frame. Every frame repeats exact immutable identity, and its
capture timestamp must be no later than receipt UTC + 250 ms and no older than
1000 ms. Zero/replayed/decreasing sequences cannot refresh freshness. Sequence may
skip because both sides keep only the newest frame.

A rendered frame expires 500 ms after its local receiver observation. Closed,
invalid, expired or exited producer immediately hides the layer. Source pixels
are converted to premultiplied RGBA once by the native worker. The renderer owns
persistent textures and three fenced upload slots; a busy GPU drops updates,
never waits for a free slot. The renderer separately checks freshness of the
frame actually uploaded, even if newer publications keep arriving.

The first continuous lab uses a new isolated Creative world, normal vanilla GUI
rendering and the existing three-PBO readback. It changes actual selected slots
and opens/closes the actual vanilla inventory on the client thread. This proves
continuous pixels, not physical inventory input or KCD menu suppression.

## Gameplay schema 3 and layered format 2

The explicit gameplay stream uses `MCHUDS03`, schema 3, and a matching schema 3
arm. It retains PID/start/run ownership, immutable expiry, sequence, terminal
state and freshness rules above. Its outer lease is at most 24 hours. This
version allocates exactly **24,883,456 bytes** (256 plus 1920×1080×12), including
when a gameplay producer selects flat format 1. Schema 1 keeps its original
8,294,656-byte mapping and never accepts format 2. A smaller gameplay mapping is
rejected before frame reads; producer and receiver must be deployed together.

Format at offset 112 is immutable from the first valid waiting or frame header.
Format 1 retains one straight RGBA8 plane and zero bytes 128..255. Format 2 is
accepted only in schema 3. Width/height describe the logical viewport, row pitch
is still width×4, and payload bytes must equal width×height×12. Three contiguous
planes, each width×height×4 bytes, are published atomically. The default
layout has a top-left origin and the following plane order.

1. Hands, HUD and screen overlay, straight RGBA8.
2. Minecraft world models/outlines, straight RGBA8.
3. World OpenGL depth, IEEE754 little-endian float32 in [0,1].

In this default layout the native worker premultiplies each colour plane.
Depth bytes remain unchanged; NaN, infinity and values outside [0,1] terminate
the channel. Depth is never treated as color or alpha, including in the
standalone receiver's nontransparent-frame checks. Uploading the three planes
as an atlas does not change the viewport dimensions used for fitting or input.

Format 2 framed headers carry the camera that rendered those same planes:

| Offset | Type | Value |
|---|---|---|
| 128 | u64 | Camera sample Unix UTC milliseconds; 0 disables native depth comparison |
| 136 | float32×3 | Native KCD camera position |
| 148 | float32×3 | Native camera forward direction |
| 160 | float32×3 | Native camera up direction |
| 172 | float32 | Vertical field of view in radians |
| 176 | float32 | Guest projection near plane (currently 0.05) |
| 180 | float32 | Guest projection far plane (currently 512) |
| 184 | u32 | 0 for a single view, 1 for surround |
| 188 | 4 bytes | Zero, `MCV1` for render orientation, or `MCV2` for orientation and raw bottom-up layers |
| 192 | 4 bytes | Zero or ASCII `MCP1` for adaptive surround tiles |
| 196..245 | 5 × 10 bytes | Ordered panel records with `MCP1`, otherwise zero |
| 246..255 | bytes | Zero |

Surround and orientation feedback each require a timestamped 1280×720
camera. They can be enabled independently. A fixed surround image has
560 main rows, then five contiguous 256×160 tiles in right, left, back,
up, down order. `MCP1` requires surround. Each populated record contains
five u16 fields giving face (1–5 in that same order), left, bottom, right
and top. The last four are edges in 1/1024 units from the lower left of
the complete face. Rectangles must have positive extent inside [0,1024]
and cannot overlap on the same face. Unused records are entirely zero
and may occur only at the end. With five empty records all 720 rows
belong to the main camera. With any occupied record the last 160 rows
are the tile strip. Tiles carry world colour and corresponding depth.
Overlay dimensions, payload length, camera origin and lens remain unchanged.

For connected Play, a timestamped 1280×720 surround frame may use `MCV2`.
It keeps the same plane order, but each plane contains OpenGL rows from
bottom to top. Both colour planes have premultiplied RGBA8 values. During
the private snapshot the consumer reverses each plane's row order and
clamps each RGB channel to alpha, including hidden RGB at zero alpha.
The resulting bytes equal the straight-alpha round trip for all 65,536
channel/alpha pairs. Depth bits are copied intact and validated before
use. Never infer this layout from a previous frame. Old consumers reject
the marker. The v6 input header still uses `MCV1` for its reply.

For layered gameplay the producer can create an auto-reset event named
`Local\MineComeHudFrameReady_<run>` before publishing its ready receipt.
Signal it only after releasing the frame mutex. The consumer opens it
for synchronization only. It can skip a polling delay, never replace a
mutex, authorize a frame or extend any lease. A redundant wake costs
one ordinary wait. Missing events use the existing polling path.

Vectors and lens values must be finite. Forward/up must be unit length within
0.01 squared-length tolerance, and their dot product must be within 0.05 of
zero. Vertical FOV is strictly between 0.05 and π−0.05; near is positive and far
greater than near. A nonzero camera timestamp must be no later than capture+50ms
and no older than capture−1000ms. Timestamp 0 permits standalone fixtures. If
there is no fresh world view, it also permits the explicit overlay-only sentinel:
position, forward, up and FOV all zero, with finite positive near and far greater
than near; the world plane is transparent and depth is 1. A partial zero camera
or a timestamped zero camera is invalid. Timestamp 0 does not authorize native
depth comparison; the compositor must separately
validate current host projection/camera agreement before clipping world pixels.

Waiting and closed-before-first-frame format 2 headers keep bytes 128..255 zero.
Closure after a frame repeats its complete camera and lens fields, with only
state changed; its old capture timestamp still does not refresh the channel.
Changing format, dimensions or immutable identity cannot renew or reconnect it.

### Gameplay pose and camera snapshots

The host and guest exchange bounded UTF-8 JSON snapshots alongside the
image stream. WorldBlocks uses two local Windows mappings in a normal
session. `-FileBridge` selects atomic file replacement before launch.
A run never switches transport while connected. Both modes leave final
JSON snapshots in the session directory.

The host creates both mappings, one mutex per mapping and separate
auto-reset events for the camera consumers. Each name ends with the
32 lowercase hexadecimal run ID. The mutex appends `_lock` to that name.
All offsets and capacities below are in bytes.

| Mapping prefix | Magic | Payload at 16 | Payload at 4112 |
| --- | --- | --- | --- |
| `Local\MineComeMotionV1_` | MCP1 | guest pose, up to 20480 | part of pose space |
| `Local\MineComeCameraV1_` | MCC1 | host aim, up to 4096 | host view, up to 4096 |

The 16-byte header holds four little-endian 32-bit words in order. They
are the ASCII magic, committed generation, first payload length and second
payload length (zero for motion). Generation zero means empty. The writer
holds its mutex while copying bytes and lengths and increments generation
last. Readers hold the same mutex only long enough to validate the header
and copy new bytes. Generations cannot go backwards or exceed 10,000,000.
Repeated generations never extend a lease. A new generation may replace
unread samples. Identity and age come from the JSON.

After committing both camera payloads the host signals the camera name
with suffixes `_aim` and `_view`. Each reader also polls after a bounded
wait. A new stride wakes the host via `Local\MineComeFirstStride_<run>`
after a successful commit. A newer unsent pose inherits a pending wake
without inheriting any older coordinates or time. Continuing level steps
on the mapped transport use a separate auto-reset event, the pose mapping
name plus `_walk`. The newest unsent pose can cancel this optional hint.
Only an idle host with at least 10 ms left in its current view interval
can take the early wake. Normal reads drain the hint. A pending camera,
cancellation and first steps take priority. Events only prompt a read.
They never grant input, movement or camera authority.

`gameplay-pose.json` keeps schema 1 and kind
`minecome_gameplay_pose_v1`: `run`, `world_id`, `target_pid`, string
`target_start_filetime`, `patch_run`, `patch_sha256`, `seq`, `utc_ms`, `source_ms`
and native-coordinate feet `position`. WorldBlocks additionally **requires**
numeric `perspective_request` 0/1/2 (first/back/front) and `camera_collision`;
legacy poses reject these extra fields. Identity, exact keys, finite bounds, monotonic sequence/source time
and the 250 ms freshness limit remain enforced. A duplicate or stale pose cannot
renew a camera request. F5 requests a view. Only an actual KCD camera
readback commits that change.

Flight adds the measured `eyeHeight` and `gliding` fields. Flight with
WorldBlocks can also send the optional literal `falling: true` for an
ordinary airborne player under gravity. Omit it in glides and lifecycle
packets. Only downward displacement on the fall and its landing may use
the 80 m/s vertical limit. Horizontal movement retains its normal cap.
At most one unused 50 ms interval can cover clumped server observations.
This cannot accumulate through a long pause or transfer across a respawn.
The initial small step from rest may publish on accepted server movement
before the regular end-of-tick observation. Both share the same monotonic
sequence, clock and ownership checks.

`camera_collision` has exactly `generation`, `complete`, `origin` and `boxes`.
The positive integer generation changes whenever geometry or availability changes;
one generation must never name different data. The base origin is
`(centerX, centerY, centerZ - 64)`. The server extracts actual
`getCameraCollisionShape` (vanilla VISUAL) boxes for confirmed owned blocks.
Explore limits collision sampling to centres within 16 m on both horizontal
axes of the authoritative player. For a distant build outside the signed grid,
each overflowing horizontal component of the origin moves by a multiple of
1,024 m. The vertical anchor stays fixed. Geometry, translated coordinates
and the relationship to the player are rechecked. Changing the offset alone
advances the generation. A distant unloaded chunk retains block ownership.
Each box uses six signed 16-bit integers in sixteenths of a Minecraft block,
encoded as 24 lowercase hex characters: min X/Y/Z, max X/Y/Z. Boxes are sorted,
deduplicated, nondegenerate and at most two metres per axis. There are at most
512 boxes. Unsupported/incomplete geometry produces `complete=false` and an
empty string; it is never truncated. Empty complete geometry means clear space.
WorldBlocks pose files allow 20 KiB; legacy poses keep their 4 KiB bound.

The host sends at most 32 boxes per console statement, within the existing
2,000-character encoded URL limit. Native code stages ordered chunks and commits
only a complete generation. Every pose names its required generation. Missing,
incomplete or mismatched geometry collapses the orbit to the eye; it cannot reuse
an older clear path. A native-frame swept camera volume clips the current head
direction against the committed boxes (0.12m radius and 0.03m clearance), then
takes the nearer result from Minecraft geometry and native scene raycasts.
Movement/geometry publication never changes the player's eye interaction reach.

WorldBlocks publishes `gameplay-aim.json` with schema 3 and kind
`minecome_gameplay_aim_v3`. It repeats the run/world/patch/target identity, `seq`
and original capture `utc_ms`, then carries:

| Fields | Meaning |
|---|---|
| `origin`, `direction` | Player-eye interaction ray, independent of camera displacement |
| `range`, `known`, `distance`, `terrain_hit` | Native obstruction result; range remains at most 4.5 |
| `camera_origin`, `camera_direction`, `camera_up`, `vertical_fov` | Actual native render camera and vertical FOV in radians |
| `perspective` | Native acknowledgement: 0 first person, 1 back, 2 front |

The guest admits rendering and interaction together from one fresh sample.
Block reach and native occlusion use the eye ray; world/Steve rendering and format 2
camera metadata use the render camera. Displacement therefore does not extend
reach. Exact keys/types, identity, sequence, unit/orthogonal basis and FOV are
validated. Camera-to-eye separation is at most 4 metres; perspective 0 also
requires matching origins within 0.1 metres and aligned directions. Aim schema 1
remains the legacy ray format; schema 2 is accepted as first-person view data,
but cannot acknowledge third person. These file schemas do not change the image
mapping layout or input ABI. Third-person selection also checks the segment from
the render camera to the eye-ray hit against owned blocks' actual outline shapes.
This rejects a hidden target without extending eye reach or treating slab/fence
gaps as full cubes. Orbit collision uses the separate VISUAL geometry above.
Native acceptance and remaining limits are recorded in `docs/PROGRESS.md`.

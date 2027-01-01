// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.Collections.Generic;
using System.Text.Json;
using System.Management.Automation;
using static MineCome.Probes.SnapshotValue;
namespace MineCome.Probes {
    // Positions, projectiles and camera snapshots use bounded JSON objects,
    // finite numbers, Booleans and strings. Preserve the original types:
    // PowerShell must never coerce a quoted value into a control flag.
    static class SnapshotValue {
        internal static object Scalar(JsonElement item) => item.ValueKind switch {
            JsonValueKind.String => item.GetString(),
            JsonValueKind.True => true,
            JsonValueKind.False => false,
            JsonValueKind.Null => null,
            JsonValueKind.Number when item.TryGetInt64(out var n) => n,
            JsonValueKind.Number when item.TryGetDouble(out var d) && double.IsFinite(d) => d,
            _ => throw new FormatException("Invalid gameplay scalar.")
        };
        internal static double Number(JsonElement value) {
            if (value.ValueKind != JsonValueKind.Number || !value.TryGetDouble(out var n) || !double.IsFinite(n))
                throw new FormatException("Expected finite gameplay packet number.");
            return n;
        }
        internal static long Integer(JsonElement value, long low, long high) {
            // JSON accepts 1.0 and 1e0. Parse the token directly as an
            // integer so a tiny nonzero value cannot round to a zero token,
            // or a fractional sequence to its adjacent integer.
            if (value.ValueKind != JsonValueKind.Number ||
                (!value.TryGetInt64(out var n) && !long.TryParse(value.GetRawText(),
                    System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out n)) ||
                n < low || n > high)
                throw new FormatException("Invalid gameplay packet integer.");
            return n;
        }
        internal static string Text(JsonElement value) {
            if (value.ValueKind != JsonValueKind.String) throw new FormatException("Expected gameplay packet string.");
            return value.GetString();
        }
        internal static bool Flag(JsonElement value) => value.ValueKind switch {
            JsonValueKind.True => true, JsonValueKind.False => false,
            _ => throw new FormatException("Expected gameplay packet Boolean.")
        };
        internal static object Property(PSObject value, string name) {
            object member = value.Properties[name]?.Value;
            return member is PSObject wrapped ? wrapped.BaseObject : member;
        }
        internal static double HostNumber(PSObject value, string name) {
            object member = Property(value, name);
            if (member is sbyte or byte or short or ushort or int or uint or long or ulong or float or double or decimal) {
                double n = Convert.ToDouble(member, System.Globalization.CultureInfo.InvariantCulture);
                if (double.IsFinite(n)) return n;
            }
            throw new FormatException("Expected finite host number for " + name + ".");
        }
        // A duplicate escaped property must fail before PowerShell can fold it.
        internal static int Count(JsonElement element) {
            if (element.ValueKind != JsonValueKind.Object) throw new FormatException("Expected gameplay packet object.");
            var fields = new HashSet<string>(StringComparer.Ordinal);
            foreach (var property in element.EnumerateObject())
                if (!fields.Add(property.Name)) throw new FormatException("Gameplay packet contains duplicate fields.");
            return fields.Count;
        }
        internal static (double X, double Y, double Z) Point(JsonElement point) {
            if (Count(point) != 3) throw new FormatException("Gameplay position fields differ.");
            return (Number(point.GetProperty("x")), Number(point.GetProperty("y")), Number(point.GetProperty("z")));
        }
        // Requests have already been checked field by field. Native replies
        // come from either SaveXML or the log. Validate their keys before
        // PowerShell can fold duplicates and preserve nested arrays and nulls.
        internal static object Copy(JsonElement node, bool combat = false) {
            if (node.ValueKind == JsonValueKind.Array) {
                var array = new object[node.GetArrayLength()];
                int i = 0;
                foreach (var item in node.EnumerateArray()) array[i++] = Copy(item, combat);
                return array;
            }
            if (node.ValueKind != JsonValueKind.Object) return Scalar(node);
            var result = new PSObject();
            var names = combat ? new HashSet<string>(StringComparer.Ordinal) : null;
            foreach (var entry in node.EnumerateObject()) {
                var name = entry.Name;
                if (combat) {
                    if (name.Length == 0 || !names.Add(name)) throw new FormatException("Empty or duplicate combat reply field.");
                    foreach (char c in name)
                        if ((c < 'a' || c > 'z') && c != '_' && (c < '0' || c > '9'))
                            throw new FormatException("Invalid combat reply field.");
                }
                // Don't let a fractional sequence or token silently round
                // to a valid integer during conversion to double.
                var value = combat && entry.Value.ValueKind == JsonValueKind.Number &&
                        name is "schema" or "seq" or "segment" or "token" or "actor_token" or "talk_token" or "hit_ack" or "prepare_seq"
                    ? Integer(entry.Value, 0, long.MaxValue) : Copy(entry.Value, combat);
                result.Properties.Add(new PSNoteProperty(name, value));
            }
            return result;
        }
        internal static void CheckIdentity(JsonElement root, PSObject identity, string kind) {
            Integer(root.GetProperty("schema"), 1, 1);
            if (Text(root.GetProperty("kind")) != kind ||
                Text(root.GetProperty("run")) != Property(identity, "Run") as string ||
                Text(root.GetProperty("world_id")) != Property(identity, "WorldId") as string ||
                Integer(root.GetProperty("target_pid"), 1, int.MaxValue) != HostNumber(identity, "Pid") ||
                Text(root.GetProperty("target_start_filetime")) != Property(identity, "Start") as string ||
                Text(root.GetProperty("patch_run")) != Property(identity, "PatchRun") as string ||
                Text(root.GetProperty("patch_sha256")) != Property(identity, "PatchHash") as string)
                throw new FormatException("Gameplay packet identity differs.");
        }
    }
    public sealed class CameraGeometry {
        // Cache only immutable local box extents. The camera origin, pose,
        // coverage, completeness and generation must still be checked on
        // every submission. Equal lengths or generations are insufficient.
        internal readonly string Packed;
        readonly int minX, minZ, maxX, maxZ;
        readonly bool heightValid;
        CameraGeometry(string text, int x0, int z0, int x1, int z1, bool heights) {
            Packed = text;
            minX = x0; minZ = z0; maxX = x1; maxZ = z1; heightValid = heights;
        }
        public static bool ValidBoxes(string packed) => Parse(packed) != null;
        internal static CameraGeometry Parse(string packed) {
            if (packed == null || packed.Length > 512 * 24 || packed.Length % 24 != 0) return null;
            bool heightValid = true;
            int minX = int.MaxValue, minZ = int.MaxValue, maxX = int.MinValue, maxZ = int.MinValue;
            Span<int> coord = stackalloc int[6];
            for (int i = 0; i < packed.Length; i += 24) {
                for (int j = 0; j < 6; j++) {
                    int value = 0;
                    for (int n = 0; n < 4; n++) {
                        char c = packed[i + j * 4 + n];
                        int digit = c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : -1;
                        if (digit < 0) return null;
                        value = (value << 4) | digit;
                    }
                    coord[j] = unchecked((short)value);
                    if (j >= 3 && (coord[j] <= coord[j - 3] || coord[j] - coord[j - 3] > 32)) return null;
                }
                heightValid &= coord[1] >= -56 * 16 && coord[4] <= 316 * 16;
                minX = Math.Min(minX, coord[0]); minZ = Math.Min(minZ, coord[2]);
                maxX = Math.Max(maxX, coord[3]); maxZ = Math.Max(maxZ, coord[5]);
            }
            return new CameraGeometry(packed, minX, minZ, maxX, maxZ, heightValid);
        }
        static double CameraOffset(double low, double high) =>
            low >= -2048 && high < 2048 ? 0 : Math.Floor(low / 1024 + .5) * 1024;
        internal bool Supports(double baseX, double baseY, double originX, double originY, double playerX, double playerY) {
            double dx = Math.Round((originX - baseX) / 1024) * 1024;
            double dz = Math.Round((baseY - originY) / 1024) * 1024;
            if (!heightValid || Math.Abs(dx) > 8192 || Math.Abs(dz) > 8192 ||
                originX != baseX + dx || originY != baseY - dz) return false;
            if (Packed.Length == 0) return dx == 0 && dz == 0;
            // All bounds above are ordered. Checking both global extrema
            // covers every endpoint. Native Y reverses Minecraft Z.
            double x0 = dx + minX / 16.0, x1 = dx + maxX / 16.0;
            double z0 = dz + minZ / 16.0, z1 = dz + maxZ / 16.0;
            double px = playerX - baseX, pz = baseY - playerY;
            return x0 >= -8196 && x1 <= 8196 && z0 >= -8196 && z1 <= 8196 &&
                Math.Abs(x0 - px) <= 32 && Math.Abs(x1 - px) <= 32 &&
                Math.Abs(z0 - pz) <= 32 && Math.Abs(z1 - pz) <= 32 &&
                dx == CameraOffset(x0, x1) && dz == CameraOffset(z0, z1);
        }
    }
    // The engine writes incidental diagnostics (including ambient NPC speech)
    // in mixed encodings. Only MineCome records have a UTF-8 contract. Never
    // replace bytes in a receipt, promote an embedded prefix, or consume a tail.
    public static class GameplayReceiptLog {
        static readonly System.Text.UTF8Encoding Utf8 = new(false, true);
        static readonly byte[] Marker = System.Text.Encoding.ASCII.GetBytes("[MineComeGameplay");
        public static string Decode(byte[] bytes, int complete) {
            ReadOnlySpan<byte> data = bytes.AsSpan(0, complete);
            if (data.IsEmpty) return string.Empty;
            if (data[^1] != (byte)'\n') throw new FormatException("Unterminated gameplay log batch.");
            if (data.IndexOf(Marker) < 0) return string.Empty;
            try { return Utf8.GetString(data); }
            catch (System.Text.DecoderFallbackException) {
                var records = new System.Text.StringBuilder();
                while (!data.IsEmpty) {
                    int next = data.IndexOf((byte)'\n') + 1;
                    var line = data.Slice(0, next);
                    if (line.IndexOf(Marker) >= 0) records.Append(Utf8.GetString(line));
                    data = data.Slice(next);
                }
                return records.ToString();
            }
        }
    }
    // Combat heartbeats run on the camera worker even while the player
    // is just walking. Avoid two JSON parsers for the scalar, idle case.
    // Hit and burn packets still require the full action validators.
    public static class GameplayCombatFields {
        public static PSObject TryReadIdle(JsonElement root, PSObject identity, long now) {
            // Both idle and attack packets pass here before PowerShell can
            // round a non-integer. Helmet, chest, legs, boots. Only helmets
            // can carry material 7 (turtle). No item metadata crosses over.
            bool dressed = root.TryGetProperty("outfit", out var outfit);
            if (dressed && (outfit.ValueKind != JsonValueKind.Number ||
                !outfit.TryGetInt32(out int code) || code < 1 || code > 7666 ||
                code / 100 % 10 > 6 || code / 10 % 10 > 6 || code % 10 > 6))
                throw new FormatException("Invalid armour profile.");
            if (root.GetProperty("hit").ValueKind != JsonValueKind.Null ||
                root.TryGetProperty("burn", out _)) return null;
            bool creative = root.TryGetProperty("creative", out var flag);
            if (Count(root) != 12 + (creative ? 1 : 0) + (dressed ? 1 : 0) || (creative && flag.ValueKind != JsonValueKind.True))
                throw new FormatException("Combat heartbeat fields differ.");
            CheckIdentity(root, identity, "minecome_gameplay_combat_guest_v1");
            Integer(root.GetProperty("seq"), 1, 10000000);
            Integer(root.GetProperty("utc_ms"), 1, checked(now + 50));
            Integer(root.GetProperty("hurt_ack"), 0, 10000000);
            return (PSObject)Copy(root);
        }
    }
    public static class GameplayPoseFields {
        static readonly System.Text.UTF8Encoding Utf8 = new(false, true);
        // One handle owns the length and the contents, even across replacement.
        public static string Snapshot(string path, int maximum, string previous = null) {
            if (maximum < 2 || maximum > 20480) throw new ArgumentOutOfRangeException(nameof(maximum));
            using var handle = System.IO.File.OpenHandle(path, System.IO.FileMode.Open, System.IO.FileAccess.Read,
                System.IO.FileShare.ReadWrite | System.IO.FileShare.Delete);
            long length = System.IO.RandomAccess.GetLength(handle);
            if (length < 2 || length > maximum) throw new System.IO.InvalidDataException("Gameplay pose exceeds its byte bound.");
            // Include the overflow probe in the same read. The single file
            // handle still pins the snapshot across atomic replacements.
            Span<byte> bytes = stackalloc byte[(int)length + 1];
            int used = System.IO.RandomAccess.Read(handle, bytes, 0);
            if (used != length) throw new System.IO.InvalidDataException("Gameplay pose changed size.");
            // Avoid allocating another JSON string only if the full, strictly
            // decoded value equals the previous one. All caller-side identity,
            // sequence, bounds and time checks are unchanged.
            if (previous != null && previous.Length == used) {
                char[] rented = null;
                Span<char> decoded = used <= 4096 ? stackalloc char[used] :
                    (rented = System.Buffers.ArrayPool<char>.Shared.Rent(used));
                try {
                    int count = Utf8.GetChars(bytes.Slice(0, used), decoded);
                    var value = decoded.Slice(0, count);
                    return value.SequenceEqual(previous.AsSpan()) ? previous : new string(value);
                } finally {
                    if (rented != null) System.Buffers.ArrayPool<char>.Shared.Return(rented);
                }
            }
            return Utf8.GetString(bytes.Slice(0, used));
        }
        static CameraGeometry CheckCamera(JsonElement camera, PSObject identity, double x, double y,
                CameraGeometry previous) {
            if (Count(camera) != 4) throw new FormatException("Gameplay camera collision fields differ.");
            Integer(camera.GetProperty("generation"), 1, 10000000);
            var boxes = camera.GetProperty("boxes");
            var geometry = previous != null && boxes.ValueEquals(previous.Packed)
                ? previous : CameraGeometry.Parse(Text(boxes));
            if (geometry == null) throw new FormatException("Invalid camera collision box.");
            bool complete = Flag(camera.GetProperty("complete"));
            var origin = Point(camera.GetProperty("origin"));
            var start = identity.Properties["CameraOrigin"]?.Value as PSObject ??
                throw new FormatException("Missing camera collision origin.");
            double bx = HostNumber(start, "x"), by = HostNumber(start, "y"), bz = HostNumber(start, "z");
            bool explore = Property(identity, "ExploreCamera") is true;
            if ((!complete && geometry.Packed.Length != 0) || Math.Abs(bx) >= 10000000 || Math.Abs(by) >= 10000000 ||
                Math.Abs(bz) >= 10000000 || Math.Abs(origin.X) >= 10000000 || Math.Abs(origin.Y) >= 10000000 ||
                bz != origin.Z || (!explore && (bx != origin.X || by != origin.Y)))
                throw new FormatException("Invalid camera collision origin or completeness.");
            if (explore && !geometry.Supports(bx, by, origin.X, origin.Y, x, y))
                throw new FormatException("Invalid gameplay camera collision bounds.");
            return geometry;
        }
        // Materialize the same case-checked document the validators read.
        // Preserve optional-property presence and the PSObject shape used
        // by terrain, lifecycle and camera collision processing.
        static PSObject ToPose(JsonElement node, CameraGeometry geometry) {
            var result = new PSObject();
            foreach (var property in node.EnumerateObject()) {
                string name = property.Name;
                object value = name == "boxes" ? geometry.Packed :
                    property.Value.ValueKind == JsonValueKind.Object ? ToPose(property.Value, geometry)
                    : SnapshotValue.Scalar(property.Value);
                result.Properties.Add(new PSNoteProperty(name, value));
            }
            return result;
        }
        public static PSObject Read(string json, PSObject identity, PSObject bounds, long lastSequence,
                double lastSource, long now, bool worldBlocks, bool flight, System.Collections.IDictionary memo) {
            using var document = JsonDocument.Parse(json, new JsonDocumentOptions { MaxDepth = 6 });
            var root = document.RootElement;
            int fields = Count(root), expected = 12;
            CheckIdentity(root, identity, "minecome_gameplay_pose_v1");
            var pos = Point(root.GetProperty("position"));
            long sequence = Integer(root.GetProperty("seq"), 1, 10000000);
            long utc = Integer(root.GetProperty("utc_ms"), 1, now + 50);
            double source = Number(root.GetProperty("source_ms"));
            if (source < 0 || source > 86400000) throw new FormatException("Invalid gameplay source clock.");

            long perspective = 0;
            CameraGeometry geometry = null;
            if (worldBlocks) {
                perspective = Integer(root.GetProperty("perspective_request"), 0, 2);
                geometry = CheckCamera(root.GetProperty("camera_collision"), identity, pos.X, pos.Y,
                    memo?["Geometry"] as CameraGeometry);
                expected += 2;
            }
            bool hasGlide = root.TryGetProperty("gliding", out var glide);
            bool hasHeight = root.TryGetProperty("eyeHeight", out var eye);
            bool gliding = hasGlide && Flag(glide);
            double height = hasHeight ? Number(eye) : 1.62;
            if (hasGlide) expected++;
            if (hasHeight) expected++;
            if (height < .35 || height > 1.7 || (gliding && ((!worldBlocks && !flight) || Math.Abs(height - .4) > .0001)))
                throw new FormatException("Invalid gliding mode or eye height.");

            // Lifecycle names become Lua literals. Compare ordinal strings,
            // including embedded nulls, and allow a previous pose only on arrival.
            bool transition = root.TryGetProperty("lifecycle", out var phase);
            if (transition) {
                string kind = Text(phase);
                if (!worldBlocks || !(kind is "dead" or "respawn" or "depart" or "arrive") ||
                    (gliding && (kind is "depart" or "arrive")))
                    throw new FormatException("Invalid gameplay lifecycle phase.");
                Integer(root.GetProperty("respawn_epoch"), 1, 10000000);
                expected += 2;
                if (kind is "respawn" or "arrive") {
                    var before = Point(root.GetProperty("respawn_from"));
                    if (Math.Abs(before.X) >= 10000000 || Math.Abs(before.Y) >= 10000000 || Math.Abs(before.Z) >= 10000000)
                        throw new FormatException("Invalid previous target.");
                    expected++;
                }
            }
            bool falling = root.TryGetProperty("falling", out var fall);
            if (falling) {
                if (!worldBlocks || !Flag(fall) || gliding || transition)
                    throw new FormatException("Incompatible falling pose.");
                expected++;
            }
            // The launch may precede the spin pose. Require the actual eye
            // height throughout the transition, without inferring a glide.
            bool riptide = root.TryGetProperty("riptide", out var spin);
            if (riptide) {
                if (!worldBlocks || !flight || !Flag(spin) || !hasGlide || gliding || !hasHeight || falling || transition)
                    throw new FormatException("Incompatible Riptide pose.");
                expected++;
            }
            bool minecart = root.TryGetProperty("minecart", out var cart);
            bool horse = root.TryGetProperty("horse", out var riding);
            bool boat = root.TryGetProperty("boat", out var sailing);
            int mounts = (minecart ? 1 : 0) + (horse ? 1 : 0) + (boat ? 1 : 0);
            if (mounts != 0) {
                if (!worldBlocks || !flight || mounts != 1 || !Flag(minecart ? cart : horse ? riding : sailing) ||
                    !hasGlide || gliding || !hasHeight || falling || transition || riptide)
                    throw new FormatException("Incompatible mounted pose.");
                expected++;
            }
            bool rise = root.TryGetProperty("terrain_rise", out var supported);
            if (rise) {
                if (!worldBlocks || !flight || !Flag(supported) || !hasGlide || gliding || !hasHeight ||
                    falling || transition || riptide || mounts != 0)
                    throw new FormatException("Invalid terrain rise.");
                expected++;
            }
            bool flying = root.TryGetProperty("flying", out var hover);
            if (flying) {
                if (!worldBlocks || !flight || !Flag(hover) || !hasGlide || gliding || !hasHeight ||
                    rise || falling || transition || riptide || mounts != 0)
                    throw new FormatException("Incompatible Creative flight.");
                expected++;
            }
            if (root.TryGetProperty("grounded_start", out var start)) {
                if (!worldBlocks || !Flag(start) || perspective != 0 || !hasGlide || gliding || !hasHeight ||
                    Math.Abs(height - 1.62) >= .0001 || flying || rise || falling || transition || riptide || mounts != 0)
                    throw new FormatException("Invalid grounded first step.");
                expected++;
            }
            // Every expected member was read above using exact names. The count
            // additionally forbids unknown members and legacy profile extensions.
            if (fields != expected) throw new FormatException("Gameplay pose field set differs.");
            if (pos.X < HostNumber(bounds, "MinX") || pos.X > HostNumber(bounds, "MaxX") ||
                pos.Y < HostNumber(bounds, "MinY") || pos.Y > HostNumber(bounds, "MaxY") ||
                pos.Z < HostNumber(bounds, "MinZ") || pos.Z > HostNumber(bounds, "MaxZ"))
                throw new FormatException("Gameplay pose leaves captured coverage.");
            if (sequence < lastSequence || (sequence > lastSequence && source <= lastSource))
                throw new FormatException("Gameplay pose sequence/source clock regressed.");
            if (sequence == lastSequence || now - utc > 250) return null;

            var result = ToPose(root, geometry);
            if (memo != null && geometry != null) memo["Geometry"] = geometry;
            if (!hasGlide) result.Properties.Add(new PSNoteProperty("gliding", false));
            if (!hasHeight) result.Properties.Add(new PSNoteProperty("eyeHeight", 1.62));
            return result;
        }
    }
    // The projectile lane uses the same exact-name and scalar rules as
    // movement. Parse once per transport packet, including an entire volley.
    // Only an exact, validated shape is projected into a detached PSObject.
    public static class GameplayProjectileFields {
        static long ReplyInteger(PSObject value, string name, long min, long max) {
            double n = HostNumber(value, name);
            if (n < min || n > max || Math.Truncate(n) != n ||
                (Property(value, name) is decimal d && decimal.Truncate(d) != d))
                throw new FormatException("Invalid projectile " + name + ".");
            return (long)n;
        }
        // Even a repeated or stopped request must have the original
        // typed header before consulting replay or abandonment state.
        public static void CheckHeader(PSObject row, string run) {
            ReplyInteger(row, "schema", 1, 1);
            ReplyInteger(row, "seq", 1, 10000000);
            ReplyInteger(row, "segment", 1, 4096);
            if (Property(row, "run") is not string id || id != run ||
                Property(row, "event") is not string || Property(row, "projectile") is not string ||
                row.Properties["profile"] != null || row.Properties["motion"] != null)
                throw new FormatException("Projectile acknowledgement identity differs.");
        }
        static readonly HashSet<string> ReplyFields = new(StringComparer.Ordinal) {
            "schema","run","event","active","seq","projectile","segment","result","reason","actor_token",
            "contact","normal","actor","before","after"
        };
        public static void CheckReplyFields(PSObject row, bool batch, bool trace) {
            ReplyInteger(row, "actor_token", 0, 10000000);
            int required = 0;
            bool extra = false;
            foreach (var field in row.Properties) {
                // A PSObject cannot contain two properties with the same
                // name. The XML and log decoders check before object creation.
                if (ReplyFields.Contains(field.Name)) { required++; continue; }
                if (field.Name is "timers_cancelled" or "lock_policy_active" or "lock_policy_restored" or "hit_ack")
                    continue;
                if (batch && field.Name == (trace ? "contacts" : "outcomes")) { extra = true; continue; }
                throw new FormatException("Unexpected projectile reply field.");
            }
            if (required != ReplyFields.Count || batch != extra)
                throw new FormatException("Missing projectile reply fields.");
        }
        static (double X, double Y, double Z) Position(JsonElement node) {
            var p = Point(node);
            if (Math.Abs(p.X) >= 10000000 || Math.Abs(p.Y) >= 10000000 || Math.Abs(p.Z) >= 10000000)
                throw new FormatException("Projectile point invalid.");
            return p;
        }
        // The request endpoints have already passed ReadMember. Recheck
        // every returned point, including rejected shots, without allowing
        // PowerShell's arithmetic operators to coerce strings or Booleans.
        static (double X, double Y, double Z) HostPoint(PSObject point) {
            if (point == null) throw new FormatException("Missing projectile point.");
            int axes = 0;
            foreach (var p in point.Properties)
                axes |= p.Name switch { "x" => 1, "y" => 2, "z" => 4, _ => 8 };
            if (axes != 7) throw new FormatException("Unexpected projectile point fields.");
            double x = HostNumber(point, "x"), y = HostNumber(point, "y"), z = HostNumber(point, "z");
            if (Math.Abs(x) >= 10000000 || Math.Abs(y) >= 10000000 || Math.Abs(z) >= 10000000)
                throw new FormatException("Projectile point invalid.");
            return (x, y, z);
        }
        public static void CheckPoint(PSObject point) => HostPoint(point);

        static double Progress((double X, double Y, double Z) a, (double X, double Y, double Z) b,
                               (double X, double Y, double Z) p, bool actor) {
            var dx = b.X - a.X; var dy = b.Y - a.Y; var dz = b.Z - a.Z;
            double along = (p.X - a.X)*dx + (p.Y - a.Y)*dy + (p.Z - a.Z)*dz;
            double t = along / (dx*dx + dy*dy + dz*dz);
            if (!double.IsFinite(t) || t < -.01 || t > 1.01)
                throw new FormatException("Projectile contact leaves its segment.");
            // Piercing actor intersections lie on the ray. Allow only
            // endpoint float conversion and %.12g text rounding there.
            if (actor) t = Math.Clamp(t, 0, 1);
            static double Square(double value) => value * value;
            static double Rounding(double lo, double hi, double coord) =>
                Math.Max(Math.Abs((float)lo - lo), Math.Abs((float)hi - hi)) + 5.01e-12 * Math.Max(1, Math.Abs(coord));
            double off = Square(p.X - (a.X + t*dx)) + Square(p.Y - (a.Y + t*dy)) + Square(p.Z - (a.Z + t*dz));
            if (off > .0025 || (actor && off > Square(Rounding(a.X, b.X, p.X)) +
                    Square(Rounding(a.Y, b.Y, p.Y)) + Square(Rounding(a.Z, b.Z, p.Z))))
                throw new FormatException("Projectile contact is not on its segment.");
            return t;
        }
        public static double ActorProgress(PSObject from, PSObject to, PSObject point) =>
            Progress(HostPoint(from), HostPoint(to), HostPoint(point), true);

        public static double CheckContact(PSObject from, PSObject to, PSObject point, PSObject normal,
                                          string result, bool batch) {
            var p = HostPoint(point); var n = HostPoint(normal);
            if (Math.Abs(n.X) > 1.00001 || Math.Abs(n.Y) > 1.00001 || Math.Abs(n.Z) > 1.00001)
                throw new FormatException("Projectile normal invalid.");
            if (result == "rejected") return 0;
            var end = HostPoint(to);
            double t = Progress(HostPoint(from), end, p, false);
            double length = n.X*n.X + n.Y*n.Y + n.Z*n.Z;
            if (batch && result != "scenery") {
                // Applied Piercing batches echo the trace endpoint even
                // after a scenery hit. Console arguments can be binary32.
                static bool AtEnd(double coord, double target) {
                    double rounded = (float)target;
                    return coord == target || Math.Abs(coord - rounded) <= 5.01e-12 * Math.Abs(rounded);
                }
                if (n.X != 0 || n.Y != 0 || n.Z != 0 || !AtEnd(p.X, end.X) || !AtEnd(p.Y, end.Y) || !AtEnd(p.Z, end.Z))
                    throw new FormatException("Piercing endpoint differs.");
            } else if (result == "clear" ? Math.Abs(t - 1) > .01 || length > .00001 : Math.Abs(length - 1) > .05)
                throw new FormatException("Projectile contact normal or clear endpoint differs.");
            return t;
        }
        static string Projectile(JsonElement field) {
            string id = Text(field);
            if (id.Length != 32) throw new FormatException("Projectile ID length differs.");
            foreach (char c in id)
                if (c is not (>= '0' and <= '9' or >= 'a' and <= 'f'))
                    throw new FormatException("Invalid projectile ID.");
            return id;
        }
        static long Damage(JsonElement node, bool direct, bool target = false) {
            var actor = Integer(node.GetProperty("actor_token"), direct ? 1 : 0, direct ? 10000000 : 0);
            var damage = Number(node.GetProperty("damage_mc"));
            var fraction = Number(node.GetProperty("damage_fraction"));
            // Minecraft serializes Piercing damage as a float and its fraction as a double.
            if (direct ? damage <= 0 || damage > 1000 || fraction <= 0 || fraction > 50 ||
                    Math.Abs(damage / 20 - fraction) > (target ? 1e-7 * fraction : .00001)
                : damage != 0 || fraction != 0)
                throw new FormatException("Projectile damage fields differ.");
            return actor;
        }
        public static PSObject Read(string json, PSObject identity, long now) {
            using var document = JsonDocument.Parse(json, new JsonDocumentOptions { MaxDepth = 8 });
            return ReadMember(document.RootElement, identity, now);
        }
        public static PSObject ReadMember(JsonElement root, PSObject identity, long now) {
            if (Count(root) != 11) throw new FormatException("Projectile envelope fields differ.");
            CheckIdentity(root, identity, "minecome_gameplay_projectiles_guest_v1");
            Integer(root.GetProperty("seq"), 1, 10000000);
            Integer(root.GetProperty("utc_ms"), 1, checked(now + 50));
            var r = root.GetProperty("request");
            int fields = Count(r), expected = 8;
            bool trace = Text(r.GetProperty("operation")) switch {
                "trace" => true, "impact" => false,
                _ => throw new FormatException("Invalid projectile operation.")
            };
            string id = Projectile(r.GetProperty("projectile"));
            long segment = Integer(r.GetProperty("segment"), 1, 4096);
            var a = Position(r.GetProperty("from"));
            var b = Position(r.GetProperty("to"));
            double x = b.X - a.X, y = b.Y - a.Y, z = b.Z - a.Z;
            double lengthSquared = x*x + y*y + z*z;
            bool glide = r.TryGetProperty("profile", out var label) && Text(label) == "glide";
            if (lengthSquared <= 0 || lengthSquared > (glide ? 7.125*7.125 : 16.000001))
                throw new FormatException("Projectile segment length invalid.");

            bool piercing = false;
            if (r.TryGetProperty("profile", out var name)) {
                expected++;
                var profile = Text(name);
                piercing = profile is "pierce1" or "pierce2" or "pierce3" or "pierce4";
                if (piercing) {
                    if (!trace) {
                        expected++;
                        var targets = r.GetProperty("targets");
                        int count = targets.GetArrayLength();
                        if (count < 1 || count > 1 + (profile[6] - '0'))
                            throw new FormatException("Invalid Piercing target count.");
                        var seen = new HashSet<long>();
                        foreach (var target in targets.EnumerateArray())
                            if (Count(target) != 3 || !seen.Add(Damage(target, true, true)))
                                throw new FormatException("Invalid or repeated Piercing target.");
                    }
                } else if (glide) {
                    if (trace && segment == 1) {
                        expected++;
                        var m = Position(r.GetProperty("motion"));
                        double dx = x - m.X, dy = y - m.Y, dz = z - m.Z;
                        double launch = dx*dx + dy*dy + dz*dz;
                        if (m.X*m.X + m.Y*m.Y + m.Z*m.Z > 16.000001 ||
                                launch < .28*.28 || launch > 3.1*3.1)
                            throw new FormatException("Invalid gliding weapon launch.");
                    }
                } else if (!trace) {
                    throw new FormatException("Profile cannot send a direct impact.");
                } else if (profile == "rocket") {
                    // Yarn 1.21.1+build.3 CrossbowItem.getSpeed/shoot/createArrowEntity and
                    // FireworkRocketEntity.tick (runtime/evidence/latency-20261229).
                    // Full proposed 1.6 m step before clipping.
                    if (lengthSquared < 1.45*1.45 - 1e-8 || lengthSquared > 1.75*1.75 + 1e-8)
                        throw new FormatException("Crossbow rocket step outside speed bounds.");
                } else if (profile is "throw" or "experience" or "potion") {
                    if (r.TryGetProperty("motion", out var motion)) {
                        expected++;
                        var m = Position(motion);
                        if (segment != 1 || m.X*m.X + m.Y*m.Y > .160000001 || Math.Abs(m.Z) > .65)
                            throw new FormatException("Invalid projectile launch motion.");
                    }
                } else throw new FormatException("Invalid projectile trace profile.");
            }
            Damage(r, !trace && !piercing);
            if (r.TryGetProperty("retired", out var retired)) {
                expected++;
                if (!trace || segment != 1 || retired.GetArrayLength() is < 1 or > 16)
                    throw new FormatException("Expected a bounded retirement list on launch.");
                var seen = new HashSet<string>(StringComparer.Ordinal) { id };
                foreach (var old in retired.EnumerateArray())
                    if (!seen.Add(Projectile(old))) throw new FormatException("Invalid retired projectile ID.");
            }
            if (fields != expected) throw new FormatException("Projectile request fields differ.");
            return (PSObject)Copy(root);
        }
    }
    // A SaveXML reply can be mid-write. Parse the bounded document with
    // the same no-DTD rules for both early staging and the regular read.
    public static class GameplayCameraReply {
        static readonly System.Xml.XmlReaderSettings Settings = new() {
            DtdProcessing = System.Xml.DtdProcessing.Prohibit, XmlResolver = null,
            MaxCharactersInDocument = 16384
        };
        // The XML sample is bounded above. Decode only the scalar/object
        // grammar emitted by movement_session.lua, keeping numbers numeric.
        // A duplicate key must never replace an earlier identity or sequence.
        static Dictionary<string,object> Fields(JsonElement value) {
            if (value.ValueKind != JsonValueKind.Object)
                throw new FormatException("Expected gameplay camera object.");
            var fields = new Dictionary<string,object>(StringComparer.Ordinal);
            foreach (var field in value.EnumerateObject()) {
                string key = field.Name;
                if (key.Length == 0) throw new FormatException("Empty gameplay camera field.");
                foreach (char c in key) {
                    if (!(c >= 'a' && c <= 'z') && c != '_' && !(c >= '0' && c <= '9'))
                        throw new FormatException("Unexpected gameplay camera field.");
                }
                var item = field.Value;
                object result = item.ValueKind == JsonValueKind.Object ? Fields(item) : SnapshotValue.Scalar(item);
                if (!fields.TryAdd(key,result))
                    throw new FormatException("Duplicate gameplay camera field.");
            }
            return fields;
        }
        public static Dictionary<string,object> Decode(string payload) {
            if (string.IsNullOrEmpty(payload) || payload.Length > 4096)
                throw new FormatException("Invalid gameplay camera reply payload.");
            using var document = JsonDocument.Parse(payload, new JsonDocumentOptions { MaxDepth = 6 });
            return Fields(document.RootElement);
        }
        public static byte[] Encode(System.Collections.IDictionary fields) =>
            JsonSerializer.SerializeToUtf8Bytes(fields);
        static double WallNumber(object value) => value switch {
            long n => n,
            double d when double.IsFinite(d) => d,
            _ => throw new FormatException("Invalid gameplay wall number.")
        };
        static (double x,double y,double z) WallVector(object value) {
            if (value is not Dictionary<string,object> v || v.Count != 3 ||
                !v.TryGetValue("x",out var vx) || !v.TryGetValue("y",out var vy) || !v.TryGetValue("z",out var vz))
                throw new FormatException("Invalid gameplay wall vector.");
            double x=WallNumber(vx), y=WallNumber(vy), z=WallNumber(vz);
            if (Math.Abs(x*x+y*y+z*z-1)>.01) throw new FormatException("Expected unit gameplay wall vector.");
            return (x,y,z);
        }
        // Keep the native axes. Contact must oppose the eye ray, even when
        // the perspective camera is looking back towards the player.
        public static object CheckedWallNormal(Dictionary<string,object> aim,object direction) {
            var normal=aim["wall_normal"];
            var n=WallVector(normal);
            var d=WallVector(direction);
            double distance=WallNumber(aim["distance"]);
            if (aim["known"] is not true || aim["terrain_hit"] is not false || distance<.1 || distance>4.5 ||
                Math.Abs(n.z)>.2 || Math.Max(Math.Abs(n.x),Math.Abs(n.y))<.94 ||
                n.x*d.x+n.y*d.y+n.z*d.z>-.15)
                throw new FormatException("Invalid gameplay wall contact.");
            return normal;
        }
        // The direct channel carries both the look vector and the camera aim.
        // Bind them to the same immutable request. Publication is still gated
        // on the worker accepting the HTTP response and checking the game log.
        static long Sequence(object value) => value switch {
            long n when n>0 => n,
            double d when d>=1 && d<=9007199254740991d && d==Math.Truncate(d) => (long)d,
            _ => throw new FormatException("Invalid gameplay camera sequence.")
        };
        static long Check(Dictionary<string,object> receipt,string run,long limit) {
            if(Sequence(receipt["schema"])!=1||!(receipt["run"] is string id)||id!=run||
               !(receipt["event"] is string kind)||kind!="view")
                throw new FormatException("Gameplay camera reply identity differs.");
            long n=Sequence(receipt["seq"]);
            if(n>limit) throw new FormatException("Gameplay camera reply is ahead of request.");
            return n;
        }
        public static Dictionary<string,object> ReadCurrent(string path,string run,long sequence) {
            string raw=Read(path);
            if(raw==null) return null;
            var receipt=Decode(raw);
            return Check(receipt,run,sequence)==sequence?receipt:null;
        }

        public sealed class Frame {
            public byte[] AimBytes {get;}
            public byte[] ViewBytes {get;}
            internal Frame(byte[] aim,byte[] view) {AimBytes=aim;ViewBytes=view;}
        }
        public sealed class DirectCamera {
            readonly string run,world_id,patch_run,patch_sha256,target_start_filetime;
            readonly int target_pid;
            public DirectCamera(string run,string world,string patch,string hash,int pid,string start) {
                this.run=run;world_id=world;patch_run=patch;patch_sha256=hash;
                target_pid=pid;target_start_filetime=start;
            }
            public Frame Pack(Dictionary<string,object> r,long seq,long utc_ms) {
                if(Check(r,run,seq)!=seq||utc_ms<=0)
                    throw new FormatException("Stale gameplay camera frame.");
                var aim=(Dictionary<string,object>)r["aim"];
                // Do not allocate a second container or emit a null field on ordinary frames.
                var a=aim.ContainsKey("wall_normal") ? JsonSerializer.SerializeToUtf8Bytes(new{
                    schema=3,kind="minecome_gameplay_aim_v3",run,world_id,patch_run,patch_sha256,
                    target_pid,target_start_filetime,seq,utc_ms,origin=r["eye"],direction=r["aim_direction"],
                    range=aim["range"],known=aim["known"],distance=aim["distance"],terrain_hit=aim["terrain_hit"],
                    camera_origin=r["camera"],camera_direction=r["camera_forward"],camera_up=r["camera_up"],
                    vertical_fov=r["fov"],perspective=r["perspective"],wall_normal=CheckedWallNormal(aim,r["aim_direction"])
                }) : JsonSerializer.SerializeToUtf8Bytes(new{
                    schema=3,kind="minecome_gameplay_aim_v3",run,world_id,patch_run,patch_sha256,
                    target_pid,target_start_filetime,seq,utc_ms,origin=r["eye"],direction=r["aim_direction"],
                    range=aim["range"],known=aim["known"],distance=aim["distance"],terrain_hit=aim["terrain_hit"],
                    camera_origin=r["camera"],camera_direction=r["camera_forward"],camera_up=r["camera_up"],
                    vertical_fov=r["fov"],perspective=r["perspective"]
                });
                var v=JsonSerializer.SerializeToUtf8Bytes(new{
                    schema=1,source_kind="live_kcd_hud_view_v1",run,patch_run,patch_sha256,
                    target_pid,target_start_filetime,seq,utc_ms,forward=r["forward"],up=r["up"]
                });
                return new Frame(a,v);
            }
        }
        public static PSObject DecodeCombat(string payload) {
            if (string.IsNullOrEmpty(payload) || payload.Length > 4096)
                throw new FormatException("Invalid gameplay combat reply payload.");
            using var doc = JsonDocument.Parse(payload, new JsonDocumentOptions { MaxDepth = 6 });
            if (doc.RootElement.ValueKind != JsonValueKind.Object)
                throw new FormatException("Expected a combat reply.");
            return (PSObject)Copy(doc.RootElement, true);
        }
        public static string Read(string path) {
            try {
                using var file = new System.IO.FileStream(path, System.IO.FileMode.Open,
                    System.IO.FileAccess.Read, System.IO.FileShare.ReadWrite);
                long size = file.Length;
                if (size == 0) return null;
                if (size > 16384) throw new FormatException("Gameplay camera reply exceeded bound.");
                using var reader = System.Xml.XmlReader.Create(file, Settings);
                if (reader.MoveToContent() != System.Xml.XmlNodeType.Element || reader.Name != "Data" ||
                    !reader.IsEmptyElement || reader.AttributeCount != 1)
                    throw new FormatException("Unexpected gameplay camera reply layout.");
                string payload = reader.GetAttribute("sample");
                if (string.IsNullOrEmpty(payload) || payload.Length > 4096)
                    throw new FormatException("Invalid gameplay camera reply payload.");
                while (reader.Read()) {
                    if (reader.NodeType != System.Xml.XmlNodeType.Whitespace)
                        throw new FormatException("Unexpected gameplay camera reply trailer.");
                }
                return payload;
            }
            catch (System.IO.IOException) { return null; }
            catch (System.Xml.XmlException) { return null; }
        }
    }
}

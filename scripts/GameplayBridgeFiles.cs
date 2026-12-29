// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.Collections.Generic;
using System.Text.Json;
using System.Management.Automation;
namespace MineCome.Probes {
    // Gameplay positions and camera snapshots use bounded JSON objects,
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
        static double Number(JsonElement value) {
            if (value.ValueKind != JsonValueKind.Number || !value.TryGetDouble(out var n) || !double.IsFinite(n))
                throw new FormatException("Expected finite gameplay pose number.");
            return n;
        }
        static long Integer(JsonElement value, long low, long high) {
            if (value.ValueKind != JsonValueKind.Number || !value.TryGetDecimal(out var n) ||
                n < low || n > high || n != decimal.Truncate(n))
                throw new FormatException("Invalid gameplay pose integer.");
            return (long)n;
        }
        static string Text(JsonElement value) {
            if (value.ValueKind != JsonValueKind.String) throw new FormatException("Expected gameplay pose string.");
            return value.GetString();
        }
        static bool Flag(JsonElement value) => value.ValueKind switch {
            JsonValueKind.True => true, JsonValueKind.False => false,
            _ => throw new FormatException("Expected gameplay pose Boolean.")
        };
        static object Property(PSObject value, string name) {
            object member = value.Properties[name]?.Value;
            return member is PSObject wrapped ? wrapped.BaseObject : member;
        }
        static double HostNumber(PSObject value, string name) {
            object member = Property(value, name);
            if (member is sbyte or byte or short or ushort or int or uint or long or ulong or float or double or decimal) {
                double n = Convert.ToDouble(member, System.Globalization.CultureInfo.InvariantCulture);
                if (double.IsFinite(n)) return n;
            }
            throw new FormatException("Expected finite host number for " + name + ".");
        }
        // A duplicate escaped property must fail before PowerShell can fold it.
        static int Count(JsonElement element) {
            if (element.ValueKind != JsonValueKind.Object) throw new FormatException("Expected gameplay pose object.");
            var fields = new HashSet<string>(StringComparer.Ordinal);
            foreach (var property in element.EnumerateObject())
                if (!fields.Add(property.Name)) throw new FormatException("Gameplay pose contains duplicate fields.");
            return fields.Count;
        }
        static (double X, double Y, double Z) Point(JsonElement point) {
            if (Count(point) != 3) throw new FormatException("Gameplay position fields differ.");
            return (Number(point.GetProperty("x")), Number(point.GetProperty("y")), Number(point.GetProperty("z")));
        }
        static void CheckIdentity(JsonElement root, PSObject identity) {
            Integer(root.GetProperty("schema"), 1, 1);
            if (Text(root.GetProperty("kind")) != "minecome_gameplay_pose_v1" ||
                Text(root.GetProperty("run")) != Property(identity, "Run") as string ||
                Text(root.GetProperty("world_id")) != Property(identity, "WorldId") as string ||
                Integer(root.GetProperty("target_pid"), 1, int.MaxValue) != HostNumber(identity, "Pid") ||
                Text(root.GetProperty("target_start_filetime")) != Property(identity, "Start") as string ||
                Text(root.GetProperty("patch_run")) != Property(identity, "PatchRun") as string ||
                Text(root.GetProperty("patch_sha256")) != Property(identity, "PatchHash") as string)
                throw new FormatException("Gameplay pose identity differs.");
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
            CheckIdentity(root, identity);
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
            if (root.TryGetProperty("grounded_start", out var start)) {
                if (!worldBlocks || !Flag(start) || perspective != 0 || !hasGlide || gliding || !hasHeight ||
                    Math.Abs(height - 1.62) >= .0001 || falling || transition || riptide || mounts != 0)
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
        // Piercing contacts and blast outcomes include arrays. The camera
        // grammar stays object-only. Check repeated keys before PowerShell
        // constructs the exact same receipt objects as the log path.
        static void CheckCombatNames(JsonElement item) {
            if (item.ValueKind == JsonValueKind.Array) {
                foreach (var value in item.EnumerateArray()) CheckCombatNames(value);
            } else if (item.ValueKind == JsonValueKind.Object) {
                var names = new HashSet<string>(StringComparer.Ordinal);
                foreach (var field in item.EnumerateObject()) {
                    if (!names.Add(field.Name)) throw new FormatException("Duplicate combat reply field.");
                    foreach (char c in field.Name)
                        if ((c < 'a' || c > 'z') && c != '_' && (c < '0' || c > '9'))
                            throw new FormatException("Invalid combat reply field.");
                    CheckCombatNames(field.Value);
                }
            }
        }
        public static string ReadCombat(string path, string previous) {
            string payload = Read(path);
            if (payload == null || payload == previous) return null;
            using var doc = JsonDocument.Parse(payload, new JsonDocumentOptions { MaxDepth = 6 });
            if (doc.RootElement.ValueKind != JsonValueKind.Object)
                throw new FormatException("Expected a combat reply.");
            CheckCombatNames(doc.RootElement);
            return payload;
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

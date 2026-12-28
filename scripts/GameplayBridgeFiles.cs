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
        static void Number(JsonElement value) {
            if (value.ValueKind != JsonValueKind.Number || !value.TryGetDouble(out var n) || !double.IsFinite(n))
                throw new FormatException("Expected finite gameplay pose number.");
        }
        // Check names on the original JSON before PowerShell can fold
        // duplicates. Never compare joined names that could contain commas.
        static HashSet<string> Fields(JsonElement element) {
            if (element.ValueKind != JsonValueKind.Object) throw new FormatException("Expected gameplay pose object.");
            var fields = new HashSet<string>(StringComparer.Ordinal);
            foreach (var property in element.EnumerateObject())
                if (!fields.Add(property.Name)) throw new FormatException("Gameplay pose contains duplicate fields.");
            return fields;
        }
        static void Point(JsonElement point) {
            var fields = Fields(point);
            if (fields.Count != 3 || !fields.Contains("x") || !fields.Contains("y") || !fields.Contains("z"))
                throw new FormatException("Gameplay position fields differ.");
            foreach (var axis in point.EnumerateObject()) Number(axis.Value);
        }
        // The packed format is already checked by CameraGeometry.ValidBoxes.
        // Recompute the only legal per-axis shift from all absolute endpoints.
        // Coordinates are exact sixteenths. Native Y reverses Minecraft Z.
        static double CameraOffset(double low, double high) =>
            low >= -2048 && high < 2048 ? 0 : Math.Floor(low / 1024 + .5) * 1024;
        public static bool ValidExploreCamera(string packed, double baseX, double baseY,
                double originX, double originY, double playerX, double playerY) {
            double dx = Math.Round((originX - baseX) / 1024) * 1024;
            double dz = Math.Round((baseY - originY) / 1024) * 1024;
            if (Math.Abs(dx) > 8192 || Math.Abs(dz) > 8192 || originX != baseX + dx || originY != baseY - dz)
                return false;
            if (packed.Length == 0) return dx == 0 && dz == 0;
            double minX = double.PositiveInfinity, minZ = minX, maxX = -minX, maxZ = -minX;
            double px = playerX - baseX, pz = baseY - playerY;
            for (int i = 0; i < packed.Length; i += 12) {
                double x = dx + Sixteenths(packed, i), y = Sixteenths(packed, i + 4), z = dz + Sixteenths(packed, i + 8);
                // Geometry is sampled within 16 m. Allow motion between the
                // player observation and its published lifecycle pose.
                if (Math.Abs(x) > 8196 || Math.Abs(z) > 8196 || y < -56 || y > 316 ||
                    Math.Abs(x - px) > 32 || Math.Abs(z - pz) > 32) return false;
                minX = Math.Min(minX, x); minZ = Math.Min(minZ, z);
                maxX = Math.Max(maxX, x); maxZ = Math.Max(maxZ, z);
            }
            return dx == CameraOffset(minX, maxX) && dz == CameraOffset(minZ, maxZ);
        }
        static double Sixteenths(string packed, int i) =>
            short.Parse(packed.AsSpan(i, 4), System.Globalization.NumberStyles.HexNumber,
                System.Globalization.CultureInfo.InvariantCulture) / 16.0;
        // Materialize the same case-checked document the validators read.
        // Preserve optional-property presence and the PSObject shape used
        // by terrain, lifecycle and camera collision processing.
        static PSObject ToPose(JsonElement node) {
            var result = new PSObject();
            foreach (var property in node.EnumerateObject()) {
                object value = property.Value.ValueKind == JsonValueKind.Object
                    ? ToPose(property.Value) : SnapshotValue.Scalar(property.Value);
                result.Properties.Add(new PSNoteProperty(property.Name, value));
            }
            return result;
        }
        public static PSObject Read(string json, bool worldBlocks, out HashSet<string> fields) {
            using var document = JsonDocument.Parse(json, new JsonDocumentOptions { MaxDepth = 6 });
            var root = document.RootElement;
            fields = Fields(root);
            foreach (string name in new[]{"kind","run","world_id","target_start_filetime","patch_run","patch_sha256"})
                if (root.GetProperty(name).ValueKind != JsonValueKind.String)
                    throw new FormatException("Expected gameplay pose identity string.");
            if (root.TryGetProperty("lifecycle", out var lifecycle) && lifecycle.ValueKind != JsonValueKind.String)
                throw new FormatException("Expected gameplay lifecycle string.");
            // Validate the numeric tokens here, before PowerShell comparisons
            // can coerce a boolean or a quoted number.
            Number(root.GetProperty("schema"));
            Number(root.GetProperty("target_pid"));
            Number(root.GetProperty("seq"));
            Number(root.GetProperty("utc_ms"));
            Number(root.GetProperty("source_ms"));
            if (root.TryGetProperty("eyeHeight", out var height)) Number(height);
            Point(root.GetProperty("position"));
            if (worldBlocks) {
                Number(root.GetProperty("perspective_request"));
                var collision = root.GetProperty("camera_collision");
                if (!Fields(collision).SetEquals(new[]{"boxes","complete","generation","origin"}))
                    throw new FormatException("Gameplay camera collision fields differ.");
                Number(collision.GetProperty("generation"));
                Point(collision.GetProperty("origin"));
            }
            if (root.TryGetProperty("respawn_from", out var from)) Point(from);
            return ToPose(root);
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

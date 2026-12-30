// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.Collections;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Management.Automation;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace MineCome.Probes {
    // The host needs the original base and a lattice of shared borders. The
    // complete coverage, collision shapes and durable writes belong to Java.
    public static class GameplayTerrainReader {
        const int MaxFile = 8 * 1024 * 1024, MaxTile = 65536, MaxTiles = 32768, MaxOffset = 1024;
        static readonly UTF8Encoding Utf8 = new(false, true);
        static readonly JsonDocumentOptions Options = new() { MaxDepth = 12 };
        static string Hex(byte[] bytes) => Convert.ToHexString(bytes).ToLowerInvariant();
        static string Hash(byte[] bytes) => Hex(SHA256.HashData(bytes));
        static bool Token(string value, int size) {
            if (value == null || value.Length != size) return false;
            foreach (char c in value) if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f')) return false;
            return true;
        }
        static string Key(int tx, int tz) => string.Create(CultureInfo.InvariantCulture,$"{tx},{tz}");
        static object Unwrap(object value) =>
            value is PSObject wrapped && !(wrapped.BaseObject is PSCustomObject) ? wrapped.BaseObject : value;
        static object Property(object obj, string name) {
            var raw=Unwrap(obj);
            var value = raw is IDictionary map ? map[name] : PSObject.AsPSObject(raw).Properties[name]?.Value;
            return Unwrap(value) ?? throw new FormatException("Missing terrain property " + name);
        }
        static int Integer(JsonElement value, int min, int max) {
            if (value.ValueKind != JsonValueKind.Number) throw new FormatException("Expected a terrain number.");
            if (value.TryGetInt32(out var i) && i>=min && i<=max) return i;
            if (!value.TryGetDecimal(out var n) || n < min || n > max || n != decimal.Truncate(n))
                throw new FormatException("Invalid terrain integer.");
            // Accept 1.0 and 1e0 like BigDecimal.intValueExact. Decimal can
            // round a long fraction to an integer, so check the token's scale.
            var raw=value.GetRawText().AsSpan();
            int end=raw.IndexOfAny('e','E'), exponent=0;
            if (end<0) end=raw.Length;
            else if (!int.TryParse(raw[(end+1)..],NumberStyles.AllowLeadingSign,CultureInfo.InvariantCulture,out exponent))
                throw new FormatException("Invalid terrain exponent.");
            int dot=raw.IndexOf('.'), scale=dot<0 ? 0 : end-dot-1;
            for (int k=end-1; k>=0; k--) {
                if (raw[k]=='.' || raw[k]=='-') continue;
                if (raw[k]=='0') { scale--; continue; }
                if (scale>exponent) throw new FormatException("Fractional terrain integer.");
                break;
            }
            return (int)n;
        }
        static double Number(JsonElement value) {
            if (value.ValueKind != JsonValueKind.Number || !value.TryGetDouble(out double n) || !double.IsFinite(n))
                throw new FormatException("Terrain value is not a finite number.");
            return n;
        }
        static string Text(JsonElement value) =>
            value.ValueKind == JsonValueKind.String ? value.GetString() : throw new FormatException("Expected a terrain string.");
        static void Fields(JsonElement obj, params string[] names) {
            int seen = 0;
            foreach (var p in obj.EnumerateObject()) {
                int i = Array.IndexOf(names, p.Name);
                if (i < 0 || (seen & (1 << i)) != 0) throw new FormatException("Unexpected or duplicate terrain field.");
                seen |= 1 << i;
            }
            if (seen != (1 << names.Length)-1) throw new FormatException("Missing terrain field.");
        }
        // The camera worker also drains these log lines. Decode them once,
        // before PowerShell JSON conversion would discard duplicate keys.
        public sealed class SceneryRelay {
            static readonly string[] SampleFields={"schema","run","event","result","active","timers_cancelled","sample","center","mask","ray_count","lower","upper"};
            static readonly string[] GlideFields=new List<string>(SampleFields){"glide"}.ToArray();
            readonly string path, temp, run, world, patch, hash, start;
            readonly int pid;
            readonly double bx, by, bz;
            int last, mask;
            long writtenAt;
            public int Published {get; private set;}
            public int Nonempty {get; private set;}
            public int Retries {get; private set;}
            public int Recovered {get; private set;}
            public int Deferred {get; private set;}
            public int Abandoned {get; private set;}
            byte[] deferred;
            bool deferredFound;
            public bool Pending => deferred!=null;
            public void DiscardPending() {
                if (deferred!=null) { deferred=null; Abandoned++; }
            }

            // Called by the same camera worker before its next terrain command.
            // Neither a retry nor a duplicate packet gets a new sequence or lease.
            public void Retry(long now) {
                if (deferred==null || now==writtenAt) return;
                if (now<writtenAt || now-writtenAt>100) { DiscardPending(); return; }
                var bytes=deferred;
                deferred=null;
                Retries++;
                Write(bytes,deferredFound,true);
            }

            public SceneryRelay(string path,string run,string world,string patch,string hash,int pid,string start,
                                 double bx,double by,double bz) {
                this.path=path; this.run=run; this.world=world; this.patch=patch; this.hash=hash;
                this.pid=pid; this.start=start; this.bx=bx; this.by=by; this.bz=bz;
                temp=path+"."+run+".tmp";
            }

            static bool Contacts(string ring,bool glide) {
                if(!Token(ring,96)) throw new FormatException("Invalid scenery ring.");
                // Distances are in 2 mm units during a glide and 1 mm otherwise.
                int minimum=glide?25:50;
                bool found=false;
                for(int i=0;i<96;i+=3) {
                    int units=int.Parse(ring.AsSpan(i,3),NumberStyles.AllowHexSpecifier,CultureInfo.InvariantCulture);
                    if(units==0) continue;
                    if(units<minimum||units>3500) throw new FormatException("Invalid scenery distance.");
                    found=true;
                }
                return found;
            }

            public void Publish(string text,long now) {
                if(text.Length>4096||now<writtenAt) throw new FormatException("Invalid scenery envelope.");
                using var doc=JsonDocument.Parse(text,Options);
                var r=doc.RootElement;
                bool glide=r.TryGetProperty("glide",out var mode);
                Fields(r,glide?GlideFields:SampleFields);
                if(glide&&mode.ValueKind!=JsonValueKind.True) throw new FormatException("Invalid scenery glide flag.");
                Integer(r.GetProperty("schema"),1,1);
                Integer(r.GetProperty("ray_count"),64,64);
                r.GetProperty("timers_cancelled").GetBoolean();
                int sample=Integer(r.GetProperty("sample"),1,int.MaxValue);
                int category=Integer(r.GetProperty("mask"),1,int.MaxValue);
                if(sample<=last||mask!=0&&category!=mask||!r.GetProperty("active").GetBoolean()||
                   Text(r.GetProperty("run"))!=run||Text(r.GetProperty("event"))!="scenery"||
                   Text(r.GetProperty("result"))!="sampled") throw new FormatException("Stale or unrelated scenery receipt.");
                var origin=r.GetProperty("center");
                Fields(origin,"x","y","z");
                double x=Number(origin.GetProperty("x")),y=Number(origin.GetProperty("y")),z=Number(origin.GetProperty("z"));
                if(Math.Abs(x-bx)>8196||Math.Abs(y-by)>8196||Math.Abs(z-bz)>256)
                    throw new FormatException("Scenery origin outside session bounds.");
                string lower=Text(r.GetProperty("lower")), upper=Text(r.GetProperty("upper"));
                bool found=Contacts(lower,glide) | Contacts(upper,glide);
                // A new validated scan supersedes any queued replacement.
                // Consume its sequence before I/O, even if publication fails.
                DiscardPending();
                last=sample; mask=category; writtenAt=now;
                var bytes=glide?JsonSerializer.SerializeToUtf8Bytes(new {
                    schema=1,kind="minecome_gameplay_scenery_v1",run,world_id=world,patch_run=patch,patch_sha256=hash,
                    target_pid=pid,target_start_filetime=start,sample,utc_ms=now,center=new{x,y,z},lower,upper,glide
                }):JsonSerializer.SerializeToUtf8Bytes(new {
                    schema=1,kind="minecome_gameplay_scenery_v1",run,world_id=world,patch_run=patch,patch_sha256=hash,
                    target_pid=pid,target_start_filetime=start,sample,utc_ms=now,center=new{x,y,z},lower,upper
                });
                Write(bytes,found,false);
            }

            void Write(byte[] bytes,bool found,bool finalAttempt) {
                var stream=new FileStream(temp,FileMode.CreateNew,FileAccess.Write,FileShare.None);
                try {
                    using(stream) stream.Write(bytes);
                    // Windows can deny replacement during the guest's short
                    // read. Yield at most twice, then keep only the latest
                    // validated bytes for one later turn of the worker. Never
                    // overwrite another session's initial publication.
                    for (int attempt=0; ; attempt++) {
                        try {
                            File.Move(temp,path,Published!=0);
                            if (attempt!=0 || finalAttempt) Recovered++;
                            break;
                        } catch (Exception e) when (!finalAttempt && Published!=0 &&
                            (e is IOException || e is UnauthorizedAccessException) &&
                            (e.HResult & 0xffff) is 5 or 32 or 33) {
                            if (attempt==2) {
                                File.Delete(temp);
                                deferred=bytes; deferredFound=found; Deferred++;
                                return;
                            }
                            Retries++;
                            System.Threading.Thread.Yield();
                        }
                    }
                } catch { File.Delete(temp); throw; }
                Published++;
                if(found) Nonempty++;
            }
        }

        static void Unique(JsonElement value, bool skipPoints = false) {
            if (value.ValueKind == JsonValueKind.Object) {
                var fields = new HashSet<string>(StringComparer.Ordinal);
                foreach (var p in value.EnumerateObject()) {
                    if (!fields.Add(p.Name)) throw new FormatException("Duplicate terrain JSON field.");
                    if (!skipPoints || !p.NameEquals("points")) Unique(p.Value);
                }
            } else if (value.ValueKind == JsonValueKind.Array) {
                foreach (var item in value.EnumerateArray()) Unique(item);
            } else if (value.ValueKind == JsonValueKind.String) _ = value.GetString();
        }
        public static void ValidateJson(string text, int maxBytes) {
            if (text.Length > maxBytes || Utf8.GetByteCount(text) > maxBytes) throw new FormatException("Terrain JSON exceeds its byte bound.");
            using var doc = JsonDocument.Parse(text, Options);
            Unique(doc.RootElement);
        }
        // The native console batches have already been decoded by the shared
        // log reader. Validate all nine before the host appends any of them.
        public static void ValidateBatch(object[] points, int first) {
            if (points.Length!=9 || first<1 || first>73) throw new FormatException("Invalid terrain batch size.");
            for (int i=0; i<9; i++) {
                var point=PSObject.AsPSObject(points[i]);
                int seen=0;
                foreach (var p in point.Properties) {
                    int bit=p.Name switch { "index"=>1, "x"=>2, "y"=>4, "z"=>8, "nx"=>16, "ny"=>32, "nz"=>64, _=>0 };
                    if (bit==0 || (seen & bit)!=0) throw new FormatException("Native terrain sample fields differ.");
                    seen|=bit;
                    var value=Unwrap(p.Value);
                    if (!(value is int or long or double or float or decimal or byte or sbyte or short or ushort or uint or ulong))
                        throw new FormatException("Native terrain sample is not numeric.");
                    double n=Convert.ToDouble(value,CultureInfo.InvariantCulture);
                    if (!double.IsFinite(n) || bit==1 && n!=first+i) throw new FormatException("Native terrain sample value or index differs.");
                }
                if (seen!=127) throw new FormatException("Incomplete native terrain sample.");
            }
        }
        internal readonly struct Sample {
            public readonly double Z, Nx, Ny, Nz;
            public Sample(double z, double nx, double ny, double nz) { Z=z; Nx=nx; Ny=ny; Nz=nz; }
            public bool Matches(Sample b) => Math.Abs(Z-b.Z) <= .0001 && Math.Abs(Nx-b.Nx) <= .0001 &&
                Math.Abs(Ny-b.Ny) <= .0001 && Math.Abs(Nz-b.Nz) <= .0001;
        }
        public sealed class Tile {
            public int Tx { get; }
            public int Tz { get; }
            public string Sha256 { get; }
            public string Json { get; internal set; }
            readonly Sample[] border = new Sample[32];
            internal Tile(int x, int z, string hash, string json) { Tx=x; Tz=z; Sha256=hash; Json=json; }
            // Top and bottom rows occupy 0..17. The seven remaining rows
            // each contribute a left and a right sample, at 18..31.
            static int Slot(int row, int col) => row == 0 ? col : row == 8 ? 9+col : 18+2*(row-1)+col/8;
            internal void Set(int row, int col, Sample p) => border[Slot(row,col)] = p;
            internal bool Seam(Tile other, int dx, int dz) {
                // GameplayTerrain.checkSeam. Native +Y is Minecraft -Z.
                // Each tile already validated its XY against the grid. At
                // float boundaries two representations can both be valid.
                for (int row = dz < 0 ? 8 : 0; row <= (dz > 0 ? 0 : 8); row++)
                    for (int col = dx > 0 ? 8 : 0; col <= (dx < 0 ? 0 : 8); col++)
                        if (!border[Slot(row,col)].Matches(other.border[Slot(row+dz*8,col-dx*8)])) return false;
                return true;
            }
        }
        internal sealed class Anchor {
            internal readonly double X, Y, Z;
            internal readonly string Kind, Exe;
            internal Anchor(object origin) {
                var data = Property(origin, "Data");
                var center = Property(data, "center");
                var provenance = Property(data, "provenance");
                X = Convert.ToDouble(Property(center, "x"), CultureInfo.InvariantCulture);
                Y = Convert.ToDouble(Property(center, "y"), CultureInfo.InvariantCulture);
                Z = Convert.ToDouble(Property(center, "z"), CultureInfo.InvariantCulture);
                Kind = (string)Property(provenance, "kind");
                if (Kind == "live_kcd_ground_patch") {
                    Exe = ((string)Property(provenance, "game_exe_hash")).ToLowerInvariant();
                    if (!Token(Exe,64)) throw new FormatException("Invalid terrain executable hash.");
                } else if (Kind != "standalone_fixture" && Kind != "standalone_ground_fixture")
                    throw new FormatException("Unknown terrain provenance.");
            }
        }
        static bool Coordinate(double observed, double expected) =>
            Math.Abs(observed-expected) <= .0001 || observed == (double)(float)expected;
        static Sample Point(JsonElement point, int index, double cx, double cy, double cz, bool fixedOrigin) {
            // Iterate once, avoiding a hash set and decoded field names for
            // the common seven-number sample. Unknown metadata stays unique.
            int seen = 0;
            HashSet<string> extras = null;
            double x=0, y=0, z=0, nx=0, ny=0, nz=0;
            foreach (var p in point.EnumerateObject()) {
                int bit;
                if (p.NameEquals("index")) { bit=1; Integer(p.Value,index+1,index+1); }
                else if (p.NameEquals("x")) { bit=2; x=Number(p.Value); }
                else if (p.NameEquals("y")) { bit=4; y=Number(p.Value); }
                else if (p.NameEquals("z")) { bit=8; z=Number(p.Value); }
                else if (p.NameEquals("nx")) { bit=16; nx=Number(p.Value); }
                else if (p.NameEquals("ny")) { bit=32; ny=Number(p.Value); }
                else if (p.NameEquals("nz")) { bit=64; nz=Number(p.Value); }
                else if (p.NameEquals("valid")) { bit=128; if (!p.Value.GetBoolean()) throw new FormatException("Invalid terrain point."); }
                else if (p.NameEquals("result")) { bit=256; if (Text(p.Value) != "hit") throw new FormatException("Terrain point missed."); }
                else {
                    extras ??= new HashSet<string>(StringComparer.Ordinal);
                    if (!extras.Add(p.Name)) throw new FormatException("Duplicate terrain point field.");
                    Unique(p.Value);
                    continue;
                }
                if ((seen & bit) != 0) throw new FormatException("Duplicate terrain point field.");
                seen |= bit;
            }
            if ((seen & 127) != 127 || !Coordinate(x,cx+index%9-4) || !Coordinate(y,cy+index/9-4) ||
                    Math.Abs(x)>10000000 || Math.Abs(y)>10000000 || Math.Abs(z)>10000000 ||
                    (fixedOrigin ? Math.Abs(z-cz)>8 : z-cz < -120 || z-cz > 224) ||
                    Math.Abs(nx*nx+ny*ny+nz*nz-1)>.05 || nz < (fixedOrigin ? .5 : .1))
                throw new FormatException("Terrain point geometry differs.");
            return new Sample(z,nx,ny,nz);
        }
        static Tile Parse(int tx, int tz, string json, string hash, Anchor anchor, bool retain, string baseRun = null) {
            if (tx < -MaxOffset || tx > MaxOffset || tz < -MaxOffset || tz > MaxOffset ||
                    !Token(hash,64) || json.Length > MaxTile || Utf8.GetByteCount(json) > MaxTile)
                throw new FormatException("Invalid terrain tile bounds or hash.");
            byte[] bytes = Utf8.GetBytes(json);
            if (Hash(bytes) != hash) throw new FormatException("Terrain tile bytes changed.");
            using var doc = JsonDocument.Parse(bytes, Options);
            var tile = doc.RootElement;
            Unique(tile, true);
            Integer(tile.GetProperty("schema"),1,1);
            Integer(tile.GetProperty("grid_size"),9,9);
            Integer(tile.GetProperty("spacing"),1,1);
            string run = Text(tile.GetProperty("run"));
            var provenance = tile.GetProperty("provenance");
            if (!Token(run,32) || baseRun != null && run != baseRun || Text(tile.GetProperty("walking_area")) != "wide" ||
                    Text(provenance.GetProperty("kind")) != anchor.Kind ||
                    anchor.Exe != null && !String.Equals(Text(provenance.GetProperty("game_exe_hash")),anchor.Exe,StringComparison.OrdinalIgnoreCase))
                throw new FormatException("Terrain tile grid or provenance differs.");
            if (tile.TryGetProperty("stable_player",out var stable) && !stable.GetBoolean() ||
                    tile.TryGetProperty("stable_player_identity",out var identity) && !identity.GetBoolean())
                throw new FormatException("Unstable terrain capture.");
            if (tile.TryGetProperty("point_count",out var count)) Integer(count,81,81);
            if (tile.TryGetProperty("valid_count",out var valid)) Integer(valid,81,81);
            var center = tile.GetProperty("center");
            Fields(center,"x","y","z");
            double cx=Number(center.GetProperty("x")), cy=Number(center.GetProperty("y")), cz=Number(center.GetProperty("z"));
            if (cx != anchor.X+8*tx || cy != anchor.Y-8*tz || cz != anchor.Z || Math.Abs(cz)>10000000)
                throw new FormatException("Terrain tile moved the saved origin.");
            var points = tile.GetProperty("points");
            if (points.GetArrayLength()!=81) throw new FormatException("Incomplete terrain grid.");
            var result = new Tile(tx,tz,hash,retain ? json : null);
            // Mirror GroundPatch.readOrigin. Only an explicitly marked first
            // survey may use the same limits as the surrounding travel tiles.
            bool fixedOrigin = tx == 0 && tz == 0;
            if (tile.TryGetProperty("vertical_profile",out var profile)) {
                if (!fixedOrigin || Text(profile) != "explore")
                    throw new FormatException("Unexpected vertical terrain profile.");
                fixedOrigin = false;
            }
            double limit = fixedOrigin ? .5 : 8;
            Span<double> heights = stackalloc double[9];
            int i=0;
            foreach (var point in points.EnumerateArray()) {
                var p = Point(point,i,cx,cy,cz,fixedOrigin);
                int row=i/9, col=i%9;
                if (col>0 && Math.Abs(p.Z-heights[col-1])>limit || row>0 && Math.Abs(p.Z-heights[col])>limit)
                    throw new FormatException("Terrain step exceeds the selected surface limit.");
                heights[col]=p.Z;
                if (row==0 || row==8 || col==0 || col==8) result.Set(row,col,p);
                i++;
            }
            return result;
        }
        public static Tile ValidateTile(int tx,int tz,string json,string hash,PSObject origin) =>
            Parse(tx,tz,json,hash,new Anchor(origin),true);

        static Tile AsTile(object value, Anchor anchor) {
            if (value is PSObject wrapped && wrapped.BaseObject is Tile item) return item;
            if (value is Tile tile) return tile;
            return Parse(Convert.ToInt32(Property(value,"Tx")),Convert.ToInt32(Property(value,"Tz")),
                (string)Property(value,"Json"),(string)Property(value,"Sha256"),anchor,false);
        }
        public static bool Connected(IDictionary known, object candidate) {
            if (known.Count==0) return false;
            var index = known as TileIndex;
            var anchor = index?.Origin ?? new Anchor(known["0,0"]);
            var tile = AsTile(candidate,anchor);
            bool adjacent=false;
            for (int dz=-1; dz<=1; dz++) for (int dx=-1; dx<=1; dx++) {
                if (dx==0 && dz==0) continue;
                int x=tile.Tx+dx, z=tile.Tz+dz;
                object value=known[Key(x,z)];
                if (value==null) continue;
                var neighbor = x==0 && z==0 && index!=null ? index.BaseTile : AsTile(value,anchor);
                if (!tile.Seam(neighbor,dx,dz)) return false;
                if (dx==0 || dz==0) adjacent=true;
            }
            return adjacent;
        }
        static void Seed(IncrementalHash hash,string patch) =>
            hash.AppendData(Utf8.GetBytes("minecome_gameplay_coverage_v1\n"+patch+"\n"));
        static void Append(IncrementalHash hash, int x, int z, string sha) =>
            hash.AppendData(Utf8.GetBytes(Key(x,z)+":"+sha+"\n"));
        public static string Digest(string patch,IEnumerable tiles) {
            using var proof = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            Seed(proof,patch);
            foreach (object item in tiles) {
                if (item is Tile t) Append(proof,t.Tx,t.Tz,t.Sha256);
                else Append(proof,Convert.ToInt32(Property(item,"Tx")),Convert.ToInt32(Property(item,"Tz")),(string)Property(item,"Sha256"));
            }
            return Hex(proof.GetHashAndReset());
        }
        // A single host worker owns this dictionary and the ordered list. The
        // cumulative proof always uses the original v1 bytes, including 0,0.
        public sealed class TileIndex : Dictionary<string,object>, IDisposable {
            readonly IncrementalHash proof = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            readonly List<object> order;
            internal Anchor Origin { get; }
            internal Tile BaseTile { get; }
            internal string Current => Hex(proof.GetCurrentHash());
            internal TileIndex(List<object> tiles,PSObject origin,string patch,string run) : base(StringComparer.Ordinal) {
                order=tiles;
                Origin=new Anchor(origin);
                if ((string)Property(origin,"Sha256")!=patch || Convert.ToInt32(Property(origin,"Tx"))!=0 || Convert.ToInt32(Property(origin,"Tz"))!=0)
                    throw new FormatException("Invalid terrain base identity.");
                BaseTile=Parse(0,0,(string)Property(origin,"Json"),patch,Origin,false,run);
                Add("0,0",origin);
                order.Add(origin);
                Seed(proof,patch);
                Append(proof,0,0,patch);
            }
            internal string Commit(Tile tile,string expected) {
                string key=Key(tile.Tx,tile.Tz);
                if (Count>=MaxTiles || ContainsKey(key) || !Connected(this,tile))
                    throw new FormatException("Terrain tile repeats, disconnects or changes an admitted edge.");
                Append(proof,tile.Tx,tile.Tz,tile.Sha256);
                if (expected!=null && Current!=expected) {
                    // GetCurrentHash preserves state on .NET 7+. Restore the
                    // accepted prefix only on a rejected ACK, never per tile.
                    proof.GetHashAndReset();
                    Seed(proof,BaseTile.Sha256);
                    Append(proof,0,0,BaseTile.Sha256);
                    for (int i=1; i<order.Count; i++) {
                        var old=(Tile)order[i];
                        Append(proof,old.Tx,old.Tz,old.Sha256);
                    }
                    throw new FormatException("Terrain acknowledgement coverage digest differs.");
                }
                // Live v1 compatibility fixtures serialize the first 63 raw
                // admissions. Reloaded tiles never retain their JSON.
                if (order.Count==64) for (int i=1; i<64; i++) ((Tile)order[i]).Json=null;
                if (order.Count>=64) tile.Json=null;
                Add(key,tile);
                order.Add(tile);
                return expected;
            }
            public string Acknowledge(List<object> tiles, Tile tile, string expected) {
                if (!ReferenceEquals(tiles,order) || order.Count!=Count || !Token(expected,64) || tile==null)
                    throw new FormatException("Invalid terrain acknowledgement.");
                return Commit(tile,expected);
            }
            public void Dispose() => proof.Dispose();
        }
        public sealed class Frontier {
            public int Tx { get; }
            public int Tz { get; }
            public double Score { get; }
            internal Frontier(int x,int z,double score){ Tx=x; Tz=z; Score=score; }
        }
        // The reservation tests a swept player rectangle two ticks ahead.
        // Project that rectangle along the actual velocity, rather than filling
        // every corner of the lookahead box before the next crossing.
        // A candidate still requires an acknowledged, non-diagonal neighbour.
        public static Frontier Plan(TileIndex known,HashSet<string> refused,
            double x,double z,double dx,double dz,double ticks,bool gliding) {
            if (!double.IsFinite(x)||!double.IsFinite(z)||!double.IsFinite(dx)||!double.IsFinite(dz)||
                !double.IsFinite(ticks)||ticks<1||Math.Abs(x)>8196||Math.Abs(z)>8196||
                known.Count>=MaxTiles) return null;
            int tx=(int)Math.Floor((x+4)/8), tz=(int)Math.Floor((z+4)/8);
            if (!known.ContainsKey(Key(tx,tz))) return null;
            bool Available(int a,int b) => Math.Abs(a)<=MaxOffset && Math.Abs(b)<=MaxOffset &&
                !known.ContainsKey(Key(a,b)) && !refused.Contains(Key(a,b));
            bool Edge(int a,int b) => known.ContainsKey(Key(a-1,b))||known.ContainsKey(Key(a+1,b))||
                known.ContainsKey(Key(a,b-1))||known.ContainsKey(Key(a,b+1));
            double rx=x-8*tx, rz=z-8*tz;
            double vx=Math.Abs(dx), vz=Math.Abs(dz);
            if (vx<=.001 && vz<=.001) {
                // A restored checkpoint may be too close to an unknown edge
                // for even the first input. Resolve both sides before a corner.
                int a=tx+(Math.Abs(rx)>=2?Math.Sign(rx):0), b=tz+(Math.Abs(rz)>=2?Math.Sign(rz):0);
                if (a!=tx && Available(a,tz)) return new Frontier(a,tz,double.PositiveInfinity);
                if (b!=tz && Available(tx,b)) return new Frontier(tx,b,double.PositiveInfinity);
                if (a!=tx && b!=tz && Available(a,b) && Edge(a,b)) return new Frontier(a,b,double.PositiveInfinity);
                return null;
            }
            int sx=Math.Sign(dx), sz=Math.Sign(dz);
            double ex=4-sx*rx, ez=4-sz*rz;
            // The next rocket can accelerate even a slow glide to full
            // speed in a few ticks. Prepare a narrow corridor along the
            // observed heading before that happens. These are requests
            // only, never predictions used as collision or movement.
            double horizon=gliding ? Math.Max(20/ticks,32/Math.Sqrt(vx*vx+vz*vz)) : 26/ticks;
            int Count(double v,double edge) {
                double limit=Math.Clamp(.65+horizon*v,3.25,gliding?32:24);
                return v<=.001||edge>limit?0:1+(int)Math.Floor((limit-edge)/8);
            }
            int nx=Count(vx,ex),nz=Count(vz,ez);
            const double pad=.34;
            double earliest=double.PositiveInfinity;
            Frontier best=null;
            for (int j=0;j<=nz;j++) for (int i=0;i<=nx;i++) {
                if (i==0&&j==0) continue;
                double enterX=i==0?0:ex+8*(i-1), enterZ=j==0?0:ez+8*(j-1);
                // Express time in observation intervals. Include both width
                // and braking distance, even when the strafe is very small.
                double arrival=Math.Max(i==0?0:(enterX-pad)/vx, j==0?0:(enterZ-pad)/vz);
                if (arrival>=earliest) continue;
                double exit=Math.Min(vx<=.001?double.PositiveInfinity:(ex+8*i+pad)/vx,
                                     vz<=.001?double.PositiveInfinity:(ez+8*j+pad)/vz);
                // The glide guard sweeps one actual step. Walking and
                // Creative flight also reserve the second braking step.
                if (arrival>exit+(gliding?1.0:2.0)/ticks) continue;
                int a=tx+i*sx, b=tz+j*sz;
                if (!Available(a,b)||!Edge(a,b)) continue;
                double score=Math.Max(i==0?0:enterX/vx,j==0?0:enterZ/vz);
                best=new Frontier(a,b,score);
                earliest=arrival;
            }
            return best;
        }
        public sealed class Coverage {
            public List<object> Tiles { get; } = new();
            public TileIndex Known { get; }
            public int Generation => Tiles.Count-1;
            public string Digest => Known.Current;
            internal Coverage(PSObject origin,string patch,string run) { Known=new TileIndex(Tiles,origin,patch,run); }
        }
        static byte[] ReadFile(string path,string expectedHash = null) {
            if ((File.GetAttributes(path)&(FileAttributes.Directory|FileAttributes.ReparsePoint))!=0)
                throw new IOException("Expected a regular terrain file.");
            using var file = new FileStream(path,FileMode.Open,FileAccess.Read,FileShare.Read | FileShare.Delete);
            long size=file.Length;
            if (size<2 || size>MaxFile) throw new IOException("Terrain file exceeds its byte bound.");
            var bytes=new byte[size];
            file.ReadExactly(bytes);
            if (file.ReadByte()!=-1) throw new IOException("Terrain file changed size.");
            if (expectedHash!=null && Hash(bytes)!=expectedHash) throw new IOException("Terrain segment hash differs.");
            Utf8.GetCharCount(bytes); // Validate even unused string values.
            return bytes;
        }
        static void AddEntries(TileIndex index,JsonElement entries) {
            foreach (var entry in entries.EnumerateArray()) {
                Fields(entry,"tx","tz","sha256","json");
                int tx=Integer(entry.GetProperty("tx"),-MaxOffset,MaxOffset);
                int tz=Integer(entry.GetProperty("tz"),-MaxOffset,MaxOffset);
                var json=Text(entry.GetProperty("json"));
                var hash=Text(entry.GetProperty("sha256"));
                index.Commit(Parse(tx,tz,json,hash,index.Origin,false),null);
            }
        }
        static void AddSegment(TileIndex index,string directory,string hash) {
            if (!Token(hash,64)) throw new FormatException("Invalid terrain segment identity.");
            var path=Path.Combine(directory,"segment-"+hash+".json");
            using var doc=JsonDocument.Parse(ReadFile(path,hash),Options);
            var root=doc.RootElement;
            Fields(root,"tiles");
            var entries=root.GetProperty("tiles");
            if (entries.GetArrayLength()!=32) throw new FormatException("Terrain segment must contain 32 tiles.");
            AddEntries(index,entries);
        }
        public static Coverage Read(string path, string worldId, string run, string patch, PSObject origin) {
            var result=new Coverage(origin,patch,run);
            try {
                path=Path.GetFullPath(path);
                string directory=Path.GetDirectoryName(path);
                try {
                    if ((File.GetAttributes(directory)&FileAttributes.ReparsePoint)!=0) throw new IOException("Linked terrain directory.");
                } catch (FileNotFoundException) { return result; }
                  catch (DirectoryNotFoundException) { return result; }
                try { File.GetAttributes(path); }
                catch (FileNotFoundException) {
                    // Match GameplayTerrainStore. A directory with segments
                    // and no manifest is an incomplete save, not a new route.
                    using var segments=Directory.EnumerateFileSystemEntries(directory,"segment-*.json").GetEnumerator();
                    if (segments.MoveNext()) throw new IOException("Terrain coverage manifest missing, preserving saved segments.");
                    return result;
                }
                using var doc=JsonDocument.Parse(ReadFile(path),Options);
                var root=doc.RootElement;
                int schema=Integer(root.GetProperty("schema"),1,2);
                if (schema==1) Fields(root,"schema","kind","world_id","patch_run","patch_sha256","generation","digest","tiles");
                else Fields(root,"schema","kind","world_id","patch_run","patch_sha256","generation","digest","tiles","segments");
                if (Text(root.GetProperty("kind"))!="minecome_gameplay_coverage_v"+schema ||
                        Text(root.GetProperty("world_id"))!=worldId || Text(root.GetProperty("patch_run"))!=run ||
                        Text(root.GetProperty("patch_sha256"))!=patch)
                    throw new FormatException("Saved terrain coverage identity differs.");
                var entries=root.GetProperty("tiles");
                int generation=Integer(root.GetProperty("generation"),0,MaxTiles-1);
                int tail=entries.GetArrayLength();
                var digest=Text(root.GetProperty("digest"));
                if (!Token(digest,64)) throw new FormatException("Invalid coverage digest.");
                if (schema==1) {
                    if (tail>63 || generation!=tail) throw new FormatException("Invalid inline coverage generation.");
                } else {
                    var segments=root.GetProperty("segments");
                    int n=segments.GetArrayLength();
                    if (n<1 || n>1023 || tail>=32 || generation!=32*n+tail)
                        throw new FormatException("Invalid segmented coverage generation.");
                    foreach (var hash in segments.EnumerateArray()) AddSegment(result.Known,directory,Text(hash));
                }
                AddEntries(result.Known,entries);
                if (generation!=result.Generation || result.Digest!=digest) throw new FormatException("Saved terrain coverage digest differs.");
                return result;
            } catch { result.Known.Dispose(); throw; }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.IO;
using System.IO.MemoryMappedFiles;
using System.Text;
using System.Threading;

namespace MineCome.Probes {
    // Created before the connected client starts. One writer per payload,
    // same UTF-8 payloads and validators as the file transport. Notifications
    // schedule reads only. Never turn repeated bytes into a new observation.
    public sealed class GameplayExchange : IDisposable {
        const int Header = 16, MaxPose = 20480, MaxCamera = 4096;
        const int PoseMagic = 0x3150434D, CameraMagic = 0x3143434D; // MCP1, MCC1
        // MCF1: magic, request seq/size, reply seq/size, consumed reply seq,
        // then the 16 run bytes in hexadecimal display order. Two fixed slots.
        const int FlightMagic = 0x3146434D, FlightHeader = 40, MaxRequest = 8192, MaxReply = 131072;
        const int ReplyOffset = FlightHeader + MaxRequest;
        const int LastGeneration = 10000000;
        static readonly UTF8Encoding Utf8 = new(false, true);
        readonly MemoryMappedFile poses, cameras, flights;
        readonly MemoryMappedViewAccessor pose, camera, flight;
        readonly Mutex poseLock, cameraLock, flightLock;
        readonly EventWaitHandle aimReady, viewReady, walkReady, startPending, replyReady, requestReady;
        public WaitHandle StartPending => startPending;
        public WaitHandle WalkReady => walkReady;
        public WaitHandle ProjectileReady => requestReady;
        readonly byte[] poseBytes = new byte[MaxPose];
        int consumed, sent, busy, overwritten, reads, stale;
        byte[] lastAim, lastView;
        readonly byte[] flightRun, flightBuffer = new byte[MaxReply];
        byte[] lastRequest = Array.Empty<byte>(), lastReply = Array.Empty<byte>();
        int requests, replies, acknowledged;
        long flightBusy, flightEmpty;
        public string Run { get; }
        public object Counters() => new { received=reads, coalesced=overwritten, published=sent, busy, stale,
                                          projectile_requests=requests, projectile_replies=replies,
                                          projectile_busy=flightBusy, projectile_empty=flightEmpty };

        static string Key(string run, bool pose) {
            if (run == null || run.Length != 32 || !System.Text.RegularExpressions.Regex.IsMatch(run, "^[0-9a-f]{32}$"))
                throw new ArgumentException("Invalid gameplay run.", nameof(run));
            return (pose ? @"Local\MineComeMotionV1_" : @"Local\MineComeCameraV1_") + run;
        }
        static Mutex NewLock(string key) {
            var value = new Mutex(false, key + "_lock", out bool created);
            if (created) return value;
            value.Dispose();
            throw new IOException("Existing gameplay exchange mutex.");
        }
        static EventWaitHandle NewSignal(string key) {
            var value = new EventWaitHandle(false, EventResetMode.AutoReset, key, out bool created);
            if (created) return value;
            value.Dispose();
            throw new IOException("Existing gameplay exchange event.");
        }
        public GameplayExchange(string run) {
            Run = run;
            string p = Key(run, true), c = Key(run, false), f = @"Local\MineComeFlightV1_" + run;
            flightRun = Convert.FromHexString(run);
            try {
                poseLock = NewLock(p);
                cameraLock = NewLock(c);
                flightLock = NewLock(f);
                walkReady = NewSignal(p + "_walk");
                startPending = NewSignal(p + "_starting");
                aimReady = NewSignal(c + "_aim");
                viewReady = NewSignal(c + "_view");
                replyReady = NewSignal(f + "_reply");
                requestReady = NewSignal(f + "_request");
                poses = MemoryMappedFile.CreateNew(p, Header + MaxPose);
                cameras = MemoryMappedFile.CreateNew(c, Header + 2 * MaxCamera);
                flights = MemoryMappedFile.CreateNew(f, ReplyOffset + MaxReply);
                pose = poses.CreateViewAccessor(0, Header + MaxPose);
                camera = cameras.CreateViewAccessor(0, Header + 2 * MaxCamera);
                flight = flights.CreateViewAccessor(0, ReplyOffset + MaxReply);
                pose.Write(0, PoseMagic);
                camera.Write(0, CameraMagic);
                flight.WriteArray(24, flightRun, 0, flightRun.Length);
                flight.Write(0, FlightMagic);
            } catch { Dispose(); throw; }
        }

        static bool Acquire(Mutex mutex, int ms) {
            try { return mutex.WaitOne(ms); }
            catch (AbandonedMutexException) {
                mutex.ReleaseMutex();
                throw new InvalidDataException("Abandoned gameplay mapping.");
            }
        }

        // Caller has a redundant, unsent heartbeat. A hint or an
        // occupied mutex is insufficient. Leave bytes, hints and sequence
        // untouched until the regular reader validates the new packet.
        public bool NextPoseReady() {
            if (!Acquire(poseLock, 0)) return false;
            try { return PoseGeneration(out _) == consumed + 1; }
            finally { poseLock.ReleaseMutex(); }
        }
        int PoseGeneration(out int count) {
            int generation = pose.ReadInt32(4);
            count = pose.ReadInt32(8);
            if (pose.ReadInt32(0) != PoseMagic || pose.ReadInt32(12) != 0 ||
                generation < consumed || generation > LastGeneration ||
                (generation == 0 ? count != 0 : count < 2 || count > MaxPose))
                throw new InvalidDataException("Invalid movement snapshot header.");
            return generation;
        }

        public string ReadPose() {
            // A regular read supersedes a pending continuing-stride hint.
            // Consume it before reading, never after a newer commit.
            walkReady.WaitOne(0);
            if (!Acquire(poseLock, 0)) { busy++; return null; }
            int count;
            try {
                int generation = PoseGeneration(out count);
                if (generation == consumed) return null;
                if (pose.ReadArray(Header, poseBytes, 0, count) != count)
                    throw new InvalidDataException("Incomplete movement snapshot.");
                overwritten += generation - consumed - 1;
                consumed = generation;
                reads++;
            } finally { poseLock.ReleaseMutex(); }
            return Utf8.GetString(poseBytes, 0, count);
        }

        // The projectile channel is lossless. Seeing a new request implies
        // the guest already consumed our last reply. Recheck the actual bytes
        // while locked, including on a poll or immediately before a commit.
        bool Unchanged(int offset, byte[] expected) {
            if (expected.Length == 0) return true;
            return flight.ReadArray(offset, flightBuffer, 0, expected.Length) == expected.Length &&
                   flightBuffer.AsSpan(0, expected.Length).SequenceEqual(expected);
        }
        int NextRequestSize() {
            int sequence = flight.ReadInt32(4), size = flight.ReadInt32(8), ack = flight.ReadInt32(20);
            if (flight.ReadInt32(0) != FlightMagic || !Unchanged(24, flightRun) ||
                sequence < requests || sequence > requests + 1 || sequence > LastGeneration ||
                sequence > replies + 1 || flight.ReadInt32(12) != replies || flight.ReadInt32(16) != lastReply.Length ||
                ack < acknowledged || ack > replies || sequence > ack + 1 ||
                (sequence == 0 ? size != 0 : size < 1 || size > MaxRequest) ||
                (sequence == requests && (size != lastRequest.Length || !Unchanged(FlightHeader, lastRequest))) ||
                !Unchanged(ReplyOffset, lastReply))
                throw new InvalidDataException("Invalid or changed projectile exchange.");
            acknowledged = ack;
            return sequence == requests ? 0 : size;
        }
        // A hint for a camera-only dispatch. Do not consume a generation
        // or bypass byte/identity validation in ReadProjectile. A busy
        // producer is always left for the next normal pass.
        public bool HasProjectile() {
            if (!Acquire(flightLock, 0)) return false;
            try { return flight.ReadInt32(4) > requests; }
            finally { flightLock.ReleaseMutex(); }
        }
        public string ReadProjectile() {
            if (!Acquire(flightLock, 0)) { flightBusy++; return null; }
            try {
                int size = NextRequestSize();
                if (size == 0) { flightEmpty++; return null; }
                byte[] data = new byte[size];
                if (flight.ReadArray(FlightHeader, data, 0, size) != size)
                    throw new InvalidDataException("Short projectile request.");
                string text = Utf8.GetString(data);
                lastRequest = data;
                requests++;
                // The regular poll may have beaten the idle wait. Drain that
                // hint before the next generation can be acknowledged.
                requestReady.WaitOne(0);
                return text;
            } finally { flightLock.ReleaseMutex(); }
        }
        public void PublishProjectile(long sequence, string reply) {
            if (sequence != requests || sequence != replies + 1 || string.IsNullOrEmpty(reply) ||
                reply.Length > MaxReply || Utf8.GetByteCount(reply) > MaxReply)
                throw new InvalidDataException("Unexpected projectile reply.");
            var data = Utf8.GetBytes(reply);
            if (!Acquire(flightLock, 8)) throw new TimeoutException("Projectile reply lock unavailable.");
            try {
                if (NextRequestSize() != 0 || sequence != requests || sequence != replies + 1)
                    throw new InvalidDataException("Projectile request changed before reply.");
                flight.WriteArray(ReplyOffset, data, 0, data.Length);
                flight.Write(16, data.Length);
                flight.Write(12, (int)sequence);
                lastReply = data;
                replies++;
            } finally { flightLock.ReleaseMutex(); }
            replyReady.Set();
        }

        // Shutdown evidence only. An unanswered final request must not
        // erase the last matched reply or copy unaccepted shared bytes.
        public void SaveProjectiles(string requestFile, string replyFile) {
            if (lastRequest.Length == 0) return;
            if (lastReply.Length != 0 && File.Exists(replyFile))
                throw new IOException("Projectile reply archive already exists.");
            using var request = new FileStream(requestFile, FileMode.CreateNew, FileAccess.Write, FileShare.None);
            using var reply = lastReply.Length == 0 ? null :
                new FileStream(replyFile, FileMode.CreateNew, FileAccess.Write, FileShare.None);
            request.Write(lastRequest);
            reply?.Write(lastReply);
        }
        // A single commit keeps both camera payloads on the same admitted
        // readback. Either reader may skip generations independently.
        public long Publish(byte[] aim, byte[] view, long requestUtcMs) {
            if (aim == null || aim.Length < 2 || aim.Length > MaxCamera ||
                view == null || view.Length < 2 || view.Length > MaxCamera)
                throw new InvalidDataException("Camera packet outside envelope.");
            if (!Acquire(cameraLock, 2)) { busy++; return 0; }
            long now;
            try {
                if (camera.ReadInt32(0) != CameraMagic || camera.ReadInt32(4) != sent ||
                    sent >= LastGeneration) throw new InvalidDataException("Camera writer identity changed.");
                now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                if (requestUtcMs <= 0 || requestUtcMs > now + 50 || now - requestUtcMs > 250) { stale++; return 0; }
                camera.WriteArray(Header, aim, 0, aim.Length);
                camera.WriteArray(Header + MaxCamera, view, 0, view.Length);
                camera.Write(8, aim.Length);
                camera.Write(12, view.Length);
                camera.Write(4, ++sent);
                lastAim = aim;
                lastView = view;
            } finally { cameraLock.ReleaseMutex(); }
            // Report the committed publication, never the earlier TTL check.
            long published = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            aimReady.Set();
            viewReady.Set();
            return published;
        }

        // Disposable live probes can sample the same latest camera without
        // consuming the guest's event or waking its input channel.
        public static string InspectAim(string run) {
            string key = Key(run, false);
            using var map = MemoryMappedFile.OpenExisting(key, MemoryMappedFileRights.Read);
            using var access = map.CreateViewAccessor(0, Header + 2 * MaxCamera, MemoryMappedFileAccess.Read);
            using var mutex = Mutex.OpenExisting(key + "_lock");
            if (!Acquire(mutex, 8)) throw new TimeoutException("Camera inspection lock unavailable.");
            try {
                int generation = access.ReadInt32(4), count = access.ReadInt32(8);
                if (access.ReadInt32(0) != CameraMagic || generation < 1 || generation > LastGeneration ||
                    count < 2 || count > MaxCamera)
                    throw new InvalidDataException("No complete gameplay camera.");
                byte[] buffer = new byte[count];
                if (access.ReadArray(Header, buffer, 0, count) != count)
                    throw new InvalidDataException("Short camera read.");
                return Utf8.GetString(buffer);
            } finally { mutex.ReleaseMutex(); }
        }

        public void SaveLast(string aimFile, string viewFile) {
            if (lastAim == null) return;
            using var a = new FileStream(aimFile, FileMode.CreateNew, FileAccess.Write, FileShare.None);
            using var v = new FileStream(viewFile, FileMode.CreateNew, FileAccess.Write, FileShare.None);
            a.Write(lastAim);
            v.Write(lastView);
        }
        public void Dispose() {
            flight?.Dispose();
            flights?.Dispose();
            replyReady?.Dispose();
            requestReady?.Dispose();
            flightLock?.Dispose();
            camera?.Dispose();
            pose?.Dispose();
            cameras?.Dispose();
            poses?.Dispose();
            walkReady?.Dispose();
            startPending?.Dispose();
            viewReady?.Dispose();
            aimReady?.Dispose();
            cameraLock?.Dispose();
            poseLock?.Dispose();
        }
    }
}

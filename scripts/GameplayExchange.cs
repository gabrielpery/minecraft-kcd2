// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.IO;
using System.IO.MemoryMappedFiles;
using System.Text;
using System.Threading;

namespace MineCome.Probes {
    // Created before the connected client starts. One writer per mapping,
    // same UTF-8 payloads and validators as the file transport. Notifications
    // schedule reads only. Never turn repeated bytes into a new observation.
    public sealed class GameplayExchange : IDisposable {
        const int Header = 16, MaxPose = 20480, MaxCamera = 4096;
        const int PoseMagic = 0x3150434D, CameraMagic = 0x3143434D; // MCP1, MCC1
        const int LastGeneration = 10000000;
        static readonly UTF8Encoding Utf8 = new(false, true);
        readonly MemoryMappedFile poses, cameras;
        readonly MemoryMappedViewAccessor pose, camera;
        readonly Mutex poseLock, cameraLock;
        readonly EventWaitHandle aimReady, viewReady, walkReady;
        public WaitHandle WalkReady => walkReady;
        readonly byte[] poseBytes = new byte[MaxPose];
        int consumed, sent, busy, overwritten, reads, stale;
        byte[] lastAim, lastView;
        public string Run { get; }
        public object Counters() => new { received=reads, coalesced=overwritten, published=sent, busy, stale };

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
            string p = Key(run, true), c = Key(run, false);
            try {
                poseLock = NewLock(p);
                cameraLock = NewLock(c);
                walkReady = NewSignal(p + "_walk");
                aimReady = NewSignal(c + "_aim");
                viewReady = NewSignal(c + "_view");
                poses = MemoryMappedFile.CreateNew(p, Header + MaxPose);
                cameras = MemoryMappedFile.CreateNew(c, Header + 2 * MaxCamera);
                pose = poses.CreateViewAccessor(0, Header + MaxPose);
                camera = cameras.CreateViewAccessor(0, Header + 2 * MaxCamera);
                pose.Write(0, PoseMagic);
                camera.Write(0, CameraMagic);
            } catch { Dispose(); throw; }
        }

        static bool Acquire(Mutex mutex, int ms) {
            try { return mutex.WaitOne(ms); }
            catch (AbandonedMutexException) {
                mutex.ReleaseMutex();
                throw new InvalidDataException("Abandoned gameplay mapping.");
            }
        }

        public string ReadPose() {
            // A regular read supersedes a pending continuing-stride hint.
            // Consume it before reading, never after a newer commit.
            walkReady.WaitOne(0);
            if (!Acquire(poseLock, 0)) { busy++; return null; }
            int count;
            try {
                int generation = pose.ReadInt32(4);
                count = pose.ReadInt32(8);
                if (pose.ReadInt32(0) != PoseMagic || pose.ReadInt32(12) != 0 ||
                    generation < consumed || generation > LastGeneration ||
                    (generation == 0 ? count != 0 : count < 2 || count > MaxPose))
                    throw new InvalidDataException("Invalid movement snapshot header.");
                if (generation == consumed) return null;
                if (pose.ReadArray(Header, poseBytes, 0, count) != count)
                    throw new InvalidDataException("Incomplete movement snapshot.");
                overwritten += generation - consumed - 1;
                consumed = generation;
                reads++;
            } finally { poseLock.ReleaseMutex(); }
            return Utf8.GetString(poseBytes, 0, count);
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
            camera?.Dispose();
            pose?.Dispose();
            cameras?.Dispose();
            poses?.Dispose();
            walkReady?.Dispose();
            viewReady?.Dispose();
            aimReady?.Dispose();
            cameraLock?.Dispose();
            poseLock?.Dispose();
        }
    }
}

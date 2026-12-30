// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading.Tasks;

namespace MineCome.Probes
{
    // The sound engine's successful OpenAL submission cannot see a per-app
    // Windows mute. Inspect only active, single-process render sessions for
    // the verified Play client. No playback, capture, gain or routing changes.
    public sealed class PlayAudio
    {
        public string Device { get; private set; }
        public bool Muted { get; private set; }
        public float Volume { get; private set; }

        private PlayAudio() {}

        // The worker owns its COM objects. Never hold up the game or HUD lease
        // when a machine lacks a sound endpoint or an audio driver stalls.
        public static Task<PlayAudio> InspectAsync(int pid, long start, string executable)
        {
            return Task.Run(() => {
                try
                {
                    if (!OperatingSystem.IsWindows() || pid <= 0 || start <= 0 ||
                        !Path.IsPathFullyQualified(executable) ||
                        !string.Equals(Path.GetFileName(executable), "java.exe", StringComparison.OrdinalIgnoreCase))
                        return null;
                    using var process = Process.GetProcessById(pid);
                    if (process.HasExited || process.StartTime.ToUniversalTime().ToFileTimeUtc() != start ||
                        !string.Equals(process.MainModule.FileName, Path.GetFullPath(executable), StringComparison.OrdinalIgnoreCase))
                        return null;
                    var snapshot = ReadOutput(pid);
                    return process.HasExited ? null : snapshot;
                }
                catch (Exception) { return null; } // Optional advisory only.
            });
        }

        // Release only interfaces created by this worker, once per returned
        // COM object. Casts of the same session share a single lifetime.
        readonly struct Owned : IDisposable
        {
            readonly object value;
            public Owned(object value) { this.value = value; }
            public void Dispose() { Marshal.ReleaseComObject(value); }
        }

        private static PlayAudio ReadOutput(int pid)
        {
            var enumerator = (IDevices)new DeviceEnumerator();
            using var releaseEnumerator = new Owned(enumerator);
            enumerator.EnumAudioEndpoints(0, 1, out var outputs); // eRender, DEVICE_STATE_ACTIVE
            using var releaseOutputs = new Owned(outputs);
            outputs.GetCount(out uint count);
            PlayAudio blocked = null;
            for (uint i = 0; i < count; i++)
            {
                outputs.Item(i, out var output);
                using var releaseOutput = new Owned(output);
                var iid = typeof(IManager).GUID;
                output.Activate(ref iid, 23, IntPtr.Zero, out var manager); // CLSCTX_ALL
                using var releaseManager = new Owned(manager);
                manager.GetSessionEnumerator(out var sessions);
                using var releaseSessions = new Owned(sessions);
                sessions.GetCount(out int n);
                for (int j = 0; j < n; j++)
                {
                    sessions.GetSession(j, out var session);
                    using var releaseSession = new Owned(session);
                    var owner = (IOwner)session;
                    // AUDCLNT_S_NO_SINGLE_PROCESS also returns a PID.
                    if (owner.GetProcessId(out uint id) != 0 || id != pid) continue;
                    owner.GetState(out int state);
                    if (state != 1) continue; // AudioSessionStateActive
                    var level = (ILevel)session;
                    level.GetMasterVolume(out float value);
                    level.GetMute(out bool mute);
                    if (!float.IsFinite(value) || value < 0 || value > 1) return null;
                    var result = new PlayAudio { Muted = mute, Volume = value, Device = Name(output) };
                    // A second active endpoint might be audible.
                    if (!mute && value > 0) return result;
                    blocked ??= result;
                }
            }
            return blocked;
        }

        private static string Name(IDevice device)
        {
            try
            {
                device.OpenPropertyStore(0, out var properties); // STGM_READ
                using var releaseProperties = new Owned(properties);
                var key = new PropertyKey { Format = new Guid("a45c254e-df1c-4efd-8020-67d146a850e0"), Id = 14 };
                properties.GetValue(ref key, out var value);
                try { return value.Type == 31 ? Marshal.PtrToStringUni(value.String) : null; } // VT_LPWSTR
                finally { PropVariantClear(ref value); }
            }
            catch (COMException) { return null; }
        }
        // Windows SDK 10.0.26100.0 um/{mmdeviceapi,audiopolicy,audioclient,
        // propsys,functiondiscoverykeys_devpkey}.h. Only the getters below are
        // used. Empty declarations reserve preceding COM slots (never called).
        [StructLayout(LayoutKind.Sequential)]
        struct PropertyKey { public Guid Format; public uint Id; }
        [StructLayout(LayoutKind.Explicit, Size=24)]
        struct PropVariant { [FieldOffset(0)] public ushort Type; [FieldOffset(8)] public IntPtr String; }
        [DllImport("ole32.dll")] static extern int PropVariantClear(ref PropVariant value);

        [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")] class DeviceEnumerator {}
        [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface IDevices { void EnumAudioEndpoints(int flow, uint flags, out IOutputs devices); }
        [ComImport, Guid("0BD7A1BE-7A1A-44DB-8397-CC5392387B5E"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface IOutputs { void GetCount(out uint count); void Item(uint index, out IDevice value); }
        [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface IDevice {
            void Activate(ref Guid iid, uint context, IntPtr parameters, out IManager manager);
            void OpenPropertyStore(uint access, out IProperties properties);
        }
        [ComImport, Guid("886d8eeb-8cf2-4446-8d02-cdba1dbdcf99"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface IProperties { void Slot0(); void Slot1(); void GetValue(ref PropertyKey key, out PropVariant value); }
        [ComImport, Guid("77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface IManager { void Slot0(); void Slot1(); void GetSessionEnumerator(out ISessions value); }
        [ComImport, Guid("E2F5BB11-0570-40CA-ACDD-3AA01277DEE8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface ISessions { void GetCount(out int count); void GetSession(int index, [MarshalAs(UnmanagedType.IUnknown)] out object value); }
        [ComImport, Guid("BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface IOwner {
            void GetState(out int state); void Slot1(); void Slot2(); void Slot3(); void Slot4();
            void Slot5(); void Slot6(); void Slot7(); void Slot8(); void Slot9(); void Slot10();
            [PreserveSig] int GetProcessId(out uint pid);
        }
        [ComImport, Guid("87CE5498-68D6-44E5-9215-6DA47EF883D8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface ILevel {
            void Slot0(); void GetMasterVolume(out float volume); void Slot2();
            void GetMute([MarshalAs(UnmanagedType.Bool)] out bool mute);
        }
    }
}

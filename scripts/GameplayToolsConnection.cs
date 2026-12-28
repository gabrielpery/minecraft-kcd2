// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.IO;
using System.Net.Http;
using System.Threading;
using System.Threading.Tasks;

namespace MineCome.Probes
{
    // The validated snapshot remains authoritative. One per-run event lets a
    // first stride interrupt an idle or camera wait. A confirmed continuing stride
    // can also signal early in a mapped camera interval. No ordinary tick,
    // camera, position or identity is taken from this notification.
    public sealed class GameplayPoseSignal : IDisposable
    {
        private readonly EventWaitHandle ready;
        private readonly WaitHandle[] waits;
        private int wakes, timeouts;
        public GameplayPoseSignal(string run, WaitHandle cancellation)
        {
            if (run == null || run.Length != 32 || !System.Text.RegularExpressions.Regex.IsMatch(run, "^[0-9a-f]{32}$"))
                throw new ArgumentException("Invalid gameplay run.", nameof(run));
            ready = new EventWaitHandle(false, EventResetMode.AutoReset,
                @"Local\MineComeFirstStride_" + run, out bool created);
            if (!created)
            {
                ready.Dispose();
                throw new IOException("First-stride event already in use.");
            }
            waits = new WaitHandle[] { cancellation, ready };
        }
        public void Wait(int milliseconds)
        {
            int which = WaitHandle.WaitAny(waits, milliseconds);
            if (which == 1) wakes++;
            else if (which == WaitHandle.WaitTimeout) timeouts++;
        }
        // Probe between camera receipt polls. A miss is not an idle timeout.
        public bool TryTake()
        {
            if (WaitHandle.WaitAny(waits, 0) != 1) return false;
            wakes++;
            return true;
        }
        public object Counters() => new { wakes, timeouts };
        public void Dispose() => ready.Dispose();
    }

    // One owner and at most one in-flight request. A console GET can change
    // gameplay. Never let a pooled HTTP retry repeat it on a new connection.
    public sealed class GameplayToolsConnection : IDisposable
    {
        private HttpClient client;
        private int port;
        private bool busy, disposed;
        public int Requests { get; private set; }
        public int Connections { get; private set; }

        public HttpClient Begin(int targetPort)
        {
            if (disposed || busy || (port != 0 && port != targetPort))
                throw new InvalidOperationException("Invalid gameplay connection lifetime or port.");
            if (client == null)
            {
                int opened = 0;
                var handler = new SocketsHttpHandler {
                    UseProxy = false, AllowAutoRedirect = false, UseCookies = false,
                    MaxConnectionsPerServer = 1,
                    // The filter runs before writing any HTTP bytes to a
                    // new stream, including a transparent retry by .NET.
                    PlaintextStreamFilter = (context, token) => {
                        if (Interlocked.Exchange(ref opened, 1) != 0)
                            throw new IOException("Refusing a gameplay command reconnect.");
                        Connections++;
                        return new ValueTask<Stream>(context.PlaintextStream);
                    }
                };
                client = new HttpClient(handler) { Timeout = Timeout.InfiniteTimeSpan };
                port = targetPort;
            }
            busy = true;
            Requests++;
            return client;
        }

        public void End(bool reusable)
        {
            if (!reusable) { client?.Dispose(); client = null; }
            busy = false;
        }

        public void Dispose() { disposed = true; End(false); }
    }
}

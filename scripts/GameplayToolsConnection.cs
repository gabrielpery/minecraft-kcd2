// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.IO;
using System.Net.Http;
using System.Threading;
using System.Threading.Tasks;

namespace MineCome.Probes
{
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

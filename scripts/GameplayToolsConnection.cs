// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.IO;
using System.Diagnostics;
using System.Net.Http;
using System.Threading;
using System.Threading.Tasks;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace MineCome.Probes
{
    // A first stride can already be on its way just before a view is due.
    // Bank only actual time lost between direct dispatches. Preserve the
    // 50 Hz long-run ceiling. Regular first steps retain a 10 ms minimum.
    // This worker-local hint never acknowledges, holds or predicts a pose.
    public sealed class GameplayStepCadence
    {
        const double Interval = 20, MaxAdvance = 10, WalkAdvance = 3;
        // Keep the full first-step allowance. Only a surplus from earlier
        // late dispatches may join a continuing step to an imminent view.
        double priorDx, priorDy, priorLength2;
        public bool JoinedWalk { get; private set; }
        public bool StartsWalk { get; private set; }
        public bool Resting => since >= 0 && previous - since >= 100 && !turning;
        bool turning;
        double dispatched = -1, spare, departureCredit, since = -1, previous = -1, lastX, lastY, lastZ;

        // An accepted step can arrive before its view has earned enough
        // credit, or with a previous reply still outstanding. Keep the
        // earliest eligible interval for ONE later standalone sample.
        // Only the next actual dispatch spends the shared credit.
        public double FollowInterval { get; private set; } = Interval;
        double viewX, viewY, viewZ;
        bool haveDirection;
        // Credit is earned by real late dispatches. Spend at most 1/300 s
        // of it after an observed turn, including vertical look and third
        // person. No stale frame, inferred motion or outstanding view can
        // schedule a catch-up burst. Pair() shares the same credit.
        public double AfterView(double at, double x, double y, double z)
        {
            double length2 = x*x + y*y + z*z;
            if (dispatched < 0 || !(at >= dispatched && at-dispatched < 1000d/60) ||
                !(length2 > .99 && length2 < 1.01)) {
                haveDirection = false;
                return Interval;
            }
            double dx = x-viewX, dy = y-viewY, dz = z-viewZ;
            turning = haveDirection && dx*dx + dy*dy + dz*dz > .000025;
            haveDirection = true;
            viewX=x; viewY=y; viewZ=z;
            return turning ? Math.Max(1000d/60, Interval-spare) : Interval;
        }

        // A slow KCD frame can keep a heartbeat on the single HTTP
        // connection for its entire duration. At rest, leave part of the
        // NEXT frame open for a step before polling again. Use consecutive
        // direct replies and both clocks, never just a late worker wake.
        // This can change only an interruptible idle wait, never a pose,
        // a pending reply or the dispatch budget.
        double engineAt, observedAt, idleUntil, idleX, idleY, idleZ;
        bool slowReply, reserved, regular;
        public double AfterView(double at, double x, double y, double z, double engineSeconds, double httpMs)
        {
            double interval = AfterView(at,x,y,z);
            double dt = (engineSeconds-engineAt)*1000, gap = at-observedAt;
            double dx = x-idleX, dy = y-idleY, dz = z-idleZ;
            double length2 = x*x + y*y + z*z;
            bool valid = dispatched >= 0 && at >= dispatched && at-dispatched < 50 &&
                httpMs > 0 && httpMs <= at-dispatched && engineSeconds > 0 &&
                double.IsFinite(engineSeconds) && length2 > .99 && length2 < 1.01;
            bool slow = valid && httpMs >= 21;
            bool same = valid && engineAt > 0 && dx*dx+dy*dy+dz*dz <= .000025;
            bool steady = same && dt >= 27 && dt <= 42 && Math.Abs(dt-gap) <= 7;
            // A turn seen before a slow spell must not lock out the wait
            // indefinitely. Two consistent slow samples prove it has stopped.
            if (steady && slowReply && slow) turning = false;
            bool reserve = Resting && steady && slowReply && (slow || (reserved && httpMs >= 6));
            // A steady 100–110 FPS host often reports two native frames
            // in just under 20 ms. Keep that phase interruptible too.
            // Leave 6 ms for preparation and game dispatch, or 9 ms on
            // a slow frame. No interval credit is spent until Dispatched.
            bool normal = same && Resting && dt >= 18 && dt <= 25 &&
                Math.Abs(dt-gap) <= 4 && at-dispatched < 1000d/60;
            idleUntil = reserve ? at + Math.Min(24, dt-9) :
                normal && regular ? at + Math.Min(16, dt-6) : 0;
            regular = normal;
            slowReply = slow || reserve;
            engineAt = valid ? engineSeconds : 0;
            observedAt=at; idleX=x; idleY=y; idleZ=z;
            reserved = reserve;
            return interval;
        }
        public int IdleMilliseconds(double now) =>
            Resting && now >= observedAt && now < idleUntil ? (int)(idleUntil-now) : 0;

        public void Dispatched(double at)
        {
            if (dispatched >= 0) {
                double earned = at - dispatched - Interval;
                // One confirmed departure can use otherwise discarded idle
                // time. These are two caps on the SAME credit, never additive.
                departureCredit = Resting
                    ? Math.Clamp(Math.Max(departureCredit, spare) + earned, 0, Interval)
                    : 0;
                spare = Math.Clamp(spare + earned, 0, MaxAdvance + WalkAdvance);
            }
            idleUntil = 0;
            dispatched = at;
            FollowInterval = Interval;
        }

        // Snapshot only the scheduling inputs at a measured departure,
        // before Pair consumes the previous rest and dispatch credit.
        public object DepartureWindow(double at, double source, bool solo, bool pending) => new {
            source_gap_ms = previous < 0 ? -1 : source - previous,
            still_ms = since < 0 ? -1 : source - since,
            dispatch_gap_ms = dispatched < 0 ? -1 : at - dispatched,
            ordinary_credit_ms = Math.Min(spare, MaxAdvance),
            departure_credit_ms = departureCredit,
            turning, solo, pending
        };

        public bool Pair(double at, double source, double x, double y, double z, bool ordinary, bool solo = true, bool confirmedStart = false)
        {
            FollowInterval = Interval;
            JoinedWalk = StartsWalk = false;
            double dx = x - lastX, dy = y - lastY, dz = z - lastZ;
            double distance2 = dx*dx + dy*dy;
            lastX = x; lastY = y; lastZ = z;
            bool continuous = ordinary && previous >= 0 && source > previous && source - previous <= 100;
            previous = ordinary ? source : -1;
            bool stride = continuous && distance2 > .000025 && Math.Abs(dz) <= .08 &&
                          distance2 + dz*dz <= .32*.32;
            double dot = priorDx*dx + priorDy*dy;
            bool along = stride && priorLength2 > 0 && dot > 0 && dot*dot >= .92*.92*priorLength2*distance2;
            priorDx = dx; priorDy = dy; priorLength2 = stride ? distance2 : 0;
            if (!continuous || Math.Abs(dz) > .08 || (distance2 <= .000025 && Math.Abs(dz) >= .0001)) {
                since = ordinary ? source : -1;
                return false;
            }
            if (distance2 <= .000025) {
                if (since < 0) since = source;
                return false;
            }
            bool first = since >= 0 && source - since >= 100 && distance2 + dz*dz <= .32*.32;
            since = -1;
            StartsWalk = first && solo && dispatched >= 0 && at >= dispatched;
            double elapsed = at - dispatched;
            if (!solo || dispatched < 0 || !(elapsed >= 0 && elapsed < Interval)) return false;
            if (!first) {
                // Never wait for a camera or form a pair on a reversal.
                // The caller still forbids pending replies and other work.
                JoinedWalk = along && elapsed >= Interval - WalkAdvance &&
                             spare >= MaxAdvance + (Interval - elapsed);
                return JoinedWalk;
            }
            FollowInterval = Interval - Math.Min(spare, MaxAdvance);
            // The previous view must already be closed by the caller. Join
            // the unavoidable ground pose, never send a second command.
            return elapsed >= FollowInterval ||
                   (confirmedStart && !turning && elapsed > 0 && elapsed >= Interval - departureCredit);
        }
    }

    // Windows SDK 10.0.28000 synchapi.h SetWaitableTimer (543..550),
    // CREATE_WAITABLE_TIMER_HIGH_RESOLUTION / CreateWaitableTimerExW
    // (639..654), winnt.h TIMER_MODIFY_STATE | SYNCHRONIZE. Use a private
    // one-shot timer, never change the machine's clock resolution. A timed
    // managed wait can otherwise turn a 1-2 ms poll into a whole 15 ms tick.
    sealed class GameplayDeadline : WaitHandle
    {
        [DllImport("kernel32.dll", ExactSpelling=true)]
        [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
        static extern SafeWaitHandle CreateWaitableTimerExW(IntPtr security, IntPtr name, uint flags, uint access);

        [DllImport("kernel32.dll", ExactSpelling=true)]
        [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
        static extern bool SetWaitableTimer(SafeWaitHandle timer, ref long due, int period,
            IntPtr completion, IntPtr context, bool resume);

        private GameplayDeadline(SafeWaitHandle handle) { SafeWaitHandle = handle; }
        public static GameplayDeadline Open()
        {
            if (!OperatingSystem.IsWindowsVersionAtLeast(10, 0, 17134)) return null;
            var handle = CreateWaitableTimerExW(IntPtr.Zero, IntPtr.Zero, 2, 0x00100002);
            if (!handle.IsInvalid) return new GameplayDeadline(handle);
            handle.Dispose();
            return null;
        }

        public bool Arm(int milliseconds)
        {
            // Negative LARGE_INTEGER values are relative, in 100 ns units.
            long due = -(long)milliseconds * TimeSpan.TicksPerMillisecond;
            return SetWaitableTimer(SafeWaitHandle, ref due, 0, IntPtr.Zero, IntPtr.Zero, false);
        }
    }

    // The validated snapshot remains authoritative. One per-run event lets a
    // first stride interrupt an idle or camera wait. A confirmed continuing stride
    // can also signal early in a mapped camera interval. No ordinary tick,
    // camera, position or identity is taken from this notification.
    public sealed class GameplayPoseSignal : IDisposable
    {
        private readonly EventWaitHandle ready;
        private readonly WaitHandle[] waits;
        private int wakes, timeouts, cameraInterrupts;
        private readonly WaitHandle[] cameraWaits = new WaitHandle[3];
        private readonly WaitHandle[] timedIdle, timedCamera;
        private readonly GameplayDeadline clock;
        private int timerWaits, timerFires, walkWakes, walkLate, projectileWakes;
        private readonly WaitHandle[] idle, walking, timedWalking;
        public GameplayPoseSignal(string run, WaitHandle cancellation) : this(run, cancellation, null) { }
        public GameplayPoseSignal(string run, WaitHandle cancellation, WaitHandle projectile)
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
            // The exchange owns the optional request event. Only interrupt
            // idle time. Never consume it as a first stride, a camera reply
            // or permission to skip the normal validation pass.
            idle = projectile == null ? waits : new WaitHandle[] { cancellation, ready, projectile };
            walking = new WaitHandle[idle.Length + 1];
            idle.CopyTo(walking, 0);
            clock = GameplayDeadline.Open();
            if (clock != null) {
                timedIdle = new WaitHandle[idle.Length + 1];
                idle.CopyTo(timedIdle, 0);
                timedIdle[idle.Length] = clock;
                timedWalking = new WaitHandle[walking.Length + 1];
                idle.CopyTo(timedWalking, 0);
                timedWalking[walking.Length] = clock;
                timedCamera = new WaitHandle[] { cancellation, null, ready, clock };
            }
        }
        // The managed timeout remains in place even if arming fails.
        // A new relative deadline also resets a previous signal when
        // a stride or camera won the last wait.
        private int WaitEither(WaitHandle[] fallback, WaitHandle[] timed, int milliseconds, bool alreadyArmed = false)
        {
            if (timed == null || milliseconds <= 0 || (!alreadyArmed && !clock.Arm(milliseconds)))
                return WaitHandle.WaitAny(fallback, milliseconds);
            if (!alreadyArmed) timerWaits++;
            int which = WaitHandle.WaitAny(timed, milliseconds);
            if (which != timed.Length - 1) return which;
            timerFires++;
            return WaitHandle.WaitTimeout;
        }
        public bool PreciseWait => clock != null;
        public void Wait(int milliseconds)
        {
            int which = WaitEither(idle, timedIdle, milliseconds);
            if (which == 1) wakes++;
            else if (which == 2) projectileWakes++;
            else if (which == WaitHandle.WaitTimeout) timeouts++;
        }
        // This worker has the dispatch clock. A continuing step may
        // interrupt idle time only if at least 10 ms of this actual
        // interval remains. Never put it ahead of a pending reply.
        public static bool WalkFits(double elapsed, double interval) =>
            elapsed >= 0 && interval >= 1000d/60 && interval <= 20 && elapsed <= interval - 10;

        public void WaitBetweenViews(WaitHandle stride, int milliseconds, double elapsed, double interval)
        {
            if (stride == null || !WalkFits(elapsed, interval)) { Wait(milliseconds); return; }
            walking[idle.Length] = stride;
            if (timedWalking != null) timedWalking[idle.Length] = stride;
            int previousArms = timerWaits;
            long start = Stopwatch.GetTimestamp();
            int which = WaitEither(walking, timedWalking, milliseconds);
            if (which == 1) wakes++;
            else if (which == WaitHandle.WaitTimeout) timeouts++;
            else if (idle.Length == 3 && which == 2) projectileWakes++;
            else if (which == idle.Length) {
                double waited = Stopwatch.GetElapsedTime(start).TotalMilliseconds;
                if (WalkFits(elapsed + waited, interval)) { walkWakes++; return; }
                // Crossing the cutoff must not produce an extra HTTP
                // request. Finish the original wait with first-step and
                // cancellation interrupts still active.
                walkLate++;
                int remaining = Math.Max(0, milliseconds - (int)waited);
                int result = previousArms == timerWaits
                    ? WaitHandle.WaitAny(idle, remaining)
                    : WaitEither(idle, timedIdle, remaining, true);
                if (result == 1) wakes++;
                else if (result == 2) projectileWakes++;
                else if (result == WaitHandle.WaitTimeout) timeouts++;
            }
        }
        // Probe between camera receipt polls. A miss is not an idle timeout.
        public bool TryTake()
        {
            if (WaitHandle.WaitAny(waits, 0) != 1) return false;
            wakes++;
            return true;
        }
        // A first step can land after the pose poll but before dispatch
        // of a due, read-only camera. Recheck once per previous view.
        // A stale event must never postpone the same view twice.
        private long lastRecheck;
        private int rechecks, anticipated, joinedStarts;
        // A press can race an otherwise idle camera a few milliseconds
        // before the first accepted server packet. Yield once, only before
        // dispatch and only using the precise timer. Cancellation, a real
        // packet and a projectile all interrupt this wait. A timeout still
        // goes back through the full worker pass with the original view ID.
        public bool TryRecheck(long sequence, WaitHandle pressing, bool resting)
        {
            if (TryRecheck(sequence)) return true;
            if (sequence <= lastRecheck || !resting || clock == null || pressing == null ||
                waits[0].WaitOne(0) || !pressing.WaitOne(0) || !clock.Arm(6)) return false;
            lastRecheck = sequence;
            anticipated++;
            timerWaits++;
            int which = WaitEither(idle, timedIdle, 6, true);
            if (which == 1) { wakes++; joinedStarts++; }
            else if (which == 2) projectileWakes++;
            return true;
        }
        public bool TryRecheck(long sequence)
        {
            if (sequence <= lastRecheck || !TryTake()) return false;
            lastRecheck = sequence;
            rechecks++;
            return true;
        }
        // The direct camera file can arrive from a game timer after
        // HTTP has already completed. Keep cancellation first and read
        // an arrived camera before consuming a simultaneous stride.
        public bool WaitForCamera(WaitHandle camera, int milliseconds)
        {
            if (camera == null || milliseconds < 0 || milliseconds > 20)
                throw new ArgumentException("Invalid camera wait");
            cameraWaits[0] = waits[0];
            cameraWaits[1] = camera;
            cameraWaits[2] = ready;
            if (timedCamera != null) timedCamera[1] = camera;
            if (WaitEither(cameraWaits, timedCamera, milliseconds) != 2) return false;
            wakes++;
            cameraInterrupts++;
            return true;
        }
        public object Counters() => new { wakes, timeouts, cameraInterrupts, rechecks, anticipated, joinedStarts, timerWaits, timerFires, walkWakes, walkLate, projectileWakes };
        public void Dispose() { clock?.Dispose(); ready.Dispose(); }
    }

    // The console truncates long URLs. Validate the complete plan before
    // sending anything, and split only between caller-owned statements.
    // The usual pose plus camera needs a single encoding and no list.
    public sealed class GameplayToolsRequest
    {
        const string Prefix = "/api/System/Console/ExecuteString?command=";
        const int MaxUrl = 2000;
        public string Command { get; }
        public string PathAndQuery { get; }
        GameplayToolsRequest(string body, string flush)
        {
            Command = "#" + body + flush;
            PathAndQuery = Prefix + Uri.EscapeDataString(Command);
        }
        public static GameplayToolsRequest[] Plan(string run, string[] bodies)
        {
            if (run == null || run.Length != 32 ||
                !System.Text.RegularExpressions.Regex.IsMatch(run, "^[0-9a-f]{32}$") ||
                bodies == null || bodies.Length == 0 || bodies.Length > 8)
                throw new InvalidDataException("Invalid gameplay console batch.");
            int size = 0;
            foreach (var body in bodies) {
                if (string.IsNullOrWhiteSpace(body) || body.Length > MaxUrl)
                    throw new InvalidDataException("Invalid gameplay console statement.");
                size += body.Length;
            }
            string flush = ";System.LogAlways('[MineComeGameplayFlush] " + run + "')";
            if (size + Prefix.Length + flush.Length <= MaxUrl) {
                var batch = new GameplayToolsRequest(string.Join(";", bodies), flush);
                if (batch.PathAndQuery.Length <= MaxUrl) return new[] { batch };
            }
            var result = new System.Collections.Generic.List<GameplayToolsRequest>();
            string pending = null;
            GameplayToolsRequest last = null;
            foreach (var body in bodies) {
                string combined = pending == null ? body : pending + ";" + body;
                var next = new GameplayToolsRequest(combined, flush);
                if (last != null && next.PathAndQuery.Length > MaxUrl) {
                    result.Add(last);
                    combined = body;
                    next = new GameplayToolsRequest(body, flush);
                }
                if (next.PathAndQuery.Length > MaxUrl)
                    throw new InvalidDataException("One gameplay console statement exceeds the encoded request bound.");
                pending = combined;
                last = next;
            }
            result.Add(last);
            return result.ToArray();
        }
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

        // A CancellationTokenSource timer runs on a pool thread. During a
        // foreground transition its callback can run after the movement
        // lease. Enforce the same deadline on the owning thread as well.
        // A result that loses the race is never published or retried.
        static T AwaitIo<T>(Task<T> operation, CancellationTokenSource cancellation, long expiresAt)
        {
            if (!operation.IsCompleted) {
                long left = expiresAt - Environment.TickCount64;
                if (left > 0) {
                    try { operation.Wait((int)Math.Min(left, int.MaxValue)); }
                    catch (AggregateException) { return operation.GetAwaiter().GetResult(); }
                }
                if (!operation.IsCompleted) {
                    // A late HTTP response still owns its content. Observe
                    // its fault or close it even if cancellation was delayed.
                    _ = operation.ContinueWith(late => {
                        if (late.IsFaulted) { _ = late.Exception; }
                        else if (late.Status == TaskStatus.RanToCompletion && late.Result is IDisposable result)
                            result.Dispose();
                    }, CancellationToken.None, TaskContinuationOptions.ExecuteSynchronously, TaskScheduler.Default);
                    cancellation.Cancel();
                    throw new OperationCanceledException(cancellation.Token);
                }
            }
            return operation.GetAwaiter().GetResult();
        }
        public HttpResponseMessage AwaitHeaders(Task<HttpResponseMessage> operation, CancellationTokenSource cancellation, long expiresAt)
            => AwaitIo(operation, cancellation, expiresAt);
        public Stream AwaitStream(Task<Stream> operation, CancellationTokenSource cancellation, long expiresAt)
            => AwaitIo(operation, cancellation, expiresAt);
        public int AwaitRead(Task<int> operation, CancellationTokenSource cancellation, long expiresAt)
            => AwaitIo(operation, cancellation, expiresAt);

        public void End(bool reusable)
        {
            if (!reusable) { client?.Dispose(); client = null; }
            busy = false;
        }

        public void Dispose() { disposed = true; End(false); }
    }
}

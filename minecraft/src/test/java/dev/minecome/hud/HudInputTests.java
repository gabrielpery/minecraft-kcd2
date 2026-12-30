package dev.minecome.hud;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinError;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

/** Independent wire fixtures and input ownership checks, plus a local Windows wake event. */
public final class HudInputTests {
    private static final long NOW = 1_800_000_000_000L;
    private static final long EXPIRES = NOW + 60_000;
    private static final String RUN = "0123456789abcdef0123456789abcdef";
    private static final int MAPPING_BYTES = 2_816;
    private static final HudInputProtocol.Identity ID =
        new HudInputProtocol.Identity(RUN, 321, 132_000_000_000_000_000L,
            654, 133_000_000_000_000_000L, EXPIRES);
    private static int checks;

    private static void check(boolean value, String reason) {
        checks++;
        if (!value) throw new AssertionError(reason);
    }

    private static void rejects(Runnable action, String reason) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            checks++;
            return;
        }
        throw new AssertionError("accepted " + reason);
    }

    private static ByteBuffer buffer(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int recordOffset(long sequence) {
        return 256 + (int) ((sequence - 1) % 64) * 40;
    }

    private static void record(byte[] bytes, long sequence, long captured,
                               int kind, int code, float x, float y, int value) {
        int offset = recordOffset(sequence);
        buffer(bytes).putLong(offset, sequence).putLong(offset + 8, captured)
            .putInt(offset + 16, kind).putInt(offset + 20, code)
            .putFloat(offset + 24, x).putFloat(offset + 28, y)
            .putInt(offset + 32, value).putInt(offset + 36, 0);
    }

    private static byte[] mapping(long sequence, int hostState) {
        byte[] bytes = new byte[MAPPING_BYTES];
        ByteBuffer b = buffer(bytes);
        b.put("MCHUDI01".getBytes(StandardCharsets.US_ASCII));
        b.putInt(8, 1).putInt(12, MAPPING_BYTES);
        b.position(16);
        b.put(RUN.getBytes(StandardCharsets.US_ASCII));
        b.putInt(48, 321).putInt(52, 654)
            .putLong(56, 132_000_000_000_000_000L)
            .putLong(64, 133_000_000_000_000_000L)
            .putLong(72, EXPIRES).putLong(80, sequence).putLong(88, NOW)
            .putInt(96, hostState).putInt(100, (int) Math.min(sequence, 64));
        for (long n = Math.max(1, sequence - 63); n <= sequence; n++) {
            record(bytes, n, NOW, (n & 1) == 1 ? 1 : 2, 0x31, 0, 0, 0);
        }
        return bytes;
    }

    private static HudInputProtocol.Snapshot decode(byte[] bytes, long fetched, int previousState) {
        return HudInputProtocol.decode(bytes, ID, fetched, NOW, previousState);
    }

    private static void altered(byte[] original, Consumer<ByteBuffer> mutate, String reason) {
        byte[] bytes = original.clone();
        mutate.accept(buffer(bytes));
        rejects(() -> decode(bytes, 0, 0), reason);
    }

    private static HudInputProtocol.Event event(long sequence, long captured,
                                               int kind, int code, float x, float y, int value) {
        return new HudInputProtocol.Event(sequence, captured, kind, code, x, y, value);
    }

    private static HudInputProtocol.Event key(long sequence, int kind, int code) {
        return event(sequence, NOW, kind, code, 0, 0, 0);
    }

    private static void headerAndIdentity() {
        byte[] empty = mapping(0, 0);
        var initial = decode(empty, 0, 0);
        check(initial.lastSequence() == 0 && initial.hostState() == 0 && initial.events().isEmpty(),
            "waiting mapping contains no events");
        check(initial.heartbeat() == NOW, "heartbeat decoded exactly");
        check(decode(mapping(0, 1), 0, 0).hostState() == 1, "waiting advances to armed");
        check(decode(mapping(0, 2), 0, 0).hostState() == 2, "waiting may close");
        check(decode(mapping(0, 2), 0, 1).hostState() == 2, "armed may close");
        check(decode(mapping(0, 2), 0, 2).events().isEmpty(), "closed polls remain terminal");
        rejects(() -> decode(new byte[MAPPING_BYTES - 1], 0, 0), "short mapping");
        rejects(() -> decode(new byte[MAPPING_BYTES + 1], 0, 0), "oversized mapping");
        for (int offset : new int[]{0, 7, 16, 31, 47}) {
            altered(empty, b -> b.put(offset, (byte) '!'), "changed magic/run at " + offset);
        }
        altered(empty, b -> b.put(16, (byte) 'A'), "uppercase run");
        for (int offset : new int[]{8, 12, 48, 52}) {
            altered(empty, b -> b.putInt(offset, b.getInt(offset) + 1), "changed immutable u32 at " + offset);
        }
        for (int offset : new int[]{56, 64, 72}) {
            altered(empty, b -> b.putLong(offset, b.getLong(offset) + 1), "changed immutable u64 at " + offset);
        }
        altered(empty, b -> b.putInt(96, -1), "unsigned invalid host state");
        altered(empty, b -> b.putInt(96, 3), "unknown host state");
        altered(empty, b -> b.putInt(100, 1), "nonzero retention without events");
        altered(empty, b -> b.putLong(80, -1), "unrepresentable sequence");
        rejects(() -> decode(empty, -1, 0), "negative fetched cursor");
        rejects(() -> decode(empty, 1, 0), "fetched cursor ahead of host");
        rejects(() -> decode(empty, 0, 1), "armed regresses to waiting");
        rejects(() -> decode(empty, 0, 2), "closed regresses to waiting");
        rejects(() -> decode(mapping(0, 1), 0, 2), "closed re-arms");
        rejects(() -> decode(mapping(1, 0), 0, 0), "waiting host publishes events");
        for (int offset = 104; offset < 128; offset++) {
            final int at = offset;
            altered(empty, b -> b.put(at, (byte) 1), "host reserved byte " + offset);
        }
        for (int offset = 156; offset < 256; offset++) {
            final int at = offset;
            altered(empty, b -> b.put(at, (byte) 1), "guest reserved byte " + offset);
        }
        rejects(() -> new HudInputProtocol.Identity("BAD", 321, 1, 654, 2, EXPIRES), "invalid identity run");
        rejects(() -> new HudInputProtocol.Identity(RUN, 0, 1, 654, 2, EXPIRES), "zero producer PID");
        rejects(() -> new HudInputProtocol.Identity(RUN, 321, 1, 0, 2, EXPIRES), "zero target PID");
        rejects(() -> new HudInputProtocol.Identity(RUN, 321, 0, 654, 2, EXPIRES), "zero producer FILETIME");
        rejects(() -> new HudInputProtocol.Identity(RUN, 321, 1, 654, 0, EXPIRES), "zero target FILETIME");
        rejects(() -> new HudInputProtocol.Identity(RUN, 321, 1, 654, 2, 0), "zero identity expiry");
    }

    private static void acknowledgement() {
        byte[] bytes = mapping(1, 1);
        for (int offset : new int[]{128, 136, 148, 152}) {
            altered(bytes, b -> b.putInt(offset, 1), "waiting guest has nonzero acknowledgement " + offset);
        }
        for (int guestState : new int[]{1, 2}) {
            byte[] ready = bytes.clone();
            ByteBuffer b = buffer(ready);
            b.putLong(128, 1).putLong(136, NOW).putInt(144, guestState).putInt(148, 1).putInt(152, 8);
            check(decode(ready, 0, 0).lastSequence() == 1, "valid guest acknowledgement state " + guestState);
            altered(ready, a -> a.putLong(128, 2), "acknowledgement exceeds host sequence");
            altered(ready, a -> a.putLong(128, -1), "unsigned invalid acknowledgement sequence");
            altered(ready, a -> a.putLong(136, 0), "ready/closed lacks tick timestamp");
            altered(ready, a -> a.putLong(136, NOW + 101), "acknowledgement too far in future");
            altered(ready, a -> a.putInt(148, 2), "unknown guest screen");
            altered(ready, a -> a.putInt(152, 9), "invalid selected slot");
            altered(ready, a -> a.putInt(152, -1), "negative selected slot");
            b.putLong(136, NOW - 1000);
            check(decode(ready, 0, 0).lastSequence() == 1,
                "ack age belongs to owning worker; decoder retains valid historical acknowledgement");
        }
        altered(bytes, b -> b.putInt(144, 3), "unknown guest state");
    }

    private static void ringAndFreshness() {
        byte[] one = mapping(1, 1);
        var first = decode(one, 0, 0);
        check(first.events().size() == 1 && first.events().get(0).sequence() == 1,
            "first event emitted once");
        check(decode(one, 1, 1).events().isEmpty(), "repeat poll never replays event");
        altered(one, b -> b.putInt(100, 0), "missing retained count");
        altered(one, b -> b.putInt(100, 2), "excess retained count");
        altered(one, b -> b.putLong(256, 2), "missing first record sequence");
        altered(one, b -> b.putInt(292, 1), "record reserved word");
        List<HudInputProtocol.Event> full = decode(mapping(64, 1), 0, 1).events();
        check(full.size() == 64 && full.get(0).sequence() == 1 && full.get(63).sequence() == 64,
            "all ring slots read in sequence order");
        byte[] wrapped = mapping(65, 1);
        var afterWrap = decode(wrapped, 1, 1);
        check(afterWrap.events().size() == 64 && afterWrap.events().get(0).sequence() == 2
            && afterWrap.events().get(63).sequence() == 65, "wrapped ring has continuous ordered events");
        check(decode(wrapped, 64, 1).events().get(0).sequence() == 65, "rollover record in slot zero");
        rejects(() -> decode(wrapped, 0, 1), "unconsumed ring overflow");
        byte[] wrongRetained = wrapped.clone();
        buffer(wrongRetained).putInt(100, 63);
        rejects(() -> decode(wrongRetained, 1, 1), "incomplete wrapped retention");
        byte[] corruptedOld = wrapped.clone();
        buffer(corruptedOld).putInt(recordOffset(2) + 36, 1);
        rejects(() -> decode(corruptedOld, 64, 1), "consumed retained record still structurally validated");
        byte[] consumedOld = wrapped.clone();
        for (long sequence = 2; sequence <= 64; sequence++) {
            buffer(consumedOld).putLong(recordOffset(sequence) + 8, NOW - 10_000);
        }
        check(decode(consumedOld, 64, 1).events().size() == 1, "old consumed records do not expire fresh input");
        check(decode(consumedOld, 65, 1).events().isEmpty(), "idle poll ignores consumed event age");
        byte[] closed = mapping(1, 2);
        buffer(closed).putLong(264, NOW - 10_000);
        check(decode(closed, 0, 1).events().isEmpty(), "closed host never applies pending records");
        for (long stamp : new long[]{NOW - 250, NOW + 100}) {
            byte[] boundary = one.clone();
            buffer(boundary).putLong(88, stamp).putLong(264, stamp);
            check(decode(boundary, 0, 1).events().size() == 1, "inclusive freshness boundary " + stamp);
        }
        for (long stamp : new long[]{0, -1, NOW - 251, NOW + 101, Long.MAX_VALUE}) {
            altered(one, b -> b.putLong(88, stamp), "invalid/stale heartbeat " + stamp);
            altered(one, b -> b.putLong(264, stamp), "invalid/stale new capture " + stamp);
        }
        rejects(() -> HudInputProtocol.decode(one, ID, 0, EXPIRES, 1), "lease expires at exact deadline");
    }

    private static void incrementalPolls() {
        var decoder=new HudInputProtocol.Decoder(ID,true,true,true,true);
        byte[] bytes=decoder.bytes;
        long last=0;
        System.arraycopy(mapping(0,1),0,bytes,0,bytes.length);
        buffer(bytes).put(7,(byte)'6').putInt(8,6);
        for(int n=1;n<=196;n++){
            buffer(bytes).putLong(80,n).putInt(100,Math.min(n,64));
            record(bytes,n,NOW,1,'W',0,0,0);
            var expected=HudInputProtocol.decode(bytes,ID,last,NOW,1,true,true,true,true);
            check(decoder.poll(last,NOW,1).equals(expected),"Ordered rolling window "+n);
            last=n;
            check(decoder.poll(last,NOW,1).events().isEmpty(),"Idle repeat "+n);
        }
        // Acknowledgement, orientation and heartbeat never use past bytes.
        var b=buffer(bytes);
        b.putInt(104,0x3156434d).putLong(108,NOW).putShort(116,Short.MAX_VALUE).putShort(124,Short.MAX_VALUE);
        check(decoder.poll(196,NOW,1).orientation().fx()==1,"Camera changes without input");
        check(decoder.poll(196,NOW+101,1).orientation()==null,"Same camera expires");
        rejects(()->decoder.poll(196,NOW+251,1),"history cannot extend heartbeat");
        b.putLong(128,197).putLong(136,NOW).putInt(144,1);
        rejects(()->decoder.poll(196,NOW,1),"acknowledgement beyond retained history");
        b.putLong(128,196).putInt(148,3);
        rejects(()->decoder.poll(196,NOW,1),"changed screen mode");
        b.putInt(148,0).putInt(156,1);
        rejects(()->decoder.poll(196,NOW,1),"reserved guest byte");
        b.putInt(156,0).putShort(124,Short.MIN_VALUE);
        rejects(()->decoder.poll(196,NOW,1),"bad camera during idle poll");
        b.putShort(124,Short.MAX_VALUE);
        // Damage every old slot in turn. Never treat a failed poll as proof.
        for(int n=133;n<=196;n++){
            int off=recordOffset(n)+36;b.putInt(off,1);
            rejects(()->decoder.poll(196,NOW,1),"changed retained word "+n);
            rejects(()->decoder.poll(196,NOW,1),"repeated bad retained word "+n);
            b.putInt(off,0);
        }
        b.putLong(80,197);record(bytes,197,NOW,2,'W',0,0,0);
        for(int n=134;n<=196;n++){
            int off=recordOffset(n)+8;b.putLong(off,0);
            rejects(()->decoder.poll(196,NOW,1),"damaged prefix with a new event "+n);
            b.putLong(off,NOW);
        }
        record(bytes,197,NOW-251,2,'W',0,0,0);
        rejects(()->decoder.poll(196,NOW,1),"stale release after wrap");
        record(bytes,197,NOW,2,'W',0,0,0);
        check(decoder.poll(196,NOW,1).events().getFirst().kind()==2,"valid release after rejected samples");
        // A consuming cursor cannot authorize a different caller's stale event.
        rejects(()->decoder.poll(196,NOW-101,1),"future event or heartbeat after rewinding cursor");
        b.putLong(88,NOW+300).putLong(108,NOW+300);
        rejects(()->decoder.poll(196,NOW+300,1),"rewind rechecks event freshness");
        b.putInt(96,2).putLong(104,0).putLong(112,0).putLong(120,0);
        check(decoder.poll(197,NOW+300,1).events().isEmpty(),"closed idle mapping cannot replay keys");
    }

    private static void waitingRecovery() {
        for (long age : new long[]{251, 1_000}) {
            byte[] waiting = mapping(0, 0);
            buffer(waiting).putLong(88, NOW - age);
            var paused = decode(waiting, 0, 0);
            check(paused.hostState() == 0 && paused.lastSequence() == 0 && paused.events().isEmpty()
                    && paused.heartbeat() == NOW - age,
                "old waiting heartbeat preserves its real timestamp without granting events " + age);
            byte[] armed = waiting.clone();
            buffer(armed).putInt(96, 1);
            rejects(() -> decode(armed, 0, 0), "stale waiting heartbeat cannot activate " + age);
            buffer(waiting).putLong(88, NOW);
            check(decode(waiting, 0, 0).heartbeat() == NOW, "waiting accepts genuinely fresh recovery " + age);
            buffer(armed).putLong(88, NOW);
            check(decode(armed, 0, 0).hostState() == 1, "fresh recovery permits structural armed transition " + age);
            rejects(() -> decode(waiting, 0, 1), "active session cannot recover by regressing to waiting " + age);
            byte[] closed = mapping(0, 2);
            buffer(closed).putLong(88, NOW - age);
            check(decode(closed, 0, 1).events().isEmpty(), "old closed heartbeat remains terminal " + age);
            rejects(() -> decode(armed, 0, 2), "closed session cannot reactivate after freshness recovery " + age);
        }
        for (int state : new int[]{0, 1, 2}) {
            for (long invalid : new long[]{0, -1, NOW + 101, Long.MAX_VALUE}) {
                byte[] bytes = mapping(0, state);
                buffer(bytes).putLong(88, invalid);
                rejects(() -> decode(bytes, 0, 0), "invalid/future heartbeat in state " + state + ": " + invalid);
            }
        }
        byte[] waiting = mapping(0, 0);
        buffer(waiting).putLong(88, NOW - 1_000);
        altered(waiting, b -> b.putLong(64, ID.targetStart() + 1), "waiting recovery cannot change target identity");
        rejects(() -> HudInputProtocol.decode(waiting, ID, 0, EXPIRES, 0), "waiting recovery cannot extend immutable lease");
    }

    private static void recordValidation() {
        byte[] one = mapping(1, 1);
        for (int code : new int[]{0x31, 0x32, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x45, 0x1b}) {
            for (int kind : new int[]{1, 2}) {
                byte[] bytes = one.clone();
                record(bytes, 1, NOW, kind, code, 0, 0, 0);
                check(decode(bytes, 0, 1).events().get(0).code() == code, "allowed key " + code + "/" + kind);
            }
        }
        for (int code : new int[]{0, 0x30, 0x3a, 0x41, 0x46, -1}) {
            altered(one, b -> b.putInt(276, code), "unsupported key code " + code);
        }
        for (int kind : new int[]{0, 7, -1}) altered(one, b -> b.putInt(272, kind), "unsupported kind " + kind);
        altered(one, b -> b.putFloat(280, 0.5f), "key carries pointer x");
        altered(one, b -> b.putFloat(284, 0.5f), "key carries pointer y");
        altered(one, b -> b.putInt(288, 1), "non-wheel value");
        for (int kind : new int[]{3, 4, 5, 6}) {
            byte[] mouse = one.clone();
            record(mouse, 1, NOW, kind, 0, 0, 1, kind == 6 ? 1 : 0);
            check(decode(mouse, 0, 1).events().get(0).kind() == kind, "mouse kind at canvas boundary " + kind);
            for (float coordinate : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -0.01f, 1.01f}) {
                altered(mouse, b -> b.putFloat(280, coordinate), "invalid pointer x " + kind + "/" + coordinate);
                altered(mouse, b -> b.putFloat(284, coordinate), "invalid pointer y " + kind + "/" + coordinate);
            }
            altered(mouse, b -> b.putInt(276, 2), "invalid mouse code " + kind);
        }
        for (int kind : new int[]{4, 5}) {
            byte[] right = one.clone();
            record(right, 1, NOW, kind, 1, 0.25f, 0.75f, 0);
            check(decode(right, 0, 1).events().get(0).code() == 1, "right mouse button " + kind);
        }
        for (int notches : new int[]{-16, -1, 1, 16}) {
            byte[] wheel = one.clone();
            record(wheel, 1, NOW, 6, 0, 0.5f, 0.5f, notches);
            check(decode(wheel, 0, 1).events().get(0).value() == notches, "bounded wheel " + notches);
        }
        for (int notches : new int[]{-17, 0, 17}) {
            byte[] wheel = one.clone();
            record(wheel, 1, NOW, 6, 0, 0.5f, 0.5f, notches);
            rejects(() -> decode(wheel, 0, 1), "invalid wheel " + notches);
        }
    }

    private static void clientGate() {
        var gate = new HudInputGate();
        gate.apply(key(1, 1, 0x31), NOW);
        check(gate.sequence() == 1 && gate.heldKeyCount() == 1, "key down owned by client gate");
        rejects(() -> gate.apply(key(1, 1, 0x31), NOW), "duplicate sequence");
        rejects(() -> gate.apply(key(3, 2, 0x31), NOW), "sequence gap");
        rejects(() -> gate.apply(key(2, 1, 0x31), NOW), "duplicate held key down");
        check(gate.sequence() == 1 && gate.heldKeyCount() == 1, "rejections do not commit state");
        gate.apply(key(2, 2, 0x31), NOW);
        check(gate.sequence() == 2 && gate.heldKeyCount() == 0, "matched key up releases");
        rejects(() -> gate.apply(key(3, 2, 0x31), NOW), "unmatched key up");
        gate.apply(event(3, NOW, 4, 0, 0.25f, 0.75f, 0), NOW);
        check(gate.heldButtonCount() == 1, "mouse button owned");
        check(gate.waitingForConfirmRelease(0,0)&&gate.waitingForConfirmRelease(0,249_999_999L),"wait for delayed confirmation release");
        check(!gate.waitingForConfirmRelease(0,250_000_000L)&&!gate.waitingForConfirmRelease(2,1),"bounded save on held button");
        rejects(() -> gate.apply(event(4, NOW, 4, 0, 0.25f, 0.75f, 0), NOW), "duplicate button down");
        rejects(() -> gate.apply(event(4, NOW, 5, 1, 0.25f, 0.75f, 0), NOW), "unmatched other button up");
        gate.apply(event(4, NOW, 5, 0, 0.25f, 0.75f, 0), NOW);
        check(gate.heldButtonCount() == 0 && gate.sequence() == 4, "matched mouse release");
        check(!gate.waitingForConfirmRelease(0,1),"finish immediately after confirmation release");
        gate.apply(event(5, NOW, 3, 0, 0.5f, 0.5f, 0), NOW);
        gate.apply(event(6, NOW, 6, 0, 0.5f, 0.5f, -1), NOW);
        check(gate.sequence() == 6 && gate.heldKeyCount() == 0 && gate.heldButtonCount() == 0,
            "pointer/wheel advance sequence without retained controls");
        for (long captured : new long[]{NOW - 251, NOW + 101, 0, Long.MAX_VALUE}) {
            rejects(() -> gate.apply(event(7, captured, 1, 0x45, 0, 0, 0), NOW),
                "stale/future input on application " + captured);
        }
        gate.apply(event(7, NOW - 250, 1, 0x45, 0, 0, 0), NOW);
        gate.apply(event(8, NOW + 100, 4, 1, 0, 1, 0), NOW);
        check(gate.heldKeyCount() == 1 && gate.heldButtonCount() == 1, "application age boundaries inclusive");
        gate.releaseAll();
        check(gate.heldKeyCount() == 0 && gate.heldButtonCount() == 0 && gate.sequence() == 8,
            "release clears both control sets without rewinding cursor");
        gate.releaseAll();
        check(gate.sequence() == 8, "release is idempotent");
        rejects(() -> gate.apply(key(9, 2, 0x45), NOW), "releaseAll invalidates former held key");
        rejects(() -> gate.apply(event(9, NOW, 5, 1, 0, 1, 0), NOW), "releaseAll invalidates former held button");
        gate.apply(key(9, 1, 0x39), NOW);
        check(gate.sequence() == 9, "gate cursor continues only at the next sequence");
    }

    private static void inputReadyEvent() throws InterruptedException {
        var api = Kernel32.INSTANCE;
        String run = java.util.UUID.randomUUID().toString().replace("-", "");
        var id = new HudInputProtocol.Identity(run, ID.producerPid(), ID.producerStart(),
            ID.targetPid(), ID.targetStart(), ID.expires());
        check(id.inputReadyName().equals("Local\\MineComeHudInputReady_" + run), "per-run input wake name");
        var legacy = new HudInputReader(id, true, true, true, true);
        check(legacy.openInputReady(api) == null, "missing host event leaves legacy polling available");
        legacy.awaitInput(api, null, false);
        legacy.awaitInput(api, null, true);
        check(!legacy.diagnostics().get("input_ready_opened").getAsBoolean(), "legacy polling has no event");

        var host = api.CreateEvent(null, false, false, id.inputReadyName());
        check(host != null, "create test event");
        try {
            check(api.GetLastError() != WinError.ERROR_ALREADY_EXISTS, "unique input wake event");
            check(new HudInputReader(id, true, true, true, false).openInputReady(api) == null,
                "non-chat profile ignores input wake event");
            var guest = new HudInputReader(id, true, true, true, true);
            var ready = guest.openInputReady(api);
            check(ready != null && guest.diagnostics().get("input_ready_opened").getAsBoolean(),
                "chat worker opened host event");
            try {
                // A host publish can land between reading the mailbox and waiting.
                // Test the actual wake result without relying on scheduler timing.
                check(api.SetEvent(host) && api.SetEvent(host), "coalesced early signals");
                guest.awaitInput(api, ready, false);
                check(guest.diagnostics().get("input_ready_wakes").getAsLong() == 1, "first key wakes before orientation");
                check(api.SetEvent(host), "wake after first camera");
                guest.awaitInput(api, ready, true);
                check(guest.diagnostics().get("input_ready_wakes").getAsLong() == 2, "camera wake consumed");
                guest.awaitInput(api, ready, true);
                check(guest.diagnostics().get("input_ready_timeouts").getAsLong() == 1, "auto-reset and bounded fallback");
                check(guest.orientation() == null && guest.poll() == null && !guest.connected(),
                    "wake alone cannot supply input or a camera");
            } finally {
                check(api.CloseHandle(ready), "reader event closed");
            }
        } finally {
            check(api.CloseHandle(host), "host event closed");
        }
    }

    private static void focus() {
        var gate=new HudInputGate(true,true,true);
        int focus=HudInputProtocol.FOCUS;
        for (var other : new HudInputGate[]{new HudInputGate(), new HudInputGate(true), new HudInputGate(true,true)})
            rejects(()->other.apply(key(1,focus,0),NOW),"focus edge outside Play");
        rejects(()->gate.apply(key(1,focus,1),NOW),"resume without a loss");
        rejects(()->gate.apply(key(1,focus,2),NOW),"unrecognized focus state");
        rejects(()->gate.apply(event(1,NOW,focus,0,.5f,0,0),NOW),"focus with pointer payload");
        rejects(()->gate.apply(event(1,NOW,focus,0,0,0,1),NOW),"focus with wheel payload");
        rejects(()->gate.apply(event(1,NOW-251,focus,0,0,0,0),NOW),"stale focus");
        gate.apply(key(1,1,'W'),NOW);
        gate.apply(key(2,7,1),NOW);
        check(!gate.waitingForConfirmRelease(0,1),"world buttons never defer menu exit");
        gate.apply(key(3,4,0),NOW);
        gate.apply(key(4,10,8),NOW);
        gate.apply(key(5,focus,0),NOW);
        check(gate.suspended()&&gate.sequence()==5&&gate.heldKeyCount()==0&&gate.heldButtonCount()==0,"loss clears all key families");
        check(!gate.waitingForConfirmRelease(0,1),"focus loss ends release wait");
        rejects(()->gate.apply(key(6,1,'W'),NOW),"background key");
        rejects(()->gate.apply(key(6,9,'X'),NOW),"background text");
        rejects(()->gate.apply(key(6,7,1),NOW),"background shot");
        rejects(()->gate.apply(key(6,focus,0),NOW),"duplicate pause");
        gate.apply(key(6,focus,1),NOW);
        rejects(()->gate.apply(key(7,8,1),NOW),"orphaned button after resume");
        gate.apply(key(7,1,'W'),NOW);gate.apply(key(8,2,'W'),NOW);
        gate.apply(key(9,focus,0),NOW);gate.apply(key(10,focus,1),NOW);
        check(!gate.suspended()&&gate.sequence()==10&&gate.heldKeyCount()==0,"repeat without resetting sequence");
    }

    private static void handReceipts(){
        for(int mask=0;mask<4;mask++)for(int button=0;button<=1;button++){
            boolean swap=(mask&1)!=0,pick=(mask&2)!=0;
            var gate=new HudInputGate(true,true,true);
            var press=key(1,7,button);var release=key(2,8,button);
            gate.apply(press,NOW);
            check(GameplayItemKeys.blocksWorldEdge(press.kind(),swap,pick)==(mask!=0),
                    "A world press needs both the swap and storage pick receipts");
            gate.apply(release,NOW);
            check(!GameplayItemKeys.blocksWorldEdge(release.kind(),swap,pick)&&gate.heldButtonCount()==0,
                    "Even a rejected press retires its matching button up");
            rejects(()->gate.apply(press,NOW),"replayed press after receipt");
            var fresh=key(3,7,button);gate.apply(fresh,NOW);
            check(!GameplayItemKeys.blocksWorldEdge(fresh.kind(),false,false),"A fresh click after both receipts is allowed");
        }
        for(long elapsed:new long[]{-1,0,499_999_999L})
            check(!GameplayItemKeys.recoveryDue(elapsed,0,0),"Do not probe an unexpired or future hand request");
        for(long elapsed:new long[]{500_000_000L,1_000_000_000L}){
            check(GameplayItemKeys.recoveryDue(elapsed,0,0),"An idle client can request a corrected server receipt");
            check(!GameplayItemKeys.recoveryDue(elapsed,1,0)&&!GameplayItemKeys.recoveryDue(elapsed,0,1),
                    "Never recover a hand transfer with keys or buttons held");
            check(GameplayItemKeys.blocksWorldEdge(7,true,false)&&GameplayItemKeys.blocksWorldEdge(7,false,true),
                    "Expiry alone never authorizes a world action");
        }
    }

    private static void respawnFrame(){
        var gate=new HudRespawnPublication();
        var active=HudRespawnPublication.State.ACTIVE;
        var waiting=HudRespawnPublication.State.WAITING;
        var expired=HudRespawnPublication.State.EXPIRED;
        long last=1_000_000_000L,ms=1_000_000L;
        check(gate.observe(null,last,last+250*ms)==active&&!gate.suppress(1),"normal HUD gate at limit");
        check(gate.observe(null,last,last+250*ms+1)==expired,"ordinary publication still expires");
        gate.replaced(1,last+207*ms);
        check(gate.observe(null,last,last+231*ms)==waiting,"do not grant a dead player's frame to its replacement");
        check(gate.observe(null,last,last+294*ms)==waiting&&gate.lateWaits()==1,"294ms captured respawn gap");
        check(gate.suppress(1500)&&gate.pending(),"no input dispatch in the gap");
        rejects(()->gate.replaced(2,last+295*ms),"overlapping player handoff");
        var first=new HudRespawnPublication.Published(1,last+308*ms,1512);
        check(gate.observe(first,first.atNanos(),last+321*ms)==active&&!gate.pending(),"release after replacement mapping");
        check(gate.suppress(1511)&&gate.suppress(1512)&&!gate.suppress(1513)&&gate.suppressed()==3,"stale queued press cannot cross respawn");
        check(gate.maxWaitMs()==101.0&&gate.waits()==2,"handoff timing counts accepted frame only");
        check(gate.observe(first,first.atNanos(),first.atNanos()+250*ms+1)==expired,"no lasting extension");
        rejects(()->gate.replaced(1,last+600*ms),"replayed respawn");
        gate.replaced(2,last+600*ms);
        check(gate.observe(first,last+590*ms,last+620*ms)==waiting,"ignore old player marker");
        check(gate.observe(null,last+990*ms,last+1050*ms+1)==expired,"wrong player cannot extend wait with unrelated frames");
        check(gate.observe(null,last+500*ms,last+950*ms+1)==expired,"last image age independently bounded");
        check(gate.observe(null,last+600*ms,last+599*ms)==expired,"backwards clock");
        check(gate.observe(new HudRespawnPublication.Published(2,last+599*ms,1600),last+610*ms,last+613*ms)==expired,"capture predates replacement");
        check(gate.observe(new HudRespawnPublication.Published(3,last+610*ms,1600),last+610*ms,last+613*ms)==expired,"foreign replacement");
        check(gate.observe(new HudRespawnPublication.Published(2,last+611*ms,1600),last+610*ms,last+613*ms)==expired,"unpublished marker");
    }

    public static void main(String[] args) throws InterruptedException {
        headerAndIdentity();
        acknowledgement();
        ringAndFreshness();
        incrementalPolls();
        waitingRecovery();
        recordValidation();
        clientGate();
        focus();
        respawnFrame();
        handReceipts();
        if (System.getProperty("os.name", "").startsWith("Windows")) inputReadyEvent();
        System.out.println("HudInputTests: " + checks + " checks passed; no games launched.");
    }
}

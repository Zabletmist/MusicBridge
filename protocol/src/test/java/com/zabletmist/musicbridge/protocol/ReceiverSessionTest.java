package com.zabletmist.musicbridge.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.Before;
import org.junit.Test;

public class ReceiverSessionTest {

    static final String MOTO = "AA:BB:CC:DD:EE:01";
    static final String SECRET = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    static final String SECRET_2 = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    static final String CODE = "12345678";

    private AuthPolicyTest.MemStore store;
    private AuthPolicyTest.FakeClock clock;
    private AuthPolicy auth;

    /** Motor falso que registra las llamadas y puede fallar a demanda. */
    static final class FakeEngine implements MusicEngine {
        final StringBuilder calls = new StringBuilder();
        String failWith = null;

        private void check() throws ProtocolException {
            if (failWith != null) {
                throw new ProtocolException(failWith, "fallo simulado");
            }
        }

        @Override public void play(Long trackId, Integer snapshot) throws ProtocolException {
            check();
            calls.append("play(").append(trackId).append(",").append(snapshot).append(");");
        }
        @Override public void pause() throws ProtocolException { check(); calls.append("pause;"); }
        @Override public void togglePlayback() throws ProtocolException { check(); calls.append("toggle;"); }
        @Override public void next() throws ProtocolException { check(); calls.append("next;"); }
        @Override public void previous() throws ProtocolException { check(); calls.append("previous;"); }
        @Override public int seek(int positionMs) throws ProtocolException {
            check();
            calls.append("seek(").append(positionMs).append(");");
            return Math.min(positionMs, 100000);
        }
        @Override public JsonObject setVolume(int level) throws ProtocolException {
            check();
            calls.append("vol(").append(level).append(");");
            JsonObject o = new JsonObject();
            o.addProperty("level", Integer.valueOf(Math.min(level, 15)));
            o.addProperty("max", Integer.valueOf(15));
            return o;
        }
        @Override public JsonObject library(LibraryQuery q) throws ProtocolException {
            check();
            calls.append("lib(").append(q.getCursor()).append(",").append(q.getLimit()).append(");");
            JsonObject o = new JsonObject();
            o.addProperty("total", Integer.valueOf(0));
            return o;
        }
        @Override public void fillStatus(JsonObject status) {
            status.addProperty("playing", Boolean.FALSE);
            status.addProperty("title", "Cancion");
        }
    }

    private final FakeEngine engine = new FakeEngine();

    private final ReceiverSession.Host host = new ReceiverSession.Host() {
        @Override public MusicEngine music() { return engine; }
        @Override public String appVersion() { return "0.1.0-test"; }
        @Override public JsonObject deviceInfo() {
            JsonObject o = new JsonObject();
            o.addProperty("model", "SGH-T999N");
            return o;
        }
        @Override public JsonObject status() {
            JsonObject o = new JsonObject();
            o.addProperty("battery_percent", Integer.valueOf(81));
            o.addProperty("battery_charging", Boolean.FALSE);
            return o;
        }
    };

    private final ReceiverSession.WallClock wall = new ReceiverSession.WallClock() {
        @Override public long wallTimeMs() { return 777L; }
    };

    @Before
    public void setUp() {
        store = new AuthPolicyTest.MemStore();
        clock = new AuthPolicyTest.FakeClock();
        auth = new AuthPolicy(store, clock);
    }

    private ReceiverSession session(String mac, boolean bonded) {
        return new ReceiverSession(auth, host, mac, bonded, wall);
    }

    private static Message req(String id, String type) {
        return Message.request(id, type);
    }

    private static Message authReq(String id, String secret, String code) {
        JsonObject p = new JsonObject();
        p.addProperty("secret", secret);
        if (code != null) {
            p.addProperty("code", code);
        }
        return Message.request(id, MessageTypes.AUTH, p);
    }

    private static void assertError(Message m, String id, String code) {
        assertTrue("se esperaba ERROR y fue " + m.getType(), m.isError());
        assertEquals(id, m.getRequestId());
        assertEquals(code, m.getPayload().get("code").getAsString());
    }

    private ReceiverSession enrolledSession() {
        assertTrue(auth.openFirstWindow());
        ReceiverSession s = session(MOTO, true);
        Message r = s.handle(authReq("a1", SECRET, null));
        assertEquals(MessageTypes.AUTH_RESULT, r.getType());
        assertTrue(s.isAuthenticated());
        return s;
    }

    @Test
    public void helloWorksBeforeAuthAndReportsState() {
        ReceiverSession s = session(MOTO, true);
        Message r = s.handle(req("h1", MessageTypes.HELLO));
        assertEquals(MessageTypes.HELLO, r.getType());
        assertEquals("h1", r.getRequestId());
        assertEquals("receiver", r.getPayload().get("server").getAsString());
        assertFalse(r.getPayload().get("authenticated").getAsBoolean());
        assertFalse(r.getPayload().get("enrolled").getAsBoolean());
    }

    @Test
    public void everythingElseIsBlockedBeforeAuth() {
        ReceiverSession s = session(MOTO, true);
        String[] types = { MessageTypes.PING, MessageTypes.GET_STATUS, MessageTypes.GET_DEVICE_INFO,
                MessageTypes.PLAY, MessageTypes.OPEN_AUTH_WINDOW, MessageTypes.DISCONNECT };
        for (String t : types) {
            assertError(s.handle(req("x", t)), "x", ErrorCodes.NOT_AUTHORIZED);
        }
        assertFalse(s.isAuthenticated());
    }

    @Test
    public void firstTimeEnrollmentThenPingAndStatus() {
        ReceiverSession s = enrolledSession();
        Message pong = s.handle(req("p1", MessageTypes.PING));
        assertEquals(MessageTypes.PONG, pong.getType());
        assertEquals(777L, pong.getPayload().get("server_time_ms").getAsLong());

        Message st = s.handle(req("s1", MessageTypes.GET_STATUS));
        assertEquals(MessageTypes.GET_STATUS, st.getType());
        assertFalse(st.getPayload().get("playing").getAsBoolean());
        assertEquals("Cancion", st.getPayload().get("title").getAsString());
        assertEquals(81, st.getPayload().get("battery_percent").getAsInt());
        assertFalse(st.getPayload().get("battery_charging").getAsBoolean());
        assertTrue(st.getPayload().get("enrolled").getAsBoolean());

        Message di = s.handle(req("d1", MessageTypes.GET_DEVICE_INFO));
        assertEquals("SGH-T999N", di.getPayload().get("model").getAsString());
    }

    @Test
    public void authResultReportsModeEnrolledThenAuthenticated() {
        assertTrue(auth.openFirstWindow());
        Message first = session(MOTO, true).handle(authReq("a1", SECRET, null));
        assertEquals("enrolled", first.getPayload().get("mode").getAsString());
        Message again = session(MOTO, true).handle(authReq("a2", SECRET, null));
        assertEquals("authenticated", again.getPayload().get("mode").getAsString());
    }

    @Test
    public void wrongSecretIsRejectedAndSessionClosesAfterThreeFailures() {
        enrolledSession();
        ReceiverSession s = session(MOTO, true);
        for (int i = 0; i < ProtocolConstants.MAX_AUTH_FAILURES_PER_SESSION; i++) {
            assertFalse(s.isCloseRequested());
            assertError(s.handle(authReq("f" + i, SECRET_2, null)), "f" + i, ErrorCodes.NOT_AUTHORIZED);
        }
        assertTrue(s.isCloseRequested());
        assertFalse(s.isAuthenticated());
    }

    @Test
    public void authWithoutSecretOrWithBadFormatIsRejectedWithoutCountingAsFailure() {
        ReceiverSession s = session(MOTO, true);
        assertError(s.handle(req("a", MessageTypes.AUTH)), "a", ErrorCodes.MISSING_FIELD);
        assertError(s.handle(authReq("b", "corto", null)), "b", ErrorCodes.INVALID_FIELD);
        assertFalse(s.isCloseRequested());
    }

    @Test
    public void unknownTypesAndResponseTypesAreRejectedAfterAuth() {
        ReceiverSession s = enrolledSession();
        assertError(s.handle(req("u", "QUE_ES_ESTO")), "u", ErrorCodes.UNKNOWN_TYPE);
        assertError(s.handle(req("v", MessageTypes.PONG)), "v", ErrorCodes.UNKNOWN_TYPE);
        assertFalse(s.isCloseRequested());
    }

    // --- comandos musicales ---

    private static JsonObject num(String field, long value) {
        JsonObject p = new JsonObject();
        p.addProperty(field, Long.valueOf(value));
        return p;
    }

    @Test
    public void simpleMusicCommandsAreDelegated() {
        ReceiverSession s = enrolledSession();
        String[] types = { MessageTypes.PAUSE, MessageTypes.TOGGLE_PLAYBACK,
                MessageTypes.NEXT, MessageTypes.PREVIOUS };
        for (String t : types) {
            Message r = s.handle(req("m", t));
            assertEquals(t, r.getType());
            assertFalse(r.isError());
        }
        assertEquals("pause;toggle;next;previous;", engine.calls.toString());
    }

    @Test
    public void playWithoutPayloadResumesAndWithTrackIdSelects() {
        ReceiverSession s = enrolledSession();
        assertFalse(s.handle(req("p0", MessageTypes.PLAY)).isError());
        JsonObject p = num("track_id", 42L);
        p.addProperty("snapshot", Integer.valueOf(-7));
        assertFalse(s.handle(Message.request("p1", MessageTypes.PLAY, p)).isError());
        assertEquals("play(null,null);play(42,-7);", engine.calls.toString());
    }

    @Test
    public void playValidatesFields() {
        ReceiverSession s = enrolledSession();
        JsonObject neg = num("track_id", -1L);
        assertError(s.handle(Message.request("a", MessageTypes.PLAY, neg)), "a", ErrorCodes.INVALID_FIELD);
        JsonObject str = new JsonObject();
        str.addProperty("track_id", "12");
        assertError(s.handle(Message.request("b", MessageTypes.PLAY, str)), "b", ErrorCodes.INVALID_FIELD);
        JsonObject frac = new JsonObject();
        frac.addProperty("track_id", Double.valueOf(1.5));
        assertError(s.handle(Message.request("c", MessageTypes.PLAY, frac)), "c", ErrorCodes.INVALID_FIELD);
        JsonObject badSnap = new JsonObject();
        badSnap.addProperty("snapshot", "x");
        assertError(s.handle(Message.request("d", MessageTypes.PLAY, badSnap)), "d", ErrorCodes.INVALID_FIELD);
        assertEquals("", engine.calls.toString());
    }

    @Test
    public void seekAndVolumeValidateAndReturnAppliedValues() {
        ReceiverSession s = enrolledSession();
        Message seek = s.handle(Message.request("s", MessageTypes.SEEK, num("position_ms", 500000L)));
        assertEquals(100000, seek.getPayload().get("position_ms").getAsInt());
        Message vol = s.handle(Message.request("v", MessageTypes.SET_VOLUME, num("level", 99)));
        assertEquals(15, vol.getPayload().get("level").getAsInt());
        assertEquals(15, vol.getPayload().get("max").getAsInt());

        assertError(s.handle(req("x1", MessageTypes.SEEK)), "x1", ErrorCodes.MISSING_FIELD);
        assertError(s.handle(Message.request("x2", MessageTypes.SEEK, num("position_ms", -5))), "x2",
                ErrorCodes.INVALID_FIELD);
        assertError(s.handle(req("x3", MessageTypes.SET_VOLUME)), "x3", ErrorCodes.MISSING_FIELD);
        assertError(s.handle(Message.request("x4", MessageTypes.SET_VOLUME, num("level", 1L << 40))), "x4",
                ErrorCodes.INVALID_FIELD);
    }

    @Test
    public void getLibraryParsesQueryAndClampsLimit() {
        ReceiverSession s = enrolledSession();
        JsonObject q = new JsonObject();
        q.addProperty("cursor", "10");
        q.addProperty("limit", Integer.valueOf(500));
        assertFalse(s.handle(Message.request("l", MessageTypes.GET_LIBRARY, q)).isError());
        assertEquals("lib(10,50);", engine.calls.toString());
        JsonObject bad = new JsonObject();
        bad.addProperty("limit", Integer.valueOf(0));
        assertError(s.handle(Message.request("l2", MessageTypes.GET_LIBRARY, bad)), "l2",
                ErrorCodes.INVALID_FIELD);
    }

    @Test
    public void engineErrorsBecomeErrorMessagesWithTheSameCode() {
        ReceiverSession s = enrolledSession();
        String[] codes = { ErrorCodes.NO_TRACKS, ErrorCodes.TRACK_NOT_FOUND, ErrorCodes.STALE_LIBRARY,
                ErrorCodes.NOTHING_LOADED, ErrorCodes.PLAYBACK_ERROR };
        for (String c : codes) {
            engine.failWith = c;
            assertError(s.handle(req("e", MessageTypes.NEXT)), "e", c);
        }
        assertFalse("un error del motor no cierra la sesión", s.isCloseRequested());
    }

    @Test
    public void musicCommandsAreBlockedBeforeAuth() {
        ReceiverSession s = session(MOTO, true);
        assertError(s.handle(req("x", MessageTypes.PLAY)), "x", ErrorCodes.NOT_AUTHORIZED);
        assertError(s.handle(req("y", MessageTypes.GET_LIBRARY)), "y", ErrorCodes.NOT_AUTHORIZED);
        assertEquals("", engine.calls.toString());
    }

    @Test
    public void disconnectClosesTheSession() {
        ReceiverSession s = enrolledSession();
        Message r = s.handle(req("bye", MessageTypes.DISCONNECT));
        assertEquals(MessageTypes.DISCONNECT, r.getType());
        assertTrue(s.isCloseRequested());
    }

    // --- cambio de teléfono, de extremo a extremo ---

    @Test
    public void phoneSwapEndToEnd() {
        ReceiverSession moto = enrolledSession();

        JsonObject p = new JsonObject();
        p.addProperty("code", CODE);
        Message opened = moto.handle(Message.request("o1", MessageTypes.OPEN_AUTH_WINDOW, p));
        assertEquals(MessageTypes.OPEN_AUTH_WINDOW, opened.getType());
        assertEquals(ProtocolConstants.AUTH_WINDOW_MS, opened.getPayload().get("expires_in_ms").getAsLong());

        ReceiverSession nuevo = session("AA:BB:CC:DD:EE:09", true);
        Message r = nuevo.handle(authReq("n1", SECRET_2, CODE));
        assertEquals("enrolled", r.getPayload().get("mode").getAsString());
        assertTrue(nuevo.isAuthenticated());

        // La sesión del Moto viejo queda revocada en su siguiente petición.
        Message revoked = moto.handle(req("p9", MessageTypes.PING));
        assertError(revoked, "p9", ErrorCodes.NOT_AUTHORIZED);
        assertTrue(moto.isCloseRequested());

        // Y el Moto viejo no puede volver a entrar.
        ReceiverSession motoDeNuevo = session(MOTO, true);
        assertError(motoDeNuevo.handle(authReq("z", SECRET, null)), "z", ErrorCodes.NOT_AUTHORIZED);
    }

    @Test
    public void openAuthWindowValidatesTheCode() {
        ReceiverSession s = enrolledSession();
        assertError(s.handle(req("c0", MessageTypes.OPEN_AUTH_WINDOW)), "c0", ErrorCodes.MISSING_FIELD);
        JsonObject bad = new JsonObject();
        bad.addProperty("code", "12");
        assertError(s.handle(Message.request("c1", MessageTypes.OPEN_AUTH_WINDOW, bad)), "c1",
                ErrorCodes.INVALID_FIELD);
        assertFalse(auth.isWindowOpen());
    }

    @Test
    public void resetRevokesOpenSessions() {
        ReceiverSession s = enrolledSession();
        auth.reset();
        assertError(s.handle(req("p", MessageTypes.PING)), "p", ErrorCodes.NOT_AUTHORIZED);
        assertTrue(s.isCloseRequested());
    }

    // --- mensajes ilegibles ---

    @Test
    public void badMessagesGetErrorWithDashIdAndSessionClosesAfterFiveInARow() {
        ReceiverSession s = session(MOTO, true);
        for (int i = 0; i < ProtocolConstants.MAX_CONSECUTIVE_BAD_MESSAGES; i++) {
            assertFalse(s.isCloseRequested());
            Message m = s.onBadMessage(new ProtocolException(ErrorCodes.MALFORMED_JSON, "mal"));
            assertError(m, Message.UNKNOWN_REQUEST_ID, ErrorCodes.MALFORMED_JSON);
        }
        assertTrue(s.isCloseRequested());
    }

    @Test
    public void aGoodMessageResetsTheBadCounter() {
        ReceiverSession s = session(MOTO, true);
        for (int i = 0; i < ProtocolConstants.MAX_CONSECUTIVE_BAD_MESSAGES - 1; i++) {
            s.onBadMessage(new ProtocolException(ErrorCodes.MALFORMED_JSON, "mal"));
        }
        s.handle(req("h", MessageTypes.HELLO));
        s.onBadMessage(new ProtocolException(ErrorCodes.MALFORMED_JSON, "mal"));
        assertFalse(s.isCloseRequested());
    }

    @Test
    public void framingErrorsAreClassified() {
        assertTrue(ErrorCodes.isFramingError(ErrorCodes.TRUNCATED));
        assertTrue(ErrorCodes.isFramingError(ErrorCodes.INVALID_UTF8));
        assertTrue(ErrorCodes.isFramingError(ErrorCodes.END_OF_STREAM));
        assertFalse(ErrorCodes.isFramingError(ErrorCodes.MALFORMED_JSON));
        assertFalse(ErrorCodes.isFramingError(ErrorCodes.UNSUPPORTED_VERSION));
    }
}

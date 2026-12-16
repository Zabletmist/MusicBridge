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

    private final ReceiverSession.Host host = new ReceiverSession.Host() {
        @Override public String appVersion() { return "0.1.0-test"; }
        @Override public JsonObject deviceInfo() {
            JsonObject o = new JsonObject();
            o.addProperty("model", "SGH-T999N");
            return o;
        }
        @Override public JsonObject status() {
            JsonObject o = new JsonObject();
            o.addProperty("playing", Boolean.FALSE);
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
    public void unknownAndNotYetImplementedTypesAfterAuth() {
        ReceiverSession s = enrolledSession();
        assertError(s.handle(req("n", MessageTypes.PLAY)), "n", ErrorCodes.NOT_IMPLEMENTED);
        assertError(s.handle(req("u", "QUE_ES_ESTO")), "u", ErrorCodes.UNKNOWN_TYPE);
        assertFalse(s.isCloseRequested());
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

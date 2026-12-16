package com.zabletmist.musicbridge.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

public class AuthPolicyTest {

    static final class MemStore implements AuthPolicy.Store {
        String mac;
        String hash;

        @Override public String getMac() { return mac; }
        @Override public String getSecretHash() { return hash; }
        @Override public void save(String m, String h) { mac = m; hash = h; }
        @Override public void clear() { mac = null; hash = null; }
    }

    static final class FakeClock implements AuthPolicy.Clock {
        long now = 1000L;
        @Override public long nowMs() { return now; }
    }

    static final String MOTO = "AA:BB:CC:DD:EE:01";
    static final String OTHER = "AA:BB:CC:DD:EE:02";
    static final String SECRET_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    static final String SECRET_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    static final String CODE = "12345678";

    private MemStore store;
    private FakeClock clock;
    private AuthPolicy auth;

    @Before
    public void setUp() {
        store = new MemStore();
        clock = new FakeClock();
        auth = new AuthPolicy(store, clock);
    }

    private void enrollMoto() {
        assertTrue(auth.openFirstWindow());
        assertEquals(AuthPolicy.Result.ENROLLED, auth.authenticate(MOTO, true, SECRET_A, null));
    }

    @Test
    public void nobodyCanAuthenticateWithoutAWindowWhenNotEnrolled() {
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(MOTO, true, SECRET_A, null));
        assertFalse(auth.isEnrolled());
    }

    @Test
    public void firstWindowEnrollsFirstBondedDevice() {
        enrollMoto();
        assertTrue(auth.isEnrolled());
        assertEquals(MOTO, store.mac);
        assertNotNull(store.hash);
        assertFalse("la ventana se consume", auth.isWindowOpen());
    }

    @Test
    public void secretIsNeverStoredInClear() {
        enrollMoto();
        assertFalse(store.hash.contains(SECRET_A));
        assertEquals(64, store.hash.length());
    }

    @Test
    public void unbondedDeviceIsAlwaysDenied() {
        assertTrue(auth.openFirstWindow());
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(MOTO, false, SECRET_A, null));
        assertFalse(auth.isEnrolled());
        assertTrue("la ventana sigue abierta", auth.isWindowOpen());
    }

    @Test
    public void macIsCaseInsensitive() {
        enrollMoto();
        assertEquals(AuthPolicy.Result.AUTHENTICATED,
                auth.authenticate(MOTO.toLowerCase(), true, SECRET_A, null));
    }

    @Test
    public void enrolledDeviceReconnectsWithSameSecretOnly() {
        enrollMoto();
        assertEquals(AuthPolicy.Result.AUTHENTICATED, auth.authenticate(MOTO, true, SECRET_A, null));
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(MOTO, true, SECRET_B, null));
    }

    @Test
    public void otherDeviceIsDeniedEvenWithTheRightSecret() {
        enrollMoto();
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(OTHER, true, SECRET_A, null));
    }

    @Test
    public void firstWindowCannotBeOpenedOnceEnrolled() {
        enrollMoto();
        assertFalse(auth.openFirstWindow());
    }

    @Test
    public void windowExpiresAfterFiveMinutes() {
        assertTrue(auth.openFirstWindow());
        assertEquals(ProtocolConstants.AUTH_WINDOW_MS, auth.windowRemainingMs());
        clock.now += ProtocolConstants.AUTH_WINDOW_MS - 1;
        assertTrue(auth.isWindowOpen());
        clock.now += 1;
        assertFalse(auth.isWindowOpen());
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(MOTO, true, SECRET_A, null));
        assertFalse(auth.isEnrolled());
    }

    @Test
    public void windowIsFiveMinutes() {
        assertEquals(5L * 60L * 1000L, ProtocolConstants.AUTH_WINDOW_MS);
    }

    @Test
    public void invalidFormatsAreReportedAsInvalid() {
        assertTrue(auth.openFirstWindow());
        assertEquals(AuthPolicy.Result.INVALID, auth.authenticate(MOTO, true, "corto", null));
        assertEquals(AuthPolicy.Result.INVALID, auth.authenticate(MOTO, true, "con espacios y simbolos!!!!!!", null));
        assertEquals(AuthPolicy.Result.INVALID, auth.authenticate(MOTO, true, SECRET_A, "abc"));
        assertEquals(AuthPolicy.Result.INVALID, auth.authenticate(null, true, SECRET_A, null));
        assertFalse(auth.isEnrolled());
    }

    // --- cambio de teléfono ---

    @Test
    public void codeWindowRequiresAnEnrolledDeviceAndValidCode() {
        assertFalse("sin autorizado no se abre", auth.openCodeWindow(CODE));
        enrollMoto();
        assertFalse(auth.openCodeWindow("1234"));
        assertFalse(auth.openCodeWindow("abcdefgh"));
        assertFalse(auth.openCodeWindow(null));
        assertTrue(auth.openCodeWindow(CODE));
        assertTrue(auth.isWindowOpen());
    }

    @Test
    public void newPhoneReplacesTheOldOneWithTheRightCode() {
        enrollMoto();
        int genBefore = auth.generation();
        assertTrue(auth.openCodeWindow(CODE));
        assertEquals(AuthPolicy.Result.ENROLLED, auth.authenticate(OTHER, true, SECRET_B, CODE));
        assertEquals(OTHER, store.mac);
        assertFalse("el código es de un solo uso", auth.isWindowOpen());
        assertTrue("las sesiones anteriores se invalidan", auth.generation() != genBefore);
        // El anterior ya no entra, el nuevo sí.
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(MOTO, true, SECRET_A, null));
        assertEquals(AuthPolicy.Result.AUTHENTICATED, auth.authenticate(OTHER, true, SECRET_B, null));
    }

    @Test
    public void codeCannotBeReused() {
        enrollMoto();
        assertTrue(auth.openCodeWindow(CODE));
        assertEquals(AuthPolicy.Result.ENROLLED, auth.authenticate(OTHER, true, SECRET_B, CODE));
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(MOTO, true, SECRET_A, CODE));
    }

    @Test
    public void wrongCodeIsDeniedAndAttemptsAreLimited() {
        enrollMoto();
        assertTrue(auth.openCodeWindow(CODE));
        for (int i = 0; i < ProtocolConstants.AUTH_MAX_CODE_ATTEMPTS; i++) {
            assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(OTHER, true, SECRET_B, "00000000"));
        }
        assertFalse("la ventana se cierra al agotar los intentos", auth.isWindowOpen());
        // Ni siquiera el código correcto sirve ya.
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(OTHER, true, SECRET_B, CODE));
        assertEquals(MOTO, store.mac);
    }

    @Test
    public void codeWindowExpires() {
        enrollMoto();
        assertTrue(auth.openCodeWindow(CODE));
        clock.now += ProtocolConstants.AUTH_WINDOW_MS;
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(OTHER, true, SECRET_B, CODE));
        assertEquals(MOTO, store.mac);
    }

    @Test
    public void codeWithoutAnOpenWindowIsDenied() {
        enrollMoto();
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(OTHER, true, SECRET_B, CODE));
    }

    @Test
    public void unbondedPhoneCannotUseTheCode() {
        enrollMoto();
        assertTrue(auth.openCodeWindow(CODE));
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(OTHER, false, SECRET_B, CODE));
        assertEquals(MOTO, store.mac);
    }

    @Test
    public void firstWindowDoesNotAcceptCodeEnrollment() {
        assertTrue(auth.openFirstWindow());
        assertEquals(AuthPolicy.Result.DENIED, auth.authenticate(MOTO, true, SECRET_A, CODE));
        assertFalse(auth.isEnrolled());
    }

    @Test
    public void oldDeviceStillWorksWhileCodeWindowIsOpen() {
        enrollMoto();
        assertTrue(auth.openCodeWindow(CODE));
        assertEquals(AuthPolicy.Result.AUTHENTICATED, auth.authenticate(MOTO, true, SECRET_A, null));
    }

    // --- restablecer ---

    @Test
    public void resetForgetsTheDeviceAndBumpsGeneration() {
        enrollMoto();
        int gen = auth.generation();
        auth.reset();
        assertFalse(auth.isEnrolled());
        assertNull(store.mac);
        assertTrue(auth.generation() != gen);
        assertTrue("se puede volver a autorizar", auth.openFirstWindow());
    }
}

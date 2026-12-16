package com.zabletmist.musicbridge.protocol;

import java.io.UnsupportedEncodingException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Reglas de autorización del receptor, sin dependencias de Android (se prueban en CI).
 *
 * <p>Un solo dispositivo autorizado a la vez: se guarda su MAC y el hash SHA-256 de su secreto.
 * El secreto en claro nunca se guarda.
 *
 * <p>Hay dos formas de autorizar un dispositivo, siempre dentro de una ventana limitada
 * ({@link ProtocolConstants#AUTH_WINDOW_MS}):
 * <ul>
 *   <li><b>Primera vez</b> (nadie autorizado): la ventana acepta al primer dispositivo
 *       <i>ya emparejado</i> que presente un secreto.</li>
 *   <li><b>Cambio de teléfono</b>: un controlador ya autorizado abre una ventana con un código de
 *       un solo uso; el teléfono nuevo debe presentar ese código y su propio secreto. El nuevo
 *       <i>reemplaza</i> al anterior.</li>
 * </ul>
 *
 * <p>El estado de la ventana vive solo en memoria: si el servicio se reinicia, la ventana se
 * cierra (más seguro). Los métodos son sincronizados porque los usan la interfaz y el servicio.
 */
public final class AuthPolicy {

    /** Almacén persistente del dispositivo autorizado. */
    public interface Store {
        /** MAC en mayúsculas o null si no hay dispositivo autorizado. */
        String getMac();

        /** Hash SHA-256 (hex) del secreto, o null. */
        String getSecretHash();

        void save(String mac, String secretHash);

        void clear();
    }

    /** Reloj monótono en milisegundos (en Android, SystemClock.elapsedRealtime). */
    public interface Clock {
        long nowMs();
    }

    public enum Result {
        /** Dispositivo ya autorizado, secreto correcto. */
        AUTHENTICATED,
        /** Dispositivo nuevo autorizado ahora (ventana consumida). */
        ENROLLED,
        /** Rechazado (no se dice por qué para no dar pistas). */
        DENIED,
        /** Secreto o código con formato inválido. */
        INVALID
    }

    private static final Pattern SECRET_PATTERN = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Pattern CODE_PATTERN = Pattern.compile("[0-9]+");

    private final Store store;
    private final Clock clock;

    private boolean windowOpen = false;
    private boolean windowNeedsCode = false;
    private String windowCode = null;
    private long windowExpiresAt = 0L;
    private int codeAttemptsLeft = 0;
    private int generation = 0;

    public AuthPolicy(Store store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public static boolean isValidSecret(String secret) {
        return secret != null
                && secret.length() >= ProtocolConstants.AUTH_SECRET_MIN_LENGTH
                && secret.length() <= ProtocolConstants.AUTH_SECRET_MAX_LENGTH
                && SECRET_PATTERN.matcher(secret).matches();
    }

    public static boolean isValidCode(String code) {
        return code != null
                && code.length() == ProtocolConstants.AUTH_CODE_LENGTH
                && CODE_PATTERN.matcher(code).matches();
    }

    public synchronized boolean isEnrolled() {
        return store.getMac() != null && store.getSecretHash() != null;
    }

    public synchronized boolean isWindowOpen() {
        expireIfNeeded();
        return windowOpen;
    }

    /** Milisegundos que le quedan a la ventana (0 si está cerrada). */
    public synchronized long windowRemainingMs() {
        expireIfNeeded();
        return windowOpen ? Math.max(0L, windowExpiresAt - clock.nowMs()) : 0L;
    }

    /**
     * Cambia cada vez que se autoriza a otro dispositivo o se restablece. Una sesión que guardó
     * una generación distinta ya no es válida y debe cerrarse.
     */
    public synchronized int generation() {
        return generation;
    }

    /** Abre la ventana de primera vez. Falla (false) si ya hay un dispositivo autorizado. */
    public synchronized boolean openFirstWindow() {
        if (isEnrolled()) {
            return false;
        }
        open(false, null);
        return true;
    }

    /**
     * Abre la ventana de cambio de teléfono con un código de un solo uso. Solo debe llamarse desde
     * una sesión ya autenticada. Devuelve false si el código tiene formato inválido.
     */
    public synchronized boolean openCodeWindow(String code) {
        if (!isValidCode(code) || !isEnrolled()) {
            return false;
        }
        open(true, code);
        return true;
    }

    public synchronized void closeWindow() {
        windowOpen = false;
        windowNeedsCode = false;
        windowCode = null;
        windowExpiresAt = 0L;
        codeAttemptsLeft = 0;
    }

    /** Olvida al dispositivo autorizado y cierra la ventana. Invalida las sesiones abiertas. */
    public synchronized void reset() {
        store.clear();
        closeWindow();
        generation++;
    }

    /**
     * Intenta autenticar o autorizar.
     *
     * @param mac    dirección del dispositivo remoto
     * @param bonded true si Android lo tiene emparejado; un dispositivo no emparejado nunca pasa
     * @param secret secreto del dispositivo (obligatorio)
     * @param code   código de un solo uso (solo para cambio de teléfono), o null
     */
    public synchronized Result authenticate(String mac, boolean bonded, String secret, String code) {
        if (mac == null || !isValidSecret(secret) || (code != null && !isValidCode(code))) {
            return Result.INVALID;
        }
        if (!bonded) {
            return Result.DENIED;
        }
        String macNorm = mac.toUpperCase(Locale.US);
        expireIfNeeded();

        if (code != null) {
            // Cambio de teléfono: exige ventana abierta con código.
            if (!windowOpen || !windowNeedsCode) {
                return Result.DENIED;
            }
            if (!constantTimeEquals(code, windowCode)) {
                codeAttemptsLeft--;
                if (codeAttemptsLeft <= 0) {
                    closeWindow();
                }
                return Result.DENIED;
            }
            enroll(macNorm, secret);
            return Result.ENROLLED;
        }

        if (isEnrolled()) {
            boolean ok = macNorm.equals(store.getMac())
                    && constantTimeEquals(hash(secret), store.getSecretHash());
            return ok ? Result.AUTHENTICATED : Result.DENIED;
        }

        // Nadie autorizado: solo dentro de la ventana de primera vez.
        if (windowOpen && !windowNeedsCode) {
            enroll(macNorm, secret);
            return Result.ENROLLED;
        }
        return Result.DENIED;
    }

    // --- internos ---

    private void open(boolean needsCode, String code) {
        windowOpen = true;
        windowNeedsCode = needsCode;
        windowCode = code;
        windowExpiresAt = clock.nowMs() + ProtocolConstants.AUTH_WINDOW_MS;
        codeAttemptsLeft = ProtocolConstants.AUTH_MAX_CODE_ATTEMPTS;
    }

    private void enroll(String macNorm, String secret) {
        store.save(macNorm, hash(secret));
        closeWindow();
        generation++;
    }

    private void expireIfNeeded() {
        if (windowOpen && clock.nowMs() >= windowExpiresAt) {
            closeWindow();
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(utf8(a), utf8(b));
    }

    static String hash(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(utf8(text));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (int i = 0; i < d.length; i++) {
                int v = d[i] & 0xFF;
                sb.append(Character.forDigit(v >>> 4, 16)).append(Character.forDigit(v & 0x0F, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }

    private static byte[] utf8(String s) {
        try {
            return s.getBytes("UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}

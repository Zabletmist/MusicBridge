package com.zabletmist.musicbridge.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.google.gson.JsonObject;

import org.junit.Test;

public class JsonCodecTest {

    private static void assertDecodeFails(String json, String expectedCode) {
        try {
            JsonCodec.decode(json);
            fail("Se esperaba " + expectedCode + " para: " + json);
        } catch (ProtocolException e) {
            assertEquals(expectedCode, e.getCode());
        }
    }

    @Test
    public void encodeProducesExactContract() {
        Message m = Message.request("r1", MessageTypes.PING);
        assertEquals("{\"protocol_version\":1,\"request_id\":\"r1\",\"type\":\"PING\",\"payload\":{}}",
                JsonCodec.encode(m));
    }

    @Test
    public void roundTripPreservesEverything() throws Exception {
        JsonObject payload = new JsonObject();
        payload.addProperty("position_ms", 1234);
        payload.addProperty("title", "Canci\u00f3n \u65e5\u672c\u8a9e \uD83C\uDFB5");
        Message original = Message.request("abc-123", MessageTypes.SEEK, payload);
        Message decoded = JsonCodec.decode(JsonCodec.encodeToBytes(original));
        assertEquals(original, decoded);
        assertEquals("Canci\u00f3n \u65e5\u672c\u8a9e \uD83C\uDFB5",
                decoded.getPayload().get("title").getAsString());
    }

    @Test
    public void decodesGoldenMessagesForEveryKnownType() throws Exception {
        String[] types = {
                MessageTypes.HELLO, MessageTypes.AUTH, MessageTypes.AUTH_RESULT, MessageTypes.PING,
                MessageTypes.PONG, MessageTypes.ERROR, MessageTypes.DISCONNECT,
                MessageTypes.GET_DEVICE_INFO, MessageTypes.GET_STATUS, MessageTypes.GET_LIBRARY,
                MessageTypes.PLAY, MessageTypes.PAUSE, MessageTypes.TOGGLE_PLAYBACK,
                MessageTypes.NEXT, MessageTypes.PREVIOUS, MessageTypes.SEEK, MessageTypes.SET_VOLUME };
        for (String type : types) {
            String json = "{\"protocol_version\":1,\"request_id\":\"x\",\"type\":\"" + type + "\",\"payload\":{}}";
            Message m = JsonCodec.decode(json);
            assertEquals(type, m.getType());
            assertTrue(MessageTypes.isKnown(type));
        }
    }

    @Test
    public void unknownTypeDecodesButIsNotKnown() throws Exception {
        Message m = JsonCodec.decode(
                "{\"protocol_version\":1,\"request_id\":\"x\",\"type\":\"FUTURE_THING\",\"payload\":{}}");
        assertEquals("FUTURE_THING", m.getType());
        assertFalse(MessageTypes.isKnown(m.getType()));
    }

    @Test
    public void unknownExtraFieldsAreIgnored() throws Exception {
        Message m = JsonCodec.decode(
                "{\"protocol_version\":1,\"request_id\":\"x\",\"type\":\"PING\",\"payload\":{},\"extra\":5}");
        assertEquals("PING", m.getType());
    }

    @Test
    public void rejectsInvalidJson() {
        assertDecodeFails("{not json", ErrorCodes.MALFORMED_JSON);
        assertDecodeFails("", ErrorCodes.MALFORMED_JSON);
        assertDecodeFails("[1,2,3]", ErrorCodes.MALFORMED_JSON);
        assertDecodeFails("\"texto\"", ErrorCodes.MALFORMED_JSON);
        assertDecodeFails("{\"protocol_version\":1} basura", ErrorCodes.MALFORMED_JSON);
    }

    @Test
    public void rejectsMissingFields() {
        assertDecodeFails("{\"request_id\":\"x\",\"type\":\"PING\",\"payload\":{}}", ErrorCodes.MISSING_FIELD);
        assertDecodeFails("{\"protocol_version\":1,\"type\":\"PING\",\"payload\":{}}", ErrorCodes.MISSING_FIELD);
        assertDecodeFails("{\"protocol_version\":1,\"request_id\":\"x\",\"payload\":{}}", ErrorCodes.MISSING_FIELD);
        assertDecodeFails("{\"protocol_version\":1,\"request_id\":\"x\",\"type\":\"PING\"}", ErrorCodes.MISSING_FIELD);
        assertDecodeFails("{\"protocol_version\":1,\"request_id\":null,\"type\":\"PING\",\"payload\":{}}",
                ErrorCodes.MISSING_FIELD);
    }

    @Test
    public void rejectsWrongFieldTypes() {
        assertDecodeFails("{\"protocol_version\":\"1\",\"request_id\":\"x\",\"type\":\"PING\",\"payload\":{}}",
                ErrorCodes.INVALID_FIELD);
        assertDecodeFails("{\"protocol_version\":1.5,\"request_id\":\"x\",\"type\":\"PING\",\"payload\":{}}",
                ErrorCodes.INVALID_FIELD);
        assertDecodeFails("{\"protocol_version\":1,\"request_id\":7,\"type\":\"PING\",\"payload\":{}}",
                ErrorCodes.INVALID_FIELD);
        assertDecodeFails("{\"protocol_version\":1,\"request_id\":\"x\",\"type\":\"PING\",\"payload\":[]}",
                ErrorCodes.INVALID_FIELD);
        assertDecodeFails("{\"protocol_version\":1,\"request_id\":\"x\",\"type\":\"PING\",\"payload\":\"p\"}",
                ErrorCodes.INVALID_FIELD);
    }

    @Test
    public void rejectsInvalidRequestIdAndType() {
        assertDecodeFails("{\"protocol_version\":1,\"request_id\":\"\",\"type\":\"PING\",\"payload\":{}}",
                ErrorCodes.INVALID_FIELD);
        StringBuilder longId = new StringBuilder();
        for (int i = 0; i < ProtocolConstants.MAX_REQUEST_ID_LENGTH + 1; i++) longId.append('a');
        assertDecodeFails("{\"protocol_version\":1,\"request_id\":\"" + longId + "\",\"type\":\"PING\",\"payload\":{}}",
                ErrorCodes.INVALID_FIELD);
        assertDecodeFails("{\"protocol_version\":1,\"request_id\":\"x\",\"type\":\"ping\",\"payload\":{}}",
                ErrorCodes.INVALID_FIELD);
        assertDecodeFails("{\"protocol_version\":1,\"request_id\":\"x\",\"type\":\"\",\"payload\":{}}",
                ErrorCodes.INVALID_FIELD);
        assertDecodeFails("{\"protocol_version\":1,\"request_id\":\"x\",\"type\":\"rm -rf\",\"payload\":{}}",
                ErrorCodes.INVALID_FIELD);
    }

    @Test
    public void rejectsIncompatibleVersion() {
        assertDecodeFails("{\"protocol_version\":2,\"request_id\":\"x\",\"type\":\"PING\",\"payload\":{}}",
                ErrorCodes.UNSUPPORTED_VERSION);
        assertDecodeFails("{\"protocol_version\":0,\"request_id\":\"x\",\"type\":\"PING\",\"payload\":{}}",
                ErrorCodes.UNSUPPORTED_VERSION);
    }

    @Test
    public void rejectsInvalidUtf8() {
        try {
            JsonCodec.decode(new byte[] { (byte) 0xC3, 0x28 });
            fail();
        } catch (ProtocolException e) {
            assertEquals(ErrorCodes.INVALID_UTF8, e.getCode());
        }
    }

    @Test
    public void deeplyNestedJsonIsRejectedNotCrashing() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 20000; i++) sb.append('[');
        try {
            JsonCodec.decode(sb.toString());
            fail();
        } catch (ProtocolException e) {
            assertEquals(ErrorCodes.MALFORMED_JSON, e.getCode());
        }
    }

    @Test
    public void successAndErrorCorrelateRequestId() {
        Message req = Message.request("req-9", MessageTypes.GET_STATUS);
        Message ok = Message.success(req, new JsonObject());
        assertEquals("req-9", ok.getRequestId());
        assertEquals(MessageTypes.GET_STATUS, ok.getType());
        assertFalse(ok.isError());

        Message err = Message.error("req-9", ErrorCodes.UNKNOWN_TYPE, "no soportado");
        assertEquals("req-9", err.getRequestId());
        assertTrue(err.isError());
        assertEquals(ErrorCodes.UNKNOWN_TYPE, err.getPayload().get("code").getAsString());

        assertEquals(MessageTypes.PONG,
                Message.success(Message.request("p", MessageTypes.PING), new JsonObject()).getType());
        assertEquals(MessageTypes.AUTH_RESULT,
                Message.success(Message.request("a", MessageTypes.AUTH), new JsonObject()).getType());
    }

    @Test(expected = IllegalArgumentException.class)
    public void constructorRejectsEmptyRequestId() {
        Message.request("", MessageTypes.PING);
    }
}

package com.zabletmist.musicbridge.protocol;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import com.google.gson.JsonObject;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

public class MessageStreamsTest {

    private static void assertReadFails(byte[] data, String expectedCode) throws IOException {
        try {
            MessageStreams.read(new ByteArrayInputStream(data));
            fail("Se esperaba " + expectedCode);
        } catch (ProtocolException e) {
            assertEquals(expectedCode, e.getCode());
        }
    }

    @Test
    public void headerIsBigEndianLengthOfUtf8Body() throws Exception {
        Message m = Message.request("r1", MessageTypes.PING);
        byte[] frame = TestStreams.frame(m);
        byte[] body = "{\"protocol_version\":1,\"request_id\":\"r1\",\"type\":\"PING\",\"payload\":{}}"
                .getBytes("UTF-8");
        assertArrayEquals(TestStreams.header(body.length), TestStreams.prefix(frame, 4));
        assertEquals(0, frame[0]);
        assertEquals(0, frame[1]);
        assertEquals(0, frame[2]);
        assertEquals(body.length, frame[3] & 0xFF);
        assertEquals(4 + body.length, frame.length);
    }

    @Test
    public void lengthCountsBytesNotCharacters() throws Exception {
        JsonObject payload = new JsonObject();
        payload.addProperty("t", "\u00f1\u65e5\uD83C\uDFB5");
        Message m = Message.request("r", MessageTypes.GET_STATUS, payload);
        byte[] frame = TestStreams.frame(m);
        int len = ((frame[0] & 0xFF) << 24) | ((frame[1] & 0xFF) << 16)
                | ((frame[2] & 0xFF) << 8) | (frame[3] & 0xFF);
        assertEquals(frame.length - 4, len);
        assertEquals(m, MessageStreams.read(new ByteArrayInputStream(frame)));
    }

    @Test
    public void roundTripThroughStreams() throws Exception {
        Message m = Message.request("id-1", MessageTypes.SET_VOLUME, new JsonObject());
        assertEquals(m, MessageStreams.read(new ByteArrayInputStream(TestStreams.frame(m))));
    }

    @Test
    public void readsMessageDeliveredOneByteAtATime() throws Exception {
        Message m = Message.request("slow", MessageTypes.GET_LIBRARY, new LibraryQuery(null, 10).toPayload());
        Message got = MessageStreams.read(new TestStreams.OneByteInputStream(TestStreams.frame(m)));
        assertEquals(m, got);
    }

    @Test
    public void readsConsecutiveMessagesWithoutLosingSync() throws Exception {
        Message a = Message.request("a", MessageTypes.PLAY);
        Message b = Message.request("b", MessageTypes.NEXT);
        Message c = Message.request("c", MessageTypes.PAUSE);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MessageStreams.write(out, a);
        MessageStreams.write(out, b);
        MessageStreams.write(out, c);
        TestStreams.OneByteInputStream in = new TestStreams.OneByteInputStream(out.toByteArray());
        assertEquals(a, MessageStreams.read(in));
        assertEquals(b, MessageStreams.read(in));
        assertEquals(c, MessageStreams.read(in));
        try {
            MessageStreams.read(in);
            fail();
        } catch (ProtocolException e) {
            assertEquals(ErrorCodes.END_OF_STREAM, e.getCode());
        }
    }

    @Test
    public void emptyStreamIsCleanEndOfStream() throws Exception {
        assertReadFails(new byte[0], ErrorCodes.END_OF_STREAM);
    }

    @Test
    public void partialHeaderIsTruncated() throws Exception {
        assertReadFails(new byte[] { 0, 0 }, ErrorCodes.TRUNCATED);
    }

    @Test
    public void partialBodyIsTruncated() throws Exception {
        byte[] frame = TestStreams.frame(Message.request("r", MessageTypes.PING));
        assertReadFails(TestStreams.prefix(frame, frame.length - 1), ErrorCodes.TRUNCATED);
        assertReadFails(TestStreams.prefix(frame, 5), ErrorCodes.TRUNCATED);
    }

    @Test
    public void zeroLengthIsInvalid() throws Exception {
        assertReadFails(TestStreams.header(0), ErrorCodes.INVALID_LENGTH);
    }

    @Test
    public void negativeLengthIsInvalid() throws Exception {
        assertReadFails(new byte[] { (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF }, ErrorCodes.INVALID_LENGTH);
        assertReadFails(new byte[] { (byte) 0x80, 0, 0, 0 }, ErrorCodes.INVALID_LENGTH);
    }

    @Test
    public void lengthAboveMaximumIsRejectedBeforeAllocating() throws Exception {
        // Solo cabecera: si el lector intentara reservar y leer, fallaría con TRUNCATED, no con MESSAGE_TOO_LARGE.
        assertReadFails(TestStreams.header(ProtocolConstants.MAX_MESSAGE_BYTES + 1), ErrorCodes.MESSAGE_TOO_LARGE);
        assertReadFails(TestStreams.header(Integer.MAX_VALUE), ErrorCodes.MESSAGE_TOO_LARGE);
    }

    @Test
    public void lengthEqualToMaximumIsAcceptedAsLength() throws Exception {
        // Con exactamente el máximo, la lectura llega al cuerpo (que aquí falta): TRUNCATED, no error de longitud.
        assertReadFails(TestStreams.header(ProtocolConstants.MAX_MESSAGE_BYTES), ErrorCodes.TRUNCATED);
    }

    @Test
    public void invalidUtf8BodyIsRejected() throws Exception {
        byte[] data = TestStreams.concat(TestStreams.header(2), new byte[] { (byte) 0xC3, 0x28 });
        assertReadFails(data, ErrorCodes.INVALID_UTF8);
    }

    @Test
    public void validFrameWithInvalidJsonBodyIsMalformedJson() throws Exception {
        byte[] body = "{no".getBytes("UTF-8");
        assertReadFails(TestStreams.concat(TestStreams.header(body.length), body), ErrorCodes.MALFORMED_JSON);
    }

    @Test
    public void writeRejectsOversizedMessage() throws Exception {
        JsonObject payload = new JsonObject();
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < ProtocolConstants.MAX_MESSAGE_BYTES; i++) big.append('x');
        payload.addProperty("blob", big.toString());
        try {
            MessageStreams.write(new ByteArrayOutputStream(), Message.request("r", MessageTypes.GET_LIBRARY, payload));
            fail();
        } catch (ProtocolException e) {
            assertEquals(ErrorCodes.MESSAGE_TOO_LARGE, e.getCode());
        }
    }
}

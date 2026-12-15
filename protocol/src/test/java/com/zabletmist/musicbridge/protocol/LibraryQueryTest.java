package com.zabletmist.musicbridge.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

public class LibraryQueryTest {

    private static LibraryQuery parse(String json) throws ProtocolException {
        return LibraryQuery.fromPayload(JsonParser.parseString(json).getAsJsonObject());
    }

    private static void assertInvalid(String json) {
        try {
            parse(json);
            fail("Se esperaba INVALID_FIELD para " + json);
        } catch (ProtocolException e) {
            assertEquals(ErrorCodes.INVALID_FIELD, e.getCode());
        }
    }

    @Test
    public void emptyPayloadUsesDefaults() throws Exception {
        LibraryQuery q = parse("{}");
        assertNull(q.getCursor());
        assertEquals(ProtocolConstants.DEFAULT_PAGE_LIMIT, q.getLimit());
    }

    @Test
    public void nullCursorMeansFirstPage() throws Exception {
        LibraryQuery q = parse("{\"cursor\":null,\"limit\":20}");
        assertNull(q.getCursor());
        assertEquals(20, q.getLimit());
    }

    @Test
    public void cursorIsKeptOpaque() throws Exception {
        assertEquals("snap7:120", parse("{\"cursor\":\"snap7:120\",\"limit\":5}").getCursor());
    }

    @Test
    public void limitAboveMaximumIsClamped() throws Exception {
        assertEquals(ProtocolConstants.MAX_PAGE_LIMIT, parse("{\"limit\":100000}").getLimit());
    }

    @Test
    public void rejectsBadValues() {
        assertInvalid("{\"limit\":0}");
        assertInvalid("{\"limit\":-3}");
        assertInvalid("{\"limit\":2.5}");
        assertInvalid("{\"limit\":\"10\"}");
        assertInvalid("{\"cursor\":\"\"}");
        assertInvalid("{\"cursor\":42}");
    }

    @Test
    public void toPayloadRoundTrips() throws Exception {
        JsonObject p = new LibraryQuery("abc", 25).toPayload();
        LibraryQuery q = LibraryQuery.fromPayload(p);
        assertEquals("abc", q.getCursor());
        assertEquals(25, q.getLimit());
        assertNull(LibraryQuery.fromPayload(new LibraryQuery(null, 10).toPayload()).getCursor());
    }
}

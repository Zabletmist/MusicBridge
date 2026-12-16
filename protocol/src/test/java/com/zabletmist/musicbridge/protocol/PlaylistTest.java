package com.zabletmist.musicbridge.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class PlaylistTest {

    private Playlist pl;

    private static TrackInfo t(long id) {
        return new TrackInfo(id, "T" + id, "A" + id, 180000, "/sdcard/" + id + ".mp3");
    }

    private static List<TrackInfo> tracks(long... ids) {
        List<TrackInfo> l = new ArrayList<TrackInfo>();
        for (long id : ids) {
            l.add(t(id));
        }
        return l;
    }

    @Before
    public void setUp() {
        pl = new Playlist();
    }

    @Test
    public void emptyPlaylistHasNoCurrentAndNothingToAdvance() {
        assertEquals(0, pl.size());
        assertNull(pl.current());
        assertNull(pl.advance());
        assertNull(pl.retreat());
        assertNull(pl.selectFirst());
    }

    @Test
    public void tracksAreSortedById() {
        pl.replace(tracks(30, 10, 20));
        assertEquals(10, pl.selectFirst().getId());
        assertEquals(20, pl.advance().getId());
        assertEquals(30, pl.advance().getId());
    }

    @Test
    public void advanceWrapsAroundAndRetreatWraps() {
        pl.replace(tracks(1, 2, 3));
        pl.select(3);
        assertEquals(1, pl.advance().getId());
        assertEquals(3, pl.retreat().getId());
        assertEquals(2, pl.retreat().getId());
    }

    @Test
    public void advanceWithNothingSelectedStartsAtTheFirst() {
        pl.replace(tracks(5, 6));
        assertEquals(5, pl.advance().getId());
    }

    @Test
    public void retreatWithNothingSelectedStillReturnsATrack() {
        pl.replace(tracks(5, 6));
        // Sin pista seleccionada, retreat() debe devolver una pista válida sin fallar.
        assertNotNull(pl.retreat());
    }

    @Test
    public void selectUnknownIdFailsAndKeepsCurrent() {
        pl.replace(tracks(1, 2));
        pl.select(1);
        assertFalse(pl.select(99));
        assertEquals(1, pl.current().getId());
    }

    @Test
    public void replaceKeepsCurrentTrackWhenItStillExists() {
        pl.replace(tracks(1, 2, 3));
        pl.select(2);
        pl.replace(tracks(0, 2, 3, 4));
        assertEquals(2, pl.current().getId());
        assertEquals(3, pl.advance().getId());
    }

    @Test
    public void replaceDropsCurrentWhenItDisappears() {
        pl.replace(tracks(1, 2, 3));
        pl.select(2);
        pl.replace(tracks(1, 3));
        assertNull(pl.current());
    }

    @Test
    public void snapshotChangesWhenTheLibraryChangesAndNotOtherwise() {
        pl.replace(tracks(1, 2, 3));
        int s1 = pl.snapshot();
        pl.replace(tracks(3, 2, 1));   // mismo contenido, otro orden de entrada
        assertEquals(s1, pl.snapshot());
        pl.replace(tracks(1, 2, 3, 4));
        assertTrue(pl.snapshot() != s1);
        pl.replace(tracks(1, 2));
        assertTrue(pl.snapshot() != s1);
    }

    @Test
    public void restartRuleThreshold() {
        assertFalse(Playlist.shouldRestartOnPrevious(3000));
        assertTrue(Playlist.shouldRestartOnPrevious(3001));
        assertFalse(Playlist.shouldRestartOnPrevious(0));
    }

    // --- paginación ---

    private static LibraryQuery q(String cursor, int limit) {
        return new LibraryQuery(cursor, limit);
    }

    @Test
    public void pagingWalksTheWholeLibraryWithoutGapsOrRepeats() throws Exception {
        List<TrackInfo> all = new ArrayList<TrackInfo>();
        for (int i = 1; i <= 137; i++) {
            all.add(t(i * 7L));   // ids no consecutivos
        }
        pl.replace(all);

        String cursor = null;
        long last = -1;
        int seen = 0;
        int pages = 0;
        do {
            JsonObject page = pl.page(q(cursor, 50));
            assertEquals(137, page.get("total").getAsInt());
            assertEquals(pl.snapshot(), page.get("snapshot").getAsInt());
            JsonArray arr = page.getAsJsonArray("tracks");
            assertTrue(arr.size() <= 50);
            for (int i = 0; i < arr.size(); i++) {
                long id = arr.get(i).getAsJsonObject().get("id").getAsLong();
                assertTrue("ids estrictamente crecientes", id > last);
                last = id;
                seen++;
            }
            cursor = page.get("next_cursor").isJsonNull() ? null : page.get("next_cursor").getAsString();
            pages++;
        } while (cursor != null && pages < 10);
        assertEquals(137, seen);
        assertEquals(3, pages);
    }

    @Test
    public void lastPageHasNullNextCursorAndExactMultipleDoesNotLoop() throws Exception {
        pl.replace(tracks(1, 2, 3, 4));
        JsonObject p1 = pl.page(q(null, 2));
        assertEquals("2", p1.get("next_cursor").getAsString());
        JsonObject p2 = pl.page(q("2", 2));
        assertEquals(2, p2.getAsJsonArray("tracks").size());
        assertTrue(p2.get("next_cursor").isJsonNull());
        JsonObject p3 = pl.page(q("4", 2));
        assertEquals(0, p3.getAsJsonArray("tracks").size());
        assertTrue(p3.get("next_cursor").isJsonNull());
    }

    @Test
    public void pageDoesNotLeakFilePaths() throws Exception {
        pl.replace(tracks(1));
        String json = pl.page(q(null, 50)).toString();
        assertFalse(json.contains("/sdcard"));
        assertFalse(json.contains("path"));
        assertTrue(json.contains("\"duration_ms\":180000"));
    }

    @Test
    public void emptyLibraryGivesAnEmptyPage() throws Exception {
        JsonObject page = pl.page(q(null, 50));
        assertEquals(0, page.get("total").getAsInt());
        assertEquals(0, page.getAsJsonArray("tracks").size());
        assertTrue(page.get("next_cursor").isJsonNull());
    }

    @Test
    public void invalidCursorsAreRejected() {
        pl.replace(tracks(1, 2));
        String[] bad = { "abc", "-5", "1.5", "99999999999999999999" };
        for (String c : bad) {
            try {
                pl.page(q(c, 10));
                fail("se esperaba INVALID_FIELD para cursor " + c);
            } catch (ProtocolException e) {
                assertEquals(ErrorCodes.INVALID_FIELD, e.getCode());
            }
        }
    }

    @Test
    public void titlesWithQuotesAndUnicodeSurviveEncoding() throws Exception {
        List<TrackInfo> l = new ArrayList<TrackInfo>();
        l.add(new TrackInfo(1, "Cuando \"tu\" mayor PODER | 日本", null, 1000, "/x"));
        pl.replace(l);
        Message m = Message.request("r", MessageTypes.GET_LIBRARY);
        Message resp = Message.success(m, pl.page(q(null, 50)));
        Message back = JsonCodec.decode(JsonCodec.encodeToBytes(resp));
        JsonObject first = back.getPayload().getAsJsonArray("tracks").get(0).getAsJsonObject();
        assertEquals("Cuando \"tu\" mayor PODER | 日本", first.get("title").getAsString());
        assertEquals("", first.get("artist").getAsString());
    }

    @Test
    public void aFullPageFitsInTheMessageSizeLimit() throws Exception {
        List<TrackInfo> l = new ArrayList<TrackInfo>();
        StringBuilder longTitle = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            longTitle.append('ñ');   // 2 bytes en UTF-8
        }
        for (int i = 1; i <= 60; i++) {
            l.add(new TrackInfo(i, longTitle.toString(), longTitle.toString(), 1000, "/x"));
        }
        pl.replace(l);
        Message resp = Message.success(Message.request("r", MessageTypes.GET_LIBRARY),
                pl.page(q(null, ProtocolConstants.MAX_PAGE_LIMIT)));
        int bytes = JsonCodec.encodeToBytes(resp).length;
        assertTrue("página de " + bytes + " bytes supera el máximo", bytes <= ProtocolConstants.MAX_MESSAGE_BYTES);
    }
}

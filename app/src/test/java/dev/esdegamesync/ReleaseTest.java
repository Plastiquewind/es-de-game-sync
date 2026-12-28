package dev.esdegamesync;

import static org.junit.Assert.*;
import org.json.JSONException;
import org.junit.Test;

public class ReleaseTest {
    private static final String BASE = "https://github.com/" + Release.REPO + "/releases/download/v0.2.0/";

    private static String json(String tag, String assets) { return "{\"tag_name\":\"" + tag + "\",\"body\":\" Notes \",\"assets\":[" + assets + "]}"; }
    private static String asset(String name, String url, String digest) {
        return "{\"name\":\"" + name + "\",\"size\":12,\"digest\":" + digest + ",\"browser_download_url\":\"" + url + "\"}";
    }

    @Test public void readsTheApkAmongTheFiles() throws Exception {
        Release r = Release.parse(json("v0.2.0", asset("notes.txt", BASE + "notes.txt", "null") + "," + asset("a.apk", BASE + "a.apk", "\"sha256:ab\"")));
        assertEquals("0.2.0", r.version);
        assertEquals("Notes", r.notes);
        assertEquals(BASE + "a.apk", r.url);
        assertEquals("ab", r.sha256);
        assertEquals(12, r.size);
    }
    @Test public void acceptsMissingDigestAndNotes() throws Exception {
        Release r = Release.parse("{\"tag_name\":\"1.0\",\"body\":null,\"assets\":[" + asset("a.apk", BASE + "a.apk", "null") + "]}");
        assertNull(r.sha256);
        assertEquals("", r.notes);
    }
    @Test public void refusesUnusableReleases() {
        assertThrows(JSONException.class, () -> Release.parse(json("v0.2.0", "")));
        assertThrows(JSONException.class, () -> Release.parse(json("nightly", asset("a.apk", BASE + "a.apk", "null"))));
        assertThrows(JSONException.class, () -> Release.parse(json("v0.2.0", asset("a.apk", "https://example.com/a.apk", "null"))));
    }
    @Test public void comparesVersionsByNumber() {
        assertTrue(Release.newer("0.10.0", "0.9.1"));
        assertTrue(Release.newer("0.1.1", "0.1"));
        assertFalse(Release.newer("0.1.0", "0.1"));
        assertFalse(Release.newer("0.1.0", "0.2.0"));
        assertFalse(Release.newer("nightly", "0.1.0"));
    }
}

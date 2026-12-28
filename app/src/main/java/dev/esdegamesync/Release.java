package dev.esdegamesync;

import java.util.regex.*;
import org.json.*;

/** A published version of this app, as described by GitHub. No Android classes besides org.json. */
final class Release {
    static final String REPO = "Plastiquewind/es-de-game-sync";

    final String version, notes, url, sha256; // sha256 is null if GitHub gives none.
    final long size;

    private Release(String version, String notes, String url, String sha256, long size) {
        this.version = version; this.notes = notes; this.url = url; this.sha256 = sha256; this.size = size;
    }

    /** Reads GitHub's answer. Throws if it has no version number or no APK. */
    static Release parse(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        String version = o.getString("tag_name").replaceFirst("^[vV]", "");
        if (numbers(version) == null) throw new JSONException("Not a version number: " + version);
        JSONArray assets = o.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            String url = a.getString("browser_download_url");
            if (!a.getString("name").endsWith(".apk") || !url.startsWith("https://github.com/" + REPO + "/releases/download/")) continue;
            String digest = a.isNull("digest") ? "" : a.getString("digest");
            return new Release(version, o.isNull("body") ? "" : o.getString("body").trim(), url,
                    digest.startsWith("sha256:") ? digest.substring(7) : null, a.getLong("size"));
        }
        throw new JSONException("The release has no APK");
    }

    /** Whether version a comes after b. False if either is not a version number. */
    static boolean newer(String a, String b) {
        int[] x = numbers(a), y = numbers(b);
        if (x == null || y == null) return false;
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int d = Integer.compare(i < x.length ? x[i] : 0, i < y.length ? y[i] : 0);
            if (d != 0) return d > 0;
        }
        return false;
    }
    private static int[] numbers(String v) {
        if (!Pattern.matches("\\d{1,9}(\\.\\d{1,9})*", v)) return null;
        String[] s = v.split("\\.");
        int[] n = new int[s.length];
        for (int i = 0; i < n.length; i++) n[i] = Integer.parseInt(s[i]);
        return n;
    }
}

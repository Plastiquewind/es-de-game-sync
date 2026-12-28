package dev.esdegamesync;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;

/** Saved settings and state. */
final class Store {
    final SharedPreferences p;
    Store(Context c) { p = c.getSharedPreferences("sync", Context.MODE_PRIVATE); }

    boolean enabled() { return p.getBoolean("enabled", false); }
    void setEnabled(boolean v) { p.edit().putBoolean("enabled", v).commit(); }
    String root() { return p.getString("root", null); }
    void setRoot(String v) { p.edit().putString("root", v).remove("listed").commit(); }
    /** When entries last changed without ES-DE having restarted since, or 0. */
    long changedAt() { return p.getLong("changedAt", 0); }
    void setChangedAt(long v) { p.edit().putLong("changedAt", v).commit(); }
    String status() { return p.getString("status", "Not synced yet"); }
    void setStatus(String v) { p.edit().putString("status", v).apply(); }
    Set<String> set(String key) { return new HashSet<>(p.getStringSet(key, Set.of())); }
    void setSet(String key, Set<String> v) { p.edit().putStringSet(key, new HashSet<>(v)).commit(); }

    void choose(String pkg, boolean inList) {
        Set<String> inc = set("include"), exc = set("exclude");
        if (inList) { inc.add(pkg); exc.remove(pkg); } else { inc.remove(pkg); exc.add(pkg); }
        Set<String> listed = set("listed"); listed.remove(pkg);
        setSet("include", inc); setSet("exclude", exc); setSet("listed", listed);
    }
    Map<String, String> names() {
        Map<String, String> m = new HashMap<>();
        for (String s : set("names")) { int i = s.indexOf('/'); if (i > 0) m.put(s.substring(0, i), s.substring(i + 1)); }
        return m;
    }
    void setNames(Map<String, String> m) {
        Set<String> s = new HashSet<>();
        for (Map.Entry<String, String> e : m.entrySet()) s.add(e.getKey() + "/" + e.getValue());
        setSet("names", s);
    }
}

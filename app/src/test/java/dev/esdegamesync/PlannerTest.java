package dev.esdegamesync;

import static org.junit.Assert.*;
import java.util.*;
import org.junit.*;

public class PlannerTest {
    private Planner.Input in;

    @Before public void setUp() { in = new Planner.Input(); }
    private void app(String pkg, String label, boolean game) { in.installed.add(pkg); in.apps.add(new Planner.App(pkg, label, game)); }
    private void entry(String file, String pkg) { in.entries.put(file, pkg); in.fileNames.add(file); }

    @Test public void addsGameSkipsPlainApp() {
        app("a.game", "Game", true); app("a.tool", "Tool", false);
        assertEquals(Map.of("Game.app", "a.game"), Planner.plan(in).add);
    }
    @Test public void recognisesGamesByStoreAndEngine() {
        assertTrue(Planner.looksLikeGame("a.game", "a.game.Main", "com.epicgames.portal"));
        assertTrue(Planner.looksLikeGame("a.game", "com.epicgames.unreal.GameActivity", null));
        assertTrue(Planner.looksLikeGame("a.game", "com.unity3d.player.UnityPlayerActivity", "com.android.vending"));
        assertFalse(Planner.looksLikeGame("com.epicgames.portal", "com.epicgames.portal.ui.MainActivity", "com.epicgames.portal"));
        assertFalse(Planner.looksLikeGame("a.tool", "a.tool.Main", null));
    }
    @Test public void undecidedAreOnlyUnmarkedAppsWithoutAChoice() {
        app("a.port", "Port", false); app("a.game", "Game", true); app("a.listed", "Listed", false); entry("Listed.app", "a.listed");
        app("a.hidden", "Hidden", false); in.exclude.add("a.hidden");
        app("a.shown", "Shown", false); in.include.add("a.shown");
        app("a.emu", "Emu", false); in.elsewhere.add("a.emu");
        List<String> pkgs = new ArrayList<>();
        for (Planner.App a : Planner.undecided(in)) pkgs.add(a.pkg);
        assertEquals(List.of("a.port"), pkgs);
    }
    @Test public void customNameIsKept() {
        app("a.game", "Need for Speed", true); entry("NFSMW.app", "a.game");
        assertTrue(Planner.plan(in).isEmpty());
    }
    @Test public void removesOnlyUninstalled() {
        app("a.here", "Here", false); entry("Here.app", "a.here"); entry("Gone.app", "a.gone");
        Planner.Plan p = Planner.plan(in);
        assertEquals(Set.of("Gone.app"), p.delete); assertTrue(p.add.isEmpty());
    }
    @Test public void unreadableEntryIsNeverTouchedOrOverwritten() {
        in.fileNames.add("Game.app"); app("a.game", "Game", true);
        Planner.Plan p = Planner.plan(in);
        assertTrue(p.delete.isEmpty()); assertEquals(Map.of("Game (1).app", "a.game"), p.add);
    }
    @Test public void emulatorsAndOtherSystemsSkippedUnlessIncluded() {
        app("a.emu", "Emu", true); in.elsewhere.add("a.emu");
        assertTrue(Planner.plan(in).isEmpty());
        in.include.add("a.emu");
        assertEquals(1, Planner.plan(in).add.size());
    }
    @Test public void excludedStaysOut() {
        app("a.game", "Game", true); in.exclude.add("a.game");
        assertTrue(Planner.plan(in).isEmpty());
    }
    @Test public void entryDeletedByHandIsNotReadded() {
        app("a.game", "Game", true); app("a.other", "Other", true); entry("Other.app", "a.other");
        in.previouslyListed.addAll(List.of("a.game", "a.other"));
        Planner.Plan p = Planner.plan(in);
        assertTrue(p.add.isEmpty()); assertEquals(Set.of("a.game"), p.newlyExcluded);
    }
    @Test public void emptiedFolderIsRefilled() {
        app("a.game", "Game", true); in.previouslyListed.add("a.game");
        Planner.Plan p = Planner.plan(in);
        assertEquals(1, p.add.size()); assertTrue(p.newlyExcluded.isEmpty());
    }
    @Test public void reinstallReusesName() {
        app("a.game", "Need for Speed", true); in.names.put("a.game", "NFSMW.app");
        assertEquals(Map.of("NFSMW.app", "a.game"), Planner.plan(in).add);
    }
    @Test public void namesAreSafeAndUnique() {
        app("a.one", "TMNT: Revenge?", true); app("a.two", "tmnt revenge", true); app("a.three", "//", true);
        assertEquals(Map.of("TMNT Revenge.app", "a.one", "a.three.app", "a.three", "tmnt revenge (1).app", "a.two"), Planner.plan(in).add);
    }
    @Test public void iconOnlyForEntriesWithoutAnyPicture() {
        Map<String, String> e = Map.of("New.app", "a.new", "Vol. 2.app", "a.vol", "Old.app", "a.old");
        assertEquals(Map.of("New.app", "a.new"), Artwork.missing(e, List.of("old.jpg", "Vol. 2.png", "Other.png")));
    }
    @Test public void parsesContent() {
        assertEquals("org.x.y", Planner.packageOf(" org.x.y/org.x.y.Main\n"));
        assertNull(Planner.packageOf("")); assertNull(Planner.packageOf("hello world"));
    }
}

package dev.donutpulse.core;

import dev.donutpulse.DonutPulseClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * Zentrale Verwaltung geteilter Spielwerte (FPS-Limit, Render Distance, Partikel, pauseOnLostFocus)
 * sowie der Render-Filter (TNT, Items, XP, Mobs, Pistons, Entity-Distanzen).
 * <p>
 * Module "beanspruchen" einen Wert ({@link #claim}) und geben ihn wieder frei ({@link #release}).
 * Der Originalwert wird beim ersten Anspruch EINMAL gemerkt und erst zurueckgesetzt, wenn KEIN Modul
 * den Wert mehr beansprucht. Bei mehreren Anspruechen gilt die restriktivste Variante
 * (kleinster Wert bzw. "irgendein Modul will es"). Es wird nie ein Wert erzwungen, der "mehr" waere als
 * die Einstellung des Spielers (z. B. nie mehr FPS oder Render Distance als vorher).
 */
public final class SharedSettings {
    private SharedSettings() {
    }

    public enum Key {
        /** MIN-Regel: niedrigstes Limit gewinnt. */
        FPS_LIMIT,
        RENDER_DISTANCE,
        /** Prozent 0-100, MIN-Regel. */
        PARTICLE_PERCENT,
        ENTITY_DISTANCE_PCT,
        BLOCK_ENTITY_DISTANCE_PCT,
        /** Flags: aktiv, sobald mindestens ein Modul sie beansprucht. */
        NO_PAUSE,
        HIDE_TNT,
        HIDE_ITEMS,
        HIDE_XP,
        HIDE_MOBS,
        NO_PISTON_ANIM
    }

    private static final Map<Key, Map<String, Integer>> CLAIMS = new EnumMap<>(Key.class);
    private static final Object LOCK = new Object();

    // Originalwerte (null = nicht gemerkt / nicht veraendert)
    private static Integer origFpsOption;      // nur im Fallback ohne Mixin
    private static Integer origRenderDistance;
    private static Object origParticles;       // ParticleStatus (bewusst ohne Import: bleibt versionsrobust)
    private static Boolean origPause;
    private static int fpsWaitTicks;
    private static boolean optionsDirty;

    // Render-Filter (werden vom Render-Thread gelesen)
    public static volatile boolean hideTnt;
    public static volatile boolean hideItems;
    public static volatile boolean hideXp;
    public static volatile boolean hideMobs;
    public static volatile boolean noPistonAnim;
    public static volatile int entityDistancePct = 100;
    public static volatile int blockEntityDistancePct = 100;

    /** Gewuenschtes FPS-Maximum (0 = kein Eingriff). Wird vom FramerateLimitTrackerMixin gelesen. */
    public static volatile int fpsOverride;
    /** true, sobald der FPS-Mixin mindestens einmal gelaufen ist. */
    public static volatile boolean fpsHookSeen;

    // ------------------------------------------------------------------ Claims
    public static void claim(String owner, Key key, int value) {
        synchronized (LOCK) {
            CLAIMS.computeIfAbsent(key, k -> new HashMap<>()).put(owner, value);
            recomputeRenderFlags();
        }
    }

    public static void claimFlag(String owner, Key key, boolean on) {
        if (on) {
            claim(owner, key, 1);
        } else {
            release(owner, key);
        }
    }

    public static void release(String owner, Key key) {
        synchronized (LOCK) {
            Map<String, Integer> m = CLAIMS.get(key);
            if (m != null) {
                m.remove(owner);
            }
            recomputeRenderFlags();
        }
    }

    public static void releaseAll(String owner) {
        synchronized (LOCK) {
            for (Map<String, Integer> m : CLAIMS.values()) {
                m.remove(owner);
            }
            recomputeRenderFlags();
        }
    }

    private static Integer min(Key k) {
        Map<String, Integer> m = CLAIMS.get(k);
        if (m == null || m.isEmpty()) {
            return null;
        }
        int r = Integer.MAX_VALUE;
        for (int v : m.values()) {
            r = Math.min(r, v);
        }
        return r;
    }

    private static boolean flag(Key k) {
        Map<String, Integer> m = CLAIMS.get(k);
        return m != null && !m.isEmpty();
    }

    private static void recomputeRenderFlags() {
        hideTnt = flag(Key.HIDE_TNT);
        hideItems = flag(Key.HIDE_ITEMS);
        hideXp = flag(Key.HIDE_XP);
        hideMobs = flag(Key.HIDE_MOBS);
        noPistonAnim = flag(Key.NO_PISTON_ANIM);
        Integer e = min(Key.ENTITY_DISTANCE_PCT);
        entityDistancePct = e == null ? 100 : e;
        Integer b = min(Key.BLOCK_ENTITY_DISTANCE_PCT);
        blockEntityDistancePct = b == null ? 100 : b;
        Integer fps = min(Key.FPS_LIMIT);
        fpsOverride = fps == null ? 0 : Math.max(1, fps);
    }

    // ------------------------------------------------------------------ Anwenden
    /** Gleicht die Minecraft-Optionen mit den aktuellen Anspruechen ab. Jeden Tick aufrufen. */
    public static void tick(Minecraft mc) {
        if (mc.options == null) {
            return;
        }
        synchronized (LOCK) {
            applyFpsFallback(mc);
            applyRenderDistance(mc);
            applyParticles(mc);
            applyPause(mc);
            if (optionsDirty) {
                optionsDirty = false;
                // Nach dem Zuruecksetzen die Original-Optionen auch in options.txt sichern.
                try {
                    mc.options.save();
                } catch (Throwable t) {
                    DonutPulseClient.LOG.warn("[DonutPulse] options.txt konnte nicht gespeichert werden", t);
                }
            }
        }
    }

    /**
     * FPS-Limit: Normalerweise wirkt der {@code FramerateLimitTrackerMixin} ueber {@link #fpsOverride}, ohne eine
     * Option anzufassen. Hat der Mixin nach ca. 5 Sekunden nie gegriffen (andere MC-Version), wird ersatzweise die
     * Spieler-Option "Max. Framerate" gesetzt (nur in 10er-Schritten, mindestens 10) und spaeter wiederhergestellt.
     */
    private static void applyFpsFallback(Minecraft mc) {
        int want = fpsOverride;
        if (want > 0 && !fpsHookSeen && ++fpsWaitTicks > 100) {
            OptionInstance<Integer> opt = mc.options.framerateLimit();
            if (origFpsOption == null) {
                origFpsOption = opt.get();
            }
            int target = Math.min(origFpsOption, Math.max(10, Math.round(want / 10f) * 10));
            if (opt.get() != target) {
                opt.set(target);
            }
        } else if (want == 0) {
            fpsWaitTicks = 0;
            if (origFpsOption != null) {
                mc.options.framerateLimit().set(origFpsOption);
                origFpsOption = null;
                optionsDirty = true;
            }
        }
    }

    private static void applyRenderDistance(Minecraft mc) {
        Integer want = min(Key.RENDER_DISTANCE);
        OptionInstance<Integer> opt = mc.options.renderDistance();
        if (want != null) {
            if (origRenderDistance == null) {
                origRenderDistance = opt.get();
            }
            int target = Math.min(want, origRenderDistance); // nie mehr als vorher
            if (opt.get() != target) {
                opt.set(target);
            }
        } else if (origRenderDistance != null) {
            opt.set(origRenderDistance);
            origRenderDistance = null;
            optionsDirty = true;
        }
    }

    /**
     * Partikel: 100 % = unveraendert, ab 67 % "Alle", ab 34 % "Reduziert", darunter "Minimal". Es wird nie
     * mehr erzwungen, als der Spieler urspruenglich eingestellt hatte. Der Enum wird ueber seine Konstanten
     * angesprochen (ALL, DECREASED, MINIMAL in dieser Reihenfolge), damit kein Import noetig ist.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void applyParticles(Minecraft mc) {
        OptionInstance opt = mc.options.particles();
        Integer pct = min(Key.PARTICLE_PERCENT);
        if (pct != null && pct < 100) {
            Object current = opt.get();
            if (origParticles == null) {
                origParticles = current;
            }
            Object[] all = origParticles.getClass().getEnumConstants();
            if (all == null || all.length < 3) {
                return;
            }
            int wanted = pct >= 67 ? 0 : pct >= 34 ? 1 : 2;
            int orig = ((Enum<?>) origParticles).ordinal();
            Object target = all[Math.max(wanted, orig)]; // nie "mehr" Partikel als vorher
            if (current != target) {
                opt.set(target);
            }
        } else if (origParticles != null) {
            opt.set(origParticles);
            origParticles = null;
            optionsDirty = true;
        }
    }

    private static void applyPause(Minecraft mc) {
        if (flag(Key.NO_PAUSE)) {
            if (origPause == null) {
                origPause = mc.options.pauseOnLostFocus;
            }
            mc.options.pauseOnLostFocus = false;
        } else if (origPause != null) {
            mc.options.pauseOnLostFocus = origPause;
            origPause = null;
            optionsDirty = true;
        }
    }

    /** Alle Anspruecher entfernen und Originalwerte wiederherstellen (z. B. beim Beenden). */
    public static void restoreAll(Minecraft mc) {
        synchronized (LOCK) {
            CLAIMS.clear();
            recomputeRenderFlags();
        }
        try {
            tick(mc);
        } catch (Throwable t) {
            DonutPulseClient.LOG.error("[DonutPulse] restoreAll fehlgeschlagen", t);
        }
    }
}

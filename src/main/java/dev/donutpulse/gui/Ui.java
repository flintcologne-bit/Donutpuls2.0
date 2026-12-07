package dev.donutpulse.gui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Zeichen-Helfer fuer die GUI. Alles basiert nur auf {@code fill}, {@code drawString} und Scissor - dadurch
 * bleibt der Code unabhaengig von Pose-/Matrix-APIs. WICHTIG: Farben sind ARGB und brauchen immer Alpha 0xFF.
 */
final class Ui {
    private Ui() {
    }

    // Eigene, dezente Farbpalette: dunkel, violetter Akzent
    static final int DIM = 0xA0000000;
    static final int WINDOW = 0xFF0D0D17;
    static final int WINDOW_EDGE = 0xFF26263F;
    static final int PANEL = 0xFF13131F;
    static final int ROW = 0xFF181826;
    static final int ROW_HOVER = 0xFF1E1E30;
    static final int ROW_OPEN = 0xFF11111B;
    static final int FIELD = 0xFF0F0F19;
    static final int FIELD_EDGE = 0xFF2C2C48;
    static final int ACCENT = 0xFF8B6CFF;
    static final int ACCENT_DIM = 0xFF3A2D78;
    static final int ACCENT_BG = 0xFF221B45;
    static final int TEXT = 0xFFF1F1F8;
    static final int MUTED = 0xFF8C8CA6;
    static final int FAINT = 0xFF5E5E78;
    static final int OFF = 0xFF2F2F45;
    static final int DANGER = 0xFFE5536B;
    static final int DANGER_BG = 0xFF3A1822;
    static final int GOOD = 0xFF5BD68A;
    static final int WARN = 0xFFF0B050;

    static boolean in(double mx, double my, int x1, int y1, int x2, int y2) {
        return mx >= x1 && mx < x2 && my >= y1 && my < y2;
    }

    // ------------------------------------------------------------------ Formen
    /** Abgerundetes Rechteck nur aus fill()-Aufrufen. */
    static void rrect(GuiGraphics g, int x1, int y1, int x2, int y2, int r, int color) {
        if (x2 <= x1 || y2 <= y1) {
            return;
        }
        r = Math.min(r, Math.min((x2 - x1) / 2, (y2 - y1) / 2));
        if (r <= 0) {
            g.fill(x1, y1, x2, y2, color);
            return;
        }
        g.fill(x1, y1 + r, x2, y2 - r, color);
        for (int i = 0; i < r; i++) {
            double dy = r - i - 0.5;
            int inset = (int) Math.round(r - Math.sqrt(r * (double) r - dy * dy));
            g.fill(x1 + inset, y1 + i, x2 - inset, y1 + i + 1, color);
            g.fill(x1 + inset, y2 - i - 1, x2 - inset, y2 - i, color);
        }
    }

    /** Abgerundetes Rechteck mit 1px-Rand. */
    static void rrect(GuiGraphics g, int x1, int y1, int x2, int y2, int r, int fill, int edge) {
        rrect(g, x1, y1, x2, y2, r, edge);
        rrect(g, x1 + 1, y1 + 1, x2 - 1, y2 - 1, Math.max(0, r - 1), fill);
    }

    /** Ein/Aus-Schalter (34x16). */
    static void toggle(GuiGraphics g, int x, int y, boolean on) {
        rrect(g, x, y, x + 34, y + 16, 8, on ? ACCENT : OFF);
        int kx = on ? x + 34 - 14 : x + 2;
        rrect(g, kx, y + 2, kx + 12, y + 14, 6, on ? 0xFFFFFFFF : 0xFFB4B4C8);
    }

    /** Kleiner Pfeil: zugeklappt = ">" , aufgeklappt = "v". */
    static void chevron(GuiGraphics g, int cx, int cy, boolean open, int color) {
        for (int i = 0; i < 4; i++) {
            if (open) {
                g.fill(cx - 3 + i, cy - 1 + i, cx - 2 + i, cy + i, color);
                g.fill(cx + 3 - i, cy - 1 + i, cx + 4 - i, cy + i, color);
                g.fill(cx - 3 + i, cy + i, cx - 2 + i, cy + 1 + i, color);
                g.fill(cx + 3 - i, cy + i, cx + 4 - i, cy + 1 + i, color);
            } else {
                g.fill(cx - 1 + i, cy - 3 + i, cx + i, cy - 2 + i, color);
                g.fill(cx - 1 + i, cy + 3 - i, cx + i, cy + 4 - i, color);
                g.fill(cx + i, cy - 3 + i, cx + 1 + i, cy - 2 + i, color);
                g.fill(cx + i, cy + 3 - i, cx + 1 + i, cy + 4 - i, color);
            }
        }
    }

    // ------------------------------------------------------------------ Text
    static void text(GuiGraphics g, Font f, String s, int x, int y, int color) {
        g.drawString(f, s, x, y, color, false);
    }

    static Component styled(String s, ChatFormatting... fmt) {
        return Component.literal(s).withStyle(fmt);
    }

    static void bold(GuiGraphics g, Font f, String s, int x, int y, int color) {
        g.drawString(f, styled(s, ChatFormatting.BOLD), x, y, color, false);
    }

    static int boldWidth(Font f, String s) {
        return f.width(styled(s, ChatFormatting.BOLD));
    }

    static void italic(GuiGraphics g, Font f, String s, int x, int y, int color) {
        g.drawString(f, styled(s, ChatFormatting.ITALIC), x, y, color, false);
    }

    static void centered(GuiGraphics g, Font f, String s, int cx, int y, int color) {
        g.drawString(f, s, cx - f.width(s) / 2, y, color, false);
    }

    /** Kuerzt auf die Breite (mit "..." am Ende). */
    static String fit(Font f, String s, int maxW) {
        if (maxW <= 0) {
            return "";
        }
        if (f.width(s) <= maxW) {
            return s;
        }
        String dots = "...";
        int dw = f.width(dots);
        int n = s.length();
        while (n > 0 && f.width(s.substring(0, n)) + dw > maxW) {
            n--;
        }
        return s.substring(0, n) + dots;
    }

    /** Zeigt das ENDE eines Textes (fuer Eingabefelder mit Cursor am Ende). */
    static String fitTail(Font f, String s, int maxW) {
        if (f.width(s) <= maxW) {
            return s;
        }
        int start = 0;
        while (start < s.length() && f.width(s.substring(start)) > maxW) {
            start++;
        }
        return s.substring(start);
    }

    /** Einfacher Wortumbruch. */
    static List<String> wrap(Font f, String s, int maxW, int maxLines) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String w : s.split(" ")) {
            String test = cur.length() == 0 ? w : cur + " " + w;
            if (f.width(test) <= maxW || cur.length() == 0) {
                cur = new StringBuilder(test);
            } else {
                out.add(cur.toString());
                cur = new StringBuilder(w);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        if (out.size() > maxLines) {
            List<String> cut = new ArrayList<>(out.subList(0, maxLines));
            cut.set(maxLines - 1, fit(f, cut.get(maxLines - 1) + " ...", maxW));
            return cut;
        }
        return out;
    }

    static String mask(String s) {
        if (s.isEmpty()) {
            return "";
        }
        return "•".repeat(Math.min(s.length(), 24)) + "  (" + s.length() + " Zeichen)";
    }
}

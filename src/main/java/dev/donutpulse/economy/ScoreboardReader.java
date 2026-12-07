package dev.donutpulse.economy;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

import java.util.ArrayList;
import java.util.List;

/** Liest die Zeilen der Scoreboard-Sidebar als Klartext. NUR auf dem Client-Thread aufrufen. */
public final class ScoreboardReader {
    private ScoreboardReader() {
    }

    public static List<String> lines(Minecraft mc) {
        List<String> out = new ArrayList<>();
        if (mc.level == null) {
            return out;
        }
        Scoreboard sb = mc.level.getScoreboard();
        Objective obj = sb.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (obj == null) {
            return out;
        }
        out.add(clean(obj.getDisplayName().getString()));
        for (PlayerScoreEntry e : sb.listPlayerScores(obj)) {
            if (e.owner().startsWith("#")) {
                continue; // versteckter Eintrag
            }
            // Server setzen den sichtbaren Text oft ueber Team-Praefix/-Suffix.
            PlayerTeam team = sb.getPlayersTeam(e.owner());
            Component c = PlayerTeam.formatNameForTeam(team, e.ownerName());
            out.add(clean(c.getString()));
        }
        return out;
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("§.", "").trim();
    }
}

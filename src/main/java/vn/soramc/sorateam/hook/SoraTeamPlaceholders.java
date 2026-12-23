package vn.soramc.sorateam.hook;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import vn.soramc.sorateam.SoraTeamPlugin;
import vn.soramc.sorateam.api.SoraTeamAPI;
import vn.soramc.sorateam.manager.WarManager;
import vn.soramc.sorateam.model.LevelDefinition;
import vn.soramc.sorateam.model.MemberStats;
import vn.soramc.sorateam.model.ScoreAxis;
import vn.soramc.sorateam.model.TeamData;
import vn.soramc.sorateam.util.TextUtil;

import java.util.List;
import java.util.Locale;

/**
 * PlaceholderAPI Expansion (%sorateam_*%) cho TAB, UnlimitedNameTags, LPC-Pro, FancyHolograms.
 * Được hủy đăng ký sạch trong onDisable() để không rò rỉ instance khi reload.
 */
public class SoraTeamPlaceholders extends PlaceholderExpansion {
    private final SoraTeamPlugin plugin;

    public SoraTeamPlaceholders(SoraTeamPlugin plugin) {
        this.plugin = plugin;
    }

    @Override public @NotNull String getIdentifier() { return "sorateam"; }
    @Override public @NotNull String getAuthor() { return "SoraMC"; }
    @Override public @NotNull String getVersion() { return plugin.getPluginMeta().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        String key = params.toLowerCase(Locale.ROOT);

        // Top Leaderboard: %sorateam_top_<axis>_<pos>_<name|value>%
        if (key.startsWith("top_")) {
            String[] parts = key.split("_");
            if (parts.length == 4) {
                try {
                    ScoreAxis axis = ScoreAxis.valueOf(parts[1].toUpperCase(Locale.ROOT));
                    int pos = Integer.parseInt(parts[2]);
                    List<SoraTeamAPI.TopEntry> top = plugin.getScoringManager().getTop(axis, pos);
                    if (pos >= 1 && pos <= top.size()) {
                        SoraTeamAPI.TopEntry entry = top.get(pos - 1);
                        return "name".equals(parts[3]) ? entry.teamName() : String.valueOf(entry.value());
                    }
                    return "name".equals(parts[3]) ? "Trống" : "0";
                } catch (IllegalArgumentException ignored) {
                    return "";
                }
            }
        }

        if (player == null) return "";
        TeamData team = plugin.getTeamManager().getPlayerTeam(player.getUniqueId());

        if (key.equals("has_team")) return team != null ? "true" : "false";
        if (team == null) {
            if (key.startsWith("my_rank_")) return "-";
            return switch (key) {
                case "war_winrate" -> "0.0%";
                case "war_status" -> "IDLE";
                case "war_countdown" -> "00:00";
                case "bank", "bank_formatted", "level", "vault_pages",
                     "war_wins", "war_losses", "war_streak",
                     "war_score_self", "war_score_enemy" -> "0";
                default -> (key.startsWith("score_") || key.startsWith("members_")
                        || key.startsWith("player_") || key.startsWith("claims_")) ? "0" : "";
            };
        }

        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        MemberStats ms = team.getMembers().get(player.getUniqueId());

        if (key.startsWith("my_rank_")) {
            try {
                ScoreAxis axis = ScoreAxis.valueOf(key.substring("my_rank_".length()).toUpperCase(Locale.ROOT));
                int rank = plugin.getScoringManager().getTeamRank(team.getId(), axis);
                return rank > 0 ? String.valueOf(rank) : "-";
            } catch (IllegalArgumentException ignored) {
                return "-";
            }
        }

        return switch (key) {
            case "name" -> team.getName();
            case "formatname" -> team.getName();
            case "level" -> String.valueOf(team.getLevel());
            case "rank" -> ms != null ? ms.getRank().displayName() : "";
            case "members_online" -> String.valueOf(plugin.getTeamManager().countOnlineMembers(team));
            case "members_total" -> String.valueOf(team.getMembers().size());
            case "members_max" -> String.valueOf(def.maxMembers());
            case "bank" -> String.valueOf(Math.round(team.getBankBalance()));
            case "bank_formatted" -> TextUtil.formatMoney(team.getBankBalance());
            case "vault_pages" -> String.valueOf(team.getUnlockedVaultPages());
            case "claims_used" -> String.valueOf(team.getClaims().size());
            case "claims_max" -> String.valueOf(def.maxClaims());
            case "score_overall" -> String.valueOf(plugin.getScoringManager().computeOverall(team));
            case "score_building" -> String.valueOf(team.getBuildingScore());
            case "score_farming" -> String.valueOf(team.getFarmingScore());
            case "score_economy" -> String.valueOf(team.getEconomyScore());
            case "score_war" -> String.valueOf(team.getWarScore());
            case "war_wins" -> String.valueOf(team.getWarWins());
            case "war_losses" -> String.valueOf(team.getWarLosses());
            case "war_streak" -> String.valueOf(team.getWarStreak());
            case "war_winrate" -> String.format(java.util.Locale.US, "%.1f%%", team.getWarWinRate());
            case "war_status" -> plugin.getWarManager().getStatusLabel(team.getId());
            case "war_opponent" -> {
                WarManager.ActiveMatch m = plugin.getWarManager().getMatchForTeam(team.getId());
                if (m == null) yield "";
                TeamData opp = plugin.getTeamManager().getTeam(m.teamA.equals(team.getId()) ? m.teamB : m.teamA);
                yield opp != null ? opp.getName() : "";
            }
            case "war_countdown" -> {
                WarManager.ActiveMatch m = plugin.getWarManager().getMatchForTeam(team.getId());
                if (m == null) yield "00:00";
                int s = Math.max(0, m.secondsRemaining);
                yield String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60);
            }
            case "war_score_self" -> {
                WarManager.ActiveMatch m = plugin.getWarManager().getMatchForTeam(team.getId());
                yield m == null ? "0" : String.valueOf(m.teamA.equals(team.getId()) ? m.scoreA : m.scoreB);
            }
            case "war_score_enemy" -> {
                WarManager.ActiveMatch m = plugin.getWarManager().getMatchForTeam(team.getId());
                yield m == null ? "0" : String.valueOf(m.teamA.equals(team.getId()) ? m.scoreB : m.scoreA);
            }
            case "player_rating" -> ms != null ? String.valueOf(ms.calculateRating()) : "0";
            case "player_kills" -> ms != null ? String.valueOf(ms.getKills()) : "0";
            case "player_money" -> ms != null ? TextUtil.formatMoney(ms.getMoneyContributed()) : "0";
            case "player_coin" -> ms != null ? String.valueOf(ms.getCoinContributed()) : "0";
            case "player_online_hours" -> ms != null ? String.valueOf(ms.getOnlineSeconds() / 3600L) : "0";
            default -> "";
        };
    }
}

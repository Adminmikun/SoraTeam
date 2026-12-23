package vn.soramc.sorateam.manager;

import vn.soramc.sorateam.SoraTeamPlugin;
import vn.soramc.sorateam.model.LevelDefinition;
import vn.soramc.sorateam.model.TeamData;
import vn.soramc.sorateam.model.TeamQuest;
import vn.soramc.sorateam.util.TextUtil;

import java.time.LocalDate;
import java.time.temporal.WeekFields;
import java.util.*;

/**
 * Hệ thống Nhiệm Vụ Bang Hàng Ngày & Hàng Tuần (reset đúng 00:00 giờ Việt Nam UTC+7).
 */
public class QuestManager {
    private final SoraTeamPlugin plugin;

    public QuestManager(SoraTeamPlugin plugin) {
        this.plugin = plugin;
    }

    public String currentDailyKey() {
        return TextUtil.todayVN().toString();
    }

    public String currentWeeklyKey() {
        LocalDate d = TextUtil.todayVN();
        int week = d.get(WeekFields.ISO.weekOfWeekBasedYear());
        int year = d.get(WeekFields.ISO.weekBasedYear());
        return year + "-W" + week;
    }

    public List<TeamQuest> getActiveQuests(TeamData team) {
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        if (!def.unlockQuests()) return List.of();

        ensurePeriodQuests(team, def);
        return team.getQuests().values().stream()
                .sorted(Comparator.comparing(TeamQuest::isWeekly).thenComparing(TeamQuest::getId))
                .toList();
    }

    private void ensurePeriodQuests(TeamData team, LevelDefinition def) {
        synchronized (team) {
            String dKey = currentDailyKey();
            String wKey = currentWeeklyKey();

            // Chỉ xóa nhiệm vụ ngày đã HẾT HẠN (khác dKey) kèm period_key != dKey trong DB
            boolean hadExpiredDaily = team.getQuests().entrySet()
                    .removeIf(e -> !e.getValue().isWeekly() && !dKey.equals(e.getValue().getPeriodKey()));
            if (hadExpiredDaily) {
                plugin.getDatabaseManager().deleteExpiredQuestsAsync(team.getId(), false, dKey);
            }

            long activeDaily = team.getQuests().values().stream()
                    .filter(q -> !q.isWeekly() && dKey.equals(q.getPeriodKey())).count();
            if (activeDaily < def.dailyQuestSlots()) {
                generateMissingDailyQuests(team, def.dailyQuestSlots(), dKey);
            }

            if (team.getLevel() >= 3) {
                boolean hadExpiredWeekly = team.getQuests().entrySet()
                        .removeIf(e -> e.getValue().isWeekly() && !wKey.equals(e.getValue().getPeriodKey()));
                if (hadExpiredWeekly) {
                    plugin.getDatabaseManager().deleteExpiredQuestsAsync(team.getId(), true, wKey);
                }
                generateMissingWeeklyQuests(team, wKey);
            }
        }
    }

    private void generateMissingDailyQuests(TeamData team, int slots, String periodKey) {
        List<TeamQuest> pool = List.of(
                new TeamQuest("d_build", false, TeamQuest.QuestType.BUILD_BLOCKS, 300, 0, 50_000, 120, false, periodKey),
                new TeamQuest("d_harvest", false, TeamQuest.QuestType.HARVEST_CROPS, 250, 0, 50_000, 120, false, periodKey),
                new TeamQuest("d_breed", false, TeamQuest.QuestType.BREED_ANIMALS, 25, 0, 40_000, 100, false, periodKey),
                new TeamQuest("d_fish", false, TeamQuest.QuestType.CATCH_FISH, 30, 0, 45_000, 110, false, periodKey)
        );
        int count = Math.min(slots, pool.size());
        for (int i = 0; i < count; i++) {
            TeamQuest q = pool.get(i);
            if (!team.getQuests().containsKey(q.getId())) {
                team.getQuests().put(q.getId(), q);
                plugin.getDatabaseManager().saveQuestAsync(team.getId(), q);
            }
        }
    }

    private void generateMissingWeeklyQuests(TeamData team, String periodKey) {
        List<TeamQuest> weeklyPool = List.of(
                new TeamQuest("w_econ", true, TeamQuest.QuestType.CONTRIBUTE_MONEY, 1_000_000, 0, 250_000, 500, false, periodKey),
                new TeamQuest("w_war", true, TeamQuest.QuestType.PLAY_WAR, 2, 0, 200_000, 400, false, periodKey)
        );
        for (TeamQuest q : weeklyPool) {
            if (!team.getQuests().containsKey(q.getId())) {
                team.getQuests().put(q.getId(), q);
                plugin.getDatabaseManager().saveQuestAsync(team.getId(), q);
            }
        }
    }

    public void recordProgress(TeamData team, TeamQuest.QuestType type, long delta) {
        if (team == null || team.isDisbanding() || delta <= 0) return;
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        if (!def.unlockQuests()) return;

        ensurePeriodQuests(team, def);
        for (TeamQuest q : new ArrayList<>(team.getQuests().values())) {
            if (q.getType() != type || q.isCompleted()) continue;
            boolean justCompleted = q.addProgress(delta);
            plugin.getDatabaseManager().saveQuestAsync(team.getId(), q);
            if (justCompleted) {
                synchronized (team) {
                    team.setBankBalance(team.getBankBalance() + q.getRewardMoney());
                }
                switch (type) {
                    case BUILD_BLOCKS -> team.addBuildingScore(q.getRewardScore());
                    case HARVEST_CROPS, BREED_ANIMALS, CATCH_FISH -> team.addFarmingScore(q.getRewardScore());
                    case CONTRIBUTE_MONEY -> team.addEconomyScore(q.getRewardScore());
                    case PLAY_WAR -> team.addWarScore(q.getRewardScore());
                }
                plugin.getDatabaseManager().saveTeamAsync(team);
                plugin.getTeamManager().broadcastTeam(team,
                        "&a&lHOÀN THÀNH NHIỆM VỤ BANG! &f" + q.getType().displayName()
                                + " &8-> &e+" + TextUtil.formatMoneyExact(q.getRewardMoney()) + "$ Quỹ &7| &b+"
                                + q.getRewardScore() + " Điểm!");
            }
        }
    }
}

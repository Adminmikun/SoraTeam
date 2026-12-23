package vn.soramc.sorateam.api;

import vn.soramc.sorateam.model.ScoreAxis;
import vn.soramc.sorateam.model.TeamRank;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Public Java API đăng ký qua Bukkit ServicesManager.
 * Trả về các bản chụp bất biến (immutable DTO) để plugin ngoài (SoraPass, SoraLog, SoraBotHost)
 * đọc dữ liệu bang hội an toàn tuyệt đối mà không làm hỏng cache lõi.
 */
public interface SoraTeamAPI {

    record TeamSnapshot(
            UUID id,
            String name,
            int level,
            int memberCount,
            double bankBalance,
            long buildingScore,
            long farmingScore,
            long economyScore,
            long warScore,
            int warWins,
            int warLosses,
            int claimCount,
            int unlockedVaultPages
    ) {}

    record MemberSnapshot(
            UUID uuid,
            String name,
            TeamRank rank,
            long onlineSeconds,
            int kills,
            int mvps,
            double moneyContributed,
            long coinContributed,
            long rating
    ) {}

    record TopEntry(int position, UUID teamId, String teamName, long value) {}

    Optional<TeamSnapshot> getTeamByPlayer(UUID playerUuid);

    Optional<TeamSnapshot> getTeamById(UUID teamId);

    Optional<TeamSnapshot> getTeamByName(String name);

    Optional<MemberSnapshot> getMember(UUID playerUuid);

    List<TopEntry> getTopTeams(ScoreAxis axis, int limit);

    int getTeamRankPosition(UUID teamId, ScoreAxis axis);

    boolean isInActiveWar(UUID playerUuid);

    boolean areTeammates(UUID p1, UUID p2);

    boolean areAllies(UUID p1, UUID p2);
}

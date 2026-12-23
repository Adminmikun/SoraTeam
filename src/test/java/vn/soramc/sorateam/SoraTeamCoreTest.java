package vn.soramc.sorateam;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.soramc.sorateam.manager.ClaimManager;
import vn.soramc.sorateam.model.ChunkKey;
import vn.soramc.sorateam.model.MemberStats;
import vn.soramc.sorateam.model.TeamData;
import vn.soramc.sorateam.model.TeamQuest;
import vn.soramc.sorateam.model.TeamRank;
import vn.soramc.sorateam.model.WarHistoryRecord;
import vn.soramc.sorateam.security.SoraPermission;
import vn.soramc.sorateam.storage.DatabaseManager;
import vn.soramc.sorateam.util.TextUtil;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class SoraTeamCoreTest {

    @Test
    void permissionFourTierIsolationAndLowercase() {
        for (SoraPermission perm : SoraPermission.values()) {
            String node = perm.node();
            assertEquals(node.toLowerCase(), node, "Permission node must be 100% lowercase: " + node);
            int tiers = (perm.isPlayerTier() ? 1 : 0)
                    + (perm.isStaffTier() ? 1 : 0)
                    + (perm.isAdminTier() ? 1 : 0)
                    + (perm.isBypassTier() ? 1 : 0);
            assertEquals(1, tiers, "Permission must belong to exactly one tier: " + node);
            if (perm.isPlayerTier()) {
                assertFalse(node.contains("admin"), "Player tier must never contain admin: " + node);
                assertFalse(node.contains("staff"), "Player tier must never contain staff: " + node);
                assertFalse(node.contains("bypass"), "Player tier must never contain bypass: " + node);
            }
        }
    }

    @Test
    void stripAllColorsRemovesLegacyHexMiniMessageAndZeroWidth() {
        assertEquals("SoraTeam", TextUtil.stripAllColors("&b&lSora&#FF00AATeam"));
        assertEquals("Admin", TextUtil.stripAllColors("<gradient:#ff0000:#00ff00><bold>Admin</bold></gradient>"));
        assertEquals("Test123", TextUtil.stripAllColors("§x§1§2§3§4§5§6Test123"));
        assertEquals("CleanName", TextUtil.stripAllColors("Clean\u200B\uFEFF\u2060Name"));
        assertEquals("", TextUtil.stripAllColors(null));
    }

    @Test
    void chunkKeyAdjacencyAndBridgeUnclaimCheck() {
        ChunkKey a = new ChunkKey("world", 10, 20);
        ChunkKey b = new ChunkKey("world", 11, 20);
        ChunkKey c = new ChunkKey("world", 12, 20);
        assertTrue(a.isAdjacentTo(b));
        assertFalse(a.isAdjacentTo(c));
        assertFalse(a.isAdjacentTo(new ChunkKey("world", 11, 21)), "Diagonal is not adjacent");
        assertFalse(a.isAdjacentTo(new ChunkKey("world_nether", 11, 20)), "Different world is not adjacent");

        Set<ChunkKey> chain = Set.of(a, b, c);
        assertFalse(ClaimManager.remainsConnectedWithout(chain, b), "Removing bridge B must be rejected");
        assertTrue(ClaimManager.remainsConnectedWithout(chain, a), "Removing outer A keeps B-C connected");
        assertTrue(ClaimManager.remainsConnectedWithout(chain, c), "Removing outer C keeps A-B connected");
    }

    @Test
    void memberStatsRatingCalculation() {
        MemberStats ms = new MemberStats(UUID.randomUUID(), "Steve", TeamRank.DEFAULT, System.currentTimeMillis());
        ms.addOnlineSeconds(7200);       // 2h -> 30 pts
        ms.addKills(5);                  // 5 * 20 -> 100 pts
        ms.addMoneyContributed(500_000); // 5 * 10 -> 50 pts
        ms.addCoinContributed(10);       // 10 * 50 -> 500 pts
        ms.addMvp();                     // 1 * 50 -> 50 pts
        assertEquals(730L, ms.calculateRating());
    }

    @Test
    void bankBalanceHighWaterMarkAndInvalidNumberGuards() {
        TeamData team = new TeamData(UUID.randomUUID(), "BankGuard");
        team.setBankBalance(500_000);
        assertEquals(500_000, team.getBankHighWaterMark(), 0.01);

        // Withdraw and re-deposit must NOT increase HWM
        team.setBankBalance(100_000);
        team.setBankBalance(400_000);
        assertEquals(500_000, team.getBankHighWaterMark(), 0.01);

        // NaN, Infinity, negative values must be rejected without corrupting balance
        team.setBankBalance(Double.NaN);
        team.setBankBalance(Double.POSITIVE_INFINITY);
        team.setBankBalance(-500);
        assertEquals(400_000, team.getBankBalance(), 0.01);
        assertEquals(500_000, team.getBankHighWaterMark(), 0.01);
    }

    @Test
    void memberStatsConcurrentUpdatesNoLostWrites() throws Exception {
        MemberStats ms = new MemberStats(UUID.randomUUID(), "ConcurrentUser", TeamRank.DEFAULT, System.currentTimeMillis());
        int threads = 8;
        int iters = 500;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                for (int i = 0; i < iters; i++) {
                    ms.addKills(1);
                    ms.addOnlineSeconds(10);
                    ms.addBuildingPoints(2);
                }
                latch.countDown();
            });
        }
        assertTrue(latch.await(10, TimeUnit.SECONDS));
        pool.shutdownNow();
        assertEquals(threads * iters, ms.getKills());
        assertEquals(threads * iters * 10L, ms.getOnlineSeconds());
        assertEquals(threads * iters * 2L, ms.getBuildingPoints());
    }

    @Test
    void questProgressCompletesExactlyOnce() {
        TeamQuest q = new TeamQuest("daily_1", false, TeamQuest.QuestType.BUILD_BLOCKS,
                100, 0, 50_000, 100, false, "2026-12-22");
        assertFalse(q.addProgress(50));
        assertFalse(q.isCompleted());
        assertTrue(q.addProgress(60));
        assertTrue(q.isCompleted());
        assertEquals(100, q.getProgress());
        assertFalse(q.addProgress(10), "Already completed quest must not trigger completion twice");
    }

    @Test
    void sqliteDatabaseRoundTripAndVaultPagesAndAllyCascadeAndPeriodQuestDelete(@TempDir Path tempDir) throws Exception {
        File dbFile = tempDir.resolve("test_sorateam.db").toFile();
        DatabaseManager db = new DatabaseManager(dbFile, Logger.getLogger("SoraTeamTest"));
        db.init();
        try {
            UUID teamId = UUID.randomUUID();
            UUID allyId = UUID.randomUUID();
            UUID ownerId = UUID.randomUUID();
            TeamData team = new TeamData(teamId, "SoraVN");
            team.setLevel(6);
            team.setBankBalance(2_500_000);
            team.setSlogan("Đoàn kết là sức mạnh");
            team.setTrimPatternKey("spire");
            team.setTrimMaterialKey("amethyst");
            MemberStats owner = new MemberStats(ownerId, "ChuBang", TeamRank.OWNER, System.currentTimeMillis());
            owner.addKills(12);
            team.getMembers().put(ownerId, owner);

            TeamData ally = new TeamData(allyId, "AllyVN");

            db.saveTeamSync(team);
            db.saveTeamSync(ally);
            db.saveMemberSync(teamId, owner);
            db.saveVaultPageSync(teamId, 1, false, new byte[]{1, 2, 3});
            db.saveVaultPageSync(teamId, 8, true, new byte[]{4, 5, 6});
            db.saveAllyPairAsync(teamId, allyId, true);

            // Save yesterday's and today's daily quests, then delete expired for today
            db.saveQuestAsync(teamId, new TeamQuest("d_old", false, TeamQuest.QuestType.BUILD_BLOCKS,
                    300, 100, 50_000, 120, false, "2026-12-22"));
            db.saveQuestAsync(teamId, new TeamQuest("d_new", false, TeamQuest.QuestType.BUILD_BLOCKS,
                    300, 10, 50_000, 120, false, "2026-12-23"));
            db.deleteExpiredQuestsAsync(teamId, false, "2026-12-23");

            WarHistoryRecord rec = new WarHistoryRecord(
                    0L, teamId, "RivalVN", "3v3",
                    350, 210, true, 50, "ChuBang", System.currentTimeMillis());
            db.insertWarHistoryAsync(rec);
            Thread.sleep(300);

            List<Integer> pages = db.getExistingVaultPagesSync(teamId);
            assertTrue(pages.contains(1) && pages.contains(8), "Must discover vault pages beyond 6");

            Map<UUID, TeamData> loaded = db.loadAllTeams();
            assertEquals(2, loaded.size());
            TeamData loadedTeam = loaded.get(teamId);
            assertNotNull(loadedTeam);
            assertEquals("SoraVN", loadedTeam.getName());
            assertEquals(6, loadedTeam.getLevel());
            assertEquals(2_500_000, loadedTeam.getBankBalance(), 0.01);
            assertEquals("spire", loadedTeam.getTrimPatternKey());
            assertEquals("amethyst", loadedTeam.getTrimMaterialKey());
            assertEquals(1, loadedTeam.getMembers().size());
            assertEquals(12, loadedTeam.getMembers().get(ownerId).getKills());
            assertTrue(loadedTeam.getAllies().contains(allyId));
            assertFalse(loadedTeam.getQuests().containsKey("d_old"), "Expired quest must be deleted");
            assertTrue(loadedTeam.getQuests().containsKey("d_new"), "Current period quest must be preserved");

            List<WarHistoryRecord> history = db.getWarHistory(teamId, 10);
            assertEquals(1, history.size());
            assertEquals("ChuBang", history.get(0).mvpName());

            // Verify FK ON DELETE CASCADE removes reverse ally row when ally is deleted
            db.deleteTeamAsync(allyId);
            Thread.sleep(250);
            Map<UUID, TeamData> afterDelete = db.loadAllTeams();
            assertEquals(1, afterDelete.size());
            assertFalse(afterDelete.get(teamId).getAllies().contains(allyId), "Ally FK cascade must remove orphan ally_id");
        } finally {
            db.shutdown();
        }
    }
}

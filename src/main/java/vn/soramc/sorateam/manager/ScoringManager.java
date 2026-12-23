package vn.soramc.sorateam.manager;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Ageable;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import vn.soramc.sorateam.SoraTeamPlugin;
import vn.soramc.sorateam.api.SoraTeamAPI;
import vn.soramc.sorateam.model.MemberStats;
import vn.soramc.sorateam.model.ScoreAxis;
import vn.soramc.sorateam.model.TeamData;
import vn.soramc.sorateam.model.TeamQuest;
import vn.soramc.sorateam.util.TextUtil;

import java.io.File;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Hệ thống tính điểm Đua Top (Xây Dựng - Chăn Nuôi - Kinh Tế - Chiến - Tổng Hợp):
 * - Gom điểm trong RAM (ConcurrentHashMap), flush xuống SQLite mỗi 30s (0 lag TPS).
 * - Trần điểm ngày chính xác theo từng điểm còn lại (reset 00:00 UTC+7).
 * - Chống spam đặt-đập block, chống đẩy Piston xoay vòng, chống ép Bone Meal farm nông sản.
 * - Giữ phần dư mili-giây khi cộng onlineSeconds.
 */
public class ScoringManager implements Listener {
    private static final int MAX_COORD_ENTRIES = 50_000;
    private static final long BLOCK_COOLDOWN_MS = 300_000L;     // 5 phút
    private static final long FERTILIZE_COOLDOWN_MS = 300_000L; // 5 phút chống Bone Meal farm
    private static final long HARVEST_COOLDOWN_MS = 60_000L;    // 60 giây mỗi ô nông sản

    private final SoraTeamPlugin plugin;

    private double wBuild = 1.0, wFarm = 1.2, wEcon = 1.0, wWar = 1.5, levelBonus = 500.0;
    private long dailyCapBuild = 500, dailyCapFarm = 500;
    private long ptBuild = 1, ptHarvest = 2, ptBreed = 5, ptShear = 2, ptFish = 4;
    private long econPer100k = 10, econPerCoin = 50, econPerItem = 2;
    private final Set<Material> buildingBlacklist = ConcurrentHashMap.newKeySet();

    private final AtomicReference<LocalDate> currentCapDay = new AtomicReference<>(TextUtil.todayVN());
    private int leaderboardRefreshSeconds = 60;
    private int flushIntervalSeconds = 30;
    private final ConcurrentHashMap<UUID, AtomicLong> dailyBuildUsed = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, AtomicLong> dailyFarmUsed = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> recentBlockCoords = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> recentFertilizedCoords = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> recentHarvestCoords = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> onlineSessionStart = new ConcurrentHashMap<>();
    private final Set<UUID> dirtyTeams = ConcurrentHashMap.newKeySet();
    private final Set<UUID> dirtyMembers = ConcurrentHashMap.newKeySet();

    private final ConcurrentHashMap<ScoreAxis, List<SoraTeamAPI.TopEntry>> cachedTops = new ConcurrentHashMap<>();

    public ScoringManager(SoraTeamPlugin plugin) {
        this.plugin = plugin;
        for (ScoreAxis axis : ScoreAxis.values()) {
            cachedTops.put(axis, List.of());
        }
    }

    public void loadConfig(File file) {
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        leaderboardRefreshSeconds = Math.max(10, yml.getInt("leaderboard-refresh-seconds", 60));
        flushIntervalSeconds = Math.max(10, yml.getInt("flush-interval-seconds", 30));
        wBuild = yml.getDouble("weights.building", 1.0);
        wFarm = yml.getDouble("weights.farming", 1.2);
        wEcon = yml.getDouble("weights.economy", 1.0);
        wWar = yml.getDouble("weights.war", 1.5);
        levelBonus = yml.getDouble("weights.level-bonus", 500.0);

        dailyCapBuild = yml.getLong("daily-caps-per-member.building", 500L);
        dailyCapFarm = yml.getLong("daily-caps-per-member.farming", 500L);

        ptBuild = yml.getLong("points.building-per-valid-block", 1L);
        ptHarvest = yml.getLong("points.farming-harvest-mature-crop", 2L);
        ptBreed = yml.getLong("points.farming-breed-animal", 5L);
        ptShear = yml.getLong("points.farming-shear-sheep", 2L);
        ptFish = yml.getLong("points.farming-catch-fish", 4L);
        econPer100k = yml.getLong("points.economy-per-100k-money", 10L);
        econPerCoin = yml.getLong("points.economy-per-coin", 50L);
        econPerItem = yml.getLong("points.economy-per-item-unit", 2L);

        buildingBlacklist.clear();
        for (String s : yml.getStringList("building-blacklist")) {
            Material m = Material.matchMaterial(s);
            if (m != null) buildingBlacklist.add(m);
        }
    }

    public void startTasks() {
        long flushTicks = flushIntervalSeconds * 20L;
        long lbTicks = leaderboardRefreshSeconds * 20L;
        Bukkit.getScheduler().runTaskTimer(plugin, this::flushDirtyScores, flushTicks, flushTicks);
        Bukkit.getScheduler().runTaskTimer(plugin, this::refreshLeaderboardsAsync, 40L, lbTicks);
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::cleanupBlockCoords, 6000L, 6000L);
    }

    public long getEconPer100k() { return econPer100k; }
    public long getEconPerCoin() { return econPerCoin; }
    public long getEconPerItem() { return econPerItem; }

    public long computeOverall(TeamData t) {
        return t.getOverallScore(wBuild, wFarm, wEcon, wWar, levelBonus);
    }

    private void checkDayRollover() {
        LocalDate today = TextUtil.todayVN();
        LocalDate prev = currentCapDay.get();
        if (!today.equals(prev) && currentCapDay.compareAndSet(prev, today)) {
            dailyBuildUsed.clear();
            dailyFarmUsed.clear();
        }
    }

    /**
     * Trả về chính xác số điểm còn được phép cộng (0 nếu đã chạm trần), không bao giờ vượt dailyCap.
     */
    private long consumeDailyCap(ConcurrentHashMap<UUID, AtomicLong> map, UUID player, long delta, long cap) {
        if (delta <= 0 || cap <= 0) return 0L;
        checkDayRollover();
        AtomicLong counter = map.computeIfAbsent(player, k -> new AtomicLong(0));
        while (true) {
            long prev = counter.get();
            if (prev >= cap) return 0L;
            long next = Math.min(cap, prev + delta);
            if (counter.compareAndSet(prev, next)) {
                return next - prev;
            }
        }
    }

    private void boundMapSize(ConcurrentHashMap<String, Long> map, long ttlMs) {
        if (map.size() <= MAX_COORD_ENTRIES) return;
        long cutoff = System.currentTimeMillis() - ttlMs;
        map.entrySet().removeIf(e -> e.getValue() < cutoff);
        // Nếu vẫn quá tải (đang bị spam cực lớn), chỉ cắt bớt 10% entry cũ nhất chứ KHÔNG xóa trắng map
        if (map.size() > MAX_COORD_ENTRIES) {
            int toDrop = map.size() - (int) (MAX_COORD_ENTRIES * 0.9);
            Iterator<String> it = map.keySet().iterator();
            while (toDrop-- > 0 && it.hasNext()) {
                it.next();
                it.remove();
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Material mat = event.getBlockPlaced().getType();
        if (buildingBlacklist.contains(mat) || !mat.isSolid() || mat.hasGravity()) return;

        Player player = event.getPlayer();
        TeamData team = plugin.getTeamManager().getPlayerTeam(player.getUniqueId());
        if (team == null) return;

        String coordKey = coordKey(event.getBlockPlaced().getLocation());
        long now = System.currentTimeMillis();
        boundMapSize(recentBlockCoords, BLOCK_COOLDOWN_MS);
        Long last = recentBlockCoords.put(coordKey, now);
        if (last != null && now - last < BLOCK_COOLDOWN_MS) return;

        long granted = consumeDailyCap(dailyBuildUsed, player.getUniqueId(), ptBuild, dailyCapBuild);
        if (granted <= 0) return;

        team.addBuildingScore(granted);
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null) ms.addBuildingPoints(granted);
        dirtyTeams.add(team.getId());
        dirtyMembers.add(player.getUniqueId());
        plugin.getQuestManager().recordProgress(team, TeamQuest.QuestType.BUILD_BLOCKS, 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtendTrack(BlockPistonExtendEvent event) {
        long now = System.currentTimeMillis();
        boundMapSize(recentBlockCoords, BLOCK_COOLDOWN_MS);
        for (Block b : event.getBlocks()) {
            recentBlockCoords.put(coordKey(b.getLocation()), now);
            recentBlockCoords.put(coordKey(b.getRelative(event.getDirection()).getLocation()), now);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetractTrack(BlockPistonRetractEvent event) {
        long now = System.currentTimeMillis();
        boundMapSize(recentBlockCoords, BLOCK_COOLDOWN_MS);
        for (Block b : event.getBlocks()) {
            recentBlockCoords.put(coordKey(b.getLocation()), now);
            recentBlockCoords.put(coordKey(b.getRelative(event.getDirection()).getLocation()), now);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockFertilize(BlockFertilizeEvent event) {
        long now = System.currentTimeMillis();
        boundMapSize(recentFertilizedCoords, FERTILIZE_COOLDOWN_MS);
        recentFertilizedCoords.put(coordKey(event.getBlock().getLocation()), now);
        for (BlockState bs : event.getBlocks()) {
            recentFertilizedCoords.put(coordKey(bs.getLocation()), now);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        long now = System.currentTimeMillis();
        String ck = coordKey(event.getBlock().getLocation());
        boundMapSize(recentBlockCoords, BLOCK_COOLDOWN_MS);
        recentBlockCoords.put(ck, now);

        // Kiểm tra thu hoạch nông sản chín 100%
        if (!(event.getBlock().getBlockData() instanceof Ageable ageable)) return;
        if (ageable.getAge() < ageable.getMaximumAge()) return;

        // Chặn farm điểm bằng Bone Meal ép chín
        Long fert = recentFertilizedCoords.remove(ck);
        if (fert != null && now - fert < FERTILIZE_COOLDOWN_MS) return;

        // Cooldown 60s theo tọa độ cho thu hoạch nông sản
        boundMapSize(recentHarvestCoords, HARVEST_COOLDOWN_MS);
        Long lastHarv = recentHarvestCoords.put(ck, now);
        if (lastHarv != null && now - lastHarv < HARVEST_COOLDOWN_MS) return;

        Player player = event.getPlayer();
        TeamData team = plugin.getTeamManager().getPlayerTeam(player.getUniqueId());
        if (team == null) return;
        long granted = consumeDailyCap(dailyFarmUsed, player.getUniqueId(), ptHarvest, dailyCapFarm);
        if (granted <= 0) return;

        team.addFarmingScore(granted);
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null) ms.addFarmingPoints(granted);
        dirtyTeams.add(team.getId());
        dirtyMembers.add(player.getUniqueId());
        plugin.getQuestManager().recordProgress(team, TeamQuest.QuestType.HARVEST_CROPS, 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreed(EntityBreedEvent event) {
        if (!(event.getBreeder() instanceof Player player)) return;
        TeamData team = plugin.getTeamManager().getPlayerTeam(player.getUniqueId());
        if (team == null) return;
        long granted = consumeDailyCap(dailyFarmUsed, player.getUniqueId(), ptBreed, dailyCapFarm);
        if (granted <= 0) return;

        team.addFarmingScore(granted);
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null) ms.addFarmingPoints(granted);
        dirtyTeams.add(team.getId());
        dirtyMembers.add(player.getUniqueId());
        plugin.getQuestManager().recordProgress(team, TeamQuest.QuestType.BREED_ANIMALS, 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShear(PlayerShearEntityEvent event) {
        Player player = event.getPlayer();
        TeamData team = plugin.getTeamManager().getPlayerTeam(player.getUniqueId());
        if (team == null) return;
        long granted = consumeDailyCap(dailyFarmUsed, player.getUniqueId(), ptShear, dailyCapFarm);
        if (granted <= 0) return;

        team.addFarmingScore(granted);
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null) ms.addFarmingPoints(granted);
        dirtyTeams.add(team.getId());
        dirtyMembers.add(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(PlayerFishEvent event) {
        if (event.getState() != PlayerFishEvent.State.CAUGHT_FISH) return;
        Player player = event.getPlayer();
        TeamData team = plugin.getTeamManager().getPlayerTeam(player.getUniqueId());
        if (team == null) return;
        long granted = consumeDailyCap(dailyFarmUsed, player.getUniqueId(), ptFish, dailyCapFarm);
        if (granted <= 0) return;

        team.addFarmingScore(granted);
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null) ms.addFarmingPoints(granted);
        dirtyTeams.add(team.getId());
        dirtyMembers.add(player.getUniqueId());
        plugin.getQuestManager().recordProgress(team, TeamQuest.QuestType.CATCH_FISH, 1);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        onlineSessionStart.put(p.getUniqueId(), System.currentTimeMillis());
        TeamData team = plugin.getTeamManager().getPlayerTeam(p.getUniqueId());
        if (team != null) {
            MemberStats ms = team.getMembers().get(p.getUniqueId());
            if (ms != null) {
                ms.setLastKnownName(p.getName());
                ms.setLastSeen(System.currentTimeMillis());
                plugin.getDatabaseManager().saveMemberAsync(team.getId(), ms);
            }
            if (!team.getJoinRequests().isEmpty() && ms != null && ms.getRank().isAtLeast(vn.soramc.sorateam.model.TeamRank.ADMIN)) {
                plugin.getTeamManager().msg(p, "&eBang của bạn đang có &6" + team.getJoinRequests().size()
                        + " &eđơn xin gia nhập chờ duyệt! Mở &a/banghoi &e-> Tuyển Quân.");
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        recordOnlineSession(uuid);
        plugin.getTeamManager().handleQuitCleanup(uuid);
    }

    private void recordOnlineSession(UUID uuid) {
        Long start = onlineSessionStart.remove(uuid);
        if (start == null) return;
        long secs = Math.max(0L, (System.currentTimeMillis() - start) / 1000L);
        TeamData team = plugin.getTeamManager().getPlayerTeam(uuid);
        if (team != null) {
            MemberStats ms = team.getMembers().get(uuid);
            if (ms != null) {
                ms.addOnlineSeconds(secs);
                ms.setLastSeen(System.currentTimeMillis());
                plugin.getDatabaseManager().saveMemberAsync(team.getId(), ms);
            }
        }
    }

    public void flushDirtyScores() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Long start = onlineSessionStart.get(p.getUniqueId());
            if (start != null) {
                long diff = Math.max(0L, now - start);
                long secs = diff / 1000L;
                // Giữ lại phần dư dưới 1 giây để không mất độ chính xác
                onlineSessionStart.put(p.getUniqueId(), now - (diff % 1000L));
                TeamData team = plugin.getTeamManager().getPlayerTeam(p.getUniqueId());
                if (team != null) {
                    MemberStats ms = team.getMembers().get(p.getUniqueId());
                    if (ms != null && secs > 0) {
                        ms.addOnlineSeconds(secs);
                        dirtyMembers.add(p.getUniqueId());
                    }
                }
            } else {
                onlineSessionStart.put(p.getUniqueId(), now);
            }
        }

        for (UUID teamId : new ArrayList<>(dirtyTeams)) {
            if (dirtyTeams.remove(teamId)) {
                TeamData t = plugin.getTeamManager().getTeam(teamId);
                if (t != null) plugin.getDatabaseManager().saveTeamAsync(t);
            }
        }
        for (UUID memberId : new ArrayList<>(dirtyMembers)) {
            if (dirtyMembers.remove(memberId)) {
                TeamData t = plugin.getTeamManager().getPlayerTeam(memberId);
                if (t != null) {
                    MemberStats ms = t.getMembers().get(memberId);
                    if (ms != null) plugin.getDatabaseManager().saveMemberAsync(t.getId(), ms);
                }
            }
        }
    }

    private record ScoreSnap(UUID id, String name, long overall, long build, long farm, long econ, long war) {
        long value(ScoreAxis axis) {
            return switch (axis) {
                case OVERALL -> overall;
                case BUILDING -> build;
                case FARMING -> farm;
                case ECONOMY -> econ;
                case WAR -> war;
            };
        }
    }

    public void refreshLeaderboardsAsync() {
        List<ScoreSnap> snaps = new ArrayList<>();
        for (TeamData t : plugin.getTeamManager().getAllTeams()) {
            snaps.add(new ScoreSnap(t.getId(), t.getName(), computeOverall(t),
                    t.getBuildingScore(), t.getFarmingScore(), t.getEconomyScore(), t.getWarScore()));
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            for (ScoreAxis axis : ScoreAxis.values()) {
                List<ScoreSnap> sorted = new ArrayList<>(snaps);
                sorted.sort((a, b) -> Long.compare(b.value(axis), a.value(axis)));
                List<SoraTeamAPI.TopEntry> entries = new ArrayList<>(sorted.size());
                int pos = 1;
                for (ScoreSnap s : sorted) {
                    entries.add(new SoraTeamAPI.TopEntry(pos++, s.id(), s.name(), s.value(axis)));
                }
                cachedTops.put(axis, Collections.unmodifiableList(entries));
            }
        });
    }

    public long getAxisValue(TeamData t, ScoreAxis axis) {
        return switch (axis) {
            case OVERALL -> computeOverall(t);
            case BUILDING -> t.getBuildingScore();
            case FARMING -> t.getFarmingScore();
            case ECONOMY -> t.getEconomyScore();
            case WAR -> t.getWarScore();
        };
    }

    public List<SoraTeamAPI.TopEntry> getTop(ScoreAxis axis, int limit) {
        if (axis == null) return List.of();
        List<SoraTeamAPI.TopEntry> list = cachedTops.getOrDefault(axis, List.of());
        if (limit <= 0 || list.size() <= limit) return list;
        return List.copyOf(list.subList(0, limit));
    }

    public int getTeamRank(UUID teamId, ScoreAxis axis) {
        if (teamId == null || axis == null) return -1;
        List<SoraTeamAPI.TopEntry> list = cachedTops.getOrDefault(axis, List.of());
        for (SoraTeamAPI.TopEntry e : list) {
            if (e.teamId().equals(teamId)) return e.position();
        }
        return -1;
    }

    private void cleanupBlockCoords() {
        long now = System.currentTimeMillis();
        recentBlockCoords.entrySet().removeIf(e -> now - e.getValue() > BLOCK_COOLDOWN_MS);
        recentFertilizedCoords.entrySet().removeIf(e -> now - e.getValue() > FERTILIZE_COOLDOWN_MS);
        recentHarvestCoords.entrySet().removeIf(e -> now - e.getValue() > HARVEST_COOLDOWN_MS);
    }

    private static String coordKey(Location loc) {
        return loc.getWorld().getName() + ":" + loc.getBlockX() + ":" + loc.getBlockY() + ":" + loc.getBlockZ();
    }
}

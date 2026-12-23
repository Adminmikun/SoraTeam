package vn.soramc.sorateam.manager;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.scheduler.BukkitTask;
import vn.soramc.sorateam.SoraTeamPlugin;
import vn.soramc.sorateam.api.SoraTeamEvents;
import vn.soramc.sorateam.model.*;
import vn.soramc.sorateam.security.SoraPermission;
import vn.soramc.sorateam.util.TextUtil;

import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Hệ thống Team Chiến Ghép Trận (/teamchien):
 * - Hàng chờ cân bằng sĩ số đăng ký (khóa biên độ maxRosterDiff cả trong PREPARING chống 2v2 -> 10v2).
 * - 10 phút chuẩn bị + pre-load RTP bất đồng bộ (không bao giờ fallback về world spawn server).
 * - Hồi sinh trong chiến trường (PlayerRespawnEvent), chặn mọi lệnh/TP/Portal thoát biên,
 *   trần sát thương Assist 40 HP/mạng, combat-log grace period.
 */
public class WarManager implements Listener {

    public enum MatchPhase { PREPARING, ACTIVE }

    public static class QueueEntry {
        public final UUID teamId;
        public final Set<UUID> roster = ConcurrentHashMap.newKeySet();
        public final long queuedAt = System.currentTimeMillis();

        public QueueEntry(UUID teamId) { this.teamId = teamId; }
    }

    public static class ActiveMatch {
        public final UUID matchId = UUID.randomUUID();
        public final UUID teamA;
        public final UUID teamB;
        public final Set<UUID> rosterA = ConcurrentHashMap.newKeySet();
        public final Set<UUID> rosterB = ConcurrentHashMap.newKeySet();
        public final Map<UUID, Location> returnLocations = new ConcurrentHashMap<>();
        public final Map<UUID, Integer> playerPoints = new ConcurrentHashMap<>();
        public final Map<UUID, Integer> playerStreaks = new ConcurrentHashMap<>();
        public final Map<UUID, Map<UUID, Double>> damageTakenFrom = new ConcurrentHashMap<>();
        public final Map<String, Integer> pairKillCount = new ConcurrentHashMap<>();
        public final Set<UUID> combatLogPenalized = ConcurrentHashMap.newKeySet();
        public final Map<UUID, BukkitTask> combatLogGraceTasks = new ConcurrentHashMap<>();
        public volatile MatchPhase phase = MatchPhase.PREPARING;
        public volatile int secondsRemaining;
        public volatile Location arenaCenter;
        public volatile Location spawnA;
        public volatile Location spawnB;
        public volatile int scoreA;
        public volatile int scoreB;
        public volatile boolean preSearching;
        public volatile int arenaRetries;
        public BossBar bossBar;

        public ActiveMatch(UUID teamA, UUID teamB, Set<UUID> rA, Set<UUID> rB, int prepSeconds) {
            this.teamA = teamA;
            this.teamB = teamB;
            this.rosterA.addAll(rA);
            this.rosterB.addAll(rB);
            this.secondsRemaining = prepSeconds;
        }

        public boolean hasPlayer(UUID u) { return rosterA.contains(u) || rosterB.contains(u); }
        public UUID getTeamOf(UUID u) { return rosterA.contains(u) ? teamA : (rosterB.contains(u) ? teamB : null); }
        public Set<UUID> allPlayers() {
            Set<UUID> all = new HashSet<>(rosterA);
            all.addAll(rosterB);
            return all;
        }

        public void cancelGraceTasks() {
            for (BukkitTask t : combatLogGraceTasks.values()) {
                if (t != null) t.cancel();
            }
            combatLogGraceTasks.clear();
        }
    }

    private static final double MAX_ASSIST_DAMAGE_PER_DEATH = 40.0;
    private static final int MAX_ARENA_RETRIES = 3;

    private final SoraTeamPlugin plugin;
    private final ConcurrentHashMap<UUID, QueueEntry> queue = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ActiveMatch> matchByTeam = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ActiveMatch> matchByPlayer = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> rematchCooldowns = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Location> pendingOfflineReturns = new ConcurrentHashMap<>();
    private final Set<UUID> allowedWarTeleports = ConcurrentHashMap.newKeySet();
    private BukkitTask tickTask;

    // Config values
    private String warWorldName = "world";
    private int minRosterSize = 2;
    private int maxRosterDiff = 1;
    private int prepSeconds = 600;
    private int presearchBefore = 60;
    private int matchDuration = 900;
    private int arenaRadius = 150;
    private int spawnSeparation = 90;
    private int rtpMin = -9000, rtpMax = 9000, spawnSafeRadius = 500;
    private boolean keepInv = true, disableFly = true, disableElytra = true;
    private int rematchCooldownMin = 60, maxPairKills = 3, combatLogGraceSec = 20;
    private int baseKillPts = 25, bountyPerStreak = 10, dmgPer10Hp = 2, assistPts = 8, winBonus = 150, mvpBonus = 50;
    private final Set<String> blockedCommands = ConcurrentHashMap.newKeySet();

    public WarManager(SoraTeamPlugin plugin) {
        this.plugin = plugin;
    }

    public void loadConfig(File file) {
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        warWorldName = yml.getString("war.world", "world");
        minRosterSize = yml.getInt("war.min-roster-size", 2);
        maxRosterDiff = yml.getInt("war.max-roster-diff", 1);
        prepSeconds = yml.getInt("war.prep-seconds", 600);
        presearchBefore = yml.getInt("war.presearch-before-start-seconds", 60);
        matchDuration = yml.getInt("war.match-duration-seconds", 900);
        arenaRadius = yml.getInt("war.arena-radius-blocks", 150);
        spawnSeparation = yml.getInt("war.spawn-separation-blocks", 90);
        rtpMin = yml.getInt("war.rtp-min-coord", -9000);
        rtpMax = yml.getInt("war.rtp-max-coord", 9000);
        spawnSafeRadius = yml.getInt("war.rtp-spawn-safe-radius", 500);
        keepInv = yml.getBoolean("war.keep-inventory-in-war", true);
        disableFly = yml.getBoolean("war.disable-fly", true);
        disableElytra = yml.getBoolean("war.disable-elytra", true);
        rematchCooldownMin = yml.getInt("war.rematch-cooldown-minutes", 60);
        maxPairKills = yml.getInt("war.max-scored-kills-same-target", 3);
        combatLogGraceSec = Math.max(0, yml.getInt("war.combat-log-grace-seconds", 20));
        baseKillPts = yml.getInt("war.scoring.base-kill-points", 25);
        bountyPerStreak = yml.getInt("war.scoring.bounty-per-streak", 10);
        dmgPer10Hp = yml.getInt("war.scoring.damage-per-10-hp", 2);
        assistPts = yml.getInt("war.scoring.assist-points", 8);
        winBonus = yml.getInt("war.scoring.win-team-bonus", 150);
        mvpBonus = yml.getInt("war.scoring.mvp-bonus", 50);

        blockedCommands.clear();
        for (String c : yml.getStringList("war.blocked-commands")) {
            blockedCommands.add(c.toLowerCase(Locale.ROOT));
        }
    }

    public void startTask() {
        pendingOfflineReturns.putAll(plugin.getDatabaseManager().loadAllWarPendingReturnsSync());
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickMatches, 20L, 20L);
    }

    public void shutdown() {
        if (tickTask != null) tickTask.cancel();
        Set<ActiveMatch> unique = new HashSet<>(matchByTeam.values());
        for (ActiveMatch m : unique) {
            m.cancelGraceTasks();
            if (m.bossBar != null) m.bossBar.removeAll();
            restorePlayers(m);
        }
        queue.clear();
        matchByTeam.clear();
        matchByPlayer.clear();
        allowedWarTeleports.clear();
    }

    public boolean isTeamInWarOrQueue(UUID teamId) {
        return queue.containsKey(teamId) || matchByTeam.containsKey(teamId);
    }

    public boolean isPlayerInActiveWar(UUID playerUuid) {
        if (playerUuid == null) return false;
        ActiveMatch m = matchByPlayer.get(playerUuid);
        return m != null && m.phase == MatchPhase.ACTIVE;
    }

    public boolean isPlayerInMatch(UUID playerUuid) {
        return matchByPlayer.containsKey(playerUuid);
    }

    public void removePlayerFromQueue(UUID teamId, UUID playerUuid) {
        QueueEntry qe = queue.get(teamId);
        if (qe == null) return;
        qe.roster.remove(playerUuid);
        if (qe.roster.size() < minRosterSize) {
            queue.remove(teamId);
            TeamData t = plugin.getTeamManager().getTeam(teamId);
            if (t != null) {
                plugin.getTeamManager().broadcastTeam(t, "&eHàng chờ /teamchien đã tự hủy do không còn đủ sĩ số tối thiểu.");
            }
        }
    }

    /**
     * Cưỡng chế hủy hàng chờ hoặc trận đang diễn ra của 1 bang (khi Admin force-disband).
     */
    public void forceCancelTeam(UUID teamId) {
        queue.remove(teamId);
        ActiveMatch m = matchByTeam.get(teamId);
        if (m != null) {
            cancelMatchNoPenalty(m, "&cTrận /teamchien đã bị hủy do một bang bị Admin giải tán.");
        }
    }

    private void cancelMatchNoPenalty(ActiveMatch m, String reason) {
        m.cancelGraceTasks();
        matchByTeam.remove(m.teamA);
        matchByTeam.remove(m.teamB);
        for (UUID u : m.allPlayers()) matchByPlayer.remove(u);
        if (m.bossBar != null) m.bossBar.removeAll();
        restorePlayers(m);

        TeamData tA = plugin.getTeamManager().getTeam(m.teamA);
        TeamData tB = plugin.getTeamManager().getTeam(m.teamB);
        if (tA != null) plugin.getTeamManager().broadcastTeam(tA, reason);
        if (tB != null) plugin.getTeamManager().broadcastTeam(tB, reason);
    }

    public ActiveMatch getMatchForTeam(UUID teamId) { return matchByTeam.get(teamId); }
    public boolean isQueued(UUID teamId) { return queue.containsKey(teamId); }

    public String getStatusLabel(UUID teamId) {
        if (teamId == null) return "IDLE";
        ActiveMatch m = matchByTeam.get(teamId);
        if (m != null) return m.phase.name();
        return queue.containsKey(teamId) ? "QUEUE" : "IDLE";
    }

    public void joinQueue(Player actor, TeamData team) {
        if (!SoraPermission.PLAYER_WAR.has(actor)) {
            plugin.getTeamManager().msg(actor, "&cBạn không có quyền tham gia /teamchien.");
            return;
        }
        MemberStats ms = team.getMembers().get(actor.getUniqueId());
        if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
            plugin.getTeamManager().msg(actor, "&cChỉ Chủ Bang hoặc Phó Bang mới được tìm trận /teamchien!");
            return;
        }
        if (matchByTeam.containsKey(team.getId())) {
            plugin.getTeamManager().msg(actor, "&cBang đang trong một trận /teamchien rồi!");
            return;
        }
        if (queue.containsKey(team.getId())) {
            plugin.getTeamManager().msg(actor, "&eBang đã có trong hàng chờ ghép trận rồi. Gõ &c/teamchien huy &eđể rời hàng chờ.");
            return;
        }

        QueueEntry entry = new QueueEntry(team.getId());
        entry.roster.add(actor.getUniqueId());
        for (UUID u : team.getMembers().keySet()) {
            if (Bukkit.getPlayer(u) != null) entry.roster.add(u);
        }
        if (entry.roster.size() < minRosterSize) {
            plugin.getTeamManager().msg(actor, "&cCần tối thiểu &e" + minRosterSize + " thành viên đang online &cđể tìm trận /teamchien!");
            return;
        }

        queue.put(team.getId(), entry);
        plugin.getTeamManager().broadcastTeam(team,
                "&c&l[TEAM CHIẾN] &fĐã vào hàng chờ ghép trận! (&e" + entry.roster.size() + " tuyển thủ&f)");
        tryMatchmaking();
    }

    public void leaveQueue(Player actor, TeamData team) {
        MemberStats ms = team.getMembers().get(actor.getUniqueId());
        if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
            plugin.getTeamManager().msg(actor, "&cChỉ Chủ/Phó bang mới được hủy hàng chờ.");
            return;
        }
        if (queue.remove(team.getId()) != null) {
            plugin.getTeamManager().broadcastTeam(team, "&eĐã rời khỏi hàng chờ ghép trận /teamchien.");
        } else {
            plugin.getTeamManager().msg(actor, "&cBang hiện không có trong hàng chờ.");
        }
    }

    public void optInOrOutRoster(Player player, TeamData team) {
        ActiveMatch m = matchByTeam.get(team.getId());
        if (m != null && m.phase == MatchPhase.PREPARING) {
            synchronized (m) {
                if (m.phase != MatchPhase.PREPARING) return;
                boolean isTeamA = m.teamA.equals(team.getId());
                Set<UUID> roster = isTeamA ? m.rosterA : m.rosterB;
                Set<UUID> otherRoster = isTeamA ? m.rosterB : m.rosterA;

                if (roster.contains(player.getUniqueId())) {
                    if (roster.size() <= minRosterSize) {
                        plugin.getTeamManager().msg(player, "&cĐội hình đã ở mức tối thiểu, không thể rút lui!");
                        return;
                    }
                    roster.remove(player.getUniqueId());
                    matchByPlayer.remove(player.getUniqueId());
                    if (m.bossBar != null) m.bossBar.removePlayer(player);
                    plugin.getTeamManager().msg(player, "&eBạn đã rút khỏi đội hình ra trận lần này.");
                } else {
                    // Chống Roster Bait-and-Switch (2v2 -> 10v2 trong 10 phút chuẩn bị)
                    if (roster.size() - otherRoster.size() >= maxRosterDiff) {
                        plugin.getTeamManager().msg(player, "&cĐội hình bang đã đạt giới hạn cân bằng so với đối thủ (tối đa hơn &e"
                                + maxRosterDiff + " người&c)!");
                        return;
                    }
                    roster.add(player.getUniqueId());
                    matchByPlayer.put(player.getUniqueId(), m);
                    if (m.bossBar != null) m.bossBar.addPlayer(player);
                    plugin.getTeamManager().msg(player, "&aBạn đã đăng ký vào đội hình ra trận /teamchien!");
                }
            }
            return;
        }
        plugin.getTeamManager().msg(player, "&eBang hiện không ở giai đoạn 10 phút chuẩn bị trận.");
    }

    private void tryMatchmaking() {
        List<QueueEntry> entries = new ArrayList<>(queue.values());
        for (int i = 0; i < entries.size(); i++) {
            QueueEntry a = entries.get(i);
            if (!queue.containsKey(a.teamId)) continue;
            for (int j = i + 1; j < entries.size(); j++) {
                QueueEntry b = entries.get(j);
                if (!queue.containsKey(b.teamId)) continue;
                if (Math.abs(a.roster.size() - b.roster.size()) > maxRosterDiff) continue;
                if (isOnRematchCooldown(a.teamId, b.teamId)) continue;
                TeamData tA = plugin.getTeamManager().getTeam(a.teamId);
                TeamData tB = plugin.getTeamManager().getTeam(b.teamId);
                if (tA != null && tB != null && tA.getAllies().contains(tB.getId())) continue;

                queue.remove(a.teamId);
                queue.remove(b.teamId);
                startPreparation(a, b);
                return;
            }
        }
    }

    private void startPreparation(QueueEntry a, QueueEntry b) {
        ActiveMatch match = new ActiveMatch(a.teamId, b.teamId, a.roster, b.roster, prepSeconds);
        TeamData tA = plugin.getTeamManager().getTeam(a.teamId);
        TeamData tB = plugin.getTeamManager().getTeam(b.teamId);
        String nameA = tA != null ? tA.getName() : "TeamA";
        String nameB = tB != null ? tB.getName() : "TeamB";

        match.bossBar = Bukkit.createBossBar("Chuẩn bị Team Chiến: " + nameA + " vs " + nameB, BarColor.YELLOW, BarStyle.SOLID);
        matchByTeam.put(a.teamId, match);
        matchByTeam.put(b.teamId, match);
        for (UUID u : match.allPlayers()) {
            matchByPlayer.put(u, match);
            Player p = Bukkit.getPlayer(u);
            if (p != null) match.bossBar.addPlayer(p);
        }

        if (tA != null) {
            plugin.getTeamManager().broadcastTeam(tA, "&c&lGHÉP TRẬN THÀNH CÔNG! &fĐối thủ: &e" + nameB
                    + " &7(" + b.roster.size() + " người). &aCó 10 phút chuẩn bị giáp/thuốc trước khi tự RTP!");
        }
        if (tB != null) {
            plugin.getTeamManager().broadcastTeam(tB, "&c&lGHÉP TRẬN THÀNH CÔNG! &fĐối thủ: &e" + nameA
                    + " &7(" + a.roster.size() + " người). &aCó 10 phút chuẩn bị giáp/thuốc trước khi tự RTP!");
        }
    }

    private void tickMatches() {
        long nowMs = System.currentTimeMillis();
        rematchCooldowns.entrySet().removeIf(e -> nowMs >= e.getValue());
        Set<ActiveMatch> unique = new HashSet<>(matchByTeam.values());
        for (ActiveMatch m : unique) {
            m.secondsRemaining--;
            TeamData tA = plugin.getTeamManager().getTeam(m.teamA);
            TeamData tB = plugin.getTeamManager().getTeam(m.teamB);
            String nA = tA != null ? tA.getName() : "A";
            String nB = tB != null ? tB.getName() : "B";

            if (m.phase == MatchPhase.PREPARING) {
                int min = Math.max(0, m.secondsRemaining) / 60;
                int sec = Math.max(0, m.secondsRemaining) % 60;
                m.bossBar.setTitle(String.format(Locale.US, "Chuẩn bị Team Chiến (%s vs %s) - %02d:%02d", nA, nB, min, sec));
                m.bossBar.setProgress(Math.max(0.0, Math.min(1.0, m.secondsRemaining / (double) Math.max(1, prepSeconds))));

                if (m.secondsRemaining <= presearchBefore && !m.preSearching && m.arenaCenter == null) {
                    m.preSearching = true;
                    findSafeArenaLocation(m);
                }
                if (m.secondsRemaining <= 0) {
                    beginActiveBattle(m);
                }
            } else if (m.phase == MatchPhase.ACTIVE) {
                int min = Math.max(0, m.secondsRemaining) / 60;
                int sec = Math.max(0, m.secondsRemaining) % 60;
                m.bossBar.setColor(BarColor.RED);
                m.bossBar.setTitle(String.format(Locale.US, "TEAM CHIẾN: %s [%d] vs [%d] %s - %02d:%02d",
                        nA, m.scoreA, m.scoreB, nB, min, sec));
                m.bossBar.setProgress(Math.max(0.0, Math.min(1.0, m.secondsRemaining / (double) Math.max(1, matchDuration))));

                if (m.secondsRemaining <= 0) {
                    finishMatch(m);
                }
            }
        }
    }

    private void findSafeArenaLocation(ActiveMatch m) {
        World world = Bukkit.getWorld(warWorldName);
        if (world == null) {
            m.preSearching = false;
            return;
        }
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        for (int attempt = 0; attempt < 25; attempt++) {
            int cx = rng.nextInt(rtpMin, rtpMax);
            int cz = rng.nextInt(rtpMin, rtpMax);
            if (Math.hypot(cx, cz) < spawnSafeRadius) continue;

            int halfSep = spawnSeparation / 2;
            int ax = cx - halfSep;
            int bx = cx + halfSep;
            ChunkKey ckCenter = new ChunkKey(world.getName(), cx >> 4, cz >> 4);
            ChunkKey ckA = new ChunkKey(world.getName(), ax >> 4, cz >> 4);
            ChunkKey ckB = new ChunkKey(world.getName(), bx >> 4, cz >> 4);
            if (plugin.getClaimManager().isClaimed(ckCenter)
                    || plugin.getClaimManager().isClaimed(ckA)
                    || plugin.getClaimManager().isClaimed(ckB)) continue;

            Location center = new Location(world, cx + 0.5, 100, cz + 0.5);
            Location locA = new Location(world, ax + 0.5, 100, cz + 0.5);
            Location locB = new Location(world, bx + 0.5, 100, cz + 0.5);
            if (plugin.getExternalHooks().hasGriefPreventionClaimAt(center)
                    || plugin.getExternalHooks().hasGriefPreventionClaimAt(locA)
                    || plugin.getExternalHooks().hasGriefPreventionClaimAt(locB)) continue;

            world.getChunkAtAsync(locA).thenAccept(cA -> world.getChunkAtAsync(locB).thenAccept(cB -> {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    int yA = world.getHighestBlockYAt(locA) + 1;
                    int yB = world.getHighestBlockYAt(locB) + 1;
                    Material belowA = world.getBlockAt(locA.getBlockX(), yA - 1, locA.getBlockZ()).getType();
                    Material belowB = world.getBlockAt(locB.getBlockX(), yB - 1, locB.getBlockZ()).getType();
                    boolean headClearA = world.getBlockAt(locA.getBlockX(), yA, locA.getBlockZ()).isPassable()
                            && world.getBlockAt(locA.getBlockX(), yA + 1, locA.getBlockZ()).isPassable();
                    boolean headClearB = world.getBlockAt(locB.getBlockX(), yB, locB.getBlockZ()).isPassable()
                            && world.getBlockAt(locB.getBlockX(), yB + 1, locB.getBlockZ()).isPassable();
                    if (isUnsafeFloor(belowA) || isUnsafeFloor(belowB) || !headClearA || !headClearB) {
                        m.preSearching = false;
                        return;
                    }
                    locA.setY(yA);
                    locB.setY(yB);
                    m.arenaCenter = new Location(world, cx + 0.5, (yA + yB) / 2.0, cz + 0.5);
                    m.spawnA = locA;
                    m.spawnB = locB;
                });
            }));
            return;
        }
        m.preSearching = false;
    }

    private boolean isUnsafeFloor(Material m) {
        return m == null || !m.isSolid()
                || m == Material.WATER || m == Material.LAVA
                || m == Material.MAGMA_BLOCK || m == Material.CACTUS
                || m == Material.FIRE || m == Material.SOUL_FIRE
                || m == Material.CAMPFIRE || m == Material.SOUL_CAMPFIRE
                || m == Material.POWDER_SNOW || m == Material.SWEET_BERRY_BUSH;
    }

    private void beginActiveBattle(ActiveMatch m) {
        // Tuyệt đối KHÔNG fallback về world.getSpawnLocation() tránh PvP ngay spawn server
        if (m.arenaCenter == null || m.spawnA == null || m.spawnB == null) {
            m.arenaRetries++;
            if (m.arenaRetries <= MAX_ARENA_RETRIES) {
                m.secondsRemaining = 15;
                m.preSearching = true;
                findSafeArenaLocation(m);
                TeamData tA = plugin.getTeamManager().getTeam(m.teamA);
                TeamData tB = plugin.getTeamManager().getTeam(m.teamB);
                String waitMsg = "&eĐang tìm tọa độ chiến trường an toàn (thử lại " + m.arenaRetries + "/" + MAX_ARENA_RETRIES + "), gia hạn 15 giây...";
                if (tA != null) plugin.getTeamManager().broadcastTeam(tA, waitMsg);
                if (tB != null) plugin.getTeamManager().broadcastTeam(tB, waitMsg);
                return;
            }
            cancelMatchNoPenalty(m, "&cKhông tìm được tọa độ chiến trường an toàn ngoài vùng claim, trận /teamchien đã tự động hủy.");
            return;
        }
        m.phase = MatchPhase.ACTIVE;
        m.secondsRemaining = matchDuration;

        for (UUID u : m.rosterA) teleportToBattle(m, u, m.spawnA);
        for (UUID u : m.rosterB) teleportToBattle(m, u, m.spawnB);
    }

    private void safeWarTeleport(Player p, Location dest) {
        UUID u = p.getUniqueId();
        allowedWarTeleports.add(u);
        p.teleportAsync(dest).whenComplete((ok, ex) ->
                Bukkit.getScheduler().runTask(plugin, () -> allowedWarTeleports.remove(u)));
    }

    private void teleportToBattle(ActiveMatch m, UUID uuid, Location dest) {
        Player p = Bukkit.getPlayer(uuid);
        if (p == null) return;
        Location ret = p.getLocation().clone();
        m.returnLocations.put(uuid, ret);
        plugin.getDatabaseManager().saveWarPendingReturnAsync(uuid, ret);
        if (disableFly) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
        plugin.getExternalHooks().forceEnablePvPInWar(p);
        safeWarTeleport(p, dest);
        plugin.getTeamManager().msg(p, "&c&lTRẬN TEAM CHIẾN BẮT ĐẦU! &fPvP đã bật, ranh giới chiến trường &e" + arenaRadius + " block&f!");
    }

    private void finishMatch(ActiveMatch m) {
        m.cancelGraceTasks();
        matchByTeam.remove(m.teamA);
        matchByTeam.remove(m.teamB);
        for (UUID u : m.allPlayers()) matchByPlayer.remove(u);
        if (m.bossBar != null) m.bossBar.removeAll();
        restorePlayers(m);

        TeamData tA = plugin.getTeamManager().getTeam(m.teamA);
        TeamData tB = plugin.getTeamManager().getTeam(m.teamB);
        if (tA == null || tB == null) return;

        boolean aWon = m.scoreA >= m.scoreB;
        TeamData winner = aWon ? tA : tB;
        TeamData loser = aWon ? tB : tA;

        UUID mvpUuid = null;
        int bestPts = -1;
        for (Map.Entry<UUID, Integer> e : m.playerPoints.entrySet()) {
            if (e.getValue() > bestPts) {
                bestPts = e.getValue();
                mvpUuid = e.getKey();
            }
        }
        String mvpName = mvpUuid != null ? Optional.ofNullable(Bukkit.getOfflinePlayer(mvpUuid).getName()).orElse("N/A") : "N/A";
        if (mvpUuid != null) {
            TeamData mvpTeam = plugin.getTeamManager().getPlayerTeam(mvpUuid);
            if (mvpTeam != null) {
                MemberStats ms = mvpTeam.getMembers().get(mvpUuid);
                if (ms != null) {
                    ms.addMvp();
                    plugin.getDatabaseManager().saveMemberAsync(mvpTeam.getId(), ms);
                }
                mvpTeam.addWarScore(mvpBonus);
            }
        }

        winner.addWarScore(winBonus + (aWon ? m.scoreA : m.scoreB));
        winner.setWarWins(winner.getWarWins() + 1);
        winner.setWarStreak(winner.getWarStreak() + 1);

        loser.addWarScore(Math.max(10, (aWon ? m.scoreB : m.scoreA) / 2));
        loser.setWarLosses(loser.getWarLosses() + 1);
        loser.setWarStreak(0);

        plugin.getDatabaseManager().saveTeamAsync(winner);
        plugin.getDatabaseManager().saveTeamAsync(loser);

        String mode = m.rosterA.size() + "v" + m.rosterB.size();
        long now = System.currentTimeMillis();
        plugin.getDatabaseManager().insertWarHistoryAsync(
                new WarHistoryRecord(0, tA.getId(), tB.getName(), mode, m.scoreA, m.scoreB, aWon,
                        aWon ? winBonus + m.scoreA : m.scoreA / 2, mvpName, now));
        plugin.getDatabaseManager().insertWarHistoryAsync(
                new WarHistoryRecord(0, tB.getId(), tA.getName(), mode, m.scoreB, m.scoreA, !aWon,
                        !aWon ? winBonus + m.scoreB : m.scoreB / 2, mvpName, now));

        plugin.getQuestManager().recordProgress(tA, TeamQuest.QuestType.PLAY_WAR, 1);
        plugin.getQuestManager().recordProgress(tB, TeamQuest.QuestType.PLAY_WAR, 1);
        recordRematchCooldown(m.teamA, m.teamB);

        Bukkit.getPluginManager().callEvent(new SoraTeamEvents.SoraTeamWarEndEvent(winner.getId(), loser.getId(), mvpName));
        String resultMsg = "&c&l[KẾT QUẢ TEAM CHIẾN] &a" + winner.getName() + " &fthắng &e" + loser.getName()
                + " &7(" + m.scoreA + " - " + m.scoreB + ") &8| &6MVP: &e" + mvpName;
        Bukkit.broadcast(TextUtil.color(resultMsg));

        if (plugin.getConfig().getBoolean("discord.announce-war-result", true)) {
            plugin.getDiscordWebhookHook().sendEmbedAsync(
                    "Kết Quả Team Chiến (" + mode + ")",
                    "**" + winner.getName() + "** chiến thắng **" + loser.getName() + "** ("
                            + m.scoreA + " - " + m.scoreB + ") | **MVP:** " + mvpName,
                    0xFF5555
            );
        }
    }

    private void restorePlayers(ActiveMatch m) {
        for (Map.Entry<UUID, Location> e : m.returnLocations.entrySet()) {
            UUID u = e.getKey();
            Location loc = e.getValue();
            if (loc == null) continue;
            Player p = Bukkit.getPlayer(u);
            if (p != null) {
                safeWarTeleport(p, loc);
                pendingOfflineReturns.remove(u);
                plugin.getDatabaseManager().deleteWarPendingReturnAsync(u);
            } else {
                pendingOfflineReturns.put(u, loc);
            }
        }
    }

    // ==================== COMBAT, FRIENDLY-FIRE & ANTI-CHEESE LISTENERS ====================

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = null;
        if (event.getDamager() instanceof Player p) {
            attacker = p;
        } else if (event.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            attacker = p;
        } else if (event.getDamager() instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) {
            attacker = p;
        } else if (event.getDamager() instanceof AreaEffectCloud cloud && cloud.getSource() instanceof Player p) {
            attacker = p;
        } else if (event.getDamager() instanceof Tameable tame && tame.getOwner() instanceof Player p) {
            attacker = p;
        }
        if (attacker == null || attacker.getUniqueId().equals(victim.getUniqueId())) return;

        TeamData attTeam = plugin.getTeamManager().getPlayerTeam(attacker.getUniqueId());
        TeamData vicTeam = plugin.getTeamManager().getPlayerTeam(victim.getUniqueId());

        // 1. Chặn Friendly-Fire trước khi tính bất kỳ điểm War nào
        if (attTeam != null && vicTeam != null) {
            if (attTeam.getId().equals(vicTeam.getId())) {
                if (!attTeam.isPvpEnabled()) {
                    event.setCancelled(true);
                }
                return;
            }
            if (attTeam.getAllies().contains(vicTeam.getId())) {
                event.setCancelled(true);
                return;
            }
        }

        // 2. Tính điểm sát thương trong trận /teamchien (xác nhận khác phe ngay tại ActiveMatch)
        ActiveMatch m = matchByPlayer.get(attacker.getUniqueId());
        if (m != null && m.phase == MatchPhase.ACTIVE && m.hasPlayer(victim.getUniqueId())) {
            UUID attSide = m.getTeamOf(attacker.getUniqueId());
            UUID vicSide = m.getTeamOf(victim.getUniqueId());
            if (attSide == null || vicSide == null || attSide.equals(vicSide)) return;
            m.damageTakenFrom
                    .computeIfAbsent(victim.getUniqueId(), k -> new ConcurrentHashMap<>())
                    .merge(attacker.getUniqueId(), event.getFinalDamage(), Double::sum);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        ActiveMatch m = matchByPlayer.get(victim.getUniqueId());
        if (m == null || m.phase != MatchPhase.ACTIVE) return;

        if (keepInv) {
            event.setKeepInventory(true);
            event.getDrops().clear();
            event.setKeepLevel(true);
            event.setDroppedExp(0);
        }

        // Luôn dọn damageTakenFrom trước check maxPairKills để không bị cộng dồn sang mạng sau
        Map<UUID, Double> contributors = m.damageTakenFrom.remove(victim.getUniqueId());

        Player killer = victim.getKiller();
        if (killer == null || !m.hasPlayer(killer.getUniqueId())) return;
        UUID killerTeamId = m.getTeamOf(killer.getUniqueId());
        UUID victimTeamId = m.getTeamOf(victim.getUniqueId());
        if (killerTeamId == null || killerTeamId.equals(victimTeamId)) return;

        // Chống farm kill cùng 1 người
        String pairKey = killer.getUniqueId() + ":" + victim.getUniqueId();
        int count = m.pairKillCount.merge(pairKey, 1, Integer::sum);
        if (count > maxPairKills) return;

        int victimStreak = m.playerStreaks.getOrDefault(victim.getUniqueId(), 0);
        int pts = baseKillPts + (victimStreak * bountyPerStreak);
        m.playerStreaks.put(victim.getUniqueId(), 0);
        m.playerStreaks.merge(killer.getUniqueId(), 1, Integer::sum);
        m.playerPoints.merge(killer.getUniqueId(), pts, Integer::sum);

        if (killerTeamId.equals(m.teamA)) m.scoreA += pts; else m.scoreB += pts;

        // Thưởng điểm Damage & Assist (có trần sát thương tối đa mỗi mạng chống cấu kết hồi máu farm điểm)
        if (contributors != null) {
            for (Map.Entry<UUID, Double> e : contributors.entrySet()) {
                UUID helper = e.getKey();
                if (helper.equals(killer.getUniqueId())) continue;
                UUID helperTeamId = m.getTeamOf(helper);
                if (helperTeamId == null || !helperTeamId.equals(killerTeamId)) continue;
                double cappedDmg = Math.min(e.getValue(), MAX_ASSIST_DAMAGE_PER_DEATH);
                int bonus = assistPts + (int) (cappedDmg / 10.0) * dmgPer10Hp;
                m.playerPoints.merge(helper, bonus, Integer::sum);
                if (killerTeamId.equals(m.teamA)) m.scoreA += bonus; else m.scoreB += bonus;
            }
        }

        TeamData kTeam = plugin.getTeamManager().getTeam(killerTeamId);
        TeamData vTeam = plugin.getTeamManager().getTeam(victimTeamId);
        if (kTeam != null) {
            MemberStats kms = kTeam.getMembers().get(killer.getUniqueId());
            if (kms != null) {
                kms.addKills(1);
                plugin.getDatabaseManager().saveMemberAsync(kTeam.getId(), kms);
            }
        }
        if (vTeam != null) {
            MemberStats vms = vTeam.getMembers().get(victim.getUniqueId());
            if (vms != null) {
                vms.addDeaths(1);
                plugin.getDatabaseManager().saveMemberAsync(vTeam.getId(), vms);
            }
        }
    }

    /**
     * Hồi sinh ngay tại điểm spawn phe mình trong chiến trường (chống hồi sinh về giường thoát trận / kẹt biên).
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawnInWar(PlayerRespawnEvent event) {
        Player p = event.getPlayer();
        ActiveMatch m = matchByPlayer.get(p.getUniqueId());
        if (m == null || m.phase != MatchPhase.ACTIVE) return;
        UUID myTeam = m.getTeamOf(p.getUniqueId());
        if (myTeam == null) return;
        Location respawn = myTeam.equals(m.teamA) ? m.spawnA : m.spawnB;
        if (respawn != null && respawn.getWorld() != null) {
            event.setRespawnLocation(respawn);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommandInWar(PlayerCommandPreprocessEvent event) {
        if (!isPlayerInActiveWar(event.getPlayer().getUniqueId())) return;
        String raw = event.getMessage().toLowerCase(Locale.ROOT).trim();
        if (raw.startsWith("/")) raw = raw.substring(1);
        String base = raw.split("\\s+")[0];
        if (base.contains(":")) base = base.substring(base.indexOf(':') + 1);
        if (blockedCommands.contains(base)) {
            event.setCancelled(true);
            plugin.getTeamManager().msg(event.getPlayer(), "&cKhông thể dùng lệnh /" + base + " khi đang trong trận /teamchien!");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onElytraInWar(EntityToggleGlideEvent event) {
        if (!disableElytra || !(event.getEntity() instanceof Player p) || !event.isGliding()) return;
        if (isPlayerInActiveWar(p.getUniqueId())) {
            event.setCancelled(true);
            plugin.getTeamManager().msg(p, "&cKhông được bay Elytra trong trận /teamchien!");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMoveBorder(PlayerMoveEvent event) {
        if (!event.hasChangedBlock()) return;
        Player p = event.getPlayer();
        ActiveMatch m = matchByPlayer.get(p.getUniqueId());
        if (m == null || m.phase != MatchPhase.ACTIVE || m.arenaCenter == null) return;
        if (!p.getWorld().equals(m.arenaCenter.getWorld())) return;

        double dist = Math.hypot(p.getLocation().getX() - m.arenaCenter.getX(),
                p.getLocation().getZ() - m.arenaCenter.getZ());
        if (dist > arenaRadius) {
            var dir = m.arenaCenter.toVector().subtract(p.getLocation().toVector()).setY(0).normalize().multiply(0.8);
            p.setVelocity(dir);
            plugin.getTeamManager().msg(p, "&cBạn đã chạm ranh giới chiến trường (" + arenaRadius + " block)!");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPortalInWar(PlayerPortalEvent event) {
        if (isPlayerInActiveWar(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            plugin.getTeamManager().msg(event.getPlayer(), "&cKhông thể dùng Cổng dịch chuyển khi đang trong /teamchien!");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleportEscapeInWar(PlayerTeleportEvent event) {
        Player p = event.getPlayer();
        if (allowedWarTeleports.contains(p.getUniqueId())) return;
        ActiveMatch m = matchByPlayer.get(p.getUniqueId());
        if (m == null || m.phase != MatchPhase.ACTIVE || m.arenaCenter == null) return;

        Location to = event.getTo();
        if (to == null) return;
        boolean sameWorld = to.getWorld() != null && to.getWorld().equals(m.arenaCenter.getWorld());
        double dist = sameWorld
                ? Math.hypot(to.getX() - m.arenaCenter.getX(), to.getZ() - m.arenaCenter.getZ())
                : Double.MAX_VALUE;

        if (!sameWorld || dist > arenaRadius) {
            event.setCancelled(true);
            plugin.getTeamManager().msg(p, "&cKhông thể dịch chuyển ra khỏi ranh giới chiến trường /teamchien!");
        }
    }

    @EventHandler
    public void onJoinRestore(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        ActiveMatch active = matchByPlayer.get(p.getUniqueId());
        if (active != null) {
            BukkitTask grace = active.combatLogGraceTasks.remove(p.getUniqueId());
            if (grace != null) grace.cancel();
            if (active.bossBar != null) active.bossBar.addPlayer(p);
            return;
        }
        Location ret = pendingOfflineReturns.remove(p.getUniqueId());
        if (ret != null && ret.getWorld() != null) {
            plugin.getDatabaseManager().deleteWarPendingReturnAsync(p.getUniqueId());
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) {
                    safeWarTeleport(p, ret);
                    plugin.getTeamManager().msg(p, "&eBạn đã được đưa về vị trí cũ sau trận /teamchien.");
                }
            }, 10L);
        }
    }

    @EventHandler
    public void onQuitInWar(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        UUID uid = p.getUniqueId();
        ActiveMatch m = matchByPlayer.get(uid);
        if (m == null) return;
        if (m.bossBar != null) m.bossBar.removePlayer(p);
        if (m.phase == MatchPhase.ACTIVE && !m.combatLogPenalized.contains(uid)) {
            Runnable applyPenalty = () -> {
                m.combatLogGraceTasks.remove(uid);
                if (m.phase != MatchPhase.ACTIVE || Bukkit.getPlayer(uid) != null) return;
                if (m.combatLogPenalized.add(uid)) {
                    UUID myTeam = m.getTeamOf(uid);
                    if (myTeam != null) {
                        if (myTeam.equals(m.teamA)) m.scoreB += baseKillPts; else m.scoreA += baseKillPts;
                    }
                }
            };
            if (combatLogGraceSec <= 0) {
                applyPenalty.run();
            } else {
                BukkitTask old = m.combatLogGraceTasks.put(uid,
                        Bukkit.getScheduler().runTaskLater(plugin, applyPenalty, combatLogGraceSec * 20L));
                if (old != null) old.cancel();
            }
        }
    }

    private boolean isOnRematchCooldown(UUID a, UUID b) {
        String key = pairKey(a, b);
        Long until = rematchCooldowns.get(key);
        return until != null && System.currentTimeMillis() < until;
    }

    private void recordRematchCooldown(UUID a, UUID b) {
        rematchCooldowns.put(pairKey(a, b), System.currentTimeMillis() + rematchCooldownMin * 60_000L);
    }

    private static String pairKey(UUID a, UUID b) {
        return a.compareTo(b) < 0 ? a + ":" + b : b + ":" + a;
    }
}

package vn.soramc.sorateam.storage;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import vn.soramc.sorateam.model.*;

import java.io.File;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * SQLite WAL Storage Manager:
 * - 100% PreparedStatement (chống SQL Injection tuyệt đối)
 * - Single-thread async write executor (không chặn main thread, không SQLITE_BUSY)
 * - Lưu Kho Bang dạng GZIP BLOB (không tràn 65KB TEXT như BetterTeams)
 */
public class DatabaseManager {
    private final File dbFile;
    private final Logger logger;
    private Connection connection;
    private final ExecutorService writeExecutor;

    public DatabaseManager(File dbFile, Logger logger) {
        this.dbFile = dbFile;
        this.logger = logger;
        this.writeExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "SoraTeam-SQLite-Writer");
            t.setDaemon(true);
            return t;
        });
    }

    public synchronized void init() throws SQLException {
        if (dbFile.getParentFile() != null && !dbFile.getParentFile().exists()) {
            dbFile.getParentFile().mkdirs();
        }
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException ignored) {
            // SQLite JDBC đã có sẵn trong Paper/Leaf
        }
        connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL;");
            st.execute("PRAGMA synchronous=NORMAL;");
            st.execute("PRAGMA foreign_keys=ON;");
            st.execute("PRAGMA busy_timeout=5000;");

            st.execute("""
                CREATE TABLE IF NOT EXISTS teams (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL UNIQUE COLLATE NOCASE,
                    level INTEGER NOT NULL DEFAULT 1,
                    bank_balance REAL NOT NULL DEFAULT 0,
                    bank_hwm REAL NOT NULL DEFAULT 0,
                    pvp_enabled INTEGER NOT NULL DEFAULT 0,
                    home_world TEXT,
                    home_x REAL, home_y REAL, home_z REAL, home_yaw REAL, home_pitch REAL,
                    recruitment_mode TEXT NOT NULL DEFAULT 'APPROVAL',
                    min_join_money REAL NOT NULL DEFAULT 0,
                    min_join_playtime INTEGER NOT NULL DEFAULT 0,
                    req_join_perm TEXT NOT NULL DEFAULT '',
                    slogan TEXT NOT NULL DEFAULT '',
                    unlocked_vault_pages INTEGER NOT NULL DEFAULT 0,
                    trim_pattern TEXT,
                    trim_material TEXT,
                    building_score INTEGER NOT NULL DEFAULT 0,
                    farming_score INTEGER NOT NULL DEFAULT 0,
                    economy_score INTEGER NOT NULL DEFAULT 0,
                    war_score INTEGER NOT NULL DEFAULT 0,
                    war_wins INTEGER NOT NULL DEFAULT 0,
                    war_losses INTEGER NOT NULL DEFAULT 0,
                    war_streak INTEGER NOT NULL DEFAULT 0,
                    last_rename_at INTEGER NOT NULL DEFAULT 0,
                    allow_ally_claims INTEGER NOT NULL DEFAULT 0
                );
                """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS team_members (
                    player_uuid TEXT PRIMARY KEY,
                    team_id TEXT NOT NULL,
                    last_name TEXT NOT NULL,
                    rank TEXT NOT NULL,
                    joined_at INTEGER NOT NULL,
                    last_seen INTEGER NOT NULL,
                    online_seconds INTEGER NOT NULL DEFAULT 0,
                    kills INTEGER NOT NULL DEFAULT 0,
                    deaths INTEGER NOT NULL DEFAULT 0,
                    mvps INTEGER NOT NULL DEFAULT 0,
                    money_contrib REAL NOT NULL DEFAULT 0,
                    coin_contrib INTEGER NOT NULL DEFAULT 0,
                    items_contrib INTEGER NOT NULL DEFAULT 0,
                    building_pts INTEGER NOT NULL DEFAULT 0,
                    farming_pts INTEGER NOT NULL DEFAULT 0,
                    FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE CASCADE
                );
                """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS team_warps (
                    team_id TEXT NOT NULL,
                    warp_name TEXT NOT NULL,
                    world TEXT NOT NULL,
                    x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL,
                    yaw REAL NOT NULL, pitch REAL NOT NULL,
                    PRIMARY KEY (team_id, warp_name),
                    FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE CASCADE
                );
                """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS team_allies (
                    team_id TEXT NOT NULL,
                    ally_id TEXT NOT NULL,
                    PRIMARY KEY (team_id, ally_id),
                    FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE CASCADE,
                    FOREIGN KEY (ally_id) REFERENCES teams(id) ON DELETE CASCADE
                );
                """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS war_pending_returns (
                    player_uuid TEXT PRIMARY KEY,
                    world TEXT NOT NULL,
                    x REAL NOT NULL,
                    y REAL NOT NULL,
                    z REAL NOT NULL,
                    yaw REAL NOT NULL,
                    pitch REAL NOT NULL
                );
                """);

            // Dọn các bản ghi đồng minh mồ côi nếu nâng cấp từ DB cũ
            st.execute("DELETE FROM team_allies WHERE ally_id NOT IN (SELECT id FROM teams)");

            st.execute("""
                CREATE TABLE IF NOT EXISTS team_join_requests (
                    team_id TEXT NOT NULL,
                    player_uuid TEXT NOT NULL,
                    requested_at INTEGER NOT NULL,
                    PRIMARY KEY (team_id, player_uuid),
                    FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE CASCADE
                );
                """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS team_contributions (
                    team_id TEXT NOT NULL,
                    res_key TEXT NOT NULL,
                    amount INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (team_id, res_key),
                    FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE CASCADE
                );
                """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS team_claims (
                    world TEXT NOT NULL,
                    chunk_x INTEGER NOT NULL,
                    chunk_z INTEGER NOT NULL,
                    team_id TEXT NOT NULL,
                    PRIMARY KEY (world, chunk_x, chunk_z),
                    FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE CASCADE
                );
                """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS team_vaults (
                    team_id TEXT NOT NULL,
                    page INTEGER NOT NULL,
                    admin_only INTEGER NOT NULL DEFAULT 0,
                    data BLOB,
                    PRIMARY KEY (team_id, page),
                    FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE CASCADE
                );
                """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS team_audit_logs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    team_id TEXT NOT NULL,
                    category TEXT NOT NULL,
                    actor_name TEXT NOT NULL,
                    action TEXT NOT NULL,
                    detail TEXT NOT NULL,
                    timestamp INTEGER NOT NULL,
                    FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE CASCADE
                );
                """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS team_war_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    team_id TEXT NOT NULL,
                    opponent_name TEXT NOT NULL,
                    roster_mode TEXT NOT NULL,
                    self_score INTEGER NOT NULL,
                    opponent_score INTEGER NOT NULL,
                    won INTEGER NOT NULL,
                    rating_delta INTEGER NOT NULL,
                    mvp_name TEXT NOT NULL,
                    timestamp INTEGER NOT NULL,
                    FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE CASCADE
                );
                """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS team_quests (
                    team_id TEXT NOT NULL,
                    quest_id TEXT NOT NULL,
                    weekly INTEGER NOT NULL,
                    quest_type TEXT NOT NULL,
                    target INTEGER NOT NULL,
                    progress INTEGER NOT NULL,
                    reward_money REAL NOT NULL,
                    reward_score INTEGER NOT NULL,
                    completed INTEGER NOT NULL,
                    period_key TEXT NOT NULL,
                    PRIMARY KEY (team_id, quest_id),
                    FOREIGN KEY (team_id) REFERENCES teams(id) ON DELETE CASCADE
                );
                """);
        }
    }

    public void runAsyncWrite(Runnable task) {
        if (writeExecutor.isShutdown()) return;
        writeExecutor.submit(() -> {
            try {
                task.run();
            } catch (Exception e) {
                logger.log(Level.SEVERE, "Lỗi ghi dữ liệu SQLite SoraTeam", e);
            }
        });
    }

    public synchronized Map<UUID, TeamData> loadAllTeams() {
        Map<UUID, TeamData> teams = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM teams");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                UUID id = UUID.fromString(rs.getString("id"));
                TeamData t = new TeamData(id, rs.getString("name"));
                t.setLevel(rs.getInt("level"));
                t.setBankBalance(rs.getDouble("bank_balance"));
                t.setBankHighWaterMark(rs.getDouble("bank_hwm"));
                t.setPvpEnabled(rs.getInt("pvp_enabled") == 1);
                String hw = rs.getString("home_world");
                if (hw != null && !hw.isEmpty()) {
                    World w = Bukkit.getWorld(hw);
                    if (w != null) {
                        t.setHomeLocation(new Location(w, rs.getDouble("home_x"), rs.getDouble("home_y"),
                                rs.getDouble("home_z"), rs.getFloat("home_yaw"), rs.getFloat("home_pitch")));
                    }
                }
                try {
                    t.setRecruitmentMode(RecruitmentMode.valueOf(rs.getString("recruitment_mode")));
                } catch (IllegalArgumentException ignored) {}
                t.setMinJoinMoney(rs.getDouble("min_join_money"));
                t.setMinJoinPlaytimeHours(rs.getInt("min_join_playtime"));
                t.setRequiredJoinPermission(rs.getString("req_join_perm"));
                t.setSlogan(rs.getString("slogan"));
                t.setUnlockedVaultPages(rs.getInt("unlocked_vault_pages"));
                t.setTrimPatternKey(rs.getString("trim_pattern"));
                t.setTrimMaterialKey(rs.getString("trim_material"));
                t.setBuildingScore(rs.getLong("building_score"));
                t.setFarmingScore(rs.getLong("farming_score"));
                t.setEconomyScore(rs.getLong("economy_score"));
                t.setWarScore(rs.getLong("war_score"));
                t.setWarWins(rs.getInt("war_wins"));
                t.setWarLosses(rs.getInt("war_losses"));
                t.setWarStreak(rs.getInt("war_streak"));
                t.setLastRenameAt(rs.getLong("last_rename_at"));
                t.setAllowAllyClaims(rs.getInt("allow_ally_claims") == 1);
                teams.put(id, t);
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi tải bảng teams", e);
        }

        // Members
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM team_members");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                UUID teamId = UUID.fromString(rs.getString("team_id"));
                TeamData t = teams.get(teamId);
                if (t == null) continue;
                UUID playerUuid = UUID.fromString(rs.getString("player_uuid"));
                MemberStats ms = new MemberStats(playerUuid, rs.getString("last_name"),
                        TeamRank.valueOf(rs.getString("rank")), rs.getLong("joined_at"));
                ms.setLastSeen(rs.getLong("last_seen"));
                ms.setOnlineSeconds(rs.getLong("online_seconds"));
                ms.setKills(rs.getInt("kills"));
                ms.setDeaths(rs.getInt("deaths"));
                ms.setMvps(rs.getInt("mvps"));
                ms.setMoneyContributed(rs.getDouble("money_contrib"));
                ms.setCoinContributed(rs.getLong("coin_contrib"));
                ms.setItemsContributed(rs.getLong("items_contrib"));
                ms.setBuildingPoints(rs.getLong("building_pts"));
                ms.setFarmingPoints(rs.getLong("farming_pts"));
                t.getMembers().put(playerUuid, ms);
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi tải bảng team_members", e);
        }

        // Warps
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM team_warps");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                TeamData t = teams.get(UUID.fromString(rs.getString("team_id")));
                if (t == null) continue;
                World w = Bukkit.getWorld(rs.getString("world"));
                if (w != null) {
                    t.getWarps().put(rs.getString("warp_name"),
                            new Location(w, rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z"),
                                    rs.getFloat("yaw"), rs.getFloat("pitch")));
                }
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi tải bảng team_warps", e);
        }

        // Allies
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM team_allies");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                TeamData t = teams.get(UUID.fromString(rs.getString("team_id")));
                if (t != null) t.getAllies().add(UUID.fromString(rs.getString("ally_id")));
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi tải bảng team_allies", e);
        }

        // Join Requests
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM team_join_requests");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                TeamData t = teams.get(UUID.fromString(rs.getString("team_id")));
                if (t != null) t.getJoinRequests().put(UUID.fromString(rs.getString("player_uuid")), rs.getLong("requested_at"));
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi tải bảng team_join_requests", e);
        }

        // Contributions
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM team_contributions");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                TeamData t = teams.get(UUID.fromString(rs.getString("team_id")));
                if (t != null) t.getUpgradeProgress().put(rs.getString("res_key"), rs.getLong("amount"));
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi tải bảng team_contributions", e);
        }

        // Claims
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM team_claims");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                TeamData t = teams.get(UUID.fromString(rs.getString("team_id")));
                if (t != null) t.getClaims().add(new ChunkKey(rs.getString("world"), rs.getInt("chunk_x"), rs.getInt("chunk_z")));
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi tải bảng team_claims", e);
        }

        // Admin-only vault flags
        try (PreparedStatement ps = connection.prepareStatement("SELECT team_id, page, admin_only FROM team_vaults");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                TeamData t = teams.get(UUID.fromString(rs.getString("team_id")));
                if (t != null && rs.getInt("admin_only") == 1) {
                    t.getAdminOnlyVaultPages().add(rs.getInt("page"));
                }
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi tải cờ team_vaults", e);
        }

        // Quests
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM team_quests");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                TeamData t = teams.get(UUID.fromString(rs.getString("team_id")));
                if (t == null) continue;
                TeamQuest q = new TeamQuest(
                        rs.getString("quest_id"),
                        rs.getInt("weekly") == 1,
                        TeamQuest.QuestType.valueOf(rs.getString("quest_type")),
                        rs.getLong("target"),
                        rs.getLong("progress"),
                        rs.getDouble("reward_money"),
                        rs.getLong("reward_score"),
                        rs.getInt("completed") == 1,
                        rs.getString("period_key")
                );
                t.getQuests().put(q.getId(), q);
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi tải bảng team_quests", e);
        }

        return teams;
    }

    public synchronized void saveTeamSync(TeamData t) {
        String sql = """
            INSERT INTO teams (id, name, level, bank_balance, bank_hwm, pvp_enabled,
                home_world, home_x, home_y, home_z, home_yaw, home_pitch,
                recruitment_mode, min_join_money, min_join_playtime, req_join_perm, slogan,
                unlocked_vault_pages, trim_pattern, trim_material,
                building_score, farming_score, economy_score, war_score,
                war_wins, war_losses, war_streak, last_rename_at, allow_ally_claims)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(id) DO UPDATE SET
                name=excluded.name, level=excluded.level, bank_balance=excluded.bank_balance,
                bank_hwm=excluded.bank_hwm, pvp_enabled=excluded.pvp_enabled,
                home_world=excluded.home_world, home_x=excluded.home_x, home_y=excluded.home_y,
                home_z=excluded.home_z, home_yaw=excluded.home_yaw, home_pitch=excluded.home_pitch,
                recruitment_mode=excluded.recruitment_mode, min_join_money=excluded.min_join_money,
                min_join_playtime=excluded.min_join_playtime, req_join_perm=excluded.req_join_perm,
                slogan=excluded.slogan, unlocked_vault_pages=excluded.unlocked_vault_pages,
                trim_pattern=excluded.trim_pattern, trim_material=excluded.trim_material,
                building_score=excluded.building_score, farming_score=excluded.farming_score,
                economy_score=excluded.economy_score, war_score=excluded.war_score,
                war_wins=excluded.war_wins, war_losses=excluded.war_losses, war_streak=excluded.war_streak,
                last_rename_at=excluded.last_rename_at, allow_ally_claims=excluded.allow_ally_claims
            """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, t.getId().toString());
            ps.setString(2, t.getName());
            ps.setInt(3, t.getLevel());
            ps.setDouble(4, t.getBankBalance());
            ps.setDouble(5, t.getBankHighWaterMark());
            ps.setInt(6, t.isPvpEnabled() ? 1 : 0);
            Location h = t.getHomeLocation();
            if (h != null && h.getWorld() != null) {
                ps.setString(7, h.getWorld().getName());
                ps.setDouble(8, h.getX());
                ps.setDouble(9, h.getY());
                ps.setDouble(10, h.getZ());
                ps.setFloat(11, h.getYaw());
                ps.setFloat(12, h.getPitch());
            } else {
                ps.setNull(7, Types.VARCHAR);
                ps.setNull(8, Types.REAL);
                ps.setNull(9, Types.REAL);
                ps.setNull(10, Types.REAL);
                ps.setNull(11, Types.REAL);
                ps.setNull(12, Types.REAL);
            }
            ps.setString(13, t.getRecruitmentMode().name());
            ps.setDouble(14, t.getMinJoinMoney());
            ps.setInt(15, t.getMinJoinPlaytimeHours());
            ps.setString(16, t.getRequiredJoinPermission());
            ps.setString(17, t.getSlogan());
            ps.setInt(18, t.getUnlockedVaultPages());
            ps.setString(19, t.getTrimPatternKey());
            ps.setString(20, t.getTrimMaterialKey());
            ps.setLong(21, t.getBuildingScore());
            ps.setLong(22, t.getFarmingScore());
            ps.setLong(23, t.getEconomyScore());
            ps.setLong(24, t.getWarScore());
            ps.setInt(25, t.getWarWins());
            ps.setInt(26, t.getWarLosses());
            ps.setInt(27, t.getWarStreak());
            ps.setLong(28, t.getLastRenameAt());
            ps.setInt(29, t.isAllowAllyClaims() ? 1 : 0);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi lưu team " + t.getName(), e);
        }
    }

    private record TeamSnap(
            UUID id, String name, int level, double bankBalance, double bankHwm, boolean pvpEnabled,
            String homeWorld, double homeX, double homeY, double homeZ, float homeYaw, float homePitch,
            String recruitmentMode, double minJoinMoney, int minJoinPlaytime, String reqJoinPerm, String slogan,
            int unlockedVaultPages, String trimPattern, String trimMaterial,
            long buildScore, long farmScore, long econScore, long warScore,
            int warWins, int warLosses, int warStreak, long lastRenameAt, boolean allowAllyClaims
    ) {}

    private record MemberSnap(
            UUID uuid, UUID teamId, String lastName, String rank, long joinedAt, long lastSeen,
            long onlineSeconds, int kills, int deaths, int mvps,
            double moneyContrib, long coinContrib, long itemsContrib, long buildPts, long farmPts
    ) {}

    public void saveTeamAsync(TeamData t) {
        Location h = t.getHomeLocation();
        TeamSnap snap = new TeamSnap(
                t.getId(), t.getName(), t.getLevel(), t.getBankBalance(), t.getBankHighWaterMark(), t.isPvpEnabled(),
                (h != null && h.getWorld() != null) ? h.getWorld().getName() : null,
                h != null ? h.getX() : 0, h != null ? h.getY() : 0, h != null ? h.getZ() : 0,
                h != null ? h.getYaw() : 0, h != null ? h.getPitch() : 0,
                t.getRecruitmentMode().name(), t.getMinJoinMoney(), t.getMinJoinPlaytimeHours(),
                t.getRequiredJoinPermission(), t.getSlogan(), t.getUnlockedVaultPages(),
                t.getTrimPatternKey(), t.getTrimMaterialKey(),
                t.getBuildingScore(), t.getFarmingScore(), t.getEconomyScore(), t.getWarScore(),
                t.getWarWins(), t.getWarLosses(), t.getWarStreak(), t.getLastRenameAt(), t.isAllowAllyClaims()
        );
        runAsyncWrite(() -> saveTeamSnapshotSync(snap));
    }

    private synchronized void saveTeamSnapshotSync(TeamSnap t) {
        String sql = """
            INSERT INTO teams (id, name, level, bank_balance, bank_hwm, pvp_enabled,
                home_world, home_x, home_y, home_z, home_yaw, home_pitch,
                recruitment_mode, min_join_money, min_join_playtime, req_join_perm, slogan,
                unlocked_vault_pages, trim_pattern, trim_material,
                building_score, farming_score, economy_score, war_score,
                war_wins, war_losses, war_streak, last_rename_at, allow_ally_claims)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(id) DO UPDATE SET
                name=excluded.name, level=excluded.level, bank_balance=excluded.bank_balance,
                bank_hwm=excluded.bank_hwm, pvp_enabled=excluded.pvp_enabled,
                home_world=excluded.home_world, home_x=excluded.home_x, home_y=excluded.home_y,
                home_z=excluded.home_z, home_yaw=excluded.home_yaw, home_pitch=excluded.home_pitch,
                recruitment_mode=excluded.recruitment_mode, min_join_money=excluded.min_join_money,
                min_join_playtime=excluded.min_join_playtime, req_join_perm=excluded.req_join_perm,
                slogan=excluded.slogan, unlocked_vault_pages=excluded.unlocked_vault_pages,
                trim_pattern=excluded.trim_pattern, trim_material=excluded.trim_material,
                building_score=excluded.building_score, farming_score=excluded.farming_score,
                economy_score=excluded.economy_score, war_score=excluded.war_score,
                war_wins=excluded.war_wins, war_losses=excluded.war_losses, war_streak=excluded.war_streak,
                last_rename_at=excluded.last_rename_at, allow_ally_claims=excluded.allow_ally_claims
            """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, t.id().toString());
            ps.setString(2, t.name());
            ps.setInt(3, t.level());
            ps.setDouble(4, t.bankBalance());
            ps.setDouble(5, t.bankHwm());
            ps.setInt(6, t.pvpEnabled() ? 1 : 0);
            if (t.homeWorld() != null) {
                ps.setString(7, t.homeWorld());
                ps.setDouble(8, t.homeX());
                ps.setDouble(9, t.homeY());
                ps.setDouble(10, t.homeZ());
                ps.setFloat(11, t.homeYaw());
                ps.setFloat(12, t.homePitch());
            } else {
                ps.setNull(7, Types.VARCHAR);
                ps.setNull(8, Types.REAL);
                ps.setNull(9, Types.REAL);
                ps.setNull(10, Types.REAL);
                ps.setNull(11, Types.REAL);
                ps.setNull(12, Types.REAL);
            }
            ps.setString(13, t.recruitmentMode());
            ps.setDouble(14, t.minJoinMoney());
            ps.setInt(15, t.minJoinPlaytime());
            ps.setString(16, t.reqJoinPerm());
            ps.setString(17, t.slogan());
            ps.setInt(18, t.unlockedVaultPages());
            ps.setString(19, t.trimPattern());
            ps.setString(20, t.trimMaterial());
            ps.setLong(21, t.buildScore());
            ps.setLong(22, t.farmScore());
            ps.setLong(23, t.econScore());
            ps.setLong(24, t.warScore());
            ps.setInt(25, t.warWins());
            ps.setInt(26, t.warLosses());
            ps.setInt(27, t.warStreak());
            ps.setLong(28, t.lastRenameAt());
            ps.setInt(29, t.allowAllyClaims() ? 1 : 0);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi lưu team snapshot " + t.name(), e);
        }
    }

    public synchronized void saveMemberSync(UUID teamId, MemberStats ms) {
        String sql = """
            INSERT INTO team_members (player_uuid, team_id, last_name, rank, joined_at, last_seen,
                online_seconds, kills, deaths, mvps, money_contrib, coin_contrib, items_contrib, building_pts, farming_pts)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(player_uuid) DO UPDATE SET
                team_id=excluded.team_id, last_name=excluded.last_name, rank=excluded.rank,
                last_seen=excluded.last_seen, online_seconds=excluded.online_seconds,
                kills=excluded.kills, deaths=excluded.deaths, mvps=excluded.mvps,
                money_contrib=excluded.money_contrib, coin_contrib=excluded.coin_contrib,
                items_contrib=excluded.items_contrib, building_pts=excluded.building_pts, farming_pts=excluded.farming_pts
            """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, ms.getUuid().toString());
            ps.setString(2, teamId.toString());
            ps.setString(3, ms.getLastKnownName());
            ps.setString(4, ms.getRank().name());
            ps.setLong(5, ms.getJoinedAt());
            ps.setLong(6, ms.getLastSeen());
            ps.setLong(7, ms.getOnlineSeconds());
            ps.setInt(8, ms.getKills());
            ps.setInt(9, ms.getDeaths());
            ps.setInt(10, ms.getMvps());
            ps.setDouble(11, ms.getMoneyContributed());
            ps.setLong(12, ms.getCoinContributed());
            ps.setLong(13, ms.getItemsContributed());
            ps.setLong(14, ms.getBuildingPoints());
            ps.setLong(15, ms.getFarmingPoints());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi lưu member " + ms.getUuid(), e);
        }
    }

    public void saveMemberAsync(UUID teamId, MemberStats ms) {
        MemberSnap snap = new MemberSnap(
                ms.getUuid(), teamId, ms.getLastKnownName(), ms.getRank().name(),
                ms.getJoinedAt(), ms.getLastSeen(), ms.getOnlineSeconds(),
                ms.getKills(), ms.getDeaths(), ms.getMvps(),
                ms.getMoneyContributed(), ms.getCoinContributed(), ms.getItemsContributed(),
                ms.getBuildingPoints(), ms.getFarmingPoints()
        );
        runAsyncWrite(() -> saveMemberSnapshotSync(snap));
    }

    private synchronized void saveMemberSnapshotSync(MemberSnap ms) {
        String sql = """
            INSERT INTO team_members (player_uuid, team_id, last_name, rank, joined_at, last_seen,
                online_seconds, kills, deaths, mvps, money_contrib, coin_contrib, items_contrib, building_pts, farming_pts)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(player_uuid) DO UPDATE SET
                team_id=excluded.team_id, last_name=excluded.last_name, rank=excluded.rank,
                last_seen=excluded.last_seen, online_seconds=excluded.online_seconds,
                kills=excluded.kills, deaths=excluded.deaths, mvps=excluded.mvps,
                money_contrib=excluded.money_contrib, coin_contrib=excluded.coin_contrib,
                items_contrib=excluded.items_contrib, building_pts=excluded.building_pts, farming_pts=excluded.farming_pts
            """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, ms.uuid().toString());
            ps.setString(2, ms.teamId().toString());
            ps.setString(3, ms.lastName());
            ps.setString(4, ms.rank());
            ps.setLong(5, ms.joinedAt());
            ps.setLong(6, ms.lastSeen());
            ps.setLong(7, ms.onlineSeconds());
            ps.setInt(8, ms.kills());
            ps.setInt(9, ms.deaths());
            ps.setInt(10, ms.mvps());
            ps.setDouble(11, ms.moneyContrib());
            ps.setLong(12, ms.coinContrib());
            ps.setLong(13, ms.itemsContrib());
            ps.setLong(14, ms.buildPts());
            ps.setLong(15, ms.farmPts());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi lưu member snapshot " + ms.uuid(), e);
        }
    }

    public void deleteMemberAsync(UUID playerUuid) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement("DELETE FROM team_members WHERE player_uuid = ?")) {
                    ps.setString(1, playerUuid.toString());
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi xóa member " + playerUuid, e);
                }
            }
        });
    }

    public void deleteTeamAsync(UUID teamId) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement("DELETE FROM teams WHERE id = ?")) {
                    ps.setString(1, teamId.toString());
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi xóa team " + teamId, e);
                }
            }
        });
    }

    public void saveWarpAsync(UUID teamId, String name, Location loc) {
        if (loc == null || loc.getWorld() == null) return;
        final String worldName = loc.getWorld().getName();
        final double x = loc.getX(), y = loc.getY(), z = loc.getZ();
        final float yaw = loc.getYaw(), pitch = loc.getPitch();
        runAsyncWrite(() -> {
            synchronized (this) {
                String sql = """
                    INSERT INTO team_warps (team_id, warp_name, world, x, y, z, yaw, pitch)
                    VALUES (?,?,?,?,?,?,?,?)
                    ON CONFLICT(team_id, warp_name) DO UPDATE SET
                        world=excluded.world, x=excluded.x, y=excluded.y, z=excluded.z,
                        yaw=excluded.yaw, pitch=excluded.pitch
                    """;
                try (PreparedStatement ps = connection.prepareStatement(sql)) {
                    ps.setString(1, teamId.toString());
                    ps.setString(2, name);
                    ps.setString(3, worldName);
                    ps.setDouble(4, x);
                    ps.setDouble(5, y);
                    ps.setDouble(6, z);
                    ps.setFloat(7, yaw);
                    ps.setFloat(8, pitch);
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi lưu warp", e);
                }
            }
        });
    }

    public void deleteWarpAsync(UUID teamId, String name) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement("DELETE FROM team_warps WHERE team_id = ? AND warp_name = ?")) {
                    ps.setString(1, teamId.toString());
                    ps.setString(2, name);
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi xóa warp", e);
                }
            }
        });
    }

    public void saveAllyPairAsync(UUID teamA, UUID teamB, boolean add) {
        runAsyncWrite(() -> {
            synchronized (this) {
                String sql = add
                        ? "INSERT OR IGNORE INTO team_allies (team_id, ally_id) VALUES (?,?)"
                        : "DELETE FROM team_allies WHERE team_id = ? AND ally_id = ?";
                try (PreparedStatement ps = connection.prepareStatement(sql)) {
                    ps.setString(1, teamA.toString());
                    ps.setString(2, teamB.toString());
                    ps.executeUpdate();
                    ps.setString(1, teamB.toString());
                    ps.setString(2, teamA.toString());
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi cập nhật đồng minh", e);
                }
            }
        });
    }

    public void saveJoinRequestAsync(UUID teamId, UUID playerUuid, long timestamp) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT OR REPLACE INTO team_join_requests (team_id, player_uuid, requested_at) VALUES (?,?,?)")) {
                    ps.setString(1, teamId.toString());
                    ps.setString(2, playerUuid.toString());
                    ps.setLong(3, timestamp);
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi lưu đơn xin gia nhập", e);
                }
            }
        });
    }

    public void deleteJoinRequestAsync(UUID teamId, UUID playerUuid) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "DELETE FROM team_join_requests WHERE team_id = ? AND player_uuid = ?")) {
                    ps.setString(1, teamId.toString());
                    ps.setString(2, playerUuid.toString());
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi xóa đơn xin gia nhập", e);
                }
            }
        });
    }

    public void saveContributionAsync(UUID teamId, String key, long amount) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT OR REPLACE INTO team_contributions (team_id, res_key, amount) VALUES (?,?,?)")) {
                    ps.setString(1, teamId.toString());
                    ps.setString(2, key);
                    ps.setLong(3, amount);
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi lưu tiến độ cống hiến", e);
                }
            }
        });
    }

    public void clearContributionsAsync(UUID teamId) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement("DELETE FROM team_contributions WHERE team_id = ?")) {
                    ps.setString(1, teamId.toString());
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi xóa tiến độ cống hiến", e);
                }
            }
        });
    }

    public void saveClaimAsync(ChunkKey key, UUID teamId) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT OR REPLACE INTO team_claims (world, chunk_x, chunk_z, team_id) VALUES (?,?,?,?)")) {
                    ps.setString(1, key.world());
                    ps.setInt(2, key.x());
                    ps.setInt(3, key.z());
                    ps.setString(4, teamId.toString());
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi lưu team claim", e);
                }
            }
        });
    }

    public void deleteClaimAsync(ChunkKey key) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "DELETE FROM team_claims WHERE world = ? AND chunk_x = ? AND chunk_z = ?")) {
                    ps.setString(1, key.world());
                    ps.setInt(2, key.x());
                    ps.setInt(3, key.z());
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi xóa team claim", e);
                }
            }
        });
    }

    public synchronized List<Integer> getExistingVaultPagesSync(UUID teamId) {
        List<Integer> pages = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT page FROM team_vaults WHERE team_id = ?")) {
            ps.setString(1, teamId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    pages.add(rs.getInt("page"));
                }
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi liệt kê các trang kho bang", e);
        }
        return pages;
    }

    public void saveWarPendingReturnAsync(UUID playerUuid, Location loc) {
        if (playerUuid == null || loc == null || loc.getWorld() == null) return;
        final String w = loc.getWorld().getName();
        final double x = loc.getX(), y = loc.getY(), z = loc.getZ();
        final float yaw = loc.getYaw(), pitch = loc.getPitch();
        runAsyncWrite(() -> {
            synchronized (this) {
                String sql = """
                    INSERT INTO war_pending_returns (player_uuid, world, x, y, z, yaw, pitch)
                    VALUES (?,?,?,?,?,?,?)
                    ON CONFLICT(player_uuid) DO UPDATE SET
                        world=excluded.world, x=excluded.x, y=excluded.y, z=excluded.z,
                        yaw=excluded.yaw, pitch=excluded.pitch
                    """;
                try (PreparedStatement ps = connection.prepareStatement(sql)) {
                    ps.setString(1, playerUuid.toString());
                    ps.setString(2, w);
                    ps.setDouble(3, x);
                    ps.setDouble(4, y);
                    ps.setDouble(5, z);
                    ps.setFloat(6, yaw);
                    ps.setFloat(7, pitch);
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.WARNING, "Lỗi lưu war_pending_returns", e);
                }
            }
        });
    }

    public void deleteWarPendingReturnAsync(UUID playerUuid) {
        if (playerUuid == null) return;
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "DELETE FROM war_pending_returns WHERE player_uuid = ?")) {
                    ps.setString(1, playerUuid.toString());
                    ps.executeUpdate();
                } catch (SQLException ignored) {}
            }
        });
    }

    public synchronized Map<UUID, Location> loadAllWarPendingReturnsSync() {
        Map<UUID, Location> map = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM war_pending_returns");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                UUID u = UUID.fromString(rs.getString("player_uuid"));
                org.bukkit.World w = Bukkit.getWorld(rs.getString("world"));
                if (w != null) {
                    map.put(u, new Location(w, rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z"),
                            rs.getFloat("yaw"), rs.getFloat("pitch")));
                }
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Lỗi tải war_pending_returns", e);
        }
        return map;
    }

    public synchronized byte[] loadVaultPageSync(UUID teamId, int page) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT data FROM team_vaults WHERE team_id = ? AND page = ?")) {
            ps.setString(1, teamId.toString());
            ps.setInt(2, page);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getBytes("data");
                }
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi tải kho bang trang " + page, e);
        }
        return null;
    }

    public synchronized void saveVaultPageSync(UUID teamId, int page, boolean adminOnly, byte[] data) {
        String sql = """
            INSERT INTO team_vaults (team_id, page, admin_only, data)
            VALUES (?,?,?,?)
            ON CONFLICT(team_id, page) DO UPDATE SET
                admin_only=excluded.admin_only, data=excluded.data
            """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, teamId.toString());
            ps.setInt(2, page);
            ps.setInt(3, adminOnly ? 1 : 0);
            ps.setBytes(4, data);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi lưu kho bang trang " + page, e);
        }
    }

    public void saveVaultPageAsync(UUID teamId, int page, boolean adminOnly, byte[] data) {
        runAsyncWrite(() -> saveVaultPageSync(teamId, page, adminOnly, data));
    }

    public void insertAuditLogAsync(UUID teamId, String category, String actor, String action, String detail, int maxKeep) {
        long now = System.currentTimeMillis();
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO team_audit_logs (team_id, category, actor_name, action, detail, timestamp) VALUES (?,?,?,?,?,?)")) {
                    ps.setString(1, teamId.toString());
                    ps.setString(2, category);
                    ps.setString(3, actor);
                    ps.setString(4, action);
                    ps.setString(5, detail);
                    ps.setLong(6, now);
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi ghi audit log", e);
                }
                // Giữ lại đúng maxKeep dòng mới nhất cho mỗi nhóm
                try (PreparedStatement trim = connection.prepareStatement("""
                        DELETE FROM team_audit_logs WHERE id IN (
                            SELECT id FROM team_audit_logs WHERE team_id = ? AND category = ?
                            ORDER BY timestamp DESC LIMIT -1 OFFSET ?
                        )
                        """)) {
                    trim.setString(1, teamId.toString());
                    trim.setString(2, category);
                    trim.setInt(3, maxKeep);
                    trim.executeUpdate();
                } catch (SQLException ignored) {}
            }
        });
    }

    public synchronized List<AuditEntry> getAuditLogs(UUID teamId, String category, int limit) {
        List<AuditEntry> list = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT * FROM team_audit_logs WHERE team_id = ? AND category = ? ORDER BY timestamp DESC LIMIT ?")) {
            ps.setString(1, teamId.toString());
            ps.setString(2, category);
            ps.setInt(3, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new AuditEntry(
                            rs.getLong("id"), teamId, category,
                            rs.getString("actor_name"), rs.getString("action"),
                            rs.getString("detail"), rs.getLong("timestamp")
                    ));
                }
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi đọc audit log", e);
        }
        return list;
    }

    public void insertWarHistoryAsync(WarHistoryRecord rec) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement("""
                        INSERT INTO team_war_history (team_id, opponent_name, roster_mode, self_score, opponent_score,
                            won, rating_delta, mvp_name, timestamp) VALUES (?,?,?,?,?,?,?,?,?)
                        """)) {
                    ps.setString(1, rec.teamId().toString());
                    ps.setString(2, rec.opponentName());
                    ps.setString(3, rec.rosterMode());
                    ps.setInt(4, rec.selfScore());
                    ps.setInt(5, rec.opponentScore());
                    ps.setInt(6, rec.won() ? 1 : 0);
                    ps.setInt(7, rec.ratingDelta());
                    ps.setString(8, rec.mvpName());
                    ps.setLong(9, rec.timestamp());
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi ghi lịch sử war", e);
                }
                try (PreparedStatement trim = connection.prepareStatement("""
                        DELETE FROM team_war_history WHERE id IN (
                            SELECT id FROM team_war_history WHERE team_id = ?
                            ORDER BY timestamp DESC LIMIT -1 OFFSET 10
                        )
                        """)) {
                    trim.setString(1, rec.teamId().toString());
                    trim.executeUpdate();
                } catch (SQLException ignored) {}
            }
        });
    }

    public synchronized List<WarHistoryRecord> getWarHistory(UUID teamId, int limit) {
        List<WarHistoryRecord> list = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT * FROM team_war_history WHERE team_id = ? ORDER BY timestamp DESC LIMIT ?")) {
            ps.setString(1, teamId.toString());
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new WarHistoryRecord(
                            rs.getLong("id"), teamId,
                            rs.getString("opponent_name"), rs.getString("roster_mode"),
                            rs.getInt("self_score"), rs.getInt("opponent_score"),
                            rs.getInt("won") == 1, rs.getInt("rating_delta"),
                            rs.getString("mvp_name"), rs.getLong("timestamp")
                    ));
                }
            }
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Lỗi đọc lịch sử war", e);
        }
        return list;
    }

    public void saveQuestAsync(UUID teamId, TeamQuest q) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement("""
                        INSERT OR REPLACE INTO team_quests
                        (team_id, quest_id, weekly, quest_type, target, progress, reward_money, reward_score, completed, period_key)
                        VALUES (?,?,?,?,?,?,?,?,?,?)
                        """)) {
                    ps.setString(1, teamId.toString());
                    ps.setString(2, q.getId());
                    ps.setInt(3, q.isWeekly() ? 1 : 0);
                    ps.setString(4, q.getType().name());
                    ps.setLong(5, q.getTarget());
                    ps.setLong(6, q.getProgress());
                    ps.setDouble(7, q.getRewardMoney());
                    ps.setLong(8, q.getRewardScore());
                    ps.setInt(9, q.isCompleted() ? 1 : 0);
                    ps.setString(10, q.getPeriodKey());
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.SEVERE, "Lỗi lưu nhiệm vụ bang", e);
                }
            }
        });
    }

    public void deleteExpiredQuestsAsync(UUID teamId, boolean weekly, String currentPeriodKey) {
        runAsyncWrite(() -> {
            synchronized (this) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "DELETE FROM team_quests WHERE team_id = ? AND weekly = ? AND period_key != ?")) {
                    ps.setString(1, teamId.toString());
                    ps.setInt(2, weekly ? 1 : 0);
                    ps.setString(3, currentPeriodKey);
                    ps.executeUpdate();
                } catch (SQLException ignored) {}
            }
        });
    }

    public void shutdown() {
        writeExecutor.shutdown();
        try {
            if (!writeExecutor.awaitTermination(20, TimeUnit.SECONDS)) {
                List<Runnable> dropped = writeExecutor.shutdownNow();
                logger.warning("SoraTeam DB shutdown timeout: " + dropped.size() + " tác vụ ghi chưa kịp hoàn tất.");
            }
        } catch (InterruptedException e) {
            writeExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        synchronized (this) {
            if (connection != null) {
                try (Statement st = connection.createStatement()) {
                    st.execute("PRAGMA wal_checkpoint(TRUNCATE);");
                } catch (SQLException ignored) {}
                try {
                    connection.close();
                } catch (SQLException ignored) {}
            }
        }
    }
}

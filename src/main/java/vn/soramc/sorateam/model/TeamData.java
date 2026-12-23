package vn.soramc.sorateam.model;

import org.bukkit.Location;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mô hình dữ liệu Bang Hội thread-safe (100% UUID-keyed, ConcurrentHashMap).
 */
public class TeamData {
    private final UUID id;
    private volatile String name;
    private volatile int level;
    private volatile double bankBalance;
    private volatile double bankHighWaterMark;
    private volatile boolean pvpEnabled;
    private volatile Location homeLocation;
    private volatile RecruitmentMode recruitmentMode;
    private volatile double minJoinMoney;
    private volatile int minJoinPlaytimeHours;
    private volatile String requiredJoinPermission;
    private volatile String slogan;
    private volatile int unlockedVaultPages;
    private volatile String trimPatternKey;
    private volatile String trimMaterialKey;
    private volatile long buildingScore;
    private volatile long farmingScore;
    private volatile long economyScore;
    private volatile long warScore;
    private volatile int warWins;
    private volatile int warLosses;
    private volatile int warStreak;
    private volatile long lastRenameAt;
    private volatile long lastBroadcastAt;
    private volatile boolean allowAllyClaims;
    private volatile boolean disbanding;

    private final ConcurrentHashMap<UUID, MemberStats> members = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Location> warps = new ConcurrentHashMap<>();
    private final Set<UUID> allies = ConcurrentHashMap.newKeySet();
    private final Set<UUID> allyRequests = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, Long> joinRequests = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> pendingInvites = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> upgradeProgress = new ConcurrentHashMap<>();
    private final Set<Integer> adminOnlyVaultPages = ConcurrentHashMap.newKeySet();
    private final Set<ChunkKey> claims = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, TeamQuest> quests = new ConcurrentHashMap<>();

    public TeamData(UUID id, String name) {
        this.id = id;
        this.name = name;
        this.level = 1;
        this.recruitmentMode = RecruitmentMode.APPROVAL;
        this.slogan = "Chào mừng đến với bang hội!";
        this.requiredJoinPermission = "";
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public int getLevel() { return level; }
    public void setLevel(int level) { this.level = Math.max(1, level); }
    public double getBankBalance() { return bankBalance; }
    public synchronized void setBankBalance(double balance) {
        if (!Double.isFinite(balance) || balance < 0) return;
        this.bankBalance = balance;
        if (balance > this.bankHighWaterMark) {
            this.bankHighWaterMark = balance;
        }
    }
    public double getBankHighWaterMark() { return bankHighWaterMark; }
    public synchronized void setBankHighWaterMark(double hwm) {
        if (Double.isFinite(hwm) && hwm >= 0) this.bankHighWaterMark = hwm;
    }
    public boolean isPvpEnabled() { return pvpEnabled; }
    public void setPvpEnabled(boolean pvpEnabled) { this.pvpEnabled = pvpEnabled; }
    public Location getHomeLocation() { return homeLocation; }
    public void setHomeLocation(Location homeLocation) { this.homeLocation = homeLocation; }
    public RecruitmentMode getRecruitmentMode() { return recruitmentMode; }
    public void setRecruitmentMode(RecruitmentMode mode) { this.recruitmentMode = mode == null ? RecruitmentMode.APPROVAL : mode; }
    public double getMinJoinMoney() { return minJoinMoney; }
    public void setMinJoinMoney(double minJoinMoney) { this.minJoinMoney = Math.max(0, minJoinMoney); }
    public int getMinJoinPlaytimeHours() { return minJoinPlaytimeHours; }
    public void setMinJoinPlaytimeHours(int hours) { this.minJoinPlaytimeHours = Math.max(0, hours); }
    public String getRequiredJoinPermission() { return requiredJoinPermission == null ? "" : requiredJoinPermission; }
    public void setRequiredJoinPermission(String perm) { this.requiredJoinPermission = perm == null ? "" : perm; }
    public String getSlogan() { return slogan == null ? "" : slogan; }
    public void setSlogan(String slogan) { this.slogan = slogan == null ? "" : slogan; }
    public int getUnlockedVaultPages() { return unlockedVaultPages; }
    public void setUnlockedVaultPages(int pages) { this.unlockedVaultPages = Math.max(0, pages); }
    public String getTrimPatternKey() { return trimPatternKey; }
    public void setTrimPatternKey(String key) { this.trimPatternKey = key; }
    public String getTrimMaterialKey() { return trimMaterialKey; }
    public void setTrimMaterialKey(String key) { this.trimMaterialKey = key; }
    public long getBuildingScore() { return buildingScore; }
    public synchronized void setBuildingScore(long score) { this.buildingScore = Math.max(0, score); }
    public synchronized void addBuildingScore(long delta) { if (delta > 0) this.buildingScore += delta; }
    public long getFarmingScore() { return farmingScore; }
    public synchronized void setFarmingScore(long score) { this.farmingScore = Math.max(0, score); }
    public synchronized void addFarmingScore(long delta) { if (delta > 0) this.farmingScore += delta; }
    public long getEconomyScore() { return economyScore; }
    public synchronized void setEconomyScore(long score) { this.economyScore = Math.max(0, score); }
    public synchronized void addEconomyScore(long delta) { if (delta > 0) this.economyScore += delta; }
    public long getWarScore() { return warScore; }
    public synchronized void setWarScore(long score) { this.warScore = Math.max(0, score); }
    public synchronized void addWarScore(long delta) { this.warScore = Math.max(0, this.warScore + delta); }
    public int getWarWins() { return warWins; }
    public synchronized void setWarWins(int warWins) { this.warWins = Math.max(0, warWins); }
    public int getWarLosses() { return warLosses; }
    public synchronized void setWarLosses(int warLosses) { this.warLosses = Math.max(0, warLosses); }
    public int getWarStreak() { return warStreak; }
    public synchronized void setWarStreak(int warStreak) { this.warStreak = Math.max(0, warStreak); }
    public long getLastRenameAt() { return lastRenameAt; }
    public void setLastRenameAt(long ts) { this.lastRenameAt = ts; }
    public long getLastBroadcastAt() { return lastBroadcastAt; }
    public void setLastBroadcastAt(long ts) { this.lastBroadcastAt = ts; }
    public boolean isAllowAllyClaims() { return allowAllyClaims; }
    public void setAllowAllyClaims(boolean allow) { this.allowAllyClaims = allow; }
    public boolean isDisbanding() { return disbanding; }
    public void setDisbanding(boolean disbanding) { this.disbanding = disbanding; }

    public ConcurrentHashMap<UUID, MemberStats> getMembers() { return members; }
    public ConcurrentHashMap<String, Location> getWarps() { return warps; }
    public Set<UUID> getAllies() { return allies; }
    public Set<UUID> getAllyRequests() { return allyRequests; }
    public ConcurrentHashMap<UUID, Long> getJoinRequests() { return joinRequests; }
    public ConcurrentHashMap<UUID, Long> getPendingInvites() { return pendingInvites; }
    public ConcurrentHashMap<String, Long> getUpgradeProgress() { return upgradeProgress; }
    public Set<Integer> getAdminOnlyVaultPages() { return adminOnlyVaultPages; }
    public Set<ChunkKey> getClaims() { return claims; }
    public ConcurrentHashMap<String, TeamQuest> getQuests() { return quests; }

    public MemberStats getOwner() {
        for (MemberStats ms : members.values()) {
            if (ms.getRank() == TeamRank.OWNER) return ms;
        }
        return null;
    }

    public boolean isMember(UUID uuid) {
        return members.containsKey(uuid);
    }

    public long getProgress(String key) {
        return upgradeProgress.getOrDefault(key, 0L);
    }

    public void addProgress(String key, long delta) {
        if (delta <= 0) return;
        upgradeProgress.merge(key, delta, Long::sum);
    }

    public void clearUpgradeProgress() {
        upgradeProgress.clear();
    }

    public double getWarWinRate() {
        int total = warWins + warLosses;
        if (total == 0) return 0.0;
        return (warWins * 100.0) / total;
    }

    public long getOverallScore(double wBuild, double wFarm, double wEcon, double wWar, double levelBonus) {
        return Math.round(buildingScore * wBuild + farmingScore * wFarm + economyScore * wEcon
                + warScore * wWar + level * levelBonus);
    }
}

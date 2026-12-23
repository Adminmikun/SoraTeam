package vn.soramc.sorateam.model;

import java.util.UUID;

public class MemberStats {
    private final UUID uuid;
    private volatile String lastKnownName;
    private volatile TeamRank rank;
    private final long joinedAt;
    private volatile long lastSeen;
    private volatile long onlineSeconds;
    private volatile int kills;
    private volatile int deaths;
    private volatile int mvps;
    private volatile double moneyContributed;
    private volatile long coinContributed;
    private volatile long itemsContributed;
    private volatile long buildingPoints;
    private volatile long farmingPoints;

    public MemberStats(UUID uuid, String lastKnownName, TeamRank rank, long joinedAt) {
        this.uuid = uuid;
        this.lastKnownName = lastKnownName;
        this.rank = rank;
        this.joinedAt = joinedAt;
        this.lastSeen = joinedAt;
    }

    public UUID getUuid() { return uuid; }
    public String getLastKnownName() { return lastKnownName; }
    public void setLastKnownName(String name) { this.lastKnownName = name; }
    public TeamRank getRank() { return rank; }
    public void setRank(TeamRank rank) { this.rank = rank; }
    public long getJoinedAt() { return joinedAt; }
    public long getLastSeen() { return lastSeen; }
    public void setLastSeen(long lastSeen) { this.lastSeen = lastSeen; }
    public long getOnlineSeconds() { return onlineSeconds; }
    public synchronized void setOnlineSeconds(long onlineSeconds) { this.onlineSeconds = Math.max(0, onlineSeconds); }
    public synchronized void addOnlineSeconds(long delta) { if (delta > 0) this.onlineSeconds += delta; }
    public int getKills() { return kills; }
    public synchronized void setKills(int kills) { this.kills = Math.max(0, kills); }
    public synchronized void addKills(int delta) { if (delta > 0) this.kills += delta; }
    public int getDeaths() { return deaths; }
    public synchronized void setDeaths(int deaths) { this.deaths = Math.max(0, deaths); }
    public synchronized void addDeaths(int delta) { if (delta > 0) this.deaths += delta; }
    public int getMvps() { return mvps; }
    public synchronized void setMvps(int mvps) { this.mvps = Math.max(0, mvps); }
    public synchronized void addMvp() { this.mvps++; }
    public double getMoneyContributed() { return moneyContributed; }
    public synchronized void setMoneyContributed(double amount) { this.moneyContributed = Double.isFinite(amount) && amount >= 0 ? amount : 0; }
    public synchronized void addMoneyContributed(double delta) { if (Double.isFinite(delta) && delta > 0) this.moneyContributed += delta; }
    public long getCoinContributed() { return coinContributed; }
    public synchronized void setCoinContributed(long coin) { this.coinContributed = Math.max(0, coin); }
    public synchronized void addCoinContributed(long delta) { if (delta > 0) this.coinContributed += delta; }
    public long getItemsContributed() { return itemsContributed; }
    public synchronized void setItemsContributed(long items) { this.itemsContributed = Math.max(0, items); }
    public synchronized void addItemsContributed(long delta) { if (delta > 0) this.itemsContributed += delta; }
    public long getBuildingPoints() { return buildingPoints; }
    public synchronized void setBuildingPoints(long pts) { this.buildingPoints = Math.max(0, pts); }
    public synchronized void addBuildingPoints(long delta) { if (delta > 0) this.buildingPoints += delta; }
    public long getFarmingPoints() { return farmingPoints; }
    public synchronized void setFarmingPoints(long pts) { this.farmingPoints = Math.max(0, pts); }
    public synchronized void addFarmingPoints(long delta) { if (delta > 0) this.farmingPoints += delta; }

    /**
     * Thang điểm đóng góp tổng hợp cá nhân (Online + Kill + Money + Coin + Xây dựng/Chăn nuôi).
     */
    public synchronized long calculateRating() {
        long onlineScore = (onlineSeconds / 3600L) * 15L;
        long combatScore = (kills * 20L) + (mvps * 50L);
        long econScore = (long) (moneyContributed / 100_000.0) * 10L + (coinContributed * 50L) + (itemsContributed * 2L);
        long chillScore = buildingPoints + farmingPoints;
        return onlineScore + combatScore + econScore + chillScore;
    }
}

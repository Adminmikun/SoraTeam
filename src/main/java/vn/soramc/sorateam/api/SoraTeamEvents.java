package vn.soramc.sorateam.api;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import vn.soramc.sorateam.model.ChunkKey;

import java.util.UUID;

/**
 * Các Custom Bukkit Event của SoraTeam (Pre/Cancellable & Post).
 */
public final class SoraTeamEvents {
    private SoraTeamEvents() {}

    public static class SoraTeamCreateEvent extends Event implements Cancellable {
        private static final HandlerList HANDLERS = new HandlerList();
        private final Player creator;
        private final String teamName;
        private boolean cancelled;

        public SoraTeamCreateEvent(Player creator, String teamName) {
            this.creator = creator;
            this.teamName = teamName;
        }
        public Player getCreator() { return creator; }
        public String getTeamName() { return teamName; }
        @Override public boolean isCancelled() { return cancelled; }
        @Override public void setCancelled(boolean cancel) { this.cancelled = cancel; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    public static class SoraTeamDisbandEvent extends Event implements Cancellable {
        private static final HandlerList HANDLERS = new HandlerList();
        private final UUID teamId;
        private final String teamName;
        private boolean cancelled;

        public SoraTeamDisbandEvent(UUID teamId, String teamName) {
            this.teamId = teamId;
            this.teamName = teamName;
        }
        public UUID getTeamId() { return teamId; }
        public String getTeamName() { return teamName; }
        @Override public boolean isCancelled() { return cancelled; }
        @Override public void setCancelled(boolean cancel) { this.cancelled = cancel; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    public static class SoraTeamRenameEvent extends Event implements Cancellable {
        private static final HandlerList HANDLERS = new HandlerList();
        private final UUID teamId;
        private final String oldName;
        private final String newName;
        private boolean cancelled;

        public SoraTeamRenameEvent(UUID teamId, String oldName, String newName) {
            this.teamId = teamId;
            this.oldName = oldName;
            this.newName = newName;
        }
        public UUID getTeamId() { return teamId; }
        public String getOldName() { return oldName; }
        public String getNewName() { return newName; }
        @Override public boolean isCancelled() { return cancelled; }
        @Override public void setCancelled(boolean cancel) { this.cancelled = cancel; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    public static class SoraTeamLevelUpEvent extends Event {
        private static final HandlerList HANDLERS = new HandlerList();
        private final UUID teamId;
        private final String teamName;
        private final int oldLevel;
        private final int newLevel;

        public SoraTeamLevelUpEvent(UUID teamId, String teamName, int oldLevel, int newLevel) {
            this.teamId = teamId;
            this.teamName = teamName;
            this.oldLevel = oldLevel;
            this.newLevel = newLevel;
        }
        public UUID getTeamId() { return teamId; }
        public String getTeamName() { return teamName; }
        public int getOldLevel() { return oldLevel; }
        public int getNewLevel() { return newLevel; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    public static class SoraTeamContributeEvent extends Event {
        private static final HandlerList HANDLERS = new HandlerList();
        private final UUID teamId;
        private final UUID playerUuid;
        private final String resourceType;
        private final long amount;

        public SoraTeamContributeEvent(UUID teamId, UUID playerUuid, String resourceType, long amount) {
            this.teamId = teamId;
            this.playerUuid = playerUuid;
            this.resourceType = resourceType;
            this.amount = amount;
        }
        public UUID getTeamId() { return teamId; }
        public UUID getPlayerUuid() { return playerUuid; }
        public String getResourceType() { return resourceType; }
        public long getAmount() { return amount; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    public static class SoraTeamClaimEvent extends Event implements Cancellable {
        private static final HandlerList HANDLERS = new HandlerList();
        private final UUID teamId;
        private final Player actor;
        private final ChunkKey chunk;
        private final boolean claiming;
        private boolean cancelled;

        public SoraTeamClaimEvent(UUID teamId, Player actor, ChunkKey chunk, boolean claiming) {
            this.teamId = teamId;
            this.actor = actor;
            this.chunk = chunk;
            this.claiming = claiming;
        }
        public UUID getTeamId() { return teamId; }
        public Player getActor() { return actor; }
        public ChunkKey getChunk() { return chunk; }
        public boolean isClaiming() { return claiming; }
        @Override public boolean isCancelled() { return cancelled; }
        @Override public void setCancelled(boolean cancel) { this.cancelled = cancel; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    public static class SoraTeamWarEndEvent extends Event {
        private static final HandlerList HANDLERS = new HandlerList();
        private final UUID winnerTeamId;
        private final UUID loserTeamId;
        private final String mvpName;

        public SoraTeamWarEndEvent(UUID winnerTeamId, UUID loserTeamId, String mvpName) {
            this.winnerTeamId = winnerTeamId;
            this.loserTeamId = loserTeamId;
            this.mvpName = mvpName;
        }
        public UUID getWinnerTeamId() { return winnerTeamId; }
        public UUID getLoserTeamId() { return loserTeamId; }
        public String getMvpName() { return mvpName; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }
}

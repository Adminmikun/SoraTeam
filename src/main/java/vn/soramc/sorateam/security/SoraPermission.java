package vn.soramc.sorateam.security;

import org.bukkit.command.CommandSender;

/**
 * Hệ thống phân quyền 4 tầng tách biệt hoàn toàn (100% lowercase):
 * - sorateam.player.* : Người chơi thường (không bao giờ chứa quyền admin)
 * - sorateam.staff.*  : Helper/Staff chỉ xem (Read-Only)
 * - sorateam.admin.*  : Quản trị viên (/teamadmin, /bhadmin)
 * - sorateam.bypass.* : Bỏ qua giới hạn (default: false ngay cả với OP)
 */
public enum SoraPermission {
    // Tầng 1: Người chơi
    PLAYER_GUI("sorateam.player.gui"),
    PLAYER_CREATE("sorateam.player.create"),
    PLAYER_JOIN("sorateam.player.join"),
    PLAYER_LEAVE("sorateam.player.leave"),
    PLAYER_INVITE("sorateam.player.invite"),
    PLAYER_CHAT("sorateam.player.chat"),
    PLAYER_HOME("sorateam.player.home"),
    PLAYER_SETHOME("sorateam.player.sethome"),
    PLAYER_WARP("sorateam.player.warp"),
    PLAYER_SETWARP("sorateam.player.setwarp"),
    PLAYER_BANK_DEPOSIT("sorateam.player.bank.deposit"),
    PLAYER_BANK_WITHDRAW("sorateam.player.bank.withdraw"),
    PLAYER_CONTRIBUTE("sorateam.player.contribute"),
    PLAYER_VAULT("sorateam.player.vault"),
    PLAYER_CLAIM("sorateam.player.claim"),
    PLAYER_RENAME("sorateam.player.rename"),
    PLAYER_RECRUIT_BROADCAST("sorateam.player.recruit.broadcast"),
    PLAYER_WAR("sorateam.player.war"),
    PLAYER_TRIM("sorateam.player.trim"),

    // Tầng 2: Staff (Read-Only)
    STAFF_INFO("sorateam.staff.info"),
    STAFF_VAULT_VIEW("sorateam.staff.vault.view"),
    STAFF_CHATSPY("sorateam.staff.chatspy"),

    // Tầng 3: Admin
    ADMIN_USE("sorateam.admin.use"),
    ADMIN_RELOAD("sorateam.admin.reload"),
    ADMIN_MANAGE("sorateam.admin.manage"),
    ADMIN_VAULT_MODIFY("sorateam.admin.vault.modify"),
    ADMIN_MIGRATE("sorateam.admin.migrate"),

    // Tầng 4: Bypass (default: false)
    BYPASS_CLAIM("sorateam.bypass.claim"),
    BYPASS_COOLDOWN("sorateam.bypass.cooldown");

    private final String node;

    SoraPermission(String node) {
        this.node = node;
    }

    public String node() {
        return node;
    }

    public boolean has(CommandSender sender) {
        return sender != null && sender.hasPermission(this.node);
    }

    public boolean isAdminTier() {
        return node.startsWith("sorateam.admin.");
    }

    public boolean isStaffTier() {
        return node.startsWith("sorateam.staff.");
    }

    public boolean isPlayerTier() {
        return node.startsWith("sorateam.player.");
    }

    public boolean isBypassTier() {
        return node.startsWith("sorateam.bypass.");
    }
}

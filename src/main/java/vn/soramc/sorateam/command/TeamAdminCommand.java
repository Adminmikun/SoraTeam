package vn.soramc.sorateam.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import vn.soramc.sorateam.SoraTeamPlugin;
import vn.soramc.sorateam.model.LevelDefinition;
import vn.soramc.sorateam.model.MemberStats;
import vn.soramc.sorateam.model.TeamData;
import vn.soramc.sorateam.security.SoraPermission;
import vn.soramc.sorateam.util.TextUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Lệnh quản trị tách biệt hoàn toàn: /teamadmin và /bhadmin (alias /sorateamadmin).
 * Kiểm tra quyền nghiêm ngặt ở dòng đầu tiên của cả onCommand và onTabComplete:
 * - Staff (Helper): chỉ dùng được info, vault (read-only), chatspy.
 * - Admin: dùng được reload, setlevel, disband, vault (modify), migrate.
 */
public class TeamAdminCommand implements CommandExecutor, TabCompleter {

    private final SoraTeamPlugin plugin;

    public TeamAdminCommand(SoraTeamPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean hasAnyStaffOrAdminPerm(CommandSender sender) {
        return SoraPermission.ADMIN_USE.has(sender)
                || SoraPermission.STAFF_INFO.has(sender)
                || SoraPermission.STAFF_VAULT_VIEW.has(sender)
                || SoraPermission.STAFF_CHATSPY.has(sender);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!hasAnyStaffOrAdminPerm(sender)) {
            sender.sendMessage(TextUtil.color("&cBạn không có quyền sử dụng lệnh quản trị SoraTeam."));
            return true;
        }

        if (args.length == 0) {
            sendAdminHelp(sender, label);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                if (!SoraPermission.ADMIN_RELOAD.has(sender)) {
                    deny(sender);
                    return true;
                }
                plugin.reloadAllConfigs();
                sender.sendMessage(TextUtil.color("&a[SoraTeam] Đã tải lại toàn bộ cấu hình (config, levels, scoring, war, messages)."));
            }
            case "info" -> {
                if (!SoraPermission.STAFF_INFO.has(sender) && !SoraPermission.ADMIN_USE.has(sender)) {
                    deny(sender);
                    return true;
                }
                if (args.length < 2) {
                    sender.sendMessage(TextUtil.color("&eCách dùng: /" + label + " info <tên_bang>"));
                    return true;
                }
                TeamData t = plugin.getTeamManager().findTeamByName(args[1]);
                if (t == null) {
                    sender.sendMessage(TextUtil.color("&cKhông tìm thấy bang '&f" + args[1] + "&c'."));
                    return true;
                }
                LevelDefinition def = plugin.getLevelManager().getLevel(t.getLevel());
                MemberStats owner = t.getOwner();
                sender.sendMessage(TextUtil.color("&b&l[Admin Info] &f" + t.getName() + " &7(UUID: " + t.getId() + ")"));
                sender.sendMessage(TextUtil.color("&7Cấp: &eLv." + t.getLevel() + " &7| Bang Chủ: &f"
                        + (owner != null ? owner.getLastKnownName() : "N/A")));
                sender.sendMessage(TextUtil.color("&7Thành viên: &a" + t.getMembers().size() + "/" + def.maxMembers()
                        + " &7| Quỹ: &e" + TextUtil.formatMoneyExact(t.getBankBalance())
                        + " &7| Kho mở: &b" + t.getUnlockedVaultPages() + "/" + def.maxVaultPages()));
                sender.sendMessage(TextUtil.color("&7Đất Claim: &a" + t.getClaims().size() + "/" + def.maxClaims()
                        + " &7| Điểm Tổng: &b" + plugin.getScoringManager().computeOverall(t)));
            }
            case "chatspy" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(TextUtil.color("&cLệnh này chỉ dùng trong game."));
                    return true;
                }
                if (!SoraPermission.STAFF_CHATSPY.has(player)) {
                    deny(player);
                    return true;
                }
                boolean on = plugin.getTeamManager().toggleChatSpy(player.getUniqueId());
                player.sendMessage(TextUtil.color(on ? "&a[Staff] Đã BẬT ChatSpy Bang Hội." : "&e[Staff] Đã TẮT ChatSpy Bang Hội."));
            }
            case "vault" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(TextUtil.color("&cLệnh này chỉ dùng trong game."));
                    return true;
                }
                boolean canModify = SoraPermission.ADMIN_VAULT_MODIFY.has(player);
                boolean canView = SoraPermission.STAFF_VAULT_VIEW.has(player);
                if (!canModify && !canView) {
                    deny(player);
                    return true;
                }
                if (args.length < 3) {
                    player.sendMessage(TextUtil.color("&eCách dùng: /" + label + " vault <tên_bang> <trang>"));
                    return true;
                }
                TeamData t = plugin.getTeamManager().findTeamByName(args[1]);
                if (t == null) {
                    player.sendMessage(TextUtil.color("&cKhông tìm thấy bang."));
                    return true;
                }
                int page;
                try {
                    page = Integer.parseInt(args[2]);
                } catch (NumberFormatException ex) {
                    player.sendMessage(TextUtil.color("&cSố trang không hợp lệ."));
                    return true;
                }
                plugin.getVaultManager().openVault(player, t, page, !canModify, canModify);
            }
            case "setlevel" -> {
                if (!SoraPermission.ADMIN_MANAGE.has(sender)) {
                    deny(sender);
                    return true;
                }
                if (args.length < 3) {
                    sender.sendMessage(TextUtil.color("&eCách dùng: /" + label + " setlevel <tên_bang> <1-10>"));
                    return true;
                }
                TeamData t = plugin.getTeamManager().findTeamByName(args[1]);
                if (t == null) {
                    sender.sendMessage(TextUtil.color("&cKhông tìm thấy bang."));
                    return true;
                }
                int lvl;
                try {
                    lvl = Integer.parseInt(args[2]);
                } catch (NumberFormatException ex) {
                    sender.sendMessage(TextUtil.color("&cCấp độ không hợp lệ."));
                    return true;
                }
                if (lvl < 1 || lvl > plugin.getLevelManager().getMaxLevel()) {
                    sender.sendMessage(TextUtil.color("&cCấp độ phải từ 1 đến " + plugin.getLevelManager().getMaxLevel() + "."));
                    return true;
                }
                int old = t.getLevel();
                t.setLevel(lvl);
                plugin.getDatabaseManager().saveTeamAsync(t);
                plugin.getDatabaseManager().insertAuditLogAsync(t.getId(), "ADMIN", sender.getName(),
                        "SET_LEVEL", "Lv." + old + " -> Lv." + lvl, 200);
                sender.sendMessage(TextUtil.color("&aĐã đặt cấp độ bang &e" + t.getName() + " &atừ Lv." + old + " -> Lv." + lvl + "."));
            }
            case "disband" -> {
                if (!SoraPermission.ADMIN_MANAGE.has(sender)) {
                    deny(sender);
                    return true;
                }
                if (args.length < 2) {
                    sender.sendMessage(TextUtil.color("&eCách dùng: /" + label + " disband <tên_bang>"));
                    return true;
                }
                TeamData t = plugin.getTeamManager().findTeamByName(args[1]);
                if (t == null) {
                    sender.sendMessage(TextUtil.color("&cKhông tìm thấy bang."));
                    return true;
                }
                Player actor = sender instanceof Player p ? p : null;
                boolean ok = plugin.getTeamManager().disbandTeam(actor, t, true);
                if (ok) {
                    sender.sendMessage(TextUtil.color("&a[Admin] Đã cưỡng chế giải tán bang &e" + t.getName() + "&a."));
                }
            }
            case "migrate" -> {
                if (!SoraPermission.ADMIN_MIGRATE.has(sender)) {
                    deny(sender);
                    return true;
                }
                int count = plugin.getTeamManager().migrateFromClansPlus();
                sender.sendMessage(TextUtil.color("&a[Admin] Hoàn tất kiểm tra/chuyển dữ liệu: &e" + count + " &abang."));
            }
            default -> sendAdminHelp(sender, label);
        }
        return true;
    }

    private void deny(CommandSender sender) {
        sender.sendMessage(TextUtil.color("&cBạn không có quyền thực hiện thao tác quản trị này."));
    }

    private void sendAdminHelp(CommandSender sender, String label) {
        sender.sendMessage(TextUtil.color("&c&l=== SORATEAM ADMIN / STAFF (/" + label + ") ==="));
        if (SoraPermission.STAFF_INFO.has(sender) || SoraPermission.ADMIN_USE.has(sender)) {
            sender.sendMessage(TextUtil.color("&e/" + label + " info <tên_bang> &7- Xem thông tin bang"));
        }
        if (SoraPermission.STAFF_VAULT_VIEW.has(sender) || SoraPermission.ADMIN_VAULT_MODIFY.has(sender)) {
            sender.sendMessage(TextUtil.color("&e/" + label + " vault <tên_bang> <trang> &7- Xem/chỉnh Kho Bang"));
        }
        if (SoraPermission.STAFF_CHATSPY.has(sender)) {
            sender.sendMessage(TextUtil.color("&e/" + label + " chatspy &7- Bật/tắt theo dõi Chat Bang"));
        }
        if (SoraPermission.ADMIN_RELOAD.has(sender)) {
            sender.sendMessage(TextUtil.color("&c/" + label + " reload &7- Tải lại file cấu hình"));
        }
        if (SoraPermission.ADMIN_MANAGE.has(sender)) {
            sender.sendMessage(TextUtil.color("&c/" + label + " setlevel <bang> <1-10> &7- Đặt cấp bang"));
            sender.sendMessage(TextUtil.color("&c/" + label + " disband <bang> &7- Cưỡng chế giải tán bang"));
        }
        if (SoraPermission.ADMIN_MIGRATE.has(sender)) {
            sender.sendMessage(TextUtil.color("&c/" + label + " migrate &7- Nhập dữ liệu từ ClansPlus"));
        }
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        if (!hasAnyStaffOrAdminPerm(sender)) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            List<String> allowed = new ArrayList<>();
            if (SoraPermission.STAFF_INFO.has(sender) || SoraPermission.ADMIN_USE.has(sender)) allowed.add("info");
            if (SoraPermission.STAFF_VAULT_VIEW.has(sender) || SoraPermission.ADMIN_VAULT_MODIFY.has(sender)) allowed.add("vault");
            if (SoraPermission.STAFF_CHATSPY.has(sender)) allowed.add("chatspy");
            if (SoraPermission.ADMIN_RELOAD.has(sender)) allowed.add("reload");
            if (SoraPermission.ADMIN_MANAGE.has(sender)) {
                allowed.add("setlevel");
                allowed.add("disband");
            }
            if (SoraPermission.ADMIN_MIGRATE.has(sender)) allowed.add("migrate");
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return allowed.stream().filter(s -> s.startsWith(prefix)).collect(Collectors.toList());
        }
        if (args.length == 2 && List.of("info", "vault", "setlevel", "disband").contains(args[0].toLowerCase(Locale.ROOT))) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return plugin.getTeamManager().getAllTeams().stream()
                    .map(TeamData::getName)
                    .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }
}

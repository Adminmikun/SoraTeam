package vn.soramc.sorateam.command;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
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
import vn.soramc.sorateam.model.ScoreAxis;
import vn.soramc.sorateam.model.TeamData;
import vn.soramc.sorateam.model.TeamRank;
import vn.soramc.sorateam.security.SoraPermission;
import vn.soramc.sorateam.util.TextUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Lệnh người chơi: /team và /banghoi (alias /bh, /sorateam).
 * TUYỆT ĐỐI KHÔNG chứa bất kỳ lệnh admin/staff nào.
 */
public class TeamCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = Arrays.asList(
            "tao", "create",
            "chat", "c",
            "moi", "invite",
            "vao", "join", "vaonhanh",
            "roi", "leave",
            "kick", "duoi",
            "home", "sethome",
            "warp", "setwarp", "delwarp",
            "bank", "nangcap", "upgrade",
            "kho", "vault",
            "claim", "unclaim", "map",
            "nhiemvu", "quest",
            "giap", "trim",
            "doiten", "rename",
            "chieumo", "recruit",
            "dongminh", "ally",
            "top", "info", "giaitan", "disband", "help"
    );

    private final SoraTeamPlugin plugin;

    public TeamCommand(SoraTeamPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(TextUtil.color("&cLệnh này chỉ dành cho người chơi. Admin dùng /teamadmin hoặc /bhadmin."));
            return true;
        }
        if (!SoraPermission.PLAYER_GUI.has(player)) {
            plugin.getTeamManager().msg(player, "&cBạn không có quyền sử dụng Bang Hội.");
            return true;
        }

        if (args.length == 0) {
            plugin.getMenuManager().openMain(player);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        TeamData team = plugin.getTeamManager().getPlayerTeam(player.getUniqueId());

        switch (sub) {
            case "help", "?" -> sendHelp(player, label);
            case "tao", "create" -> {
                if (args.length < 2) {
                    plugin.getTeamManager().msg(player, "&eCách dùng: /" + label + " tao <tên_bang>");
                    return true;
                }
                plugin.getTeamManager().createTeam(player, args[1]);
            }
            case "vaonhanh", "quickjoin" -> plugin.getTeamManager().quickJoin(player);
            case "vao", "join", "accept" -> {
                if (args.length < 2) {
                    plugin.getTeamManager().msg(player, "&eCách dùng: /" + label + " vao <tên_bang>");
                    return true;
                }
                TeamData target = plugin.getTeamManager().findTeamByName(args[1]);
                if (target == null) {
                    plugin.getTeamManager().msg(player, "&cKhông tìm thấy Bang Hội '&f" + args[1] + "&c'.");
                    return true;
                }
                if (target.getPendingInvites().containsKey(player.getUniqueId())) {
                    plugin.getTeamManager().acceptInvite(player, target);
                } else {
                    plugin.getTeamManager().requestJoinOrAutoJoin(player, target);
                }
            }
            case "top" -> {
                ScoreAxis axis = ScoreAxis.OVERALL;
                if (args.length >= 2) {
                    axis = switch (args[1].toLowerCase(Locale.ROOT)) {
                        case "build", "xaydung", "building" -> ScoreAxis.BUILDING;
                        case "farm", "nongnghiep", "farming" -> ScoreAxis.FARMING;
                        case "econ", "kinhte", "economy" -> ScoreAxis.ECONOMY;
                        case "war", "chien", "teamchien" -> ScoreAxis.WAR;
                        default -> ScoreAxis.OVERALL;
                    };
                }
                plugin.getMenuManager().openLeaderboardMenu(player, axis);
            }
            case "info" -> {
                TeamData target = args.length >= 2 ? plugin.getTeamManager().findTeamByName(args[1]) : team;
                if (target == null) {
                    plugin.getTeamManager().msg(player, "&cKhông tìm thấy Bang Hội.");
                    return true;
                }
                sendTeamInfo(player, target);
            }
            case "chat", "c" -> {
                if (!requireTeam(player, team)) return true;
                if (!SoraPermission.PLAYER_CHAT.has(player)) {
                    plugin.getTeamManager().msg(player, "&cBạn không có quyền Chat Bang.");
                    return true;
                }
                if (args.length == 1) {
                    boolean on = plugin.getTeamManager().toggleTeamChat(player.getUniqueId());
                    plugin.getTeamManager().msg(player, on ? "&aĐã BẬT chế độ Chat Bang." : "&eĐã TẮT chế độ Chat Bang.");
                } else {
                    String body = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                    MemberStats ms = team.getMembers().get(player.getUniqueId());
                    String rankTag = ms != null ? ms.getRank().displayName() : "";
                    Component formatted = TextUtil.color("&8[&bChat Bang&8] &e" + rankTag + " &f" + player.getName() + "&8: ")
                            .append(Component.text(body, NamedTextColor.WHITE));
                    Component spyFormatted = TextUtil.color("&8[&7Spy&8] &8[&b" + team.getName() + "&8] &f" + player.getName() + "&8: ")
                            .append(Component.text(body, NamedTextColor.GRAY));
                    for (var uid : team.getMembers().keySet()) {
                        Player mem = Bukkit.getPlayer(uid);
                        if (mem != null) mem.sendMessage(formatted);
                    }
                    for (var spyId : plugin.getTeamManager().getChatSpyUsers()) {
                        if (team.isMember(spyId)) continue;
                        Player spy = Bukkit.getPlayer(spyId);
                        if (spy != null && SoraPermission.STAFF_CHATSPY.has(spy)) {
                            spy.sendMessage(spyFormatted);
                        }
                    }
                }
            }
            case "moi", "invite" -> {
                if (!requireTeam(player, team)) return true;
                if (args.length < 2) {
                    plugin.getTeamManager().msg(player, "&eCách dùng: /" + label + " moi <người_chơi>");
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    plugin.getTeamManager().msg(player, "&cNgười chơi này không online.");
                    return true;
                }
                plugin.getTeamManager().invitePlayer(player, team, target);
            }
            case "roi", "leave" -> {
                if (!requireTeam(player, team)) return true;
                plugin.getTeamManager().leaveTeam(player);
            }
            case "kick", "duoi" -> {
                if (!requireTeam(player, team)) return true;
                if (args.length < 2) {
                    plugin.getTeamManager().msg(player, "&eCách dùng: /" + label + " kick <tên_thành_viên>");
                    return true;
                }
                MemberStats found = findMemberByName(team, args[1]);
                if (found == null) {
                    plugin.getTeamManager().msg(player, "&cKhông tìm thấy thành viên '&f" + args[1] + "&c' trong bang.");
                    return true;
                }
                plugin.getTeamManager().kickMember(player, team, found.getUuid());
            }
            case "home" -> {
                if (!requireTeam(player, team)) return true;
                if (!SoraPermission.PLAYER_HOME.has(player)) {
                    plugin.getTeamManager().msg(player, "&cBạn không có quyền về Home Bang.");
                    return true;
                }
                LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
                if (!def.unlockHome()) {
                    plugin.getTeamManager().msg(player, "&cTính năng Home Bang mở khóa từ &eLv.2&c!");
                    return true;
                }
                if (plugin.getWarManager().isPlayerInActiveWar(player.getUniqueId())) {
                    plugin.getTeamManager().msg(player, "&cKhông thể dùng Home Bang khi đang trong Team Chiến!");
                    return true;
                }
                Location home = team.getHomeLocation();
                if (home == null || home.getWorld() == null) {
                    plugin.getTeamManager().msg(player, "&cBang chưa đặt Home. Phó Bang trở lên dùng /" + label + " sethome.");
                    return true;
                }
                player.teleportAsync(home).thenAccept(ok -> {
                    if (ok) plugin.getTeamManager().msg(player, "&aĐã dịch chuyển về Home Bang!");
                });
            }
            case "sethome" -> {
                if (!requireTeam(player, team)) return true;
                if (!SoraPermission.PLAYER_SETHOME.has(player)) {
                    plugin.getTeamManager().msg(player, "&cBạn không có quyền đặt Home Bang.");
                    return true;
                }
                LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
                if (!def.unlockHome()) {
                    plugin.getTeamManager().msg(player, "&cTính năng Home Bang mở khóa từ &eLv.2&c!");
                    return true;
                }
                MemberStats ms = team.getMembers().get(player.getUniqueId());
                if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
                    plugin.getTeamManager().msg(player, "&cChỉ Phó Bang trở lên mới được đặt Home Bang.");
                    return true;
                }
                team.setHomeLocation(player.getLocation().clone());
                plugin.getDatabaseManager().saveTeamAsync(team);
                plugin.getTeamManager().msg(player, "&aĐã cập nhật Home Bang tại vị trí hiện tại!");
            }
            case "warp" -> {
                if (!requireTeam(player, team)) return true;
                if (!SoraPermission.PLAYER_WARP.has(player)) {
                    plugin.getTeamManager().msg(player, "&cBạn không có quyền dùng Warp Bang.");
                    return true;
                }
                LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
                if (def.maxWarps() <= 0) {
                    plugin.getTeamManager().msg(player, "&cWarp Bang mở khóa từ &eLv.3&c!");
                    return true;
                }
                if (plugin.getWarManager().isPlayerInActiveWar(player.getUniqueId())) {
                    plugin.getTeamManager().msg(player, "&cKhông thể dùng Warp Bang trong Team Chiến!");
                    return true;
                }
                if (args.length < 2) {
                    String list = team.getWarps().isEmpty() ? "(chưa có)" : String.join(", ", team.getWarps().keySet());
                    plugin.getTeamManager().msg(player, "&eDanh sách Warp Bang: &f" + list);
                    return true;
                }
                Location loc = team.getWarps().get(args[1].toLowerCase(Locale.ROOT));
                if (loc == null || loc.getWorld() == null) {
                    plugin.getTeamManager().msg(player, "&cKhông tìm thấy warp '&f" + args[1] + "&c'.");
                    return true;
                }
                player.teleportAsync(loc).thenAccept(ok -> {
                    if (ok) plugin.getTeamManager().msg(player, "&aĐã dịch chuyển đến warp &e" + args[1] + "&a!");
                });
            }
            case "setwarp" -> {
                if (!requireTeam(player, team)) return true;
                if (!SoraPermission.PLAYER_SETWARP.has(player)) {
                    plugin.getTeamManager().msg(player, "&cBạn không có quyền đặt Warp Bang.");
                    return true;
                }
                LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
                if (def.maxWarps() <= 0) {
                    plugin.getTeamManager().msg(player, "&cWarp Bang mở khóa từ &eLv.3&c!");
                    return true;
                }
                MemberStats ms = team.getMembers().get(player.getUniqueId());
                if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
                    plugin.getTeamManager().msg(player, "&cChỉ Phó Bang trở lên mới được đặt Warp.");
                    return true;
                }
                if (args.length < 2) {
                    plugin.getTeamManager().msg(player, "&eCách dùng: /" + label + " setwarp <tên_warp>");
                    return true;
                }
                String wName = args[1].toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "");
                if (wName.isEmpty() || wName.length() > 16) {
                    plugin.getTeamManager().msg(player, "&cTên warp chỉ gồm chữ/số/gạch dưới (1-16 ký tự).");
                    return true;
                }
                if (!team.getWarps().containsKey(wName) && team.getWarps().size() >= def.maxWarps()) {
                    plugin.getTeamManager().msg(player, "&cBang đã đạt giới hạn &e" + def.maxWarps() + " warp&c ở cấp hiện tại.");
                    return true;
                }
                Location clone = player.getLocation().clone();
                team.getWarps().put(wName, clone);
                plugin.getDatabaseManager().saveWarpAsync(team.getId(), wName, clone);
                plugin.getTeamManager().msg(player, "&aĐã đặt Warp Bang &e" + wName + "&a!");
            }
            case "delwarp" -> {
                if (!requireTeam(player, team)) return true;
                MemberStats ms = team.getMembers().get(player.getUniqueId());
                if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
                    plugin.getTeamManager().msg(player, "&cChỉ Phó Bang trở lên mới được xóa Warp.");
                    return true;
                }
                if (args.length < 2) {
                    plugin.getTeamManager().msg(player, "&eCách dùng: /" + label + " delwarp <tên_warp>");
                    return true;
                }
                String wName = args[1].toLowerCase(Locale.ROOT);
                if (team.getWarps().remove(wName) != null) {
                    plugin.getDatabaseManager().deleteWarpAsync(team.getId(), wName);
                    plugin.getTeamManager().msg(player, "&aĐã xóa Warp Bang &e" + wName + "&a.");
                } else {
                    plugin.getTeamManager().msg(player, "&cKhông tìm thấy warp '&f" + wName + "&c'.");
                }
            }
            case "bank", "nangcap", "upgrade" -> {
                if (!requireTeam(player, team)) return true;
                if (args.length >= 3 && (args[1].equalsIgnoreCase("nap") || args[1].equalsIgnoreCase("deposit"))) {
                    try {
                        double amt = Double.parseDouble(args[2]);
                        plugin.getTeamManager().depositBank(player, team, amt);
                    } catch (NumberFormatException ex) {
                        plugin.getTeamManager().msg(player, "&cSố tiền không hợp lệ.");
                    }
                    return true;
                }
                if (args.length >= 3 && (args[1].equalsIgnoreCase("rut") || args[1].equalsIgnoreCase("withdraw"))) {
                    try {
                        double amt = Double.parseDouble(args[2]);
                        plugin.getTeamManager().withdrawBank(player, team, amt);
                    } catch (NumberFormatException ex) {
                        plugin.getTeamManager().msg(player, "&cSố tiền không hợp lệ.");
                    }
                    return true;
                }
                plugin.getMenuManager().openUpgradeAndBankMenu(player, team);
            }
            case "kho", "vault" -> {
                if (!requireTeam(player, team)) return true;
                LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
                if (def.maxVaultPages() <= 0 && team.getUnlockedVaultPages() <= 0) {
                    plugin.getTeamManager().msg(player, "&cKho Bang Chung (PV) chỉ mở khóa từ &eLv.6&c!");
                    return true;
                }
                if (args.length >= 2) {
                    try {
                        int page = Integer.parseInt(args[1]);
                        plugin.getVaultManager().openVault(player, team, page, false, false);
                        return true;
                    } catch (NumberFormatException ignored) {}
                }
                plugin.getMenuManager().openVaultSelectMenu(player, team);
            }
            case "claim" -> {
                if (!requireTeam(player, team)) return true;
                plugin.getClaimManager().claimChunk(player, team, player.getLocation().getChunk());
            }
            case "unclaim" -> {
                if (!requireTeam(player, team)) return true;
                plugin.getClaimManager().unclaimChunk(player, team,
                        vn.soramc.sorateam.model.ChunkKey.of(player.getLocation().getChunk()));
            }
            case "map" -> {
                if (!requireTeam(player, team)) return true;
                plugin.getMenuManager().openClaimMapMenu(player, team);
            }
            case "nhiemvu", "quest" -> {
                if (!requireTeam(player, team)) return true;
                plugin.getMenuManager().openQuestMenu(player, team);
            }
            case "giap", "trim" -> {
                if (!requireTeam(player, team)) return true;
                plugin.getMenuManager().openArmorTrimMenu(player, team);
            }
            case "doiten", "rename" -> {
                if (!requireTeam(player, team)) return true;
                if (args.length < 2) {
                    plugin.getTeamManager().msg(player, "&eCách dùng: /" + label + " doiten <tên_mới> (Phí 500,000$)");
                    return true;
                }
                MemberStats ownerCheck = team.getMembers().get(player.getUniqueId());
                if (ownerCheck == null || ownerCheck.getRank() != TeamRank.OWNER) {
                    plugin.getTeamManager().msg(player, "&cChỉ Chủ Bang mới có thể đổi tên bang.");
                    return true;
                }
                String cleanTitleName = TextUtil.stripAllColors(args[1]);
                double renameCost = plugin.getConfig().getDouble("team.rename-cost-money", 500_000.0);
                plugin.getMenuManager().openConfirmMenu(player,
                        "&eĐổi tên -> " + cleanTitleName + " (" + TextUtil.formatMoney(renameCost) + "$)",
                        () -> plugin.getTeamManager().renameTeam(player, team, args[1]),
                        () -> plugin.getMenuManager().openDashboard(player, team));
            }
            case "chieumo", "recruit" -> {
                if (!requireTeam(player, team)) return true;
                if (args.length >= 2 && args[1].equalsIgnoreCase("loa")) {
                    plugin.getTeamManager().broadcastRecruitment(player, team);
                } else {
                    plugin.getMenuManager().openRecruitmentMenu(player, team);
                }
            }
            case "dongminh", "ally" -> {
                if (!requireTeam(player, team)) return true;
                handleAlly(player, team, args, label);
            }
            case "giaitan", "disband" -> {
                if (!requireTeam(player, team)) return true;
                MemberStats ownerCheck = team.getMembers().get(player.getUniqueId());
                if (ownerCheck == null || ownerCheck.getRank() != TeamRank.OWNER) {
                    plugin.getTeamManager().msg(player, "&cChỉ Chủ Bang mới có thể giải tán bang.");
                    return true;
                }
                plugin.getMenuManager().openConfirmMenu(player,
                        "&cXác nhận Giải Tán Bang?",
                        () -> plugin.getTeamManager().disbandTeam(player, team, false),
                        () -> plugin.getMenuManager().openDashboard(player, team));
            }
            default -> {
                plugin.getTeamManager().msg(player, "&cLệnh không hợp lệ. Gõ &e/" + label + " help &choặc &e/" + label + " &cđể mở GUI.");
            }
        }
        return true;
    }

    private void handleAlly(Player player, TeamData team, String[] args, String label) {
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        if (def.maxAllies() <= 0) {
            plugin.getTeamManager().msg(player, "&cTính năng Đồng Minh mở khóa từ &eLv.4&c!");
            return;
        }
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
            plugin.getTeamManager().msg(player, "&cChỉ Phó Bang trở lên mới quản lý Đồng Minh.");
            return;
        }
        if (args.length < 3) {
            plugin.getTeamManager().msg(player, "&eCách dùng: /" + label + " dongminh <moi|chapnhan|huy> <tên_bang>");
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        TeamData other = plugin.getTeamManager().findTeamByName(args[2]);
        if (other == null || other.getId().equals(team.getId())) {
            plugin.getTeamManager().msg(player, "&cKhông tìm thấy bang mục tiêu hợp lệ.");
            return;
        }
        switch (action) {
            case "moi", "add" -> {
                if (team.getAllies().size() >= def.maxAllies()) {
                    plugin.getTeamManager().msg(player, "&cBang đã đạt giới hạn " + def.maxAllies() + " đồng minh.");
                    return;
                }
                if (team.getAllies().contains(other.getId())) {
                    plugin.getTeamManager().msg(player, "&eHai bang đã là đồng minh.");
                    return;
                }
                other.getAllyRequests().add(team.getId());
                plugin.getTeamManager().msg(player, "&aĐã gửi lời mời đồng minh tới &e" + other.getName() + "&a.");
                plugin.getTeamManager().notifyOfficers(other,
                        "&eBang &b" + team.getName() + " &emuốn kết đồng minh! Gõ &a/" + label + " dongminh chapnhan " + team.getName());
            }
            case "chapnhan", "accept" -> {
                if (!team.getAllyRequests().remove(other.getId())) {
                    plugin.getTeamManager().msg(player, "&cKhông có lời mời đồng minh từ bang này.");
                    return;
                }
                LevelDefinition otherDef = plugin.getLevelManager().getLevel(other.getLevel());
                if (team.getAllies().size() >= def.maxAllies() || other.getAllies().size() >= otherDef.maxAllies()) {
                    plugin.getTeamManager().msg(player, "&cMột trong hai bang đã đầy giới hạn đồng minh.");
                    return;
                }
                team.getAllies().add(other.getId());
                other.getAllies().add(team.getId());
                plugin.getDatabaseManager().saveAllyPairAsync(team.getId(), other.getId(), true);
                plugin.getTeamManager().broadcastTeam(team, "&aBang ta đã trở thành đồng minh với &e" + other.getName() + "&a!");
                plugin.getTeamManager().broadcastTeam(other, "&aBang ta đã trở thành đồng minh với &e" + team.getName() + "&a!");
            }
            case "huy", "remove" -> {
                if (team.getAllies().remove(other.getId())) {
                    other.getAllies().remove(team.getId());
                    plugin.getDatabaseManager().saveAllyPairAsync(team.getId(), other.getId(), false);
                    plugin.getTeamManager().broadcastTeam(team, "&eĐã hủy đồng minh với &f" + other.getName() + "&e.");
                    plugin.getTeamManager().broadcastTeam(other, "&eBang &f" + team.getName() + " &eđã hủy đồng minh.");
                } else {
                    plugin.getTeamManager().msg(player, "&cHai bang không phải đồng minh.");
                }
            }
            default -> plugin.getTeamManager().msg(player, "&eCách dùng: /" + label + " dongminh <moi|chapnhan|huy> <tên_bang>");
        }
    }

    private void sendTeamInfo(Player p, TeamData t) {
        LevelDefinition def = plugin.getLevelManager().getLevel(t.getLevel());
        MemberStats owner = t.getOwner();
        p.sendMessage(TextUtil.color("&8&m--------------------------------"));
        p.sendMessage(TextUtil.color("&b&lBang Hội: &f" + t.getName() + " &7(Lv." + t.getLevel() + ")"));
        p.sendMessage(TextUtil.color("&7Bang Chủ: &e" + (owner != null ? owner.getLastKnownName() : "N/A")));
        p.sendMessage(TextUtil.color("&7Thành viên: &a" + t.getMembers().size() + "/" + def.maxMembers()
                + " &7(Online: &a" + plugin.getTeamManager().countOnlineMembers(t) + "&7)"));
        p.sendMessage(TextUtil.color("&7Quỹ Bang: &e" + TextUtil.formatMoney(t.getBankBalance())
                + " &7| Đất Bang: &a" + t.getClaims().size() + "/" + def.maxClaims()));
        p.sendMessage(TextUtil.color("&7Chiến tích War: &a" + t.getWarWins() + "W &7/ &c" + t.getWarLosses() + "L"
                + " &7| Điểm Tổng: &b" + plugin.getScoringManager().computeOverall(t)));
        p.sendMessage(TextUtil.color("&7Khẩu hiệu: &f" + t.getSlogan()));
        p.sendMessage(TextUtil.color("&8&m--------------------------------"));
    }

    private void sendHelp(Player p, String label) {
        p.sendMessage(TextUtil.color("&b&l=== HƯỚNG DẪN SORATEAM (/" + label + ") ==="));
        p.sendMessage(TextUtil.color("&e/" + label + " &7- Mở GUI Bang Hội (hỗ trợ cả Java & Bedrock)"));
        p.sendMessage(TextUtil.color("&e/" + label + " tao <tên> &7- Tạo bang mới (1,000,000$)"));
        p.sendMessage(TextUtil.color("&e/" + label + " vao <tên> &7| &e/" + label + " vaonhanh &7- Xin vào / vào nhanh"));
        p.sendMessage(TextUtil.color("&e/" + label + " chat [tin] &7- Bật/tắt hoặc nhắn Chat Bang"));
        p.sendMessage(TextUtil.color("&e/" + label + " home &7| &esethome &7| &ewarp &7| &ekho &7| &eclaim &7| &emap"));
        p.sendMessage(TextUtil.color("&e/" + label + " bank <nap|rut> <tiền> &7| &enangcap &7| &enhiemvu &7| &egiap"));
        p.sendMessage(TextUtil.color("&e/teamchien &7- Hàng chờ ghép trận Team Chiến PvP"));
    }

    private boolean requireTeam(Player p, TeamData t) {
        if (t == null) {
            plugin.getTeamManager().msg(p, "&cBạn chưa tham gia Bang Hội nào. Gõ &e/team &cđể tạo hoặc tìm bang!");
            return false;
        }
        return true;
    }

    private MemberStats findMemberByName(TeamData team, String name) {
        for (MemberStats ms : team.getMembers().values()) {
            if (ms.getLastKnownName().equalsIgnoreCase(name)) return ms;
        }
        return null;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        if (!(sender instanceof Player p) || !SoraPermission.PLAYER_GUI.has(p)) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(prefix)).collect(Collectors.toList());
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            if (sub.equals("vao") || sub.equals("join") || sub.equals("info")) {
                return plugin.getTeamManager().getAllTeams().stream()
                        .map(TeamData::getName)
                        .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix))
                        .collect(Collectors.toList());
            }
            if (sub.equals("top")) {
                return List.of("overall", "building", "farming", "economy", "war").stream()
                        .filter(s -> s.startsWith(prefix)).collect(Collectors.toList());
            }
            if (sub.equals("dongminh") || sub.equals("ally")) {
                return List.of("moi", "chapnhan", "huy").stream()
                        .filter(s -> s.startsWith(prefix)).collect(Collectors.toList());
            }
            if (sub.equals("bank")) {
                return List.of("nap", "rut").stream()
                        .filter(s -> s.startsWith(prefix)).collect(Collectors.toList());
            }
            if (sub.equals("moi") || sub.equals("invite")) {
                return Bukkit.getOnlinePlayers().stream()
                        .map(Player::getName)
                        .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix))
                        .collect(Collectors.toList());
            }
        }
        return new ArrayList<>();
    }
}

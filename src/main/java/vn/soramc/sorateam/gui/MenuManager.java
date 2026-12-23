package vn.soramc.sorateam.gui;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import vn.soramc.sorateam.SoraTeamPlugin;
import vn.soramc.sorateam.manager.WarManager;
import vn.soramc.sorateam.api.SoraTeamAPI;
import vn.soramc.sorateam.model.*;
import vn.soramc.sorateam.security.SoraPermission;
import vn.soramc.sorateam.util.ItemUtil;
import vn.soramc.sorateam.util.TextUtil;

import java.util.*;

/**
 * Quản lý toàn bộ GUI SoraTeam:
 * - Chặn triệt để InventoryClickEvent (cả player inventory, shift-click, double-click, number-key) & InventoryDragEvent.
 * - Hiển thị động: nút tính năng chỉ hiện khi Bang đã đạt cấp mở khóa và người chơi đủ quyền.
 */
public class MenuManager implements Listener {
    private final SoraTeamPlugin plugin;

    public MenuManager(SoraTeamPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof SoraMenuHolder holder)) return;
        // Chặn tuyệt đối mọi thao tác click kể cả Shift-Click từ túi đồ người chơi
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getClickedInventory() == null || !event.getClickedInventory().equals(event.getView().getTopInventory())) {
            return;
        }
        holder.handleClick(event.getSlot(), player);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof SoraMenuHolder) {
            event.setCancelled(true);
        }
    }

    public void openMain(Player player) {
        if (!SoraPermission.PLAYER_GUI.has(player)) {
            plugin.getTeamManager().msg(player, "&cBạn không có quyền mở GUI Bang Hội.");
            return;
        }
        TeamData team = plugin.getTeamManager().getPlayerTeam(player.getUniqueId());
        if (team == null) {
            openNoTeamMenu(player);
        } else {
            openDashboard(player, team);
        }
    }

    // ==================== 1. MENU CHƯA CÓ BANG (27 SLOT) ====================

    public void openNoTeamMenu(Player player) {
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8SoraTeam &7- &bBang Hội");
        double createCost = plugin.getConfig().getDouble("team.create-cost-money", 1_000_000.0);

        menu.setButton(10, ItemUtil.button(Material.EMERALD, "&a&lTạo Bang Mới", List.of(
                "&7Chi phí: &e" + TextUtil.formatMoneyExact(createCost) + "$",
                "&7Khởi đầu Cấp 1 với Chat Bang & Tuyển quân.",
                "",
                "&a▸ Bấm để nhập tên bang"
        )), p -> plugin.getChatPromptManager().prompt(p,
                "Nhập tên Bang Hội mới (3-16 ký tự, không dấu cách):",
                name -> plugin.getTeamManager().createTeam(p, name)));

        menu.setButton(12, ItemUtil.button(Material.FIREWORK_ROCKET, "&b&lVào Nhanh (Quick Join)", List.of(
                "&7Tự động gia nhập bang đang bật",
                "&eTự động duyệt &7và còn chỗ trống.",
                "",
                "&a▸ Bấm để vào ngay"
        )), p -> {
            p.closeInventory();
            plugin.getTeamManager().quickJoin(p);
        });

        menu.setButton(14, ItemUtil.button(Material.COMPASS, "&e&lDanh Sách Bang Tuyển Quân", List.of(
                "&7Xem các bang đang tuyển thành viên",
                "&7và bấm xin gia nhập trực tiếp.",
                "",
                "&a▸ Bấm để xem danh sách"
        )), this::openBrowseTeamsMenu);

        long inviteCount = plugin.getTeamManager().getAllTeams().stream()
                .filter(t -> {
                    Long exp = t.getPendingInvites().get(player.getUniqueId());
                    return exp != null && exp > System.currentTimeMillis();
                }).count();
        menu.setButton(16, ItemUtil.button(Material.WRITABLE_BOOK, "&d&lHộp Thư Lời Mời &7(" + inviteCount + ")", List.of(
                "&7Xem và chấp nhận lời mời vào bang.",
                "",
                "&a▸ Bấm để mở hộp thư"
        )), this::openInvitesMenu);

        menu.setButton(22, ItemUtil.button(Material.GOLDEN_HELMET, "&6&lBảng Xếp Hạng Đua Top", List.of(
                "&7Top Tổng Hợp, Xây Dựng, Chăn Nuôi, Kinh Tế & Chiến.",
                "",
                "&a▸ Bấm để xem bảng xếp hạng"
        )), p -> openLeaderboardMenu(p, ScoreAxis.OVERALL));

        player.openInventory(menu.getInventory());
    }

    // ==================== 2. DASHBOARD BANG CHÍNH (54 SLOT - HIỂN THỊ ĐỘNG) ====================

    public void openDashboard(Player player, TeamData team) {
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        MemberStats self = team.getMembers().get(player.getUniqueId());
        if (self == null) {
            openNoTeamMenu(player);
            return;
        }
        boolean isOfficer = self.getRank().isAtLeast(TeamRank.ADMIN);
        SoraMenuHolder menu = new SoraMenuHolder(54, "&8Bang &b" + team.getName() + " &8(Lv." + team.getLevel() + ")");

        // Slot 4: Thông tin Bang
        menu.setButton(4, ItemUtil.button(Material.NETHER_STAR, "&b&l" + team.getName() + " &8- " + def.name(), List.of(
                "&7Chức vụ của bạn: &e" + self.getRank().displayName(),
                "&7Sĩ số: &a" + team.getMembers().size() + " &8/ &f" + def.maxMembers()
                        + " &7(Online: &a" + plugin.getTeamManager().countOnlineMembers(team) + "&7)",
                "&7Quỹ Bang: &e" + TextUtil.formatMoneyExact(team.getBankBalance()) + "$",
                "",
                "&fĐiểm Xây Dựng: &a" + team.getBuildingScore(),
                "&fĐiểm Chăn Nuôi: &a" + team.getFarmingScore(),
                "&fĐiểm Kinh Tế: &e" + team.getEconomyScore(),
                "&fĐiểm Team Chiến: &c" + team.getWarScore() + " &7(" + team.getWarWins() + "W/" + team.getWarLosses() + "L)"
        )), null);

        // Slot 19: Thành viên (Đầu Player -> Hồ sơ & Kick)
        menu.setButton(19, ItemUtil.button(Material.PLAYER_HEAD, "&a&lThành Viên &7(" + team.getMembers().size() + "/" + def.maxMembers() + ")", List.of(
                "&7Bấm vào đầu từng thành viên để xem",
                "&7giờ online, kill, money/coin góp và quản lý.",
                "",
                "&a▸ Bấm để mở danh sách"
        )), p -> openMemberListMenu(p, team));

        // Slot 20: Chat Bang toggle
        boolean chatOn = plugin.getTeamManager().isTeamChatEnabled(player.getUniqueId());
        menu.setButton(20, ItemUtil.button(Material.PAPER, "&e&lChat Bang: " + (chatOn ? "&aBẬT" : "&cTẮT"), List.of(
                "&7Bật/tắt chế độ nói chuyện riêng trong bang.",
                "&7Hoặc gõ nhanh: &f/team chat &7| &f/banghoi chat",
                "",
                "&a▸ Bấm để bật/tắt"
        )), p -> {
            boolean state = plugin.getTeamManager().toggleTeamChat(p.getUniqueId());
            plugin.getTeamManager().msg(p, "Chat Bang: " + (state ? "&aBẬT" : "&cTẮT"));
            openDashboard(p, team);
        });

        // Slot 21: Nhà Bang (CHỈ HIỆN KHI ĐẠT LV.2)
        if (def.unlockHome()) {
            menu.setButton(21, ItemUtil.button(Material.RED_BED, "&b&lNhà Bang (Home)", List.of(
                    "&7Dịch chuyển về điểm tập trung của bang.",
                    isOfficer ? "&7(Chủ/Phó bang có thể đặt lại Home)" : "&7",
                    "",
                    "&a▸ Bấm để mở menu Home"
            )), p -> openHomeMenu(p, team));
        }

        // Slot 22: Nhiệm Vụ Bang (CHỈ HIỆN KHI ĐẠT LV.2)
        if (def.unlockQuests()) {
            menu.setButton(22, ItemUtil.button(Material.BOOK, "&e&lNhiệm Vụ Bang", List.of(
                    "&7Làm nhiệm vụ hàng ngày & hàng tuần cùng bang",
                    "&7để nhận Quỹ Bang và Điểm Đua Top (reset 00:00 VN).",
                    "",
                    "&a▸ Bấm để xem nhiệm vụ"
            )), p -> openQuestMenu(p, team));
        }

        // Slot 23: Kho Bang PV Chung (CHỈ HIỆN KHI ĐẠT LV.6)
        if (def.unlockVault()) {
            menu.setButton(23, ItemUtil.button(Material.CHEST, "&6&lKho Bang (PV Chung)", List.of(
                    "&7Trang đã mở: &e" + team.getUnlockedVaultPages() + " &8/ &f" + def.maxVaultPages(),
                    "&7Mỗi trang 54 ô thuần chống dupe.",
                    "",
                    "&a▸ Bấm để chọn trang Kho"
            )), p -> openVaultSelectMenu(p, team));
        }

        // Slot 25: Quỹ & Nâng Cấp Bang (Luôn hiện)
        menu.setButton(25, ItemUtil.button(Material.GOLD_INGOT, "&6&lQuỹ & Nâng Cấp Bang", List.of(
                "&7Quỹ hiện có: &e" + TextUtil.formatMoneyExact(team.getBankBalance()) + "$",
                "&7Cống hiến Money, Coin, Đồ ăn, Công cụ",
                "&7để lên cấp và mở khóa quyền lợi mới.",
                "",
                "&a▸ Bấm để mở"
        )), p -> openUpgradeAndBankMenu(p, team));

        // Slot 28: Warp Bang (CHỈ HIỆN KHI ĐẠT LV.3)
        if (def.unlockWarp()) {
            menu.setButton(28, ItemUtil.button(Material.ENDER_PEARL, "&d&lWarp Bang &7(" + team.getWarps().size() + "/" + def.maxWarps() + ")", List.of(
                    "&7Các điểm dịch chuyển chung của bang.",
                    "",
                    "&a▸ Bấm để mở danh sách Warp"
            )), p -> openWarpMenu(p, team));
        }

        // Slot 29: Đất Bang - Team Claim (CHỈ HIỆN KHI ĐẠT LV.3)
        if (def.unlockClaim()) {
            menu.setButton(29, ItemUtil.button(Material.GRASS_BLOCK, "&a&lĐất Bang (Team Claim) &7(" + team.getClaims().size() + "/" + def.maxClaims() + ")", List.of(
                    "&7Bản đồ Chunk 5x5 trực quan 1 chạm.",
                    "&7Chống đè claim GriefPrevention.",
                    "",
                    "&a▸ Bấm để mở bản đồ Đất Bang"
            )), p -> openClaimMapMenu(p, team));
        }

        // Slot 30: Liên Minh (CHỈ HIỆN KHI ĐẠT LV.4)
        if (def.unlockAlly()) {
            menu.setButton(30, ItemUtil.button(Material.SHIELD, "&b&lLiên Minh &7(" + team.getAllies().size() + "/" + def.maxAllies() + ")", List.of(
                    "&7Quản lý bang đồng minh (tắt sát thương lẫn nhau).",
                    "",
                    "&a▸ Bấm để xem Liên Minh"
            )), p -> openAllyMenu(p, team));
        }

        // Slot 32: Team Chiến & Lịch Sử Chiến (Luôn hiện)
        menu.setButton(32, ItemUtil.button(Material.DIAMOND_SWORD, "&c&lTeam Chiến & Lịch Sử", List.of(
                "&7Trạng thái: &e" + plugin.getWarManager().getStatusLabel(team.getId()),
                "&7Thành tích: &a" + team.getWarWins() + " Thắng &7/ &c" + team.getWarLosses() + " Thua",
                "&7Ghép trận chuẩn bị 10p -> Tự RTP PvP!",
                "",
                "&a▸ Bấm để mở menu Team Chiến"
        )), p -> openWarMenu(p, team));

        // Slot 33: Bảng Xếp Hạng Đua Top
        menu.setButton(33, ItemUtil.button(Material.GOLDEN_HELMET, "&6&lBảng Xếp Hạng Đua Top", List.of(
                "&7Top Tổng Hợp, Xây Dựng, Chăn Nuôi, Kinh Tế & Chiến.",
                "",
                "&a▸ Bấm để xem Top"
        )), p -> openLeaderboardMenu(p, ScoreAxis.OVERALL));

        // Slot 38: Tuyển Quân (Chỉ Chủ/Phó bang)
        if (isOfficer) {
            menu.setButton(38, ItemUtil.button(Material.BELL, "&e&lTuyển Quân &7(" + team.getJoinRequests().size() + " đơn)", List.of(
                    "&7Chế độ: &b" + team.getRecruitmentMode().displayName(),
                    "&7Duyệt đơn, cài điều kiện, đăng tin chiêu mộ.",
                    "",
                    "&a▸ Bấm để quản lý tuyển quân"
            )), p -> openRecruitmentMenu(p, team));
        }

        // Slot 40: Cài Đặt Bang (Chỉ Chủ/Phó bang)
        if (isOfficer) {
            menu.setButton(40, ItemUtil.button(Material.COMPARATOR, "&f&lCài Đặt Bang", List.of(
                    "&7Bật/tắt PvP nội bộ, Đổi tên (500k$),",
                    def.unlockArmorTrim() ? "&dTrang trí Giáp Bang Chung (Đã mở!)" : "&7(Đồng phục giáp mở ở Lv.5)",
                    "",
                    "&a▸ Bấm để mở cài đặt"
            )), p -> openSettingsMenu(p, team));
        }

        // Slot 44: Rời / Giải tán bang (2 bước xác nhận)
        boolean isOwner = self.getRank() == TeamRank.OWNER;
        menu.setButton(44, ItemUtil.button(Material.BARRIER, isOwner ? "&c&lGiải Tán Bang" : "&c&lRời Khỏi Bang", List.of(
                isOwner ? "&7Xóa vĩnh viễn bang hội (Kho Bang phải trống)." : "&7Rời khỏi bang hiện tại.",
                "",
                "&c▸ Bấm để xác nhận"
        )), p -> openConfirmMenu(p,
                isOwner ? "&cXác nhận Giải Tán Bang?" : "&cXác nhận Rời Bang?",
                () -> {
                    p.closeInventory();
                    if (isOwner) plugin.getTeamManager().disbandTeam(p, team, false);
                    else plugin.getTeamManager().leaveTeam(p);
                },
                () -> openDashboard(p, team)));

        player.openInventory(menu.getInventory());
    }

    // ==================== 3. QUỸ & NÂNG CẤP BANG (54 SLOT + LORE TỪNG CẤP) ====================

    public void openUpgradeAndBankMenu(Player player, TeamData team) {
        SoraMenuHolder menu = new SoraMenuHolder(54, "&8Quỹ & Nâng Cấp &7- &b" + team.getName());
        LevelDefinition curDef = plugin.getLevelManager().getLevel(team.getLevel());
        Optional<LevelDefinition> nextOpt = plugin.getLevelManager().getNextLevel(team.getLevel());

        // Slot 4: Thông tin cấp hiện tại + cấp tiếp theo kèm Lore mô tả quyền lợi
        if (nextOpt.isPresent()) {
            LevelDefinition next = nextOpt.get();
            List<String> lore = new ArrayList<>();
            lore.add("&7Hiện tại: " + curDef.name());
            lore.add("&7Tiếp theo: " + next.name());
            lore.add("");
            lore.addAll(next.lore());
            menu.setButton(4, ItemUtil.button(Material.EXPERIENCE_BOTTLE, "&a&lLộ Trình Lên Cấp " + next.level(), lore), null);

            // Hàng giữa: Các nút cống hiến 1 chạm
            int slot = 19;
            if (next.requiredMoney() > 0) {
                long curM = team.getProgress("MONEY");
                long reqM = Math.round(next.requiredMoney());
                List<String> ml = new ArrayList<>(ItemUtil.progressBarLore("Money", curM, reqM));
                ml.add("");
                ml.add("&a▸ Bấm để nhập số Money cống hiến");
                menu.setButton(slot++, ItemUtil.button(Material.GOLD_INGOT, "&e&lCống Hiến Money", ml),
                        p -> plugin.getChatPromptManager().prompt(p, "Nhập số Money muốn cống hiến nâng cấp Bang:", txt -> {
                            try {
                                double val = Double.parseDouble(txt.replace(",", ""));
                                plugin.getTeamManager().contributeMoneyForUpgrade(p, team, val);
                            } catch (NumberFormatException ex) {
                                plugin.getTeamManager().msg(p, "&cVui lòng nhập số hợp lệ.");
                            }
                        }));
            }
            if (next.requiredCoin() > 0) {
                long curC = team.getProgress("COIN");
                List<String> cl = new ArrayList<>(ItemUtil.progressBarLore("Coin", curC, next.requiredCoin()));
                cl.add("");
                cl.add("&a▸ Bấm để nhập số Coin cống hiến");
                menu.setButton(slot++, ItemUtil.button(Material.SUNFLOWER, "&6&lCống Hiến Coin", cl),
                        p -> plugin.getChatPromptManager().prompt(p, "Nhập số Coin muốn cống hiến nâng cấp Bang:", txt -> {
                            try {
                                int val = Integer.parseInt(txt.trim());
                                plugin.getTeamManager().contributeCoinForUpgrade(p, team, val);
                            } catch (NumberFormatException ex) {
                                plugin.getTeamManager().msg(p, "&cVui lòng nhập số nguyên hợp lệ.");
                            }
                        }));
            }
            for (Map.Entry<Material, Integer> e : next.requiredItems().entrySet()) {
                if (slot > 25) break;
                Material mat = e.getKey();
                long curI = team.getProgress("ITEM:" + mat.name());
                List<String> il = new ArrayList<>(ItemUtil.progressBarLore(mat.name(), curI, e.getValue()));
                il.add("&7(Chỉ nhận đồ nguyên độ bền, không enchant/đồ custom)");
                il.add("");
                il.add("&a▸ Bấm 1 chạm để góp từ túi đồ");
                menu.setButton(slot++, ItemUtil.button(mat, "&b&lGóp " + mat.name(), il), p -> {
                    plugin.getTeamManager().contributeItemForUpgrade(p, team, mat);
                    openUpgradeAndBankMenu(p, team);
                });
            }

            // Nút Nâng Cấp Ngay khi đạt 100%
            if (plugin.getTeamManager().isReadyToLevelUp(team)) {
                menu.setButton(31, ItemUtil.button(Material.LIME_CONCRETE, "&a&lNÂNG CẤP BANG LÊN LV." + next.level(), List.of(
                        "&7Tất cả nguyên liệu đã đạt 100%!",
                        "&a▸ Chủ/Phó bang bấm để thăng cấp"
                )), p -> {
                    plugin.getTeamManager().levelUpTeam(p, team);
                    openDashboard(p, team);
                });
            }
        } else {
            menu.setButton(4, ItemUtil.button(Material.NETHER_STAR, "&6&lĐÃ ĐẠT CẤP TỐI ĐA (LV.10)", curDef.lore()), null);
        }

        // Hàng dưới: Nạp Quỹ, Rút Quỹ, Nhật Ký Quỹ (Lv.4+), Xem toàn bộ 10 cấp, Quay lại
        menu.setButton(38, ItemUtil.button(Material.EMERALD_BLOCK, "&a&lNạp Quỹ Bang", List.of(
                "&7Quỹ hiện tại: &e" + TextUtil.formatMoneyExact(team.getBankBalance()) + "$",
                "&a▸ Bấm để nhập số tiền nạp"
        )), p -> plugin.getChatPromptManager().prompt(p, "Nhập số Money muốn nạp vào Quỹ Bang:", txt -> {
            try {
                plugin.getTeamManager().depositBank(p, team, Double.parseDouble(txt.replace(",", "")));
            } catch (NumberFormatException ex) {
                plugin.getTeamManager().msg(p, "&cSố tiền không hợp lệ.");
            }
        }));

        MemberStats self = team.getMembers().get(player.getUniqueId());
        if (self != null && self.getRank().isAtLeast(TeamRank.ADMIN)) {
            menu.setButton(39, ItemUtil.button(Material.REDSTONE_BLOCK, "&c&lRút Quỹ Bang", List.of(
                    "&7Chỉ Chủ/Phó bang được rút.",
                    "&a▸ Bấm để nhập số tiền rút"
            )), p -> plugin.getChatPromptManager().prompt(p, "Nhập số Money muốn rút từ Quỹ Bang:", txt -> {
                try {
                    plugin.getTeamManager().withdrawBank(p, team, Double.parseDouble(txt.replace(",", "")));
                } catch (NumberFormatException ex) {
                    plugin.getTeamManager().msg(p, "&cSố tiền không hợp lệ.");
                }
            }));
        }

        if (curDef.unlockBankLog()) {
            menu.setButton(41, ItemUtil.button(Material.PAPER, "&e&lNhật Ký Quỹ Bang", List.of(
                    "&7Xem 30 giao dịch nạp/rút gần nhất (UTC+7).",
                    "&a▸ Bấm để xem"
            )), p -> openAuditLogMenu(p, team, "BANK", () -> openUpgradeAndBankMenu(p, team)));
        }

        menu.setButton(42, ItemUtil.button(Material.WRITABLE_BOOK, "&b&lXem Lộ Trình 10 Cấp", List.of(
                "&7Xem toàn bộ quyền lợi mở khóa từ Lv.1 -> Lv.10.",
                "&a▸ Bấm để xem"
        )), p -> openAllLevelsPreviewMenu(p, team));

        menu.setButton(49, backButton(), p -> openDashboard(p, team));
        player.openInventory(menu.getInventory());
    }

    public void openAllLevelsPreviewMenu(Player player, TeamData team) {
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Lộ Trình Nâng Cấp &7(Lv.1-10)");
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21};
        int idx = 0;
        for (LevelDefinition def : plugin.getLevelManager().getAllLevels()) {
            if (idx >= slots.length) break;
            boolean unlocked = team.getLevel() >= def.level();
            Material icon = unlocked ? Material.LIME_DYE : (def.level() >= 6 ? Material.GOLD_INGOT : Material.GRAY_DYE);
            List<String> lore = new ArrayList<>();
            lore.add(unlocked ? "&a✔ Đã mở khóa" : "&c✖ Chưa mở khóa");
            lore.add("");
            lore.addAll(def.lore());
            menu.setButton(slots[idx++], ItemUtil.button(icon, def.name(), lore), null);
        }
        menu.setButton(22, backButton(), p -> openUpgradeAndBankMenu(p, team));
        player.openInventory(menu.getInventory());
    }

    // ==================== 4. KHO BANG PV CHUNG (27 SLOT) ====================

    public void openVaultSelectMenu(Player player, TeamData team) {
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Kho Bang (PV Chung) &7- &6" + team.getName());
        MemberStats self = team.getMembers().get(player.getUniqueId());
        boolean isOfficer = self != null && self.getRank().isAtLeast(TeamRank.ADMIN);

        int unlocked = team.getUnlockedVaultPages();
        int[] pageSlots = {10, 11, 12, 13, 14, 15};
        for (int i = 0; i < unlocked && i < pageSlots.length; i++) {
            int pageNum = i + 1;
            boolean adminOnly = team.getAdminOnlyVaultPages().contains(pageNum);
            menu.setButton(pageSlots[i], ItemUtil.button(Material.CHEST, "&6&lPV Chung - Trang " + pageNum, List.of(
                    "&7Dung lượng: &e54 ô thuần",
                    "&7Quyền mở: " + (adminOnly ? "&cChỉ Chủ & Phó bang" : "&aTất cả thành viên"),
                    "",
                    "&a▸ Bấm để mở Kho Trang " + pageNum
            )), p -> plugin.getVaultManager().openVault(p, team, pageNum, false, false));
        }

        // Nút mở thêm trang PV mới bằng 10 Coin (nếu chưa đạt trần của cấp hiện tại)
        if (isOfficer && unlocked < def.maxVaultPages() && unlocked < pageSlots.length) {
            int coinCost = plugin.getConfig().getInt("vault.unlock-page-coin-cost", 10);
            int nextPage = unlocked + 1;
            menu.setButton(pageSlots[unlocked], ItemUtil.button(Material.ENDER_CHEST, "&a&lMở Khóa PV Trang " + nextPage, List.of(
                    "&7Chi phí: &6" + coinCost + " Coin",
                    "&7Giới hạn cấp hiện tại: &e" + def.maxVaultPages() + " trang",
                    "",
                    "&a▸ Bấm để mở khóa ngay"
            )), p -> {
                plugin.getVaultManager().unlockNextVaultPage(p, team);
                openVaultSelectMenu(p, team);
            });
        }

        if (isOfficer && def.unlockVaultPerms()) {
            menu.setButton(20, ItemUtil.button(Material.IRON_DOOR, "&e&lPhân Quyền Từng Trang Kho", List.of(
                    "&7Chỉnh từng trang cho Mọi người hoặc Chỉ Chủ/Phó bang.",
                    "&a▸ Bấm để cài đặt"
            )), p -> openVaultPermsMenu(p, team));

            menu.setButton(24, ItemUtil.button(Material.PAPER, "&e&lNhật Ký Kho Bang", List.of(
                    "&7Xem 30 thao tác lấy/cất đồ gần nhất (UTC+7).",
                    "&a▸ Bấm để xem"
            )), p -> openAuditLogMenu(p, team, "VAULT", () -> openVaultSelectMenu(p, team)));
        }

        menu.setButton(22, backButton(), p -> openDashboard(p, team));
        player.openInventory(menu.getInventory());
    }

    private void openVaultPermsMenu(Player player, TeamData team) {
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Phân Quyền Kho Bang");
        int[] pageSlots = {10, 11, 12, 13, 14, 15};
        for (int i = 0; i < team.getUnlockedVaultPages() && i < pageSlots.length; i++) {
            int page = i + 1;
            boolean adminOnly = team.getAdminOnlyVaultPages().contains(page);
            menu.setButton(pageSlots[i], ItemUtil.button(adminOnly ? Material.RED_CONCRETE : Material.LIME_CONCRETE,
                    "&fTrang " + page + ": " + (adminOnly ? "&cChỉ Chủ/Phó Bang" : "&aMọi Thành Viên"), List.of(
                            "&a▸ Bấm để chuyển đổi"
                    )), p -> {
                TeamData fresh = verifyLiveMember(p, team.getId(), TeamRank.ADMIN);
                if (fresh == null) { p.closeInventory(); return; }
                boolean nowAdminOnly = !fresh.getAdminOnlyVaultPages().contains(page);
                if (nowAdminOnly) {
                    fresh.getAdminOnlyVaultPages().add(page);
                    plugin.getVaultManager().enforceAdminOnlyPage(fresh.getId(), page);
                } else {
                    fresh.getAdminOnlyVaultPages().remove(page);
                }
                plugin.getVaultManager().flushDirtyVaultsAsync();
                openVaultPermsMenu(p, fresh);
            });
        }
        menu.setButton(22, backButton(), p -> openVaultSelectMenu(p, team));
        player.openInventory(menu.getInventory());
    }

    // ==================== 5. THÀNH VIÊN (ĐẦU PLAYER -> HỒ SƠ & KICK) ====================

    public void openMemberListMenu(Player player, TeamData team) {
        SoraMenuHolder menu = new SoraMenuHolder(54, "&8Thành Viên &7- &b" + team.getName());
        List<MemberStats> list = new ArrayList<>(team.getMembers().values());
        list.sort(Comparator.comparingInt((MemberStats m) -> -m.getRank().weight())
                .thenComparingLong(m -> -m.calculateRating()));

        int slot = 0;
        for (MemberStats ms : list) {
            if (slot >= 45) break;
            boolean online = Bukkit.getPlayer(ms.getUuid()) != null;
            menu.setButton(slot++, ItemUtil.playerHead(ms.getUuid(),
                    (online ? "&a● " : "&7● ") + "&f" + ms.getLastKnownName() + " &8[" + ms.getRank().displayName() + "]",
                    List.of(
                            "&7Điểm đóng góp tổng: &6" + ms.calculateRating(),
                            "&7Giờ online: &b" + TextUtil.formatDuration(ms.getOnlineSeconds()),
                            "&7Kill PvP: &c" + ms.getKills() + " &7| MVP: &e" + ms.getMvps(),
                            "&7Money góp: &e" + TextUtil.formatMoney(ms.getMoneyContributed()) + "$ &7| Coin: &6" + ms.getCoinContributed(),
                            "",
                            "&a▸ Bấm để xem Hồ sơ & Quản lý"
                    )), p -> openMemberProfileMenu(p, team, ms));
        }

        MemberStats self = team.getMembers().get(player.getUniqueId());
        if (self != null && self.getRank().isAtLeast(TeamRank.ADMIN)) {
            menu.setButton(48, ItemUtil.button(Material.EMERALD, "&a&lMời Thành Viên", List.of(
                    "&7Nhập tên người chơi đang online để mời.",
                    "&a▸ Bấm để mời"
            )), p -> plugin.getChatPromptManager().prompt(p, "Nhập tên người chơi muốn mời vào bang:", name -> {
                Player target = Bukkit.getPlayerExact(name);
                if (target == null) {
                    plugin.getTeamManager().msg(p, "&cKhông tìm thấy người chơi online tên '" + name + "'.");
                    return;
                }
                plugin.getTeamManager().invitePlayer(p, team, target);
            }));
        }

        menu.setButton(49, backButton(), p -> openDashboard(p, team));
        player.openInventory(menu.getInventory());
    }

    public void openMemberProfileMenu(Player viewer, TeamData team, MemberStats target) {
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Hồ Sơ: &b" + target.getLastKnownName());
        boolean online = Bukkit.getPlayer(target.getUuid()) != null;

        menu.setButton(4, ItemUtil.playerHead(target.getUuid(),
                "&b&l" + target.getLastKnownName() + " &8(" + target.getRank().displayName() + ")",
                List.of(
                        "&7Trạng thái: " + (online ? "&aĐang Online" : "&7Offline (" + TextUtil.formatTimeVN(target.getLastSeen()) + ")"),
                        "&7Ngày gia nhập: &f" + TextUtil.formatTimeVN(target.getJoinedAt()),
                        "",
                        "&e&lTHANG ĐIỂM CÁ NHÂN: &6&l" + target.calculateRating(),
                        " &8▸ &7Online trong bang: &b" + TextUtil.formatDuration(target.getOnlineSeconds()),
                        " &8▸ &7Số điểm Kill: &c" + target.getKills() + " &7(Chết: " + target.getDeaths() + " | MVP: " + target.getMvps() + ")",
                        " &8▸ &7Money đã góp: &e" + TextUtil.formatMoneyExact(target.getMoneyContributed()) + "$",
                        " &8▸ &7Coin đã góp: &6" + target.getCoinContributed() + " Coin",
                        " &8▸ &7Xây dựng / Chăn nuôi: &a" + target.getBuildingPoints() + " &7/ &a" + target.getFarmingPoints()
                )), null);

        MemberStats viewerStats = team.getMembers().get(viewer.getUniqueId());
        if (viewerStats != null && !viewer.getUniqueId().equals(target.getUuid())) {
            if (viewerStats.getRank() == TeamRank.OWNER) {
                if (target.getRank() == TeamRank.DEFAULT) {
                    menu.setButton(11, ItemUtil.button(Material.LIME_CONCRETE, "&a&lThăng Chức Phó Bang", List.of(
                            "&a▸ Bấm để thăng chức"
                    )), p -> {
                        plugin.getTeamManager().setMemberRank(p, team, target.getUuid(), TeamRank.ADMIN);
                        openMemberProfileMenu(p, team, target);
                    });
                } else if (target.getRank() == TeamRank.ADMIN) {
                    menu.setButton(11, ItemUtil.button(Material.YELLOW_CONCRETE, "&e&lHạ Chức Thành Viên", List.of(
                            "&e▸ Bấm để hạ chức"
                    )), p -> {
                        plugin.getTeamManager().setMemberRank(p, team, target.getUuid(), TeamRank.DEFAULT);
                        openMemberProfileMenu(p, team, target);
                    });
                }
                menu.setButton(13, ItemUtil.button(Material.GOLD_BLOCK, "&6&lChuyển Quyền Chủ Bang", List.of(
                        "&cCẩn thận: Bạn sẽ trở thành Phó Bang!",
                        "&e▸ Bấm để xác nhận"
                )), p -> openConfirmMenu(p, "&6Chuyển Chủ Bang cho " + target.getLastKnownName() + "?",
                        () -> {
                            plugin.getTeamManager().setMemberRank(p, team, target.getUuid(), TeamRank.OWNER);
                            openMemberListMenu(p, team);
                        },
                        () -> openMemberProfileMenu(p, team, target)));
            }
            if (viewerStats.getRank().outranks(target.getRank())) {
                menu.setButton(15, ItemUtil.button(Material.BARRIER, "&c&lKick Khỏi Bang", List.of(
                        "&7Đuổi thành viên này khỏi bang hội.",
                        "&c▸ Bấm để xác nhận Kick"
                )), p -> openConfirmMenu(p, "&cKick " + target.getLastKnownName() + "?",
                        () -> {
                            plugin.getTeamManager().kickMember(p, team, target.getUuid());
                            openMemberListMenu(p, team);
                        },
                        () -> openMemberProfileMenu(p, team, target)));
            }
        }

        menu.setButton(22, backButton(), p -> openMemberListMenu(p, team));
        viewer.openInventory(menu.getInventory());
    }

    // ==================== 6. BẢN ĐỒ ĐẤT BANG 5x5 (54 SLOT) ====================

    public void openClaimMapMenu(Player player, TeamData team) {
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        SoraMenuHolder menu = new SoraMenuHolder(54, "&8Bản Đồ Đất Bang 5x5 &7(" + team.getClaims().size() + "/" + def.maxClaims() + ")");
        Chunk center = player.getLocation().getChunk();

        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int slot = (dz + 2) * 9 + (dx + 2) + 2; // Căn giữa 5x5 ở cột 2..6
                int cx = center.getX() + dx;
                int cz = center.getZ() + dz;
                ChunkKey key = new ChunkKey(center.getWorld().getName(), cx, cz);
                UUID owner = plugin.getClaimManager().getClaimOwner(key);
                boolean isHere = (dx == 0 && dz == 0);

                if (owner != null && owner.equals(team.getId())) {
                    menu.setButton(slot, ItemUtil.button(Material.LIME_CONCRETE,
                            "&aĐất Bang Bạn" + (isHere ? " &e(Vị trí bạn)" : ""),
                            List.of("&7Chunk: (" + cx + ", " + cz + ")", "&c▸ Bấm để bỏ Claim")), p -> {
                        plugin.getClaimManager().unclaimChunk(p, team, key);
                        openClaimMapMenu(p, team);
                    });
                } else if (owner != null) {
                    TeamData other = plugin.getTeamManager().getTeam(owner);
                    menu.setButton(slot, ItemUtil.button(Material.RED_CONCRETE,
                            "&cĐất Bang " + (other != null ? other.getName() : "Khác"),
                            List.of("&7Chunk: (" + cx + ", " + cz + ")")), null);
                } else if (plugin.getExternalHooks().chunkOverlapsGriefPrevention(center.getWorld(), cx, cz)) {
                    menu.setButton(slot, ItemUtil.button(Material.ORANGE_CONCRETE,
                            "&6Đất Xẻng Vàng (GriefPrevention)",
                            List.of("&7Không thể claim đè lên khu vực này.")), null);
                } else {
                    menu.setButton(slot, ItemUtil.button(Material.LIGHT_GRAY_CONCRETE,
                            "&7Đất Trống" + (isHere ? " &e(Vị trí bạn)" : ""),
                            List.of("&7Chunk: (" + cx + ", " + cz + ")", "&a▸ Bấm để Claim Chunk này")), p -> {
                        plugin.getClaimManager().claimChunk(p, team, center.getWorld().getChunkAt(cx, cz));
                        openClaimMapMenu(p, team);
                    });
                }
            }
        }

        menu.setButton(48, ItemUtil.button(team.isAllowAllyClaims() ? Material.LIME_DYE : Material.GRAY_DYE,
                "&bĐồng Minh Được Xây: " + (team.isAllowAllyClaims() ? "&aBẬT" : "&cTẮT"),
                List.of("&a▸ Chủ/Phó bang bấm để đổi")), p -> {
            MemberStats ms = team.getMembers().get(p.getUniqueId());
            if (ms != null && ms.getRank().isAtLeast(TeamRank.ADMIN)) {
                team.setAllowAllyClaims(!team.isAllowAllyClaims());
                plugin.getDatabaseManager().saveTeamAsync(team);
                openClaimMapMenu(p, team);
            }
        });

        menu.setButton(49, backButton(), p -> openDashboard(p, team));
        player.openInventory(menu.getInventory());
    }

    // ==================== 7. TUYỂN QUÂN KIỂU FREE FIRE ====================

    public void openRecruitmentMenu(Player player, TeamData team) {
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Tuyển Quân Bang &7- &e" + team.getName());

        menu.setButton(10, ItemUtil.button(Material.LEVER, "&e&lChế Độ Duyệt: &b" + team.getRecruitmentMode().displayName(), List.of(
                "&7- Tự động duyệt: Ai đủ điều kiện bấm là vào ngay",
                "&7- Duyệt thủ công: Lưu đơn chờ Chủ/Phó bang duyệt",
                "&7- Đóng tuyển quân: Không nhận đơn",
                "",
                "&a▸ Bấm để chuyển chế độ"
        )), p -> {
            TeamData fresh = plugin.getTeamManager().getPlayerTeam(p.getUniqueId());
                if (fresh == null || !fresh.getId().equals(team.getId())) return;
                MemberStats fms = fresh.getMembers().get(p.getUniqueId());
                if (fms == null || !fms.getRank().isAtLeast(TeamRank.ADMIN)) return;
                fresh.setRecruitmentMode(fresh.getRecruitmentMode().next());
            plugin.getDatabaseManager().saveTeamAsync(fresh);
            openRecruitmentMenu(p, fresh);
        });

        menu.setButton(12, ItemUtil.button(Material.NAME_TAG, "&b&lKhẩu Hiệu Tuyển Quân", List.of(
                "&7Hiện tại: &f\"" + team.getSlogan() + "\"",
                "",
                "&a▸ Bấm để nhập khẩu hiệu mới"
        )), p -> plugin.getChatPromptManager().prompt(p, "Nhập khẩu hiệu chiêu mộ mới (tối đa 60 ký tự):", txt -> {
            TeamData fresh = verifyLiveMember(p, team.getId(), TeamRank.ADMIN);
            if (fresh == null) return;
            String cleanSlogan = TextUtil.stripAllColors(txt);
            fresh.setSlogan(cleanSlogan.length() > 60 ? cleanSlogan.substring(0, 60) : cleanSlogan);
            plugin.getDatabaseManager().saveTeamAsync(fresh);
            plugin.getTeamManager().msg(p, "&aĐã cập nhật khẩu hiệu bang!");
        }));

        menu.setButton(14, ItemUtil.button(Material.PAPER, "&a&lĐơn Xin Gia Nhập &7(" + team.getJoinRequests().size() + ")", List.of(
                "&7Xem và Chấp nhận / Từ chối đơn chờ.",
                "",
                "&a▸ Bấm để duyệt đơn"
        )), p -> openJoinRequestsMenu(p, team));

        menu.setButton(16, ItemUtil.button(Material.BELL, "&6&lĐăng Tin Chiêu Mộ", List.of(
                "&7Phát thông báo tuyển quân lên chat thế giới.",
                "",
                "&a▸ Bấm để đăng ngay"
        )), p -> {
            p.closeInventory();
            plugin.getTeamManager().broadcastRecruitment(p, team);
        });

        menu.setButton(22, backButton(), p -> openDashboard(p, team));
        player.openInventory(menu.getInventory());
    }

    private void openJoinRequestsMenu(Player player, TeamData team) {
        SoraMenuHolder menu = new SoraMenuHolder(54, "&8Đơn Xin Gia Nhập (" + team.getJoinRequests().size() + ")");
        int slot = 0;
        for (Map.Entry<UUID, Long> e : team.getJoinRequests().entrySet()) {
            if (slot >= 45) break;
            UUID reqUuid = e.getKey();
            String name = Optional.ofNullable(Bukkit.getOfflinePlayer(reqUuid).getName()).orElse(reqUuid.toString().substring(0, 8));
            menu.setButton(slot++, ItemUtil.playerHead(reqUuid, "&e" + name, List.of(
                    "&7Ngày nộp: &f" + TextUtil.formatTimeVN(e.getValue()),
                    "",
                    "&a▸ Bấm để chọn Chấp nhận / Từ chối"
            )), p -> openConfirmMenu(p, "&aChấp nhận " + name + " vào bang?",
                    () -> {
                        plugin.getTeamManager().approveJoinRequest(p, team, reqUuid);
                        openJoinRequestsMenu(p, team);
                    },
                    () -> {
                        plugin.getTeamManager().rejectJoinRequest(p, team, reqUuid);
                        openJoinRequestsMenu(p, team);
                    }));
        }
        menu.setButton(49, backButton(), p -> openRecruitmentMenu(p, team));
        player.openInventory(menu.getInventory());
    }

    // ==================== 8. NHIỆM VỤ BANG, TEAM CHIẾN & LỊCH SỬ ====================

    public void openQuestMenu(Player player, TeamData team) {
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Nhiệm Vụ Bang &7(Reset 00:00 VN)");
        List<TeamQuest> quests = plugin.getQuestManager().getActiveQuests(team);
        int[] slots = {10, 11, 12, 13, 14, 15, 16};
        int idx = 0;
        for (TeamQuest q : quests) {
            if (idx >= slots.length) break;
            List<String> lore = new ArrayList<>();
            lore.add(q.isWeekly() ? "&d[Nhiệm Vụ Tuần]" : "&e[Nhiệm Vụ Ngày]");
            lore.addAll(ItemUtil.progressBarLore("Tiến độ", q.getProgress(), q.getTarget()));
            lore.add("&7Thưởng: &e+" + TextUtil.formatMoneyExact(q.getRewardMoney()) + "$ Quỹ &7| &b+" + q.getRewardScore() + " Điểm");
            lore.add(q.isCompleted() ? "&a✔ Đã hoàn thành!" : "&7Cả bang cùng thực hiện để hoàn thành.");
            menu.setButton(slots[idx++], ItemUtil.button(q.isCompleted() ? Material.LIME_DYE : Material.BOOK,
                    "&f&l" + q.getType().displayName(), lore), null);
        }
        menu.setButton(22, backButton(), p -> openDashboard(p, team));
        player.openInventory(menu.getInventory());
    }

    public void openWarMenu(Player player, TeamData team) {
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Team Chiến &7- &c/teamchien");
        boolean queued = plugin.getWarManager().isQueued(team.getId());
        WarManager.ActiveMatch active = plugin.getWarManager().getMatchForTeam(team.getId());

        if (active != null) {
            menu.setButton(11, ItemUtil.button(Material.IRON_SWORD, "&a&lĐăng Ký / Rút Đội Hình", List.of(
                    "&7Trạng thái trận: &e" + active.phase.name(),
                    "&7Trong 10 phút chuẩn bị, thành viên bấm để",
                    "&7xác nhận tham gia hoặc rút khỏi đội hình.",
                    "",
                    "&a▸ Bấm để đăng ký / rút"
            )), p -> {
                p.closeInventory();
                plugin.getWarManager().optInOrOutRoster(p, team);
            });
        } else if (queued) {
            menu.setButton(11, ItemUtil.button(Material.RED_CONCRETE, "&c&lHủy Hàng Chờ Ghép Trận", List.of(
                    "&7Bang đang tìm đối thủ cân bằng sĩ số...",
                    "",
                    "&c▸ Chủ/Phó bang bấm để hủy"
            )), p -> {
                plugin.getWarManager().leaveQueue(p, team);
                openWarMenu(p, team);
            });
        } else {
            menu.setButton(11, ItemUtil.button(Material.DIAMOND_SWORD, "&c&lTìm Trận Team Chiến", List.of(
                    "&7Ghép với bang đang tìm trận khác.",
                    "&7Có 10 phút chuẩn bị -> Tự RTP khu chiến & bật PvP!",
                    "",
                    "&a▸ Chủ/Phó bang bấm để tìm trận"
            )), p -> {
                p.closeInventory();
                plugin.getWarManager().joinQueue(p, team);
            });
        }

        menu.setButton(15, ItemUtil.button(Material.BOOKSHELF, "&6&lKho Lưu Trữ Kèo & Lịch Sử Chiến", List.of(
                "&7Thành tích: &a" + team.getWarWins() + "W &7/ &c" + team.getWarLosses() + "L",
                "&7Tỉ lệ thắng: &e" + String.format(java.util.Locale.US, "%.1f%%", team.getWarWinRate()) + " &7| Chuỗi: &6" + team.getWarStreak(),
                "",
                "&a▸ Bấm để xem 10 trận gần nhất"
        )), p -> openWarHistoryMenu(p, team));

        menu.setButton(22, backButton(), p -> openDashboard(p, team));
        player.openInventory(menu.getInventory());
    }

    public void openWarHistoryMenu(Player player, TeamData team) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            List<WarHistoryRecord> history = plugin.getDatabaseManager().getWarHistory(team.getId(), 10);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                openWarHistoryMenuWithData(player, team, history);
            });
        });
    }

    private void openWarHistoryMenuWithData(Player player, TeamData team, List<WarHistoryRecord> history) {
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Lịch Sử Chiến &7- &c" + team.getName());
        int slot = 9;
        for (WarHistoryRecord rec : history) {
            if (slot >= 19) break;
            menu.setButton(slot++, ItemUtil.button(rec.won() ? Material.LIME_BANNER : Material.RED_BANNER,
                    (rec.won() ? "&a&lTHẮNG " : "&c&lTHUA ") + "&fvs &e" + rec.opponentName(),
                    List.of(
                            "&7Hạng cân: &b" + rec.rosterMode(),
                            "&7Tỉ số: &f" + rec.selfScore() + " &8- &f" + rec.opponentScore(),
                            "&7Điểm Chiến: &e+" + rec.ratingDelta(),
                            "&7MVP trận đấu: &6" + rec.mvpName(),
                            "&7Thời gian: &f" + TextUtil.formatTimeVN(rec.timestamp())
                    )), null);
        }
        menu.setButton(22, backButton(), p -> openWarMenu(p, team));
        player.openInventory(menu.getInventory());
    }

    // ==================== 9. CÀI ĐẶT BANG (PVP NỘI BỘ, ĐỔI TÊN 500K, ARMOR TRIM LV.5+) ====================

    public void openSettingsMenu(Player player, TeamData team) {
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Cài Đặt Bang &7- &b" + team.getName());

        // PvP nội bộ (CHỈ CÓ TRONG GUI MENU)
        menu.setButton(10, ItemUtil.button(team.isPvpEnabled() ? Material.REDSTONE_TORCH : Material.SOUL_TORCH,
                "&c&lPvP Nội Bộ Bang: " + (team.isPvpEnabled() ? "&aBẬT" : "&cTẮT"), List.of(
                        "&7Cho phép anh em trong bang đánh giao hữu với nhau.",
                        "&7(Không cộng điểm Kill/War khi đánh đồng đội)",
                        "",
                        "&a▸ Bấm để bật/tắt"
                )), p -> {
            TeamData fresh = plugin.getTeamManager().getPlayerTeam(p.getUniqueId());
                if (fresh == null || !fresh.getId().equals(team.getId())) return;
                MemberStats fms = fresh.getMembers().get(p.getUniqueId());
                if (fms == null || !fms.getRank().isAtLeast(TeamRank.ADMIN)) return;
                fresh.setPvpEnabled(!fresh.isPvpEnabled());
            plugin.getDatabaseManager().saveTeamAsync(fresh);
            plugin.getTeamManager().broadcastTeam(fresh, "PvP nội bộ bang: " + (fresh.isPvpEnabled() ? "&aBẬT" : "&cTẮT"));
            openSettingsMenu(p, fresh);
        });

        // Đổi tên bang 500,000$ (Chỉ Chủ Bang)
        MemberStats self = team.getMembers().get(player.getUniqueId());
        if (self != null && self.getRank() == TeamRank.OWNER) {
            double renameCost = plugin.getConfig().getDouble("team.rename-cost-money", 500_000.0);
            menu.setButton(12, ItemUtil.button(Material.NAME_TAG, "&e&lĐổi Tên Bang", List.of(
                    "&7Chi phí: &e" + TextUtil.formatMoneyExact(renameCost) + "$",
                    "&7Cooldown: &f" + plugin.getConfig().getInt("team.rename-cooldown-hours", 24) + " giờ",
                    "",
                    "&a▸ Chủ bang bấm để nhập tên mới"
            )), p -> plugin.getChatPromptManager().prompt(p, "Nhập tên Bang mới (phí " + TextUtil.formatMoneyExact(renameCost) + "$):", newName ->
                    openConfirmMenu(p, "&eĐổi tên -> " + TextUtil.stripAllColors(newName) + " (500k$)?",
                            () -> {
                                p.closeInventory();
                                plugin.getTeamManager().renameTeam(p, team, newName);
                            },
                            () -> openSettingsMenu(p, team))));
        }

        // Trang Trí Giáp Bang Chung (CHỈ HIỆN TỪ LV.5)
        if (def.unlockArmorTrim()) {
            menu.setButton(14, ItemUtil.button(Material.SILENCE_ARMOR_TRIM_SMITHING_TEMPLATE, "&d&lĐồng Phục Giáp Bang (Trim)", List.of(
                    "&7Hoa văn: &f" + Optional.ofNullable(team.getTrimPatternKey()).orElse("Chưa chọn"),
                    "&7Chất liệu: &f" + Optional.ofNullable(team.getTrimMaterialKey()).orElse("Chưa chọn"),
                    "&7Cấp bộ Trim đã mở: &eTier " + def.armorTrimTier(),
                    "",
                    "&a▸ Bấm để chọn mẫu / mặc đồng phục"
            )), p -> openArmorTrimMenu(p, team));
        }

        menu.setButton(22, backButton(), p -> openDashboard(p, team));
        player.openInventory(menu.getInventory());
    }

    public void openArmorTrimMenu(Player player, TeamData team) {
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        SoraMenuHolder menu = new SoraMenuHolder(54, "&8Đồng Phục Giáp Bang (Tier " + def.armorTrimTier() + ")");
        MemberStats self = team.getMembers().get(player.getUniqueId());
        boolean isOwner = self != null && self.getRank() == TeamRank.OWNER;

        // Hàng 1-2: Chọn Pattern (Chủ bang)
        List<String> patterns = plugin.getArmorTrimManager().getUnlockedPatterns(def.armorTrimTier());
        int slot = 0;
        for (String pat : patterns) {
            if (slot >= 18) break;
            boolean selected = pat.equalsIgnoreCase(team.getTrimPatternKey());
            menu.setButton(slot++, ItemUtil.button(selected ? Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE : Material.PAPER,
                    (selected ? "&a✔ " : "&f") + "Hoa văn: " + pat.toUpperCase(),
                    List.of(isOwner ? "&a▸ Chủ bang bấm để chọn" : "&7Chỉ Chủ bang được đổi mẫu")), p -> {
                TeamData fresh = verifyLiveMember(p, team.getId(), TeamRank.OWNER);
                if (fresh == null) { p.closeInventory(); return; }
                fresh.setTrimPatternKey(pat);
                plugin.getDatabaseManager().saveTeamAsync(fresh);
                openArmorTrimMenu(p, fresh);
            });
        }

        // Hàng 3-4: Chọn Material (Chủ bang)
        List<String> mats = plugin.getArmorTrimManager().getUnlockedMaterials(def.armorTrimTier());
        int mSlot = 18;
        for (String mat : mats) {
            if (mSlot >= 36) break;
            boolean selected = mat.equalsIgnoreCase(team.getTrimMaterialKey());
            menu.setButton(mSlot++, ItemUtil.button(selected ? Material.DIAMOND : Material.IRON_INGOT,
                    (selected ? "&a✔ " : "&f") + "Chất liệu: " + mat.toUpperCase(),
                    List.of(isOwner ? "&a▸ Chủ bang bấm để chọn" : "&7Chỉ Chủ bang được đổi mẫu")), p -> {
                TeamData fresh = verifyLiveMember(p, team.getId(), TeamRank.OWNER);
                if (fresh == null) { p.closeInventory(); return; }
                fresh.setTrimMaterialKey(mat);
                plugin.getDatabaseManager().saveTeamAsync(fresh);
                openArmorTrimMenu(p, fresh);
            });
        }

        // Hàng dưới: Nút Áp dụng & Gỡ Đồng Phục cho mọi thành viên
        double applyCost = plugin.getConfig().getDouble("armor-trim.apply-cost-money", 0.0);
        List<String> applyLore = new ArrayList<>(List.of(
                "&7Gắn hoa văn bang lên bộ giáp bạn đang mặc.",
                "&7(Tự động bỏ qua đồ sự kiện SoraPass)"
        ));
        if (applyCost > 0) applyLore.add("&7Phí áp dụng: &e" + TextUtil.formatMoneyExact(applyCost) + "$");
        applyLore.add("&a▸ Bấm để mặc đồng phục");
        menu.setButton(47, ItemUtil.button(Material.DIAMOND_CHESTPLATE, "&a&lÁp Dụng Lên Giáp Đang Mặc", applyLore), p -> {
            TeamData fresh = verifyLiveMember(p, team.getId(), TeamRank.DEFAULT);
            if (fresh == null) { p.closeInventory(); return; }
            if (!SoraPermission.PLAYER_TRIM.has(p)) {
                plugin.getTeamManager().msg(p, "&cBạn không có quyền sử dụng Đồng Phục Giáp Bang.");
                return;
            }
            if (applyCost > 0 && !plugin.getEconomyHook().withdrawMoney(p, applyCost)) {
                plugin.getTeamManager().msg(p, "&cCần &e" + TextUtil.formatMoneyExact(applyCost) + "$ &cđể mặc Đồng Phục Giáp Bang.");
                return;
            }
            int c = plugin.getArmorTrimManager().applyTeamUniform(p, fresh,
                    plugin.getConfig().getBoolean("armor-trim.skip-sorapass-items", true));
            if (c <= 0 && applyCost > 0) {
                plugin.getEconomyHook().depositMoney(p, applyCost);
                plugin.getTeamManager().msg(p, "&eKhông có món giáp hợp lệ nào được cập nhật (đã hoàn tiền).");
            } else {
                plugin.getTeamManager().msg(p, "&aĐã áp dụng Đồng Phục Giáp Bang lên &e" + c + " &amón giáp!");
            }
        });

        menu.setButton(51, ItemUtil.button(Material.MILK_BUCKET, "&e&lGỡ Đồng Phục (Khôi Phục Cũ)", List.of(
                "&7Trả lại hoa văn giáp gốc trước khi mặc đồng phục.",
                "&e▸ Bấm để gỡ"
        )), p -> {
            int c = plugin.getArmorTrimManager().removeTeamUniform(p);
            plugin.getTeamManager().msg(p, "&eĐã khôi phục &f" + c + " &emón giáp về trạng thái cũ.");
        });

        menu.setButton(49, backButton(), p -> openSettingsMenu(p, team));
        player.openInventory(menu.getInventory());
    }

    // ==================== 10. CÁC MENU PHỤ (TOP, HOME, WARP, ALLY, BROWSE, AUDIT, CONFIRM) ====================

    public void openLeaderboardMenu(Player player, ScoreAxis axis) {
        SoraMenuHolder menu = new SoraMenuHolder(54, "&8Đua Top: &6" + axis.displayName());
        menu.setButton(1, tabItem(ScoreAxis.OVERALL, axis, Material.NETHER_STAR), p -> openLeaderboardMenu(p, ScoreAxis.OVERALL));
        menu.setButton(3, tabItem(ScoreAxis.BUILDING, axis, Material.BRICKS), p -> openLeaderboardMenu(p, ScoreAxis.BUILDING));
        menu.setButton(4, tabItem(ScoreAxis.FARMING, axis, Material.WHEAT), p -> openLeaderboardMenu(p, ScoreAxis.FARMING));
        menu.setButton(5, tabItem(ScoreAxis.ECONOMY, axis, Material.GOLD_INGOT), p -> openLeaderboardMenu(p, ScoreAxis.ECONOMY));
        menu.setButton(7, tabItem(ScoreAxis.WAR, axis, Material.DIAMOND_SWORD), p -> openLeaderboardMenu(p, ScoreAxis.WAR));

        List<SoraTeamAPI.TopEntry> top = plugin.getScoringManager().getTop(axis, 10);
        int[] rankSlots = {19, 20, 21, 22, 23, 28, 29, 30, 31, 32};
        for (int i = 0; i < top.size() && i < rankSlots.length; i++) {
            SoraTeamAPI.TopEntry e = top.get(i);
            TeamData td = plugin.getTeamManager().getTeam(e.teamId());
            menu.setButton(rankSlots[i], ItemUtil.button(
                    i == 0 ? Material.GOLD_BLOCK : (i == 1 ? Material.IRON_BLOCK : (i == 2 ? Material.COPPER_BLOCK : Material.PAPER)),
                    "&6#" + e.position() + " &e" + e.teamName(),
                    List.of(
                            "&7Điểm " + axis.displayName() + ": &a" + e.value(),
                            td != null ? "&7Cấp: &bLv." + td.getLevel() + " &7| Sĩ số: &f" + td.getMembers().size() : ""
                    )), null);
        }

        menu.setButton(49, backButton(), this::openMain);
        player.openInventory(menu.getInventory());
    }

    private ItemStack tabItem(ScoreAxis tab, ScoreAxis active, Material mat) {
        boolean isSel = tab == active;
        return ItemUtil.button(mat, (isSel ? "&a&l▶ " : "&7") + "Top " + tab.displayName(),
                List.of(isSel ? "&aĐang xem bảng này" : "&e▸ Bấm để chuyển bảng"));
    }

    private void openHomeMenu(Player player, TeamData team) {
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Nhà Bang &7- &b" + team.getName());
        menu.setButton(11, ItemUtil.button(Material.ENDER_PEARL, "&a&lDịch Chuyển Về Home Bang", List.of(
                team.getHomeLocation() != null ? "&7Đã thiết lập Home." : "&cBang chưa đặt Home!",
                "&a▸ Bấm để dịch chuyển"
        )), p -> {
            p.closeInventory();
            TeamData fresh = verifyLiveMember(p, team.getId(), TeamRank.DEFAULT);
            if (fresh == null) return;
            if (plugin.getWarManager().isPlayerInActiveWar(p.getUniqueId())) {
                plugin.getTeamManager().msg(p, "&cKhông thể về Home khi đang trong trận /teamchien!");
                return;
            }
            if (fresh.getHomeLocation() == null) {
                plugin.getTeamManager().msg(p, "&cBang chưa đặt Home!");
                return;
            }
            p.teleportAsync(fresh.getHomeLocation());
            plugin.getTeamManager().msg(p, "&aĐã dịch chuyển về Nhà Bang!");
        });

        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null && ms.getRank().isAtLeast(TeamRank.ADMIN) && SoraPermission.PLAYER_SETHOME.has(player)) {
            menu.setButton(15, ItemUtil.button(Material.RED_BED, "&e&lĐặt Lại Home Tại Đây", List.of(
                    "&7Lưu vị trí hiện tại làm Nhà Bang.",
                    "&a▸ Chủ/Phó bang bấm để đặt"
            )), p -> {
                TeamData fresh = verifyLiveMember(p, team.getId(), TeamRank.ADMIN);
                if (fresh == null || !SoraPermission.PLAYER_SETHOME.has(p)) { p.closeInventory(); return; }
                fresh.setHomeLocation(p.getLocation().clone());
                plugin.getDatabaseManager().saveTeamAsync(fresh);
                plugin.getTeamManager().broadcastTeam(fresh, "&a" + p.getName() + " &fđã cập nhật Nhà Bang!");
                openHomeMenu(p, fresh);
            });
        }
        menu.setButton(22, backButton(), p -> openDashboard(p, team));
        player.openInventory(menu.getInventory());
    }

    private void openWarpMenu(Player player, TeamData team) {
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Warp Bang &7(" + team.getWarps().size() + "/" + def.maxWarps() + ")");
        int slot = 10;
        for (Map.Entry<String, Location> e : team.getWarps().entrySet()) {
            if (slot > 15) break;
            String wName = e.getKey();
            Location loc = e.getValue();
            menu.setButton(slot++, ItemUtil.button(Material.ENDER_PEARL, "&dWarp: &f" + wName, List.of(
                    "&a▸ Bấm để dịch chuyển"
            )), p -> {
                p.closeInventory();
                TeamData fresh = verifyLiveMember(p, team.getId(), TeamRank.DEFAULT);
                if (fresh == null) return;
                if (plugin.getWarManager().isPlayerInActiveWar(p.getUniqueId())) {
                    plugin.getTeamManager().msg(p, "&cKhông thể dùng Warp khi đang trong trận /teamchien!");
                    return;
                }
                Location liveLoc = fresh.getWarps().get(wName);
                if (liveLoc == null) {
                    plugin.getTeamManager().msg(p, "&cWarp này không còn tồn tại.");
                    return;
                }
                p.teleportAsync(liveLoc);
                plugin.getTeamManager().msg(p, "&aĐã dịch chuyển tới Warp &d" + wName + "&a!");
            });
        }
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null && ms.getRank().isAtLeast(TeamRank.ADMIN) && team.getWarps().size() < def.maxWarps()) {
            menu.setButton(16, ItemUtil.button(Material.EMERALD, "&a&lTạo Warp Mới Tại Đây", List.of(
                    "&a▸ Bấm để nhập tên Warp"
            )), p -> plugin.getChatPromptManager().prompt(p, "Nhập tên Warp mới (chữ thường/số, tối đa 16 ký tự):", name -> {
                TeamData fresh = verifyLiveMember(p, team.getId(), TeamRank.ADMIN);
                if (fresh == null || !SoraPermission.PLAYER_SETWARP.has(p)) return;
                LevelDefinition liveDef = plugin.getLevelManager().getLevel(fresh.getLevel());
                String clean = TextUtil.stripAllColors(name).toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_]", "");
                if (clean.isEmpty()) {
                    plugin.getTeamManager().msg(p, "&cTên Warp không hợp lệ.");
                    return;
                }
                if (clean.length() > 16) clean = clean.substring(0, 16);
                if (!fresh.getWarps().containsKey(clean) && fresh.getWarps().size() >= liveDef.maxWarps()) {
                    plugin.getTeamManager().msg(p, "&cBang đã đạt giới hạn tối đa " + liveDef.maxWarps() + " Warp.");
                    return;
                }
                fresh.getWarps().put(clean, p.getLocation().clone());
                plugin.getDatabaseManager().saveWarpAsync(fresh.getId(), clean, p.getLocation());
                plugin.getTeamManager().msg(p, "&aĐã tạo Warp &d" + clean + "&a!");
            }));
        }
        menu.setButton(22, backButton(), p -> openDashboard(p, team));
        player.openInventory(menu.getInventory());
    }

    private void openAllyMenu(Player player, TeamData team) {
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Liên Minh Bang");
        int slot = 10;
        for (UUID allyId : team.getAllies()) {
            if (slot > 14) break;
            TeamData ally = plugin.getTeamManager().getTeam(allyId);
            if (ally == null) continue;
            menu.setButton(slot++, ItemUtil.button(Material.SHIELD, "&bĐồng minh: &e" + ally.getName(), List.of(
                    "&7Cấp: Lv." + ally.getLevel() + " | Sĩ số: " + ally.getMembers().size()
            )), null);
        }
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null && ms.getRank().isAtLeast(TeamRank.ADMIN)) {
            menu.setButton(16, ItemUtil.button(Material.EMERALD, "&a&lGửi / Chấp Nhận Liên Minh", List.of(
                    "&a▸ Nhập tên bang muốn liên minh"
            )), p -> plugin.getChatPromptManager().prompt(p, "Nhập tên bang muốn kết Liên Minh:", targetName -> {
                TeamData fresh = verifyLiveMember(p, team.getId(), TeamRank.ADMIN);
                if (fresh == null) return;
                TeamData other = plugin.getTeamManager().findTeamByName(targetName);
                if (other == null || other.getId().equals(fresh.getId()) || other.isDisbanding()) {
                    plugin.getTeamManager().msg(p, "&cKhông tìm thấy bang hợp lệ.");
                    return;
                }
                LevelDefinition myDef = plugin.getLevelManager().getLevel(fresh.getLevel());
                LevelDefinition otherDef = plugin.getLevelManager().getLevel(other.getLevel());
                if (fresh.getAllies().size() >= myDef.maxAllies()) {
                    plugin.getTeamManager().msg(p, "&cBang bạn đã đạt giới hạn tối đa " + myDef.maxAllies() + " liên minh.");
                    return;
                }
                if (other.getAllies().size() >= otherDef.maxAllies()) {
                    plugin.getTeamManager().msg(p, "&cBang " + other.getName() + " đã đạt giới hạn liên minh.");
                    return;
                }
                if (fresh.getAllyRequests().remove(other.getId())) {
                    fresh.getAllies().add(other.getId());
                    other.getAllies().add(fresh.getId());
                    plugin.getDatabaseManager().saveAllyPairAsync(fresh.getId(), other.getId(), true);
                    plugin.getTeamManager().broadcastTeam(fresh, "&bĐã chính thức liên minh với bang &e" + other.getName() + "&b!");
                    plugin.getTeamManager().broadcastTeam(other, "&bĐã chính thức liên minh với bang &e" + fresh.getName() + "&b!");
                } else {
                    other.getAllyRequests().add(fresh.getId());
                    plugin.getTeamManager().msg(p, "&aĐã gửi lời mời liên minh tới &e" + other.getName() + "&a.");
                    plugin.getTeamManager().notifyOfficers(other, "&bBang &e" + fresh.getName() + " &bmuốn kết Liên Minh! Vào GUI Liên Minh nhập tên bang để đồng ý.");
                }
            }));
        }
        menu.setButton(22, backButton(), p -> openDashboard(p, team));
        player.openInventory(menu.getInventory());
    }

    private void openBrowseTeamsMenu(Player player) {
        SoraMenuHolder menu = new SoraMenuHolder(54, "&8Danh Sách Bang Tuyển Quân");
        int slot = 0;
        for (TeamData t : plugin.getTeamManager().getAllTeams()) {
            if (slot >= 45) break;
            if (t.getRecruitmentMode() == RecruitmentMode.CLOSED) continue;
            LevelDefinition def = plugin.getLevelManager().getLevel(t.getLevel());
            menu.setButton(slot++, ItemUtil.button(Material.WHITE_BANNER,
                    "&e&l" + t.getName() + " &8(Lv." + t.getLevel() + ")",
                    List.of(
                            "&7Sĩ số: &a" + t.getMembers().size() + "/" + def.maxMembers(),
                            "&7Chế độ: &b" + t.getRecruitmentMode().displayName(),
                            "&7Khẩu hiệu: &f" + t.getSlogan(),
                            "",
                            "&a▸ Bấm để xin gia nhập"
                    )), p -> {
                p.closeInventory();
                plugin.getTeamManager().requestJoinOrAutoJoin(p, t);
            });
        }
        menu.setButton(49, backButton(), this::openNoTeamMenu);
        player.openInventory(menu.getInventory());
    }

    private void openInvitesMenu(Player player) {
        SoraMenuHolder menu = new SoraMenuHolder(27, "&8Hộp Thư Lời Mời Bang");
        int slot = 10;
        long now = System.currentTimeMillis();
        for (TeamData t : plugin.getTeamManager().getAllTeams()) {
            if (slot > 16) break;
            Long exp = t.getPendingInvites().get(player.getUniqueId());
            if (exp == null || exp < now) continue;
            menu.setButton(slot++, ItemUtil.button(Material.PAPER, "&aLời mời từ &e" + t.getName(), List.of(
                    "&7Cấp bang: Lv." + t.getLevel(),
                    "&a▸ Bấm để chấp nhận gia nhập"
            )), p -> {
                p.closeInventory();
                plugin.getTeamManager().acceptInvite(p, t);
            });
        }
        menu.setButton(22, backButton(), this::openNoTeamMenu);
        player.openInventory(menu.getInventory());
    }

    private void openAuditLogMenu(Player player, TeamData team, String category, Runnable onBack) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            List<AuditEntry> logs = plugin.getDatabaseManager().getAuditLogs(team.getId(), category, 30);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                openAuditLogMenuWithData(player, team, category, onBack, logs);
            });
        });
    }

    private void openAuditLogMenuWithData(Player player, TeamData team, String category, Runnable onBack, List<AuditEntry> logs) {
        SoraMenuHolder menu = new SoraMenuHolder(54, "&8Nhật Ký " + ("BANK".equals(category) ? "Quỹ Bang" : "Kho Bang"));
        int slot = 0;
        for (AuditEntry e : logs) {
            if (slot >= 45) break;
            menu.setButton(slot++, ItemUtil.button(Material.PAPER,
                    "&e" + e.actorName() + " &8[" + e.action() + "]",
                    List.of(
                            "&f" + e.detail(),
                            "&7Thời gian: &f" + TextUtil.formatTimeVN(e.timestamp())
                    )), null);
        }
        menu.setButton(49, backButton(), p -> onBack.run());
        player.openInventory(menu.getInventory());
    }

    public void openConfirmMenu(Player player, String title, Runnable onConfirm, Runnable onCancel) {
        SoraMenuHolder menu = new SoraMenuHolder(27, title);
        menu.setButton(11, ItemUtil.button(Material.LIME_CONCRETE, "&a&lXÁC NHẬN", List.of("&7Bấm để đồng ý")), p -> onConfirm.run());
        menu.setButton(15, ItemUtil.button(Material.RED_CONCRETE, "&c&lHỦY / TỪ CHỐI", List.of("&7Bấm để hủy bỏ")), p -> onCancel.run());
        player.openInventory(menu.getInventory());
    }

    private TeamData verifyLiveMember(Player p, UUID teamId, TeamRank minRank) {
        TeamData fresh = plugin.getTeamManager().getPlayerTeam(p.getUniqueId());
        if (fresh == null || !fresh.getId().equals(teamId) || fresh.isDisbanding()) {
            plugin.getTeamManager().msg(p, "&cBạn không còn thuộc bang này hoặc bang đang giải tán.");
            return null;
        }
        if (minRank != null) {
            MemberStats ms = fresh.getMembers().get(p.getUniqueId());
            if (ms == null || !ms.getRank().isAtLeast(minRank)) {
                plugin.getTeamManager().msg(p, "&cBạn không còn đủ chức vụ để thực hiện thao tác này.");
                return null;
            }
        }
        return fresh;
    }

    private ItemStack backButton() {
        return ItemUtil.button(Material.ARROW, "&e« Quay Lại", List.of("&7Trở về màn hình trước"));
    }
}

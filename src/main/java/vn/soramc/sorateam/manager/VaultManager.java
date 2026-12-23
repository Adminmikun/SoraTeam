package vn.soramc.sorateam.manager;

import org.bukkit.Bukkit;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import vn.soramc.sorateam.SoraTeamPlugin;
import vn.soramc.sorateam.model.LevelDefinition;
import vn.soramc.sorateam.model.MemberStats;
import vn.soramc.sorateam.model.TeamData;
import vn.soramc.sorateam.model.TeamRank;
import vn.soramc.sorateam.security.SoraPermission;
import vn.soramc.sorateam.util.ItemUtil;
import vn.soramc.sorateam.util.TextUtil;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Kho Bang Siêu To (PV Chung 54 slot thuần, mở từ Lv.6):
 * - Dùng chung 1 live Inventory instance cho mỗi (teamId, page) -> chống dupe 2 người mở song song.
 * - Lưu dạng GZIP binary BLOB (ItemStack.serializeAsBytes()) vào SQLite WAL.
 * - Khóa cứng Staff Read-Only, Withdraw-Only, Corrupted Read-Only (chống ghi đè mất đồ),
 *   kiểm tra lại tư cách thành viên/quyền ngay lúc click/drag và giải cứu item trên cursor.
 */
public class VaultManager implements Listener {

    public static class SoraVaultHolder implements InventoryHolder {
        private final UUID teamId;
        private final int page;
        private Inventory inventory;

        public SoraVaultHolder(UUID teamId, int page) {
            this.teamId = teamId;
            this.page = page;
        }

        public UUID getTeamId() { return teamId; }
        public int getPage() { return page; }
        @Override public Inventory getInventory() { return inventory; }
        public void setInventory(Inventory inventory) { this.inventory = inventory; }
    }

    private record VaultKey(UUID teamId, int page) {}

    private final SoraTeamPlugin plugin;
    private final ConcurrentHashMap<VaultKey, Inventory> loadedVaults = new ConcurrentHashMap<>();
    private final Set<VaultKey> dirtyVaults = ConcurrentHashMap.newKeySet();
    private final Set<VaultKey> corruptedVaults = ConcurrentHashMap.newKeySet();
    private final Set<UUID> readOnlyViewers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> withdrawOnlyViewers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> adminModifyViewers = ConcurrentHashMap.newKeySet();

    public VaultManager(SoraTeamPlugin plugin) {
        this.plugin = plugin;
    }

    public void startAutoSaveTask() {
        long intervalTicks = Math.max(10L, plugin.getConfig().getLong("vault.auto-save-interval-seconds", 30L)) * 20L;
        Bukkit.getScheduler().runTaskTimer(plugin, this::flushDirtyVaultsAsync, intervalTicks, intervalTicks);
    }

    public boolean unlockNextVaultPage(Player player, TeamData team) {
        synchronized (team) {
            if (team.isDisbanding()) {
                plugin.getTeamManager().msg(player, "&cBang đang giải tán.");
                return false;
            }
            LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
            if (!def.unlockVault()) {
                plugin.getTeamManager().msg(player, "&cKho Bang (PV Chung) chỉ mở khóa khi Bang đạt &eCấp 6&c!");
                return false;
            }
            MemberStats ms = team.getMembers().get(player.getUniqueId());
            if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
                plugin.getTeamManager().msg(player, "&cChỉ Chủ/Phó bang mới được mở thêm trang Kho Bang.");
                return false;
            }
            if (team.getUnlockedVaultPages() >= def.maxVaultPages()) {
                plugin.getTeamManager().msg(player, "&eBang đã mở hết số trang Kho tối đa của cấp hiện tại (" + def.maxVaultPages() + " trang).");
                return false;
            }
            int coinCost = plugin.getConfig().getInt("vault.unlock-page-coin-cost", 10);
            if (coinCost > 0 && !plugin.getEconomyHook().takeCoin(player.getUniqueId(), coinCost)) {
                plugin.getTeamManager().msg(player, "&cCần &6" + coinCost + " Coin &cđể mở thêm trang PV Chung!");
                return false;
            }
            int newPage = team.getUnlockedVaultPages() + 1;
            team.setUnlockedVaultPages(newPage);
            ms.addCoinContributed(coinCost);
            plugin.getDatabaseManager().saveMemberAsync(team.getId(), ms);
            plugin.getDatabaseManager().saveTeamAsync(team);
            plugin.getDatabaseManager().insertAuditLogAsync(team.getId(), "VAULT", player.getName(), "UNLOCK_PAGE",
                    "Mở PV Chung Trang " + newPage + " (-" + coinCost + " Coin)",
                    plugin.getConfig().getInt("vault.max-audit-entries", 30));
            plugin.getTeamManager().broadcastTeam(team, "&6" + player.getName() + " &fđã mở khóa &eKho Bang (PV Chung) Trang " + newPage + "&f!");
            return true;
        }
    }

    public void openVault(Player player, TeamData team, int page, boolean staffReadOnly, boolean adminModify) {
        if (team.isDisbanding()) {
            plugin.getTeamManager().msg(player, "&cBang đang giải tán, không thể mở kho.");
            return;
        }
        if (page < 1) return;

        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        boolean withdrawOnly = false;

        if (!staffReadOnly && !adminModify) {
            if (!SoraPermission.PLAYER_VAULT.has(player)) {
                plugin.getTeamManager().msg(player, "&cBạn không có quyền mở Kho Bang.");
                return;
            }
            if (page > team.getUnlockedVaultPages()) {
                plugin.getTeamManager().msg(player, "&cTrang Kho này chưa được mở khóa.");
                return;
            }
            MemberStats ms = team.getMembers().get(player.getUniqueId());
            if (ms == null) return;
            if (team.getAdminOnlyVaultPages().contains(page) && !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
                plugin.getTeamManager().msg(player, "&cTrang Kho #" + page + " chỉ dành cho Chủ Bang và Phó Bang!");
                return;
            }
            if (!def.unlockVault() || page > def.maxVaultPages()) {
                withdrawOnly = true;
                plugin.getTeamManager().msg(player, "&eTrang Kho #" + page + " đang ở chế độ CHỈ RÚT ĐỒ (do bang bị hạ cấp).");
            }
        }

        Inventory inv = getOrLoadVault(team, page);
        VaultKey key = new VaultKey(team.getId(), page);
        boolean isCorrupted = corruptedVaults.contains(key);

        if (isCorrupted) {
            readOnlyViewers.add(player.getUniqueId());
            withdrawOnlyViewers.remove(player.getUniqueId());
            adminModifyViewers.remove(player.getUniqueId());
            plugin.getTeamManager().msg(player, "&cTrang Kho #" + page + " gặp lỗi giải mã vật phẩm nên đang bị khóa &eCHỈ XEM&c để bảo toàn dữ liệu! Hãy báo Admin.");
        } else if (staffReadOnly) {
            readOnlyViewers.add(player.getUniqueId());
            withdrawOnlyViewers.remove(player.getUniqueId());
            adminModifyViewers.remove(player.getUniqueId());
        } else if (adminModify) {
            adminModifyViewers.add(player.getUniqueId());
            readOnlyViewers.remove(player.getUniqueId());
            withdrawOnlyViewers.remove(player.getUniqueId());
        } else if (withdrawOnly) {
            withdrawOnlyViewers.add(player.getUniqueId());
            readOnlyViewers.remove(player.getUniqueId());
            adminModifyViewers.remove(player.getUniqueId());
        } else {
            readOnlyViewers.remove(player.getUniqueId());
            withdrawOnlyViewers.remove(player.getUniqueId());
            adminModifyViewers.remove(player.getUniqueId());
        }
        player.openInventory(inv);
    }

    private Inventory getOrLoadVault(TeamData team, int page) {
        VaultKey key = new VaultKey(team.getId(), page);
        return loadedVaults.computeIfAbsent(key, k -> {
            SoraVaultHolder holder = new SoraVaultHolder(team.getId(), page);
            Inventory inv = Bukkit.createInventory(holder, 54,
                    TextUtil.color("&8Kho Bang &e" + team.getName() + " &8- &6Trang " + page));
            holder.setInventory(inv);
            byte[] data = plugin.getDatabaseManager().loadVaultPageSync(team.getId(), page);
            if (data != null) {
                try {
                    int corruptedSlots = ItemUtil.deserializeInventoryGzip(data, inv);
                    if (corruptedSlots > 0) {
                        corruptedVaults.add(k);
                        plugin.getLogger().severe("Kho Bang " + team.getName() + " trang " + page + " có " + corruptedSlots + " slot lỗi -> khóa Read-Only chống ghi đè DB!");
                    }
                } catch (IOException e) {
                    corruptedVaults.add(k);
                    plugin.getLogger().log(Level.SEVERE, "Lỗi giải mã Kho Bang " + team.getName() + " trang " + page + " -> khóa Read-Only chống ghi đè DB!", e);
                }
            }
            return inv;
        });
    }

    public boolean areAllVaultsEmpty(TeamData team) {
        Set<Integer> pages = new HashSet<>(plugin.getDatabaseManager().getExistingVaultPagesSync(team.getId()));
        for (int p = 1; p <= team.getUnlockedVaultPages(); p++) pages.add(p);
        for (VaultKey k : loadedVaults.keySet()) {
            if (k.teamId().equals(team.getId())) pages.add(k.page());
        }

        for (int p : pages) {
            VaultKey key = new VaultKey(team.getId(), p);
            if (corruptedVaults.contains(key)) {
                return false; // Fail-closed: không cho giải tán nếu trang kho bị lỗi giải mã
            }
            Inventory loaded = loadedVaults.get(key);
            if (loaded != null) {
                if (!ItemUtil.isInventoryEmpty(loaded)) return false;
                // Chặn giải tán nếu có người đang cầm vật phẩm trên cursor trong kho
                for (HumanEntity viewer : loaded.getViewers()) {
                    ItemStack cursor = viewer.getItemOnCursor();
                    if (cursor != null && !cursor.getType().isAir()) {
                        return false;
                    }
                }
            } else {
                byte[] data = plugin.getDatabaseManager().loadVaultPageSync(team.getId(), p);
                if (data != null && data.length > 0) {
                    Inventory tmp = Bukkit.createInventory(null, 54);
                    try {
                        int corruptedSlots = ItemUtil.deserializeInventoryGzip(data, tmp);
                        if (corruptedSlots > 0) return false; // Fail-closed
                        if (!ItemUtil.isInventoryEmpty(tmp)) return false;
                    } catch (IOException ex) {
                        plugin.getLogger().log(Level.SEVERE, "Fail-closed areAllVaultsEmpty cho bang " + team.getName() + " trang " + p, ex);
                        return false; // Fail-closed
                    }
                }
            }
        }
        return true;
    }

    /**
     * Đóng Kho Bang ngay lập tức cho 1 người chơi khi bị kick, rời bang hoặc hạ chức.
     */
    public void closeVaultIfViewing(UUID playerId, UUID teamId) {
        Player p = Bukkit.getPlayer(playerId);
        if (p == null) return;
        if (p.getOpenInventory().getTopInventory().getHolder() instanceof SoraVaultHolder holder) {
            if (holder.getTeamId().equals(teamId)) {
                rescueCursorItem(p, p.getOpenInventory().getTopInventory(), false);
                p.closeInventory();
            }
        }
    }

    /**
     * Đóng Kho Bang trang adminOnly đối với các thành viên không còn quyền ADMIN.
     */
    public void enforceAdminOnlyPage(UUID teamId, int page) {
        VaultKey key = new VaultKey(teamId, page);
        Inventory inv = loadedVaults.get(key);
        if (inv == null) return;
        TeamData team = plugin.getTeamManager().getTeam(teamId);
        if (team == null) return;
        for (HumanEntity viewer : new ArrayList<>(inv.getViewers())) {
            if (!(viewer instanceof Player p)) continue;
            if (readOnlyViewers.contains(p.getUniqueId()) || adminModifyViewers.contains(p.getUniqueId())) continue;
            MemberStats ms = team.getMembers().get(p.getUniqueId());
            if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
                rescueCursorItem(p, inv, false);
                p.closeInventory();
                plugin.getTeamManager().msg(p, "&eTrang Kho #" + page + " vừa được khóa chỉ dành cho Chủ/Phó bang.");
            }
        }
    }

    public void closeAllViewersAndUnload(UUID teamId) {
        for (Map.Entry<VaultKey, Inventory> e : new ArrayList<>(loadedVaults.entrySet())) {
            if (e.getKey().teamId().equals(teamId)) {
                dirtyVaults.remove(e.getKey());
                loadedVaults.remove(e.getKey());
                corruptedVaults.remove(e.getKey());
                for (HumanEntity viewer : new ArrayList<>(e.getValue().getViewers())) {
                    if (viewer instanceof Player p) {
                        rescueCursorItem(p, e.getValue(), false);
                    }
                    viewer.closeInventory();
                }
            }
        }
    }

    private void rescueCursorItem(Player viewer, Inventory vault, boolean allowVaultDeposit) {
        ItemStack cursor = viewer.getItemOnCursor();
        if (cursor == null || cursor.getType().isAir()) return;
        viewer.setItemOnCursor(null);

        Map<Integer, ItemStack> leftover;
        if (allowVaultDeposit && vault != null) {
            leftover = vault.addItem(cursor);
            if (!leftover.isEmpty()) {
                for (ItemStack rem : leftover.values()) {
                    Map<Integer, ItemStack> playerRem = viewer.getInventory().addItem(rem);
                    playerRem.values().forEach(drop -> viewer.getWorld().dropItemNaturally(viewer.getLocation(), drop));
                }
            }
        } else {
            leftover = viewer.getInventory().addItem(cursor);
            leftover.values().forEach(drop -> viewer.getWorld().dropItemNaturally(viewer.getLocation(), drop));
        }
    }

    private boolean verifyLiveAccess(Player player, SoraVaultHolder holder) {
        UUID uid = player.getUniqueId();
        VaultKey key = new VaultKey(holder.getTeamId(), holder.getPage());
        if (corruptedVaults.contains(key)) {
            return false;
        }
        TeamData team = plugin.getTeamManager().getTeam(holder.getTeamId());
        if (team == null || team.isDisbanding()) {
            player.closeInventory();
            return false;
        }
        if (adminModifyViewers.contains(uid)) {
            return SoraPermission.ADMIN_VAULT_MODIFY.has(player);
        }
        MemberStats ms = team.getMembers().get(uid);
        if (ms == null) {
            rescueCursorItem(player, player.getOpenInventory().getTopInventory(), false);
            player.closeInventory();
            plugin.getTeamManager().msg(player, "&cBạn không còn là thành viên của bang này.");
            return false;
        }
        if (team.getAdminOnlyVaultPages().contains(holder.getPage()) && !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
            rescueCursorItem(player, player.getOpenInventory().getTopInventory(), false);
            player.closeInventory();
            plugin.getTeamManager().msg(player, "&cTrang Kho #" + holder.getPage() + " chỉ dành cho Chủ Bang và Phó Bang.");
            return false;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVaultClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof SoraVaultHolder holder)) return;
        if (!(event.getWhoClicked() instanceof Player player)) return;

        // Staff Read-Only / Corrupted Read-Only: khóa cứng toàn bộ thao tác
        if (readOnlyViewers.contains(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (!verifyLiveAccess(player, holder)) {
            event.setCancelled(true);
            return;
        }

        boolean clickedTop = event.getClickedInventory() != null
                && event.getClickedInventory().equals(event.getView().getTopInventory());
        InventoryAction action = event.getAction();
        ClickType click = event.getClick();

        // Withdraw-only khi bị hạ cấp: chặn MỌI hành vi đưa đồ vào kho (kể cả phím 1-9, F offhand, shift, collect)
        if (withdrawOnlyViewers.contains(player.getUniqueId())) {
            boolean shiftFromBottom = !clickedTop && (event.isShiftClick() || action == InventoryAction.MOVE_TO_OTHER_INVENTORY);
            boolean topInsert = clickedTop && (
                    click == ClickType.NUMBER_KEY
                            || click == ClickType.SWAP_OFFHAND
                            || action == InventoryAction.HOTBAR_SWAP
                            || action == InventoryAction.PLACE_ALL
                            || action == InventoryAction.PLACE_ONE
                            || action == InventoryAction.PLACE_SOME
                            || action == InventoryAction.SWAP_WITH_CURSOR
                            || (event.getCursor() != null && !event.getCursor().getType().isAir())
            );
            boolean collectFromTop = action == InventoryAction.COLLECT_TO_CURSOR;
            if (shiftFromBottom || topInsert || collectFromTop) {
                event.setCancelled(true);
                return;
            }
        }

        boolean affectsTop = clickedTop
                || action == InventoryAction.MOVE_TO_OTHER_INVENTORY
                || action == InventoryAction.COLLECT_TO_CURSOR;
        if (!affectsTop) {
            return;
        }

        VaultKey key = new VaultKey(holder.getTeamId(), holder.getPage());
        dirtyVaults.add(key);

        // Ghi log audit đầy đủ (cả current, cursor đặt vào ô trống, lẫn hotbar swap)
        ItemStack logged = event.getCurrentItem();
        if ((logged == null || logged.getType().isAir()) && event.getCursor() != null && !event.getCursor().getType().isAir()) {
            logged = event.getCursor();
        } else if ((logged == null || logged.getType().isAir()) && click == ClickType.NUMBER_KEY && event.getHotbarButton() >= 0) {
            logged = player.getInventory().getItem(event.getHotbarButton());
        } else if ((logged == null || logged.getType().isAir()) && click == ClickType.SWAP_OFFHAND) {
            logged = player.getInventory().getItemInOffHand();
        }
        if (logged != null && !logged.getType().isAir()) {
            plugin.getDatabaseManager().insertAuditLogAsync(
                    holder.getTeamId(), "VAULT", player.getName(), action.name(),
                    "Trang " + holder.getPage() + ": " + logged.getAmount() + "x " + logged.getType().name(),
                    plugin.getConfig().getInt("vault.max-audit-entries", 30)
            );
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVaultDrag(InventoryDragEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof SoraVaultHolder holder)) return;
        if (!(event.getWhoClicked() instanceof Player player)) return;

        if (readOnlyViewers.contains(player.getUniqueId()) || withdrawOnlyViewers.contains(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (!verifyLiveAccess(player, holder)) {
            event.setCancelled(true);
            return;
        }
        boolean affectsTop = event.getRawSlots().stream().anyMatch(s -> s < event.getView().getTopInventory().getSize());
        if (affectsTop) {
            dirtyVaults.add(new VaultKey(holder.getTeamId(), holder.getPage()));
            ItemStack oldCursor = event.getOldCursor();
            if (oldCursor != null && !oldCursor.getType().isAir()) {
                plugin.getDatabaseManager().insertAuditLogAsync(
                        holder.getTeamId(), "VAULT", player.getName(), "DRAG",
                        "Trang " + holder.getPage() + ": " + oldCursor.getAmount() + "x " + oldCursor.getType().name(),
                        plugin.getConfig().getInt("vault.max-audit-entries", 30)
                );
            }
        }
    }

    @EventHandler
    public void onVaultClose(InventoryCloseEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof SoraVaultHolder holder)) return;
        UUID playerId = event.getPlayer().getUniqueId();
        readOnlyViewers.remove(playerId);
        withdrawOnlyViewers.remove(playerId);
        adminModifyViewers.remove(playerId);

        TeamData team = plugin.getTeamManager().getTeam(holder.getTeamId());
        if (team == null || team.isDisbanding()) return;

        VaultKey key = new VaultKey(holder.getTeamId(), holder.getPage());
        if (corruptedVaults.contains(key)) return;
        if (event.getView().getTopInventory().getViewers().size() <= 1 && dirtyVaults.remove(key)) {
            saveVaultKeyAsync(key, event.getView().getTopInventory());
        }
    }

    public void flushDirtyVaultsAsync() {
        for (VaultKey key : new ArrayList<>(dirtyVaults)) {
            if (corruptedVaults.contains(key)) {
                dirtyVaults.remove(key);
                continue;
            }
            Inventory inv = loadedVaults.get(key);
            if (inv != null && dirtyVaults.remove(key)) {
                saveVaultKeyAsync(key, inv);
            }
        }
    }

    private void saveVaultKeyAsync(VaultKey key, Inventory inv) {
        if (corruptedVaults.contains(key)) return;
        TeamData team = plugin.getTeamManager().getTeam(key.teamId());
        boolean adminOnly = team != null && team.getAdminOnlyVaultPages().contains(key.page());
        try {
            byte[] bytes = ItemUtil.serializeInventoryGzip(inv);
            plugin.getDatabaseManager().saveVaultPageAsync(key.teamId(), key.page(), adminOnly, bytes);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Lỗi nén kho bang khi lưu async", e);
        }
    }

    public void saveAllSyncOnShutdown() {
        for (Map.Entry<VaultKey, Inventory> e : loadedVaults.entrySet()) {
            VaultKey key = e.getKey();
            boolean isCorrupted = corruptedVaults.contains(key);
            for (HumanEntity v : new ArrayList<>(e.getValue().getViewers())) {
                if (v instanceof Player p) {
                    boolean canDeposit = !isCorrupted && !readOnlyViewers.contains(p.getUniqueId()) && !withdrawOnlyViewers.contains(p.getUniqueId());
                    rescueCursorItem(p, e.getValue(), canDeposit);
                }
                v.closeInventory();
            }
            if (isCorrupted) {
                plugin.getLogger().warning("Bỏ qua lưu trang kho lỗi " + key + " khi tắt server để bảo toàn dữ liệu gốc trong SQLite.");
                continue;
            }
            TeamData team = plugin.getTeamManager().getTeam(key.teamId());
            boolean adminOnly = team != null && team.getAdminOnlyVaultPages().contains(key.page());
            try {
                byte[] bytes = ItemUtil.serializeInventoryGzip(e.getValue());
                plugin.getDatabaseManager().saveVaultPageSync(key.teamId(), key.page(), adminOnly, bytes);
            } catch (IOException ex) {
                plugin.getLogger().log(Level.SEVERE, "Lỗi lưu đồng bộ kho bang khi tắt server", ex);
            }
        }
        loadedVaults.clear();
        dirtyVaults.clear();
        corruptedVaults.clear();
        readOnlyViewers.clear();
        withdrawOnlyViewers.clear();
        adminModifyViewers.clear();
    }
}

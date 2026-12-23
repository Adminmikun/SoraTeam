package vn.soramc.sorateam.manager;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import vn.soramc.sorateam.SoraTeamPlugin;
import vn.soramc.sorateam.api.SoraTeamAPI;
import vn.soramc.sorateam.api.SoraTeamEvents;
import vn.soramc.sorateam.model.*;
import vn.soramc.sorateam.security.SoraPermission;
import vn.soramc.sorateam.util.ItemUtil;
import vn.soramc.sorateam.util.TextUtil;

import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public class TeamManager implements SoraTeamAPI {
    private static final double MAX_BANK_BALANCE = 1_000_000_000_000.0;
    private final SoraTeamPlugin plugin;
    private volatile String msgPrefix = "&8[&b&lSoraTeam&8] &r";

    private final ConcurrentHashMap<UUID, TeamData> teamsById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, UUID> teamIdByLowerName = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, UUID> playerToTeam = new ConcurrentHashMap<>();
    private final Set<UUID> teamChatToggled = ConcurrentHashMap.newKeySet();
    private final Set<UUID> chatSpyToggled = ConcurrentHashMap.newKeySet();

    public TeamManager(SoraTeamPlugin plugin) {
        this.plugin = plugin;
    }

    public void loadAll() {
        teamsById.clear();
        teamIdByLowerName.clear();
        playerToTeam.clear();

        Map<UUID, TeamData> loaded = plugin.getDatabaseManager().loadAllTeams();
        for (TeamData t : loaded.values()) {
            teamsById.put(t.getId(), t);
            teamIdByLowerName.put(t.getName().toLowerCase(Locale.ROOT), t.getId());
            for (UUID memberUuid : t.getMembers().keySet()) {
                playerToTeam.put(memberUuid, t.getId());
            }
            long expireMs = Math.max(1L, plugin.getConfig().getLong("recruitment.request-expire-days", 7L)) * 86_400_000L;
            long cutoff = System.currentTimeMillis() - expireMs;
            t.getJoinRequests().entrySet().removeIf(req -> {
                if (req.getValue() < cutoff) {
                    plugin.getDatabaseManager().deleteJoinRequestAsync(t.getId(), req.getKey());
                    return true;
                }
                return false;
            });
            for (ChunkKey ck : t.getClaims()) {
                plugin.getClaimManager().registerLoadedClaim(ck, t.getId());
            }
        }
    }

    public Collection<TeamData> getAllTeams() {
        return Collections.unmodifiableCollection(teamsById.values());
    }

    public TeamData getTeam(UUID teamId) {
        return teamId == null ? null : teamsById.get(teamId);
    }

    public TeamData findTeamByName(String rawName) {
        if (rawName == null) return null;
        UUID id = teamIdByLowerName.get(rawName.toLowerCase(Locale.ROOT));
        return id == null ? null : teamsById.get(id);
    }

    public TeamData getPlayerTeam(UUID playerUuid) {
        if (playerUuid == null) return null;
        UUID id = playerToTeam.get(playerUuid);
        return id == null ? null : teamsById.get(id);
    }

    public boolean isTeamChatEnabled(UUID uuid) { return teamChatToggled.contains(uuid); }
    public boolean toggleTeamChat(UUID uuid) {
        if (!teamChatToggled.add(uuid)) {
            teamChatToggled.remove(uuid);
            return false;
        }
        return true;
    }
    public boolean isChatSpyEnabled(UUID uuid) { return chatSpyToggled.contains(uuid); }
    public boolean toggleChatSpy(UUID uuid) {
        if (!chatSpyToggled.add(uuid)) {
            chatSpyToggled.remove(uuid);
            return false;
        }
        return true;
    }
    public Set<UUID> getChatSpyUsers() { return chatSpyToggled; }

    public void handleQuitCleanup(UUID uuid) {
        teamChatToggled.remove(uuid);
        chatSpyToggled.remove(uuid);
    }

    /**
     * Kiểm tra hợp lệ tên Bang (lọc sạch legacy &, hex &#, MiniMessage <...>).
     */
    public String validateTeamName(String rawInput) {
        String clean = TextUtil.stripAllColors(rawInput);
        int minLen = plugin.getConfig().getInt("team.min-name-length", 3);
        int maxLen = plugin.getConfig().getInt("team.max-name-length", 16);
        String regex = plugin.getConfig().getString("team.name-regex", "^[a-zA-Z0-9_]+$");

        if (clean.length() < minLen || clean.length() > maxLen) {
            return "Tên bang phải dài từ " + minLen + " đến " + maxLen + " ký tự (không tính mã màu).";
        }
        if (!Pattern.matches(regex, clean)) {
            return "Tên bang chỉ được chứa chữ cái, số và dấu gạch dưới (_).";
        }
        List<String> banned = plugin.getConfig().getStringList("team.prohibited-names");
        String lower = clean.toLowerCase(Locale.ROOT);
        for (String b : banned) {
            if (lower.contains(b.toLowerCase(Locale.ROOT))) {
                return "Tên bang chứa từ ngữ bị cấm (" + b + ").";
            }
        }
        if (teamIdByLowerName.containsKey(lower)) {
            return "Tên bang '" + clean + "' đã tồn tại!";
        }
        return null;
    }

    public boolean createTeam(Player player, String rawName) {
        if (!SoraPermission.PLAYER_CREATE.has(player)) {
            msg(player, "&cBạn không có quyền tạo bang.");
            return false;
        }
        if (getPlayerTeam(player.getUniqueId()) != null) {
            msg(player, "&cBạn đã ở trong một bang rồi!");
            return false;
        }
        String err = validateTeamName(rawName);
        if (err != null) {
            msg(player, "&c" + err);
            return false;
        }
        String cleanName = TextUtil.stripAllColors(rawName);
        double cost = plugin.getConfig().getDouble("team.create-cost-money", 1_000_000.0);
        if (cost > 0 && !plugin.getEconomyHook().hasMoney(player, cost)) {
            msg(player, "&cBạn cần đủ &e" + TextUtil.formatMoneyExact(cost) + "$ &cđể tạo bang Lv.1!");
            return false;
        }

        SoraTeamEvents.SoraTeamCreateEvent event = new SoraTeamEvents.SoraTeamCreateEvent(player, cleanName);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) return false;

        if (cost > 0 && !plugin.getEconomyHook().withdrawMoney(player, cost)) {
            msg(player, "&cKhông thể trừ tiền tạo bang. Vui lòng thử lại.");
            return false;
        }

        UUID teamId = UUID.randomUUID();
        TeamData team = new TeamData(teamId, cleanName);
        MemberStats owner = new MemberStats(player.getUniqueId(), player.getName(), TeamRank.OWNER, System.currentTimeMillis());
        team.getMembers().put(player.getUniqueId(), owner);

        teamsById.put(teamId, team);
        teamIdByLowerName.put(cleanName.toLowerCase(Locale.ROOT), teamId);
        playerToTeam.put(player.getUniqueId(), teamId);

        plugin.getDatabaseManager().saveTeamAsync(team);
        plugin.getDatabaseManager().saveMemberAsync(teamId, owner);
        plugin.getDatabaseManager().insertAuditLogAsync(teamId, "BANK", player.getName(), "CREATE",
                "Tạo bang tốn " + TextUtil.formatMoneyExact(cost) + "$", 30);

        msg(player, "&aChúc mừng! Bạn đã tạo bang &e" + cleanName + " &a(Cấp 1 - Mở Chat Bang)!");
        if (plugin.getConfig().getBoolean("discord.announce-create", true)) {
            plugin.getDiscordWebhookHook().sendEmbedAsync(
                    "Bang Hội Mới Thành Lập!",
                    "Người chơi **" + player.getName() + "** vừa sáng lập bang **" + cleanName + "**!",
                    0x55FF55
            );
        }
        return true;
    }

    public boolean renameTeam(Player player, TeamData team, String rawNewName) {
        if (!SoraPermission.PLAYER_RENAME.has(player)) {
            msg(player, "&cBạn không có quyền đổi tên bang.");
            return false;
        }
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms == null || ms.getRank() != TeamRank.OWNER) {
            msg(player, "&cChỉ Chủ Bang mới được đổi tên bang.");
            return false;
        }
        long cdHours = plugin.getConfig().getLong("team.rename-cooldown-hours", 24L);
        long now = System.currentTimeMillis();
        if (!SoraPermission.BYPASS_COOLDOWN.has(player) && now - team.getLastRenameAt() < cdHours * 3600_000L) {
            long remainMin = ((team.getLastRenameAt() + cdHours * 3600_000L) - now) / 60_000L;
            msg(player, "&cBang vừa đổi tên gần đây. Chờ thêm &e" + remainMin + " phút&c.");
            return false;
        }
        String err = validateTeamName(rawNewName);
        if (err != null) {
            msg(player, "&c" + err);
            return false;
        }
        String cleanNew = TextUtil.stripAllColors(rawNewName);
        double cost = plugin.getConfig().getDouble("team.rename-cost-money", 500_000.0);
        boolean payFromBank = plugin.getConfig().getBoolean("team.rename-pay-from-bank", false);

        if (payFromBank) {
            if (team.getBankBalance() < cost) {
                msg(player, "&cQuỹ bang cần ít nhất &e" + TextUtil.formatMoneyExact(cost) + "$ &cđể đổi tên.");
                return false;
            }
        } else if (cost > 0 && !plugin.getEconomyHook().hasMoney(player, cost)) {
            msg(player, "&cBạn cần đủ &e" + TextUtil.formatMoneyExact(cost) + "$ &cđể đổi tên bang.");
            return false;
        }

        String oldName = team.getName();
        SoraTeamEvents.SoraTeamRenameEvent event = new SoraTeamEvents.SoraTeamRenameEvent(team.getId(), oldName, cleanNew);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled() || team.isDisbanding()) return false;
        if (teamIdByLowerName.containsKey(cleanNew.toLowerCase(Locale.ROOT))) {
            msg(player, "&cTên bang &e" + cleanNew + " &cđã tồn tại!");
            return false;
        }

        synchronized (team) {
            if (team.isDisbanding()) return false;
            if (payFromBank) {
                if (team.getBankBalance() < cost) {
                    msg(player, "&cQuỹ bang không đủ để đổi tên.");
                    return false;
                }
                team.setBankBalance(team.getBankBalance() - cost);
            } else if (cost > 0 && !plugin.getEconomyHook().withdrawMoney(player, cost)) {
                msg(player, "&cKhông thể trừ phí đổi tên.");
                return false;
            }
            teamIdByLowerName.remove(oldName.toLowerCase(Locale.ROOT));
            team.setName(cleanNew);
            team.setLastRenameAt(now);
            teamIdByLowerName.put(cleanNew.toLowerCase(Locale.ROOT), team.getId());
        }

        plugin.getDatabaseManager().saveTeamAsync(team);
        plugin.getDatabaseManager().insertAuditLogAsync(team.getId(), "BANK", player.getName(), "RENAME",
                oldName + " -> " + cleanNew + " (-" + TextUtil.formatMoneyExact(cost) + "$)", 30);

        broadcastTeam(team, "&aChủ bang &e" + player.getName() + " &ađã đổi tên bang thành &e" + cleanNew + "&a!");
        return true;
    }

    public boolean disbandTeam(Player actor, TeamData team, boolean forceAdmin) {
        if (!forceAdmin) {
            MemberStats ms = team.getMembers().get(actor.getUniqueId());
            if (ms == null || ms.getRank() != TeamRank.OWNER) {
                msg(actor, "&cChỉ Chủ Bang mới có quyền giải tán bang.");
                return false;
            }
            if (!plugin.getVaultManager().areAllVaultsEmpty(team)) {
                msg(actor, "&cKhông thể giải tán khi Kho Bang (PV Chung) vẫn còn đồ! Hãy rút hết đồ trước.");
                return false;
            }
        }
        if (!forceAdmin && plugin.getWarManager().isTeamInWarOrQueue(team.getId())) {
            msg(actor, "&cKhông thể giải tán bang khi đang trong hàng chờ hoặc trận /teamchien!");
            return false;
        }

        SoraTeamEvents.SoraTeamDisbandEvent event = new SoraTeamEvents.SoraTeamDisbandEvent(team.getId(), team.getName());
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) return false;

        team.setDisbanding(true);
        if (forceAdmin && plugin.getWarManager().isTeamInWarOrQueue(team.getId())) {
            plugin.getWarManager().forceCancelTeam(team.getId());
        }
        plugin.getVaultManager().closeAllViewersAndUnload(team.getId());
        plugin.getClaimManager().unclaimAllForTeam(team);

        for (UUID allyId : new ArrayList<>(team.getAllies())) {
            TeamData ally = getTeam(allyId);
            if (ally != null) ally.getAllies().remove(team.getId());
            plugin.getDatabaseManager().saveAllyPairAsync(team.getId(), allyId, false);
        }
        for (UUID memberUuid : new ArrayList<>(team.getMembers().keySet())) {
            playerToTeam.remove(memberUuid);
            teamChatToggled.remove(memberUuid);
            plugin.getChatPromptManager().cancel(memberUuid);
            Player p = Bukkit.getPlayer(memberUuid);
            if (p != null) {
                msg(p, "&cBang &e" + team.getName() + " &cđã bị giải tán.");
            }
        }

        teamsById.remove(team.getId());
        teamIdByLowerName.remove(team.getName().toLowerCase(Locale.ROOT));
        plugin.getDatabaseManager().deleteTeamAsync(team.getId());
        return true;
    }

    public boolean depositBank(Player player, TeamData team, double rawAmount) {
        if (!SoraPermission.PLAYER_BANK_DEPOSIT.has(player)) {
            msg(player, "&cBạn không có quyền nạp quỹ bang.");
            return false;
        }
        if (!Double.isFinite(rawAmount)) {
            msg(player, "&cSố tiền nạp không hợp lệ.");
            return false;
        }
        double amount = Math.floor(rawAmount);
        if (amount < 1.0) {
            msg(player, "&cSố tiền nạp tối thiểu là &e1$&c.");
            return false;
        }

        double hwmDelta;
        long econPts;
        synchronized (team) {
            if (team.isDisbanding()) {
                msg(player, "&cBang đang giải tán.");
                return false;
            }
            if (!team.isMember(player.getUniqueId())) {
                msg(player, "&cBạn không còn là thành viên bang này.");
                return false;
            }
            double newBal = team.getBankBalance() + amount;
            if (!Double.isFinite(newBal) || newBal > MAX_BANK_BALANCE) {
                msg(player, "&cQuỹ bang đã chạm giới hạn tối đa!");
                return false;
            }
            if (!plugin.getEconomyHook().withdrawMoney(player, amount)) {
                msg(player, "&cBạn không đủ tiền để nạp &e" + TextUtil.formatMoneyExact(amount) + "$&c.");
                return false;
            }
            double oldHwm = team.getBankHighWaterMark();
            team.setBankBalance(newBal);
            double newHwm = team.getBankHighWaterMark();
            hwmDelta = Math.max(0.0, newHwm - oldHwm);
            // Tính điểm theo hiệu số bậc thang HWM (chống chia nhỏ 0.5$ để làm tròn lên điểm kinh tế)
            long rate = plugin.getScoringManager().getEconPer100k();
            long oldBuckets = (long) Math.floor((oldHwm / 100_000.0) * rate);
            long newBuckets = (long) Math.floor((newHwm / 100_000.0) * rate);
            econPts = Math.max(0L, newBuckets - oldBuckets);
            if (econPts > 0) team.addEconomyScore(econPts);
        }

        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null) {
            ms.addMoneyContributed(amount);
            plugin.getDatabaseManager().saveMemberAsync(team.getId(), ms);
        }

        plugin.getDatabaseManager().saveTeamAsync(team);
        plugin.getDatabaseManager().insertAuditLogAsync(team.getId(), "BANK", player.getName(), "DEPOSIT",
                "+" + TextUtil.formatMoneyExact(amount) + "$",
                plugin.getConfig().getInt("vault.max-audit-entries", 30));
        // Chỉ cộng tiến độ nhiệm vụ tuần CONTRIBUTE_MONEY theo hwmDelta (chống rút -> nạp lại farm quest miễn phí!)
        long questDelta = (long) Math.floor(hwmDelta);
        if (questDelta > 0) {
            plugin.getQuestManager().recordProgress(team, TeamQuest.QuestType.CONTRIBUTE_MONEY, questDelta);
        }

        broadcastTeam(team, "&a" + player.getName() + " &fđã nạp &e" + TextUtil.formatMoneyExact(amount) + "$ &fvào Quỹ Bang.");
        return true;
    }

    public boolean withdrawBank(Player player, TeamData team, double rawAmount) {
        if (!SoraPermission.PLAYER_BANK_WITHDRAW.has(player)) {
            msg(player, "&cBạn không có quyền rút quỹ bang.");
            return false;
        }
        if (!Double.isFinite(rawAmount)) {
            msg(player, "&cSố tiền rút không hợp lệ.");
            return false;
        }
        double amount = Math.floor(rawAmount);
        if (amount < 1.0) {
            msg(player, "&cSố tiền rút tối thiểu là &e1$&c.");
            return false;
        }
        synchronized (team) {
            if (team.isDisbanding()) {
                msg(player, "&cBang đang giải tán.");
                return false;
            }
            MemberStats ms = team.getMembers().get(player.getUniqueId());
            if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
                msg(player, "&cChỉ Chủ Bang hoặc Phó Bang mới được rút Quỹ Bang.");
                return false;
            }
            double oldBal = team.getBankBalance();
            if (oldBal < amount) {
                msg(player, "&cQuỹ bang chỉ còn &e" + TextUtil.formatMoneyExact(oldBal) + "$&c.");
                return false;
            }
            team.setBankBalance(oldBal - amount);
            if (!plugin.getEconomyHook().depositMoney(player, amount)) {
                // Rollback quỹ bang nếu Vault/Economy plugin từ chối cộng tiền
                team.setBankBalance(oldBal);
                msg(player, "&cGiao dịch cộng tiền vào ví thất bại, Quỹ Bang đã được hoàn nguyên an toàn.");
                return false;
            }
        }
        plugin.getDatabaseManager().saveTeamAsync(team);
        plugin.getDatabaseManager().insertAuditLogAsync(team.getId(), "BANK", player.getName(), "WITHDRAW",
                "-" + TextUtil.formatMoneyExact(amount) + "$",
                plugin.getConfig().getInt("vault.max-audit-entries", 30));

        broadcastTeam(team, "&e" + player.getName() + " &fđã rút &c" + TextUtil.formatMoneyExact(amount) + "$ &ftừ Quỹ Bang.");
        return true;
    }

    /**
     * Cống hiến Money cho tiến độ nâng cấp cấp tiếp theo (số nguyên >= 1$, chống lỗi làm tròn 0.5$ -> 1$).
     */
    public boolean contributeMoneyForUpgrade(Player player, TeamData team, double rawAmount) {
        if (!SoraPermission.PLAYER_CONTRIBUTE.has(player)) {
            msg(player, "&cBạn không có quyền cống hiến.");
            return false;
        }
        if (!Double.isFinite(rawAmount) || Math.floor(rawAmount) < 1.0) {
            msg(player, "&cSố tiền cống hiến tối thiểu là &e1$&c.");
            return false;
        }
        long wholeAmount = (long) Math.floor(rawAmount);
        long actual;
        long newProgress;
        synchronized (team) {
            if (team.isDisbanding() || !team.isMember(player.getUniqueId())) {
                msg(player, "&cBạn không thể cống hiến cho bang này.");
                return false;
            }
            Optional<LevelDefinition> nextOpt = plugin.getLevelManager().getNextLevel(team.getLevel());
            if (nextOpt.isEmpty()) {
                msg(player, "&aBang đã đạt cấp tối đa!");
                return false;
            }
            long req = Math.round(nextOpt.get().requiredMoney());
            long cur = team.getProgress("MONEY");
            long need = Math.max(0L, req - cur);
            if (need <= 0) {
                msg(player, "&aMục Money đã hoàn thành 100%!");
                return false;
            }
            actual = Math.min(wholeAmount, need);
            if (!plugin.getEconomyHook().withdrawMoney(player, (double) actual)) {
                msg(player, "&cBạn không đủ &e" + TextUtil.formatMoneyExact(actual) + "$&c.");
                return false;
            }
            team.addProgress("MONEY", actual);
            newProgress = team.getProgress("MONEY");
            long rate = plugin.getScoringManager().getEconPer100k();
            long oldPts = (long) Math.floor((cur / 100_000.0) * rate);
            long newPts = (long) Math.floor((newProgress / 100_000.0) * rate);
            if (newPts > oldPts) team.addEconomyScore(newPts - oldPts);
        }
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null) {
            ms.addMoneyContributed(actual);
            plugin.getDatabaseManager().saveMemberAsync(team.getId(), ms);
        }

        plugin.getDatabaseManager().saveContributionAsync(team.getId(), "MONEY", newProgress);
        plugin.getDatabaseManager().saveTeamAsync(team);
        Bukkit.getPluginManager().callEvent(new SoraTeamEvents.SoraTeamContributeEvent(team.getId(), player.getUniqueId(), "MONEY", actual));
        broadcastTeam(team, "&a" + player.getName() + " &fđã cống hiến &e" + TextUtil.formatMoneyExact(actual) + "$ &fđể nâng cấp Bang!");
        return true;
    }

    /**
     * Cống hiến Coin (PlayerPoints) cho tiến độ nâng cấp từ Lv.6+.
     */
    public boolean contributeCoinForUpgrade(Player player, TeamData team, int amount) {
        if (!SoraPermission.PLAYER_CONTRIBUTE.has(player)) {
            msg(player, "&cBạn không có quyền cống hiến.");
            return false;
        }
        if (amount <= 0) {
            msg(player, "&cSố Coin không hợp lệ.");
            return false;
        }
        int actual;
        long newProgress;
        synchronized (team) {
            if (team.isDisbanding() || !team.isMember(player.getUniqueId())) {
                msg(player, "&cBạn không thể cống hiến cho bang này.");
                return false;
            }
            Optional<LevelDefinition> nextOpt = plugin.getLevelManager().getNextLevel(team.getLevel());
            if (nextOpt.isEmpty() || nextOpt.get().requiredCoin() <= 0) {
                msg(player, "&eCấp tiếp theo không yêu cầu Coin.");
                return false;
            }
            long need = Math.max(0L, nextOpt.get().requiredCoin() - team.getProgress("COIN"));
            if (need <= 0) {
                msg(player, "&aMục Coin đã hoàn thành 100%!");
                return false;
            }
            actual = (int) Math.min(amount, need);
            if (!plugin.getEconomyHook().takeCoin(player.getUniqueId(), actual)) {
                msg(player, "&cBạn không đủ &6" + actual + " Coin&c!");
                return false;
            }
            team.addProgress("COIN", actual);
            newProgress = team.getProgress("COIN");
            team.addEconomyScore((long) actual * plugin.getScoringManager().getEconPerCoin());
        }
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null) {
            ms.addCoinContributed(actual);
            plugin.getDatabaseManager().saveMemberAsync(team.getId(), ms);
        }
        plugin.getDatabaseManager().saveContributionAsync(team.getId(), "COIN", newProgress);
        plugin.getDatabaseManager().saveTeamAsync(team);
        Bukkit.getPluginManager().callEvent(new SoraTeamEvents.SoraTeamContributeEvent(team.getId(), player.getUniqueId(), "COIN", actual));
        broadcastTeam(team, "&a" + player.getName() + " &fđã cống hiến &6" + actual + " Coin &fđể nâng cấp Bang!");
        return true;
    }

    /**
     * Cống hiến Vật phẩm (Đồ ăn / Công cụ / Giáp) 1 chạm — có bảo vệ độ bền 100% & chống nuốt đồ VIP/enchant/trim/shulker.
     */
    public int contributeItemForUpgrade(Player player, TeamData team, Material mat) {
        if (!SoraPermission.PLAYER_CONTRIBUTE.has(player)) {
            msg(player, "&cBạn không có quyền cống hiến.");
            return 0;
        }
        int taken = 0;
        String key = "ITEM:" + mat.name();
        long newProgress;
        synchronized (team) {
            if (team.isDisbanding() || !team.isMember(player.getUniqueId())) return 0;
            Optional<LevelDefinition> nextOpt = plugin.getLevelManager().getNextLevel(team.getLevel());
            if (nextOpt.isEmpty()) return 0;
            int req = nextOpt.get().requiredItems().getOrDefault(mat, 0);
            if (req <= 0) return 0;

            long cur = team.getProgress(key);
            int need = (int) Math.max(0L, req - cur);
            if (need <= 0) {
                msg(player, "&aVật phẩm &e" + mat.name() + " &ađã đủ 100%!");
                return 0;
            }

            int minDur = plugin.getConfig().getInt("contribution.min-durability-percent", 100);
            boolean allowEnch = plugin.getConfig().getBoolean("contribution.allow-enchanted-items", false);
            boolean allowPdc = plugin.getConfig().getBoolean("contribution.allow-custom-pdc-items", false);

            ItemStack[] contents = player.getInventory().getStorageContents();
            for (int i = 0; i < contents.length && taken < need; i++) {
                ItemStack stack = contents[i];
                if (!ItemUtil.isEligibleContributionItem(stack, mat, minDur, allowEnch, allowPdc)) continue;
                int canTake = Math.min(stack.getAmount(), need - taken);
                stack.setAmount(stack.getAmount() - canTake);
                if (stack.getAmount() <= 0) contents[i] = null;
                taken += canTake;
            }
            if (taken <= 0) {
                msg(player, "&cKhông tìm thấy &e" + mat.name() + " &chợp lệ (phải nguyên độ bền, không enchant/trim/shulker/đồ custom).");
                return 0;
            }
            player.getInventory().setStorageContents(contents);

            team.addProgress(key, taken);
            newProgress = team.getProgress(key);
            team.addEconomyScore((long) taken * plugin.getScoringManager().getEconPerItem());
        }
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null) {
            ms.addItemsContributed(taken);
            plugin.getDatabaseManager().saveMemberAsync(team.getId(), ms);
        }
        plugin.getDatabaseManager().saveContributionAsync(team.getId(), key, newProgress);
        plugin.getDatabaseManager().saveTeamAsync(team);
        Bukkit.getPluginManager().callEvent(new SoraTeamEvents.SoraTeamContributeEvent(team.getId(), player.getUniqueId(), key, taken));
        broadcastTeam(team, "&a" + player.getName() + " &fđã góp &e" + taken + "x " + mat.name() + " &fcho tiến độ nâng cấp Bang!");
        return taken;
    }

    public boolean isReadyToLevelUp(TeamData team) {
        Optional<LevelDefinition> nextOpt = plugin.getLevelManager().getNextLevel(team.getLevel());
        if (nextOpt.isEmpty()) return false;
        LevelDefinition next = nextOpt.get();
        if (team.getProgress("MONEY") < Math.round(next.requiredMoney())) return false;
        if (team.getProgress("COIN") < next.requiredCoin()) return false;
        for (Map.Entry<Material, Integer> e : next.requiredItems().entrySet()) {
            if (team.getProgress("ITEM:" + e.getKey().name()) < e.getValue()) return false;
        }
        return true;
    }

    public boolean levelUpTeam(Player actor, TeamData team) {
        int oldLevel;
        int newLevel;
        LevelDefinition nextDef;
        synchronized (team) {
            if (team.isDisbanding()) {
                msg(actor, "&cBang đang giải tán.");
                return false;
            }
            MemberStats ms = team.getMembers().get(actor.getUniqueId());
            if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
                msg(actor, "&cChỉ Chủ Bang hoặc Phó Bang mới được bấm Nâng Cấp Bang.");
                return false;
            }
            Optional<LevelDefinition> nextOpt = plugin.getLevelManager().getNextLevel(team.getLevel());
            if (nextOpt.isEmpty()) {
                msg(actor, "&aBang đã đạt cấp tối đa!");
                return false;
            }
            if (!isReadyToLevelUp(team)) {
                msg(actor, "&cBang chưa hoàn thành đủ 100% nguyên liệu cống hiến để lên cấp!");
                return false;
            }
            nextDef = nextOpt.get();
            oldLevel = team.getLevel();
            newLevel = nextDef.level();
            team.setLevel(newLevel);
            team.clearUpgradeProgress();
        }

        // Nếu cấu hình separate-page-unlock = false thì tự mở trang kho theo cấp mới
        if (!plugin.getConfig().getBoolean("vault.separate-page-unlock", true)) {
            team.setUnlockedVaultPages(Math.max(team.getUnlockedVaultPages(), nextDef.maxVaultPages()));
        } else if (newLevel >= 6 && team.getUnlockedVaultPages() == 0) {
            // Đã trả 10 Coin trong điều kiện lên Lv.6 -> mở luôn Trang 1 (54 slot)
            team.setUnlockedVaultPages(1);
        }

        plugin.getDatabaseManager().clearContributionsAsync(team.getId());
        plugin.getDatabaseManager().saveTeamAsync(team);
        Bukkit.getPluginManager().callEvent(new SoraTeamEvents.SoraTeamLevelUpEvent(team.getId(), team.getName(), oldLevel, newLevel));

        Bukkit.broadcast(TextUtil.color("&8[&b&lSoraTeam&8] &aBang &e" + team.getName()
                + " &avừa thăng lên &6&lCẤP " + newLevel + "&a!"));
        if (plugin.getConfig().getBoolean("discord.announce-levelup", true)) {
            plugin.getDiscordWebhookHook().sendEmbedAsync(
                    "Bang Hội Thăng Cấp!",
                    "Bang **" + team.getName() + "** đã nâng cấp từ Lv." + oldLevel + " lên **Lv." + newLevel + "**!",
                    0xFFAA00
            );
        }
        return true;
    }

    // ==================== TUYỂN QUÂN KIỂU FREE FIRE ====================

    public boolean meetsRecruitmentRequirements(Player player, TeamData team) {
        if (team.getMinJoinMoney() > 0 && !plugin.getEconomyHook().hasMoney(player, team.getMinJoinMoney())) {
            return false;
        }
        if (team.getMinJoinPlaytimeHours() > 0) {
            int ticks = player.getStatistic(Statistic.PLAY_ONE_MINUTE);
            int hours = ticks / (20 * 3600);
            if (hours < team.getMinJoinPlaytimeHours()) return false;
        }
        String reqPerm = team.getRequiredJoinPermission();
        if (!reqPerm.isEmpty() && !player.hasPermission(reqPerm)) {
            return false;
        }
        return true;
    }

    public boolean requestJoinOrAutoJoin(Player player, TeamData team) {
        if (!SoraPermission.PLAYER_JOIN.has(player)) {
            msg(player, "&cBạn không có quyền gia nhập bang.");
            return false;
        }
        if (getPlayerTeam(player.getUniqueId()) != null) {
            msg(player, "&cBạn đã ở trong một bang rồi.");
            return false;
        }
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        if (team.getMembers().size() >= def.maxMembers()) {
            msg(player, "&cBang &e" + team.getName() + " &cđã đầy thành viên (" + def.maxMembers() + ").");
            return false;
        }
        if (team.getRecruitmentMode() == RecruitmentMode.CLOSED) {
            msg(player, "&cBang &e" + team.getName() + " &chiện đang đóng cửa tuyển quân.");
            return false;
        }
        if (!meetsRecruitmentRequirements(player, team)) {
            msg(player, "&cBạn chưa đáp ứng điều kiện đầu vào của bang &e" + team.getName() + "&c.");
            return false;
        }

        if (team.getRecruitmentMode() == RecruitmentMode.AUTO) {
            addMemberInternal(team, player.getUniqueId(), player.getName());
            broadcastTeam(team, "&a" + player.getName() + " &fđã gia nhập bang qua chế độ &eTự động duyệt&f!");
            return true;
        } else {
            long now = System.currentTimeMillis();
            team.getJoinRequests().put(player.getUniqueId(), now);
            plugin.getDatabaseManager().saveJoinRequestAsync(team.getId(), player.getUniqueId(), now);
            msg(player, "&aĐã gửi đơn xin gia nhập bang &e" + team.getName() + "&a. Hãy chờ Chủ/Phó bang duyệt!");
            notifyOfficers(team, "&e" + player.getName() + " &fvừa gửi đơn xin gia nhập bang! Mở &e/banghoi &f-> Tuyển Quân để duyệt.");
            return true;
        }
    }

    public boolean quickJoin(Player player) {
        if (!SoraPermission.PLAYER_JOIN.has(player)) {
            msg(player, "&cBạn không có quyền gia nhập bang.");
            return false;
        }
        if (getPlayerTeam(player.getUniqueId()) != null) {
            msg(player, "&cBạn đã ở trong một bang rồi.");
            return false;
        }
        TeamData best = null;
        int bestOnline = -1;
        for (TeamData t : teamsById.values()) {
            if (t.getRecruitmentMode() != RecruitmentMode.AUTO) continue;
            LevelDefinition def = plugin.getLevelManager().getLevel(t.getLevel());
            if (t.getMembers().size() >= def.maxMembers()) continue;
            if (!meetsRecruitmentRequirements(player, t)) continue;
            int online = countOnlineMembers(t);
            if (online > bestOnline) {
                bestOnline = online;
                best = t;
            }
        }
        if (best == null) {
            msg(player, "&eHiện không có bang nào đang bật Tự động duyệt còn chỗ phù hợp với bạn.");
            return false;
        }
        return requestJoinOrAutoJoin(player, best);
    }

    public boolean approveJoinRequest(Player officer, TeamData team, UUID targetUuid) {
        if (team.isDisbanding() || !SoraPermission.PLAYER_INVITE.has(officer)) {
            msg(officer, "&cBạn không có quyền duyệt đơn gia nhập.");
            return false;
        }
        MemberStats offStats = team.getMembers().get(officer.getUniqueId());
        if (offStats == null || !offStats.getRank().isAtLeast(TeamRank.ADMIN)) {
            msg(officer, "&cChỉ Chủ/Phó bang mới được duyệt đơn.");
            return false;
        }
        if (!team.getJoinRequests().containsKey(targetUuid)) return false;
        if (getPlayerTeam(targetUuid) != null) {
            team.getJoinRequests().remove(targetUuid);
            plugin.getDatabaseManager().deleteJoinRequestAsync(team.getId(), targetUuid);
            msg(officer, "&eNgười chơi này đã gia nhập bang khác.");
            return false;
        }
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        if (team.getMembers().size() >= def.maxMembers()) {
            msg(officer, "&cBang đã đạt giới hạn sĩ số (" + def.maxMembers() + ").");
            return false;
        }
        team.getJoinRequests().remove(targetUuid);
        plugin.getDatabaseManager().deleteJoinRequestAsync(team.getId(), targetUuid);
        String name = Optional.ofNullable(Bukkit.getOfflinePlayer(targetUuid).getName()).orElse("Unknown");
        addMemberInternal(team, targetUuid, name);
        broadcastTeam(team, "&a" + name + " &fđã được &e" + officer.getName() + " &fduyệt vào bang!");
        return true;
    }

    public void rejectJoinRequest(Player officer, TeamData team, UUID targetUuid) {
        MemberStats offStats = team.getMembers().get(officer.getUniqueId());
        if (offStats == null || !offStats.getRank().isAtLeast(TeamRank.ADMIN)) return;
        team.getJoinRequests().remove(targetUuid);
        plugin.getDatabaseManager().deleteJoinRequestAsync(team.getId(), targetUuid);
        Player target = Bukkit.getPlayer(targetUuid);
        if (target != null) {
            msg(target, "&cĐơn xin gia nhập bang &e" + team.getName() + " &cđã bị từ chối.");
        }
    }

    public void invitePlayer(Player officer, TeamData team, Player target) {
        if (!SoraPermission.PLAYER_INVITE.has(officer)) {
            msg(officer, "&cBạn không có quyền mời thành viên.");
            return;
        }
        MemberStats offStats = team.getMembers().get(officer.getUniqueId());
        if (offStats == null || !offStats.getRank().isAtLeast(TeamRank.ADMIN)) {
            msg(officer, "&cChỉ Chủ/Phó bang mới được mời thành viên.");
            return;
        }
        if (getPlayerTeam(target.getUniqueId()) != null) {
            msg(officer, "&cNgười chơi này đã có bang rồi.");
            return;
        }
        team.getPendingInvites().put(target.getUniqueId(), System.currentTimeMillis() + 5 * 60_000L);
        msg(officer, "&aĐã gửi lời mời vào bang cho &e" + target.getName() + "&a.");
        msg(target, "&e" + officer.getName() + " &fmời bạn gia nhập bang &a" + team.getName()
                + "&f! Mở &e/banghoi &f-> Hộp Thư Lời Mời để chấp nhận.");
    }

    public boolean acceptInvite(Player player, TeamData team) {
        Long exp = team.getPendingInvites().remove(player.getUniqueId());
        if (exp == null || System.currentTimeMillis() > exp) {
            msg(player, "&cLời mời đã hết hạn.");
            return false;
        }
        if (getPlayerTeam(player.getUniqueId()) != null) {
            msg(player, "&cBạn đã ở trong một bang rồi.");
            return false;
        }
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        if (team.getMembers().size() >= def.maxMembers()) {
            msg(player, "&cBang đã đầy thành viên.");
            return false;
        }
        addMemberInternal(team, player.getUniqueId(), player.getName());
        broadcastTeam(team, "&a" + player.getName() + " &fđã chấp nhận lời mời và gia nhập bang!");
        return true;
    }

    public void addMemberInternal(TeamData team, UUID uuid, String name) {
        MemberStats ms = new MemberStats(uuid, name, TeamRank.DEFAULT, System.currentTimeMillis());
        team.getMembers().put(uuid, ms);
        playerToTeam.put(uuid, team.getId());
        // Dọn đơn xin gia nhập / lời mời tồn đọng ở mọi bang khác
        for (TeamData other : teamsById.values()) {
            if (other.getJoinRequests().remove(uuid) != null) {
                plugin.getDatabaseManager().deleteJoinRequestAsync(other.getId(), uuid);
            }
            other.getPendingInvites().remove(uuid);
        }
        plugin.getDatabaseManager().saveMemberAsync(team.getId(), ms);
    }

    public boolean leaveTeam(Player player) {
        if (!SoraPermission.PLAYER_LEAVE.has(player)) {
            msg(player, "&cBạn không có quyền rời bang.");
            return false;
        }
        TeamData team = getPlayerTeam(player.getUniqueId());
        if (team == null) {
            msg(player, "&cBạn chưa ở trong bang nào.");
            return false;
        }
        if (plugin.getWarManager().isPlayerInMatch(player.getUniqueId())) {
            msg(player, "&cKhông thể rời bang khi đang trong giai đoạn chuẩn bị hoặc thi đấu /teamchien!");
            return false;
        }
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms != null && ms.getRank() == TeamRank.OWNER) {
            msg(player, "&cChủ bang không thể rời bang! Hãy chuyển quyền Chủ Bang hoặc Giải tán bang.");
            return false;
        }
        team.getMembers().remove(player.getUniqueId());
        playerToTeam.remove(player.getUniqueId());
        teamChatToggled.remove(player.getUniqueId());
        plugin.getWarManager().removePlayerFromQueue(team.getId(), player.getUniqueId());
        plugin.getVaultManager().closeVaultIfViewing(player.getUniqueId(), team.getId());
        plugin.getChatPromptManager().cancel(player.getUniqueId());
        plugin.getDatabaseManager().deleteMemberAsync(player.getUniqueId());
        msg(player, "&eBạn đã rời khỏi bang &f" + team.getName() + "&e.");
        broadcastTeam(team, "&e" + player.getName() + " &fđã rời khỏi bang.");
        return true;
    }

    public boolean kickMember(Player actor, TeamData team, UUID targetUuid) {
        if (actor.getUniqueId().equals(targetUuid)) {
            msg(actor, "&cBạn không thể tự kick chính mình.");
            return false;
        }
        if (plugin.getWarManager().isPlayerInMatch(targetUuid)) {
            msg(actor, "&cKhông thể kick thành viên đang chuẩn bị hoặc thi đấu trong trận /teamchien!");
            return false;
        }
        MemberStats actorMs = team.getMembers().get(actor.getUniqueId());
        MemberStats targetMs = team.getMembers().get(targetUuid);
        if (actorMs == null || targetMs == null) return false;
        if (!actorMs.getRank().outranks(targetMs.getRank())) {
            msg(actor, "&cBạn không đủ cấp bậc để kick thành viên này!");
            return false;
        }
        team.getMembers().remove(targetUuid);
        playerToTeam.remove(targetUuid);
        teamChatToggled.remove(targetUuid);
        plugin.getWarManager().removePlayerFromQueue(team.getId(), targetUuid);
        plugin.getVaultManager().closeVaultIfViewing(targetUuid, team.getId());
        plugin.getChatPromptManager().cancel(targetUuid);
        plugin.getDatabaseManager().deleteMemberAsync(targetUuid);
        Player targetOnline = Bukkit.getPlayer(targetUuid);
        if (targetOnline != null) {
            msg(targetOnline, "&cBạn đã bị &e" + actor.getName() + " &ckick khỏi bang &e" + team.getName() + "&c.");
        }
        broadcastTeam(team, "&c" + targetMs.getLastKnownName() + " &fđã bị &e" + actor.getName() + " &fkick khỏi bang.");
        return true;
    }

    public boolean setMemberRank(Player actor, TeamData team, UUID targetUuid, TeamRank newRank) {
        if (newRank == null || team.isDisbanding()) return false;
        MemberStats actorMs = team.getMembers().get(actor.getUniqueId());
        MemberStats targetMs = team.getMembers().get(targetUuid);
        if (actorMs == null || targetMs == null || actorMs.getRank() != TeamRank.OWNER) {
            msg(actor, "&cChỉ Chủ Bang mới được thay đổi chức vụ.");
            return false;
        }
        if (actor.getUniqueId().equals(targetUuid)) return false;
        if (newRank == TeamRank.OWNER) {
            actorMs.setRank(TeamRank.ADMIN);
            targetMs.setRank(TeamRank.OWNER);
            plugin.getChatPromptManager().cancel(actor.getUniqueId());
            plugin.getDatabaseManager().saveMemberAsync(team.getId(), actorMs);
            plugin.getDatabaseManager().saveMemberAsync(team.getId(), targetMs);
            broadcastTeam(team, "&6" + actor.getName() + " &fđã chuyển quyền &6Chủ Bang &fcho &e" + targetMs.getLastKnownName() + "&f!");
        } else {
            TeamRank oldRank = targetMs.getRank();
            targetMs.setRank(newRank);
            if (oldRank.isAtLeast(TeamRank.ADMIN) && !newRank.isAtLeast(TeamRank.ADMIN)) {
                plugin.getVaultManager().closeVaultIfViewing(targetUuid, team.getId());
                plugin.getChatPromptManager().cancel(targetUuid);
            }
            plugin.getDatabaseManager().saveMemberAsync(team.getId(), targetMs);
            broadcastTeam(team, "&e" + targetMs.getLastKnownName() + " &fđã được chuyển chức thành &a" + newRank.displayName() + "&f.");
        }
        return true;
    }

    public boolean broadcastRecruitment(Player actor, TeamData team) {
        if (!SoraPermission.PLAYER_RECRUIT_BROADCAST.has(actor)) {
            msg(actor, "&cBạn không có quyền đăng tin tuyển quân.");
            return false;
        }
        MemberStats ms = team.getMembers().get(actor.getUniqueId());
        if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
            msg(actor, "&cChỉ Chủ/Phó bang mới được đăng tin tuyển quân.");
            return false;
        }
        long baseCd = plugin.getConfig().getLong("recruitment.broadcast-cooldown-seconds", 900L);
        if (team.getLevel() >= 9) baseCd = (long) (baseCd * 0.75);
        long now = System.currentTimeMillis();
        if (!SoraPermission.BYPASS_COOLDOWN.has(actor) && now - team.getLastBroadcastAt() < baseCd * 1000L) {
            long remain = ((team.getLastBroadcastAt() + baseCd * 1000L) - now) / 1000L;
            msg(actor, "&cChờ thêm &e" + remain + " giây &cđể đăng tin chiêu mộ tiếp.");
            return false;
        }
        double cost = plugin.getConfig().getDouble("recruitment.broadcast-cost-money", 10_000.0);
        if (cost > 0 && !plugin.getEconomyHook().withdrawMoney(actor, cost)) {
            msg(actor, "&cCần &e" + TextUtil.formatMoneyExact(cost) + "$ &cđể đăng tin chiêu mộ.");
            return false;
        }
        team.setLastBroadcastAt(now);
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        String safeSlogan = TextUtil.stripAllColors(team.getSlogan());
        String banner = def.unlockFeaturedRecruit()
                ? "&6&l★ CHIÊU MỘ BANG NỔI BẬT ★ &e" + team.getName() + " &8(Lv." + team.getLevel() + " | "
                + team.getMembers().size() + "/" + def.maxMembers() + ") &7- &f\"" + safeSlogan
                + "\" &aGõ /banghoi join " + team.getName()
                : "&b[Tuyển Quân] &e" + team.getName() + " &8(Lv." + team.getLevel() + " | "
                + team.getMembers().size() + "/" + def.maxMembers() + ") &7- &f" + safeSlogan
                + " &a(/banghoi join " + team.getName() + ")";
        Bukkit.broadcast(TextUtil.color(banner));
        return true;
    }

    public int countOnlineMembers(TeamData team) {
        int c = 0;
        for (UUID u : team.getMembers().keySet()) {
            if (Bukkit.getPlayer(u) != null) c++;
        }
        return c;
    }

    public void broadcastTeam(TeamData team, String text) {
        var comp = TextUtil.color("&8[&b&l" + team.getName() + "&8] &r" + text);
        for (UUID u : team.getMembers().keySet()) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.sendMessage(comp);
        }
    }

    public void notifyOfficers(TeamData team, String text) {
        var comp = TextUtil.color("&8[&b&lSoraTeam&8] &r" + text);
        for (MemberStats ms : team.getMembers().values()) {
            if (!ms.getRank().isAtLeast(TeamRank.ADMIN)) continue;
            Player p = Bukkit.getPlayer(ms.getUuid());
            if (p != null) p.sendMessage(comp);
        }
    }

    public void setMsgPrefix(String prefix) {
        if (prefix != null && !prefix.isEmpty()) this.msgPrefix = prefix;
    }

    public void msg(Player player, String text) {
        player.sendMessage(TextUtil.color(msgPrefix + text));
    }

    /**
     * Chuyển dữ liệu từ plugins/ClansPlus/banghoiData/*.yml sang SoraTeam (UUID-safe).
     */
    public int migrateFromClansPlus() {
        File folder = new File(plugin.getDataFolder().getParentFile(), "ClansPlus/banghoiData");
        if (!folder.exists() || !folder.isDirectory()) return -1;
        File[] files = folder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files == null) return 0;

        int migrated = 0;
        for (File f : files) {
            YamlConfiguration yml = YamlConfiguration.loadConfiguration(f);
            String rawName = yml.getString("data.name", f.getName().replace(".yml", ""));
            String cleanName = TextUtil.stripAllColors(rawName);
            if (cleanName.isEmpty() || teamIdByLowerName.containsKey(cleanName.toLowerCase(Locale.ROOT))) continue;

            UUID teamId = UUID.randomUUID();
            TeamData team = new TeamData(teamId, cleanName);
            String ownerName = yml.getString("data.owner", "");
            List<String> members = yml.getStringList("data.members");

            for (String mName : members) {
                var off = Bukkit.getOfflinePlayer(mName);
                UUID mUuid = off.getUniqueId();
                if (playerToTeam.containsKey(mUuid)) continue;
                TeamRank rank = mName.equalsIgnoreCase(ownerName) ? TeamRank.OWNER : TeamRank.DEFAULT;
                MemberStats ms = new MemberStats(mUuid, mName, rank, System.currentTimeMillis());
                team.getMembers().put(mUuid, ms);
                playerToTeam.put(mUuid, teamId);
            }
            if (team.getMembers().isEmpty()) continue;
            if (team.getOwner() == null) {
                team.getMembers().values().iterator().next().setRank(TeamRank.OWNER);
            }

            teamsById.put(teamId, team);
            teamIdByLowerName.put(cleanName.toLowerCase(Locale.ROOT), teamId);
            plugin.getDatabaseManager().saveTeamAsync(team);
            for (MemberStats ms : team.getMembers().values()) {
                plugin.getDatabaseManager().saveMemberAsync(teamId, ms);
            }
            migrated++;
        }
        return migrated;
    }

    // ==================== SoraTeamAPI IMPLEMENTATION ====================

    private TeamSnapshot toSnapshot(TeamData t) {
        return new TeamSnapshot(
                t.getId(), t.getName(), t.getLevel(), t.getMembers().size(),
                t.getBankBalance(), t.getBuildingScore(), t.getFarmingScore(),
                t.getEconomyScore(), t.getWarScore(), t.getWarWins(), t.getWarLosses(),
                t.getClaims().size(), t.getUnlockedVaultPages()
        );
    }

    @Override
    public Optional<TeamSnapshot> getTeamByPlayer(UUID playerUuid) {
        TeamData t = getPlayerTeam(playerUuid);
        return t == null ? Optional.empty() : Optional.of(toSnapshot(t));
    }

    @Override
    public Optional<TeamSnapshot> getTeamById(UUID teamId) {
        TeamData t = getTeam(teamId);
        return t == null ? Optional.empty() : Optional.of(toSnapshot(t));
    }

    @Override
    public Optional<TeamSnapshot> getTeamByName(String name) {
        TeamData t = findTeamByName(name);
        return t == null ? Optional.empty() : Optional.of(toSnapshot(t));
    }

    @Override
    public Optional<MemberSnapshot> getMember(UUID playerUuid) {
        TeamData t = getPlayerTeam(playerUuid);
        if (t == null) return Optional.empty();
        MemberStats ms = t.getMembers().get(playerUuid);
        if (ms == null) return Optional.empty();
        return Optional.of(new MemberSnapshot(
                ms.getUuid(), ms.getLastKnownName(), ms.getRank(),
                ms.getOnlineSeconds(), ms.getKills(), ms.getMvps(),
                ms.getMoneyContributed(), ms.getCoinContributed(), ms.calculateRating()
        ));
    }

    @Override
    public List<TopEntry> getTopTeams(ScoreAxis axis, int limit) {
        return plugin.getScoringManager().getTop(axis, limit);
    }

    @Override
    public int getTeamRankPosition(UUID teamId, ScoreAxis axis) {
        return plugin.getScoringManager().getTeamRank(teamId, axis);
    }

    @Override
    public boolean isInActiveWar(UUID playerUuid) {
        return plugin.getWarManager().isPlayerInActiveWar(playerUuid);
    }

    @Override
    public boolean areTeammates(UUID p1, UUID p2) {
        if (p1 == null || p2 == null) return false;
        UUID t1 = playerToTeam.get(p1);
        return t1 != null && t1.equals(playerToTeam.get(p2));
    }

    @Override
    public boolean areAllies(UUID p1, UUID p2) {
        TeamData t1 = getPlayerTeam(p1);
        TeamData t2 = getPlayerTeam(p2);
        return t1 != null && t2 != null && t1.getAllies().contains(t2.getId());
    }
}

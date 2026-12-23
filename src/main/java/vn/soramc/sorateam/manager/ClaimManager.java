package vn.soramc.sorateam.manager;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.minecart.HopperMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.StructureGrowEvent;
import vn.soramc.sorateam.SoraTeamPlugin;
import vn.soramc.sorateam.api.SoraTeamEvents;
import vn.soramc.sorateam.model.ChunkKey;
import vn.soramc.sorateam.model.LevelDefinition;
import vn.soramc.sorateam.model.MemberStats;
import vn.soramc.sorateam.model.TeamData;
import vn.soramc.sorateam.model.TeamRank;
import vn.soramc.sorateam.security.SoraPermission;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Team Claim theo Chunk (O(1) ConcurrentHashMap):
 * - Chống đè lên đất GriefPrevention (lưới kiểm tra 5x5).
 * - Bắt buộc claim liền kề (cả khi claim lẫn BFS chống tách đảo khi unclaim).
 * - Bảo vệ toàn diện: phá/đặt/tương tác/xô/nổ/piston đẩy+kéo/dispenser/lửa/entity/wither/
 *   Hopper Minecart & hopper hút chéo biên/nổ tranh/cây mọc tràn/Frost Walker/Wind Charge & mũi tên.
 */
public class ClaimManager implements Listener {
    private final SoraTeamPlugin plugin;
    private final ConcurrentHashMap<ChunkKey, UUID> chunkOwners = new ConcurrentHashMap<>();

    public ClaimManager(SoraTeamPlugin plugin) {
        this.plugin = plugin;
    }

    public void registerLoadedClaim(ChunkKey key, UUID teamId) {
        chunkOwners.put(key, teamId);
    }

    public UUID getClaimOwner(ChunkKey key) {
        return chunkOwners.get(key);
    }

    public boolean isClaimed(ChunkKey key) {
        return chunkOwners.containsKey(key);
    }

    public boolean claimChunk(Player player, TeamData team, Chunk chunk) {
        if (!SoraPermission.PLAYER_CLAIM.has(player)) {
            plugin.getTeamManager().msg(player, "&cBạn không có quyền quản lý Đất Bang.");
            return false;
        }
        LevelDefinition def = plugin.getLevelManager().getLevel(team.getLevel());
        if (!def.unlockClaim() || def.maxClaims() <= 0) {
            plugin.getTeamManager().msg(player, "&cTính năng Đất Bang (Team Claim) mở khóa ở &eCấp 3&c!");
            return false;
        }
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
            plugin.getTeamManager().msg(player, "&cChỉ Chủ Bang hoặc Phó Bang mới được Claim Đất Bang.");
            return false;
        }
        List<String> allowedWorlds = plugin.getConfig().getStringList("claim.allowed-worlds");
        if (!allowedWorlds.isEmpty() && !allowedWorlds.contains(chunk.getWorld().getName())) {
            plugin.getTeamManager().msg(player, "&cKhông thể Claim Đất Bang ở thế giới này.");
            return false;
        }
        if (team.getClaims().size() >= def.maxClaims()) {
            plugin.getTeamManager().msg(player, "&cBang đã đạt giới hạn tối đa &e" + def.maxClaims() + " Chunk&c!");
            return false;
        }

        ChunkKey key = ChunkKey.of(chunk);
        if (chunkOwners.containsKey(key)) {
            plugin.getTeamManager().msg(player, "&cChunk này đã thuộc sở hữu của một bang hội khác!");
            return false;
        }
        if (plugin.getExternalHooks().chunkOverlapsGriefPrevention(chunk)) {
            plugin.getTeamManager().msg(player, "&cChunk này trùng với đất đã claim bằng xẻng vàng (GriefPrevention)!");
            return false;
        }
        if (plugin.getConfig().getBoolean("claim.require-connected-chunks", true) && !team.getClaims().isEmpty()) {
            boolean connected = team.getClaims().stream().anyMatch(existing -> existing.isAdjacentTo(key));
            if (!connected) {
                plugin.getTeamManager().msg(player, "&cĐất Bang mới phải nằm liền kề với Chunk hiện có của bang!");
                return false;
            }
        }

        SoraTeamEvents.SoraTeamClaimEvent event = new SoraTeamEvents.SoraTeamClaimEvent(team.getId(), player, key, true);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) return false;

        chunkOwners.put(key, team.getId());
        team.getClaims().add(key);
        plugin.getDatabaseManager().saveClaimAsync(key, team.getId());
        plugin.getTeamManager().msg(player, "&aĐã Claim Đất Bang tại Chunk &e(" + key.x() + ", " + key.z() + ")&a!");
        return true;
    }

    public boolean unclaimChunk(Player player, TeamData team, ChunkKey key) {
        if (!SoraPermission.PLAYER_CLAIM.has(player)) {
            plugin.getTeamManager().msg(player, "&cBạn không có quyền quản lý Đất Bang.");
            return false;
        }
        MemberStats ms = team.getMembers().get(player.getUniqueId());
        if (ms == null || !ms.getRank().isAtLeast(TeamRank.ADMIN)) {
            plugin.getTeamManager().msg(player, "&cChỉ Chủ/Phó bang mới được bỏ Claim.");
            return false;
        }
        UUID owner = chunkOwners.get(key);
        if (owner == null || !owner.equals(team.getId())) {
            plugin.getTeamManager().msg(player, "&cChunk này không thuộc bang của bạn.");
            return false;
        }
        if (plugin.getConfig().getBoolean("claim.require-connected-chunks", true)
                && team.getClaims().size() > 2 && !remainsConnectedWithout(team.getClaims(), key)) {
            plugin.getTeamManager().msg(player, "&cKhông thể bỏ Claim ở giữa làm đứt mạch Đất Bang! Hãy bỏ các Chunk rìa ngoài trước.");
            return false;
        }

        SoraTeamEvents.SoraTeamClaimEvent event = new SoraTeamEvents.SoraTeamClaimEvent(team.getId(), player, key, false);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) return false;

        chunkOwners.remove(key);
        team.getClaims().remove(key);
        plugin.getDatabaseManager().deleteClaimAsync(key);
        plugin.getTeamManager().msg(player, "&eĐã bỏ Claim tại Chunk (" + key.x() + ", " + key.z() + ").");
        return true;
    }

    public static boolean remainsConnectedWithout(Set<ChunkKey> claims, ChunkKey removed) {
        Set<ChunkKey> remaining = new HashSet<>(claims);
        remaining.remove(removed);
        if (remaining.size() <= 1) return true;
        Iterator<ChunkKey> it = remaining.iterator();
        ChunkKey start = it.next();
        Set<ChunkKey> visited = new HashSet<>();
        ArrayDeque<ChunkKey> queue = new ArrayDeque<>();
        visited.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            ChunkKey cur = queue.poll();
            for (ChunkKey next : remaining) {
                if (!visited.contains(next) && cur.isAdjacentTo(next)) {
                    visited.add(next);
                    queue.add(next);
                }
            }
        }
        return visited.size() == remaining.size();
    }

    public void unclaimAllForTeam(TeamData team) {
        for (ChunkKey key : team.getClaims()) {
            chunkOwners.remove(key);
            plugin.getDatabaseManager().deleteClaimAsync(key);
        }
        team.getClaims().clear();
    }

    private boolean canModify(Player player, ChunkKey chunkKey) {
        if (chunkKey == null) return true;
        UUID ownerId = chunkOwners.get(chunkKey);
        if (ownerId == null) return true;
        if (player == null) return false;
        if (SoraPermission.BYPASS_CLAIM.has(player)) return true;

        TeamData ownerTeam = plugin.getTeamManager().getTeam(ownerId);
        if (ownerTeam == null) return true;
        if (ownerTeam.isMember(player.getUniqueId())) return true;
        if (ownerTeam.isAllowAllyClaims()) {
            TeamData playerTeam = plugin.getTeamManager().getPlayerTeam(player.getUniqueId());
            if (playerTeam != null && ownerTeam.getAllies().contains(playerTeam.getId())) return true;
        }
        return false;
    }

    private boolean canModify(Player player, Block block) {
        return block == null || canModify(player, ChunkKey.of(block.getChunk()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (!canModify(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
            plugin.getTeamManager().msg(event.getPlayer(), "&cKhu vực này thuộc Đất Bang khác!");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (!canModify(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
            plugin.getTeamManager().msg(event.getPlayer(), "&cKhu vực này thuộc Đất Bang khác!");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getClickedBlock() == null) return;
        if (!canModify(event.getPlayer(), event.getClickedBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent event) {
        if (!canModify(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    /**
     * Chặn trộm đồ qua Hopper Minecart hoặc Hopper đặt sát rìa ngoài chunk hút đồ từ rương trong Đất Bang.
     * Vẫn cho phép Hopper / Farm tự động hoạt động bình thường bên trong cùng Đất Bang!
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryMoveItem(InventoryMoveItemEvent event) {
        Location srcLoc = event.getSource().getLocation();
        if (srcLoc == null) return;
        UUID srcOwner = chunkOwners.get(ChunkKey.of(srcLoc));
        if (srcOwner == null) return;

        // Chặn Hopper Minecart hút đồ từ rương trong Đất Bang (trừ khi cùng bang? HopperMinecart không có owner -> chặn hút từ container claim)
        if (event.getDestination().getHolder() instanceof HopperMinecart) {
            event.setCancelled(true);
            return;
        }
        Location dstLoc = event.getDestination().getLocation();
        if (dstLoc != null) {
            UUID dstOwner = chunkOwners.get(ChunkKey.of(dstLoc));
            if (!srcOwner.equals(dstOwner)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!canModify(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!canModify(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (!canModify(event.getPlayer(), ChunkKey.of(event.getRightClicked().getLocation()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent event) {
        if (!canModify(event.getPlayer(), ChunkKey.of(event.getRightClicked().getLocation()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingBreakByEntity(HangingBreakByEntityEvent event) {
        Player remover = null;
        if (event.getRemover() instanceof Player p) remover = p;
        else if (event.getRemover() instanceof Projectile proj && proj.getShooter() instanceof Player p) remover = p;
        ChunkKey ck = ChunkKey.of(event.getEntity().getLocation());
        if (chunkOwners.containsKey(ck) && !canModify(remover, ck)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingBreakGeneric(HangingBreakEvent event) {
        if (event.getCause() == HangingBreakEvent.RemoveCause.ENTITY) return;
        ChunkKey ck = ChunkKey.of(event.getEntity().getLocation());
        if (chunkOwners.containsKey(ck)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageClaimEntity(EntityDamageByEntityEvent event) {
        Entity victim = event.getEntity();
        if (victim instanceof Player || victim instanceof Monster) return;
        ChunkKey ck = ChunkKey.of(victim.getLocation());
        if (!chunkOwners.containsKey(ck)) return;

        Player attacker = null;
        if (event.getDamager() instanceof Player p) attacker = p;
        else if (event.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player p) attacker = p;
        if (!canModify(attacker, ck)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (event.getEntity() instanceof Player) return;
        if (chunkOwners.containsKey(ChunkKey.of(event.getBlock().getChunk()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityBlockForm(EntityBlockFormEvent event) {
        if (!chunkOwners.containsKey(ChunkKey.of(event.getBlock().getChunk()))) return;
        if (event.getEntity() instanceof Player p) {
            if (!canModify(p, event.getBlock())) {
                event.setCancelled(true);
            }
        } else {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityInteract(EntityInteractEvent event) {
        if (event.getEntity() instanceof Player) return;
        if (chunkOwners.containsKey(ChunkKey.of(event.getBlock().getChunk()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent event) {
        if (event.getHitBlock() == null) return;
        if (!chunkOwners.containsKey(ChunkKey.of(event.getHitBlock().getChunk()))) return;
        Player shooter = event.getEntity().getShooter() instanceof Player p ? p : null;
        if (!canModify(shooter, event.getHitBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent event) {
        UUID originOwner = chunkOwners.get(ChunkKey.of(event.getLocation()));
        event.getBlocks().removeIf(bs -> {
            UUID dstOwner = chunkOwners.get(ChunkKey.of(bs.getLocation()));
            return dstOwner != null && !dstOwner.equals(originOwner);
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(b -> chunkOwners.containsKey(ChunkKey.of(b.getChunk())));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(b -> chunkOwners.containsKey(ChunkKey.of(b.getChunk())));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!plugin.getConfig().getBoolean("claim.block-outside-pistons-and-liquids", true)) return;
        UUID pistonOwner = chunkOwners.get(ChunkKey.of(event.getBlock().getChunk()));
        Block headDest = event.getBlock().getRelative(event.getDirection());
        UUID headOwner = chunkOwners.get(ChunkKey.of(headDest.getChunk()));
        if (headOwner != null && !headOwner.equals(pistonOwner)) {
            event.setCancelled(true);
            return;
        }
        for (Block moved : event.getBlocks()) {
            Block dest = moved.getRelative(event.getDirection());
            UUID destOwner = chunkOwners.get(ChunkKey.of(dest.getChunk()));
            if (destOwner != null && !destOwner.equals(pistonOwner)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!plugin.getConfig().getBoolean("claim.block-outside-pistons-and-liquids", true)) return;
        UUID pistonOwner = chunkOwners.get(ChunkKey.of(event.getBlock().getChunk()));
        for (Block moved : event.getBlocks()) {
            UUID movedOwner = chunkOwners.get(ChunkKey.of(moved.getChunk()));
            if (movedOwner != null && !movedOwner.equals(pistonOwner)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent event) {
        if (!plugin.getConfig().getBoolean("claim.block-outside-pistons-and-liquids", true)) return;
        if (!(event.getBlock().getBlockData() instanceof Directional dir)) return;
        UUID srcOwner = chunkOwners.get(ChunkKey.of(event.getBlock().getChunk()));
        Block target = event.getBlock().getRelative(dir.getFacing());
        UUID dstOwner = chunkOwners.get(ChunkKey.of(target.getChunk()));
        if (dstOwner != null && !dstOwner.equals(srcOwner)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        if (event.getPlayer() != null) {
            if (!canModify(event.getPlayer(), event.getBlock())) event.setCancelled(true);
        } else if (chunkOwners.containsKey(ChunkKey.of(event.getBlock().getChunk()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent event) {
        UUID srcOwner = chunkOwners.get(ChunkKey.of(event.getSource().getChunk()));
        UUID dstOwner = chunkOwners.get(ChunkKey.of(event.getBlock().getChunk()));
        if (dstOwner != null && !dstOwner.equals(srcOwner)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLiquidFlow(BlockFromToEvent event) {
        if (!plugin.getConfig().getBoolean("claim.block-outside-pistons-and-liquids", true)) return;
        UUID fromOwner = chunkOwners.get(ChunkKey.of(event.getBlock().getChunk()));
        UUID toOwner = chunkOwners.get(ChunkKey.of(event.getToBlock().getChunk()));
        if (toOwner != null && !toOwner.equals(fromOwner)) {
            event.setCancelled(true);
        }
    }
}

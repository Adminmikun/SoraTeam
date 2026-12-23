package vn.soramc.sorateam.util;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class ItemUtil {

    private static final int MAX_INV_SIZE = 54;
    private static final int MAX_ITEM_BYTES = 2 * 1024 * 1024; // 2 MB guard chống OOM

    private ItemUtil() {}

    public static ItemStack button(Material mat, String name, List<String> lore) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(TextUtil.color(name));
            if (lore != null && !lore.isEmpty()) {
                meta.lore(TextUtil.colorList(lore));
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public static ItemStack playerHead(UUID uuid, String name, List<String> lore) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        if (meta != null) {
            OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
            meta.setOwningPlayer(offline);
            meta.displayName(TextUtil.color(name));
            if (lore != null && !lore.isEmpty()) {
                meta.lore(TextUtil.colorList(lore));
            }
            head.setItemMeta(meta);
        }
        return head;
    }

    /**
     * Kiểm tra vật phẩm có hợp lệ để cống hiến nâng cấp bang hay không:
     * - Đúng Material
     * - Độ bền >= minDurabilityPercent (mặc định 100% chống nộp giáp hỏng)
     * - Không có Enchant / sách lưu enchant (nếu allowEnchanted = false)
     * - Luôn từ chối Shulker/BlockStateMeta, giáp đã gắn Trim, đồ đổi tên/Lore/Attribute/ItemModel/CustomModelData
     * - Không có PDC custom (nếu allowCustomPdc = false, bảo vệ đồ SoraPass & đồ VIP)
     */
    public static boolean isEligibleContributionItem(
            ItemStack item,
            Material required,
            int minDurabilityPercent,
            boolean allowEnchanted,
            boolean allowCustomPdc
    ) {
        if (item == null || item.getType() != required || item.getAmount() <= 0) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return true;
        }
        if (!allowEnchanted) {
            if (meta.hasEnchants()) return false;
            if (meta instanceof EnchantmentStorageMeta esm && esm.hasStoredEnchants()) return false;
        }
        // Luôn bảo vệ vật phẩm đặc biệt (Shulker Box, giáp có Trim, đồ đổi tên/lore/model/attribute) kể cả khi allowCustomPdc = true
        if (meta instanceof BlockStateMeta
                || (meta instanceof ArmorMeta am && am.hasTrim())
                || meta.hasCustomModelDataComponent()
                || meta.hasDisplayName()
                || meta.hasLore()
                || meta.hasAttributeModifiers()
                || meta.hasItemModel()) {
            return false;
        }
        if (!allowCustomPdc && !meta.getPersistentDataContainer().getKeys().isEmpty()) {
            return false;
        }
        if (meta instanceof Damageable dmg && required.getMaxDurability() > 0) {
            int max = required.getMaxDurability();
            int remaining = max - dmg.getDamage();
            double pct = (remaining * 100.0) / max;
            if (pct < minDurabilityPercent) {
                return false;
            }
        }
        return true;
    }

    /**
     * Nén nội dung Inventory (54 slot) bằng Paper ItemStack.serializeAsBytes() + GZIP.
     * Bảo toàn 100% Data Components 26.2, trim, custom enchant, Shulker Box.
     */
    public static byte[] serializeInventoryGzip(Inventory inv) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(baos);
             DataOutputStream dos = new DataOutputStream(gzip)) {
            int size = inv.getSize();
            dos.writeInt(size);
            for (int i = 0; i < size; i++) {
                ItemStack item = inv.getItem(i);
                if (item == null || item.getType().isAir()) {
                    dos.writeInt(0);
                } else {
                    byte[] raw = item.serializeAsBytes();
                    dos.writeInt(raw.length);
                    dos.write(raw);
                }
            }
        }
        return baos.toByteArray();
    }

    /**
     * Giải mã Inventory GZIP. Trả về số slot lỗi giải mã (0 = hoàn hảo).
     * Nếu > 0 hoặc ném IOException, caller PHẢI khóa trang kho Read-Only và KHÔNG ghi đè DB.
     */
    public static int deserializeInventoryGzip(byte[] compressed, Inventory target) throws IOException {
        if (compressed == null || compressed.length == 0) return 0;
        int corruptedSlots = 0;
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed));
             DataInputStream dis = new DataInputStream(gzip)) {
            int size = dis.readInt();
            if (size < 0 || size > MAX_INV_SIZE) {
                throw new IOException("Invalid serialized vault size: " + size);
            }
            int limit = Math.min(size, target.getSize());
            for (int i = 0; i < size; i++) {
                int len = dis.readInt();
                if (len < 0 || len > MAX_ITEM_BYTES) {
                    throw new IOException("Invalid serialized item byte length at slot " + i + ": " + len);
                }
                if (len > 0) {
                    byte[] raw = dis.readNBytes(len);
                    if (raw.length != len) {
                        throw new IOException("Truncated item bytes at slot " + i);
                    }
                    if (i < limit) {
                        try {
                            target.setItem(i, ItemStack.deserializeBytes(raw));
                        } catch (Exception ex) {
                            corruptedSlots++;
                            Logger.getLogger("SoraTeam").warning("Lỗi giải mã item tại slot " + i + " trong Kho Bang (khóa Read-Only chống mất đồ): " + ex.getMessage());
                            target.setItem(i, null);
                        }
                    }
                } else if (i < limit) {
                    target.setItem(i, null);
                }
            }
        }
        return corruptedSlots;
    }

    public static boolean isInventoryEmpty(Inventory inv) {
        if (inv == null) return true;
        for (ItemStack item : inv.getContents()) {
            if (item != null && !item.getType().isAir()) {
                return false;
            }
        }
        return true;
    }

    public static List<String> progressBarLore(String label, long current, long target) {
        List<String> list = new ArrayList<>();
        double pct = target <= 0 ? 100.0 : Math.min(100.0, (current * 100.0) / target);
        int filled = (int) Math.round(pct / 10.0);
        String bar = "&a" + "█".repeat(Math.max(0, filled)) + "&8" + "█".repeat(Math.max(0, 10 - filled));
        list.add("&7" + label + ": &f" + current + " &8/ &e" + target + " &7(" + String.format(Locale.US, "%.0f%%", pct) + ")");
        list.add(bar);
        return list;
    }
}

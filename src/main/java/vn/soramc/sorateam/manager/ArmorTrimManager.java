package vn.soramc.sorateam.manager;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import vn.soramc.sorateam.model.TeamData;
import vn.soramc.sorateam.util.TextUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Trang Trí Giáp Bang Chung (Team Armor Trim) mở từ Lv.5.
 * - Dùng Paper 26.2 RegistryAccess (zero deprecation).
 * - Bảo toàn đầy đủ namespace khi backup/restore trim gốc.
 * - Không xóa nhầm trim mới nếu người chơi đã tự ép trim khác đè lên đồng phục.
 * - Tự động bỏ qua vật phẩm có PDC của SoraPass để không đè Auto-Trim.
 */
public class ArmorTrimManager {
    private final Plugin plugin;
    private final NamespacedKey uniformKey;
    private final NamespacedKey backupPatternKey;
    private final NamespacedKey backupMaterialKey;
    private final NamespacedKey appliedPatternKey;
    private final NamespacedKey appliedMaterialKey;

    private static final List<String> TIER1_PATTERNS = List.of("coast", "dune", "sentry", "snout", "wild");
    private static final List<String> TIER2_PATTERNS = List.of("vex", "spire", "ward", "eye", "tide");
    private static final List<String> TIER3_PATTERNS = List.of("silence", "rib", "wayfinder", "host", "flow", "bolt");

    private static final List<String> TIER1_MATERIALS = List.of("iron", "gold", "diamond", "emerald", "amethyst");
    private static final List<String> TIER2_MATERIALS = List.of("quartz", "copper", "redstone", "lapis");
    private static final List<String> TIER3_MATERIALS = List.of("netherite", "resin");

    public ArmorTrimManager(Plugin plugin) {
        this.plugin = plugin;
        this.uniformKey = new NamespacedKey(plugin, "team_uniform");
        this.backupPatternKey = new NamespacedKey(plugin, "backup_trim_pattern");
        this.backupMaterialKey = new NamespacedKey(plugin, "backup_trim_material");
        this.appliedPatternKey = new NamespacedKey(plugin, "applied_trim_pattern");
        this.appliedMaterialKey = new NamespacedKey(plugin, "applied_trim_material");
    }

    private Registry<TrimPattern> patternRegistry() {
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.TRIM_PATTERN);
    }

    private Registry<TrimMaterial> materialRegistry() {
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.TRIM_MATERIAL);
    }

    public List<String> getUnlockedPatterns(int tier) {
        List<String> out = new ArrayList<>();
        if (tier >= 1) out.addAll(TIER1_PATTERNS);
        if (tier >= 2) out.addAll(TIER2_PATTERNS);
        if (tier >= 3) out.addAll(TIER3_PATTERNS);
        return out.stream().filter(k -> getPattern(k) != null).toList();
    }

    public List<String> getUnlockedMaterials(int tier) {
        List<String> out = new ArrayList<>();
        if (tier >= 1) out.addAll(TIER1_MATERIALS);
        if (tier >= 2) out.addAll(TIER2_MATERIALS);
        if (tier >= 3) out.addAll(TIER3_MATERIALS);
        return out.stream().filter(k -> getMaterial(k) != null).toList();
    }

    public TrimPattern getPattern(String key) {
        if (key == null || key.isEmpty()) return null;
        NamespacedKey nk = NamespacedKey.fromString(key.toLowerCase(Locale.ROOT));
        return nk == null ? null : patternRegistry().get(nk);
    }

    public TrimMaterial getMaterial(String key) {
        if (key == null || key.isEmpty()) return null;
        NamespacedKey nk = NamespacedKey.fromString(key.toLowerCase(Locale.ROOT));
        return nk == null ? null : materialRegistry().get(nk);
    }

    public int applyTeamUniform(Player player, TeamData team, boolean skipSoraPass) {
        TrimPattern pattern = getPattern(team.getTrimPatternKey());
        TrimMaterial material = getMaterial(team.getTrimMaterialKey());
        if (pattern == null || material == null) {
            player.sendMessage(TextUtil.color("&8[&b&lSoraTeam&8] &cChủ bang chưa chọn mẫu Đồng Phục Giáp Bang."));
            return 0;
        }
        NamespacedKey appliedPk = patternRegistry().getKey(pattern);
        NamespacedKey appliedMk = materialRegistry().getKey(material);

        int applied = 0;
        ItemStack[] armor = player.getInventory().getArmorContents();
        for (int i = 0; i < armor.length; i++) {
            ItemStack piece = armor[i];
            if (piece == null || !(piece.getItemMeta() instanceof ArmorMeta meta)) continue;

            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            if (skipSoraPass && isProtectedPdcItem(pdc)) {
                continue;
            }
            // Chỉ backup trim gốc lần đầu (lưu full NamespacedKey.asString() để bảo toàn datapack custom)
            if (!pdc.has(uniformKey, PersistentDataType.STRING)) {
                ArmorTrim existing = meta.getTrim();
                if (existing != null) {
                    NamespacedKey pk = patternRegistry().getKey(existing.getPattern());
                    NamespacedKey mk = materialRegistry().getKey(existing.getMaterial());
                    if (pk != null) pdc.set(backupPatternKey, PersistentDataType.STRING, pk.asString());
                    if (mk != null) pdc.set(backupMaterialKey, PersistentDataType.STRING, mk.asString());
                }
            }
            meta.setTrim(new ArmorTrim(material, pattern));
            pdc.set(uniformKey, PersistentDataType.STRING, team.getId().toString());
            if (appliedPk != null) pdc.set(appliedPatternKey, PersistentDataType.STRING, appliedPk.asString());
            if (appliedMk != null) pdc.set(appliedMaterialKey, PersistentDataType.STRING, appliedMk.asString());
            piece.setItemMeta(meta);
            applied++;
        }
        player.getInventory().setArmorContents(armor);
        return applied;
    }

    public int removeTeamUniform(Player player) {
        int restored = 0;
        ItemStack[] armor = player.getInventory().getArmorContents();
        for (int i = 0; i < armor.length; i++) {
            ItemStack piece = armor[i];
            if (piece == null || !(piece.getItemMeta() instanceof ArmorMeta meta)) continue;
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            if (!pdc.has(uniformKey, PersistentDataType.STRING)) continue;
            if (isProtectedPdcItem(pdc)) continue;

            // Kiểm tra xem người chơi có tự ép Trim khác đè lên sau khi mặc đồng phục không
            boolean stillUniformTrim = true;
            String expectedPat = pdc.get(appliedPatternKey, PersistentDataType.STRING);
            String expectedMat = pdc.get(appliedMaterialKey, PersistentDataType.STRING);
            ArmorTrim current = meta.getTrim();
            if (current != null && expectedPat != null && expectedMat != null) {
                NamespacedKey curPk = patternRegistry().getKey(current.getPattern());
                NamespacedKey curMk = materialRegistry().getKey(current.getMaterial());
                if (curPk == null || curMk == null
                        || !curPk.asString().equalsIgnoreCase(expectedPat)
                        || !curMk.asString().equalsIgnoreCase(expectedMat)) {
                    stillUniformTrim = false;
                }
            }

            if (stillUniformTrim) {
                String oldPat = pdc.get(backupPatternKey, PersistentDataType.STRING);
                String oldMat = pdc.get(backupMaterialKey, PersistentDataType.STRING);
                TrimPattern pat = getPattern(oldPat);
                TrimMaterial mat = getMaterial(oldMat);
                if (pat != null && mat != null) {
                    meta.setTrim(new ArmorTrim(mat, pat));
                } else {
                    meta.setTrim(null);
                }
            }
            pdc.remove(uniformKey);
            pdc.remove(backupPatternKey);
            pdc.remove(backupMaterialKey);
            pdc.remove(appliedPatternKey);
            pdc.remove(appliedMaterialKey);
            piece.setItemMeta(meta);
            restored++;
        }
        player.getInventory().setArmorContents(armor);
        return restored;
    }

    private boolean isProtectedPdcItem(PersistentDataContainer pdc) {
        List<String> configured = plugin.getConfig().getStringList("armor-trim.protected-pdc-namespaces");
        for (NamespacedKey key : pdc.getKeys()) {
            String ns = key.getNamespace().toLowerCase(Locale.ROOT);
            String k = key.getKey().toLowerCase(Locale.ROOT);
            if (ns.contains("sorapass") || k.contains("autotrim")) {
                return true;
            }
            for (String c : configured) {
                if (!c.isEmpty() && ns.equalsIgnoreCase(c)) {
                    return true;
                }
            }
        }
        return false;
    }
}

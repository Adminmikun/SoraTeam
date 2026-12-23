package vn.soramc.sorateam.manager;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import vn.soramc.sorateam.model.LevelDefinition;

import java.io.File;
import java.util.*;
import java.util.logging.Logger;

public class LevelManager {
    private final Map<Integer, LevelDefinition> levels = new TreeMap<>();
    private final Logger logger;

    public LevelManager(Logger logger) {
        this.logger = logger;
    }

    public void load(File file) {
        levels.clear();
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yaml.getConfigurationSection("levels");
        if (sec == null) return;

        for (String key : sec.getKeys(false)) {
            int lvl;
            try {
                lvl = Integer.parseInt(key);
            } catch (NumberFormatException e) {
                continue;
            }
            ConfigurationSection ls = sec.getConfigurationSection(key);
            if (ls == null) continue;

            Map<Material, Integer> reqItems = new LinkedHashMap<>();
            ConfigurationSection itemsSec = ls.getConfigurationSection("requirements.items");
            if (itemsSec != null) {
                for (String matName : itemsSec.getKeys(false)) {
                    Material mat = Material.matchMaterial(matName);
                    int qty = itemsSec.getInt(matName, 0);
                    if (mat != null && qty > 0) {
                        reqItems.put(mat, qty);
                    } else {
                        logger.warning("levels.yml: Material không hợp lệ '" + matName + "' ở cấp " + lvl);
                    }
                }
            }

            LevelDefinition def = new LevelDefinition(
                    lvl,
                    ls.getString("name", "&aCấp " + lvl),
                    ls.getStringList("lore"),
                    ls.getInt("max-members", 5),
                    ls.getInt("max-warps", 0),
                    ls.getInt("max-allies", 0),
                    ls.getInt("max-claims", 0),
                    ls.getInt("max-vault-pages", 0),
                    ls.getInt("daily-quest-slots", 0),
                    ls.getInt("armor-trim-tier", 0),
                    ls.getBoolean("unlocks.home", false),
                    ls.getBoolean("unlocks.warp", false),
                    ls.getBoolean("unlocks.claim", false),
                    ls.getBoolean("unlocks.ally", false),
                    ls.getBoolean("unlocks.bank-log", false),
                    ls.getBoolean("unlocks.quests", false),
                    ls.getBoolean("unlocks.armor-trim", false),
                    ls.getBoolean("unlocks.vault", false),
                    ls.getBoolean("unlocks.vault-perms", false),
                    ls.getBoolean("unlocks.featured-recruit", false),
                    ls.getDouble("requirements.money", 0.0),
                    ls.getLong("requirements.coin", 0L),
                    reqItems
            );
            levels.put(lvl, def);
        }
    }

    public LevelDefinition getLevel(int level) {
        LevelDefinition def = levels.get(level);
        if (def != null) return def;
        return levels.isEmpty()
                ? new LevelDefinition(1, "&aCấp 1", List.of(), 5, 0, 0, 0, 0, 0, 0,
                false, false, false, false, false, false, false, false, false, false, 0, 0, Map.of())
                : levels.values().iterator().next();
    }

    public Optional<LevelDefinition> getNextLevel(int currentLevel) {
        return Optional.ofNullable(levels.get(currentLevel + 1));
    }

    public int getMaxLevel() {
        return levels.keySet().stream().mapToInt(Integer::intValue).max().orElse(1);
    }

    public Collection<LevelDefinition> getAllLevels() {
        return Collections.unmodifiableCollection(levels.values());
    }
}

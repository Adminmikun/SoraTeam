package vn.soramc.sorateam.model;

import org.bukkit.Material;

import java.util.Collections;
import java.util.List;
import java.util.Map;

public record LevelDefinition(
        int level,
        String name,
        List<String> lore,
        int maxMembers,
        int maxWarps,
        int maxAllies,
        int maxClaims,
        int maxVaultPages,
        int dailyQuestSlots,
        int armorTrimTier,
        boolean unlockHome,
        boolean unlockWarp,
        boolean unlockClaim,
        boolean unlockAlly,
        boolean unlockBankLog,
        boolean unlockQuests,
        boolean unlockArmorTrim,
        boolean unlockVault,
        boolean unlockVaultPerms,
        boolean unlockFeaturedRecruit,
        double requiredMoney,
        long requiredCoin,
        Map<Material, Integer> requiredItems
) {
    public LevelDefinition {
        lore = lore == null ? List.of() : List.copyOf(lore);
        requiredItems = requiredItems == null ? Map.of() : Collections.unmodifiableMap(requiredItems);
    }
}

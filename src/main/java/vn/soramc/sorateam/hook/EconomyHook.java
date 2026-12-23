package vn.soramc.sorateam.hook;

import net.milkbowl.vault.economy.Economy;
import org.black_ixx.playerpoints.PlayerPoints;
import org.black_ixx.playerpoints.PlayerPointsAPI;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.UUID;
import java.util.logging.Logger;

public class EconomyHook {
    private Economy vaultEconomy;
    private PlayerPointsAPI playerPointsApi;

    public void setup() {
        if (Bukkit.getPluginManager().isPluginEnabled("Vault")) {
            RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
            if (rsp != null) {
                this.vaultEconomy = rsp.getProvider();
            }
        }
        if (Bukkit.getPluginManager().isPluginEnabled("PlayerPoints")) {
            try {
                PlayerPoints pp = PlayerPoints.getInstance();
                if (pp != null) {
                    this.playerPointsApi = pp.getAPI();
                }
            } catch (Exception ex) {
                Logger.getLogger("SoraTeam").warning("Không thể hook PlayerPoints: " + ex.getMessage());
            }
        }
    }

    public boolean hasVault() { return vaultEconomy != null; }
    public boolean hasPlayerPoints() { return playerPointsApi != null; }

    public double getMoney(OfflinePlayer player) {
        if (vaultEconomy == null || player == null) return 0.0;
        return vaultEconomy.getBalance(player);
    }

    public boolean hasMoney(OfflinePlayer player, double amount) {
        if (!Double.isFinite(amount) || amount < 0) return false;
        if (amount == 0) return true;
        return vaultEconomy != null && vaultEconomy.has(player, amount);
    }

    public boolean withdrawMoney(OfflinePlayer player, double amount) {
        if (!Double.isFinite(amount) || amount <= 0 || vaultEconomy == null) return false;
        if (!vaultEconomy.has(player, amount)) return false;
        return vaultEconomy.withdrawPlayer(player, amount).transactionSuccess();
    }

    public boolean depositMoney(OfflinePlayer player, double amount) {
        if (!Double.isFinite(amount) || amount <= 0 || vaultEconomy == null) return false;
        return vaultEconomy.depositPlayer(player, amount).transactionSuccess();
    }

    public int getCoin(UUID uuid) {
        if (playerPointsApi == null || uuid == null) return 0;
        return playerPointsApi.look(uuid);
    }

    public boolean hasCoin(UUID uuid, int amount) {
        if (amount <= 0) return true;
        return playerPointsApi != null && playerPointsApi.look(uuid) >= amount;
    }

    public boolean takeCoin(UUID uuid, int amount) {
        if (amount <= 0 || playerPointsApi == null) return false;
        return playerPointsApi.take(uuid, amount);
    }
}

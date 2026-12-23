package vn.soramc.sorateam;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import vn.soramc.sorateam.api.SoraTeamAPI;
import vn.soramc.sorateam.command.TeamAdminCommand;
import vn.soramc.sorateam.command.TeamCommand;
import vn.soramc.sorateam.command.WarCommand;
import vn.soramc.sorateam.gui.MenuManager;
import vn.soramc.sorateam.hook.DiscordWebhookHook;
import vn.soramc.sorateam.hook.EconomyHook;
import vn.soramc.sorateam.hook.ExternalPluginHooks;
import vn.soramc.sorateam.hook.SoraTeamPlaceholders;
import vn.soramc.sorateam.listener.TeamChatListener;
import vn.soramc.sorateam.manager.ArmorTrimManager;
import vn.soramc.sorateam.manager.ChatPromptManager;
import vn.soramc.sorateam.manager.ClaimManager;
import vn.soramc.sorateam.manager.LevelManager;
import vn.soramc.sorateam.manager.QuestManager;
import vn.soramc.sorateam.manager.ScoringManager;
import vn.soramc.sorateam.manager.TeamManager;
import vn.soramc.sorateam.manager.VaultManager;
import vn.soramc.sorateam.manager.WarManager;
import vn.soramc.sorateam.storage.DatabaseManager;

import java.io.File;

/**
 * Main class của plugin SoraTeam (Leaf/Paper 26.2, Java 25).
 */
public class SoraTeamPlugin extends JavaPlugin {

    private DatabaseManager databaseManager;
    private LevelManager levelManager;
    private EconomyHook economyHook;
    private ExternalPluginHooks externalPluginHooks;
    private DiscordWebhookHook discordWebhookHook;
    private ChatPromptManager chatPromptManager;
    private ArmorTrimManager armorTrimManager;
    private TeamManager teamManager;
    private VaultManager vaultManager;
    private ClaimManager claimManager;
    private ScoringManager scoringManager;
    private QuestManager questManager;
    private WarManager warManager;
    private MenuManager menuManager;
    private SoraTeamPlaceholders placeholders;

    @Override
    public void onEnable() {
        saveDefaultResource("config.yml");
        saveDefaultResource("levels.yml");
        saveDefaultResource("scoring.yml");
        saveDefaultResource("war.yml");
        saveDefaultResource("messages.yml");
        reloadConfig();

        try {
            File dbFile = new File(getDataFolder(), "sorateam.db");
            databaseManager = new DatabaseManager(dbFile, getLogger());
            databaseManager.init();
        } catch (Exception ex) {
            getLogger().severe("Không thể khởi tạo cơ sở dữ liệu SQLite: " + ex.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        levelManager = new LevelManager(getLogger());
        levelManager.load(new File(getDataFolder(), "levels.yml"));

        economyHook = new EconomyHook();
        economyHook.setup();

        externalPluginHooks = new ExternalPluginHooks();
        externalPluginHooks.setup();

        discordWebhookHook = new DiscordWebhookHook(getLogger());
        discordWebhookHook.setWebhookUrl(getConfig().getString("discord.webhook-url", ""));

        chatPromptManager = new ChatPromptManager(this);
        armorTrimManager = new ArmorTrimManager(this);
        claimManager = new ClaimManager(this);
        vaultManager = new VaultManager(this);
        scoringManager = new ScoringManager(this);
        scoringManager.loadConfig(new File(getDataFolder(), "scoring.yml"));
        questManager = new QuestManager(this);
        warManager = new WarManager(this);
        warManager.loadConfig(new File(getDataFolder(), "war.yml"));
        teamManager = new TeamManager(this);
        menuManager = new MenuManager(this);

        // Nạp toàn bộ bang hội + claims từ SQLite
        loadMessagesConfig();
        teamManager.loadAll();

        // Đăng ký Listeners
        var pm = getServer().getPluginManager();
        pm.registerEvents(chatPromptManager, this);
        pm.registerEvents(new TeamChatListener(this), this);
        pm.registerEvents(menuManager, this);
        pm.registerEvents(vaultManager, this);
        pm.registerEvents(claimManager, this);
        pm.registerEvents(scoringManager, this);
        pm.registerEvents(warManager, this);

        // Đăng ký Commands (tách biệt hoàn toàn player vs war vs admin)
        registerCommand("team", new TeamCommand(this));
        registerCommand("teamchien", new WarCommand(this));
        registerCommand("teamadmin", new TeamAdminCommand(this));

        // Khởi chạy các task định kỳ
        vaultManager.startAutoSaveTask();
        scoringManager.startTasks();
        warManager.startTask();

        // Đăng ký Java API qua Bukkit ServicesManager
        getServer().getServicesManager().register(SoraTeamAPI.class, teamManager, this, ServicePriority.Normal);

        // Đăng ký PlaceholderAPI Expansion
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            placeholders = new SoraTeamPlaceholders(this);
            placeholders.register();
            getLogger().info("Đã đăng ký PlaceholderAPI expansion %sorateam_*%.");
        }

        getLogger().info("SoraTeam v" + getPluginMeta().getVersion() + " đã khởi động thành công (Paper/Leaf 26.2, Java 25).");
    }

    @Override
    public void onDisable() {
        if (placeholders != null) {
            try {
                placeholders.unregister();
            } catch (Exception ignored) {}
            placeholders = null;
        }
        getServer().getServicesManager().unregisterAll(this);

        if (chatPromptManager != null) chatPromptManager.clearAll();
        if (warManager != null) warManager.shutdown();
        if (scoringManager != null) scoringManager.flushDirtyScores();
        if (vaultManager != null) vaultManager.saveAllSyncOnShutdown();
        if (databaseManager != null) databaseManager.shutdown();

        getLogger().info("SoraTeam đã tắt an toàn và lưu toàn bộ dữ liệu.");
    }

    public void reloadAllConfigs() {
        reloadConfig();
        levelManager.load(new File(getDataFolder(), "levels.yml"));
        scoringManager.loadConfig(new File(getDataFolder(), "scoring.yml"));
        warManager.loadConfig(new File(getDataFolder(), "war.yml"));
        discordWebhookHook.setWebhookUrl(getConfig().getString("discord.webhook-url", ""));
        loadMessagesConfig();
        scoringManager.refreshLeaderboardsAsync();
    }

    private void loadMessagesConfig() {
        File mf = new File(getDataFolder(), "messages.yml");
        if (mf.exists() && teamManager != null) {
            YamlConfiguration yml = YamlConfiguration.loadConfiguration(mf);
            teamManager.setMsgPrefix(yml.getString("prefix", "&8[&b&lSoraTeam&8] &r"));
        }
    }

    private void saveDefaultResource(String name) {
        File f = new File(getDataFolder(), name);
        if (!f.exists()) {
            saveResource(name, false);
        }
    }

    private void registerCommand(String name, Object handler) {
        PluginCommand cmd = getCommand(name);
        if (cmd == null) {
            getLogger().warning("Không tìm thấy lệnh '" + name + "' trong plugin.yml!");
            return;
        }
        if (handler instanceof org.bukkit.command.CommandExecutor exec) {
            cmd.setExecutor(exec);
        }
        if (handler instanceof org.bukkit.command.TabCompleter tab) {
            cmd.setTabCompleter(tab);
        }
    }

    public DatabaseManager getDatabaseManager() { return databaseManager; }
    public LevelManager getLevelManager() { return levelManager; }
    public EconomyHook getEconomyHook() { return economyHook; }
    public ExternalPluginHooks getExternalPluginHooks() { return externalPluginHooks; }
    public ExternalPluginHooks getExternalHooks() { return externalPluginHooks; }
    public DiscordWebhookHook getDiscordWebhookHook() { return discordWebhookHook; }
    public ChatPromptManager getChatPromptManager() { return chatPromptManager; }
    public ArmorTrimManager getArmorTrimManager() { return armorTrimManager; }
    public TeamManager getTeamManager() { return teamManager; }
    public VaultManager getVaultManager() { return vaultManager; }
    public ClaimManager getClaimManager() { return claimManager; }
    public ScoringManager getScoringManager() { return scoringManager; }
    public QuestManager getQuestManager() { return questManager; }
    public WarManager getWarManager() { return warManager; }
    public MenuManager getMenuManager() { return menuManager; }
}

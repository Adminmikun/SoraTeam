package vn.soramc.sorateam.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import vn.soramc.sorateam.SoraTeamPlugin;
import vn.soramc.sorateam.model.TeamData;
import vn.soramc.sorateam.security.SoraPermission;
import vn.soramc.sorateam.util.TextUtil;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Lệnh /teamchien (alias /bhchien) cho hệ thống ghép trận Team Chiến PvP.
 */
public class WarCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBS = List.of("timtran", "huy", "thamgia", "lichsu", "menu");
    private final SoraTeamPlugin plugin;

    public WarCommand(SoraTeamPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(TextUtil.color("&cChỉ người chơi mới có thể dùng /teamchien."));
            return true;
        }
        if (!SoraPermission.PLAYER_WAR.has(player)) {
            plugin.getTeamManager().msg(player, "&cBạn không có quyền tham gia Team Chiến.");
            return true;
        }
        TeamData team = plugin.getTeamManager().getPlayerTeam(player.getUniqueId());
        if (team == null) {
            plugin.getTeamManager().msg(player, "&cBạn cần vào Bang Hội trước khi tham gia Team Chiến!");
            return true;
        }

        if (args.length == 0) {
            plugin.getMenuManager().openWarMenu(player, team);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "timtran", "queue", "join" -> plugin.getWarManager().joinQueue(player, team);
            case "huy", "cancel", "leave" -> plugin.getWarManager().leaveQueue(player, team);
            case "thamgia", "roster", "ready" -> plugin.getWarManager().optInOrOutRoster(player, team);
            case "lichsu", "history" -> plugin.getMenuManager().openWarHistoryMenu(player, team);
            case "menu" -> plugin.getMenuManager().openWarMenu(player, team);
            default -> plugin.getTeamManager().msg(player,
                    "&eCách dùng: /" + label + " [timtran|huy|thamgia|lichsu]");
        }
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        if (!(sender instanceof Player p) || !SoraPermission.PLAYER_WAR.has(p)) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBS.stream().filter(s -> s.startsWith(prefix)).collect(Collectors.toList());
        }
        return Collections.emptyList();
    }
}

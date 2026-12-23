package vn.soramc.sorateam.listener;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import vn.soramc.sorateam.SoraTeamPlugin;
import vn.soramc.sorateam.model.MemberStats;
import vn.soramc.sorateam.model.TeamData;
import vn.soramc.sorateam.security.SoraPermission;
import vn.soramc.sorateam.util.TextUtil;

import java.util.UUID;

public class TeamChatListener implements Listener {
    private final SoraTeamPlugin plugin;

    public TeamChatListener(SoraTeamPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player sender = event.getPlayer();
        if (plugin.getChatPromptManager().hasPrompt(sender.getUniqueId())) return;
        if (!plugin.getTeamManager().isTeamChatEnabled(sender.getUniqueId())) return;

        TeamData team = plugin.getTeamManager().getPlayerTeam(sender.getUniqueId());
        if (team == null) {
            plugin.getTeamManager().toggleTeamChat(sender.getUniqueId());
            return;
        }
        event.setCancelled(true);
        String msg = PlainTextComponentSerializer.plainText().serialize(event.message());

        Bukkit.getScheduler().runTask(plugin, () -> {
            TeamData current = plugin.getTeamManager().getPlayerTeam(sender.getUniqueId());
            if (current == null) return;
            MemberStats ms = current.getMembers().get(sender.getUniqueId());
            String rankName = ms != null ? ms.getRank().displayName() : "";

            // Ghép Component.text(msg) để chống hoàn toàn Color/Hex Injection từ tin nhắn người chơi
            Component formatted = TextUtil.color("&8[&bChat Bang&8] &e" + rankName + " &f" + sender.getName() + "&8: ")
                    .append(Component.text(msg, NamedTextColor.WHITE));
            Component spyFormatted = TextUtil.color("&8[&7Spy&8] &8[&b" + current.getName() + "&8] &f" + sender.getName() + "&8: ")
                    .append(Component.text(msg, NamedTextColor.GRAY));

            for (UUID u : current.getMembers().keySet()) {
                Player p = Bukkit.getPlayer(u);
                if (p != null) p.sendMessage(formatted);
            }
            for (UUID spyId : plugin.getTeamManager().getChatSpyUsers()) {
                if (current.isMember(spyId)) continue;
                Player spy = Bukkit.getPlayer(spyId);
                if (spy != null && SoraPermission.STAFF_CHATSPY.has(spy)) {
                    spy.sendMessage(spyFormatted);
                }
            }
        });
    }
}

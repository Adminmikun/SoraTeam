package vn.soramc.sorateam.manager;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import vn.soramc.sorateam.util.TextUtil;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Nhập liệu qua Chat (thay cho AnvilGUI & OAK_SIGN) tương thích 100% Java + Bedrock Geyser.
 * Tự hết hạn sau 30 giây, gõ "huy" để hủy, dọn sạch khi người chơi thoát hoặc đổi bang/chức vụ.
 */
public class ChatPromptManager implements Listener {
    private record PromptSession(Consumer<String> onInput, long expiresAt) {}

    private final Plugin plugin;
    private final ConcurrentHashMap<UUID, PromptSession> sessions = new ConcurrentHashMap<>();

    public ChatPromptManager(Plugin plugin) {
        this.plugin = plugin;
    }

    public void prompt(Player player, String instruction, Consumer<String> onInputSync) {
        player.closeInventory();
        sessions.put(player.getUniqueId(), new PromptSession(onInputSync, System.currentTimeMillis() + 30_000L));
        player.sendMessage(TextUtil.color("&8[&b&lSoraTeam&8] &f" + instruction));
        player.sendMessage(TextUtil.color("&7(Gõ &chuy &7để hủy thao tác, tự hết hạn sau 30 giây)"));
    }

    public void cancel(UUID uuid) {
        if (uuid != null) {
            sessions.remove(uuid);
        }
    }

    public boolean hasPrompt(UUID uuid) {
        PromptSession s = sessions.get(uuid);
        if (s == null) return false;
        if (System.currentTimeMillis() > s.expiresAt()) {
            sessions.remove(uuid);
            return false;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAsyncChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        PromptSession session = sessions.remove(player.getUniqueId());
        if (session == null) return;

        if (System.currentTimeMillis() > session.expiresAt()) {
            Bukkit.getScheduler().runTask(plugin, () ->
                    player.sendMessage(TextUtil.color("&8[&b&lSoraTeam&8] &cHết thời gian nhập liệu.")));
            return;
        }

        event.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (text.equalsIgnoreCase("huy") || text.equalsIgnoreCase("cancel")) {
                player.sendMessage(TextUtil.color("&8[&b&lSoraTeam&8] &eĐã hủy thao tác nhập liệu."));
                return;
            }
            session.onInput().accept(text);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        sessions.remove(event.getPlayer().getUniqueId());
    }

    public void clearAll() {
        sessions.clear();
    }
}

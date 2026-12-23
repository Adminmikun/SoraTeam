package vn.soramc.sorateam.gui;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import vn.soramc.sorateam.util.TextUtil;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Menu base không dùng kính viền (glass pane filler) - để trống các ô nền,
 * mọi nút là 1 chạm (chuẩn Java + Bedrock Geyser).
 */
public class SoraMenuHolder implements InventoryHolder {
    private final Inventory inventory;
    private final Map<Integer, Consumer<Player>> actions = new HashMap<>();

    public SoraMenuHolder(int size, String title) {
        this.inventory = Bukkit.createInventory(this, size, TextUtil.color(title));
    }

    public void setButton(int slot, ItemStack item, Consumer<Player> onClick) {
        if (slot < 0 || slot >= inventory.getSize()) return;
        inventory.setItem(slot, item);
        if (onClick != null) {
            actions.put(slot, onClick);
        }
    }

    public void handleClick(int slot, Player player) {
        Consumer<Player> action = actions.get(slot);
        if (action != null) {
            action.accept(player);
        }
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}

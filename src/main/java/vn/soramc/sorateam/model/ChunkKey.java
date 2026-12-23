package vn.soramc.sorateam.model;

import org.bukkit.Chunk;
import org.bukkit.Location;

public record ChunkKey(String world, int x, int z) {
    public static ChunkKey of(Chunk chunk) {
        return new ChunkKey(chunk.getWorld().getName(), chunk.getX(), chunk.getZ());
    }

    public static ChunkKey of(Location loc) {
        return loc != null && loc.getWorld() != null ? new ChunkKey(loc.getWorld().getName(), loc.getBlockX() >> 4, loc.getBlockZ() >> 4) : null;
    }

    public boolean isAdjacentTo(ChunkKey other) {
        if (!this.world.equals(other.world)) return false;
        int dx = Math.abs(this.x - other.x);
        int dz = Math.abs(this.z - other.z);
        return (dx == 1 && dz == 0) || (dx == 0 && dz == 1);
    }
}

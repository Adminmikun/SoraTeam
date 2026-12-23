package vn.soramc.sorateam.hook;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.logging.Logger;

/**
 * Soft-hook qua reflection an toàn (không đòi hỏi compile dependency nặng):
 * - GriefPrevention: chống Team Claim hoặc RTP /teamchien đè lên đất xẻng vàng.
 * - PvPManager: bật PvP tạm thời cho tuyển thủ trong trận /teamchien.
 */
public class ExternalPluginHooks {
    private static final Logger LOG = Logger.getLogger("SoraTeam");

    private Object gpDataStore;
    private Method gpGetClaimAt;
    private boolean gpAvailable;

    private Object pvpPlayerHandler;
    private Method pvpGetPlayer;
    private Method pvpSetPvp;
    private boolean pvpManagerAvailable;

    public void setup() {
        // GriefPrevention
        if (Bukkit.getPluginManager().isPluginEnabled("GriefPrevention")) {
            try {
                Class<?> gpClass = Class.forName("me.ryanhamshire.GriefPrevention.GriefPrevention");
                Field instField = gpClass.getField("instance");
                Object gpInstance = instField.get(null);
                Field dsField = gpClass.getField("dataStore");
                this.gpDataStore = dsField.get(gpInstance);
                Class<?> claimClass = Class.forName("me.ryanhamshire.GriefPrevention.Claim");
                this.gpGetClaimAt = gpDataStore.getClass().getMethod("getClaimAt", Location.class, boolean.class, claimClass);
                this.gpAvailable = true;
            } catch (Exception ex) {
                this.gpAvailable = false;
                LOG.warning("[SoraTeam] Không thể hook GriefPrevention (" + ex.getClass().getSimpleName() + ": " + ex.getMessage() + ")");
            }
        }

        // PvPManager
        if (Bukkit.getPluginManager().isPluginEnabled("PvPManager")) {
            try {
                Object pmPlugin = Bukkit.getPluginManager().getPlugin("PvPManager");
                if (pmPlugin != null) {
                    Method getHandler = pmPlugin.getClass().getMethod("getPlayerHandler");
                    this.pvpPlayerHandler = getHandler.invoke(pmPlugin);
                    this.pvpGetPlayer = pvpPlayerHandler.getClass().getMethod("get", Player.class);
                    Class<?> pvpPlayerClass = pvpGetPlayer.getReturnType();
                    this.pvpSetPvp = pvpPlayerClass.getMethod("setPvP", boolean.class);
                    this.pvpManagerAvailable = true;
                }
            } catch (Exception ex) {
                this.pvpManagerAvailable = false;
                LOG.warning("[SoraTeam] Không thể hook PvPManager (" + ex.getClass().getSimpleName() + ": " + ex.getMessage() + ")");
            }
        }
    }

    public boolean hasGriefPreventionClaimAt(Location loc) {
        if (!gpAvailable || loc == null || loc.getWorld() == null) return false;
        try {
            Object claim = gpGetClaimAt.invoke(gpDataStore, loc, true, null);
            return claim != null;
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Kiểm tra lưới 4x4 điểm (mỗi 4 block + viền 15) trong chunk xem có đè lên claim GriefPrevention không.
     * KHÔNG ép load chunk mới (nhận World + cx, cz trực tiếp).
     */
    public boolean chunkOverlapsGriefPrevention(World world, int cx, int cz) {
        if (!gpAvailable || world == null) return false;
        int bx = cx << 4;
        int bz = cz << 4;
        int[] coords = {0, 4, 8, 12, 15};
        for (int ox : coords) {
            for (int oz : coords) {
                Location loc = new Location(world, bx + ox, 64, bz + oz);
                if (hasGriefPreventionClaimAt(loc)) return true;
            }
        }
        return false;
    }

    public boolean chunkOverlapsGriefPrevention(Chunk chunk) {
        if (chunk == null) return false;
        return chunkOverlapsGriefPrevention(chunk.getWorld(), chunk.getX(), chunk.getZ());
    }

    public void forceEnablePvPInWar(Player player) {
        if (!pvpManagerAvailable || player == null) return;
        try {
            Object pvpPlayer = pvpGetPlayer.invoke(pvpPlayerHandler, player);
            if (pvpPlayer != null) {
                pvpSetPvp.invoke(pvpPlayer, true);
            }
        } catch (Exception ignored) {}
    }
}

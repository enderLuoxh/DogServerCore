package dev.dsh.bedrockcropview;

import net.momirealms.craftengine.core.block.ImmutableBlockState;
import net.momirealms.craftengine.core.block.entity.render.ConstantBlockEntityRenderer;
import net.momirealms.craftengine.core.entity.culling.CullableHolder;
import net.momirealms.craftengine.core.entity.player.Player;
import net.momirealms.craftengine.core.plugin.CraftEngine;
import net.momirealms.craftengine.core.plugin.network.NetworkManager;
import net.momirealms.craftengine.core.world.BlockPos;
import net.momirealms.craftengine.core.world.CEWorld;
import net.momirealms.craftengine.core.world.WorldManager;
import net.momirealms.craftengine.core.world.chunk.CEChunk;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Main-thread scanner. It looks only at loaded chunks around each Bedrock
 * player and wraps only the already-tracked crop renderers it can identify.
 */
public final class CropRangeService {
    private final BedrockCropViewRangePlugin plugin;
    private final Settings settings;
    private final CropFilter filter;
    private final Map<UUID, PlayerState> states = new HashMap<>();

    private BukkitTask scanTask;
    private BukkitTask refreshTask;

    public CropRangeService(BedrockCropViewRangePlugin plugin, Settings settings) {
        this.plugin = plugin;
        this.settings = settings;
        this.filter = new CropFilter(new CropRules(settings.cropIds()));
    }

    public Settings settings() {
        return settings;
    }

    public void start() {
        scanTask = Bukkit.getScheduler().runTaskTimer(plugin, this::scanAll, 20L, settings.scanIntervalTicks());
        refreshTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshAll, 25L, settings.hysteresisIntervalTicks());
    }

    public void stop() {
        if (scanTask != null) {
            scanTask.cancel();
            scanTask = null;
        }
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
        for (PlayerState state : new ArrayList<>(states.values())) {
            restoreAll(state);
        }
        states.clear();
    }

    public void onQuit(org.bukkit.entity.Player bukkitPlayer) {
        PlayerState state = states.remove(bukkitPlayer.getUniqueId());
        if (state != null) {
            restoreAll(state);
        }
    }

    public void onWorldChange(org.bukkit.entity.Player bukkitPlayer) {
        PlayerState state = states.remove(bukkitPlayer.getUniqueId());
        if (state != null) {
            restoreAll(state);
        }
    }

    private void scanAll() {
        CraftEngine craftEngine = CraftEngine.instance();
        if (craftEngine == null) {
            return;
        }
        NetworkManager network = craftEngine.networkManager();
        WorldManager worlds = craftEngine.worldManager();
        for (org.bukkit.entity.Player bukkitPlayer : Bukkit.getOnlinePlayers()) {
            Player cePlayer = network.getOnlineUser(bukkitPlayer.getUniqueId());
            if (cePlayer == null || !cePlayer.isOnline() || !cePlayer.isBedrockPlayer()) {
                continue;
            }
            net.momirealms.craftengine.core.world.World world = worlds.getWorld(bukkitPlayer.getWorld().getUID());
            if (world == null) {
                continue;
            }
            CEWorld ceWorld = world.ceWorld();
            if (ceWorld == null) {
                continue;
            }
            UUID worldId = bukkitPlayer.getWorld().getUID();
            PlayerState state = states.computeIfAbsent(bukkitPlayer.getUniqueId(), id -> new PlayerState(id, worldId));
            if (!state.worldId.equals(worldId)) {
                restoreAll(state);
                state.worldId = worldId;
            }
            scan(state, cePlayer, ceWorld, bukkitPlayer);
        }
    }

    private void scan(PlayerState state, Player cePlayer, CEWorld ceWorld, org.bukkit.entity.Player bukkitPlayer) {
        int radius = settings.maxChunkRadius();
        int centerChunkX = bukkitPlayer.getLocation().getBlockX() >> 4;
        int centerChunkZ = bukkitPlayer.getLocation().getBlockZ() >> 4;
        int added = 0;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                CEChunk chunk = ceWorld.getChunkAtIfLoaded(centerChunkX + dx, centerChunkZ + dz);
                if (chunk == null || !chunk.isLoaded()) {
                    continue;
                }
                List<BlockPos> positions = chunk.constantBlockEntityRendererPositions();
                if (positions == null || positions.isEmpty()) {
                    continue;
                }
                for (BlockPos pos : positions) {
                    ImmutableBlockState blockState = chunk.getBlockState(pos);
                    boolean isCrop = filter.isCropBlock(blockState);
                    ConstantBlockEntityRenderer renderer = chunk.getConstantBlockEntityRenderer(pos);
                    boolean supported = isCrop && CropFilter.isSupportedRenderer(renderer, settings.farDistance());
                    CropCullableView existing = state.wrapped.get(pos);

                    CullableHolder holder = cePlayer.getTrackedBlockEntity(pos);
                    if (holder == null) {
                        state.wrapped.remove(pos);
                        continue;
                    }
                    if (existing != null && holder.cullable != existing) {
                        // CraftEngine rebuilt/replaced the per-player renderer.
                        // Forget the stale wrapper and wrap the current renderer.
                        state.wrapped.remove(pos);
                        existing = null;
                    }
                    if (!supported) {
                        if (existing != null) {
                            unwrap(state, cePlayer, pos, existing, renderer);
                        }
                        continue;
                    }
                    if (existing != null && existing.matches(renderer)) {
                        continue;
                    }
                    if (existing == null && state.wrapped.size() >= settings.maxCropsPerPlayer()) {
                        continue;
                    }
                    if (existing != null) {
                        existing.restoreOriginal(cePlayer);
                    }

                    CropCullableView wrapper = new CropCullableView(
                            renderer,
                            pos,
                            settings.nearDistance(),
                            settings.farDistance(),
                            Math.sqrt(distanceSq(cePlayer, pos))
                    );
                    holder.replace(cePlayer, wrapper);
                    // If CraftEngine currently has this renderer culled (for
                    // example occlusion or >64 blocks), sending a range now
                    // would briefly re-show it. show() will apply the range
                    // when CraftEngine restores the renderer.
                    if (holder.isShown) {
                        wrapper.applyCurrent(cePlayer);
                    }
                    state.wrapped.put(pos, wrapper);
                    added++;
                }
            }
        }

        if (settings.debug()) {
            plugin.getLogger().info("crop-view scan " + bukkitPlayer.getName()
                    + ": wrapped=" + state.wrapped.size() + ", new=" + added);
        }
    }

    private void unwrap(
            PlayerState state,
            Player cePlayer,
            BlockPos pos,
            CropCullableView wrapper,
            ConstantBlockEntityRenderer currentRenderer
    ) {
        CullableHolder holder = cePlayer.getTrackedBlockEntity(pos);
        if (holder != null && holder.cullable == wrapper) {
            if (currentRenderer != null) {
                wrapper.restoreOriginal(cePlayer);
                holder.replace(cePlayer, currentRenderer);
            } else {
                holder.remove(cePlayer);
            }
        }
        state.wrapped.remove(pos);
    }

    private void refreshAll() {
        for (PlayerState state : states.values()) {
            Player cePlayer = getOnlineCEPlayer(state.uuid);
            if (cePlayer == null) {
                continue;
            }
            for (CropCullableView wrapper : state.wrapped.values()) {
                wrapper.refresh(cePlayer);
            }
        }
    }

    private void restoreAll(PlayerState state) {
        if (state.wrapped.isEmpty()) {
            return;
        }
        Player cePlayer = getOnlineCEPlayer(state.uuid);
        if (cePlayer == null) {
            state.wrapped.clear();
            return;
        }
        for (CropCullableView wrapper : state.wrapped.values()) {
            CullableHolder holder = cePlayer.getTrackedBlockEntity(wrapper.pos());
            if (holder != null && holder.cullable == wrapper) {
                wrapper.restoreOriginal(cePlayer);
                holder.replace(cePlayer, wrapper.delegate());
            }
        }
        state.wrapped.clear();
    }

    private static Player getOnlineCEPlayer(UUID uuid) {
        CraftEngine craftEngine = CraftEngine.instance();
        if (craftEngine == null) {
            return null;
        }
        Player player = craftEngine.networkManager().getOnlineUser(uuid);
        return player != null && player.isOnline() ? player : null;
    }

    private static double distanceSq(Player player, BlockPos pos) {
        double dx = player.x() - (pos.x() + 0.5D);
        double dy = player.y() - (pos.y() + 0.5D);
        double dz = player.z() - (pos.z() + 0.5D);
        return dx * dx + dy * dy + dz * dz;
    }

    private static final class PlayerState {
        private final UUID uuid;
        private UUID worldId;
        private final Map<BlockPos, CropCullableView> wrapped = new HashMap<>();

        private PlayerState(UUID uuid, UUID worldId) {
            this.uuid = uuid;
            this.worldId = worldId;
        }
    }
}
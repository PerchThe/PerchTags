package ever.green.tags;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.event.EventSubscription;
import net.luckperms.api.event.node.NodeAddEvent;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.matcher.NodeMatcher;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class TagStatsManager {

    private final Main plugin;
    private final File earnedFile;
    private final Map<String, Integer> ownerCounts = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Long>> earnedTimes = new ConcurrentHashMap<>();
    private volatile boolean dirty = false;

    private BukkitTask refreshTask;
    private BukkitTask saveTask;
    private EventSubscription<NodeAddEvent> lpSubscription;

    public TagStatsManager(Main plugin) {
        this.plugin = plugin;
        this.earnedFile = new File(plugin.getDataFolder(), "earned_times.yml");
    }

    public void start() {
        loadEarnedTimes();
        hookLuckPerms();

        // Refresh tag owner counts 5s after startup, then every 15 minutes
        this.refreshTask = Bukkit.getScheduler().runTaskTimerAsynchronously(
                plugin,
                this::refreshOwnerCountsAsync,
                100L,
                15L * 60L * 20L
        );

        // Save earned_times.yml asynchronously every 2 minutes if dirty
        this.saveTask = Bukkit.getScheduler().runTaskTimerAsynchronously(
                plugin,
                this::saveIfDirty,
                2L * 60L * 20L,
                2L * 60L * 20L
        );
    }

    public void shutdown() {
        if (refreshTask != null) refreshTask.cancel();
        if (saveTask != null) saveTask.cancel();
        if (lpSubscription != null) {
            try {
                lpSubscription.close();
            } catch (Throwable ignored) {}
            lpSubscription = null;
        }
        saveIfDirty();
    }

    public int getOwnerCount(String basePerm) {
        if (basePerm == null) return -1;
        return ownerCounts.getOrDefault(basePerm.toLowerCase(), -1);
    }

    public long getEarnedTime(UUID uuid, String basePerm) {
        if (uuid == null || basePerm == null) return 0L;
        Map<String, Long> map = earnedTimes.get(uuid);
        if (map == null) return 0L;
        return map.getOrDefault(basePerm.toLowerCase(), 0L);
    }

    public void recordEarned(UUID uuid, String basePerm, long timestamp) {
        if (uuid == null || basePerm == null) return;
        String key = basePerm.toLowerCase();
        Map<String, Long> map = earnedTimes.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>());
        if (map.putIfAbsent(key, timestamp) == null) {
            dirty = true;
        }
    }

    private void hookLuckPerms() {
        if (Bukkit.getPluginManager().getPlugin("LuckPerms") == null) return;
        try {
            LuckPerms lp = LuckPermsProvider.get();
            this.lpSubscription = lp.getEventBus().subscribe(plugin, NodeAddEvent.class, event -> {
                if (!event.isUser()) return;
                if (!event.getNode().getValue()) return;
                String perm = event.getNode().getKey().toLowerCase();
                if (!plugin.getTagManager().isKnownBasePermission(perm)) return;

                User user = (User) event.getTarget();
                recordEarned(user.getUniqueId(), perm, System.currentTimeMillis());
                ownerCounts.computeIfPresent(perm, (k, v) -> v + 1);
            });
        } catch (Throwable t) {
            plugin.getLogger().warning("Could not hook LuckPerms events: " + t.getMessage());
        }
    }

    public void refreshOwnerCountsAsync() {
        if (Bukkit.getPluginManager().getPlugin("LuckPerms") == null) return;
        LuckPerms lp;
        try {
            lp = LuckPermsProvider.get();
        } catch (Throwable t) {
            return;
        }

        Set<String> perms = plugin.getTagManager().getAllUniqueBasePermissions();
        for (String perm : perms) {
            if (!plugin.isEnabled()) return;
            try {
                Map<UUID, java.util.Collection<net.luckperms.api.node.Node>> matches = lp.getUserManager()
                        .searchAll(NodeMatcher.key(perm))
                        .join();
                if (matches != null) {
                    int activeOwners = 0;
                    for (java.util.Collection<net.luckperms.api.node.Node> nodes : matches.values()) {
                        if (nodes != null && nodes.stream().anyMatch(net.luckperms.api.node.Node::getValue)) {
                            activeOwners++;
                        }
                    }
                    ownerCounts.put(perm.toLowerCase(), activeOwners);
                }
            } catch (Throwable ignored) {}
        }
    }

    private void loadEarnedTimes() {
        if (!earnedFile.exists()) return;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(earnedFile);
        for (String uuidStr : cfg.getKeys(false)) {
            UUID uuid;
            try {
                uuid = UUID.fromString(uuidStr);
            } catch (IllegalArgumentException e) {
                continue;
            }
            ConfigurationSection sec = cfg.getConfigurationSection(uuidStr);
            if (sec == null) continue;
            Map<String, Long> map = new ConcurrentHashMap<>();
            for (String encodedPerm : sec.getKeys(false)) {
                String perm = encodedPerm.replace("__DOT__", ".").toLowerCase();
                long ts = sec.getLong(encodedPerm, 0L);
                if (ts > 0L) map.put(perm, ts);
            }
            if (!map.isEmpty()) {
                earnedTimes.put(uuid, map);
            }
        }
    }

    private synchronized void saveIfDirty() {
        if (!dirty) return;
        dirty = false;
        YamlConfiguration cfg = new YamlConfiguration();
        for (Map.Entry<UUID, Map<String, Long>> entry : earnedTimes.entrySet()) {
            String uuidKey = entry.getKey().toString();
            for (Map.Entry<String, Long> tagEntry : entry.getValue().entrySet()) {
                String safePerm = tagEntry.getKey().replace(".", "__DOT__");
                cfg.set(uuidKey + "." + safePerm, tagEntry.getValue());
            }
        }
        try {
            cfg.save(earnedFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Failed to save earned_times.yml: " + e.getMessage());
        }
    }
}

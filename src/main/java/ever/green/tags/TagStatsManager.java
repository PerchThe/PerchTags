package ever.green.tags;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.event.EventSubscription;
import net.luckperms.api.event.node.NodeAddEvent;
import net.luckperms.api.event.node.NodeRemoveEvent;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.matcher.NodeMatcher;
import net.luckperms.api.query.QueryOptions;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public class TagStatsManager {

    private final Main plugin;
    private final File earnedFile;
    private final Map<String, Integer> ownerCounts = new ConcurrentHashMap<>();
    private final Map<String, Set<UUID>> ownerSets = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Long>> earnedTimes = new ConcurrentHashMap<>();
    private volatile boolean dirty = false;
    private final AtomicBoolean debouncedRefreshScheduled = new AtomicBoolean(false);

    private BukkitTask refreshTask;
    private BukkitTask saveTask;
    private EventSubscription<NodeAddEvent> lpAddSubscription;
    private EventSubscription<NodeRemoveEvent> lpRemoveSubscription;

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
        if (lpAddSubscription != null) {
            try { lpAddSubscription.close(); } catch (Throwable ignored) {}
            lpAddSubscription = null;
        }
        if (lpRemoveSubscription != null) {
            try { lpRemoveSubscription.close(); } catch (Throwable ignored) {}
            lpRemoveSubscription = null;
        }
        saveIfDirty();
    }

    public int getOwnerCount(String basePerm) {
        if (basePerm == null) return -1;
        return ownerCounts.getOrDefault(basePerm.toLowerCase(Locale.ROOT), -1);
    }

    public long getEarnedTime(UUID uuid, String basePerm) {
        if (uuid == null || basePerm == null) return 0L;
        Map<String, Long> map = earnedTimes.get(uuid);
        if (map == null) return 0L;
        return map.getOrDefault(basePerm.toLowerCase(Locale.ROOT), 0L);
    }

    public void recordEarned(UUID uuid, String basePerm, long timestamp) {
        if (uuid == null || basePerm == null) return;
        String key = basePerm.toLowerCase(Locale.ROOT);
        Map<String, Long> map = earnedTimes.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>());
        if (map.putIfAbsent(key, timestamp) == null) {
            dirty = true;
        }
    }

    private boolean isActiveGlobalNode(Node node) {
        return node != null && !node.hasExpired() && node.getContexts().isEmpty();
    }

    private void scheduleDebouncedRefresh() {
        if (!plugin.isEnabled()) return;
        if (debouncedRefreshScheduled.compareAndSet(false, true)) {
            Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
                debouncedRefreshScheduled.set(false);
                if (plugin.isEnabled()) refreshOwnerCountsAsync();
            }, 60L);
        }
    }

    private void revalidateOnlinePlayerEquippedTag(UUID uuid) {
        if (!plugin.isEnabled() || uuid == null) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline() && plugin.getGUIManager() != null) {
                plugin.getGUIManager().revalidateEquippedTag(player);
            }
        });
    }

    private void hookLuckPerms() {
        if (Bukkit.getPluginManager().getPlugin("LuckPerms") == null) return;
        try {
            LuckPerms lp = LuckPermsProvider.get();
            this.lpAddSubscription = lp.getEventBus().subscribe(plugin, NodeAddEvent.class, event -> {
                if (!isActiveGlobalNode(event.getNode())) return;
                String perm = event.getNode().getKey().toLowerCase(Locale.ROOT);

                if (event.isGroup()) {
                    if (plugin.getTagManager().isKnownBasePermission(perm) || perm.startsWith("group.")) {
                        scheduleDebouncedRefresh();
                    }
                    return;
                }
                if (!event.isUser()) return;
                User user = (User) event.getTarget();
                UUID uuid = user.getUniqueId();

                if (perm.startsWith("group.")) {
                    scheduleDebouncedRefresh();
                    return;
                }

                if (!plugin.getTagManager().isKnownBasePermission(perm)) return;

                if (event.getNode().getValue()) {
                    recordEarned(uuid, perm, System.currentTimeMillis());
                    Set<UUID> set = ownerSets.get(perm);
                    if (set != null && set.add(uuid)) {
                        ownerCounts.put(perm, set.size());
                    }
                } else {
                    // Explicit negation added -> remove from owners & unequip if equipped
                    Set<UUID> set = ownerSets.get(perm);
                    if (set != null && set.remove(uuid)) {
                        ownerCounts.put(perm, set.size());
                    }
                    revalidateOnlinePlayerEquippedTag(uuid);
                }
            });

            this.lpRemoveSubscription = lp.getEventBus().subscribe(plugin, NodeRemoveEvent.class, event -> {
                String perm = event.getNode().getKey().toLowerCase(Locale.ROOT);

                if (event.isGroup()) {
                    if (plugin.getTagManager().isKnownBasePermission(perm) || perm.startsWith("group.")) {
                        scheduleDebouncedRefresh();
                    }
                    return;
                }
                if (!event.isUser()) return;
                User user = (User) event.getTarget();
                UUID uuid = user.getUniqueId();

                if (perm.startsWith("group.")) {
                    scheduleDebouncedRefresh();
                    revalidateOnlinePlayerEquippedTag(uuid);
                    return;
                }

                if (!plugin.getTagManager().isKnownBasePermission(perm)) return;

                // Only decrement if the user no longer possesses the tag (e.g. not still granted via a group)
                boolean stillHas = false;
                try {
                    Collection<Node> resolved = user.resolveInheritedNodes(QueryOptions.nonContextual());
                    for (Node n : resolved) {
                        if (isActiveGlobalNode(n) && n.getKey().equalsIgnoreCase(perm)) {
                            if (!n.getValue()) {
                                stillHas = false;
                                break;
                            }
                            stillHas = true;
                        }
                    }
                } catch (Throwable ignored) {}

                Set<UUID> set = ownerSets.get(perm);
                if (set != null) {
                    if (stillHas) {
                        set.add(uuid);
                    } else {
                        set.remove(uuid);
                    }
                    ownerCounts.put(perm, set.size());
                }

                if (!stillHas) {
                    revalidateOnlinePlayerEquippedTag(uuid);
                }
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
        if (perms.isEmpty()) return;

        // 1. Precompute which groups grant each known tag permission (via inherited group nodes)
        Map<String, List<String>> permToGrantingGroups = new HashMap<>();
        try {
            lp.getGroupManager().loadAllGroups().join();
            for (Group group : lp.getGroupManager().getLoadedGroups()) {
                if ("default".equalsIgnoreCase(group.getName())) continue;
                Collection<Node> resolved = group.resolveInheritedNodes(QueryOptions.nonContextual());
                Map<String, Boolean> effectivePerms = new HashMap<>();
                for (Node n : resolved) {
                    if (!isActiveGlobalNode(n)) continue;
                    String key = n.getKey().toLowerCase(Locale.ROOT);
                    if (!perms.contains(key)) continue;
                    // Explicit false overrides true; otherwise keep first/true
                    if (!n.getValue()) {
                        effectivePerms.put(key, false);
                    } else {
                        effectivePerms.putIfAbsent(key, true);
                    }
                }
                for (Map.Entry<String, Boolean> e : effectivePerms.entrySet()) {
                    if (Boolean.TRUE.equals(e.getValue())) {
                        permToGrantingGroups.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(group.getName());
                    }
                }
            }
        } catch (Throwable ignored) {}

        // 2. Cache membership UUIDs for each granting group once per refresh
        Map<String, Set<UUID>> groupMembersCache = new HashMap<>();
        for (List<String> groups : permToGrantingGroups.values()) {
            for (String groupName : groups) {
                if (groupMembersCache.containsKey(groupName)) continue;
                if (!plugin.isEnabled()) return;
                Set<UUID> members = new HashSet<>();
                try {
                    Map<UUID, Collection<Node>> matches = lp.getUserManager()
                            .searchAll(NodeMatcher.key("group." + groupName))
                            .join();
                    if (matches != null) {
                        for (Map.Entry<UUID, Collection<Node>> entry : matches.entrySet()) {
                            Collection<Node> nodes = entry.getValue();
                            if (nodes != null && nodes.stream().anyMatch(n -> isActiveGlobalNode(n) && n.getValue())) {
                                members.add(entry.getKey());
                            }
                        }
                    }
                } catch (Throwable ignored) {}
                groupMembersCache.put(groupName, members);
            }
        }

        // 3. Compute exact unique active owners per tag (direct user nodes + group-inherited, minus negated/expired)
        for (String perm : perms) {
            if (!plugin.isEnabled()) return;
            String permKey = perm.toLowerCase(Locale.ROOT);
            Set<UUID> owners = ConcurrentHashMap.newKeySet();
            Set<UUID> negated = new HashSet<>();

            try {
                Map<UUID, Collection<Node>> matches = lp.getUserManager()
                        .searchAll(NodeMatcher.key(permKey))
                        .join();
                if (matches != null) {
                    for (Map.Entry<UUID, Collection<Node>> entry : matches.entrySet()) {
                        Collection<Node> nodes = entry.getValue();
                        if (nodes == null) continue;
                        boolean hasTrue = false;
                        boolean hasFalse = false;
                        for (Node n : nodes) {
                            if (!isActiveGlobalNode(n)) continue;
                            if (n.getValue()) hasTrue = true;
                            else hasFalse = true;
                        }
                        if (hasFalse && !hasTrue) {
                            negated.add(entry.getKey());
                        } else if (hasTrue) {
                            owners.add(entry.getKey());
                        }
                    }
                }
            } catch (Throwable ignored) {}

            List<String> grantingGroups = permToGrantingGroups.get(permKey);
            if (grantingGroups != null) {
                for (String groupName : grantingGroups) {
                    Set<UUID> members = groupMembersCache.get(groupName);
                    if (members != null) {
                        for (UUID member : members) {
                            if (!negated.contains(member)) {
                                owners.add(member);
                            }
                        }
                    }
                }
            }

            ownerSets.put(permKey, owners);
            ownerCounts.put(permKey, owners.size());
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
                String perm = encodedPerm.replace("__DOT__", ".").toLowerCase(Locale.ROOT);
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

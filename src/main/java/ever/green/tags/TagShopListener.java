package ever.green.tags;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TagShopListener implements Listener {

    private static final long CONFIRM_WINDOW_MS = 60_000L;
    private static final Pattern LP_PERM_PATTERN = Pattern.compile("(?i)permission\\s+set\\s+([A-Za-z0-9_.-]+)");

    private final Main plugin;
    private final Map<String, Long> recentWarnings = new ConcurrentHashMap<>();
    private final Map<String, String> voucherPermCache = new ConcurrentHashMap<>();
    private Class<? extends Event> targetEventClass;

    public TagShopListener(Main plugin) {
        this.plugin = plugin;
    }

    @SuppressWarnings("unchecked")
    public void register() {
        String[] candidates = {
                "com.ghostchu.quickshop.api.event.economy.ShopPurchaseEvent",
                "com.ghostchu.quickshop.api.event.ShopPurchaseEvent"
        };
        Class<? extends Event> eventClass = null;
        for (String name : candidates) {
            try {
                Class<?> c = Class.forName(name);
                if (Event.class.isAssignableFrom(c)) {
                    eventClass = (Class<? extends Event>) c;
                    break;
                }
            } catch (ClassNotFoundException ignored) {}
        }
        if (eventClass == null) {
            plugin.getLogger().warning("QuickShop ShopPurchaseEvent class not found; duplicate tag purchase warning disabled.");
            return;
        }
        this.targetEventClass = eventClass;
        Bukkit.getPluginManager().registerEvent(
                eventClass,
                this,
                EventPriority.HIGH,
                (listener, event) -> {
                    if (targetEventClass.isInstance(event)) {
                        handlePurchaseEvent(event);
                    }
                },
                plugin,
                true
        );
        plugin.getLogger().info("Hooked QuickShop (" + eventClass.getName() + ") for duplicate tag warnings.");
    }

    private void handlePurchaseEvent(Event event) {
        try {
            Object shop = event.getClass().getMethod("getShop").invoke(event);
            if (shop == null) return;
            Boolean isSelling = (Boolean) shop.getClass().getMethod("isSelling").invoke(shop);
            if (!Boolean.TRUE.equals(isSelling)) return;

            Player player = resolvePlayer(event);
            if (player == null) return;

            Object itemObj = shop.getClass().getMethod("getItem").invoke(shop);
            if (!(itemObj instanceof ItemStack item) || !item.hasItemMeta()) return;

            String tagPerm = resolveTagPermissionFromItem(item);
            if (tagPerm == null || tagPerm.isEmpty()) return;

            if (!playerOwnsTag(player, tagPerm)) return;

            Object shopId = shop.getClass().getMethod("getShopId").invoke(shop);
            String warnKey = player.getUniqueId() + ":" + shopId;
            long now = System.currentTimeMillis();
            Long lastWarn = recentWarnings.get(warnKey);
            if (lastWarn != null && (now - lastWarn) <= CONFIRM_WINDOW_MS) {
                recentWarnings.remove(warnKey);
                return;
            }

            recentWarnings.put(warnKey, now);
            Component warnMsg = MiniMessage.miniMessage().deserialize(
                    "<#7db597>You already own this tag! <white>Buy again within <#48ab76>1 minute <white>to confirm."
            );
            cancelEvent(event, warnMsg);
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.8f);
        } catch (Throwable t) {
            plugin.getLogger().warning("TagShopListener error: " + t.getMessage());
        }
    }

    private Player resolvePlayer(Event event) {
        try {
            Method m = event.getClass().getMethod("getPurchaser");
            Object val = m.invoke(event);
            if (val instanceof UUID uuid) {
                return Bukkit.getPlayer(uuid);
            }
            if (val != null) {
                // QuickShop 6.x QUser -> getBukkitPlayer() returns Optional<Player>
                try {
                    Object opt = val.getClass().getMethod("getBukkitPlayer").invoke(val);
                    if (opt instanceof Optional<?> o && o.isPresent() && o.get() instanceof Player p) {
                        return p;
                    }
                } catch (NoSuchMethodException ignored) {}
                try {
                    Object uuid = val.getClass().getMethod("getUniqueId").invoke(val);
                    if (uuid instanceof UUID u) return Bukkit.getPlayer(u);
                } catch (NoSuchMethodException ignored) {}
            }
        } catch (Throwable ignored) {}
        try {
            Object p = event.getClass().getMethod("getPlayer").invoke(event);
            if (p instanceof Player pl) return pl;
        } catch (Throwable ignored) {}
        return null;
    }

    private void cancelEvent(Event event, Component reason) {
        for (Method m : event.getClass().getMethods()) {
            if (m.getName().equals("setCancelled") && m.getParameterCount() == 2) {
                Class<?> p1 = m.getParameterTypes()[1];
                try {
                    if (p1.isInstance(reason)) {
                        m.invoke(event, true, reason);
                        return;
                    }
                    if (p1 == String.class) {
                        m.invoke(event, true, PlainTextComponentSerializer.plainText().serialize(reason));
                        return;
                    }
                } catch (Throwable ignored) {}
            }
        }
        try {
            event.getClass().getMethod("setCancelled", boolean.class).invoke(event, true);
        } catch (Throwable ignored) {}
    }

    private boolean playerOwnsTag(Player player, String basePerm) {
        if (!player.isOp()) {
            return player.hasPermission(basePerm);
        }
        if (Bukkit.getPluginManager().getPlugin("LuckPerms") != null) {
            try {
                LuckPerms lp = LuckPermsProvider.get();
                User user = lp.getUserManager().getUser(player.getUniqueId());
                if (user != null) {
                    return user.getNodes().stream()
                            .anyMatch(n -> n.getValue() && n.getKey().equalsIgnoreCase(basePerm));
                }
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private String resolveTagPermissionFromItem(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        for (NamespacedKey key : pdc.getKeys()) {
            String ns = key.getNamespace().toLowerCase(Locale.ENGLISH);
            String k = key.getKey().toLowerCase(Locale.ENGLISH);
            if (ns.contains("voucher") || k.contains("voucher")) {
                if (pdc.has(key, PersistentDataType.STRING)) {
                    String voucherId = pdc.get(key, PersistentDataType.STRING);
                    String perm = lookupVoucherPermission(voucherId);
                    if (perm != null && plugin.getTagManager().isKnownBasePermission(perm)) {
                        return perm;
                    }
                }
            }
        }

        String plainName = meta.hasDisplayName() && meta.displayName() != null
                ? PlainTextComponentSerializer.plainText().serialize(meta.displayName())
                : "";
        String lowerName = plainName.toLowerCase(Locale.ENGLISH);
        boolean looksLikeTagItem = lowerName.contains("tag") || lowerName.contains("voucher")
                || item.getType().name().equals("NAME_TAG");
        if (!looksLikeTagItem) return null;

        StringBuilder haystack = new StringBuilder(plainName);
        if (meta.hasLore() && meta.lore() != null) {
            for (Component line : meta.lore()) {
                haystack.append('\n').append(PlainTextComponentSerializer.plainText().serialize(line));
            }
        }
        String text = haystack.toString();

        for (List<Tag> catTags : plugin.getTagManager().getCategories().values()) {
            if (catTags == null) continue;
            for (Tag tag : catTags) {
                String rawDisplay = tag.getDisplay();
                if (rawDisplay == null || rawDisplay.isEmpty()) continue;
                String cleaned = rawDisplay.startsWith("-") ? rawDisplay.substring(1) : rawDisplay;
                String plainTag = org.bukkit.ChatColor.stripColor(ColorUtils.translate(cleaned));
                if (plainTag == null || plainTag.trim().length() < 3) continue;
                if (text.contains(plainTag.trim())) {
                    return tag.getPermission().split(":")[0];
                }
            }
        }

        return null;
    }

    private String lookupVoucherPermission(String voucherId) {
        if (voucherId == null || voucherId.isEmpty()) return null;
        String cacheKey = voucherId.toLowerCase(Locale.ENGLISH);
        if (voucherPermCache.containsKey(cacheKey)) {
            String cached = voucherPermCache.get(cacheKey);
            return cached.isEmpty() ? null : cached;
        }

        File pluginsDir = plugin.getDataFolder().getParentFile();
        if (pluginsDir == null) return null;

        String[] dirs = {"PerchVouchers/vouchers", "CrazyVouchers/vouchers"};
        for (String rel : dirs) {
            File dir = new File(pluginsDir, rel);
            if (!dir.isDirectory()) continue;
            File exact = new File(dir, voucherId + ".yml");
            File target = exact.exists() ? exact : null;
            if (target == null) {
                File[] files = dir.listFiles((d, n) -> n.equalsIgnoreCase(voucherId + ".yml"));
                if (files != null && files.length > 0) target = files[0];
            }
            if (target == null) continue;

            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(target);
            List<String> cmds = cfg.getStringList("commands");
            if (cmds.isEmpty()) cmds = cfg.getStringList("voucher.commands");
            String firstMatch = null;
            for (String line : cmds) {
                Matcher m = LP_PERM_PATTERN.matcher(line);
                if (m.find()) {
                    String perm = m.group(1);
                    if (firstMatch == null) firstMatch = perm;
                    if (plugin.getTagManager().isKnownBasePermission(perm)) {
                        voucherPermCache.put(cacheKey, perm);
                        return perm;
                    }
                }
            }
            if (firstMatch != null) {
                voucherPermCache.put(cacheKey, firstMatch);
                return firstMatch;
            }
        }

        voucherPermCache.put(cacheKey, "");
        return null;
    }
}

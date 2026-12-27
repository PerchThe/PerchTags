package ever.green.tags;

import com.ghostchu.quickshop.api.event.ShopPurchaseEvent;
import com.ghostchu.quickshop.api.shop.Shop;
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
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TagShopListener implements Listener {

    private static final long CONFIRM_WINDOW_MS = 60_000L;
    private static final Pattern LP_PERM_PATTERN = Pattern.compile("(?i)permission\\s+set\\s+([A-Za-z0-9_.-]+)");

    private final Main plugin;
    private final Map<String, Long> recentWarnings = new ConcurrentHashMap<>();
    private final Map<String, String> voucherPermCache = new ConcurrentHashMap<>();

    public TagShopListener(Main plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onShopPurchase(ShopPurchaseEvent event) {
        Shop shop = event.getShop();
        if (shop == null || !shop.isSelling()) return;

        Player player = event.getPlayer();
        if (player == null) player = Bukkit.getPlayer(event.getPurchaser());
        if (player == null) return;

        ItemStack item = shop.getItem();
        if (item == null || !item.hasItemMeta()) return;

        String tagPerm = resolveTagPermissionFromItem(item);
        if (tagPerm == null || tagPerm.isEmpty()) return;

        if (!playerOwnsTag(player, tagPerm)) return;

        String warnKey = player.getUniqueId() + ":" + shop.getShopId();
        long now = System.currentTimeMillis();
        Long lastWarn = recentWarnings.get(warnKey);
        if (lastWarn != null && (now - lastWarn) <= CONFIRM_WINDOW_MS) {
            recentWarnings.remove(warnKey);
            return;
        }

        recentWarnings.put(warnKey, now);
        Component warnMsg = MiniMessage.miniMessage().deserialize(
                "<#ffaa00>⚠ <white>You already own this tag! <gray>Try buying again within 1 minute if you still want to purchase it."
        );
        event.setCancelled(true, warnMsg);
        player.sendMessage(warnMsg);
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.8f);
    }

    private boolean playerOwnsTag(Player player, String basePerm) {
        if (!player.isOp()) {
            return player.hasPermission(basePerm);
        }
        // For OPs (who inherit *), check explicit LuckPerms node so admins aren't falsely blocked on every tag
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

        // 1. Check PDC voucher identifiers (PerchVouchers / CrazyVouchers / etc.)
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

        // 2. Fallback: match item display name / lore against loaded Tag display names (for tag vouchers/name tags)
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
            for (String line : cmds) {
                Matcher m = LP_PERM_PATTERN.matcher(line);
                if (m.find()) {
                    String perm = m.group(1);
                    voucherPermCache.put(cacheKey, perm);
                    return perm;
                }
            }
        }

        voucherPermCache.put(cacheKey, "");
        return null;
    }
}

package ever.green.tags;

import me.clip.placeholderapi.PlaceholderAPI;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class GUIManager implements Listener {
    public record ReturnTarget(String label, String command, boolean console) {}

    public static ReturnTarget resolveReturnTarget(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "preferences", "toggle", "toggles" -> new ReturnTarget("Preferences", "preferences", false);
            case "guide" -> new ReturnTarget("Guide", "guide", false);
            case "features" -> new ReturnTarget("Guide", "dm open features %player%", true);
            default -> null;
        };
    }

    private final Main plugin;
    private final NamespacedKey categoryKey, activeTagKey, favoriteKey, pageKey, tagIdKey, navActionKey, viewAllKey, sortRecentKey, unlockTimesKey;
    private final Map<UUID, ReturnTarget> returnTargets = new ConcurrentHashMap<>();

    public GUIManager(Main plugin) {
        this.plugin = plugin;
        // Keep exact legacy namespace ("perchtags") so all player equipped tags, favorites, and unlock times stay 100% intact
        this.categoryKey = new NamespacedKey("perchtags", "category_id");
        this.activeTagKey = new NamespacedKey("perchtags", "active_tag");
        this.favoriteKey = new NamespacedKey("perchtags", "favorite_tags");
        this.pageKey = new NamespacedKey("perchtags", "current_page");
        this.tagIdKey = new NamespacedKey("perchtags", "tag_unique_id");
        this.navActionKey = new NamespacedKey("perchtags", "nav_action");
        this.viewAllKey = new NamespacedKey("perchtags", "view_all_mode");
        this.sortRecentKey = new NamespacedKey("perchtags", "sort_recent_mode");
        this.unlockTimesKey = new NamespacedKey("perchtags", "tag_unlock_times");
    }

    public static class EvergreenMenuHolder implements InventoryHolder {
        @Override public @NotNull Inventory getInventory() { return null; }
    }

    public void closeAllMenus() {
        returnTargets.clear();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Inventory top = p.getOpenInventory().getTopInventory();
            if (top != null && top.getHolder() instanceof EvergreenMenuHolder) p.closeInventory();
        }
    }

    private boolean hasPapi() {
        return Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI");
    }

    private String format(Player player, String raw) {
        if (raw == null) return null;
        String s = raw;
        if (hasPapi()) s = PlaceholderAPI.setPlaceholders(player, s);
        return ColorUtils.translate(s);
    }

    private List<String> format(Player player, List<String> raw) {
        List<String> out = new ArrayList<>();
        for (String line : raw) {
            String f = format(player, line);
            if (f != null) out.add(f);
        }
        return out;
    }

    private String stripNoSpacePrefix(String raw) {
        if (raw == null) return null;
        return raw.startsWith("-") ? raw.substring(1) : raw;
    }

    private String cfgString(String path, String fallback) {
        String v = plugin.getConfig().getString(path);
        return v == null ? fallback : v;
    }

    private static final int CHEST_TITLE_PIXEL_WIDTH = 170;

    private Component toNonItalicComponent(Player player, String raw) {
        if (raw == null || raw.isEmpty()) return Component.empty();
        String legacy = format(player, raw);
        Component comp = LegacyComponentSerializer.legacySection()
                .deserialize(legacy)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
        return Main.applyEvergreenSprites(comp, 6);
    }

    private Component centerGuiTitle(Player player, String rawTitle) {
        if (rawTitle == null || rawTitle.isEmpty()) return Component.empty();
        String trimmed = rawTitle.trim();
        String formatted = format(player, trimmed);
        Component comp = LegacyComponentSerializer.legacySection().deserialize(formatted);
        String plain = PlainTextComponentSerializer.plainText().serialize(comp);
        int px = estimatePixelWidth(plain);
        int spaces = Math.max(0, (CHEST_TITLE_PIXEL_WIDTH - px) / 8);
        if (spaces <= 0) return comp;
        return Component.text(" ".repeat(spaces)).append(comp);
    }

    private static int estimatePixelWidth(String plain) {
        if (plain == null || plain.isEmpty()) return 0;
        int w = 0;
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            w += switch (c) {
                case 'i', '!', '.', ',', ':', ';', '|' -> 2;
                case '\'', 'l', '`' -> 3;
                case 'I', 't', ' ', '[', ']', '•' -> 4;
                case '"', '*', '(', ')', '{', '}', '<', '>', 'f', 'k' -> 5;
                default -> 6;
            };
        }
        return w;
    }

    private Component buildChatPreviewPrefix(Player player) {
        Component prefix = Component.empty();
        if (hasPapi()) {
            try {
                String rawPrefix = PlaceholderAPI.setPlaceholders(player, "%luckperms_prefix%");
                if (rawPrefix != null && !rawPrefix.isBlank() && !rawPrefix.contains("%")) {
                    prefix = toNonItalicComponent(player, rawPrefix.trim()).append(Component.text(" ").decoration(TextDecoration.ITALIC, false));
                }
            } catch (Throwable ignored) {}
        }
        Component nameComp = toNonItalicComponent(player, "&f" + player.getName());
        return prefix.append(nameComp);
    }

    private List<String> getGuiExtraDescription() {
        List<String> extra = plugin.getConfig().getStringList("gui-tag-description-extra");
        if (extra != null && !extra.isEmpty()) return extra;
        List<String> fallback = new ArrayList<>();
        fallback.add("");
        fallback.add("&#7db597Left Click &fto equip");
        fallback.add("&#7db597Shift Click &fto favourite");
        return fallback;
    }

    public void openMainMenu(Player player) {
        openMainMenu(player, null);
    }

    public void openMainMenu(Player player, ReturnTarget returnTarget) {
        if (returnTarget != null) {
            returnTargets.put(player.getUniqueId(), returnTarget);
        } else {
            returnTargets.remove(player.getUniqueId());
        }
        openMainMenuInternal(player);
    }

    private void openMainMenuInternal(Player player) {
        player.getPersistentDataContainer().remove(viewAllKey);

        int size = plugin.getConfig().getInt("main-menu.size", 27);
        Inventory gui = Bukkit.createInventory(new EvergreenMenuHolder(), size, centerGuiTitle(player, plugin.getConfig().getString("main-menu.title")));

        applyDecorations(player, gui, plugin.getConfig().getConfigurationSection("main-menu.decorations"), size);
        renderClearButton(player, gui, size);
        renderExternalBackButton(player, gui, size);

        plugin.getTagManager().getCategories().forEach((name, tags) -> {
            ItemStack item = new ItemStack(plugin.getTagManager().getIcon(name));
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(format(player, name));

                List<String> catDesc = plugin.getTagManager().getCategoryDescription(name);
                if (!catDesc.isEmpty()) {
                    int unlocked = plugin.getTagManager().countUnlockedTags(player, name);
                    int total = plugin.getTagManager().countTotalTags(name);

                    List<String> loreRaw = new ArrayList<>();
                    for (String line : catDesc) loreRaw.add(line.replace("{unlocked}", String.valueOf(unlocked)).replace("{total}", String.valueOf(total)));

                    meta.setLore(format(player, loreRaw));
                }

                meta.getPersistentDataContainer().set(categoryKey, PersistentDataType.STRING, name);
                item.setItemMeta(meta);
                int slot = plugin.getTagManager().getSlot(name);
                if (slot >= 0 && slot < size) gui.setItem(slot, item);
            }
        });

        player.openInventory(gui);
    }

    public void openTagMenu(Player player, String categoryName, int page) {
        int size = plugin.getTagManager().getMenuSize(categoryName);
        String title = plugin.getTagManager().getMenuTitle(categoryName);
        Inventory gui = Bukkit.createInventory(new EvergreenMenuHolder(), size, centerGuiTitle(player, title));

        applyDecorations(player, gui, plugin.getTagManager().getDecos(categoryName), size);
        renderClearButton(player, gui, size);

        player.getPersistentDataContainer().set(pageKey, PersistentDataType.INTEGER, page);
        player.getPersistentDataContainer().set(categoryKey, PersistentDataType.STRING, categoryName);

        boolean viewAll = player.getPersistentDataContainer().has(viewAllKey, PersistentDataType.BYTE);
        boolean sortRecent = player.getPersistentDataContainer().has(sortRecentKey, PersistentDataType.BYTE);
        java.util.Map<String, Long> unlockTimes = syncAndGetUnlockTimes(player);

        List<String> playerFavorites = getFavorites(player);
        List<Tag> tagsToDisplay = new ArrayList<>();

        if (plugin.getTagManager().getCategoryType(categoryName).equals("FAVORITES")) {
            for (String id : playerFavorites) {
                Tag t = plugin.getTagManager().getTagById(id);
                if (t != null) tagsToDisplay.add(t);
            }
        } else {
            List<Tag> tags = plugin.getTagManager().getTags(categoryName);
            if (tags != null) {
                for (Tag t : tags) {
                    boolean hasPerm = plugin.getTagManager().hasTagPermission(player, t);
                    if (hasPerm || viewAll) tagsToDisplay.add(t);
                }
            }
        }

        if (sortRecent && !tagsToDisplay.isEmpty()) {
            java.util.Map<String, Integer> originalOrder = new java.util.HashMap<>();
            for (int idx = 0; idx < tagsToDisplay.size(); idx++) {
                originalOrder.put(tagsToDisplay.get(idx).getPermission(), idx);
            }
            tagsToDisplay.sort((a, b) -> {
                long ta = unlockTimes.getOrDefault(a.getPermission(), 0L);
                long tb = unlockTimes.getOrDefault(b.getPermission(), 0L);
                int cmp = Long.compare(tb, ta);
                if (cmp != 0) return cmp;
                return Integer.compare(
                        originalOrder.getOrDefault(b.getPermission(), 0),
                        originalOrder.getOrDefault(a.getPermission(), 0)
                );
            });
        }

        String activeId = getActiveTagId(player);

        String spacerLine = cfgString("gui-tag-status.spacer", "");
        String favLine = cfgString("gui-tag-status.favourited", "&8⭐ &fFavourited");
        String eqLine = cfgString("gui-tag-status.equipped", "&8» &fEquipped");

        int start = plugin.getTagManager().getStartSlot(categoryName);
        int end = plugin.getTagManager().getEndSlot(categoryName);
        int per = plugin.getTagManager().getItemsPerPage(categoryName);
        int startIdx = page * per;
        int endIdx = Math.min(startIdx + per, tagsToDisplay.size());
        int slot = start;

        List<String> guiExtra = getGuiExtraDescription();
        Component chatPrefix = buildChatPreviewPrefix(player);
        Component previewHeader = toNonItalicComponent(player, "&7Chat Preview:");
        Component previewSuffix = toNonItalicComponent(player, "&7: &fHello!");
        Component spaceComp = Component.text(" ").decoration(TextDecoration.ITALIC, false);

        for (int i = startIdx; i < endIdx; i++) {
            Tag tag = tagsToDisplay.get(i);
            boolean hasPerm = plugin.getTagManager().hasTagPermission(player, tag);

            boolean isEquipped = tag.getPermission().equals(activeId);
            boolean isFav = playerFavorites.contains(tag.getPermission());

            ItemStack item;
            if (!hasPerm) {
                item = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
            } else {
                item = new ItemStack(isEquipped ? Material.NETHER_STAR : tag.getIcon());
            }

            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                String rawDisplay = tag.getDisplay();
                boolean noSpace = rawDisplay != null && rawDisplay.startsWith("-");
                String cleanName = stripNoSpacePrefix(rawDisplay);
                Component displayComp = toNonItalicComponent(player, cleanName);
                meta.displayName(displayComp);

                List<Component> loreComponents = new ArrayList<>();

                String desc = tag.getDescription();
                if (desc != null && !desc.isEmpty()) {
                    for (String line : desc.split("\n")) {
                        loreComponents.add(toNonItalicComponent(player, "&#AAAAAA" + line));
                    }
                }

                // Live chat preview directly inside the tag item's lore
                loreComponents.add(Component.empty());
                loreComponents.add(previewHeader);
                Component previewLine = noSpace
                        ? chatPrefix.append(displayComp).append(previewSuffix)
                        : chatPrefix.append(spaceComp).append(displayComp).append(previewSuffix);
                loreComponents.add(previewLine);

                for (String line : guiExtra) {
                    loreComponents.add(toNonItalicComponent(player, line));
                }

                if (plugin.getTagStatsManager() != null) {
                    String basePerm = tag.getPermission().split(":")[0];
                    int ownerCount = plugin.getTagStatsManager().getOwnerCount(basePerm);
                    if (ownerCount >= 0) {
                        loreComponents.add(toNonItalicComponent(player, "&7Owned by: &#7db597" + ownerCount + (ownerCount == 1 ? " player" : " players")));
                    }
                }

                if (!hasPerm) {
                    loreComponents.add(Component.empty());
                    loreComponents.add(toNonItalicComponent(player, "&8» &7Not Owned"));
                } else {
                    if (isFav) {
                        meta.addEnchant(Enchantment.UNBREAKING, 1, true);
                        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
                    }

                    if (isFav || isEquipped) {
                        loreComponents.add(toNonItalicComponent(player, spacerLine));
                        if (isFav) loreComponents.add(toNonItalicComponent(player, favLine));
                        if (isEquipped) loreComponents.add(toNonItalicComponent(player, eqLine));
                    }

                    meta.getPersistentDataContainer().set(tagIdKey, PersistentDataType.STRING, tag.getPermission());
                }

                meta.lore(loreComponents);
                item.setItemMeta(meta);

                if (slot <= end) gui.setItem(slot++, item);
            }
        }

        handleNavigation(player, gui, categoryName, page, endIdx, tagsToDisplay.size());
        renderViewAllButton(player, gui, categoryName, viewAll, size);
        player.openInventory(gui);
    }

    private void renderViewAllButton(Player player, Inventory gui, String categoryName, boolean isActive, int menuSize) {
        ConfigurationSection global = plugin.getConfig().getConfigurationSection("view-all-button");
        ConfigurationSection local = plugin.getTagManager().getViewAllSettings(categoryName);
        int slot = (local != null && local.contains("slot")) ? local.getInt("slot")
                : (global != null ? global.getInt("slot", menuSize - 1) : menuSize - 1);

        if (slot < 0 || slot >= menuSize) return;

        String matOnName = (local != null && local.contains("material-on")) ? local.getString("material-on")
                : (global != null ? global.getString("material-on", "LIME_STAINED_GLASS_PANE") : "LIME_STAINED_GLASS_PANE");

        String matOffName = (local != null && local.contains("material-off")) ? local.getString("material-off")
                : (global != null ? global.getString("material-off", "RED_STAINED_GLASS_PANE") : "RED_STAINED_GLASS_PANE");

        Material mat = getSafeMaterial(isActive ? matOnName : matOffName, Material.RED_STAINED_GLASS_PANE);
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();

        if (meta != null) {
            String displayName = (local != null && local.contains("display-name")) ? local.getString("display-name")
                    : (global != null ? global.getString("display-name", "&#48ab76View All Tags") : "&#48ab76View All Tags");

            meta.setDisplayName(format(player, displayName));

            List<String> loreRaw = (local != null && local.contains("lore")) ? local.getStringList("lore")
                    : (global != null ? global.getStringList("lore") : new ArrayList<>());

            if (loreRaw.isEmpty()) {
                loreRaw.add("&7Toggle to see all tags,");
                loreRaw.add("&7even ones you don't own.");
                loreRaw.add(" ");
                loreRaw.add("{status}");
            }

            String statusText = isActive ? "&#48ab76✔ SHOWING ALL" : "&c✖ SHOWING OWNED";
            boolean sortRecent = player.getPersistentDataContainer().has(sortRecentKey, PersistentDataType.BYTE);
            List<String> finalLore = new ArrayList<>();
            for (String line : loreRaw) finalLore.add(line.replace("{status}", statusText));
            finalLore.add("");
            finalLore.add("&#7db597Left Click &fto toggle all/owned");
            finalLore.add("&#7db597Right Click &fto sort: " + (sortRecent ? "&#48ab76Most Recent" : "&fDefault"));

            meta.setLore(format(player, finalLore));
            meta.getPersistentDataContainer().set(navActionKey, PersistentDataType.STRING, "toggle_view");
            item.setItemMeta(meta);
        }

        gui.setItem(slot, item);
    }

    private void handleNavigation(Player player, Inventory gui, String cat, int page, int endIdx, int total) {
        Material backMat = getSafeMaterial(plugin.getConfig().getString("items.back-button"), Material.ARROW);
        gui.setItem(plugin.getTagManager().getBackSlot(cat),
                createNavItem(player, backMat, plugin.getConfig().getString("gui-text.back-button", "&#FFBB00&lBack"), "back"));

        Material prevMat = getSafeMaterial(plugin.getConfig().getString("items.prev-page-item"), Material.PAPER);
        Material nextMat = getSafeMaterial(plugin.getConfig().getString("items.next-page-item"), Material.PAPER);

        if (page > 0) {
            gui.setItem(plugin.getTagManager().getPrevSlot(cat),
                    createNavItem(player, prevMat, plugin.getConfig().getString("gui-text.prev-page", "&#FFBB00Previous Page"), "prev"));
        }
        if (endIdx < total) {
            gui.setItem(plugin.getTagManager().getNextSlot(cat),
                    createNavItem(player, nextMat, plugin.getConfig().getString("gui-text.next-page", "&#FFBB00Next Page"), "next"));
        }
    }

    private ItemStack createNavItem(Player player, Material m, String n, String action) {
        ItemStack i = new ItemStack(m);
        ItemMeta mt = i.getItemMeta();
        if (mt != null) {
            mt.setDisplayName(format(player, n));
            mt.getPersistentDataContainer().set(navActionKey, PersistentDataType.STRING, action);
            i.setItemMeta(mt);
        }
        return i;
    }

    private void renderExternalBackButton(Player player, Inventory gui, int size) {
        ReturnTarget rt = returnTargets.get(player.getUniqueId());
        if (rt == null || size <= 0) return;
        Material backMat = getSafeMaterial(plugin.getConfig().getString("items.back-button"), Material.RED_STAINED_GLASS_PANE);
        ItemStack item = new ItemStack(backMat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(format(player, "&8« &cBack to " + rt.label()));
            meta.setLore(format(player, List.of("&#7db597Click here &fto return to " + rt.label() + ".")));
            meta.getPersistentDataContainer().set(navActionKey, PersistentDataType.STRING, "external_back");
            item.setItemMeta(meta);
        }
        gui.setItem(0, item);
    }

    private void renderClearButton(Player player, Inventory gui, int size) {
        ConfigurationSection clearBtn = plugin.getConfig().getConfigurationSection("clear-tag-button");
        if (clearBtn == null) return;

        int slot = clearBtn.getInt("slot", 49);
        if (slot >= 0 && slot < size) {
            Material mat = getSafeMaterial(clearBtn.getString("material"), Material.BARRIER);
            ItemStack item = new ItemStack(mat);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(format(player, clearBtn.getString("display-name", "&#FF5555&lClear Tag")));
                meta.setLore(format(player, clearBtn.getStringList("lore")));
                meta.getPersistentDataContainer().set(navActionKey, PersistentDataType.STRING, "clear");
                item.setItemMeta(meta);
            }
            gui.setItem(slot, item);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof EvergreenMenuHolder)) return;
        event.setCancelled(true);

        Player player = (Player) event.getWhoClicked();
        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;

        ItemMeta meta = clicked.getItemMeta();
        String action = meta.getPersistentDataContainer().get(navActionKey, PersistentDataType.STRING);
        String category = player.getPersistentDataContainer().get(categoryKey, PersistentDataType.STRING);
        int currentPage = player.getPersistentDataContainer().getOrDefault(pageKey, PersistentDataType.INTEGER, 0);

        if (action != null) {
            switch (action) {
                case "back" -> openMainMenuInternal(player);
                case "external_back" -> {
                    ReturnTarget rt = returnTargets.remove(player.getUniqueId());
                    playSound(player, "click");
                    player.closeInventory();
                    if (rt != null) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!player.isOnline()) return;
                            if (rt.console()) {
                                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), rt.command().replace("%player%", player.getName()));
                            } else {
                                player.performCommand(rt.command());
                            }
                        });
                    }
                    return;
                }
                case "next" -> openTagMenu(player, category, currentPage + 1);
                case "prev" -> openTagMenu(player, category, Math.max(0, currentPage - 1));
                case "clear" -> { removeActiveTag(player); player.closeInventory(); }
                case "toggle_view" -> {
                    if (event.isRightClick()) {
                        if (player.getPersistentDataContainer().has(sortRecentKey, PersistentDataType.BYTE)) {
                            player.getPersistentDataContainer().remove(sortRecentKey);
                            playSound(player, "click");
                        } else {
                            player.getPersistentDataContainer().set(sortRecentKey, PersistentDataType.BYTE, (byte) 1);
                            playSound(player, "equip");
                        }
                    } else {
                        if (player.getPersistentDataContainer().has(viewAllKey, PersistentDataType.BYTE)) {
                            player.getPersistentDataContainer().remove(viewAllKey);
                            playSound(player, "click");
                        } else {
                            player.getPersistentDataContainer().set(viewAllKey, PersistentDataType.BYTE, (byte) 1);
                            playSound(player, "equip");
                        }
                    }
                    openTagMenu(player, category, 0);
                }
            }
            if (!action.equals("clear") && !action.equals("toggle_view")) playSound(player, "click");
            return;
        }

        if (meta.getPersistentDataContainer().has(tagIdKey, PersistentDataType.STRING)) {
            String uniqueId = meta.getPersistentDataContainer().get(tagIdKey, PersistentDataType.STRING);
            if (uniqueId == null) return;

            Tag targetTag = plugin.getTagManager().getTagById(uniqueId);
            if (targetTag == null || !plugin.getTagManager().hasTagPermission(player, targetTag)) {
                openTagMenu(player, category, currentPage);
                return;
            }

            if (event.isShiftClick()) {
                toggleFavorite(player, uniqueId);
                openTagMenu(player, category, currentPage);
            } else {
                String activeId = getActiveTagId(player);
                if (uniqueId.equals(activeId)) return;
                setActiveTagId(player, uniqueId);
                openTagMenu(player, category, currentPage);
            }
            return;
        }

        if (meta.getPersistentDataContainer().has(categoryKey, PersistentDataType.STRING)) {
            String selectedCat = meta.getPersistentDataContainer().get(categoryKey, PersistentDataType.STRING);
            openTagMenu(player, selectedCat, 0);
            playSound(player, "click");
        }
    }

    private java.util.Map<String, Long> syncAndGetUnlockTimes(Player player) {
        java.util.Map<String, Long> map = new java.util.LinkedHashMap<>();
        String raw = player.getPersistentDataContainer().get(unlockTimesKey, PersistentDataType.STRING);
        boolean firstInit = (raw == null);
        if (raw != null && !raw.isEmpty()) {
            for (String entry : raw.split(",")) {
                int eq = entry.lastIndexOf('=');
                if (eq > 0 && eq < entry.length() - 1) {
                    try {
                        map.put(entry.substring(0, eq), Long.parseLong(entry.substring(eq + 1)));
                    } catch (NumberFormatException ignored) {}
                }
            }
        }

        long now = System.currentTimeMillis();
        boolean changed = false;
        long seed = 1L;
        TagStatsManager stats = plugin.getTagStatsManager();
        for (List<Tag> catTags : plugin.getTagManager().getCategories().values()) {
            if (catTags == null) continue;
            for (Tag t : catTags) {
                if (plugin.getTagManager().hasTagPermission(player, t)) {
                    String basePerm = t.getPermission().split(":")[0];
                    long trackedEarned = stats != null ? stats.getEarnedTime(player.getUniqueId(), basePerm) : 0L;
                    long existing = map.getOrDefault(t.getPermission(), 0L);
                    if (trackedEarned > existing) {
                        map.put(t.getPermission(), trackedEarned);
                        changed = true;
                    } else if (!map.containsKey(t.getPermission())) {
                        // On first init, seed existing tags with small ascending values so newly earned tags later always sort first
                        map.put(t.getPermission(), firstInit ? seed++ : now);
                        changed = true;
                    }
                }
            }
        }

        if (changed) {
            StringBuilder sb = new StringBuilder();
            for (java.util.Map.Entry<String, Long> e : map.entrySet()) {
                if (sb.length() > 0) sb.append(',');
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            player.getPersistentDataContainer().set(unlockTimesKey, PersistentDataType.STRING, sb.toString());
        }
        return map;
    }

    public void toggleFavorite(Player player, String id) {
        Set<String> favs = new LinkedHashSet<>(getFavorites(player));
        if (!favs.add(id)) favs.remove(id);
        player.getPersistentDataContainer().set(favoriteKey, PersistentDataType.STRING, String.join(",", favs));
        playSound(player, favs.contains(id) ? "click" : "remove");
    }

    public void clearFavorites(Player player) {
        player.getPersistentDataContainer().remove(favoriteKey);
        playSound(player, "remove");
    }

    public void removeActiveTag(Player player) {
        player.getPersistentDataContainer().remove(activeTagKey);
        playSound(player, "remove");
        player.sendMessage(ColorUtils.translate(plugin.getConfig().getString("messages.tag-removed")));
    }

    private Sound resolveSound(String rawName) {
        if (rawName == null || rawName.isBlank()) return null;
        String lower = rawName.trim().toLowerCase(Locale.ROOT);
        NamespacedKey direct = NamespacedKey.fromString(lower);
        if (direct != null) {
            Sound s = Registry.SOUNDS.get(direct);
            if (s != null) return s;
        }
        Sound dotted = Registry.SOUNDS.get(NamespacedKey.minecraft(lower.replace('_', '.')));
        if (dotted != null) return dotted;
        for (Sound s : Registry.SOUNDS) {
            NamespacedKey key = Registry.SOUNDS.getKey(s);
            if (key != null && key.getKey().replace('.', '_').equalsIgnoreCase(lower)) {
                return s;
            }
        }
        return null;
    }

    private void playSound(Player p, String key) {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("sounds." + key);
        if (s == null) return;
        Sound sound = resolveSound(s.getString("sound"));
        if (sound != null) {
            p.playSound(p.getLocation(), sound, (float) s.getDouble("volume", 1.0), (float) s.getDouble("pitch", 1.0));
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        revalidateEquippedTag(event.getPlayer());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        returnTargets.remove(event.getPlayer().getUniqueId());
    }

    public void revalidateEquippedTag(Player p) {
        if (p == null) return;
        String stored = p.getPersistentDataContainer().getOrDefault(activeTagKey, PersistentDataType.STRING, "");
        if (stored.isEmpty()) return;
        Tag tag = plugin.getTagManager().getTagById(stored);
        if (tag != null && !plugin.getTagManager().hasTagPermission(p, tag)) {
            p.getPersistentDataContainer().remove(activeTagKey);
        }
    }

    private void applyDecorations(Player player, Inventory gui, ConfigurationSection s, int size) {
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            Material m = getSafeMaterial(k, Material.GRAY_STAINED_GLASS_PANE);
            ItemStack i = new ItemStack(m);
            ItemMeta meta = i.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(format(player, s.getString(k + ".name", " ")));
                i.setItemMeta(meta);
            }
            for (int slot : s.getIntegerList(k + ".slots")) if (slot >= 0 && slot < size) gui.setItem(slot, i);
        }
    }

    private Material getSafeMaterial(String name, Material fallback) {
        if (name == null) return fallback;
        Material m = Material.matchMaterial(name.toUpperCase());
        return (m == null) ? fallback : m;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof EvergreenMenuHolder) e.setCancelled(true);
    }

    public void setActiveTagId(Player p, String uniqueId) {
        p.getPersistentDataContainer().set(activeTagKey, PersistentDataType.STRING, uniqueId);
        playSound(p, "equip");

        Tag tag = plugin.getTagManager().getTagById(uniqueId);
        String shown = tag != null ? tag.getDisplay() : uniqueId;
        shown = stripNoSpacePrefix(shown);

        String template = plugin.getConfig().getString("messages.tag-set", "&8» &fEquipped tag %tag%");
        String legacy = ColorUtils.translate(template.replace("%tag%", ColorUtils.translate(shown)));
        Component msg = Main.applyEvergreenSprites(
                LegacyComponentSerializer.legacySection().deserialize(legacy), 6);
        p.sendMessage(msg);
    }

    public String getActiveTagId(Player p) {
        if (p == null) return "";
        String stored = p.getPersistentDataContainer().getOrDefault(activeTagKey, PersistentDataType.STRING, "");
        if (stored.isEmpty()) return "";
        String canonical = plugin.getTagManager().resolveCanonicalId(stored);
        Tag tag = plugin.getTagManager().getTagById(canonical);
        if (tag != null && !plugin.getTagManager().hasTagPermission(p, tag)) {
            if (Bukkit.isPrimaryThread()) {
                p.getPersistentDataContainer().remove(activeTagKey);
            } else {
                Bukkit.getScheduler().runTask(plugin, () -> revalidateEquippedTag(p));
            }
            return "";
        }
        return canonical != null ? canonical : stored;
    }

    public List<String> getFavorites(Player player) {
        String data = player.getPersistentDataContainer().get(favoriteKey, PersistentDataType.STRING);
        if (data == null || data.isEmpty()) return new ArrayList<>();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String id : data.split(",")) {
            if (id == null || id.isEmpty()) continue;
            out.add(plugin.getTagManager().resolveCanonicalId(id));
        }
        return new ArrayList<>(out);
    }
}

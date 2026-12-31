package ever.green.tags;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;

public class Main extends JavaPlugin {
    private static Main instance;
    private TagManager tagManager;
    private GUIManager guiManager;
    private AddTagCommand addTagCommand;
    private TagStatsManager tagStatsManager;

    private void migrateLegacyDataFolder(String legacyName) {
        File oldDir = new File(getDataFolder().getParentFile(), legacyName);
        File newDir = getDataFolder();
        if (!oldDir.isDirectory()) return;
        if (!newDir.exists()) newDir.mkdirs();
        int copied = 0;
        try (java.util.stream.Stream<java.nio.file.Path> stream = java.nio.file.Files.walk(oldDir.toPath())) {
            for (java.nio.file.Path src : stream.toList()) {
                java.nio.file.Path rel = oldDir.toPath().relativize(src);
                if (rel.toString().isEmpty()) continue;
                String name = src.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                if (name.endsWith(".tar.gz") || name.endsWith(".zip")) continue;
                java.nio.file.Path dst = newDir.toPath().resolve(rel);
                if (java.nio.file.Files.isDirectory(src)) {
                    if (!java.nio.file.Files.exists(dst)) java.nio.file.Files.createDirectories(dst);
                } else if (!java.nio.file.Files.exists(dst)) {
                    if (dst.getParent() != null) java.nio.file.Files.createDirectories(dst.getParent());
                    java.nio.file.Files.copy(src, dst);
                    copied++;
                }
            }
        } catch (java.io.IOException e) {
            getLogger().warning("Failed migrating data from " + legacyName + ": " + e.getMessage());
        }
        if (copied > 0) {
            getLogger().info("Migrated " + copied + " file(s) from " + legacyName + " to " + getName() + ".");
        }
    }

    @Override
    public void onEnable() {
        instance = this;
        migrateLegacyDataFolder("PerchTags");
        saveDefaultConfig();
        createFolders();

        this.tagManager = new TagManager(this);
        this.tagManager.load();

        this.tagStatsManager = new TagStatsManager(this);
        this.tagStatsManager.start();

        this.guiManager = new GUIManager(this);
        getServer().getPluginManager().registerEvents(this.guiManager, this);

        this.addTagCommand = new AddTagCommand(this);
        getServer().getPluginManager().registerEvents(this.addTagCommand, this);

        if (getServer().getPluginManager().getPlugin("QuickShop-Hikari") != null
                || getServer().getPluginManager().getPlugin("QuickShop") != null) {
            new TagShopListener(this).register();
        }

        if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new TagExpansion(this).register();
        }

        TagsCommand tagsCommand = new TagsCommand(this, this.addTagCommand);

        PluginCommand cmd = getCommand("tags");
        if (cmd == null) {
            getLogger().severe("Command 'tags' is missing from plugin.yml. Plugin will be disabled.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        cmd.setExecutor(tagsCommand);
        cmd.setTabCompleter(tagsCommand);
    }

    @Override
    public void onDisable() {
        if (this.guiManager != null) this.guiManager.closeAllMenus();
        if (this.tagStatsManager != null) this.tagStatsManager.shutdown();
    }

    public void reloadPlugin() {
        reloadConfig();
        this.tagManager.load();
        if (this.tagStatsManager != null) {
            getServer().getScheduler().runTaskAsynchronously(this, () -> this.tagStatsManager.refreshOwnerCountsAsync());
        }
    }

    private void createFolders() {
        if (!getDataFolder().exists()) getDataFolder().mkdir();
        File dir = new File(getDataFolder(), "categories");
        if (!dir.exists()) dir.mkdirs();

        if (!(new File(dir, "custom.yml")).exists()) saveResource("categories/custom.yml", false);
        if (!(new File(dir, "favourites.yml")).exists()) saveResource("categories/favourites.yml", false);
    }

    public Component getTagComponentById(String uniqueId) {
        if (uniqueId == null || uniqueId.isEmpty()) return Component.empty();

        Tag tag = tagManager.getTagById(uniqueId);
        if (tag == null) return Component.empty();

        String raw = tag.getDisplay();
        String cleaned = raw != null && raw.startsWith("-") ? raw.substring(1) : raw;

        String legacyDisplay = ColorUtils.translate(cleaned == null ? "" : cleaned);
        Component display = applyEvergreenSprites(
                LegacyComponentSerializer.legacySection().deserialize(legacyDisplay), 4);

        String desc = tag.getDescription();
        if (desc == null || desc.isEmpty()) return display;

        String[] lines = desc.split("\n", -1);
        Component hover = Component.empty();
        for (int i = 0; i < lines.length; i++) {
            String legacyLine = ColorUtils.translate(lines[i] == null ? "" : lines[i]);
            hover = hover.append(LegacyComponentSerializer.legacySection().deserialize(legacyLine));
            if (i + 1 < lines.length) hover = hover.append(Component.newline());
        }

        return display.hoverEvent(HoverEvent.showText(hover));
    }

    public Component getActiveTagComponent(Player player) {
        if (player == null) return Component.empty();
        String stored = guiManager.getActiveTagId(player);
        if (stored == null || stored.isEmpty()) return Component.empty();
        return getTagComponentById(stored);
    }

    public static Component applyEvergreenSprites(Component input, int maxReplacements) {
        if (input == null) return Component.empty();
        try {
            org.bukkit.plugin.Plugin chat = org.bukkit.Bukkit.getPluginManager().getPlugin("EvergreenChat");
            ClassLoader cl = (chat != null && chat.isEnabled())
                    ? chat.getClass().getClassLoader()
                    : Main.class.getClassLoader();
            Class<?> utilClass = Class.forName("ever.green.util.SpriteUtil", true, cl);
            try {
                java.lang.reflect.Method both = utilClass.getMethod("applyEmojisAndSprites", Component.class, int.class);
                Object result = both.invoke(null, input, maxReplacements);
                if (result instanceof Component c) return c;
            } catch (NoSuchMethodException ignored) {
                java.lang.reflect.Method method = utilClass.getMethod("applySprites", Component.class, int.class);
                Object result = method.invoke(null, input, maxReplacements);
                if (result instanceof Component c) return c;
            }
        } catch (Throwable ignored) {}
        return input;
    }

    public static Main getInstance() { return instance; }
    public TagManager getTagManager() { return tagManager; }
    public GUIManager getGUIManager() { return guiManager; }
    public AddTagCommand getAddTagCommand() { return addTagCommand; }
    public TagStatsManager getTagStatsManager() { return tagStatsManager; }
}

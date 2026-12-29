package ever.green.tags;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

public class TagManager {
    private final Main plugin;

    private static final class Snapshot {
        final Map<String, List<Tag>> categories;
        final Map<String, Tag> tagsById;
        final Map<String, String> legacyAliases;
        final Set<String> knownBasePerms;
        final Map<String, Material> categoryIcons;
        final Map<String, Integer> categorySlots;
        final Map<String, Integer> categoryMenuSizes;
        final Map<String, Integer> categoryBackSlots;
        final Map<String, List<String>> categoryDescriptions;
        final Map<String, ConfigurationSection> categoryDecos;
        final Map<String, ConfigurationSection> viewAllSettings;
        final Map<String, String> categoryTypes;
        final Map<String, String> categoryMenuTitles;
        final Map<String, Integer> startSlots;
        final Map<String, Integer> endSlots;
        final Map<String, Integer> nextSlots;
        final Map<String, Integer> prevSlots;

        Snapshot(
                Map<String, List<Tag>> categories,
                Map<String, Tag> tagsById,
                Map<String, String> legacyAliases,
                Set<String> knownBasePerms,
                Map<String, Material> categoryIcons,
                Map<String, Integer> categorySlots,
                Map<String, Integer> categoryMenuSizes,
                Map<String, Integer> categoryBackSlots,
                Map<String, List<String>> categoryDescriptions,
                Map<String, ConfigurationSection> categoryDecos,
                Map<String, ConfigurationSection> viewAllSettings,
                Map<String, String> categoryTypes,
                Map<String, String> categoryMenuTitles,
                Map<String, Integer> startSlots,
                Map<String, Integer> endSlots,
                Map<String, Integer> nextSlots,
                Map<String, Integer> prevSlots
        ) {
            this.categories = Collections.unmodifiableMap(categories);
            this.tagsById = Collections.unmodifiableMap(tagsById);
            this.legacyAliases = Collections.unmodifiableMap(legacyAliases);
            this.knownBasePerms = Collections.unmodifiableSet(knownBasePerms);
            this.categoryIcons = Collections.unmodifiableMap(categoryIcons);
            this.categorySlots = Collections.unmodifiableMap(categorySlots);
            this.categoryMenuSizes = Collections.unmodifiableMap(categoryMenuSizes);
            this.categoryBackSlots = Collections.unmodifiableMap(categoryBackSlots);
            this.categoryDescriptions = Collections.unmodifiableMap(categoryDescriptions);
            this.categoryDecos = Collections.unmodifiableMap(categoryDecos);
            this.viewAllSettings = Collections.unmodifiableMap(viewAllSettings);
            this.categoryTypes = Collections.unmodifiableMap(categoryTypes);
            this.categoryMenuTitles = Collections.unmodifiableMap(categoryMenuTitles);
            this.startSlots = Collections.unmodifiableMap(startSlots);
            this.endSlots = Collections.unmodifiableMap(endSlots);
            this.nextSlots = Collections.unmodifiableMap(nextSlots);
            this.prevSlots = Collections.unmodifiableMap(prevSlots);
        }

        static Snapshot empty() {
            return new Snapshot(
                    Map.of(), Map.of(), Map.of(), Set.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                    Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of()
            );
        }
    }

    private volatile Snapshot state = Snapshot.empty();

    public TagManager(Main plugin) {
        this.plugin = plugin;
    }

    public void load() {
        Map<String, List<Tag>> newCategories = new LinkedHashMap<>();
        Map<String, Tag> newTagsById = new HashMap<>();
        Map<String, String> newLegacyAliases = new HashMap<>();
        Set<String> newKnownBasePerms = new LinkedHashSet<>();
        Map<String, Material> newCategoryIcons = new HashMap<>();
        Map<String, Integer> newCategorySlots = new HashMap<>();
        Map<String, Integer> newCategoryMenuSizes = new HashMap<>();
        Map<String, Integer> newCategoryBackSlots = new HashMap<>();
        Map<String, List<String>> newCategoryDescriptions = new HashMap<>();
        Map<String, ConfigurationSection> newCategoryDecos = new HashMap<>();
        Map<String, ConfigurationSection> newViewAllSettings = new HashMap<>();
        Map<String, String> newCategoryTypes = new HashMap<>();
        Map<String, String> newCategoryMenuTitles = new HashMap<>();
        Map<String, Integer> newStartSlots = new HashMap<>();
        Map<String, Integer> newEndSlots = new HashMap<>();
        Map<String, Integer> newNextSlots = new HashMap<>();
        Map<String, Integer> newPrevSlots = new HashMap<>();

        File dir = new File(plugin.getDataFolder(), "categories");
        if (!dir.exists() || !dir.isDirectory()) {
            dir.mkdirs();
            this.state = Snapshot.empty();
            return;
        }

        File[] files = dir.listFiles((d, name) -> name.toLowerCase().endsWith(".yml"));
        if (files == null) {
            this.state = Snapshot.empty();
            return;
        }

        Arrays.sort(files, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));

        int totalTags = 0;

        for (File file : files) {
            String fileName = file.getName();
            String categoryId = fileName.substring(0, fileName.length() - 4).toLowerCase();

            FileConfiguration config;
            try {
                config = loadYamlStrict(file);
            } catch (Exception e) {
                plugin.getLogger().severe("Failed to load YAML: " + fileName + " (" + e.getMessage() + ")");
                continue;
            }

            String display = config.getString("category-display", categoryId);

            newCategoryTypes.put(display, config.getString("type", "DEFAULT").toUpperCase());
            newCategoryDescriptions.put(display, List.copyOf(config.getStringList("description")));
            newCategoryMenuTitles.put(display, config.getString("menu-title", display));

            List<String> defaultDesc = config.getStringList("default-description");

            newCategoryIcons.put(display, getSafeMaterial(config.getString("icon"), Material.BOOK));
            newCategorySlots.put(display, config.getInt("main-gui-slot", -1));
            newCategoryMenuSizes.put(display, config.getInt("size", 54));
            newCategoryBackSlots.put(display, config.getInt("back-button-slot", 0));
            newPrevSlots.put(display, config.getInt("prev-page-slot", 1));
            newNextSlots.put(display, config.getInt("next-page-slot", 8));

            ConfigurationSection decos = config.getConfigurationSection("decorations");
            if (decos != null) newCategoryDecos.put(display, decos);

            if (config.isConfigurationSection("view-all-button")) {
                newViewAllSettings.put(display, config.getConfigurationSection("view-all-button"));
            }

            newStartSlots.put(display, config.getInt("start-page-slot", 10));
            newEndSlots.put(display, config.getInt("end-page-slot", 43));

            List<Tag> tagsList = new ArrayList<>();
            ConfigurationSection section = config.getConfigurationSection("tags");

            if (section != null) {
                for (String rawPermKey : section.getKeys(false)) {
                    ConfigurationSection permSection = section.getConfigurationSection(rawPermKey);
                    if (permSection == null) continue;

                    String permissionNode = rawPermKey.replace("-", ".");
                    String finalPerm = categoryId + "." + permissionNode;

                    for (String key : permSection.getKeys(false)) {
                        if (key.toLowerCase().startsWith("display")) {
                            String tagDisplay = permSection.getString(key);
                            if (tagDisplay == null) continue;

                            String uniqueId = finalPerm + ":" + key.toLowerCase();
                            List<String> tagDesc = permSection.getStringList("description");
                            List<String> finalDesc = (tagDesc == null || tagDesc.isEmpty()) ? defaultDesc : tagDesc;
                            Material item = getSafeMaterial(permSection.getString("item"), Material.NAME_TAG);

                            Tag tag = new Tag(tagDisplay, uniqueId, String.join("\n", finalDesc), display, item);
                            tagsList.add(tag);
                            newTagsById.put(uniqueId, tag);
                            for (String legacyBase : permSection.getStringList("legacy-ids")) {
                                if (legacyBase == null || legacyBase.isBlank()) continue;
                                String trimmed = legacyBase.trim();
                                String legacyUnique = trimmed.contains(":") ? trimmed : (trimmed + ":" + key.toLowerCase());
                                newLegacyAliases.putIfAbsent(legacyUnique, uniqueId);
                            }
                            if (!finalPerm.isEmpty()) {
                                newKnownBasePerms.add(finalPerm.toLowerCase(Locale.ROOT));
                            }
                            totalTags++;
                        }
                    }
                }
            }

            newCategories.put(display, List.copyOf(tagsList));
        }

        // Atomic swap so concurrent readers (chat, LuckPerms, async stats) never see partial state or throw CME
        this.state = new Snapshot(
                newCategories, newTagsById, newLegacyAliases, newKnownBasePerms,
                newCategoryIcons, newCategorySlots, newCategoryMenuSizes, newCategoryBackSlots,
                newCategoryDescriptions, newCategoryDecos, newViewAllSettings,
                newCategoryTypes, newCategoryMenuTitles,
                newStartSlots, newEndSlots, newNextSlots, newPrevSlots
        );

        plugin.getLogger().info("EvergreenTags loaded " + totalTags + " tags across " + newCategories.size() + " categories");
    }

    private FileConfiguration loadYamlStrict(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration cfg = new YamlConfiguration();
        String content = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        cfg.loadFromString(content);
        return cfg;
    }

    private Material getSafeMaterial(String name, Material fallback) {
        if (name == null) return fallback;
        Material m = Material.matchMaterial(name.toUpperCase());
        return (m == null) ? fallback : m;
    }

    public boolean hasTagPermission(Player player, Tag tag) {
        if (player == null || tag == null) return false;
        if (player.isOp()) return true;
        String basePerm = tag.getPermission().split(":")[0];
        return player.hasPermission(basePerm);
    }

    public Set<String> getAllUniqueBasePermissions() {
        return state.knownBasePerms;
    }

    public boolean isKnownBasePermission(String basePerm) {
        if (basePerm == null) return false;
        return state.knownBasePerms.contains(basePerm.toLowerCase(Locale.ROOT));
    }

    public List<Tag> getTags(String category) { return state.categories.getOrDefault(category, List.of()); }
    public String resolveCanonicalId(String uniqueId) {
        if (uniqueId == null) return null;
        Snapshot snap = this.state;
        if (snap.tagsById.containsKey(uniqueId)) return uniqueId;
        return snap.legacyAliases.getOrDefault(uniqueId, uniqueId);
    }
    public Tag getTagById(String uniqueId) {
        if (uniqueId == null) return null;
        Snapshot snap = this.state;
        Tag direct = snap.tagsById.get(uniqueId);
        if (direct != null) return direct;
        String canonical = snap.legacyAliases.get(uniqueId);
        return canonical != null ? snap.tagsById.get(canonical) : null;
    }
    public int countTotalTags(String categoryDisplay) { return getTags(categoryDisplay).size(); }

    public int countUnlockedTags(Player player, String categoryDisplay) {
        List<Tag> tags = getTags(categoryDisplay);
        int count = 0;
        for (Tag t : tags) {
            if (hasTagPermission(player, t)) count++;
        }
        return count;
    }

    public String findCategoryDisplay(String input) {
        if (input == null) return null;
        String norm = input.replace('_', ' ').trim();
        Snapshot snap = this.state;
        if (snap.categories.containsKey(norm)) return norm;
        for (String key : snap.categories.keySet()) {
            if (key.equalsIgnoreCase(norm)) return key;
            String plain = ChatColor.stripColor(ColorUtils.translate(key));
            if (plain != null && plain.equalsIgnoreCase(norm)) return key;
        }
        return null;
    }

    public String getMenuTitle(String categoryDisplay) { return state.categoryMenuTitles.getOrDefault(categoryDisplay, categoryDisplay); }
    public List<String> getCategoryDescription(String display) { return state.categoryDescriptions.getOrDefault(display, List.of()); }
    public String getCategoryType(String display) { return state.categoryTypes.getOrDefault(display, "DEFAULT"); }
    public Map<String, List<Tag>> getCategories() { return state.categories; }
    public Material getIcon(String category) { return state.categoryIcons.getOrDefault(category, Material.BOOK); }
    public int getSlot(String category) { return state.categorySlots.getOrDefault(category, -1); }
    public int getMenuSize(String category) { return state.categoryMenuSizes.getOrDefault(category, 54); }
    public int getBackSlot(String category) { return state.categoryBackSlots.getOrDefault(category, 0); }
    public ConfigurationSection getDecos(String category) { return state.categoryDecos.get(category); }
    public ConfigurationSection getViewAllSettings(String category) { return state.viewAllSettings.get(category); }
    public int getStartSlot(String cat) { return state.startSlots.getOrDefault(cat, 10); }
    public int getEndSlot(String cat) { return state.endSlots.getOrDefault(cat, 43); }
    public int getNextSlot(String cat) { return state.nextSlots.getOrDefault(cat, 8); }
    public int getPrevSlot(String cat) { return state.prevSlots.getOrDefault(cat, 1); }
    public int getItemsPerPage(String cat) { return (getEndSlot(cat) - getStartSlot(cat)) + 1; }
}
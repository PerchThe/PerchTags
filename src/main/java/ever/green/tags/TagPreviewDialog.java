package ever.green.tags;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import me.clip.placeholderapi.PlaceholderAPI;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Paper 26.3 Dialog for /tags preview [text...]
 * Lets players live-preview custom tags with hex, gradients, formatting, and EvergreenChat emojis/sprites.
 */
public final class TagPreviewDialog {

    private static final int MAX_RAW_LEN = 256;
    private static final Pattern BUNGEE_HEX_PATTERN = Pattern.compile("(?i)§x(§[0-9a-f]){6}");
    private static final Pattern HEX_PATTERN = Pattern.compile("(?i)[&§]#([a-f0-9]{6})");
    private static final Pattern LEGACY_PATTERN = Pattern.compile("(?i)[&§]([0-9a-fk-or])");
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&')
            .hexColors()
            .build();
    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private final Main plugin;
    private volatile Map<String, String> emojiCache = Map.of();
    private volatile long emojiCacheLoadedAt = 0L;

    public TagPreviewDialog(Main plugin) {
        this.plugin = plugin;
    }

    public void open(Player player, String draftRaw) {
        open(player, draftRaw == null ? "" : draftRaw, false);
    }

    private void open(Player player, String draftRaw, boolean isRefresh) {
        String raw = draftRaw == null ? "" : draftRaw.trim();
        Component renderedTag = raw.isEmpty() ? null : renderTag(raw);
        String plainTag = renderedTag == null ? "" : PlainTextComponentSerializer.plainText().serialize(renderedTag);

        List<DialogBody> bodies = new ArrayList<>();

        String headerLine = "&#48ab76Custom Tag Preview";
        int headerW = Math.min(340, Math.max(150, estimateTextWidth(headerLine) + 16));
        bodies.add(DialogBody.item(makeGlowingIcon(Material.NAME_TAG))
                .description(DialogBody.plainMessage(color(headerLine), headerW))
                .showDecorations(false)
                .showTooltip(false)
                .width(20)
                .height(20)
                .build());

        bodies.add(DialogBody.plainMessage(
                color("&fTest how your tag looks in chat before submitting a tag ticket."),
                320
        ));
        bodies.add(DialogBody.plainMessage(
                color("&7Supports &#7db597&#RRGGBB&7, &#7db597<gradient:#hex:#hex>&7, &#7db597&l&7/&#7db597&o&7, and &#7db597:emoji:&7."),
                320
        ));
        bodies.add(DialogBody.plainMessage(
                color("<gradient:#48ab76:#7db597>⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯⎯</gradient>"),
                320
        ));

        if (renderedTag != null) {
            Component chatLine = buildChatPreviewLine(player, renderedTag);
            Component lengthLine = color("&8• &7Visible length: &#7db597" + plainTag.length() + " &7characters");
            bodies.add(DialogBody.plainMessage(
                    chatLine.append(Component.newline()).append(lengthLine),
                    330
            ));
        } else {
            bodies.add(DialogBody.plainMessage(
                    color("&7Type your tag below and click &#48ab76Update Preview&7!"),
                    320
            ));
        }

        TextDialogInput tagInput = DialogInput.text("tag_text", color("&#48ab76Tag Format"))
                .width(300)
                .maxLength(MAX_RAW_LEN)
                .initial(raw)
                .build();

        ClickCallback.Options opts = ClickCallback.Options.builder()
                .uses(ClickCallback.UNLIMITED_USES)
                .lifetime(Duration.ofMinutes(30))
                .build();

        ActionButton updateBtn = ActionButton.builder(color("&#48ab76Update Preview"))
                .tooltip(color("&#48ab76Update Preview\n\n&#7db597Click here &fto render your tag above."))
                .width(146)
                .action(DialogAction.customClick((res, aud) -> {
                    if (!(aud instanceof Player p)) return;
                    String nextRaw = res.getText("tag_text");
                    Bukkit.getScheduler().runTask(plugin, () -> open(p, nextRaw == null ? "" : nextRaw, true));
                }, opts))
                .build();

        ActionButton sendChatBtn = ActionButton.builder(color("&#7db597Send to Chat"))
                .tooltip(color("&#48ab76Print in Chat\n\n&#7db597Click here &fto preview privately in chat with a copy button."))
                .width(146)
                .action(DialogAction.customClick((res, aud) -> {
                    if (!(aud instanceof Player p)) return;
                    String nextRaw = res.getText("tag_text");
                    String cleaned = nextRaw == null ? "" : nextRaw.trim();
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        p.closeDialog();
                        if (cleaned.isEmpty()) {
                            p.sendMessage(color("&8» &cEnter a tag first to preview it in chat."));
                            return;
                        }
                        Component tagComp = renderTag(cleaned);
                        p.sendMessage(color("&8» &#48ab76Tag Preview:"));
                        p.sendMessage(buildChatPreviewLine(p, tagComp));
                        Component copyBtn = color("  &8» &#7db597[Click to copy raw format]")
                                .hoverEvent(HoverEvent.showText(color("&#7db597Click here &fto copy:\n&f" + cleaned)))
                                .clickEvent(ClickEvent.copyToClipboard(cleaned));
                        p.sendMessage(copyBtn);
                        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.45f, 1.25f);
                    });
                }, opts))
                .build();

        ActionButton closeBtn = ActionButton.builder(color("&cClose"))
                .tooltip(color("&#7db597Click here &fto close this menu."))
                .width(120)
                .action(DialogAction.customClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, p::closeDialog);
                    } else {
                        aud.closeDialog();
                    }
                }, opts))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(color("&8• &#48ab76Tag Preview &8•"))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(tagInput))
                        .build())
                .type(DialogType.multiAction(List.of(updateBtn, sendChatBtn), closeBtn, 2)));

        if (!isRefresh) {
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.4f, 1.15f);
        }
        player.showDialog(dialog);
    }

    private Component buildChatPreviewLine(Player player, Component renderedTag) {
        Component prefix = Component.empty();
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                String rawPrefix = PlaceholderAPI.setPlaceholders(player, "%luckperms_prefix%");
                if (rawPrefix != null && !rawPrefix.isBlank() && !rawPrefix.contains("%")) {
                    prefix = parseRich(rawPrefix).append(Component.text(" "));
                }
            } catch (Throwable ignored) {}
        }
        return prefix
                .append(color("&f" + player.getName() + " "))
                .append(renderedTag)
                .append(color("&7: &fHello Evergreen!"));
    }

    private Component renderTag(String raw) {
        String withEmojis = applyEvergreenEmojis(raw);
        Component comp = parseRich(withEmojis);
        return applyEvergreenSprites(comp);
    }

    private Component parseRich(String input) {
        if (input == null || input.isEmpty()) return Component.empty();
        String parsed = input;

        Matcher bungeeMatcher = BUNGEE_HEX_PATTERN.matcher(parsed);
        StringBuilder bungeeBuf = new StringBuilder();
        while (bungeeMatcher.find()) {
            String hex = bungeeMatcher.group().replace("§x", "").replace("§", "");
            bungeeMatcher.appendReplacement(bungeeBuf, "<reset><#" + hex + ">");
        }
        bungeeMatcher.appendTail(bungeeBuf);
        parsed = bungeeBuf.toString();

        Matcher hexMatcher = HEX_PATTERN.matcher(parsed);
        StringBuilder hexBuf = new StringBuilder();
        while (hexMatcher.find()) {
            hexMatcher.appendReplacement(hexBuf, "<reset><#" + hexMatcher.group(1) + ">");
        }
        hexMatcher.appendTail(hexBuf);
        parsed = hexBuf.toString();

        Matcher legacyMatcher = LEGACY_PATTERN.matcher(parsed);
        StringBuilder legacyBuf = new StringBuilder();
        while (legacyMatcher.find()) {
            String rep = switch (Character.toLowerCase(legacyMatcher.group(1).charAt(0))) {
                case '0' -> "<reset><black>";
                case '1' -> "<reset><dark_blue>";
                case '2' -> "<reset><dark_green>";
                case '3' -> "<reset><dark_aqua>";
                case '4' -> "<reset><dark_red>";
                case '5' -> "<reset><dark_purple>";
                case '6' -> "<reset><gold>";
                case '7' -> "<reset><gray>";
                case '8' -> "<reset><dark_gray>";
                case '9' -> "<reset><blue>";
                case 'a' -> "<reset><green>";
                case 'b' -> "<reset><aqua>";
                case 'c' -> "<reset><red>";
                case 'd' -> "<reset><light_purple>";
                case 'e' -> "<reset><yellow>";
                case 'f' -> "<reset><white>";
                case 'l' -> "<bold>";
                case 'o' -> "<italic>";
                case 'n' -> "<underlined>";
                case 'm' -> "<strikethrough>";
                case 'k' -> "<obfuscated>";
                case 'r' -> "<reset>";
                default -> "";
            };
            legacyMatcher.appendReplacement(legacyBuf, Matcher.quoteReplacement(rep));
        }
        legacyMatcher.appendTail(legacyBuf);
        parsed = legacyBuf.toString();

        try {
            return MINI.deserialize(parsed);
        } catch (Exception e) {
            return LEGACY.deserialize(input);
        }
    }

    private String applyEvergreenEmojis(String input) {
        Map<String, String> map = getEmojiMap();
        if (map.isEmpty() || !input.contains(":")) return input;
        String out = input;
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (out.contains(e.getKey())) {
                out = out.replace(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    private Map<String, String> getEmojiMap() {
        long now = System.currentTimeMillis();
        if (now - emojiCacheLoadedAt < 60_000L && !emojiCache.isEmpty()) {
            return emojiCache;
        }
        emojiCacheLoadedAt = now;
        File file = new File(plugin.getDataFolder().getParentFile(), "EvergreenChat/emojis.yml");
        if (!file.exists()) return emojiCache;
        try {
            YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
            ConfigurationSection sec = yml.getConfigurationSection("emojis");
            if (sec == null) return emojiCache;
            Map<String, String> loaded = new LinkedHashMap<>();
            for (String key : sec.getKeys(false)) {
                String output = sec.getString(key + ".output", "");
                if (output.isEmpty()) continue;
                List<String> tokens = sec.getStringList(key + ".tokens");
                if (tokens.isEmpty()) {
                    String single = sec.getString(key + ".token", ":" + key + ":");
                    tokens = List.of(single);
                }
                for (String t : tokens) {
                    if (t != null && !t.isEmpty()) {
                        loaded.put(t, output);
                    }
                }
            }
            emojiCache = loaded;
        } catch (Throwable ignored) {}
        return emojiCache;
    }

    private Component applyEvergreenSprites(Component comp) {
        try {
            Plugin chat = Bukkit.getPluginManager().getPlugin("EvergreenChat");
            if (chat == null || !chat.isEnabled()) return comp;
            Class<?> spriteUtil = Class.forName("ever.green.util.SpriteUtil", true, chat.getClass().getClassLoader());
            for (Method m : spriteUtil.getDeclaredMethods()) {
                if (m.getParameterCount() == 1
                        && Component.class.isAssignableFrom(m.getParameterTypes()[0])
                        && Component.class.isAssignableFrom(m.getReturnType())) {
                    Object res = m.invoke(null, comp);
                    if (res instanceof Component c) return c;
                }
            }
        } catch (Throwable ignored) {}
        return comp;
    }

    private static ItemStack makeGlowingIcon(Material mat) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setEnchantmentGlintOverride(true);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private static int estimateTextWidth(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        String cleaned = HEX_PATTERN.matcher(raw).replaceAll("");
        cleaned = LEGACY_PATTERN.matcher(cleaned).replaceAll("");
        String plain = PlainTextComponentSerializer.plainText().serialize(color(cleaned));
        int w = 0;
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            w += switch (c) {
                case 'i', '!', '.', ',', ':', ';', '|' -> 2;
                case '\'', 'l', '`' -> 3;
                case 'I', 't', ' ', '[', ']' -> 4;
                case '"', '*', '(', ')', '{', '}', '<', '>', 'f', 'k' -> 5;
                default -> 6;
            };
        }
        return w;
    }

    private static Component color(String raw) {
        if (raw == null || raw.isEmpty()) return Component.empty();
        if (raw.contains("<") && raw.contains(">") && !raw.contains("&")) {
            return MINI.deserialize(raw);
        }
        return LEGACY.deserialize(raw);
    }
}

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
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Paper 26.3 Dialog for /tags preview [text...]
 * Live-previews custom tags inside the menu with hex, gradients, formatting,
 * and EvergreenChat classic emojis + 26.3 Minecraft sprites.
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

    public TagPreviewDialog(Main plugin) {
        this.plugin = plugin;
    }

    public void open(Player player, String draftRaw) {
        open(player, draftRaw == null ? "" : draftRaw, false);
    }

    private void open(Player player, String draftRaw, boolean isRefresh) {
        String raw = draftRaw == null ? "" : draftRaw.trim();
        Component renderedTag = raw.isEmpty() ? null : renderTag(raw);
        int visibleLen = renderedTag == null ? 0 : countVisibleLength(renderedTag);

        List<DialogBody> bodies = new ArrayList<>();

        String headerLine = "&#48ab76Custom Tag Preview";
        int headerW = Math.min(340, Math.max(150, estimateTextWidth(headerLine) + 16));
        bodies.add(DialogBody.item(makeGlowingIcon(Material.NAME_TAG))
                .showDecorations(false)
                .showTooltip(false)
                .width(20)
                .height(20)
                .build());
        bodies.add(DialogBody.plainMessage(color("&8• &#48ab76Tag Preview &8•"), 320));

        bodies.add(DialogBody.plainMessage(
                color("&fTest how your tag looks before opening a ticket."),
                340
        ));
        Component supportsLine = color("&7Supports ")
                .append(Component.text("&#RRGGBB", net.kyori.adventure.text.format.TextColor.color(0x7db597)))
                .append(color("&7, "))
                .append(Component.text("<gradient:#hex:#hex>", net.kyori.adventure.text.format.TextColor.color(0x7db597)))
                .append(color("&7, "))
                .append(Component.text("&l", net.kyori.adventure.text.format.TextColor.color(0x7db597)))
                .append(color("&7/"))
                .append(Component.text("&o", net.kyori.adventure.text.format.TextColor.color(0x7db597)))
                .append(color("&7, and "))
                .append(Component.text(":emoji:", net.kyori.adventure.text.format.TextColor.color(0x7db597)))
                .append(color("&7."));
        bodies.add(DialogBody.plainMessage(supportsLine, 340));

        if (renderedTag != null) {
            Component chatLine = buildChatPreviewLine(player, renderedTag);
            Component lengthLine = color("&8• &7Visible length: &#7db597" + visibleLen + " &7characters");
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
                .width(220)
                .action(DialogAction.customClick((res, aud) -> {
                    if (!(aud instanceof Player p)) return;
                    String nextRaw = res.getText("tag_text");
                    Bukkit.getScheduler().runTask(plugin, () -> open(p, nextRaw == null ? "" : nextRaw, true));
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
                .base(DialogBase.builder(Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(tagInput))
                        .build())
                .type(DialogType.multiAction(List.of(updateBtn), closeBtn, 1)));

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
                .append(color("&f: Hello Evergreen!"));
    }

    private Component renderTag(String raw) {
        Component comp = parseRich(raw);
        return applyEvergreenEmojisAndSprites(comp);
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

    private Component applyEvergreenEmojisAndSprites(Component comp) {
        try {
            Plugin chat = Bukkit.getPluginManager().getPlugin("EvergreenChat");
            if (chat == null || !chat.isEnabled()) return comp;
            Class<?> spriteUtil = Class.forName("ever.green.util.SpriteUtil", true, chat.getClass().getClassLoader());
            Method method = spriteUtil.getMethod("applyEmojisAndSprites", Component.class, int.class);
            Object res = method.invoke(null, comp, 16);
            if (res instanceof Component c) return c;
        } catch (Throwable t) {
            plugin.getLogger().warning("[TagPreview] Failed invoking EvergreenChat SpriteUtil: " + t.getMessage());
        }
        return comp;
    }

    private static int countVisibleLength(Component comp) {
        int plainLen = PlainTextComponentSerializer.plainText().serialize(comp).length();
        return plainLen + countObjectComponents(comp);
    }

    private static int countObjectComponents(Component comp) {
        if (comp == null) return 0;
        int n = (comp instanceof ObjectComponent) ? 1 : 0;
        for (Component child : comp.children()) {
            n += countObjectComponents(child);
        }
        return n;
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

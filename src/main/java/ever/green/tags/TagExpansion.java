package ever.green.tags;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.ThreadLocalRandom;

public class TagExpansion extends PlaceholderExpansion {
    private final Main plugin;

    public TagExpansion(Main plugin) { this.plugin = plugin; }

    @Override public @NotNull String getIdentifier() { return "perchtags"; }
    @Override public @NotNull String getAuthor() { return "Evergreen"; }
    @Override public @NotNull String getVersion() { return "1.0"; }
    @Override public boolean persist() { return true; }

    @Override
    public String onPlaceholderRequest(Player player, @NotNull String params) {
        if (player == null) return "";

        if (params.equalsIgnoreCase("randomsentence")) {
            int r = ThreadLocalRandom.current().nextInt(3);
            return switch (r) {
                case 0 -> "What is Dypel?";
                case 1 -> "Sample text";
                default -> "The Hole!";
            };
        }

        if (params.equalsIgnoreCase("tag")) {
            String stored = plugin.getGUIManager().getActiveTagId(player);
            if (stored == null || stored.isEmpty()) return "";

            Tag tag = plugin.getTagManager().getTagById(stored);
            String raw = tag != null ? tag.getDisplay() : stored;

            boolean noSpace = raw.startsWith("-");
            String cleaned = noSpace ? raw.substring(1) : raw;

            return (noSpace ? "" : " ") + ColorUtils.translate(cleaned);
        }

        if (params.equalsIgnoreCase("tag_hover")) {
            String stored = plugin.getGUIManager().getActiveTagId(player);
            if (stored == null || stored.isEmpty()) return "";

            Tag tag = plugin.getTagManager().getTagById(stored);
            if (tag == null) return "";

            String raw = tag.getDisplay();
            boolean noSpace = raw.startsWith("-");
            String cleaned = noSpace ? raw.substring(1) : raw;

            String displayMm = legacyToMiniMessage(cleaned);
            String hoverMm = legacyToMiniMessage(tag.getDescription()).replace("\n", "<newline>");

            hoverMm = escapeMiniMessageAttribute(hoverMm);

            return (noSpace ? "" : " ") + "<hover:show_text:'" + hoverMm + "'>" + displayMm + "</hover>";
        }

        if (params.equalsIgnoreCase("tag_token")) {
            String stored = plugin.getGUIManager().getActiveTagId(player);
            if (stored == null || stored.isEmpty()) return "";

            Tag tag = plugin.getTagManager().getTagById(stored);

            // Fix: If tag is null or display is missing, return empty string to avoid phantom spaces
            if (tag == null || tag.getDisplay() == null || tag.getDisplay().isEmpty()) {
                return "";
            }

            String raw = tag.getDisplay();
            boolean noSpace = raw.startsWith("-");

            return (noSpace ? "" : " ") + "⟦PTAG:" + stored + "⟧";
        }

        if (params.startsWith("category_unlocked:")) {
            String arg = params.substring("category_unlocked:".length()).trim();
            String display = plugin.getTagManager().findCategoryDisplay(arg);
            if (display == null) return "0";
            return String.valueOf(plugin.getTagManager().countUnlockedTags(player, display));
        }

        if (params.startsWith("category_total:")) {
            String arg = params.substring("category_total:".length()).trim();
            String display = plugin.getTagManager().findCategoryDisplay(arg);
            if (display == null) return "0";
            return String.valueOf(plugin.getTagManager().countTotalTags(display));
        }

        return null;
    }

    private String escapeMiniMessageAttribute(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'");
    }

    private static final String RESET_DECORATIONS = "<!bold><!italic><!underlined><!strikethrough><!obfuscated>";

    private String legacyToMiniMessage(String input) {
        if (input == null) return "";
        String s = input.replace('§', '&');

        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);

            if (c == '&') {
                // Handle &#RRGGBB inline so generated <#RRGGBB> is NOT escaped by '<' handling
                if (i + 7 < s.length() && s.charAt(i + 1) == '#') {
                    String hex = s.substring(i + 2, i + 8);
                    if (isHex6(hex)) {
                        out.append(RESET_DECORATIONS).append("<#").append(hex).append(">");
                        i += 7;
                        continue;
                    }
                }
                // Handle &x&R&R&G&G&B&B inline
                if (i + 13 < s.length() && (s.charAt(i + 1) == 'x' || s.charAt(i + 1) == 'X')) {
                    StringBuilder hex = new StringBuilder(6);
                    int idx = i + 2;
                    boolean ok = true;
                    for (int n = 0; n < 6; n++) {
                        if (idx + 1 >= s.length() || s.charAt(idx) != '&') { ok = false; break; }
                        char h = s.charAt(idx + 1);
                        if (!isHexChar(h)) { ok = false; break; }
                        hex.append(h);
                        idx += 2;
                    }
                    if (ok && hex.length() == 6) {
                        out.append(RESET_DECORATIONS).append("<#").append(hex).append(">");
                        i = idx - 1;
                        continue;
                    }
                }
                // Handle standard &0-&f and formatting codes
                if (i + 1 < s.length()) {
                    char code = Character.toLowerCase(s.charAt(i + 1));
                    String tag = legacyCodeToMiniTag(code);
                    if (tag != null) {
                        out.append(tag);
                        i++;
                        continue;
                    }
                }
            }

            if (c == '<') { out.append("\\<"); continue; }
            if (c == '>') { out.append("\\>"); continue; }

            out.append(c);
        }
        return out.toString();
    }

    private String legacyCodeToMiniTag(char code) {
        return switch (code) {
            case '0' -> RESET_DECORATIONS + "<black>";
            case '1' -> RESET_DECORATIONS + "<dark_blue>";
            case '2' -> RESET_DECORATIONS + "<dark_green>";
            case '3' -> RESET_DECORATIONS + "<dark_aqua>";
            case '4' -> RESET_DECORATIONS + "<dark_red>";
            case '5' -> RESET_DECORATIONS + "<dark_purple>";
            case '6' -> RESET_DECORATIONS + "<gold>";
            case '7' -> RESET_DECORATIONS + "<gray>";
            case '8' -> RESET_DECORATIONS + "<dark_gray>";
            case '9' -> RESET_DECORATIONS + "<blue>";
            case 'a' -> RESET_DECORATIONS + "<green>";
            case 'b' -> RESET_DECORATIONS + "<aqua>";
            case 'c' -> RESET_DECORATIONS + "<red>";
            case 'd' -> RESET_DECORATIONS + "<light_purple>";
            case 'e' -> RESET_DECORATIONS + "<yellow>";
            case 'f' -> RESET_DECORATIONS + "<white>";
            case 'l' -> "<bold>";
            case 'o' -> "<italic>";
            case 'n' -> "<underlined>";
            case 'm' -> "<strikethrough>";
            case 'k' -> "<obfuscated>";
            case 'r' -> "<reset>";
            default -> null;
        };
    }

    private boolean isHex6(String s) {
        if (s == null || s.length() != 6) return false;
        for (int i = 0; i < 6; i++) if (!isHexChar(s.charAt(i))) return false;
        return true;
    }

    private boolean isHexChar(char c) {
        return (c >= '0' && c <= '9')
                || (c >= 'a' && c <= 'f')
                || (c >= 'A' && c <= 'F');
    }
}
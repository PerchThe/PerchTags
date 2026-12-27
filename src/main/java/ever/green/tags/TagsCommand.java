package ever.green.tags;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

public class TagsCommand implements CommandExecutor, TabCompleter {
    private final Main plugin;
    private final AddTagCommand addTagCommand;

    public TagsCommand(Main plugin, AddTagCommand addTagCommand) {
        this.plugin = plugin;
        this.addTagCommand = addTagCommand;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String[] args) {
        // Console-friendly commands first
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!hasAdminPerm(sender, "evergreentags.reload", "perchtags.reload")) {
                sender.sendMessage(ColorUtils.translate("&cNo permission."));
                return true;
            }
            plugin.reloadPlugin();
            sender.sendMessage(ColorUtils.translate("&aPerchTags reloaded!"));
            return true;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("takevoucher")) {
            if (!hasAdminPerm(sender, "evergreentags.admin", "perchtags.admin")) {
                sender.sendMessage(ColorUtils.translate("&cNo permission."));
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage(ColorUtils.translate("&cUsage: /tags takevoucher <player>"));
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                target = Bukkit.getPlayer(args[1]);
            }
            if (target == null || !target.isOnline()) {
                sender.sendMessage(ColorUtils.translate("&e" + args[1] + " is offline; no voucher removed."));
                return true;
            }
            String location = consumeCustomTagVoucher(target);
            if (location != null) {
                target.sendMessage(ColorUtils.translate("&aYour Custom Tag Voucher has been redeemed!"));
                sender.sendMessage(ColorUtils.translate("&aRedeemed 1 Custom Tag Voucher from " + target.getName() + " (" + location + ")."));
            } else {
                sender.sendMessage(ColorUtils.translate("&eNo Custom Tag Voucher found in " + target.getName() + "'s inventory or ender chest."));
            }
            return true;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("clearfavorites")) {
            if (!hasAdminPerm(sender, "evergreentags.clearfavorites", "perchtags.clearfavorites")) {
                sender.sendMessage(ColorUtils.translate("&cNo permission."));
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage(ColorUtils.translate("&cUsage: /tags clearfavorites <player>"));
                return true;
            }
            Player target = Bukkit.getPlayer(args[1]);
            if (target != null) {
                plugin.getGUIManager().clearFavorites(target);
                sender.sendMessage(ColorUtils.translate("&aCleared favorites for " + target.getName()));
            } else {
                sender.sendMessage(ColorUtils.translate("&cPlayer not found."));
            }
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage("Console usage: /tags reload | /tags takevoucher <player> | /tags clearfavorites <player>");
            return true;
        }

        if (args.length == 0) {
            plugin.getGUIManager().openMainMenu(player);
            return true;
        }

        if (args[0].equalsIgnoreCase("add")) {
            return addTagCommand.handle(player, args);
        }

        plugin.getGUIManager().openMainMenu(player);
        return true;
    }

    private boolean hasAdminPerm(CommandSender sender, String perm1, String perm2) {
        return !(sender instanceof Player) || sender.isOp() || sender.hasPermission(perm1) || sender.hasPermission(perm2);
    }

    private String consumeCustomTagVoucher(Player player) {
        if (removeOneVoucherFromInventory(player.getInventory())) {
            player.updateInventory();
            return "inventory";
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (isCustomTagVoucher(offhand)) {
            if (offhand.getAmount() > 1) {
                offhand.setAmount(offhand.getAmount() - 1);
                player.getInventory().setItemInOffHand(offhand);
            } else {
                player.getInventory().setItemInOffHand(null);
            }
            player.updateInventory();
            return "offhand";
        }
        if (removeOneVoucherFromInventory(player.getEnderChest())) {
            return "ender chest";
        }
        return null;
    }

    private boolean removeOneVoucherFromInventory(Inventory inv) {
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (!isCustomTagVoucher(item)) continue;
            if (item.getAmount() > 1) {
                item.setAmount(item.getAmount() - 1);
                inv.setItem(i, item);
            } else {
                inv.setItem(i, null);
            }
            return true;
        }
        return false;
    }

    private boolean isCustomTagVoucher(ItemStack item) {
        if (item == null || item.getType() != Material.NAME_TAG || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;

        // 1. Check CrazyVouchers PDC tag ("Tag_custom")
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        for (NamespacedKey key : pdc.getKeys()) {
            String val = pdc.get(key, PersistentDataType.STRING);
            if (val != null && val.equalsIgnoreCase("Tag_custom")) {
                return true;
            }
        }

        // 2. Fallback: match exact display name + lore of Tag_custom.yml
        Component displayComp = meta.displayName();
        if (displayComp == null) return false;
        String plainName = PlainTextComponentSerializer.plainText().serialize(displayComp).toLowerCase(Locale.ROOT);
        if (!plainName.contains("[custom]") || !plainName.contains("tag voucher")) {
            return false;
        }
        List<Component> lore = meta.lore();
        if (lore == null) return false;
        for (Component line : lore) {
            String plainLore = PlainTextComponentSerializer.plainText().serialize(line).toLowerCase(Locale.ROOT);
            if (plainLore.contains("open a ticket")) {
                return true;
            }
        }
        return false;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String[] args) {
        List<String> completions = new ArrayList<>();

        if (args.length == 1) {
            if (hasAdminPerm(sender, "evergreentags.add", "perchtags.add")) completions.add("add");
            if (hasAdminPerm(sender, "evergreentags.reload", "perchtags.reload")) completions.add("reload");
            if (hasAdminPerm(sender, "evergreentags.clearfavorites", "perchtags.clearfavorites")) completions.add("clearfavorites");
            if (hasAdminPerm(sender, "evergreentags.admin", "perchtags.admin")) completions.add("takevoucher");
            return filterPrefix(completions, args[0]);
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("add")) {
            return addTagCommand.tabCompleteCategories(args[1]);
        }

        if (args.length == 2 && (args[0].equalsIgnoreCase("takevoucher") || args[0].equalsIgnoreCase("clearfavorites"))) {
            return filterPrefix(Bukkit.getOnlinePlayers().stream().map(Player::getName).collect(Collectors.toList()), args[1]);
        }

        return completions;
    }

    private List<String> filterPrefix(List<String> list, String prefix) {
        String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return list.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(p)).collect(Collectors.toList());
    }
}

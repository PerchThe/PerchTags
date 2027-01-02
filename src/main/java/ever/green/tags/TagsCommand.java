package ever.green.tags;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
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
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class TagsCommand implements CommandExecutor, TabCompleter {
    private static final Pattern SAFE_REQ_ID = Pattern.compile("^[A-Za-z0-9_-]{4,32}$");
    private final Main plugin;
    private final AddTagCommand addTagCommand;
    private final TagPreviewDialog previewDialog;

    public TagsCommand(Main plugin, AddTagCommand addTagCommand) {
        this.plugin = plugin;
        this.addTagCommand = addTagCommand;
        this.previewDialog = new TagPreviewDialog(plugin);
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
            sender.sendMessage(ColorUtils.translate("&aEvergreenTags reloaded!"));
            return true;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("takevoucher")) {
            if (!hasAdminPerm(sender, "evergreentags.admin", "perchtags.admin")) {
                sender.sendMessage(ColorUtils.translate("&cNo permission."));
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage(ColorUtils.translate("&cUsage: /tags takevoucher <player> [requestId]"));
                return true;
            }
            String targetName = args[1];
            String reqId = args.length >= 3 ? args[2] : null;
            handleTakeVoucher(sender, targetName, reqId);
            return true;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("playerinfo")) {
            if (!hasAdminPerm(sender, "evergreentags.admin", "perchtags.admin")) {
                sender.sendMessage(ColorUtils.translate("&cNo permission."));
                return true;
            }
            if (args.length < 3) {
                sender.sendMessage(ColorUtils.translate("&cUsage: /tags playerinfo <player> <requestId>"));
                return true;
            }
            handlePlayerInfo(sender, args[1], args[2]);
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
            sender.sendMessage("Console usage: /tags reload | /tags takevoucher <player> [requestId] | /tags playerinfo <player> <requestId> | /tags clearfavorites <player>");
            return true;
        }

        if (args.length == 0) {
            plugin.getGUIManager().openMainMenu(player);
            return true;
        }

        if (args.length >= 2 && (args[0].equalsIgnoreCase("--from") || args[0].equalsIgnoreCase("--back") || args[0].equalsIgnoreCase("from"))) {
            GUIManager.ReturnTarget rt = GUIManager.resolveReturnTarget(args[1]);
            plugin.getGUIManager().openMainMenu(player, rt);
            return true;
        }

        if (args[0].equalsIgnoreCase("add")) {
            return addTagCommand.handle(player, args);
        }

        if (args[0].equalsIgnoreCase("preview")) {
            String draft = args.length > 1
                    ? String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length))
                    : "";
            previewDialog.open(player, draft);
            return true;
        }

        plugin.getGUIManager().openMainMenu(player);
        return true;
    }

    private void handleTakeVoucher(CommandSender sender, String targetName, String reqId) {
        // 1. Check if player is online (EXACT match only — never prefix-match another online player!)
        Player online = Bukkit.getPlayerExact(targetName);
        if (online != null && online.isOnline()) {
            String location = consumeCustomTagVoucher(online);
            if (location != null) {
                online.sendMessage(ColorUtils.translate("&aYour Custom Tag Voucher has been redeemed!"));
                sender.sendMessage(ColorUtils.translate("&aRedeemed 1 Custom Tag Voucher from " + online.getName() + " (" + location + ")."));
                writeVoucherResult(reqId, "OK", location);
            } else {
                String msg = "No Custom Tag Voucher found in " + online.getName() + "'s inventory or ender chest.";
                sender.sendMessage(ColorUtils.translate("&e" + msg));
                writeVoucherResult(reqId, "NOT_FOUND", msg);
            }
            return;
        }

        // 2. Player is offline — check via OpenInv!
        Plugin openInv = Bukkit.getPluginManager().getPlugin("OpenInv");
        if (openInv == null || !openInv.isEnabled()) {
            String msg = targetName + " is offline and OpenInv is not available.";
            sender.sendMessage(ColorUtils.translate("&c" + msg));
            writeVoucherResult(reqId, "NOT_FOUND", msg);
            return;
        }

        try {
            Method matchPlayer = openInv.getClass().getMethod("matchPlayer", String.class);
            OfflinePlayer offline = (OfflinePlayer) matchPlayer.invoke(openInv, targetName);
            if (offline == null || (!offline.hasPlayedBefore() && !offline.isOnline())) {
                String msg = "Player " + targetName + " has never joined the server.";
                sender.sendMessage(ColorUtils.translate("&c" + msg));
                writeVoucherResult(reqId, "NOT_FOUND", msg);
                return;
            }

            Method loadPlayer = openInv.getClass().getMethod("loadPlayer", OfflinePlayer.class);
            Player loaded = (Player) loadPlayer.invoke(openInv, offline);
            if (loaded == null) {
                String msg = "Could not load offline data for " + targetName + " via OpenInv.";
                sender.sendMessage(ColorUtils.translate("&c" + msg));
                writeVoucherResult(reqId, "NOT_FOUND", msg);
                return;
            }

            String foundLocation = null;
            try {
                // Check special inventory (includes storage + offhand)
                Method getSpecInv = openInv.getClass().getMethod("getSpecialInventory", Player.class, boolean.class);
                Object specInv = getSpecInv.invoke(openInv, loaded, false);
                if (specInv != null) {
                    Inventory bukkitInv = (Inventory) specInv.getClass().getMethod("getBukkitInventory").invoke(specInv);
                    if (bukkitInv != null && removeOneVoucherFromInventory(bukkitInv)) {
                        foundLocation = "offline inventory";
                    }
                }
                if (foundLocation == null && removeOneVoucherFromInventory(loaded.getInventory())) {
                    foundLocation = "offline inventory";
                }

                // Check special ender chest
                if (foundLocation == null) {
                    Method getSpecEnder = openInv.getClass().getMethod("getSpecialEnderChest", Player.class, boolean.class);
                    Object specEnder = getSpecEnder.invoke(openInv, loaded, false);
                    if (specEnder != null) {
                        Inventory bukkitEnder = (Inventory) specEnder.getClass().getMethod("getBukkitInventory").invoke(specEnder);
                        if (bukkitEnder != null && removeOneVoucherFromInventory(bukkitEnder)) {
                            foundLocation = "offline ender chest";
                        }
                    }
                }
                if (foundLocation == null && removeOneVoucherFromInventory(loaded.getEnderChest())) {
                    foundLocation = "offline ender chest";
                }

                if (foundLocation != null) {
                    loaded.saveData();
                    sender.sendMessage(ColorUtils.translate("&aRedeemed 1 Custom Tag Voucher from " + targetName + " (" + foundLocation + ")."));
                    writeVoucherResult(reqId, "OK", foundLocation);
                } else {
                    String msg = "No Custom Tag Voucher found in " + targetName + "'s offline inventory or ender chest.";
                    sender.sendMessage(ColorUtils.translate("&e" + msg));
                    writeVoucherResult(reqId, "NOT_FOUND", msg);
                }
            } finally {
                try {
                    Method unload = openInv.getClass().getMethod("unload", OfflinePlayer.class);
                    unload.invoke(openInv, offline);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ex) {
            ex.printStackTrace();
            String msg = "OpenInv check failed for " + targetName + ": " + ex.getMessage();
            sender.sendMessage(ColorUtils.translate("&c" + msg));
            writeVoucherResult(reqId, "NOT_FOUND", msg);
        }
    }

    private void handlePlayerInfo(CommandSender sender, String targetName, String reqId) {
        if (reqId == null || !SAFE_REQ_ID.matcher(reqId).matches()) {
            sender.sendMessage(ColorUtils.translate("&cInvalid requestId."));
            return;
        }

        Player online = Bukkit.getPlayerExact(targetName);
        UUID immediateUuid = null;
        String immediateName = targetName;
        if (online != null) {
            immediateUuid = online.getUniqueId();
            immediateName = online.getName();
        } else {
            OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(targetName);
            if (cached != null) {
                immediateUuid = cached.getUniqueId();
                if (cached.getName() != null && !cached.getName().isEmpty()) {
                    immediateName = cached.getName();
                }
            }
        }

        final UUID initialUuid = immediateUuid;
        final String initialName = immediateName;

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String prefix = "";
            String displayName = initialName;
            try {
                LuckPerms lp = LuckPermsProvider.get();
                UUID uuid = initialUuid;
                if (uuid == null) {
                    uuid = lp.getUserManager().lookupUniqueId(targetName).join();
                }

                if (uuid != null) {
                    User lpUser = lp.getUserManager().getUser(uuid);
                    if (lpUser == null) {
                        lpUser = lp.getUserManager().loadUser(uuid).join();
                    }
                    if (lpUser != null) {
                        String rawPrefix = lpUser.getCachedData().getMetaData().getPrefix();
                        if (rawPrefix != null) {
                            prefix = rawPrefix;
                        }
                        if (lpUser.getUsername() != null && !lpUser.getUsername().isEmpty()) {
                            displayName = lpUser.getUsername();
                        }
                    }

                    String nick = lookupEssentialsNickname(uuid, displayName);
                    if (nick != null && !nick.isEmpty()) {
                        displayName = nick;
                    }
                }
            } catch (Throwable ex) {
                plugin.getLogger().warning("playerinfo lookup failed for " + targetName + ": " + ex.getMessage());
            }

            writePlayerInfoResult(reqId, prefix, displayName);
        });
    }

    private String lookupEssentialsNickname(UUID uuid, String fallbackName) {
        try {
            Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
            if (ess == null || !ess.isEnabled()) return null;
            Object user = ess.getClass().getMethod("getUser", UUID.class).invoke(ess, uuid);
            if (user == null && fallbackName != null) {
                user = ess.getClass().getMethod("getUser", String.class).invoke(ess, fallbackName);
            }
            if (user == null) return null;
            Object nickObj = user.getClass().getMethod("getNickname").invoke(user);
            if (nickObj instanceof String nick && !nick.trim().isEmpty()) {
                return nick.trim();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void writePlayerInfoResult(String reqId, String prefix, String displayName) {
        try {
            String safePrefix = prefix == null ? "" : prefix.replace("\r", "").replace("\n", "");
            String safeName = displayName == null ? "" : displayName.replace("\r", "").replace("\n", "");
            File file = new File(plugin.getDataFolder(), "playerinfo_" + reqId + ".txt");
            String payload = reqId + "\n" + safePrefix + "\n" + safeName + "\n";
            Files.writeString(file.toPath(), payload, StandardCharsets.UTF_8);
            Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
                try {
                    Files.deleteIfExists(file.toPath());
                } catch (Exception ignored) {
                }
            }, 600L);
        } catch (Exception ex) {
            plugin.getLogger().warning("Failed to write playerinfo_" + reqId + ".txt: " + ex.getMessage());
        }
    }

    private void writeVoucherResult(String reqId, String status, String detail) {
        if (reqId == null || reqId.isEmpty()) return;
        try {
            File file = new File(plugin.getDataFolder(), "voucher_result.txt");
            String line = reqId + ":" + status + ":" + detail;
            Files.writeString(file.toPath(), line, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            plugin.getLogger().warning("Failed to write voucher_result.txt: " + ex.getMessage());
        }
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
        if (inv == null) return false;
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

        // Require authentic CrazyVouchers / PerchVouchers PDC tag ("Tag_custom").
        // PDC-less display-name/lore fallback removed so /rename + /lore cannot forge vouchers.
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        for (NamespacedKey key : pdc.getKeys()) {
            if (!pdc.has(key, PersistentDataType.STRING)) continue;
            String val = pdc.get(key, PersistentDataType.STRING);
            if (val != null && val.equalsIgnoreCase("Tag_custom")) {
                return true;
            }
        }

        return false;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String[] args) {
        List<String> completions = new ArrayList<>();

        if (args.length == 1) {
            completions.add("preview");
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

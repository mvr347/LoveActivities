package dev.lovelace.loveactivities.command;

import dev.lovelace.loveactivities.LoveActivities;
import dev.lovelace.loveactivities.api.GameType;
import dev.lovelace.loveactivities.gui.SettingsGUI;
import dev.lovelace.loveactivities.util.SoundUtil;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public class PlayerActivityCommand implements CommandExecutor, TabCompleter {

    private final LoveActivities plugin;

    public PlayerActivityCommand(LoveActivities plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command is only available to players.");
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("settings")) {
            // Optional second argument: the command that opened us (e.g. a profile). It drives the Back button.
            new SettingsGUI(player, args.length > 1 ? validBackCommand(String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length))) : null).open();
            SoundUtil.playClick(player);
            return true;
        }

        String sub = args[0].toLowerCase();
        switch (sub) {
            case "disable", "dnd" -> {
                boolean newState = plugin.getSettingsManager().toggleDnd(player.getUniqueId());
                SoundUtil.playClick(player);
                plugin.getLocaleManager().send(player, newState ? "dnd_enabled" : "dnd_disabled");
            }
            case "accept" -> {
                String reqId = args.length > 1 ? args[1] : null;
                plugin.getRequestManager().acceptRequest(player, reqId);
            }
            case "decline" -> {
                String reqId = args.length > 1 ? args[1] : null;
                plugin.getRequestManager().declineRequest(player, reqId);
            }
            case "cancel" -> {
                String reqId = args.length > 1 ? args[1] : null;
                plugin.getRequestManager().cancelRequest(player, reqId);
            }
            case "tutorial", "guide", "обучение", "rules" -> {
                String gameKey = args.length > 1 ? args[1] : "durak";
                List<List<String>> pages = dev.lovelace.loveactivities.gui.TutorialRegistry.getTutorialPages(gameKey);
                GameType gt = dev.lovelace.loveactivities.gui.TutorialRegistry.getGameTypeByKey(gameKey);
                new dev.lovelace.loveactivities.gui.TutorialGUI(player, gt, pages).open();
                SoundUtil.playClick(player);
            }
            case "games", "настолки", "list" -> {
                // Routed through the Russian-named "настолки" entry rather than "boardgames"
                // itself: the latter now requires loveactivities.english (see plugin.yml), and
                // this subcommand must keep working for players without that permission too.
                player.performCommand("настолки");
            }
            case "npc" -> startWithNpc(player, args);
            case "bot", "play" -> {
                GameType type = args.length > 1 ? GameType.fromString(args[1]) : GameType.BLACKJACK;
                if (type == null) type = GameType.BLACKJACK;

                long bet = 0L;
                if (args.length > 2) {
                    try {
                        bet = Math.max(0L, Long.parseLong(args[2]));
                    } catch (NumberFormatException ignored) {}
                }
                plugin.getSessionManager().startNpcSession(player, type, bet);
            }
            default -> {
                new SettingsGUI(player, null).open();
                SoundUtil.playClick(player);
            }
        }

        return true;
    }

    /**
     * {@code /activities npc <npc key> <game>}: the "play something" button of another plugin's NPC dialog.
     * Allowed only inside the short window that dialog opens ({@code npc_play_until} metadata), so it cannot be typed
     * to start a game against an arbitrary NPC. The game is the same confirmation window as for a bound NPC, with
     * a stake limit from {@code npc.dialog-max-bet}.
     */
    private void startWithNpc(Player player, String[] args) {
        boolean allowed = player.getMetadata("npc_play_until").stream()
                .anyMatch(v -> v.asLong() > System.currentTimeMillis());
        if (!allowed || args.length < 3) return;
        GameType type = GameType.fromString(args[2]);
        var npc = dev.lovelace.lovecore.api.LoveCore.loveEssential(dev.lovelace.lovecore.api.npc.NpcProvider.class)
                .flatMap(p -> p.byKey(args[1])).orElse(null);
        if (type == null || npc == null) return;
        String name = npc.name() == null || npc.name().isBlank() ? "NPC"
                : net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().stripTags(npc.name());
        if (plugin.getSessionManager().isInGame(player.getUniqueId())
                || plugin.getRequestManager().hasActiveRequest(player.getUniqueId())) {
            SoundUtil.playError(player);
            return;
        }
        if (plugin.getLoveCoreBridge().hasDisallowedReputation(player.getUniqueId())) {
            plugin.getNpcManager().speak(player, name, "Я не играю с людьми с дурной славой. Проваливай!");
            SoundUtil.playError(player);
            return;
        }
        long maxBet = Math.max(0L, plugin.getConfig().getLong("npc.dialog-max-bet"));
        var config = new dev.lovelace.loveactivities.manager.NpcActivityConfig(
                dev.lovelace.loveactivities.manager.NpcManager.idForKey(args[1]), name, type, 0L, maxBet, true);
        config.setNpcKey(args[1]);
        SoundUtil.playChallenge(player);
        java.util.OptionalLong explicit = NpcDialogBet.parse(args);
        if (explicit.isPresent()) {
            // The calling dialog already settled the stake (0 = free game): no second confirmation window.
            long bet = NpcDialogBet.clamp(explicit.getAsLong(), maxBet, plugin.getLoveCoreBridge().getBalance(player));
            if (bet > 0 && !plugin.getLoveCoreBridge().hasBalance(player, bet)) {
                SoundUtil.playError(player);
                return;
            }
            // Same hand-off as the confirmation window: close the dialog, start on a later tick (window packet races).
            player.closeInventory();
            final var gameType = type;
            org.bukkit.Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!player.isOnline()) return;
                plugin.getSessionManager().startNpcSession(player, gameType, bet, name, config);
            }, 2L);
            return;
        }
        new dev.lovelace.loveactivities.gui.NpcConfirmationGUI(player, config).open();
    }

    /**
     * Back target passed by another plugin: a plain command label (Unicode letters allowed: Russian aliases are public) that really exists, otherwise
     * no Back button (an unknown label would only make the button print "unknown command").
     */
    /** Shape of a command label that may be used as a Back target. */
    static final java.util.regex.Pattern BACK_LABEL = java.util.regex.Pattern.compile("[\\p{L}\\p{N}_:\\-]{1,64}");

    static @Nullable String validBackCommand(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return null;
        // "label arg arg": the label must be a real command, every argument a plain token (no chaining).
        String[] parts = raw.trim().split(" +");
        if (parts.length > 4 || !BACK_LABEL.matcher(parts[0]).matches()) return null;
        for (int i = 1; i < parts.length; i++) {
            if (!BACK_LABEL.matcher(parts[i]).matches()) return null;
        }
        return org.bukkit.Bukkit.getCommandMap().getCommand(parts[0]) != null ? String.join(" ", parts) : null;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 1) {
            List<String> list = new ArrayList<>();
            // "обучение" и "настолки" - русские синонимы, которые onCommand() выше уже
            // принимает (case "tutorial", "guide", "обучение", "rules" / case "games", "настолки",
            // "list"), но раньше не предлагались в автодополнении - виден и работал только
            // английский вариант.
            for (String s : List.of("settings", "disable", "accept", "decline", "cancel", "tutorial", "обучение", "games", "настолки", "bot")) {
                if (s.startsWith(args[0].toLowerCase())) {
                    list.add(s);
                }
            }
            return list;
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("tutorial") || args[0].equalsIgnoreCase("guide") || args[0].equalsIgnoreCase("обучение"))) {
            List<String> list = new ArrayList<>();
            for (String g : List.of("durak", "poker", "war", "blackjack", "dice_poker", "dice_classic", "gwent", "rps")) {
                if (g.startsWith(args[1].toLowerCase())) {
                    list.add(g);
                }
            }
            return list;
        } else if (args.length == 2 && args[0].equalsIgnoreCase("bot")) {
            List<String> list = new ArrayList<>();
            for (GameType g : GameType.values()) {
                if (g.name().toLowerCase().startsWith(args[1].toLowerCase())) {
                    list.add(g.name().toLowerCase());
                }
            }
            return list;
        }
        return List.of();
    }
}

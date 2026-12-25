package io.github.dehahamzainc.joinshield;

import io.github.dehahamzainc.joinshield.Guard.Mode;
import io.github.dehahamzainc.joinshield.Guard.Verdict;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.IOException;
import java.net.InetAddress;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class JoinShield extends JavaPlugin implements Listener {
    private Guard guard;
    private KnownPlayers known;
    private volatile boolean turkish;
    private volatile boolean needSameAddress;
    private volatile boolean checkChat;
    private volatile Set<String> exempt = Set.of();
    private volatile int knownTicks;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        guard = new Guard(readSettings());
        known = new KnownPlayers(getDataFolder().toPath());
        try {
            if (!known.load()) addOldPlayers();
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Could not read the known players. Everyone counts as new for now.", e);
        }
        for (Player player : getServer().getOnlinePlayers()) seat(player);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::everySecond, 20, 20);
        getServer().getScheduler().runTaskTimer(this, this::everyMinute, 1200, 1200);
    }

    @Override
    public void onDisable() {
        if (known != null) save();
    }

    /** Without this, everyone would count as new right after the plugin is installed. */
    private void addOldPlayers() {
        if (needSameAddress) return;
        for (OfflinePlayer player : getServer().getOfflinePlayers()) {
            if (player.getLastSeen() - player.getFirstPlayed() > 24 * 60 * 60 * 1000L) known.add(player.getUniqueId(), null);
        }
        getLogger().info(known.size() + " old players were added to the known list.");
    }

    private Guard.Settings readSettings() {
        FileConfiguration c = getConfig();
        turkish = c.getString("language", "en").toLowerCase(Locale.ROOT).startsWith("tr");
        checkChat = c.getBoolean("chat.enabled", true);
        knownTicks = at(c, "known-player-minutes", 10) * 60 * 20;
        // Without Mojang's login check, anyone can use the name of a known player.
        needSameAddress = switch (c.getString("known-players-need-same-address", "auto").toLowerCase(Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> !getServer().getOnlineMode();
        };
        Set<String> keys = new HashSet<>();
        for (String text : c.getStringList("exempt-addresses")) {
            // Only plain addresses, so that this never asks a name server.
            if (!text.matches("[0-9a-fA-F:.]+")) {
                getLogger().warning("Not an address: " + text);
                continue;
            }
            try {
                keys.add(Guard.addressKey(InetAddress.getByName(text)));
            } catch (IOException e) {
                getLogger().warning("Not an address: " + text);
            }
        }
        exempt = Set.copyOf(keys);
        return new Guard.Settings(
                at(c, "address.joins", 6), at(c, "address.seconds", 60) * 1000L, at(c, "address.players", 4),
                at(c, "attack.new-players", 15), at(c, "attack.seconds", 10) * 1000L, at(c, "attack.calm-seconds", 60) * 1000L,
                at(c, "strict.retry-after-seconds", 3) * 1000L, at(c, "strict.retry-within-seconds", 120) * 1000L,
                at(c, "strict.new-players", 3), at(c, "strict.seconds", 10) * 1000L,
                at(c, "chat.messages", 5), at(c, "chat.seconds", 5) * 1000L,
                Math.max(2, at(c, "chat.same-text-players", 3)), at(c, "chat.same-text-seconds", 15) * 1000L);
    }

    private static int at(FileConfiguration config, String path, int standard) {
        return Math.max(1, Math.min(100_000, config.getInt(path, standard)));
    }

    private static long now() {
        return System.nanoTime() / 1_000_000;
    }

    private String text(String english, String turkishText) {
        return turkish ? turkishText : english;
    }

    // ---------------------------------------------------------------- events

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        String address = Guard.addressKey(event.getAddress());
        boolean isKnown = known.contains(event.getUniqueId(), address, needSameAddress);
        Verdict verdict = guard.login(event.getUniqueId(), event.getName(), address, isKnown, exempt.contains(address), now());
        if (verdict == Verdict.ALLOW) return;
        String reason = switch (verdict) {
            case ADDRESS_RATE -> text("You are joining too often. Please wait a minute.", "Çok sık giriş yapıyorsun. Lütfen bir dakika bekle.");
            case ADDRESS_FULL -> text("Too many players are online from your address.", "Senin adresinden çok fazla oyuncu bağlı.");
            case RETRY -> text("The server is under attack. Wait five seconds and join again.", "Sunucu saldırı altında. Beş saniye bekleyip tekrar gir.");
            default -> text("The server is under attack and busy. Please try again shortly.", "Sunucu saldırı altında ve yoğun. Lütfen birazdan tekrar dene.");
        };
        event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Component.text(reason, NamedTextColor.YELLOW));
    }

    private void remove(Player player) {
        player.kick(Component.text(text("The server is under attack. Wait five seconds and join again.", "Sunucu saldırı altında. Beş saniye bekleyip tekrar gir."), NamedTextColor.YELLOW));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!seat(player)) getServer().getScheduler().runTask(this, () -> remove(player));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        guard.left(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!checkChat) return;
        Player player = event.getPlayer();
        if (player.hasPermission("joinshield.bypass")) return;
        String address = address(player);
        boolean isKnown = address != null && known.contains(player.getUniqueId(), address, needSameAddress);
        String message = PlainTextComponentSerializer.plainText().serialize(event.originalMessage());
        if (guard.chat(player.getUniqueId(), message, isKnown, now())) return;
        event.setCancelled(true);
        player.sendMessage(Component.text(text("Your message looks like spam. Please slow down.", "Mesajın spam gibi görünüyor. Lütfen yavaşla."), NamedTextColor.YELLOW));
    }

    private static String address(Player player) {
        return player.getAddress() == null ? null : Guard.addressKey(player.getAddress().getAddress());
    }

    private boolean seat(Player player) {
        String address = address(player);
        return address == null || guard.joined(player.getUniqueId(), player.getName(), address, now());
    }

    // ---------------------------------------------------------------- timers

    private void everySecond() {
        long now = now();
        guard.clean(now);
        Boolean change = guard.change(now);
        if (change == null) return;
        if (change) {
            for (UUID id : guard.suspects(now)) {
                Player player = getServer().getPlayer(id);
                if (player != null) remove(player);
            }
        }
        String message = change
                ? text("[JoinShield] Strict mode is on. Known players can still join.", "[JoinShield] Sıkı mod açıldı. Tanınan oyuncular girebilir.")
                : text("[JoinShield] Strict mode is off. Blocked joins: ", "[JoinShield] Sıkı mod kapandı. Engellenen giriş: ") + guard.blocked();
        getServer().broadcast(Component.text(message, change ? NamedTextColor.RED : NamedTextColor.GREEN), "joinshield.alerts");
    }

    private void everyMinute() {
        for (Player player : getServer().getOnlinePlayers()) {
            String address = address(player);
            if (address != null && player.getStatistic(Statistic.PLAY_ONE_MINUTE) >= knownTicks) known.add(player.getUniqueId(), address);
        }
        getServer().getScheduler().runTaskAsynchronously(this, this::save);
    }

    private void save() {
        try {
            known.save();
        } catch (IOException e) {
            getLogger().log(Level.WARNING, "Could not save the known players.", e);
        }
    }

    // ---------------------------------------------------------------- command

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String action = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "status" -> { }
            case "on" -> guard.mode(Mode.ON);
            case "off" -> guard.mode(Mode.OFF);
            case "auto" -> guard.mode(Mode.AUTO);
            case "reload" -> {
                reloadConfig();
                guard.settings(readSettings());
            }
            default -> {
                return false;
            }
        }
        String strict = guard.strict(now()) ? text("on", "açık") : text("off", "kapalı");
        String mode = guard.mode().name().toLowerCase(Locale.ROOT);
        sender.sendMessage(Component.text(turkish
                ? "JoinShield: sıkı mod " + strict + " (ayar: " + mode + "), engellenen giriş " + guard.blocked() + ", tanınan oyuncu " + known.size()
                : "JoinShield: strict mode " + strict + " (setting: " + mode + "), blocked joins " + guard.blocked() + ", known players " + known.size()));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length != 1) return List.of();
        return Stream.of("status", "auto", "on", "off", "reload").filter(a -> a.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
    }
}

package io.github.dehahamzainc.joinshield;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Decides who may join and which messages are spam. It knows nothing about Paper, so it can be tested alone.
 * Logins and chat arrive on several threads, so every public method is synchronized.
 */
final class Guard {
    enum Verdict { ALLOW, ADDRESS_RATE, ADDRESS_FULL, RETRY, BUSY }

    enum Mode { AUTO, ON, OFF }

    /** All times are in milliseconds. */
    record Settings(
            int addressJoins, long addressSpan, int addressPlayers,
            int attackJoins, long attackSpan, long calm,
            long retryAfter, long retryWithin, int newPlayers, long newPlayersSpan,
            int chatMessages, long chatSpan, int sameTextPlayers, long sameTextSpan) {
    }

    /** An attacker can use endless names and addresses, so nothing here may grow without a limit. */
    private static final int MAX_ENTRIES = 20_000;
    private static final long SEAT_WAIT = 30_000;
    private static final int SAME_TEXT_LENGTH = 12;

    @SuppressWarnings("serial")
    private static final class Limited<K, V> extends LinkedHashMap<K, V> {
        @Override
        protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
            return size() > MAX_ENTRIES;
        }
    }

    /** Remembers when something happened, but never more times than the limit needs. */
    private static final class Window {
        private final ArrayDeque<Long> times = new ArrayDeque<>();

        int count(long now, long span) {
            while (!times.isEmpty() && now - times.peekFirst() >= span) times.pollFirst();
            return times.size();
        }

        /** Adds one event and tells whether there are now more than the limit. */
        boolean exceeds(int limit, long now, long span) {
            count(now, span);
            times.addLast(now);
            if (times.size() <= limit) return false;
            while (times.size() > limit + 1) times.pollFirst();
            return true;
        }
    }

    private record Seat(String name, String address, boolean known, long since, boolean joined) {
    }

    private Settings settings;
    private Mode mode = Mode.AUTO;
    private long attackUntil = Long.MIN_VALUE;
    private boolean announced;
    private int blocked;

    private final Window attempts = new Window();
    private final Window admitted = new Window();
    private final Map<String, Window> addresses = new Limited<>();
    private final Map<String, Long> firstTries = new Limited<>();
    private final Map<UUID, Seat> seats = new HashMap<>();
    private final Map<UUID, Long> removed = new Limited<>();
    private final Map<UUID, Window> chat = new Limited<>();
    private final Map<String, Map<UUID, Long>> sameText = new Limited<>();

    Guard(Settings settings) {
        this.settings = settings;
    }

    synchronized void settings(Settings settings) {
        this.settings = settings;
    }

    synchronized void mode(Mode mode) {
        this.mode = mode;
        if (mode != Mode.AUTO) attackUntil = Long.MIN_VALUE;
    }

    synchronized Mode mode() {
        return mode;
    }

    synchronized boolean strict(long now) {
        return mode == Mode.ON || (mode == Mode.AUTO && now < attackUntil);
    }

    synchronized int blocked() {
        return blocked;
    }

    /** Returns TRUE when strict mode has just started, FALSE when it has just ended and null when nothing changed. */
    synchronized Boolean change(long now) {
        boolean strict = strict(now);
        if (strict == announced) return null;
        announced = strict;
        return strict;
    }

    /** One home usually gets a whole IPv6 /64 network, so all its addresses count as one. */
    static String addressKey(InetAddress address) {
        if (!(address instanceof Inet6Address)) return address.getHostAddress();
        StringBuilder key = new StringBuilder("v6:");
        for (int i = 0; i < 8; i++) key.append(String.format("%02x", address.getAddress()[i]));
        return key.toString();
    }

    /**
     * @param known  the player has spent enough time on this server before
     * @param exempt the address belongs to a proxy or to the owner, so address limits do not apply
     */
    synchronized Verdict login(UUID id, String name, String address, boolean known, boolean exempt, long now) {
        Verdict verdict = decide(id, name, address, known, exempt, now);
        if (verdict == Verdict.ALLOW) {
            removed.remove(id);
            seats.put(id, new Seat(name, address, known, now, false));
        } else {
            blocked++;
        }
        return verdict;
    }

    private Verdict decide(UUID id, String name, String address, boolean known, boolean exempt, long now) {
        if (!exempt) {
            Window window = addresses.computeIfAbsent(address, a -> new Window());
            if (window.exceeds(settings.addressJoins, now, settings.addressSpan)) return Verdict.ADDRESS_RATE;
        }
        // One address cannot start strict mode alone, because attempts above its own limit are not counted here.
        if (!known && mode == Mode.AUTO) {
            boolean attack = attempts.exceeds(settings.attackJoins, now, settings.attackSpan);
            if (attack) {
                if (now >= attackUntil) blocked = 0;
                attackUntil = now + settings.calm;
            }
        }
        if (!exempt && seatsTaken(id, address, now) >= settings.addressPlayers) return Verdict.ADDRESS_FULL;
        if (known || !strict(now)) return Verdict.ALLOW;

        // Simple bots do not come back. The ones that do still have to share a few places.
        String key = name.toLowerCase(Locale.ROOT) + '|' + address;
        Long first = firstTries.get(key);
        if (first == null || now - first > settings.retryWithin) {
            firstTries.remove(key);
            firstTries.put(key, now);
            return Verdict.RETRY;
        }
        if (now - first < settings.retryAfter) return Verdict.RETRY;
        if (admitted.count(now, settings.newPlayersSpan) >= settings.newPlayers) return Verdict.BUSY;
        admitted.exceeds(settings.newPlayers, now, settings.newPlayersSpan);
        firstTries.remove(key);
        return Verdict.ALLOW;
    }

    private int seatsTaken(UUID id, String address, long now) {
        seats.values().removeIf(seat -> !seat.joined && now - seat.since > SEAT_WAIT);
        int taken = 0;
        for (Map.Entry<UUID, Seat> seat : seats.entrySet()) {
            if (!seat.getKey().equals(id) && seat.getValue().address.equals(address)) taken++;
        }
        return taken;
    }

    /** Returns false when the player was let in just before an attack was noticed and must leave again. */
    synchronized boolean joined(UUID id, String name, String address, long now) {
        if (removed.remove(id) != null) return false;
        Seat seat = seats.get(id);
        // Players who were online before the plugin started have no seat yet. They are not suspects.
        seats.put(id, seat == null ? new Seat(name, address, true, now, true) : new Seat(name, address, seat.known, seat.since, true));
        return true;
    }

    /**
     * The first bots get in before an attack is noticed. This returns the new players from those seconds.
     * Real players among them can come back like every other new player.
     */
    synchronized Set<UUID> suspects(long now) {
        Set<UUID> online = new HashSet<>();
        if (mode != Mode.AUTO || !strict(now)) return online;
        seats.entrySet().removeIf(entry -> {
            Seat seat = entry.getValue();
            if (seat.known || now - seat.since > settings.attackSpan + 2000) return false;
            firstTries.put(seat.name.toLowerCase(Locale.ROOT) + '|' + seat.address, now);
            if (seat.joined) online.add(entry.getKey());
            else removed.put(entry.getKey(), now);
            blocked++;
            return true;
        });
        return online;
    }

    synchronized void left(UUID id) {
        seats.remove(id);
        chat.remove(id);
    }

    /** Returns false when the message looks like spam. Only new players are checked. */
    synchronized boolean chat(UUID id, String message, boolean known, long now) {
        if (known) return true;
        if (chat.computeIfAbsent(id, i -> new Window()).exceeds(settings.chatMessages, now, settings.chatSpan)) return false;

        // Bots add numbers and symbols to make equal messages look different.
        String text = message.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}]", "");
        if (text.length() < SAME_TEXT_LENGTH) return true;
        Map<UUID, Long> senders = sameText.computeIfAbsent(text, t -> new HashMap<>());
        senders.values().removeIf(time -> now - time >= settings.sameTextSpan);
        senders.put(id, now);
        return senders.size() < settings.sameTextPlayers;
    }

    /** Forgets old data. Called about once a second. */
    synchronized void clean(long now) {
        addresses.values().removeIf(window -> window.count(now, settings.addressSpan) == 0);
        firstTries.values().removeIf(first -> now - first > settings.retryWithin);
        removed.values().removeIf(time -> now - time > SEAT_WAIT);
        chat.values().removeIf(window -> window.count(now, settings.chatSpan) == 0);
        sameText.values().removeIf(senders -> {
            senders.values().removeIf(time -> now - time >= settings.sameTextSpan);
            return senders.isEmpty();
        });
    }

    synchronized int remembered() {
        Set<Object> all = new HashSet<>(addresses.keySet());
        all.addAll(firstTries.keySet());
        return all.size();
    }
}

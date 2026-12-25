package io.github.dehahamzainc.joinshield;

import io.github.dehahamzainc.joinshield.Guard.Mode;
import io.github.dehahamzainc.joinshield.Guard.Verdict;
import java.net.InetAddress;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/** Plain Java tests with a pretend clock. They need no server and no test library. */
public final class GuardTest {
    static final Guard.Settings SETTINGS = new Guard.Settings(
            6, 60_000, 4, 15, 10_000, 60_000, 3_000, 120_000, 3, 10_000, 5, 5_000, 3, 15_000);
    static int checks;

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes());
    }

    static Verdict join(Guard guard, String name, String address, long now) {
        return guard.login(id(name), name, address, false, false, now);
    }

    static Guard attacked() {
        Guard guard = new Guard(SETTINGS);
        for (int i = 0; i < 20; i++) join(guard, "bot" + i, "10.0.0." + i, 1000 + i);
        check(guard.strict(1100), "20 new players in a moment start strict mode");
        return guard;
    }

    public static void main(String[] args) throws Exception {
        // Ordinary evening: one new player every two seconds.
        Guard guard = new Guard(SETTINGS);
        for (int i = 0; i < 100; i++) check(join(guard, "p" + i, "10.0.1." + i, i * 2000L) == Verdict.ALLOW, "ordinary player");
        check(!guard.strict(200_000), "ordinary joins do not start strict mode");

        // A restart brings many known players back at once.
        guard = new Guard(SETTINGS);
        for (int i = 0; i < 200; i++) check(guard.login(id("k" + i), "k" + i, "10.1.0." + i, true, false, i) == Verdict.ALLOW, "known player after restart");
        check(!guard.strict(300), "known players do not start strict mode");

        // One address.
        guard = new Guard(SETTINGS);
        for (int i = 0; i < 6; i++) check(join(guard, "same", "10.0.0.1", i) == Verdict.ALLOW, "a few reconnects are fine");
        check(join(guard, "same", "10.0.0.1", 10) == Verdict.ADDRESS_RATE, "too many reconnects");
        for (int i = 0; i < 1000; i++) join(guard, "x" + i, "10.0.0.1", 20 + i);
        check(!guard.strict(1100), "one address cannot start strict mode");
        check(join(guard, "same", "10.0.0.1", 70_000) == Verdict.ALLOW, "the address may try again later");

        guard = new Guard(SETTINGS);
        for (int i = 0; i < 4; i++) check(join(guard, "home" + i, "10.0.0.2", i) == Verdict.ALLOW, "four players share a home");
        check(join(guard, "home4", "10.0.0.2", 5) == Verdict.ADDRESS_FULL, "the fifth does not fit");
        guard.joined(id("home0"), "home0", "10.0.0.2", 6);
        guard.left(id("home0"));
        check(join(guard, "home4", "10.0.0.2", 7) == Verdict.ALLOW, "a free place can be used");
        for (int i = 0; i < 50; i++) check(guard.login(id("e" + i), "e" + i, "127.0.0.1", true, true, i) == Verdict.ALLOW, "exempt address");

        // Attack.
        guard = attacked();
        check(guard.login(id("old"), "old", "10.9.0.1", true, false, 1200) == Verdict.ALLOW, "known players join during an attack");
        check(join(guard, "new", "10.9.0.2", 1200) == Verdict.RETRY, "new players must come back");
        check(join(guard, "new", "10.9.0.2", 2000) == Verdict.RETRY, "but not at once");
        check(join(guard, "new", "10.9.0.3", 6000) == Verdict.RETRY, "and from the same address");
        check(join(guard, "NEW", "10.9.0.2", 6000) == Verdict.ALLOW, "then they are in");
        check(guard.strict(61_000), "strict mode stays for a while");
        check(!guard.strict(70_000), "and ends by itself");

        // The first bots got in before the attack was noticed.
        guard = new Guard(SETTINGS);
        guard.login(id("old"), "old", "10.9.0.1", true, false, 900);
        join(guard, "early", "10.9.0.8", -20_000);
        guard.joined(id("early"), "early", "10.9.0.8", -19_000);
        guard.joined(id("before"), "before", "10.9.0.9", 950);
        for (int i = 0; i < 20; i++) {
            if (join(guard, "bot" + i, "10.0.0." + i, 1000 + i) == Verdict.ALLOW && i % 2 == 0) guard.joined(id("bot" + i), "bot" + i, "10.0.0." + i, 1050);
        }
        java.util.Set<UUID> out = guard.suspects(1100);
        check(out.size() == 8 && out.contains(id("bot0")), "new players who are online must leave, but got " + out.size());
        check(!out.contains(id("old")) && !out.contains(id("early")) && !out.contains(id("before")), "others stay");
        check(!guard.joined(id("bot1"), "bot1", "10.0.0.1", 1200), "a bot that is still loading must leave too");
        check(guard.joined(id("old"), "old", "10.9.0.1", 1200), "a known player who is still loading stays");
        check(join(guard, "bot0", "10.0.0.0", 6500) == Verdict.ALLOW && guard.joined(id("bot0"), "bot0", "10.0.0.0", 6600), "a real player can come back");

        // Smart bots that come back every five seconds for two minutes.
        guard = attacked();
        Map<Verdict, Integer> seen = new EnumMap<>(Verdict.class);
        for (long now = 2000; now < 122_000; now += 5000) {
            for (int i = 0; i < 300; i++) seen.merge(join(guard, "smart" + i, "10." + (i % 250) + ".7." + i, now), 1, Integer::sum);
        }
        check(seen.get(Verdict.ALLOW) <= 39, "at most three smart bots in ten seconds, but got " + seen);

        // Announcements.
        guard = attacked();
        check(Boolean.TRUE.equals(guard.change(1100)) && guard.change(1101) == null, "the start is announced once");
        check(Boolean.FALSE.equals(guard.change(90_000)) && guard.change(90_001) == null, "the end is announced once");
        guard.mode(Mode.ON);
        check(guard.strict(500_000), "strict mode can be forced");
        guard.mode(Mode.OFF);
        for (int i = 0; i < 40; i++) join(guard, "off" + i, "10.3.0." + i, 500_000);
        check(!guard.strict(500_001), "and turned off");

        // Chat.
        guard = new Guard(SETTINGS);
        for (int i = 0; i < 5; i++) check(guard.chat(id("a"), "selam " + i, false, i), "a few messages are fine");
        check(!guard.chat(id("a"), "selam", false, 6), "too many messages");
        for (int i = 0; i < 50; i++) check(guard.chat(id("k"), "hello everyone, join my shop", true, i), "known players are not checked");
        guard = new Guard(SETTINGS);
        for (int i = 0; i < 10; i++) check(guard.chat(id("s" + i), "Selam!", false, i), "short greetings are fine");
        check(guard.chat(id("b1"), "Join play.example.invalid now 1", false, 1), "first");
        check(guard.chat(id("b2"), "join PLAY.example.invalid now 22", false, 2), "second");
        check(!guard.chat(id("b3"), "join play example invalid now!!! 3", false, 3), "the third equal message is spam");

        // Memory.
        guard = new Guard(SETTINGS);
        for (int i = 0; i < 200_000; i++) join(guard, "m" + i, "a" + i, 1000);
        check(guard.remembered() <= 40_000, "memory is limited");
        guard.clean(1_000_000);
        check(guard.remembered() == 0, "old data is forgotten");

        check(Guard.addressKey(InetAddress.getByName("2001:db8:1:2::1")).equals(Guard.addressKey(InetAddress.getByName("2001:db8:1:2:ffff::9"))), "same IPv6 home");
        check(!Guard.addressKey(InetAddress.getByName("2001:db8:1:2::1")).equals(Guard.addressKey(InetAddress.getByName("2001:db8:1:3::1"))), "other IPv6 home");
        System.out.println(checks + " checks passed");
    }
}

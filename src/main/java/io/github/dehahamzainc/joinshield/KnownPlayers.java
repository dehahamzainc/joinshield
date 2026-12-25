package io.github.dehahamzainc.joinshield;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Players who have spent enough time here. Addresses are only kept as salted codes, never as they are. */
final class KnownPlayers {
    private final Path file;
    private final Path saltFile;
    private final Map<UUID, String> players = new ConcurrentHashMap<>();
    private byte[] salt;
    private volatile boolean changed;

    KnownPlayers(Path folder) {
        file = folder.resolve("known-players.txt");
        saltFile = folder.resolve("salt.bin");
    }

    /** Returns false when there was no list yet. */
    boolean load() throws IOException {
        Files.createDirectories(file.getParent());
        if (Files.exists(saltFile)) {
            salt = Files.readAllBytes(saltFile);
        }
        if (salt == null || salt.length < 16) {
            salt = new byte[32];
            new SecureRandom().nextBytes(salt);
            Files.write(saltFile, salt);
        }
        if (!Files.exists(file)) return false;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] parts = line.trim().split(",", 2);
            try {
                players.put(UUID.fromString(parts[0]), parts.length > 1 ? parts[1] : "");
            } catch (IllegalArgumentException ignored) {
                // A damaged line only means that this player counts as new.
            }
        }
        return true;
    }

    boolean contains(UUID id, String address, boolean needSameAddress) {
        String saved = players.get(id);
        return saved != null && (!needSameAddress || saved.equals(code(address)));
    }

    void add(UUID id, String address) {
        String code = address == null ? "" : code(address);
        if (!code.equals(players.put(id, code))) changed = true;
    }

    int size() {
        return players.size();
    }

    /** Writes to a second file first, so a crash cannot leave half a list. */
    synchronized void save() throws IOException {
        if (!changed) return;
        changed = false;
        List<String> lines = new ArrayList<>();
        players.forEach((id, code) -> lines.add(code.isEmpty() ? id.toString() : id + "," + code));
        Path next = file.resolveSibling("known-players.tmp");
        try {
            Files.write(next, lines, StandardCharsets.UTF_8);
            Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            changed = true;
            throw e;
        }
    }

    private String code(String address) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(salt, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(address.getBytes(StandardCharsets.UTF_8)), 0, 12);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}

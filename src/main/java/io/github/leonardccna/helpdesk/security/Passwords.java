package io.github.leonardccna.helpdesk.security;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;

/**
 * Password hashing with PBKDF2-HMAC-SHA256, built into the JDK. A stored hash looks like
 * {@code pbkdf2-sha256$600000$<salt>$<hash>}, so the iteration count can be raised later and old hashes still
 * check (and get upgraded at the next login).
 */
public final class Passwords {
    /** OWASP's 2023 recommendation for PBKDF2-HMAC-SHA256. */
    public static final int DEFAULT_ITERATIONS = 600_000;
    public static final int MIN_LENGTH = 12;

    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final String PREFIX = "pbkdf2-sha256";
    private static final int SALT_BYTES = 16;
    private static final int HASH_BITS = 256;
    private static final Set<String> COMMON = Set.of(
            "password1234", "123456789012", "qwertyuiop12", "passwordpassword", "letmein12345", "welcome12345",
            "iloveyou1234", "administrator", "changeme1234", "nairobi12345", "kenya1234567", "safaricom123");

    private final int iterations;
    private final SecureRandom random = new SecureRandom();

    public Passwords(int iterations) {
        this.iterations = iterations;
    }

    public Passwords() {
        this(DEFAULT_ITERATIONS);
    }

    public String hash(String password) {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        byte[] hash = derive(password, salt, iterations);
        Base64.Encoder b64 = Base64.getEncoder().withoutPadding();
        return PREFIX + "$" + iterations + "$" + b64.encodeToString(salt) + "$" + b64.encodeToString(hash);
    }

    public boolean matches(String password, String stored) {
        String[] parts = stored == null ? new String[0] : stored.split("\\$");
        if (parts.length != 4 || !parts[0].equals(PREFIX)) {
            return false;
        }
        try {
            int n = Integer.parseInt(parts[1]);
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            return MessageDigest.isEqual(derive(password, salt, n), expected);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** True when a hash was made with fewer iterations than this instance uses, so it should be redone. */
    public boolean needsRehash(String stored) {
        String[] parts = stored.split("\\$");
        try {
            return parts.length != 4 || Integer.parseInt(parts[1]) < iterations;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    /**
     * Runs the hash once against a fixed salt, so a login for an email that doesn't exist takes as long as one
     * that does. Otherwise the response time would reveal which emails have accounts.
     */
    public void burn(String password) {
        derive(password == null ? "" : password, new byte[SALT_BYTES], iterations);
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, HASH_BITS);
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2 isn't available in this JDK", e);
        } finally {
            spec.clearPassword();
        }
    }

    /** Why a new password isn't acceptable, or null if it is. */
    public static String problem(String password, String email) {
        if (password == null || password.length() < MIN_LENGTH) {
            return "Use at least " + MIN_LENGTH + " characters. A short sentence is easier to remember.";
        }
        if (password.length() > 200) {
            return "Use at most 200 characters.";
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (COMMON.contains(lower)) {
            return "That password is on lists attackers try first. Choose another.";
        }
        if (email != null && !email.isBlank()) {
            String name = email.toLowerCase(Locale.ROOT).split("@")[0];
            if (lower.contains(email.toLowerCase(Locale.ROOT)) || (name.length() >= 4 && lower.contains(name))) {
                return "Don't use your email address in your password.";
            }
        }
        if (password.chars().distinct().count() < 5) {
            return "That password repeats too few characters. Choose another.";
        }
        return null;
    }

    /** A random temporary password for a new account or a reset; the user must change it at first login. */
    public String temporary() {
        String alphabet = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ23456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 16; i++) {
            if (i > 0 && i % 4 == 0) {
                sb.append('-');
            }
            sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return sb.toString();
    }
}

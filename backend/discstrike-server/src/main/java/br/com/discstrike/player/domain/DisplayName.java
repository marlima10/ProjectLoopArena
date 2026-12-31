package br.com.discstrike.player.domain;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Public name of a player: up to 32 letters, digits, spaces and a few separators. "@" is refused to keep e-mails out. */
public record DisplayName(String value) {

    public static final int MAX_LENGTH = 32;
    private static final Pattern ALLOWED = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} ._'-]*");

    public DisplayName {
        if (value == null) {
            throw new InvalidDisplayNameException();
        }
        value = Normalizer.normalize(value, Normalizer.Form.NFC).strip();
        if (value.codePointCount(0, value.length()) > MAX_LENGTH || !ALLOWED.matcher(value).matches()) {
            throw new InvalidDisplayNameException();
        }
    }

    public static boolean isValid(String value) {
        try {
            return !new DisplayName(value).value().isEmpty();
        } catch (InvalidDisplayNameException _) {
            return false;
        }
    }
}

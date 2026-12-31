package br.com.discstrike.lobby.domain;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Up to 60 letters, digits, spaces and punctuation; control and invisible characters are refused. */
public record RoomName(String value) {

    public static final int MAX_LENGTH = 60;
    private static final Pattern ALLOWED = Pattern.compile("[\\p{L}\\p{M}\\p{N}\\p{P} ]+");

    public RoomName {
        if (value == null) {
            throw new RoomRefusedException(RoomRefusal.INVALID_NAME);
        }
        value = Normalizer.normalize(value, Normalizer.Form.NFC).strip();
        if (value.codePointCount(0, value.length()) > MAX_LENGTH || !ALLOWED.matcher(value).matches()) {
            throw new RoomRefusedException(RoomRefusal.INVALID_NAME);
        }
    }
}

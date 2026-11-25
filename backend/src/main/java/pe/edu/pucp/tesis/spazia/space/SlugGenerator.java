package pe.edu.pucp.tesis.spazia.space;

import java.security.SecureRandom;

/**
 * Genera el identificador público opaco de un espacio: 10 caracteres base32 en minúscula.
 * No deriva del nombre ni del id (SPEC-006 R6); la unicidad la garantiza uq_space_slug y el servicio reintenta ante colisión.
 */
public final class SlugGenerator {

    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz234567";
    private static final int LENGTH = 10;

    private final SecureRandom random;

    public SlugGenerator() {
        this(new SecureRandom());
    }

    SlugGenerator(SecureRandom random) {
        this.random = random;
    }

    public String next() {
        char[] out = new char[LENGTH];
        for (int i = 0; i < LENGTH; i++) {
            out[i] = ALPHABET.charAt(random.nextInt(ALPHABET.length()));
        }
        return new String(out);
    }
}

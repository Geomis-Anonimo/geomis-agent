package com.geomis.usuarios;

import java.util.Arrays;

/** Leitura de ALLOWED_EMAILS (os admins). */
public final class Admins {
    private Admins() {}

    /** O 1º e-mail da lista, normalizado; null se vazia. É o dono dos dados de antes do multiusuário e do WhatsApp principal. */
    public static String primeiro(String allowedEmails) {
        if (allowedEmails == null) return null;
        return Arrays.stream(allowedEmails.split(","))
                .map(s -> s.trim().toLowerCase())
                .filter(s -> !s.isEmpty())
                .findFirst().orElse(null);
    }
}

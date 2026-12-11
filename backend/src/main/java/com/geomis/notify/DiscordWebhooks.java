package com.geomis.notify;

import java.net.URI;

/** Webhook do Discord: só https://discord.com/api/webhooks/<id>/<token> (ou discordapp.com). */
public final class DiscordWebhooks {
    private DiscordWebhooks() {}

    public static boolean valid(String url) {
        if (url == null || url.length() > 300) return false;
        try {
            URI u = URI.create(url.trim());
            String h = u.getHost() == null ? "" : u.getHost().toLowerCase();
            return "https".equals(u.getScheme()) && u.getRawUserInfo() == null && u.getPort() == -1
                    && (h.equals("discord.com") || h.equals("discordapp.com") || h.equals("ptb.discord.com")
                        || h.equals("canary.discord.com"))
                    && u.getRawPath() != null && u.getRawPath().matches("^/api/webhooks/\\d{5,25}/[A-Za-z0-9_-]{20,120}$")
                    && u.getRawQuery() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Discord aceita até 2000 caracteres por mensagem. */
    public static String fit(String text) {
        return text.length() <= 1990 ? text : text.substring(0, 1989) + "…";
    }
}

import "server-only";

/** Configuração lida do ambiente no servidor (nunca vai para o navegador inteira). */
export const PANEL_ORIGIN = process.env.PANEL_ORIGIN ?? "http://localhost:3000";
export const SITES_DOMAIN = process.env.SITES_DOMAIN ?? "";
export const SITES_SCHEME = process.env.SITES_SCHEME ?? (PANEL_ORIGIN.startsWith("https") ? "https" : "http");

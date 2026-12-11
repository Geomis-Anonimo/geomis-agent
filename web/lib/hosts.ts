/**
 * Decide se a requisição é para o painel ou para um site. Sem dependências: testável isolado.
 *  PANEL_ORIGIN  ex.: https://geomis-agent.geomis-technologies.tech  (local: http://localhost:3000)
 *  SITES_DOMAIN  ex.: geomis-technologies.tech                       (local: localhost:3000)
 * site-vendas.geomis-technologies.tech -> site "site-vendas".
 */
export const SITE_LABEL = /^[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?$/;

export type HostKind = { kind: "panel" } | { kind: "site"; slug: string };

export function classifyHost(rawHost: string | null, panelOrigin: string, sitesDomain: string): HostKind {
  const host = (rawHost ?? "").toLowerCase().trim();
  if (!host || !sitesDomain) return { kind: "panel" };
  let panelHost = "";
  try {
    panelHost = new URL(panelOrigin).host.toLowerCase();
  } catch {
    panelHost = "";
  }
  if (host === panelHost) return { kind: "panel" };
  const suffix = "." + sitesDomain.toLowerCase();
  if (!host.endsWith(suffix)) return { kind: "panel" };
  const label = host.slice(0, -suffix.length);
  if (!SITE_LABEL.test(label)) return { kind: "panel" }; // só um nível: a.b.dominio não é site
  return { kind: "site", slug: label };
}

export function siteOrigin(slug: string, sitesDomain: string, scheme: string): string {
  return `${scheme}://${slug}.${sitesDomain}`;
}

/** Destino de redirecionamento dentro do site: só caminho absoluto local, sem "//" nem esquema. */
export function safeReturnPath(v: string | null | undefined): string {
  if (!v || !v.startsWith("/") || v.startsWith("//") || v.includes("\\") || v.length > 300) return "/";
  if (/[\u0000-\u001f]/.test(v)) return "/";
  return v;
}

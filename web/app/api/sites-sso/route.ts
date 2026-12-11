import { NextResponse } from "next/server";
import { backendFetch } from "@/lib/backend";
import { SITES_DOMAIN, SITES_SCHEME } from "@/lib/config";
import { SITE_LABEL, safeReturnPath, siteOrigin } from "@/lib/hosts";
import { getToken } from "@/lib/session";

/**
 * Entrada num site com acesso "login": o site manda o visitante para cá (domínio do painel).
 * Se o dono está logado, gera um código de 60 s e volta para o site, que troca o código por um cookie
 * só daquele subdomínio. O cookie do painel nunca sai do domínio do painel.
 */
export async function GET(req: Request) {
  const url = new URL(req.url);
  const slug = url.searchParams.get("site") ?? "";
  const volta = safeReturnPath(url.searchParams.get("volta"));
  if (!SITE_LABEL.test(slug) || !SITES_DOMAIN) return new NextResponse("Site inválido", { status: 400 });

  const token = await getToken();
  if (!token) return NextResponse.redirect(new URL("/login", url), 303);

  const res = await backendFetch(`/api/sites/${slug}/sso-code`, { method: "POST", token });
  if (!res.ok) return new NextResponse("Site não encontrado", { status: 404 });
  const { code } = (await res.json()) as { code: string };
  const target = new URL("/__geomis/sso", siteOrigin(slug, SITES_DOMAIN, SITES_SCHEME));
  target.searchParams.set("code", code);
  target.searchParams.set("volta", volta);
  return NextResponse.redirect(target.toString(), 303);
}

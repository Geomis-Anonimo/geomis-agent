import { NextResponse } from "next/server";
import { backendFetch } from "@/lib/backend";
import { PANEL_ORIGIN, SITES_DOMAIN, SITES_SCHEME } from "@/lib/config";
import { SITE_LABEL, safeReturnPath, siteOrigin } from "@/lib/hosts";
import { notFoundPage, passwordPage } from "@/lib/sitePages";

/**
 * Servidor dos sites estáticos (um subdomínio por site). O proxy.ts reescreve
 * site-vendas.dominio/qualquer/coisa para cá. Só chega aqui vindo de um subdomínio de site.
 * Conteúdo sempre do backend; acesso (público/senha/login) decidido pelo backend.
 */
const COOKIE = "gs_site";
const SEGMENT = /^[A-Za-z0-9._-]{1,80}$/;

type Ctx = { params: Promise<{ slug: string; path?: string[] }> };
type Resolved = { status: "OK" | "NOT_FOUND" | "NEED_PASSWORD" | "NEED_LOGIN"; titulo?: string; contentType?: string; content?: string };

function siteHeaders(extra: Record<string, string> = {}): Record<string, string> {
  return {
    "Content-Security-Policy": [
      "default-src 'self' https: data: blob:",
      "script-src 'self' 'unsafe-inline' 'unsafe-eval' https:",
      "style-src 'self' 'unsafe-inline' https:",
      "img-src 'self' https: data: blob:",
      "font-src 'self' https: data:",
      "connect-src 'self' https:",
      "object-src 'none'",
      "base-uri 'self'",
      "form-action 'self'",
      `frame-ancestors 'self' ${PANEL_ORIGIN}`,
    ].join("; "),
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "strict-origin-when-cross-origin",
    "Cache-Control": "no-cache",
    "X-Robots-Tag": "noindex",
    ...extra,
  };
}

function html(body: string, status: number): NextResponse {
  return new NextResponse(body, { status, headers: siteHeaders({ "Content-Type": "text/html; charset=utf-8" }) });
}

function cookieFor(token: string, maxAge: number) {
  return { name: COOKIE, value: token, httpOnly: true, secure: SITES_SCHEME === "https", sameSite: "lax" as const, path: "/", maxAge };
}

function readCookie(req: Request): string | undefined {
  const raw = req.headers.get("cookie") ?? "";
  for (const part of raw.split(";")) {
    const [k, ...v] = part.trim().split("=");
    if (k === COOKIE) return v.join("=").slice(0, 300);
  }
  return undefined;
}

async function parse(ctx: Ctx): Promise<{ slug: string; path: string } | null> {
  const { slug, path = [] } = await ctx.params;
  if (!SITE_LABEL.test(slug) || !SITES_DOMAIN) return null;
  if (path.length > 6 || !path.every((s) => SEGMENT.test(s) && s !== "." && s !== "..")) return null;
  return { slug, path: "/" + path.join("/") };
}

export async function GET(req: Request, ctx: Ctx) {
  const p = await parse(ctx);
  if (!p) return html(notFoundPage(), 404);
  const url = new URL(req.url);
  const origin = siteOrigin(p.slug, SITES_DOMAIN, SITES_SCHEME);

  // Volta do painel com código de uso único (acesso "login")
  if (p.path === "/__geomis/sso") {
    const code = url.searchParams.get("code") ?? "";
    const volta = safeReturnPath(url.searchParams.get("volta"));
    const res = await backendFetch("/sites-serve/sso", { method: "POST", body: JSON.stringify({ slug: p.slug, code }) });
    const data = (await res.json().catch(() => ({}))) as { ok?: boolean; token?: string };
    if (!data.ok || !data.token) return html(notFoundPage(), 403);
    const out = NextResponse.redirect(origin + volta, 303);
    out.cookies.set(cookieFor(data.token, 7 * 24 * 3600));
    return out;
  }
  if (p.path === "/__geomis/sair") {
    const out = NextResponse.redirect(origin + "/", 303);
    out.cookies.set(cookieFor("", 0));
    return out;
  }

  let resolved: Resolved;
  try {
    const res = await backendFetch("/sites-serve/resolve", {
      method: "POST",
      body: JSON.stringify({ slug: p.slug, path: p.path, token: readCookie(req) }),
    });
    resolved = (await res.json()) as Resolved;
  } catch {
    return html(notFoundPage(), 502);
  }

  switch (resolved.status) {
    case "OK":
      return new NextResponse(resolved.content ?? "", {
        status: 200,
        headers: siteHeaders({ "Content-Type": resolved.contentType ?? "text/plain; charset=utf-8" }),
      });
    case "NEED_PASSWORD":
      return html(passwordPage(resolved.titulo ?? p.slug, p.path), 401);
    case "NEED_LOGIN": {
      const sso = new URL("/api/sites-sso", PANEL_ORIGIN);
      sso.searchParams.set("site", p.slug);
      sso.searchParams.set("volta", p.path);
      return NextResponse.redirect(sso.toString(), 303);
    }
    default:
      return html(notFoundPage(), 404);
  }
}

export async function POST(req: Request, ctx: Ctx) {
  const p = await parse(ctx);
  if (!p || p.path !== "/__geomis/senha") return html(notFoundPage(), 404);
  const origin = siteOrigin(p.slug, SITES_DOMAIN, SITES_SCHEME);
  if (req.headers.get("origin") !== origin) return html(notFoundPage(), 403); // CSRF

  const text = await req.text();
  if (text.length > 2000) return html(notFoundPage(), 413);
  const form = new URLSearchParams(text);
  const senha = form.get("senha") ?? "";
  const volta = safeReturnPath(form.get("volta"));

  const res = await backendFetch("/sites-serve/password", { method: "POST", body: JSON.stringify({ slug: p.slug, senha }) });
  if (res.status === 429) return html(passwordPage(p.slug, volta, "Muitas tentativas. Tente de novo mais tarde."), 429);
  const data = (await res.json().catch(() => ({}))) as { ok?: boolean; token?: string };
  if (!data.ok || !data.token) return html(passwordPage(p.slug, volta, "Senha incorreta."), 401);
  const out = NextResponse.redirect(origin + volta, 303);
  out.cookies.set(cookieFor(data.token, 7 * 24 * 3600));
  return out;
}

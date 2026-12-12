import { NextResponse } from "next/server";
import { backendFetch } from "@/lib/backend";
import { PANEL_ORIGIN } from "@/lib/config";
import { SESSION_COOKIE, cookieOptions } from "@/lib/session";

/**
 * Entrada na homologação (REGRAS.md 18.4): o painel de produção abre esta rota com um ticket assinado,
 * de 60 segundos e uso único. O backend da homologação confere com a chave pública. Na produção o backend
 * responde 404 e a pessoa só cai no login.
 */
export async function GET(req: Request) {
  const ticket = new URL(req.url).searchParams.get("t") ?? "";
  const login = NextResponse.redirect(new URL("/login", PANEL_ORIGIN));
  if (!ticket || ticket.length > 1000 || !/^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$/.test(ticket)) return login;
  try {
    const res = await backendFetch("/auth/hml-sso", {
      method: "POST",
      userAgent: req.headers.get("user-agent"),
      body: JSON.stringify({ ticket }),
    });
    if (!res.ok) return login;
    const { token, expiresAt } = (await res.json()) as { token: string; expiresAt: string };
    const response = NextResponse.redirect(new URL("/", PANEL_ORIGIN));
    response.cookies.set(SESSION_COOKIE, token, cookieOptions(new Date(expiresAt)));
    return response;
  } catch {
    return login;
  }
}

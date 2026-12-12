import { NextResponse } from "next/server";
import { backendFetch, sameOrigin } from "@/lib/backend";
import { bloqueio, clientIp } from "@/lib/login-errors";
import { SESSION_COOKIE, cookieOptions } from "@/lib/session";

export async function POST(req: Request) {
  if (!sameOrigin(req)) return NextResponse.json({ message: "Origem inválida" }, { status: 403 });

  let body: { email?: unknown; code?: unknown; remember?: unknown };
  try {
    body = await req.json();
  } catch {
    return NextResponse.json({ message: "Requisição inválida" }, { status: 400 });
  }
  if (typeof body.email !== "string" || typeof body.code !== "string" || !/^\d{6}$/.test(body.code)) {
    return NextResponse.json({ message: "Código inválido" }, { status: 400 });
  }

  try {
    const res = await backendFetch("/auth/verify-code", {
      method: "POST",
      userAgent: req.headers.get("user-agent"),
      headers: clientIp(req) ? { "X-Client-IP": clientIp(req)! } : {},
      body: JSON.stringify({ email: body.email.trim(), code: body.code, remember: body.remember === true }),
    });
    if (res.status === 429) return NextResponse.json({ message: await bloqueio(res) }, { status: 429 });
    if (!res.ok) return NextResponse.json({ message: "Código inválido ou expirado." }, { status: 401 });
    const { token, expiresAt } = (await res.json()) as { token: string; expiresAt: string };
    const response = NextResponse.json({ ok: true });
    response.cookies.set(SESSION_COOKIE, token, cookieOptions(new Date(expiresAt)));
    return response;
  } catch {
    return NextResponse.json({ message: "Serviço indisponível" }, { status: 502 });
  }
}

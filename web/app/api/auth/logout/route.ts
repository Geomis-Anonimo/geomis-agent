import { NextResponse } from "next/server";
import { backendFetch, sameOrigin } from "@/lib/backend";
import { SESSION_COOKIE, cookieOptions, getToken } from "@/lib/session";

export async function POST(req: Request) {
  if (!sameOrigin(req)) return NextResponse.json({ message: "Origem inválida" }, { status: 403 });

  // Revoga a sessão no backend: o token deixa de valer mesmo se alguém tiver copiado
  const token = await getToken();
  if (token) {
    await backendFetch("/api/logout", { method: "POST", token }).catch(() => undefined);
  }
  const response = NextResponse.json({ ok: true });
  response.cookies.set(SESSION_COOKIE, "", cookieOptions(new Date(0)));
  return response;
}

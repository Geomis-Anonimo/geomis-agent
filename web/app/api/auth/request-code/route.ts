import { NextResponse } from "next/server";
import { backendFetch, sameOrigin } from "@/lib/backend";
import { bloqueio, clientIp } from "@/lib/login-errors";

const EMAIL = /^[^\s@]{1,64}@[^\s@]{1,190}\.[^\s@]{2,}$/;

/** 1º passo do login: e-mail + senha. O backend confere e manda o código por e-mail (REGRAS.md 10.4). */
export async function POST(req: Request) {
  if (!sameOrigin(req)) return NextResponse.json({ message: "Origem inválida" }, { status: 403 });

  let body: { email?: unknown; password?: unknown; captcha?: unknown };
  try {
    body = await req.json();
  } catch {
    return NextResponse.json({ message: "Requisição inválida" }, { status: 400 });
  }
  if (typeof body.email !== "string" || !EMAIL.test(body.email.trim())) {
    return NextResponse.json({ message: "Informe um e-mail válido" }, { status: 400 });
  }
  if (typeof body.password !== "string" || body.password.length === 0 || body.password.length > 200) {
    return NextResponse.json({ message: "Informe a senha" }, { status: 400 });
  }
  // Token do Cloudflare Turnstile; quem confere é o backend (REGRAS.md 10.4)
  const captcha = typeof body.captcha === "string" && body.captcha.length <= 2048 ? body.captcha : null;

  try {
    const res = await backendFetch("/auth/request-code", {
      method: "POST",
      userAgent: req.headers.get("user-agent"),
      headers: clientIp(req) ? { "X-Client-IP": clientIp(req)! } : {},
      body: JSON.stringify({ email: body.email.trim(), password: body.password, captcha }),
    });
    if (res.status === 401) return NextResponse.json({ message: "E-mail ou senha inválidos." }, { status: 401 });
    if (res.status === 400) return NextResponse.json({ message: "Confirme a verificação (captcha) e tente de novo." }, { status: 400 });
    if (res.status === 429) return NextResponse.json({ message: await bloqueio(res) }, { status: 429 });
    if (!res.ok) return NextResponse.json({ message: "Não foi possível entrar agora" }, { status: 502 });
    return NextResponse.json(await res.json(), { status: 202 });
  } catch {
    return NextResponse.json({ message: "Serviço indisponível" }, { status: 502 });
  }
}

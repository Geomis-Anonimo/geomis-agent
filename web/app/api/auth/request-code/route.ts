import { NextResponse } from "next/server";
import { backendFetch, sameOrigin } from "@/lib/backend";

const EMAIL = /^[^\s@]{1,64}@[^\s@]{1,190}\.[^\s@]{2,}$/;

export async function POST(req: Request) {
  if (!sameOrigin(req)) return NextResponse.json({ message: "Origem inválida" }, { status: 403 });

  let body: { email?: unknown };
  try {
    body = await req.json();
  } catch {
    return NextResponse.json({ message: "Requisição inválida" }, { status: 400 });
  }
  if (typeof body.email !== "string" || !EMAIL.test(body.email.trim())) {
    return NextResponse.json({ message: "Informe um e-mail válido" }, { status: 400 });
  }

  try {
    const res = await backendFetch("/auth/request-code", {
      method: "POST",
      body: JSON.stringify({ email: body.email.trim() }),
    });
    if (!res.ok) return NextResponse.json({ message: "Não foi possível enviar agora" }, { status: 502 });
    return NextResponse.json(await res.json(), { status: 202 });
  } catch {
    return NextResponse.json({ message: "Serviço indisponível" }, { status: 502 });
  }
}

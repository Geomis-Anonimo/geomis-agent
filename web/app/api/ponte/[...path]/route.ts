import { NextResponse } from "next/server";
import { backendFetch } from "@/lib/backend";
import { clientIp } from "@/lib/login-errors";

/**
 * Entrada da Ponte do módulo DevOps (REGRAS.md 24). Não é do navegador: não usa cookie nem Origin. A autenticação é o
 * token do cluster (X-Ponte-Token), conferido no backend (hash, revogação, IP). Lista fechada de rotas, só POST,
 * corpo limitado. O IP de origem é repassado ao backend para a restrição opcional por IP.
 */
const ROTAS = new Set(["conectar", "poll", "resposta", "foto"]);
const MAX_BODY = 4 * 1024 * 1024;
const TOKEN = /^geo_pt_[0-9a-f]{64}$/;

export async function POST(req: Request, ctx: { params: Promise<{ path: string[] }> }) {
  const { path } = await ctx.params;
  if (path.length !== 1 || !ROTAS.has(path[0])) return NextResponse.json({ message: "Rota não permitida" }, { status: 404 });
  const token = req.headers.get("x-ponte-token") ?? "";
  if (!TOKEN.test(token)) return NextResponse.json({ message: "Não autorizado" }, { status: 401 });
  const body = await req.text();
  if (body.length > MAX_BODY) return NextResponse.json({ message: "Corpo grande demais" }, { status: 413 });
  const ip = clientIp(req);
  try {
    const res = await backendFetch(`/ponte/${path[0]}`, {
      method: "POST",
      body: body || "{}",
      headers: { "X-Ponte-Token": token, ...(ip ? { "X-Client-IP": ip } : {}) },
      timeoutMs: path[0] === "poll" ? 40_000 : 20_000,
    });
    if (res.status === 204) return new NextResponse(null, { status: 204 });
    return new NextResponse(await res.text(), {
      status: res.status,
      headers: { "Content-Type": res.headers.get("content-type") ?? "application/json", "Cache-Control": "no-store" },
    });
  } catch {
    return NextResponse.json({ message: "Geomis indisponível" }, { status: 502 });
  }
}

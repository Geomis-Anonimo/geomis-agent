import { NextResponse } from "next/server";
import { backendFetch } from "@/lib/backend";

export const dynamic = "force-dynamic";

/** Público, para o monitor externo (REGRAS.md 22.12): só status e versão, sem sessão e sem dado nenhum. */
export async function GET() {
  const headers = { "Cache-Control": "no-store" };
  try {
    const res = await backendFetch("/health", { timeoutMs: 8_000 });
    const body = (await res.json()) as { versao?: unknown };
    const ok = res.status === 200;
    return NextResponse.json(
      { status: ok ? "ok" : "erro", versao: typeof body.versao === "string" ? body.versao : null },
      { status: ok ? 200 : 503, headers },
    );
  } catch {
    return NextResponse.json({ status: "erro", versao: null }, { status: 503, headers });
  }
}

import { backendFetch } from "@/lib/backend";

export const dynamic = "force-dynamic";

const STATE = /^[A-Za-z0-9_-]{20,200}$/;

/**
 * Retorno do OAuth dos MCPs (REGRAS.md 12.6): é para cá que o Google/servidor redireciona o navegador.
 * Chega sem cookie (a sessão é SameSite=Strict e a navegação vem de outro site); por isso quem identifica o dono
 * é o state de uso único, conferido pelo backend. Aqui nada é lido da sessão.
 *
 * A resposta é uma página mínima com meta refresh: a navegação seguinte parte do próprio painel (mesmo site),
 * então o cookie de sessão volta a ser enviado e o usuário cai em /mcps logado. Um 302 não resolveria.
 */
export async function GET(req: Request) {
  const q = new URL(req.url).searchParams;
  const state = q.get("state") ?? "";
  const code = q.get("code") ?? "";
  const error = q.get("error") ?? "";

  let ok = false;
  if (STATE.test(state) && code.length <= 2048 && error.length <= 100) {
    try {
      const res = await backendFetch("/auth/mcp-oauth/callback", {
        method: "POST",
        body: JSON.stringify({ code: code || null, state, error: error || null }),
        timeoutMs: 120_000, // troca o código e lê as ferramentas do servidor
      });
      ok = res.ok;
    } catch {
      ok = false;
    }
  }
  const dest = ok ? "/mcps?oauth=ok" : "/mcps?oauth=erro"; // destinos fixos: nada vindo da URL entra na página
  const html = `<!doctype html><html lang="pt-BR"><head><meta charset="utf-8"><meta name="robots" content="noindex">`
    + `<meta http-equiv="refresh" content="0;url=${dest}"><title>Geomis</title></head>`
    + `<body><p>Concluindo a conexão… <a href="${dest}">Continuar</a></p></body></html>`;
  return new Response(html, {
    headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store", "Referrer-Policy": "no-referrer" },
  });
}

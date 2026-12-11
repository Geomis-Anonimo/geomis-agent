/** Páginas HTML simples servidas nos subdomínios (senha, não encontrado). Sem JS, texto sempre escapado. */
export function esc(s: string): string {
  return s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;").replace(/'/g, "&#39;");
}

const STYLE = `body{margin:0;min-height:100vh;display:grid;place-items:center;font-family:system-ui,sans-serif;background:#08142A;color:#E6EDF6}
main{width:min(360px,90vw);background:#0E1C33;border:1px solid #1F3253;border-radius:16px;padding:28px}
h1{font-size:18px;margin:0 0 6px}p{color:#93A3BB;font-size:14px;margin:0 0 18px}
input{width:100%;box-sizing:border-box;padding:10px 12px;border-radius:10px;border:1px solid #1F3253;background:#08142A;color:#E6EDF6;font-size:15px}
button{margin-top:12px;width:100%;padding:10px;border:0;border-radius:10px;background:#3DB4E2;color:#041322;font-weight:600;font-size:15px;cursor:pointer}
.err{color:#EE7468;font-size:13px;margin:10px 0 0}`;

export function passwordPage(title: string, volta: string, error?: string): string {
  return `<!DOCTYPE html><html lang="pt-BR"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex"><title>${esc(title)}</title><style>${STYLE}</style></head><body><main>
<h1>${esc(title)}</h1><p>Este site é protegido por senha.</p>
<form method="post" action="/__geomis/senha"><input type="hidden" name="volta" value="${esc(volta)}">
<input type="password" name="senha" autocomplete="current-password" placeholder="Senha" required maxlength="200" autofocus>
<button type="submit">Entrar</button>${error ? `<p class="err">${esc(error)}</p>` : ""}</form></main></body></html>`;
}

export function notFoundPage(): string {
  return `<!DOCTYPE html><html lang="pt-BR"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex"><title>Não encontrado</title><style>${STYLE}</style></head><body><main>
<h1>Página não encontrada</h1><p>Confira o endereço.</p></main></body></html>`;
}

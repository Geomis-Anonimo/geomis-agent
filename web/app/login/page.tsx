import { LoginForm } from "./login-form";

// Lê a chave pública do captcha na hora (não no build): a mesma imagem serve produção e homologação
export const dynamic = "force-dynamic";

/** Chave pública do Cloudflare Turnstile (REGRAS.md 10.4). Sem ela, a tela não mostra o captcha. */
function siteKey(): string | null {
  const k = (process.env.TURNSTILE_SITE_KEY ?? "").trim();
  return /^[0-9A-Za-z_-]{10,100}$/.test(k) ? k : null;
}

export default function LoginPage() {
  return <LoginForm siteKey={siteKey()} />;
}

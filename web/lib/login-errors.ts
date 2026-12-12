/**
 * Mensagem de bloqueio do backend ("Muitas tentativas erradas. Tente de novo em 10 min.").
 * Só repassa se tiver esse formato; qualquer outra coisa vira a mensagem genérica.
 */
export async function bloqueio(res: Response): Promise<string> {
  const data = (await res.json().catch(() => ({}))) as { message?: unknown };
  const m = typeof data.message === "string" ? data.message : "";
  return /^Muitas tentativas[\w\s.,áéíóúãõç]{0,80}$/i.test(m) ? m : "Muitas tentativas erradas. Aguarde alguns minutos.";
}

/**
 * IP do navegador para o aviso de tentativa errada (REGRAS.md 10.4). Em produção quem põe é o Cloudflare
 * (CF-Connecting-IP); fora dele, o 1º do X-Forwarded-For. Só formato de IP passa.
 */
export function clientIp(req: Request): string | null {
  const ip = req.headers.get("cf-connecting-ip") ?? req.headers.get("x-forwarded-for")?.split(",")[0] ?? "";
  const t = ip.trim();
  return /^[0-9a-fA-F:.]{2,45}$/.test(t) ? t : null;
}

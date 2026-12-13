/**
 * Mensagem de bloqueio por tentativas erradas. Texto fixo e genérico de propósito: não diz quanto falta
 * nem quantas tentativas existem, para não ensinar o ritmo a um robô.
 */
export const BLOQUEIO = "Muitas tentativas erradas. Tente de novo mais tarde.";

/**
 * IP do navegador para o aviso de tentativa errada (REGRAS.md 10.4). Em produção quem põe é o Cloudflare
 * (CF-Connecting-IP); fora dele, o 1º do X-Forwarded-For. Só formato de IP passa.
 */
export function clientIp(req: Request): string | null {
  const ip = req.headers.get("cf-connecting-ip") ?? req.headers.get("x-forwarded-for")?.split(",")[0] ?? "";
  const t = ip.trim();
  return /^[0-9a-fA-F:.]{2,45}$/.test(t) ? t : null;
}

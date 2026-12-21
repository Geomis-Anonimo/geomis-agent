/** Janela de conexão da Ponte (defesa extra: o Geomis é quem manda e recusa a Ponte fora da janela). */
export interface Janela {
  inicio: string; // HH:MM
  fim: string; // HH:MM
  tz: string; // fuso IANA
}

const HORA = /^([01]\d|2[0-3]):([0-5]\d)$/;

export class JanelaError extends Error {}

export function lerJanela(env: Record<string, string | undefined>): Janela | undefined {
  const inicio = (env.WINDOW_START ?? "").trim();
  const fim = (env.WINDOW_END ?? "").trim();
  if (!inicio && !fim) return undefined; // sem janela: sempre ligada
  if (!HORA.test(inicio) || !HORA.test(fim)) throw new JanelaError("WINDOW_START e WINDOW_END precisam estar juntos, no formato HH:MM.");
  if (inicio === fim) throw new JanelaError("WINDOW_START e WINDOW_END não podem ser iguais (para 24 h, deixe os dois vazios).");
  const tz = (env.TZ ?? "").trim() || "America/Sao_Paulo";
  try {
    new Intl.DateTimeFormat("en-GB", { timeZone: tz });
  } catch {
    throw new JanelaError(`TZ inválido: ${tz.slice(0, 40)}.`);
  }
  return { inicio, fim, tz };
}

const minutos = (hhmm: string) => Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3, 5));

/** Minutos desde a meia-noite, no fuso da janela. */
function minutoDoDia(agora: Date, tz: string): number {
  const partes = new Intl.DateTimeFormat("en-GB", { timeZone: tz, hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).formatToParts(agora);
  const h = Number(partes.find((p) => p.type === "hour")?.value ?? 0);
  const m = Number(partes.find((p) => p.type === "minute")?.value ?? 0);
  return h * 60 + m;
}

/** Sem janela configurada = sempre dentro. Início maior que o fim atravessa a meia-noite. */
export function dentroDaJanela(j: Janela | undefined, agora: Date = new Date()): boolean {
  if (!j) return true;
  const t = minutoDoDia(agora, j.tz);
  const i = minutos(j.inicio);
  const f = minutos(j.fim);
  return i < f ? t >= i && t < f : t >= i || t < f;
}

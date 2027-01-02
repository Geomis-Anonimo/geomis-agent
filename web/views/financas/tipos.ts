/** Tipos e formatação do módulo Finanças. Dinheiro sempre em centavos (inteiro); datas "AAAA-MM-DD" sem converter fuso. */
export type Conta = {
  id: number; conexaoId: number | null; conexao: string | null; nome: string; tipo: "BANK" | "CREDIT" | "MANUAL";
  subtipo: string | null; numero: string | null; saldoCents: number; bloqueadoCents: number; saldoInicialCents: number;
  ativa: boolean; estado: string;
};
export type Transacao = {
  id: number; contaId: number; conta: string; contaTipo: string; contaNumero: string | null; origem: "pluggy" | "manual";
  data: string; momento: string | null; descricao: string; valorCents: number; sentido: "ENTRADA" | "SAIDA";
  status: "LANCADA" | "PENDENTE"; categoria: string | null; faturaRef: string | null; faturaVencimento: string | null;
  parcela: number | null; parcelas: number | null; observacao: string | null; sincronizadaEm: string | null;
};
export type Conexao = {
  id: number; itemId: string; apelido: string; estado: string; mensagem: string | null; ultimaSync: string | null;
  sincronizando: boolean; contas: string[];
};
export type Credencial = { clientId: string; status: string; mensagem: string | null; testadaEm: string | null; configuradaEm: string };
export type Config = { credencial: Credencial | null; conexoes: Conexao[]; maximo: number };
export type Cartao = { contaId: number; nome: string; numero: string | null; estimadaCents: number; fechaEm: string | null; venceEm: string | null };
export type Visao = {
  hoje: string; ultimaSync: string | null; sincronizando: boolean; configurado: boolean; saldoCents: number; bloqueadoCents: number;
  entradasMesCents: number; saidasMesCents: number; transacoesMes: number; faturasCents: number;
  contas: Conta[]; ultimas: Transacao[]; cartoes: Cartao[]; avisos: Conexao[];
};
export type Extrato = {
  itens: Transacao[]; total: number; pagina: number; porPagina: number; entradasCents: number; saidasCents: number;
  saldoCents: number; pendentes: number; dias: Record<string, number>; contas: Conta[];
};
export type Fatura = {
  id: number | null; contaId: number; conta: string; numero: string | null; vencimento: string | null; fechaEm: string | null;
  totalCents: number; minimoCents: number | null; estimada: boolean;
};
export type FaturaDetalhe = {
  fatura: Fatura; itens: Transacao[]; compras: number; parceladas: number; parcelasAntigasCents: number; parcelasAntigas: number;
  maiorCategoria: string | null; maiorCategoriaCents: number; anteriorCents: number | null;
};
export type Investimento = {
  id: number; instituicao: string; nome: string; tipo: string; subtipo: string | null; brutoCents: number; liquidoCents: number;
  vencimento: string | null; lidoEm: string;
};

const FUSO = "America/Sao_Paulo";
const MOEDA = new Intl.NumberFormat("pt-BR", { style: "currency", currency: "BRL" });
const MESES = ["janeiro", "fevereiro", "março", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro"];
const SEMANA = ["Domingo", "Segunda", "Terça", "Quarta", "Quinta", "Sexta", "Sábado"];

/** "R$ 1,00" ou "− R$ 1,00". */
export const brl = (cents: number) => `${cents < 0 ? "− " : ""}${MOEDA.format(Math.abs(cents) / 100)}`;
export const comSinal = (t: Pick<Transacao, "valorCents" | "sentido">) => `${t.sentido === "ENTRADA" ? "+" : "−"} ${MOEDA.format(t.valorCents / 100)}`;

/** "1.234,56" → 123456, sem passar por número quebrado. null se não for um valor. */
export function lerCentavos(texto: string): number | null {
  const m = /^(-)?(\d{1,12})(?:,(\d{1,2}))?$/.exec(texto.replace(/R\$|\s|\./g, ""));
  if (!m) return null;
  const v = Number(m[2]) * 100 + Number((m[3] ?? "").padEnd(2, "0"));
  return m[1] ? -v : v;
}
export const paraCampo = (cents: number) => `${cents < 0 ? "-" : ""}${Math.floor(Math.abs(cents) / 100)},${String(Math.abs(cents) % 100).padStart(2, "0")}`;

const partes = (iso: string) => iso.split("-").map(Number) as [number, number, number];
export const dataBr = (iso: string) => iso.split("-").reverse().join("/");
export const diaMes = (iso: string) => dataBr(iso).slice(0, 5);
export const dataCurta = (iso: string) => { const [, m, d] = partes(iso); return `${String(d).padStart(2, "0")} ${MESES[m - 1].slice(0, 3)}`; };
export const mesAno = (iso: string) => { const [a, m] = partes(iso); return `${MESES[m - 1][0].toUpperCase()}${MESES[m - 1].slice(1)} de ${a}`; };
export const diaSemana = (iso: string) => { const [a, m, d] = partes(iso); return `${SEMANA[new Date(Date.UTC(a, m - 1, d)).getUTCDay()]}, ${dataCurta(iso)}`; };
export const somarDias = (iso: string, n: number) => { const [a, m, d] = partes(iso); return new Date(Date.UTC(a, m - 1, d + n)).toISOString().slice(0, 10); };
export const diasEntre = (de: string, ate: string) => Math.round((Date.parse(ate) - Date.parse(de)) / 86_400_000);
export const hojeSp = () => new Intl.DateTimeFormat("en-CA", { timeZone: FUSO }).format(new Date());
export const dataHora = (instante: string) =>
  new Intl.DateTimeFormat("pt-BR", { timeZone: FUSO, day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit" }).format(new Date(instante));
export const hora = (instante: string) => new Intl.DateTimeFormat("pt-BR", { timeZone: FUSO, hour: "2-digit", minute: "2-digit" }).format(new Date(instante));

export const nomeConta = (c: Conta) =>
  c.tipo === "MANUAL" ? c.nome : `${c.conexao ?? c.nome} · ${c.tipo === "CREDIT" ? "cartão" : c.subtipo === "SAVINGS_ACCOUNT" ? "poupança" : "conta"}${c.numero ? ` ${c.numero}` : ""}`;
export const rotuloTransacao = (t: Transacao) => `${t.conta}${t.contaNumero ? ` · final ${t.contaNumero}` : ""}`;

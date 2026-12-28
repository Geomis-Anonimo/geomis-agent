"use client";

export class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

/** Chama o BFF do Next. Em 401, volta para o login. */
export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  const res = await fetch(`/api/bff/${path}`, {
    ...init,
    headers: { ...(init.body ? { "Content-Type": "application/json" } : {}), ...init.headers },
  });
  if (res.status === 401) {
    window.location.href = "/login";
    throw new ApiError(401, "Sessão expirada");
  }
  if (res.status === 204) return undefined as T;
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new ApiError(res.status, (data as { message?: string }).message ?? "Erro inesperado");
  return data as T;
}

export type Status = { state: string; agentGroupJid: string | null; agentGroupName: string | null; agentGroupShared: boolean; available: boolean };
export type Group = { jid: string; name: string };
export type Rule = {
  id: number;
  chatJid: string;
  chatName: string;
  isGroup: boolean;
  keywords: string[];
  notifyMention: boolean;
  createdAt: string;
};
export type Alert = {
  id: number;
  ruleId: number;
  chatName: string;
  sender: string;
  excerpt: string;
  reason: string;
  createdAt: string;
};

export const STATE_LABEL: Record<string, string> = {
  open: "Conectado",
  connecting: "Aguardando leitura do QR Code",
  close: "Desconectado",
  not_created: "Não configurado",
  unavailable: "Gateway indisponível",
  unknown: "Desconhecido",
};

// ---------- agente ----------
/** Níveis de esforço do app. Cada modelo aceita só alguns (efforts); sem nenhum, o seletor de esforço some. */
export type Effort = "baixo" | "medio" | "alto" | "extra" | "max";
export type ModelItem = { alias: string; provider: string; model: string | null; label: string; efforts: Effort[]; images: boolean };
/** Modelos de um provedor. Sem chave: enabled=false e hint diz o que fazer. */
export type ModelGroup = { provider: string; label: string; enabled: boolean; hint: string | null; models: ModelItem[] };
/** Modelo e esforço de uma conversa. note = aviso quando o esforço mudou sozinho ao trocar de modelo. */
export type CurrentModel = {
  alias: string; provider: string; model: string | null; label: string;
  effort: Effort | null; efforts: Effort[]; fallback: string | null; note: string | null;
  /** O modelo lê imagem? Se não, a imagem anexada não é enviada (só o texto). */
  images: boolean;
};
/** Padrão do usuário para conversas novas (Configurações → Modelo). */
export type DefaultModel = Omit<CurrentModel, "note">;
/** visibility: PRIVADO, COMPARTILHADO (com quem o dono escolheu) ou PUBLICO (todos do app). REGRAS.md 19.4. */
export type Visibility = "PRIVADO" | "COMPARTILHADO" | "PUBLICO";
export type Conversation = {
  id: string; title: string | null; model: string; createdAt: string; lastMessageAt: string | null;
  visibility: Visibility; mine: boolean; ownerName: string | null;
  /** "web" (criada no painel) ou "whatsapp" (começou no WhatsApp; continua aqui com a mesma conversa). */
  channel: "web" | "whatsapp";
  /** Resposta do agente em andamento / resposta nova ainda não vista (REGRAS.md 11.5). */
  running?: boolean; unread?: boolean;
  /** Quando foi arquivada (fora dos Recentes); null = ativa. */
  archivedAt?: string | null;
};
/** role "comment": /apenas-comentario (fica na conversa, o agente não lê). author = e-mail de quem escreveu. */
export type ChatMessage = {
  id: number; role: "user" | "assistant" | "comment"; content: string; provider: string | null; model: string | null; createdAt: string;
  author?: string | null; authorName?: string | null; mine?: boolean;
  /** JSON com as etapas da resposta (ferramentas e textos entre elas), só em respostas do agente. */
  steps?: string | null;
};
export type Pessoa = { email: string; nome: string; admin: boolean };
export type Session = { id: string; userAgent: string | null; createdAt: string; expiresAt: string; current: boolean };

// ---------- MCP e ferramentas ----------
export type McpServer = {
  id: number; slug: string; name: string; url: string; authType: "none" | "bearer" | "header" | "headers" | "oauth" | "azure_devops"; authHeader: string | null;
  credentialHint: string | null; headerNames: string[]; oauthScopes: string | null; oauthAuthorizeUrl: string | null;
  oauthTokenUrl: string | null; oauthConnected: boolean; enabledWeb: boolean; enabledWhatsapp: boolean;
  /** needs_auth = OAuth ainda não autorizado ou refresh recusado (botão Reconectar). */
  status: "ok" | "error" | "needs_auth";
  lastError: string | null; lastUsedAt: string | null; toolCount: number;
  traceActive: boolean; traceCount: number;
  /** Azure DevOps: projeto padrão (opcional). */
  defaultProject: string | null;
};
export type McpTraceEntry = { at: string; path: string; direction: string; method: string | null; id: string | null; status: number | null; protocolVersion: string | null; sessionId: string | null; body: string };
export type ChatDiagStatus = { active: boolean; count: number; expiresAt: string | null };
export type ChatDiagEntry = { at: string; provider: string; model: string | null; endpoint: string | null; stream: boolean; toolsOffered: number; toolsSent: number;
  promptChars: number; status: number | null; events: Record<string, number>; finishReason: string | null; toolCalls: string[]; rounds: number; outcome: string; error: string | null };
export type Permission = "allow" | "ask" | "deny";
export type Tool = { key: string; serverId: number | null; description: string | null; permission: Permission; destructive: boolean };
export type ToolEvent = { id: number; conversationId: string | null; toolKey: string; args: string | null; result: string | null; status: string; provider: string | null; model: string | null; createdAt: string };
export type Approval = { id: number; conversationId: string | null; toolKey: string; args: string; status: string; result: string | null; createdAt: string; expiresAt: string; summary?: string | null };

// ---------- lembretes ----------
export type Recorrencia = { tipo: "UNICA" | "DIARIA" | "SEMANAL" | "MENSAL"; dataHora?: string | null; hora?: string | null; diaSemana?: string | null; diaMes?: number | null };
export type Participante = { nome: string; detalhe?: string | null };
export type Lembrete = {
  id: number; titulo: string; descricao: string | null; mensagem: string | null; recorrencia: Recorrencia; recorrenciaTexto: string;
  antecedenciaMin: number; contextoMd: string | null; participantes: Participante[]; proximaOcorrencia: string | null;
  proximoDisparo: string | null; ativo: boolean; criadoEm: string;
};

// ---------- tarefas ----------
export type StatusTarefa = "A_FAZER" | "FAZENDO" | "BLOQUEADO" | "FEITO";
export type Prioridade = "BAIXA" | "MEDIA" | "ALTA" | "URGENTE";
/** Empresa = pasta da raiz de Documentos (o board espelha as pastas). */
export type Empresa = { id: number; slug: string; nome: string; pasta: string; arquivado: boolean };
export type Squad = { id: number; slug: string; nome: string; ordem: number; arquivado: boolean; contagem: Record<string, number>; empresaId: number | null; pasta: string | null };
export type Projeto = { id: number; squadId: number; slug: string; nome: string; descricao: string | null; contextoMd: string | null; arquivado: boolean; contagem: Record<string, number>; pasta: string | null };
export type Tarefa = {
  id: number; squadId: number; squadSlug: string | null; projetoId: number | null; projetoSlug: string | null; projetoNome: string | null;
  titulo: string; descricao: string | null; status: StatusTarefa; prioridade: Prioridade; tags: string[]; link: string | null;
  motivoBloqueio: string | null; ordem: number; criadaEm: string; atualizadaEm: string; concluidaEm: string | null;
};
export const COLUNAS: { status: StatusTarefa; label: string }[] = [
  { status: "A_FAZER", label: "A fazer" },
  { status: "FAZENDO", label: "Fazendo" },
  { status: "BLOQUEADO", label: "Bloqueado" },
  { status: "FEITO", label: "Feito" },
];

// ---------- documentos ----------
export type DocEntry = { path: string; folder: boolean; size: number; updatedAt: string };
export type DocFile = { path: string; content: string; updatedAt: string };
export type DocHit = { path: string; snippet: string };

// ---------- sites ----------
export type Acesso = "publico" | "senha" | "login";
export type Site = { id: number; slug: string; titulo: string; acesso: Acesso; ultimoCommit: string | null; sincronizadoEm: string | null; atualizadoEm: string; github: boolean };
export type SiteFileInfo = { path: string; size: number; updatedAt: string };
export type SiteFileVersion = { id: number; size: number; createdAt: string };

// ---------- notificações ----------
export type NotifyRule = { event: "LEMBRETE" | "ALERTA" | "APROVACAO" | "EVOLUCAO" | "METRICAS" | "NOTICIAS"; channel: "DISCORD" | "WHATSAPP" | "PUSH"; enabled: boolean };
export type NotifySettings = { rules: NotifyRule[]; discordHint: string | null; whatsappReady: boolean; pushDevices: number };
export type PushDevice = { id: number; label: string | null; service: string; createdAt: string };

/** Data e hora curtas em pt-BR, no fuso de São Paulo. */
export function fmt(iso: string | null | undefined, withYear = false): string {
  if (!iso) return "—";
  return new Date(iso).toLocaleString("pt-BR", {
    timeZone: "America/Sao_Paulo", day: "2-digit", month: "2-digit", ...(withYear ? { year: "numeric" } : {}),
    hour: "2-digit", minute: "2-digit",
  });
}

// ---------- escrita do agente no WhatsApp ----------
export type WriteTarget = { id: number; chatJid: string; chatName: string; isGroup: boolean; createdAt: string };
export type ScheduledMessage = { id: number; chatName: string; text: string; sendAt: string; status: "pending" | "sent" | "failed" | "canceled"; error: string | null; sentAt: string | null };

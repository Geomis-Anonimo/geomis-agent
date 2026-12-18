import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { timingSafeEqual } from "node:crypto";
import { runClaude } from "./providers/claude.js";
import { runOpenAI } from "./providers/openai.js";
import { runCompat } from "./providers/compat.js";
import { parseTools, toolsConfigured } from "./tools.js";
import { listModels } from "./models.js";
import { testConnection } from "./connection.js";
import { streamChat } from "./stream.js";
import { EFFORTS, IMAGE_MIMES, type Auth, type Channel, type ChatRequest, type ChatResult, type Effort, type HistoryMessage, type ImageInput, type Provider } from "./types.js";

const PORT = Number(process.env.PORT ?? 3001);
const INTERNAL_TOKEN = process.env.INTERNAL_TOKEN ?? "";
/** Até 5 imagens de 5 MB (base64 +33%) mais o texto. */
const MAX_BODY_BYTES = 40 * 1024 * 1024;
const MAX_IMAGES = 5;
const MAX_IMAGE_B64 = 7_000_000;
const MAX_HISTORY = 40;
/** Mensagem atual: texto do dono + contexto dos painéis (8 × 6.000) + anexos (até 200.000). */
const MAX_TEXT_CHARS = 300_000;
/** Cada mensagem do histórico (o histórico guarda só o texto do dono). */
const MAX_HISTORY_CHARS = 8_000;

if (INTERNAL_TOKEN.length < 32) {
  console.error("INTERNAL_TOKEN ausente ou curto demais (mínimo 32 caracteres).");
  process.exit(1);
}
if (!process.env.ANTHROPIC_API_KEY && !process.env.CLAUDE_CODE_OAUTH_TOKEN && !process.env.OPENAI_API_KEY) {
  // Cada usuário pode trazer a própria chave (REGRAS.md 19.3): sem chave do servidor, só o admin fica sem IA
  console.warn("Nenhum provedor do servidor (ANTHROPIC_API_KEY, CLAUDE_CODE_OAUTH_TOKEN ou OPENAI_API_KEY): só chaves dos usuários.");
}
if (!toolsConfigured()) {
  console.warn("AGENT_TOKEN ausente ou curto: o agente vai rodar SEM ferramentas do Geomis/MCP.");
}

function tokenOk(given: string | undefined): boolean {
  if (!given) return false;
  const a = Buffer.from(given);
  const b = Buffer.from(INTERNAL_TOKEN);
  return a.length === b.length && timingSafeEqual(a, b);
}

function send(res: ServerResponse, status: number, body: unknown): void {
  res.writeHead(status, { "Content-Type": "application/json" });
  res.end(JSON.stringify(body));
}

async function readJson(req: IncomingMessage): Promise<unknown> {
  const chunks: Buffer[] = [];
  let size = 0;
  for await (const chunk of req) {
    size += (chunk as Buffer).length;
    if (size > MAX_BODY_BYTES) throw new HttpError(413, "Corpo grande demais");
    chunks.push(chunk as Buffer);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } catch {
    throw new HttpError(400, "JSON inválido");
  }
}

class HttpError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

const SESSION_ID = /^[A-Za-z0-9-]{8,128}$/;
const MODEL = /^[a-z0-9][a-z0-9.\-]{1,62}$/;
const RUN_ID = /^[a-f0-9]{48}$/;
const MAX_WORK_STATE = 8_000;
const MAX_REGRAS_EXTRAS = 4_000;
/** Ids do OpenRouter e afins têm barra e maiúsculas (openai/gpt-4o-mini, meta-llama/Llama-3...). */
const COMPAT_MODEL = /^[A-Za-z0-9][A-Za-z0-9._:\/\-]{0,119}$/;
const API_KEY = /^[\x21-\x7e]{20,400}$/;
const AUTHS: Auth[] = ["owner", "apikey", "server-apikey"];

/** Só https, sem usuário/senha. O backend já conferiu que não aponta para a rede interna. */
function parseBaseUrl(raw: unknown): string | undefined {
  if (typeof raw !== "string" || raw.length > 300) return undefined;
  try {
    const u = new URL(raw);
    if (u.protocol !== "https:" || u.username || u.password) return undefined;
    return u.toString().replace(/\/+$/, "");
  } catch {
    return undefined;
  }
}

function parseProvider(raw: unknown): Provider {
  return raw === "openai" || raw === "compat" || raw === "gemini" || raw === "deepseek" ? raw : "claude";
}

/** Imagens: o backend já conferiu o formato (magic bytes); aqui só o limite e a forma. */
function parseImages(raw: unknown): ImageInput[] {
  if (!Array.isArray(raw)) return [];
  if (raw.length > MAX_IMAGES) throw new HttpError(400, "Imagens demais");
  const out: ImageInput[] = [];
  for (const item of raw) {
    const i = (item ?? {}) as Record<string, unknown>;
    if (!IMAGE_MIMES.includes(i.mime as ImageInput["mime"])) throw new HttpError(400, "Formato de imagem inválido");
    if (typeof i.data !== "string" || i.data.length === 0 || i.data.length > MAX_IMAGE_B64 || !/^[A-Za-z0-9+/]+={0,2}$/.test(i.data)) {
      throw new HttpError(400, "Imagem inválida");
    }
    out.push({ mime: i.mime as ImageInput["mime"], data: i.data });
  }
  return out;
}

/** Valida tudo que chega do backend: nada passa adiante sem formato conhecido. */
function parseChatRequest(raw: unknown): ChatRequest {
  const body = (raw ?? {}) as Record<string, unknown>;
  if (typeof body.text !== "string" || !body.text.trim()) throw new HttpError(400, "text obrigatório");
  if (body.text.length > MAX_TEXT_CHARS) throw new HttpError(400, "Mensagem longa demais");

  const provider = parseProvider(body.provider);
  const channel: Channel = body.channel === "web" ? "web" : "whatsapp";
  const modelRe = provider === "compat" ? COMPAT_MODEL : MODEL;
  const model = typeof body.model === "string" && modelRe.test(body.model) ? body.model : undefined;
  const effort = (provider === "claude" || provider === "openai" || provider === "gemini") && EFFORTS.includes(body.effort as Effort) ? (body.effort as Effort) : undefined;
  const auth = AUTHS.includes(body.auth as Auth) ? (body.auth as Auth) : undefined;
  if (!auth) throw new HttpError(400, "auth inválido");
  const apiKey = typeof body.apiKey === "string" && API_KEY.test(body.apiKey) ? body.apiKey : undefined;
  if (auth === "apikey" && !apiKey) throw new HttpError(400, "apiKey inválida");
  const baseUrl = provider === "compat" ? parseBaseUrl(body.baseUrl) : undefined;
  if (provider === "compat" && (auth !== "apikey" || !baseUrl)) throw new HttpError(400, "compat exige apiKey e baseUrl");
  // Gemini e DeepSeek: só a chave do usuário, em endereço oficial fixo (não há chave do servidor)
  if ((provider === "gemini" || provider === "deepseek") && auth !== "apikey") throw new HttpError(400, `${provider} exige a chave do usuário`);
  const userName =
    typeof body.userName === "string" && body.userName.trim()
      ? body.userName.replace(/[\u0000-\u001f\u007f]/g, " ").trim().slice(0, 120)
      : "o dono";
  const sessionId =
    typeof body.sessionId === "string" && SESSION_ID.test(body.sessionId) ? body.sessionId : undefined;

  const history: HistoryMessage[] = [];
  if (Array.isArray(body.history)) {
    for (const item of body.history.slice(-MAX_HISTORY)) {
      const m = item as Record<string, unknown>;
      if ((m.role === "user" || m.role === "assistant") && typeof m.content === "string" && m.content.trim()) {
        history.push({ role: m.role, content: m.content.slice(0, MAX_HISTORY_CHARS) });
      }
    }
  }
  const runId = typeof body.runId === "string" && RUN_ID.test(body.runId) ? body.runId : undefined;
  const tools = runId ? parseTools(body.tools) : [];
  const images = parseImages(body.images);
  const workState = typeof body.workState === "string" ? body.workState.slice(0, MAX_WORK_STATE) : undefined;
  const regrasExtras =
    typeof body.regrasExtras === "string" && body.regrasExtras.trim() ? body.regrasExtras.slice(0, MAX_REGRAS_EXTRAS) : undefined;
  return {
    text: body.text,
    provider,
    channel,
    model,
    effort,
    sessionId: provider === "claude" ? sessionId : undefined,
    history,
    runId,
    tools,
    images,
    workState,
    regrasExtras,
    auth,
    apiKey: auth === "apikey" ? apiKey : undefined,
    baseUrl,
    userName,
    shared: body.shared === true,
    diagnostic: body.diagnostic === true,
  };
}

/** Execuções em andamento (runId → controle de aborto), para o botão "Parar" do chat. */
const running = new Map<string, AbortController>();

function runChat(chat: ChatRequest): Promise<ChatResult> {
  return chat.provider === "openai"
    ? runOpenAI(chat)
    : chat.provider === "compat" || chat.provider === "gemini" || chat.provider === "deepseek"
      ? runCompat({ ...chat, provider: chat.provider })
      : runClaude(chat);
}

const server = createServer(async (req, res) => {
  try {
    // Toda rota exige o token, inclusive /health: nada fica aberto na rede interna
    if (!tokenOk(req.headers["x-internal-token"] as string | undefined)) {
      return send(res, 401, { message: "Não autorizado" });
    }

    if (req.method === "GET" && req.url === "/health") return send(res, 200, { ok: true });

    // Parar: o dono clicou em "Parar" no chat. Aborta a execução daquele runId (se ainda estiver rodando)
    if (req.method === "POST" && req.url === "/v1/cancel") {
      const body = (await readJson(req)) as Record<string, unknown>;
      const id = typeof body.runId === "string" && RUN_ID.test(body.runId) ? body.runId : undefined;
      if (!id) throw new HttpError(400, "runId inválido");
      const found = running.get(id);
      found?.abort();
      return send(res, 200, { cancelled: Boolean(found) });
    }

    if (req.method === "POST" && req.url === "/v1/chat") {
      const raw = await readJson(req);
      const chat = parseChatRequest(raw);
      const controller = new AbortController();
      chat.signal = controller.signal;
      if (chat.runId) running.set(chat.runId, controller);
      try {
        // stream: o backend lê eventos (texto e etapas) em NDJSON enquanto a execução anda (REGRAS.md 11.5)
        if ((raw as Record<string, unknown>).stream === true) {
          return await streamChat(res, controller, (onEvent) => runChat({ ...chat, onEvent }));
        }
        return send(res, 200, await runChat(chat));
      } finally {
        if (chat.runId) running.delete(chat.runId);
      }
    }

    // Lista de modelos de um provedor (o backend guarda em cache e filtra só chat). A chave do usuário vem na requisição.
    if (req.method === "POST" && req.url === "/v1/models") {
      const body = (await readJson(req)) as Record<string, unknown>;
      const provider = body.provider === "openai" || body.provider === "claude" || body.provider === "gemini" || body.provider === "deepseek" ? body.provider : undefined;
      const auth = AUTHS.includes(body.auth as Auth) ? (body.auth as Auth) : undefined;
      if (!provider || !auth) throw new HttpError(400, "provider/auth inválidos");
      const apiKey = typeof body.apiKey === "string" && API_KEY.test(body.apiKey) ? body.apiKey : undefined;
      if (auth === "apikey" && !apiKey) throw new HttpError(400, "apiKey inválida");
      return send(res, 200, await listModels(provider, auth, apiKey));
    }

    // Testar conexão (Configurações → Chaves de IA): chamada mínima com a chave do usuário. A chave não volta na resposta.
    if (req.method === "POST" && req.url === "/v1/test") {
      const body = (await readJson(req)) as Record<string, unknown>;
      const provider = parseProvider(body.provider);
      const apiKey = typeof body.apiKey === "string" && API_KEY.test(body.apiKey) ? body.apiKey : undefined;
      if (!apiKey) throw new HttpError(400, "apiKey inválida");
      const baseUrl = provider === "compat" ? parseBaseUrl(body.baseUrl) : undefined;
      if (provider === "compat" && !baseUrl) throw new HttpError(400, "compat exige baseUrl");
      const model = typeof body.model === "string" && COMPAT_MODEL.test(body.model) ? body.model.replace(/^models\//, "") : undefined;
      return send(res, 200, await testConnection(provider, apiKey, baseUrl, model));
    }

    send(res, 404, { message: "Não encontrado" });
  } catch (e) {
    if (e instanceof HttpError) return send(res, e.status, { message: e.message });
    console.error("Erro no agente:", e);
    send(res, 500, { message: "Erro interno" });
  }
});

server.requestTimeout = 300_000;
server.listen(PORT, "0.0.0.0", () => console.log(`Geomis agent runtime na porta ${PORT}`));

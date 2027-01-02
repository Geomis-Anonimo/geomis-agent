import { NextResponse } from "next/server";
import { backendFetch, sameOrigin } from "@/lib/backend";
import { SESSION_COOKIE, cookieOptions, getToken } from "@/lib/session";

type Method = "GET" | "POST" | "PUT" | "DELETE";

const ID = String.raw`\d{1,12}`;
const SLUG = String.raw`[a-z0-9-]{1,40}`;
/** Tipos de recurso do módulo DevOps (lista fixa, igual à do backend e da Ponte). */
const DEVOPS_TIPO = String.raw`(nodes|pods|deployments|events|namespaces|statefulsets|daemonsets|jobs|cronjobs|configmaps|secrets|services|ingresses|pvcs|pvs|storageclasses)`;
const UUID = String.raw`[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}`;

/** Lista fechada do que o navegador pode chamar no backend. Nada fora dela passa. */
const ALLOWED: Array<[Method, RegExp]> = [
  // sessão
  ["GET", /^me$/],
  ["PUT", /^me\/nome$/],
  ["PUT", /^me\/senha$/],
  // cores do painel (Configurações › Aparência)
  ["GET", /^aparencia$/],
  ["PUT", /^aparencia$/],
  // pasta da documentação do agente (Configurações, REGRAS.md 15.3)
  ["GET", /^pessoas$/],
  ["GET", /^sessions$/],
  ["POST", /^sessions\/revoke-all$/],
  // agente
  ["GET", /^agent\/models$/],
  ["GET", /^agent\/defaults$/],
  ["PUT", /^agent\/defaults$/],
  ["POST", /^agent\/(chat|attachments|images)$/],
  ["GET", /^agent\/conversations(\/(current|archived))?$/],
  // arquivar e recuperar (só para quem pede) e sair de conversa compartilhada (acesso conferido no backend)
  ["POST", new RegExp(`^agent/conversations/${UUID}/(archive|restore|leave)$`)],
  ["POST", /^agent\/conversations$/],
  ["POST", new RegExp(`^agent/conversations/${UUID}/stop$`)],
  ["GET", new RegExp(`^agent/conversations/${UUID}(/messages|/model|/sharing|/turn)?$`)],
  // acompanhar a resposta do agente ao vivo (SSE) e, se o SSE não conectar, por polling (REGRAS.md 11.5)
  ["GET", new RegExp(`^agent/conversations/${UUID}/stream$`)],
  ["PUT", new RegExp(`^agent/conversations/${UUID}/(model|effort|sharing)$`)],
  // chaves de IA do usuário (REGRAS.md 19.3)
  ["GET", /^agent\/credentials$/],
  ["PUT", /^agent\/credentials\/(anthropic|openai|gemini|deepseek|compat)$/],
  ["POST", /^agent\/credentials\/(anthropic|openai|gemini|deepseek|compat)\/test$/],
  ["DELETE", /^agent\/credentials\/(anthropic|openai|gemini|deepseek|compat)$/],
  ["DELETE", new RegExp(`^agent/conversations/${UUID}$`)],
  // diagnóstico do chat (REGRAS.md 11.4): ligar, desligar, listar e apagar os registros do próprio usuário
  ["GET", /^agent\/diagnostic(\/entries)?$/],
  ["POST", /^agent\/diagnostic$/],
  ["DELETE", /^agent\/diagnostic\/(enabled|entries)$/],
  // WhatsApp e monitoramentos
  ["GET", /^whatsapp\/status$/],
  ["POST", /^whatsapp\/connect$/],
  ["POST", /^whatsapp\/logout$/],
  ["GET", /^whatsapp\/groups$/],
  ["PUT", /^whatsapp\/agent-group$/],
  ["GET", /^whatsapp\/mention-numbers$/],
  ["PUT", /^whatsapp\/mention-numbers$/],
  ["GET", /^whatsapp\/(write-targets|scheduled)$/],
  ["POST", /^whatsapp\/write-targets$/],
  ["DELETE", new RegExp(`^whatsapp/write-targets/${ID}$`)],
  ["POST", new RegExp(`^whatsapp/scheduled/${ID}/cancel$`)],
  ["GET", /^monitor-rules$/],
  ["POST", /^monitor-rules$/],
  ["DELETE", new RegExp(`^monitor-rules/${ID}$`)],
  ["GET", /^alerts$/],
  // MCPs, ferramentas, registro e aprovações
  ["GET", /^mcp\/servers$/],
  ["POST", /^mcp\/servers$/],
  ["POST", new RegExp(`^mcp/servers/${ID}/refresh$`)],
  ["POST", new RegExp(`^mcp/servers/${ID}/oauth/start$`)],
  ["POST", new RegExp(`^mcp/servers/${ID}/test$`)],
  ["PUT", new RegExp(`^mcp/servers/${ID}/(scope|credential)$`)],
  ["DELETE", new RegExp(`^mcp/servers/${ID}$`)],
  ["GET", new RegExp(`^mcp/servers/${ID}/trace$`)],
  ["POST", new RegExp(`^mcp/servers/${ID}/trace$`)],
  ["DELETE", new RegExp(`^mcp/servers/${ID}/trace$`)],
  ["GET", /^tools$/],
  ["PUT", /^tools\/[A-Za-z0-9_-]{1,50}\/permission$/],
  ["GET", /^tools\/events$/],
  ["GET", /^approvals$/],
  ["POST", new RegExp(`^approvals/${ID}/(approve|deny)$`)],
  // lembretes
  ["GET", /^lembretes$/],
  ["POST", /^lembretes$/],
  ["GET", new RegExp(`^lembretes/${ID}$`)],
  ["PUT", new RegExp(`^lembretes/${ID}(/ativo)?$`)],
  ["DELETE", new RegExp(`^lembretes/${ID}$`)],
  ["POST", new RegExp(`^lembretes/${ID}/testar$`)],
  // tarefas
  ["GET", /^(empresas|squads|projetos|tarefas)$/],
  ["POST", /^empresas\/sincronizar$/],
  ["POST", /^(squads|projetos|tarefas)$/],
  ["GET", new RegExp(`^tarefas/${ID}$`)],
  ["PUT", new RegExp(`^(squads|projetos|tarefas)/${ID}$`)],
  ["DELETE", new RegExp(`^(squads|projetos|tarefas)/${ID}$`)],
  ["POST", new RegExp(`^tarefas/${ID}/mover$`)],
  // documentos
  ["GET", /^docs\/(tree|file|search)$/],
  ["PUT", /^docs\/file$/],
  ["POST", /^docs\/(folder|delete|move|import|check)$/],
  // sites
  ["GET", /^sites$/],
  ["POST", /^sites$/],
  ["DELETE", new RegExp(`^sites/${SLUG}$`)],
  ["PUT", new RegExp(`^sites/${SLUG}/(titulo|acesso|file)$`)],
  ["GET", new RegExp(`^sites/${SLUG}/(files|file|file/versoes)$`)],
  ["POST", new RegExp(`^sites/${SLUG}/(file/delete|file/restaurar|versao)$`)],
  // evolução do código (REGRAS.md 18)
  ["GET", /^evolucao$/],
  ["POST", /^evolucao$/],
  ["POST", /^evolucao\/hml\/entrar$/],
  ["GET", new RegExp(`^evolucao/${UUID}$`)],
  ["POST", new RegExp(`^evolucao/${UUID}/(mensagens|aprovar|rejeitar|voltar)$`)],
  // usuários e configurações do sistema (só admin: o backend exige ROLE_ADMIN, REGRAS.md 19)
  ["GET", /^usuarios$/],
  ["POST", /^usuarios$/],
  ["PUT", new RegExp(`^usuarios/${ID}/(nome|ativo|chave-admin|senha)$`)],
  ["DELETE", new RegExp(`^usuarios/${ID}$`)],
  // sugestões (todos; o backend filtra: usuário vê as próprias, admin vê todas e só apaga)
  ["GET", /^sugestoes$/],
  ["POST", /^sugestoes$/],
  ["DELETE", new RegExp(`^sugestoes/${ID}$`)],
  ["GET", /^sistema\/whatsapp$/],
  ["PUT", /^sistema\/whatsapp$/],
  // notificações
  ["GET", /^notifications$/],
  // sininho: avisos que saíram por push (REGRAS.md 16)
  ["GET", /^notifications\/inbox$/],
  ["POST", /^notifications\/inbox\/lidas$/],
  ["POST", new RegExp(`^notifications/inbox/${ID}/lida$`)],
  ["DELETE", /^notifications\/inbox$/],
  ["PUT", /^notifications\/(rules|discord)$/],
  ["POST", /^notifications\/test$/],
  ["GET", /^notifications\/push\/(key|devices)$/],
  ["POST", /^notifications\/push\/(subscribe|unsubscribe)$/],
  ["DELETE", new RegExp(`^notifications/push/devices/${ID}$`)],
  // métricas (REGRAS.md 22): consumo de IA é de cada usuário; o resto o backend só entrega ao admin
  ["GET", /^metricas\/(ia|ia\/media|ia\/csv|ia\/precos|fluxo|anomalias|config|claude-code)$/],
  ["GET", /^metricas\/no\/[a-z]{2,12}$/],
  ["PUT", /^metricas\/(ia\/precos|config)$/],
  ["POST", /^metricas\/ia\/precos\/remover$/],
  ["POST", new RegExp(`^metricas/anomalias/${ID}/(silenciar|tarefa)$`)],
  // limpeza do banco (REGRAS.md 25): só o admin (conferido no backend)
  ["GET", /^metricas\/limpeza(\/inventario)?$/],
  ["PUT", /^metricas\/limpeza$/],
  ["POST", /^metricas\/limpeza\/(simular|executar)$/],
  // notícias (REGRAS.md 23): leitura, lida e favorita são de cada usuário; categorias, fontes, palavras e ajustes o backend só aceita do admin
  ["GET", /^noticias$/],
  ["GET", /^noticias\/(resumo|nao-lidas|previa)$/],
  ["PUT", new RegExp(`^noticias/${ID}/estado$`)],
  ["POST", /^noticias\/(lidas|atualizar|categorias|fontes|palavras)$/],
  ["PUT", /^noticias\/ajustes$/],
  ["PUT", new RegExp(`^noticias/(categorias|fontes|palavras)/${ID}$`)],
  ["DELETE", new RegExp(`^noticias/(categorias|fontes|palavras)/${ID}$`)],
  ["POST", new RegExp(`^noticias/fontes/${ID}/testar$`)],
  // finanças (REGRAS.md 26): tudo é do próprio usuário (o backend filtra pelo dono); só leitura no banco
  ["GET", /^financas\/(visao|config|extrato|faturas|fatura|investimentos)$/],
  ["PUT", /^financas\/credencial$/],
  ["DELETE", /^financas\/credencial$/],
  ["POST", /^financas\/(credencial\/testar|conexoes\/validar|conexoes|sincronizar|contas|lancamentos)$/],
  ["PUT", new RegExp(`^financas/(conexoes|contas|lancamentos)/${ID}$`)],
  ["DELETE", new RegExp(`^financas/(conexoes|contas|lancamentos)/${ID}$`)],
  ["PUT", new RegExp(`^financas/transacoes/${ID}/observacao$`)],
  // DevOps (REGRAS.md 24): leitura do cluster e, na fase 3, propostas com aprovação; só do admin (o backend exige ROLE_ADMIN)
  ["GET", /^devops\/clusters$/],
  ["POST", /^devops\/clusters$/],
  ["GET", new RegExp(`^devops/clusters/${ID}$`)],
  ["PUT", new RegExp(`^devops/clusters/${ID}(/padrao)?$`)],
  ["DELETE", new RegExp(`^devops/clusters/${ID}$`)],
  ["POST", new RegExp(`^devops/clusters/${ID}/(token|revogar)$`)],
  ["GET", new RegExp(`^devops/clusters/${ID}/(versao|visao|detalhe|logs|eventos-de|auditoria|ligacoes)$`)],
  ["GET", new RegExp(`^devops/clusters/${ID}/recursos/${DEVOPS_TIPO}$`)],
  // revelar o valor de UMA chave de Secret ou de uma env mascarada: POST (senha e valor nunca na URL), só admin, com senha no corpo
  ["POST", new RegExp(`^devops/clusters/${ID}/(secrets|envs)/revelar$`)],
  // escrita (fase 3): propor, aprovar (diff aprovado; senha no corpo para Secret), recusar e desfazer. Não há excluir.
  ["POST", new RegExp(`^devops/clusters/${ID}/propostas$`)],
  ["GET", /^devops\/propostas$/],
  ["GET", new RegExp(`^devops/propostas/${ID}$`)],
  ["POST", new RegExp(`^devops/propostas/${ID}/(aprovar|recusar|desfazer)$`)],
];

/** Corpo maior só onde precisa (arquivos de docs e sites, importação de pasta). */
const BIG_BODY = /^(docs\/(file|import)|sites\/[a-z0-9-]{1,40}\/file)$/;
const MAX_BODY = 64 * 1024;
const MAX_BIG_BODY = 2 * 1024 * 1024;
/** Anexo do chat (e imagem, até 5 MB): arquivo de até 7 MB em base64 (+33%); o proxy do Next aceita até 10 MB de corpo. */
const ATTACHMENT = /^agent\/(attachments|images)$/;
const MAX_ATTACHMENT_BODY = 10 * 1000 * 1000;

/** Stream da resposta do agente: o backend fecha a conexão sozinho em ~4 min e o painel reconecta; aqui só passa os bytes. */
const STREAM = new RegExp(`^agent/conversations/${UUID}/stream$`);
const STREAM_TIMEOUT_MS = 5 * 60_000;

/** Chat e ações que podem chamar MCP/GitHub demoram mais. */
const SLOW = /^(agent\/(chat|attachments|images)|approvals\/\d+\/approve|mcp\/servers(\/\d+\/refresh)?|sites\/[a-z0-9-]{1,40}\/versao|notifications\/test|lembretes\/\d+\/testar|devops\/clusters\/\d+\/propostas|devops\/propostas\/\d+\/(aprovar|desfazer)|metricas\/limpeza\/(simular|executar))$/;

/** Parâmetros de query aceitos (qualquer outro é descartado). */
const QUERY: Record<string, RegExp> = {
  after: /^\d{1,9}$/,
  limit: /^\d{1,3}$/,
  feitos: /^\d{1,3}$/,
  ativo: /^(true|false)$/,
  incluirArquivados: /^(true|false)$/,
  squadId: /^\d{1,12}$/,
  projetoId: /^\d{1,12}$/,
  status: /^(A_FAZER|FAZENDO|BLOQUEADO|FEITO)$/,
  prioridade: /^(BAIXA|MEDIA|ALTA|URGENTE)$/,
  tag: /^[^\s]{1,30}$/,
  busca: /^[^\u0000-\u001f]{1,100}$/,
  q: /^[^\u0000-\u001f]{1,100}$/,
  path: /^[^\u0000-\u001f]{1,500}$/,
  // métricas
  periodo: /^(hoje|7d|30d)$/,
  provedor: /^[a-z0-9-]{1,20}$/,
  modelo: /^[^\u0000-\u001f]{1,120}$/,
  origem: /^[a-z0-9_-]{1,30}$/,
  escopo: /^(meu|total)$/,
  filtro: /^(ativas|resolvidas|todas)$/,
  horas: /^(1|6|24|168)$/,
  // finanças
  de: /^\d{4}-\d{2}-\d{2}$/,
  ate: /^\d{4}-\d{2}-\d{2}$/,
  conta: /^\d{1,12}$/,
  fatura: /^\d{1,12}$/,
  sentido: /^(ENTRADA|SAIDA)$/,
  situacao: /^(LANCADA|PENDENTE)$/,
  fonte: /^(pluggy|manual)$/,
  pagina: /^\d{1,5}$/,
  // notícias
  leitura: /^(todas|nao_lidas|favoritas)$/,
  categoria: /^\d{1,12}$/,
  idioma: /^(PT|EN)$/,
  // devops: nomes do Kubernetes (minúsculas, dígitos, "-" e ".")
  namespace: /^[a-z0-9][a-z0-9.-]{0,252}$/,
  nome: /^[a-z0-9][a-z0-9.-]{0,252}$/,
  container: /^[a-z0-9][a-z0-9.-]{0,252}$/,
  tipo: new RegExp(`^${DEVOPS_TIPO}$`),
  estado: /^[\p{L} ·-]{1,20}$/u,
  linhas: /^\d{1,4}$/,
  anterior: /^(true|false)$/,
  historico: /^(true|false)$/,
};

// Sem ".", "/" ou "%": nada de path traversal. "_" e maiúsculas por causa das chaves de ferramenta.
const SEGMENT = /^[A-Za-z0-9_-]{1,50}$/;

function buildQuery(url: string): string {
  const out = new URLSearchParams();
  for (const [k, v] of new URL(url).searchParams) {
    const re = QUERY[k];
    if (re && re.test(v)) out.append(k, v);
  }
  const s = out.toString();
  return s ? `?${s}` : "";
}

async function handle(req: Request, method: Method, params: Promise<{ path: string[] }>) {
  const { path } = await params;
  if (!path.every((s) => SEGMENT.test(s))) {
    return NextResponse.json({ message: "Rota inválida" }, { status: 400 });
  }
  const joined = path.join("/");
  if (!ALLOWED.some(([m, re]) => m === method && re.test(joined))) {
    return NextResponse.json({ message: "Rota não permitida" }, { status: 404 });
  }
  if (method !== "GET" && !sameOrigin(req)) {
    return NextResponse.json({ message: "Origem inválida" }, { status: 403 });
  }

  const token = await getToken();
  if (!token) return NextResponse.json({ message: "Sessão expirada" }, { status: 401 });

  let body: string | undefined;
  if (method === "POST" || method === "PUT") {
    const text = await req.text();
    const max = ATTACHMENT.test(joined) ? MAX_ATTACHMENT_BODY : BIG_BODY.test(joined) ? MAX_BIG_BODY : MAX_BODY;
    if (text.length > max) return NextResponse.json({ message: "Corpo grande demais" }, { status: 413 });
    body = text || undefined;
  }

  try {
    const streaming = method === "GET" && STREAM.test(joined);
    const res = await backendFetch(`/api/${joined}${buildQuery(req.url)}`, {
      method,
      body,
      token,
      timeoutMs: streaming ? STREAM_TIMEOUT_MS : SLOW.test(joined) ? 300_000 : 30_000,
      // o navegador fechou a aba/conversa: solta a conexão com o backend (a geração do agente continua lá)
      ...(streaming ? { clientSignal: req.signal } : {}),
    });
    if (streaming && res.ok && res.body) {
      return new Response(res.body, {
        status: 200,
        headers: { "Content-Type": "text/event-stream; charset=utf-8", "Cache-Control": "no-cache, no-transform", "X-Accel-Buffering": "no" },
      });
    }
    if (res.status === 204) return new NextResponse(null, { status: 204 });
    if (res.status === 401) {
      // Token expirado ou inválido: limpa o cookie para o navegador voltar ao /login
      const out = NextResponse.json({ message: "Sessão expirada" }, { status: 401 });
      out.cookies.set(SESSION_COOKIE, "", cookieOptions(new Date(0)));
      return out;
    }
    const data = await res.text();
    return new NextResponse(data, {
      status: res.status,
      headers: { "Content-Type": res.headers.get("content-type") ?? "application/json", "Cache-Control": "no-store" },
    });
  } catch {
    return NextResponse.json({ message: "Backend indisponível" }, { status: 502 });
  }
}

type Ctx = { params: Promise<{ path: string[] }> };

export const GET = (req: Request, ctx: Ctx) => handle(req, "GET", ctx.params);
export const POST = (req: Request, ctx: Ctx) => handle(req, "POST", ctx.params);
export const PUT = (req: Request, ctx: Ctx) => handle(req, "PUT", ctx.params);
export const DELETE = (req: Request, ctx: Ctx) => handle(req, "DELETE", ctx.params);

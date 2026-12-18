import type { ChatRequest } from "./types.js";

/** Chaves de argumento que ajudam a reconhecer a etapa na tela (nunca o conteúdo de um texto longo). */
const HINT_KEYS = ["path", "caminho", "nome", "name", "titulo", "title", "query", "busca", "id"];

/** "azure_devops__criar_work_items" → "azure devops · criar work items". */
export function humanize(tool: string): string {
  return tool.replace(/^mcp__geomis__/, "").split("__").map((p) => p.replace(/_/g, " ")).join(" · ");
}

/** Texto curto da etapa para a tela: nome da ferramenta e, se houver, uma dica curta (caminho, título…). */
export function stepLabel(tool: string, args: unknown): string {
  let hint = "";
  if (args && typeof args === "object" && !Array.isArray(args)) {
    for (const k of HINT_KEYS) {
      const v = (args as Record<string, unknown>)[k];
      if (typeof v === "string" && v.trim() && v.length <= 120) {
        hint = ` ${v.replace(/[\u0000-\u001f\u007f]/g, " ").trim().slice(0, 60)}`;
        break;
      }
    }
  }
  return `${humanize(tool)}${hint}`;
}

/** Avisa o painel que uma etapa começou e devolve quem a encerra (ok ou com erro). Sem onEvent não faz nada. */
export function trackStep(req: Pick<ChatRequest, "onEvent">, id: string, tool: string, args: unknown): (ok: boolean) => void {
  const label = stepLabel(tool, args);
  req.onEvent?.({ t: "step", id, label, state: "start" });
  return (ok) => req.onEvent?.({ t: "step", id, label, state: ok ? "ok" : "erro" });
}

import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { CallToolRequestSchema, ListToolsRequestSchema } from "@modelcontextprotocol/sdk/types.js";
import type { McpSdkServerConfigWithInstance } from "@anthropic-ai/claude-agent-sdk";
import { executeTool } from "../tools.js";
import type { ToolSpec } from "../types.js";

export const SERVER_NAME = "geomis";

/**
 * Servidor MCP em processo para o Claude Agent SDK. Usa o servidor de baixo nível para repassar
 * o JSON Schema original de cada ferramenta (sem conversão). Cada chamada vira um POST ao backend.
 */
export function geomisToolServer(runId: string, tools: ToolSpec[]): McpSdkServerConfigWithInstance {
  const mcp = new McpServer({ name: SERVER_NAME, version: "0.1.0" }, { capabilities: { tools: {} } });
  const byName = new Map(tools.map((t) => [t.name, t]));

  mcp.server.setRequestHandler(ListToolsRequestSchema, async () => ({
    tools: tools.map((t) => ({
      name: t.name,
      description: t.description,
      inputSchema: t.inputSchema as { type: "object"; [k: string]: unknown },
    })),
  }));

  mcp.server.setRequestHandler(CallToolRequestSchema, async (request) => {
    const name = request.params.name;
    if (!byName.has(name)) {
      return { content: [{ type: "text" as const, text: "Ferramenta não disponível." }], isError: true };
    }
    const result = await executeTool(runId, name, request.params.arguments ?? {});
    return { content: [{ type: "text" as const, text: result.text }], isError: result.isError };
  });

  return { type: "sdk", name: SERVER_NAME, instance: mcp, timeout: 120_000 } as McpSdkServerConfigWithInstance;
}

/** Nome que o Claude enxerga: mcp__geomis__<ferramenta>. Só esses entram em allowedTools. */
export function allowedName(tool: string): string {
  return `mcp__${SERVER_NAME}__${tool}`;
}

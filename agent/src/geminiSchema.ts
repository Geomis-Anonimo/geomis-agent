import type { ToolSpec } from "./types.js";

/**
 * O Gemini (API compatível com a OpenAI) aceita só um subconjunto do JSON Schema e recusa o pedido inteiro
 * (HTTP 400) quando alguma ferramenta traz algo fora dele. Esta limpeza roda só no caminho do Gemini:
 * as ferramentas dos outros provedores seguem com o esquema original.
 */

/** Palavras do esquema que o Gemini recusa ou ignora: saem. */
const DROP = new Set([
  "$schema", "$id", "$comment", "$defs", "definitions", "additionalProperties", "patternProperties", "unevaluatedProperties",
  "propertyNames", "dependencies", "dependentRequired", "if", "then", "else", "not", "contentEncoding", "contentMediaType",
  "minLength", "maxLength", "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "multipleOf", "minItems",
  "maxItems", "uniqueItems", "minProperties", "maxProperties", "pattern", "default", "examples", "example", "title",
  "readOnly", "writeOnly", "deprecated",
]);

/** Formatos que o Gemini conhece em string; os demais saem. */
const KEEP_FORMATS = new Set(["date-time", "enum"]);

const MAX_DEPTH = 12;

type Json = Record<string, unknown>;

function isObj(v: unknown): v is Json {
  return typeof v === "object" && v !== null && !Array.isArray(v);
}

function resolveRef(ref: string, root: Json): Json | undefined {
  const m = /^#\/(\$defs|definitions)\/(.+)$/.exec(ref);
  if (!m) return undefined;
  const defs = root[m[1]!];
  const found = isObj(defs) ? defs[m[2]!] : undefined;
  return isObj(found) ? found : undefined;
}

function typeOf(node: Json): string | undefined {
  const t = node.type;
  if (typeof t === "string") return t;
  if (Array.isArray(t)) {
    const rest = t.filter((x): x is string => typeof x === "string" && x !== "null");
    return rest[0];
  }
  return undefined;
}

function clean(input: unknown, root: Json, depth: number): Json {
  if (!isObj(input) || depth > MAX_DEPTH) return { type: "string" };
  let node: Json = { ...input };

  // $ref local: copia a definição (o Gemini não resolve referências)
  if (typeof node.$ref === "string") {
    const target = resolveRef(node.$ref, root);
    const { $ref: _ref, ...rest } = node;
    node = target ? { ...target, ...rest } : rest;
  }

  // anyOf/oneOf/allOf: tira os "null" e fica com a primeira variante (as demais viram dica na descrição)
  for (const key of ["anyOf", "oneOf", "allOf"] as const) {
    const variants = node[key];
    if (!Array.isArray(variants)) continue;
    const real = variants.filter((v) => isObj(v) && v.type !== "null");
    const { [key]: _drop, ...rest } = node;
    node = rest;
    if (real.length === 0) continue;
    const first = isObj(real[0]) ? (real[0] as Json) : {};
    const others = real.slice(1).map((v) => (isObj(v) ? typeOf(v) : undefined)).filter(Boolean);
    node = { ...first, ...node };
    if (others.length > 0) {
      const d = typeof node.description === "string" ? `${node.description} ` : "";
      node.description = `${d}(também aceita: ${others.join(", ")})`.trim();
    }
  }

  // const vira enum de um valor
  if ("const" in node) {
    node.enum = [node.const];
    delete node.const;
  }

  let type = typeOf(node);
  if (type === "null") type = "string";
  const out: Json = {};
  for (const [k, v] of Object.entries(node)) {
    if (DROP.has(k) || k === "type" || k === "properties" || k === "items" || k === "required" || k === "enum" || k === "$ref" || k === "format") continue;
    out[k] = v;
  }
  if (typeof node.format === "string" && KEEP_FORMATS.has(node.format)) out.format = node.format;

  if (!type) type = isObj(node.properties) ? "object" : isObj(node.items) ? "array" : "string";

  if (Array.isArray(node.enum) && node.enum.length > 0) {
    // enum no Gemini: só texto
    out.enum = node.enum.map((e) => String(e));
    type = "string";
  }
  out.type = type;

  if (type === "object") {
    const props = isObj(node.properties) ? node.properties : {};
    const names = Object.keys(props);
    if (names.length > 0) {
      const cleaned: Json = {};
      for (const n of names) cleaned[n] = clean(props[n], root, depth + 1);
      out.properties = cleaned;
      if (Array.isArray(node.required)) {
        const req = node.required.filter((r): r is string => typeof r === "string" && r in cleaned);
        if (req.length > 0) out.required = req;
      }
    }
  } else if (type === "array") {
    out.items = clean(node.items, root, depth + 1);
  }
  return out;
}

/**
 * Esquema de parâmetros aceito pelo Gemini, ou undefined quando a ferramenta não tem parâmetros
 * (o Gemini recusa `properties: {}`; sem parâmetros, o campo `parameters` simplesmente não vai).
 */
export function geminiParameters(schema: Record<string, unknown>): Record<string, unknown> | undefined {
  const out = clean(schema, schema, 0);
  if (out.type !== "object") return undefined;
  const props = out.properties;
  if (!isObj(props) || Object.keys(props).length === 0) return undefined;
  return out;
}

/** O Gemini só aceita nomes de função começando por letra ou "_" e com até 64 caracteres. */
export const GEMINI_FUNCTION_NAME = /^[A-Za-z_][A-Za-z0-9_.:-]{0,63}$/;

/** Limite prático de funções por pedido (a OpenAI e o Gemini degradam ou recusam acima de ~128). */
export const GEMINI_MAX_TOOLS = 128;

export interface ToolSelection {
  sent: ToolSpec[];
  /** Quantas ferramentas ficaram de fora (nome inválido ou acima do limite). */
  dropped: number;
}

/**
 * Escolhe as ferramentas que vão ao Gemini. As do Geomis (nome sem "__") vêm antes das de MCP ("servidor__ferramenta"),
 * para o corte por limite tirar primeiro as de MCP. A ordem original é mantida dentro de cada grupo.
 */
export function selectGeminiTools(tools: ToolSpec[], max = GEMINI_MAX_TOOLS): ToolSelection {
  const valid = tools.filter((t) => GEMINI_FUNCTION_NAME.test(t.name));
  const internal = valid.filter((t) => !t.name.includes("__"));
  const mcp = valid.filter((t) => t.name.includes("__"));
  const sent = [...internal, ...mcp].slice(0, max);
  return { sent, dropped: tools.length - sent.length };
}

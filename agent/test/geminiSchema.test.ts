import test from "node:test";
import assert from "node:assert/strict";
import { geminiParameters, selectGeminiTools } from "../src/geminiSchema.js";

test("tira $schema, additionalProperties e limites que o Gemini recusa", () => {
  const out = geminiParameters({
    $schema: "http://json-schema.org/draft-07/schema#",
    type: "object",
    additionalProperties: false,
    properties: {
      titulo: { type: "string", maxLength: 100, minLength: 1, description: "Título" },
      itens: { type: "array", maxItems: 5, items: { type: "integer", minimum: 1 } },
    },
    required: ["titulo", "inexistente"],
  })!;
  assert.deepEqual(out, {
    type: "object",
    properties: {
      titulo: { type: "string", description: "Título" },
      itens: { type: "array", items: { type: "integer" } },
    },
    required: ["titulo"],
  });
});

test("type com null e anyOf viram um tipo só", () => {
  const out = geminiParameters({
    type: "object",
    properties: {
      a: { type: ["string", "null"] },
      b: { anyOf: [{ type: "null" }, { type: "number" }] },
      c: { anyOf: [{ type: "string" }, { type: "number" }] },
    },
  })!;
  const p = out.properties as Record<string, Record<string, unknown>>;
  assert.equal(p.a!.type, "string");
  assert.equal(p.b!.type, "number");
  assert.equal(p.c!.type, "string");
  assert.match(String(p.c!.description), /também aceita: number/);
});

test("ferramenta sem parâmetros fica sem parameters; objeto livre aninhado não leva properties vazio", () => {
  assert.equal(geminiParameters({ type: "object", properties: {} }), undefined);
  const out = geminiParameters({
    type: "object",
    properties: { campos_extras: { type: "object", additionalProperties: { type: "string" }, properties: {} } },
  })!;
  assert.deepEqual((out.properties as Record<string, unknown>).campos_extras, { type: "object" });
});

test("$ref local é copiado, const e enum numérico viram texto", () => {
  const out = geminiParameters({
    type: "object",
    $defs: { prio: { type: "integer", enum: [1, 2, 3] } },
    properties: { p: { $ref: "#/$defs/prio", description: "Prioridade" }, k: { const: "x" } },
  })!;
  const p = out.properties as Record<string, Record<string, unknown>>;
  assert.deepEqual(p.p, { type: "string", enum: ["1", "2", "3"], description: "Prioridade" });
  assert.deepEqual(p.k, { type: "string", enum: ["x"] });
  assert.equal("$defs" in out, false);
});

test("o esquema original não é alterado", () => {
  const original = { type: "object", additionalProperties: false, properties: { a: { type: ["string", "null"], maxLength: 3 } } };
  const copy = structuredClone(original);
  geminiParameters(original);
  assert.deepEqual(original, copy);
});

test("limite de ferramentas: as do Geomis ficam, as de MCP são cortadas primeiro e nomes inválidos saem", () => {
  const mk = (name: string) => ({ name, description: "", inputSchema: { type: "object" } });
  const tools = [...Array.from({ length: 100 }, (_, i) => mk(`srv__t${i}`)), ...Array.from({ length: 60 }, (_, i) => mk(`geomis_${i}`)), mk("1invalida")];
  const sel = selectGeminiTools(tools);
  assert.equal(sel.sent.length, 128);
  assert.equal(sel.dropped, 161 - 128);
  assert.equal(sel.sent.filter((t) => !t.name.includes("__")).length, 60);
  assert.ok(!sel.sent.some((t) => t.name === "1invalida"));
});

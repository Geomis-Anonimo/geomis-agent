import test from "node:test";
import assert from "node:assert/strict";
import { classifyProviderError } from "../src/errors.js";

test("falha de rede do Gemini informa o motivo", () => {
  const e = Object.assign(new Error("fetch failed"), { cause: { code: "ENOTFOUND", message: "getaddrinfo ENOTFOUND" } });
  const c = classifyProviderError("gemini", e);
  assert.equal(c.kind, "network");
  assert.match(c.message, /Conexão com o provedor Google \(Gemini\) não foi estabelecida \(.*DNS/);
});

test("redirecionamento recusado é explicado", () => {
  const c = classifyProviderError("gemini", new TypeError("fetch failed", { cause: new Error("unexpected redirect") }));
  assert.match(c.message, /redirecionamento/);
});

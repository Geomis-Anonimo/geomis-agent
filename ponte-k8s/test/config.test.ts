import { test } from "node:test";
import assert from "node:assert/strict";
import { basePonte, loadConfig } from "../src/config.js";

const TOKEN = "geo_pt_" + "a".repeat(64);
const ok = { GEOMIS_URL: "https://geomis.exemplo.com", GEOMIS_TOKEN: TOKEN, CLUSTER_NAME: "GAC", READ_ONLY: "true" };

test("config válida", () => {
  const c = loadConfig(ok);
  assert.equal(c.geomisUrl.host, "geomis.exemplo.com");
  assert.equal(c.kubeconfig, "/kube/config");
  assert.equal(c.somenteLeitura, true);
  assert.equal(loadConfig({ ...ok, READ_ONLY: "false" }).somenteLeitura, false);
});

test("recusa READ_ONLY ausente ou inválido, http fora de localhost, token ruim e URL com senha", () => {
  assert.throws(() => loadConfig({ ...ok, READ_ONLY: "nao" }), /READ_ONLY/);
  assert.throws(() => loadConfig({ ...ok, READ_ONLY: undefined }), /READ_ONLY/);
  assert.throws(() => loadConfig({ ...ok, GEOMIS_URL: "http://geomis.exemplo.com" }), /https/);
  assert.throws(() => loadConfig({ ...ok, GEOMIS_TOKEN: "x" }), /GEOMIS_TOKEN/);
  assert.throws(() => loadConfig({ ...ok, GEOMIS_URL: "https://u:p@geomis.exemplo.com" }), /usuário/);
  assert.doesNotThrow(() => loadConfig({ ...ok, GEOMIS_URL: "http://localhost:3000" }));
});

test("rotas da Ponte ficam em /api/ponte, com ou sem /api na GEOMIS_URL", () => {
  for (const u of ["https://g.exemplo.com", "https://g.exemplo.com/", "https://g.exemplo.com/api", "https://g.exemplo.com/api/"]) {
    assert.equal(basePonte(new URL(u)), "https://g.exemplo.com/api/ponte");
  }
});

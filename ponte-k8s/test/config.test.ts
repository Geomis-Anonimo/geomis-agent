import { test } from "node:test";
import assert from "node:assert/strict";
import { loadConfig } from "../src/config.js";

const TOKEN = "geo_pt_" + "a".repeat(64);
const ok = { GEOMIS_URL: "https://geomis.exemplo.com", GEOMIS_TOKEN: TOKEN, CLUSTER_NAME: "GAC", READ_ONLY: "true" };

test("config válida", () => {
  const c = loadConfig(ok);
  assert.equal(c.geomisUrl.host, "geomis.exemplo.com");
  assert.equal(c.kubeconfig, "/kube/config");
});

test("recusa READ_ONLY diferente de true, http fora de localhost, token ruim e URL com senha", () => {
  assert.throws(() => loadConfig({ ...ok, READ_ONLY: "false" }), /READ_ONLY/);
  assert.throws(() => loadConfig({ ...ok, READ_ONLY: undefined }), /READ_ONLY/);
  assert.throws(() => loadConfig({ ...ok, GEOMIS_URL: "http://geomis.exemplo.com" }), /https/);
  assert.throws(() => loadConfig({ ...ok, GEOMIS_TOKEN: "x" }), /GEOMIS_TOKEN/);
  assert.throws(() => loadConfig({ ...ok, GEOMIS_URL: "https://u:p@geomis.exemplo.com" }), /usuário/);
  assert.doesNotThrow(() => loadConfig({ ...ok, GEOMIS_URL: "http://localhost:3000" }));
});

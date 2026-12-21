import { test } from "node:test";
import assert from "node:assert/strict";
import { resumirDeployment, resumirPod } from "../src/summarize.js";

test("pod em CrashLoop com OOMKilled gera alerta", () => {
  const p = resumirPod({
    metadata: { name: "w", namespace: "prod", creationTimestamp: "2026-01-01T00:00:00Z" },
    spec: { containers: [{ name: "a" }], nodeName: "n1" },
    status: { phase: "Running", podIP: "10.0.0.1", containerStatuses: [{ ready: false, restartCount: 14, state: { waiting: { reason: "CrashLoopBackOff" } }, lastState: { terminated: { reason: "OOMKilled" } } }] },
  });
  assert.equal(p.estado, "CrashLoop");
  assert.equal(p.alerta, "CrashLoop · OOMKilled");
  assert.equal(p.reinicios, 14);
  assert.equal(p.pronto, "0/1");
});

test("pod pendente há muito tempo vira alerta; recém-criado não", () => {
  const base = { metadata: { name: "b", namespace: "hml", creationTimestamp: "2026-01-01T00:00:00Z" }, spec: { containers: [{}] }, status: { phase: "Pending" } };
  assert.equal(resumirPod(base, Date.parse("2026-01-01T00:10:00Z")).alerta, "Pendente");
  assert.equal(resumirPod(base, Date.parse("2026-01-01T00:00:30Z")).alerta, null);
});

test("deployment parcial e indisponível", () => {
  assert.equal(resumirDeployment({ metadata: { name: "d" }, spec: { replicas: 3 }, status: { readyReplicas: 1, availableReplicas: 1 } }).estado, "Parcial");
  assert.equal(resumirDeployment({ metadata: { name: "d" }, spec: { replicas: 2 }, status: {} }).estado, "Indisponível");
});

import { test } from "node:test";
import assert from "node:assert/strict";
import { mascarar, mascararObjeto } from "../src/mask.js";

test("máscara de segredos nos padrões comuns", () => {
  const log = [
    "INFO iniciando",
    "Authorization: Bearer abcdef1234567890abcdef",
    "authorization=Basic dXNlcjpwYXNz",
    "token=s3cr3tvalue123",
    'DB_PASSWORD: "hunter2hunter2"',
    "api_key=AKIA1234567890ABCDEF",
    "client_secret: xyz-987",
    "postgres://app:minhasenha@db:5432/x",
    "-----BEGIN RSA PRIVATE KEY-----\nMIIEvQIBADANBgkq\n-----END RSA PRIVATE KEY-----",
    "fim",
  ].join("\n");
  const out = mascarar(log);
  for (const s of ["abcdef1234567890abcdef", "dXNlcjpwYXNz", "s3cr3tvalue123", "hunter2hunter2", "AKIA1234567890ABCDEF", "xyz-987", "minhasenha", "MIIEvQIBADANBgkq"]) {
    assert.ok(!out.includes(s), `vazou ${s}`);
  }
  assert.ok(out.includes("INFO iniciando") && out.includes("fim"));
});

test("texto comum não muda", () => {
  const t = "09:41:08 ERROR java.lang.OutOfMemoryError: Java heap";
  assert.equal(mascarar(t), t);
});

test("objeto: env sensível, managedFields e last-applied somem", () => {
  const o: any = mascararObjeto({
    metadata: { managedFields: [{ a: 1 }], annotations: { "kubectl.kubernetes.io/last-applied-configuration": "{x}", ok: "1" } },
    spec: { containers: [{ name: "app", env: [{ name: "DB_PASSWORD", value: "hunter2" }, { name: "REGIAO", value: "sa-east-1" }] }] },
  });
  const s = JSON.stringify(o);
  assert.ok(!s.includes("hunter2") && !s.includes("managedFields") && !s.includes("last-applied"));
  assert.ok(s.includes("sa-east-1"));
});

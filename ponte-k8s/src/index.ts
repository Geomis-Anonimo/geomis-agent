import { auditoriaEmArquivo } from "./audit.js";
import { ConfigError, loadConfig } from "./config.js";
import { criarHandler } from "./handler.js";
import { clienteKube, lerKubeconfig } from "./kube.js";
import { observar } from "./watcher.js";
import { executar } from "./transport.js";
import { TIPOS, type Politica } from "./policy.js";

async function main() {
  let cfg;
  try {
    cfg = loadConfig(process.env);
  } catch (e) {
    console.error(`Configuração inválida: ${e instanceof ConfigError ? e.message : "erro"}`);
    process.exit(1);
  }
  const audit = auditoriaEmArquivo(cfg.auditFile);
  const kube = clienteKube(lerKubeconfig(cfg.kubeconfig));
  // até o Geomis dizer o contrário, nada é permitido além dos namespaces de usuário
  let politica: Politica = { namespaces: [], tipos: [...TIPOS] };
  const tratar = criarHandler(kube, audit, () => politica);

  const sinal = new AbortController();
  const empurrarBase = cfg.geomisUrl.origin + cfg.geomisUrl.pathname.replace(/\/$/, "");
  const obs = observar(
    kube,
    () => politica,
    async (tipo, itens) => {
      const res = await fetch(`${empurrarBase}/ponte/foto`, {
        method: "POST",
        redirect: "error",
        headers: { "Content-Type": "application/json", "X-Ponte-Token": cfg.token },
        body: JSON.stringify({ tipo, itens }),
        signal: AbortSignal.timeout(20_000),
      });
      if (!res.ok) throw new Error(`Geomis recusou a foto (${res.status})`);
    },
    audit,
  );
  for (const s of ["SIGINT", "SIGTERM"] as const) process.on(s, () => { obs.parar(); sinal.abort(); });
  audit.registrar("iniciou", { cluster: cfg.clusterName, somenteLeitura: true });
  console.log(`Ponte "${cfg.clusterName}" iniciada (somente leitura). Conectando em ${cfg.geomisUrl.host}…`);
  await executar(cfg, { tratar, audit, aoPolitica: (p) => { politica = { namespaces: p.namespaces ?? [], tipos: p.tipos ?? [] }; }, aoConectar: () => obs.reenviar() }, sinal.signal);
  audit.registrar("encerrou");
}

main().catch((e) => { console.error("Falha fatal:", e instanceof Error ? e.message : e); process.exit(1); });

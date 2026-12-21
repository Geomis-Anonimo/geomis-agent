import { auditoriaEmArquivo } from "./audit.js";
import { verificarAcessoSecrets, type AcessoSecrets } from "./acesso.js";
import { basePonte, ConfigError, loadConfig } from "./config.js";
import { criarHandler } from "./handler.js";
import { dentroDaJanela } from "./janela.js";
import { clienteKube, lerKubeconfig } from "./kube.js";
import { observar } from "./watcher.js";
import { executar } from "./transport.js";
import { TIPOS, type Politica } from "./policy.js";

const VERIFICA_JANELA_MS = 15_000;
const VERIFICA_ACESSO_MS = 10 * 60_000;

const dormir = (ms: number, sinal: AbortSignal) =>
  new Promise<void>((ok) => {
    const t = setTimeout(ok, ms);
    sinal.addEventListener("abort", () => { clearTimeout(t); ok(); }, { once: true });
  });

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
  // até o Geomis dizer o contrário, nada é permitido além dos namespaces de usuário (e Secrets, nunca)
  let politica: Politica = { namespaces: [], tipos: TIPOS.filter((t) => t !== "secrets") };
  const dentro = () => dentroDaJanela(cfg.janela);
  const tratar = criarHandler(kube, audit, () => politica, Date.now, dentro);

  const geral = new AbortController();
  const base = basePonte(cfg.geomisUrl);
  for (const s of ["SIGINT", "SIGTERM"] as const) process.on(s, () => geral.abort());
  audit.registrar("iniciou", { cluster: cfg.clusterName, somenteLeitura: true, janela: cfg.janela ? `${cfg.janela.inicio}-${cfg.janela.fim} ${cfg.janela.tz}` : "sempre" });
  console.log(`Ponte "${cfg.clusterName}" iniciada (somente leitura${cfg.janela ? `, janela ${cfg.janela.inicio}–${cfg.janela.fim} ${cfg.janela.tz}` : ""}). Geomis: ${cfg.geomisUrl.host}.`);

  // Cada "sessão" é uma abertura da janela. Quando a janela fecha, a sessão inteira é encerrada: termina o que estava em
  // andamento, desconecta do Geomis, para de consultar o cluster e descarta a memória (fotos e verificações). Sem exceção.
  while (!geral.signal.aborted) {
    if (!dentro()) {
      audit.registrar("fora_da_janela");
      console.log(`Fora da janela de conexão (${cfg.janela?.inicio}–${cfg.janela?.fim} ${cfg.janela?.tz}). Desconectada; sem consultar o cluster.`);
      while (!dentro() && !geral.signal.aborted) await dormir(VERIFICA_JANELA_MS, geral.signal);
      continue;
    }
    const sessao = new AbortController();
    geral.signal.addEventListener("abort", () => sessao.abort(), { once: true });
    let acesso: AcessoSecrets | undefined;
    const obs = observar(
      kube,
      () => politica,
      async (tipo, itens) => {
        if (sessao.signal.aborted || !dentro()) return;
        const res = await fetch(`${base}/foto`, {
          method: "POST",
          redirect: "error",
          headers: { "Content-Type": "application/json", "X-Ponte-Token": cfg.token },
          body: JSON.stringify({ tipo, itens }),
          signal: AbortSignal.any([sessao.signal, AbortSignal.timeout(20_000)]),
        });
        if (!res.ok) throw new Error(`Geomis recusou a foto (${res.status})`);
      },
      audit,
    );
    const conferirAcesso = async () => {
      try { acesso = await verificarAcessoSecrets(kube, politica); } catch { /* tenta de novo no próximo ciclo */ }
    };
    const timerAcesso = setInterval(() => { if (!sessao.signal.aborted) void conferirAcesso(); }, VERIFICA_ACESSO_MS);
    const vigia = setInterval(() => {
      if (!dentro()) { audit.registrar("janela_fechou"); sessao.abort(); }
    }, VERIFICA_JANELA_MS);
    try {
      await executar(cfg, {
        tratar, audit,
        aoPolitica: (p) => {
          politica = { namespaces: p.namespaces ?? [], tipos: p.tipos ?? [], secretsNamespaces: p.secretsNamespaces ?? [], revelarSecrets: p.revelarSecrets === true };
        },
        aoConectar: () => { obs.reenviar(); void conferirAcesso(); },
        extra: () => (acesso ? { acessoSecrets: acesso } : {}),
      }, sessao.signal);
    } finally {
      clearInterval(vigia);
      clearInterval(timerAcesso);
      obs.parar();
      acesso = undefined; // memória descartada
    }
  }
  audit.registrar("encerrou");
}

main().catch((e) => { console.error("Falha fatal:", e instanceof Error ? e.message : e); process.exit(1); });

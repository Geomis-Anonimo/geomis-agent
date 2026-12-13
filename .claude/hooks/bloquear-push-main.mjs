// Hook do Claude Code (PreToolUse em Bash e PowerShell): o Claude não publica na main (REGRAS.md 18.7, fase 5).
// Ele trabalha em branch e abre PR; quem aprova e faz o merge é o dono do repositório.
// Bloqueia: push para main/master (explícito, --all/--mirror, ou "git push" estando na main) e merge de PR pelo gh.
// Saída 2 = a ferramenta não roda e o motivo volta para o Claude.
import { execFileSync } from "node:child_process";

const MOTIVO_PUSH =
  "Bloqueado: o Claude não dá push na main (REGRAS.md 18.7). Crie uma branch (ex.: claude/<assunto>), " +
  "faça o push dela e abra um PR com gh pr create; o merge é do dono do repositório.";
const MOTIVO_MERGE = "Bloqueado: o merge de PR é feito só pelo dono do repositório (REGRAS.md 18.7).";

function bloquear(motivo) {
  process.stderr.write(motivo + "\n");
  process.exit(2);
}

function branchAtual(cwd) {
  try {
    return execFileSync("git", ["rev-parse", "--abbrev-ref", "HEAD"], { cwd, encoding: "utf8" }).trim();
  } catch {
    return "";
  }
}

const PROTEGIDA = /^(?:\+?(?:[^:]*:)?)(?:refs\/heads\/)?(?:main|master)$/;

let entrada = "";
process.stdin.setEncoding("utf8");
process.stdin.on("data", (c) => (entrada += c));
process.stdin.on("end", () => {
  let dados;
  try {
    dados = JSON.parse(entrada);
  } catch {
    bloquear("Bloqueado: entrada do hook ilegível; por segurança, nada roda.");
  }
  const comando = String(dados?.tool_input?.command ?? "");
  const cwd = dados?.cwd || process.cwd();

  // Merge de PR pelo gh (ou pela API) é sempre do dono
  if (/\bgh\s+pr\s+merge\b/i.test(comando) || /\bgh\s+api\b[^\n]*\/merges?\b/i.test(comando)) bloquear(MOTIVO_MERGE);

  // Cada trecho com "git ... push" (separado por ; & | ou quebra de linha)
  for (const trecho of comando.split(/[;&|\n]+/)) {
    const m = trecho.match(/\bgit(?:\.exe)?\b(.*?)\bpush\b(.*)$/i);
    if (!m) continue;
    const tokens = m[2].trim().split(/\s+/).filter(Boolean).map((t) => t.replace(/^["']|["']$/g, ""));
    if (tokens.some((t) => /^--(all|mirror)$/.test(t))) bloquear(MOTIVO_PUSH);
    // -C <dir> antes do push muda o repositório
    const dirC = m[1].match(/-C\s+("[^"]+"|'[^']+'|\S+)/);
    const repo = dirC ? dirC[1].replace(/^["']|["']$/g, "") : cwd;
    const posicionais = tokens.filter((t) => !t.startsWith("-"));
    const refspecs = posicionais.slice(1); // o 1º é o remoto
    if (refspecs.some((r) => PROTEGIDA.test(r) || /^HEAD$/i.test(r) && /^(main|master)$/.test(branchAtual(repo)))) {
      bloquear(MOTIVO_PUSH);
    }
    // Sem refspec, o git envia a branch atual
    if (refspecs.length === 0 && /^(main|master)$/.test(branchAtual(repo))) bloquear(MOTIVO_PUSH);
  }
  process.exit(0);
});

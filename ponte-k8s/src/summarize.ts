/** Resumos enxutos dos recursos (o que as listas do painel mostram). Nunca incluem env, anotações nem Secrets. */
type Obj = Record<string, any>;
export type Item = Record<string, string | number | boolean | null>;

const s = (v: unknown, max = 300): string => (typeof v === "string" ? v.slice(0, max) : v == null ? "" : String(v).slice(0, max));

export function resumirPod(p: Obj, agora = Date.now()): Item {
  const cs: Obj[] = p.status?.containerStatuses ?? [];
  const prontos = cs.filter((c) => c.ready).length;
  const total = (p.spec?.containers ?? []).length;
  const reinicios = cs.reduce((n, c) => n + (c.restartCount ?? 0), 0);
  const esperando = cs.map((c) => c.state?.waiting?.reason).filter(Boolean) as string[];
  const oom = cs.some((c) => c.lastState?.terminated?.reason === "OOMKilled" || c.state?.terminated?.reason === "OOMKilled");
  const fase = p.status?.phase;
  const criado = p.metadata?.creationTimestamp ? Date.parse(p.metadata.creationTimestamp) : agora;
  let estado = "Desconhecido";
  const alertas: string[] = [];
  if (p.metadata?.deletionTimestamp) estado = "Terminando";
  else if (esperando.includes("CrashLoopBackOff")) { estado = "CrashLoop"; alertas.push("CrashLoop"); }
  else if (esperando.some((r) => r === "ImagePullBackOff" || r === "ErrImagePull")) { estado = "ErroImagem"; alertas.push("ErroImagem"); }
  else if (fase === "Running") estado = "Rodando";
  else if (fase === "Pending") { estado = "Pendente"; if (agora - criado > 120_000) alertas.push("Pendente"); }
  else if (fase === "Succeeded") estado = "Concluído";
  else if (fase === "Failed") estado = "Falhou";
  if (oom) alertas.push("OOMKilled");
  return {
    nome: s(p.metadata?.name),
    namespace: s(p.metadata?.namespace),
    pronto: `${prontos}/${total}`,
    estado,
    reinicios,
    no: s(p.spec?.nodeName),
    containers: [...(p.spec?.initContainers ?? []), ...(p.spec?.containers ?? [])].map((c: Obj) => s(c?.name, 63)).filter(Boolean).slice(0, 20).join(","),
    ip: s(p.status?.podIP),
    alerta: alertas.length ? alertas.join(" · ") : null,
    criado: s(p.metadata?.creationTimestamp),
  };
}

export function resumirNo(n: Obj): Item {
  const pronto = (n.status?.conditions ?? []).find((c: Obj) => c.type === "Ready")?.status === "True";
  const papeis = Object.keys(n.metadata?.labels ?? {})
    .filter((k) => k.startsWith("node-role.kubernetes.io/"))
    .map((k) => k.split("/")[1])
    .join(",");
  return {
    nome: s(n.metadata?.name),
    estado: pronto ? "Pronto" : "Não pronto",
    papeis: papeis || "worker",
    versao: s(n.status?.nodeInfo?.kubeletVersion),
    criado: s(n.metadata?.creationTimestamp),
  };
}

export function resumirDeployment(d: Obj): Item {
  const desejado = d.spec?.replicas ?? 1;
  const prontos = d.status?.readyReplicas ?? 0;
  const disponiveis = d.status?.availableReplicas ?? 0;
  const estado = desejado === 0 ? "Parado" : disponiveis === 0 ? "Indisponível" : disponiveis < desejado ? "Parcial" : "OK";
  return {
    nome: s(d.metadata?.name),
    namespace: s(d.metadata?.namespace),
    pronto: `${prontos}/${desejado}`,
    atualizados: d.status?.updatedReplicas ?? 0,
    disponiveis,
    estado,
    alerta: estado === "Indisponível" ? "Indisponível" : null,
    criado: s(d.metadata?.creationTimestamp),
  };
}

export function resumirEvento(e: Obj): Item {
  const obj = e.involvedObject ?? e.regarding ?? {};
  return {
    nome: s(e.metadata?.name),
    namespace: s(e.metadata?.namespace),
    tipo: s(e.type),
    estado: s(e.type),
    motivo: s(e.reason),
    mensagem: s(e.message ?? e.note, 400),
    objeto: `${s(obj.kind, 40)}/${s(obj.name, 253)}`,
    vezes: e.count ?? e.series?.count ?? 1,
    ultima: s(e.lastTimestamp ?? e.eventTime ?? e.series?.lastObservedTime ?? e.metadata?.creationTimestamp),
  };
}

export function resumirNamespace(n: Obj): Item {
  return { nome: s(n.metadata?.name), estado: n.status?.phase === "Terminating" ? "Terminando" : "Ativo", criado: s(n.metadata?.creationTimestamp) };
}

export const RESUMIDORES: Record<string, (o: Obj) => Item> = {
  nodes: resumirNo,
  pods: (o) => resumirPod(o),
  deployments: resumirDeployment,
  events: resumirEvento,
  namespaces: resumirNamespace,
};

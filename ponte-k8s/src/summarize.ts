/** Resumos enxutos dos recursos (o que as listas do painel mostram). Nunca incluem valores de env, anotações nem valores de Secrets. */
type Obj = Record<string, any>;
export type Item = Record<string, string | number | boolean | null>;

const s = (v: unknown, max = 300): string => (typeof v === "string" ? v.slice(0, max) : v == null ? "" : String(v).slice(0, max));

/** Nomes de Secrets, ConfigMaps e PVCs que um spec de pod referencia (volumes, env, envFrom, imagePullSecrets). */
export function referencias(spec: Obj | undefined): { secrets: string[]; configmaps: string[]; pvcs: string[] } {
  const secrets = new Set<string>(), configmaps = new Set<string>(), pvcs = new Set<string>();
  const add = (set: Set<string>, v: unknown) => { if (typeof v === "string" && v) set.add(v); };
  for (const v of (spec?.volumes ?? []) as Obj[]) {
    add(secrets, v.secret?.secretName);
    add(configmaps, v.configMap?.name);
    add(pvcs, v.persistentVolumeClaim?.claimName);
    for (const src of (v.projected?.sources ?? []) as Obj[]) { add(secrets, src.secret?.name); add(configmaps, src.configMap?.name); }
  }
  for (const c of [...(spec?.initContainers ?? []), ...(spec?.containers ?? [])] as Obj[]) {
    for (const e of (c.env ?? []) as Obj[]) { add(secrets, e.valueFrom?.secretKeyRef?.name); add(configmaps, e.valueFrom?.configMapKeyRef?.name); }
    for (const e of (c.envFrom ?? []) as Obj[]) { add(secrets, e.secretRef?.name); add(configmaps, e.configMapRef?.name); }
  }
  for (const i of (spec?.imagePullSecrets ?? []) as Obj[]) add(secrets, i.name);
  return { secrets: [...secrets], configmaps: [...configmaps], pvcs: [...pvcs] };
}

const lista = (l: string[], max = 600) => l.join(",").slice(0, max);
const pares = (o: Obj | undefined, max = 600) => Object.entries(o ?? {}).map(([k, v]) => `${k}=${v}`).join(",").slice(0, max);

/** Dono do pod: "Deployment/api" (o ReplicaSet perde o sufixo do hash), "StatefulSet/db", "Job/x"... */
function donoDe(p: Obj): string {
  const ref = ((p.metadata?.ownerReferences ?? []) as Obj[]).find((r) => r.controller) ?? (p.metadata?.ownerReferences ?? [])[0];
  if (!ref?.kind || !ref?.name) return "";
  if (ref.kind === "ReplicaSet") return `Deployment/${String(ref.name).replace(/-[a-z0-9]{5,10}$/, "")}`;
  return `${s(ref.kind, 30)}/${s(ref.name, 200)}`;
}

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
  const refs = referencias(p.spec);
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
    dono: donoDe(p),
    labels: pares(p.metadata?.labels),
    pvcs: lista(refs.pvcs),
    usaSecrets: lista(refs.secrets),
    usaConfigMaps: lista(refs.configmaps),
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
  const refs = referencias(d.spec?.template?.spec);
  return {
    nome: s(d.metadata?.name),
    namespace: s(d.metadata?.namespace),
    pronto: `${prontos}/${desejado}`,
    atualizados: d.status?.updatedReplicas ?? 0,
    disponiveis,
    estado,
    alerta: estado === "Indisponível" ? "Indisponível" : null,
    criado: s(d.metadata?.creationTimestamp),
    usaSecrets: lista(refs.secrets),
    usaConfigMaps: lista(refs.configmaps),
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

/** StatefulSet e DaemonSet: pronto/desejado; alerta "Incompleto" quando faltam réplicas. */
function resumirConjunto(o: Obj, desejado: number, prontos: number): Item {
  const estado = desejado === 0 ? "Parado" : prontos >= desejado ? "OK" : prontos === 0 ? "Indisponível" : "Parcial";
  const refs = referencias(o.spec?.template?.spec);
  return {
    nome: s(o.metadata?.name),
    namespace: s(o.metadata?.namespace),
    pronto: `${prontos}/${desejado}`,
    estado,
    alerta: desejado > 0 && prontos < desejado ? "Incompleto" : null,
    criado: s(o.metadata?.creationTimestamp),
    usaSecrets: lista(refs.secrets),
    usaConfigMaps: lista(refs.configmaps),
  };
}

export const resumirStatefulSet = (o: Obj): Item => resumirConjunto(o, o.spec?.replicas ?? 1, o.status?.readyReplicas ?? 0);
export const resumirDaemonSet = (o: Obj): Item => resumirConjunto(o, o.status?.desiredNumberScheduled ?? 0, o.status?.numberReady ?? 0);

export function resumirJob(j: Obj): Item {
  const cond = (t: string) => ((j.status?.conditions ?? []) as Obj[]).some((c) => c.type === t && c.status === "True");
  const falhou = cond("Failed");
  const estado = falhou ? "Falhou" : cond("Complete") ? "Completo" : (j.status?.active ?? 0) > 0 ? "Rodando" : "Pendente";
  const refs = referencias(j.spec?.template?.spec);
  return {
    nome: s(j.metadata?.name),
    namespace: s(j.metadata?.namespace),
    pronto: `${j.status?.succeeded ?? 0}/${j.spec?.completions ?? 1}`,
    estado,
    falhas: j.status?.failed ?? 0,
    alerta: falhou ? "Job falhado" : null,
    dono: donoDe(j),
    criado: s(j.metadata?.creationTimestamp),
    usaSecrets: lista(refs.secrets),
    usaConfigMaps: lista(refs.configmaps),
  };
}

export function resumirCronJob(c: Obj): Item {
  const suspenso = c.spec?.suspend === true;
  const refs = referencias(c.spec?.jobTemplate?.spec?.template?.spec);
  return {
    nome: s(c.metadata?.name),
    namespace: s(c.metadata?.namespace),
    agenda: s(c.spec?.schedule, 60),
    estado: suspenso ? "Suspenso" : "Ativo",
    ativos: (c.status?.active ?? []).length,
    ultima: s(c.status?.lastScheduleTime),
    alerta: suspenso ? "CronJob suspenso" : null,
    criado: s(c.metadata?.creationTimestamp),
    usaSecrets: lista(refs.secrets),
    usaConfigMaps: lista(refs.configmaps),
  };
}

export function resumirConfigMap(c: Obj): Item {
  return {
    nome: s(c.metadata?.name),
    namespace: s(c.metadata?.namespace),
    chaves: Object.keys(c.data ?? {}).length + Object.keys(c.binaryData ?? {}).length,
    criado: s(c.metadata?.creationTimestamp),
  };
}

const TIPO_SECRET: Record<string, string> = {
  Opaque: "Opaque",
  "kubernetes.io/tls": "TLS",
  "kubernetes.io/dockerconfigjson": "Docker",
  "kubernetes.io/dockercfg": "Docker",
  "kubernetes.io/service-account-token": "Token",
};

/** Secret: só o tipo, os NOMES das chaves e o tamanho de cada valor em bytes. O valor é descartado aqui mesmo. */
export function resumirSecret(o: Obj): Item {
  const data = (o.data ?? {}) as Record<string, unknown>;
  const chaves = Object.entries(data).map(([k, v]) => `${k.slice(0, 80)} (${Buffer.from(String(v), "base64").length} B)`);
  const tipo = s(o.type, 80) || "Opaque";
  return {
    nome: s(o.metadata?.name),
    namespace: s(o.metadata?.namespace),
    tipoSecret: tipo,
    estado: TIPO_SECRET[tipo] ?? "Outro",
    chaves: chaves.length,
    chavesLista: chaves.join(", ").slice(0, 600),
    criado: s(o.metadata?.creationTimestamp),
  };
}

export function resumirService(o: Obj): Item {
  return {
    nome: s(o.metadata?.name),
    namespace: s(o.metadata?.namespace),
    estado: s(o.spec?.type, 30) || "ClusterIP",
    ip: s(o.spec?.clusterIP, 60),
    portas: ((o.spec?.ports ?? []) as Obj[]).map((p) => `${p.port}/${p.protocol ?? "TCP"}`).join(",").slice(0, 200),
    selector: pares(o.spec?.selector),
    criado: s(o.metadata?.creationTimestamp),
  };
}

export function resumirIngress(o: Obj): Item {
  const regras = (o.spec?.rules ?? []) as Obj[];
  const servicos = new Set<string>();
  for (const r of regras) for (const pa of (r.http?.paths ?? []) as Obj[]) if (pa.backend?.service?.name) servicos.add(String(pa.backend.service.name));
  if (o.spec?.defaultBackend?.service?.name) servicos.add(String(o.spec.defaultBackend.service.name));
  const semBackend = servicos.size === 0;
  return {
    nome: s(o.metadata?.name),
    namespace: s(o.metadata?.namespace),
    estado: semBackend ? "Sem backend" : "OK",
    hosts: regras.map((r) => s(r.host, 100)).filter(Boolean).join(",").slice(0, 300),
    servicos: lista([...servicos]),
    classe: s(o.spec?.ingressClassName, 60),
    alerta: semBackend ? "Sem backend" : null,
    criado: s(o.metadata?.creationTimestamp),
  };
}

export function resumirPvc(o: Obj, agora = Date.now()): Item {
  const fase = o.status?.phase;
  const estado = fase === "Bound" ? "Vinculado" : fase === "Pending" ? "Pendente" : fase === "Lost" ? "Perdido" : "Desconhecido";
  const criado = o.metadata?.creationTimestamp ? Date.parse(o.metadata.creationTimestamp) : agora;
  const alerta = estado === "Perdido" ? "PVC perdido" : estado === "Pendente" && agora - criado > 120_000 ? "PVC pendente" : null;
  return {
    nome: s(o.metadata?.name),
    namespace: s(o.metadata?.namespace),
    estado,
    capacidade: s(o.status?.capacity?.storage ?? o.spec?.resources?.requests?.storage, 30),
    classe: s(o.spec?.storageClassName, 100),
    volume: s(o.spec?.volumeName, 253),
    alerta,
    criado: s(o.metadata?.creationTimestamp),
  };
}

export function resumirPv(o: Obj): Item {
  const m: Record<string, string> = { Available: "Disponível", Bound: "Vinculado", Released: "Liberado", Failed: "Falhou", Pending: "Pendente" };
  const claim = o.spec?.claimRef;
  return {
    nome: s(o.metadata?.name),
    estado: m[o.status?.phase] ?? "Desconhecido",
    capacidade: s(o.spec?.capacity?.storage, 30),
    classe: s(o.spec?.storageClassName, 100),
    claim: claim ? `${s(claim.namespace, 63)}/${s(claim.name, 253)}` : "",
    reciclagem: s(o.spec?.persistentVolumeReclaimPolicy, 20),
    criado: s(o.metadata?.creationTimestamp),
  };
}

export function resumirStorageClass(o: Obj): Item {
  return {
    nome: s(o.metadata?.name),
    estado: o.metadata?.annotations?.["storageclass.kubernetes.io/is-default-class"] === "true" ? "Padrão" : "Normal",
    provisionador: s(o.provisioner, 100),
    reciclagem: s(o.reclaimPolicy, 20),
    vinculo: s(o.volumeBindingMode, 40),
    criado: s(o.metadata?.creationTimestamp),
  };
}

export const RESUMIDORES: Record<string, (o: Obj) => Item> = {
  nodes: resumirNo,
  pods: (o) => resumirPod(o),
  deployments: resumirDeployment,
  events: resumirEvento,
  namespaces: resumirNamespace,
  statefulsets: resumirStatefulSet,
  daemonsets: resumirDaemonSet,
  jobs: resumirJob,
  cronjobs: resumirCronJob,
  configmaps: resumirConfigMap,
  secrets: resumirSecret,
  services: resumirService,
  ingresses: resumirIngress,
  pvcs: (o) => resumirPvc(o),
  pvs: resumirPv,
  storageclasses: resumirStorageClass,
};

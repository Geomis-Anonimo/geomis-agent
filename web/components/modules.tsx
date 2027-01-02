"use client";

import { ConfigView } from "@/views/config";
import { DevopsView } from "@/views/devops";
import { DocsView } from "@/views/docs";
import { EvolucoesView } from "@/views/evolucoes";
import { FinancasView } from "@/views/financas";
import { LembretesView } from "@/views/lembretes";
import { McpsView } from "@/views/mcps";
import { MetricasView } from "@/views/metricas";
import { NoticiasView } from "@/views/noticias";
import { SitesView } from "@/views/sites";
import { SugestoesView } from "@/views/sugestoes";
import { TarefasView } from "@/views/tarefas";
import { UsuariosView } from "@/views/usuarios";
import { WhatsAppView } from "@/views/whatsapp";

/** Módulos do Geomis: aparecem na barra lateral e podem ser abertos como painéis na Mesa. admin: só para o admin (REGRAS.md 19). */
export const MODULES = {
  docs: { label: "Documentos", icon: "docs", href: "/docs", View: DocsView },
  financas: { label: "Finanças", icon: "carteira", href: "/financas", View: FinancasView },
  lembretes: { label: "Lembretes", icon: "lembretes", href: "/lembretes", View: LembretesView },
  tarefas: { label: "Tarefas", icon: "tarefas", href: "/tarefas", View: TarefasView },
  sites: { label: "Sites", icon: "sites", href: "/sites", View: SitesView },
  whatsapp: { label: "WhatsApp", icon: "whatsapp", href: "/whatsapp", View: WhatsAppView },
  mcps: { label: "MCPs", icon: "mcps", href: "/mcps", View: McpsView },
  noticias: { label: "Notícias", icon: "noticias", href: "/noticias", View: NoticiasView },
  metricas: { label: "Métricas", icon: "metricas", href: "/metricas", View: MetricasView },
  sugestoes: { label: "Sugestões", icon: "sugestoes", href: "/sugestoes", View: SugestoesView },
  devops: { label: "DevOps", icon: "devops", href: "/devops", View: DevopsView, admin: true },
  evolucoes: { label: "Evoluções", icon: "codigo", href: "/evolucoes", View: EvolucoesView, admin: true },
  usuarios: { label: "Usuários", icon: "usuarios", href: "/usuarios", View: UsuariosView, admin: true },
  config: { label: "Configurações", icon: "config", href: "/configuracoes", View: ConfigView },
} as const;

export type ModuleId = keyof typeof MODULES;
export const MODULE_IDS = Object.keys(MODULES) as ModuleId[];

/** Módulos que esta pessoa vê (Evoluções e Usuários só para o admin). */
export function visibleModules(admin: boolean): ModuleId[] {
  return MODULE_IDS.filter((id) => admin || !("admin" in MODULES[id] && MODULES[id].admin));
}

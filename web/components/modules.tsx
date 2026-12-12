"use client";

import { ConfigView } from "@/views/config";
import { DocsView } from "@/views/docs";
import { EvolucoesView } from "@/views/evolucoes";
import { LembretesView } from "@/views/lembretes";
import { McpsView } from "@/views/mcps";
import { SitesView } from "@/views/sites";
import { TarefasView } from "@/views/tarefas";
import { WhatsAppView } from "@/views/whatsapp";

/** Módulos do Geomis: aparecem na barra lateral e podem ser abertos como painéis na Mesa. */
export const MODULES = {
  docs: { label: "Documentos", icon: "docs", href: "/docs", View: DocsView },
  lembretes: { label: "Lembretes", icon: "lembretes", href: "/lembretes", View: LembretesView },
  tarefas: { label: "Tarefas", icon: "tarefas", href: "/tarefas", View: TarefasView },
  sites: { label: "Sites", icon: "sites", href: "/sites", View: SitesView },
  whatsapp: { label: "WhatsApp", icon: "whatsapp", href: "/whatsapp", View: WhatsAppView },
  mcps: { label: "MCPs", icon: "mcps", href: "/mcps", View: McpsView },
  evolucoes: { label: "Evoluções", icon: "codigo", href: "/evolucoes", View: EvolucoesView },
  config: { label: "Configurações", icon: "config", href: "/configuracoes", View: ConfigView },
} as const;

export type ModuleId = keyof typeof MODULES;
export const MODULE_IDS = Object.keys(MODULES) as ModuleId[];

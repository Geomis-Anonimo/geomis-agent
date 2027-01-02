"use client";

import { useEffect, useState } from "react";
import { PaneIdProvider, loadLocal, saveLocal } from "@/lib/workspace";
import { Chat } from "./chat";
import { Icon } from "./icons";
import { MODULES, type ModuleId } from "./modules";

/** Módulo em tela cheia, com o chat ao lado (a tela vira contexto do chat). */
export function ModulePage({ id }: { id: ModuleId }) {
  const [chat, setChat] = useState(false);
  useEffect(() => setChat(loadLocal("geomis_page_chat", false) && window.innerWidth >= 1024), []);
  const View = MODULES[id].View;
  function toggle(v: boolean) { setChat(v); saveLocal("geomis_page_chat", v); }
  return (
    <div className="flex h-full">
      <div className="flex min-w-0 flex-1 flex-col">
        <div className="thin-scroll min-h-0 flex-1 overflow-y-auto p-4 md:p-6">
          <div className={id === "financas" || id === "tarefas" || id === "docs" || id === "sites" || id === "evolucoes" || id === "devops" ? "h-full" : "mx-auto max-w-5xl"}>
            <PaneIdProvider id={`page-${id}`}><View /></PaneIdProvider>
          </div>
        </div>
        {/* Celular/tablet: o botão fica numa barra abaixo do conteúdo, para não cobrir botões da tela */}
        {!chat && (
          <div className="flex shrink-0 justify-end border-t border-line px-4 py-2 lg:hidden">
            <button onClick={() => toggle(true)} aria-label="Abrir chat"
              className="flex items-center gap-1.5 rounded-full bg-accent px-4 py-2 text-sm font-medium text-accent-ink shadow">
              <Icon name="chat" /> Chat
            </button>
          </div>
        )}
      </div>
      {chat ? (
        <div className="fixed inset-0 z-[70] lg:static lg:inset-auto lg:z-auto lg:w-[380px] lg:shrink-0 lg:border-l lg:border-line">
          <Chat onClose={() => toggle(false)} />
        </div>
      ) : (
        <button onClick={() => toggle(true)} aria-label="Abrir chat"
          className="fixed bottom-6 right-4 z-30 hidden items-center gap-1.5 rounded-full bg-accent px-4 py-2.5 text-sm font-medium text-accent-ink shadow-lg lg:flex">
          <Icon name="chat" /> Chat
        </button>
      )}
    </div>
  );
}

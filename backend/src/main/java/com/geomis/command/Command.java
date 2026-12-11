package com.geomis.command;

/** Comando do WhatsApp. Executado pelo Java, sem IA. */
public interface Command {

    record Context(String chatJid, String args) {}

    /** Nome completo, ex.: "/listar-monitoramentos". Padrão /<ação>-<recurso>. */
    String name();

    /** Uso mostrado no /ajuda-agente, ex.: "/remover-monitoramento <número>". */
    default String usage() { return name(); }

    String description();

    /** Devolve o texto de resposta (sem o prefixo [AGENTE]). */
    String run(Context ctx);
}

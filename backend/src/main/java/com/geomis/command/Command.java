package com.geomis.command;

/** Comando do WhatsApp. Executado pelo Java, sem IA. */
public interface Command {

    /**
     * @param chatJid        chat do WhatsApp onde o comando foi enviado
     * @param conversationId conversa ativa do chat (a ligada por /continuar-conversa, ou o próprio JID)
     */
    record Context(String chatJid, String args, String conversationId) {
        public Context(String chatJid, String args) { this(chatJid, args, chatJid); }
    }

    /** Nome completo, ex.: "/listar-monitoramentos". Padrão /<ação>-<recurso>. */
    String name();

    /** Uso mostrado no /ajuda-agente, ex.: "/remover-monitoramento <número>". */
    default String usage() { return name(); }

    String description();

    /** Devolve o texto de resposta (sem o prefixo [GEOMIS]). */
    String run(Context ctx);
}

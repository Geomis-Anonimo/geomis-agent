package com.geomis.limpeza;

import java.util.List;
import java.util.Set;

/**
 * O que o job de limpeza pode apagar, o que ele nunca toca e a classificação de toda tabela do banco (REGRAS.md 25).
 * Tabela nova precisa entrar no {@link #INVENTARIO} (há teste que falha se faltar).
 */
public final class Catalogo {
    private Catalogo() {}

    public enum Grupo { LOG, METRICA }

    /**
     * @param condicao SQL que escolhe as linhas velhas; o único parâmetro é a data de corte
     * @param chaveDias chave dos dias em limpeza_config (null = usa a retenção do agregado por hora das Métricas)
     * @param padrao dias guardados sem ajuste
     * @param permiteNunca aceita 0 = nunca apagar
     */
    public record Regra(String tabela, Grupo grupo, String rotulo, String condicao, String chaveDias, int padrao,
                        boolean permiteNunca) {}

    static final int LOG_PADRAO = 90, AUDITORIA_PADRAO = 365, LOG_MIN = 7, LOG_MAX = 3650;
    static final int METRICA_PADRAO = 180, METRICA_MIN = 30, METRICA_MAX = 180;

    private static Regra log(String tabela, String rotulo, String condicao) {
        return log(tabela, rotulo, condicao, LOG_PADRAO, false);
    }

    private static Regra log(String tabela, String rotulo, String condicao, int padrao, boolean permiteNunca) {
        return new Regra(tabela, Grupo.LOG, rotulo, condicao, "dias_" + tabela, padrao, permiteNunca);
    }

    private static Regra metrica(String tabela, String rotulo, String condicao, String chaveDias) {
        return new Regra(tabela, Grupo.METRICA, rotulo, condicao, chaveDias, METRICA_PADRAO, false);
    }

    public static final List<Regra> REGRAS = List.of(
            log("tool_event", "Chamadas a ferramentas e MCP", "created_at < ?"),
            log("tool_approval", "Aprovações já decididas", "status <> 'pending' AND coalesce(decided_at, expires_at) < ?",
                    AUDITORIA_PADRAO, false),
            log("monitor_alert", "Alertas de monitoramento", "created_at < ?"),
            log("lembrete_disparo", "Disparos de lembretes", "enviado_em < ?"),
            log("notificacao", "Notificações (sininho)", "created_at < ?"),
            log("agent_sent_message", "IDs de mensagens enviadas pelo agente", "sent_at < ?"),
            log("agent_scheduled_message", "Envios agendados enviados ou cancelados",
                    "status IN ('sent', 'canceled') AND coalesce(sent_at, send_at) < ?"),
            log("evolucao_mensagem", "Conversas de evoluções de código encerradas",
                    "criado_em < ? AND pedido_id IN (SELECT id FROM evolucao_pedido WHERE status IN ('APROVADO', 'REJEITADO'))",
                    AUDITORIA_PADRAO, true),
            log("k8s_auditoria", "Auditoria do DevOps", "em < ?", AUDITORIA_PADRAO, false),
            log("k8s_proposta", "Propostas do DevOps já decididas", "status NOT IN ('pendente', 'aplicando') AND criada_em < ?",
                    AUDITORIA_PADRAO, false),
            log("auth_session", "Sessões expiradas ou revogadas", "least(expires_at, coalesce(revoked_at, expires_at)) < ?"),
            metrica("metrica_agregado", "Infraestrutura por hora", "nivel = 'HORA' AND bucket < ?", null),
            metrica("metrica_ia_hora", "Consumo de IA por hora", "hora < ?", null),
            metrica("metrica_anomalia", "Anomalias fechadas e seus resumos", "estado = 'resolvida' AND resolvida_em < ?",
                    "dias_metrica_anomalia"),
            metrica("limpeza_rodada", "Execuções da própria limpeza", "inicio < ?", "dias_limpeza_rodada"));

    /** Documentos, dados de negócio, configurações, usuários e o que tem retenção própria: o job recusa. */
    public static final Set<String> PROTEGIDAS = Set.of(
            "doc_node", "doc_versao",
            "tarefa", "squad", "projeto", "empresa", "lembrete", "site", "site_file", "site_file_versao", "monitor_rule", "mcp_server",
            "tool_permission", "k8s_cluster", "sugestao", "evolucao_pedido",
            "app_setting", "sistema_config", "metrica_config", "metrica_preco", "limpeza_config", "notification_rule",
            "push_subscription", "agent_write_target", "whatsapp_group", "whatsapp_instancia", "agent_default_model",
            "app_user", "user_password", "ai_credential",
            "noticia", "noticia_categoria", "noticia_fonte", "noticia_palavra", "noticia_config", "noticia_estado", "noticia_aviso",
            "fin_credencial", "fin_conexao", "fin_conta", "fin_transacao", "fin_fatura", "fin_investimento",
            "flyway_schema_history");

    /** Trava: só apaga tabela que está nas regras e não está entre as protegidas. */
    static void conferir(String tabela) {
        if (PROTEGIDAS.contains(tabela) || REGRAS.stream().noneMatch(r -> r.tabela().equals(tabela))) {
            throw new IllegalStateException("A limpeza não pode tocar na tabela " + tabela + ".");
        }
    }

    public enum Classe {
        LOG("Log / histórico técnico"), METRICA("Métricas"), CONVERSA("Conversa"), NEGOCIO("Dado de negócio"), DOCUMENTOS("Documentos");

        public final String rotulo;

        Classe(String rotulo) { this.rotulo = rotulo; }
    }

    /** @param semLimite cresce sem limite e nenhuma regra ligada por padrão a cobre */
    public record Tabela(String nome, Classe classe, String colunaData, String retencao, boolean semLimite) {}

    private static Tabela t(String nome, Classe classe, String data, String retencao) {
        return new Tabela(nome, classe, data, retencao, false);
    }

    private static Tabela cresce(String nome, Classe classe, String data, String retencao) {
        return new Tabela(nome, classe, data, retencao, true);
    }

    private static final String LIMPEZA = "job de limpeza";
    private static final String NUNCA = "nunca apagado";
    private static final String COM_CONVERSA = "sai com a conversa";

    public static final List<Tabela> INVENTARIO = List.of(
            t("tool_event", Classe.LOG, "created_at", LIMPEZA),
            t("tool_approval", Classe.LOG, "decided_at / expires_at", LIMPEZA + " (só decididas)"),
            t("monitor_alert", Classe.LOG, "created_at", LIMPEZA),
            t("lembrete_disparo", Classe.LOG, "enviado_em", LIMPEZA),
            t("notificacao", Classe.LOG, "created_at", LIMPEZA + " e 100 por usuário"),
            t("agent_sent_message", Classe.LOG, "sent_at", LIMPEZA),
            t("agent_scheduled_message", Classe.LOG, "sent_at / send_at", LIMPEZA + " (só enviados e cancelados; pendentes e com falha ficam)"),
            t("evolucao_mensagem", Classe.LOG, "criado_em", LIMPEZA + " (só pedidos encerrados)"),
            t("k8s_auditoria", Classe.LOG, "em", LIMPEZA),
            t("k8s_proposta", Classe.LOG, "criada_em", LIMPEZA + " (só decididas)"),
            t("auth_session", Classe.LOG, "expires_at / revoked_at", LIMPEZA + " (só expiradas ou revogadas)"),
            t("login_code", Classe.LOG, "created_at", "própria: 1 dia"),
            t("mcp_oauth_state", Classe.LOG, "expires_at", "própria: expira em 10 min"),
            t("site_sso_code", Classe.LOG, "expires_at", "própria: expira em 60 s"),
            t("flyway_schema_history", Classe.LOG, "installed_on", NUNCA),
            t("metrica_amostra", Classe.METRICA, "ts", "própria: 7 dias"),
            t("metrica_ia_uso", Classe.METRICA, "criado_em", "própria: 7 dias"),
            t("metrica_agregado", Classe.METRICA, "bucket", "por minuto 30 dias (própria); por hora 180 dias (" + LIMPEZA + ")"),
            t("metrica_ia_hora", Classe.METRICA, "hora", LIMPEZA),
            t("metrica_anomalia", Classe.METRICA, "resolvida_em", LIMPEZA + " (só fechadas)"),
            t("limpeza_rodada", Classe.METRICA, "inicio", LIMPEZA),
            t("limpeza_execucao", Classe.METRICA, "(da rodada)", "sai com a rodada"),
            t("metrica_config", Classe.NEGOCIO, "—", NUNCA),
            t("metrica_preco", Classe.NEGOCIO, "—", NUNCA),
            t("limpeza_config", Classe.NEGOCIO, "—", NUNCA),
            cresce("agent_conversation", Classe.CONVERSA, "last_message_at", "por idade só se ligada em Ajustes"),
            t("agent_conversation_usuario", Classe.CONVERSA, "archived_at / saiu_em", COM_CONVERSA),
            cresce("conversation_message", Classe.CONVERSA, "created_at", COM_CONVERSA),
            cresce("secret_vault", Classe.CONVERSA, "criado_em", COM_CONVERSA),
            t("agent_conversation_share", Classe.CONVERSA, "—", COM_CONVERSA),
            t("whatsapp_chat_link", Classe.CONVERSA, "updated_at", COM_CONVERSA),
            t("agent_attachment", Classe.CONVERSA, "created_at", "própria: 30 dias (ou com a conversa)"),
            t("agent_image", Classe.CONVERSA, "created_at", "própria: 30 dias (ou com a conversa)"),
            t("doc_node", Classe.DOCUMENTOS, "updated_at", NUNCA),
            t("doc_versao", Classe.DOCUMENTOS, "created_at", NUNCA + " pelo job (limite de versões por arquivo)"),
            t("tarefa", Classe.NEGOCIO, "atualizada_em", NUNCA),
            t("squad", Classe.NEGOCIO, "—", NUNCA),
            t("projeto", Classe.NEGOCIO, "—", NUNCA),
            t("empresa", Classe.NEGOCIO, "—", NUNCA),
            t("lembrete", Classe.NEGOCIO, "criado_em", NUNCA),
            t("site", Classe.NEGOCIO, "atualizado_em", NUNCA),
            t("site_file", Classe.NEGOCIO, "updated_at", NUNCA),
            cresce("site_file_versao", Classe.NEGOCIO, "created_at", NUNCA + " pelo job (20 versões por arquivo)"),
            t("monitor_rule", Classe.NEGOCIO, "created_at", NUNCA),
            t("mcp_server", Classe.NEGOCIO, "created_at", NUNCA),
            t("tool_permission", Classe.NEGOCIO, "updated_at", NUNCA),
            t("k8s_cluster", Classe.NEGOCIO, "criado_em", NUNCA),
            cresce("evolucao_pedido", Classe.NEGOCIO, "criado_em", NUNCA + " (título, branch e PR)"),
            t("sugestao", Classe.NEGOCIO, "criada_em", NUNCA + " (até 200 por pessoa)"),
            t("app_setting", Classe.NEGOCIO, "updated_at", NUNCA),
            t("sistema_config", Classe.NEGOCIO, "atualizado_em", NUNCA),
            t("notification_rule", Classe.NEGOCIO, "—", NUNCA),
            t("push_subscription", Classe.NEGOCIO, "created_at", NUNCA),
            t("agent_write_target", Classe.NEGOCIO, "created_at", NUNCA),
            t("whatsapp_group", Classe.NEGOCIO, "updated_at", NUNCA + " pelo job (sincronizada)"),
            t("whatsapp_instancia", Classe.NEGOCIO, "criado_em", NUNCA),
            t("agent_default_model", Classe.NEGOCIO, "updated_at", NUNCA),
            t("app_user", Classe.NEGOCIO, "criado_em", NUNCA),
            t("user_password", Classe.NEGOCIO, "atualizada_em", NUNCA),
            t("ai_credential", Classe.NEGOCIO, "atualizado_em", NUNCA),
            t("noticia", Classe.NEGOCIO, "publicada_em", "própria: 30 dias; favoritas nunca"),
            t("noticia_estado", Classe.NEGOCIO, "—", "sai com a notícia"),
            t("noticia_aviso", Classe.NEGOCIO, "enviado_em", "sai com a notícia"),
            t("noticia_categoria", Classe.NEGOCIO, "—", NUNCA),
            t("noticia_fonte", Classe.NEGOCIO, "criada_em", NUNCA),
            t("noticia_palavra", Classe.NEGOCIO, "—", NUNCA),
            t("noticia_config", Classe.NEGOCIO, "—", NUNCA),
            t("fin_credencial", Classe.NEGOCIO, "atualizada_em", NUNCA),
            t("fin_conexao", Classe.NEGOCIO, "criada_em", NUNCA),
            t("fin_conta", Classe.NEGOCIO, "atualizada_em", NUNCA),
            cresce("fin_transacao", Classe.NEGOCIO, "data", NUNCA),
            t("fin_fatura", Classe.NEGOCIO, "vencimento", NUNCA),
            t("fin_investimento", Classe.NEGOCIO, "lido_em", NUNCA));
}

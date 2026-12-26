package com.geomis.agent;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Exclusão DEFINITIVA de uma conversa e de tudo que só existe por causa dela (REGRAS.md 11.1). É o único caminho:
 * painel, /excluir-conversa e a retenção por idade do job de limpeza. Quem chama confere o dono antes.
 * Nunca toca em Documentos nem em dados de negócio.
 */
@Component
public class ExclusaoDeConversa {
    private final JdbcTemplate jdbc;

    public ExclusaoDeConversa(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void excluir(String conversationId) {
        // anexos: os ligados à conversa e, para os de antes da ligação, os citados numa mensagem de quem os enviou
        jdbc.update("DELETE FROM agent_attachment a WHERE a.conversation_id = ? OR (a.conversation_id IS NULL AND EXISTS "
                + "(SELECT 1 FROM conversation_message m WHERE m.conversation_id = ? AND m.author = a.owner "
                + "AND position('anexo ' || a.id::text in m.content) > 0))", conversationId, conversationId);
        jdbc.update("DELETE FROM agent_image WHERE conversation_id = ?", conversationId);
        // chamadas de ferramentas e aprovações ficam só como metadados (ferramenta, quem, quando, resultado) e saem
        // pela retenção normal. Aprovação pendente expira antes: sem os argumentos, não pode mais ser executada.
        jdbc.update("UPDATE tool_approval SET status = 'expired', decided_at = now() WHERE conversation_id = ? AND status = 'pending'",
                conversationId);
        jdbc.update("UPDATE tool_approval SET conversation_id = NULL, args_json = '{}', result_summary = NULL WHERE conversation_id = ?",
                conversationId);
        jdbc.update("UPDATE tool_event SET conversation_id = NULL, args_summary = NULL, result_summary = NULL, provider = NULL, "
                + "model = NULL WHERE conversation_id = ?", conversationId);
        // envio ainda agendado é um compromisso do dono: fica, só perde a ligação com a conversa
        jdbc.update("DELETE FROM agent_scheduled_message WHERE conversation_id = ? AND status <> 'pending'", conversationId);
        jdbc.update("UPDATE agent_scheduled_message SET conversation_id = NULL WHERE conversation_id = ?", conversationId);
        jdbc.update("DELETE FROM conversation_message WHERE conversation_id = ?", conversationId);
        // compartilhamentos, estado por usuário, mapa de segredos e a ligação com o chat do WhatsApp saem por cascata
        jdbc.update("DELETE FROM agent_conversation WHERE conversation_id = ?", conversationId);
    }

    /** Liga os anexos e imagens enviados à conversa (só os do próprio remetente, e só na primeira vez). */
    @Transactional
    public void vincular(String conversationId, String owner, List<UUID> anexos, List<UUID> imagens) {
        for (UUID id : anexos) {
            jdbc.update("UPDATE agent_attachment SET conversation_id = ? WHERE id = ? AND owner = ? AND conversation_id IS NULL",
                    conversationId, id, owner);
        }
        for (UUID id : imagens) {
            jdbc.update("UPDATE agent_image SET conversation_id = ? WHERE id = ? AND owner = ? AND conversation_id IS NULL",
                    conversationId, id, owner);
        }
    }
}

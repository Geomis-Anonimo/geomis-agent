package com.geomis.tools;

import java.util.Map;

/**
 * Skill interna: um módulo do Geomis exposto ao agente como ferramenta (geomis__<nome>).
 * Passa pelo mesmo controle de permissão, registro e aprovação dos MCPs.
 * Para criar um módulo novo (lembretes, tarefas, docs, sites), basta registrar mais beans deste tipo.
 */
public interface InternalSkill {

    record Context(String conversationId, String channel) {}

    /** Nome sem prefixo, [a-z_], ex.: "listar_monitoramentos". */
    String name();

    String description();

    /** JSON Schema dos argumentos (objeto). */
    Map<String, Object> inputSchema();

    /** Permissão quando a ferramenta aparece pela primeira vez. O dono pode mudar no painel. */
    default String defaultPermission() { return ToolPolicy.ALLOW; }

    default boolean destructive() { return false; }

    /** Executa e devolve texto para o modelo. Erros de negócio: lance BusinessException. */
    String run(Map<String, Object> args, Context ctx);

    default String key() { return ToolPolicy.INTERNAL_PREFIX + "__" + name(); }

    // helpers de esquema
    static Map<String, Object> noArgs() {
        return Map.of("type", "object", "properties", Map.of(), "additionalProperties", false);
    }
}

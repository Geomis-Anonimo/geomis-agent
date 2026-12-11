package com.geomis.monitor;

import java.util.List;

/**
 * Dados de uma nova regra, vindos do modelo no WhatsApp ou do formulário do front.
 *
 * @param target nome do grupo (se isGroup) ou número do contato com DDI+DDD
 */
public record MonitorRuleInput(boolean isGroup, String target, List<String> keywords, boolean notifyMention) {}

package com.geomis.command;

/**
 * Modelo preenchido enviado pelo WhatsApp (monitoramento, tarefa, lembrete...).
 * O roteador testa todos antes de mandar a mensagem para a IA: modelo nunca gasta token.
 */
public interface TemplateHandler {
    /** A primeira linha é o cabeçalho deste modelo? */
    boolean matches(String text);

    /** Valida e salva. Devolve a resposta (sem o prefixo [GEOMIS]). */
    String handle(String text);
}

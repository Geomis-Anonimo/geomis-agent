package com.geomis.financas;

/** Falha ao falar com a Pluggy. A mensagem é segura para a tela: nunca leva segredo, apiKey nem corpo da resposta. */
public class PluggyException extends RuntimeException {
    private final int status;

    public PluggyException(int status, String mensagem) {
        super(mensagem);
        this.status = status;
    }

    /** Código HTTP da Pluggy (0 = falha de rede). */
    public int status() {
        return status;
    }
}

package com.geomis.tools;

/**
 * Ações de um módulo que também se aprovam por {@code /aprovar-acao <n>} (ex.: propostas de mudança do DevOps).
 * Os números vêm da mesma sequência das aprovações de ferramentas, então um número pertence a um só.
 */
public interface AcaoExterna {
    /** true se o número é deste módulo e do usuário atual. */
    boolean tem(long id);

    /** {@code confirmacao} é a palavra extra do comando (ex.: "parar"), ou vazio. */
    String aprovar(long id, String confirmacao);

    String recusar(long id);

    /** Linhas das ações em aberto para /listar-acoes, ou vazio. */
    String pendentes();
}

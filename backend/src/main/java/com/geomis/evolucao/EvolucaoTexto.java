package com.geomis.evolucao;

import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/** Regras puras do módulo: nome da branch e o texto que vai para o workflow. */
final class EvolucaoTexto {
    private EvolucaoTexto() {}

    /** O workflow_dispatch aceita até ~65 mil caracteres no total; fica folga para os outros campos. */
    static final int MAX_INSTRUCOES = 45_000;
    static final int MAX_MENSAGEM = 20_000;

    /**
     * Regra fixa, enviada em toda rodada (REGRAS.md 15.3): o agente de código mantém a documentação do sistema.
     * Fica aqui, e não só no prompt do workflow, porque o workflow não pode ser alterado por uma rodada do agente.
     */
    static final String REGRA_DOCUMENTACAO = """
            REGRA EXTRA 10 (documentação do sistema, obrigatória): em toda mudança de comportamento, crie ou atualize
            docs-sistema/<modulo>.md (modulo em minúsculas, números e hífen, ex.: documentos, chat-agente, evolucao-codigo).
            Um arquivo por módulo tocado (até 5). Ao aprovar, o sistema grava essa nota no README do módulo em Sistema/Módulos,
            sem chat e sem gastar tokens do dono. Formato:
            ## Estado atual  (texto completo e atual do módulo; substitui o anterior)
            ## Histórico  (uma frase do que mudou nesta rodada; o sistema põe a data e o título)
            Opcionais: ## O que faz hoje, ## Regras, ## Limitações conhecidas, ## Backlog / ideias (só linhas novas, uma por item).
            Não precisa de nota se a mudança não altera o comportamento (só teste, refatoração interna).

            """;

    static String branch(String titulo, SecureRandom rnd) {
        String s = Normalizer.normalize(titulo == null ? "" : titulo, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (s.length() > 40) s = s.substring(0, 40).replaceAll("-+$", "");
        if (s.length() < 3) s = "mudanca";
        byte[] b = new byte[3];
        rnd.nextBytes(b);
        return "agente/" + s + "-" + HexFormat.of().formatHex(b);
    }

    /**
     * Título + a conversa (mais antiga primeiro). Se passar do limite, corta as falas mais antigas,
     * mas a última fala do admin sempre vai inteira.
     */
    static String instrucoes(String titulo, int rodada, List<PedidoMensagem> conversa) {
        String head = "Pedido: " + titulo + "\nRodada " + rodada + ". Conversa com o admin (mais antiga primeiro):\n\n";
        List<String> falas = new ArrayList<>();
        for (PedidoMensagem m : conversa) falas.add("[" + m.getAutor() + "] " + m.getTexto().strip() + "\n\n");
        int total = head.length() + REGRA_DOCUMENTACAO.length();
        for (String f : falas) total += f.length();
        boolean cortou = false;
        while (total > MAX_INSTRUCOES && falas.size() > 1) {
            total -= falas.remove(0).length();
            cortou = true;
        }
        StringBuilder sb = new StringBuilder(head).append(REGRA_DOCUMENTACAO);
        if (cortou) sb.append("[sistema] (falas mais antigas omitidas por tamanho)\n\n");
        for (String f : falas) sb.append(f);
        String out = sb.toString();
        return out.length() > MAX_INSTRUCOES ? out.substring(out.length() - MAX_INSTRUCOES) : out;
    }
}

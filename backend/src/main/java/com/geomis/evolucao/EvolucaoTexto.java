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
        int total = head.length();
        for (String f : falas) total += f.length();
        boolean cortou = false;
        while (total > MAX_INSTRUCOES && falas.size() > 1) {
            total -= falas.remove(0).length();
            cortou = true;
        }
        StringBuilder sb = new StringBuilder(head);
        if (cortou) sb.append("[sistema] (falas mais antigas omitidas por tamanho)\n\n");
        for (String f : falas) sb.append(f);
        String out = sb.toString();
        return out.length() > MAX_INSTRUCOES ? out.substring(out.length() - MAX_INSTRUCOES) : out;
    }
}

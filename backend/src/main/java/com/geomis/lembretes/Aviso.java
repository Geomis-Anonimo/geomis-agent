package com.geomis.lembretes;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.List;

/** Monta o texto do aviso, no mesmo formato da API antiga. */
public final class Aviso {
    private Aviso() {}

    public record Participante(String nome, String detalhe) {}

    public static String titulo(String titulo, ZonedDateTime ocorrencia, ZonedDateTime agora) {
        long min = Math.max(0, Math.round(Duration.between(agora, ocorrencia).toSeconds() / 60.0));
        return (min == 0 ? "⏰ Agora: " : "⏰ Daqui " + min + " min: ") + titulo;
    }

    public static String corpo(String mensagem, String descricao, List<Participante> participantes, String contextoMd) {
        StringBuilder sb = new StringBuilder();
        String texto = mensagem != null && !mensagem.isBlank() ? mensagem : descricao;
        if (texto != null && !texto.isBlank()) sb.append(texto.trim());
        if (participantes != null && !participantes.isEmpty()) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append("👥 ");
            for (int i = 0; i < participantes.size(); i++) {
                Participante p = participantes.get(i);
                if (i > 0) sb.append(", ");
                sb.append(p.nome());
                if (p.detalhe() != null && !p.detalhe().isBlank()) sb.append(" (").append(p.detalhe()).append(')');
            }
        }
        if (contextoMd != null && !contextoMd.isBlank()) {
            if (sb.length() > 0) sb.append("\n");
            sb.append("📄 ").append(contextoMd);
        }
        return sb.toString();
    }
}

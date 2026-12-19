package com.geomis.noticias;

import java.util.ArrayList;
import java.util.List;

/** Texto dos avisos de palavra-chave (REGRAS.md 23.5). Puro: não envia nada. */
public final class AvisoMensagem {
    private AvisoMensagem() {}

    public static final int MAX_LINHAS = 40;
    public static final int MAX_MENSAGENS_POR_NOTICIA = 10;

    /** Uma notícia que bateu, com as palavras (já na forma cadastrada) que casaram. */
    public record Acerto(long noticiaId, String titulo, String fonte, List<String> palavras) {}

    public record Mensagem(String titulo, String corpo) {}

    /** "• [palavra] título — fonte". Com duas palavras na mesma notícia: "[java, cve]". */
    public static String linha(Acerto a) {
        return "• [" + String.join(", ", a.palavras()) + "] " + a.titulo() + " — " + a.fonte();
    }

    /** Modo padrão: tudo que bateu na busca numa mensagem só. Sem acertos, nenhuma mensagem. */
    public static List<Mensagem> porBusca(List<Acerto> acertos) {
        if (acertos.isEmpty()) return List.of();
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Acerto a : acertos) {
            if (n++ >= MAX_LINHAS) break;
            if (sb.length() > 0) sb.append('\n');
            sb.append(linha(a));
        }
        if (acertos.size() > MAX_LINHAS) sb.append("\n… e mais ").append(acertos.size() - MAX_LINHAS).append(" no módulo Notícias.");
        return List.of(new Mensagem(titulo(acertos.size()), sb.toString()));
    }

    /** Opção "uma mensagem por notícia" (até {@link #MAX_MENSAGENS_POR_NOTICIA}; o resto vai numa mensagem final). */
    public static List<Mensagem> porNoticia(List<Acerto> acertos) {
        List<Mensagem> out = new ArrayList<>();
        int i = 0;
        for (Acerto a : acertos) {
            if (i++ >= MAX_MENSAGENS_POR_NOTICIA) break;
            out.add(new Mensagem("📰 Notícia: " + String.join(", ", a.palavras()), linha(a)));
        }
        if (acertos.size() > MAX_MENSAGENS_POR_NOTICIA) {
            out.add(new Mensagem("📰 Notícias", "… e mais " + (acertos.size() - MAX_MENSAGENS_POR_NOTICIA) + " no módulo Notícias."));
        }
        return out;
    }

    public static List<Mensagem> montar(String modo, List<Acerto> acertos) {
        return "noticia".equals(modo) ? porNoticia(acertos) : porBusca(acertos);
    }

    static String titulo(int n) {
        return "📰 Notícias: " + n + (n == 1 ? " novidade nas suas palavras-chave" : " novidades nas suas palavras-chave");
    }
}

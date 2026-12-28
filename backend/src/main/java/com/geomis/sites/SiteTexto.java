package com.geomis.sites;

import java.util.ArrayList;
import java.util.List;

/** Funções puras sobre o texto de um arquivo de site: leitura em partes, busca e edição exata. */
public final class SiteTexto {
    private SiteTexto() {}

    /** Cabe no resultado de uma ferramenta (20.000) com folga para o cabeçalho. */
    public static final int PAGINA = 18_000;
    static final int CONTEXTO = 80;
    static final int MAX_OCORRENCIAS = 50;
    public static final int MAX_EDICOES = 50;

    public record Parte(int inicio, int fim, int total, String texto) {}

    public record Edicao(String atual, String novo) {}

    /** inicio e tamanho nulos = do começo, uma página. Nunca passa de {@link #PAGINA}. */
    public static Parte parte(String conteudo, Long inicio, Long tamanho) {
        int total = conteudo.length();
        int de = (int) Math.max(0, Math.min(inicio == null ? 0 : inicio, total));
        int n = tamanho == null || tamanho <= 0 ? PAGINA : (int) Math.min(tamanho, PAGINA);
        int ate = (int) Math.min(total, (long) de + n);
        return new Parte(de, ate, total, conteudo.substring(de, ate));
    }

    /** Acumula as ocorrências de vários arquivos, com contexto, sem passar do limite do resultado. */
    public static final class Busca {
        private final String texto;
        private final StringBuilder sb = new StringBuilder();
        private int total;
        private int mostradas;

        public Busca(String texto) {
            if (texto == null || texto.isEmpty()) throw new IllegalArgumentException("Informe o texto a procurar.");
            this.texto = texto;
        }

        public void arquivo(String caminho, String conteudo) {
            for (int i = conteudo.indexOf(texto); i >= 0; i = conteudo.indexOf(texto, i + texto.length())) {
                total++;
                if (mostradas >= MAX_OCORRENCIAS) continue;
                int de = Math.max(0, i - CONTEXTO);
                int ate = Math.min(conteudo.length(), i + texto.length() + CONTEXTO);
                String bloco = "\n\n--- " + caminho + " · posição " + i + " ---\n" + conteudo.substring(de, ate);
                if (sb.length() + bloco.length() > PAGINA - 300) continue;
                sb.append(bloco);
                mostradas++;
            }
        }

        public String resultado() {
            if (total == 0) return "Nenhuma ocorrência (a busca diferencia maiúsculas, acentos e espaços).";
            String topo = total + " ocorrência(s)";
            if (mostradas < total) topo += ", mostrando " + mostradas + " (refine o texto ou busque em um arquivo só)";
            return topo + "." + sb;
        }
    }

    /**
     * Aplica as edições em ordem. Cada trecho atual precisa aparecer exatamente uma vez no texto já editado pelas
     * anteriores; qualquer falha lança exceção e nada é aproveitado.
     */
    public static String editar(String conteudo, List<Edicao> edicoes) {
        if (edicoes == null || edicoes.isEmpty()) throw new IllegalArgumentException("Informe ao menos uma edição.");
        if (edicoes.size() > MAX_EDICOES) throw new IllegalArgumentException("No máximo " + MAX_EDICOES + " edições por vez.");
        String c = conteudo;
        int n = 0;
        for (Edicao e : edicoes) {
            n++;
            String atual = e.atual();
            String novo = e.novo();
            if (atual == null || atual.isEmpty() || novo == null) {
                throw new IllegalArgumentException("Edição " + n + ": informe trecho_atual (não vazio) e trecho_novo. Nada foi salvo.");
            }
            List<Integer> posicoes = posicoes(c, atual);
            // o resultado das ferramentas troca <<< e >>> por ‹‹‹ e ›››: o modelo pode devolver o trecho como viu
            if (posicoes.isEmpty() && (atual.contains("‹‹‹") || atual.contains("›››"))) {
                atual = envelope(atual);
                novo = envelope(novo);
                posicoes = posicoes(c, atual);
            }
            if (posicoes.size() != 1) {
                String dica = posicoes.isEmpty() && atual.contains("<secret_")
                        ? " Trechos com <secret_N> não casam com o arquivo: use um trecho sem o segredo." : "";
                throw new IllegalArgumentException("Edição " + n + " de " + edicoes.size() + ": o trecho_atual aparece "
                        + posicoes.size() + " vez(es) no arquivo; precisa aparecer exatamente 1. Nada foi salvo." + dica);
            }
            int i = posicoes.get(0);
            c = c.substring(0, i) + novo + c.substring(i + atual.length());
        }
        return c;
    }

    /** Todas as posições, inclusive sobrepostas ("aa" em "aaa" são duas: é ambíguo). */
    private static List<Integer> posicoes(String conteudo, String trecho) {
        List<Integer> out = new ArrayList<>();
        for (int i = conteudo.indexOf(trecho); i >= 0; i = conteudo.indexOf(trecho, i + 1)) out.add(i);
        return out;
    }

    private static String envelope(String s) {
        return s.replace("‹‹‹", "<<<").replace("›››", ">>>");
    }
}

package com.geomis.tarefas;

import java.util.*;

/**
 * Lê a árvore de Documentos e diz quais empresas, times e projetos o board deve ter (REGRAS.md, seção 14.2).
 *
 * - Pasta da raiz = empresa.
 * - Empresa "organizada" (tem INDEX.md ou algum time com projects/ ou dailies/): toda subpasta direta vira time.
 *   Projetos = pastas em <empresa>/<time>/projects/<projeto>; documento = README.md da pasta, se houver.
 * - Pasta avulsa (não segue o modelo) ou empresa sem subpasta: um time só, "Geral", com a pasta da empresa.
 */
public final class DocBoardMap {
    private DocBoardMap() {}

    public static final String GERAL = "Geral";

    public record EmpresaPasta(String pasta, String nome) {}
    /** pasta do time; no time "Geral" é a própria pasta da empresa. */
    public record TimePasta(String pasta, String nome, String empresaPasta) {}
    public record ProjetoPasta(String pasta, String nome, String timePasta, String readme) {}
    public record Mapa(List<EmpresaPasta> empresas, List<TimePasta> times, List<ProjetoPasta> projetos) {}

    /** @param folders caminhos das pastas; @param files caminhos dos arquivos (para INDEX.md e README.md). */
    public static Mapa ler(Collection<String> folders, Collection<String> files) {
        Set<String> dirs = new TreeSet<>(folders);
        Set<String> arquivos = new HashSet<>(files);
        List<EmpresaPasta> empresas = new ArrayList<>();
        List<TimePasta> times = new ArrayList<>();
        List<ProjetoPasta> projetos = new ArrayList<>();

        for (String empresa : dirs) {
            if (empresa.contains("/")) continue;
            empresas.add(new EmpresaPasta(empresa, empresa));
            List<String> subpastas = filhos(dirs, empresa);
            boolean organizada = arquivos.contains(empresa + "/INDEX.md")
                    || subpastas.stream().anyMatch(t -> dirs.contains(t + "/projects") || dirs.contains(t + "/dailies"));
            if (!organizada || subpastas.isEmpty()) {
                times.add(new TimePasta(empresa, GERAL, empresa));
                continue;
            }
            for (String time : subpastas) {
                times.add(new TimePasta(time, nome(time), empresa));
                for (String projeto : filhos(dirs, time + "/projects")) {
                    String readme = projeto + "/README.md";
                    projetos.add(new ProjetoPasta(projeto, nome(projeto), time, arquivos.contains(readme) ? readme : null));
                }
            }
        }
        return new Mapa(empresas, times, projetos);
    }

    private static List<String> filhos(Set<String> dirs, String pai) {
        String prefixo = pai + "/";
        return dirs.stream().filter(d -> d.startsWith(prefixo) && d.indexOf('/', prefixo.length()) < 0).toList();
    }

    static String nome(String pasta) {
        return pasta.substring(pasta.lastIndexOf('/') + 1);
    }

    /** Nome da pasta → slug (minúsculas, sem acento, só a-z 0-9 - _), até 60 caracteres. */
    public static String slug(String nome) {
        String s = com.geomis.common.Text.fold(nome).replaceAll("[^a-z0-9_-]+", "-").replaceAll("-{2,}", "-")
                .replaceAll("^-|-$", "");
        if (s.isEmpty()) s = "pasta";
        return s.length() > 60 ? s.substring(0, 60).replaceAll("-$", "") : s;
    }
}

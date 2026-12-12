package com.geomis.docs;

import com.geomis.tarefas.DocBoardMap;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Padrão de pastas de Documentos (o mesmo do README.md da raiz de Documentos; REGRAS.md, seção 15.1):
 *
 * <pre>
 * Empresa/
 * ├── INDEX.md, README.md, contatos.json
 * └── &lt;time&gt;/
 *     ├── dailies/AAAA-MM-DD-daily.md (+ README.md)
 *     └── projects/&lt;projeto&gt;/README.md, reunioes/AAAA-MM-DD-&lt;assunto&gt;.md, anexos/
 * </pre>
 *
 * Só avisa: quem cria (o dono na tela ou o agente) decide se segue assim mesmo.
 */
public final class DocPattern {
    private DocPattern() {}

    private static final Pattern NOME = Pattern.compile("^[a-z0-9][a-z0-9._-]*$");
    private static final Pattern DAILY = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}-daily\\.md$");
    private static final Pattern REUNIAO = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}-[a-z0-9][a-z0-9-]*\\.md$");
    /** Nomes fixos do modelo, aceitos em maiúsculas. */
    private static final Set<String> FIXOS = Set.of("README.md", "INDEX.md", "CLAUDE.md");

    /** Avisos para criar este caminho (vazio = segue o padrão). */
    public static List<String> avisos(String path, boolean folder) {
        List<String> out = new ArrayList<>();
        if (path == null || path.isBlank()) return out;
        String[] seg = path.split("/");
        String nome = seg[seg.length - 1];

        if (seg.length == 1) {
            if (!folder && !FIXOS.contains(nome)) {
                out.add("Arquivo solto na raiz: a raiz guarda as empresas (uma pasta por empresa ou projeto avulso). "
                        + "Coloque dentro de uma empresa, ex.: Empresa/" + nome);
            }
            return out; // nome da empresa é livre
        }

        // da segunda parte em diante: minúsculas, sem acento, sem espaço, com hífens
        for (int i = 1; i < seg.length; i++) {
            String s = seg[i];
            if (i == seg.length - 1 && !folder && FIXOS.contains(s)) continue;
            if (!NOME.matcher(s).matches()) {
                String ext = !folder && s.contains(".") ? s.substring(s.lastIndexOf('.')) : "";
                String base = ext.isEmpty() ? s : s.substring(0, s.length() - ext.length());
                out.add("\"" + s + "\" fora do padrão de nome (minúsculas, sem acento, sem espaço, com hífens). Sugestão: "
                        + DocBoardMap.slug(base) + ext.toLowerCase());
            }
        }

        String pai = seg[seg.length - 2];
        if (!folder && pai.equals("dailies") && !nome.equals("README.md") && !DAILY.matcher(nome).matches()) {
            out.add("Daily fora do padrão: use dailies/AAAA-MM-DD-daily.md (o índice fica em dailies/README.md).");
        }
        if (!folder && pai.equals("reunioes") && !REUNIAO.matcher(nome).matches()) {
            out.add("Ata fora do padrão: use reunioes/AAAA-MM-DD-<assunto>.md.");
        }
        if (!folder && pai.equals("projects") && seg.length == 4) {
            out.add("Arquivo direto em projects/: cada projeto é uma pasta (projects/<projeto>/README.md).");
        }
        return out;
    }
}

package com.geomis.docagente;

import com.geomis.docs.AreaAgente;
import com.geomis.docs.AreaAgenteService;
import com.geomis.docs.DocEntry;
import com.geomis.docs.DocNodeRepository;
import com.geomis.docs.DocService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Documentação do próprio agente na área fixa {@code Sistema/Módulos/} de Documentos (REGRAS.md 15.3). Um README por módulo em
 * {@code projects/<modulo>/README.md} e o índice em {@code README.md}. A área é criada pelo core, travada para o dono e só o
 * agente escreve. Tudo age no espaço do usuário atual (doc_node é separado por dono, REGRAS.md 19).
 */
@Service
public class DocAgenteService {
    /** Seções do README de cada módulo (modelo para módulo novo). */
    public static final List<String> SECOES = AreaAgenteService.SECOES;
    static final int MAX_RESUMO_LINHA = 160;

    /** pasta: a área; ativo: ela existe em Documentos; modulos: subpastas de projects/. */
    public record Estado(String pasta, boolean ativo, List<String> modulos) {}

    /** Uma linha do índice que vai no prompt. */
    public record ModuloIndice(String modulo, String resumo, String caminho) {}

    private final DocNodeRepository nodes;
    private final DocService docs;
    private final AreaAgenteService area;

    public DocAgenteService(DocNodeRepository nodes, DocService docs, AreaAgenteService area) {
        this.nodes = nodes;
        this.docs = docs;
        this.area = area;
    }

    /** Cria a área do dono atual se faltar (não lança). Chamar fora de transação somente-leitura. */
    public void garantir() {
        area.garantir();
    }

    /** A área existe para o dono atual? */
    public Optional<String> pasta() {
        return nodes.findByPath(AreaAgente.AREA).filter(n -> n.isFolder()).map(n -> AreaAgente.AREA);
    }

    public Estado estado() {
        Optional<String> ativa = pasta();
        return new Estado(AreaAgente.AREA, ativa.isPresent(), ativa.map(this::modulos).orElse(List.of()));
    }

    /** Módulos = subpastas diretas de {@code Sistema/Módulos/projects/}, em ordem alfabética (nunca uma lista fixa). */
    public List<String> modulos() {
        return pasta().map(this::modulos).orElse(List.of());
    }

    List<String> modulos(String pasta) {
        String prefixo = pasta + "/projects/";
        return docs.tree().stream()
                .filter(DocEntry::folder)
                .map(DocEntry::path)
                .filter(p -> p.startsWith(prefixo) && p.indexOf('/', prefixo.length()) < 0)
                .map(p -> p.substring(prefixo.length()))
                .sorted().toList();
    }

    public static String readmeDoModulo(String pasta, String modulo) {
        return pasta + "/projects/" + modulo + "/README.md";
    }

    public static String pastaDoModulo(String pasta, String modulo) {
        return pasta + "/projects/" + modulo;
    }

    /** Índice para o prompt: módulo, resumo de uma linha e caminho. Só isso; o README inteiro o Geomis lê com ler_doc. */
    public List<ModuloIndice> indice() {
        return modulos().stream().map(m -> {
            String caminho = readmeDoModulo(AreaAgente.AREA, m);
            String resumo = "";
            try {
                resumo = resumo(docs.read(caminho).getContent());
            } catch (RuntimeException e) {
                resumo = "(sem README ainda)";
            }
            return new ModuloIndice(m, resumo, caminho);
        }).toList();
    }

    /** Primeira linha de texto da seção "O que faz hoje" (ou do arquivo, na falta dela), sem marcação. */
    static String resumo(String markdown) {
        if (markdown == null) return "";
        String[] linhas = markdown.split("\\R");
        String achada = null;
        boolean naSecao = false;
        boolean temSecao = false;
        for (String l : linhas) {
            String t = l.strip();
            if (t.startsWith("#")) {
                naSecao = t.replaceAll("^#+\\s*", "").equalsIgnoreCase("O que faz hoje");
                temSecao |= naSecao;
                continue;
            }
            if (t.isEmpty() || t.equals("-") || t.startsWith("(a descrever")) continue;
            if (naSecao) { achada = t; break; }
            if (achada == null && !temSecao) achada = t;
        }
        if (achada == null) return "";
        String limpo = achada.replaceAll("^[-*>\\s]+", "").replaceAll("[`*_]", "").strip();
        return limpo.length() > MAX_RESUMO_LINHA ? limpo.substring(0, MAX_RESUMO_LINHA - 1) + "…" : limpo;
    }

    /** Regra fixa do prompt do Geomis (com o índice dos módulos). Vazio só se a área não pôde ser criada. */
    public Optional<String> regraDoPrompt() {
        area.garantir();
        return pasta().map(p -> regra(indice()));
    }

    static String regra(List<ModuloIndice> indice) {
        String pasta = AreaAgente.AREA;
        StringBuilder sb = new StringBuilder("Documentação do próprio agente (área " + pasta + "/ em Documentos, travada para o dono):\n");
        sb.append("- Índice dos módulos do Geomis (módulo — resumo — caminho do README):\n");
        if (indice.isEmpty()) sb.append("  (nenhum módulo ainda)\n");
        for (ModuloIndice m : indice) {
            sb.append("  - ").append(m.modulo()).append(" — ").append(m.resumo().isBlank() ? "(sem resumo)" : m.resumo())
                    .append(" — ").append(m.caminho()).append('\n');
        }
        sb.append("- Antes de responder ou agir sobre um desses módulos, leia o README dele com geomis__ler_doc. Os módulos são as subpastas de ")
                .append(pasta).append("/projects/ (veja com geomis__listar_docs; não use lista fixa). Índice geral: ").append(pasta).append("/README.md.\n");
        sb.append("- Sempre que você souber de uma mudança de comportamento de um módulo (evolução entregue, ferramenta, comando ou MCP "
                + "novo, removido ou bloqueado, limitação descoberta, decisão do dono sobre o comportamento), atualize ")
                .append(pasta).append("/projects/<modulo>/README.md: \"Estado atual\" e uma linha em \"Histórico\" (AAAA-MM-DD + o que mudou), "
                        + "e as outras seções quando for o caso. Se mudar a lista de módulos ou os limites gerais, atualize também ")
                .append(pasta).append("/README.md.\n");
        sb.append("- Antes de gravar, leia o arquivo (geomis__ler_doc) e preserve o que o dono escreveu: edite as seções, não reescreva do zero.\n");
        sb.append("- Só você escreve nessa área, e só com geomis__salvar_doc em README.md (módulo novo: ").append(pasta)
                .append("/projects/<modulo>/README.md, com as seções ")
                .append(String.join(", ", SECOES.stream().map(s -> "\"" + s + "\"").toList()))
                .append(", e avise o dono). mover_doc e apagar_doc são recusados nela. A tela não deixa o dono editar.\n");
        sb.append("- Cada gravação guarda a versão anterior. Se o dono pedir para voltar um README, use geomis__versoes_doc para listar e "
                + "geomis__restaurar_doc para restaurar.");
        return sb.toString();
    }
}

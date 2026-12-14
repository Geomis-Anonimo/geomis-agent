package com.geomis.docagente;

import com.geomis.common.BusinessException;
import com.geomis.docs.DocEntry;
import com.geomis.docs.DocNodeRepository;
import com.geomis.docs.DocPaths;
import com.geomis.docs.DocService;
import com.geomis.settings.SettingsService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Documentação do próprio agente em Documentos (REGRAS.md 15.3). Cada dono aponta uma pasta (ex.: "empresa/agente") com um
 * README por módulo em {@code <pasta>/projects/<modulo>/README.md}. Sem a configuração, ou com a pasta inexistente,
 * nada disto é ativado. Tudo age no espaço do usuário atual (app_setting e doc_node são separados por dono, REGRAS.md 19).
 */
@Service
public class DocAgenteService {
    public static final String CHAVE = "doc_agente_pasta";
    /** Seções do README de cada módulo (modelo para módulo novo). */
    public static final List<String> SECOES = List.of("O que faz hoje", "Regras", "Limitações conhecidas",
            "Backlog / ideias", "Estado atual", "Histórico");

    /** pasta: o que o dono configurou; ativo: a pasta existe em Documentos; modulos: subpastas de projects/. */
    public record Estado(String pasta, boolean ativo, List<String> modulos) {}

    private final SettingsService settings;
    private final DocNodeRepository nodes;
    private final DocService docs;

    public DocAgenteService(SettingsService settings, DocNodeRepository nodes, DocService docs) {
        this.settings = settings;
        this.nodes = nodes;
        this.docs = docs;
    }

    /** Pasta configurada e existente em Documentos; vazio quando não há configuração ou a pasta não existe. */
    public Optional<String> pasta() {
        return settings.get(CHAVE).flatMap(p -> nodes.findByPath(p).filter(n -> n.isFolder()).map(n -> p));
    }

    public Estado estado() {
        String conf = settings.get(CHAVE).orElse("");
        Optional<String> ativa = pasta();
        return new Estado(conf, ativa.isPresent(), ativa.map(this::modulos).orElse(List.of()));
    }

    @org.springframework.transaction.annotation.Transactional
    public Estado salvar(String raw) {
        String v = raw == null ? "" : raw.strip();
        if (v.isEmpty()) {
            settings.set(CHAVE, "");
            return estado();
        }
        try {
            settings.set(CHAVE, DocPaths.normalize(v));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(e.getMessage());
        }
        return estado();
    }

    /** Módulos = subpastas diretas de {@code <pasta>/projects/}, em ordem alfabética (nunca uma lista fixa). */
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

    /** Regra fixa do prompt do Geomis. Só existe com a pasta configurada e existente. */
    public Optional<String> regraDoPrompt() {
        return pasta().map(DocAgenteService::regra);
    }

    static String regra(String pasta) {
        return "Documentação do próprio agente (pasta \"" + pasta + "\" em Documentos):\n"
                + "- Cada módulo do Geomis tem um README em " + pasta + "/projects/<modulo>/README.md; o índice geral é "
                + pasta + "/README.md. Os módulos são as subpastas de " + pasta + "/projects/ (veja com geomis__listar_docs; "
                + "não use lista fixa).\n"
                + "- Sempre que você souber de uma mudança de comportamento de um módulo (evolução entregue, ferramenta, comando ou MCP "
                + "novo, removido ou bloqueado, limitação descoberta, decisão do dono sobre o comportamento), atualize "
                + pasta + "/projects/<modulo>/README.md: \"Estado atual\" e uma linha em \"Histórico\" (AAAA-MM-DD + o que mudou), "
                + "e as outras seções quando for o caso. Se mudar a lista de módulos ou os limites gerais, atualize também "
                + pasta + "/README.md.\n"
                + "- Antes de gravar, leia o arquivo (geomis__ler_doc) e preserve o que o dono escreveu: edite as seções, não "
                + "reescreva do zero.\n"
                + "- Módulo sem README: crie a partir das seções " + String.join(", ", SECOES.stream().map(s -> "\"" + s + "\"").toList())
                + " e avise o dono.";
    }
}

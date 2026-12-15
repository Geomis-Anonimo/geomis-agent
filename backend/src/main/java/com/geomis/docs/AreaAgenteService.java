package com.geomis.docs;

import com.geomis.settings.SettingsService;
import com.geomis.usuarios.Atual;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Cria, para cada dono, a área {@code geomis/agente/} de Documentos (REGRAS.md 15.3) e migra a pasta configurada na rodada 1.
 * Tudo roda como o usuário atual (doc_node é separado por dono, REGRAS.md 19).
 */
@Service
public class AreaAgenteService {
    private static final Logger log = LoggerFactory.getLogger(AreaAgenteService.class);
    /** Chave da configuração antiga (rodada 1). Só é lida na migração e depois zerada. */
    static final String CHAVE_ANTIGA = "doc_agente_pasta";
    /** Módulos que já existem no agente: nascem com o modelo de seções. */
    static final List<String> MODULOS_INICIAIS = List.of("chat-agente", "evolucao-codigo");
    public static final List<String> SECOES = List.of("O que faz hoje", "Regras", "Limitações conhecidas",
            "Backlog / ideias", "Estado atual", "Histórico");

    private final DocService docs;
    private final DocNodeRepository nodes;
    private final SettingsService settings;

    public AreaAgenteService(DocService docs, DocNodeRepository nodes, SettingsService settings) {
        this.docs = docs;
        this.nodes = nodes;
        this.settings = settings;
    }

    public boolean existe() {
        return nodes.existsByPath(AreaAgente.INDICE);
    }

    /** Garante a área do dono atual. Barato quando ela já existe. Nunca lança: a documentação não pode quebrar o resto. */
    public synchronized void garantir() {
        try {
            if (existe()) return;
            boolean migrou = migrarPastaAntiga();
            if (!nodes.existsByPath(AreaAgente.PROJETOS)) docs.criarPastaDoSistema(AreaAgente.PROJETOS);
            if (!migrou) for (String m : MODULOS_INICIAIS) docs.writeAgente(readme(m), modeloModulo(m));
            if (!existe()) docs.writeAgente(AreaAgente.INDICE, modeloIndice());
        } catch (RuntimeException e) {
            log.warn("Não consegui preparar a área geomis/agente: {}", e.getMessage());
        }
    }

    /** Dono que configurou uma pasta na rodada 1: o conteúdo vai para a área pelo mesmo fluxo de mover (time, projetos, tarefas e lembretes acompanham). */
    private boolean migrarPastaAntiga() {
        Optional<String> antiga = settings.get(CHAVE_ANTIGA);
        if (antiga.isEmpty()) return false;
        String pasta;
        try {
            pasta = DocPaths.normalize(antiga.get());
        } catch (IllegalArgumentException e) {
            settings.set(CHAVE_ANTIGA, "");
            return false;
        }
        if (AreaAgente.reservado(pasta) || !nodes.findByPath(pasta).map(DocNode::isFolder).orElse(false)) {
            settings.set(CHAVE_ANTIGA, "");
            return false;
        }
        docs.moverDoSistema(pasta, AreaAgente.AREA);
        settings.set(CHAVE_ANTIGA, "");
        log.info("Documentação do agente migrada para {}", AreaAgente.AREA);
        return true;
    }

    /** Ao subir, prepara a área de todo dono que já tem documentos (o board passa a ter o time "agente" e os projetos). */
    @EventListener(ApplicationReadyEvent.class)
    public void aoSubir() {
        try {
            for (String owner : Atual.sistema(nodes::owners)) Atual.como(owner, this::garantir);
        } catch (RuntimeException e) {
            log.warn("Preparar a área geomis/agente na subida falhou: {}", e.getMessage());
        }
    }

    static String readme(String modulo) {
        return AreaAgente.PROJETOS + "/" + modulo + "/README.md";
    }

    static String modeloModulo(String modulo) {
        StringBuilder sb = new StringBuilder("# ").append(modulo).append("\n\n");
        for (String s : SECOES) {
            sb.append("## ").append(s).append("\n");
            sb.append(s.equals("O que faz hoje") ? "(a descrever)\n\n" : s.equals("Histórico") ? "- (sem entradas ainda)\n\n" : "-\n\n");
        }
        return sb.toString().stripTrailing() + "\n";
    }

    static String modeloIndice() {
        return "# Documentação do agente\n\n"
                + "Área mantida pelo agente (somente leitura para o dono). Um README por módulo em `projects/<modulo>/README.md`, "
                + "com as seções: " + String.join(", ", SECOES) + ".\n\n"
                + "## Módulos\n"
                + MODULOS_INICIAIS.stream().map(m -> "- " + m + ": (a descrever)\n").reduce("", String::concat) + "\n"
                + "## Limites gerais\n-\n";
    }
}

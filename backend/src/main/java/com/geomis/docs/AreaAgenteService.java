package com.geomis.docs;

import com.geomis.settings.SettingsService;
import com.geomis.usuarios.Atual;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Cria, para cada dono, a área {@code Sistema/Módulos/} de Documentos (REGRAS.md 15.3), com um README por módulo existente, e migra a área da rodada 2 ({@code geomis/agente}) e a pasta configurada na rodada 1.
 * Tudo roda como o usuário atual (doc_node é separado por dono, REGRAS.md 19).
 */
@Service
public class AreaAgenteService {
    private static final Logger log = LoggerFactory.getLogger(AreaAgenteService.class);
    /** Chave da configuração antiga (rodada 1). Só é lida na migração e depois zerada. */
    static final String CHAVE_ANTIGA = "doc_agente_pasta";
    /**
     * Todos os módulos que já existem no Geomis (slug → resumo de uma linha, com a seção do REGRAS.md). Cada um nasce com o modelo de
     * seções se ainda não tiver README. Módulo novo no produto entra aqui na mesma evolução; README existente nunca é sobrescrito.
     */
    static final Map<String, String> MODULOS_INICIAIS = new LinkedHashMap<>();
    static {
        MODULOS_INICIAIS.put("chat-agente", "Conversa com o Geomis (painel e WhatsApp), modelos, anexos e prompt de sistema (REGRAS 9, 11, 13.2).");
        MODULOS_INICIAIS.put("comandos", "Comandos de barra (/) tratados antes da IA no WhatsApp e no chat (REGRAS 5).");
        MODULOS_INICIAIS.put("documentos", "Arquivos de texto do dono em pastas, busca, importação e a área Sistema/Módulos (REGRAS 15.1, 15.3).");
        MODULOS_INICIAIS.put("evolucao-codigo", "Pedidos de mudança no código pelo painel: rodadas, homologação, aprovação e voltar versão (REGRAS 18).");
        MODULOS_INICIAIS.put("monitoramento", "Monitoramento de grupos do WhatsApp com modelos de aviso, tarefa e lembrete (REGRAS 6).");
        MODULOS_INICIAIS.put("notificacoes", "Avisos ao dono pelos canais configurados, por tipo de evento (REGRAS 16).");
        MODULOS_INICIAIS.put("sites", "Sites publicados por subdomínio a partir de repositórios (REGRAS 15.2).");
        MODULOS_INICIAIS.put("skills-mcp", "Skills internas e MCPs que o Geomis usa, com permissões e aprovações (REGRAS 12).");
        MODULOS_INICIAIS.put("sugestoes", "Sugestões dos usuários para o admin (REGRAS 20).");
        MODULOS_INICIAIS.put("tarefas-lembretes", "Board de tarefas por empresa, time e projeto, e lembretes (REGRAS 14).");
        MODULOS_INICIAIS.put("usuarios", "Usuários, login, admin e isolamento por dono (REGRAS 10.4, 19).");
        MODULOS_INICIAIS.put("whatsapp", "Conexão do WhatsApp, grupo do agente e separação dono × agente (REGRAS 4).");
    }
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
            if (!migrarAreaDaRodada2()) migrarPastaAntiga();
            if (!nodes.existsByPath(AreaAgente.PROJETOS)) docs.criarPastaDoSistema(AreaAgente.PROJETOS);
            completarModulos();
            if (!existe()) docs.writeAgente(AreaAgente.INDICE, modeloIndice());
        } catch (RuntimeException e) {
            log.warn("Não consegui preparar a área Sistema/Módulos: {}", e.getMessage());
        }
    }

    /** Cria o README (modelo de seções) de todo módulo conhecido que ainda não tem um. Nunca sobrescreve. */
    public synchronized void completarModulos() {
        try {
            for (String m : MODULOS_INICIAIS.keySet()) {
                if (!nodes.existsByPath(readme(m))) docs.writeAgente(readme(m), modeloModulo(m, MODULOS_INICIAIS.get(m)));
            }
        } catch (RuntimeException e) {
            log.warn("Não consegui completar os módulos de {}: {}", AreaAgente.AREA, e.getMessage());
        }
    }

    /** Área da rodada 2 ({@code geomis/agente}): vai para {@code Sistema/Módulos} pelo fluxo de mover (board, tarefas, lembretes e versões acompanham). */
    private boolean migrarAreaDaRodada2() {
        if (!nodes.findByPath(AreaAgente.AREA_ANTIGA).map(DocNode::isFolder).orElse(false)) return false;
        docs.moverDoSistema(AreaAgente.AREA_ANTIGA, AreaAgente.AREA);
        log.info("Documentação do agente migrada de {} para {}", AreaAgente.AREA_ANTIGA, AreaAgente.AREA);
        if (nodes.subtree("geomis").size() == 1) docs.delete("geomis"); // sobrou só a pasta vazia da rodada 2
        return true;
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
            for (String owner : Atual.sistema(nodes::owners)) Atual.como(owner, () -> { garantir(); completarModulos(); });
        } catch (RuntimeException e) {
            log.warn("Preparar a área Sistema/Módulos na subida falhou: {}", e.getMessage());
        }
    }

    static String readme(String modulo) {
        return AreaAgente.PROJETOS + "/" + modulo + "/README.md";
    }

    static String modeloModulo(String modulo) {
        return modeloModulo(modulo, null);
    }

    static String modeloModulo(String modulo, String resumo) {
        StringBuilder sb = new StringBuilder("# ").append(modulo).append("\n\n");
        for (String s : SECOES) {
            sb.append("## ").append(s).append("\n");
            sb.append(s.equals("O que faz hoje") ? (resumo == null ? "(a descrever)" : resumo) + "\n\n" : s.equals("Histórico") ? "- (sem entradas ainda)\n\n" : "-\n\n");
        }
        return sb.toString().stripTrailing() + "\n";
    }

    static String modeloIndice() {
        return "# Documentação do agente\n\n"
                + "Área mantida pelo agente (somente leitura para o dono). Um README por módulo em `projects/<modulo>/README.md`, "
                + "com as seções: " + String.join(", ", SECOES) + ".\n\n"
                + "## Módulos\n"
                + MODULOS_INICIAIS.entrySet().stream().map(m -> "- " + m.getKey() + ": " + m.getValue() + "\n").reduce("", String::concat) + "\n"
                + "## Limites gerais\n-\n";
    }
}

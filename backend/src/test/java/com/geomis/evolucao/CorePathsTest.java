package com.geomis.evolucao;

import com.geomis.evolucao.CorePaths.Change;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CorePathsTest {
    final CorePaths core = CorePaths.load();

    @Test
    void pipelineInfraEDependenciasSaoCore() {
        assertTrue(core.isCore(".github/workflows/ci.yml"));
        assertTrue(core.isCore(".github/dependabot.yml"));
        assertTrue(core.isCore("deploy/k8s/base/agent.yaml"));
        assertTrue(core.isCore("scripts/deploy-vps.sh"));
        assertTrue(core.isCore("web/Dockerfile"));
        assertTrue(core.isCore("Dockerfile"));
        assertTrue(core.isCore("web/package.json"));
        assertTrue(core.isCore("agent/package-lock.json"));
        assertTrue(core.isCore("backend/pom.xml"));
        assertTrue(core.isCore("REGRAS.md"));
    }

    @Test
    void segurancaEOProprioModuloSaoCore() {
        assertTrue(core.isCore("backend/src/main/java/com/geomis/config/SecurityConfig.java"));
        assertTrue(core.isCore("backend/src/main/java/com/geomis/auth/LoginService.java"));
        assertTrue(core.isCore("backend/src/main/java/com/geomis/tools/ToolPolicy.java"));
        assertTrue(core.isCore("backend/src/main/java/com/geomis/whatsapp/SendPolicy.java"));
        assertTrue(core.isCore("web/app/api/bff/[...path]/route.ts"));
        assertTrue(core.isCore("web/proxy.ts"));
        assertTrue(core.isCore("agent/src/providers/claude.ts"));
        assertTrue(core.isCore("backend/src/main/java/com/geomis/evolucao/CorePaths.java"));
        assertTrue(core.isCore("backend/src/main/resources/evolucao/core-paths.txt"));
        assertTrue(core.isCore("./WEB/PROXY.TS"));
    }

    @Test
    void funcionalidadesNaoSaoCore() {
        assertFalse(core.isCore("web/views/tarefas.tsx"));
        assertFalse(core.isCore("web/components/chat.tsx"));
        assertFalse(core.isCore("web/app/globals.css"));
        assertFalse(core.isCore("web/app/(painel)/tarefas/page.tsx"));
        assertFalse(core.isCore("backend/src/main/java/com/geomis/tarefas/TarefaController.java"));
        assertFalse(core.isCore("backend/src/main/java/com/geomis/whatsapp/WhatsAppController.java"));
        assertFalse(core.isCore("backend/src/test/java/com/geomis/tarefas/AlgumTest.java"));
        assertFalse(core.isCore("README.md"));
        assertFalse(core.isCore("web/lib/markdown.tsx"));
    }

    @Test
    void migracaoNovaPodeExistenteNao() {
        String nova = CorePaths.MIGRATIONS + "V11__colunas_do_kanban.sql";
        String velha = CorePaths.MIGRATIONS + "V9__empresas_e_board_pelos_documentos.sql";
        assertTrue(core.violations(List.of(new Change(nova, "added"))).isEmpty());
        assertEquals(1, core.violations(List.of(new Change(velha, "modified"))).size());
        assertEquals(1, core.violations(List.of(new Change(velha, "removed"))).size());
        assertEquals(1, core.violations(List.of(new Change(nova, "renamed", velha))).size());
    }

    @Test
    void renomearParaForaDoCoreTambemConta() {
        var v = core.coreFiles(List.of(
                new Change("web/views/tarefas.tsx", "modified"),
                new Change("web/lib/sessao-velha.ts", "renamed", "web/lib/session.ts")));
        assertEquals(List.of("web/lib/session.ts -> web/lib/sessao-velha.ts"), v);
    }

    @Test
    void coreNaoBloqueiaSoAvisa() {
        var mudancas = List.of(
                new Change(".github/workflows/ci.yml", "modified"),
                new Change("backend/src/main/java/com/geomis/agent/ConversationService.java", "modified"),
                new Change("web/views/tarefas.tsx", "modified"));
        assertTrue(core.violations(mudancas).isEmpty());
        assertEquals(List.of(".github/workflows/ci.yml", "backend/src/main/java/com/geomis/agent/ConversationService.java"),
                core.coreFiles(mudancas));
        assertTrue(core.coreFiles(List.of(new Change("web/views/tarefas.tsx", "modified"))).isEmpty());
    }

    @Test
    void globs() {
        assertTrue(CorePaths.glob("**/Dockerfile").matcher("Dockerfile").matches());
        assertTrue(CorePaths.glob("**/Dockerfile").matcher("a/b/Dockerfile").matches());
        assertFalse(CorePaths.glob("**/Dockerfile").matcher("a/MeuDockerfile").matches());
        assertTrue(CorePaths.glob("backend/mvnw*").matcher("backend/mvnw.cmd").matches());
        assertFalse(CorePaths.glob("backend/mvnw*").matcher("backend/mvnw/x").matches());
        assertThrows(IllegalStateException.class, () -> new CorePaths(List.of("# só comentário", "")));
    }
}

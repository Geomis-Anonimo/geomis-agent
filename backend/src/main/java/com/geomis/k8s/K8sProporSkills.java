package com.geomis.k8s;

import com.geomis.common.BusinessException;
import com.geomis.common.Text;
import com.geomis.tools.AcaoExterna;
import com.geomis.tools.InternalSkill;
import com.geomis.tools.MiniJson;
import com.geomis.tools.ToolPolicy;
import com.geomis.usuarios.Atual;
import com.geomis.usuarios.UsuarioService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.*;
import java.util.function.Function;

/**
 * Chat e WhatsApp da escrita (fase 3, REGRAS.md 24). As ferramentas k8s_propor_* SÓ criam a proposta: nenhuma aplica nada,
 * e não existe ferramenta de editar Secret. Para escrever, com mais de um cluster o agente pergunta qual (o cluster padrão
 * NÃO vale). Aprovar é do dono: no painel ou por /aprovar-acao (Secret nunca).
 */
@Configuration
public class K8sProporSkills {
    private static Map<String, Object> str(String desc) {
        return Map.of("type", "string", "maxLength", 400, "description", desc);
    }

    private static Map<String, Object> mapa(String desc) {
        return Map.of("type", "object", "additionalProperties", Map.of("type", "string", "maxLength", 4000), "description", desc);
    }

    /** Cluster para escrita: nunca escolhe sozinho. */
    private static Cluster cluster(ClusterService svc, String nome) {
        List<Cluster> todos = svc.listar(Atual.email());
        if (nome == null && todos.size() > 1) {
            throw new BusinessException("Em qual cluster? Clusters: " + String.join(", ", todos.stream().map(c -> c.nome() + " (" + c.ambiente() + ")").toList()) + ".");
        }
        if (nome != null) {
            // para escrever, o nome tem de ser exato
            return todos.stream().filter(c -> Text.fold(c.nome()).equals(Text.fold(nome))).findFirst()
                    .orElseThrow(() -> new BusinessException("Não achei o cluster \"" + nome + "\" (use o nome exato)."));
        }
        return svc.resolverParaChat(Atual.email(), null);
    }

    private static String texto(Map<String, Object> a, String k) {
        return a.get(k) instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static InternalSkill skill(String nome, String desc, String acao, EscritaService escrita, ClusterService svc, UsuarioService usuarios,
                                       Map<String, Object> extras, List<String> obrigatorios, Function<Map<String, Object>, Map<String, Object>> params) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("cluster", str("Nome exato do cluster. Se a pessoa não disse e há mais de um, pergunte \"em qual cluster?\" (nunca escolha sozinho)."));
        props.put("namespace", str("Namespace do recurso."));
        props.put("nome", str("Nome do recurso."));
        props.putAll(extras);
        List<String> req = new ArrayList<>(List.of("namespace", "nome"));
        req.addAll(obrigatorios);
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", req);
        schema.put("additionalProperties", false);
        return new InternalSkill() {
            public String name() { return nome; }
            public String description() { return desc + " SÓ cria uma proposta com o diff: nada é aplicado até o dono aprovar (painel ou /aprovar-acao)."; }
            public Map<String, Object> inputSchema() { return schema; }
            public String defaultPermission() { return ToolPolicy.ALLOW; }
            public String run(Map<String, Object> a, Context ctx) {
                if (!usuarios.isAdmin(Atual.email())) throw new BusinessException("O módulo DevOps é só do admin.");
                Cluster c = cluster(svc, texto(a, "cluster"));
                Proposta p = escrita.propor(Atual.email(), Atual.email(), "chat", c.id(), acao, texto(a, "namespace"), texto(a, "nome"), params.apply(a));
                return resposta(p);
            }
        };
    }

    /** Resumo do diff (já mascarado) e como aprovar. */
    static String resposta(Proposta p) {
        StringBuilder sb = new StringBuilder("Proposta #").append(p.id()).append(" criada. NADA foi aplicado: aguarda a aprovação do dono.\n")
                .append("Cluster ").append(p.clusterNome()).append(" (").append(p.ambiente()).append("), ").append(p.namespace()).append('/').append(p.recurso())
                .append(": ").append(p.resumo()).append('\n');
        if (p.parar()) sb.append("ATENÇÃO: escalar para 0 para o serviço.\n");
        sb.append("Diff (valores sensíveis mascarados):\n");
        int n = 0;
        for (Object o : (List<?>) MiniJson.parseObject(p.diff()).get("linhas")) {
            Map<?, ?> l = (Map<?, ?>) o;
            if (!"-".equals(l.get("t")) && !"+".equals(l.get("t"))) continue;
            if (n++ >= 12) { sb.append("…\n"); break; }
            sb.append(l.get("t")).append(' ').append(Text.truncate(String.valueOf(l.get("x")), 160)).append('\n');
        }
        return sb.append("Aprovar: painel (DevOps › Propostas, /devops?proposta=").append(p.id()).append(") ou /aprovar-acao ").append(p.id())
                .append(p.parar() ? " parar" : "").append(". Vale 5 minutos.").toString();
    }

    @Bean
    InternalSkill k8sProporReiniciarSkill(EscritaService e, ClusterService s, UsuarioService u) {
        return skill("k8s_propor_reiniciar", "Propõe reiniciar o rollout de um Deployment.", "reiniciar", e, s, u, Map.of(), List.of(), a -> Map.of());
    }

    @Bean
    InternalSkill k8sProporEscalarSkill(EscritaService e, ClusterService s, UsuarioService u) {
        return skill("k8s_propor_escalar", "Propõe mudar o número de réplicas de um Deployment (0 para o serviço).", "escalar", e, s, u,
                Map.of("replicas", Map.of("type", "integer", "minimum", 0, "maximum", 1000)), List.of("replicas"), a -> copiar(a, "replicas"));
    }

    @Bean
    InternalSkill k8sProporRollbackSkill(EscritaService e, ClusterService s, UsuarioService u) {
        return skill("k8s_propor_rollback", "Propõe voltar um Deployment para a revisão anterior (ou a informada).", "rollback", e, s, u,
                Map.of("revisao", Map.of("type", "integer", "minimum", 1)), List.of(), a -> copiar(a, "revisao"));
    }

    @Bean
    InternalSkill k8sProporPausarSkill(EscritaService e, ClusterService s, UsuarioService u) {
        return skill("k8s_propor_pausar", "Propõe pausar (pausado=true) ou retomar (pausado=false) o rollout de um Deployment.", "pausar", e, s, u,
                Map.of("pausado", Map.of("type", "boolean")), List.of("pausado"), a -> copiar(a, "pausado"));
    }

    @Bean
    InternalSkill k8sProporImagemSkill(EscritaService e, ClusterService s, UsuarioService u) {
        return skill("k8s_propor_imagem", "Propõe trocar a imagem (tag ou digest) de um container de um Deployment.", "imagem", e, s, u,
                Map.of("container", str("Nome do container."), "imagem", str("Imagem completa, ex.: registro/app:1.2.3 ou registro/app@sha256:…")),
                List.of("container", "imagem"), a -> copiar(a, "container", "imagem"));
    }

    @Bean
    InternalSkill k8sProporEnvSkill(EscritaService e, ClusterService s, UsuarioService u) {
        return skill("k8s_propor_env", "Propõe alterar variáveis de ambiente NÃO sensíveis de um container de um Deployment (segredos: só pelo painel).", "env", e, s, u,
                Map.of("container", str("Nome do container."), "definir", mapa("Variáveis a criar ou alterar (nome → valor)."),
                        "remover", Map.of("type", "array", "items", Map.of("type", "string", "maxLength", 253), "maxItems", 50)),
                List.of("container"), a -> {
                    List<Map<String, Object>> mudancas = new ArrayList<>();
                    if (a.get("definir") instanceof Map<?, ?> m) m.forEach((k, v) -> mudancas.add(mudanca(String.valueOf(k), v)));
                    if (a.get("remover") instanceof List<?> l) l.forEach(k -> mudancas.add(mudanca(String.valueOf(k), null)));
                    Map<String, Object> out = copiar(a, "container");
                    out.put("mudancas", mudancas);
                    return out;
                });
    }

    @Bean
    InternalSkill k8sProporResourcesSkill(EscritaService e, ClusterService s, UsuarioService u) {
        return skill("k8s_propor_resources", "Propõe alterar requests e limits (cpu, memory) de um container. Texto vazio remove.", "resources", e, s, u,
                Map.of("container", str("Nome do container."), "requests", mapa("cpu e/ou memory, ex.: 100m, 256Mi."), "limits", mapa("cpu e/ou memory.")),
                List.of("container"), a -> copiar(a, "container", "requests", "limits"));
    }

    @Bean
    InternalSkill k8sProporConfigMapSkill(EscritaService e, ClusterService s, UsuarioService u) {
        return skill("k8s_propor_configmap", "Propõe alterar chaves EXISTENTES e não sensíveis de um ConfigMap. Não reinicia pods.", "configmap", e, s, u,
                Map.of("chaves", mapa("Chave → valor novo completo.")), List.of("chaves"), a -> copiar(a, "chaves"));
    }

    private static Map<String, Object> mudanca(String nome, Object valor) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nome", nome);
        m.put("valor", valor);
        return m;
    }

    private static Map<String, Object> copiar(Map<String, Object> a, String... campos) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : campos) if (a.get(k) != null) m.put(k, a.get(k));
        return m;
    }

    /** {@code /aprovar-acao}, {@code /recusar-acao} e {@code /listar-acoes} também para as propostas (só o admin, nunca Secret). */
    @Bean
    AcaoExterna k8sAcaoExterna(EscritaService escrita, UsuarioService usuarios) {
        return new AcaoExterna() {
            public boolean tem(long id) {
                return usuarios.isAdmin(Atual.email()) && escrita.buscar(Atual.email(), id).isPresent();
            }

            public String aprovar(long id, String confirmacao) {
                Proposta p = escrita.aprovar(Atual.email(), Atual.email(), id,
                        new EscritaService.Aprovacao("whatsapp", null, null, null, "parar".equals(confirmacao)));
                return switch (p.status()) {
                    case Proposta.APLICADA -> "✅ Proposta #" + id + " aplicada (" + p.namespace() + "/" + p.recurso() + ")."
                            + ("acompanhando".equals(p.rollout()) ? " Acompanhando o rollout: veja o resultado no painel." : "");
                    case Proposta.CONFLITO -> "⚠️ Proposta #" + id + ": o recurso mudou no cluster. Nada foi aplicado; refaça o pedido.";
                    default -> "⚠️ Proposta #" + id + " falhou: " + p.detalhe();
                };
            }

            public String recusar(long id) {
                escrita.recusar(Atual.email(), Atual.email(), id, "whatsapp");
                return "🚫 Proposta #" + id + " recusada. Nada foi aplicado.";
            }

            public String pendentes() {
                if (!usuarios.isAdmin(Atual.email())) return "";
                StringBuilder sb = new StringBuilder();
                for (Proposta p : escrita.listar(Atual.email(), false)) {
                    if (!Proposta.PENDENTE.equals(p.status())) continue;
                    sb.append("\n#").append(p.id()).append(" cluster ").append(p.clusterNome()).append(": ").append(EscritaService.semValores(p.acao()))
                            .append(" em ").append(p.namespace()).append('/').append(p.nome()).append("secret".equals(p.acao()) ? " (só no painel)" : "");
                }
                return sb.toString().trim();
            }
        };
    }
}

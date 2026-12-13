package com.geomis.agent;

import com.geomis.common.BusinessException;
import com.geomis.usuarios.Atual;
import com.geomis.usuarios.UsuarioService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Escolha de modelo e esforço (REGRAS.md 11.2). Tudo que vem do navegador ou do WhatsApp passa por aqui e é conferido
 * no backend: o modelo existe, o provedor está habilitado para o usuário e o esforço é aceito pelo modelo.
 * Padrão e escolha por conversa são sempre do usuário atual (e-mail), nunca de um id informado pelo cliente.
 */
@Service
public class ModeloService {

    public record Item(String alias, String provider, String model, String label, List<String> efforts, boolean images) {}
    public record Group(String provider, String label, boolean enabled, String hint, List<Item> models) {}
    /** note: aviso quando o esforço mudou sozinho ao trocar de modelo. */
    public record Result(AgentConversation conversation, String note) {}
    public record DefaultResult(String alias, String provider, String model, String label, String effort, List<String> efforts, String note) {}

    private static final String SEM_CHAVE = "configure a chave em Configurações → Chaves de IA";

    private final ConversationService conversations;
    private final CredencialService credenciais;
    private final ModelListService lists;
    private final AgentDefaultRepository defaults;
    private final UsuarioService usuarios;

    public ModeloService(ConversationService conversations, CredencialService credenciais, ModelListService lists,
                         AgentDefaultRepository defaults, UsuarioService usuarios) {
        this.conversations = conversations;
        this.credenciais = credenciais;
        this.lists = lists;
        this.defaults = defaults;
        this.usuarios = usuarios;
    }

    // ---------- lista para o seletor ----------

    /** Modelos por provedor. Provedor sem chave sai desabilitado e vazio, com a dica de configurar. */
    @Transactional(readOnly = true)
    public List<Group> grupos() {
        Set<String> ok = credenciais.utilizaveis();
        boolean admin = usuarios.isAdmin(Atual.email());
        List<Group> out = new ArrayList<>();
        out.add(grupo("claude", "Anthropic (Claude)", ok, admin));
        out.add(grupo("openai", "OpenAI (GPT)", ok, admin));
        out.add(grupo("gemini", "Google (Gemini)", ok, admin));
        out.add(grupo("deepseek", "DeepSeek", ok, admin));
        if (ok.contains("compat")) {
            out.add(new Group("compat", "Compatível (OpenRouter e afins)", true, null,
                    List.of(new Item("compat", "compat", null, "Modelo da sua chave", List.of(), false))));
        }
        return out;
    }

    private Group grupo(String provider, String label, Set<String> ok, boolean admin) {
        if (!ok.contains(provider)) return new Group(provider, label, false, SEM_CHAVE, List.of());
        List<Item> items = new ArrayList<>();
        if (provider.equals("openai") && admin) {
            items.add(new Item("gpt", "openai", null, "Padrão do servidor (OPENAI_MODEL)", List.of(), false));
        }
        for (ModelCatalog.Listed m : listar(provider).models()) {
            ModelCatalog.resolve(provider + ":" + m.id()).ifPresent(c ->
                    items.add(new Item(c.alias(), provider, c.model(), m.label(), ModelCatalog.supportedEfforts(provider, c.model()),
                            ModelCatalog.supportsImages(provider, c.model()))));
        }
        return new Group(provider, label, true, null, items);
    }

    private ModelListService.Source listar(String provider) {
        Optional<CredencialService.Acesso> acesso = credenciais.acesso(provider);
        if (acesso.isEmpty()) return new ModelListService.Source(ModelCatalog.fallbackModels(provider), false);
        CredencialService.Acesso a = acesso.get();
        return lists.list(provider, a.auth(), a.apiKey(), Atual.email());
    }

    // ---------- validação ----------

    /** Modelo existente e de um provedor habilitado para o usuário atual. */
    public ModelCatalog.Choice validarModelo(String input) {
        ModelCatalog.Choice choice = ModelCatalog.resolve(input)
                .orElseThrow(() -> new BusinessException("Modelo desconhecido: \"" + (input == null ? "" : input.strip()) + "\"."));
        if (!credenciais.utilizaveis().contains(choice.provider())) {
            throw new BusinessException("Provedor sem chave: " + SEM_CHAVE + ".");
        }
        boolean apelido = ModelCatalog.all().containsKey(choice.alias());
        if (!apelido && !choice.provider().equals("compat")) {
            ModelListService.Source src = listar(choice.provider());
            // Lista vinda do provedor: só vale o que está nela. Lista fixa (sem como conferir): vale o id bem formado.
            if (src.dynamic() && src.models().stream().noneMatch(m -> m.id().equals(choice.model()))) {
                throw new BusinessException("Modelo não encontrado no provedor: \"" + choice.model() + "\".");
            }
        }
        return choice;
    }

    /** Esforço aceito pelo modelo (Choice). Vazio/"padrao" = sem esforço (padrão do modelo). */
    private String validarEsforco(String input, ModelCatalog.Choice choice) {
        if (input == null || input.isBlank() || input.strip().equalsIgnoreCase("padrao")) return null;
        String effort = ModelCatalog.normalizeEffort(input)
                .orElseThrow(() -> new BusinessException("Esforço inválido. Use: baixo, medio, alto, extra ou max."));
        List<String> ok = ModelCatalog.supportedEfforts(choice.provider(), choice.model());
        if (ok.isEmpty()) throw new BusinessException("Este modelo não tem ajuste de esforço.");
        if (!ok.contains(effort)) {
            throw new BusinessException("Este modelo não aceita o esforço " + ModelCatalog.effortLabel(effort)
                    + ". Aceita: " + rotulos(ok) + ".");
        }
        return effort;
    }

    // ---------- conversa ----------

    /** Troca o modelo da conversa (e ajusta o esforço, se preciso). Vale só para ela. */
    @Transactional
    public Result trocarModelo(String conversationId, String input) {
        ModelCatalog.Choice choice = validarModelo(input);
        String antes = conversations.getOrCreate(conversationId).getEffort();
        AgentConversation c = conversations.setModel(conversationId, choice.alias());
        return new Result(c, nota(antes, c.getEffort(), c.supportedEfforts()));
    }

    /** Troca o esforço da conversa; o modelo dela precisa aceitar o nível. */
    @Transactional
    public Result trocarEsforco(String conversationId, String input) {
        AgentConversation c = conversations.getOrCreate(conversationId);
        ModelCatalog.Choice choice = ModelCatalog.resolve(c.getModelAlias()).orElseThrow(() -> new BusinessException("Modelo desta conversa inválido."));
        String effort = validarEsforco(input, new ModelCatalog.Choice(choice.alias(), c.getProvider(), c.getModel(), choice.label()));
        return new Result(conversations.setEffort(conversationId, effort), null);
    }

    /** Aviso quando o esforço mudou sozinho: "Esforço Max indisponível neste modelo; usando Alto." */
    static String nota(String antes, String depois, List<String> aceitos) {
        if (antes == null || antes.equals(depois)) return null;
        if (aceitos.isEmpty()) return "Este modelo não tem ajuste de esforço (era " + ModelCatalog.effortLabel(antes) + ").";
        return "Esforço " + ModelCatalog.effortLabel(antes) + " não é aceito neste modelo; usando " + ModelCatalog.effortLabel(depois) + ".";
    }

    // ---------- padrão do usuário ----------

    @Transactional(readOnly = true)
    public DefaultResult padrao() {
        String me = Atual.email();
        ConversationService.Padrao p = conversations.padraoEfetivo(me);
        return dto(p, null);
    }

    /** Salva o padrão do usuário atual para conversas novas. O esforço, se informado, precisa ser aceito pelo modelo. */
    @Transactional
    public DefaultResult definirPadrao(String modelo, String esforco) {
        String me = Atual.email();
        ModelCatalog.Choice choice = validarModelo(modelo);
        String effort = validarEsforco(esforco, choice);
        AgentDefault d = defaults.findById(me).orElseGet(() -> new AgentDefault(me, choice.alias(), effort));
        d.update(choice.alias(), effort);
        defaults.save(d);
        conversations.aplicarPadraoNaVazia(me);
        return dto(new ConversationService.Padrao(choice, effort), null);
    }

    private static DefaultResult dto(ConversationService.Padrao p, String note) {
        ModelCatalog.Choice c = p.choice();
        return new DefaultResult(c.alias(), c.provider(), c.model(), ModelCatalog.shortLabel(c), p.effort(),
                ModelCatalog.supportedEfforts(c.provider(), c.model()), note);
    }

    // ---------- textos do WhatsApp ----------

    public static String rotulos(List<String> efforts) {
        return String.join(", ", efforts.stream().map(ModelCatalog::effortLabel).toList());
    }

    /** Ajuda do /definir-modelo: apelidos + modelos do provedor (só dos provedores com chave). */
    @Transactional(readOnly = true)
    public String ajudaModelos() {
        StringBuilder sb = new StringBuilder();
        for (Group g : grupos()) {
            sb.append("\n\n").append(g.label()).append(g.enabled() ? "" : " — " + g.hint());
            for (Item i : g.models()) {
                sb.append("\n• ").append(i.alias()).append(" — ").append(i.label());
            }
        }
        sb.append("\n\nOu um id exato: claude:<id>, openai:<id>, gemini:<id> ou deepseek:<id>.");
        return sb.toString();
    }
}

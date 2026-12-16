package com.geomis.agent;

import com.geomis.common.BusinessException;
import com.geomis.tools.CredentialCipher;
import com.geomis.tools.UrlGuard;
import com.geomis.usuarios.Atual;
import com.geomis.usuarios.UsuarioService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Chaves de IA de cada usuário e a decisão de "com que chave esta mensagem roda" (REGRAS.md 19.3):
 *  1. a chave do próprio usuário para o provedor da conversa;
 *  2. admin sem chave própria: a configuração do servidor (assinatura ou chave do .env, como antes);
 *  3. usuário com "usar a chave do admin" no prazo: só as CHAVES DE API do servidor, nunca a assinatura;
 *  4. senão, nada: o chat pede para cadastrar uma chave em Configurações.
 */
@Service
public class CredencialService {
    public static final Set<String> PROVEDORES = Set.of("anthropic", "openai", "compat", "gemini", "deepseek");

    /** Como o agente autentica esta mensagem. auth: owner | apikey | server-apikey. */
    public record Acesso(String auth, String apiKey, String baseUrl, String model) {}

    public record CredencialDto(String provedor, String hint, String baseUrl, String modelo, OffsetDateTime atualizadoEm,
                              String status, String statusMsg, OffsetDateTime testadoEm) {}

    private final AiCredentialRepository repo;
    private final CredentialCipher cipher;
    private final UsuarioService usuarios;
    private final UrlGuard.Resolver resolver;
    private final TesteDeConexao teste;

    public CredencialService(AiCredentialRepository repo, CredentialCipher cipher, UsuarioService usuarios, TesteDeConexao teste) {
        this.teste = teste;
        this.repo = repo;
        this.cipher = cipher;
        this.usuarios = usuarios;
        this.resolver = UrlGuard.DNS;
    }

    @Transactional(readOnly = true)
    public List<CredencialDto> minhas() {
        return repo.findAllByOrderByProvedorAsc().stream()
                .map(CredencialService::dto)
                .toList();
    }

    @Transactional
    public CredencialDto salvar(String provedor, String apiKey, String baseUrl, String modelo) {
        String p = provedor(provedor);
        String key = apiKey == null ? "" : apiKey.strip();
        if (key.length() < 20 || key.length() > 400 || !key.matches("^[\\x21-\\x7e]+$")) {
            throw new BusinessException("Chave de API inválida.");
        }
        String url = null;
        String model = null;
        if (p.equals("compat")) {
            try {
                url = UrlGuard.check(baseUrl, resolver).toString().replaceAll("/+$", "");
            } catch (IllegalArgumentException e) {
                throw new BusinessException(e.getMessage());
            }
            model = modelo == null ? "" : modelo.strip();
            if (!model.matches("^[A-Za-z0-9][A-Za-z0-9._:/\\-]{0,119}$")) {
                throw new BusinessException("Informe o modelo do provedor (ex.: openai/gpt-4o-mini).");
            }
        }
        AiCredential c = repo.findByProvedor(p).orElseGet(() -> new AiCredential(p));
        c.update(cipher.encrypt(key, aad(p)), CredentialCipher.hint(key), url, model);
        c = repo.save(c);
        return dto(c);
    }

    private static CredencialDto dto(AiCredential c) {
        return new CredencialDto(c.getProvedor(), c.getKeyHint(), c.getBaseUrl(), c.getModelo(), c.getAtualizadoEm(),
                c.getStatus(), c.getStatusMsg(), c.getTestadoEm());
    }

    @Transactional
    public void remover(String provedor) {
        repo.findByProvedor(provedor(provedor)).ifPresent(repo::delete);
    }

    /**
     * "Testar conexão": uma chamada mínima ao provedor com a chave do usuário atual; grava e devolve o resultado.
     * Sem @Transactional de propósito: não segurar conexão do banco durante a chamada de rede.
     * A mensagem gravada vem do agente e não contém a chave.
     */
    public CredencialDto testar(String provedor) {
        return testar(provedor, null);
    }

    /** @param modeloSelecionado modelo que o dono usa no chat; o teste do Gemini gera 1 token nele (null = o agente usa um padrão). */
    public CredencialDto testar(String provedor, String modeloSelecionado) {
        String p = provedor(provedor);
        AiCredential c = repo.findByProvedor(p).orElseThrow(() -> new BusinessException("Cadastre a chave antes de testar."));
        String key = cipher.decrypt(c.getApiKeyEnc(), aad(p));
        TesteDeConexao.Resultado r;
        if ("compat".equals(p)) {
            try {
                UrlGuard.check(c.getBaseUrl(), resolver);
                r = teste.testar(conversaDe(p), key, c.getBaseUrl(), c.getModelo());
            } catch (IllegalArgumentException e) {
                r = new TesteDeConexao.Resultado(false, "other", null, "Endereço da API não permitido: " + e.getMessage());
            }
        } else {
            r = teste.testar(conversaDe(p), key, null, "gemini".equals(p) ? modeloSelecionado : null);
        }
        String status = r.ok() ? "conectado" : "auth".equals(r.kind()) ? "erro_autenticacao" : "erro";
        c.registrarTeste(status, r.ok() ? null : r.message());
        return dto(repo.save(c));
    }

    /** Provedores que o usuário atual consegue usar agora (para a lista de modelos). */
    @Transactional(readOnly = true)
    public Set<String> utilizaveis() {
        String email = Atual.email();
        java.util.HashSet<String> out = new java.util.HashSet<>();
        for (AiCredential c : repo.findAll()) out.add(conversaDe(c.getProvedor()));
        if (usuarios.isAdmin(email) || chaveAdminValida(email)) {
            out.add("claude");
            out.add("openai");
        }
        return out;
    }

    /**
     * Com que chave a mensagem do usuário atual roda no provedor da conversa (claude | openai | gemini | deepseek | compat).
     * Vazio = não tem como (o chat avisa para cadastrar uma chave).
     */
    @Transactional(readOnly = true)
    public Optional<Acesso> acesso(String providerDaConversa) {
        String email = Atual.email();
        Optional<AiCredential> propria = repo.findByProvedor(credencialDe(providerDaConversa));
        if (propria.isPresent()) {
            AiCredential c = propria.get();
            String key = cipher.decrypt(c.getApiKeyEnc(), aad(c.getProvedor()));
            if ("compat".equals(c.getProvedor())) {
                try {
                    UrlGuard.check(c.getBaseUrl(), resolver); // de novo a cada uso: o DNS pode ter mudado
                } catch (IllegalArgumentException e) {
                    return Optional.empty();
                }
            }
            return Optional.of(new Acesso("apikey", key, c.getBaseUrl(), c.getModelo()));
        }
        // compat, Gemini e DeepSeek: só a chave do próprio usuário (o servidor não tem chave deles para emprestar)
        if (!"claude".equals(providerDaConversa) && !"openai".equals(providerDaConversa)) return Optional.empty();
        if (usuarios.isAdmin(email)) return Optional.of(new Acesso("owner", null, null, null));
        if (chaveAdminValida(email)) return Optional.of(new Acesso("server-apikey", null, null, null));
        return Optional.empty();
    }

    /** Admin pode trocar para o modelo reserva quando bate no limite; os outros, não (a reserva é a configuração do admin). */
    public boolean podeUsarReserva() {
        return usuarios.isAdmin(Atual.email());
    }

    private boolean chaveAdminValida(String email) {
        return usuarios.buscar(email).map(u -> u.isAtivo() && u.usaChaveAdmin(OffsetDateTime.now())).orElse(false);
    }

    /** Provedor da conversa (claude/openai/compat) -> provedor da chave (anthropic/openai/compat). */
    static String credencialDe(String providerDaConversa) {
        return "claude".equals(providerDaConversa) ? "anthropic" : providerDaConversa;
    }

    static String conversaDe(String provedorDaChave) {
        return "anthropic".equals(provedorDaChave) ? "claude" : provedorDaChave;
    }

    private static String aad(String provedor) {
        return "ai_credential:" + Atual.email() + ":" + provedor;
    }

    private static String provedor(String raw) {
        String p = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
        if (!PROVEDORES.contains(p)) throw new BusinessException("Provedor inválido (anthropic, openai, gemini, deepseek ou compat).");
        return p;
    }
}

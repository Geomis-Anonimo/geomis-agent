package com.geomis.whatsapp;

import com.geomis.common.BusinessException;
import com.geomis.config.GeomisProperties;
import com.geomis.usuarios.Atual;
import com.geomis.usuarios.SistemaConfig;
import com.geomis.usuarios.SistemaConfigRepository;
import com.geomis.usuarios.UsuarioService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Qual instância da Evolution é de quem (REGRAS.md 19.5). Cada usuário conecta o próprio número:
 *  - admin principal (1º de ALLOWED_EMAILS): EVOLUTION_INSTANCE, como sempre foi (nunca é afetado pelas regras abaixo);
 *  - os outros: uma instância "geomis-u-<aleatório>" criada quando conectam, se o admin ligou
 *    "WhatsApp para usuários" e ainda há vaga no limite de números.
 */
@Service
public class Instancias {
    public static final String USUARIOS_LIGADO = "whatsapp_usuarios";
    public static final String LIMITE = "whatsapp_limite";
    static final int LIMITE_PADRAO = 3;
    static final int LIMITE_MAXIMO = 50;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final WhatsAppInstanciaRepository repo;
    private final SistemaConfigRepository sistema;
    private final UsuarioService usuarios;
    private final String principal;

    public Instancias(WhatsAppInstanciaRepository repo, SistemaConfigRepository sistema, UsuarioService usuarios,
                      GeomisProperties props) {
        this.repo = repo;
        this.sistema = sistema;
        this.usuarios = usuarios;
        this.principal = props.evolution().instance();
    }

    /** A instância do usuário atual, se ele tiver uma. */
    public Optional<String> doAtual() {
        return de(Atual.email());
    }

    public Optional<String> de(String email) {
        if (email == null) return Optional.empty();
        if (email.equals(usuarios.adminPrincipal())) return Optional.of(principal);
        return repo.findById(email).map(WhatsAppInstancia::getInstancia);
    }

    /** Dono de uma instância (o webhook diz qual instância recebeu a mensagem). */
    public Optional<String> donoDa(String instancia) {
        // Evolution v2 manda "instance" em todo evento; sem ele (formato antigo), vale a principal, como antes
        if (instancia == null || instancia.equals(principal)) return Optional.ofNullable(usuarios.adminPrincipal());
        return repo.findByInstancia(instancia).map(WhatsAppInstancia::getOwner);
    }

    /** Todas as instâncias: dono → instância (a principal primeiro). */
    public Map<String, String> todas() {
        Map<String, String> out = new LinkedHashMap<>();
        String admin = usuarios.adminPrincipal();
        if (admin != null) out.put(admin, principal);
        for (WhatsAppInstancia i : repo.findAll()) out.put(i.getOwner(), i.getInstancia());
        return out;
    }

    public boolean ehPrincipal(String email) {
        return email != null && email.equals(usuarios.adminPrincipal());
    }

    /** A instância do usuário atual; cria uma se ele ainda não tiver (respeitando a regra do admin e o limite). */
    @Transactional
    public String garantirDoAtual() {
        String email = Atual.email();
        Optional<String> existente = de(email);
        if (existente.isPresent()) return existente.get();
        if (!usuarios.isAdmin(email)) {
            if (!usuariosLigado()) throw new BusinessException("O WhatsApp para usuários está desligado pelo admin.");
            if (repo.count() >= limite()) throw new BusinessException("O limite de números conectados foi atingido. Fale com o admin.");
        }
        byte[] b = new byte[6];
        RANDOM.nextBytes(b);
        return repo.save(new WhatsAppInstancia(email, "geomis-u-" + HexFormat.of().formatHex(b))).getInstancia();
    }

    @Transactional
    public void esquecer(String email) {
        repo.findById(email).ifPresent(repo::delete);
    }

    public long quantasDeUsuarios() {
        return repo.count();
    }

    // ---------- configuração do admin ----------

    public boolean usuariosLigado() {
        return sistema.findById(USUARIOS_LIGADO).map(c -> "true".equals(c.getValor())).orElse(false);
    }

    public int limite() {
        return sistema.findById(LIMITE).map(SistemaConfig::getValor).map(v -> {
            try {
                return Integer.parseInt(v);
            } catch (NumberFormatException e) {
                return LIMITE_PADRAO;
            }
        }).orElse(LIMITE_PADRAO);
    }

    @Transactional
    public void configurar(boolean ligado, int limite) {
        if (limite < 0 || limite > LIMITE_MAXIMO) throw new BusinessException("Limite de 0 a " + LIMITE_MAXIMO + ".");
        salvar(USUARIOS_LIGADO, String.valueOf(ligado));
        salvar(LIMITE, String.valueOf(limite));
    }

    private void salvar(String chave, String valor) {
        SistemaConfig c = sistema.findById(chave).orElseGet(() -> new SistemaConfig(chave, valor));
        c.setValor(valor);
        sistema.save(c);
    }
}

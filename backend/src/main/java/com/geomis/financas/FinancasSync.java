package com.geomis.financas;

import com.geomis.tools.CredentialCipher;
import com.geomis.usuarios.UsuarioService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Sincronização com a Pluggy (REGRAS.md 26.3): primeira carga de 90 dias (regra fixa), depois incremental relendo 7 dias,
 * todo dia às 04:00 e pelo botão. Resposta vazia onde havia dados = consentimento a verificar; nada é apagado.
 * Nos logs, só o número da conexão e o tipo do erro.
 */
@Service
public class FinancasSync {
    static final int DIAS_PRIMEIRA_CARGA = 90;
    static final int DIAS_RELEITURA = 7;
    static final LocalTime HORARIO = LocalTime.of(4, 0);
    static final String CONSENTIMENTO = "Verificar consentimento no Passport: o banco parou de trazer dados.";
    private static final Logger log = LoggerFactory.getLogger(FinancasSync.class);

    private final FinancasStore store;
    private final PluggyClient pluggy;
    private final CredentialCipher cipher;
    private final UsuarioService usuarios;
    private final Clock clock;
    private final Set<Long> rodando = ConcurrentHashMap.newKeySet();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "financas-sync");
        t.setDaemon(true);
        return t;
    });

    @Autowired
    public FinancasSync(FinancasStore store, PluggyClient pluggy, CredentialCipher cipher, UsuarioService usuarios) {
        this(store, pluggy, cipher, usuarios, Clock.systemUTC());
    }

    FinancasSync(FinancasStore store, PluggyClient pluggy, CredentialCipher cipher, UsuarioService usuarios, Clock clock) {
        this.store = store;
        this.pluggy = pluggy;
        this.cipher = cipher;
        this.usuarios = usuarios;
        this.clock = clock;
    }

    static String aad(String dono) {
        return "financas:pluggy:" + dono;
    }

    LocalDate hoje() {
        return LocalDate.now(clock.withZone(PluggyClient.FUSO));
    }

    public boolean sincronizando(long conexaoId) {
        return rodando.contains(conexaoId);
    }

    /** Começa em segundo plano; não faz nada se a conexão já está na fila. */
    public void pedir(String dono, long conexaoId) {
        if (!rodando.add(conexaoId)) return;
        executor.execute(() -> {
            try {
                sincronizar(dono, conexaoId);
            } catch (RuntimeException e) {
                log.warn("Finanças: sincronização da conexão {} falhou: {}", conexaoId, e.getClass().getSimpleName());
            } finally {
                rodando.remove(conexaoId);
            }
        });
    }

    /** Início da leitura de uma conta: 90 dias na primeira; depois 7 dias antes da última (ou a pendente mais antiga). */
    static LocalDate inicio(LocalDate hoje, LocalDate ultima, LocalDate pendenteMaisAntiga) {
        LocalDate limite = hoje.minusDays(DIAS_PRIMEIRA_CARGA);
        if (ultima == null) return limite;
        LocalDate desde = ultima.minusDays(DIAS_RELEITURA);
        if (pendenteMaisAntiga != null && pendenteMaisAntiga.isBefore(desde)) desde = pendenteMaisAntiga;
        return desde.isBefore(limite) ? limite : desde;
    }

    void sincronizar(String dono, long conexaoId) {
        var conexao = store.conexao(dono, conexaoId).orElse(null);
        var salva = store.credencial(dono).orElse(null);
        if (conexao == null || salva == null) return;
        Instant agora = clock.instant();
        try {
            var cred = new PluggyClient.Credencial(salva.clientId(), cipher.decrypt(salva.secretCifrado(), aad(dono)));
            List<PluggyClient.Conta> contas = pluggy.contas(dono, cred, conexao.itemId());
            List<FinancasStore.Conta> antes = store.contas(dono).stream()
                    .filter(c -> c.conexaoId() != null && c.conexaoId() == conexaoId && c.ativa()).toList();
            if (contas.isEmpty()) {
                if (antes.isEmpty() && !store.temInvestimentos(dono, conexaoId)) {
                    investimentosEFim(dono, cred, conexao, agora, false, "sem_dados",
                            "Nenhuma conta veio da Pluggy. O consentimento pode ter expirado.");
                } else {
                    store.registrarSync(dono, conexaoId, "consentimento", CONSENTIMENTO, agora, false);
                }
                return;
            }
            Set<String> vieram = contas.stream().map(PluggyClient.Conta::id).collect(java.util.stream.Collectors.toSet());
            boolean vazio = antes.stream().anyMatch(c -> !vieram.contains(c.pluggyId()));
            String aviso = null;
            LocalDate hoje = hoje();
            for (PluggyClient.Conta c : contas) {
                long id = store.gravarConta(dono, conexaoId, c);
                FinancasStore.Conta local = store.conta(dono, id).orElseThrow();
                LocalDate desde = inicio(hoje, local.sincronizadaEm(), store.pendenteMaisAntiga(dono, id).orElse(null));
                List<PluggyClient.Transacao> lista = pluggy.transacoes(dono, cred, c.id(), desde);
                if ("CREDIT".equals(c.tipo())) {
                    try {
                        pluggy.faturas(dono, cred, c.id()).forEach(f -> store.gravarFatura(dono, id, f));
                    } catch (PluggyException e) {
                        aviso = "Faturas não vieram: " + e.getMessage();
                    }
                }
                // Vazio onde já havia dados: não marca nada e avisa. Na religação (troca de itemId) espera vir algo.
                boolean tinha = lista.isEmpty() && store.temTransacoesDesde(dono, id, desde, hoje);
                if (tinha) vazio = true;
                if (tinha || (lista.isEmpty() && local.religar())) continue;
                store.gravarTransacoes(dono, id, lista, local.religar(), agora);
                store.marcarSincronizada(dono, id, hoje);
            }
            investimentosEFim(dono, cred, conexao, agora, vazio, "ok", aviso);
        } catch (PluggyException e) {
            store.registrarSync(dono, conexaoId, "erro", e.getMessage(), agora, false);
            log.warn("Finanças: conexão {} com erro da Pluggy (HTTP {})", conexaoId, e.status());
        } catch (RuntimeException e) {
            store.registrarSync(dono, conexaoId, "erro", "Falha ao gravar os dados sincronizados.", agora, false);
            log.warn("Finanças: conexão {} falhou: {}", conexaoId, e.getClass().getSimpleName());
        }
    }

    private void investimentosEFim(String dono, PluggyClient.Credencial cred, FinancasStore.Conexao conexao, Instant agora,
                                   boolean vazio, String estado, String aviso) {
        try {
            List<PluggyClient.Investimento> lista = pluggy.investimentos(dono, cred, conexao.itemId());
            if (!lista.isEmpty()) {
                store.trocarInvestimentos(dono, conexao.id(), lista);
                if ("sem_dados".equals(estado)) {
                    estado = "ok";
                    aviso = null;
                }
            } else if (store.temInvestimentos(dono, conexao.id())) {
                vazio = true;
            }
        } catch (PluggyException e) {
            aviso = "Investimentos não vieram: " + e.getMessage();
        }
        store.registrarSync(dono, conexao.id(), vazio ? "consentimento" : estado, vazio ? CONSENTIMENTO : aviso, agora, !vazio);
    }

    /** O horário diário mais recente que já passou. */
    static Instant corte(ZonedDateTime agora) {
        ZonedDateTime hoje = agora.toLocalDate().atTime(HORARIO).atZone(PluggyClient.FUSO);
        return (agora.isBefore(hoje) ? hoje.minusDays(1) : hoje).toInstant();
    }

    /** A cada 5 min: quem ainda não teve tentativa desde as 04:00 mais recentes (recupera servidor desligado). */
    @Scheduled(fixedDelay = 300_000, initialDelay = 120_000)
    void diaria() {
        try {
            for (var p : store.semTentativaDesde(corte(ZonedDateTime.now(clock.withZone(PluggyClient.FUSO))))) {
                if (usuarios.podeEntrar(p.dono())) pedir(p.dono(), p.id());
            }
        } catch (RuntimeException e) {
            log.warn("Finanças: verificação diária falhou: {}", e.getClass().getSimpleName());
        }
    }
}

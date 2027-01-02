package com.geomis.evolucao;

import org.springframework.data.domain.PageRequest;
import com.geomis.common.BusinessException;
import com.geomis.docagente.DocAgenteAtualizacao;
import com.geomis.docagente.DocAgenteService;
import com.geomis.notify.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Evolução do código pelo painel (REGRAS.md 18). Só é chamado pelo painel (rotas /api/evolucao, sessão do admin):
 * não existe skill do agente nem comando de WhatsApp para isso.
 *
 * O código é escrito no GitHub Actions (workflow agente-codigo.yml). Aqui: disparar cada rodada, ler o resultado
 * (artefatos "resposta", "bloqueio", "aplicado"), abrir o PR, aprovar (com a checagem do core) ou rejeitar.
 */
@Service
public class EvolucaoService {
    private static final Logger log = LoggerFactory.getLogger(EvolucaoService.class);
    static final String WF_CODIGO = "agente-codigo.yml";
    static final String WF_HML = "hml.yml";
    static final String WF_VOLTAR = "voltar.yml";
    private static final Pattern SHA = Pattern.compile("^[0-9a-f]{40}$");

    public record PedidoDto(UUID id, String titulo, String branch, String status, int rodada, String runUrl,
                            String modulo, Integer prNumero, String prUrl, String testadoSha, String mergeSha,
                            OffsetDateTime criadoEm, OffsetDateTime atualizadoEm) {
        static PedidoDto of(Pedido p) {
            return new PedidoDto(p.getId(), p.getTitulo(), p.getBranch(), p.getStatus(), p.getRodada(), p.getRunUrl(),
                    p.getModulo(), p.getPrNumero(), p.getPrUrl(), p.getTestadoSha(), p.getMergeSha(), p.getCriadoEm(), p.getAtualizadoEm());
        }
    }
    public record AnexoDto(String nome, int tamanho) {}
    public record MensagemDto(long id, String autor, String texto, List<AnexoDto> anexos, List<Referencia> sites,
                             OffsetDateTime criadoEm) {}
    /** pedidos: os abertos (todos) e os feitos (só `feitos`); maisFeitos: há mais pedidos feitos no banco. */
    /** docPasta/modulos: documentação do agente do admin (REGRAS.md 15.3); vazios quando não está ativa. */
    public record Estado(boolean configurado, boolean hml, List<PedidoDto> pedidos, boolean maisFeitos,
                         String docPasta, List<String> modulos) {}
    public record Detalhe(PedidoDto pedido, List<MensagemDto> mensagens) {}

    private final PedidoRepository pedidos;
    private final PedidoMensagemRepository mensagens;
    private final EvolucaoProperties props;
    private final NotificationService notifications;
    private final GitHubEvolucao github;
    private final DocAgenteService docAgente;
    private final DocAgenteAtualizacao docAtualizacao;
    private final ReferenciasSites referencias;
    private final CorePaths core = CorePaths.load();
    private final SecureRandom rnd = new SecureRandom();
    private final Clock clock = Clock.systemUTC();

    public EvolucaoService(PedidoRepository pedidos, PedidoMensagemRepository mensagens, EvolucaoProperties props,
                          NotificationService notifications, DocAgenteService docAgente, DocAgenteAtualizacao docAtualizacao,
                          ReferenciasSites referencias) {
        this.referencias = referencias;
        this.notifications = notifications;
        this.docAgente = docAgente;
        this.docAtualizacao = docAtualizacao;
        this.pedidos = pedidos;
        this.mensagens = mensagens;
        this.props = props;
        this.github = new GitHubEvolucao(props.githubToken(), props.repo());
    }

    private boolean hmlEntrada() {
        return notBlank(props.hmlUrl()) && notBlank(props.hmlSsoPrivateKey());
    }

    @Transactional(readOnly = true)
    public Estado estado(int feitos) {
        int n = Math.min(Math.max(feitos, 1), 500);
        List<Pedido> abertos = pedidos.findByStatusNotInOrderByCriadoEmDesc(Pedido.FECHADOS);
        // Pede um a mais que o limite só para saber se há mais
        List<Pedido> encerrados = pedidos.findByStatusInOrderByCriadoEmDesc(Pedido.FECHADOS, PageRequest.of(0, n + 1));
        List<PedidoDto> lista = new java.util.ArrayList<>(abertos.stream().map(PedidoDto::of).toList());
        encerrados.stream().limit(n).map(PedidoDto::of).forEach(lista::add);
        return new Estado(props.configured(), hmlEntrada(), lista, encerrados.size() > n,
                docAgente.pasta().orElse(null), docAgente.modulos());
    }

    @Transactional
    public Detalhe criar(String owner, String titulo, String texto, String modulo, List<Anexo> anexos,
                         List<ReferenciasSites.Selecao> sites) {
        requireConfigured();
        String t = titulo == null ? "" : titulo.strip();
        if (t.length() < 3 || t.length() > 120) throw new BusinessException("Título entre 3 e 120 caracteres.");
        String msg = texto(texto);
        List<Anexo> arquivos = EvolucaoTexto.anexos(anexos, msg.length());
        String mod = modulo == null || modulo.isBlank() ? null : modulo.strip();
        if (mod != null && !docAgente.modulos().contains(mod)) {
            throw new BusinessException("Módulo inválido. Escolha uma das subpastas da pasta de documentação do agente.");
        }
        if (pedidos.existsByStatusNotIn(Pedido.FECHADOS)) {
            throw new BusinessException(HttpStatus.CONFLICT, "Já existe um pedido aberto. Aprove ou rejeite antes de começar outro (a homologação é uma só).");
        }
        ReferenciasSites.Pacote pacote = referencias.montar(owner, sites); // antes de gravar: seleção inválida não cria nada
        Pedido p = new Pedido(owner, t, EvolucaoTexto.branch(t, rnd));
        p.modulo(mod);
        p = pedidos.save(p);
        PedidoMensagem fala = new PedidoMensagem(p.getId(), PedidoMensagem.ADMIN, msg, arquivos);
        fala.referencias(pacote.referencias());
        mensagens.save(fala);
        despachar(p, pacote);
        return detalhe(p);
    }

    @Transactional
    public Detalhe mensagem(String quem, UUID id, String texto, List<Anexo> anexos, List<ReferenciasSites.Selecao> sites) {
        requireConfigured();
        Pedido p = pedido(id);
        atualizar(p);
        if (!p.aberto()) throw new BusinessException("Este pedido já foi encerrado.");
        if (Pedido.TRABALHANDO.equals(p.getStatus())) throw new BusinessException(HttpStatus.CONFLICT, "O agente ainda está trabalhando nesta rodada. Aguarde terminar.");
        String msg = texto(texto);
        // só o dono do pedido anexa sites, e só os dele (a consulta dos sites é filtrada por quem está logado)
        if (sites != null && !sites.isEmpty() && !p.getOwner().equalsIgnoreCase(quem)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "Só quem abriu o pedido pode anexar sites a ele.");
        }
        PedidoMensagem fala = new PedidoMensagem(p.getId(), PedidoMensagem.ADMIN, msg, EvolucaoTexto.anexos(anexos, msg.length()));
        ReferenciasSites.Pacote pacote = referencias.montar(p.getOwner(), sites);
        fala.referencias(pacote.referencias());
        mensagens.save(fala);
        despachar(p, pacote);
        return detalhe(p);
    }

    /** Lê o pedido e, se o agente estava trabalhando, busca o resultado no GitHub. */
    @Transactional
    public Detalhe abrir(UUID id) {
        Pedido p = pedido(id);
        atualizar(p);
        return detalhe(p);
    }

    /**
     * Sem rollback em erro de regra: a mensagem que explica a recusa (migração) fica na conversa.
     * PR que toca o core: só com {@code confirmarCore} (o painel mostra a lista e o admin confirma); sem isso, 428.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public Detalhe aprovar(UUID id, boolean confirmarCore) {
        requireConfigured();
        Pedido p = pedido(id);
        atualizar(p);
        if (!Pedido.PRONTO.equals(p.getStatus()) || p.getPrNumero() == null || p.getTestadoSha() == null) {
            throw new BusinessException("Só dá para aprovar um pedido pronto (código testado e na homologação).");
        }
        Map<String, String> notas = Map.of();
        try {
            GitHubEvolucao.Pr pr = github.pr(p.getPrNumero());
            if (!"open".equals(pr.state())) throw new BusinessException("O PR #" + pr.number() + " não está aberto.");
            if (!p.getTestadoSha().equals(pr.headSha())) {
                throw new BusinessException("O PR mudou depois dos testes. Peça uma nova rodada ao agente antes de aprovar.");
            }
            List<CorePaths.Change> arquivos = github.prFiles(pr.number());
            List<String> bloqueios = this.core.violations(arquivos);
            if (!bloqueios.isEmpty()) {
                mensagens.save(new PedidoMensagem(p.getId(), PedidoMensagem.SISTEMA,
                        "Aprovação recusada.\n- " + String.join("\n- ", bloqueios)));
                throw new BusinessException(HttpStatus.FORBIDDEN,
                        "O PR altera migração existente ou inclui arquivos de referência. Veja a conversa.");
            }
            notas = notasDeDocumentacao(arquivos, p.getTestadoSha());
            List<String> core = this.core.coreFiles(arquivos);
            if (!core.isEmpty() && !confirmarCore) {
                throw new BusinessException(HttpStatus.PRECONDITION_REQUIRED,
                        "Este PR altera " + core.size() + " arquivo(s) do core:\n- " + String.join("\n- ", limita(core)));
            }
            String sha = github.merge(pr.number(), p.getTestadoSha(), "[agente] " + p.getTitulo() + " (#" + pr.number() + ")");
            p.merge(sha);
            mensagens.save(new PedidoMensagem(p.getId(), PedidoMensagem.SISTEMA,
                    "Aprovado: merge " + abrev(sha) + " na main. O deploy em produção começou (uns 5 minutos)."
                            + (core.isEmpty() ? "" : "\nCom mudança no core, confirmada pelo admin:\n- " + String.join("\n- ", core))));
        } catch (IOException e) {
            throw new BusinessException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
        encerrarHml(p);
        atualizarDocumentacao(p, notas);
        return detalhe(p);
    }

    private static final java.util.regex.Pattern NOTA = java.util.regex.Pattern.compile("^docs-sistema/([a-z0-9]+(-[a-z0-9]+)*)\\.md$");

    /** Notas docs-sistema/&lt;modulo&gt;.md que o agente de código deixou no PR (até 5), lidas do commit testado. Erro = sem notas. */
    private Map<String, String> notasDeDocumentacao(List<CorePaths.Change> arquivos, String sha) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (CorePaths.Change c : arquivos) {
            if (out.size() >= 5 || "removed".equals(c.status())) continue;
            var m = NOTA.matcher(c.path());
            if (!m.matches()) continue;
            try {
                String t = github.fileText(c.path(), sha);
                if (t != null && !t.isBlank()) out.put(m.group(1), t);
            } catch (IOException | RuntimeException e) {
                log.warn("Evolução {}: não li a nota {}: {}", sha, c.path(), e.getClass().getSimpleName());
            }
        }
        return out;
    }

    /**
     * Pedido mesclado: o resumo final (última resposta do agente de código) vai ao Geomis para atualizar o README do
     * módulo; se falhar ou não houver módulo, vira tarefa no board (REGRAS.md 15.3). Só depois do commit, em segundo plano.
     */
    private void atualizarDocumentacao(Pedido p, Map<String, String> notas) {
        String resumo = mensagens.findByPedidoIdOrderByIdAsc(p.getId()).stream()
                .filter(m -> PedidoMensagem.AGENTE.equals(m.getAutor())).reduce((a, b) -> b).map(PedidoMensagem::getTexto).orElse("");
        var ev = new DocAgenteAtualizacao.Evolucao(p.getOwner(), p.getId(), p.getTitulo(), p.getBranch(), p.getModulo(), resumo, notas);
        Runnable go = () -> {
            try {
                docAtualizacao.aposConcluir(ev);
            } catch (RuntimeException e) {
                log.warn("Evolução {}: não consegui iniciar a atualização da documentação: {}", p.getId(), e.getClass().getSimpleName());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { go.run(); }
            });
        } else {
            go.run();
        }
    }

    @Transactional
    public Detalhe rejeitar(UUID id) {
        requireConfigured();
        Pedido p = pedido(id);
        if (!p.aberto()) throw new BusinessException("Este pedido já foi encerrado.");
        try {
            if (Pedido.TRABALHANDO.equals(p.getStatus()) && p.getRunId() != null) github.cancel(p.getRunId());
            if (p.getPrNumero() != null) github.closePr(p.getPrNumero());
        } catch (IOException e) {
            throw new BusinessException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
        apagarReferencias(p);
        p.status(Pedido.REJEITADO);
        mensagens.save(new PedidoMensagem(p.getId(), PedidoMensagem.SISTEMA, "Rejeitado: o PR foi fechado e nada foi para a produção."));
        encerrarHml(p);
        return detalhe(p);
    }

    /** Produção com problema depois de aprovar: reverte o merge na main e volta as imagens anteriores. */
    @Transactional
    public Detalhe voltar(UUID id) {
        requireConfigured();
        Pedido p = pedido(id);
        if (!Pedido.APROVADO.equals(p.getStatus()) || p.getMergeSha() == null) throw new BusinessException("Só dá para voltar um pedido aprovado.");
        if (!pedidos.findFirstByStatusOrderByCriadoEmDesc(Pedido.APROVADO).map(u -> u.getId().equals(p.getId())).orElse(false))
            throw new BusinessException("Só dá para voltar a versão do último pedido aprovado.");
        try {
            String anterior = github.lastDeployedBefore(p.getMergeSha());
            if (anterior == null) throw new BusinessException("Não achei uma versão anterior publicada para voltar.");
            github.dispatch(WF_VOLTAR, Map.of("merge_sha", p.getMergeSha(), "tag", "sha-" + anterior.substring(0, 7)));
            mensagens.save(new PedidoMensagem(p.getId(), PedidoMensagem.SISTEMA,
                    "Voltando: a produção volta para " + abrev(anterior) + " e o merge " + abrev(p.getMergeSha())
                            + " é revertido na main. Acompanhe em Actions → voltar."));
        } catch (IOException e) {
            throw new BusinessException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
        return detalhe(p);
    }

    /** Link de entrada na homologação (60 s, uso único). */
    public String entrarHml(String email) {
        if (!hmlEntrada()) throw new BusinessException("Homologação não configurada (HML_URL/HML_SSO_PRIVATE_KEY).");
        String ticket = HmlTicket.sign(props.hmlSsoPrivateKey(), email, clock);
        return props.hmlUrl().replaceAll("/+$", "") + "/api/auth/hml?t=" + URLEncoder.encode(ticket, StandardCharsets.UTF_8);
    }

    // ---------- rodadas ----------

    static String runTitle(Pedido p, int rodada) {
        return "evolucao " + p.getId() + " #" + rodada;
    }

    private void despachar(Pedido p, ReferenciasSites.Pacote pacote) {
        int rodada = p.getRodada() + 1;
        Map<String, String> inputs = new LinkedHashMap<>();
        inputs.put("pedido", p.getId().toString());
        inputs.put("rodada", String.valueOf(rodada));
        inputs.put("branch", p.getBranch());
        inputs.put("titulo", p.getTitulo());
        String branchRef = branchReferencias(p.getId(), rodada);
        try {
            String aviso = "";
            if (!pacote.vazio()) {
                String commit = github.publicarReferencias(branchRef, pacote.arquivos());
                aviso = EvolucaoTexto.regraReferencias(commit, pacote.referencias());
            }
            inputs.put("instrucoes", EvolucaoTexto.instrucoes(p.getTitulo(), rodada,
                    mensagens.findByPedidoIdOrderByIdAsc(p.getId()), aviso));
            p.despachado(github.dispatch(WF_CODIGO, inputs));
        } catch (IOException e) {
            if (!pacote.vazio()) apagarReferencias(branchRef, p.getId());
            throw new BusinessException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
    }

    static String branchReferencias(UUID pedido, int rodada) {
        return "referencias/" + pedido + "-" + rodada;
    }

    /** Apaga a branch temporária da rodada atual, se a última fala do admin levou sites. */
    private void apagarReferencias(Pedido p) {
        boolean comSites = mensagens.findByPedidoIdOrderByIdAsc(p.getId()).stream()
                .filter(m -> PedidoMensagem.ADMIN.equals(m.getAutor())).reduce((a, b) -> b)
                .map(m -> !m.referencias().isEmpty()).orElse(false);
        if (comSites) apagarReferencias(branchReferencias(p.getId(), p.getRodada()), p.getId());
    }

    private void apagarReferencias(String branch, UUID pedido) {
        try {
            github.apagarReferencias(branch);
        } catch (IOException | RuntimeException e) {
            log.warn("Evolução {}: não consegui apagar a branch de referências: {}", pedido, e.getMessage());
        }
    }

    /** Se a rodada terminou: guarda a resposta do agente, abre o PR e define o novo status. Erros do GitHub só adiam. */
    private void atualizar(Pedido p) {
        if (!Pedido.TRABALHANDO.equals(p.getStatus()) || !props.configured()) return;
        try {
            GitHubEvolucao.Run run = p.getRunId() != null ? github.run(p.getRunId())
                    : github.findRun(WF_CODIGO, runTitle(p, p.getRodada()));
            if (run == null) {
                if (p.getDespachadoEm() != null && p.getDespachadoEm().isBefore(OffsetDateTime.now(clock).minusMinutes(10))) {
                    apagarReferencias(p);
                    p.status(Pedido.FALHOU);
                    avisar(p, "⚠️ Evolução falhou: " + p.getTitulo(), "O workflow não começou. Abra Evoluções para ver.");
                    mensagens.save(new PedidoMensagem(p.getId(), PedidoMensagem.SISTEMA,
                            "O workflow não começou em 10 minutos. Veja se o agente-codigo.yml está na main e se o segredo do Claude existe."));
                }
                return;
            }
            if (p.getRunUrl() == null || !Objects.equals(p.getRunId(), run.id())) p.run(run.id(), run.url());
            if (!run.completed()) return;
            apagarReferencias(p);

            String resposta = github.artifactText(run.id(), "resposta", "resposta.md");
            String bloqueio = github.artifactText(run.id(), "bloqueio", "bloqueio.txt");
            String aplicado = github.artifactText(run.id(), "aplicado", "sha.txt");
            aplicado = aplicado == null ? null : aplicado.strip();
            if (aplicado != null && !SHA.matcher(aplicado).matches()) aplicado = null;

            if (notBlank(resposta)) mensagens.save(new PedidoMensagem(p.getId(), PedidoMensagem.AGENTE, corta(resposta.strip())));
            if (notBlank(bloqueio)) {
                mensagens.save(new PedidoMensagem(p.getId(), PedidoMensagem.SISTEMA,
                        "Nada foi salvo:\n" + corta(bloqueio.strip())));
            }
            if (aplicado != null && p.getPrNumero() == null) {
                GitHubEvolucao.Pr pr = github.findOpenPr(p.getBranch());
                if (pr == null) {
                    pr = github.openPr(p.getBranch(), "[agente] " + p.getTitulo(),
                            "Pedido feito pelo painel do Geomis (evolução de código, REGRAS.md 18).\n\n"
                                    + "Aprovação e merge só pelo painel, depois de testar na homologação.");
                }
                p.pr(pr.number(), pr.url());
            }

            if (run.success()) {
                if (aplicado != null) p.testado(aplicado);
                if (p.getTestadoSha() != null) {
                    p.status(Pedido.PRONTO);
                    avisar(p, "✅ Evolução pronta: " + p.getTitulo(), "Rodada " + p.getRodada() + " testada e na homologação. Abra Evoluções para testar e aprovar.");
                    mensagens.save(new PedidoMensagem(p.getId(), PedidoMensagem.SISTEMA,
                            "Rodada " + p.getRodada() + " ok: testes passaram e a homologação está com esta versão. "
                                    + "Teste por \"Entrar na homologação\" e aprove ou peça ajustes." + avisoCore(p)));
                } else {
                    p.status(Pedido.RESPONDIDO);
                    avisar(p, "💬 O agente respondeu: " + p.getTitulo(), "O agente respondeu sem mudar código. Abra Evoluções para ver.");
                }
            } else {
                if (aplicado != null) p.testado(null); // código novo na branch que não passou nos testes
                List<String> jobs = github.failedJobs(run.id());
                p.status(Pedido.FALHOU);
                avisar(p, "⚠️ Evolução falhou: " + p.getTitulo(), "A rodada " + p.getRodada() + " não terminou bem. Abra Evoluções para ver o motivo.");
                mensagens.save(new PedidoMensagem(p.getId(), PedidoMensagem.SISTEMA,
                        "Rodada " + p.getRodada() + " " + ("cancelled".equals(run.conclusion()) ? "cancelada" : "falhou")
                                + (jobs.isEmpty() ? "" : " em: " + String.join(", ", jobs)) + ". Detalhes: " + run.url()
                                + "\nMande uma mensagem para o agente corrigir."));
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Evolução {}: não consegui ler o resultado no GitHub: {}", p.getId(), e.getMessage());
        }
    }

    /** Avisa o dono do pedido pelos canais ligados em Notificações (por padrão, push). Nunca atrapalha a rodada. */
    private void avisar(Pedido p, String titulo, String corpo) {
        try {
            com.geomis.usuarios.Atual.como(p.getOwner(), () -> notifications.notifyAsync(
                    new NotificationService.Notice(NotificationService.Event.EVOLUCAO, titulo, corpo, "/evolucoes")));
        } catch (RuntimeException ex) {
            log.warn("Evolução {}: não consegui avisar: {}", p.getId(), ex.getClass().getSimpleName());
        }
    }

    /** Pedidos com o agente trabalhando (para conferir o resultado mesmo com o painel fechado). */
    @Transactional(readOnly = true)
    public List<Pedido> trabalhando() {
        return pedidos.findByStatus(Pedido.TRABALHANDO);
    }

    private void encerrarHml(Pedido p) {
        try {
            github.deleteBranch(p.getBranch());
            github.dispatch(WF_HML, Map.of("acao", "desligar", "ref", "main"));
        } catch (IOException | RuntimeException e) {
            log.warn("Evolução {}: não consegui apagar a branch ou desligar a homologação: {}", p.getId(), e.getMessage());
        }
    }

    /** Aviso para a conversa quando o PR toca o core (só informa; quem decide é o admin, na aprovação). */
    private String avisoCore(Pedido p) {
        if (p.getPrNumero() == null) return "";
        try {
            List<String> core = this.core.coreFiles(github.prFiles(p.getPrNumero()));
            return core.isEmpty() ? "" : "\n\nAtenção: esta versão altera " + core.size() + " arquivo(s) do core "
                    + "(a aprovação pede confirmação):\n- " + String.join("\n- ", limita(core));
        } catch (IOException | RuntimeException e) {
            log.warn("Evolução {}: não consegui listar os arquivos do PR: {}", p.getId(), e.getMessage());
            return "";
        }
    }

    private static List<String> limita(List<String> l) {
        if (l.size() <= 30) return l;
        List<String> out = new ArrayList<>(l.subList(0, 30));
        out.add("… e mais " + (l.size() - 30));
        return out;
    }

    // ---------- util ----------

    private Detalhe detalhe(Pedido p) {
        return new Detalhe(PedidoDto.of(p), mensagens.findByPedidoIdOrderByIdAsc(p.getId()).stream()
                .map(m -> new MensagemDto(m.getId(), m.getAutor(), m.getTexto(),
                        m.anexos().stream().map(a -> new AnexoDto(a.nome(), a.conteudo().length())).toList(),
                        m.referencias(), m.getCriadoEm())).toList());
    }

    private Pedido pedido(UUID id) {
        return pedidos.findById(id).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Pedido não encontrado."));
    }

    private void requireConfigured() {
        if (!props.configured()) throw new BusinessException("Evolução de código não configurada (EVOLUCAO_GITHUB_TOKEN e GITHUB_REPO).");
    }

    private static String texto(String t) {
        String s = t == null ? "" : t.strip();
        if (s.isEmpty()) throw new BusinessException("Escreva o que o agente deve fazer.");
        if (s.length() > EvolucaoTexto.MAX_MENSAGEM) throw new BusinessException("Mensagem longa demais (até 20 mil caracteres).");
        return s;
    }

    private static String corta(String s) {
        return s.length() > EvolucaoTexto.MAX_MENSAGEM ? s.substring(0, EvolucaoTexto.MAX_MENSAGEM) + "\n…(cortado)" : s;
    }

    private static String abrev(String sha) { return sha == null ? "?" : sha.substring(0, Math.min(7, sha.length())); }
    private static boolean notBlank(String s) { return s != null && !s.isBlank(); }
}

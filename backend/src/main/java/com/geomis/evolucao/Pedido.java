package com.geomis.evolucao;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

/** Um pedido de mudança no código: uma branch agente/* e, havendo mudança, um PR. */
@Entity
@Table(name = "evolucao_pedido")
public class Pedido {
    /** O agente está trabalhando (workflow rodando). */
    public static final String TRABALHANDO = "TRABALHANDO";
    /** Código pronto, testado e na homologação: aguardando aprovação. */
    public static final String PRONTO = "PRONTO";
    /** O agente respondeu sem mudar código (dúvida, pergunta). */
    public static final String RESPONDIDO = "RESPONDIDO";
    public static final String FALHOU = "FALHOU";
    public static final String APROVADO = "APROVADO";
    public static final String REJEITADO = "REJEITADO";
    static final Set<String> FECHADOS = Set.of(APROVADO, REJEITADO);

    @Id private UUID id;
    @Column(nullable = false) private String owner;
    @Column(nullable = false) private String titulo;
    @Column(nullable = false, unique = true) private String branch;
    @Column(nullable = false) private String status;
    @Column(nullable = false) private int rodada;
    /** Módulo da documentação do agente afetado (subpasta de projects/); opcional (REGRAS.md 15.3). */
    @Column(name = "modulo") private String modulo;
    @Column(name = "run_id") private Long runId;
    @Column(name = "run_url") private String runUrl;
    @Column(name = "pr_numero") private Integer prNumero;
    @Column(name = "pr_url") private String prUrl;
    @Column(name = "testado_sha") private String testadoSha;
    @Column(name = "merge_sha") private String mergeSha;
    @Column(name = "despachado_em") private OffsetDateTime despachadoEm;
    @Column(name = "criado_em", nullable = false) private OffsetDateTime criadoEm;
    @Column(name = "atualizado_em", nullable = false) private OffsetDateTime atualizadoEm;

    protected Pedido() {}

    public Pedido(String owner, String titulo, String branch) {
        this.id = UUID.randomUUID();
        this.owner = owner;
        this.titulo = titulo;
        this.branch = branch;
        this.status = TRABALHANDO;
        this.criadoEm = OffsetDateTime.now();
        this.atualizadoEm = criadoEm;
    }

    void modulo(String m) { this.modulo = m; }

    public boolean aberto() { return !FECHADOS.contains(status); }

    /** Nova rodada do agente: o workflow foi disparado. */
    void despachado(Long runId) {
        this.rodada++;
        this.runId = runId;
        this.runUrl = null;
        this.status = TRABALHANDO;
        this.despachadoEm = OffsetDateTime.now();
        toque();
    }

    void run(long id, String url) { this.runId = id; this.runUrl = url; toque(); }
    void status(String s) { this.status = s; toque(); }
    void pr(int numero, String url) { this.prNumero = numero; this.prUrl = url; toque(); }
    void testado(String sha) { this.testadoSha = sha; toque(); }
    void merge(String sha) { this.mergeSha = sha; this.status = APROVADO; toque(); }
    private void toque() { this.atualizadoEm = OffsetDateTime.now(); }

    public UUID getId() { return id; }
    public String getOwner() { return owner; }
    public String getTitulo() { return titulo; }
    public String getBranch() { return branch; }
    public String getModulo() { return modulo; }
    public String getStatus() { return status; }
    public int getRodada() { return rodada; }
    public Long getRunId() { return runId; }
    public String getRunUrl() { return runUrl; }
    public Integer getPrNumero() { return prNumero; }
    public String getPrUrl() { return prUrl; }
    public String getTestadoSha() { return testadoSha; }
    public String getMergeSha() { return mergeSha; }
    public OffsetDateTime getDespachadoEm() { return despachadoEm; }
    public OffsetDateTime getCriadoEm() { return criadoEm; }
    public OffsetDateTime getAtualizadoEm() { return atualizadoEm; }
}

package com.geomis.lembretes;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.time.*;

@Entity
@Table(name = "lembrete")
public class Lembrete {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false) private String titulo;
    private String descricao;
    private String mensagem;
    @Column(name = "rec_tipo", nullable = false) private String recTipo;
    @Column(name = "rec_data_hora") private LocalDateTime recDataHora;
    @Column(name = "rec_hora") private LocalTime recHora;
    @Column(name = "rec_dia_semana") private String recDiaSemana;
    @Column(name = "rec_dia_mes") private Integer recDiaMes;
    @Column(name = "antecedencia_min", nullable = false) private int antecedenciaMin = 5;
    @Column(name = "contexto_md") private String contextoMd;
    @Column(name = "participantes_json", nullable = false) private String participantesJson = "[]";
    @Column(name = "proxima_ocorrencia") private OffsetDateTime proximaOcorrencia;
    @Column(name = "proximo_disparo") private OffsetDateTime proximoDisparo;
    @Column(nullable = false) private boolean ativo = true;
    @Column(name = "criado_em", nullable = false) private OffsetDateTime criadoEm = OffsetDateTime.now();

    protected Lembrete() {}

    public Lembrete(String titulo) { this.titulo = titulo; }

    public Recorrencia recorrencia() {
        return new Recorrencia(recTipo, recDataHora, recHora,
                recDiaSemana == null ? null : DayOfWeek.valueOf(recDiaSemana), recDiaMes);
    }

    public void aplicar(String titulo, String descricao, String mensagem, Recorrencia r, int antecedenciaMin,
                        String contextoMd, String participantesJson) {
        this.titulo = titulo;
        this.descricao = descricao;
        this.mensagem = mensagem;
        this.recTipo = r.tipo();
        this.recDataHora = r.dataHora();
        this.recHora = r.hora();
        this.recDiaSemana = r.diaSemana() == null ? null : r.diaSemana().name();
        this.recDiaMes = r.diaMes();
        this.antecedenciaMin = antecedenciaMin;
        this.contextoMd = contextoMd;
        this.participantesJson = participantesJson;
    }

    /** Agenda a próxima ocorrência depois de {@code depois}; sem próxima, desativa. */
    public void agendar(ZonedDateTime depois) {
        var prox = recorrencia().proxima(depois);
        if (prox.isEmpty()) {
            ativo = false;
            proximaOcorrencia = null;
            proximoDisparo = null;
            return;
        }
        ativo = true;
        proximaOcorrencia = prox.get().toOffsetDateTime();
        proximoDisparo = prox.get().minusMinutes(antecedenciaMin).toOffsetDateTime();
    }

    /** Documento renomeado/movido: só troca o caminho do contexto. */
    public void religarContexto(String contextoMd) { this.contextoMd = contextoMd; }

    public void desativar() {
        ativo = false;
        proximoDisparo = null;
    }

    public Long getId() { return id; }
    public String getTitulo() { return titulo; }
    public String getDescricao() { return descricao; }
    public String getMensagem() { return mensagem; }
    public int getAntecedenciaMin() { return antecedenciaMin; }
    public String getContextoMd() { return contextoMd; }
    public String getParticipantesJson() { return participantesJson; }
    public OffsetDateTime getProximaOcorrencia() { return proximaOcorrencia; }
    public OffsetDateTime getProximoDisparo() { return proximoDisparo; }
    public boolean isAtivo() { return ativo; }
    public OffsetDateTime getCriadoEm() { return criadoEm; }

    public String getOwner() { return owner; }
}

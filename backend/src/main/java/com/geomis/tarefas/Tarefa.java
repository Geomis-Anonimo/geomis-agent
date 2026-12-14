package com.geomis.tarefas;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.List;

@Entity
@Table(name = "tarefa")
public class Tarefa {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "squad_id", nullable = false) private Long squadId;
    @Column(name = "projeto_id") private Long projetoId;
    @Column(nullable = false) private String titulo;
    private String descricao;
    @Column(nullable = false) private String status;
    @Column(nullable = false) private String prioridade;
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "tags", columnDefinition = "text[]", nullable = false)
    private String[] tags = new String[0];
    private String link;
    @Column(name = "motivo_bloqueio") private String motivoBloqueio;
    @Column(nullable = false) private int ordem;
    @Column(name = "criada_em", nullable = false) private OffsetDateTime criadaEm = OffsetDateTime.now();
    @Column(name = "atualizada_em", nullable = false) private OffsetDateTime atualizadaEm = OffsetDateTime.now();
    @Column(name = "concluida_em") private OffsetDateTime concluidaEm;

    protected Tarefa() {}

    public Tarefa(Long squadId) { this.squadId = squadId; }

    public void editar(Long squadId, Long projetoId, String titulo, String descricao, String prioridade,
                       List<String> tags, String link) {
        this.squadId = squadId;
        this.projetoId = projetoId;
        this.titulo = titulo;
        this.descricao = descricao;
        this.prioridade = prioridade;
        this.tags = tags.toArray(String[]::new);
        this.link = link;
        this.atualizadaEm = OffsetDateTime.now();
    }

    /** Muda de coluna aplicando as regras de motivo e conclusão. */
    public void mudarStatus(String novo, String motivo) {
        this.motivoBloqueio = TarefaRegras.motivo(novo, motivo);
        if ("FEITO".equals(novo) && !"FEITO".equals(status)) concluidaEm = OffsetDateTime.now();
        if (!"FEITO".equals(novo)) concluidaEm = null;
        this.status = novo;
        this.atualizadaEm = OffsetDateTime.now();
    }

    /** Documento renomeado/movido: só troca o caminho do link (não conta como edição da tarefa). */
    public void religar(String link) { this.link = link; }

    public void setOrdem(int ordem) { this.ordem = ordem; }

    public Long getId() { return id; }
    public Long getSquadId() { return squadId; }
    public Long getProjetoId() { return projetoId; }
    public String getTitulo() { return titulo; }
    public String getDescricao() { return descricao; }
    public String getStatus() { return status; }
    public String getPrioridade() { return prioridade; }
    public List<String> getTags() { return List.of(tags); }
    public String getLink() { return link; }
    public String getMotivoBloqueio() { return motivoBloqueio; }
    public int getOrdem() { return ordem; }
    public OffsetDateTime getCriadaEm() { return criadaEm; }
    public OffsetDateTime getAtualizadaEm() { return atualizadaEm; }
    public OffsetDateTime getConcluidaEm() { return concluidaEm; }

    public String getOwner() { return owner; }
}

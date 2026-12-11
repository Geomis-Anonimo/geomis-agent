package com.geomis.tarefas;

import jakarta.persistence.*;

@Entity
@Table(name = "projeto")
public class Projeto {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "squad_id", nullable = false) private Long squadId;
    @Column(nullable = false) private String slug;
    @Column(nullable = false) private String nome;
    private String descricao;
    @Column(name = "contexto_md") private String contextoMd;
    @Column(nullable = false) private boolean arquivado;

    protected Projeto() {}

    public Projeto(Long squadId) { this.squadId = squadId; }

    public void editar(Long squadId, String slug, String nome, String descricao, String contextoMd, boolean arquivado) {
        this.squadId = squadId;
        this.slug = slug;
        this.nome = nome;
        this.descricao = descricao;
        this.contextoMd = contextoMd;
        this.arquivado = arquivado;
    }

    public Long getId() { return id; }
    public Long getSquadId() { return squadId; }
    public String getSlug() { return slug; }
    public String getNome() { return nome; }
    public String getDescricao() { return descricao; }
    public String getContextoMd() { return contextoMd; }
    public boolean isArquivado() { return arquivado; }
}

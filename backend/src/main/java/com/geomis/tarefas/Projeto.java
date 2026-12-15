package com.geomis.tarefas;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

@Entity
@Table(name = "projeto")
public class Projeto {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "squad_id", nullable = false) private Long squadId;
    @Column(nullable = false) private String slug;
    @Column(nullable = false) private String nome;
    private String descricao;
    @Column(name = "contexto_md") private String contextoMd;
    @Column(nullable = false) private boolean arquivado;
    private String pasta; // pasta de Documentos de origem; null = criado na mão
    @Column(name = "pasta_ausente", nullable = false) private boolean pastaAusente;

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

    /** Criado pela sincronização com Documentos. */
    public static Projeto daPasta(Long squadId, String slug, String nome, String contextoMd, String pasta) {
        Projeto p = new Projeto(squadId);
        p.slug = slug;
        p.nome = nome;
        p.contextoMd = contextoMd;
        p.pasta = pasta;
        return p;
    }

    /** A pasta foi renomeada/movida em Documentos: o mesmo registro passa a apontar para o caminho novo. */
    public void religar(String pasta, String slug, String nome, Long squadId) {
        this.pasta = pasta;
        if (slug != null) this.slug = slug;
        if (nome != null) this.nome = nome;
        if (squadId != null) this.squadId = squadId;
    }

    public void soltarPasta() { this.pasta = null; }
    public void setContextoMd(String contextoMd) { this.contextoMd = contextoMd; }

    /** Mesma ideia de {@link Squad#reaproveitavel}: projeto sem pasta, arquivado por ela ter sumido, do mesmo time e nome. */
    public boolean reaproveitavel(Long squadId, String nome) {
        return pasta == null && pastaAusente && this.squadId.equals(squadId) && this.nome.equalsIgnoreCase(nome);
    }

    public void presente() { if (pastaAusente) { pastaAusente = false; arquivado = false; } }
    public void ausente() { if (!pastaAusente) { pastaAusente = true; arquivado = true; } }
    /** README da pasta apareceu e o projeto ainda não tem documento: passa a usar o README. */
    public void documentoPadrao(String readme) { if (contextoMd == null && readme != null) contextoMd = readme; }

    public Long getId() { return id; }
    public String getPasta() { return pasta; }
    public Long getSquadId() { return squadId; }
    public String getSlug() { return slug; }
    public String getNome() { return nome; }
    public String getDescricao() { return descricao; }
    public String getContextoMd() { return contextoMd; }
    public boolean isArquivado() { return arquivado; }
    public boolean isPastaAusente() { return pastaAusente; }

    public String getOwner() { return owner; }
}

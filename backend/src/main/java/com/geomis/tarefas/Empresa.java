package com.geomis.tarefas;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

/** Empresa = pasta da raiz de Documentos. Só existe pela sincronização com os documentos. */
@Entity
@Table(name = "empresa")
public class Empresa {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, unique = true) private String slug;
    @Column(nullable = false) private String nome;
    @Column(nullable = false, unique = true) private String pasta;
    @Column(nullable = false) private boolean arquivado;
    @Column(name = "pasta_ausente", nullable = false) private boolean pastaAusente;

    protected Empresa() {}

    public Empresa(String slug, String nome, String pasta) {
        this.slug = slug;
        this.nome = nome;
        this.pasta = pasta;
    }

    /** A pasta foi renomeada em Documentos: a mesma empresa passa a apontar para o caminho novo. */
    public void religar(String pasta, String slug, String nome) {
        this.pasta = pasta;
        if (slug != null) this.slug = slug;
        if (nome != null) this.nome = nome;
    }

    /** A pasta existe: desarquiva se quem arquivou foi a sincronização. */
    public void presente() {
        if (pastaAusente) { pastaAusente = false; arquivado = false; }
    }

    /** A pasta sumiu: arquiva (as tarefas ficam). */
    public void ausente() {
        if (!pastaAusente) { pastaAusente = true; arquivado = true; }
    }

    public Long getId() { return id; }
    public String getSlug() { return slug; }
    public String getNome() { return nome; }
    public String getPasta() { return pasta; }
    public boolean isArquivado() { return arquivado; }

    public String getOwner() { return owner; }
}

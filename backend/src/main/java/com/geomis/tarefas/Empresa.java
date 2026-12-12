package com.geomis.tarefas;

import jakarta.persistence.*;

/** Empresa = pasta da raiz de Documentos. Só existe pela sincronização com os documentos. */
@Entity
@Table(name = "empresa")
public class Empresa {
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
}

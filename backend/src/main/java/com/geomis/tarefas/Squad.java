package com.geomis.tarefas;

import jakarta.persistence.*;

@Entity
@Table(name = "squad")
public class Squad {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, unique = true) private String slug;
    @Column(nullable = false) private String nome;
    @Column(nullable = false) private int ordem;
    @Column(nullable = false) private boolean arquivado;

    protected Squad() {}

    public Squad(String slug, String nome, int ordem) {
        this.slug = slug;
        this.nome = nome;
        this.ordem = ordem;
    }

    public void editar(String slug, String nome, int ordem, boolean arquivado) {
        this.slug = slug;
        this.nome = nome;
        this.ordem = ordem;
        this.arquivado = arquivado;
    }

    public Long getId() { return id; }
    public String getSlug() { return slug; }
    public String getNome() { return nome; }
    public int getOrdem() { return ordem; }
    public boolean isArquivado() { return arquivado; }
}

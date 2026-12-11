package com.geomis.sites;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "site")
public class Site {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, unique = true) private String slug;
    @Column(nullable = false) private String titulo;
    @Column(nullable = false) private String acesso = "login";
    @Column(name = "senha_hash") private String senhaHash;
    @Column(name = "acesso_versao", nullable = false) private int acessoVersao = 1;
    @Column(name = "ultimo_commit") private String ultimoCommit;
    @Column(name = "sincronizado_em") private OffsetDateTime sincronizadoEm;
    @Column(name = "criado_em", nullable = false) private OffsetDateTime criadoEm = OffsetDateTime.now();
    @Column(name = "atualizado_em", nullable = false) private OffsetDateTime atualizadoEm = OffsetDateTime.now();

    protected Site() {}

    public Site(String slug, String titulo) {
        this.slug = slug;
        this.titulo = titulo;
    }

    public void setTitulo(String titulo) { this.titulo = titulo; touch(); }

    public void setAcesso(String acesso, String senhaHash) {
        this.acesso = acesso;
        this.senhaHash = senhaHash;
        this.acessoVersao++;
        touch();
    }

    public void synced(String commit) {
        this.ultimoCommit = commit;
        this.sincronizadoEm = OffsetDateTime.now();
    }

    public void touch() { this.atualizadoEm = OffsetDateTime.now(); }

    public Long getId() { return id; }
    public String getSlug() { return slug; }
    public String getTitulo() { return titulo; }
    public String getAcesso() { return acesso; }
    public String getSenhaHash() { return senhaHash; }
    public int getAcessoVersao() { return acessoVersao; }
    public String getUltimoCommit() { return ultimoCommit; }
    public OffsetDateTime getSincronizadoEm() { return sincronizadoEm; }
    public OffsetDateTime getCriadoEm() { return criadoEm; }
    public OffsetDateTime getAtualizadoEm() { return atualizadoEm; }
}

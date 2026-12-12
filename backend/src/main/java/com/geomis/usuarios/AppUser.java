package com.geomis.usuarios;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

/** Usuário cadastrado pelo admin (os admins também ganham uma linha, só para o nome). REGRAS.md 19. */
@Entity
@Table(name = "app_user")
public class AppUser {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private String email;

    @Column(nullable = false)
    private String nome;

    @Column(nullable = false)
    private boolean ativo = true;

    /** Pode usar a chave de API do servidor (do admin) até esta data. Null = não pode. */
    @Column(name = "chave_admin_ate")
    private OffsetDateTime chaveAdminAte;

    @Column(name = "criado_por", updatable = false)
    private String criadoPor;

    @Column(name = "criado_em", nullable = false, updatable = false)
    private OffsetDateTime criadoEm = OffsetDateTime.now();

    protected AppUser() {}

    public AppUser(String email, String nome, String criadoPor) {
        this.email = email;
        this.nome = nome;
        this.criadoPor = criadoPor;
    }

    public Long getId() { return id; }
    public String getEmail() { return email; }
    public String getNome() { return nome; }
    public boolean isAtivo() { return ativo; }
    public OffsetDateTime getChaveAdminAte() { return chaveAdminAte; }
    public OffsetDateTime getCriadoEm() { return criadoEm; }

    public void setNome(String nome) { this.nome = nome; }
    public void setAtivo(boolean ativo) { this.ativo = ativo; }
    public void setChaveAdminAte(OffsetDateTime ate) { this.chaveAdminAte = ate; }

    /** A permissão de usar a chave do admin vale agora? */
    public boolean usaChaveAdmin(OffsetDateTime agora) {
        return chaveAdminAte != null && agora.isBefore(chaveAdminAte);
    }
}

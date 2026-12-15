package com.geomis.tarefas;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

@Entity
@Table(name = "squad")
public class Squad {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, unique = true) private String slug;
    @Column(nullable = false) private String nome;
    @Column(nullable = false) private int ordem;
    @Column(nullable = false) private boolean arquivado;
    @Column(name = "empresa_id") private Long empresaId;
    private String pasta; // pasta de Documentos de origem; null = criado na mão
    @Column(name = "pasta_ausente", nullable = false) private boolean pastaAusente;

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

    /** Criado pela sincronização com Documentos. */
    public static Squad daPasta(String slug, String nome, Long empresaId, String pasta) {
        Squad s = new Squad(slug, nome, 0);
        s.empresaId = empresaId;
        s.pasta = pasta;
        return s;
    }

    /** A pasta foi renomeada/movida em Documentos: o mesmo registro passa a apontar para o caminho novo. */
    public void religar(String pasta, String slug, String nome, Long empresaId) {
        this.pasta = pasta;
        if (slug != null) this.slug = slug;
        if (nome != null) this.nome = nome;
        if (empresaId != null) this.empresaId = empresaId;
    }

    /** Solta o vínculo com a pasta (vira time criado na mão; tarefas ficam). */
    public void soltarPasta() { this.pasta = null; }

    /**
     * Time que já veio desta empresa com este nome, perdeu a pasta (apagada ou solta num move) e ficou arquivado:
     * quando a pasta volta com o mesmo nome, é ele que volta, em vez de nascer um time duplicado ("-2").
     */
    public boolean reaproveitavel(Long empresaId, String nome) {
        return pasta == null && pastaAusente && java.util.Objects.equals(this.empresaId, empresaId) && this.nome.equalsIgnoreCase(nome);
    }

    public void presente() { if (pastaAusente) { pastaAusente = false; arquivado = false; } }
    public void ausente() { if (!pastaAusente) { pastaAusente = true; arquivado = true; } }

    public Long getId() { return id; }
    public Long getEmpresaId() { return empresaId; }
    public String getPasta() { return pasta; }
    public String getSlug() { return slug; }
    public String getNome() { return nome; }
    public int getOrdem() { return ordem; }
    public boolean isArquivado() { return arquivado; }
    public boolean isPastaAusente() { return pastaAusente; }

    public String getOwner() { return owner; }
}

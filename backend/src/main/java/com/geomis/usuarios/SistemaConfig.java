package com.geomis.usuarios;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

/** Configuração do sistema (não é de um usuário). Só o admin altera. */
@Entity
@Table(name = "sistema_config")
public class SistemaConfig {
    @Id
    private String chave;

    private String valor;

    @Column(name = "atualizado_em", nullable = false)
    private OffsetDateTime atualizadoEm = OffsetDateTime.now();

    protected SistemaConfig() {}

    public SistemaConfig(String chave, String valor) {
        this.chave = chave;
        this.valor = valor;
    }

    public String getChave() { return chave; }
    public String getValor() { return valor; }

    public void setValor(String valor) {
        this.valor = valor;
        this.atualizadoEm = OffsetDateTime.now();
    }
}

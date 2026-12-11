package com.geomis.lembretes;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "lembrete_disparo")
public class LembreteDisparo {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "lembrete_id", nullable = false) private Long lembreteId;
    @Column(nullable = false) private OffsetDateTime ocorrencia;
    @Column(name = "enviado_em", nullable = false) private OffsetDateTime enviadoEm = OffsetDateTime.now();
    @Column(nullable = false) private String status;
    private String detalhe;

    protected LembreteDisparo() {}

    public LembreteDisparo(Long lembreteId, OffsetDateTime ocorrencia, String status, String detalhe) {
        this.lembreteId = lembreteId;
        this.ocorrencia = ocorrencia;
        this.status = status;
        this.detalhe = detalhe;
    }
}

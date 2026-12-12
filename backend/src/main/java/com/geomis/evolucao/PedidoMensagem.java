package com.geomis.evolucao;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Uma fala da conversa do pedido: do admin, do agente (resposta do workflow) ou do sistema (status, erros). */
@Entity
@Table(name = "evolucao_mensagem")
public class PedidoMensagem {
    public static final String ADMIN = "admin";
    public static final String AGENTE = "agente";
    public static final String SISTEMA = "sistema";

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "pedido_id", nullable = false) private UUID pedidoId;
    @Column(nullable = false) private String autor;
    @Column(nullable = false, columnDefinition = "text") private String texto;
    @Column(name = "criado_em", nullable = false) private OffsetDateTime criadoEm;

    protected PedidoMensagem() {}

    public PedidoMensagem(UUID pedidoId, String autor, String texto) {
        this.pedidoId = pedidoId;
        this.autor = autor;
        this.texto = texto;
        this.criadoEm = OffsetDateTime.now();
    }

    public Long getId() { return id; }
    public UUID getPedidoId() { return pedidoId; }
    public String getAutor() { return autor; }
    public String getTexto() { return texto; }
    public OffsetDateTime getCriadoEm() { return criadoEm; }
}

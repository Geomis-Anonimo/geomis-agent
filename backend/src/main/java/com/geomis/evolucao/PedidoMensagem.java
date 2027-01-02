package com.geomis.evolucao;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.List;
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
    /** Arquivos de texto anexados à fala (JSON [{nome, conteudo}]); null quando não há. */
    @Column(columnDefinition = "text") private String anexos;
    /** Sites de referência escolhidos na fala (JSON; só nomes e tamanhos, nunca o conteúdo); null quando não há. */
    @Column(columnDefinition = "text") private String referencias;
    @Column(name = "criado_em", nullable = false) private OffsetDateTime criadoEm;

    protected PedidoMensagem() {}

    public PedidoMensagem(UUID pedidoId, String autor, String texto) {
        this.pedidoId = pedidoId;
        this.autor = autor;
        this.texto = texto;
        this.criadoEm = OffsetDateTime.now();
    }

    public PedidoMensagem(UUID pedidoId, String autor, String texto, List<Anexo> anexos) {
        this(pedidoId, autor, texto);
        this.anexos = anexos == null || anexos.isEmpty() ? null : Anexo.toJson(anexos);
    }

    void referencias(List<Referencia> l) {
        this.referencias = l == null || l.isEmpty() ? null : Referencia.toJson(l);
    }

    public List<Referencia> referencias() { return Referencia.fromJson(referencias); }
    public List<Anexo> anexos() { return Anexo.fromJson(anexos); }

    public Long getId() { return id; }
    public UUID getPedidoId() { return pedidoId; }
    public String getAutor() { return autor; }
    public String getTexto() { return texto; }
    public OffsetDateTime getCriadoEm() { return criadoEm; }
}

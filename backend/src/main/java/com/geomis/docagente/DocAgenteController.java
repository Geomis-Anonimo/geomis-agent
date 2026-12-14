package com.geomis.docagente;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Configurações › Documentação do agente: a pasta de cada usuário (REGRAS.md 15.3). */
@RestController
@RequestMapping("/api/doc-agente")
public class DocAgenteController {
    public record Pedido(@Size(max = 500) String pasta) {}

    private final DocAgenteService service;

    public DocAgenteController(DocAgenteService service) {
        this.service = service;
    }

    @GetMapping
    public DocAgenteService.Estado get() {
        return service.estado();
    }

    @PutMapping
    public DocAgenteService.Estado put(@Valid @RequestBody Pedido r) {
        return service.salvar(r.pasta());
    }
}

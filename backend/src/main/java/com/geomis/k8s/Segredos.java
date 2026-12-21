package com.geomis.k8s;

import java.util.List;

/**
 * Permissões de Secrets de um cluster (REGRAS.md 24). Desligado por padrão. Listar = o tipo "secrets" na lista de tipos,
 * só nos {@code namespaces} daqui; revelar = botão "Mostrar" por chave, sempre com a senha do Geomis, 30 s na tela.
 */
public record Segredos(List<String> namespaces, boolean revelar) {
    public static final Segredos NENHUM = new Segredos(List.of(), false);
}

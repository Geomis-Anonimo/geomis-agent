package com.geomis.evolucao;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/**
 * Um site anexado como referência a uma fala do admin (REGRAS.md 18.2): o que foi escolhido e os tamanhos na hora.
 * O conteúdo não é guardado no pedido; {@code inteiro} = o site todo (senão, só os arquivos listados).
 */
public record Referencia(String site, boolean inteiro, List<Arquivo> arquivos) {
    /** tamanho em caracteres. */
    public record Arquivo(String caminho, int tamanho) {}

    private static final JsonMapper JSON = JsonMapper.builder().build();

    static String toJson(List<Referencia> l) {
        return JSON.writeValueAsString(l);
    }

    static List<Referencia> fromJson(String s) {
        if (s == null || s.isBlank()) return List.of();
        try {
            return JSON.readValue(s, new TypeReference<List<Referencia>>() {});
        } catch (JacksonException e) {
            return List.of();
        }
    }
}

package com.geomis.evolucao;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/** Arquivo de texto de referência anexado a uma fala do admin (REGRAS.md 18.2). */
public record Anexo(String nome, String conteudo) {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static String toJson(List<Anexo> l) {
        return JSON.writeValueAsString(l);
    }

    static List<Anexo> fromJson(String s) {
        if (s == null || s.isBlank()) return List.of();
        try {
            return JSON.readValue(s, new TypeReference<List<Anexo>>() {});
        } catch (JacksonException e) {
            return List.of();
        }
    }
}

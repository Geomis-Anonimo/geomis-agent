package com.geomis.docagente;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Junta a nota de documentação que o agente de código deixa no PR (docs-sistema/&lt;modulo&gt;.md) ao README do módulo
 * (REGRAS.md 15.3). Sem IA e sem chat. "Estado atual" é substituído; "Histórico" ganha uma linha com data e título;
 * as outras seções só ganham linhas que ainda não existem (rodar duas vezes a mesma nota não duplica nada).
 */
final class DocNotaMesclar {
    private DocNotaMesclar() {}

    static final String ESTADO = "Estado atual";
    static final String HISTORICO = "Histórico";
    private static final Set<String> VAZIOS = Set.of("-", "(a descrever)", "- (sem entradas ainda)", "(sem entradas ainda)");
    private static final int MAX_LINHA = 400;

    private record Doc(List<String> inicio, Map<String, List<String>> secoes) {}

    static String mesclar(String readme, String nota, String data, String titulo) {
        Doc r = ler(readme);
        Doc n = ler(nota);
        for (Map.Entry<String, List<String>> e : n.secoes().entrySet()) {
            String secao = e.getKey();
            List<String> novas = util(e.getValue());
            if (novas.isEmpty()) continue;
            List<String> atual = r.secoes().computeIfAbsent(secao, k -> new ArrayList<>());
            if (ESTADO.equals(secao)) {
                atual.clear();
                atual.addAll(novas);
            } else if (HISTORICO.equals(secao)) {
                String frase = limpa(novas.get(0).replaceFirst("^[-*]\\s*", ""));
                String linha = "- " + data + " — " + limpa(titulo) + (frase.isEmpty() ? "" : ": " + frase);
                if (!jaTem(atual, linha)) {
                    atual.removeIf(DocNotaMesclar::vazia);
                    atual.add(linha);
                }
            } else {
                for (String l : novas) {
                    if (jaTem(atual, l)) continue;
                    atual.removeIf(DocNotaMesclar::vazia);
                    atual.add(l);
                }
            }
        }
        return escrever(r);
    }

    private static Doc ler(String texto) {
        List<String> inicio = new ArrayList<>();
        Map<String, List<String>> secoes = new LinkedHashMap<>();
        List<String> atual = inicio;
        if (texto != null) {
            for (String linha : texto.replace("\r", "").split("\n", -1)) {
                if (linha.startsWith("## ")) {
                    atual = secoes.computeIfAbsent(linha.substring(3).strip(), k -> new ArrayList<>());
                } else {
                    atual.add(linha);
                }
            }
        }
        return new Doc(inicio, secoes);
    }

    /** Linhas com texto, sem as de preenchimento do modelo e cortadas no limite. */
    private static List<String> util(List<String> linhas) {
        List<String> out = new ArrayList<>();
        for (String l : linhas) {
            String s = l.stripTrailing();
            if (s.isBlank() || vazia(s)) continue;
            out.add(s.length() > MAX_LINHA ? s.substring(0, MAX_LINHA) : s);
        }
        return out;
    }

    private static boolean vazia(String linha) {
        return VAZIOS.contains(linha.strip());
    }

    private static boolean jaTem(List<String> linhas, String nova) {
        String alvo = nova.strip();
        for (String l : linhas) if (l.strip().equals(alvo)) return true;
        return false;
    }

    private static String limpa(String s) {
        String v = s == null ? "" : s.replaceAll("\\s+", " ").strip();
        return v.length() > MAX_LINHA ? v.substring(0, MAX_LINHA) : v;
    }

    private static String escrever(Doc d) {
        StringBuilder sb = new StringBuilder(String.join("\n", d.inicio()).stripTrailing());
        for (Map.Entry<String, List<String>> e : d.secoes().entrySet()) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append("## ").append(e.getKey()).append("\n");
            sb.append(String.join("\n", e.getValue()).strip());
        }
        return sb.toString().stripTrailing() + "\n";
    }
}

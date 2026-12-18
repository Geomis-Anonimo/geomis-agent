package com.geomis.metricas;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Custo estimado de uma chamada de IA (REGRAS.md 22.3). Fórmula:
 * custo = tokens_in / 1.000.000 × preço_entrada + tokens_out / 1.000.000 × preço_saída.
 * Se o provedor devolveu o custo real, ele vale no lugar da estimativa. Sem preço cadastrado e sem custo real, o custo é
 * desconhecido (null): nunca se inventa valor.
 */
public final class CustoIa {
    private CustoIa() {}

    /** Preço por milhão de tokens de um modelo (o id cadastrado vale como prefixo). */
    public record Preco(String modelo, double entradaMi, double saidaMi) {}

    /** tipo: real | eq | estimado | sem_preco. usd é null quando sem_preco. */
    public record Resultado(Double usd, String tipo) {}

    /** O preço do modelo: o cadastro de prefixo mais longo que casa (ignora maiúsculas e o "provedor/" do OpenRouter). */
    public static Optional<Preco> achar(List<Preco> precos, String modelo) {
        if (modelo == null || modelo.isBlank()) return Optional.empty();
        String m = modelo.toLowerCase(Locale.ROOT).strip();
        String semProvedor = m.contains("/") ? m.substring(m.lastIndexOf('/') + 1) : m;
        return precos.stream()
                .filter(p -> {
                    String k = p.modelo().toLowerCase(Locale.ROOT).strip();
                    return !k.isEmpty() && (m.startsWith(k) || semProvedor.startsWith(k));
                })
                .max(Comparator.comparingInt(p -> p.modelo().length()));
    }

    /**
     * @param custoReal custo informado pelo provedor (ex.: OpenRouter, Claude Agent SDK); null se não veio
     * @param equivalente assinatura (Claude Code): o valor é o que custaria na API, marcado "eq."
     */
    public static Resultado calcular(List<Preco> precos, String modelo, long tokensIn, long tokensOut,
                                     Double custoReal, boolean equivalente) {
        if (custoReal != null && custoReal >= 0) return new Resultado(custoReal, equivalente ? "eq" : "real");
        Optional<Preco> p = achar(precos, modelo);
        if (p.isEmpty()) return new Resultado(null, "sem_preco");
        double usd = Math.max(0, tokensIn) / 1_000_000.0 * p.get().entradaMi() + Math.max(0, tokensOut) / 1_000_000.0 * p.get().saidaMi();
        return new Resultado(usd, equivalente ? "eq" : "estimado");
    }
}

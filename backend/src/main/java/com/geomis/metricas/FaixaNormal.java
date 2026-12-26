package com.geomis.metricas;

/**
 * Faixa normal e decisão de anomalia (REGRAS.md 22.6).
 * Faixa = média e desvio da métrica no mesmo dia da semana e na mesma hora, nas últimas semanas.
 * Anomalia = valor fora de média ± k × desvio, no sentido que importa para a série e acima do volume mínimo ({@link Regra}).
 * Com pouco histórico, só os limites fixos da série valem.
 */
public final class FaixaNormal {
    private FaixaNormal() {}

    public record Faixa(double media, double desvio, long n) {
        public double minimo(double sigmas) { return media - sigmas * desvio; }
        public double maximo(double sigmas) { return media + sigmas * desvio; }
    }

    /** Em que sentido sair da faixa é problema. */
    public enum Direcao { ACIMA, ABAIXO, AMBAS }

    /**
     * Como a faixa vale para uma série.
     * @param pisoDesvio menor desvio aceito, na unidade da série (série quase parada não alarma por oscilação pequena)
     * @param minimo abaixo deste valor, subir além da faixa não é anomalia (0 = sem mínimo)
     */
    public record Regra(Direcao direcao, double pisoDesvio, double minimo) {
        public static final Regra PADRAO = new Regra(Direcao.AMBAS, 0, 0);

        public static Regra acima(double pisoDesvio, double minimo) { return new Regra(Direcao.ACIMA, pisoDesvio, minimo); }
    }

    /** Desvio usado na conta: o real, nunca menor que o piso da série, 5% da média ou 0,01. */
    public static double desvioEfetivo(Faixa f, Regra r) {
        return Math.max(Math.max(f.desvio(), r.pisoDesvio()), Math.max(Math.abs(f.media()) * 0.05, 0.01));
    }

    /** Limites fixos de uma série (null = sem limite naquele lado). */
    public record Limites(Double min, Double max) {
        public static final Limites NENHUM = new Limites(null, null);
    }

    /**
     * @param base "faixa" ou "limite"
     * @param razao valor ÷ esperado (null se o esperado é zero); acima de 1 = acima do normal
     */
    public record Avaliacao(boolean fora, String base, double esperado, Double razao, boolean acima, String severidade) {}

    /** Média e desvio (populacional) a partir de n, soma e soma dos quadrados. */
    public static Faixa de(long n, double soma, double somaQuad) {
        if (n <= 0) return new Faixa(0, 0, 0);
        double media = soma / n;
        double var = Math.max(0, somaQuad / n - media * media);
        return new Faixa(media, Math.sqrt(var), n);
    }

    /**
     * @param faixa null quando a faixa ainda não está pronta (menos de 7 dias de histórico): só os limites fixos valem
     */
    public static Avaliacao avaliar(double valor, Faixa faixa, Limites fixos, double sigmas) {
        return avaliar(valor, faixa, fixos, sigmas, Regra.PADRAO);
    }

    public static Avaliacao avaliar(double valor, Faixa faixa, Limites fixos, double sigmas, Regra regra) {
        if (faixa != null && faixa.n() > 0) {
            double z = Math.abs(valor - faixa.media()) / desvioEfetivo(faixa, regra);
            boolean sentido = valor > faixa.media()
                    ? regra.direcao() != Direcao.ABAIXO && valor >= regra.minimo()
                    : regra.direcao() != Direcao.ACIMA;
            boolean fora = z > sigmas && sentido;
            String sev = !fora ? "info" : z < sigmas * 1.5 ? "info" : z < sigmas * 2 ? "atencao" : "erro";
            return new Avaliacao(fora, "faixa", faixa.media(), razao(valor, faixa.media()), valor > faixa.media(), sev);
        }
        Limites l = fixos == null ? Limites.NENHUM : fixos;
        if (l.max() != null && valor > l.max()) {
            return new Avaliacao(true, "limite", l.max(), razao(valor, l.max()), true, valor > l.max() * 1.5 ? "erro" : "atencao");
        }
        if (l.min() != null && valor < l.min()) {
            return new Avaliacao(true, "limite", l.min(), razao(valor, l.min()), false, valor < l.min() * 0.5 ? "erro" : "atencao");
        }
        double ref = l.max() != null ? l.max() : l.min() != null ? l.min() : 0;
        return new Avaliacao(false, "limite", ref, razao(valor, ref), false, "info");
    }

    static Double razao(double valor, double esperado) {
        return Math.abs(esperado) < 1e-9 ? null : valor / esperado;
    }

    /** Texto da comparação: "3,2× acima do normal" / "0,4× do normal (abaixo)". */
    public static String comparacao(Avaliacao a) {
        if (a.razao() == null) return a.acima() ? "acima do normal" : "abaixo do normal";
        String r = String.format(java.util.Locale.forLanguageTag("pt-BR"), "%.1f", a.razao());
        return a.acima() ? r + "× acima do normal" : r + "× do normal (abaixo)";
    }
}

package com.geomis.k8s;

import com.geomis.common.BusinessException;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Janela de conexão de um cluster (REGRAS.md 24): dias da semana, hora de início e de fim, num fuso. Fora dela o Geomis recusa a
 * Ponte e as leituras, sem exceção. {@code ativa = false} é "sempre ligado". Início maior que o fim atravessa a meia-noite
 * (ex.: 22:00 às 06:00; o dia é o do início).
 */
public record Janela(boolean ativa, List<Integer> dias, LocalTime inicio, LocalTime fim, String fuso) {
    public static final String FUSO_PADRAO = "America/Sao_Paulo";
    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");
    private static final String[] DIA_CURTO = {"", "seg", "ter", "qua", "qui", "sex", "sáb", "dom"};

    public static final Janela SEMPRE = new Janela(false, List.of(1, 2, 3, 4, 5, 6, 7), LocalTime.of(6, 0), LocalTime.of(22, 0), FUSO_PADRAO);

    /** Monta e valida (vem do painel ou do banco). */
    public static Janela de(boolean ativa, List<Integer> dias, String inicio, String fim, String fuso) {
        List<Integer> d = dias == null ? List.of(1, 2, 3, 4, 5, 6, 7) : dias.stream().filter(Objects::nonNull).distinct().sorted().toList();
        for (int x : d) if (x < 1 || x > 7) throw new BusinessException("Dia da semana inválido.");
        LocalTime i = hora(inicio == null || inicio.isBlank() ? "06:00" : inicio, "início");
        LocalTime f = hora(fim == null || fim.isBlank() ? "22:00" : fim, "fim");
        String z = fuso == null || fuso.isBlank() ? FUSO_PADRAO : fuso.trim();
        try {
            ZoneId.of(z);
        } catch (DateTimeException e) {
            throw new BusinessException("Fuso horário inválido: " + z + ".");
        }
        if (ativa) {
            if (d.isEmpty()) throw new BusinessException("Escolha ao menos um dia da semana para a janela.");
            if (i.equals(f)) throw new BusinessException("Início e fim da janela não podem ser iguais (para 24 h, use \"sempre ligado\").");
        }
        return new Janela(ativa, d, i, f, z);
    }

    public static Janela deCsv(boolean ativa, String diasCsv, String inicio, String fim, String fuso) {
        List<Integer> d = new ArrayList<>();
        if (diasCsv != null) for (String s : diasCsv.split(",")) {
            String t = s.trim();
            if (t.matches("[1-7]")) d.add(Integer.parseInt(t));
        }
        try {
            return de(ativa, d, inicio, fim, fuso);
        } catch (BusinessException e) {
            return SEMPRE; // linha corrompida no banco: nunca derruba a leitura de clusters
        }
    }

    private static LocalTime hora(String s, String qual) {
        try {
            if (!s.matches("\\d{2}:\\d{2}")) throw new DateTimeException("formato");
            return LocalTime.parse(s, HORA);
        } catch (DateTimeException e) {
            throw new BusinessException("Hora de " + qual + " inválida (use HH:MM).");
        }
    }

    public String diasCsv() {
        return String.join(",", dias.stream().map(String::valueOf).toList());
    }

    public String inicioTxt() { return inicio.format(HORA); }

    public String fimTxt() { return fim.format(HORA); }

    public boolean aberta(Instant agora) {
        if (!ativa) return true;
        ZonedDateTime z = agora.atZone(ZoneId.of(fuso));
        LocalTime t = z.toLocalTime();
        int dia = z.getDayOfWeek().getValue();
        if (inicio.isBefore(fim)) return dias.contains(dia) && !t.isBefore(inicio) && t.isBefore(fim);
        int ontem = dia == 1 ? 7 : dia - 1;
        return (dias.contains(dia) && !t.isBefore(inicio)) || (dias.contains(ontem) && t.isBefore(fim));
    }

    /** Quando a janela volta a abrir ("06:00", ou "06:00 (seg)" se não for nas próximas 24 h). Vazio se está aberta. */
    public String voltaAs(Instant agora) {
        if (aberta(agora)) return "";
        ZoneId zona = ZoneId.of(fuso);
        ZonedDateTime z = agora.atZone(zona);
        for (int d = 0; d <= 8; d++) {
            ZonedDateTime cand = z.toLocalDate().plusDays(d).atTime(inicio).atZone(zona);
            if (cand.isAfter(z) && dias.contains(cand.getDayOfWeek().getValue())) {
                boolean logo = Duration.between(z, cand).compareTo(Duration.ofHours(24)) < 0;
                return inicioTxt() + (logo ? "" : " (" + DIA_CURTO[cand.getDayOfWeek().getValue()] + ")");
            }
        }
        return inicioTxt();
    }

    /** Texto para telas e chat: "fora da janela, volta às 06:00". */
    public String mensagemFora(Instant agora) {
        return "fora da janela, volta às " + voltaAs(agora);
    }

    public String resumo() {
        return ativa ? "dias " + diasCsv() + " · " + inicioTxt() + "–" + fimTxt() + " · " + fuso : "sempre ligado";
    }
}

package com.geomis.monitor;

import com.geomis.common.Text;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Busca palavra-chave por palavra inteira, sem acento e sem diferenciar maiúsculas. */
public final class KeywordMatcher {
    private KeywordMatcher() {}

    public static Optional<String> firstMatch(String text, List<String> keywords) {
        if (text == null || text.isBlank() || keywords == null) return Optional.empty();
        String folded = Text.fold(text);
        for (String kw : keywords) {
            String k = Text.fold(kw);
            if (k.isEmpty()) continue;
            Pattern p = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(k) + "(?![\\p{L}\\p{N}])");
            if (p.matcher(folded).find()) return Optional.of(kw);
        }
        return Optional.empty();
    }
}

package com.geomis.monitor;

import com.geomis.common.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MentionNumbersTest {

    @Test
    void normalizaTiraFormatacaoEDuplicados() {
        assertEquals(List.of("5511999998888", "351912345678"),
                MentionNumbers.normalize(List.of("+55 (11) 99999-8888", "5511999998888", " ", "+351 912 345 678")));
    }

    @Test
    void recusaNumeroCurtoOuLongo() {
        assertThrows(BusinessException.class, () -> MentionNumbers.normalize(List.of("99999-8888")));
        assertThrows(BusinessException.class, () -> MentionNumbers.normalize(List.of("1234567890123456")));
    }

    @Test
    void recusaMaisQueOLimite() {
        List<String> many = new java.util.ArrayList<>();
        for (int i = 0; i <= MentionNumbers.MAX; i++) many.add("55119999900" + String.format("%02d", i));
        assertThrows(BusinessException.class, () -> MentionNumbers.normalize(many));
    }

    @Test
    void celularDoBrasilValeComESemONove() {
        assertEquals(List.of("5511999998888", "551199998888"), List.copyOf(MentionNumbers.variants("5511999998888")));
        assertEquals(List.of("551199998888", "5511999998888"), List.copyOf(MentionNumbers.variants("551199998888")));
        assertEquals(List.of("351912345678"), List.copyOf(MentionNumbers.variants("351912345678")));
    }

    @Test
    void detectaMarcacaoETexto() {
        List<String> nums = List.of("5511999998888");
        assertTrue(MentionNumbers.mentioned(nums, List.of("551199998888@s.whatsapp.net"), "oi"));
        assertTrue(MentionNumbers.mentioned(nums, List.of(), "fala @5511999998888"));
        assertFalse(MentionNumbers.mentioned(nums, List.of("5511777776666@s.whatsapp.net"), "oi"));
        assertFalse(MentionNumbers.mentioned(List.of(), List.of("5511999998888@s.whatsapp.net"), "@5511999998888"));
        assertFalse(MentionNumbers.mentioned(nums, null, null));
        assertFalse(MentionNumbers.mentioned(nums, Collections.emptyList(), ""));
    }
}

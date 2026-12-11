package com.geomis.common;

import org.springframework.http.HttpStatus;

/** Erro de regra de negócio. A mensagem é mostrada ao usuário (front ou WhatsApp). */
public class BusinessException extends RuntimeException {
    private final HttpStatus status;

    public BusinessException(String message) {
        this(HttpStatus.BAD_REQUEST, message);
    }

    public BusinessException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}

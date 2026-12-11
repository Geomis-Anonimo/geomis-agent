package com.geomis.auth;

import com.geomis.config.GeomisProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executor;

/** Envia o código de login pelo Gmail (SMTP). Assíncrono: o tempo de resposta não revela nada. */
@Component
public class LoginMailer {
    private static final Logger log = LoggerFactory.getLogger(LoginMailer.class);

    private final JavaMailSender mail;
    private final String from;
    private final Executor executor;

    public LoginMailer(JavaMailSender mail, GeomisProperties props, @Qualifier("mailExecutor") Executor executor) {
        this.mail = mail;
        this.from = props.mailFrom();
        this.executor = executor;
    }

    public void sendCode(String to, String code, int ttlMinutes) {
        executor.execute(() -> {
            try {
                SimpleMailMessage msg = new SimpleMailMessage();
                msg.setFrom("Geomis <" + from + ">");
                msg.setTo(to);
                msg.setSubject("Seu código de acesso ao Geomis");
                msg.setText("""
                        Seu código de acesso ao Geomis Agent:

                            %s

                        Ele vale por %d minutos e só pode ser usado uma vez.

                        Se não foi você que pediu, ignore este e-mail: sem o código ninguém entra.
                        """.formatted(code, ttlMinutes));
                mail.send(msg);
            } catch (Exception e) {
                // Nunca logar o código
                log.error("Falha ao enviar código de login: {}", e.getClass().getSimpleName());
            }
        });
    }
}

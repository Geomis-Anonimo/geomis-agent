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

    /**
     * Aviso de tentativa errada na conta (REGRAS.md 10.4). Sem dados sensíveis: nem a senha tentada nem o código.
     * bloqueio = "10 min" quando esta tentativa bloqueou o acesso; null se não.
     */
    public void sendAlert(String to, String oQue, String quando, String ip, String aparelho, String bloqueio) {
        executor.execute(() -> {
            try {
                SimpleMailMessage msg = new SimpleMailMessage();
                msg.setFrom("Geomis <" + from + ">");
                msg.setTo(to);
                msg.setSubject(bloqueio != null ? "Acesso ao Geomis bloqueado por tentativas erradas" : "Tentativa de acesso ao Geomis com erro");
                msg.setText("""
                        Houve uma tentativa de entrar na sua conta do Geomis Agent com %s.

                            Quando: %s
                            IP: %s
                            Aparelho: %s
                        %s
                        Se foi você, pode ignorar.
                        Se não foi: troque a sua senha em Configurações › Senha. Sem o código enviado ao seu e-mail
                        ninguém entra, mas a senha pode ter vazado.

                        (Enviamos no máximo um aviso a cada 10 minutos.)
                        """.formatted(oQue, quando, ip, aparelho,
                        bloqueio != null ? "\nO acesso ficou bloqueado por " + bloqueio + ".\n" : ""));
                mail.send(msg);
            } catch (Exception e) {
                log.error("Falha ao enviar aviso de tentativa de login: {}", e.getClass().getSimpleName());
            }
        });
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

package com.geomis.config;

import com.geomis.auth.LoginService;
import com.geomis.usuarios.AtualFilter;
import com.geomis.usuarios.UsuarioService;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/**
 * Duas camadas em toda rota de API:
 *  1. X-Service-Token (só o BFF tem) — ServiceTokenFilter
 *  2. JWT do usuário com sessão ativa (jti não revogado)
 * /auth/request-code, /auth/verify-code e /auth/hml-sso (só na homologação) pedem só a camada 1 (é o próprio login).
 * O webhook da Evolution usa o segredo dele; /internal/tools/execute usa o X-Agent-Token.
 */
@Configuration
public class SecurityConfig {

    /**
     * Health check do Actuator, usado pelo startupProbe/livenessProbe e pelo healthcheck do compose.
     * O Actuator só escuta em 127.0.0.1:8081 (de dentro do container) e não mostra detalhes,
     * então não pede X-Service-Token nem JWT. Sem esta cadeia, a de baixo responde 401 e o pod nunca fica pronto.
     */
    @Bean
    @Order(1)
    SecurityFilterChain actuatorHealth(HttpSecurity http) throws Exception {
        http
            .securityMatcher("/actuator/health", "/actuator/health/**")
            .csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain securityFilterChain(HttpSecurity http, GeomisProperties props, ObjectProvider<UsuarioService> usuarios,
                                            ObjectProvider<com.geomis.auth.SenhaService> senhas)
            throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .addFilterBefore(new ServiceTokenFilter(props.serviceToken()), BearerTokenAuthenticationFilter.class)
            .addFilterBefore(new AgentTokenFilter(props.agentToken()), BearerTokenAuthenticationFilter.class)
            // depois do JWT: o usuário logado vira o dono dos dados da requisição (REGRAS.md 19)
            .addFilterAfter(new AtualFilter(), BearerTokenAuthenticationFilter.class)
            .addFilterAfter(new com.geomis.auth.SenhaObrigatoriaFilter(senhas), AtualFilter.class)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/auth/request-code", "/auth/verify-code", "/auth/hml-sso").permitAll()
                .requestMatchers("/webhook/evolution/**").permitAll()
                // monitor externo (REGRAS.md 22.12): só status e versão; ainda pede o X-Service-Token do web
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/health").permitAll()
                // Ponte do módulo DevOps (REGRAS.md 24): só X-Service-Token do BFF + X-Ponte-Token do cluster (conferido no PonteController)
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/ponte/conectar", "/ponte/poll", "/ponte/resposta", "/ponte/foto").permitAll()
                // retorno do OAuth de MCP: sem JWT (o state de uso único identifica o dono); só chega com X-Service-Token
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/auth/mcp-oauth/callback").permitAll()
                // servir sites: só X-Service-Token (visitante não tem JWT); acesso por site é checado no SiteService
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/sites-serve/resolve", "/sites-serve/password",
                        "/sites-serve/sso").permitAll()
                // autenticado pelo AgentTokenFilter (X-Agent-Token); sem JWT de usuário
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/internal/tools/execute").permitAll()
                // só o admin (ALLOWED_EMAILS): evolução do código, usuários e configurações do sistema
                .requestMatchers("/api/evolucao/**", "/api/usuarios/**", "/api/sistema/**", "/api/devops/**").hasRole("ADMIN")
                .requestMatchers("/api/**").authenticated()
                .anyRequest().denyAll())
            .oauth2ResourceServer(o -> o.jwt(jwt -> jwt.jwtAuthenticationConverter(adminRole(usuarios))));
        return http.build();
    }

    /** ROLE_ADMIN para quem está em ALLOWED_EMAILS (relido a cada requisição). */
    static JwtAuthenticationConverter adminRole(ObjectProvider<UsuarioService> usuarios) {
        JwtAuthenticationConverter c = new JwtAuthenticationConverter();
        c.setJwtGrantedAuthoritiesConverter(jwt -> usuarios.getObject().isAdmin(jwt.getSubject())
                ? List.<GrantedAuthority>of(new SimpleGrantedAuthority("ROLE_ADMIN"), new SimpleGrantedAuthority("ROLE_USER"))
                : List.<GrantedAuthority>of(new SimpleGrantedAuthority("ROLE_USER")));
        return c;
    }

    @Bean
    SecretKey jwtKey(GeomisProperties props) throws NoSuchAlgorithmException {
        // SHA-256 garante 256 bits para o HS256, independente do tamanho do segredo informado
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(props.jwtSecret().getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(digest, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtKey) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtKey));
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtKey, ObjectProvider<LoginService> login) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtKey).macAlgorithm(MacAlgorithm.HS256).build();
        OAuth2TokenValidator<Jwt> issuer = JwtValidators.createDefaultWithIssuer("geomis");
        OAuth2TokenValidator<Jwt> activeSession = jwt -> login.getObject().isSessionActive(jwt.getId())
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Sessão encerrada", null));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(issuer, activeSession));
        return decoder;
    }
}

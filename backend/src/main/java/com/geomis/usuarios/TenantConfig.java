package com.geomis.usuarios;

import org.hibernate.cfg.AvailableSettings;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Liga o filtro por usuário do Hibernate (@TenantId) ao {@link Atual}. */
@Configuration
public class TenantConfig {
    @Bean
    HibernatePropertiesCustomizer tenantResolver() {
        return props -> props.put(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, new TenantResolver());
    }
}

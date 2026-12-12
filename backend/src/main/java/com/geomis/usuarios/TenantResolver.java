package com.geomis.usuarios;

import org.hibernate.context.spi.CurrentTenantIdentifierResolver;

/** Diz ao Hibernate qual usuário filtra as entidades com {@code @TenantId}. Sem usuário = raiz (sistema). */
public class TenantResolver implements CurrentTenantIdentifierResolver<String> {
    @Override
    public String resolveCurrentTenantIdentifier() {
        return Atual.tenant();
    }

    @Override
    public boolean validateExistingCurrentSessions() {
        return false;
    }

    @Override
    public boolean isRoot(String tenantId) {
        return Atual.SISTEMA.equals(tenantId);
    }
}

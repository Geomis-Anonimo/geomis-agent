package com.geomis.settings;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Configurações de cada usuário (filtradas pelo dono, @TenantId). */
public interface AppSettingRepository extends JpaRepository<AppSetting, Long> {
    Optional<AppSetting> findByKey(String key);
}

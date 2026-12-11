package com.geomis.settings;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "app_setting")
public class AppSetting {
    @Id
    @Column(name = "setting_key")
    private String key;

    @Column(name = "setting_value")
    private String value;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt = OffsetDateTime.now();

    protected AppSetting() {}

    public AppSetting(String key, String value) {
        this.key = key;
        this.value = value;
    }

    public String getKey() { return key; }
    public String getValue() { return value; }

    public void setValue(String value) {
        this.value = value;
        this.updatedAt = OffsetDateTime.now();
    }
}

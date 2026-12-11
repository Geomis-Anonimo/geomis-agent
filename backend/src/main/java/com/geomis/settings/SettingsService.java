package com.geomis.settings;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
public class SettingsService {
    public static final String AGENT_GROUP_JID = "agent_group_jid";
    public static final String AGENT_GROUP_NAME = "agent_group_name";

    private final AppSettingRepository repo;

    public SettingsService(AppSettingRepository repo) {
        this.repo = repo;
    }

    public Optional<String> get(String key) {
        return repo.findById(key).map(AppSetting::getValue).filter(v -> !v.isBlank());
    }

    @Transactional
    public void set(String key, String value) {
        AppSetting s = repo.findById(key).orElseGet(() -> new AppSetting(key, value));
        s.setValue(value);
        repo.save(s);
    }

    public Optional<String> agentGroupJid() {
        return get(AGENT_GROUP_JID);
    }

    public Optional<String> agentGroupName() {
        return get(AGENT_GROUP_NAME);
    }

    @Transactional
    public void setAgentGroup(String jid, String name) {
        set(AGENT_GROUP_JID, jid);
        set(AGENT_GROUP_NAME, name == null ? "" : name);
    }
}

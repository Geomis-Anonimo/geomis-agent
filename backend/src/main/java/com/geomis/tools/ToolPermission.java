package com.geomis.tools;

import org.hibernate.annotations.TenantId;
import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(name = "tool_permission")
public class ToolPermission {
    /** Dono (e-mail). O Hibernate preenche ao gravar e filtra toda consulta por ele (REGRAS.md 19). */
    @TenantId
    @Column(nullable = false, updatable = false)
    private String owner;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tool_key", nullable = false, updatable = false)
    private String toolKey;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "server_id")
    private McpServer server;

    @Column(name = "remote_name")
    private String remoteName;

    private String description;

    @Column(name = "input_schema", nullable = false)
    private String inputSchema = "{\"type\":\"object\"}";

    @Column(nullable = false)
    private String permission;

    @Column(nullable = false)
    private boolean destructive;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt = OffsetDateTime.now();

    protected ToolPermission() {}

    public ToolPermission(String toolKey, McpServer server, String remoteName, String permission, boolean destructive) {
        this.toolKey = toolKey;
        this.server = server;
        this.remoteName = remoteName;
        this.permission = permission;
        this.destructive = destructive;
    }

    public String getToolKey() { return toolKey; }
    public McpServer getServer() { return server; }
    public String getRemoteName() { return remoteName; }
    public String getDescription() { return description; }
    public String getInputSchema() { return inputSchema; }
    public String getPermission() { return permission; }
    public boolean isDestructive() { return destructive; }
    public boolean isInternal() { return server == null; }

    public void describe(String description, String inputSchema) {
        this.description = ToolPolicy.summarize(description, 1000);
        this.inputSchema = inputSchema;
        this.updatedAt = OffsetDateTime.now();
    }

    public void setPermission(String permission) {
        this.permission = permission;
        this.updatedAt = OffsetDateTime.now();
    }

    public String getOwner() { return owner; }
}

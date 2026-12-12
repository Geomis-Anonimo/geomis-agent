package com.geomis.usuarios;

import com.geomis.config.GeomisProperties;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

/**
 * Passa os dados que já existiam (de antes do multiusuário) para o admin: o 1º e-mail de ALLOWED_EMAILS.
 * É Java, e não SQL, para o e-mail vir do ambiente e não ficar escrito no repositório.
 * Banco vazio (homologação, instalação nova): não precisa de e-mail nenhum.
 * Bean do Spring: o Flyway do Spring Boot recebe as JavaMigration do contexto.
 */
@Component
public class V13__dono_dos_dados_existentes extends BaseJavaMigration {

    static final List<String> TABELAS = List.of(
            "app_setting", "monitor_rule", "monitor_alert", "mcp_server", "tool_permission", "tool_event",
            "tool_approval", "lembrete", "squad", "projeto", "tarefa", "empresa", "doc_node", "site",
            "notification_rule", "push_subscription", "agent_write_target", "agent_scheduled_message",
            "whatsapp_group", "agent_conversation");

    private final GeomisProperties props;

    public V13__dono_dos_dados_existentes(GeomisProperties props) {
        this.props = props;
    }

    @Override
    public void migrate(Context context) throws Exception {
        var con = context.getConnection();
        String admin = Admins.primeiro(props.allowedEmails());
        for (String t : TABELAS) {
            long semDono;
            try (Statement st = con.createStatement();
                 ResultSet rs = st.executeQuery("SELECT count(*) FROM " + t + " WHERE owner IS NULL")) {
                rs.next();
                semDono = rs.getLong(1);
            }
            if (semDono > 0) {
                if (admin == null) {
                    throw new IllegalStateException("Há dados sem dono em " + t
                            + " e ALLOWED_EMAILS está vazio: defina o admin antes de subir esta versão.");
                }
                try (PreparedStatement ps = con.prepareStatement("UPDATE " + t + " SET owner = ? WHERE owner IS NULL")) {
                    ps.setString(1, admin);
                    ps.executeUpdate();
                }
            }
            try (Statement st = con.createStatement()) {
                st.execute("ALTER TABLE " + t + " ALTER COLUMN owner SET NOT NULL");
            }
        }
        // Mensagens antigas do usuário: o autor é o dono da conversa
        try (Statement st = con.createStatement()) {
            st.executeUpdate("UPDATE conversation_message m SET author = c.owner FROM agent_conversation c "
                    + "WHERE m.conversation_id = c.conversation_id AND m.role = 'user' AND m.author IS NULL");
        }
    }
}

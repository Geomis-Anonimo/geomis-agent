package com.geomis.metricas;

import com.geomis.common.BusinessException;
import com.geomis.metricas.UsoIaStore.LinhaHora;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CsvVisaoTotalContadorTest {
    private static final ZoneId ZONA = ZoneId.of("America/Sao_Paulo");
    private static final Instant AGORA = Instant.parse("2026-12-26T15:00:00Z");

    private static LinhaHora uso(String instante, String modelo, String origem, long in, double custo) {
        return new LinhaHora("openai", modelo, origem, Instant.parse(instante), 1, 0, in, 2, custo, false);
    }

    private final List<LinhaHora> linhas = List.of(
            uso("2026-12-25T13:00:00Z", "m1", "chat", 10, 1.5),
            uso("2026-12-25T14:00:00Z", "m1", "chat", 20, 0),
            uso("2026-12-26T13:00:00Z", "=1+1", "whatsapp", 7, 0),
            uso("2026-10-01T13:00:00Z", "m1", "chat", 999, 0)); // fora do período

    @Test
    void csvSomaPorDiaRespeitaFiltrosENaoViraFormula() {
        String csv = MediaDiaria.csv(linhas, null, null, AGORA, ZONA);
        var l = csv.split("\r\n");
        assertEquals("dia;provedor;modelo;origem;chamadas;tokens_entrada;tokens_saida;custo_usd;erros", l[0]);
        assertEquals("2026-12-25;openai;m1;chat;2;30;4;1,500000;0", l[1]);
        assertEquals("2026-12-26;openai;'=1+1;whatsapp;1;7;2;0,000000;0", l[2]);
        assertEquals(3, l.length);
        assertEquals(2, MediaDiaria.csv(linhas, "m1", "chat", AGORA, ZONA).split("\r\n").length);
    }

    @Test
    void graficoTemTrintaDiasEMediaDosSeteAnteriores() {
        var r = MediaDiaria.calcular(linhas, "m1", null, AGORA, ZONA);
        assertEquals(30, r.dias().size());
        var hoje = r.dias().get(29);
        assertEquals(0, hoje.tokens(), 1e-9);
        assertEquals(r.total().media7().tokens(), hoje.media7().tokens(), 1e-9);
        assertEquals(List.of("=1+1", "m1"), r.opcoesModelo()); // as opções não somem com o filtro
    }

    @Test
    void totalECsvTotalSoParaAdmin() {
        var ia = mock(MetricasIaService.class);
        var controller = new MetricasController(ia, null, null, null, null, null, null);
        var comum = new TestingAuthenticationToken("u", "x", "ROLE_USER");
        assertThrows(BusinessException.class, () -> controller.media(comum, null, null, null, "total"));
        assertThrows(BusinessException.class, () -> controller.csv(comum, null, null, null, "total"));
        assertThrows(BusinessException.class, () -> controller.media(comum, null, null, null, "outro"));
        verifyNoInteractions(ia);
        var admin = new TestingAuthenticationToken("a", "x", "ROLE_ADMIN", "ROLE_USER");
        controller.media(admin, null, null, null, "total");
        verify(ia).media(null, null, null, null);
    }

    @Test
    void contaComandosDoAppEIgnoraOsDaColeta() throws SQLException {
        DataSource alvo = mock(DataSource.class);
        when(alvo.getConnection()).thenReturn(mock(Connection.class));
        DataSource contado = (DataSource) new ContadorConsultas().postProcessAfterInitialization(alvo, "dataSource");
        ContadorConsultas.drenar();
        Connection c = contado.getConnection();
        c.prepareStatement("select 1");
        c.createStatement();
        c.commit();
        ContadorConsultas.semContar(() -> {
            try {
                c.prepareStatement("select 2");
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
        assertEquals(2, ContadorConsultas.drenar());
        assertEquals(c, c);
    }
}

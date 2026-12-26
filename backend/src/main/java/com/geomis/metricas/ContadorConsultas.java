package com.geomis.metricas;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Conta os comandos que o app manda ao banco (série "Consultas por minuto"), sem olhar o SQL nem os valores.
 * A própria coleta das métricas fica de fora ({@link #semContar}), senão a série nunca chegaria a zero.
 */
@Component
public class ContadorConsultas implements BeanPostProcessor {
    private static final AtomicLong total = new AtomicLong();
    private static final ThreadLocal<Boolean> ignorar = new ThreadLocal<>();
    private static final Set<String> COMANDOS = Set.of("prepareStatement", "prepareCall", "createStatement");

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        return bean instanceof DataSource ds && !(bean instanceof Contado) ? new Contado(ds) : bean;
    }

    static void semContar(Runnable r) {
        ignorar.set(true);
        try {
            r.run();
        } finally {
            ignorar.remove();
        }
    }

    static long drenar() {
        return total.getAndSet(0);
    }

    static final class Contado extends DelegatingDataSource {
        Contado(DataSource alvo) {
            super(alvo);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return contar(super.getConnection());
        }

        @Override
        public Connection getConnection(String usuario, String senha) throws SQLException {
            return contar(super.getConnection(usuario, senha));
        }

        private static Connection contar(Connection c) {
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (proxy, m, args) -> {
                if ("equals".equals(m.getName())) return proxy == args[0];
                if ("hashCode".equals(m.getName())) return System.identityHashCode(proxy);
                if (ignorar.get() == null && COMANDOS.contains(m.getName())) total.incrementAndGet();
                try {
                    return m.invoke(c, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
        }
    }
}

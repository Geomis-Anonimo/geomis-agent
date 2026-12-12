package com.geomis;

import com.geomis.config.GeomisProperties;
import com.geomis.evolucao.EvolucaoProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableAsync
@EnableScheduling
@EnableConfigurationProperties({GeomisProperties.class, EvolucaoProperties.class})
public class GeomisApplication {
    public static void main(String[] args) {
        SpringApplication.run(GeomisApplication.class, args);
    }
}

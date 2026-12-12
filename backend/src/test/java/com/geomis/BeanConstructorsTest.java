package com.geomis;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bean com mais de um construtor precisa marcar com @Autowired o que o Spring usa.
 * Sem isso o backend não sobe (e os testes de unidade não percebem): aconteceu com o OutboundService.
 */
class BeanConstructorsTest {

    @Test
    void beanComVariosConstrutoresMarcaOQueOSpringUsa() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class)); // inclui @Service, @RestController, @Configuration
        List<String> problems = new ArrayList<>();
        for (BeanDefinition def : scanner.findCandidateComponents("com.geomis")) {
            Class<?> type = Class.forName(def.getBeanClassName());
            Constructor<?>[] ctors = type.getDeclaredConstructors();
            if (ctors.length <= 1) continue;
            boolean marked = Arrays.stream(ctors).anyMatch(c -> c.isAnnotationPresent(Autowired.class));
            boolean hasNoArgs = Arrays.stream(ctors).anyMatch(c -> c.getParameterCount() == 0);
            if (!marked && !hasNoArgs) problems.add(type.getName());
        }
        assertTrue(problems.isEmpty(), "Marque com @Autowired o construtor do Spring em: " + problems);
    }
}

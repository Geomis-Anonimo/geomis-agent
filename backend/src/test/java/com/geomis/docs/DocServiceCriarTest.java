package com.geomis.docs;

import com.geomis.common.BusinessException;
import com.geomis.usuarios.Atual;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Criar arquivo ou pasta com caminho intermediário (a/b/c.md): as pastas que faltam nascem junto. */
class DocServiceCriarTest {
    final Map<String, DocNode> nos = new LinkedHashMap<>();
    DocService docs;

    @BeforeEach
    void setUp() {
        DocNodeRepository repo = mock(DocNodeRepository.class);
        when(repo.existsByPath(anyString())).thenAnswer(i -> nos.containsKey(i.getArgument(0)));
        when(repo.findByPath(anyString())).thenAnswer(i -> Optional.ofNullable(nos.get(i.<String>getArgument(0))));
        when(repo.save(any())).thenAnswer(i -> { DocNode n = i.getArgument(0); nos.put(n.getPath(), n); return n; });
        docs = new DocService(repo, mock(ApplicationEventPublisher.class), mock(DocVersaoRepository.class));
    }

    @Test
    void arquivoComCaminhoIntermediarioCriaAsPastas() {
        Atual.como("dono@teste.com", () -> docs.write("a/b/arquivo.md", "oi"));
        assertTrue(nos.get("a").isFolder());
        assertTrue(nos.get("a/b").isFolder());
        assertFalse(nos.get("a/b/arquivo.md").isFolder());
    }

    @Test
    void pastaComCaminhoIntermediarioCriaAsPastas() {
        Atual.como("dono@teste.com", () -> docs.mkdir("x/y/z"));
        assertTrue(nos.get("x").isFolder());
        assertTrue(nos.get("x/y").isFolder());
        assertTrue(nos.get("x/y/z").isFolder());
    }

    @Test
    void pastaExistenteDaConflito() {
        Atual.como("dono@teste.com", () -> docs.mkdir("x"));
        assertThrows(BusinessException.class, () -> Atual.como("dono@teste.com", () -> docs.mkdir("x")));
    }

    @Test
    void naoCriaPastaDentroDeArquivo() {
        Atual.como("dono@teste.com", () -> docs.write("a.md", "x"));
        assertThrows(BusinessException.class, () -> Atual.como("dono@teste.com", () -> docs.write("a.md/b.md", "x")));
    }
}

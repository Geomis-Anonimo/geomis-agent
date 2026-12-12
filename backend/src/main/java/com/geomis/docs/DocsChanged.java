package com.geomis.docs;

/**
 * Pastas ou arquivos de Documentos de um usuário foram criados, movidos ou apagados
 * (o board de Tarefas dele se ressincroniza).
 */
public record DocsChanged(String owner) {}

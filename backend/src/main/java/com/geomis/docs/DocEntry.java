package com.geomis.docs;

import java.time.OffsetDateTime;

/** Linha da árvore de documentos, sem o conteúdo. */
public record DocEntry(String path, boolean folder, int sizeBytes, OffsetDateTime updatedAt) {}

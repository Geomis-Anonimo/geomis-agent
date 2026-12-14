package com.geomis.docs;

/**
 * Arquivo ou pasta de Documentos renomeado/movido. Publicado dentro da transação do move: quem escuta
 * (BoardRelink) atualiza os vínculos na mesma transação, então ou tudo muda ou nada muda.
 */
public record DocsMoved(String owner, String from, String to) {}

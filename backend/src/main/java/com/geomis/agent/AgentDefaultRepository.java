package com.geomis.agent;

import org.springframework.data.jpa.repository.JpaRepository;

/** Chave = e-mail do dono. Use sempre o e-mail do usuário atual (nunca um id vindo do navegador). */
public interface AgentDefaultRepository extends JpaRepository<AgentDefault, String> {}

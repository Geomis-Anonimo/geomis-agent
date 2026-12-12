"use client";

import { useEffect, useState } from "react";
import { api } from "./api";

/** Quem está logado (REGRAS.md 19). admin = e-mail em ALLOWED_EMAILS. */
export type Me = { email: string; nome: string; admin: boolean; trocarSenha: boolean };

let cache: Promise<Me> | null = null;

/** Busca uma vez por carregamento da página; todas as telas compartilham a mesma resposta. */
export function loadMe(force = false): Promise<Me> {
  if (!cache || force) cache = api<Me>("me").catch((e) => { cache = null; throw e; });
  return cache;
}

export function useMe(): Me | null {
  const [me, setMe] = useState<Me | null>(null);
  useEffect(() => {
    let vivo = true;
    loadMe().then((m) => vivo && setMe(m)).catch(() => {});
    return () => { vivo = false; };
  }, []);
  return me;
}

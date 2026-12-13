"use client";

import { useEffect } from "react";
import { api } from "@/lib/api";
import { applyAppearance, getStoredPrefs, reapplyAppearance, type Prefs } from "@/lib/appearance";

/** Traz as cores salvas no perfil (valem em qualquer aparelho) e acompanha o modo do aparelho no tema "Sistema". */
export function AparenciaSync() {
  useEffect(() => {
    const mq = window.matchMedia("(prefers-color-scheme: dark)");
    const onChange = () => reapplyAppearance();
    mq.addEventListener("change", onChange);
    reapplyAppearance();
    api<Prefs>("aparencia").then((p) => {
      const local = getStoredPrefs();
      if (p.fundoClaro !== local.fundoClaro || p.fundoEscuro !== local.fundoEscuro || p.destaque !== local.destaque) applyAppearance(p);
    }).catch(() => {});
    return () => mq.removeEventListener("change", onChange);
  }, []);
  return null;
}

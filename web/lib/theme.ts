"use client";

import { reapplyAppearance } from "./appearance";

export type Theme = "light" | "dark" | "system";

export function getTheme(): Theme {
  try {
    const t = localStorage.getItem("geomis_theme");
    return t === "light" || t === "dark" ? t : "system";
  } catch {
    return "system";
  }
}

export function applyTheme(t: Theme) {
  const root = document.documentElement;
  if (t === "system") root.removeAttribute("data-theme");
  else root.setAttribute("data-theme", t);
  try {
    if (t === "system") localStorage.removeItem("geomis_theme");
    else localStorage.setItem("geomis_theme", t);
  } catch {
    // sem armazenamento
  }
  reapplyAppearance(); // o fundo do modo escolhido (claro/escuro/sistema)
}

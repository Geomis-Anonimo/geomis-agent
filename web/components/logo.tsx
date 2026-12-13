"use client";

import { useEffect, useState } from "react";
import { isDarkColor, isHex } from "@/lib/appearance";

/** O fundo do painel (já com as cores escolhidas em Aparência) é escuro? */
function fundoEscuro(): boolean {
  const cor = getComputedStyle(document.documentElement).getPropertyValue("--color-panel").trim();
  if (isHex(cor)) return isDarkColor(cor);
  return document.documentElement.getAttribute("data-theme") === "dark";
}

/** Logo com fundo transparente: versão clara sobre fundo escuro e versão escura sobre fundo claro. */
export function Logo({ tipo = "mark", className = "" }: { tipo?: "mark" | "logo"; className?: string }) {
  const [escuro, setEscuro] = useState(false);
  useEffect(() => {
    const atualizar = () => setEscuro(fundoEscuro());
    atualizar();
    // cores e tema são aplicados no <html> (style e data-theme); o modo do aparelho vale no tema "Sistema"
    const obs = new MutationObserver(atualizar);
    obs.observe(document.documentElement, { attributes: true, attributeFilter: ["style", "data-theme"] });
    const mq = window.matchMedia("(prefers-color-scheme: dark)");
    mq.addEventListener("change", atualizar);
    return () => { obs.disconnect(); mq.removeEventListener("change", atualizar); };
  }, []);
  // "dark" no nome do arquivo = para fundo escuro (traços claros)
  // eslint-disable-next-line @next/next/no-img-element
  return <img src={`/brand/geomis-${tipo}-${escuro ? "dark" : "light"}.png`} alt="" className={className} />;
}

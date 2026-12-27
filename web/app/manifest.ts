import type { MetadataRoute } from "next";

// PWA: "Adicionar à Tela de Início" abre o Geomis em tela cheia
export default function manifest(): MetadataRoute.Manifest {
  return {
    name: "Geomis Agent",
    short_name: "Geomis Agent",
    description: "Seu agente pessoal: chat, documentos, lembretes, WhatsApp e sites.",
    start_url: "/",
    display: "standalone",
    background_color: "#08142A",
    theme_color: "#08142A",
    lang: "pt-BR",
    icons: [
      { src: "/icons/icon-192.png", sizes: "192x192", type: "image/png", purpose: "any" },
      { src: "/icons/icon-512.png", sizes: "512x512", type: "image/png", purpose: "any" },
      { src: "/icons/maskable-192.png", sizes: "192x192", type: "image/png", purpose: "maskable" },
      { src: "/icons/maskable-512.png", sizes: "512x512", type: "image/png", purpose: "maskable" },
      // O tipo do Next não lista "monochrome", mas o padrão do manifest aceita
      { src: "/icons/badge-96.png", sizes: "96x96", type: "image/png", purpose: "monochrome" as "any" },
    ],
  };
}

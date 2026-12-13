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
      { src: "/icons/icon-192.png", sizes: "192x192", type: "image/png" },
      { src: "/icons/icon-512.png", sizes: "512x512", type: "image/png" },
      { src: "/icons/maskable-512.png", sizes: "512x512", type: "image/png", purpose: "maskable" },
    ],
  };
}

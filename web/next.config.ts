import type { NextConfig } from "next";

// Cabeçalhos de segurança ficam no proxy.ts: o painel e os sites (subdomínios) têm políticas diferentes.
const nextConfig: NextConfig = {
  output: "standalone",
  poweredByHeader: false,
};

export default nextConfig;

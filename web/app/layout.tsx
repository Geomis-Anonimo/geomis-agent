import type { Metadata, Viewport } from "next";
import "./globals.css";
import { THEME_BOOT } from "@/lib/theme-boot";

export const metadata: Metadata = {
  title: "Geomis Agent",
  description: "Painel do Geomis Agent",
  robots: { index: false, follow: false },
  icons: {
    icon: [
      { url: "/icons/favicon-light.png", media: "(prefers-color-scheme: light)" },
      { url: "/icons/favicon-dark.png", media: "(prefers-color-scheme: dark)" },
    ],
    apple: "/icons/apple-touch-icon.png",
  },
  appleWebApp: { capable: true, title: "Geomis Agent", statusBarStyle: "black-translucent" },
};

export const viewport: Viewport = {
  themeColor: "#08142A",
  width: "device-width",
  initialScale: 1,
  viewportFit: "cover",
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="pt-BR" suppressHydrationWarning>
      <head>
        {/* aplica o tema salvo antes da pintura (sem piscar) */}
        <script dangerouslySetInnerHTML={{ __html: THEME_BOOT }} />
      </head>
      <body className="min-h-screen antialiased">{children}</body>
    </html>
  );
}

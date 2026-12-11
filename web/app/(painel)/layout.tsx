import { redirect } from "next/navigation";
import { getToken } from "@/lib/session";
import { SITES_DOMAIN, SITES_SCHEME } from "@/lib/config";
import { Shell } from "@/components/shell";

// Checagem no servidor, além do proxy.ts: nenhuma página do painel renderiza sem sessão
export default async function PainelLayout({ children }: { children: React.ReactNode }) {
  if (!(await getToken())) redirect("/login");
  return <Shell sitesDomain={SITES_DOMAIN} sitesScheme={SITES_SCHEME}>{children}</Shell>;
}

"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useState } from "react";
import { WorkspaceProvider } from "@/lib/workspace";
import { applyTheme, getTheme, type Theme } from "@/lib/theme";
import { Icon } from "./icons";
import { useMe } from "@/lib/me";
import { TrocaObrigatoria } from "@/components/trocar-senha";
import { MODULES, visibleModules } from "./modules";

/** Barra de módulos desta pessoa: Evoluções e Usuários só aparecem para o admin. */
function nav(admin: boolean) {
  return [{ href: "/", label: "Mesa", icon: "mesa" }, ...visibleModules(admin).map((id) => ({ href: MODULES[id].href, label: MODULES[id].label, icon: MODULES[id].icon }))];
}
const MOBILE = ["/", "/lembretes", "/tarefas", "/docs"];

export function Shell({ children, sitesDomain, sitesScheme }: { children: React.ReactNode; sitesDomain: string; sitesScheme: string }) {
  const pathname = usePathname();
  const me = useMe();
  const NAV = nav(me?.admin ?? false);
  const [theme, setTheme] = useState<Theme>("system");
  const [more, setMore] = useState(false);
  useEffect(() => setTheme(getTheme()), []);
  useEffect(() => setMore(false), [pathname]);

  // Service worker só para push; registrado se o dono já ativou (não pede permissão sozinho)
  useEffect(() => {
    if ("serviceWorker" in navigator) navigator.serviceWorker.getRegistration("/").catch(() => {});
  }, []);

  function cycleTheme() {
    const isDark = theme === "dark" || (theme === "system" && window.matchMedia("(prefers-color-scheme: dark)").matches);
    const next: Theme = isDark ? "light" : "dark";
    setTheme(next);
    applyTheme(next);
  }

  async function logout() {
    await fetch("/api/auth/logout", { method: "POST" });
    window.location.href = "/login";
  }

  const isActive = (href: string) => (href === "/" ? pathname === "/" : pathname.startsWith(href));

  // Senha inicial ou temporária: nada do painel abre antes da troca (o backend também bloqueia, REGRAS.md 10.4)
  if (me?.trocarSenha) return <TrocaObrigatoria onLogout={logout} />;

  return (
    <WorkspaceProvider sitesDomain={sitesDomain} sitesScheme={sitesScheme}>
      <div className="flex h-dvh overflow-hidden">
        {/* Barra lateral (desktop) */}
        <aside className="hidden w-56 shrink-0 flex-col border-r border-line bg-panel md:flex">
          <div className="flex items-center gap-2 px-4 py-4">
            {/* eslint-disable-next-line @next/next/no-img-element */}
            <img src="/icons/maskable-512.png" alt="" className="h-8 w-8 rounded-lg" />
            <span className="font-display text-base font-semibold">Geomis</span>
          </div>
          <nav className="thin-scroll flex-1 space-y-0.5 overflow-y-auto px-2" aria-label="Módulos">
            {NAV.map((n, i) => (
              <div key={n.href}>
                {i === 1 && <p className="px-3 pb-1 pt-4 text-[10px] font-semibold uppercase tracking-wider text-faint">Módulos</p>}
                <Link
                  href={n.href}
                  aria-current={isActive(n.href) ? "page" : undefined}
                  className={`flex items-center gap-2.5 rounded-lg px-3 py-2 text-sm transition ${isActive(n.href) ? "bg-accent-soft font-medium text-accent" : "text-muted hover:bg-raised hover:text-ink"}`}
                >
                  <Icon name={n.icon} />
                  {n.label}
                </Link>
              </div>
            ))}
          </nav>
          <div className="flex items-center gap-1 border-t border-line p-2">
            <button onClick={cycleTheme} className="rounded-lg p-2 text-muted hover:bg-raised hover:text-ink" aria-label="Alternar tema" title="Alternar tema">
              <Icon name={theme === "dark" ? "sun" : "moon"} />
            </button>
            <button onClick={logout} className="ml-auto flex items-center gap-1.5 rounded-lg px-2 py-1.5 text-xs text-muted hover:bg-raised hover:text-ink">
              <Icon name="logout" className="h-3.5 w-3.5" /> Sair
            </button>
          </div>
        </aside>

        <main className="min-w-0 flex-1 overflow-hidden pb-14 md:pb-0">{children}</main>

        {/* Barra inferior (celular) */}
        <nav className="fixed inset-x-0 bottom-0 z-40 flex border-t border-line bg-panel pb-[env(safe-area-inset-bottom)] md:hidden" aria-label="Módulos">
          {NAV.filter((n) => MOBILE.includes(n.href)).map((n) => (
            <Link key={n.href} href={n.href} className={`flex flex-1 flex-col items-center gap-0.5 py-2 text-[10px] ${isActive(n.href) ? "text-accent" : "text-muted"}`}>
              <Icon name={n.icon} className="h-5 w-5" />
              {n.label}
            </Link>
          ))}
          <button onClick={() => setMore((m) => !m)} className={`flex flex-1 flex-col items-center gap-0.5 py-2 text-[10px] ${more ? "text-accent" : "text-muted"}`}>
            <Icon name="plus" className="h-5 w-5" />
            Mais
          </button>
        </nav>
        {more && (
          <div className="fixed inset-x-0 bottom-14 z-40 mx-2 mb-[env(safe-area-inset-bottom)] rounded-xl border border-line bg-panel p-2 shadow-xl md:hidden">
            {NAV.filter((n) => !MOBILE.includes(n.href)).map((n) => (
              <Link key={n.href} href={n.href} className="flex items-center gap-3 rounded-lg px-3 py-2.5 text-sm text-muted hover:bg-raised">
                <Icon name={n.icon} /> {n.label}
              </Link>
            ))}
            <div className="mt-1 flex border-t border-line pt-1">
              <button onClick={cycleTheme} className="flex flex-1 items-center gap-2 rounded-lg px-3 py-2.5 text-sm text-muted"><Icon name={theme === "dark" ? "sun" : "moon"} /> Tema</button>
              <button onClick={logout} className="flex flex-1 items-center gap-2 rounded-lg px-3 py-2.5 text-sm text-muted"><Icon name="logout" /> Sair</button>
            </div>
          </div>
        )}
      </div>
    </WorkspaceProvider>
  );
}

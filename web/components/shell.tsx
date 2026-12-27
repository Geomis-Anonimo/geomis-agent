"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useState } from "react";
import { WorkspaceProvider } from "@/lib/workspace";
import { applyTheme, getTheme, type Theme } from "@/lib/theme";
import { Icon } from "./icons";
import { Logo } from "./logo";
import { useMe } from "@/lib/me";
import { api } from "@/lib/api";
import { TrocaObrigatoria } from "@/components/trocar-senha";
import { ListaNotificacoes, useSininho } from "./sininho";
import { MODULES, visibleModules } from "./modules";

/** Barra de módulos desta pessoa: Evoluções e Usuários só aparecem para o admin. */
function nav(admin: boolean) {
  return [{ href: "/", label: "Mesa", icon: "mesa" }, ...visibleModules(admin).map((id) => ({ href: MODULES[id].href, label: MODULES[id].label, icon: MODULES[id].icon }))];
}
const MOBILE = ["/", "/lembretes", "/tarefas", "/docs", "/metricas"];

export function Shell({ children, sitesDomain, sitesScheme }: { children: React.ReactNode; sitesDomain: string; sitesScheme: string }) {
  const pathname = usePathname();
  const me = useMe();
  const NAV = nav(me?.admin ?? false);
  const [theme, setTheme] = useState<Theme>("system");
  const [more, setMore] = useState(false);
  const [naoLidas, setNaoLidas] = useState(0);
  useEffect(() => setTheme(getTheme()), []);
  const sininho = useSininho(!me?.trocarSenha);
  const [avisos, setAvisos] = useState(false);
  const totalAvisos = sininho.naoLidas > 99 ? "99+" : String(sininho.naoLidas);
  const rotuloSininho = sininho.naoLidas > 0 ? `Notificações (${sininho.naoLidas} não lidas)` : "Notificações";
  const abrirAvisos = () => { setMore(false); setAvisos(true); sininho.recarregar(); };
  const bolinha = sininho.naoLidas > 0 && (
    <span className="absolute -right-2 -top-1.5 rounded-full bg-accent px-1 py-0.5 text-[9px] font-semibold leading-none text-accent-ink" aria-hidden="true">{totalAvisos}</span>
  );

  // Contador de notícias não lidas (REGRAS.md 23): a tela de Notícias avisa quando muda; aqui só relê de tempos em tempos
  useEffect(() => {
    if (me?.trocarSenha) return;
    let vivo = true;
    const ler = () => api<{ naoLidas: number }>("noticias/nao-lidas").then((r) => vivo && setNaoLidas(r.naoLidas)).catch(() => {});
    const aviso = (e: Event) => setNaoLidas((e as CustomEvent<number>).detail);
    ler();
    const t = window.setInterval(ler, 120_000);
    window.addEventListener("geomis:noticias", aviso);
    return () => { vivo = false; window.clearInterval(t); window.removeEventListener("geomis:noticias", aviso); };
  }, [me?.trocarSenha]);
  const contador = (href: string) => (href === "/noticias" && naoLidas > 0 ? (naoLidas > 99 ? "99+" : String(naoLidas)) : null);
  useEffect(() => setMore(false), [pathname]);

  // Service worker só para push; se o aparelho já ativou, busca a versão nova (não pede permissão sozinho)
  useEffect(() => {
    if ("serviceWorker" in navigator) navigator.serviceWorker.getRegistration("/").then((r) => r?.update()).catch(() => {});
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
  const shortcuts = NAV.filter((n) => MOBILE.includes(n.href));
  const half = Math.ceil(shortcuts.length / 2);
  const shortcut = (n: (typeof NAV)[number]) => (
    <Link key={n.href} href={n.href} className={`flex flex-1 flex-col items-center gap-0.5 py-2 text-[10px] ${isActive(n.href) ? "text-accent" : "text-muted"}`}>
      <Icon name={n.icon} className="h-5 w-5" />
      {n.label}
    </Link>
  );

  // Senha inicial ou temporária: nada do painel abre antes da troca (o backend também bloqueia, REGRAS.md 10.4)
  if (me?.trocarSenha) return <TrocaObrigatoria onLogout={logout} />;

  return (
    <WorkspaceProvider sitesDomain={sitesDomain} sitesScheme={sitesScheme}>
      <div className="flex h-dvh overflow-hidden">
        {/* Barra lateral (desktop) */}
        <aside className="hidden w-56 shrink-0 flex-col border-r border-line bg-panel md:flex">
          <div className="flex items-center gap-2 px-4 py-4">
            <Logo className="h-8 w-8 object-contain" />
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
                  {contador(n.href) && <span className="ml-auto rounded-full bg-accent px-1.5 py-0.5 text-[10px] font-semibold leading-none text-accent-ink" aria-label={`${naoLidas} não lidas`}>{contador(n.href)}</span>}
                </Link>
              </div>
            ))}
          </nav>
          <div className="flex items-center gap-1 border-t border-line p-2">
            <button onClick={cycleTheme} className="rounded-lg p-2 text-muted hover:bg-raised hover:text-ink" aria-label="Alternar tema" title="Alternar tema">
              <Icon name={theme === "dark" ? "sun" : "moon"} />
            </button>
            <button onClick={abrirAvisos} className="rounded-lg p-2 text-muted hover:bg-raised hover:text-ink" aria-label={rotuloSininho} title="Notificações">
              <span className="relative block"><Icon name="sino" />{bolinha}</span>
            </button>
            <button onClick={logout} className="ml-auto flex items-center gap-1.5 rounded-lg px-2 py-1.5 text-xs text-muted hover:bg-raised hover:text-ink">
              <Icon name="logout" className="h-3.5 w-3.5" /> Sair
            </button>
          </div>
        </aside>

        <main className="min-w-0 flex-1 overflow-hidden pb-14 md:pb-0">{children}</main>

        {/* Barra inferior (celular): atalhos dos lados e botão "+" no centro, que abre todos os módulos */}
        <div
          onClick={() => setMore(false)}
          aria-hidden="true"
          className={`fixed inset-0 z-40 bg-black/40 backdrop-blur-sm transition-opacity duration-200 md:hidden ${more ? "opacity-100" : "pointer-events-none opacity-0"}`}
        />
        <div
          role="dialog"
          aria-label="Todos os módulos"
          aria-hidden={!more}
          className={`fixed inset-x-0 bottom-0 z-50 rounded-t-3xl border-t border-line bg-panel px-4 pb-[calc(5.5rem+env(safe-area-inset-bottom))] pt-3 shadow-2xl transition duration-200 md:hidden ${more ? "translate-y-0 opacity-100" : "pointer-events-none translate-y-8 opacity-0"}`}
        >
          <div className="mx-auto mb-3 h-1 w-10 rounded-full bg-line" />
          <div className="grid grid-cols-3 gap-2">
            {NAV.map((n) => (
              <Link
                key={n.href}
                href={n.href}
                tabIndex={more ? 0 : -1}
                className={`flex flex-col items-center gap-1.5 rounded-2xl px-1 py-3 text-xs transition active:scale-95 ${isActive(n.href) ? "bg-accent-soft font-medium text-accent" : "bg-raised text-muted"}`}
              >
                <span className="relative">
                  <Icon name={n.icon} className="h-6 w-6" />
                  {contador(n.href) && <span className="absolute -right-3 -top-2 rounded-full bg-accent px-1.5 py-0.5 text-[9px] font-semibold leading-none text-accent-ink" aria-label={`${naoLidas} não lidas`}>{contador(n.href)}</span>}
                </span>
                {n.label}
              </Link>
            ))}
          </div>
          <div className="mt-3 flex border-t border-line pt-2">
            <button tabIndex={more ? 0 : -1} onClick={cycleTheme} className="flex flex-1 items-center justify-center gap-2 rounded-lg px-3 py-2.5 text-sm text-muted"><Icon name={theme === "dark" ? "sun" : "moon"} /> Tema</button>
            <button tabIndex={more ? 0 : -1} onClick={abrirAvisos} aria-label={rotuloSininho} className="flex flex-1 items-center justify-center gap-2 rounded-lg px-3 py-2.5 text-sm text-muted"><span className="relative"><Icon name="sino" />{bolinha}</span> Avisos</button>
            <button tabIndex={more ? 0 : -1} onClick={logout} className="flex flex-1 items-center justify-center gap-2 rounded-lg px-3 py-2.5 text-sm text-muted"><Icon name="logout" /> Sair</button>
          </div>
        </div>
        <nav className="fixed inset-x-0 bottom-0 z-[60] flex items-end border-t border-line bg-panel/95 pb-[env(safe-area-inset-bottom)] backdrop-blur md:hidden" aria-label="Módulos">
          {shortcuts.slice(0, half).map(shortcut)}
          <div className="flex flex-1 justify-center">
            <button
              onClick={() => setMore((m) => !m)}
              aria-label={more ? "Fechar módulos" : "Abrir módulos"}
              aria-expanded={more}
              className="relative -mt-5 mb-1.5 flex h-14 w-14 items-center justify-center rounded-full bg-accent text-accent-ink shadow-lg ring-4 ring-panel transition active:scale-95"
            >
              <Icon name="plus" className={`h-7 w-7 transition-transform duration-200 ${more ? "rotate-45" : ""}`} />
              {!more && sininho.naoLidas > 0 && <span className="absolute -right-1 -top-1 rounded-full bg-panel px-1.5 py-0.5 text-[10px] font-semibold leading-none text-accent ring-1 ring-accent" aria-label={`${sininho.naoLidas} notificações não lidas`}>{totalAvisos}</span>}
            </button>
          </div>
          {shortcuts.slice(half).map(shortcut)}
        </nav>
        {avisos && <ListaNotificacoes sininho={sininho} onClose={() => setAvisos(false)} />}
      </div>
    </WorkspaceProvider>
  );
}

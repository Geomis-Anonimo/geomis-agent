"use client";

import { useEffect, useRef } from "react";

type TurnstileApi = {
  render: (el: HTMLElement, opts: Record<string, unknown>) => string;
  reset: (id?: string) => void;
  remove: (id: string) => void;
};

declare global {
  interface Window { turnstile?: TurnstileApi }
}

const SCRIPT_ID = "cf-turnstile";
const SCRIPT_SRC = "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit";

function carregar(): Promise<TurnstileApi> {
  return new Promise((resolve, reject) => {
    if (window.turnstile) return resolve(window.turnstile);
    let s = document.getElementById(SCRIPT_ID) as HTMLScriptElement | null;
    if (!s) {
      s = document.createElement("script");
      s.id = SCRIPT_ID;
      s.src = SCRIPT_SRC;
      s.async = true;
      document.head.appendChild(s);
    }
    s.addEventListener("load", () => (window.turnstile ? resolve(window.turnstile) : reject(new Error("captcha"))));
    s.addEventListener("error", () => reject(new Error("captcha")));
  });
}

/**
 * Captcha do login (Cloudflare Turnstile, REGRAS.md 10.4). Entrega o token por onToken (null quando expira ou falha).
 * Mudar resetKey pede um desafio novo: o token é de uso único.
 */
export function Turnstile({ siteKey, onToken, resetKey, onError }: {
  siteKey: string;
  onToken: (token: string | null) => void;
  resetKey: number;
  onError?: () => void;
}) {
  const box = useRef<HTMLDivElement>(null);
  const id = useRef<string | null>(null);
  const cb = useRef({ onToken, onError });
  cb.current = { onToken, onError };

  useEffect(() => {
    let vivo = true;
    carregar()
      .then((ts) => {
        if (!vivo || !box.current || id.current) return;
        id.current = ts.render(box.current, {
          sitekey: siteKey,
          action: "login",
          theme: "auto",
          language: "pt-br",
          callback: (t: string) => cb.current.onToken(t),
          "expired-callback": () => cb.current.onToken(null),
          "error-callback": () => { cb.current.onToken(null); cb.current.onError?.(); },
        });
      })
      .catch(() => cb.current.onError?.());
    return () => {
      vivo = false;
      if (id.current && window.turnstile) window.turnstile.remove(id.current);
      id.current = null;
    };
  }, [siteKey]);

  useEffect(() => {
    if (resetKey > 0 && id.current && window.turnstile) {
      cb.current.onToken(null);
      window.turnstile.reset(id.current);
    }
  }, [resetKey]);

  return <div ref={box} className="min-h-[65px]" />;
}

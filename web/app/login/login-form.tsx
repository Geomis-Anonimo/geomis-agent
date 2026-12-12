"use client";

import { useEffect, useRef, useState } from "react";
import { Turnstile } from "@/components/turnstile";

type Step = "email" | "code";

export function LoginForm({ siteKey }: { siteKey: string | null }) {
  const [step, setStep] = useState<Step>("email");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [captcha, setCaptcha] = useState<string | null>(null);
  const [captchaReset, setCaptchaReset] = useState(0);
  const [sentTo, setSentTo] = useState("");
  const [digits, setDigits] = useState<string[]>(Array(6).fill(""));
  const [remember, setRemember] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [cooldown, setCooldown] = useState(0);
  const inputs = useRef<Array<HTMLInputElement | null>>([]);

  useEffect(() => {
    if (cooldown <= 0) return;
    const t = setTimeout(() => setCooldown((c) => c - 1), 1000);
    return () => clearTimeout(t);
  }, [cooldown]);

  async function requestCode(e?: React.FormEvent) {
    e?.preventDefault();
    setLoading(true);
    setError(null);
    try {
      const res = await fetch("/api/auth/request-code", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email, password, captcha }),
      });
      // Token do captcha é de uso único: qualquer resposta pede um desafio novo
      if (siteKey) {
        setCaptcha(null);
        setCaptchaReset((n) => n + 1);
      }
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        setError(data.message ?? "Não foi possível enviar o código");
        return;
      }
      setSentTo(data.sentTo ?? email);
      setDigits(Array(6).fill(""));
      setStep("code");
      setCooldown(60);
      setTimeout(() => inputs.current[0]?.focus(), 50);
    } finally {
      setLoading(false);
    }
  }

  async function verify(code: string) {
    setLoading(true);
    setError(null);
    try {
      const res = await fetch("/api/auth/verify-code", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email, code, remember }),
      });
      if (!res.ok) {
        const data = await res.json().catch(() => ({}));
        setError(data.message ?? "Código inválido ou expirado");
        setDigits(Array(6).fill(""));
        inputs.current[0]?.focus();
        return;
      }
      window.location.href = "/";
    } finally {
      setLoading(false);
    }
  }

  function setDigit(i: number, value: string) {
    const clean = value.replace(/\D/g, "");
    // Colar o código inteiro em qualquer casa preenche todas
    if (clean.length > 1) {
      const all = clean.slice(0, 6).split("");
      const next = Array(6).fill("").map((_, k) => all[k] ?? "");
      setDigits(next);
      if (all.length === 6) verify(all.join(""));
      else inputs.current[all.length]?.focus();
      return;
    }
    const next = [...digits];
    next[i] = clean;
    setDigits(next);
    if (clean && i < 5) inputs.current[i + 1]?.focus();
    if (next.every((d) => d)) verify(next.join(""));
  }

  function onKeyDown(i: number, e: React.KeyboardEvent<HTMLInputElement>) {
    if (e.key === "Backspace" && !digits[i] && i > 0) inputs.current[i - 1]?.focus();
  }

  const field =
    "w-full h-11 rounded-md border border-line bg-raised px-3.5 outline-none focus:border-accent focus:ring-4 focus:ring-accent-soft";

  return (
    <main className="flex min-h-screen">
      <section className="relative hidden flex-1 flex-col justify-between overflow-hidden border-r border-line bg-[#08142a] p-14 text-[#e6edf6] lg:flex">
        <span className="font-mono text-xs tracking-[0.12em] text-[#5e7090]">GEOMIS AGENT</span>
        <div className="flex flex-col items-start gap-7">
          {/* eslint-disable-next-line @next/next/no-img-element */}
          <img src="/brand/geomis-logo-dark.png" alt="Geomis Technologies" className="w-56" />
          <div>
            <h1 className="max-w-md font-display text-4xl font-semibold tracking-tight">Seu agente, na sua VPS.</h1>
            <p className="mt-3 max-w-md text-base leading-relaxed text-[#93a3bb]">
              Chat, documentos, lembretes, WhatsApp e sites num lugar só, no computador e no celular.
            </p>
          </div>
        </div>
        <span className="text-xs text-[#5e7090]">geomis-agent.geomistechnologies.tech</span>
      </section>

      <section className="flex w-full items-center justify-center bg-panel px-6 lg:w-[560px] lg:flex-none">
        <div className="w-full max-w-[380px]">
          {/* eslint-disable-next-line @next/next/no-img-element */}
          <img src="/icons/maskable-512.png" alt="" className="mb-6 h-14 w-14 rounded-2xl lg:hidden" />

          {step === "email" ? (
            <form onSubmit={requestCode} className="flex flex-col gap-5">
              <div>
                <span className="font-mono text-xs tracking-[0.08em] text-accent">PASSO 1 DE 2</span>
                <h2 className="mt-2.5 font-display text-3xl font-semibold tracking-tight">Entrar</h2>
                <p className="mt-2 text-sm leading-relaxed text-muted">
                  E-mail e senha. Depois, enviamos um código de 6 dígitos para o seu e-mail.
                </p>
              </div>
              <label className="flex flex-col gap-2">
                <span className="text-sm text-muted">E-mail</span>
                <input
                  type="email"
                  required
                  autoFocus
                  autoComplete="email"
                  inputMode="email"
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  className={field}
                />
              </label>
              <label className="flex flex-col gap-2">
                <span className="text-sm text-muted">Senha</span>
                <input
                  type="password"
                  required
                  autoComplete="current-password"
                  maxLength={200}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  className={field}
                />
              </label>
              {siteKey && (
                <Turnstile siteKey={siteKey} onToken={setCaptcha} resetKey={captchaReset}
                  onError={() => setError("Não foi possível carregar a verificação. Recarregue a página.")} />
              )}
              <label className="flex items-center gap-2.5 text-sm text-muted">
                <input
                  type="checkbox"
                  checked={remember}
                  onChange={(e) => setRemember(e.target.checked)}
                  className="h-4 w-4 accent-[var(--color-accent)]"
                />
                Lembrar este aparelho por 30 dias
              </label>
              {error && <p className="rounded-md bg-red-500/10 px-3 py-2 text-sm text-danger">{error}</p>}
              <button
                type="submit"
                disabled={loading || (!!siteKey && !captcha)}
                className="h-11 rounded-md bg-accent font-medium text-accent-ink transition hover:brightness-110 disabled:opacity-60"
              >
                {loading ? "Conferindo…" : "Continuar"}
              </button>
              <p className="text-center text-xs leading-relaxed text-faint">
                5 tentativas erradas (senha ou código) bloqueiam por 10 min; mais 5, por 30 min.
              </p>
            </form>
          ) : (
            <div className="flex flex-col gap-5">
              <button onClick={() => setStep("email")} className="self-start text-sm text-muted hover:text-ink">
                ‹ Trocar e-mail
              </button>
              <div>
                <span className="font-mono text-xs tracking-[0.08em] text-accent">PASSO 2 DE 2</span>
                <h2 className="mt-2.5 font-display text-3xl font-semibold tracking-tight">Digite o código</h2>
                <p className="mt-2 text-sm leading-relaxed text-muted">
                  O código chega em <b className="font-medium text-ink">{sentTo}</b>. Vale por 10 minutos.
                </p>
              </div>
              <div className="flex justify-between gap-2">
                {digits.map((d, i) => (
                  <input
                    key={i}
                    ref={(el) => {
                      inputs.current[i] = el;
                    }}
                    value={d}
                    onChange={(e) => setDigit(i, e.target.value)}
                    onKeyDown={(e) => onKeyDown(i, e)}
                    inputMode="numeric"
                    autoComplete={i === 0 ? "one-time-code" : "off"}
                    aria-label={`Dígito ${i + 1}`}
                    maxLength={6}
                    disabled={loading}
                    className="h-14 w-12 rounded-[10px] border border-line bg-raised text-center font-mono text-2xl font-semibold outline-none focus:border-accent focus:ring-4 focus:ring-accent-soft"
                  />
                ))}
              </div>
              {error && <p className="rounded-md bg-red-500/10 px-3 py-2 text-sm text-danger">{error}</p>}
              <button
                onClick={() => verify(digits.join(""))}
                disabled={loading || digits.some((d) => !d)}
                className="h-11 rounded-md bg-accent font-medium text-accent-ink transition hover:brightness-110 disabled:opacity-60"
              >
                {loading ? "Entrando…" : "Entrar"}
              </button>
              <div className="flex justify-between text-sm">
                {cooldown > 0 ? (
                  <span className="text-faint">
                    Reenviar em <span className="font-mono text-muted">0:{String(cooldown).padStart(2, "0")}</span>
                  </span>
                ) : (
                  <button
                    onClick={() => {
                      if (!siteKey) return requestCode();
                      // Reenviar também passa pelo captcha: volta ao 1º passo com e-mail e senha preenchidos
                      setStep("email");
                      setError("Para reenviar, confirme a verificação e clique em Continuar.");
                    }}
                    className="text-accent hover:underline"
                  >
                    Reenviar código
                  </button>
                )}
                <a href="https://mail.google.com" target="_blank" rel="noopener noreferrer" className="text-muted">
                  Abrir o Gmail
                </a>
              </div>
            </div>
          )}
        </div>
      </section>
    </main>
  );
}

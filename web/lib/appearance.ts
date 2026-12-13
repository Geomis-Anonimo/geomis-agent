// Cores do painel (Configurações › Aparência): fundo (um para o claro, outro para o escuro) e destaque.
// O usuário escolhe só a cor base; o resto é derivado aqui, com contraste conferido (WCAG).
// Tokens (globals.css): ground=--bg, panel=--surface, raised=--surface-2, line=--border, ink=--fg, muted=--fg-muted.

export type Prefs = { fundoClaro: string; fundoEscuro: string; destaque: string };
export const EMPTY_PREFS: Prefs = { fundoClaro: "", fundoEscuro: "", destaque: "" };

export type Palette = { ground: string; panel: string; raised: string; line: string; ink: string; muted: string; faint: string };
export type BgPreset = { id: string; label: string; dark: boolean } & Palette;
export type AccentPreset = { id: string; label: string; light: string; dark: string };

// Fundos prontos, com as derivadas ajustadas à mão. O primeiro de cada modo é o padrão (igual ao globals.css).
export const BG_LIGHT: BgPreset[] = [
  { id: "branco", label: "Branco", dark: false, ground: "#ecf0f5", panel: "#ffffff", raised: "#f4f7fb", line: "#d8e0eb", ink: "#142b4a", muted: "#52627a", faint: "#74839a" },
  { id: "off-white", label: "Off-white", dark: false, ground: "#f6f5f2", panel: "#fbfaf8", raised: "#efede9", line: "#dcd9d3", ink: "#1f2328", muted: "#5b5f66", faint: "#767a81" },
  { id: "creme", label: "Creme", dark: false, ground: "#f5efe0", panel: "#fbf7ec", raised: "#ece4d0", line: "#dbd0b8", ink: "#2d2618", muted: "#5f5440", faint: "#7d725c" },
  { id: "cinza-azulado", label: "Cinza-azulado", dark: false, ground: "#e3e8ef", panel: "#f1f4f8", raised: "#d7dee8", line: "#c3cdda", ink: "#1b2638", muted: "#475569", faint: "#66758a" },
];
export const BG_DARK: BgPreset[] = [
  { id: "grafite", label: "Grafite", dark: true, ground: "#08142a", panel: "#0e1c33", raised: "#142540", line: "#1f3253", ink: "#e6edf6", muted: "#93a3bb", faint: "#7487a6" },
  { id: "azul-noite", label: "Azul-noite", dark: true, ground: "#060b1f", panel: "#0c1430", raised: "#121c40", line: "#1e2a58", ink: "#e4e9f7", muted: "#9aa6c8", faint: "#7886b0" },
  { id: "preto", label: "Preto puro", dark: true, ground: "#000000", panel: "#0b0b0c", raised: "#151517", line: "#26262a", ink: "#ececee", muted: "#a0a0a8", faint: "#80808a" },
  { id: "marrom", label: "Marrom escuro", dark: true, ground: "#1a1310", panel: "#241b16", raised: "#2e231d", line: "#43342b", ink: "#efe6df", muted: "#b3a398", faint: "#948578" },
];
export const ACCENTS: AccentPreset[] = [
  { id: "azul", label: "Azul", light: "#0f72a6", dark: "#3db4e2" },
  { id: "indigo", label: "Índigo", light: "#4f46e5", dark: "#8b93ff" },
  { id: "violeta", label: "Violeta", light: "#7c3aed", dark: "#b794f6" },
  { id: "verde-azulado", label: "Verde-azulado", light: "#0d7f78", dark: "#3cc7bd" },
  { id: "verde", label: "Verde", light: "#1f7a36", dark: "#4cc26a" },
  { id: "ambar", label: "Âmbar", light: "#a8500a", dark: "#f5b041" },
  { id: "rosa", label: "Rosa", light: "#c72a63", dark: "#f472a6" },
  { id: "grafite", label: "Grafite", light: "#374151", dark: "#cbd5e1" },
];

// Status: fixas (não seguem destaque nem fundo); só a luminosidade muda se o fundo exigir
const STATUS_LIGHT = { warn: "#a6620b", danger: "#b23a30", ok: "#1a7f37" };
const STATUS_DARK = { warn: "#e2a34b", danger: "#ee7468", ok: "#4cc26a" };

// ---------- cor ----------
type RGB = [number, number, number];
const HEX = /^#[0-9a-f]{6}$/i;
export const isHex = (v: string) => HEX.test(v);

function toRgb(hex: string): RGB {
  const n = parseInt(hex.slice(1), 16);
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
}
function toHex([r, g, b]: RGB): string {
  return "#" + [r, g, b].map((x) => Math.max(0, Math.min(255, Math.round(x))).toString(16).padStart(2, "0")).join("");
}
export function luminance(hex: string): number {
  const [r, g, b] = toRgb(hex).map((v) => { const c = v / 255; return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}
export function contrast(a: string, b: string): number {
  const [x, y] = [luminance(a), luminance(b)].sort((p, q) => q - p);
  return (x + 0.05) / (y + 0.05);
}
/** Mistura: t=0 devolve a, t=1 devolve b. */
function mix(a: string, b: string, t: number): string {
  const [p, q] = [toRgb(a), toRgb(b)];
  return toHex([0, 1, 2].map((i) => p[i] + (q[i] - p[i]) * t) as RGB);
}
function toHsl(hex: string): [number, number, number] {
  const [r, g, b] = toRgb(hex).map((v) => v / 255);
  const max = Math.max(r, g, b), min = Math.min(r, g, b), l = (max + min) / 2, d = max - min;
  if (d === 0) return [0, 0, l];
  const s = d / (1 - Math.abs(2 * l - 1));
  const h = max === r ? ((g - b) / d) % 6 : max === g ? (b - r) / d + 2 : (r - g) / d + 4;
  return [(h * 60 + 360) % 360, s, l];
}
function fromHsl(h: number, s: number, l: number): string {
  const c = (1 - Math.abs(2 * l - 1)) * s, x = c * (1 - Math.abs(((h / 60) % 2) - 1)), m = l - c / 2;
  const [r, g, b] = h < 60 ? [c, x, 0] : h < 120 ? [x, c, 0] : h < 180 ? [0, c, x] : h < 240 ? [0, x, c] : h < 300 ? [x, 0, c] : [c, 0, x];
  return toHex([(r + m) * 255, (g + m) * 255, (b + m) * 255]);
}
const worst = (c: string, bgs: string[]) => Math.min(...bgs.map((b) => contrast(c, b)));

/** Aproxima a cor de `alvo` (preto/branco) até ter o contraste mínimo contra todos os fundos. */
function ensure(c: string, bgs: string[], min: number, alvo: string): string {
  let t = 0, out = c;
  while (worst(out, bgs) < min && t < 1) { t += 0.05; out = mix(c, alvo, t); }
  return out;
}
/** Muda só a luminosidade (mantém o matiz) até o contraste mínimo; devolve também se mexeu. */
function adjustLightness(c: string, bgs: string[], min: number, darker: boolean): { color: string; changed: boolean } {
  if (worst(c, bgs) >= min) return { color: c, changed: false };
  const [h, s, l0] = toHsl(c);
  let l = l0, out = c;
  for (let i = 0; i < 50 && worst(out, bgs) < min; i++) {
    l = darker ? l - 0.02 : l + 0.02;
    if (l < 0 || l > 1) break;
    out = fromHsl(h, s, l);
  }
  if (worst(out, bgs) < min) out = ensure(out, bgs, min, darker ? "#000000" : "#ffffff");
  return { color: out, changed: true };
}

/** Claro ou escuro pela luminosidade: escuro se o texto branco contrasta mais que o preto. */
export function isDarkColor(hex: string): boolean { return luminance(hex) < 0.179; }

/** Fundo livre: uma cor base vira a paleta inteira (superfícies, borda e textos com contraste). */
export function deriveBg(base: string): BgPreset {
  const dark = isDarkColor(base);
  const panel = dark ? mix(base, "#ffffff", 0.05) : mix(base, "#ffffff", 0.6);
  const raised = dark ? mix(base, "#ffffff", 0.1) : mix(base, "#000000", 0.04);
  const line = dark ? mix(base, "#ffffff", 0.18) : mix(base, "#000000", 0.12);
  const surfaces = [base, panel, raised];
  const alvo = dark ? "#ffffff" : "#000000";
  const ink = ensure(mix(base, alvo, 0.9), surfaces, 4.5, alvo);
  const muted = ensure(mix(ink, base, 0.35), surfaces, 4.5, alvo);
  const faint = ensure(mix(ink, base, 0.55), surfaces, 3, alvo);
  return { id: base, label: "Livre", dark, ground: base, panel, raised, line, ink, muted, faint };
}

export function resolveBg(value: string, dark: boolean): BgPreset {
  const lista = dark ? BG_DARK : BG_LIGHT;
  if (isHex(value)) return deriveBg(value.toLowerCase());
  return lista.find((p) => p.id === value) ?? lista[0];
}

export type Notes = { accentAdjusted: boolean; accentNearError: boolean };
export type Resolved = { vars: Record<string, string>; themeColor: string; notes: Notes };

/** Matiz perto do vermelho de erro (e com cor de verdade, não cinza). */
function nearError(hex: string): boolean {
  const [h, s, l] = toHsl(hex);
  return s > 0.35 && l > 0.2 && l < 0.8 && (h <= 18 || h >= 342);
}

function accentBase(value: string, dark: boolean): string {
  if (isHex(value)) return value.toLowerCase();
  const p = ACCENTS.find((a) => a.id === value) ?? ACCENTS[0];
  return dark ? p.dark : p.light;
}

/** Tudo que muda na tela, para um modo (claro/escuro): variáveis CSS, cor da barra do navegador e avisos. */
export function resolve(p: Prefs, dark: boolean): Resolved {
  const bg = resolveBg(dark ? p.fundoEscuro : p.fundoClaro, dark);
  const surfaces = [bg.ground, bg.panel, bg.raised];
  const base = accentBase(p.destaque, dark);
  const adj = adjustLightness(base, surfaces, 3, !bg.dark);
  const accent = adj.color;
  const ink = contrast("#ffffff", accent) >= contrast("#000000", accent) ? "#ffffff" : "#000000";
  const st = dark ? STATUS_DARK : STATUS_LIGHT;
  const alvo = bg.dark ? "#ffffff" : "#000000";
  const status = (c: string) => ensure(c, [bg.ground, bg.panel], 4.5, alvo);
  const vars: Record<string, string> = {
    "--color-ground": bg.ground, "--color-panel": bg.panel, "--color-raised": bg.raised, "--color-line": bg.line,
    "--color-ink": bg.ink, "--color-muted": bg.muted, "--color-faint": bg.faint,
    "--color-accent": accent, "--color-accent-ink": ink,
    "--color-accent-hover": mix(accent, bg.dark ? "#ffffff" : "#000000", 0.15),
    "--color-accent-soft": mix(bg.panel, accent, bg.dark ? 0.22 : 0.14),
    "--color-warn": status(st.warn), "--color-danger": status(st.danger), "--color-ok": status(st.ok),
    "color-scheme": bg.dark ? "dark" : "light",
  };
  return { vars, themeColor: bg.ground, notes: { accentAdjusted: adj.changed, accentNearError: nearError(base) } };
}

export const isDefault = (p: Prefs) => !p.fundoClaro && !p.fundoEscuro && !p.destaque;

// ---------- aplicar e guardar ----------
const KEY = "geomis_appearance";
const ALL_VARS = ["--color-ground", "--color-panel", "--color-raised", "--color-line", "--color-ink", "--color-muted", "--color-faint",
  "--color-accent", "--color-accent-ink", "--color-accent-hover", "--color-accent-soft", "--color-warn", "--color-danger", "--color-ok", "color-scheme"];
const DEFAULT_THEME_COLOR = { light: "#ecf0f5", dark: "#08142a" };

type Stored = { p: Prefs; light: Record<string, string>; dark: Record<string, string>; tc: { light: string; dark: string } };

export function prefersDark(theme: "light" | "dark" | "system"): boolean {
  if (theme === "dark") return true;
  if (theme === "light") return false;
  return window.matchMedia("(prefers-color-scheme: dark)").matches;
}

function currentTheme(): "light" | "dark" | "system" {
  const t = document.documentElement.getAttribute("data-theme");
  return t === "light" || t === "dark" ? t : "system";
}

export function getStoredPrefs(): Prefs {
  try {
    const s = JSON.parse(localStorage.getItem(KEY) ?? "null") as Stored | null;
    if (s?.p) return { fundoClaro: s.p.fundoClaro ?? "", fundoEscuro: s.p.fundoEscuro ?? "", destaque: s.p.destaque ?? "" };
  } catch { /* sem armazenamento */ }
  return { ...EMPTY_PREFS };
}

/** Pinta o modo atual a partir do que está guardado (também chamado ao trocar o tema ou o aparelho mudar de modo). */
export function reapplyAppearance() {
  const root = document.documentElement;
  let s: Stored | null = null;
  try { s = JSON.parse(localStorage.getItem(KEY) ?? "null") as Stored | null; } catch { /* sem armazenamento */ }
  const key = prefersDark(currentTheme()) ? "dark" : "light";
  for (const v of ALL_VARS) root.style.removeProperty(v);
  if (s) for (const [k, v] of Object.entries(s[key])) root.style.setProperty(k, v);
  const tc = s ? s.tc[key] : DEFAULT_THEME_COLOR[key];
  document.querySelectorAll('meta[name="theme-color"]').forEach((m) => m.setAttribute("content", tc));
}

/** Calcula os dois modos, guarda no aparelho e aplica. Prefs vazias = volta ao padrão. */
export function applyAppearance(p: Prefs) {
  try {
    if (isDefault(p)) localStorage.removeItem(KEY);
    else {
      const [l, d] = [resolve(p, false), resolve(p, true)];
      const s: Stored = { p, light: l.vars, dark: d.vars, tc: { light: l.themeColor, dark: d.themeColor } };
      localStorage.setItem(KEY, JSON.stringify(s));
    }
  } catch { /* sem armazenamento */ }
  reapplyAppearance();
}

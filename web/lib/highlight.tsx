"use client";

import { useState } from "react";
import { Icon } from "@/components/icons";

/**
 * Realce de código sem biblioteca e sem HTML cru: o texto vira <span> do React (como o markdown),
 * então nada do arquivo roda no painel. Cobre as linguagens dos documentos pela extensão do arquivo
 * ou pela marca do bloco ```json / ```php / ```sql… (estilo Discord).
 * É um realce leve (comentários, textos, números, palavras-chave, chaves, tags), não um parser.
 */

type Tok = "kw" | "str" | "num" | "com" | "key" | "type" | "fn" | "tag" | "attr" | "lit" | "add" | "del" | "meta" | "var" | "punct";
type Rule = [RegExp, Tok | ((m: string) => Tok | null)];
type Lang = { rules: Rule[]; keywords?: Set<string>; literals?: Set<string>; ci?: boolean; words?: boolean };

/** Acima disso o arquivo aparece sem cor (o navegador não trava com centenas de milhares de <span>). */
const MAX_CHARS = 300_000;

const words = (s: string) => new Set(s.split(/\s+/).filter(Boolean));
const re = (src: string, flags = "") => new RegExp(src, "y" + flags);

const NUM: Rule = [re("(?:0[xX][0-9a-fA-F_]+|0[bB][01_]+|\\d[\\d_]*(?:\\.\\d[\\d_]*)?(?:[eE][+-]?\\d+)?)[a-zA-Z]*\\b"), "num"];
const DQ: Rule = [re('"(?:\\\\.|[^"\\\\\\n])*"?'), "str"];
const SQ: Rule = [re("'(?:\\\\.|[^'\\\\\\n])*'?"), "str"];
const BT: Rule = [re("`(?:\\\\[\\s\\S]|[^`\\\\])*`?"), "str"];
const TRIPLE: Rule = [re('"""[\\s\\S]*?(?:"""|$)'), "str"];
const BLOCK: Rule = [re("/\\*[\\s\\S]*?(?:\\*/|$)"), "com"];
const SLASH: Rule = [re("//.*"), "com"];
const HASH: Rule = [re("#.*"), "com"];
const ANNOT: Rule = [re("@[A-Za-z_][\\w.]*"), "meta"];
const PUNCT: Rule = [re("[{}()\\[\\];,.:<>=+\\-*/%!&|^~?]+"), "punct"];

const C_LIT = words("true false null undefined NaN Infinity this super self nil None True False");

function cLike(kw: string, extra: Rule[] = []): Lang {
  return { rules: [BLOCK, SLASH, ...extra, TRIPLE, DQ, SQ, NUM, ANNOT, PUNCT], keywords: words(kw), literals: C_LIT, words: true };
}

const JS_KW = "break case catch class const continue debugger default delete do else export extends finally for from function get if import in instanceof let new of return set static switch throw try typeof var void while with yield async await as interface type enum implements private protected public readonly declare namespace abstract satisfies keyof infer";
const JAVA_KW = "abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if implements import instanceof int interface long native new package private protected public return short static strictfp super switch synchronized throw throws transient try void volatile while var record sealed permits yield non-sealed";
const KT_KW = "as break class continue do else for fun if in interface is object package return throw try typealias typeof val var when while by catch constructor data enum finally get import init internal open override private protected public sealed set suspend companion lateinit inline";
const CS_KW = "abstract as base bool break byte case catch char checked class const continue decimal default delegate do double else enum event explicit extern finally fixed float for foreach goto if implicit in int interface internal is lock long namespace new object operator out override params private protected public readonly ref return sbyte sealed short sizeof stackalloc static string struct switch throw try typeof uint ulong unchecked unsafe ushort using virtual void volatile while var async await record get set init";
const GO_KW = "break case chan const continue default defer else fallthrough for func go goto if import interface map package range return select struct switch type var";
const RS_KW = "as async await break const continue crate dyn else enum extern fn for if impl in let loop match mod move mut pub ref return static struct trait type unsafe use where while";
const PHP_KW = "abstract and array as break callable case catch class clone const continue declare default do echo else elseif empty enddeclare endfor endforeach endif endswitch endwhile enum extends final finally fn for foreach function global goto if implements include include_once instanceof insteadof interface isset list match namespace new or print private protected public readonly require require_once return static switch throw trait try unset use var while xor yield";
const C_KW = "auto break case char const continue default do double else enum extern float for goto if inline int long register return short signed sizeof static struct switch typedef union unsigned void volatile while class namespace template typename public private protected virtual override new delete using";
const SWIFT_KW = "associatedtype class deinit enum extension func import init inout internal let operator private protocol public static struct subscript typealias var break case continue default defer do else fallthrough for guard if in repeat return switch where while as catch throw throws try await async";
const DART_KW = "abstract as assert async await break case catch class const continue default do dynamic else enum export extends extension factory final finally for get if implements import in is late library mixin new on operator part required rethrow return set static super switch sync throw try typedef var void while with yield";
const PY_KW = "and as assert async await break class continue def del elif else except finally for from global if import in is lambda nonlocal not or pass raise return try while with yield match case";
const RB_KW = "alias and begin break case class def defined do else elsif end ensure false for if in module next nil not or redo rescue retry return self super then true undef unless until when while yield require attr_accessor attr_reader";
const SH_KW = "if then else elif fi case esac for while until do done in function return exit export local readonly set unset shift source alias echo cd";
const PS_KW = "begin break catch class continue data define do dynamicparam else elseif end exit filter finally for foreach from function if in param process return switch throw trap try until using var while";
const SQL_KW = "select from where and or not insert into values update set delete create alter drop table index view as on join left right inner outer full cross group by order having limit offset distinct union all case when then else end is null like in between exists primary key foreign references default constraint unique check begin commit rollback transaction returning with recursive cascade if grant revoke serial bigserial varchar text integer int bigint boolean timestamp timestamptz date numeric decimal uuid jsonb";

const LANGS: Record<string, Lang> = {
  js: cLike(JS_KW, [BT]),
  ts: cLike(JS_KW, [BT]),
  java: cLike(JAVA_KW),
  kotlin: cLike(KT_KW),
  csharp: cLike(CS_KW),
  go: cLike(GO_KW, [BT]),
  rust: cLike(RS_KW),
  c: cLike(C_KW, [[re("#\\s*\\w+"), "meta"]]),
  swift: cLike(SWIFT_KW),
  dart: cLike(DART_KW),
  php: { ...cLike(PHP_KW, [HASH, [re("\\$[A-Za-z_]\\w*"), "var"], [re("<\\?(?:php)?|\\?>"), "meta"]]) },
  python: { rules: [HASH, [re("(?:'''|\"\"\")[\\s\\S]*?(?:'''|\"\"\"|$)"), "str"], DQ, SQ, NUM, ANNOT, PUNCT], keywords: words(PY_KW), literals: C_LIT, words: true },
  ruby: { rules: [HASH, DQ, SQ, [re(":[A-Za-z_]\\w*"), "lit"], [re("@{1,2}[A-Za-z_]\\w*"), "var"], NUM, PUNCT], keywords: words(RB_KW), literals: C_LIT, words: true },
  shell: { rules: [HASH, DQ, SQ, [re("\\$\\{?[A-Za-z_][\\w]*\\}?|\\$[0-9@#?*$!]"), "var"], NUM, PUNCT], keywords: words(SH_KW), words: true },
  powershell: { rules: [HASH, [re("<#[\\s\\S]*?(?:#>|$)"), "com"], DQ, SQ, [re("\\$[A-Za-z_][\\w:]*"), "var"], [re("-[A-Za-z]+"), "attr"], NUM, PUNCT], keywords: words(PS_KW), ci: true, words: true },
  bat: { rules: [[re("(?:^|(?<=\\n))\\s*(?:@?rem\\b|::).*", "i"), "com"], DQ, [re("%[^%\\s]+%|%~?\\w"), "var"], NUM, PUNCT], keywords: words("if else for in do goto call set echo exit not exist defined errorlevel setlocal endlocal off on"), ci: true, words: true },
  sql: { rules: [[re("--.*"), "com"], BLOCK, SQ, DQ, NUM, PUNCT], keywords: words(SQL_KW), literals: words("true false null"), ci: true, words: true },
  json: {
    rules: [
      [re('"(?:\\\\.|[^"\\\\\\n])*"(?=\\s*:)'), "key"],
      DQ, NUM, [re("\\b(?:true|false|null)\\b"), "lit"], SLASH, BLOCK, PUNCT,
    ],
  },
  yaml: {
    rules: [
      HASH,
      [re("[^\\s:#'\"\\-][^:#\\n]*?(?=:(?:\\s|$))"), "key"],
      DQ, SQ, NUM,
      [re("\\b(?:true|false|null|yes|no|on|off)\\b|~", "i"), "lit"],
      [re("[&*][\\w-]+|![\\w!]+"), "meta"],
      PUNCT,
    ],
  },
  toml: {
    rules: [HASH, [re("^\\s*\\[\\[?[^\\]\\n]*\\]\\]?", "m"), "type"], [re("[\\w.\\-\"]+(?=\\s*=)"), "key"], TRIPLE, DQ, SQ, NUM, [re("\\b(?:true|false)\\b"), "lit"], PUNCT],
  },
  ini: {
    rules: [[re("[#;].*"), "com"], [re("\\[[^\\]\\n]*\\]"), "type"], [re("[\\w.\\-]+(?=\\s*[=:])"), "key"], DQ, SQ, NUM, [re("\\$\\{[^}\\n]*\\}"), "var"], PUNCT],
  },
  xml: {
    rules: [
      [re("<!--[\\s\\S]*?(?:-->|$)"), "com"],
      [re("<!\\[CDATA\\[[\\s\\S]*?(?:\\]\\]>|$)"), "str"],
      [re("<[!?][^>]*>?"), "meta"],
      [re("</?[A-Za-z][\\w:.-]*|/?>"), "tag"],
      [re("[A-Za-z_:][\\w:.-]*(?=\\s*=)"), "attr"],
      // só valor de atributo: apóstrofo no texto ("don't") não vira string
      [re("(?<==\\s*)(?:\"[^\"]*\"?|'[^']*'?)"), "str"],
      [re("&#?\\w+;"), "meta"],
    ],
  },
  css: {
    rules: [
      BLOCK, SLASH, DQ, SQ,
      [re("@[\\w-]+"), "meta"],
      [re("#[0-9a-fA-F]{3,8}\\b"), "num"],
      [re("--?[A-Za-z][\\w-]*(?=\\s*:)"), "key"],
      [re("-?\\d*\\.?\\d+(?:px|em|rem|%|vh|vw|s|ms|deg|fr|ch)?\\b"), "num"],
      [re("[.#][A-Za-z_][\\w-]*"), "type"],
      [re("\\$[\\w-]+"), "var"],
      [re("!important"), "kw"],
      PUNCT,
    ],
  },
  diff: {
    rules: [
      [re("^(?:\\+\\+\\+|---).*", "m"), "meta"],
      [re("^@@.*", "m"), "meta"],
      [re("^\\+.*", "m"), "add"],
      [re("^-.*", "m"), "del"],
    ],
  },
  dockerfile: {
    rules: [HASH, DQ, SQ, [re("\\$\\{?[A-Za-z_]\\w*\\}?"), "var"], NUM],
    keywords: words("FROM RUN CMD LABEL EXPOSE ENV ADD COPY ENTRYPOINT VOLUME USER WORKDIR ARG ONBUILD STOPSIGNAL HEALTHCHECK SHELL AS"),
    words: true,
  },
  graphql: { rules: [HASH, TRIPLE, DQ, NUM, [re("\\$\\w+"), "var"], [re("@\\w+"), "meta"], PUNCT], keywords: words("query mutation subscription fragment on type input enum interface union scalar schema extend implements directive"), literals: C_LIT, words: true },
};
LANGS.html = LANGS.xml;
LANGS.vue = LANGS.xml;
LANGS.svg = LANGS.xml;

/** Nome do bloco (```ts) ou extensão do arquivo → linguagem. */
const ALIAS: Record<string, string> = {
  javascript: "js", jsx: "js", mjs: "js", cjs: "js", node: "js",
  typescript: "ts", tsx: "ts", mts: "ts", cts: "ts",
  kt: "kotlin", kts: "kotlin", gradle: "kotlin",
  cs: "csharp", "c#": "csharp",
  golang: "go", rs: "rust",
  h: "c", cpp: "c", "c++": "c", hpp: "c", cc: "c", objc: "c",
  py: "python", python3: "python",
  rb: "ruby",
  sh: "shell", bash: "shell", zsh: "shell", console: "shell", env: "ini",
  ps1: "powershell", ps: "powershell", pwsh: "powershell",
  cmd: "bat", batch: "bat",
  psql: "sql", mysql: "sql", postgres: "sql", postgresql: "sql", plsql: "sql",
  jsonc: "json", json5: "json", geojson: "json",
  yml: "yaml",
  properties: "ini", conf: "ini", cfg: "ini", editorconfig: "ini", gitignore: "ini",
  htm: "html", xhtml: "html", xsd: "xml", wsdl: "xml", pom: "xml",
  scss: "css", sass: "css", less: "css",
  patch: "diff",
  docker: "dockerfile",
  gql: "graphql",
  groovy: "java", scala: "java", proto: "c", tf: "ini", hcl: "ini",
};

export function langOf(nameOrExt: string | null | undefined): string | null {
  if (!nameOrExt) return null;
  let n = nameOrExt.trim().toLowerCase();
  const base = n.split("/").pop() ?? n;
  if (base === "dockerfile" || base.startsWith("dockerfile.")) return "dockerfile";
  if (base.endsWith(".env.example") || base === ".env.example") return "ini";
  if (base.includes(".")) n = base.slice(base.lastIndexOf(".") + 1);
  const l = ALIAS[n] ?? n;
  return LANGS[l] ? l : null;
}

function tokenize(code: string, lang: Lang): { t: Tok | null; s: string }[] {
  const out: { t: Tok | null; s: string }[] = [];
  let plain = "";
  const flush = () => { if (plain) { out.push({ t: null, s: plain }); plain = ""; } };
  const ident = /[A-Za-z_$][\w$]*/y;
  let i = 0;
  outer: while (i < code.length) {
    const ch = code[i];
    if (ch === " " || ch === "\t" || ch === "\n" || ch === "\r") { plain += ch; i++; continue; }
    for (const [rx, kind] of lang.rules) {
      rx.lastIndex = i;
      const m = rx.exec(code);
      if (m && m[0].length > 0) {
        const t = typeof kind === "function" ? kind(m[0]) : kind;
        flush();
        out.push({ t, s: m[0] });
        i += m[0].length;
        continue outer;
      }
    }
    if (lang.words) {
      ident.lastIndex = i;
      const m = ident.exec(code);
      if (m) {
        const w = m[0];
        const k = lang.ci ? w.toLowerCase() : w;
        let t: Tok | null = null;
        if (lang.literals?.has(w)) t = "lit";
        else if (lang.keywords?.has(k) || (lang.ci && lang.keywords?.has(w.toUpperCase()))) t = "kw";
        else if (/^\s*\(/.test(code.slice(i + w.length, i + w.length + 3))) t = "fn";
        else if (/^[A-Z][a-z0-9]/.test(w)) t = "type";
        if (t) { flush(); out.push({ t, s: w }); } else plain += w;
        i += w.length;
        continue;
      }
    }
    plain += ch;
    i++;
  }
  flush();
  return out;
}

/** JSON válido é mostrado indentado (2 espaços); o arquivo em si não muda. */
export function prettyIfJson(code: string, lang: string | null): string {
  if (lang !== "json" || code.length > MAX_CHARS) return code;
  try {
    return JSON.stringify(JSON.parse(code), null, 2);
  } catch {
    return code;
  }
}

export function Highlight({ code, lang }: { code: string; lang: string | null }) {
  const l = lang ? LANGS[lang] : undefined;
  if (!l || code.length > MAX_CHARS) return <>{code}</>;
  return <>{tokenize(code, l).map((p, i) => (p.t ? <span key={i} className={`hl-${p.t}`}>{p.s}</span> : p.s))}</>;
}

/** Bloco de código com realce e o nome da linguagem no canto (arquivo aberto ou bloco ``` do markdown). */
export function CodeBlock({ code, lang, label }: { code: string; lang: string | null; label?: string | null }) {
  const shown = label ?? lang;
  const [done, setDone] = useState(false);
  async function copy() {
    try {
      await navigator.clipboard.writeText(code);
      setDone(true);
      setTimeout(() => setDone(false), 1500);
    } catch {}
  }
  return (
    <pre className="code-block">
      {shown && <span className="code-lang">{shown}</span>}
      <button
        type="button"
        onClick={copy}
        className="code-copy"
        aria-label={done ? "Copiado" : "Copiar código"}
        title={done ? "Copiado!" : "Copiar código"}
      >
        <Icon name={done ? "check" : "copy"} className="h-3 w-3" />
      </button>
      <code><Highlight code={code} lang={lang} /></code>
    </pre>
  );
}

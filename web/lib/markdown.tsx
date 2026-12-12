"use client";

import { Fragment } from "react";
import { CodeBlock, langOf } from "./highlight";

/**
 * Markdown -> elementos React. Sem HTML cru e sem dangerouslySetInnerHTML: nada no documento
 * consegue rodar script no painel. Cobre o que os docs usam: títulos, listas (aninhadas e de tarefas),
 * código, citações, tabelas, links, negrito/itálico/tachado, linha horizontal.
 */
type LinkHandler = (href: string) => void;

const SAFE_URL = /^(https?:\/\/|mailto:)/i;

export function Markdown({ source, onLink }: { source: string; onLink?: LinkHandler }) {
  return <div className="md">{blocks(source.replace(/\r\n?/g, "\n").split("\n"), onLink)}</div>;
}

function blocks(lines: string[], onLink?: LinkHandler): React.ReactNode[] {
  const out: React.ReactNode[] = [];
  let i = 0;
  let key = 0;
  while (i < lines.length) {
    const line = lines[i];
    if (!line.trim()) { i++; continue; }

    const fence = line.match(/^\s*(```|~~~)(.*)$/);
    if (fence) {
      const body: string[] = [];
      i++;
      while (i < lines.length && !lines[i].trim().startsWith(fence[1])) body.push(lines[i++]);
      i++;
      const label = fence[2].trim().split(/\s+/)[0] || null; // ```json, ```php… (estilo Discord)
      out.push(<CodeBlock key={key++} code={body.join("\n")} lang={langOf(label)} label={label} />);
      continue;
    }
    const h = line.match(/^(#{1,6})\s+(.*?)\s*#*\s*$/);
    if (h) {
      const Tag = `h${h[1].length}` as "h1";
      out.push(<Tag key={key++}>{inline(h[2], onLink)}</Tag>);
      i++;
      continue;
    }
    if (/^\s*([-*_])(\s*\1){2,}\s*$/.test(line)) { out.push(<hr key={key++} />); i++; continue; }
    if (/^\s*>/.test(line)) {
      const body: string[] = [];
      while (i < lines.length && /^\s*>/.test(lines[i])) body.push(lines[i++].replace(/^\s*>\s?/, ""));
      out.push(<blockquote key={key++}>{blocks(body, onLink)}</blockquote>);
      continue;
    }
    if (line.includes("|") && i + 1 < lines.length && /^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$/.test(lines[i + 1])) {
      const head = cells(line);
      i += 2;
      const rows: string[][] = [];
      while (i < lines.length && lines[i].includes("|") && lines[i].trim()) rows.push(cells(lines[i++]));
      out.push(
        <table key={key++}>
          <thead><tr>{head.map((c, j) => <th key={j}>{inline(c, onLink)}</th>)}</tr></thead>
          <tbody>{rows.map((r, ri) => <tr key={ri}>{r.map((c, j) => <td key={j}>{inline(c, onLink)}</td>)}</tr>)}</tbody>
        </table>,
      );
      continue;
    }
    if (/^\s*([-*+]|\d+[.)])\s+/.test(line)) {
      const start = i;
      while (i < lines.length && (lines[i].trim() === "" ? i + 1 < lines.length && /^\s*([-*+]|\d+[.)])\s+|^\s{2,}\S/.test(lines[i + 1]) : /^\s*([-*+]|\d+[.)])\s+|^\s{2,}\S/.test(lines[i]))) i++;
      out.push(<Fragment key={key++}>{list(lines.slice(start, i), onLink)}</Fragment>);
      continue;
    }
    const para: string[] = [];
    while (i < lines.length && lines[i].trim() && !/^(#{1,6}\s|\s*(```|~~~)|\s*>|\s*([-*+]|\d+[.)])\s+)/.test(lines[i])) para.push(lines[i++]);
    if (para.length === 0) para.push(lines[i++]);
    out.push(<p key={key++}>{inline(para.join(" "), onLink)}</p>);
  }
  return out;
}

function list(lines: string[], onLink?: LinkHandler): React.ReactNode {
  const indent = (s: string) => s.match(/^\s*/)![0].length;
  const base = indent(lines[0]);
  const ordered = /^\s*\d+[.)]\s/.test(lines[0]);
  const items: { text: string; children: string[] }[] = [];
  for (const l of lines) {
    if (!l.trim()) continue;
    const m = l.match(/^(\s*)([-*+]|\d+[.)])\s+(.*)$/);
    if (m && indent(l) <= base) items.push({ text: m[3], children: [] });
    else if (items.length) items[items.length - 1].children.push(l);
  }
  const Tag = ordered ? "ol" : "ul";
  return (
    <Tag>
      {items.map((it, k) => {
        const task = it.text.match(/^\[( |x|X)\]\s+(.*)$/);
        return (
          <li key={k} style={task ? { listStyle: "none" } : undefined}>
            {task ? <><input type="checkbox" checked={task[1] !== " "} readOnly disabled className="mr-1.5 align-middle" />{inline(task[2], onLink)}</> : inline(it.text, onLink)}
            {it.children.length > 0 && list(it.children, onLink)}
          </li>
        );
      })}
    </Tag>
  );
}

function cells(line: string): string[] {
  return line.trim().replace(/^\|/, "").replace(/\|$/, "").split("|").map((c) => c.trim());
}

const INLINE = /(`[^`]+`)|(\*\*[^*]+\*\*|__[^_]+__)|(~~[^~]+~~)|(\*[^*\s][^*]*\*|_[^_\s][^_]*_)|(!?\[[^\]]*\]\([^)\s]+(?:\s+"[^"]*")?\))|(https?:\/\/[^\s<>()]+)/;

function inline(text: string, onLink?: LinkHandler): React.ReactNode[] {
  const out: React.ReactNode[] = [];
  let rest = text;
  let k = 0;
  while (rest) {
    const m = rest.match(INLINE);
    if (!m || m.index === undefined) { out.push(rest); break; }
    if (m.index > 0) out.push(rest.slice(0, m.index));
    const t = m[0];
    if (m[1]) out.push(<code key={k++}>{t.slice(1, -1)}</code>);
    else if (m[2]) out.push(<strong key={k++}>{inline(t.slice(2, -2), onLink)}</strong>);
    else if (m[3]) out.push(<del key={k++}>{inline(t.slice(2, -2), onLink)}</del>);
    else if (m[4]) out.push(<em key={k++}>{inline(t.slice(1, -1), onLink)}</em>);
    else if (m[5]) {
      const lm = t.match(/^(!?)\[([^\]]*)\]\(([^)\s]+)/)!;
      out.push(link(lm[3], lm[1] ? `🖼 ${lm[2] || "imagem"}` : lm[2], k++, onLink));
    } else if (m[6]) out.push(link(t, t, k++, onLink));
    rest = rest.slice(m.index + t.length);
  }
  return out;
}

function link(href: string, label: string, key: number, onLink?: LinkHandler): React.ReactNode {
  if (SAFE_URL.test(href)) {
    return <a key={key} href={href} target="_blank" rel="noopener noreferrer nofollow">{label}</a>;
  }
  // Link relativo entre documentos: abre no próprio visualizador. Qualquer outro esquema vira texto.
  if (onLink && !/^[a-z][a-z0-9+.-]*:/i.test(href)) {
    return <a key={key} href="#" onClick={(e) => { e.preventDefault(); onLink(href); }}>{label}</a>;
  }
  return <span key={key}>{label}</span>;
}

/** Resolve um link relativo a partir do documento atual (sem sair da raiz). */
export function resolveDocLink(current: string, href: string): string {
  const clean = href.split("#")[0];
  const baseParts = current.split("/").slice(0, -1);
  const parts = clean.startsWith("/") ? [] : baseParts;
  for (const seg of clean.replace(/^\/+/, "").split("/")) {
    if (seg === "" || seg === ".") continue;
    if (seg === "..") parts.pop();
    else parts.push(seg);
  }
  return parts.join("/");
}

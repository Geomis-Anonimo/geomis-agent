import { NextResponse, type NextRequest } from "next/server";
import { classifyHost } from "./lib/hosts";

const PANEL_ORIGIN = process.env.PANEL_ORIGIN ?? "http://localhost:3000";
const SITES_DOMAIN = process.env.SITES_DOMAIN ?? "";
const SITES_SCHEME = process.env.SITES_SCHEME ?? (PANEL_ORIGIN.startsWith("https") ? "https" : "http");

/** Caminhos do painel que não exigem sessão. */
const PUBLIC = [/^\/login$/, /^\/health$/, /^\/api\//, /^\/brand\//, /^\/icons\//, /^\/manifest\.webmanifest$/, /^\/sw\.js$/, /^\/favicon\.ico$/];

function panelHeaders(res: NextResponse): NextResponse {
  // Pré-visualização dos sites no painel: só os subdomínios dos sites podem aparecer em iframe
  const sites = SITES_DOMAIN ? `${SITES_SCHEME}://*.${SITES_DOMAIN}` : "";
  const frames = [sites, "https://challenges.cloudflare.com"].filter(Boolean).join(" "); // + captcha do login
  res.headers.set(
    "Content-Security-Policy",
    [
      "default-src 'self'",
      "script-src 'self' 'unsafe-inline' https://challenges.cloudflare.com", // captcha do login (Turnstile)
      "style-src 'self' 'unsafe-inline'",
      "img-src 'self' data: blob:", // QR Code vem como data:image/png;base64
      "font-src 'self'",
      "connect-src 'self'",
      `frame-src ${frames}`,
      "worker-src 'self'",
      "manifest-src 'self'",
      "object-src 'none'",
      "frame-ancestors 'none'",
      "base-uri 'self'",
      "form-action 'self'",
    ].join("; "),
  );
  res.headers.set("X-Frame-Options", "DENY");
  res.headers.set("X-Content-Type-Options", "nosniff");
  res.headers.set("Referrer-Policy", "strict-origin-when-cross-origin");
  res.headers.set("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
  if (PANEL_ORIGIN.startsWith("https")) res.headers.set("Strict-Transport-Security", "max-age=31536000");
  return res;
}

export function proxy(request: NextRequest) {
  const host = request.headers.get("x-forwarded-host") ?? request.headers.get("host");
  const target = classifyHost(host, PANEL_ORIGIN, SITES_DOMAIN);
  const { pathname } = request.nextUrl;

  // Subdomínio de site: tudo vai para o servidor de sites (inclusive /api/*: o painel não existe ali)
  if (target.kind === "site") {
    const url = request.nextUrl.clone();
    url.pathname = `/site-host/${target.slug}${pathname === "/" ? "" : pathname}`;
    return NextResponse.rewrite(url);
  }

  // No painel, a rota interna dos sites não é acessível diretamente
  if (pathname.startsWith("/site-host")) {
    return panelHeaders(new NextResponse("Não encontrado", { status: 404 }));
  }

  const hasSession = request.cookies.has("geomis_session");
  if (pathname === "/login" && hasSession) {
    return panelHeaders(NextResponse.redirect(new URL("/", request.url)));
  }
  if (!hasSession && !PUBLIC.some((re) => re.test(pathname))) {
    return panelHeaders(NextResponse.redirect(new URL("/login", request.url)));
  }
  return panelHeaders(NextResponse.next());
}

export const config = {
  matcher: ["/((?!_next/static|_next/image).*)"],
};

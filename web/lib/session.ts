import "server-only";
import { cookies } from "next/headers";

export const SESSION_COOKIE = "geomis_session";

export async function getToken(): Promise<string | undefined> {
  const store = await cookies();
  return store.get(SESSION_COOKIE)?.value;
}

export function cookieOptions(expires?: Date) {
  return {
    httpOnly: true,
    secure: process.env.COOKIE_SECURE === "true",
    sameSite: "strict" as const,
    path: "/",
    ...(expires ? { expires } : {}),
  };
}

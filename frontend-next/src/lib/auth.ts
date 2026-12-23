import type { AuthResponse, UserResponse } from "@/types/api";

const LEGACY_ACCESS_TOKEN_KEY = "agentforge.accessToken";
const LEGACY_REFRESH_TOKEN_KEY = "agentforge.refreshToken";
const USER_KEY = "agentforge.user";
const DEMO_MODE_KEY = "agentforge.demoMode";

const isBrowser = () => typeof window !== "undefined";

/**
 * Tokens are kept strictly in memory so XSS cannot exfiltrate them from
 * Web Storage. Persistent sessions are carried by HttpOnly; SameSite=Lax
 * cookies set by the Spring Boot control plane (`af_access` / `af_refresh`).
 */
let inMemoryAccessToken: string | null = null;
let inMemoryRefreshToken: string | null = null;

function purgeLegacyLocalStorage(): void {
  if (!isBrowser()) return;
  try {
    window.localStorage.removeItem(LEGACY_ACCESS_TOKEN_KEY);
    window.localStorage.removeItem(LEGACY_REFRESH_TOKEN_KEY);
    window.localStorage.removeItem(USER_KEY);
    window.localStorage.removeItem(DEMO_MODE_KEY);
  } catch {
    // Ignore storage access errors in restricted contexts
  }
}

export function getAccessToken(): string | null {
  return inMemoryAccessToken;
}

export function getRefreshToken(): string | null {
  return inMemoryRefreshToken;
}

export function getStoredUser(): UserResponse | null {
  if (!isBrowser()) return null;
  purgeLegacyLocalStorage();
  try {
    const raw = window.sessionStorage.getItem(USER_KEY);
    if (!raw) return null;
    return JSON.parse(raw) as UserResponse;
  } catch {
    return null;
  }
}

export function setStoredSession(auth: AuthResponse): void {
  inMemoryAccessToken = auth.accessToken ?? null;
  inMemoryRefreshToken = auth.refreshToken ?? null;
  if (!isBrowser()) return;
  purgeLegacyLocalStorage();
  try {
    window.sessionStorage.setItem(USER_KEY, JSON.stringify(auth.user));
  } catch {
    // Ignore storage quota errors in restricted contexts
  }
}

export function setStoredUser(user: UserResponse): void {
  if (!isBrowser()) return;
  purgeLegacyLocalStorage();
  try {
    window.sessionStorage.setItem(USER_KEY, JSON.stringify(user));
  } catch {
    // Ignore storage errors
  }
}

export function clearStoredSession(): void {
  inMemoryAccessToken = null;
  inMemoryRefreshToken = null;
  if (!isBrowser()) return;
  purgeLegacyLocalStorage();
  try {
    window.sessionStorage.removeItem(USER_KEY);
    window.sessionStorage.removeItem(DEMO_MODE_KEY);
  } catch {
    // Ignore storage errors
  }
}

export function isDemoMode(): boolean {
  if (!isBrowser()) return false;
  try {
    return window.sessionStorage.getItem(DEMO_MODE_KEY) === "true";
  } catch {
    return false;
  }
}

export function setDemoMode(enabled: boolean): void {
  if (!isBrowser()) return;
  try {
    if (enabled) {
      window.sessionStorage.setItem(DEMO_MODE_KEY, "true");
    } else {
      window.sessionStorage.removeItem(DEMO_MODE_KEY);
    }
  } catch {
    // Ignore storage errors
  }
}

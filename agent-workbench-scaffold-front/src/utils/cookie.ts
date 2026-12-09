export const COOKIE_NAME = "ai_agent_login";
export const COOKIE_DAYS = 7;

export type UserType = "guest" | "official";

export interface UserInfo {
  /** 会话归属标识：游客为 guest_<deviceId>，正式账号为 username */
  user: string;
  /** guest-游客 | official-正式账号 */
  userType: UserType;
  /** 显示名 */
  displayName?: string;
  ts: number;
}

export const setCookie = (name: string, value: string, days: number) => {
  const maxAge = Math.max(0, Math.floor(days * 86400));
  document.cookie = `${name}=${encodeURIComponent(value)}; Max-Age=${maxAge}; Path=/; SameSite=Lax`;
};

export const getCookie = (name: string): string | null => {
  const cookies = document.cookie ? document.cookie.split("; ") : [];
  for (const item of cookies) {
    const eqIndex = item.indexOf("=");
    const k = eqIndex >= 0 ? item.slice(0, eqIndex) : item;
    const v = eqIndex >= 0 ? item.slice(eqIndex + 1) : "";
    if (k === name) return decodeURIComponent(v);
  }
  return null;
};

export const deleteCookie = (name: string) => {
  document.cookie = `${name}=; Max-Age=0; Path=/; SameSite=Lax`;
};

export const getUserInfo = (): UserInfo | null => {
  const raw = getCookie(COOKIE_NAME);
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as UserInfo;
    // 兼容旧 cookie：无 userType 的视为游客
    if (!parsed.userType) parsed.userType = "guest";
    return parsed;
  } catch {
    return null;
  }
};

export const setUserInfo = (user: string, userType: UserType = "guest", displayName?: string) => {
  const payload: UserInfo = { user, userType, displayName, ts: Date.now() };
  setCookie(COOKIE_NAME, JSON.stringify(payload), COOKIE_DAYS);
};

/**
 * 解析登录接口返回的归属标识。
 * 旧后端只返回固定 guest；此时退回设备级 `guest_<deviceId>`，
 * 保证前端 localStorage 与后端会话桶不会因为「都叫 guest」而互相串数据。
 */
export const resolveGuestOwnerId = (loginUser: string | undefined, deviceId: string): string => {
  const value = (loginUser || '').trim();
  if (value && value.startsWith('guest_')) return value;
  return `guest_${deviceId}`;
};

export const clearUserInfo = () => {
  deleteCookie(COOKIE_NAME);
};

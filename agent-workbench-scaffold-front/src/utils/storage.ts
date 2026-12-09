import { getUserInfo } from './cookie';

/**
 * 浏览器本地存储按登录归属人隔离。
 * key 形如 `<baseKey>__<ownerId>`：
 *  - 正式账号：ownerId = username；
 *  - 游客：ownerId = 设备级标识 `guest_<deviceId>`，每个浏览器一个独立桶。
 * 避免游客与正式账号、以及不同游客之间互相看到对方的数据（历史 bug）。
 */

/**
 * 读取设备号：优先 localStorage，首次生成并持久化。
 * 同浏览器刷新/多标签稳定复用；清理存储后视为新设备。
 */
export const getDeviceId = (): string => {
  if (typeof window === 'undefined') return 'server';
  const KEY = 'ai_agent_device_id';
  try {
    const existing = window.localStorage.getItem(KEY);
    if (existing) return existing;
    const generated = (() => {
      if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
        return crypto.randomUUID().replace(/-/g, '');
      }
      return `${Date.now().toString(36)}${Math.random().toString(36).slice(2, 10)}`;
    })();
    window.localStorage.setItem(KEY, generated);
    return generated;
  } catch {
    return 'fallback';
  }
};

/** 当前登录归属标识：游客为 `guest_<deviceId>`，正式账号为 username */
export const currentOwnerId = (): string => {
  const info = getUserInfo();
  if (!info || !info.user) return `guest_${getDeviceId()}`;
  if (info.userType === 'official') return info.user;
  // 兼容旧游客 cookie（user === 'guest'）：仍然落到设备桶，避免继续与其它游客共享
  if (!info.user.startsWith('guest_')) return `guest_${getDeviceId()}`;
  return info.user;
};

const scopedKey = (baseKey: string, owner: string) => `${baseKey}__${owner}`;

/**
 * 读取按归属人隔离的值。
 *
 * <p>旧版本游客统一落在共享 `guest` 桶；现在游客按设备分桶。首次读取新设备桶时，
 * 把旧的共享 `guest` 桶数据迁移过来（只迁一次，且仅当新桶为空），
 * 避免升级后用户「之前的会话全没了」。</p>
 */
export const readOwnerScopedItem = (baseKey: string): string | null => {
  const owner = currentOwnerId();
  const key = scopedKey(baseKey, owner);
  let value = localStorage.getItem(key);
  if (value === null) {
    const legacy = localStorage.getItem(baseKey);
    if (legacy !== null) {
      localStorage.setItem(key, legacy);
      localStorage.removeItem(baseKey);
      value = legacy;
    } else if (owner.startsWith('guest_')) {
      // 设备级游客首次访问：从旧的共享游客桶迁移一次
      const legacyGuestKey = scopedKey(baseKey, 'guest');
      const legacyGuest = localStorage.getItem(legacyGuestKey);
      if (legacyGuest !== null) {
        localStorage.setItem(key, legacyGuest);
        localStorage.removeItem(legacyGuestKey);
        value = legacyGuest;
      }
    }
  }
  return value;
};

/** 写入按归属人隔离的值 */
export const writeOwnerScopedItem = (baseKey: string, value: string) => {
  localStorage.setItem(scopedKey(baseKey, currentOwnerId()), value);
};

/** 删除按归属人隔离的值 */
export const removeOwnerScopedItem = (baseKey: string) => {
  localStorage.removeItem(scopedKey(baseKey, currentOwnerId()));
};

/**
 * 已删除会话墓碑。
 *
 * <p>删除会话时后端是异步清理的，如果「删除」和「从后端拉取合并」竞争，被删的会话
 * 会重新出现在本地缓存里（表现为最近创作点进去是空会话）。这里记录已删除的
 * `type:id`，合并/展示时统一过滤掉，作为兜底。</p>
 */
const TOMBSTONE_KEY = 'deleted_sessions';
/** 墓碑保留 30 天，过期自动清理，避免无限增长 */
const TOMBSTONE_TTL_MS = 30 * 24 * 60 * 60 * 1000;

type Tombstones = Record<string, number>;

const sessionTombstoneId = (type: 'drawio' | 'ppt', id: string) => `${type}:${id}`;

const readTombstones = (): Tombstones => {
  try {
    const raw = readOwnerScopedItem(TOMBSTONE_KEY);
    if (!raw) return {};
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {};
    const now = Date.now();
    const fresh: Tombstones = {};
    Object.entries(parsed as Record<string, unknown>).forEach(([key, value]) => {
      if (typeof value === 'number' && now - value < TOMBSTONE_TTL_MS) {
        fresh[key] = value;
      }
    });
    return fresh;
  } catch {
    return {};
  }
};

const writeTombstones = (tombstones: Tombstones) => {
  try {
    writeOwnerScopedItem(TOMBSTONE_KEY, JSON.stringify(tombstones));
  } catch {
    // 存储不可用时忽略：墓碑只是兜底，不影响主流程
  }
};

/** 标记会话已删除 */
export const markSessionDeleted = (type: 'drawio' | 'ppt', id: string) => {
  if (!id) return;
  const tombstones = readTombstones();
  tombstones[sessionTombstoneId(type, id)] = Date.now();
  writeTombstones(tombstones);
};

/** 判断会话是否已被删除 */
export const isSessionDeleted = (type: 'drawio' | 'ppt', id: string): boolean => {
  if (!id) return false;
  return Boolean(readTombstones()[sessionTombstoneId(type, id)]);
};

/** 过滤掉已删除会话（用于本地缓存 / 后端合并 / 最近创作展示） */
export const filterDeletedSessions = <T extends { id: string | number }>(
  type: 'drawio' | 'ppt',
  sessions: T[],
): T[] => {
  const tombstones = readTombstones();
  if (Object.keys(tombstones).length === 0) return sessions;
  return sessions.filter((s) => !tombstones[sessionTombstoneId(type, String(s.id))]);
};

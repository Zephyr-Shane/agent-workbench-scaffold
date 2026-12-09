'use client';

import { useState, useEffect } from 'react';
import { useRouter } from 'next/navigation';
import { setUserInfo, getUserInfo, resolveGuestOwnerId, UserType } from '@/utils/cookie';
import { getDeviceId } from '@/utils/storage';
import { platformApi } from '@/api/platform';

export default function Login() {
  const router = useRouter();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [loading, setLoading] = useState(false);
  const [msg, setMsg] = useState({ text: '', type: '' });

  useEffect(() => {
    const userInfo = getUserInfo();
    if (userInfo && userInfo.user) {
      // If already logged in, redirect to home
      router.push('/');
      return;
    }
    if (typeof window === 'undefined') return;
    const expired = new URLSearchParams(window.location.search).get('expired');
    if (expired !== '1') return;
    // 放到下一个 tick，避免在 effect 里同步 setState 触发级联渲染（react-hooks 规则）
    const timer = window.setTimeout(() => {
      setMsg({ text: '登录状态已过期，请重新登录。', type: 'error' });
    }, 0);
    return () => window.clearTimeout(timer);
  }, [router]);

  const doLogin = async (finalUsername: string, finalPassword: string, finalMode: 'guest' | 'official') => {
    setMsg({ text: '', type: '' });
    if (finalMode === 'official' && (!finalUsername || !finalPassword)) {
      setMsg({ text: '请输入账号与密码。', type: 'error' });
      return;
    }

    setLoading(true);
    try {
      const deviceId = getDeviceId();
      const result = await platformApi.login(finalUsername, finalPassword, deviceId);
      const userType: UserType = result.userType === 'official' ? 'official' : 'guest';
      // 游客归属到设备级桶：旧后端返回 guest 时前端补成 guest_<deviceId>
      const ownerId = userType === 'guest'
        ? resolveGuestOwnerId(result.user, deviceId)
        : result.user;
      setUserInfo(ownerId, userType, result.displayName);
      setMsg({ text: userType === 'guest' ? '登录成功（游客身份），正在跳转…' : '登录成功，正在跳转…', type: 'info' });
      setTimeout(() => {
        router.push('/');
      }, 500);
    } catch (error) {
      const text = error instanceof Error ? error.message : '登录失败';
      setMsg({
        text: finalMode === 'guest' ? `登录失败：${text}（请确认后端服务已启动）` : text,
        type: 'error',
      });
      setLoading(false);
    }
  };

  const handleGuestLogin = () => {
    doLogin('admin', 'admin', 'guest');
  };

  const handleFormLogin = (e: React.FormEvent) => {
    e.preventDefault();
    doLogin(username, password, 'official');
  };

  return (
    <div className="min-h-screen flex flex-col items-center justify-center p-7 theme-bg-gradient">
      {/* Brand */}
      <div className="flex items-center gap-3 mb-8">
        <div className="w-12 h-12 rounded-[14px] grid place-items-center bg-gradient-to-br from-[#62f6c7] to-[#5aa9ff] shadow-[0_10px_24px_rgba(0,0,0,0.4)] text-[rgba(7,10,18,0.92)] font-extrabold text-lg tracking-[0.5px]">
          AI
        </div>
        <div className="flex flex-col gap-1">
          <strong className="text-lg leading-[1.1] tracking-[0.2px] text-[rgba(255,255,255,0.92)]">
            AI 智能体工作台
          </strong>
          <span className="text-xs text-[rgba(255,255,255,0.56)]">更快搭建 · 更稳运行 · 更易运维 · @阿申</span>
        </div>
      </div>

      {/* Login Card：正式账号登录 + 游客快捷入口 */}
      <div className="w-full max-w-[400px] theme-card rounded-[18px] p-7">
        <form onSubmit={handleFormLogin} autoComplete="on">
          <div className="flex flex-col gap-2 mb-3">
            <label htmlFor="username" className="text-xs text-[rgba(255,255,255,0.72)] tracking-[0.2px]">账号</label>
            <input
              id="username"
              type="text"
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              placeholder="请输入账号"
              autoComplete="username"
              className="w-full rounded-[12px] theme-input p-3 outline-none transition-all duration-180 text-sm"
            />
          </div>

          <div className="flex flex-col gap-2 mb-3">
            <label htmlFor="password" className="text-xs text-[rgba(255,255,255,0.72)] tracking-[0.2px]">密码</label>
            <input
              id="password"
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="请输入密码"
              autoComplete="current-password"
              className="w-full rounded-[12px] theme-input p-3 outline-none transition-all duration-180 text-sm"
            />
          </div>

          <div className="flex gap-[10px] items-stretch mt-[6px]">
            <button
              type="submit"
              disabled={loading}
              className="theme-btn rounded-[12px] p-[11px_14px] font-bold cursor-pointer border-0 transition-transform active:translate-y-[1px] active:brightness-[0.98] text-sm flex-1 disabled:opacity-60 disabled:cursor-not-allowed"
            >
              {loading ? '登录中…' : '登录'}
            </button>
            <button
              type="button"
              onClick={handleGuestLogin}
              disabled={loading}
              className="theme-btn-secondary rounded-[12px] p-[11px_14px] font-semibold cursor-pointer transition-transform active:translate-y-[1px] active:brightness-[0.98] text-sm disabled:opacity-60 whitespace-nowrap"
            >
              游客登录
            </button>
          </div>
        </form>

        <p className="m-0 mt-3 text-[rgba(255,255,255,0.45)] text-[11px] leading-[1.6]">
          *暂不提供注册功能，可通过「游客登录」进行体验
        </p>

        <div className={`min-h-[18px] text-xs mt-2 ${msg.type === 'error' ? 'text-[#ff5a7a]' : 'text-[rgba(255,255,255,0.56)]'}`}>
          {msg.text}
        </div>
      </div>

      {/* Footer */}
      <div className="mt-8 text-[rgba(255,255,255,0.35)] text-xs text-center">
        © AI Agent · @阿申
      </div>
    </div>
  );
}

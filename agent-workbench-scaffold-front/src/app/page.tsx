'use client';

import { useEffect, useState } from 'react';
import { useRouter } from 'next/navigation';
import { getUserInfo, clearUserInfo } from '@/utils/cookie';
import { readOwnerScopedItem, filterDeletedSessions } from '@/utils/storage';
import { platformApi } from '@/api/platform';

export default function Lobby() {
  const router = useRouter();
  const [currentUser, setCurrentUser] = useState('');

  useEffect(() => {
    const userInfo = getUserInfo();
    if (!userInfo || !userInfo.user) {
      router.push('/login');
      return;
    }
    // 登录态只存在于浏览器 cookie，无法在 SSR/首次渲染时读取，只能在挂载后同步一次
    // eslint-disable-next-line react-hooks/set-state-in-effect
    setCurrentUser(userInfo.user);
  }, [router]);

  const handleLogout = () => {
    platformApi.logout().catch(() => {});
    clearUserInfo();
    router.push('/login');
  };

  // ===== 最近创作：从 localStorage 读取真实会话数据 =====
  type SessionLike = {
    id: string | number;
    title?: string;
    lastModified?: number;
    messages?: { role?: string }[];
    drawIoXml?: string;
    pptData?: unknown;
  };
  type SessionWithGroup = SessionLike & { groupId?: string };
  type GroupLike = { id: string; name: string };
  type RecentWork = {
    id: string;
    type: 'drawio' | 'ppt';
    title: string;
    groupName?: string;
    lastModified: number;
  };
  type WorkspaceCard = {
    id: string;
    title: string;
    desc: string;
    icon: React.ReactNode;
    gradient: string;
    shadow: string;
    bgHover: string;
    href: string;
    tags: string[];
    badge?: string;
  };

  const [recentWorks, setRecentWorks] = useState<RecentWork[]>([]);
  // 相对时间在挂载时取一次「现在」，避免在渲染期调用 Date.now（React purity 规则）
  const [nowTs, setNowTs] = useState(0);

  useEffect(() => {
    const readArray = <T,>(key: string): T[] => {
      try {
        const raw = readOwnerScopedItem(key);
        if (!raw) return [];
        const parsed = JSON.parse(raw);
        return Array.isArray(parsed) ? parsed : [];
      } catch {
        return [];
      }
    };
    const hasContent = (s: SessionLike) =>
      !!s && !!s.id && (!!s.messages?.some((m) => m.role === 'user') || !!s.drawIoXml || !!s.pptData);

    // DrawIO：按分组聚合，每组只取该组最近一次对话的最新结果
    const groups = readArray<GroupLike>('drawio_groups');
    const groupNameById = new Map(groups.map((g) => [String(g.id), g.name]));
    const latestByGroup = new Map<string, RecentWork>();
    const drawioSessions = filterDeletedSessions('drawio', readArray<SessionWithGroup>('drawio_sessions'));
    drawioSessions.filter(hasContent).forEach((s) => {
      const groupId = s.groupId || 'default-group';
      const work: RecentWork = {
        id: String(s.id),
        type: 'drawio',
        title: s.title || '',
        groupName: groupNameById.get(groupId) || '默认分组',
        lastModified: s.lastModified || 0,
      };
      const existing = latestByGroup.get(groupId);
      if (!existing || work.lastModified > existing.lastModified) {
        latestByGroup.set(groupId, work);
      }
    });

    // PPT：暂无分组概念，取最近两条
    const pptWorks = filterDeletedSessions('ppt', readArray<SessionLike>('ppt_sessions'))
      .filter(hasContent)
      .map<RecentWork>((s) => ({
        id: String(s.id),
        type: 'ppt',
        title: s.title || '',
        lastModified: s.lastModified || 0,
      }));

    const all = [...latestByGroup.values(), ...pptWorks]
      .sort((a, b) => b.lastModified - a.lastModified)
      .slice(0, 4);
    // 最近创作与「当前时间」都来自浏览器存储/时钟，只能在挂载后读取一次
    // eslint-disable-next-line react-hooks/set-state-in-effect
    setRecentWorks(all);
    // eslint-disable-next-line react-hooks/set-state-in-effect
    setNowTs(Date.now());
  }, []);

  const formatRelativeTime = (ts: number, now: number) => {
    if (!ts || !now) return '';
    const diffMinutes = Math.floor((now - ts) / 60000);
    if (diffMinutes < 1) return '刚刚';
    if (diffMinutes < 60) return `${diffMinutes} 分钟前`;
    const hours = Math.floor(diffMinutes / 60);
    if (hours < 24) return `${hours} 小时前`;
    const days = Math.floor(hours / 24);
    if (days === 1) return '昨天';
    if (days < 7) return `${days} 天前`;
    return new Date(ts).toLocaleDateString();
  };

  const recentWorkMeta: Record<RecentWork['type'], { label: string; bg: string; iconColor: string; icon: React.ReactNode }> = {
    drawio: {
      label: 'Draw.io',
      bg: 'bg-gradient-to-br from-blue-500/20 to-purple-500/20',
      iconColor: 'text-blue-400',
      icon: (
        <svg className="w-8 h-8" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="1.5" d="M19 11H5m14 0a2 2 0 012 2v6a2 2 0 01-2 2H5a2 2 0 01-2-2v-6a2 2 0 012-2m14 0V9a2 2 0 00-2-2M5 11V9a2 2 0 012-2m0 0V5a2 2 0 012-2h6a2 2 0 012 2v2M7 7h10" />
        </svg>
      ),
    },
    ppt: {
      label: 'PPT',
      bg: 'bg-gradient-to-br from-orange-500/20 to-red-500/20',
      iconColor: 'text-orange-400',
      icon: (
        <svg className="w-8 h-8" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="1.5" d="M7 12l3-3 3 3 4-4M8 21l4-4 4 4M3 4h18M4 4h16v12a1 1 0 01-1 1H5a1 1 0 01-1-1V4z" />
        </svg>
      ),
    },
  };

  const recentWorkTitle = (work: RecentWork) => {
    if (work.title === 'New Chat' || !work.title) return '未命名绘图';
    if (work.title === 'New PPT') return '未命名演示';
    return work.title;
  };

  const workspaces: WorkspaceCard[] = [
    {
      id: 'drawio',
      title: 'Draw.io 绘图',
      desc: 'AI + Draw.io，交互式对话完成流程图、架构图、UML 等绘制',
      icon: (
        <svg xmlns="http://www.w3.org/2000/svg" width="36" height="36" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round">
          <rect x="3" y="3" width="18" height="18" rx="2" ry="2"></rect>
          <line x1="3" y1="9" x2="21" y2="9"></line>
          <line x1="9" y1="21" x2="9" y2="9"></line>
        </svg>
      ),
      gradient: 'from-emerald-500 to-teal-600',
      shadow: 'shadow-emerald-200',
      bgHover: 'hover:border-emerald-300',
      href: '/drawio',
      tags: ['流程图', '架构图', 'UML', '时序图'],
    },
  ];

  return (
    <div className="min-h-screen flex flex-col theme-bg-gradient">
      {/* Header */}
      <header className="h-16 px-8 flex items-center justify-between border-b border-[rgba(255,255,255,0.08)] shrink-0">
        <div className="flex items-center gap-3">
          <div className="w-10 h-10 rounded-[12px] grid place-items-center bg-gradient-to-br from-[#62f6c7] to-[#5aa9ff] shadow-[0_8px_20px_rgba(0,0,0,0.3)] text-[rgba(7,10,18,0.92)] font-extrabold text-base">
            AI
          </div>
          <div>
            <h1 className="text-base font-bold text-[rgba(255,255,255,0.92)] tracking-tight">AI 智能体工作台</h1>
            <p className="text-[10px] text-[rgba(255,255,255,0.5)]">选择工具，开始创作</p>
          </div>
        </div>

        <div className="flex items-center gap-3">
          {/*<a*/}
          {/*  href="https://bugstack.cn/md/project/ai-agent-scaffold/ai-agent-scaffold.html"*/}
          {/*  target="_blank"*/}
          {/*  rel="noopener noreferrer"*/}
          {/*  className="flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium text-[rgba(255,255,255,0.6)] hover:text-white bg-[rgba(255,255,255,0.06)] hover:bg-[rgba(255,255,255,0.1)] rounded-lg transition-colors border border-[rgba(255,255,255,0.1)] hover:border-[rgba(255,255,255,0.2)]"*/}
          {/*>*/}
          {/*  <svg xmlns="http://www.w3.org/2000/svg" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><path d="M2 3h6a4 4 0 0 1 4 4v14a3 3 0 0 0-3-3H2z"/><path d="M22 3h-6a4 4 0 0 0-4 4v14a3 3 0 0 1 3-3h7z"/></svg>*/}
          {/*  课程&源码*/}
          {/*</a>*/}
          <div className="flex items-center gap-2 px-3 py-1.5 bg-[rgba(255,255,255,0.06)] rounded-full border border-[rgba(255,255,255,0.1)]">
            <div className="w-2 h-2 rounded-full bg-green-500 shadow-[0_0_8px_rgba(34,197,94,0.4)]"></div>
            <span className="text-xs font-medium text-[rgba(255,255,255,0.7)]">{currentUser}</span>
          </div>
          <button
            onClick={handleLogout}
            className="px-3 py-1.5 text-xs text-[rgba(255,255,255,0.5)] hover:text-[#ff5a7a] hover:bg-[rgba(255,90,122,0.1)] rounded-lg transition-colors border border-transparent hover:border-[rgba(255,90,122,0.2)]"
          >
            退出登录
          </button>
        </div>
      </header>

      {/* Main Content */}
      <main className="flex-1 flex flex-col items-center justify-center px-8 py-12">
        <div className="max-w-4xl w-full">
          {/* Title */}
          <div className="text-center mb-12">
            <h2 className="text-3xl font-bold text-[rgba(255,255,255,0.92)] mb-3">选择工作模式</h2>
            <p className="text-[rgba(255,255,255,0.5)] text-sm max-w-md mx-auto">
              选择你想使用的 AI 绘图工具，进入对应的工作区域
            </p>
          </div>

          {/* Workspace Cards */}
          <div className={`grid grid-cols-1 gap-6 ${workspaces.length > 1 ? 'md:grid-cols-2' : 'max-w-md mx-auto'}`}>
            {workspaces.map((ws) => (
              <button
                key={ws.id}
                onClick={() => router.push(ws.href)}
                className={`
                  group relative text-left p-6 rounded-2xl border border-[rgba(255,255,255,0.1)] 
                  bg-gradient-to-br from-[rgba(255,255,255,0.06)] to-[rgba(255,255,255,0.02)]
                  hover:from-[rgba(255,255,255,0.1)] hover:to-[rgba(255,255,255,0.04)]
                  ${ws.bgHover} hover:shadow-xl ${ws.shadow}
                  transition-all duration-300 cursor-pointer
                `}
              >
                {/* Badge */}
                {ws.badge && (
                  <span className="absolute top-4 right-4 px-2 py-0.5 text-[10px] font-bold bg-gradient-to-r from-amber-400 to-orange-500 text-white rounded-full shadow-sm">
                    {ws.badge}
                  </span>
                )}

                {/* Icon */}
                <div className={`w-14 h-14 rounded-xl bg-gradient-to-br ${ws.gradient} flex items-center justify-center text-white shadow-lg ${ws.shadow} mb-5 group-hover:scale-110 transition-transform duration-300`}>
                  {ws.icon}
                </div>

                {/* Title & Desc */}
                <h3 className="text-xl font-bold text-[rgba(255,255,255,0.92)] mb-2 group-hover:text-white transition-colors">
                  {ws.title}
                </h3>
                <p className="text-sm text-[rgba(255,255,255,0.5)] leading-relaxed mb-4">
                  {ws.desc}
                </p>

                {/* Tags */}
                <div className="flex flex-wrap gap-2">
                  {ws.tags.map((tag) => (
                    <span
                      key={tag}
                      className="px-2 py-0.5 text-[11px] rounded-md bg-[rgba(255,255,255,0.06)] text-[rgba(255,255,255,0.5)] border border-[rgba(255,255,255,0.08)]"
                    >
                      {tag}
                    </span>
                  ))}
                </div>

                {/* Arrow */}
                <div className="absolute bottom-6 right-6 opacity-0 group-hover:opacity-100 transition-all duration-300 translate-x-0 group-hover:translate-x-1">
                  <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className="text-[rgba(255,255,255,0.4)]">
                    <line x1="5" y1="12" x2="19" y2="12"></line>
                    <polyline points="12 5 19 12 12 19"></polyline>
                  </svg>
                </div>
              </button>
            ))}
          </div>

          {/* History Works */}
          <div className="mt-16">
            <div className="flex items-center justify-between mb-6">
              <h2 className="text-xl font-bold text-[rgba(255,255,255,0.92)]">最近创作</h2>
            </div>

            {recentWorks.length === 0 ? (
              <div className="rounded-xl border border-dashed border-[rgba(255,255,255,0.15)] bg-[rgba(255,255,255,0.02)] p-10 flex flex-col items-center justify-center gap-3">
                <svg className="w-10 h-10 text-[rgba(255,255,255,0.2)]" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="1.5" d="M12 6.253v13m0-13C10.832 5.477 9.246 5 7.5 5S4.168 5.477 3 6.253v13C4.168 18.477 5.754 18 7.5 18s3.332.477 4.5 1.253m0-13C13.168 5.477 14.754 5 16.5 5c1.747 0 3.332.477 4.5 1.253v13C19.832 18.477 18.247 18 16.5 18c-1.746 0-3.332.477-4.5 1.253" />
                </svg>
                <p className="text-sm text-[rgba(255,255,255,0.5)]">暂无创作记录</p>
                <p className="text-xs text-[rgba(255,255,255,0.35)]">从上方选择一个工具，开始你的第一幅作品吧</p>
              </div>
            ) : (
              <div className="grid grid-cols-2 md:grid-cols-4 gap-4">
                {recentWorks.map((work) => {
                  const meta = recentWorkMeta[work.type];
                  return (
                    <div
                      key={`${work.type}-${work.id}`}
                      onClick={() => {
                        // 恢复目标会话 id 走 sessionStorage 传递，不进 URL：
                        // 避免 /drawio?id=xxx 留在浏览器历史，后退时误恢复旧会话画布
                        try { sessionStorage.setItem('ai_agent_restore_session_id', String(work.id)); } catch {}
                        router.push(`/${work.type}`);
                      }}
                      className="group cursor-pointer rounded-xl border border-[rgba(255,255,255,0.08)] bg-[rgba(255,255,255,0.02)] hover:bg-[rgba(255,255,255,0.05)] hover:border-[rgba(255,255,255,0.2)] transition-all overflow-hidden"
                    >
                      {/* Thumbnail area */}
                      <div className={`h-32 ${meta.bg} flex items-center justify-center border-b border-[rgba(255,255,255,0.05)] relative`}>
                        <div className={`${meta.iconColor} group-hover:scale-110 transition-transform duration-500`}>
                          {meta.icon}
                        </div>
                        {/* Type badge */}
                        <span className="absolute top-2 left-2 px-1.5 py-0.5 text-[10px] font-semibold rounded bg-black/30 backdrop-blur-sm text-[rgba(255,255,255,0.7)]">
                          {meta.label}
                        </span>
                        {/* Hover Overlay */}
                        <div className="absolute inset-0 bg-black/40 opacity-0 group-hover:opacity-100 transition-opacity flex items-center justify-center">
                          <span className="px-3 py-1.5 bg-white/20 backdrop-blur-md rounded-lg text-xs font-medium text-white shadow-lg">
                            继续编辑
                          </span>
                        </div>
                      </div>

                      {/* Info area */}
                      <div className="p-4">
                        <h4 className="text-sm font-medium text-[rgba(255,255,255,0.9)] mb-1 truncate group-hover:text-blue-400 transition-colors">
                          {recentWorkTitle(work)}
                        </h4>
                        <div className="flex items-center justify-between gap-2 mt-2">
                          <span className="text-[10px] px-1.5 py-0.5 rounded bg-[rgba(255,255,255,0.1)] text-[rgba(255,255,255,0.6)] truncate">
                            {work.groupName ? `${work.groupName} · ${meta.label}` : meta.label}
                          </span>
                          <span className="text-[10px] shrink-0 text-[rgba(255,255,255,0.4)]">
                            {formatRelativeTime(work.lastModified, nowTs)}
                          </span>
                        </div>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </div>

          {/* Footer hint */}
          <p className="text-center text-[11px] text-[rgba(255,255,255,0.3)] mt-16">
            AI Agent Scaffold · @阿申 · 更多工具持续接入中…
          </p>
        </div>
      </main>
    </div>
  );
}

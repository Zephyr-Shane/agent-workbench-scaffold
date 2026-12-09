package cn.szenith.ai.infrastructure.adapter.session;

import cn.szenith.ai.infrastructure.dao.IAdkEventDao;
import cn.szenith.ai.infrastructure.dao.IAdkSessionDao;
import cn.szenith.ai.infrastructure.dao.po.AdkEventPO;
import cn.szenith.ai.infrastructure.dao.po.AdkSessionPO;
import com.fasterxml.jackson.core.type.TypeReference;
import com.google.adk.JsonBaseModel;
import com.google.adk.events.Event;
import com.google.adk.sessions.BaseSessionService;
import com.google.adk.sessions.GetSessionConfig;
import com.google.adk.sessions.ListEventsResponse;
import com.google.adk.sessions.ListSessionsResponse;
import com.google.adk.sessions.Session;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.core.Single;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * ADK SessionService 的 MySQL 持久化实现（短期记忆落盘）。
 * 官方 Java 版未提供 DatabaseSessionService，按 BaseSessionService 契约自研：
 * Session 元数据+状态存 adk_sessions，完整事件流（文本/工具调用/工具结果）以 Event JSON 存 adk_events。
 * <p>
 * 可靠性设计（write-through + 内存兜底）：
 * - DB 可用：内存持有会话对象，final 事件异步落库；重启后 getSession 从 DB 恢复上下文
 * - DB 不可用：落库失败仅记日志，自动退化为纯内存（InMemory 等价行为），对话与装配不中断
 * - partial（流式中间 token）事件不落库，仅落 final 事件，与 InMemory 行为一致
 */
@Slf4j
public class MySQLSessionService implements BaseSessionService {

    private final IAdkSessionDao sessionDao;
    private final IAdkEventDao eventDao;

    /** 内存兜底缓存：key = appName|userId|sessionId，持有会话对象引用（appendEvent 原地追加事件） */
    private final ConcurrentMap<String, Session> memorySessions = new ConcurrentHashMap<>();

    public MySQLSessionService(IAdkSessionDao sessionDao, IAdkEventDao eventDao) {
        this.sessionDao = sessionDao;
        this.eventDao = eventDao;
    }

    private static String key(String appName, String userId, String sessionId) {
        return appName + "|" + userId + "|" + sessionId;
    }

    @Override
    public Single<Session> createSession(
            String appName, String userId,
            @Nullable ConcurrentMap<String, Object> state, @Nullable String sessionId) {
        Objects.requireNonNull(appName);
        Objects.requireNonNull(userId);

        String resolvedId = Optional.ofNullable(sessionId)
                .map(String::trim).filter(s -> !s.isEmpty())
                .orElseGet(() -> UUID.randomUUID().toString());

        long now = System.currentTimeMillis();
        ConcurrentMap<String, Object> initialState =
                (state == null) ? new ConcurrentHashMap<>() : new ConcurrentHashMap<>(state);

        Session session = Session.builder(resolvedId)
                .appName(appName).userId(userId)
                .state(initialState)
                .lastUpdateTime(Instant.ofEpochMilli(now))
                .build();

        // 重复 id REPLACE 语义（与 InMemorySessionService 默认一致）：内存覆盖 + 清 DB 旧事件
        memorySessions.put(key(appName, userId, resolvedId), session);
        try {
            sessionDao.upsert(AdkSessionPO.builder()
                    .id(resolvedId).appName(appName).userId(userId)
                    .stateJson(toJson(initialState))
                    .createdAt(now).lastUpdateTime(now)
                    .build());
            eventDao.deleteBySessionId(resolvedId);
        } catch (Exception e) {
            log.error("ADK createSession 落库失败 sessionId:{}", resolvedId, e);
        }

        return Single.just(session);
    }

    @Override
    public Maybe<Session> getSession(
            String appName, String userId, String sessionId, Optional<GetSessionConfig> configOpt) {
        Objects.requireNonNull(appName);
        Objects.requireNonNull(userId);
        Objects.requireNonNull(sessionId);
        Objects.requireNonNull(configOpt);

        String cacheKey = key(appName, userId, sessionId);
        Session cached = memorySessions.get(cacheKey);
        if (cached != null) {
            GetSessionConfig config = configOpt.orElseGet(() -> GetSessionConfig.builder().build());
            // 无过滤条件时直接返回内存对象（保持引用一致，appendEvent 原地追加事件）
            if (!config.numRecentEvents().isPresent() && !config.afterTimestamp().isPresent()) {
                return Maybe.just(cached);
            }
            return Maybe.just(applyConfig(cached, config));
        }

        // 内存未命中（如进程重启后）：从 DB 恢复上下文
        return Maybe.fromCallable(() -> {
            AdkSessionPO po;
            try {
                po = sessionDao.findById(sessionId, appName, userId);
            } catch (Exception e) {
                log.error("ADK getSession 查询失败 sessionId:{}", sessionId, e);
                return null;
            }
            if (po == null) return null;

            List<Event> events = loadEvents(sessionId);
            Session restored = Session.builder(sessionId)
                    .appName(appName).userId(userId)
                    .events(events)
                    .lastUpdateTime(Instant.ofEpochMilli(po.getLastUpdateTime()))
                    .build();
            Map<String, Object> state = fromJson(po.getStateJson());
            if (state != null) {
                restored.state().putAll(state);
            }

            GetSessionConfig config = configOpt.orElseGet(() -> GetSessionConfig.builder().build());
            Session result = (!config.numRecentEvents().isPresent() && !config.afterTimestamp().isPresent())
                    ? restored : applyConfig(restored, config);

            memorySessions.putIfAbsent(cacheKey, restored);
            log.info("ADK 会话已从 MySQL 恢复上下文 sessionId:{} events:{}", sessionId, events.size());
            return result;
        });
    }

    @Override
    public Single<ListSessionsResponse> listSessions(String appName, String userId) {
        Objects.requireNonNull(appName);
        Objects.requireNonNull(userId);

        return Single.fromCallable(() -> {
            // 内存 + DB 合并去重（DB 不可用时退化为纯内存列表）
            Map<String, Session> merged = new LinkedHashMap<>();
            try {
                for (AdkSessionPO po : sessionDao.listByAppAndUser(appName, userId)) {
                    merged.put(po.getId(), Session.builder(po.getId())
                            .appName(appName).userId(userId)
                            .lastUpdateTime(Instant.ofEpochMilli(po.getLastUpdateTime()))
                            .build());
                }
            } catch (Exception e) {
                log.error("ADK listSessions DB 查询失败 appName:{} userId:{}", appName, userId, e);
            }
            memorySessions.forEach((cacheKey, session) -> {
                if (cacheKey.startsWith(appName + "|" + userId + "|") && !merged.containsKey(session.id())) {
                    merged.put(session.id(), Session.builder(session.id())
                            .appName(appName).userId(userId)
                            .lastUpdateTime(session.lastUpdateTime())
                            .build());
                }
            });
            return ListSessionsResponse.builder().sessions(new ArrayList<>(merged.values())).build();
        });
    }

    @Override
    public Completable deleteSession(String appName, String userId, String sessionId) {
        Objects.requireNonNull(appName);
        Objects.requireNonNull(userId);
        Objects.requireNonNull(sessionId);

        return Completable.fromAction(() -> {
            memorySessions.remove(key(appName, userId, sessionId));
            try {
                eventDao.deleteBySessionId(sessionId);
                sessionDao.deleteById(sessionId, appName, userId);
            } catch (Exception e) {
                log.error("ADK deleteSession 失败 sessionId:{}", sessionId, e);
            }
        });
    }

    @Override
    public Single<ListEventsResponse> listEvents(String appName, String userId, String sessionId) {
        Objects.requireNonNull(appName);
        Objects.requireNonNull(userId);
        Objects.requireNonNull(sessionId);

        return Single.fromCallable(() -> {
            Session cached = memorySessions.get(key(appName, userId, sessionId));
            if (cached != null) {
                return ListEventsResponse.builder().events(new ArrayList<>(cached.events())).build();
            }
            return ListEventsResponse.builder().events(loadEvents(sessionId)).build();
        });
    }

    /**
     * 覆写默认实现：在内存变更（partial 跳过 / stateDelta 合并 / addEvent）之后追加落库。
     * 落库失败仅记日志，不阻断对话流。
     */
    @Override
    public Single<Event> appendEvent(Session session, Event event) {
        return BaseSessionService.super.appendEvent(session, event)
                .map(e -> {
                    if (!e.partial().orElse(false)) {
                        persistEvent(session, e);
                    }
                    return e;
                });
    }

    private void persistEvent(Session session, Event event) {
        try {
            long ts = event.timestamp() > 0 ? event.timestamp() : System.currentTimeMillis();
            eventDao.insert(AdkEventPO.builder()
                    .sessionId(session.id())
                    .eventId(event.id())
                    .invocationId(event.invocationId())
                    .author(event.author())
                    .timestamp(ts)
                    .eventJson(JsonBaseModel.toJsonString(event))
                    .build());
            long now = System.currentTimeMillis();
            session.lastUpdateTime(Instant.ofEpochMilli(now));
            sessionDao.updateLastUpdateTime(session.id(), now);
        } catch (Exception e) {
            log.error("ADK appendEvent 落库失败 sessionId:{} eventId:{}", session.id(), event.id(), e);
        }
    }

    private List<Event> loadEvents(String sessionId) {
        List<Event> events = new ArrayList<>();
        try {
            for (AdkEventPO po : eventDao.listBySessionId(sessionId)) {
                events.add(JsonBaseModel.fromJsonString(po.getEventJson(), Event.class));
            }
        } catch (Exception e) {
            log.error("ADK 事件加载失败 sessionId:{}", sessionId, e);
        }
        return events;
    }

    private Session applyConfig(Session source, GetSessionConfig config) {
        List<Event> events = new ArrayList<>(source.events());
        config.numRecentEvents().ifPresent(num -> {
            if (events.size() > num) {
                events.subList(0, events.size() - num).clear();
            }
        });
        config.afterTimestamp().ifPresent(threshold ->
                events.removeIf(ev -> ev.timestamp() < threshold.toEpochMilli()));
        return Session.builder(source.id())
                .appName(source.appName()).userId(source.userId())
                .state(source.state())
                .events(events)
                .lastUpdateTime(source.lastUpdateTime())
                .build();
    }

    private String toJson(Map<String, Object> state) {
        try {
            return JsonBaseModel.toJsonString(state);
        } catch (Exception e) {
            log.warn("ADK state 序列化失败", e);
            return "{}";
        }
    }

    private Map<String, Object> fromJson(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            return JsonBaseModel.getMapper().readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.warn("ADK state 反序列化失败", e);
            return null;
        }
    }

}

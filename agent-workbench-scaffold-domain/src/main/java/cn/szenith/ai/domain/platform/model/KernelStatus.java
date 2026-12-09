package cn.szenith.ai.domain.platform.model;

/**
 * 状态常量。P2 使用字符串存储，便于数据库演进与跨语言。
 */
public final class KernelStatus {

    private KernelStatus() {
    }

    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";

    public static final String RUNNING = "RUNNING";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";

    public static final String READY = "READY";

    public static final String EVENT_RUN_STARTED = "run.started";
    public static final String EVENT_TEXT_DELTA = "text.delta";
    public static final String EVENT_TEXT_THOUGHT = "text.thought";
    public static final String EVENT_TOOL_CALL = "tool.call";
    public static final String EVENT_TOOL_RESULT = "tool.result";
    public static final String EVENT_STATE_DELTA = "state.delta";
    public static final String EVENT_AGENT_TRANSFER = "agent.transfer";
    public static final String EVENT_USAGE = "usage";
    public static final String EVENT_RUNTIME_ERROR = "runtime.error";
    public static final String EVENT_ARTIFACT_CREATED = "artifact.created";
    public static final String EVENT_RUN_COMPLETED = "run.completed";
    public static final String EVENT_RUN_FAILED = "run.failed";
    public static final String EVENT_RUN_CANCELLED = "run.cancelled";
}

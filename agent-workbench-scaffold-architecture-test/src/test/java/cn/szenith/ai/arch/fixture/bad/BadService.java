package cn.szenith.ai.arch.fixture.bad;

/**
 * 故意违规的测试夹具：会被 good 包依赖，用于验证 ArchUnit 能捕获依赖。
 */
public class BadService {

    public String name() {
        return "bad";
    }
}

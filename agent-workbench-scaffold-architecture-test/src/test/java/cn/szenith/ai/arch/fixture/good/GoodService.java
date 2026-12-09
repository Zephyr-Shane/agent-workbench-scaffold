package cn.szenith.ai.arch.fixture.good;

import cn.szenith.ai.arch.fixture.bad.BadService;

/**
 * 故意违规的测试夹具：依赖了 bad 包，用于验证规则会失败。
 */
public class GoodService {

    private final BadService badService = new BadService();

    public String name() {
        return badService.name();
    }
}

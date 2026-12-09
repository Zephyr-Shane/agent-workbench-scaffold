package cn.szenith.ai.arch;

/**
 * ArchUnit 架构规则模块。
 *
 * <p>该模块只包含测试与规则定义，不产出业务代码。
 * 规则与执行计划中的不变量（INV-01 ~ INV-08）一一对应。</p>
 *
 * <p>启用节奏：</p>
 * <ul>
 *   <li>P0：验证 ArchUnit 本身可用（fixture 故意违规能被捕获）</li>
 *   <li>P3：启用 trigger 不得依赖 infrastructure</li>
 *   <li>P5：启用 domain 不得依赖 ADK、packs 不得互相依赖</li>
 * </ul>
 */
public final class ArchitectureTestModule {

    public static final String[] PLANNED_RULES = {
            "INV-01: cn.szenith.ai.domain.. 不得依赖 com.google.adk..",
            "INV-03: 业务 Repository 查询必须带 workspace_id",
            "INV-08: cn.szenith.ai.domain.. 不得依赖具体场景包",
            "触发器层不得直接依赖 infrastructure 实现",
            "场景包之间不得互相依赖"
    };

    private ArchitectureTestModule() {
    }
}

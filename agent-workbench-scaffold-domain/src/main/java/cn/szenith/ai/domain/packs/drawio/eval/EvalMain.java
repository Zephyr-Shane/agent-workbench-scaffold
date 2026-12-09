package cn.szenith.ai.domain.packs.drawio.eval;

/**
 * 评测命令行入口。可在 CI 或本地直接运行：
 *
 * <pre>
 * mvn -q -pl agent-workbench-scaffold-domain \
 *   exec:java -Dexec.mainClass=cn.szenith.ai.domain.packs.drawio.eval.EvalMain
 * </pre>
 *
 * <p>退出码：全部通过 0；有失败 1。方便 CI 直接判定。</p>
 */
public final class EvalMain {

    private EvalMain() {
    }

    public static void main(String[] args) {
        EvalResult result = new EvalRunner().run(new EvalCaseLoader().load());
        System.out.println(result.report());
        if (result.passed() < result.total()) {
            System.exit(1);
        }
    }
}

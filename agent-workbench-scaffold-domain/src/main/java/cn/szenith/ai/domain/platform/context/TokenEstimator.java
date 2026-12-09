package cn.szenith.ai.domain.platform.context;

/**
 * 粗略 token 估算。
 *
 * <p>平台不绑定某个模型的 tokenizer，因此用可替换的估算器：默认按
 * 「CJK 1 字 ≈ 1 token，其余 4 字符 ≈ 1 token」估算，偏保守。</p>
 */
@FunctionalInterface
public interface TokenEstimator {

    int estimate(String text);

    /**
     * 默认估算器。对空文本返回 0。
     */
    static TokenEstimator heuristic() {
        return text -> {
            if (text == null || text.isEmpty()) {
                return 0;
            }
            int cjk = 0;
            int other = 0;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (isCjk(c)) {
                    cjk++;
                } else {
                    other++;
                }
            }
            return cjk + (int) Math.ceil(other / 4.0);
        };
    }

    static boolean isCjk(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF)      // 基本汉字
                || (c >= 0x3000 && c <= 0x303F)  // CJK 标点
                || (c >= 0xFF00 && c <= 0xFFEF)  // 全角
                || (c >= 0x3040 && c <= 0x30FF); // 日文假名
    }
}

package cn.szenith.ai.domain.packs.drawio.eval;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * 从 classpath 加载评测集。评测集随 pack 发布（{@code packs/drawio/eval/cases.json}）。
 */
public class EvalCaseLoader {

    private static final ObjectMapper JSON = new ObjectMapper();
    public static final String DEFAULT_RESOURCE = "packs/drawio/eval/cases.json";

    public List<EvalCase> load() {
        return load(DEFAULT_RESOURCE);
    }

    public List<EvalCase> load(String resource) {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("找不到评测集: " + resource);
            }
            return JSON.readValue(in, new TypeReference<List<EvalCase>>() {
            });
        } catch (IOException e) {
            throw new IllegalStateException("读取评测集失败: " + resource, e);
        }
    }
}

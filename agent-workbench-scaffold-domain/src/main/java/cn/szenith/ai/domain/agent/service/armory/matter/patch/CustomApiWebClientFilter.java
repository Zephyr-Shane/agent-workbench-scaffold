package cn.szenith.ai.domain.agent.service.armory.matter.patch;

import cn.szenith.ai.domain.agent.service.security.CustomModelUrlPolicy;
import cn.szenith.ai.domain.agent.service.security.LogMasker;
import cn.szenith.ai.domain.agent.service.security.SafeUrlValidator;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import reactor.core.publisher.Mono;

import java.net.URI;

public class CustomApiWebClientFilter implements ExchangeFilterFunction {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CustomApiWebClientFilter.class);

    private final CustomModelUrlPolicy urlPolicy;

    public CustomApiWebClientFilter(CustomModelUrlPolicy urlPolicy) {
        this.urlPolicy = urlPolicy;
    }

    @Override
    public Mono<ClientResponse> filter(ClientRequest request, ExchangeFunction next) {
        String rawBaseUrl = request.headers().getFirst("X-Custom-Base-Url");
        String customApiKey = request.headers().getFirst("X-Custom-Api-Key");
        String rawCompletionsPath = request.headers().getFirst("X-Custom-Completions-Path");

        // 先校验，失败直接返回错误；绝不携带非法地址继续请求
        final URI customBaseUri;
        final String customCompletionsPath;
        try {
            customBaseUri = SafeUrlValidator.validateBaseUrl(rawBaseUrl, urlPolicy);
            customCompletionsPath = SafeUrlValidator.normalizeCompletionsPath(rawCompletionsPath);
        } catch (IllegalArgumentException e) {
            log.warn("[CustomApiWebClientFilter] rejected custom model url: {}", e.getMessage());
            return Mono.error(e);
        }

        log.info("[CustomApiWebClientFilter] original URL={}, customBaseUrl={}, apiKey={}, completionsPath={}",
                request.url(), customBaseUri, LogMasker.maskSecret(customApiKey), customCompletionsPath);

        if (customBaseUri != null || customApiKey != null) {
            ClientRequest.Builder builder = ClientRequest.from(request);

            if (customBaseUri != null) {
                try {
                    URI originalUri = request.url();
                    URI customUri = customBaseUri;
                    String customPath = customUri.getPath() == null ? "" : customUri.getPath();
                    String path = originalUri.getPath();

                    if (customCompletionsPath != null && !customCompletionsPath.isEmpty()) {
                        if (path.endsWith("/chat/completions")) {
                            path = customCompletionsPath;
                        } else if (path.endsWith("/embeddings")) {
                            if (customPath.endsWith("/v1") && path.startsWith("/v1")) {
                                customPath = customPath.substring(0, customPath.length() - 3);
                            }
                        }
                    } else if (customPath.endsWith("/v1") && path.startsWith("/v1")) {
                        customPath = customPath.substring(0, customPath.length() - 3);
                    }

                    String newPath = (customPath + path).replaceAll("//+", "/");
                    URI newUri = new URI(customUri.getScheme(), null, customUri.getHost(), customUri.getPort(),
                            newPath, originalUri.getQuery(), originalUri.getFragment());
                    builder.url(newUri);
                    log.info("[CustomApiWebClientFilter] final URL={}", newUri);
                } catch (Exception e) {
                    log.error("[CustomApiWebClientFilter] Failed to modify URL", e);
                    return Mono.error(new IllegalStateException("无法构造自定义模型地址", e));
                }
            }

            builder.headers(headers -> {
                headers.remove("X-Custom-Base-Url");
                headers.remove("X-Custom-Api-Key");
                headers.remove("X-Custom-Completions-Path");
                if (customApiKey != null && !customApiKey.isEmpty()) {
                    headers.set("Authorization", "Bearer " + customApiKey);
                }
            });

            return next.exchange(builder.build());
        }

        return next.exchange(request);
    }
}

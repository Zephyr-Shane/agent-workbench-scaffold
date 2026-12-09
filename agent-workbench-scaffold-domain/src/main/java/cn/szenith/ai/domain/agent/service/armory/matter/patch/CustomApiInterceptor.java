package cn.szenith.ai.domain.agent.service.armory.matter.patch;

import cn.szenith.ai.domain.agent.service.security.CustomModelUrlPolicy;
import cn.szenith.ai.domain.agent.service.security.LogMasker;
import cn.szenith.ai.domain.agent.service.security.SafeUrlValidator;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.support.HttpRequestWrapper;

import java.io.IOException;
import java.net.URI;

public class CustomApiInterceptor implements ClientHttpRequestInterceptor {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CustomApiInterceptor.class);

    private final CustomModelUrlPolicy urlPolicy;

    public CustomApiInterceptor(CustomModelUrlPolicy urlPolicy) {
        this.urlPolicy = urlPolicy;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
        HttpHeaders headers = request.getHeaders();
        String rawBaseUrl = headers.getFirst("X-Custom-Base-Url");
        String customApiKey = headers.getFirst("X-Custom-Api-Key");
        String rawCompletionsPath = headers.getFirst("X-Custom-Completions-Path");

        // 先校验，失败直接抛错；绝不携带非法地址继续请求
        URI customBaseUri = SafeUrlValidator.validateBaseUrl(rawBaseUrl, urlPolicy);
        String customCompletionsPath = SafeUrlValidator.normalizeCompletionsPath(rawCompletionsPath);

        log.info("[CustomApiInterceptor] original URL={}, customBaseUrl={}, apiKey={}, completionsPath={}",
                request.getURI(), customBaseUri, LogMasker.maskSecret(customApiKey), customCompletionsPath);

        HttpRequest modifiedRequest = request;

        if (customBaseUri != null || customApiKey != null) {
            final URI baseUri = customBaseUri;
            final String completionsPath = customCompletionsPath;

            modifiedRequest = new HttpRequestWrapper(request) {
                @Override
                public URI getURI() {
                    URI originalUri = super.getURI();
                    if (baseUri == null) {
                        return originalUri;
                    }
                    try {
                        String path = originalUri.getPath();
                        String customPath = baseUri.getPath() == null ? "" : baseUri.getPath();

                        if (completionsPath != null && !completionsPath.isEmpty()) {
                            if (path.endsWith("/chat/completions")) {
                                path = completionsPath;
                            } else if (path.endsWith("/embeddings")) {
                                if (customPath.endsWith("/v1") && path.startsWith("/v1")) {
                                    customPath = customPath.substring(0, customPath.length() - 3);
                                }
                            }
                        } else if (customPath.endsWith("/v1") && path.startsWith("/v1")) {
                            customPath = customPath.substring(0, customPath.length() - 3);
                        }

                        String newPath = (customPath + path).replaceAll("//+", "/");
                        URI newUri = new URI(baseUri.getScheme(), null, baseUri.getHost(), baseUri.getPort(),
                                newPath, originalUri.getQuery(), originalUri.getFragment());
                        log.info("[CustomApiInterceptor] modified URL={}", newUri);
                        return newUri;
                    } catch (Exception e) {
                        log.error("[CustomApiInterceptor] Failed to modify URL", e);
                        throw new IllegalStateException("无法构造自定义模型地址", e);
                    }
                }

                @Override
                public HttpHeaders getHeaders() {
                    HttpHeaders modifiedHeaders = new HttpHeaders();
                    modifiedHeaders.putAll(super.getHeaders());
                    modifiedHeaders.remove("X-Custom-Base-Url");
                    modifiedHeaders.remove("X-Custom-Api-Key");
                    modifiedHeaders.remove("X-Custom-Completions-Path");
                    if (customApiKey != null && !customApiKey.isEmpty()) {
                        modifiedHeaders.set("Authorization", "Bearer " + customApiKey);
                    }
                    return modifiedHeaders;
                }
            };
        }

        return execution.execute(modifiedRequest, body);
    }
}

package cn.szenith.ai.config.logging;

import ch.qos.logback.classic.pattern.ClassicConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

import java.util.regex.Pattern;

/**
 * 日志脱敏转换器：在日志落盘/输出前统一替换密钥、Token、密码。
 *
 * <p>使用方式见 {@code logback-spring.xml}：将 {@code %m} 换为 {@code %maskedMsg}。</p>
 */
public class MaskingMessageConverter extends ClassicConverter {

    private static final Pattern MODEL_KEY = Pattern.compile("sk-[A-Za-z0-9_-]{6,}");
    private static final Pattern API_KEY = Pattern.compile("(?i)(api[_-]?key=)[^&\\s\"']+");
    private static final Pattern BEARER = Pattern.compile("(?i)(Bearer\\s+)[A-Za-z0-9._\\-]+");
    private static final Pattern PASSWORD = Pattern.compile("(?i)(password=)[^&\\s\"']+");

    @Override
    public String convert(ILoggingEvent event) {
        return mask(event.getFormattedMessage());
    }

    public static String mask(String message) {
        if (message == null || message.isEmpty()) {
            return message;
        }
        String masked = MODEL_KEY.matcher(message).replaceAll("sk-***");
        masked = API_KEY.matcher(masked).replaceAll("$1***");
        masked = BEARER.matcher(masked).replaceAll("$1***");
        masked = PASSWORD.matcher(masked).replaceAll("$1***");
        return masked;
    }
}

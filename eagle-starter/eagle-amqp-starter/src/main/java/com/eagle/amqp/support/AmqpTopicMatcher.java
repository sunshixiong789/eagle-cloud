package com.eagle.amqp.support;

/**
 * AMQP Topic Exchange 路由键匹配器。
 *
 * <p>按 AMQP 0-9-1 Topic 规范逐段匹配（以 {@code .} 分隔）：
 * <ul>
 *   <li>{@code *} 匹配恰好一个词</li>
 *   <li>{@code #} 匹配零个或多个词</li>
 *   <li>其余字面量按精确字符串匹配</li>
 * </ul>
 *
 * @author eagle
 */
public final class AmqpTopicMatcher {

    private AmqpTopicMatcher() {
    }

    /**
     * 判断订阅模式 {@code pattern} 是否匹配发布端 {@code routingKey}。
     *
     * @param pattern    消费者绑定模式（如 {@code #}、{@code account.*}、{@code account.registered}）
     * @param routingKey 发布的路由键
     * @return {@code true} 表示匹配
     */
    public static boolean matches(String pattern, String routingKey) {
        if ("#".equals(pattern)) {
            return true;
        }
        String[] patternTokens = splitTokens(pattern);
        String[] keyTokens = splitTokens(routingKey);
        return matchTokens(patternTokens, 0, keyTokens, 0);
    }

    private static String[] splitTokens(String value) {
        if (value.isEmpty()) {
            return new String[0];
        }
        return value.split("\\.", -1);
    }

    private static boolean matchTokens(String[] pattern, int pi, String[] key, int ki) {
        while (pi < pattern.length) {
            String token = pattern[pi];
            if ("#".equals(token)) {
                // 连续 # 等价于单个 #
                while (pi + 1 < pattern.length && "#".equals(pattern[pi + 1])) {
                    pi++;
                }
                if (pi == pattern.length - 1) {
                    return true;
                }
                for (int nextKi = ki; nextKi <= key.length; nextKi++) {
                    if (matchTokens(pattern, pi + 1, key, nextKi)) {
                        return true;
                    }
                }
                return false;
            }
            if (ki >= key.length) {
                return false;
            }
            if (!"*".equals(token) && !token.equals(key[ki])) {
                return false;
            }
            pi++;
            ki++;
        }
        return ki == key.length;
    }
}

package com.eagle.auth;

import com.eagle.common.arch.AbstractLayeredArchitectureTest;
import org.junit.jupiter.api.DisplayName;

/**
 * DDD 分层约束验证（ArchUnit）—— auth-service 侧。
 *
 * <p><strong>运行</strong>
 * <pre>./gradlew :eagle-services:eagle-auth-service:test --tests "*LayeredArchitectureTest"</pre>
 */
@DisplayName("DDD 分层约束验证")
class LayeredArchitectureTest extends AbstractLayeredArchitectureTest {

    LayeredArchitectureTest() {
        super("com.eagle.auth");
    }
}

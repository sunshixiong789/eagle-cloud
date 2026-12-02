package com.eagle.system;

import com.eagle.common.arch.AbstractLayeredArchitectureTest;
import org.junit.jupiter.api.DisplayName;

/**
 * DDD 分层约束验证（ArchUnit）—— system-service 侧。
 *
 * <p><strong>运行</strong>
 * <pre>./gradlew :eagle-services:eagle-system-service:test --tests "*LayeredArchitectureTest"</pre>
 */
@DisplayName("DDD 分层约束验证")
class LayeredArchitectureTest extends AbstractLayeredArchitectureTest {

    LayeredArchitectureTest() {
        super("com.eagle.system");
    }
}

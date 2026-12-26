package net.ximatai.muyun.spring.platform.support;

import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 每个测试类独占空库，类结束时释放 Spring 上下文和数据库。 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class PlatformPostgresIntegrationTest {
    @Container
    protected static final TestDatabase postgres = new TestDatabase();
}

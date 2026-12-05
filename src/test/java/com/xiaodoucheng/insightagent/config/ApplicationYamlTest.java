package com.xiaodoucheng.insightagent.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.util.unit.DataSize;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApplicationYamlTest {

    @Test
    void multipartLimitBindsToSpringBootProperties() throws Exception {
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addFirst(new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml")).get(0));

        MultipartProperties properties = Binder.get(environment)
                .bind("spring.servlet.multipart", MultipartProperties.class)
                .get();

        assertEquals(DataSize.ofMegabytes(20), properties.getMaxFileSize());
        assertEquals(DataSize.ofMegabytes(20), properties.getMaxRequestSize());
    }
}

package io.jmix.aibilly;

import io.jmix.aibilly.entity.ApiToken;
import io.jmix.core.Metadata;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class AibillyTest {

    @Autowired
    private Metadata metadata;

    @Test
    void contextLoads() {
        assertThat(metadata.getClass(ApiToken.class).getName()).isEqualTo("aibilly_ApiToken");
    }
}

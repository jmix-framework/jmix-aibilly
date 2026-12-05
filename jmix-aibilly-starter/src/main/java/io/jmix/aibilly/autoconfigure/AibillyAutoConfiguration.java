package io.jmix.aibilly.autoconfigure;

import io.jmix.aibilly.AibillyConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Import;

@AutoConfiguration
@Import({AibillyConfiguration.class})
public class AibillyAutoConfiguration {
}

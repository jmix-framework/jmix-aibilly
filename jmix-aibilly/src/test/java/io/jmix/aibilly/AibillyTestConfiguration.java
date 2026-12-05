package io.jmix.aibilly;

import io.jmix.core.annotation.JmixModule;
import io.jmix.core.security.InMemoryUserRepository;
import io.jmix.core.security.UserRepository;
import io.jmix.aibilly.test_support.FullAccessRole;
import io.jmix.security.role.RoleGrantedAuthorityUtils;
import io.jmix.securityflowui.SecurityFlowuiConfiguration;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.PropertySource;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.core.userdetails.User;

import javax.sql.DataSource;
import java.util.List;

/**
 * Test application of the add-on: an in-memory HSQL database, an in-memory user repository (the
 * add-on never depends on a User entity).
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import({AibillyConfiguration.class, SecurityFlowuiConfiguration.class})
@PropertySource("classpath:/io/jmix/aibilly/test-app.properties")
@JmixModule(id = "io.jmix.aibilly.test", dependsOn = AibillyConfiguration.class)
public class AibillyTestConfiguration {

    /**
     * Users every test may refer to; tests add more through {@link InMemoryUserRepository#addUser}.
     */
    public static final List<String> KNOWN_USERS = List.of("admin");

    @Bean
    @Primary
    DataSource dataSource() {
        return new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.HSQL)
                .build();
    }

    @Bean
    @Primary
    UserRepository userRepository(RoleGrantedAuthorityUtils roleGrantedAuthorityUtils) {
        InMemoryUserRepository repository = new InMemoryUserRepository() {
            @Override
            protected UserDetails createSystemUser() {
                // like a generated application: the system user holds the full-access role
                return User.withUsername("system").password("{noop}")
                        .authorities(roleGrantedAuthorityUtils.createResourceRoleGrantedAuthority(FullAccessRole.CODE))
                        .build();
            }
        };
        KNOWN_USERS.forEach(name -> repository.addUser(User.withUsername(name).password("{noop}admin").build()));
        return repository;
    }
}

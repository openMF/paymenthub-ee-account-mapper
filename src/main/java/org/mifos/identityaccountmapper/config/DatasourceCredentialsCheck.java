package org.mifos.identityaccountmapper.config;

import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Refuses to start without database credentials.
 *
 * <p>
 * {@code application.yml} used to ship {@code root} / {@code mysql}, so a deployment that forgot to set them ran as the
 * database root with a well-known password. There are no defaults now; this check runs before any bean is created, so
 * the failure names the missing settings instead of surfacing as an "Access denied" from the pool or Flyway.
 * </p>
 *
 * <p>
 * Only {@code spring.datasource.username} and {@code spring.datasource.password} count. Credentials given another way
 * (in the JDBC URL, through {@code spring.datasource.hikari.*}, or an empty password) are not supported.
 * </p>
 */
@Configuration
public class DatasourceCredentialsCheck implements BeanFactoryPostProcessor, EnvironmentAware {

    static final List<String> REQUIRED = List.of("spring.datasource.username", "spring.datasource.password");

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        List<String> missing = missing(environment);
        if (!missing.isEmpty()) {
            List<String> settings = missing.stream().map(name -> name + " (" + name.toUpperCase(Locale.ROOT).replace('.', '_') + ")")
                    .toList();
            throw new IllegalStateException("No database credentials: set " + String.join(" and ", settings) + ". There are no defaults.");
        }
    }

    static List<String> missing(Environment environment) {
        return REQUIRED.stream().filter(name -> {
            String value = environment.getProperty(name);
            return value == null || value.isBlank();
        }).toList();
    }
}

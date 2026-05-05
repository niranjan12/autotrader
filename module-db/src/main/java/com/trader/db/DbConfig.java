package com.trader.db;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

import javax.sql.DataSource;

/**
 * Activates MySQL + Spring Data JDBC + scheduling only when db.enabled=true.
 *
 * To enable: add  db.enabled=true  to application.yml (or pass as --db.enabled=true).
 * Also configure spring.datasource.url / username / password.
 */
@Configuration
@ConditionalOnProperty(name = "db.enabled", havingValue = "true")
@EnableJdbcRepositories(basePackages = "com.trader.db.repository")
@EnableScheduling
public class DbConfig {

    @Bean
    @ConfigurationProperties("spring.datasource")
    public DataSourceProperties dataSourceProperties() {
        return new DataSourceProperties();
    }

    @Bean
    public DataSource dataSource(DataSourceProperties props) {
        return props.initializeDataSourceBuilder().build();
    }
}

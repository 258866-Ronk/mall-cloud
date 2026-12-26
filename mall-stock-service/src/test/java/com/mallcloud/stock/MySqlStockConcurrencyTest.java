package com.mallcloud.stock;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Repeat the same contract on a disposable, loopback-only CI database. */
@EnabledIfSystemProperty(named = "stock.mysql", matches = "true")
class MySqlStockConcurrencyTest extends StockConcurrencyTest {
    @Override
    String database() { return "MySQL"; }

    @DynamicPropertySource
    static void mysql(DynamicPropertyRegistry registry) {
        int port = Integer.parseInt(System.getenv("STOCK_CI_PORT"));
        registry.add("spring.datasource.url", () ->
                "jdbc:mysql://127.0.0.1:" + port + "/stock_ci?allowPublicKeyRetrieval=true&sslMode=DISABLED");
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.datasource.username", () -> "stock_test");
        registry.add("spring.datasource.password", () -> System.getenv("STOCK_CI_PASSWORD"));
    }
}

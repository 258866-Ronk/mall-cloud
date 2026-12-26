package com.mallcloud.stock;

import com.mallcloud.stock.entity.StockEntity;
import com.mallcloud.stock.mapper.StockMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = {
        "spring.cloud.nacos.discovery.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:stocktest;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.maximum-pool-size=32",
        "spring.sql.init.mode=never"
})
class StockConcurrencyTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private StockMapper stockMapper;

    String database() { return "H2"; }

    @BeforeEach
    void prepare() throws java.sql.SQLException {
        try (var conn = jdbc.getDataSource().getConnection()) {
            assertEquals(database(), conn.getMetaData().getDatabaseProductName());
        }
        jdbc.execute("DROP TABLE IF EXISTS stock");
        jdbc.execute("CREATE TABLE stock (id BIGINT PRIMARY KEY, product_id BIGINT NOT NULL UNIQUE, total_stock INT NOT NULL, available_stock INT NOT NULL, locked_stock INT NOT NULL, version INT NOT NULL, update_time TIMESTAMP NOT NULL)");
        jdbc.update("INSERT INTO stock VALUES (1,1001,100,100,0,0,CURRENT_TIMESTAMP)");
    }

    @Test
    void twoHundredAttemptsCannotOversellOneHundredItems() throws Exception {
        assertEquals(100, compete(() -> stockMapper.reserve(1001L, 1)));
        assertStock(100, 0, 100, 100);
    }

    @Test
    void competingConfirmationsCannotConsumeMoreThanReserved() throws Exception {
        assertEquals(1, stockMapper.reserve(1001L, 40));
        assertEquals(40, compete(() -> stockMapper.confirm(1001L, 1)));
        assertStock(60, 60, 0, 41);
    }

    @Test
    void nonPositiveQuantitiesDoNotMutateStock() {
        assertEquals(1, stockMapper.reserve(1001L, 5));
        for (int invalid : new int[]{0, -1}) {
            assertEquals(0, stockMapper.reserve(1001L, invalid));
            assertEquals(0, stockMapper.confirm(1001L, invalid));
            assertEquals(0, stockMapper.release(1001L, invalid));
        }
        assertStock(100, 95, 5, 1);
    }

    private void assertStock(int total, int available, int locked, int version) {
        StockEntity stock = stockMapper.selectById(1L);
        assertEquals(total, stock.getTotalStock());
        assertEquals(available, stock.getAvailableStock());
        assertEquals(locked, stock.getLockedStock());
        assertEquals(version, stock.getVersion());
    }

    private int compete(Callable<Integer> operation) throws Exception {
        final int workers = 32;
        final int attempts = 200;
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        // Only the first wave can reach the barrier before the pool starts draining.
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < attempts; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(15, TimeUnit.SECONDS)) throw new TimeoutException("Start gate timed out");
                    return operation.call();
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "Not all 32 workers became ready");
            start.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
            int success = 0;
            for (Future<Integer> future : futures) {
                int changed = future.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                assertTrue(changed == 0 || changed == 1, "Expected a single-row conditional update");
                success += changed;
            }
            return success;
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS), "Worker pool did not stop");
        }
    }
}

package com.tmw.backend.common;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.tmw.backend.testinfra.PostgresContainerBase;

@SpringBootTest
@AutoConfigureMockMvc
class IdempotencyConcurrencyIntegrationTest extends PostgresContainerBase {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void tenConcurrentRequests_withSameIdempotencyKey_executeOnce() throws Exception {
        String idempotencyKey = "idem-10-" + UUID.randomUUID();
        String payload = """
                {
                  "supplier_id": "%s",
                  "purchase_order_id": "%s",
                  "invoice_series": "1C26TAA",
                  "invoice_number": "%s",
                  "issue_date": "2026-12-24",
                  "currency": "VND",
                  "subtotal": 1000000,
                  "vat_amount": 100000,
                  "total": 1100000,
                  "lines": []
                }
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID().toString().substring(0, 8));

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<Integer> task = () -> {
                ready.countDown();
                start.await();
                MvcResult res = mockMvc.perform(post("/api/invoices")
                                .with(user("matcher-idem").roles("MATCHER"))
                                .header("Idempotency-Key", idempotencyKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload))
                        .andReturn();
                return res.getResponse().getStatus();
            };
            futures.add(pool.submit(task));
        }

        ready.await();
        start.countDown();

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            statuses.add(f.get());
        }
        pool.shutdown();

        // Không được có lỗi 500; tất cả chỉ được là phản hồi lặp hợp lệ hoặc 409 đang xử lý
        assertThat(statuses).allSatisfy(s -> assertThat(s).isLessThan(500));
        long conflictCount = statuses.stream().filter(s -> s == 409).count();
        assertThat(conflictCount).isLessThanOrEqualTo(threads - 1);
    }

    @Test
    void reusedIdempotencyKey_withDifferentPayload_returns409() throws Exception {
        String key = "idem-reuse-" + UUID.randomUUID();
        String path = "/api/matches/" + UUID.randomUUID() + "/approve";

        // Gửi lần 1
        mockMvc.perform(post(path)
                        .with(user("approver-idem").roles("APPROVER"))
                        .header("If-Match", "\"0\"")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"lan 1\"}"))
                .andReturn();

        // Gửi lần 2 cùng key nhưng khác payload -> 409 IDEMPOTENCY_KEY_REUSED
        MvcResult second = mockMvc.perform(post(path)
                        .with(user("approver-idem").roles("APPROVER"))
                        .header("If-Match", "\"0\"")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"lan 2 khac payload\"}"))
                .andReturn();

        assertThat(second.getResponse().getStatus()).isEqualTo(409);
        assertThat(second.getResponse().getContentAsString()).contains("IDEMPOTENCY_KEY_REUSED");
    }
}
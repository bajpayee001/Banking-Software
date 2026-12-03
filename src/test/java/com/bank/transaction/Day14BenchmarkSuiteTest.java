package com.bank.transaction;

import com.bank.transaction.dto.BenchmarkResult;
import com.bank.transaction.dto.auth.LoginRequest;
import com.bank.transaction.service.BenchmarkService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class Day14BenchmarkSuiteTest {

    @Autowired
    private BenchmarkService benchmarkService;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @DisplayName("Checkpoint 14.1: 50,000-Transaction Multi-Threaded Benchmark (1, 5, 10, 20 Threads)")
    void testFiftyThousandTransactionsAcrossThreadPools() {
        // 12,500 transactions x 4 thread configurations (1, 5, 10, 20) = 50,000 real ACID transactions
        int txnsPerConfig = 12_500;
        BenchmarkResult result = benchmarkService.runBenchmark(txnsPerConfig);

        assertThat(result).isNotNull();
        assertThat(result.totalTransactionsRequested()).isEqualTo(txnsPerConfig);
        assertThat(result.threadMetrics()).hasSize(4);
        assertThat(result.bottleneckAnalysis()).contains("Performance & Diminishing Returns Analysis");

        int totalProcessed = result.threadMetrics().stream()
                .mapToInt(m -> m.successfulTransactions() + m.failedTransactions())
                .sum();
        assertThat(totalProcessed).isEqualTo(50_000);

        System.out.println("\n=== DAY 14: 50,000-TRANSACTION BENCHMARK RESULTS (1, 5, 10, 20 THREADS) ===");
        System.out.printf("%-8s | %-8s | %-9s | %-8s | %-10s | %-10s | %s%n",
                "Threads", "Total", "Success", "Failed", "Time (ms)", "TPS", "Observed Bottleneck");
        System.out.println("-----------------------------------------------------------------------------------------------");
        result.threadMetrics().forEach(m -> {
            assertThat(m.totalTransactions()).isEqualTo(txnsPerConfig);
            assertThat(m.successfulTransactions() + m.failedTransactions()).isEqualTo(txnsPerConfig);
            assertThat(m.tps()).isGreaterThan(0.0);
            assertThat(m.totalTimeMs()).isGreaterThan(0L);
            assertThat(m.observedBottleneck()).isNotBlank();

            System.out.printf("%-8d | %-8d | %-9d | %-8d | %-10d | %-10.2f | %s%n",
                    m.workerThreads(), m.totalTransactions(), m.successfulTransactions(),
                    m.failedTransactions(), m.totalTimeMs(), m.tps(), m.observedBottleneck());
        });

        BenchmarkResult.ThreadBenchmarkMetric singleThread = result.threadMetrics().get(0);
        BenchmarkResult.ThreadBenchmarkMetric maxConcurrency = result.threadMetrics().get(3);
        assertThat(singleThread.workerThreads()).isEqualTo(1);
        assertThat(maxConcurrency.workerThreads()).isEqualTo(20);
        // Parallel worker pool must outperform serial single-thread execution
        assertThat(maxConcurrency.tps()).isGreaterThan(singleThread.tps());
    }

    @Test
    @DisplayName("Checkpoint 14.2: Benchmark Controller Endpoint Security & Parameter Clamping")
    void testBenchmarkEndpointSecurityAndClamping() throws Exception {
        // Regular user blocked
        MvcResult userLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest("rahul_sharma", "User@123"))))
                .andExpect(status().isOk())
                .andReturn();
        String userJwt = objectMapper.readTree(userLogin.getResponse().getContentAsString()).get("token").asText();

        mockMvc.perform(post("/api/benchmark/run?transactions=100")
                        .header("Authorization", "Bearer " + userJwt))
                .andExpect(status().isForbidden());

        // Admin executes clamped minimum boundary (transactions=10 clamps up to 100)
        MvcResult adminLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest("admin", "Admin@123"))))
                .andExpect(status().isOk())
                .andReturn();
        String adminJwt = objectMapper.readTree(adminLogin.getResponse().getContentAsString()).get("token").asText();

        mockMvc.perform(post("/api/benchmark/run?transactions=10")
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTransactionsRequested", is(100)))
                .andExpect(jsonPath("$.threadMetrics", hasSize(4)))
                .andExpect(jsonPath("$.threadMetrics[*].workerThreads", contains(1, 5, 10, 20)));
    }
}

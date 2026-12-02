package com.bank.transaction;

import com.bank.transaction.dto.AiQueryOptimizationReport;
import com.bank.transaction.dto.ContentionBatchResult;
import com.bank.transaction.dto.FraudAssessmentResult;
import com.bank.transaction.dto.TransactionRequest;
import com.bank.transaction.exception.BankingException;
import com.bank.transaction.model.Account;
import com.bank.transaction.model.AccountStatus;
import com.bank.transaction.model.Customer;
import com.bank.transaction.model.Transaction;
import com.bank.transaction.model.TransactionStatus;
import com.bank.transaction.model.TransactionType;
import com.bank.transaction.repository.AccountRepository;
import com.bank.transaction.repository.CustomerRepository;
import com.bank.transaction.repository.TransactionRepository;
import com.bank.transaction.service.TransactionService;
import com.bank.transaction.service.ai.AiSqlOptimizerService;
import com.bank.transaction.service.ai.ContentionRouterService;
import com.bank.transaction.service.ai.FraudDetectionService;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class Day10OptimizationAndFraudTest {

    @Autowired
    private FraudDetectionService fraudService;

    @Autowired
    private ContentionRouterService contentionRouterService;

    @Autowired
    private AiSqlOptimizerService sqlOptimizerService;

    @Autowired
    private TransactionService transactionService;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private DataSource dataSource;

    @Test
    @DisplayName("Checkpoint 10.1: AI Fraud Multi-Factor Scoring - Standard Low-Risk Transaction")
    void testStandardTransactionLowRiskScoring() {
        String cleanAccId = "ACC-LR-" + UUID.randomUUID().toString().substring(0, 6);
        Customer customer = customerRepository.findById("CUST101").orElseThrow();
        accountRepository.save(new Account(
                cleanAccId,
                customer,
                "SB-" + UUID.randomUUID().toString().substring(0, 8),
                new BigDecimal("25000.00"),
                AccountStatus.ACTIVE,
                "INR",
                LocalDateTime.now(),
                LocalDateTime.now()
        ));

        TransactionRequest normalReq = new TransactionRequest(
                "TXN-NORM-" + UUID.randomUUID(),
                cleanAccId,
                null,
                new BigDecimal("50.00"),
                TransactionType.WITHDRAWAL
        );

        FraudAssessmentResult assessment = fraudService.assessRisk(normalReq);

        assertThat(assessment).isNotNull();
        assertThat(assessment.fraudFlagged()).isFalse();
        assertThat(assessment.riskScore()).isLessThan(0.50);
        assertThat(assessment.riskLevel()).isEqualTo("LOW");
    }

    @Test
    @DisplayName("Checkpoint 10.2: AI Fraud Escalation - Rapid Velocity Burst & Outlier Amount Flags CRITICAL")
    void testHighVelocityAndExtremeAmountEscalatesFraud() {
        String testAccount = "ACC2004";
        Account acc = accountRepository.findById(testAccount).orElseThrow();

        // Seed 4 rapid transactions in the past 30 seconds to trigger velocity anomaly factor (+0.45)
        for (int i = 0; i < 4; i++) {
            Transaction rapidTxn = new Transaction(
                    "VEL-TXN-" + i + "-" + UUID.randomUUID().toString().substring(0, 6),
                    acc,
                    null,
                    new BigDecimal("10.00"),
                    TransactionType.WITHDRAWAL,
                    TransactionStatus.SUCCESS,
                    LocalDateTime.now().minusSeconds(10 + i * 2)
            );
            transactionRepository.save(rapidTxn);
        }

        // Now test transaction requesting extreme outlier amount (> ₹100,000) -> adds +0.40
        TransactionRequest highRiskReq = new TransactionRequest(
                "FRAUD-TXN-" + UUID.randomUUID(),
                testAccount,
                null,
                new BigDecimal("150000.00"),
                TransactionType.WITHDRAWAL
        );

        FraudAssessmentResult assessment = fraudService.assessRisk(highRiskReq);

        // Baseline (0.05) + Velocity Spike (0.45) + Outlier Amount (0.40) = 0.90 >= 0.85
        assertThat(assessment.riskScore()).isGreaterThanOrEqualTo(0.85);
        assertThat(assessment.fraudFlagged()).isTrue();
        assertThat(assessment.riskLevel()).isEqualTo("CRITICAL");
        assertThat(assessment.riskFactors()).anyMatch(f -> f.contains("High velocity burst"));
        assertThat(assessment.riskFactors()).anyMatch(f -> f.contains("High monetary value spike"));

        // Verify that TransactionService intercepts and halts transaction with ERR_FRAUD_DETECTED
        assertThatThrownBy(() -> transactionService.processTransaction(highRiskReq))
                .isInstanceOf(BankingException.class)
                .hasMessageContaining("Transaction intercepted by AI Fraud Engine")
                .satisfies(ex -> {
                    BankingException be = (BankingException) ex;
                    assertThat(be.getErrorCode()).isEqualTo("ERR_FRAUD_DETECTED");
                    assertThat(be.getErrorCategory()).isEqualTo("SECURITY_FRAUD_RISK");
                });
    }

    @Test
    @DisplayName("Checkpoint 10.3: AI Contention Router - Intelligent Batching vs Standard Row Contention")
    void testContentionRouterIntelligentBatching() {
        String testAccount = "ACC2004";
        Account accBefore = accountRepository.findById(testAccount).orElseThrow();
        BigDecimal balanceBefore = accBefore.getBalance();

        int batchCount = 20;
        ContentionBatchResult result = contentionRouterService.compareStandardVsIntelligentBatching(testAccount, batchCount);

        assertThat(result).isNotNull();
        assertThat(result.totalRequestsInBatch()).isEqualTo(batchCount);
        assertThat(result.batchedTransactionIds()).hasSize(batchCount);
        assertThat(result.aiBatchedProcessingTimeMs()).isGreaterThan(0);
        assertThat(result.architecturalBenefit()).contains("AI Contention Router detected high lock contention");

        // Verify that account balance correctly received both standard and AI batched credits
        Account accAfter = accountRepository.findById(testAccount).orElseThrow();
        BigDecimal unitAmount = new BigDecimal("250.00");
        BigDecimal expectedTotalAdded = unitAmount.multiply(BigDecimal.valueOf(batchCount * 2L)); // standard + aiBatch
        assertThat(accAfter.getBalance()).isEqualByComparingTo(balanceBefore.add(expectedTotalAdded));
    }

    @Test
    @DisplayName("Checkpoint 10.4: Autonomous SQL Optimization Advisor - Query Diagnosis & Execution Plan Review")
    void testSqlOptimizerAutonomousDiagnosis() {
        AiQueryOptimizationReport report = sqlOptimizerService.diagnoseAllQueries();

        assertThat(report).isNotNull();
        assertThat(report.analyzedQueriesCount()).isEqualTo(5);
        assertThat(report.overallHealthRating()).contains("OPTIMAL");
        assertThat(report.diagnoses()).hasSize(5);

        // Verify each critical report query has actionable diagnosis
        report.diagnoses().forEach(diag -> {
            assertThat(diag.queryTitle()).isNotBlank();
            assertThat(diag.scanTypeDetected()).isNotBlank();
            assertThat(diag.estimatedScanCost()).isGreaterThan(0);
            assertThat(diag.aiDiagnosis()).isNotBlank();
            assertThat(diag.recommendedAction()).isNotBlank();
        });
    }

    @Test
    @DisplayName("Checkpoint 10.5: HikariCP Connection Pooling Tuning & Health Metrics")
    void testHikariCpConnectionPoolConfiguration() {
        assertThat(dataSource).isInstanceOf(HikariDataSource.class);
        HikariDataSource hikariDataSource = (HikariDataSource) dataSource;

        assertThat(hikariDataSource.getPoolName()).isEqualTo("BankingHikariPool");
        assertThat(hikariDataSource.getMaximumPoolSize()).isEqualTo(30);
        assertThat(hikariDataSource.getMinimumIdle()).isEqualTo(10);
        assertThat(hikariDataSource.getLeakDetectionThreshold()).isEqualTo(5000);
        assertThat(hikariDataSource.isRunning()).isTrue();
    }
}

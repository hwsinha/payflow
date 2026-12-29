package com.hwsinha.payflow;

import com.hwsinha.payflow.dto.AccountResponse;
import com.hwsinha.payflow.dto.CreateAccountRequest;
import com.hwsinha.payflow.dto.DepositRequest;
import com.hwsinha.payflow.dto.TransactionResponse;
import com.hwsinha.payflow.dto.TransferRequest;
import com.hwsinha.payflow.repository.AccountRepository;
import com.hwsinha.payflow.repository.LedgerEntryRepository;
import com.hwsinha.payflow.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@AutoConfigureRestTestClient
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LedgerConcurrencyIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @Autowired private RestTestClient restTestClient;
    @Autowired private AccountRepository accountRepository;
    @Autowired private TransactionRepository transactionRepository;
    @Autowired private LedgerEntryRepository ledgerEntryRepository;
    @Autowired private StringRedisTemplate redisTemplate;

    @BeforeEach
    void cleanState() {
        ledgerEntryRepository.deleteAll();
        transactionRepository.deleteAll();
        accountRepository.deleteAll();
        redisTemplate.getConnectionFactory().getConnection().serverCommands().flushAll();
    }

    @Test
    void concurrentBidirectionalTransfers_shouldNeverDeadlockAndPreserveBalances() throws InterruptedException {
        UUID accountA = createAccount("Harsh", "harsh@payflow.dev");
        UUID accountB = createAccount("Sinha", "sinha@payflow.dev");
        deposit(accountA, new BigDecimal("1000.00"), "init-a");
        deposit(accountB, new BigDecimal("1000.00"), "init-b");

        int totalThreads = 20;
        ExecutorService executor = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(totalThreads);
        AtomicInteger successCount = new AtomicInteger(0);

        for (int i = 0; i < totalThreads; i++) {
            final boolean aToB = (i % 2 == 0);
            final String idemKey = "concurrent-tx-" + i;
            executor.submit(() -> {
                try {
                    startGate.await();
                    UUID from = aToB ? accountA : accountB;
                    UUID to = aToB ? accountB : accountA;
                    HttpStatusCode status = transfer(from, to, new BigDecimal("100.00"), idemKey);
                    if (status == HttpStatus.CREATED) {
                        successCount.incrementAndGet();
                    }
                } catch (Exception ignored) {
                } finally {
                    doneGate.countDown();
                }
            });
        }

        startGate.countDown();
        boolean finished = doneGate.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(finished).isTrue();
        assertThat(successCount.get()).isEqualTo(20);

        BigDecimal finalA = accountRepository.findById(accountA).orElseThrow().getBalance();
        BigDecimal finalB = accountRepository.findById(accountB).orElseThrow().getBalance();
        assertThat(finalA).isEqualByComparingTo("1000.00");
        assertThat(finalB).isEqualByComparingTo("1000.00");
        assertThat(ledgerEntryRepository.count()).isEqualTo(42);
        assertThat(ledgerEntryRepository.calculateAuditBalance(accountA)).isEqualByComparingTo(finalA);
        assertThat(ledgerEntryRepository.calculateAuditBalance(accountB)).isEqualByComparingTo(finalB);
    }

    @Test
    void duplicateIdempotencyKeyBurst_shouldOnlyDebitOnce() throws InterruptedException {
        UUID accountA = createAccount("Harsh", "harsh@payflow.dev");
        UUID accountB = createAccount("Sinha", "sinha@payflow.dev");
        deposit(accountA, new BigDecimal("500.00"), "init-a");

        int totalThreads = 10;
        ExecutorService executor = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(totalThreads);

        for (int i = 0; i < totalThreads; i++) {
            executor.submit(() -> {
                try {
                    startGate.await();
                    transfer(accountA, accountB, new BigDecimal("200.00"), "burst-key-1");
                } catch (Exception ignored) {
                } finally {
                    doneGate.countDown();
                }
            });
        }

        startGate.countDown();
        boolean finished = doneGate.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(finished).isTrue();
        assertThat(accountRepository.findById(accountA).orElseThrow().getBalance())
                .isEqualByComparingTo("300.00");
        assertThat(accountRepository.findById(accountB).orElseThrow().getBalance())
                .isEqualByComparingTo("200.00");
        assertThat(ledgerEntryRepository.count()).isEqualTo(3);
    }

    private UUID createAccount(String name, String email) {
        AccountResponse body = restTestClient.post()
                .uri("/api/v1/accounts")
                .body(new CreateAccountRequest(name, email, "INR"))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(AccountResponse.class)
                .returnResult()
                .getResponseBody();
        assertThat(body).isNotNull();
        return body.id();
    }

    private void deposit(UUID accountId, BigDecimal amount, String idemKey) {
        restTestClient.post()
                .uri("/api/v1/transactions/deposit")
                .header("Idempotency-Key", idemKey)
                .body(new DepositRequest(accountId, amount, "Initial deposit"))
                .exchange()
                .expectStatus().isCreated();
    }

    private HttpStatusCode transfer(UUID from, UUID to, BigDecimal amount, String idemKey) {
        return restTestClient.post()
                .uri("/api/v1/transactions/transfer")
                .header("Idempotency-Key", idemKey)
                .body(new TransferRequest(from, to, amount, "Concurrent test"))
                .exchange()
                .returnResult(TransactionResponse.class)
                .getStatus();
    }
}
package com.hwsinha.payflow;

import com.hwsinha.payflow.domain.Account;
import com.hwsinha.payflow.dto.*;
import com.hwsinha.payflow.repository.AccountRepository;
import com.hwsinha.payflow.repository.LedgerEntryRepository;
import com.hwsinha.payflow.repository.TransactionRepository;
import com.hwsinha.payflow.repository.UserRepository;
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
    @Autowired private UserRepository userRepository;

    @BeforeEach
    void cleanState() {
        ledgerEntryRepository.deleteAll();
        transactionRepository.deleteAll();
        accountRepository.deleteAll();
        userRepository.deleteAll();
        redisTemplate.getConnectionFactory().getConnection().serverCommands().flushAll();
    }

    @Test
    void concurrentBidirectionalTransfers_shouldNeverDeadlockAndPreserveBalances() throws InterruptedException {
        String tokenA = registerUser("User A", "alice@payflow.test", "Password@123");
        String tokenB = registerUser("User B", "bob@payflow.test", "Password@123");
        UUID accountA = createAccount(tokenA, "User A", "alice@payflow.test");
        UUID accountB = createAccount(tokenB, "User B", "bob@payflow.test");
        deposit(tokenA, accountA, new BigDecimal("1000.00"), "dep-init-1");
        deposit(tokenB, accountB, new BigDecimal("1000.00"), "dep-init-2");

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
                    String token= aToB ? tokenA : tokenB;
                    UUID to = aToB ? accountB : accountA;
                    HttpStatusCode status = transfer(token, from, to, new BigDecimal("100.00"), idemKey);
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
        String tokenA = registerUser("User A", "alice@payflow.test", "Password@123");
        String tokenB = registerUser("User B", "bob@payflow.test", "Password@123");

        UUID accountA = createAccount(tokenA, "User A", "alice@payflow.test");
        UUID accountB = createAccount(tokenB, "User B", "bob@payflow.test");
        deposit(tokenA, accountA, new BigDecimal("500.00"), "dep-init-1");

        int totalThreads = 10;
        ExecutorService executor = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(totalThreads);

        for (int i = 0; i < totalThreads; i++) {
            executor.submit(() -> {
                try {
                    startGate.await();
                    transfer(tokenA, accountA, accountB, new BigDecimal("200.00"), "burst-key-1");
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

    @Test
    void crossUserTransferAndRead_shouldReturnForbidden() {
        String tokenA = registerUser("User A", "alice@payflow.test", "Password@123");
        String tokenB = registerUser("User B", "bob@payflow.test", "Password@123");

        UUID accountA = createAccount(tokenA, "User A", "alice@payflow.test");
        UUID accountB = createAccount(tokenB, "User B", "bob@payflow.test");
        deposit(tokenA, accountA, new BigDecimal("500.00"), "dep-init-1");

        restTestClient.post()
                .uri("/api/v1/transactions/transfer")
                .header("Authorization", "Bearer " + tokenB)
                .header("Idempotency-Key", "evil-transfer-1")
                .body(new TransferRequest(accountA, accountB, new BigDecimal("200.00"), "Unauthorized attempt"))
                .exchange()
                .expectStatus().isForbidden();

        restTestClient.get()
                .uri("/api/v1/accounts/" + accountA)
                .header("Authorization", "Bearer " + tokenB)
                .exchange()
                .expectStatus().isForbidden();

        Account untouched = accountRepository.findById(accountA).orElseThrow();
        assertThat(untouched.getBalance()).isEqualByComparingTo("500.00");
    }

    private UUID createAccount(String token, String name, String email) {
        AccountResponse body = restTestClient.post()
                .uri("/api/v1/accounts")
                .header("Authorization", "Bearer " + token)
                .body(new CreateAccountRequest(name, email, "INR"))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(AccountResponse.class)
                .returnResult()
                .getResponseBody();
        assertThat(body).isNotNull();
        return body.id();
    }

    private void deposit(String token, UUID accountId, BigDecimal amount, String idemKey) {
        restTestClient.post()
                .uri("/api/v1/transactions/deposit")
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", idemKey)
                .body(new DepositRequest(accountId, amount, "Initial deposit"))
                .exchange()
                .expectStatus().isCreated();
    }

    private HttpStatusCode transfer(String token, UUID from, UUID to, BigDecimal amount, String idemKey) {
        return restTestClient.post()
                .uri("/api/v1/transactions/transfer")
                .header("Idempotency-Key", idemKey)
                .header("Authorization", "Bearer " + token)
                .body(new TransferRequest(from, to, amount, "Concurrent test"))
                .exchange()
                .returnResult(TransactionResponse.class)
                .getStatus();
    }

    private String registerUser(String fullName, String email, String password) {
        AuthResponse response = restTestClient.post()
                .uri("/api/v1/auth/register")
                .body(new RegisterRequest(fullName, email, password))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(AuthResponse.class)
                .returnResult()
                .getResponseBody();

        assertThat(response).isNotNull();
        return response.token();
    }
}
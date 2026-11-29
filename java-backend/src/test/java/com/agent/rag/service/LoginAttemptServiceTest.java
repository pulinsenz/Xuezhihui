package com.agent.rag.service;

import com.agent.rag.config.LoginSecurityProperties;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LoginAttemptService 集成测试（真实 Redis）
 * <p>
 * 使用每个用例独有的账号和 IP 计数键，并按键清理。
 *
 * @author pulinsenz
 */
@ActiveProfiles("test")
@SpringBootTest(properties = {
        // 通用 test profile 为控制器用例放宽了 IP 配额，这里用小阈值验证固定窗口内的边界。
        "security.login.ip-max-per-minute=3",
        "jwt.secret=test-secret-for-integration-tests-0123456789abcdef0123456789abcdef",
        "cos.client.host=https://test.cos.myqcloud.com",
        "cos.client.secret-id=test-secret-id",
        "cos.client.secret-key=test-secret-key",
        "cos.client.region=ap-guangzhou",
        "cos.client.bucket=test-bucket"
})
class LoginAttemptServiceTest {

    @Resource
    private LoginAttemptService loginAttemptService;

    @Resource
    private LoginSecurityProperties properties;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private String account;
    private String ip;

    @BeforeEach
    void setUp() {
        UUID testId = UUID.randomUUID();
        account = "test_lock_" + testId;
        ip = "test-ip-" + testId;
    }

    @AfterEach
    void tearDown() {
        // 按构造出的确切 key 清理，避免残留污染
        stringRedisTemplate.delete("xzh:login:fail:" + account);
        stringRedisTemplate.delete("xzh:login:lock:" + account);
        stringRedisTemplate.delete("xzh:login:ip:" + ip);
    }

    @Test
    void consecutiveFailures_lockAccountAtThreshold() {
        // 前 4 次失败未锁定
        assertFalse(loginAttemptService.recordFailure(account));
        assertFalse(loginAttemptService.recordFailure(account));
        assertFalse(loginAttemptService.recordFailure(account));
        assertFalse(loginAttemptService.recordFailure(account));
        assertEquals(0, loginAttemptService.checkLocked(account));
        // 第 5 次失败触发锁定
        assertTrue(loginAttemptService.recordFailure(account));
        assertTrue(loginAttemptService.checkLocked(account) > 0);
    }

    @Test
    void checkLocked_returnsRemainingSecondsWithinLockWindow() {
        for (int i = 0; i < properties.getMaxFailCount(); i++) {
            loginAttemptService.recordFailure(account);
        }
        long remaining = loginAttemptService.checkLocked(account);
        assertTrue(remaining > 0 && remaining <= properties.getLockMinutes() * 60L,
                "剩余秒数应在 1~lockMinutes*60 之间: " + remaining);
    }

    @Test
    void recordSuccess_clearsFailureAndLock_andRestartsCount() {
        for (int i = 0; i < properties.getMaxFailCount(); i++) {
            loginAttemptService.recordFailure(account);
        }
        assertTrue(loginAttemptService.checkLocked(account) > 0);

        loginAttemptService.recordSuccess(account);
        assertEquals(0, loginAttemptService.checkLocked(account));
        // 解锁后计数从 0 重新开始：前 4 次失败不应再次触发锁定
        for (int i = 0; i < properties.getMaxFailCount() - 1; i++) {
            assertFalse(loginAttemptService.recordFailure(account), "清除后第 " + (i + 1) + " 次失败不应锁定");
        }
    }

    @Test
    void consumeIpQuota_blocksAfterThreshold_inFixedWindow() {
        // 第 1..max 次放行，第 max+1 次拦截（固定窗口）
        for (int i = 1; i <= properties.getIpMaxPerMinute(); i++) {
            assertTrue(loginAttemptService.consumeIpQuota(ip), "第 " + i + " 次应放行");
        }
        assertFalse(loginAttemptService.consumeIpQuota(ip), "超限后应拦截");
    }

    @Test
    void consumeIpQuota_independentBetweenIps() {
        String otherIp = ip + "-other";
        try {
            for (int i = 0; i < properties.getIpMaxPerMinute(); i++) {
                assertTrue(loginAttemptService.consumeIpQuota(otherIp));
            }
            assertFalse(loginAttemptService.consumeIpQuota(otherIp));
            assertTrue(loginAttemptService.consumeIpQuota(ip));
        } finally {
            stringRedisTemplate.delete("xzh:login:ip:" + otherIp);
        }
    }
}

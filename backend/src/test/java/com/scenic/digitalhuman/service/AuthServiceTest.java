package com.scenic.digitalhuman.service;

import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.entity.SysRole;
import com.scenic.digitalhuman.entity.SysUser;
import com.scenic.digitalhuman.mapper.SysRoleMapper;
import com.scenic.digitalhuman.mapper.SysUserMapper;
import com.scenic.digitalhuman.mapper.SysUserRoleMapper;
import com.scenic.digitalhuman.mapper.VisitorMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AuthService 单元测试（第十四~十五周 卡 F · AI 辅助生成 + 人工评审）。
 *
 * 来源标注：本类为 AI 辅助生成（Trae 代理生成初稿，人工评审修正后纳入回归——
 * Diffblue Cover CE 实测生成成功 9 用例，但其生成 JVM（IDE 内置 JBR 25）与 Mockito 内联
 * mock 结构性不兼容（E104），按"AI 辅助测试工具"课程口径改用代理 AI 生成 + 人工评审完成同等环节）。
 * 人工评审记录见 docs/测试/任务B-静态与动态扫描-登记表-第7组.md 附表。
 *
 * 覆盖 AuthService 的纯逻辑分支（Redis/MyBatis 全部 mock 隔离）：
 * 注册查重、登录统一提示（账号不存在走 DUMMY_HASH 常数时间路径）、登录限流第 6 次、
 * refresh 轮换（旧 key 删除 + 新 key 签发）、logout 双 key 吊销、邮箱验证码一次性。
 */
class AuthServiceTest {

    private SysUserMapper sysUserMapper;
    private SysRoleMapper sysRoleMapper;
    private SysUserRoleMapper sysUserRoleMapper;
    private VisitorMapper visitorMapper;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private CaptchaService captchaService;
    private LoginLogService loginLogService;
    @SuppressWarnings("unchecked")
    private final ObjectProvider<JavaMailSender> mailSenderProvider = mock(ObjectProvider.class);

    private AuthService service;

    @BeforeEach
    void setUp() {
        sysUserMapper = mock(SysUserMapper.class);
        sysRoleMapper = mock(SysRoleMapper.class);
        sysUserRoleMapper = mock(SysUserRoleMapper.class);
        visitorMapper = mock(VisitorMapper.class);
        redis = mock(StringRedisTemplate.class);
        captchaService = mock(CaptchaService.class);
        loginLogService = mock(LoginLogService.class);
        valueOps = mock(ValueOperations.class);
        Mockito.when(redis.opsForValue()).thenReturn(valueOps);
        lenient().when(mailSenderProvider.getIfAvailable()).thenReturn(null); // SMTP 未配置 → 降级路径
        service = new AuthService(sysUserMapper, sysRoleMapper, sysUserRoleMapper,
                visitorMapper, redis, captchaService, loginLogService, mailSenderProvider);
    }

    private SysUser user(long id, String username, String encodedPassword, String email) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setUsername(username);
        u.setPassword(encodedPassword);
        u.setRole("VISITOR");
        u.setEmail(email);
        return u;
    }

    // ---------- 注册查重 ----------

    @Test
    @DisplayName("注册：用户名已存在 → USERNAME_EXISTS")
    void register_duplicateUsername() {
        when(sysUserMapper.selectCount(any())).thenReturn(1L);
        BizException e = assertThrows(BizException.class,
                () -> service.register("admin", "Any#123456", null, null));
        assertEquals(ErrorCode.USERNAME_EXISTS, e.getCode());
    }

    @Test
    @DisplayName("注册：邮箱已被注册 → USERNAME_EXISTS（人工评审补充的分支，AI 未覆盖）")
    void register_duplicateEmail() {
        when(sysUserMapper.selectCount(any())).thenReturn(0L, 1L); // 用户名查重过、邮箱查重命中
        BizException e = assertThrows(BizException.class,
                // 注意：邮箱查重仅在有 email 时触发（null 直接跳过）——评审修正点：AI 初稿传了 null 导致分支未达
                () -> service.register("newuser", "Any#123456", null, "taken@x.com"));
        assertEquals(ErrorCode.USERNAME_EXISTS, e.getCode());
        assertTrue(e.getMessage().contains("邮箱"));
    }

    @Test
    @DisplayName("注册：成功路径落 sys_user + visitor + 绑定 VISITOR 角色")
    void register_success() {
        when(sysUserMapper.selectCount(any())).thenReturn(0L, 0L);
        SysRole role = new SysRole();
        role.setId(2L);
        when(sysRoleMapper.selectOne(any())).thenReturn(role);
        Map<String, Object> data = service.register("newuser", "Any#123456", null, null);
        assertEquals("newuser", data.get("username"));
        verify(sysUserMapper).insert(ArgumentMatchers.<SysUser>any());
        verify(visitorMapper).insert(ArgumentMatchers.<com.scenic.digitalhuman.entity.Visitor>any());
        verify(sysUserRoleMapper).insert(ArgumentMatchers.<com.scenic.digitalhuman.entity.SysUserRole>any());
    }

    // ---------- 登录：统一提示 / 常数时间 / 限流 ----------

    private void stubPasswordLogin(SysUser dbUser, String captchaId) {
        when(sysUserMapper.selectOne(any())).thenReturn(dbUser);
    }

    @Test
    @DisplayName("登录：账号不存在 → 仍执行 DUMMY_HASH 匹配后统一提示（防时序攻击路径）")
    void login_accountMissing_constantTime() {
        when(sysUserMapper.selectOne(any())).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.login(
                "PASSWORD", "ghost", "whatever", null, null, "cid", "code", "1.1.1.1"));
        assertEquals(ErrorCode.BAD_CREDENTIALS, e.getCode());
        // 统一提示：不暴露"账号不存在"
        assertEquals("账号或密码错误", e.getMessage());
    }

    @Test
    @DisplayName("登录：密码错误 → 统一提示，不区分失败原因（防撞库探测）")
    void login_wrongPassword() {
        SysUser dbUser = user(1L, "admin",
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("Right#123456"),
                null);
        stubPasswordLogin(dbUser, "cid");
        BizException e = assertThrows(BizException.class, () -> service.login(
                "PASSWORD", "admin", "Wrong#123456", null, null, "cid", "code", "1.1.1.1"));
        assertEquals(ErrorCode.BAD_CREDENTIALS, e.getCode());
    }

    @Test
    @DisplayName("登录：同 IP 第 6 次 → RATE_LIMITED（先于身份校验，slide9 防爆破）")
    void login_rateLimited() {
        when(valueOps.increment(anyString())).thenReturn(1L, 2L, 3L, 4L, 5L, 6L);
        for (int i = 0; i < 5; i++) {
            try {
                service.login("PASSWORD", "ghost", "x", null, null, "cid", "code", "9.9.9.9");
            } catch (BizException ignored) {
                // 前 5 次走 BAD_CREDENTIALS
            }
        }
        BizException e = assertThrows(BizException.class, () -> service.login(
                "PASSWORD", "ghost", "x", null, null, "cid", "code", "9.9.9.9"));
        assertEquals(ErrorCode.RATE_LIMITED, e.getCode());
        verify(redis).expire(eq("scenic:ratelimit:auth:9.9.9.9"), eq(Duration.ofMinutes(1)));
    }

    // ---------- refresh 轮换：旧 key 删除 + 新 key 签发（人工评审重点场景） ----------

    @Test
    @DisplayName("refresh：token 缺失 → UNAUTHORIZED")
    void refresh_blank() {
        BizException e = assertThrows(BizException.class, () -> service.refresh(" "));
        assertEquals(ErrorCode.UNAUTHORIZED, e.getCode());
    }

    @Test
    @DisplayName("refresh：已失效 token → UNAUTHORIZED")
    void refresh_expired() {
        when(valueOps.get("scenic:auth:refresh:old")).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.refresh("old"));
        assertEquals(ErrorCode.UNAUTHORIZED, e.getCode());
    }

    @Test
    @DisplayName("refresh：轮换——旧正向 key 删除、正反双 key 重签、返回新 refreshToken")
    void refresh_rotation() {
        String old = "oldToken";
        when(valueOps.get("scenic:auth:refresh:" + old)).thenReturn("1");
        try (MockedStatic<cn.dev33.satoken.stp.StpUtil> stp = Mockito.mockStatic(cn.dev33.satoken.stp.StpUtil.class)) {
            Map<String, Object> data = service.refresh(old);
            verify(redis).delete("scenic:auth:refresh:" + old);   // 旧 refresh 作废（旋转）
            verify(valueOps).set(eq("scenic:auth:refresh:user:1"), anyString(), eq(Duration.ofDays(7)));
            String newRefresh = (String) data.get("refreshToken");
            assertNotNull(newRefresh);
            assertNotEquals(old, newRefresh);
            assertTrue(newRefresh.length() == 64); // 两个 UUID 拼接
        }
    }

    // ---------- logout：按反查索引吊销双 key ----------

    @Test
    @DisplayName("logout：按反查索引吊销正向 key + 删除反查索引")
    void logout_revokes() {
        when(valueOps.get("scenic:auth:refresh:user:1")).thenReturn("stale");
        try (MockedStatic<cn.dev33.satoken.stp.StpUtil> stp = Mockito.mockStatic(cn.dev33.satoken.stp.StpUtil.class)) {
            stp.when(cn.dev33.satoken.stp.StpUtil::getLoginIdDefaultNull).thenReturn(1L);
            service.logout();
            verify(redis).delete("scenic:auth:refresh:stale");
            verify(redis).delete("scenic:auth:refresh:user:1");
        }
    }

    // ---------- 邮箱验证码：一次性消费 ----------

    @Test
    @DisplayName("resetPassword：验证码错误 → CAPTCHA_INVALID（且 key 已被一次性删除）")
    void resetPassword_wrongCode() {
        when(valueOps.get("scenic:emailcode:RESET:a@b.com")).thenReturn("123456");
        BizException e = assertThrows(BizException.class,
                () -> service.resetPassword("a@b.com", "654321", "New#123456"));
        assertEquals(ErrorCode.CAPTCHA_INVALID, e.getCode());
        verify(redis).delete("scenic:emailcode:RESET:a@b.com"); // 一次性：无论对错先删
    }

    @Test
    @DisplayName("sendEmailCode：写入 Redis 且 TTL 10 分钟（SMTP 未配置走日志降级）")
    void sendEmailCode_storesWithTtl() {
        service.sendEmailCode("a@b.com", "RESET");
        verify(valueOps).set(eq("scenic:emailcode:RESET:a@b.com"), anyString(), eq(Duration.ofMinutes(10)));
    }
}

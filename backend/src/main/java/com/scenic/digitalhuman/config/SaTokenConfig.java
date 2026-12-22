package com.scenic.digitalhuman.config;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.stp.StpUtil;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * Sa-Token 路由拦截配置（CORS 沿用 WebConfig，不重复配置）。
 *
 * 策略：登录校验按路径白名单（受保护前缀强制 checkLogin）+ 细粒度权限用注解
 * （@SaCheckPermission("perm_code")，权限码即 sys_permission.perm_code，权限资源=URL）。
 * 游客可选登录接口（qa/ask、files/simple、qa/records 等）不拦截，业务里用 getLoginIdDefaultNull。
 */
@Configuration
public class SaTokenConfig implements WebMvcConfigurer {

    /** 强制登录的路径前缀（管理端 + 个人中心）；files 模块单独分支（simple 直传放行，其余 ADMIN） */
    private static final List<String> PROTECTED_PREFIXES = List.of(
            "/api/v1/knowledge-docs",   // KB 模块（ADMIN，方法内另有 @SaCheckPermission 细分）
            "/api/v1/digital-humans",   // DH 模块（ADMIN）
            "/api/v1/reports",          // RPT 报告（ADMIN）
            "/api/v1/dashboard",        // 大屏（ADMIN）
            "/api/v1/visitors",         // 游客档案（用户本人，水平越权防护示例）
            "/api/v1/permissions",      // 权限管理（ADMIN）
            "/api/v1/users"             // 用户管理（ADMIN）
    );

    /** 公开/可选登录路径（匿名可访问，业务侧按需取登录态） */
    private static final List<String> PUBLIC_PREFIXES = List.of(
            "/api/v1/auth",             // 注册/登录/验证码/刷新/重置 全匿名
            "/api/v1/health",
            "/api/v1/scenic-spots",
            "/api/v1/search",           // 第十三周：全文搜索/下拉联想（游客公开；/admin/search/sync 以 /admin 前缀受保护）
            "/api/v1/routes",
            "/api/v1/qa",
            "/api/v1/dicts",
            "/api/v1/track",            // 第十三周追加一：TRK-1 埋点上报（游客可用，业务侧自取登录态）
            "/api/v1/recommend",        // 第十三周追加一：REC-1 推荐位（匿名可用，画像键=sessionId）
            "/api/v1/files/simple",     // FILE-5 小文件直传（可选登录）
            "/ws"                       // 第十一周：WS 握手鉴权在 handler 内做 token 校验，不走拦截器
    );

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SaInterceptor(handle -> {
                    String path = cn.dev33.satoken.context.SaHolder.getRequest().getRequestPath();
                    if (isProtected(path)) {
                        StpUtil.checkLogin();
                    }
                }))
                .addPathPatterns("/api/**")
                .excludePathPatterns("/error");
    }

    /** 前缀段匹配：path 等于 prefix，或以 prefix + "/" 开头。
     *  不用裸 startsWith：避免 "/api/v1/qa" 顺带放行 "/api/v1/qaxxx" 这类理论越权。 */
    private boolean seg(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private boolean isProtected(String path) {
        // files 模块：init/complete/progress/chunks 走方法注解 @SaCheckPermission("file:manage")（ADMIN）；
        // download 登录即可（下载链接可发给游客）；FILE-5（simple 直传）游客可选
        if (seg(path, "/api/v1/files")) {
            return !seg(path, "/api/v1/files/simple");
        }
        for (String pub : PUBLIC_PREFIXES) {
            if (seg(path, pub)) {
                return false;
            }
        }
        for (String p : PROTECTED_PREFIXES) {
            if (seg(path, p)) {
                return true;
            }
        }
        return false;
    }
}

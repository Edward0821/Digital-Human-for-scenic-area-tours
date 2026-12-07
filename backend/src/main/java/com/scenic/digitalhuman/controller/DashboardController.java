package com.scenic.digitalhuman.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.scenic.digitalhuman.common.Result;
import com.scenic.digitalhuman.service.DashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 大屏真数据接口（第十三周追加三 RPT-3/4）。
 *
 * 权限：ADMIN 专用（@SaCheckPermission("rpt:view")），
 * 与路由拦截器 PROTECTED_PREFIXES 里的 /api/v1/dashboard 双保险。
 *
 * 口径：前端 api/dashboard.js 预留的字段就是这里的出参——
 * realtime → { pv, totalQa, avgLatency }
 * trends   → { daily:[{date,count}], satisfaction:{good,bad} }
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/admin/dashboard")
public class DashboardController {

    private final DashboardService dashboardService;

    /** RPT-3 实时数据：今日 PV / 累计问答数 / 平均延迟 */
    @SaCheckPermission("rpt:view")
    @GetMapping("/realtime")
    public Result<Map<String, Object>> realtime() {
        return Result.success(dashboardService.realtime());
    }

    /** RPT-4 趋势数据：近 7 天问答量 + 满意度分布 */
    @SaCheckPermission("rpt:view")
    @GetMapping("/trends")
    public Result<Map<String, Object>> trends() {
        return Result.success(dashboardService.trends());
    }
}

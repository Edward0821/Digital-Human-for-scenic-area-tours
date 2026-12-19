package com.scenic.digitalhuman.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.common.Result;
import com.scenic.digitalhuman.service.DashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 大屏真数据接口（第十三周追加三 RPT-3/4 + 第十五周追加B RPT-5~7）。
 *
 * 权限：ADMIN 专用（@SaCheckPermission("rpt:view")），
 * 与路由拦截器 PROTECTED_PREFIXES 里的 /api/v1/dashboard 双保险。
 *
 * 口径：前端 api/dashboard.js / api/report.js 的字段就是这里的出参——
 * realtime → { pv, totalQa, avgLatency }
 * trends   → { daily:[{date,count}], satisfaction:{good,bad} }
 * satisfactionSummary → { total, good, bad, goodRate }
 * satisfactionTrend   → { days, list:[{date,good,bad,total}] }
 * negativeQuestions   → { list:[{question,badCount,lastAt}] }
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

    /** RPT-5 满意度总览（第十五周追加B）：全量 GOOD/BAD 计数 */
    @SaCheckPermission("rpt:view")
    @GetMapping("/satisfaction-summary")
    public Result<Map<String, Object>> satisfactionSummary() {
        return Result.success(dashboardService.satisfactionSummary());
    }

    /** RPT-6 满意度按日趋势（第十五周追加B）：days 缺省 14、上限 30 */
    @SaCheckPermission("rpt:view")
    @GetMapping("/satisfaction-trend")
    public Result<Map<String, Object>> satisfactionTrend(
            @RequestParam(defaultValue = "14") int days) {
        if (days < 1 || days > 30) {
            throw new BizException(ErrorCode.BAD_PARAM, "days 范围 1~30");
        }
        return Result.success(dashboardService.satisfactionTrend(days));
    }

    /** RPT-7 差评问题 TopN（第十五周追加B）：limit 缺省 5、上限 20 */
    @SaCheckPermission("rpt:view")
    @GetMapping("/negative-questions")
    public Result<Map<String, Object>> negativeQuestions(
            @RequestParam(defaultValue = "5") int limit) {
        if (limit < 1 || limit > 20) {
            throw new BizException(ErrorCode.BAD_PARAM, "limit 范围 1~20");
        }
        return Result.success(dashboardService.negativeQuestions(limit));
    }
}

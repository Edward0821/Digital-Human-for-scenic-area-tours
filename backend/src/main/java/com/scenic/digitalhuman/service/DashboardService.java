package com.scenic.digitalhuman.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.scenic.digitalhuman.entity.QaRecord;
import com.scenic.digitalhuman.mapper.QaRecordMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 大屏真数据服务（第十三周追加三 RPT-3/4）。
 *
 * 数据来源两条：
 * - 今日 PV：Redis 计数键 scenic:counter:pv:{yyyyMMdd}，QA-1/WS 每次提问 INCR（实时、原子）
 * - 问答数/延迟/趋势/满意度：MySQL qa_record 按 created_at 聚合
 *
 * 为什么分钟级刷新（决策 16）：大屏是"看趋势"不是"看瞬时"，60s 拉一次足够；
 * 秒级刷新既无决策价值又徒增 DB 压力。重聚合不在每次请求里做——
 * 已有的 DashboardStatsTask 每 5 分钟预聚合今日数据进 Redis，本服务读现成值 +
 * 近 7 天趋势（7 天数据量小，一次 group by 毫秒级）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DashboardService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ISO_LOCAL_DATE;
    /** RPT-7 lastAt 出参格式（追加B） */
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final QaRecordMapper qaRecordMapper;
    private final StringRedisTemplate redis;

    /** RPT-3：今日 PV + 累计问答数 + 平均延迟 */
    public Map<String, Object> realtime() {
        String today = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        String pvKey = "scenic:counter:pv:" + today;

        long pv = 0;
        try {
            String v = redis.opsForValue().get(pvKey);
            pv = v == null ? 0 : Long.parseLong(v);
        } catch (Exception e) {
            log.warn("[RPT-3] 读今日 PV 失败，按 0 处理：{}", e.getMessage());
        }

        // SQL 聚合替代"全表拉内存"：totalQa 用 COUNT，平均延迟用 AVG（答辩口径：
        // 大屏接口是高频轮询口（60s），聚合下推到 MySQL 是分内事，数据量涨十倍也不变慢）
        Long totalQa = qaRecordMapper.selectCount(null);
        double avgLatency = 0.0;
        List<Map<String, Object>> agg = qaRecordMapper.selectMaps(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<QaRecord>()
                        .select("COALESCE(AVG(latency_ms), 0) AS avg_latency")
                        .isNotNull("latency_ms"));
        if (!agg.isEmpty() && agg.get(0).get("avg_latency") != null) {
            avgLatency = ((Number) agg.get(0).get("avg_latency")).doubleValue();
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pv", pv);                                        // 今日提问次数（Redis INCR）
        data.put("totalQa", totalQa);                              // 累计问答数（COUNT 聚合）
        data.put("avgLatency", Math.round(avgLatency * 10) / 10.0); // 平均延迟 ms，保留 1 位
        return data;
    }

    /** RPT-4：近 7 天问答量按天聚合 + 满意度 GOOD/BAD 分布 */
    public Map<String, Object> trends() {
        LocalDate today = LocalDate.now();
        LocalDate start = today.minusDays(6);   // 含今天共 7 天

        List<QaRecord> rows = qaRecordMapper.selectList(new LambdaQueryWrapper<QaRecord>()
                .select(QaRecord::getCreatedAt, QaRecord::getSatisfaction)
                .ge(QaRecord::getCreatedAt, start.atStartOfDay())
                .lt(QaRecord::getCreatedAt, today.plusDays(1).atStartOfDay()));

        // 近 7 天每天一条，无数据的天补 0（前端折线不断档）；按日期从旧到新排
        Map<String, Integer> byDay = new LinkedHashMap<>();
        for (int i = 0; i <= 6; i++) {
            byDay.put(start.plusDays(i).format(DAY), 0);
        }
        long good = 0;
        long bad = 0;
        for (QaRecord r : rows) {
            if (r.getCreatedAt() != null) {
                String d = r.getCreatedAt().toLocalDate().format(DAY);
                byDay.merge(d, 1, Integer::sum);
            }
            if ("GOOD".equals(r.getSatisfaction())) good++;
            else if ("BAD".equals(r.getSatisfaction())) bad++;
        }

        List<Map<String, Object>> daily = new ArrayList<>();
        byDay.forEach((date, count) -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("date", date);
            item.put("count", count);
            daily.add(item);
        });

        Map<String, Object> satisfaction = new LinkedHashMap<>();
        satisfaction.put("good", good);
        satisfaction.put("bad", bad);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("daily", daily);                 // [{date:"2026-12-01", count:12}, ...]
        data.put("satisfaction", satisfaction);   // {good:8, bad:2}
        return data;
    }

    /**
     * RPT-5：全量满意度总览（第十五周追加B，K2005XF 自研实现）。
     * total 只统计已评价记录（GOOD/BAD），与 RPT-6 按日 total 同口径；
     * 区别于 trends() 的"近 7 天"窗口——报告页的好评率是全量口径（验收：与 QA-2 实测一致）。
     */
    public Map<String, Object> satisfactionSummary() {
        // 聚合下推 MySQL（与 realtime() 的 AVG 同口径）：一次 COUNT + 条件 SUM，不拉全表进内存
        List<Map<String, Object>> agg = qaRecordMapper.selectMaps(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<QaRecord>()
                        .select("COUNT(satisfaction) AS total",
                                "COALESCE(SUM(satisfaction = 'GOOD'), 0) AS good",
                                "COALESCE(SUM(satisfaction = 'BAD'), 0) AS bad"));
        long total = 0;
        long good = 0;
        long bad = 0;
        if (!agg.isEmpty() && agg.get(0).get("total") != null) {
            Map<String, Object> row = agg.get(0);
            total = ((Number) row.get("total")).longValue();
            good = ((Number) row.getOrDefault("good", 0)).longValue();
            bad = ((Number) row.getOrDefault("bad", 0)).longValue();
        }
        long rated = good + bad;
        long goodRate = rated == 0 ? 0 : Math.round(good * 100.0 / rated);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", total);        // 已评价记录数（GOOD+BAD；未评价 NULL 不计入）
        data.put("good", good);
        data.put("bad", bad);
        data.put("goodRate", goodRate);  // 好评率百分整数（BR-10）；无评价为 0，前端按空态显示"暂无"
        return data;
    }

    /** RPT-6：近 days 天满意度按日聚合（第十五周追加B）。缺日补 0（前端柱图不断档），按日期从旧到新排 */
    public Map<String, Object> satisfactionTrend(int days) {
        LocalDate today = LocalDate.now();
        LocalDate start = today.minusDays(days - 1L);   // 含今天共 days 天

        // DATE(created_at) 分组：idx_created_at 先按时间窗收敛行数，课设体量毫秒级
        List<Map<String, Object>> rows = qaRecordMapper.selectMaps(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<QaRecord>()
                        .select("DATE(created_at) AS d",
                                "COALESCE(SUM(satisfaction = 'GOOD'), 0) AS good",
                                "COALESCE(SUM(satisfaction = 'BAD'), 0) AS bad",
                                "COUNT(satisfaction) AS total")
                        .ge("created_at", start.atStartOfDay())
                        .lt("created_at", today.plusDays(1).atStartOfDay())
                        .groupBy("DATE(created_at)"));

        // 近 days 天每天一条，无数据的天补 0；按日期从旧到新排（与 trends() 同款手法）
        Map<String, Map<String, Object>> byDay = new LinkedHashMap<>();
        for (int i = 0; i < days; i++) {
            String key = start.plusDays(i).format(DAY);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("date", key);
            item.put("good", 0L);
            item.put("bad", 0L);
            item.put("total", 0L);
            byDay.put(key, item);
        }
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = byDay.get(String.valueOf(row.get("d"))); // java.sql.Date.toString()=yyyy-MM-dd
            if (item == null) {
                continue;   // 时区/脏数据防护：窗口外日期丢弃
            }
            item.put("good", ((Number) row.getOrDefault("good", 0)).longValue());
            item.put("bad", ((Number) row.getOrDefault("bad", 0)).longValue());
            item.put("total", ((Number) row.getOrDefault("total", 0)).longValue());
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("days", days);
        data.put("list", new ArrayList<>(byDay.values()));   // [{date:"2026-12-05", good:2, bad:1, total:3}, ...]
        return data;
    }

    /** RPT-7：差评问题 TopN（第十五周追加B）。按 question 文本聚合 BAD 评价——差评 × 热门交叉分析的数据源 */
    public Map<String, Object> negativeQuestions(int limit) {
        List<Map<String, Object>> rows = qaRecordMapper.selectMaps(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<QaRecord>()
                        .select("question", "COUNT(*) AS bad_count", "MAX(created_at) AS last_at")
                        .eq("satisfaction", "BAD")
                        .groupBy("question")
                        .orderByDesc("bad_count")       // ORDER BY 别名（MySQL 支持），比 COUNT(*) 直排稳
                        .last("LIMIT " + limit));       // limit 已由 controller 校验 1~20，无注入面

        List<Map<String, Object>> list = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("question", row.get("question"));
            item.put("badCount", ((Number) row.getOrDefault("bad_count", 0)).longValue());
            Object lastAt = row.get("last_at");
            String lastAtStr = null;
            if (lastAt instanceof java.time.LocalDateTime) {
                lastAtStr = ((java.time.LocalDateTime) lastAt).format(TIME_FMT);
            } else if (lastAt != null) {
                lastAtStr = String.valueOf(lastAt);     // 兼容驱动返回 Timestamp/字符串的形态
            }
            item.put("lastAt", lastAtStr);
            list.add(item);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", list);   // [{question:"...", badCount:3, lastAt:"2026-12-18 10:21:05"}, ...]
        return data;
    }
}

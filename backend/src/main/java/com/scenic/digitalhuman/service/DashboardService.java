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
}

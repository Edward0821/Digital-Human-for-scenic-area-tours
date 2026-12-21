package com.scenic.digitalhuman.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.entity.ScenicSpot;
import com.scenic.digitalhuman.mapper.ScenicSpotMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 景点查询服务（SPOT-1 列表 / SPOT-2 详情，第十三周追加任务二）。
 *
 * 契约锚点（《接口设计说明书》5.4 04-景点路线 SPOT，接口清单 v1.6 模块 4）：
 * - 出参字段名按契约用 spot_id / image_url / created_at（snake_case），其余接口历史原因 camelCase 不改；
 * - spot_id 一律转字符串返回：JS Number 超过 2^53 丢精度，雪花/自增大 id 直传前端会变值（防 2^53 口径）；
 * - 分页严格按契约 1.4：page/size 入参，total + has_more + list 出参；
 * - 只读模块：无新增/修改入口（scenic_spot 数据由 03_init_data.sql 预置，后台无维护页面）；
 * - ES 搜索共用本表（SearchService 数据源），本服务不做任何写操作，避免影响 binlog 同步链路。
 */
@Service
@RequiredArgsConstructor
public class SpotService {

    /** 单页上限：防 size 传 99999 拖库（接口清单 v1.6 通用约定：size ≤ 100） */
    private static final long MAX_SIZE = 100;

    private final ScenicSpotMapper scenicSpotMapper;

    /**
     * SPOT-1 景点列表：分页 + name 关键词过滤（DDL 无 category 字段）。
     *
     * @param name 名称模糊关键词（NULL/空白忽略）
     * @param page 页码（从 1 起，非法值兜底为 1）
     * @param size 页大小（1~100，非法值兜底 10 / 截断 100）
     * @param sort 排序：name=按名称升序，其余按 id 升序（预置数据即展示顺序）
     */
    public Map<String, Object> list(String name, long page, long size, String sort) {
        long p = Math.max(page, 1);
        long s = size <= 0 ? 10 : Math.min(size, MAX_SIZE);

        LambdaQueryWrapper<ScenicSpot> query = new LambdaQueryWrapper<>();
        if (name != null && !name.isBlank()) {
            query.like(ScenicSpot::getName, name.trim());
        }
        if ("name".equals(sort)) {
            query.orderByAsc(ScenicSpot::getName);
        } else {
            query.orderByAsc(ScenicSpot::getId);
        }

        Page<ScenicSpot> pageResult = scenicSpotMapper.selectPage(new Page<>(p, s), query);
        List<Map<String, Object>> list = new ArrayList<>();
        for (ScenicSpot spot : pageResult.getRecords()) {
            list.add(toContractItem(spot));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", pageResult.getTotal());
        result.put("has_more", pageResult.getCurrent() < pageResult.getPages());
        result.put("list", list);
        return result;
    }

    /**
     * SPOT-2 景点详情：按 id 查单个景点；404 → 20006（契约表 5-55）。
     *
     * @param spotId 路径参数（字符串进字符串出，防 2^53；非数字视为参数错）
     */
    public Map<String, Object> detail(String spotId) {
        long id;
        try {
            id = Long.parseLong(spotId);
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.BAD_PARAM, "spot_id 必须为数字字符串：" + spotId);
        }
        ScenicSpot spot = scenicSpotMapper.selectById(id);
        if (spot == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "景点不存在：" + spotId);
        }
        return toContractItem(spot);
    }

    /** 实体 → 契约出参（spot_id 字符串化；字段顺序与契约示例一致） */
    private Map<String, Object> toContractItem(ScenicSpot spot) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("spot_id", String.valueOf(spot.getId()));
        item.put("name", spot.getName());
        item.put("intro", spot.getIntro());
        item.put("history", spot.getHistory());
        item.put("culture", spot.getCulture());
        item.put("image_url", spot.getImageUrl());
        item.put("coordinates", spot.getCoordinates());
        item.put("created_at", spot.getCreatedAt());
        return item;
    }
}

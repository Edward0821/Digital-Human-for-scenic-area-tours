package com.scenic.digitalhuman.controller;

import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.common.Result;
import com.scenic.digitalhuman.entity.SysDict;
import com.scenic.digitalhuman.service.DictService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 字典管理读接口（卡 A-3 / 契约模块 09 DICT-1）：GET /api/v1/dicts/{dictType}。
 *
 * 契约口径：
 * - 公开接口（游客下拉也要用，SaTokenConfig 白名单已预留 /api/v1/dicts）；
 * - 出参 { list: [{ code, name, sort }] }，只含启用项，按 sort 升序——前端下拉直接渲染；
 * - dict_type 白名单校验（10001）：合法类型 = 种子数据里实际存在的五类；
 *   合法类型但无数据返回空 list（前端渲染空下拉），不报错。
 *
 * 演示画面：管理端改 sys_dict（增/停用字典项）→ 前端下拉即时生效——公共功能字典化，不硬编码。
 */
@RestController
@RequestMapping("/api/v1/dicts")
@RequiredArgsConstructor
public class DictController {

    /** 合法字典类型白名单 = sys_dict 种子数据实际存在的类型（新增类型时同步维护） */
    private static final Set<String> DICT_TYPES = Set.of(
            "INTEREST_TAG", "DOC_TYPE", "VOICE_STYLE", "DH_APPEARANCE", "DH_OUTFIT");

    private final DictService dictService;

    @GetMapping("/{dictType}")
    public Result<Map<String, Object>> byType(@PathVariable String dictType) {
        if (dictType == null || !DICT_TYPES.contains(dictType)) {
            throw new BizException(ErrorCode.BAD_PARAM,
                    "字典类型不合法，可选值：" + String.join("/", DICT_TYPES));
        }
        List<SysDict> items = dictService.listByType(dictType);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", items.stream().map(d -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", d.getCode());
            item.put("name", d.getName());
            item.put("sort", d.getSort());
            return item;
        }).toList());
        return Result.success(data);
    }
}

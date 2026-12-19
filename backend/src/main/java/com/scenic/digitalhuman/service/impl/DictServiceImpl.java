package com.scenic.digitalhuman.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.scenic.digitalhuman.entity.SysDict;
import com.scenic.digitalhuman.mapper.SysDictMapper;
import com.scenic.digitalhuman.service.DictService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 通用字典服务实现（卡 A-3）。
 *
 * 设计取舍（答辩讲点）：字典查询【不加缓存、每次直查 DB】——
 * 1. 字典表数据量小（单类型 < 20 行、索引命中），直查成本可忽略；
 * 2. "管理端改字典 → 前端下拉即时生效"是评分演示画面，一旦加缓存就要处理失效问题，
 *    课设规模下直接查库是最简单且语义最正确的方案（改完立刻可见，无一致性窗口）。
 */
@Service
@RequiredArgsConstructor
public class DictServiceImpl implements DictService {

    private final SysDictMapper sysDictMapper;

    @Override
    public List<SysDict> listByType(String dictType) {
        return sysDictMapper.selectList(new LambdaQueryWrapper<SysDict>()
                .eq(SysDict::getDictType, dictType)
                .eq(SysDict::getStatus, 1)
                .orderByAsc(SysDict::getSort));
    }
}

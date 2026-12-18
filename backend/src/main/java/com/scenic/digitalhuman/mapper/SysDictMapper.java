package com.scenic.digitalhuman.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.scenic.digitalhuman.entity.SysDict;
import org.apache.ibatis.annotations.Mapper;

/**
 * 通用字典 Mapper（卡 A-3）——MyBatis-Plus BaseMapper 已覆盖按类型查询，无需手写 SQL。
 */
@Mapper
public interface SysDictMapper extends BaseMapper<SysDict> {
}

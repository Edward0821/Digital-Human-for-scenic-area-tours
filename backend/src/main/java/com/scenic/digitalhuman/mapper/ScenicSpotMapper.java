package com.scenic.digitalhuman.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.scenic.digitalhuman.entity.ScenicSpot;
import org.apache.ibatis.annotations.Mapper;

/** 景点 Mapper（ES 全量同步的数据源） */
@Mapper
public interface ScenicSpotMapper extends BaseMapper<ScenicSpot> {
}

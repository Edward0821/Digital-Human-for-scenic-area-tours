package com.scenic.digitalhuman.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.scenic.digitalhuman.entity.QaRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface QaRecordMapper extends BaseMapper<QaRecord> {

    /**
     * 查会话当前最大 seq（发号器初始化用）。
     * Redis 发号器重启归零时，用它兜底续号——否则新消息 seq 回退，
     * 会被前端"seq <= 游标"的重复判定丢弃（实测踩坑两次后根治）。
     */
    @Select("SELECT COALESCE(MAX(seq), 0) FROM qa_record WHERE session_id = #{sessionId}")
    long selectMaxSeq(@Param("sessionId") String sessionId);
}

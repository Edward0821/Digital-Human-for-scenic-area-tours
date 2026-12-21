package com.scenic.digitalhuman.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 通用字典（卡 A-3 / 契约模块 09 DICT-1）。
 * 用途：兴趣标签 / 文档类型 / 数字人形象 / 声音风格等可配置枚举——"公共功能字典化，不硬编码"。
 * 表结构：uk_type_code 保证 (dict_type, code) 唯一；status=1 启用 / 0 停用。
 */
@Data
@TableName("sys_dict")
public class SysDict {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 字典类型（INTEREST_TAG/DOC_TYPE/VOICE_STYLE/DH_APPEARANCE/DH_OUTFIT） */
    private String dictType;

    /** 类型内唯一编码（前端提交用） */
    private String code;

    /** 显示名（前端下拉展示用） */
    private String name;

    /** 排序号（下拉顺序） */
    private Integer sort;

    /** 状态（1 启用 / 0 停用） */
    private Integer status;

    private LocalDateTime createdAt;
}

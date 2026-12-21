package com.scenic.digitalhuman.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 景点实体（scenic_spot 表，脚本预置数据，SPOT 模块只读）。
 * ES 全文搜索的数据源：name/intro/history/culture 四个文本字段参与 IK 分词检索。
 */
@Data
@TableName("scenic_spot")
public class ScenicSpot {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 景点名称（唯一） */
    private String name;

    /** 简介 */
    private String intro;

    /** 历史沿革 */
    private String history;

    /** 文化特色 */
    private String culture;

    /** 图片地址 */
    private String imageUrl;

    /** 坐标（lat,lng） */
    private String coordinates;

    private LocalDateTime createdAt;
}

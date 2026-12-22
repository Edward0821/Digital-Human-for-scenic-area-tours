package com.scenic.digitalhuman.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 交互日志表（需求文档"全量交互留痕"）。
 *
 * 与 qa_record 同链路写入：qa_record 记"问了什么/答了什么"（内容留痕），
 * conversation_log 记"这次交互的类型与耗时"（体验留痕）——延迟指标、交互方式
 * （VOICE/TEXT/IMAGE）的统计源，Kafka 消费落库时同步写入，无独立采集链路。
 * 匿名游客 user_id 为 NULL，会话以前端 UUID（session_id）关联。
 */
@Data
@TableName("conversation_log")
public class ConversationLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 会话标识（前端 UUID，与 qa_record.session_id 同源） */
    private String sessionId;

    /** 交互用户标识（匿名 NULL，逻辑外键 -> sys_user.id） */
    private Long userId;

    /** 交互类型（VOICE / TEXT / IMAGE） */
    private String interactionType;

    /** 交互时延毫秒（提问至回答完成） */
    private Integer latencyMs;

    /** 是否成功（1 成功 / 0 失败） */
    private Integer success;

    /** 交互时间（不设值，由数据库 DEFAULT CURRENT_TIMESTAMP 生成） */
    private LocalDateTime createdAt;
}

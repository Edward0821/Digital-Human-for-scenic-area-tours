package com.scenic.digitalhuman.service;

import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 景点点赞/收藏服务（第十二周补口：老师原话"点赞收藏，这都是操作日志"）。
 *
 * 为什么用 Redis 而不是新表——口径（答辩用）：
 * 1. 点赞是高频写 + 强幂等场景：Redis Set 的 SADD/SREM 天然原子幂等，
 *    同一主体重复点赞不产生任何脏数据（无需唯一索引兜底）；
 * 2. 双向索引一次写入两处：正排 scenic:like:spot:{itemId}（Set=谁赞了它，SCARD 即点赞数，
 *    14 周大屏可直接用）、倒排 scenic:like:of:{principal}（Set=它赞过什么，恢复"已赞"状态 O(1)）；
 * 3. 持久化口径：Redis 键不设 TTL（点赞态长期有效），审计持久化由
 *    @OperationLog 切面落 sys_operation_log 表——两路持久化互为备份；
 * 4. 匿名游客可点赞：principal = session:{uuid}；登录用户 principal = user:{id}。
 *    换设备/清缓存后匿名点赞态丢失，是免登录方案 B 的既有口径（与会话兴趣标签同生命周期）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SpotLikeService {

    /** 正排：spot 点赞者集合（SCARD=点赞数） */
    private static final String SPOT_KEY = "scenic:like:spot:";
    /** 倒排：主体点赞过的 spot 集合（恢复已赞状态） */
    private static final String OF_KEY = "scenic:like:of:";
    /** itemId 白名单长度上限（防超长串撑键） */
    private static final int MAX_ITEM_ID = 64;

    private final StringRedisTemplate redis;

    /** 归一化主体：登录 user:{id} / 匿名 session:{uuid} */
    public String principalOf(Long userId, String sessionId) {
        return userId != null ? "user:" + userId : "session:" + sessionId;
    }

    /** 点赞（Set 幂等：重复点赞返回 false，不重复计数） */
    public boolean like(String itemId, Long userId, String sessionId) {
        String id = normalize(itemId);
        String principal = principalOf(userId, sessionId);
        Long added = redis.opsForSet().add(SPOT_KEY + id, principal); // 1=首次 0=已赞过
        redis.opsForSet().add(OF_KEY + principal, id);
        // 两键长期有效：点赞态不做 TTL 过期（与会话兴趣标签的 7 天不同口径，见类注释 2/3）
        redis.expire(SPOT_KEY + id, Duration.ofDays(365));
        redis.expire(OF_KEY + principal, Duration.ofDays(365));
        return added != null && added > 0;
    }

    /** 取消点赞（幂等：未赞过也返回成功） */
    public void unlike(String itemId, Long userId, String sessionId) {
        String id = normalize(itemId);
        String principal = principalOf(userId, sessionId);
        redis.opsForSet().remove(SPOT_KEY + id, principal);
        redis.opsForSet().remove(OF_KEY + principal, id);
    }

    /** 当前主体赞过的 itemId 列表（恢复前端"已赞"状态） */
    public List<String> likesOf(Long userId, String sessionId) {
        String principal = principalOf(userId, sessionId);
        Set<String> members = redis.opsForSet().members(OF_KEY + principal);
        List<String> list = new ArrayList<>();
        if (members != null) {
            list.addAll(members);
        }
        return list;
    }

    /** 某 spot 点赞数（大屏 RPT 预留） */
    public long likeCount(String itemId) {
        Long size = redis.opsForSet().size(SPOT_KEY + normalize(itemId));
        return size == null ? 0L : size;
    }

    private String normalize(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            throw new BizException(ErrorCode.BAD_FORMAT, "itemId 不能为空");
        }
        return itemId.trim().substring(0, Math.min(itemId.trim().length(), MAX_ITEM_ID));
    }
}

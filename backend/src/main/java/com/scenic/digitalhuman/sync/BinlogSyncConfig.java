package com.scenic.digitalhuman.sync;

import com.github.shyiko.mysql.binlog.BinaryLogClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * binlog 订阅连接配置（binlog→Kafka→ES 增量同步链路，第十三周任务收尾）。
 *
 * 复用 datasource 的连接串与凭据（不新增密码面）：解析 jdbc:mysql://host:port/db
 * 得到 binlog 订阅地址。server_id 必须全局唯一（MySQL 用它区分从库）——不能与本机
 * MySQL 的 server_id 及其他从库重复，默认 18401。
 *
 * keepAlive：连接断开（MySQL 重启/网络抖动）自动重连并从上次位点续传，不丢事件；
 * 连接失败只记日志不影响主服务——增量同步挂了还有全量同步兜底，架构上不做单点依赖。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.search.sync.binlog-enabled", havingValue = "true")
public class BinlogSyncConfig {

    /** 从 JDBC URL 提取 host:port（jdbc:mysql://host:port/db?params） */
    private static final Pattern URL_PATTERN =
            Pattern.compile("jdbc:mysql://([^:/]+):(\\d+)/");

    private final ScenicSpotBinlogListener listener;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Value("${spring.datasource.username:root}")
    private String username;

    @Value("${spring.datasource.password:}")
    private String password;

    @Value("${app.search.sync.server-id:18401}")
    private long serverId;

    private BinaryLogClient client;

    @PostConstruct
    public void start() {
        Matcher m = URL_PATTERN.matcher(datasourceUrl);
        if (!m.find()) {
            log.error("[binlog同步] 无法从 datasource.url 解析 host:port，增量同步未启动：{}", datasourceUrl);
            return;
        }
        String host = m.group(1);
        int port = Integer.parseInt(m.group(2));

        client = new BinaryLogClient(host, port, username, password);
        client.setServerId(serverId);
        client.setKeepAlive(true); // 断线自动重连 + 从上次位点续传（keepAliveInterval 默认 3s 探活）
        client.registerEventListener(listener);
        // shyiko 0.21：LifecycleListener 是抽象类（非接口），只能匿名子类不能用 lambda
        client.registerLifecycleListener(new BinaryLogClient.LifecycleListener() {
            @Override
            public void onConnect(BinaryLogClient c) {
                log.info("[binlog同步] 已连上 MySQL binlog（binlog 文件：{}，位点 {}）",
                        c.getBinlogFilename(), c.getBinlogPosition());
            }

            @Override
            public void onDisconnect(BinaryLogClient c) {
                log.warn("[binlog同步] binlog 连接断开（keepAlive 将自动重连续传）");
            }

            @Override
            public void onEventDeserializationFailure(BinaryLogClient c, Exception ex) {
                log.error("[binlog同步] 事件反序列化失败：{}", ex.getMessage());
            }

            @Override
            public void onCommunicationFailure(BinaryLogClient c, Exception ex) {
                log.error("[binlog同步] binlog 通信异常（keepAlive 将自动重连）：{}", ex.getMessage());
            }
        });

        Thread t = new Thread(() -> {
            try {
                // connect() 阻塞监听 binlog 流；keepAlive 负责断线重连
                client.connect();
            } catch (Exception e) {
                log.error("[binlog同步] 订阅 MySQL binlog 失败（增量同步不可用，全量同步不受影响）", e);
            }
        }, "binlog-sync-client");
        t.setDaemon(true);
        t.start();
        log.info("[binlog同步] 已启动：伪装从库 server_id={} 订阅 {}:{} 的 scenic_tour.scenic_spot 行事件",
                serverId, host, port);
    }

    @PreDestroy
    public void stop() {
        if (client != null) {
            try {
                client.disconnect();
            } catch (Exception ignore) {
                // 关闭阶段的连接异常无需处理
            }
        }
    }
}

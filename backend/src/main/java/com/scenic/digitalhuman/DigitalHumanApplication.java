package com.scenic.digitalhuman;

import com.ulisesbocchio.jasyptspringboot.annotation.EnableEncryptableProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 开启定时任务调度（第十二周 A3）：配合 SchedulerConfig 的 4 线程池跑三个 cron 任务 */
// 卡 A-4：jasypt 属性加密。jasypt-spring-boot 3.0.5 的 spring.factories 自动装配 Boot 3 不再读取，
// 手动挂 @EnableEncryptableProperties 激活 ENC() 解析——application-local.yml 的 DB 密码已加密，
// 解密盐钥走环境变量 JASYPT_ENCRYPTOR_PASSWORD（不入库，安全策略考核点 1）
@EnableScheduling
@EnableEncryptableProperties
@SpringBootApplication
public class DigitalHumanApplication {

    public static void main(String[] args) {
        SpringApplication.run(DigitalHumanApplication.class, args);
    }
}

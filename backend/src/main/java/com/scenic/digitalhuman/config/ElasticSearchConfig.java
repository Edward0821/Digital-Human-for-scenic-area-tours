package com.scenic.digitalhuman.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * ES 客户端配置（第十三周全文搜索）。
 *
 * 用 Spring 自带 RestClient 直调 ES REST API（9200），不引入 elasticsearch-java——
 * 其传递依赖在国内镜像下载失败/构件残缺（详见 pom 注释）。DSL JSON 直接构造，
 * 与 Kibana Dev Tools 演示脚本一一对应（答辩可对着请求体讲倒排检索）。
 */
@Configuration
public class ElasticSearchConfig {

    @Value("${app.search.es-url:http://localhost:9200}")
    private String esUrl;

    @Bean
    public RestClient esRestClient() {
        return RestClient.builder()
                .baseUrl(esUrl)
                .build();
    }
}

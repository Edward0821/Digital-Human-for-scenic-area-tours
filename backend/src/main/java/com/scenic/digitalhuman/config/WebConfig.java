package com.scenic.digitalhuman.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 跨域配置：放行前端本地开发地址（Vite 默认 5173 端口）与静态演示入口（本机 Nginx 8090）。
 *
 * 为什么要放 8090——同源请求也会被 CORS 白名单误杀（12-29 浏览器实测踩坑）：
 * 现代浏览器对同源 POST 同样发送 Origin 头，Spring 的 CorsRegistry 一旦对路径
 * 配置了 origin 白名单，就会对携带 Origin 的请求做检查。8090 静态页经 Nginx 反代
 * /api 到 8080，虽然物理上同源，Origin 却是 http://localhost:8090——不在白名单
 * 即被拒（"Invalid CORS request"），表现为 8090 下所有登录/写操作 403。
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("http://localhost:5173", "http://127.0.0.1:5173",
                        "http://localhost:8090", "http://127.0.0.1:8090")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)
                .maxAge(3600);
    }
}

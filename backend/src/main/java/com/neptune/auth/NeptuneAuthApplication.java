package com.neptune.auth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Neptune 卡密代理与验证后端启动类。
 *
 * 端口 8081，与段位查询后端（8080）分开部署。
 */
@SpringBootApplication
@EnableScheduling
public class NeptuneAuthApplication {

    public static void main(String[] args) {
        SpringApplication.run(NeptuneAuthApplication.class, args);
    }
}

package com.community.life;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 面向社区用户的生活服务平台。
 * <p>
 * EnableScheduling 用于：超时关单扫描、本地消息表补偿投递。
 */
@EnableScheduling
@MapperScan("com.community.life.mapper")
@SpringBootApplication
public class CommunityLifeApplication {

    public static void main(String[] args) {
        SpringApplication.run(CommunityLifeApplication.class, args);
    }
}

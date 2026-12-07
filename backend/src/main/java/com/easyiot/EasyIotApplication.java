package com.easyiot;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * EasyIoT 平台后端启动类
 * 内嵌 MQTT Broker(Moquette) + REST + WebSocket 实时推送
 */
@SpringBootApplication
@EnableScheduling
@MapperScan("com.easyiot.mapper")
public class EasyIotApplication {

    public static void main(String[] args) {
        SpringApplication.run(EasyIotApplication.class, args);
    }
}

package com.yuezheng;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan("com.yuezheng.mapper")
public class YuezhengApplication {
    public static void main(String[] args) {
        SpringApplication.run(YuezhengApplication.class, args);
    }
}

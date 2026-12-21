package com.zkw.badminton;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan("com.zkw.badminton.mapper")
public class BadmintonBookingApplication {
    public static void main(String[] args) {
        SpringApplication.run(BadmintonBookingApplication.class, args);
    }
}

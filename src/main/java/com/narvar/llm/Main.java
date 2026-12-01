package com.narvar.llm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "com.narvar")
public class Main {
    public static void main(String[] args) {
        SpringApplication.run(Main.class, args);
    }
}

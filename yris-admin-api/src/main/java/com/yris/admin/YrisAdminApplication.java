package com.yris.admin;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 어드민 서버 — 생성 요청·검수·게시. 패키지·클래스 네이밍은 backend-module.md §3(단축명 admin)을 따른다. */
@SpringBootApplication
public class YrisAdminApplication {

  public static void main(String[] args) {
    SpringApplication.run(YrisAdminApplication.class, args);
  }
}

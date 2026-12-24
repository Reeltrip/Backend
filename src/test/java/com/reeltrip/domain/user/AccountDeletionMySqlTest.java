package com.reeltrip.domain.user;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

/** 실제 MySQL(docs/schema.sql 외래 키)에서 탈퇴 삭제 순서를 확인해요. 로컬 MySQL 주소를 줄 때만 돌아요. */
@SpringBootTest(properties = {
        "spring.datasource.url=${REELTRIP_ACCOUNT_MYSQL_URL}", "spring.datasource.username=root",
        "spring.datasource.password=", "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@EnabledIfEnvironmentVariable(named = "REELTRIP_ACCOUNT_MYSQL_URL",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/reeltrip_account.*")
class AccountDeletionMySqlTest extends AccountDeletionTest { }

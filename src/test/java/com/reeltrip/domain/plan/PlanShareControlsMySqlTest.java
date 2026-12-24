package com.reeltrip.domain.plan;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

/** schema.sql(+ 008)로 만든 실제 MySQL에서 공유 끄기를 확인해요. 로컬 MySQL 주소를 줄 때만 돌아요. */
@SpringBootTest(properties = {
        "app.share.base-url=https://wayvi.test/",
        "spring.datasource.url=${REELTRIP_SHARE_MYSQL_URL}", "spring.datasource.username=root",
        "spring.datasource.password=", "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@EnabledIfEnvironmentVariable(named = "REELTRIP_SHARE_MYSQL_URL",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/reeltrip_share.*")
class PlanShareControlsMySqlTest extends PlanShareControlsTest { }

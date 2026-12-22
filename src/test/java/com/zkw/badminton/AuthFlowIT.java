package com.zkw.badminton;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 全上下文集成测试：真实 Spring 容器 + 本机 MySQL + 本机 Redis，只读业务数据，仅写入/删除一个登录 token。
 * 默认不随 mvn test 运行（类名 *IT 且需 RUN_IT=1）；运行方式见 scripts/run_it.ps1。
 */
@EnabledIfEnvironmentVariable(named = "RUN_IT", matches = "1")
@SpringBootTest(properties = "booking.stream.enabled=false")
@AutoConfigureMockMvc
class AuthFlowIT {

    @Autowired MockMvc mvc;

    @Test
    void loginAccessForbiddenAndLogoutAgainstRealRedis() throws Exception {
        mvc.perform(get("/api/bookings/user/990001")).andExpect(status().isUnauthorized());

        MvcResult r = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":990001}"))
                .andExpect(status().isOk()).andReturn();
        Matcher m = Pattern.compile("\"token\":\"([0-9a-f]+)\"").matcher(r.getResponse().getContentAsString());
        assertTrue(m.find(), "login response should contain token");
        String auth = "Bearer " + m.group(1);

        mvc.perform(get("/api/bookings/user/990001").header("Authorization", auth)).andExpect(status().isOk());
        mvc.perform(get("/api/bookings/user/990002").header("Authorization", auth)).andExpect(status().isForbidden());

        mvc.perform(post("/api/auth/logout").header("Authorization", auth)).andExpect(status().isOk());
        mvc.perform(get("/api/bookings/user/990001").header("Authorization", auth)).andExpect(status().isUnauthorized());
    }
}

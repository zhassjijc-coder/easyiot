package com.easyiot.controller;

import com.easyiot.auth.JwtUtil;
import com.easyiot.common.GlobalExceptionHandler;
import com.easyiot.mapper.UserMapper;
import com.easyiot.service.DeviceService;
import com.easyiot.service.ProductService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RequestContractTest {
    private final UserMapper users = mock(UserMapper.class);
    private final DeviceService devices = mock(DeviceService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProductController(mock(ProductService.class)),
            new DeviceController(devices), new AuthController(users, mock(JwtUtil.class), mock(BCryptPasswordEncoder.class)))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void invalidJsonPathAndQueryTypesReturnClientErrors() throws Exception {
        mvc.perform(post("/api/products").contentType(MediaType.APPLICATION_JSON).content("{invalid}"))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(get("/api/devices/not-a-number")).andExpect(jsonPath("$.code").value(400));
        mvc.perform(get("/api/devices").param("size", "bad")).andExpect(jsonPath("$.code").value(400));
        verifyNoInteractions(devices);
    }

    @Test
    void blankLoginCredentialsAreRejectedBeforeUserLookup() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\" \",\"password\":\"secret\"}"))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"admin\",\"password\":\"\"}"))
                .andExpect(jsonPath("$.code").value(400));
        verifyNoInteractions(users);
    }
}
